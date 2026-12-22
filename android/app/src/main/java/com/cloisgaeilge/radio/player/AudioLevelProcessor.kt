package com.cloisgaeilge.radio.player

import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Snapshot of real-time 6-band audio energy from ExoPlayer's decoded PCM stream:
 * [b0] sub-bass (<180Hz), [b1] bass (180-450Hz), [b2] low-mid (450-1000Hz),
 * [b3] upper-mid (1000-2200Hz), [b4] presence (2200-4200Hz), [b5] treble/air (>4200Hz),
 * each normalized to 0f..1f with per-band dynamic tracking.
 */
data class AudioLevels(
    val level: Float = 0f,
    val b0: Float = 0f,
    val b1: Float = 0f,
    val b2: Float = 0f,
    val b3: Float = 0f,
    val b4: Float = 0f,
    val b5: Float = 0f,
    val hasSignal: Boolean = false,
) {
    companion object {
        val SILENT = AudioLevels()
    }
}

fun interface AudioLevelSource {
    fun sampleLevels(): AudioLevels
}

/**
 * Zero-permission Media3 [BaseAudioProcessor] that passes decoded PCM straight through
 * untouched while computing 6-band RMS levels into a playback-timed ring buffer.
 * Blocks are stamped on a monotonic virtual playhead (advancing by exact PCM block duration)
 * so the UI reads each 23ms audio block in real time rather than clumped at decoder bursts.
 */
@UnstableApi
class AudioLevelProcessor : BaseAudioProcessor(), AudioLevelSource {

    private var sampleRate: Int = 44_100
    private var channelCount: Int = 2
    private var encoding: Int = C.ENCODING_PCM_16BIT

    @Volatile
    private var playbackSpeed: Float = 1.0f

    // 5 cascaded 2-stage low-pass filters (~12 dB/oct) splitting PCM into 6 frequency bands
    private var alpha0: Float = 0.025f
    private var alpha1: Float = 0.060f
    private var alpha2: Float = 0.125f
    private var alpha3: Float = 0.238f
    private var alpha4: Float = 0.374f

    private var lp0a: Float = 0f
    private var lp0b: Float = 0f
    private var lp1a: Float = 0f
    private var lp1b: Float = 0f
    private var lp2a: Float = 0f
    private var lp2b: Float = 0f
    private var lp3a: Float = 0f
    private var lp3b: Float = 0f
    private var lp4a: Float = 0f
    private var lp4b: Float = 0f

    // Per-block RMS accumulators (~23ms blocks)
    private var blockTargetFrames: Int = 1024
    private var blockFrames: Int = 0
    private var sumAll: Double = 0.0
    private val sumBand = DoubleArray(BAND_COUNT)
    private var overallPeak: Float = OVERALL_PEAK_FLOOR
    private val bandPeaks = FloatArray(BAND_COUNT) { BAND_PEAK_FLOOR }
    private val prevBandRms = FloatArray(BAND_COUNT)
    private var prevOverallRms: Float = 0f
    private var virtualPlayheadMs: Double = 0.0

    // Lock-guarded circular buffer (~1.5s history at 23ms/block) indexed by playback time
    private val ringLock = Any()
    private val ringTimeMs = LongArray(RING_SIZE)
    private val ringLevel = FloatArray(RING_SIZE)
    private val ringB0 = FloatArray(RING_SIZE)
    private val ringB1 = FloatArray(RING_SIZE)
    private val ringB2 = FloatArray(RING_SIZE)
    private val ringB3 = FloatArray(RING_SIZE)
    private val ringB4 = FloatArray(RING_SIZE)
    private val ringB5 = FloatArray(RING_SIZE)
    private var ringWriteIdx: Int = 0
    private var ringCount: Int = 0
    private var newestBlockTimeMs: Long = 0L

    fun setPlaybackSpeed(speed: Float) {
        playbackSpeed = speed.coerceIn(0.5f, 2.0f)
    }

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (
            inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
            inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT
        ) {
            return AudioFormat.NOT_SET
        }
        if (inputAudioFormat.sampleRate <= 0 || inputAudioFormat.channelCount <= 0) {
            return AudioFormat.NOT_SET
        }
        sampleRate = inputAudioFormat.sampleRate
        channelCount = inputAudioFormat.channelCount
        encoding = inputAudioFormat.encoding
        alpha0 = lowPassAlpha(180.0, sampleRate)
        alpha1 = lowPassAlpha(450.0, sampleRate)
        alpha2 = lowPassAlpha(1_000.0, sampleRate)
        alpha3 = lowPassAlpha(2_200.0, sampleRate)
        alpha4 = lowPassAlpha(4_200.0, sampleRate)
        blockTargetFrames = (sampleRate / 43).coerceIn(256, 2048)
        resetMeterState()
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val startPos = inputBuffer.position()
        val limit = inputBuffer.limit()
        val remaining = limit - startPos
        if (remaining <= 0) return

        analyzePcm(inputBuffer, startPos, remaining)

