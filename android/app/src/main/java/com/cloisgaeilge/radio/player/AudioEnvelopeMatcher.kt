package com.cloisgaeilge.radio.player

import android.media.MediaCodec
import android.media.MediaFormat
import android.util.Base64
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

internal data class EnvelopeSegment(
    val startUtcMs: Long,
    val endUtcMs: Long,
    val bins: ByteArray,
)

internal data class EnvelopeMatchResult(
    val deltaMs: Long,
    val correlation: Double,
    val secondPeak: Double,
    val margin: Double,
    val overlapSec: Double,
    val qualified: Boolean = true,
)

/**
 * Encoder-independent audio sync matcher.
 * Decodes raw ADTS AAC segments to a compact 50ms (20 Hz) quantized log-RMS envelope (uint8:
 * 0 = -60 dBFS, 255 = 0 dBFS) matching the publisher's PCM envelope, then solves for the exact
 * broadcast clock offset across independent Triton AAC encoder pools via zero-mean normalized
 * cross-correlation with parabolic sub-bin refinement.
 */
internal object AudioEnvelopeMatcher {
    const val HOP_MS = 50
    private const val MIN_OVERLAP_BINS = 120 // >= 6.0s of overlapping audio
    private const val MIN_CORRELATION = 0.72
    private const val MIN_MARGIN = 0.18
    private const val MIN_STD_DEV = 4.0
    private const val SECOND_PEAK_EXCLUSION_BINS = 10 // +/-500ms around best lag

    private val ADTS_SAMPLE_RATES = intArrayOf(
        96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350,
    )

    fun decodeBase64Envelope(b64: String): ByteArray? {
        if (b64.isBlank()) return null
        return runCatching {
            Base64.decode(b64, Base64.DEFAULT).takeIf { it.size >= 20 }
        }.getOrNull()
    }

    /**
     * Decodes a raw ADTS AAC segment (starting at [id3End]) via Android's built-in MediaCodec
     * directly into a 50ms log-RMS envelope without retaining the full PCM waveform in RAM.
     */
    fun decodeAdtsToLogRmsEnvelope(rawBytes: ByteArray, id3End: Int, hopMs: Int = HOP_MS): ByteArray? {
        val frames = ArrayList<IntArray>(440) // [payloadStart, payloadLen]
        var pos = id3End.coerceIn(0, rawBytes.size)
        var profile = -1
        var srIdx = -1
        var channelConfig = -1
        var sampleRate = 44100

        while (pos + 7 <= rawBytes.size) {
            val b0 = rawBytes[pos].toInt() and 0xFF
            val b1 = rawBytes[pos + 1].toInt() and 0xFF
            if (b0 == 0xFF && (b1 and 0xF0) == 0xF0) {
                val protectionAbsent = b1 and 0x01
                val headerLen = if (protectionAbsent == 1) 7 else 9
                val b2 = rawBytes[pos + 2].toInt() and 0xFF
                val b3 = rawBytes[pos + 3].toInt() and 0xFF
                val b4 = rawBytes[pos + 4].toInt() and 0xFF
                val b5 = rawBytes[pos + 5].toInt() and 0xFF
                val curSrIdx = (b2 ushr 2) and 0x0F
                val sr = if (curSrIdx in ADTS_SAMPLE_RATES.indices) ADTS_SAMPLE_RATES[curSrIdx] else 0
                val frameLen = ((b3 and 0x03) shl 11) or (b4 shl 3) or (b5 ushr 5)
                if (sr <= 0 || frameLen <= headerLen || pos + frameLen > rawBytes.size) {
                    pos++
                    continue
                }
                if (profile < 0) {
                    profile = (b2 ushr 6) and 0x03
                    srIdx = curSrIdx
                    channelConfig = ((b2 and 0x01) shl 2) or ((b3 ushr 6) and 0x03)
                    sampleRate = sr
                }
                frames.add(intArrayOf(pos + headerLen, frameLen - headerLen))
                pos += frameLen
            } else {
                pos++
            }
        }

        if (frames.size < 20 || profile < 0 || srIdx < 0) return null
        val channels = if (channelConfig in 1..6) channelConfig else 2
        val aot = (profile + 1) and 0x1F
        val csd0 = byteArrayOf(
            (((aot shl 3) or (srIdx ushr 1)) and 0xFF).toByte(),
            (((srIdx shl 7) or (channels shl 3)) and 0xFF).toByte(),
        )

        var codec: MediaCodec? = null
        try {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels).apply {
                setByteBuffer("csd-0", ByteBuffer.wrap(csd0))
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 8192)
            }
            codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            codec.configure(format, null, null, 0)
            codec.start()

            var outSampleRate = sampleRate
            var outChannels = channels
            var hopSamples = ((outSampleRate.toLong() * hopMs) / 1000L).toInt().coerceAtLeast(1)
            val bins = ByteArray(512)
            var binCount = 0
            var binSumSq = 0.0
            var binSampleCount = 0

