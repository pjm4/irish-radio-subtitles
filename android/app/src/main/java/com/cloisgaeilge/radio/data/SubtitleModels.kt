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
    val wordTimingsRelMs: List<Int> = emptyList(),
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
        // One 10s HLS segment via ABAIR /v4/subtitles costs ~330 tokens (~32 tok/s); treat balances below 380 as exhausted
        const val MIN_USABLE_TOKENS = 380L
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

private val UNSTRESSED_IRISH_WORDS = setOf(
    "a", "an", "na", "i", "in", "ar", "le", "ag", "go", "do", "de", "ó", "is", "ba",
    "sa", "san", "sna", "ní", "nach", "gur", "nár", "bhí", "tá", "sé", "sí", "siad",
    "mé", "tú", "é", "í", "iad", "mo", "ár", "bhur", "faoi", "trí", "thar",
    "chun", "gan", "mar", "ach", "agus", "nó", "má", "dá", "nuair", "sin", "seo",
)

private val CORE_EDGE_TRIM_REGEX = Regex("^[^\\p{L}\\p{N}€$£%]+|[^\\p{L}\\p{N}€$£%]+$")
private val CLITIC_PREFIX_REGEX = Regex("^(?:[dmb]'|[tnh]-)")
private val ECLIPSIS_PREFIX_REGEX = Regex("^(?:bhf|mb|gc|nd|ng|bp|dt)")
private val LENITION_DIGRAPH_REGEX = Regex("[bmdgcpst]h")
private val IRISH_VOWEL_GROUP_REGEX = Regex("[aáeéiíoóuú]+")
private val IRISH_FADA_REGEX = Regex("[áéíóú]")
private val IRISH_HIATUS_REGEX = Regex("^(?:i[áóú]|u[áé]|[áéíóú][aeo])$")
private val NON_LETTER_REGEX = Regex("[^\\p{L}]")
private val CONSONANT_STRIP_REGEX = Regex("[aáeéiíoóuú'\\-]+")
private val STRONG_PUNCT_REGEX = Regex("[.?!][\"'»)]*$")
private val MEDIUM_PUNCT_REGEX = Regex("[,;:—–][\"'»)]*$")

/**
 * Estimates spoken duration weight for an Irish token using syllable nuclei and digraph/mutation
 * reduction (matching publisher/word-align.mjs) so fallback pacing avoids spelling-length drift.
 */
internal fun estimateIrishWordWeight(token: String): Double {
    val core = token.trim().replace(CORE_EDGE_TRIM_REGEX, "")
    if (core.isEmpty()) return 1.0

    if (core.any { it.isDigit() }) {
        val digitsCount = core.count { it.isDigit() }
        val hasCurrency = core.any { it == '€' || it == '$' || it == '£' || it == '%' }
        var syl = when {
            digitsCount >= 4 -> if (core.contains(',')) 4.2 else 3.8
            digitsCount == 3 -> 3.2
            digitsCount == 2 -> 2.2
            else -> 1.4
        }
        if (hasCurrency) syl += 1.0
        return syl.coerceAtMost(7.0)
    }

    val lowerCore = core.lowercase()
    var w = lowerCore
        .replace(CLITIC_PREFIX_REGEX, "")
        .replace(Regex("^fh"), "")
        .replace(ECLIPSIS_PREFIX_REGEX, "c")
        .replace(LENITION_DIGRAPH_REGEX, "c")

    val vowelGroups = IRISH_VOWEL_GROUP_REGEX.findAll(w).map { it.value }.toList()
    val alphaOnly = core.replace(NON_LETTER_REGEX, "")
    if (vowelGroups.isEmpty()) {
        return (alphaOnly.length * 1.15).coerceIn(1.2, 6.0)
    }
    if (alphaOnly.length in 2..5 && alphaOnly == alphaOnly.uppercase()) {
        return (alphaOnly.length * 1.15).coerceAtLeast(2.0)
    }

    var longBonus = 0.0
    for (vg in vowelGroups) {
        if (IRISH_FADA_REGEX.containsMatchIn(vg)) longBonus += 0.16
        if (IRISH_HIATUS_REGEX.matches(vg)) longBonus += 0.25
    }
    val consonants = w.replace(CONSONANT_STRIP_REGEX, "").length
    var weight = vowelGroups.size.toDouble() + longBonus + consonants * 0.16
    if (lowerCore in UNSTRESSED_IRISH_WORDS) {
        weight *= 0.72
    }
    return weight.coerceIn(0.85, 9.0)
}

/**
 * Resolves per-word UTC timestamps for a subtitle segment.
 * Prefers publisher-computed acoustic word timings ([SubtitleSegment.wordTimingsRelMs], combining
 * ABAIR /v4/subtitles utterance boundaries with vocal-band waveform pause alignment) and falls
 * back cleanly to Irish syllable-weighted interpolation across [speechStartUtcMs, speechEndUtcMs].
 */
fun computeWordTimings(segment: SubtitleSegment): List<WordTiming> {
    val tokens = segment.ga.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (tokens.isEmpty()) return emptyList()

    val segDurMs = (segment.endUtcMs - segment.startUtcMs).coerceAtLeast(250L)
    val rel = segment.wordTimingsRelMs
    if (rel.size == tokens.size * 2) {
        var valid = true
        var prevStart = -1
        for (i in tokens.indices) {
            val s = rel[i * 2]
            val e = rel[i * 2 + 1]
            if (s < 0 || e < s || s < prevStart || e > segDurMs + 250L) {
                valid = false
                break
            }
            prevStart = s
        }
        if (valid) {
            return tokens.mapIndexed { idx, tok ->
                val wStart = segment.startUtcMs + rel[idx * 2].toLong().coerceIn(0L, segDurMs)
                val wEnd = segment.startUtcMs + rel[idx * 2 + 1].toLong().coerceIn(0L, segDurMs)
                WordTiming(token = tok, startUtcMs = wStart, endUtcMs = maxOf(wStart, wEnd))
            }
        }
    }

    val weights = tokens.mapIndexed { idx, tok ->
        val pause = when {
            idx == tokens.lastIndex -> 0.0
            STRONG_PUNCT_REGEX.containsMatchIn(tok) -> 3.6
            MEDIUM_PUNCT_REGEX.containsMatchIn(tok) -> 1.8
            else -> 0.0
        }
        estimateIrishWordWeight(tok) to pause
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