        // Passthrough untouched PCM bytes to AudioSink
        val out = replaceOutputBuffer(remaining)
        out.put(inputBuffer)
        out.flip()
    }

    override fun onFlush() {
        resetMeterState()
    }

    override fun onReset() {
        resetMeterState()
    }

    private fun resetMeterState() {
        lp0a = 0f
        lp0b = 0f
        lp1a = 0f
        lp1b = 0f
        lp2a = 0f
        lp2b = 0f
        lp3a = 0f
        lp3b = 0f
        lp4a = 0f
        lp4b = 0f
        blockFrames = 0
        sumAll = 0.0
        for (i in 0 until BAND_COUNT) {
            sumBand[i] = 0.0
            bandPeaks[i] = BAND_PEAK_FLOOR
            prevBandRms[i] = 0f
        }
        overallPeak = OVERALL_PEAK_FLOOR
        prevOverallRms = 0f
        virtualPlayheadMs = 0.0
        synchronized(ringLock) {
            ringWriteIdx = 0
            ringCount = 0
            newestBlockTimeMs = 0L
        }
    }

    private fun analyzePcm(buffer: ByteBuffer, startPos: Int, byteCount: Int) {
        val channels = channelCount
        val invChannels = 1f / channels.toFloat()
        val bytesPerSample = if (encoding == C.ENCODING_PCM_FLOAT) 4 else 2
        val bytesPerFrame = bytesPerSample * channels
        if (bytesPerFrame <= 0) return
        val frameCount = byteCount / bytesPerFrame
        if (frameCount <= 0) return

        val a0 = alpha0
        val a1 = alpha1
        val a2 = alpha2
        val a3 = alpha3
        val a4 = alpha4
        var f0a = lp0a
        var f0b = lp0b
        var f1a = lp1a
        var f1b = lp1b
        var f2a = lp2a
        var f2b = lp2b
        var f3a = lp3a
        var f3b = lp3b
        var f4a = lp4a
        var f4b = lp4b
        var offset = startPos

        for (f in 0 until frameCount) {
            var mono = 0f
            if (encoding == C.ENCODING_PCM_16BIT) {
                for (c in 0 until channels) {
                    mono += buffer.getShort(offset).toFloat() * INV_SHORT_MAX
                    offset += 2
                }
            } else {
                for (c in 0 until channels) {
                    mono += buffer.getFloat(offset)
                    offset += 4
                }
            }
            val x = (mono * invChannels).coerceIn(-1f, 1f)

            f0a += a0 * (x - f0a)
            f0b += a0 * (f0a - f0b)
            f1a += a1 * (x - f1a)
            f1b += a1 * (f1a - f1b)
            f2a += a2 * (x - f2a)
            f2b += a2 * (f2a - f2b)
            f3a += a3 * (x - f3a)
            f3b += a3 * (f3a - f3b)
            f4a += a4 * (x - f4a)
            f4b += a4 * (f4a - f4b)

            val b0 = f0b
            val b1 = f1b - f0b
            val b2 = f2b - f1b
            val b3 = f3b - f2b
            val b4 = f4b - f3b
            val b5 = x - f4b

            sumAll += (x * x).toDouble()
            sumBand[0] += (b0 * b0).toDouble()
            sumBand[1] += (b1 * b1).toDouble()
            sumBand[2] += (b2 * b2).toDouble()
            sumBand[3] += (b3 * b3).toDouble()
            sumBand[4] += (b4 * b4).toDouble()
            sumBand[5] += (b5 * b5).toDouble()
            blockFrames++

            if (blockFrames >= blockTargetFrames) {
                commitBlock()
            }
        }

        lp0a = f0a
        lp0b = f0b
        lp1a = f1a
        lp1b = f1b
        lp2a = f2a
        lp2b = f2b
        lp3a = f3a
        lp3b = f3b
        lp4a = f4a
        lp4b = f4b
    }

    private fun commitBlock() {
        val frames = blockFrames
        val invN = 1.0 / frames.toDouble()
        val rmsAll = sqrt(sumAll * invN).toFloat()

        overallPeak = if (rmsAll > overallPeak) {
            overallPeak + 0.30f * (rmsAll - overallPeak)
        } else {
            maxOf(OVERALL_PEAK_FLOOR, overallPeak * 0.990f)
        }
        val overallFloor = maxOf(NOISE_FLOOR, overallPeak * 0.22f)
        val overallCeiling = (overallPeak * 1.18f).coerceAtLeast(overallFloor + OVERALL_PEAK_FLOOR)
        val overallTransient = (rmsAll - prevOverallRms).coerceAtLeast(0f) * TRANSIENT_BOOST
        prevOverallRms = rmsAll
        val normLevel = shapeExpanded(rmsAll + overallTransient, overallFloor, overallCeiling)

        val normBands = FloatArray(BAND_COUNT)
        val sharedBandRef = maxOf(BAND_PEAK_FLOOR, overallPeak * 0.52f)
        for (i in 0 until BAND_COUNT) {
            val rms = sqrt(sumBand[i] * invN).toFloat() * BAND_GAIN[i]
            sumBand[i] = 0.0
            val curPeak = bandPeaks[i]
            val nextPeak = if (rms > curPeak) {
                curPeak + 0.30f * (rms - curPeak)
            } else {
                maxOf(BAND_PEAK_FLOOR, curPeak * 0.988f)
            }
            bandPeaks[i] = nextPeak
            val refPeak = maxOf(nextPeak, sharedBandRef)
            val floor = maxOf(NOISE_FLOOR, refPeak * 0.22f)
            val ceiling = (refPeak * 1.18f).coerceAtLeast(floor + BAND_PEAK_FLOOR)
            val transient = (rms - prevBandRms[i]).coerceAtLeast(0f) * TRANSIENT_BOOST
            prevBandRms[i] = rms
            normBands[i] = shapeExpanded(rms + transient, floor, ceiling)
        }

        blockFrames = 0
        sumAll = 0.0

        val now = SystemClock.elapsedRealtime().toDouble()
        val speed = playbackSpeed.toDouble().coerceIn(0.5, 2.0)
        val blockDurMs = (frames.toDouble() * 1000.0) / (sampleRate.toDouble() * speed)
        if (virtualPlayheadMs <= 0.0 || virtualPlayheadMs < now - 40.0) {
            virtualPlayheadMs = now + INITIAL_AUDIO_LEAD_MS
        } else if (virtualPlayheadMs > now + MAX_AUDIO_LEAD_MS) {
            virtualPlayheadMs = now + MAX_AUDIO_LEAD_MS
        }
        val playTimeMs = virtualPlayheadMs.toLong()
        virtualPlayheadMs += blockDurMs

        synchronized(ringLock) {
            val idx = ringWriteIdx
            ringTimeMs[idx] = playTimeMs
            ringLevel[idx] = normLevel
            ringB0[idx] = normBands[0]
            ringB1[idx] = normBands[1]
            ringB2[idx] = normBands[2]
            ringB3[idx] = normBands[3]
            ringB4[idx] = normBands[4]
            ringB5[idx] = normBands[5]
            ringWriteIdx = (idx + 1) % RING_SIZE
            if (ringCount < RING_SIZE) ringCount++
            newestBlockTimeMs = playTimeMs
        }
    }

    override fun sampleLevels(): AudioLevels {
        val now = SystemClock.elapsedRealtime()
        synchronized(ringLock) {
            if (ringCount == 0 || now > newestBlockTimeMs + STALE_SIGNAL_MS) {
                return AudioLevels.SILENT
            }
            val newestIdx = (ringWriteIdx - 1 + RING_SIZE) % RING_SIZE
            var chosenIdx = newestIdx
            var foundAtOrBefore = false

            for (k in 0 until ringCount) {
                val idx = (newestIdx - k + RING_SIZE) % RING_SIZE
                if (ringTimeMs[idx] <= now) {
                    chosenIdx = idx
                    foundAtOrBefore = true
                    break
                }
            }
            if (!foundAtOrBefore) {
                chosenIdx = (newestIdx - (ringCount - 1) + RING_SIZE) % RING_SIZE
            }
            return AudioLevels(
                level = ringLevel[chosenIdx],
                b0 = ringB0[chosenIdx],
                b1 = ringB1[chosenIdx],
                b2 = ringB2[chosenIdx],
                b3 = ringB3[chosenIdx],
                b4 = ringB4[chosenIdx],
                b5 = ringB5[chosenIdx],
                hasSignal = true,
            )
        }
    }

    companion object {
        private const val BAND_COUNT = 6
        private const val INV_SHORT_MAX = 1f / 32768f
        private const val NOISE_FLOOR = 0.005f
        private const val OVERALL_PEAK_FLOOR = 0.045f
        private const val BAND_PEAK_FLOOR = 0.018f
        private const val TRANSIENT_BOOST = 0.32f
        // Gentle pink-noise tilt compensation preserving natural contrast across frequency bands
        private val BAND_GAIN = floatArrayOf(0.95f, 1.10f, 1.40f, 1.85f, 2.50f, 3.30f)
        private const val RING_SIZE = 64
        private const val INITIAL_AUDIO_LEAD_MS = 100.0
        private const val MAX_AUDIO_LEAD_MS = 900.0
        private const val STALE_SIGNAL_MS = 350L

        private fun lowPassAlpha(cutoffHz: Double, sampleRate: Int): Float {
            val omega = 2.0 * PI * cutoffHz
            return (omega / (omega + sampleRate.toDouble())).toFloat().coerceIn(0.001f, 0.99f)
        }

        private fun shapeExpanded(rms: Float, floor: Float, ceiling: Float): Float {
            val span = (ceiling - floor).coerceAtLeast(0.001f)
            val r = ((rms - floor) / span).coerceIn(0f, 1f)
            if (r <= 0f) return 0f
            return r.pow(1.32f).coerceIn(0f, 1f)
        }
    }
}
