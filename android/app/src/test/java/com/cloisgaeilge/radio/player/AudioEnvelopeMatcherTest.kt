package com.cloisgaeilge.radio.player

import com.cloisgaeilge.radio.data.AbairQuota
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random

class AudioEnvelopeMatcherTest {

    private fun makeSpeechLikeEnvelope(bins: Int, seed: Int): ByteArray {
        val rng = Random(seed)
        val raw = DoubleArray(bins)
        // Smooth bursty cadence (non-periodic speech-like syllables + pauses)
        var acc = 80.0
        for (i in 0 until bins) {
            val target = if (rng.nextDouble() < 0.22) 15.0 else (70.0 + rng.nextDouble() * 170.0)
            acc = acc * 0.45 + target * 0.55
            raw[i] = acc.coerceIn(0.0, 255.0)
        }
        return ByteArray(bins) { raw[it].roundToInt().toByte() }
    }

    private fun sliceEnvelope(full: ByteArray, startBin: Int, count: Int): ByteArray {
        val out = ByteArray(count)
        System.arraycopy(full, startBin, out, 0, count)
        return out
    }

    @Test
    fun correlateLocksPositiveAndNegativeClockOffsetsAccurately() {
        val hopMs = AudioEnvelopeMatcher.HOP_MS // 50ms
        val master = makeSpeechLikeEnvelope(bins = 600, seed = 42) // 30s
        val baseUtcMs = 1_735_000_000_000L

        // Publisher spans bins [100..500) = 20s starting at true UTC baseUtcMs + 5000ms
        val pubSegs = listOf(
            EnvelopeSegment(
                startUtcMs = baseUtcMs + 5_000L,
                endUtcMs = baseUtcMs + 15_000L,
                bins = sliceEnvelope(master, 100, 200),
            ),
            EnvelopeSegment(
                startUtcMs = baseUtcMs + 15_000L,
                endUtcMs = baseUtcMs + 25_000L,
                bins = sliceEnvelope(master, 300, 200),
            ),
        )

        // Local buffer contains the same audio [100..500), but raw PDT is skewed by -1250ms
        // so deltaMs = pubTime - locRawTime = +1250ms
        val trueDeltaPosMs = 1_250L
        val locSegsPos = listOf(
            EnvelopeSegment(
                startUtcMs = baseUtcMs + 5_000L - trueDeltaPosMs,
                endUtcMs = baseUtcMs + 25_000L - trueDeltaPosMs,
                bins = sliceEnvelope(master, 100, 400),
            ),
        )
        val resPos = AudioEnvelopeMatcher.correlate(pubSegs, locSegsPos, maxOffsetMs = 10_000L, hopMs = hopMs)
        assertNotNull(resPos)
        assertTrue("Expected qualified match, got $resPos", resPos!!.qualified)
        assertTrue("Expected high correlation > 0.98, got ${resPos.correlation}", resPos.correlation > 0.98)
        assertTrue("Expected strong margin > 0.4, got ${resPos.margin}", resPos.margin > 0.4)
        assertTrue("Expected delta within 25ms of $trueDeltaPosMs, got ${resPos.deltaMs}", abs(resPos.deltaMs - trueDeltaPosMs) <= 25L)

        // Negative skew: local PDT is ahead by +2350ms -> deltaMs = -2350ms
        val trueDeltaNegMs = -2_350L
        val locSegsNeg = listOf(
            EnvelopeSegment(
                startUtcMs = baseUtcMs + 5_000L - trueDeltaNegMs,
                endUtcMs = baseUtcMs + 25_000L - trueDeltaNegMs,
                bins = sliceEnvelope(master, 100, 400),
            ),
        )
        val resNeg = AudioEnvelopeMatcher.correlate(pubSegs, locSegsNeg, maxOffsetMs = 10_000L, hopMs = hopMs)
        assertNotNull(resNeg)
        assertTrue("Expected qualified negative-offset match, got $resNeg", resNeg!!.qualified)
        assertTrue("Expected delta within 25ms of $trueDeltaNegMs, got ${resNeg.deltaMs}", abs(resNeg.deltaMs - trueDeltaNegMs) <= 25L)
    }

