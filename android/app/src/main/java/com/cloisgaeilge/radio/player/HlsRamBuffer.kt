package com.cloisgaeilge.radio.player

import android.net.Uri
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import com.cloisgaeilge.radio.BuildConfig
import com.cloisgaeilge.radio.data.AdSubtitleEntry
import com.cloisgaeilge.radio.data.BufferedAdRunInfo
import com.cloisgaeilge.radio.data.MatchedAdSubtitles
import com.cloisgaeilge.radio.data.SubtitleSegment
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class BufferedSegmentMeta(
    val localSeq: Long,
    val startUtcMs: Long,
    val endUtcMs: Long,
    val durationMs: Long,
    val durationUs: Long,
    val mediaStartUs: Long,
    val isDiscontinuity: Boolean,
    val isAd: Boolean,
    val adCueId: String = "",
    val adId: String = "",
    val adTlenMs: Long = 0L,
)

data class CalibrationStatus(
    val offsetMs: Long? = null,
    val hits: Int = 0,
    val isLocked: Boolean = false,
    val source: String = "",
)

private data class AdtsFrameSpan(
    val frameStart: Int,
    val payloadStart: Int,
    val frameEnd: Int,
)

private class ParsedAacSegment(
    val id3End: Int,
    val privPayloadOffset: Int,
    val rawPrivMs: Long?,
    val hasAdTag: Boolean,
    val adCueId: String,
    val adId: String,
    val adTlenMs: Long?,
    val sampleRate: Int,
    val frames: List<AdtsFrameSpan>,
    val durationUs: Long,
    val frameIdxByHash: HashMap<Long, Int>,
    val offsetMsByHash: HashMap<Long, Int>,
    val tailHash64: Long?,
    val tailEndOffsetFrames: Int,
)

private class BufferedSegment(
    val localSeq: Long,
    val upstreamSessionId: Long,
    val clockRunId: Long,
    val upstreamSeq: Long,
    val rawStartUtcMs: Long,
    val rawEndUtcMs: Long,
    var startUtcMs: Long,
    var endUtcMs: Long,
    var directlyCalibrated: Boolean = false,
    val durationUs: Long,
    val mediaStartUs: Long,
    var isDiscontinuity: Boolean,
    val isAd: Boolean,
    val id3End: Int,
    val rawPrivMs: Long?,
    val adCueId: String,
    val adId: String,
    val adTlenMs: Long,
    val startedAtAdBeginning: Boolean,
    val bytes: ByteArray,
    val offsetMsByHash: Map<Long, Int>,
    val tailHash64: Long?,
    val tailEndOffsetFrames: Int,
    @Volatile var envelopeBins: ByteArray? = null,
) {
    val durationMs: Long
        get() = (durationUs + 500L) / 1_000L
}

private data class UpstreamPlaylistItem(
    val seq: Long,
    val url: String,
    val durationUs: Long,
    val startUtcMs: Long,
    val endUtcMs: Long,
    val isAdTitle: Boolean,
    val isDiscontinuity: Boolean,
)

private data class SessionCalibration(
    val offsetMs: Long,
    val consensusHits: Int,
    val source: String = "adts",
)

/**
 * Volatile, RAM-only rolling HLS segment ring buffer (~170s total: ~2 min scrub-back + ~24s
 * live-edge offset + ~26s cushion, ~2.7 MB). Never writes audio to disk, exposes no export API, and clears
 * immediately on stop/release. Serves an in-process `memhls://` DataSource directly to Media3
 * HlsMediaSource with a strictly monotonic media clock (rewriting ID3 PRIV timestamps and emitting
 * microsecond-exact EXTINF) and ADTS 4-frame fingerprinting to lock broadcast UTC to +/-23ms across
 * pauses and reconnects.
 */
