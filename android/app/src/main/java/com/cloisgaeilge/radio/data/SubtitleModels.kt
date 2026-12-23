package com.cloisgaeilge.radio.data

data class AudioFingerprint(
    val offsetMs: Int,
    val hash64: Long,
)

data class SubtitleSegment(
    val id: Int,
    val seq: Int,
    val startUtcMs: Long,
    val endUtcMs: Long,
    val speechStartUtcMs: Long = startUtcMs,
    val speechEndUtcMs: Long = endUtcMs,
    val isMusic: Boolean,
    val isAd: Boolean = false,
    val ga: String,
    val en: String,
    val notes: List<String> = emptyList(),
    val fingerprints: List<AudioFingerprint> = emptyList(),
    val audioEnvelopeB64: String = "",
)

data class AbairQuota(
    val tier: String = "BASIC",
    val status: String = "active",
    val spent: Long = 0L,
    val cap: Long = 100_000L,
    val left: Long = 100_000L,
    val leftMinutesEst: Int = 0,
    val updatedAtMs: Long = 0L,
) {
    val leftFraction: Float
        get() = if (cap > 0L) (left.toFloat() / cap.toFloat()).coerceIn(0f, 1f) else 0f

    val leftPercent: Int
        get() = (leftFraction * 100f).toInt().coerceIn(0, 100)

    val isExhausted: Boolean
        get() = left < MIN_USABLE_TOKENS || (
            status.isNotBlank() &&
                !status.equals("active", ignoreCase = true) &&
                !status.equals("ok", ignoreCase = true)
            )

    val isLow: Boolean
        get() = isExhausted || (cap > 0L && left < (cap * 0.15))

    companion object {
        // One 10s HLS segment costs ~646 ABAIR tokens (64 tokens/sec); treat balances below 700 as exhausted
        const val MIN_USABLE_TOKENS = 700L
    }
}

data class SubtitlesFeed(
    val version: Int = 1,
    val station: String = "RTÉ Raidió na Gaeltachta",
    val streamUrl: String = "https://www.rte.ie/manifests/rnag.m3u8",
    val attribution: String = "Irish ASR powered by ABAIR (abair.ie, Trinity College Dublin)",
    val updatedAtMs: Long = 0L,
    val chunkDurationSec: Int = 10,
    val statusMsg: String = "",
    val abairQuota: AbairQuota? = null,
    val serverBuild: String? = null,
    val publisherBuild: String? = null,
    val segments: List<SubtitleSegment> = emptyList(),
)

data class AdSubtitleCue(
    val id: Int,
    val startMs: Long,
    val endMs: Long,
    val speechStartMs: Long = startMs,
    val speechEndMs: Long = endMs,
    val ga: String,
    val en: String,
    val notes: List<String> = emptyList(),
)

data class AdSubtitleEntry(
    val cacheKey: String,
    val adId: String,
    val adIds: List<String> = emptyList(),
    val tlenMs: Long,
    val durationMs: Long,
    val status: String,
    val category: String = "",
    val fingerprints: List<AudioFingerprint> = emptyList(),
    val cues: List<AdSubtitleCue> = emptyList(),
) {
    val isIrish: Boolean
        get() = status.equals("irish", ignoreCase = true) && cues.isNotEmpty()

    fun matchesAdId(targetAdId: String): Boolean {
        if (targetAdId.isBlank()) return false
        return adId == targetAdId || adIds.contains(targetAdId)
    }
}

data class MatchedAdSubtitles(
    val cueId: String,
    val entry: AdSubtitleEntry,
    val adOriginMediaMs: Long,
    val hits: Int,
)

data class BufferedAdRunInfo(
    val cueId: String,
    val adId: String,
    val tlenMs: Long,
    val segmentCount: Int,
    val totalDurationMs: Long,
    val startedAtAdBeginning: Boolean,
    val isComplete: Boolean,
)

data class WordTiming(
    val token: String,
    val startUtcMs: Long,
    val endUtcMs: Long,
)

/**
 * Proportionally interpolates word timestamps across a segment's UTC [startUtcMs, endUtcMs] window
 * using character length + punctuation pause weights (matching the web player's highlighting logic).
 */
fun computeWordTimings(segment: SubtitleSegment): List<WordTiming> {
    val tokens = segment.ga.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (tokens.isEmpty()) return emptyList()

    val weights = tokens.mapIndexed { idx, tok ->
        val pause = when {
            Regex("[.?!][\"'»)]*$").containsMatchIn(tok) -> 4.5
            Regex("[,;:—–][\"'»)]*$").containsMatchIn(tok) -> 2.2
            else -> 0.0
        }
        val core = tok.replace(Regex("^[^\\p{L}\\p{N}€$£%]+|[^\\p{L}\\p{N}€$£%]+$"), "")
        val speak = maxOf(1.8, core.length.toDouble())
        speak to (if (idx < tokens.lastIndex) pause else 0.0)
    }

    val totalWeight = weights.sumOf { it.first + it.second }.coerceAtLeast(1.0)
    val clampedStart = segment.speechStartUtcMs.coerceIn(segment.startUtcMs, segment.endUtcMs)
    val clampedEnd = segment.speechEndUtcMs.coerceIn(clampedStart, segment.endUtcMs)
    val hasTrimmedSpan = (clampedEnd - clampedStart) >= 400L
    val spanStart = if (hasTrimmedSpan) clampedStart else segment.startUtcMs
    val spanEnd = if (hasTrimmedSpan) clampedEnd else segment.endUtcMs
    val durMs = (spanEnd - spanStart).coerceAtLeast(250L).toDouble()
    var cursor = 0.0

    return tokens.mapIndexed { idx, tok ->
        val (speak, pause) = weights[idx]
        val wStart = spanStart + ((cursor / totalWeight) * durMs).toLong()
        val wEnd = spanStart + (((cursor + speak) / totalWeight) * durMs).toLong()
        cursor += speak + pause
        WordTiming(token = tok, startUtcMs = wStart, endUtcMs = wEnd)
    }
}