    @Test
    fun correlateRefinesHalfBinSubSampleOffset() {
        val hopMs = AudioEnvelopeMatcher.HOP_MS // 50ms
        val baseUtcMs = 1_735_000_000_000L
        val bins = 360 // 18s
        // Build a non-periodic speech-like waveform and sample at integer vs +0.5-bin midpoints
        val raw = makeSpeechLikeEnvelope(bins = bins + 2, seed = 1337)
        val pubBins = ByteArray(bins) { raw[it] }
        val locBins = ByteArray(bins) { idx ->
            val a = raw[idx].toInt() and 0xFF
            val b = raw[idx + 1].toInt() and 0xFF
            ((a + b) / 2).toByte()
        }
        val pubSegs = listOf(EnvelopeSegment(baseUtcMs, baseUtcMs + bins * hopMs, pubBins))
        val locSegs = listOf(EnvelopeSegment(baseUtcMs - 1_200L, baseUtcMs - 1_200L + bins * hopMs, locBins))

        val res = AudioEnvelopeMatcher.correlate(pubSegs, locSegs, maxOffsetMs = 5_000L, hopMs = hopMs)
        assertNotNull(res)
        assertTrue("Expected qualified sub-bin match, got $res", res!!.qualified)
        assertTrue("Expected sub-bin refined delta near 1225ms, got ${res.deltaMs}", abs(res.deltaMs - 1_225L) <= 10L)
    }

    @Test
    fun correlateRejectsSilenceUncorrelatedAndOutOfWindowAudio() {
        val hopMs = AudioEnvelopeMatcher.HOP_MS
        val baseUtcMs = 1_735_000_000_000L

        // 1. Flat silence -> below MIN_STD_DEV -> null
        val silent = ByteArray(240) { 0 }
        val silSeg = listOf(EnvelopeSegment(baseUtcMs, baseUtcMs + 12_000L, silent))
        assertNull(AudioEnvelopeMatcher.correlate(silSeg, silSeg, maxOffsetMs = 5_000L, hopMs = hopMs))

        // 2. Two independent random signals -> never falsely qualified
        val sigA = makeSpeechLikeEnvelope(300, seed = 101)
        val sigB = makeSpeechLikeEnvelope(300, seed = 999)
        val resUncorr = AudioEnvelopeMatcher.correlate(
            listOf(EnvelopeSegment(baseUtcMs, baseUtcMs + 15_000L, sigA)),
            listOf(EnvelopeSegment(baseUtcMs, baseUtcMs + 15_000L, sigB)),
            maxOffsetMs = 5_000L,
            hopMs = hopMs,
        )
        assertTrue("Uncorrelated audio must not qualify, got $resUncorr", resUncorr == null || !resUncorr.qualified)

        // 3. True shift exceeds maxOffsetMs -> rejected
        val master = makeSpeechLikeEnvelope(600, seed = 77)
        val pubSeg = listOf(EnvelopeSegment(baseUtcMs, baseUtcMs + 15_000L, sliceEnvelope(master, 50, 300)))
        val locFar = listOf(EnvelopeSegment(baseUtcMs - 12_000L, baseUtcMs + 3_000L, sliceEnvelope(master, 50, 300)))
        val resFar = AudioEnvelopeMatcher.correlate(pubSeg, locFar, maxOffsetMs = 5_000L, hopMs = hopMs)
        assertTrue("Out-of-window offset must not qualify, got $resFar", resFar == null || !resFar.qualified)
    }

    @Test
    fun abairQuotaFlagsLowAndExhaustedThresholdsCorrectly() {
        val healthy = AbairQuota(status = "active", spent = 20_000L, cap = 100_000L, left = 80_000L)
        assertFalse(healthy.isLow)
        assertFalse(healthy.isExhausted)

        val low = AbairQuota(status = "active", spent = 90_000L, cap = 100_000L, left = 10_000L)
        assertTrue(low.isLow)
        assertFalse(low.isExhausted)

        val depletedByTokens = AbairQuota(status = "active", spent = 99_700L, cap = 100_000L, left = 300L)
        assertTrue(depletedByTokens.isExhausted)
        assertTrue(depletedByTokens.isLow)

        val depletedByStatus = AbairQuota(status = "exhausted", spent = 50_000L, cap = 100_000L, left = 50_000L)
        assertTrue(depletedByStatus.isExhausted)
    }
}
