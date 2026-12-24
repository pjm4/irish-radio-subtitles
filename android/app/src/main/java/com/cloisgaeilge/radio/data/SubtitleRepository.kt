package com.cloisgaeilge.radio.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

data class WordTranslationResult(
    val meaning: String,
    val lemma: String = "",
    val partOfSpeech: String = "",
    val note: String = "",
)

data class AbairStatusResponse(
    val quota: AbairQuota,
    val serverBuild: String? = null,
    val publisherBuild: String? = null,
)

class AppSecretUnauthorizedException(message: String) : IllegalStateException(message)

class SubtitleRepository {
    private val cacheLock = Any()
    private var lastEtag: String? = null
    private var lastFeed: SubtitlesFeed? = null
    private val wordCache = LinkedHashMap<String, WordTranslationResult>()

    @Volatile
    var lastServerBuild: String? = null
        private set

    @Volatile
    var lastPublisherBuild: String? = null
        private set

    fun resetCache() {
        synchronized(cacheLock) {
            lastEtag = null
            lastFeed = null
        }
        lastServerBuild = null
        lastPublisherBuild = null
    }

    private fun readBoundedText(stream: InputStream, maxBytes: Int): String {
        val out = ByteArrayOutputStream(minOf(maxBytes, 16_384))
        val buf = ByteArray(8_192)
        var total = 0
        while (true) {
            val read = stream.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                throw IOException("HTTP response exceeded size limit (${maxBytes / 1024} KB)")
            }
            out.write(buf, 0, read)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    private fun captureBuildHeaders(conn: HttpURLConnection): Pair<String?, String?> {
        val srv = conn.getHeaderField("X-Server-Build")?.trim()?.takeIf { it.isNotEmpty() }
        val pub = conn.getHeaderField("X-Publisher-Build")?.trim()?.takeIf { it.isNotEmpty() }
        if (srv != null) lastServerBuild = srv
        if (pub != null) lastPublisherBuild = pub
        return srv to pub
    }

    /**
     * Fetches the UTC-stamped subtitles JSON from Cloudflare R2 (or local LAN server).
     * Uses If-None-Match (ETag) so unchanged polls return tiny 304 Not Modified responses.
     */
    suspend fun fetchFeed(
        feedUrl: String,
        appSecret: String = "",
    ): Result<SubtitlesFeed> = withContext(Dispatchers.IO) {
        runCatching {
            val currentEtag = synchronized(cacheLock) { lastEtag }
            val conn = (URL(feedUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 16_000
                setRequestProperty("Accept", "application/json")
                appSecret.trim().takeIf { it.isNotEmpty() }?.let { setRequestProperty("X-App-Secret", it) }
                currentEtag?.let { setRequestProperty("If-None-Match", it) }
            }
            try {
                val code = conn.responseCode
                val (hdrServerBuild, hdrPublisherBuild) = captureBuildHeaders(conn)
                if (code == HttpURLConnection.HTTP_NOT_MODIFIED) {
                    val cached = synchronized(cacheLock) { lastFeed }
                    if (cached != null) {
                        val updated = cached.copy(
                            serverBuild = hdrServerBuild ?: cached.serverBuild,
                            publisherBuild = hdrPublisherBuild ?: cached.publisherBuild,
                        )
                        synchronized(cacheLock) { lastFeed = updated }
                        return@runCatching updated
                    }
                }
                if (code == HttpURLConnection.HTTP_UNAUTHORIZED) {
                    throw AppSecretUnauthorizedException("Unauthorized (check server App Secret)")
                }
                if (code !in 200..299) {
                    throw IllegalStateException("Subtitle feed HTTP $code")
                }
                val newEtag = conn.getHeaderField("ETag")
                val raw = conn.inputStream.use { readBoundedText(it, MAX_FEED_BYTES) }
                if (!raw.trimStart().startsWith("{")) {
                    throw IllegalStateException("Subtitle feed returned non-JSON response")
                }
                val parsed = parseFeedJson(raw, hdrServerBuild, hdrPublisherBuild)
                parsed.publisherBuild?.let { lastPublisherBuild = it }
                synchronized(cacheLock) {
                    if (newEtag != null) lastEtag = newEtag
                    lastFeed = parsed
                }
                parsed
            } finally {
                conn.disconnect()
            }
        }
    }

    /**
     * Heartbeat ping to the local server or Cloudflare Worker presence endpoint so the HLS publisher
     * wakes immediately on Play and pauses (0 ABAIR/Gemini tokens) on Pause/Stop.
     */
    suspend fun sendPresencePing(
        presencePingUrl: String,
        clientId: String,
        stop: Boolean = false,
        appSecret: String = "",
        seq: Long? = null,
        behindMs: Long? = null,
    ): Boolean = withContext(Dispatchers.IO) {
        if (presencePingUrl.isBlank()) return@withContext false
        runCatching {
            val sep = if (presencePingUrl.contains("?")) "&" else "?"
            val fullUrl = buildString {
                append(presencePingUrl)
                append(sep)
                append("cid=")
                append(java.net.URLEncoder.encode(clientId, "UTF-8"))
                if (stop) append("&stop=1")
                if (seq != null) append("&seq=").append(seq)
                if (!stop && behindMs != null) append("&behindMs=").append(behindMs.coerceAtLeast(0L))
            }
            val conn = (URL(fullUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = 14_000
                doOutput = false
                appSecret.trim().takeIf { it.isNotEmpty() }?.let { setRequestProperty("X-App-Secret", it) }
            }
            try {
                val code = conn.responseCode
                captureBuildHeaders(conn)
                code in 200..299
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(false)
    }

    /**
     * Fetches live ABAIR daily quota from the local server's /api/abair/status endpoint
     * (15s cached on server; key stays strictly on backend).
     */
    suspend fun fetchAbairStatus(
        statusUrl: String,
        appSecret: String = "",
    ): Result<AbairStatusResponse> = withContext(Dispatchers.IO) {
        runCatching {
            val conn = (URL(statusUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12_000
                readTimeout = 15_000
                setRequestProperty("Accept", "application/json")
                appSecret.trim().takeIf { it.isNotEmpty() }?.let { setRequestProperty("X-App-Secret", it) }
            }
            try {
                val code = conn.responseCode
                val (hdrServerBuild, hdrPublisherBuild) = captureBuildHeaders(conn)
                if (code == HttpURLConnection.HTTP_UNAUTHORIZED) {
                    throw AppSecretUnauthorizedException("Unauthorized (check App Secret)")
                }
                if (code == 429 || code == 402) {
                    val errBody = readErrorSnippet(conn)
                    val nowMs = System.currentTimeMillis()
                    val obj = runCatching { JSONObject(errBody) }.getOrNull()
                    val srv = obj?.optString("serverBuild", "")?.trim()?.takeIf { it.isNotEmpty() } ?: hdrServerBuild
                    val pub = obj?.optString("publisherBuild", "")?.trim()?.takeIf { it.isNotEmpty() } ?: hdrPublisherBuild
                    if (srv != null) lastServerBuild = srv
                    if (pub != null) lastPublisherBuild = pub
                    val parsed = obj?.let { runCatching { parseAbairQuotaObject(it, nowMs) }.getOrNull() }
                    val quota = parsed ?: AbairQuota(
                        status = "exhausted",
                        spent = 100_000L,
                        cap = 100_000L,
                        left = 0L,
                        leftMinutesEst = 0,
                        updatedAtMs = nowMs,
                    )
                    return@runCatching AbairStatusResponse(
                        quota = quota,
                        serverBuild = srv,
                        publisherBuild = pub,
                    )
                }
                if (code !in 200..299) {
                    val errBody = readErrorSnippet(conn)
                    if (code == 403 && Regex("quota|daily.?cap|token.?limit|exhausted|limit", RegexOption.IGNORE_CASE).containsMatchIn(errBody)) {
                        return@runCatching AbairStatusResponse(
                            quota = AbairQuota(
                                status = "exhausted",
                                spent = 100_000L,
                                cap = 100_000L,
                                left = 0L,
                                leftMinutesEst = 0,
                                updatedAtMs = System.currentTimeMillis(),
                            ),
                            serverBuild = hdrServerBuild,
                            publisherBuild = hdrPublisherBuild,
                        )
                    }
                    val errMsg = runCatching { JSONObject(errBody).optString("error", "").trim() }.getOrDefault("")
                    throw IllegalStateException(errMsg.ifEmpty { "ABAIR status HTTP $code" })
                }
                val raw = conn.inputStream.use { readBoundedText(it, MAX_API_JSON_BYTES) }
                val obj = JSONObject(raw)
                val srv = obj.optString("serverBuild", "").trim().takeIf { it.isNotEmpty() } ?: hdrServerBuild
                val pub = obj.optString("publisherBuild", "").trim().takeIf { it.isNotEmpty() } ?: hdrPublisherBuild
                if (srv != null) lastServerBuild = srv
                if (pub != null) lastPublisherBuild = pub
                AbairStatusResponse(
                    quota = parseAbairQuotaObject(obj, System.currentTimeMillis()),
                    serverBuild = srv,
                    publisherBuild = pub,
                )
            } finally {
                conn.disconnect()
            }
        }
    }

    /**
     * Fetches a concise contextual English translation for a tapped Irish word from the server.
     * Results are cached in memory per (word, sentence) so repeat taps are instant (0 API calls).
     */
    suspend fun translateWord(
        translateUrl: String,
        word: String,
        root: String,
        contextGa: String,
        contextEn: String,
        appSecret: String = "",
    ): Result<WordTranslationResult> = withContext(Dispatchers.IO) {
        val cacheKey = "${word.lowercase()}::${contextGa.take(90)}"
        synchronized(wordCache) {
            wordCache[cacheKey]?.let { return@withContext Result.success(it) }
        }
        runCatching {
            val payload = JSONObject().apply {
                put("word", word)
                put("root", root)
                put("contextGa", contextGa)
                put("contextEn", contextEn)
            }.toString()
            var lastErr: Exception? = null
            for (attempt in 0..1) {
                val conn = (URL(translateUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 10_000
                    readTimeout = 15_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("Accept", "application/json")
                    appSecret.trim().takeIf { it.isNotEmpty() }?.let { setRequestProperty("X-App-Secret", it) }
                }
                try {
                    conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                    val code = conn.responseCode
                    captureBuildHeaders(conn)
                    if (code == HttpURLConnection.HTTP_UNAUTHORIZED) {
                        throw AppSecretUnauthorizedException("Unauthorized (check server App Secret)")
                    }
                    if ((code == 502 || code == 503) && attempt == 0) {
                        delay(2_500L)
                        continue
                    }
                    if (code !in 200..299) {
                        throw IllegalStateException("Word lookup HTTP $code")
                    }
                    val raw = conn.inputStream.use { readBoundedText(it, MAX_API_JSON_BYTES) }
                    val obj = JSONObject(raw)
                    val result = WordTranslationResult(
                        meaning = obj.optString("meaning", "").trim(),
                        lemma = obj.optString("lemma", "").trim(),
                        partOfSpeech = obj.optString("partOfSpeech", "").trim(),
                        note = obj.optString("note", "").trim(),
                    )
                    if (result.meaning.isNotBlank()) {
                        synchronized(wordCache) {
                            wordCache[cacheKey] = result
                            if (wordCache.size > 200) {
                                val oldest = wordCache.keys.firstOrNull()
                                if (oldest != null) wordCache.remove(oldest)
                            }
                        }
                    }
                    return@runCatching result
                } catch (e: AppSecretUnauthorizedException) {
                    throw e
                } catch (e: Exception) {
                    lastErr = e
                    if (attempt == 0 && e is IOException) {
                        delay(2_000L)
                        continue
                    }
                    throw e
                } finally {
                    conn.disconnect()
                }
            }
            throw (lastErr ?: IllegalStateException("Word lookup failed"))
        }
    }

    /**
     * Looks up cached pre-roll ad subtitle candidates by Triton ad_id / TLEN (plus recent fallback
     * entries) so Android can verify an exact ADTS fingerprint match and sync to +/-23ms.
     */
    suspend fun lookupAdSubtitles(
        lookupUrl: String,
        adId: String,
        tlenMs: Long,
        appSecret: String = "",
        hitCacheKey: String = "",
    ): Result<List<AdSubtitleEntry>> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = JSONObject().apply {
                put("adId", adId)
                put("tlenMs", tlenMs)
                if (hitCacheKey.isNotBlank()) put("hitCacheKey", hitCacheKey)
            }.toString()
            val conn = (URL(lookupUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8_000
                readTimeout = 12_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Accept", "application/json")
                appSecret.trim().takeIf { it.isNotEmpty() }?.let { setRequestProperty("X-App-Secret", it) }
            }
            try {
                conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                captureBuildHeaders(conn)
                if (code !in 200..299) {
                    throw IllegalStateException("Ad lookup HTTP $code")
                }
                val raw = conn.inputStream.use { readBoundedText(it, MAX_API_JSON_BYTES) }
                val root = JSONObject(raw)
                val arr = root.optJSONArray("candidates")
                buildList {
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            arr.optJSONObject(i)?.let { obj ->
                                parseAdEntryJson(obj)?.let { add(it) }
                            }
                        }
                    }
                }
            } finally {
                conn.disconnect()
            }
        }
    }

    private fun parseAdEntryJson(obj: JSONObject): AdSubtitleEntry? {
        val cacheKey = obj.optString("cacheKey", "").trim()
        if (cacheKey.isEmpty()) return null
        val fpArr = obj.optJSONArray("fingerprints")
        val fingerprints = buildList {
            if (fpArr != null) {
                for (f in 0 until fpArr.length()) {
                    val pair = fpArr.optJSONArray(f) ?: continue
                    if (pair.length() < 2) continue
                    val offsetMs = pair.optInt(0, -1)
                    val hashHex = pair.optString(1, "").trim()
                    val hash64 = hashHex.toULongOrNull(16)?.toLong()
                    if (offsetMs >= 0 && hash64 != null) {
                        add(AudioFingerprint(offsetMs = offsetMs, hash64 = hash64))
                    }
                }
            }
        }
        val cuesArr = obj.optJSONArray("cues")
        val cues = buildList {
            if (cuesArr != null) {
                for (c in 0 until cuesArr.length()) {
                    val cObj = cuesArr.optJSONObject(c) ?: continue
                    val ga = cObj.optString("ga", "").trim()
                    if (ga.isEmpty()) continue
                    val startMs = cObj.optLong("startMs", 0L).coerceAtLeast(0L)
                    val endMs = cObj.optLong("endMs", startMs + 10_000L).coerceAtLeast(startMs + 250L)
                    val speechStartMs = cObj.optLong("speechStartMs", startMs).coerceIn(startMs, endMs)
                    val speechEndMs = cObj.optLong("speechEndMs", endMs).coerceIn(speechStartMs, endMs)
                    val notesArr = cObj.optJSONArray("notes")
                    val notes = buildList {
                        if (notesArr != null) {
                            for (n in 0 until notesArr.length()) {
                                val str = notesArr.optString(n, "").trim()
                                if (str.isNotEmpty()) add(str)
                            }
                        }
                    }
                    add(
                        AdSubtitleCue(
                            id = cObj.optInt("id", c + 1),
                            startMs = startMs,
                            endMs = endMs,
                            speechStartMs = speechStartMs,
                            speechEndMs = speechEndMs,
                            ga = ga,
                            en = cObj.optString("en", "").trim(),
                            notes = notes,
                        )
                    )
                }
            }
        }
        val adIdsArr = obj.optJSONArray("adIds")
        val adIds = buildList {
            if (adIdsArr != null) {
                for (i in 0 until adIdsArr.length()) {
                    val s = adIdsArr.optString(i, "").trim()
                    if (s.isNotEmpty()) add(s)
                }
            }
        }
        return AdSubtitleEntry(
            cacheKey = cacheKey,
            adId = obj.optString("adId", "").trim(),
            adIds = adIds,
            tlenMs = obj.optLong("tlenMs", 0L),
            durationMs = obj.optLong("durationMs", 0L),
            status = obj.optString("status", "non_irish").trim(),
            category = obj.optString("category", "").trim(),
            fingerprints = fingerprints,
            cues = cues,
        )
    }

    private fun readErrorSnippet(conn: HttpURLConnection): String {
        return runCatching {
            conn.errorStream?.use { readBoundedText(it, MAX_ERROR_SNIPPET_BYTES) }?.take(300) ?: ""
        }.getOrDefault("")
    }

    private fun parseAbairQuotaObject(
        obj: JSONObject,
        fallbackUpdatedAtMs: Long = 0L,
    ): AbairQuota {
        val spent = obj.optLong(
            "spent",
            obj.optLong("tokens_spent_today", obj.optLong("tokensSpentToday", 0L)),
        )
        val cap = obj.optLong(
            "cap",
            obj.optLong("daily_cap", obj.optLong("dailyCap", 100_000L)),
        )
        val left = when {
            obj.has("left") -> obj.optLong("left", (cap - spent).coerceAtLeast(0L))
            obj.has("tokens_left") -> obj.optLong("tokens_left", (cap - spent).coerceAtLeast(0L))
            else -> (cap - spent).coerceAtLeast(0L)
        }
        val leftMin = if (obj.has("leftMinutesEst")) obj.optInt("leftMinutesEst", 0)
        else (left / (33L * 60L)).toInt()
        val tier = obj.optString("tier", obj.optString("type", "BASIC")).uppercase()
        val status = obj.optString("status", "active")
        val updatedAtMs = obj.optLong("updatedAtMs", fallbackUpdatedAtMs)
            .let { if (it > 0L) it else fallbackUpdatedAtMs }
        return AbairQuota(
            tier = tier,
            status = status,
            spent = spent,
            cap = cap,
            left = left,
            leftMinutesEst = leftMin,
            updatedAtMs = updatedAtMs,
        )
    }

    private fun parseFeedJson(
        raw: String,
        headerServerBuild: String? = null,
        headerPublisherBuild: String? = null,
    ): SubtitlesFeed {
        val root = JSONObject(raw)
        val segArray = root.optJSONArray("segments")
        val segments = buildList {
            if (segArray != null) {
                for (i in 0 until segArray.length()) {
                    val obj = segArray.optJSONObject(i) ?: continue
                    val notesArr = obj.optJSONArray("notes")
                    val notes = buildList {
                        if (notesArr != null) {
                            for (n in 0 until notesArr.length()) {
                                val str = notesArr.optString(n, "").trim()
                                if (str.isNotEmpty()) add(str)
                            }
                        }
                    }
                    val fpArr = obj.optJSONArray("fp")
                    val fingerprints = buildList {
                        if (fpArr != null) {
                            for (f in 0 until fpArr.length()) {
                                val pair = fpArr.optJSONArray(f) ?: continue
                                if (pair.length() < 2) continue
                                val offsetMs = pair.optInt(0, -1)
                                val hashHex = pair.optString(1, "").trim()
                                val hash64 = hashHex.toULongOrNull(16)?.toLong()
                                if (offsetMs >= 0 && hash64 != null) {
                                    add(AudioFingerprint(offsetMs = offsetMs, hash64 = hash64))
                                }
                            }
                        }
                    }
                    val wtArr = obj.optJSONArray("wt")
                    val wordTimingsRelMs = if (wtArr != null && wtArr.length() >= 2 && wtArr.length() % 2 == 0 && wtArr.length() <= 512) {
                        buildList(wtArr.length()) {
                            var ok = true
                            for (w in 0 until wtArr.length()) {
                                val v = wtArr.optInt(w, -1)
                                if (v < 0) {
                                    ok = false
                                    break
                                }
                                add(v)
                            }
                            if (!ok) clear()
                        }
                    } else {
                        emptyList()
                    }
                    val stArr = obj.optJSONArray("st")
                    val speakerTurns = if (stArr != null && stArr.length() >= 2 && stArr.length() <= 16) {
                        buildList(stArr.length()) {
                            for (t in 0 until stArr.length()) {
                                val pair = stArr.optJSONArray(t) ?: continue
                                if (pair.length() < 2) continue
                                val wIdx = pair.optInt(0, -1)
                                val sp = pair.optInt(1, -1)
                                if (wIdx >= 0 && sp >= 0) {
                                    add(SpeakerTurn(wordIndex = wIdx, speaker = sp))
                                }
                            }
                        }
                    } else {
                        emptyList()
                    }
                    val startUtcMs = obj.optLong("startUtcMs", 0L)
                    val endUtcMs = obj.optLong("endUtcMs", 0L)
                    val speechStartUtcMs = obj.optLong("speechStartUtcMs", startUtcMs)
                        .coerceIn(startUtcMs, maxOf(startUtcMs, endUtcMs))
                    val speechEndUtcMs = obj.optLong("speechEndUtcMs", endUtcMs)
                        .coerceIn(speechStartUtcMs, maxOf(speechStartUtcMs, endUtcMs))
                    add(
                        SubtitleSegment(
                            id = obj.optInt("id", i + 1),
                            seq = obj.optInt("seq", i),
                            startUtcMs = startUtcMs,
                            endUtcMs = endUtcMs,
                            speechStartUtcMs = speechStartUtcMs,
                            speechEndUtcMs = speechEndUtcMs,
                            isMusic = obj.optBoolean("isMusic", false),
                            isAd = obj.optBoolean("isAd", false),
                            ga = obj.optString("ga", "").trim(),
                            en = obj.optString("en", "").trim(),
                            notes = notes,
                            fingerprints = fingerprints,
                            audioEnvelopeB64 = obj.optString("env", "").trim(),
                            wordTimingsRelMs = wordTimingsRelMs,
                            speakerTurns = speakerTurns,
                        )
                    )
                }
            }
        }
        val feedUpdatedAtMs = root.optLong("updatedAtMs", 0L)
        val quotaObj = root.optJSONObject("abairQuota")
        val jsonPublisherBuild = root.optString("publisherBuild", "").trim().takeIf { it.isNotEmpty() }
        return SubtitlesFeed(
            version = root.optInt("version", 1),
            station = root.optString("station", "RTÉ Raidió na Gaeltachta"),
            streamUrl = root.optString("streamUrl", "https://www.rte.ie/manifests/rnag.m3u8"),
            attribution = root.optString(
                "attribution",
                "Irish ASR powered by ABAIR (abair.ie, Trinity College Dublin)"
            ),
            updatedAtMs = feedUpdatedAtMs,
            chunkDurationSec = root.optInt("chunkDurationSec", 10),
            statusMsg = root.optString("statusMsg", ""),
            abairQuota = quotaObj?.let { parseAbairQuotaObject(it, fallbackUpdatedAtMs = feedUpdatedAtMs) },
            serverBuild = headerServerBuild,
            publisherBuild = headerPublisherBuild ?: jsonPublisherBuild,
            segments = segments,
        )
    }

    companion object {
        private const val MAX_FEED_BYTES = 4 * 1024 * 1024
        private const val MAX_API_JSON_BYTES = 512 * 1024
        private const val MAX_ERROR_SNIPPET_BYTES = 8 * 1024
    }
}