            val info = MediaCodec.BufferInfo()
            var frameIdx = 0
            var inputDone = false
            var outputDone = false
            var idleLoops = 0

            while (!outputDone && idleLoops < 200) {
                var madeProgress = false

                // Feed multiple available input buffers without blocking
                while (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(0L)
                    if (inIdx < 0) break
                    madeProgress = true
                    if (frameIdx < frames.size) {
                        val inBuf = codec.getInputBuffer(inIdx)
                        val frame = frames[frameIdx]
                        val ptsUs = (frameIdx.toLong() * 1024L * 1_000_000L) / sampleRate
                        if (inBuf != null && frame[1] <= inBuf.capacity()) {
                            inBuf.clear()
                            inBuf.put(rawBytes, frame[0], frame[1])
                            codec.queueInputBuffer(inIdx, 0, frame[1], ptsUs, 0)
                        } else {
                            codec.queueInputBuffer(inIdx, 0, 0, ptsUs, 0)
                        }
                        frameIdx++
                    } else {
                        codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        inputDone = true
                    }
                }

                // Drain all immediately ready output buffers (only wait briefly when draining EOS)
                var drainedAny = false
                while (!outputDone) {
                    val outTimeoutUs = if (!drainedAny && (inputDone || !madeProgress)) 2_000L else 0L
                    val outIdx = codec.dequeueOutputBuffer(info, outTimeoutUs)
                    when {
                        outIdx >= 0 -> {
                            madeProgress = true
                            drainedAny = true
                            if (info.size > 0) {
                                val outBuf = codec.getOutputBuffer(outIdx)
                                if (outBuf != null) {
                                    outBuf.position(info.offset)
                                    outBuf.limit(info.offset + info.size)
                                    val shortBuf = outBuf.slice().order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                                    val totalShorts = shortBuf.remaining()
                                    val ch = outChannels.coerceAtLeast(1)
                                    val pcmFrames = totalShorts / ch
                                    val invScale = 1.0 / (32768.0 * ch)

                                    for (f in 0 until pcmFrames) {
                                        var sum = 0
                                        for (c in 0 until ch) {
                                            sum += shortBuf.get().toInt()
                                        }
                                        val m = sum * invScale
                                        binSumSq += m * m
                                        binSampleCount++
                                        if (binSampleCount >= hopSamples) {
                                            val rms = sqrt(binSumSq / binSampleCount)
                                            val db = if (rms > 1e-6) 20.0 * log10(rms) else -60.0
                                            val norm = ((db + 60.0) / 60.0).coerceIn(0.0, 1.0)
                                            if (binCount < bins.size) {
                                                bins[binCount++] = (norm * 255.0).roundToInt().toByte()
                                            }
                                            binSumSq = 0.0
                                            binSampleCount = 0
                                        }
                                    }
                                }
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                outputDone = true
                            }
                        }
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            madeProgress = true
                            drainedAny = true
                            val outFmt = codec.outputFormat
                            if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                outSampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            }
                            if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                outChannels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            }
                            hopSamples = ((outSampleRate.toLong() * hopMs) / 1000L).toInt().coerceAtLeast(1)
                        }
                        else -> break
                    }
                }

                if (madeProgress) {
                    idleLoops = 0
                } else {
                    idleLoops++
                }
            }

            return if (binCount >= 20) bins.copyOf(binCount) else null
        } catch (_: Throwable) {
            return null
        } finally {
            if (codec != null) {
                runCatching { codec.stop() }
                runCatching { codec.release() }
            }
        }
    }

    /**
     * Places contiguous segments onto a uniform [hopMs] timeline grid so sub-hop segment remainders
     * (e.g. 34.6ms per 9.985s Triton segment) never accumulate phase drift across multi-segment runs.
     */
    private fun buildUniformGrid(segs: List<EnvelopeSegment>, hopMs: Int): Pair<Long, FloatArray>? {
        if (segs.isEmpty()) return null
        val sorted = segs.sortedBy { it.startUtcMs }
        val originMs = sorted.first().startUtcMs
        val lastEndMs = sorted.maxOf { it.startUtcMs + it.bins.size.toLong() * hopMs }
        val totalBins = (((lastEndMs - originMs) + hopMs - 1) / hopMs).toInt()
        if (totalBins < MIN_OVERLAP_BINS || totalBins > 16_000) return null

        val grid = FloatArray(totalBins) { Float.NaN }
        for (seg in sorted) {
            val baseBin = ((seg.startUtcMs - originMs).toDouble() / hopMs.toDouble()).roundToInt()
            for (i in seg.bins.indices) {
                val idx = baseBin + i
                if (idx in grid.indices) {
                    grid[idx] = (seg.bins[i].toInt() and 0xFF).toFloat()
                }
            }
        }
        return originMs to grid
    }

    /**
     * Cross-correlates publisher envelope segments against local buffered segments (within
     * [maxOffsetMs] of raw timestamps) to solve for `deltaMs = publisherUtc - localRawUtc`.
     */
    fun correlate(
        publisherSegs: List<EnvelopeSegment>,
        localSegs: List<EnvelopeSegment>,
        maxOffsetMs: Long,
        hopMs: Int = HOP_MS,
    ): EnvelopeMatchResult? {
        val pubGridPair = buildUniformGrid(publisherSegs, hopMs) ?: return null
        val locGridPair = buildUniformGrid(localSegs, hopMs) ?: return null
        val (pubOriginMs, pubGrid) = pubGridPair
        val (locOriginMs, locGrid) = locGridPair

        // lag = index in locGrid aligned with pubGrid[0]
        // deltaMs = pubTime - locTime = (pubOriginMs - locOriginMs) - lag * hopMs
        val rawDiffMs = pubOriginMs - locOriginMs
        val centerLag = (rawDiffMs.toDouble() / hopMs.toDouble()).roundToInt()
        val maxSearchLagDelta = (maxOffsetMs / hopMs).toInt().coerceAtLeast(20)
        val minLag = maxOf(-(pubGrid.size - MIN_OVERLAP_BINS), centerLag - maxSearchLagDelta)
        val maxLag = minOf(locGrid.size - MIN_OVERLAP_BINS, centerLag + maxSearchLagDelta)
        if (minLag > maxLag) return null

        val lagCount = maxLag - minLag + 1
        val corrByLag = DoubleArray(lagCount) { Double.NEGATIVE_INFINITY }
        val overlapByLag = IntArray(lagCount)

        var bestIdx = -1
        var bestR = Double.NEGATIVE_INFINITY

        for (k in 0 until lagCount) {
            val lag = minLag + k
            val iStart = maxOf(0, -lag)
            val iEnd = minOf(pubGrid.size, locGrid.size - lag)
            if (iEnd - iStart < MIN_OVERLAP_BINS) continue

            var n = 0
            var sumA = 0.0
            var sumB = 0.0
            for (i in iStart until iEnd) {
                val a = pubGrid[i]
                val b = locGrid[i + lag]
                if (!a.isNaN() && !b.isNaN()) {
                    sumA += a
                    sumB += b
                    n++
                }
            }
            if (n < MIN_OVERLAP_BINS) continue

            val meanA = sumA / n
            val meanB = sumB / n
            var num = 0.0
            var denA = 0.0
            var denB = 0.0
            for (i in iStart until iEnd) {
                val a = pubGrid[i]
                val b = locGrid[i + lag]
                if (!a.isNaN() && !b.isNaN()) {
                    val da = a - meanA
                    val db = b - meanB
                    num += da * db
                    denA += da * da
                    denB += db * db
                }
            }
            val varA = denA / n
            val varB = denB / n
            if (varA < MIN_STD_DEV * MIN_STD_DEV || varB < MIN_STD_DEV * MIN_STD_DEV) continue

            val denom = sqrt(denA * denB)
            if (denom <= 1e-6) continue
            val r = num / denom
            corrByLag[k] = r
            overlapByLag[k] = n
            if (r > bestR) {
                bestR = r
                bestIdx = k
            }
        }

        if (bestIdx < 0) return null

        var secondR = 0.0
        for (k in 0 until lagCount) {
            if (abs(k - bestIdx) <= SECOND_PEAK_EXCLUSION_BINS) continue
            val r = corrByLag[k]
            if (r > secondR) secondR = r
        }

        val margin = bestR - secondR

        // Parabolic sub-bin refinement around best lag
        val rL = if (bestIdx > 0 && corrByLag[bestIdx - 1].isFinite()) corrByLag[bestIdx - 1] else bestR
        val rR = if (bestIdx + 1 < lagCount && corrByLag[bestIdx + 1].isFinite()) corrByLag[bestIdx + 1] else bestR
        val denomP = rL - 2.0 * bestR + rR
        val frac = if (abs(denomP) > 1e-9) {
            (0.5 * (rL - rR) / denomP).coerceIn(-0.5, 0.5)
        } else {
            0.0
        }

        val refinedLag = (minLag + bestIdx).toDouble() + frac
        val deltaMs = (rawDiffMs.toDouble() - refinedLag * hopMs.toDouble()).roundToLong()
        val qualified = bestR >= MIN_CORRELATION && margin >= MIN_MARGIN && abs(deltaMs) <= maxOffsetMs

        return EnvelopeMatchResult(
            deltaMs = deltaMs,
            correlation = bestR,
            secondPeak = secondR,
            margin = margin,
            overlapSec = (overlapByLag[bestIdx] * hopMs) / 1000.0,
            qualified = qualified,
        )
    }
}