@OptIn(UnstableApi::class)
class HlsRamBuffer(
    private val maxBufferDurationMs: Long = DEFAULT_MAX_BUFFER_MS,
) {
    private val maxBufferDurationUs: Long = maxBufferDurationMs * 1_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // Lock hierarchy (never invert): lifecycleLock -> upstreamLock -> lock
    private val lifecycleLock = Any()
    private val upstreamLock = Any()
    private val lock = Object()
    private val activeHttpConn = AtomicReference<HttpURLConnection?>(null)

    private val segments = ArrayDeque<BufferedSegment>()
    private val byLocalSeq = HashMap<Long, BufferedSegment>()
    private val recentlyEvictedMeta = LinkedHashMap<Long, BufferedSegmentMeta>()
    private val calibratedOffsetByRun = HashMap<Long, SessionCalibration>()
    private val lastAdtsHitElapsedByRun = HashMap<Long, Long>()
    private var lastCalibrationStatus: CalibrationStatus = CalibrationStatus()
    @Volatile
    private var envelopeCalJob: Job? = null
    private var lastEnvelopeAttemptElapsedMs: Long = 0L
    private var lastLoggedCalibrationKey: String = ""
    private var totalDurationUs: Long = 0L
    private var cumulativeMediaUs: Long = 0L
    private var nextLocalSeq: Long = 1L
    private var currentClockRunId: Long = 0L
    private var discontinuitySequence: Long = 0L

    @Volatile
    private var active: Boolean = false

    @Volatile
    private var ingesting: Boolean = false

    @Volatile
    private var masterUrl: String = ""

    @Volatile
    private var lastNonAdEndElapsedMs: Long = 0L

    @Volatile
    private var lastFetchError: String? = null

    private var pollJob: Job? = null
    private val pollerGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    private var pausedAtElapsedMs: Long = 0L
    @Volatile
    private var pausedBuffering: Boolean = false
    @Volatile
    private var pauseAnchorUtcMs: Long = 0L
    @Volatile
    private var pauseBufferStartedElapsedMs: Long = 0L
    @Volatile
    private var pauseBufferCapped: Boolean = false
    private var childPlaylistUrl: String = ""
    private var currentUpstreamSessionId: Long = 0L
    private var lastUpstreamSeq: Long = -1L
    private val knownUpstreamStartBySeq = LinkedHashMap<Long, Long>()
    private var lastUpstreamClockSeq: Long = -1L
    private var lastUpstreamClockEndUtcMs: Long = Long.MIN_VALUE
    private var activeUpstreamAdKey: String = ""
    private var activeUpstreamAdEndPtsMs: Long? = null
    private var activeUpstreamAdSegsSeen: Int = 0
    private var activeUpstreamAdMaxSegs: Int = 4
    private var hasSeenSegmentInSession: Boolean = false
    private val expiredUpstreamAdKeys = HashSet<String>()
    @Volatile
    private var sessionDiscontinuityPending: Boolean = false
    @Volatile
    private var trimToLiveEdgeOnNextBatch: Boolean = false
    private var initialBatchReady: Boolean = false
    private var awaitingFreshBatch: Boolean = false

    val dataSourceFactory: DataSource.Factory = DataSource.Factory { RamHlsDataSource() }

    private fun abortActiveHttpConnection() {
        runCatching { activeHttpConn.getAndSet(null)?.disconnect() }
    }

    fun startFresh(streamUrl: String) {
        synchronized(lifecycleLock) {
            stopAndClearLocked()
            masterUrl = streamUrl
            active = true
            ingesting = true
            lastFetchError = null
            startPollerLocked()
        }
    }

    fun pauseIngestion() {
        synchronized(lifecycleLock) {
            pauseIngestionLocked()
        }
    }

    private fun pauseIngestionFromPoller(expectedGen: Long) {
        synchronized(lifecycleLock) {
            if (pollerGeneration.get() != expectedGen) return
            pauseBufferCapped = true
            pauseIngestionLocked()
        }
    }

    private fun pauseIngestionLocked() {
        pollerGeneration.incrementAndGet()
        ingesting = false
        pausedBuffering = false
        pauseAnchorUtcMs = 0L
        pauseBufferStartedElapsedMs = 0L
        if (pausedAtElapsedMs == 0L) {
            pausedAtElapsedMs = SystemClock.elapsedRealtime()
        }
        pollJob?.cancel()
        pollJob = null
        abortActiveHttpConnection()
        envelopeCalJob?.cancel()
        envelopeCalJob = null
        trimToLiveEdgeOnNextBatch = false
        synchronized(lock) {
            lastEnvelopeAttemptElapsedMs = 0L
            lastLoggedCalibrationKey = ""
            awaitingFreshBatch = false
            lock.notifyAll()
        }
    }

    /**
     * Keeps ingesting RTÉ HLS segments directly into volatile RAM while playback is paused
     * (0 server requests, 0 ABAIR/Gemini tokens) until the paused playback position reaches
     * the -2m back edge of the rolling buffer, then stops automatically without evicting the
     * paused position.
     */
    fun enterPausedBuffering(anchorUtcMs: Long) {
        synchronized(lifecycleLock) {
            if (!active || !hasBufferedAudio()) {
                pauseIngestionLocked()
                return
            }
            pausedBuffering = true
            pauseAnchorUtcMs = anchorUtcMs
            pauseBufferCapped = false
            if (pauseBufferStartedElapsedMs == 0L) {
                pauseBufferStartedElapsedMs = SystemClock.elapsedRealtime()
            }
            val alreadyAtLimit = synchronized(lock) { shouldStopPausedBufferingLocked() }
            if (alreadyAtLimit) {
                pauseBufferCapped = true
                pauseIngestionLocked()
                return
            }
            ingesting = true
            if (pollJob == null || pollJob?.isActive != true) {
                startPollerLocked()
            }
        }
    }

    fun exitPausedBuffering() {
        synchronized(lifecycleLock) {
            pausedBuffering = false
            pauseAnchorUtcMs = 0L
            pauseBufferStartedElapsedMs = 0L
            pauseBufferCapped = false
            pausedAtElapsedMs = 0L
        }
    }

    fun isPausedBufferingActive(): Boolean = synchronized(lifecycleLock) {
        active && ingesting && pausedBuffering && !pauseBufferCapped && pollJob?.isActive == true
    }

    fun isActivelyIngesting(): Boolean = active && ingesting && !pauseBufferCapped

    fun isPausedBeyondBuffer(): Boolean = pauseBufferCapped

    private fun shouldStopPausedBufferingLocked(incomingDurUs: Long = 0L): Boolean {
        if (!pausedBuffering) return false
        val startedAt = pauseBufferStartedElapsedMs
        if (startedAt > 0L && SystemClock.elapsedRealtime() - startedAt >= PAUSE_BUFFER_MAX_WALL_MS) {
            return true
        }
        val anchor = pauseAnchorUtcMs
        if (anchor > 0L) {
            val newestBroadcastEnd = segments.lastOrNull { !it.isAd }?.endUtcMs ?: 0L
            if (
                newestBroadcastEnd > 0L &&
                newestBroadcastEnd - anchor >= RnagHlsPlayer.DEFAULT_LIVE_OFFSET_MS + PAUSE_BUFFER_LIMIT_MS
            ) {
                return true
            }
            if (
                totalDurationUs + incomingDurUs > maxBufferDurationUs &&
                segments.size > MIN_RETAINED_SEGMENTS
            ) {
                // Never evict closer than PAUSE_ANCHOR_CUSHION_MS to ExoPlayer's paused segment
                val nextFirst = segments.elementAtOrNull(1)
                if (nextFirst != null && !nextFirst.isAd && nextFirst.startUtcMs + PAUSE_ANCHOR_CUSHION_MS > anchor) {
                    return true
                }
            }
        }
        return false
    }

    fun resumeIngestion(streamUrl: String, waitForFreshBatch: Boolean = false) {
        synchronized(lifecycleLock) {
            if (!active) {
                stopAndClearLocked()
                masterUrl = streamUrl
                active = true
                ingesting = true
                lastFetchError = null
                startPollerLocked()
                return
            }
            pausedBuffering = false
            pauseAnchorUtcMs = 0L
            pauseBufferStartedElapsedMs = 0L
            pauseBufferCapped = false
            if (streamUrl.isNotBlank()) {
                masterUrl = streamUrl
            }
            val hasExisting = synchronized(lock) { segments.isNotEmpty() }
            if (ingesting && pollJob?.isActive == true) {
                if (waitForFreshBatch && hasExisting) {
                    val (_, bufEnd) = getBufferWindowUtcMs()
                    val estEdge = getEstimatedLiveEdgeUtcMs()
                    if (bufEnd <= 0L || (estEdge - bufEnd) > 12_000L) {
                        synchronized(lock) {
                            awaitingFreshBatch = true
                        }
                        startPollerLocked()
                    }
                }
                return
            }
            val pausedForMs = if (pausedAtElapsedMs > 0L) {
                SystemClock.elapsedRealtime() - pausedAtElapsedMs
            } else {
                Long.MAX_VALUE
            }
            pausedAtElapsedMs = 0L

            val canReuseExistingSession = synchronized(upstreamLock) {
                childPlaylistUrl.isNotBlank() &&
                    lastUpstreamSeq >= 0L &&
                    pausedForMs < PAUSE_KEEP_SESSION_MS
            }

            if (!canReuseExistingSession) {
                // Long pause or expired session: open a fresh Triton session with ground-truth PDT
                resetUpstreamSessionState(markDiscontinuity = hasExisting)
                trimToLiveEdgeOnNextBatch = hasExisting && (waitForFreshBatch || pausedForMs >= PAUSE_KEEP_SESSION_MS)
            } else {
                trimToLiveEdgeOnNextBatch = false
            }

            synchronized(lock) {
                if (hasExisting && !waitForFreshBatch) {
                    initialBatchReady = true
                }
                awaitingFreshBatch = waitForFreshBatch && hasExisting
            }
            ingesting = true
            lastFetchError = null
            startPollerLocked()
        }
    }

    private fun resetUpstreamAdTrackerLocked() {
        activeUpstreamAdKey = ""
        activeUpstreamAdEndPtsMs = null
        activeUpstreamAdSegsSeen = 0
        activeUpstreamAdMaxSegs = 4
        hasSeenSegmentInSession = false
        expiredUpstreamAdKeys.clear()
    }

    private fun resolveActiveAd(parsed: ParsedAacSegment): Boolean = synchronized(upstreamLock) {
        val isFirst = !hasSeenSegmentInSession
        hasSeenSegmentInSession = true
        if (!parsed.hasAdTag) {
            if (activeUpstreamAdKey.isNotEmpty()) {
                expiredUpstreamAdKeys.add(activeUpstreamAdKey)
                activeUpstreamAdKey = ""
                activeUpstreamAdEndPtsMs = null
            }
            return@synchronized false
        }
        val adKey = parsed.adCueId.ifBlank { parsed.adId }.ifBlank { "default_ad" }
        if (expiredUpstreamAdKeys.contains(adKey)) {
            return@synchronized false
        }
        val durationMs = (parsed.adTlenMs ?: DEFAULT_AD_DURATION_MS).coerceIn(10_000L, 90_000L)
        val ptsMs = parsed.rawPrivMs
        val segDurMs = (parsed.durationUs / 1_000L).coerceAtLeast(1_000L)
        if (adKey != activeUpstreamAdKey) {
            if (activeUpstreamAdKey.isNotEmpty()) {
                expiredUpstreamAdKeys.add(activeUpstreamAdKey)
            }
            activeUpstreamAdKey = adKey
            activeUpstreamAdSegsSeen = 1
            activeUpstreamAdMaxSegs = ((durationMs + segDurMs / 2L) / segDurMs).toInt().coerceAtLeast(1)
            activeUpstreamAdEndPtsMs = if (ptsMs != null) {
                val elapsedIntoFirst = if (isFirst && ptsMs in 0L until durationMs) ptsMs else 0L
                (ptsMs - elapsedIntoFirst) + durationMs
            } else {
                null
            }
            return@synchronized true
        }
        activeUpstreamAdSegsSeen++
        val expiredByPts = ptsMs != null &&
            activeUpstreamAdEndPtsMs != null &&
            ptsMs >= activeUpstreamAdEndPtsMs!! - AD_END_TOLERANCE_MS
        val expiredByCount = activeUpstreamAdEndPtsMs == null && activeUpstreamAdSegsSeen > activeUpstreamAdMaxSegs
        if (expiredByPts || expiredByCount) {
            expiredUpstreamAdKeys.add(adKey)
            activeUpstreamAdKey = ""
            activeUpstreamAdEndPtsMs = null
            return@synchronized false
        }
        true
    }

    private fun resetUpstreamSessionState(markDiscontinuity: Boolean) = synchronized(upstreamLock) {
        childPlaylistUrl = ""
        lastUpstreamSeq = -1L
        knownUpstreamStartBySeq.clear()
        lastUpstreamClockSeq = -1L
        lastUpstreamClockEndUtcMs = Long.MIN_VALUE
        resetUpstreamAdTrackerLocked()
        if (markDiscontinuity) {
            sessionDiscontinuityPending = true
        }
    }

    fun stopAndClear() {
        synchronized(lifecycleLock) {
            stopAndClearLocked()
        }
    }

    private fun stopAndClearLocked() {
        pollerGeneration.incrementAndGet()
        active = false
        ingesting = false
        pausedAtElapsedMs = 0L
        pausedBuffering = false
        pauseAnchorUtcMs = 0L
        pauseBufferStartedElapsedMs = 0L
        pauseBufferCapped = false
        pollJob?.cancel()
        pollJob = null
        abortActiveHttpConnection()
        envelopeCalJob?.cancel()
        envelopeCalJob = null
        synchronized(upstreamLock) {
            childPlaylistUrl = ""
            currentUpstreamSessionId = 0L
            lastUpstreamSeq = -1L
            knownUpstreamStartBySeq.clear()
            lastUpstreamClockSeq = -1L
            lastUpstreamClockEndUtcMs = Long.MIN_VALUE
            resetUpstreamAdTrackerLocked()
        }
        sessionDiscontinuityPending = false
        trimToLiveEdgeOnNextBatch = false
        lastFetchError = null
        synchronized(lock) {
            lastEnvelopeAttemptElapsedMs = 0L
            lastLoggedCalibrationKey = ""
            initialBatchReady = false
            awaitingFreshBatch = false
            lastNonAdEndElapsedMs = 0L
            segments.clear()
            byLocalSeq.clear()
            recentlyEvictedMeta.clear()
            calibratedOffsetByRun.clear()
            lastAdtsHitElapsedByRun.clear()
            lastCalibrationStatus = CalibrationStatus()
            totalDurationUs = 0L
            cumulativeMediaUs = 0L
            nextLocalSeq = 1L
            currentClockRunId = 0L
            discontinuitySequence = 0L
            lock.notifyAll()
        }
    }

    fun release() {
        stopAndClear()
        scope.cancel()
    }

    fun hasBufferedAudio(): Boolean = synchronized(lock) { segments.isNotEmpty() }

    fun getBufferWindowUtcMs(): Pair<Long, Long> = synchronized(lock) {
        val first = segments.firstOrNull { !it.isAd } ?: return 0L to 0L
        val last = segments.lastOrNull { !it.isAd } ?: return 0L to 0L
        first.startUtcMs to last.endUtcMs
    }

    fun getEstimatedLiveEdgeUtcMs(): Long = synchronized(lock) {
        val last = segments.lastOrNull { !it.isAd } ?: return 0L
        val elapsedSinceEdgeMs = if (lastNonAdEndElapsedMs > 0L) {
            (SystemClock.elapsedRealtime() - lastNonAdEndElapsedMs).coerceAtLeast(0L)
        } else {
            0L
        }
        last.endUtcMs + elapsedSinceEdgeMs
    }

    fun getBufferedDurationMs(): Long = synchronized(lock) { totalDurationUs / 1_000L }

    fun getCalibrationStatus(): CalibrationStatus = synchronized(lock) { lastCalibrationStatus }

    fun getDiscontinuityGaps(): List<Pair<Long, Long>> = synchronized(lock) {
        if (segments.size < 2) return emptyList()
        val gaps = mutableListOf<Pair<Long, Long>>()
        var prevBroadcast: BufferedSegment? = null
        for (cur in segments) {
            if (cur.isAd) continue
            val prev = prevBroadcast
            if (prev != null && cur.startUtcMs > prev.endUtcMs + DISCONTINUITY_GAP_MS) {
                gaps.add(prev.endUtcMs to cur.startUtcMs)
            }
            prevBroadcast = cur
        }
        gaps
    }

    private fun BufferedSegment.toMeta(): BufferedSegmentMeta = BufferedSegmentMeta(
        localSeq = localSeq,
        startUtcMs = startUtcMs,
        endUtcMs = endUtcMs,
        durationMs = durationMs,
        durationUs = durationUs,
        mediaStartUs = mediaStartUs,
        isDiscontinuity = isDiscontinuity,
        isAd = isAd,
        adCueId = adCueId,
        adId = adId,
        adTlenMs = adTlenMs,
    )

    fun getSegmentMeta(localSeq: Long): BufferedSegmentMeta? = synchronized(lock) {
        byLocalSeq[localSeq]?.toMeta()
    }

    /**
     * Resolves metadata for a currently playing segment even if its raw audio bytes were just
     * evicted from RAM while ExoPlayer finishes playing the already-decoded tail of that segment.
     */
    fun getSegmentMetaForPlayback(localSeq: Long): BufferedSegmentMeta? = synchronized(lock) {
        byLocalSeq[localSeq]?.toMeta() ?: recentlyEvictedMeta[localSeq]
    }

    fun getAllSegmentMetas(): List<BufferedSegmentMeta> = synchronized(lock) {
        segments.map { seg -> seg.toMeta() }
    }

    /**
     * Summarizes buffered pre-roll ad runs grouped by impression cueId so the client can look up
     * cached subtitles immediately and upload unseen complete ads once all segments have arrived.
     */
    fun getBufferedAdRuns(): List<BufferedAdRunInfo> = synchronized(lock) {
        if (segments.isEmpty()) return emptyList()
        val runs = LinkedHashMap<String, MutableList<Pair<Int, BufferedSegment>>>()
        segments.forEachIndexed { idx, seg ->
            if (seg.isAd && seg.adCueId.isNotEmpty()) {
                runs.getOrPut(seg.adCueId) { mutableListOf() }.add(idx to seg)
            }
        }
        if (runs.isEmpty()) return emptyList()

        val lastIdx = segments.size - 1
        runs.map { (cueId, indexedSegs) ->
            val segs = indexedSegs.map { it.second }
            val firstSeg = segs.first()
            val lastSegIdx = indexedSegs.last().first
            val endedByNextSeg = lastSegIdx < lastIdx && segments[lastSegIdx + 1].adCueId != cueId
            var contiguous = true
            for (i in 1 until segs.size) {
                val prev = segs[i - 1]
                val cur = segs[i]
                if (cur.upstreamSessionId != prev.upstreamSessionId || cur.upstreamSeq != prev.upstreamSeq + 1L) {
                    contiguous = false
                    break
                }
            }
            val totalDurationMs = segs.sumOf { it.durationUs } / 1_000L
            val tlenMs = segs.firstNotNullOfOrNull { it.adTlenMs.takeIf { t -> t > 0L } } ?: 0L
            val adId = segs.firstNotNullOfOrNull { it.adId.takeIf { id -> id.isNotEmpty() } } ?: ""
            val reachedTlen = tlenMs > 0L && totalDurationMs >= (tlenMs - 1_500L)
            val endedComplete = endedByNextSeg &&
                totalDurationMs >= 8_000L &&
                (tlenMs == 0L || totalDurationMs >= (tlenMs - 3_500L))
            val isComplete = firstSeg.startedAtAdBeginning && contiguous && (reachedTlen || endedComplete)

            BufferedAdRunInfo(
                cueId = cueId,
                adId = adId,
                tlenMs = tlenMs,
                segmentCount = segs.size,
                totalDurationMs = totalDurationMs,
                startedAtAdBeginning = firstSeg.startedAtAdBeginning,
                isComplete = isComplete,
            )
        }
    }

    /**
     * Matches server ad-cache candidates against the dense ADTS 4-frame hash index of a buffered
     * pre-roll ad run, locking exact playback origin within +/-23ms even on mid-ad starts.
     * Falls back to exact (adId, tlenMs) matching when phone and server hit different Triton
     * encoder pools whose ADTS bytes differ.
     */
    fun matchAdCandidates(
        cueId: String,
        candidates: List<AdSubtitleEntry>,
    ): MatchedAdSubtitles? = synchronized(lock) {
        if (cueId.isBlank() || candidates.isEmpty()) return null
        val runSegs = segments.filter { it.isAd && it.adCueId == cueId }
        if (runSegs.isEmpty()) return null

        val runAdId = runSegs.firstNotNullOfOrNull { it.adId.takeIf { id -> id.isNotEmpty() } } ?: ""
        val runTlenMs = runSegs.firstNotNullOfOrNull { it.adTlenMs.takeIf { t -> t > 0L } } ?: 0L
        var bestMatch: MatchedAdSubtitles? = null

        for (candidate in candidates) {
            if (candidate.fingerprints.isEmpty()) continue
            val origins = ArrayList<Long>(candidate.fingerprints.size)
            for (seg in runSegs) {
                if (seg.offsetMsByHash.isEmpty()) continue
                val segMediaStartMs = seg.mediaStartUs / 1_000L
                for (fp in candidate.fingerprints) {
                    val localOffMs = seg.offsetMsByHash[fp.hash64] ?: continue
                    origins.add(segMediaStartMs + localOffMs.toLong() - fp.offsetMs.toLong())
                }
            }
            if (origins.isEmpty()) continue
            val (originMediaMs, hits) = findConsensusOffset(origins) ?: continue
            val sameIdAndLen = runAdId.isNotEmpty() &&
                candidate.matchesAdId(runAdId) &&
                (runTlenMs == 0L || candidate.tlenMs == 0L || abs(candidate.tlenMs - runTlenMs) <= 3_500L)
            val qualified = hits >= 2 || (hits == 1 && runSegs.size == 1 && sameIdAndLen)
            if (qualified && (bestMatch == null || hits > bestMatch.hits)) {
                bestMatch = MatchedAdSubtitles(
                    cueId = cueId,
                    entry = candidate,
                    adOriginMediaMs = originMediaMs,
                    hits = hits,
                )
            }
        }
        if (bestMatch != null) return@synchronized bestMatch

        // Cross-encoder fallback: server-cached Irish ad matched by Triton adId + duration
        if (runAdId.isNotEmpty()) {
            val idMatch = candidates.firstOrNull { candidate ->
                candidate.isIrish &&
                    candidate.matchesAdId(runAdId) &&
                    (runTlenMs == 0L || candidate.tlenMs == 0L || abs(candidate.tlenMs - runTlenMs) <= 3_500L)
            }
            if (idMatch != null) {
                val firstSeg = runSegs.first()
                val effectiveTlen = if (runTlenMs > 0L) runTlenMs else idMatch.durationMs.coerceAtLeast(10_000L)
                val elapsedIntoFirstMs = when {
                    firstSeg.startedAtAdBeginning -> 0L
                    firstSeg.rawPrivMs != null && firstSeg.rawPrivMs in 0L until effectiveTlen -> firstSeg.rawPrivMs
                    else -> 0L
                }
                val originMediaMs = (firstSeg.mediaStartUs / 1_000L - elapsedIntoFirstMs).coerceAtLeast(0L)
                return@synchronized MatchedAdSubtitles(
                    cueId = cueId,
                    entry = idMatch,
                    adOriginMediaMs = originMediaMs,
                    hits = 0,
                )
            }
        }
        null
    }

    fun getBufferedAdMediaRangeMs(cueId: String): Pair<Long, Long>? = synchronized(lock) {
        if (cueId.isBlank()) return null
        var minStartMs = Long.MAX_VALUE
        var maxEndMs = Long.MIN_VALUE
        for (seg in segments) {
            if (seg.isAd && seg.adCueId == cueId) {
                val segStartMs = seg.mediaStartUs / 1_000L
                val segEndMs = (seg.mediaStartUs + seg.durationUs) / 1_000L
                if (segStartMs < minStartMs) minStartMs = segStartMs
                if (segEndMs > maxEndMs) maxEndMs = segEndMs
            }
        }
        if (minStartMs == Long.MAX_VALUE || maxEndMs <= minStartMs) return null
        minStartMs to maxEndMs
    }

    /**
     * Drops dead leading pre-roll ad segments once broadcast playback has safely moved past them,
     * keeping #EXT-X-DISCONTINUITY-SEQUENCE exact for Media3 and reclaiming RAM for broadcast audio.
     */
    fun evictLeadingPreRollAds(minBroadcastSegments: Int = MIN_RETAINED_SEGMENTS): Boolean = synchronized(lock) {
        if (segments.firstOrNull()?.isAd != true) return false
        val firstBroadcastIdx = segments.indexOfFirst { !it.isAd }
        if (firstBroadcastIdx <= 0) return false
        if (segments.size - firstBroadcastIdx < minBroadcastSegments) return false
        var evicted = false
        while (segments.isNotEmpty() && segments.first().isAd) {
            val removed = segments.removeFirst()
            byLocalSeq.remove(removed.localSeq)
            recentlyEvictedMeta[removed.localSeq] = removed.toMeta()
            while (recentlyEvictedMeta.size > MAX_RECENTLY_EVICTED_META) {
                val oldestSeq = recentlyEvictedMeta.keys.firstOrNull() ?: break
                recentlyEvictedMeta.remove(oldestSeq)
            }
            totalDurationUs = (totalDurationUs - removed.durationUs).coerceAtLeast(0L)
            val newFirst = segments.firstOrNull()
            if (newFirst != null && newFirst.isDiscontinuity) {
                discontinuitySequence++
                newFirst.isDiscontinuity = false
            }
            evicted = true
        }
        evicted
    }

    /**
     * Concatenates clean ID3-stripped raw ADTS AAC bytes for a complete buffered pre-roll ad run.
     */
    fun exportAdAudioBytes(cueId: String): ByteArray? = synchronized(lock) {
        if (cueId.isBlank()) return null
        val runSegs = segments.filter { it.isAd && it.adCueId == cueId }
        if (runSegs.isEmpty()) return null
        var totalBytes = 0
        for (seg in runSegs) {
            val start = seg.id3End.coerceIn(0, seg.bytes.size)
            totalBytes += (seg.bytes.size - start)
        }
        if (totalBytes <= 0) return null
        val out = ByteArray(totalBytes)
        var offset = 0
        for (seg in runSegs) {
            val start = seg.id3End.coerceIn(0, seg.bytes.size)
            val len = seg.bytes.size - start
            if (len > 0) {
                System.arraycopy(seg.bytes, start, out, offset, len)
                offset += len
            }
        }
        out
    }

    fun resolveLiveFrontierPositionMs(targetLiveOffsetMs: Long): Long? = synchronized(lock) {
        if (awaitingFreshBatch || segments.none { !it.isAd }) return null
        var offsetUs = 0L
        var latestRunStartUs = 0L
        var prevIsAd: Boolean? = null
        segments.forEachIndexed { idx, seg ->
            if (idx > 0 && (seg.isDiscontinuity || (prevIsAd != null && prevIsAd != seg.isAd))) {
                latestRunStartUs = offsetUs
            }
            offsetUs += seg.durationUs
            prevIsAd = seg.isAd
        }
        val durationMs = totalDurationUs / 1_000L
        if (durationMs <= 0L) return null
        val elapsedSinceEdgeMs = if (lastNonAdEndElapsedMs > 0L) {
            (SystemClock.elapsedRealtime() - lastNonAdEndElapsedMs).coerceAtLeast(0L)
        } else {
            0L
        }
        val staleCompMs = elapsedSinceEdgeMs.coerceIn(0L, MAX_FRONTIER_STALE_COMP_MS)
        val effectiveOffsetMs = (targetLiveOffsetMs - staleCompMs)
            .coerceAtLeast(MIN_FRONTIER_BUFFER_AHEAD_MS)
        val minRunStartMs = (latestRunStartUs + 999L) / 1_000L
        return (durationMs - effectiveOffsetMs)
            .coerceAtLeast(minRunStartMs)
            .coerceIn(0L, (durationMs - 250L).coerceAtLeast(minRunStartMs.coerceAtMost(durationMs)))
    }

    /**
     * Resolves a broadcast UTC timestamp to its exact millisecond offset from the start of the
     * current RAM playlist (identical for both `memhls://rnag/live.m3u8` and `replay.m3u8`).
     */
    fun resolveReplayPositionMs(targetUtcMs: Long): Long? = synchronized(lock) {
        if (segments.isEmpty()) return null
        val durationMs = totalDurationUs / 1_000L
        var offsetUs = 0L
        var firstBroadcastPosMs = -1L
        var fallbackPosMs = -1L
        for (seg in segments) {
            val segStartPosMs = (offsetUs + 999L) / 1_000L
            if (!seg.isAd) {
                if (firstBroadcastPosMs < 0L) {
                    firstBroadcastPosMs = segStartPosMs.coerceAtMost(durationMs)
                }
                val maxPosMs = (durationMs - 250L).coerceAtLeast(firstBroadcastPosMs)
                if (targetUtcMs in seg.startUtcMs until seg.endUtcMs) {
                    return (segStartPosMs + (targetUtcMs - seg.startUtcMs)).coerceIn(firstBroadcastPosMs, maxPosMs)
                }
                if (targetUtcMs < seg.startUtcMs) {
                    return segStartPosMs.coerceIn(firstBroadcastPosMs, maxPosMs)
                }
                fallbackPosMs = (offsetUs + seg.durationUs) / 1_000L
            }
            offsetUs += seg.durationUs
        }
        if (fallbackPosMs < 0L || firstBroadcastPosMs < 0L) return null
        val maxPosMs = (durationMs - 250L).coerceAtLeast(firstBroadcastPosMs)
        return fallbackPosMs.coerceIn(firstBroadcastPosMs, maxPosMs)
    }

    /**
     * Matches publisher ADTS 4-frame fingerprints against buffered non-ad segments to lock each
     * continuous broadcast clock run (split on sessions, ads, and discontinuities) to the
     * publisher's UTC timeline within +/-23ms (1 AAC frame), even across large pre-roll ad skews.
     * Returns true if any buffered segment's UTC timestamps were updated.
     */
    fun calibrateAgainstPublisher(feedSegments: List<SubtitleSegment>): Boolean {
        val withFp = feedSegments.filter { it.fingerprints.isNotEmpty() && !it.isAd }
        val withEnv = feedSegments.filter { it.audioEnvelopeB64.isNotEmpty() && !it.isAd }
        if (withFp.isEmpty() && withEnv.isEmpty()) return false

        var activeRunForEnvelope: Long? = null
        var changed = false

        synchronized(lock) {
            if (segments.isEmpty()) return false

            val hitsByRun = HashMap<Long, MutableList<Pair<Long, Long>>>()
            val hitsBySeg = HashMap<Long, MutableList<Pair<Long, Long>>>()

            for (pubSeg in withFp) {
                for (seg in segments) {
                    if (seg.isAd || seg.offsetMsByHash.isEmpty()) continue
                    if (abs(seg.rawStartUtcMs - pubSeg.startUtcMs) > CALIBRATION_SEARCH_WINDOW_MS) continue
                    for (fp in pubSeg.fingerprints) {
                        val localOffsetMs = seg.offsetMsByHash[fp.hash64] ?: continue
                        val deltaMs = (pubSeg.startUtcMs + fp.offsetMs) - (seg.rawStartUtcMs + localOffsetMs)
                        if (abs(deltaMs) <= CALIBRATION_MAX_OFFSET_MS) {
                            val hit = pubSeg.startUtcMs to deltaMs
                            hitsByRun.getOrPut(seg.clockRunId) { mutableListOf() }.add(hit)
                            hitsBySeg.getOrPut(seg.localSeq) { mutableListOf() }.add(hit)
                        }
                    }
                }
            }

            for ((runId, runHits) in hitsByRun) {
                // Prefer consensus from the newest 3 matched publisher segments in this run so a
                // publisher reconnect mid-run immediately wins over stale pre-reconnect hits.
                val recentPubStarts = runHits.map { it.first }.distinct().sortedDescending().take(3).toHashSet()
                val recentDeltas = runHits.filter { it.first in recentPubStarts }.map { it.second }
                val recentConsensus = findConsensusOffset(recentDeltas)
                val (bestDelta, consensusCount) = if (recentConsensus != null && recentConsensus.second >= 2) {
                    recentConsensus
                } else {
                    findConsensusOffset(runHits.map { it.second }) ?: continue
                }

                val existing = calibratedOffsetByRun[runId]
                val shouldApply = when {
                    consensusCount >= 2 -> {
                        existing == null ||
                            existing.source != "adts" ||
                            existing.consensusHits < 2 ||
                            abs(bestDelta - existing.offsetMs) > 60L
                    }
                    // Single fingerprint hit: only accept provisionally if within normal PDT jitter
                    // and the run is not already locked by multi-hit consensus.
                    abs(bestDelta) <= 2_500L && (existing == null || existing.consensusHits < 2) -> {
                        existing == null || abs(bestDelta - existing.offsetMs) > 60L
                    }
                    else -> false
                }

                if (shouldApply) {
                    calibratedOffsetByRun[runId] = SessionCalibration(
                        offsetMs = bestDelta,
                        consensusHits = maxOf(consensusCount, if (existing?.source == "adts") existing.consensusHits else 0),
                        source = "adts",
                    )
                }
                if (consensusCount >= 2) {
                    lastAdtsHitElapsedByRun[runId] = SystemClock.elapsedRealtime()
                }
            }

            if (hitsByRun.isNotEmpty()) {
                for (seg in segments) {
                    if (seg.isAd) continue
                    val segHits = hitsBySeg[seg.localSeq]
                    val directConsensus = if (segHits != null && segHits.size >= 2) {
                        val latestPubStart = segHits.maxOf { it.first }
                        val latestSegDeltas = segHits.filter { it.first == latestPubStart }.map { it.second }
                        val latestCon = findConsensusOffset(latestSegDeltas)
                        if (latestCon != null && latestCon.second >= 2) {
                            latestCon
                        } else {
                            findConsensusOffset(segHits.map { it.second })
                        }
                    } else {
                        null
                    }

                    val targetDelta: Long? = when {
                        directConsensus != null && directConsensus.second >= 2 -> {
                            seg.directlyCalibrated = true
                            directConsensus.first
                        }
                        !seg.directlyCalibrated -> calibratedOffsetByRun[seg.clockRunId]?.offsetMs
                        else -> null
                    }

                    if (targetDelta != null) {
                        val nextStart = seg.rawStartUtcMs + targetDelta
                        val nextEnd = seg.rawEndUtcMs + targetDelta
                        if (seg.startUtcMs != nextStart || seg.endUtcMs != nextEnd) {
                            seg.startUtcMs = nextStart
                            seg.endUtcMs = nextEnd
                            changed = true
                        }
                    }
                }
            }

            val activeRunId = segments.lastOrNull { !it.isAd }?.clockRunId
            val activeCal = activeRunId?.let { calibratedOffsetByRun[it] }
            lastCalibrationStatus = if (activeCal != null) {
                CalibrationStatus(activeCal.offsetMs, activeCal.consensusHits, activeCal.consensusHits >= 2, activeCal.source)
            } else {
                CalibrationStatus()
            }
            logCalibrationStateIfChanged(activeRunId, lastCalibrationStatus, hitsByRun[activeRunId]?.size ?: 0)

            // When ADTS byte hashes have 0 hits on the active clock run (e.g. client and server landed on
            // different Triton AAC encoder pools), schedule async PCM log-RMS envelope correlation.
            if (activeRunId != null && withEnv.size >= 2) {
                val activeAdtsHits = hitsByRun[activeRunId]?.size ?: 0
                val runBroadcastCount = segments.count { !it.isAd && it.clockRunId == activeRunId }
                val nowElapsed = SystemClock.elapsedRealtime()
                val needsEnv = activeAdtsHits == 0 && (
                    activeCal == null ||
                        activeCal.consensusHits < 2 ||
                        (activeCal.source != "env" && nowElapsed - lastEnvelopeAttemptElapsedMs >= 10_000L) ||
                        (activeCal.source == "env" && nowElapsed - lastEnvelopeAttemptElapsedMs >= 30_000L)
                    )
                val cooldownOk = if (lastCalibrationStatus.isLocked) {
                    nowElapsed - lastEnvelopeAttemptElapsedMs >= 30_000L
                } else {
                    nowElapsed - lastEnvelopeAttemptElapsedMs >= 3_000L
                }
                if (needsEnv && cooldownOk && runBroadcastCount >= 2 && envelopeCalJob?.isActive != true) {
                    lastEnvelopeAttemptElapsedMs = nowElapsed
                    activeRunForEnvelope = activeRunId
                }
            }

            // Prune calibration entries for runs no longer in RAM (keep current active run)
            if (calibratedOffsetByRun.size > 24) {
                val liveRunIds = segments.mapTo(HashSet()) { it.clockRunId }
                liveRunIds.add(currentClockRunId)
                calibratedOffsetByRun.keys.retainAll(liveRunIds)
                lastAdtsHitElapsedByRun.keys.retainAll(liveRunIds)
            }
        }

        if (activeRunForEnvelope != null) {
            val targetRunId = activeRunForEnvelope!!
            synchronized(lifecycleLock) {
                if (active && envelopeCalJob?.isActive != true) {
                    envelopeCalJob = scope.launch {
                        runEnvelopeCalibrationAsync(targetRunId, withEnv)
                    }
                }
            }
        }

        return changed
    }

    private fun logCalibrationStateIfChanged(runId: Long?, status: CalibrationStatus, adtsHits: Int) {
        val key = "${runId ?: 0}:${status.source}:${status.isLocked}:${status.offsetMs}:$adtsHits"
        if (key == lastLoggedCalibrationKey) return
        lastLoggedCalibrationKey = key
        logSyncInfo(
            "CAL run=${runId ?: 0} src=${status.source.ifEmpty { "none" }} locked=${status.isLocked} " +
                "offset=${status.offsetMs ?: "null"}ms hits=${status.hits} adtsHits=$adtsHits"
        )
    }

    private suspend fun runEnvelopeCalibrationAsync(runId: Long, feedWithEnv: List<SubtitleSegment>) {
        data class SegSnapshot(
            val localSeq: Long,
            val rawStartUtcMs: Long,
            val rawEndUtcMs: Long,
            val id3End: Int,
            val bytes: ByteArray,
            val cachedBins: ByteArray?,
        )

        val snapshots = synchronized(lock) {
            if (!active) return
            segments
                .filter { !it.isAd && it.clockRunId == runId }
                .takeLast(4)
                .map { seg ->
                    SegSnapshot(
                        localSeq = seg.localSeq,
                        rawStartUtcMs = seg.rawStartUtcMs,
                        rawEndUtcMs = seg.rawEndUtcMs,
                        id3End = seg.id3End,
                        bytes = seg.bytes,
                        cachedBins = seg.envelopeBins,
                    )
                }
        }
        if (snapshots.size < 2) return

        val t0 = SystemClock.elapsedRealtime()
        val localEnvSegs = ArrayList<EnvelopeSegment>(snapshots.size)
        var decodedCount = 0
        for (snap in snapshots) {
            if (!active || !currentCoroutineContext().isActive) return
            val bins = snap.cachedBins ?: run {
                decodedCount++
                AudioEnvelopeMatcher.decodeAdtsToLogRmsEnvelope(snap.bytes, snap.id3End)?.also { computed ->
                    synchronized(lock) {
                        byLocalSeq[snap.localSeq]?.envelopeBins = computed
                    }
                }
            }
            if (bins != null) {
                localEnvSegs.add(EnvelopeSegment(snap.rawStartUtcMs, snap.rawEndUtcMs, bins))
            }
        }
        if (!active || !currentCoroutineContext().isActive) return
        val decodeMs = SystemClock.elapsedRealtime() - t0
        if (localEnvSegs.size < 2) return

        val locMinUtc = localEnvSegs.minOf { it.startUtcMs }
        val locMaxUtc = localEnvSegs.maxOf { it.endUtcMs }
        val pubEnvSegs = ArrayList<EnvelopeSegment>(feedWithEnv.size)
        for (pub in feedWithEnv) {
            if (pub.endUtcMs < locMinUtc - CALIBRATION_SEARCH_WINDOW_MS) continue
            if (pub.startUtcMs > locMaxUtc + CALIBRATION_SEARCH_WINDOW_MS) continue
            val bins = AudioEnvelopeMatcher.decodeBase64Envelope(pub.audioEnvelopeB64) ?: continue
            pubEnvSegs.add(EnvelopeSegment(pub.startUtcMs, pub.endUtcMs, bins))
        }
        if (pubEnvSegs.size < 2) return
        if (!active || !currentCoroutineContext().isActive) return

        val match = AudioEnvelopeMatcher.correlate(pubEnvSegs, localEnvSegs, CALIBRATION_MAX_OFFSET_MS)
        if (match == null || !match.qualified) {
            val diag = if (match != null) {
                "bestR=${String.format(Locale.US, "%.3f", match.correlation)} " +
                    "2nd=${String.format(Locale.US, "%.3f", match.secondPeak)} " +
                    "margin=${String.format(Locale.US, "%.3f", match.margin)} " +
                    "delta=${match.deltaMs}ms overlap=${String.format(Locale.US, "%.1f", match.overlapSec)}s"
            } else {
                "grid/overlap null"
            }
            logSyncDebug(
                "ENV no-lock run=$runId ($diag) locSegs=${localEnvSegs.size} pubSegs=${pubEnvSegs.size} " +
                    "decoded=$decodedCount (${decodeMs}ms)"
            )
            return
        }

        synchronized(lock) {
            if (!active) return
            val existing = calibratedOffsetByRun[runId]
            val recentAdtsMs = lastAdtsHitElapsedByRun[runId] ?: 0L
            // Never overwrite a freshly verified multi-hit ADTS lock
            if (
                existing != null &&
                existing.source == "adts" &&
                existing.consensusHits >= 2 &&
                (SystemClock.elapsedRealtime() - recentAdtsMs) < 10_000L
            ) {
                return
            }
            val prevOffset = existing?.offsetMs
            if (existing == null || existing.source != "env" || abs(match.deltaMs - existing.offsetMs) > 60L) {
                calibratedOffsetByRun[runId] = SessionCalibration(
                    offsetMs = match.deltaMs,
                    consensusHits = 3,
                    source = "env",
                )
            }
            val appliedOffset = calibratedOffsetByRun[runId]?.offsetMs ?: match.deltaMs
            for (seg in segments) {
                if (seg.isAd || seg.clockRunId != runId || seg.directlyCalibrated) continue
                seg.startUtcMs = seg.rawStartUtcMs + appliedOffset
                seg.endUtcMs = seg.rawEndUtcMs + appliedOffset
            }
            val activeRunId = segments.lastOrNull { !it.isAd }?.clockRunId
            if (activeRunId == runId) {
                val cal = calibratedOffsetByRun[runId]
                if (cal != null) {
                    lastCalibrationStatus = CalibrationStatus(cal.offsetMs, cal.consensusHits, true, cal.source)
                }
            }
            logSyncInfo(
                "ENV LOCK run=$runId delta=${match.deltaMs}ms (prev=${prevOffset ?: "null"}) " +
                    "r=${String.format(Locale.US, "%.3f", match.correlation)} " +
                    "2nd=${String.format(Locale.US, "%.3f", match.secondPeak)} " +
                    "margin=${String.format(Locale.US, "%.3f", match.margin)} " +
                    "overlap=${String.format(Locale.US, "%.1f", match.overlapSec)}s " +
                    "decoded=$decodedCount (${decodeMs}ms)"
            )
        }
    }

    private fun getSegmentBytes(localSeq: Long): ByteArray? = synchronized(lock) {
        byLocalSeq[localSeq]?.bytes
    }

    private fun awaitInitialSegments(timeoutMs: Long = 15_000L): Boolean {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        synchronized(lock) {
            while (active && ingesting && !initialBatchReady) {
                val remaining = deadline - SystemClock.elapsedRealtime()
                if (remaining <= 0L) return segments.isNotEmpty()
                try {
                    lock.wait(minOf(remaining, 250L))
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return segments.isNotEmpty()
                }
            }
            return segments.isNotEmpty()
        }
    }

    private fun awaitFreshBatch(timeoutMs: Long = 12_000L) {
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        synchronized(lock) {
            while (active && ingesting && awaitingFreshBatch) {
                val remaining = deadline - SystemClock.elapsedRealtime()
                if (remaining <= 0L) {
                    awaitingFreshBatch = false
                    break
                }
                try {
                    lock.wait(minOf(remaining, 250L))
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
        }
    }

    /**
     * Emits a pure media-time HLS playlist (omitting discontinuous real-world EXT-X-PROGRAM-DATE-TIME)
     * so Media3's DefaultHlsPlaylistTracker tracks playlist startTimeUs strictly by exact segment
     * durations without jumping across pause gaps or starving live-edge offset after pauses.
     * Exact broadcast UTC is resolved directly via [getSegmentMeta].
     */
    private fun buildPlaylistBytes(includeEndList: Boolean = false): ByteArray? = synchronized(lock) {
        if (segments.isEmpty()) return null
        var maxDurSec = 10
        for (seg in segments) {
            val sec = ceil(seg.durationUs / 1_000_000.0).toInt().coerceAtLeast(1)
            if (sec > maxDurSec) maxDurSec = sec
        }
        val sb = StringBuilder(512 + segments.size * 72)
        sb.append("#EXTM3U\n")
        sb.append("#EXT-X-VERSION:3\n")
        sb.append("#EXT-X-TARGETDURATION:").append(maxDurSec).append('\n')
        sb.append("#EXT-X-MEDIA-SEQUENCE:").append(segments.first().localSeq).append('\n')
        if (discontinuitySequence > 0L) {
            sb.append("#EXT-X-DISCONTINUITY-SEQUENCE:").append(discontinuitySequence).append('\n')
        }
        segments.forEachIndexed { idx, seg ->
            if (idx > 0 && seg.isDiscontinuity) {
                sb.append("#EXT-X-DISCONTINUITY\n")
            }
            sb.append("#EXTINF:")
                .append(String.format(Locale.US, "%.6f", seg.durationUs / 1_000_000.0))
                .append(",\n")
            sb.append(SEGMENT_URI_PREFIX).append(seg.localSeq).append(".aac\n")
        }
        if (includeEndList) {
            sb.append("#EXT-X-ENDLIST\n")
        }
        sb.toString().toByteArray(Charsets.UTF_8)
    }

    private fun startPollerLocked() {
        pollJob?.cancel()
        abortActiveHttpConnection()
        val myGen = pollerGeneration.incrementAndGet()
        pollJob = scope.launch {
            var consecutiveFailures = 0
            while (isActive && active && ingesting && pollerGeneration.get() == myGen) {
                if (pausedBuffering && synchronized(lock) { shouldStopPausedBufferingLocked() }) {
                    pauseIngestionFromPoller(myGen)
                    break
                }
                try {
                    val existingChild = synchronized(upstreamLock) { childPlaylistUrl }
                    if (existingChild.isBlank()) {
                        val resolvedChild = resolveChildPlaylistUrl(masterUrl)
                        if (pollerGeneration.get() != myGen) break
                        val newSessionId = synchronized(upstreamLock) {
                            childPlaylistUrl = resolvedChild
                            currentUpstreamSessionId++
                            lastUpstreamSeq = -1L
                            knownUpstreamStartBySeq.clear()
                            lastUpstreamClockSeq = -1L
                            lastUpstreamClockEndUtcMs = Long.MIN_VALUE
                            resetUpstreamAdTrackerLocked()
                            currentUpstreamSessionId
                        }
                        val host = runCatching { URL(resolvedChild).host }.getOrDefault(resolvedChild)
                        logSyncInfo("Triton session #$newSessionId host=$host")
                        if (synchronized(lock) { segments.isNotEmpty() }) {
                            sessionDiscontinuityPending = true
                        }
                    }

                    val (curChildUrl, curSessionId) = synchronized(upstreamLock) {
                        childPlaylistUrl to currentUpstreamSessionId
                    }
                    if (curChildUrl.isBlank()) continue
                    val playlistText = fetchText(curChildUrl)
                    if (pollerGeneration.get() != myGen) break
                    val upstreamItems = synchronized(upstreamLock) {
                        parseUpstreamMediaPlaylistLocked(playlistText, curChildUrl)
                    }
                    if (upstreamItems.isNotEmpty()) {
                        val existingEndUtcMs = synchronized(lock) {
                            segments.lastOrNull { !it.isAd }?.endUtcMs
                                ?: segments.lastOrNull()?.endUtcMs
                                ?: 0L
                        }
                        val curLastSeq = synchronized(upstreamLock) { lastUpstreamSeq }
                        val rawFresh = if (curLastSeq < 0L) {
                            if (existingEndUtcMs > 0L) {
                                val filtered = upstreamItems.filter { it.isAdTitle || it.endUtcMs > existingEndUtcMs - 2_000L }
                                if (filtered.any { !it.isAdTitle } || upstreamItems.none { !it.isAdTitle }) {
                                    filtered
                                } else {
                                    // Guard against backward PDT skew after a pre-roll ad stalling reconnect
                                    upstreamItems.takeLast(2)
                                }
                            } else {
                                upstreamItems
                            }
                        } else {
                            if (upstreamItems.first().seq > curLastSeq + 1L) {
                                sessionDiscontinuityPending = true
                            }
                            upstreamItems.filter { it.seq > curLastSeq }
                        }
                        val freshItems = if (trimToLiveEdgeOnNextBatch) {
                            trimToLiveEdgeOnNextBatch = false
                            if (rawFresh.size > 4) rawFresh.takeLast(4) else rawFresh
                        } else {
                            rawFresh
                        }

                        var appendedAny = false
                        var hitPauseCap = false
                        for (item in freshItems) {
                            if (!isActive || !active || !ingesting || pollerGeneration.get() != myGen) break
                            if (pausedBuffering && synchronized(lock) { shouldStopPausedBufferingLocked(item.durationUs) }) {
                                pauseIngestionFromPoller(myGen)
                                hitPauseCap = true
                                break
                            }
                            val bytes = fetchBytes(item.url)
                            if (pollerGeneration.get() != myGen) break
                            synchronized(upstreamLock) {
                                lastUpstreamSeq = item.seq
                            }
                            if (appendSegment(item, bytes, curSessionId, myGen)) {
                                appendedAny = true
                            }
                        }
                        if (hitPauseCap || pollerGeneration.get() != myGen) break
                        val (latestSeqAfter, activeAdEmpty) = synchronized(upstreamLock) {
                            lastUpstreamSeq to activeUpstreamAdKey.isEmpty()
                        }
                        val alreadyAtUpstreamEdge = freshItems.isEmpty() &&
                            latestSeqAfter >= upstreamItems.last().seq &&
                            activeAdEmpty &&
                            synchronized(lock) {
                                segments.lastOrNull { !it.isAd }?.upstreamSessionId == curSessionId
                            }
                        if (appendedAny || alreadyAtUpstreamEdge) {
                            synchronized(lock) {
                                if (pollerGeneration.get() != myGen) return@synchronized
                                var shouldNotify = false
                                if (!initialBatchReady && segments.isNotEmpty()) {
                                    initialBatchReady = true
                                    shouldNotify = true
                                }
                                if (awaitingFreshBatch) {
                                    awaitingFreshBatch = false
                                    shouldNotify = true
                                }
                                if (shouldNotify) {
                                    lock.notifyAll()
                                }
                            }
                        }
                    }
                    consecutiveFailures = 0
                    lastFetchError = null
                } catch (e: Exception) {
                    if (!isActive || !active || !ingesting || pollerGeneration.get() != myGen) break
                    lastFetchError = e.message
                    consecutiveFailures = (consecutiveFailures + 1).coerceAtMost(4)
                    val backoffMs = (2_000L shl (consecutiveFailures - 1)).coerceAtMost(15_000L)
                    // Re-resolve child playlist on HTTP error / session expiry and mark discontinuity
                    resetUpstreamSessionState(markDiscontinuity = synchronized(lock) { segments.isNotEmpty() })
                    delay(backoffMs)
                    continue
                }
                delay(POLL_INTERVAL_MS)
            }
        }
    }

    private fun appendSegment(
        item: UpstreamPlaylistItem,
        rawBytes: ByteArray,
        sessionId: Long,
        expectedGeneration: Long,
    ): Boolean {
        val parsed = parseAacSegment(rawBytes, item.durationUs, item.isAdTitle)
        if (pollerGeneration.get() != expectedGeneration) return false
        val isActiveAd = resolveActiveAd(parsed)

        synchronized(lock) {
            if (!active || pollerGeneration.get() != expectedGeneration) return false

            val prevSeg = segments.lastOrNull()
            val prevBroadcast = segments.lastOrNull { !it.isAd }

            // On a mid-session Triton reconnect (broadcast audio is already buffered in RAM),
            // consume the pre-roll ad HTTP bytes (already fetched above so Triton keeps the session
            // alive) without appending ad segments into RAM or evicting buffered broadcast audio.
            if (isActiveAd && prevBroadcast != null) {
                return false
            }

            var effectiveBytes = rawBytes
            var effectivePrivOffset = parsed.privPayloadOffset
            var effectiveDurationUs = parsed.durationUs
            var effectiveRawStartUtcMs = item.startUtcMs
            var effectiveRawEndUtcMs = item.startUtcMs + ((effectiveDurationUs + 500L) / 1_000L)
            var effectiveOffsetMsByHash: Map<Long, Int> = parsed.offsetMsByHash
            var effectiveTailHash64 = parsed.tailHash64
            var effectiveTailEndOffsetFrames = parsed.tailEndOffsetFrames

            val sessionChanged = prevSeg != null && prevSeg.upstreamSessionId != sessionId
            val seqJumped = prevSeg != null && prevSeg.upstreamSessionId == sessionId && item.seq != prevSeg.upstreamSeq + 1L
            val adChanged = prevSeg != null && prevSeg.isAd != isActiveAd
            val startsNewClockRun = currentClockRunId == 0L ||
                prevSeg == null ||
                sessionDiscontinuityPending ||
                sessionChanged ||
                seqJumped ||
                item.isDiscontinuity ||
                adChanged

            var segClockRunId = if (startsNewClockRun) {
                currentClockRunId + 1L
            } else {
                currentClockRunId
            }

            var inheritedOffsetMs: Long? = if (!isActiveAd && !startsNewClockRun) {
                calibratedOffsetByRun[segClockRunId]?.offsetMs
            } else {
                null
            }

            // On a Triton session switch, check exact ADTS frame overlap with the previous broadcast
            // segment so we neither duplicate 1-9s of audio nor lose frame-exact clock continuity.
            if (
                !isActiveAd &&
                prevSeg != null &&
                !prevSeg.isAd &&
                prevSeg.upstreamSessionId != sessionId &&
                prevSeg.tailHash64 != null &&
                parsed.frames.isNotEmpty()
            ) {
                val matchedTailFrame = parsed.frameIdxByHash[prevSeg.tailHash64]
                if (matchedTailFrame != null) {
                    val cutFrame = matchedTailFrame + prevSeg.tailEndOffsetFrames
                    val remainingFrames = parsed.frames.size - cutFrame
                    if (remainingFrames < MIN_TRIMMED_FRAMES) {
                        // Entire segment is already covered by prevSeg — skip duplicate cleanly
                        return false
                    }
                    if (cutFrame in 1 until parsed.frames.size) {
                        val cutOffsetMs = (cutFrame.toLong() * 1024L * 1_000L) / parsed.sampleRate
                        val candidateOffset = prevSeg.endUtcMs - (item.startUtcMs + cutOffsetMs)
                        if (abs(candidateOffset) <= TAIL_OVERLAP_MAX_OFFSET_MS && inheritedOffsetMs == null) {
                            inheritedOffsetMs = candidateOffset
                            calibratedOffsetByRun[segClockRunId] = SessionCalibration(
                                offsetMs = candidateOffset,
                                consensusHits = 1,
                            )
                        }

                        val cutByteStart = parsed.frames[cutFrame].frameStart
                        val slicedLen = parsed.id3End + (rawBytes.size - cutByteStart)
                        val sliced = ByteArray(slicedLen)
                        if (parsed.id3End > 0) {
                            System.arraycopy(rawBytes, 0, sliced, 0, parsed.id3End)
                        }
                        System.arraycopy(rawBytes, cutByteStart, sliced, parsed.id3End, rawBytes.size - cutByteStart)

                        effectiveBytes = sliced
                        effectiveDurationUs = (remainingFrames.toLong() * 1024L * 1_000_000L) / parsed.sampleRate
                        effectiveRawStartUtcMs = item.startUtcMs + cutOffsetMs
                        effectiveRawEndUtcMs = effectiveRawStartUtcMs + ((effectiveDurationUs + 500L) / 1_000L)

                        val shifted = HashMap<Long, Int>(parsed.offsetMsByHash.size)
                        for ((h, offMs) in parsed.offsetMsByHash) {
                            val newOff = offMs - cutOffsetMs.toInt()
                            if (newOff >= 0) shifted[h] = newOff
                        }
                        effectiveOffsetMsByHash = shifted
                        if (remainingFrames < 4) {
                            effectiveTailHash64 = null
                            effectiveTailEndOffsetFrames = 0
                        }
                    }
                }
            }

            var appliedOffsetMs = if (!isActiveAd) (inheritedOffsetMs ?: 0L) else 0L
            var calStartUtcMs = effectiveRawStartUtcMs + appliedOffsetMs
            var calEndUtcMs = effectiveRawEndUtcMs + appliedOffsetMs

            // Ignore completely overlapping non-ad segments already buffered when we share a known clock
            val canDeduplicateByUtc = prevBroadcast != null &&
                (prevBroadcast.upstreamSessionId == sessionId || inheritedOffsetMs != null)
            if (!isActiveAd && canDeduplicateByUtc && calEndUtcMs <= prevBroadcast!!.endUtcMs + 1_000L) {
                return false
            }

            val gapMs = if (prevSeg != null) calStartUtcMs - prevSeg.endUtcMs else 0L
            val utcJumped = prevSeg != null && abs(gapMs) > 1_500L
            if (!startsNewClockRun && utcJumped) {
                segClockRunId = currentClockRunId + 1L
                appliedOffsetMs = 0L
                calStartUtcMs = effectiveRawStartUtcMs
                calEndUtcMs = effectiveRawEndUtcMs
            }
            val isDisc = prevSeg != null && (
                sessionDiscontinuityPending ||
                    sessionChanged ||
                    seqJumped ||
                    item.isDiscontinuity ||
                    utcJumped ||
                    adChanged
                )
            currentClockRunId = segClockRunId
            sessionDiscontinuityPending = false

            val mediaStartUs = cumulativeMediaUs
            cumulativeMediaUs += effectiveDurationUs

            // Rewrite the 8-byte ID3 PRIV transportStreamTimestamp in place to our exact monotonic
            // media clock so ExoPlayer's TimestampAdjuster can NEVER desync across pauses or seeks.
            val patchedBytes = patchPrivTimestamp(effectiveBytes, effectivePrivOffset, mediaStartUs)

            val localSeq = nextLocalSeq++
            val effectiveAdCueId = if (isActiveAd) {
                parsed.adCueId.ifBlank { parsed.adId }.ifBlank { "default_ad" }
            } else {
                ""
            }
            val startedAtAdBeginning = if (isActiveAd) {
                when {
                    prevSeg == null -> parsed.rawPrivMs != null && parsed.rawPrivMs <= 1_500L
                    prevSeg.isAd && prevSeg.adCueId == effectiveAdCueId -> prevSeg.startedAtAdBeginning
                    else -> prevSeg.upstreamSessionId == sessionId && item.seq == prevSeg.upstreamSeq + 1L
                }
            } else {
                false
            }
            val seg = BufferedSegment(
                localSeq = localSeq,
                upstreamSessionId = sessionId,
                clockRunId = segClockRunId,
                upstreamSeq = item.seq,
                rawStartUtcMs = effectiveRawStartUtcMs,
                rawEndUtcMs = effectiveRawEndUtcMs,
                startUtcMs = calStartUtcMs,
                endUtcMs = calEndUtcMs,
                durationUs = effectiveDurationUs,
                mediaStartUs = mediaStartUs,
                isDiscontinuity = isDisc,
                isAd = isActiveAd,
                id3End = parsed.id3End,
                rawPrivMs = parsed.rawPrivMs,
                adCueId = effectiveAdCueId,
                adId = if (isActiveAd) parsed.adId else "",
                adTlenMs = if (isActiveAd) (parsed.adTlenMs ?: 0L) else 0L,
                startedAtAdBeginning = startedAtAdBeginning,
                bytes = patchedBytes,
                offsetMsByHash = effectiveOffsetMsByHash,
                tailHash64 = effectiveTailHash64,
                tailEndOffsetFrames = effectiveTailEndOffsetFrames,
            )
            segments.addLast(seg)
            byLocalSeq[localSeq] = seg
            totalDurationUs += seg.durationUs
            if (!isActiveAd) {
                lastNonAdEndElapsedMs = SystemClock.elapsedRealtime()
            }

            while (segments.size > MIN_RETAINED_SEGMENTS && totalDurationUs > maxBufferDurationUs) {
                val removed = segments.removeFirst()
                byLocalSeq.remove(removed.localSeq)
                recentlyEvictedMeta[removed.localSeq] = removed.toMeta()
                while (recentlyEvictedMeta.size > MAX_RECENTLY_EVICTED_META) {
                    val oldestSeq = recentlyEvictedMeta.keys.firstOrNull() ?: break
                    recentlyEvictedMeta.remove(oldestSeq)
                }
                totalDurationUs = (totalDurationUs - removed.durationUs).coerceAtLeast(0L)
                val newFirst = segments.firstOrNull()
                if (newFirst != null && newFirst.isDiscontinuity) {
                    discontinuitySequence++
                    newFirst.isDiscontinuity = false
                }
            }
            if (!initialBatchReady && totalDurationUs >= INITIAL_READY_DURATION_US) {
                initialBatchReady = true
            }
            lock.notifyAll()
            return true
        }
    }

    private fun resolveChildPlaylistUrl(url: String): String {
        val (finalUrl, text) = fetchTextWithFinalUrl(url)
        if (text.contains("#EXTINF:")) {
            return finalUrl
        }
        val childLine = text.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() && !it.startsWith("#") }
            ?: throw IOException("No child HLS playlist in master manifest")
        return URL(URL(finalUrl), childLine).toString()
    }

    private fun parseUpstreamMediaPlaylistLocked(text: String, playlistUrl: String): List<UpstreamPlaylistItem> {
        val baseUrl = URL(playlistUrl)
        var mediaSeq = 0L
        var pendingPdtMs = Long.MIN_VALUE
        var pendingDiscontinuity = false
        var pendingDurUs = 0L
        var pendingIsAdTitle = false

        data class RawItem(
            val seq: Long,
            val url: String,
            val durationUs: Long,
            val isAdTitle: Boolean,
            val explicitPdtMs: Long,
            val isDiscontinuity: Boolean,
        )
        val rawItems = mutableListOf<RawItem>()
        var idx = 0

        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            when {
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> {
                    mediaSeq = line.substringAfter(":").trim().toLongOrNull() ?: 0L
                }
                line.startsWith("#EXT-X-PROGRAM-DATE-TIME:") -> {
                    val iso = line.substringAfter(":").trim()
                    runCatching { Instant.parse(iso).toEpochMilli() }.getOrNull()?.let {
                        pendingPdtMs = it
                    }
                }
                line == "#EXT-X-DISCONTINUITY" -> {
                    pendingDiscontinuity = true
                }
                line.startsWith("#EXTINF:") -> {
                    val rest = line.substringAfter(":")
                    val durStr = rest.substringBefore(",").trim()
                    val title = if (rest.contains(",")) rest.substringAfter(",").trim() else ""
                    val durSec = durStr.toDoubleOrNull() ?: 0.0
                    pendingDurUs = (durSec * 1_000_000.0).roundToLong().coerceAtLeast(500_000L)
                    pendingIsAdTitle = AD_TITLE_REGEX.containsMatchIn(title)
                }
                line.startsWith("#") -> continue
                else -> {
                    val segUrl = URL(baseUrl, line).toString()
                    val durUs = if (pendingDurUs > 0L) pendingDurUs else DEFAULT_SEGMENT_US
                    rawItems.add(
                        RawItem(
                            seq = mediaSeq + idx,
                            url = segUrl,
                            durationUs = durUs,
                            isAdTitle = pendingIsAdTitle,
                            explicitPdtMs = pendingPdtMs,
                            isDiscontinuity = pendingDiscontinuity,
                        )
                    )
                    idx++
                    pendingPdtMs = Long.MIN_VALUE
                    pendingDiscontinuity = false
                    pendingDurUs = 0L
                    pendingIsAdTitle = false
                }
            }
        }

        if (rawItems.isEmpty()) return emptyList()

        // Establish initial timeline anchor for item 0 without letting post-ad PDT tags
        // overwrite item 0 and double-count pre-roll ad durations.
        val first = rawItems.first()
        val knownFirst = knownUpstreamStartBySeq[first.seq]
        var cursorUtcDouble: Double = when {
            knownFirst != null && !first.isDiscontinuity -> {
                if (first.explicitPdtMs != Long.MIN_VALUE && abs(first.explicitPdtMs - knownFirst) > 2_500L) {
                    first.explicitPdtMs.toDouble()
                } else {
                    knownFirst.toDouble()
                }
            }
            first.explicitPdtMs != Long.MIN_VALUE -> first.explicitPdtMs.toDouble()
            lastUpstreamClockEndUtcMs != Long.MIN_VALUE && lastUpstreamClockSeq >= 0L -> {
                val gapSegs = first.seq - (lastUpstreamClockSeq + 1L)
                val avgDurMs = (first.durationUs + 500L) / 1_000L
                (lastUpstreamClockEndUtcMs + (gapSegs * avgDurMs)).toDouble()
            }
            else -> {
                val pdtIdx = rawItems.indexOfFirst { it.explicitPdtMs != Long.MIN_VALUE }
                if (pdtIdx > 0) {
                    var backDurMs = 0.0
                    for (k in 0 until pdtIdx) {
                        backDurMs += rawItems[k].durationUs / 1_000.0
                    }
                    rawItems[pdtIdx].explicitPdtMs.toDouble() - backDurMs
                } else {
                    val totalDurMs = rawItems.sumOf { it.durationUs } / 1_000L
                    (System.currentTimeMillis() - totalDurMs - FALLBACK_EDGE_OFFSET_MS).toDouble()
                }
            }
        }

        val result = ArrayList<UpstreamPlaylistItem>(rawItems.size)
        for (i in rawItems.indices) {
            val raw = rawItems[i]
            if (i > 0) {
                val knownStart = knownUpstreamStartBySeq[raw.seq]
                if (knownStart != null && !raw.isDiscontinuity) {
                    cursorUtcDouble = if (
                        raw.explicitPdtMs != Long.MIN_VALUE &&
                        abs(raw.explicitPdtMs - knownStart) > 2_500L
                    ) {
                        raw.explicitPdtMs.toDouble()
                    } else {
                        knownStart.toDouble()
                    }
                } else if (raw.explicitPdtMs != Long.MIN_VALUE) {
                    if (raw.isDiscontinuity || abs(raw.explicitPdtMs - cursorUtcDouble.roundToLong()) > 2_000L) {
                        cursorUtcDouble = raw.explicitPdtMs.toDouble()
                    }
                }
            }
            val startMs = cursorUtcDouble.roundToLong()
            val endUtcDouble = cursorUtcDouble + (raw.durationUs / 1_000.0)
            val endMs = endUtcDouble.roundToLong()
            cursorUtcDouble = endUtcDouble
            knownUpstreamStartBySeq[raw.seq] = startMs
            if (raw.seq >= lastUpstreamClockSeq) {
                lastUpstreamClockSeq = raw.seq
                lastUpstreamClockEndUtcMs = endMs
            }
            while (knownUpstreamStartBySeq.size > 300) {
                val oldest = knownUpstreamStartBySeq.keys.firstOrNull() ?: break
                knownUpstreamStartBySeq.remove(oldest)
            }
            result.add(
                UpstreamPlaylistItem(
                    seq = raw.seq,
                    url = raw.url,
                    durationUs = raw.durationUs,
                    startUtcMs = startMs,
                    endUtcMs = endMs,
                    isAdTitle = raw.isAdTitle,
                    isDiscontinuity = raw.isDiscontinuity,
                )
            )
        }
        return result
    }

    private fun readBoundedBytes(stream: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(minOf(maxBytes, 65_536))
        val buf = ByteArray(16_384)
        var total = 0
        while (true) {
            val read = stream.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                throw IOException("HLS upstream response exceeded size cap (${maxBytes / 1024} KB)")
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    private fun fetchText(url: String): String = fetchTextWithFinalUrl(url).second

    private fun fetchTextWithFinalUrl(url: String): Pair<String, String> {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = true
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("User-Agent", "CloisGaeilgeAndroid/1.0")
        }
        activeHttpConn.set(conn)
        return try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException("HLS playlist HTTP $code")
            }
            val finalUrl = conn.url.toString()
            val body = conn.inputStream.use { String(readBoundedBytes(it, MAX_PLAYLIST_BYTES), Charsets.UTF_8) }
            finalUrl to body
        } finally {
            activeHttpConn.compareAndSet(conn, null)
            conn.disconnect()
        }
    }

    private fun fetchBytes(url: String): ByteArray {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = true
            connectTimeout = 12_000
            readTimeout = 12_000
            setRequestProperty("User-Agent", "CloisGaeilgeAndroid/1.0")
        }
        activeHttpConn.set(conn)
        return try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException("HLS segment HTTP $code")
            }
            conn.inputStream.use { readBoundedBytes(it, MAX_SEGMENT_BYTES) }
        } finally {
            activeHttpConn.compareAndSet(conn, null)
            conn.disconnect()
        }
    }

    private inner class RamHlsDataSource : BaseDataSource(/* isNetwork = */ false) {
        private var currentUri: Uri? = null
        private var data: ByteArray? = null
        private var readPosition: Int = 0
        private var bytesRemaining: Int = 0
        private var opened: Boolean = false

        override fun open(dataSpec: DataSpec): Long {
            currentUri = dataSpec.uri
            transferInitializing(dataSpec)

            val path = dataSpec.uri.path.orEmpty()
            val resolvedBytes: ByteArray = when {
                path == PLAYLIST_PATH -> {
                    if (!awaitInitialSegments()) {
                        val reason = lastFetchError ?: "Timed out waiting for RTÉ HLS audio"
                        throw IOException(reason)
                    }
                    awaitFreshBatch()
                    buildPlaylistBytes(includeEndList = false) ?: throw IOException("RAM HLS buffer empty")
                }
                path == REPLAY_PLAYLIST_PATH -> {
                    buildPlaylistBytes(includeEndList = true) ?: throw IOException("RAM HLS buffer empty")
                }
                path.startsWith(SEGMENT_PATH_PREFIX) -> {
                    val seqStr = path.removePrefix(SEGMENT_PATH_PREFIX).removeSuffix(".aac")
                    val seq = seqStr.toLongOrNull() ?: throw IOException("Invalid RAM segment URI: ${dataSpec.uri}")
                    getSegmentBytes(seq) ?: throw IOException("Segment #$seq evicted from RAM buffer")
                }
                else -> throw IOException("Unsupported memhls URI: ${dataSpec.uri}")
            }

            if (dataSpec.position > resolvedBytes.size) {
                throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            }
            data = resolvedBytes
            readPosition = dataSpec.position.toInt()
            bytesRemaining = resolvedBytes.size - readPosition
            if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
                bytesRemaining = minOf(bytesRemaining, dataSpec.length.toInt())
            }
            opened = true
            transferStarted(dataSpec)
            return bytesRemaining.toLong()
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (length == 0) return 0
            if (bytesRemaining == 0) return C.RESULT_END_OF_INPUT
            val toRead = minOf(length, bytesRemaining)
            System.arraycopy(data!!, readPosition, buffer, offset, toRead)
            readPosition += toRead
            bytesRemaining -= toRead
            bytesTransferred(toRead)
            return toRead
        }

        override fun getUri(): Uri? = currentUri

        override fun close() {
            if (opened) {
                opened = false
                transferEnded()
            }
            data = null
            currentUri = null
        }
    }

    companion object {
        const val PLAYLIST_URI = "memhls://rnag/live.m3u8"
        const val REPLAY_PLAYLIST_URI = "memhls://rnag/replay.m3u8"
        private const val PLAYLIST_PATH = "/live.m3u8"
        private const val REPLAY_PLAYLIST_PATH = "/replay.m3u8"
        private const val SEGMENT_PATH_PREFIX = "/seg/"
        private const val SEGMENT_URI_PREFIX = "memhls://rnag/seg/"
        // ~2 minutes scrub-back + 38s live-edge offset + ~26s Media3 window cushion (~19 segments / ~3.0 MB volatile RAM)
        const val DEFAULT_MAX_BUFFER_MS = 184_000L
        private const val MIN_RETAINED_SEGMENTS = 4
        private const val MAX_RECENTLY_EVICTED_META = 8
        private const val INITIAL_READY_DURATION_US = 45_000_000L
        private const val POLL_INTERVAL_MS = 3_500L
        private const val DEFAULT_SEGMENT_US = 9_984_580L
        private const val DISCONTINUITY_GAP_MS = 2_500L
        private const val FALLBACK_EDGE_OFFSET_MS = 5_000L
        private const val PAUSE_KEEP_SESSION_MS = 40_000L
        private const val PAUSE_BUFFER_LIMIT_MS = 120_000L
        private const val PAUSE_BUFFER_MAX_WALL_MS = 125_000L
        private const val PAUSE_ANCHOR_CUSHION_MS = 10_000L
        private const val MAX_FRONTIER_STALE_COMP_MS = 14_000L
        private const val MIN_FRONTIER_BUFFER_AHEAD_MS = 24_000L
        private const val DEFAULT_AD_DURATION_MS = 35_000L
        private const val AD_END_TOLERANCE_MS = 1_500L
        // Keep 5-minute search tolerance independent of audio buffer size so large Triton
        // pre-roll ad PDT skews still lock accurately via ADTS 4-frame fingerprints.
        private const val CALIBRATION_SEARCH_WINDOW_MS = 5L * 60L * 1000L
        private const val CALIBRATION_MAX_OFFSET_MS = 5L * 60L * 1000L
        private const val MAX_PLAYLIST_BYTES = 1 * 1024 * 1024
        private const val MAX_SEGMENT_BYTES = 8 * 1024 * 1024
        private const val SYNC_LOG_TAG = "CloisSync"

        internal fun logSyncInfo(message: String) {
            if (BuildConfig.DEBUG) {
                Log.i(SYNC_LOG_TAG, message)
            }
        }

        internal fun logSyncDebug(message: String) {
            if (BuildConfig.DEBUG) {
                Log.d(SYNC_LOG_TAG, message)
            }
        }
        private const val TAIL_OVERLAP_MAX_OFFSET_MS = 120_000L
        private const val MIN_TRIMMED_FRAMES = 45

        private val ADTS_SAMPLE_RATES = intArrayOf(
            96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350,
        )
        private val PRIV_OWNER_NEEDLE =
            "com.apple.streaming.transportStreamTimestamp\u0000".toByteArray(Charsets.ISO_8859_1)
        private val AD_TITLE_REGEX = Regex("advertisement|\\bad\\b", RegexOption.IGNORE_CASE)
        private val ID3_AD_CUE_REGEX = Regex("cue_type[^\\x20-\\x7e]*ad\\b", RegexOption.IGNORE_CASE)

        private const val FNV64_OFFSET: Long = -0x340d631b7bdddcdbL // 0xcbf29ce484222325uL (verified exact)
        private const val FNV64_PRIME: Long = 0x100000001b3L

        private fun decodeId3Text(bytes: ByteArray, start: Int, end: Int): String {
            if (start >= end) return ""
            val enc = bytes[start].toInt() and 0xFF
            val len = end - (start + 1)
            if (len <= 0) return ""
            val charset = when (enc) {
                3 -> Charsets.UTF_8
                1 -> Charsets.UTF_16
                2 -> Charsets.UTF_16BE
                else -> Charsets.ISO_8859_1
            }
            return String(bytes, start + 1, len, charset).trimEnd('\u0000').trim()
        }

        private fun parseAacSegment(
            rawBytes: ByteArray,
            fallbackDurationUs: Long,
            playlistIsAdTitle: Boolean,
        ): ParsedAacSegment {
            var id3End = 0
            var privPayloadOffset = -1
            var rawPrivMs: Long? = null
            var hasAdTag = playlistIsAdTitle
            var adCueId = ""
            var adId = ""
            var adTlenMs: Long? = null

            while (
                id3End + 10 <= rawBytes.size &&
                rawBytes[id3End] == 0x49.toByte() &&
                rawBytes[id3End + 1] == 0x44.toByte() &&
                rawBytes[id3End + 2] == 0x33.toByte()
            ) {
                val tagStart = id3End
                val version = rawBytes[tagStart + 3].toInt() and 0xFF
                val tagSize = ((rawBytes[tagStart + 6].toInt() and 0x7F) shl 21) or
                    ((rawBytes[tagStart + 7].toInt() and 0x7F) shl 14) or
                    ((rawBytes[tagStart + 8].toInt() and 0x7F) shl 7) or
                    (rawBytes[tagStart + 9].toInt() and 0x7F)
                val nextEnd = minOf(rawBytes.size, tagStart + 10 + tagSize)
                if (nextEnd <= tagStart + 10) {
                    id3End = minOf(rawBytes.size, tagStart + 10)
                    break
                }

                val needlePos = indexOfBytes(rawBytes, PRIV_OWNER_NEEDLE, start = tagStart + 10, endExclusive = nextEnd)
                if (needlePos >= 0 && needlePos + PRIV_OWNER_NEEDLE.size + 8 <= nextEnd) {
                    privPayloadOffset = needlePos + PRIV_OWNER_NEEDLE.size
                    var pts90k = 0L
                    for (i in 0 until 8) {
                        pts90k = (pts90k shl 8) or (rawBytes[privPayloadOffset + i].toLong() and 0xFFL)
                    }
                    rawPrivMs = pts90k / 90L
                }

                var fPos = tagStart + 10
                while (fPos + 10 <= nextEnd) {
                    if (rawBytes[fPos].toInt() == 0) break
                    val frameId = String(rawBytes, fPos, 4, Charsets.ISO_8859_1)
                    val frameSize = if (version >= 4) {
                        ((rawBytes[fPos + 4].toInt() and 0x7F) shl 21) or
                            ((rawBytes[fPos + 5].toInt() and 0x7F) shl 14) or
                            ((rawBytes[fPos + 6].toInt() and 0x7F) shl 7) or
                            (rawBytes[fPos + 7].toInt() and 0x7F)
                    } else {
                        ((rawBytes[fPos + 4].toInt() and 0xFF) shl 24) or
                            ((rawBytes[fPos + 5].toInt() and 0xFF) shl 16) or
                            ((rawBytes[fPos + 6].toInt() and 0xFF) shl 8) or
                            (rawBytes[fPos + 7].toInt() and 0xFF)
                    }
                    val dataStart = fPos + 10
                    // Check frameSize <= nextEnd - dataStart BEFORE addition to prevent signed Int overflow
                    if (frameSize <= 0 || frameSize > nextEnd - dataStart) break
                    val dataEnd = dataStart + frameSize

                    when (frameId) {
                        "TLEN" -> {
                            decodeId3Text(rawBytes, dataStart, dataEnd).toLongOrNull()?.let {
                                if (it > 0L) adTlenMs = it
                            }
                        }
                        "TIT2" -> {
                            if (decodeId3Text(rawBytes, dataStart, dataEnd).contains("advertisement", ignoreCase = true)) {
                                hasAdTag = true
                            }
                        }
                        "TXXX" -> {
                            val enc = rawBytes[dataStart].toInt() and 0xFF
                            val isUtf16 = enc == 1 || enc == 2
                            var sep = -1
                            if (isUtf16) {
                                var p = dataStart + 1
                                while (p + 1 < dataEnd) {
                                    if (rawBytes[p].toInt() == 0 && rawBytes[p + 1].toInt() == 0) {
                                        sep = p
                                        break
                                    }
                                    p += 2
                                }
                            } else {
                                for (p in (dataStart + 1) until dataEnd) {
                                    if (rawBytes[p].toInt() == 0) {
                                        sep = p
                                        break
                                    }
                                }
                            }
                            if (sep > dataStart) {
                                val desc = decodeId3Text(rawBytes, dataStart, sep).lowercase(Locale.US)
                                val valStart = sep + (if (isUtf16) 2 else 1)
                                if (valStart < dataEnd) {
                                    val valBytes = ByteArray(1 + (dataEnd - valStart))
                                    valBytes[0] = enc.toByte()
                                    System.arraycopy(rawBytes, valStart, valBytes, 1, dataEnd - valStart)
                                    val value = decodeId3Text(valBytes, 0, valBytes.size)
                                    when (desc) {
                                        "ad_vast" -> hasAdTag = true
                                        "cue_type" -> if (value.equals("ad", ignoreCase = true)) hasAdTag = true
                                        "cue_id" -> if (value.isNotBlank()) adCueId = value
                                        "ad_id" -> if (value.isNotBlank()) adId = value
                                    }
                                }
                            }
                        }
                    }
                    fPos = dataEnd
                }

                if (!hasAdTag && nextEnd > tagStart + 10) {
                    val id3Text = String(rawBytes, tagStart, nextEnd - tagStart, Charsets.ISO_8859_1)
                    if (
                        id3Text.contains("ad_vast") ||
                        ID3_AD_CUE_REGEX.containsMatchIn(id3Text) ||
                        id3Text.contains("advertisement", ignoreCase = true)
                    ) {
                        hasAdTag = true
                    }
                }
                id3End = nextEnd
            }

            val frames = ArrayList<AdtsFrameSpan>(440)
            var pos = id3End
            var sampleRate = 44100
            while (pos + 7 <= rawBytes.size) {
                val b0 = rawBytes[pos].toInt() and 0xFF
                val b1 = rawBytes[pos + 1].toInt() and 0xFF
                if (b0 == 0xFF && (b1 and 0xF0) == 0xF0) {
                    val protectionAbsent = b1 and 0x01
                    val headerLen = if (protectionAbsent == 1) 7 else 9
                    val b2 = rawBytes[pos + 2].toInt() and 0xFF
                    val srIdx = (b2 ushr 2) and 0x0F
                    val sr = if (srIdx in ADTS_SAMPLE_RATES.indices) ADTS_SAMPLE_RATES[srIdx] else 0
                    val b3 = rawBytes[pos + 3].toInt() and 0xFF
                    val b4 = rawBytes[pos + 4].toInt() and 0xFF
                    val b5 = rawBytes[pos + 5].toInt() and 0xFF
                    val frameLen = ((b3 and 0x03) shl 11) or (b4 shl 3) or (b5 ushr 5)
                    if (sr <= 0 || frameLen <= headerLen || pos + frameLen > rawBytes.size) {
                        pos++
                        continue
                    }
                    sampleRate = sr
                    frames.add(AdtsFrameSpan(pos, pos + headerLen, pos + frameLen))
                    pos += frameLen
                } else {
                    pos++
                }
            }

            val durationUs = if (frames.isNotEmpty()) {
                (frames.size.toLong() * 1024L * 1_000_000L) / sampleRate
            } else {
                fallbackDurationUs
            }

            // Always index ADTS 4-frame hashes even when stale ad tags are present so post-ad
            // broadcast segments can lock immediately once the ad expires.
            val frameIdxByHash = HashMap<Long, Int>(frames.size)
            val offsetMsByHash = HashMap<Long, Int>(frames.size)
            var tailHash64: Long? = null
            var tailEndOffsetFrames = 0

            if (frames.size >= 4) {
                for (i in 0..(frames.size - 4)) {
                    if (!isDistinctWindow(rawBytes, frames, i)) continue
                    val h = hashAdtsFrameWindow64(rawBytes, frames, i)
                    if (!frameIdxByHash.containsKey(h)) {
                        frameIdxByHash[h] = i
                        offsetMsByHash[h] = ((i.toLong() * 1024L * 1_000L) / sampleRate).toInt()
                    }
                }
                val tailScanMin = maxOf(0, frames.size - 64)
                for (i in (frames.size - 4) downTo tailScanMin) {
                    if (isDistinctWindow(rawBytes, frames, i)) {
                        tailHash64 = hashAdtsFrameWindow64(rawBytes, frames, i)
                        tailEndOffsetFrames = frames.size - i
                        break
                    }
                }
            }

            return ParsedAacSegment(
                id3End = id3End,
                privPayloadOffset = privPayloadOffset,
                rawPrivMs = rawPrivMs,
                hasAdTag = hasAdTag,
                adCueId = adCueId,
                adId = adId,
                adTlenMs = adTlenMs,
                sampleRate = sampleRate,
                frames = frames,
                durationUs = durationUs,
                frameIdxByHash = frameIdxByHash,
                offsetMsByHash = offsetMsByHash,
                tailHash64 = tailHash64,
                tailEndOffsetFrames = tailEndOffsetFrames,
            )
        }

        private fun isDistinctWindow(bytes: ByteArray, frames: List<AdtsFrameSpan>, startIdx: Int): Boolean {
            for (k in 0 until 4) {
                val f = frames[startIdx + k]
                if (f.frameEnd - f.payloadStart < 32) return false
            }
            val f0 = frames[startIdx]
            val f1 = frames[startIdx + 1]
            val len0 = f0.frameEnd - f0.payloadStart
            val len1 = f1.frameEnd - f1.payloadStart
            if (len0 == len1) {
                var same = true
                for (i in 0 until len0) {
                    if (bytes[f0.payloadStart + i] != bytes[f1.payloadStart + i]) {
                        same = false
                        break
                    }
                }
                if (same) return false
            }
            return true
        }

        private fun hashAdtsFrameWindow64(bytes: ByteArray, frames: List<AdtsFrameSpan>, startIdx: Int): Long {
            var h = FNV64_OFFSET
            for (k in 0 until 4) {
                val f = frames[startIdx + k]
                val len = f.frameEnd - f.payloadStart
                h = (h xor (len and 0xFF).toLong()) * FNV64_PRIME
                h = (h xor ((len ushr 8) and 0xFF).toLong()) * FNV64_PRIME
                for (p in f.payloadStart until f.frameEnd) {
                    h = (h xor (bytes[p].toLong() and 0xFFL)) * FNV64_PRIME
                }
            }
            return h
        }

        private fun patchPrivTimestamp(bytes: ByteArray, privPayloadOffset: Int, mediaStartUs: Long): ByteArray {
            if (privPayloadOffset < 0 || privPayloadOffset + 8 > bytes.size) return bytes
            val out = bytes.copyOf()
            val pts90k = ((mediaStartUs * 90L) / 1_000L) and 0x1FFFFFFFFL
            for (i in 0 until 8) {
                out[privPayloadOffset + i] = ((pts90k ushr ((7 - i) * 8)) and 0xFFL).toByte()
            }
            return out
        }

        private fun indexOfBytes(haystack: ByteArray, needle: ByteArray, start: Int, endExclusive: Int): Int {
            val limit = endExclusive - needle.size
            if (limit < start) return -1
            outer@ for (i in start..limit) {
                for (j in needle.indices) {
                    if (haystack[i + j] != needle[j]) continue@outer
                }
                return i
            }
            return -1
        }

        internal fun parseSegmentSummaryForTest(rawBytes: ByteArray): Pair<Int, Int> {
            val parsed = parseAacSegment(rawBytes, DEFAULT_SEGMENT_US, playlistIsAdTitle = false)
            return parsed.id3End to parsed.frames.size
        }

        internal fun hashWindowHexForTest(rawBytes: ByteArray): List<String> {
            val parsed = parseAacSegment(rawBytes, DEFAULT_SEGMENT_US, playlistIsAdTitle = false)
            return parsed.offsetMsByHash.keys.map { it.toULong().toString(16).padStart(16, '0') }
        }

        private fun findConsensusOffset(deltas: List<Long>): Pair<Long, Int>? {
            if (deltas.isEmpty()) return null
            if (deltas.size == 1) return deltas[0] to 1
            val sorted = deltas.sorted()
            var bestStart = 0
            var bestCount = 0
            var left = 0
            for (right in sorted.indices) {
                while (sorted[right] - sorted[left] > 80L) {
                    left++
                }
                val count = right - left + 1
                if (count > bestCount) {
                    bestCount = count
                    bestStart = left
                }
            }
            val cluster = sorted.subList(bestStart, bestStart + bestCount)
            val median = cluster[cluster.size / 2]
            return median to bestCount
        }
    }
}
