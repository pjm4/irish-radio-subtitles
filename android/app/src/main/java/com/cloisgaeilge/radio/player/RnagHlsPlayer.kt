package com.cloisgaeilge.radio.player

import android.content.Context
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Metadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.hls.HlsManifest
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.hls.playlist.HlsMediaPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistTracker
import androidx.media3.extractor.metadata.id3.PrivFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import com.cloisgaeilge.radio.data.AdSubtitleEntry
import com.cloisgaeilge.radio.data.BufferedAdRunInfo
import com.cloisgaeilge.radio.data.MatchedAdSubtitles
import com.cloisgaeilge.radio.data.SubtitleSegment
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class PlayerSnapshot(
    val isPlaying: Boolean = false,
    val playWhenReady: Boolean = false,
    val isLiveStreamActive: Boolean = false,
    val isLocalReplay: Boolean = false,
    val hasBufferedAudio: Boolean = false,
    val pausedByAudioFocusLoss: Boolean = false,
    val isBuffering: Boolean = false,
    val isAdPlaying: Boolean = false,
    val activeAdCueId: String = "",
    val activeAdId: String = "",
    val activeAdTlenMs: Long = 0L,
    val activeAdMediaPosMs: Long = -1L,
    val playbackUtcMs: Long = 0L,
    val liveOffsetMs: Long = 0L,
    val isBehindLive: Boolean = false,
    val bufferStartUtcMs: Long = 0L,
    val bufferEndUtcMs: Long = 0L,
    val liveFrontierUtcMs: Long = 0L,
    val bufferedDurationMs: Long = 0L,
    val discontinuityGaps: List<Pair<Long, Long>> = emptyList(),
    val bufferGeneration: Int = 0,
    val hasProgramDateTime: Boolean = false,
    val calibration: CalibrationStatus = CalibrationStatus(),
    val playbackSpeed: Float = 1.0f,
    val errorMessage: String? = null,
)

/**
 * Direct RTÉ Raidió na Gaeltachta HLS player built on Media3 ExoPlayer with a volatile,
 * RAM-only rolling buffer (~184s total: ~2 min scrub-back + 38s live-edge offset + ~26s cushion,
 * zero disk writes, cleared immediately on Stop/exit). Streams straight from RTÉ (0 server audio
 * bandwidth), holds a ~38s live-edge target offset so subtitles are ready ahead of playback, maps
 * every playback position directly to exact broadcast UTC via segment metadata, and lets users
 * scrub back/forth across the rolling 2-minute window in RAM.
 */
@OptIn(UnstableApi::class)
class RnagHlsPlayer(context: Context) {

    private val window = Timeline.Window()
    private val ramBuffer = HlsRamBuffer(maxBufferDurationMs = HlsRamBuffer.DEFAULT_MAX_BUFFER_MS)
    private val audioLevelProcessor = AudioLevelProcessor()
    val audioLevelSource: AudioLevelSource = audioLevelProcessor
    private val _state = MutableStateFlow(PlayerSnapshot())
    val state: StateFlow<PlayerSnapshot> = _state.asStateFlow()

    private var activeAdKey: String? = null
    private var activeAdEndPtsMs: Long = C.TIME_UNSET
    private var activeAdPlayedMs: Long = 0L
    private var activeAdRemainingMs: Long = 0L
    private var lastAdTickElapsedMs: Long = 0L
    private var hasSeenAnyMetadata: Boolean = false
    private val expiredAdKeys = mutableSetOf<String>()

    private var livePausedAtElapsedMs: Long = 0L
    private var isLiveMode: Boolean = false
    private var isLocalReplaySource: Boolean = false
    private var isTimeshiftedBehindLive: Boolean = false
    private var pausedByAudioFocusLoss: Boolean = false
    private var lastBehindLiveRetryElapsedMs: Long = 0L
    private var bufferGeneration: Int = 0
    private var lastStreamUrl: String = ""
    private var lastKnownPlaybackUtcMs: Long = 0L
    private var pendingLiveSeekUtcMs: Long = 0L
    private var pendingSeekToLiveFrontier: Boolean = false
    private var forceFrontierSeek: Boolean = false
    private var trackedLiveFrontierUtcMs: Long = 0L
    private var lastFrontierTickElapsedMs: Long = 0L
    private var lastFrontierCalOffsetMs: Long? = null
    private var lastSyncLogElapsedMs: Long = 0L

    private val exoPlayer: ExoPlayer = run {
        val appContext = context.applicationContext
        val renderersFactory = object : DefaultRenderersFactory(appContext) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink {
                return DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .setAudioProcessors(arrayOf(audioLevelProcessor))
                    .build()
            }
        }
        ExoPlayer.Builder(appContext, renderersFactory)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
    }

    private fun resetAdTracking() {
        activeAdKey = null
        activeAdEndPtsMs = C.TIME_UNSET
        activeAdPlayedMs = 0L
        activeAdRemainingMs = 0L
        lastAdTickElapsedMs = 0L
        hasSeenAnyMetadata = false
        expiredAdKeys.clear()
    }

    private fun expireActiveAd() {
        activeAdKey?.let { expiredAdKeys.add(it) }
        activeAdKey = null
        activeAdEndPtsMs = C.TIME_UNSET
        activeAdPlayedMs = 0L
        activeAdRemainingMs = 0L
        lastAdTickElapsedMs = 0L
        _state.value = _state.value.copy(isAdPlaying = false)
    }

    private data class ResolvedPlayback(
        val utcMs: Long,
        val isAd: Boolean,
        val hasSegmentMeta: Boolean,
        val adCueId: String = "",
        val adId: String = "",
        val adTlenMs: Long = 0L,
        val adMediaPosMs: Long = -1L,
    )

    private fun resolvePlayback(
        window: Timeline.Window,
        playlist: HlsMediaPlaylist?,
        posMs: Long,
    ): ResolvedPlayback {
        if (playlist != null && playlist.segments.isNotEmpty()) {
            val firstSeq = playlist.mediaSequence
            val posUs = posMs * 1_000L
            var matchedIdx = -1
            for (i in playlist.segments.indices) {
                val seg = playlist.segments[i]
                val segEndUs = seg.relativeStartTimeUs + seg.durationUs
                if (posUs < segEndUs || i == playlist.segments.lastIndex) {
                    matchedIdx = i
                    break
                }
            }
            if (matchedIdx >= 0) {
                val seg = playlist.segments[matchedIdx]
                val localSeq = firstSeq + matchedIdx
                val meta = ramBuffer.getSegmentMetaForPlayback(localSeq)
                if (meta != null) {
                    val offsetInSegMs = ((posUs - seg.relativeStartTimeUs) / 1_000L)
                        .coerceIn(0L, meta.durationMs)
                    if (meta.isAd) {
                        val mediaPosMs = (meta.mediaStartUs / 1_000L) + offsetInSegMs
                        return ResolvedPlayback(
                            utcMs = 0L,
                            isAd = true,
                            hasSegmentMeta = true,
                            adCueId = meta.adCueId,
                            adId = meta.adId,
                            adTlenMs = meta.adTlenMs,
                            adMediaPosMs = mediaPosMs,
                        )
                    }
                    return ResolvedPlayback(
                        utcMs = meta.startUtcMs + offsetInSegMs,
                        isAd = false,
                        hasSegmentMeta = true,
                    )
                }
            }
        }
        if (window.windowStartTimeMs != C.TIME_UNSET) {
            return ResolvedPlayback(
                utcMs = window.windowStartTimeMs + posMs,
                isAd = false,
                hasSegmentMeta = false,
            )
        }
        return ResolvedPlayback(utcMs = 0L, isAd = false, hasSegmentMeta = false)
    }

    private fun parsePrivPtsMs(frame: PrivFrame): Long {
        if (frame.owner != APPLE_PTS_PRIV_OWNER || frame.privateData.size != 8) return C.TIME_UNSET
        var pts90k = 0L
        for (b in frame.privateData) {
            pts90k = (pts90k shl 8) or (b.toLong() and 0xFFL)
        }
        return pts90k / 90L
    }

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            refreshClock()
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady) {
                if (isLiveMode) {
                    if (livePausedAtElapsedMs == 0L) {
                        livePausedAtElapsedMs = SystemClock.elapsedRealtime()
                    }
                    pausedByAudioFocusLoss = (
                        reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS ||
                            reason == Player.PLAY_WHEN_READY_CHANGE_REASON_SUPPRESSED_TOO_LONG
                        )
                    isLiveMode = false
                    // Always enter paused buffering on pause OR audio focus loss so the 2-minute
                    // buffer cap is strictly enforced and RTÉ downloads can never run indefinitely.
                    ramBuffer.enterPausedBuffering(lastKnownPlaybackUtcMs)
                } else {
                    pausedByAudioFocusLoss = false
                }
            } else if (isLiveMode) {
                pausedByAudioFocusLoss = false
                livePausedAtElapsedMs = 0L
            }
            refreshClock()
        }

        override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
            if (playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS) {
                if (isLiveMode && livePausedAtElapsedMs == 0L) {
                    livePausedAtElapsedMs = SystemClock.elapsedRealtime()
                }
            } else if (playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE) {
                val suppressedForMs = if (isLiveMode && livePausedAtElapsedMs > 0L) {
                    SystemClock.elapsedRealtime() - livePausedAtElapsedMs
                } else {
                    0L
                }
                if (isLiveMode) {
                    livePausedAtElapsedMs = 0L
                    if (exoPlayer.playWhenReady && suppressedForMs >= PAUSE_FRESH_RESTART_MS && lastStreamUrl.isNotBlank()) {
                        resumeLiveAtNewEdge(lastStreamUrl)
                        return
                    }
                }
            }
            refreshClock()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (
                playbackState == Player.STATE_ENDED &&
                isLocalReplaySource &&
                exoPlayer.playWhenReady &&
                lastStreamUrl.isNotBlank() &&
                ramBuffer.hasBufferedAudio()
            ) {
                resumeLiveAtNewEdge(lastStreamUrl)
                return
            }
            refreshClock()
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            if (isLiveMode && !timeline.isEmpty) {
                if (pendingSeekToLiveFrontier) {
                    if (!forceFrontierSeek && exoPlayer.playbackState == Player.STATE_READY && exoPlayer.currentPosition > 2_000L) {
                        // Already playing smoothly on cold start — avoid a jarring late frontier seek
                        pendingSeekToLiveFrontier = false
                    } else if (seekToLiveFrontierInTimeline(requireFullFrontier = !forceFrontierSeek)) {
                        pendingSeekToLiveFrontier = false
                        forceFrontierSeek = false
                        isTimeshiftedBehindLive = false
                    }
                } else if (pendingLiveSeekUtcMs > 0L) {
                    val target = pendingLiveSeekUtcMs
                    timeline.getWindow(exoPlayer.currentMediaItemIndex, window)
                    val playlist = (window.manifest as? HlsManifest)?.mediaPlaylist
                    val currentResolved = resolvePlayback(window, playlist, exoPlayer.currentPosition.coerceAtLeast(0L))
                    if (currentResolved.hasSegmentMeta && !currentResolved.isAd && abs(currentResolved.utcMs - target) <= 600L) {
                        pendingLiveSeekUtcMs = 0L
                    } else if (seekInLiveTimeline(target)) {
                        pendingLiveSeekUtcMs = 0L
                    }
                }
            }
            refreshClock()
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            refreshClock()
        }

        override fun onPlayerError(error: PlaybackException) {
            if (!exoPlayer.playWhenReady || (!isLiveMode && error.cause is HlsPlaylistTracker.PlaylistStuckException)) {
                // Paused in background (e.g. live playlist stuck after ~35s while ingestion paused) — never auto-play or show error
                refreshClock()
                return
            }
            if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                val now = SystemClock.elapsedRealtime()
                if (now - lastBehindLiveRetryElapsedMs > 10_000L && ramBuffer.hasBufferedAudio()) {
                    lastBehindLiveRetryElapsedMs = now
                    isTimeshiftedBehindLive = false
                    exoPlayer.seekToDefaultPosition()
                    exoPlayer.prepare()
                    refreshClock()
                    return
                }
                if (lastStreamUrl.isNotBlank()) {
                    startLive(lastStreamUrl)
                    return
                }
            }
            // Stop background RTÉ polling when ExoPlayer enters a fatal error state so offline
            // playback errors never keep retrying in the background until the user taps Retry/Play.
            isLiveMode = false
            ramBuffer.pauseIngestion()
            _state.value = _state.value.copy(
                isPlaying = false,
                isBuffering = false,
                isLiveStreamActive = false,
                errorMessage = error.localizedMessage ?: "HLS playback error",
            )
        }

        override fun onMetadata(metadata: Metadata) {
            var sawAdTag = false
            var sawBroadcastEncoder = false
            var cueId = ""
            var adId = ""
            var tlenMs: Long? = null
            var ptsMs = C.TIME_UNSET

            for (i in 0 until metadata.length()) {
                when (val entry = metadata.get(i)) {
                    is PrivFrame -> {
                        val parsedPts = parsePrivPtsMs(entry)
                        if (parsedPts != C.TIME_UNSET) ptsMs = parsedPts
                    }
                    is TextInformationFrame -> {
                        val desc = entry.description.orEmpty()
                        val vals = entry.values
                        when {
                            desc.equals("ad_vast", ignoreCase = true) ||
                                (desc.equals("cue_type", ignoreCase = true) && vals.any { it.equals("ad", ignoreCase = true) }) ||
                                (entry.id == "TIT2" && vals.any { it.contains("advertisement", ignoreCase = true) }) -> {
                                sawAdTag = true
                            }
                            desc.equals("cue_id", ignoreCase = true) -> {
                                cueId = vals.firstOrNull().orEmpty().trim()
                            }
                            desc.equals("ad_id", ignoreCase = true) -> {
                                adId = vals.firstOrNull().orEmpty().trim()
                            }
                            entry.id == "TLEN" -> {
                                tlenMs = vals.firstOrNull()?.trim()?.toLongOrNull()
                            }
                            entry.id == "TENC" -> {
                                sawBroadcastEncoder = true
                            }
                        }
                    }
                }
            }

            val isFirstMetadata = !hasSeenAnyMetadata
            hasSeenAnyMetadata = true

            if (sawAdTag) {
                val adKey = cueId.ifBlank { adId }.ifBlank { "default_ad" }
                if (expiredAdKeys.contains(adKey)) {
                    return
                }
                val durationMs = (tlenMs ?: DEFAULT_AD_DURATION_MS).coerceIn(10_000L, 60_000L)
                if (adKey != activeAdKey) {
                    activeAdKey?.let { expiredAdKeys.add(it) }
                    activeAdKey = adKey
                    val elapsedIntoFirstAdMs = if (isFirstMetadata && ptsMs != C.TIME_UNSET && ptsMs in 0L until durationMs) {
                        ptsMs
                    } else {
                        0L
                    }
                    val remainingMs = (durationMs - elapsedIntoFirstAdMs).coerceAtLeast(1_000L)
                    activeAdEndPtsMs = if (ptsMs != C.TIME_UNSET) {
                        (ptsMs - elapsedIntoFirstAdMs) + durationMs
                    } else {
                        C.TIME_UNSET
                    }
                    activeAdPlayedMs = 0L
                    activeAdRemainingMs = remainingMs
                    lastAdTickElapsedMs = SystemClock.elapsedRealtime()
                    _state.value = _state.value.copy(isAdPlaying = true)
                } else if (
                    ptsMs != C.TIME_UNSET &&
                    activeAdEndPtsMs != C.TIME_UNSET &&
                    ptsMs >= activeAdEndPtsMs - AD_END_TOLERANCE_MS
                ) {
                    expireActiveAd()
                    refreshClock()
                }
            } else if (sawBroadcastEncoder && _state.value.isAdPlaying) {
                expireActiveAd()
                refreshClock()
            }
        }
    }

    init {
        exoPlayer.addListener(listener)
    }

    private fun attachLiveMediaSource(
        targetLiveOffsetMs: Long = DEFAULT_LIVE_OFFSET_MS,
        initialPositionMs: Long = C.TIME_UNSET,
    ) {
        val mediaItem = MediaItem.Builder()
            .setUri(HlsRamBuffer.PLAYLIST_URI)
            .setMimeType(MimeTypes.APPLICATION_M3U8)
            .setLiveConfiguration(
                MediaItem.LiveConfiguration.Builder()
                    .setTargetOffsetMs(targetLiveOffsetMs)
                    .setMinOffsetMs(10_000L)
                    .setMaxOffsetMs(HlsRamBuffer.DEFAULT_MAX_BUFFER_MS)
                    .setMinPlaybackSpeed(1.0f)
                    .setMaxPlaybackSpeed(1.0f)
                    .build()
            )
            .build()

        val mediaSource = HlsMediaSource.Factory(ramBuffer.dataSourceFactory)
            .setAllowChunklessPreparation(true)
            .createMediaSource(mediaItem)

        isLocalReplaySource = false
        isLiveMode = true
        if (initialPositionMs != C.TIME_UNSET) {
            exoPlayer.setMediaSource(mediaSource, initialPositionMs)
        } else {
            exoPlayer.setMediaSource(mediaSource)
        }
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
    }

    suspend fun calibrateTimingsAsync(feedSegments: List<SubtitleSegment>) {
        val updated = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            ramBuffer.calibrateAgainstPublisher(feedSegments)
        }
        val cal = ramBuffer.getCalibrationStatus()
        if (updated || cal != _state.value.calibration) {
            refreshClock()
        }
    }

    fun isActivelyIngesting(): Boolean = ramBuffer.isActivelyIngesting()

    fun getBufferedAdRuns(): List<BufferedAdRunInfo> = ramBuffer.getBufferedAdRuns()

    fun getBufferedAdMediaRangeMs(cueId: String): Pair<Long, Long>? =
        ramBuffer.getBufferedAdMediaRangeMs(cueId)

    fun matchAdCandidates(cueId: String, candidates: List<AdSubtitleEntry>): MatchedAdSubtitles? =
        ramBuffer.matchAdCandidates(cueId, candidates)

    fun exportAdAudioBytes(cueId: String): ByteArray? = ramBuffer.exportAdAudioBytes(cueId)

    /**
     * Seeks inside the currently buffered pre-roll ad timeline to replay a tapped ad subtitle line.
     */
    fun seekToAdMediaPosMs(targetMediaPosMs: Long, autoPlay: Boolean = true): Boolean {
        val timeline = exoPlayer.currentTimeline
        if (timeline.isEmpty) return false
        timeline.getWindow(exoPlayer.currentMediaItemIndex, window)
        val duration = window.durationMs
        if (duration <= 0L || duration == C.TIME_UNSET) return false
        val playlist = (window.manifest as? HlsManifest)?.mediaPlaylist ?: return false
        if (playlist.segments.isEmpty()) return false

        val firstSeq = playlist.mediaSequence
        var resolvedPos = C.TIME_UNSET
        for (i in playlist.segments.indices) {
            val seg = playlist.segments[i]
            val meta = ramBuffer.getSegmentMeta(firstSeq + i) ?: continue
            if (!meta.isAd) continue
            val segMediaStartMs = meta.mediaStartUs / 1_000L
            val segMediaEndMs = segMediaStartMs + meta.durationMs
            val segStartPosMs = (seg.relativeStartTimeUs + 999L) / 1_000L
            if (targetMediaPosMs in segMediaStartMs until segMediaEndMs) {
                resolvedPos = segStartPosMs + (targetMediaPosMs - segMediaStartMs)
                break
            }
            if (targetMediaPosMs < segMediaStartMs) {
                resolvedPos = segStartPosMs
                break
            }
        }
        if (resolvedPos == C.TIME_UNSET) return false
        exoPlayer.seekTo(resolvedPos.coerceIn(0L, (duration - 250L).coerceAtLeast(0L)))
        if (autoPlay) {
            if (!isLiveMode && !isLocalReplaySource && ramBuffer.isPausedBufferingActive()) {
                ramBuffer.exitPausedBuffering()
                isLiveMode = true
                pausedByAudioFocusLoss = false
                livePausedAtElapsedMs = 0L
            }
            exoPlayer.playWhenReady = true
        }
        refreshClock()
        return true
    }

    fun startLive(streamUrl: String, targetLiveOffsetMs: Long = DEFAULT_LIVE_OFFSET_MS) {
        lastStreamUrl = streamUrl
        livePausedAtElapsedMs = 0L
        pausedByAudioFocusLoss = false
        lastBehindLiveRetryElapsedMs = 0L
        lastKnownPlaybackUtcMs = 0L
        pendingLiveSeekUtcMs = 0L
        pendingSeekToLiveFrontier = true
        forceFrontierSeek = false
        isTimeshiftedBehindLive = false
        trackedLiveFrontierUtcMs = 0L
        lastFrontierTickElapsedMs = 0L
        lastFrontierCalOffsetMs = null
        bufferGeneration++
        resetAdTracking()

        ramBuffer.startFresh(streamUrl)

        _state.value = _state.value.copy(
            errorMessage = null,
            isAdPlaying = false,
            activeAdCueId = "",
            activeAdId = "",
            activeAdTlenMs = 0L,
            activeAdMediaPosMs = -1L,
            isLiveStreamActive = true,
            isLocalReplay = false,
            playbackUtcMs = 0L,
            bufferStartUtcMs = 0L,
            bufferEndUtcMs = 0L,
            liveFrontierUtcMs = 0L,
            bufferedDurationMs = 0L,
            discontinuityGaps = emptyList(),
            bufferGeneration = bufferGeneration,
            hasProgramDateTime = false,
            calibration = CalibrationStatus(),
        )
        attachLiveMediaSource(targetLiveOffsetMs)
        refreshClock()
    }

    fun isPlayRequested(): Boolean {
        return exoPlayer.playWhenReady &&
            exoPlayer.playbackState != Player.STATE_IDLE &&
            exoPlayer.playbackState != Player.STATE_ENDED
    }

    fun isLiveStreamRequested(): Boolean {
        return isLiveMode && isPlayRequested()
    }

    fun pauseBackgroundIngestion() {
        if (!isLiveMode) {
            ramBuffer.pauseIngestion()
        }
    }

    fun resumeIfInterruptedByAudioFocus(streamUrl: String): Boolean {
        if (!pausedByAudioFocusLoss) return false
        val targetUrl = streamUrl.ifBlank { lastStreamUrl }
        if (targetUrl.isBlank()) {
            pausedByAudioFocusLoss = false
            return false
        }
        play(targetUrl)
        return true
    }

    fun play(streamUrl: String) {
        val targetUrl = streamUrl.ifBlank { lastStreamUrl }
        lastStreamUrl = targetUrl
        pausedByAudioFocusLoss = false
        val pausedForMs = if (livePausedAtElapsedMs > 0L) SystemClock.elapsedRealtime() - livePausedAtElapsedMs else 0L
        livePausedAtElapsedMs = 0L

        if (!ramBuffer.hasBufferedAudio()) {
            startLive(targetUrl)
            return
        }

        if (isLocalReplaySource) {
            if (exoPlayer.playbackState == Player.STATE_ENDED || exoPlayer.playbackState == Player.STATE_IDLE) {
                resumeLiveAtNewEdge(targetUrl)
            } else {
                _state.value = _state.value.copy(errorMessage = null)
                exoPlayer.playWhenReady = true
                refreshClock()
            }
            return
        }

        val (bufStartUtcMs, bufEndUtcMs) = ramBuffer.getBufferWindowUtcMs()
        val hasBroadcastBuffer = bufEndUtcMs > bufStartUtcMs
        val estLiveEdgeUtcMs = ramBuffer.getEstimatedLiveEdgeUtcMs()
        val currentLiveOffsetMs = if (lastKnownPlaybackUtcMs > 0L && estLiveEdgeUtcMs > lastKnownPlaybackUtcMs) {
            estLiveEdgeUtcMs - lastKnownPlaybackUtcMs
        } else {
            0L
        }
        val pausedWithinBuffer = ramBuffer.isPausedBufferingActive()
        val canResumeLiveInPlace = pausedWithinBuffer &&
            exoPlayer.playbackState != Player.STATE_IDLE &&
            exoPlayer.playbackState != Player.STATE_ENDED &&
            !exoPlayer.currentTimeline.isEmpty

        if (canResumeLiveInPlace) {
            ramBuffer.exitPausedBuffering()
            if (hasBroadcastBuffer && (pausedForMs >= 1_000L || currentLiveOffsetMs > LIVE_DRIFT_THRESHOLD_MS)) {
                isTimeshiftedBehindLive = true
            }
            _state.value = _state.value.copy(errorMessage = null)
            isLiveMode = true
            exoPlayer.playWhenReady = true
            refreshClock()
            return
        }

        val hasRemainingAudio = lastKnownPlaybackUtcMs > 0L && lastKnownPlaybackUtcMs < bufEndUtcMs - 1_500L
        val withinResumeWindow = !ramBuffer.isPausedBeyondBuffer() &&
            currentLiveOffsetMs <= DEFAULT_LIVE_OFFSET_MS + PAUSE_RESUME_WINDOW_MS
        val needsReattach = exoPlayer.playbackState == Player.STATE_IDLE ||
            exoPlayer.playbackState == Player.STATE_ENDED ||
            pausedForMs >= 15_000L ||
            !pausedWithinBuffer

        if (needsReattach) {
            if (hasRemainingAudio && withinResumeWindow) {
                resumeLiveFromUtcMs(targetUrl, lastKnownPlaybackUtcMs)
            } else {
                resumeLiveAtNewEdge(targetUrl)
            }
            return
        }

        if (hasBroadcastBuffer && pausedForMs >= 1_000L) {
            isTimeshiftedBehindLive = true
        }
        ramBuffer.resumeIngestion(targetUrl, waitForFreshBatch = false)
        _state.value = _state.value.copy(errorMessage = null)
        isLiveMode = true
        exoPlayer.playWhenReady = true
        refreshClock()
    }

    /**
     * Resumes live ingestion and starts live playback from a specific UTC timestamp already in RAM
     * (e.g. when tapping or resuming the last card after a pause) so new live audio & subtitle cards
     * seamlessly follow after the card finishes, preserving pre-pause cards with a discontinuity gap.
     */
    fun resumeLiveFromUtcMs(streamUrl: String, targetUtcMs: Long) {
        val targetUrl = streamUrl.ifBlank { lastStreamUrl }
        lastStreamUrl = targetUrl
        pausedByAudioFocusLoss = false
        val pausedForMs = if (livePausedAtElapsedMs > 0L) SystemClock.elapsedRealtime() - livePausedAtElapsedMs else 0L
        livePausedAtElapsedMs = 0L

        if (!ramBuffer.hasBufferedAudio()) {
            startLive(targetUrl)
            return
        }

        isTimeshiftedBehindLive = true
        val pausedWithinBuffer = ramBuffer.isPausedBufferingActive()
        if (pausedWithinBuffer) {
            ramBuffer.exitPausedBuffering()
        } else {
            ramBuffer.resumeIngestion(targetUrl, waitForFreshBatch = false)
        }
        _state.value = _state.value.copy(errorMessage = null)

        val canReuseLivePlayer = !isLocalReplaySource &&
            exoPlayer.playbackState != Player.STATE_IDLE &&
            exoPlayer.playbackState != Player.STATE_ENDED &&
            !exoPlayer.currentTimeline.isEmpty &&
            (isLiveMode || pausedWithinBuffer || pausedForMs < 15_000L)

        if (canReuseLivePlayer) {
            isLiveMode = true
            pendingLiveSeekUtcMs = 0L
            pendingSeekToLiveFrontier = false
            val timeline = exoPlayer.currentTimeline
            timeline.getWindow(exoPlayer.currentMediaItemIndex, window)
            val playlist = (window.manifest as? HlsManifest)?.mediaPlaylist
            val currentResolved = resolvePlayback(window, playlist, exoPlayer.currentPosition.coerceAtLeast(0L))
            if (!currentResolved.hasSegmentMeta || currentResolved.isAd || abs(currentResolved.utcMs - targetUtcMs) > 900L) {
                seekInLiveTimeline(targetUtcMs)
            }
            exoPlayer.playWhenReady = true
            refreshClock()
            return
        }

        val initialPosMs = ramBuffer.resolveReplayPositionMs(targetUtcMs) ?: C.TIME_UNSET
        pendingSeekToLiveFrontier = false
        forceFrontierSeek = false
        pendingLiveSeekUtcMs = targetUtcMs
        attachLiveMediaSource(initialPositionMs = initialPosMs)
        refreshClock()
    }

    /**
     * Resumes live ingestion while keeping existing pre-pause segments in RAM, waits for the first
     * fresh post-pause batch to land, and starts playback at the live frontier (~18s behind edge).
     */
    fun resumeLiveAtNewEdge(streamUrl: String) {
        val targetUrl = streamUrl.ifBlank { lastStreamUrl }
        lastStreamUrl = targetUrl
        pausedByAudioFocusLoss = false
        livePausedAtElapsedMs = 0L

        if (!ramBuffer.hasBufferedAudio()) {
            startLive(targetUrl)
            return
        }

        pendingLiveSeekUtcMs = 0L
        pendingSeekToLiveFrontier = true
        forceFrontierSeek = true
        isTimeshiftedBehindLive = false
        ramBuffer.resumeIngestion(targetUrl, waitForFreshBatch = true)
        val initialPosMs = ramBuffer.resolveLiveFrontierPositionMs(DEFAULT_LIVE_OFFSET_MS) ?: C.TIME_UNSET
        _state.value = _state.value.copy(errorMessage = null)
        attachLiveMediaSource(initialPositionMs = initialPosMs)
        refreshClock()
    }

    /**
     * Resumes local RAM replay from the current paused position without waking ABAIR/upstream ingestion
     * (playing through the last buffered card will automatically transition back to live).
     */
    fun resumeCurrentReplay(): Boolean {
        if (!ramBuffer.hasBufferedAudio()) return false
        pausedByAudioFocusLoss = false
        _state.value = _state.value.copy(errorMessage = null)
        if (
            isLocalReplaySource &&
            exoPlayer.playbackState != Player.STATE_IDLE &&
            exoPlayer.playbackState != Player.STATE_ENDED
        ) {
            exoPlayer.playWhenReady = true
            refreshClock()
            return true
        }
        val targetUtc = lastKnownPlaybackUtcMs
        if (targetUtc > 0L) {
            return seekToUtcMs(targetUtc, autoPlay = true)
        }
        return false
    }

    fun pause() {
        pausedByAudioFocusLoss = false
        pendingLiveSeekUtcMs = 0L
        pendingSeekToLiveFrontier = false
        forceFrontierSeek = false
        if (isLiveMode) {
            if (livePausedAtElapsedMs == 0L) {
                livePausedAtElapsedMs = SystemClock.elapsedRealtime()
            }
            isLiveMode = false
        }
        if (!isLocalReplaySource && ramBuffer.hasBufferedAudio()) {
            ramBuffer.enterPausedBuffering(lastKnownPlaybackUtcMs)
        } else {
            ramBuffer.pauseIngestion()
        }
        if (exoPlayer.playbackState == Player.STATE_IDLE || exoPlayer.playbackState == Player.STATE_ENDED) {
            refreshClock()
            return
        }
        exoPlayer.playWhenReady = false
        refreshClock()
    }

    fun stop() {
        exoPlayer.stop()
        exoPlayer.clearMediaItems()
        ramBuffer.stopAndClear()
        livePausedAtElapsedMs = 0L
        isLiveMode = false
        isLocalReplaySource = false
        isTimeshiftedBehindLive = false
        pausedByAudioFocusLoss = false
        lastBehindLiveRetryElapsedMs = 0L
        lastKnownPlaybackUtcMs = 0L
        pendingLiveSeekUtcMs = 0L
        pendingSeekToLiveFrontier = false
        forceFrontierSeek = false
        trackedLiveFrontierUtcMs = 0L
        lastFrontierTickElapsedMs = 0L
        lastFrontierCalOffsetMs = null
        bufferGeneration++
        resetAdTracking()
        _state.value = PlayerSnapshot(
            playbackSpeed = _state.value.playbackSpeed,
            bufferGeneration = bufferGeneration,
        )
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.75f, 1.25f)
        audioLevelProcessor.setPlaybackSpeed(clamped)
        exoPlayer.playbackParameters = PlaybackParameters(clamped)
        _state.value = _state.value.copy(playbackSpeed = clamped)
    }

    private fun findEarliestPlayableInPlaylist(playlist: HlsMediaPlaylist?): Pair<Long, Long>? {
        if (playlist == null || playlist.segments.isEmpty()) return null
        val firstSeq = playlist.mediaSequence
        for (i in playlist.segments.indices) {
            val seg = playlist.segments[i]
            val meta = ramBuffer.getSegmentMeta(firstSeq + i) ?: continue
            if (meta.isAd) continue
            return ((seg.relativeStartTimeUs + 999L) / 1_000L) to meta.startUtcMs
        }
        return null
    }

    private fun findEarliestBufferedPosMs(playlist: HlsMediaPlaylist?): Long {
        if (playlist == null || playlist.segments.isEmpty()) return 0L
        val firstSeq = playlist.mediaSequence
        for (i in playlist.segments.indices) {
            val seg = playlist.segments[i]
            if (ramBuffer.getSegmentMeta(firstSeq + i) != null) {
                return (seg.relativeStartTimeUs + 999L) / 1_000L
            }
        }
        return 0L
    }

    private fun resolvePositionInPlaylistForUtcMs(
        playlist: HlsMediaPlaylist?,
        targetUtcMs: Long,
    ): Long? {
        if (playlist == null || playlist.segments.isEmpty()) return null
        val firstSeq = playlist.mediaSequence
        var fallbackPosMs: Long? = null
        for (i in playlist.segments.indices) {
            val seg = playlist.segments[i]
            val meta = ramBuffer.getSegmentMeta(firstSeq + i) ?: continue
            if (meta.isAd) continue
            val segStartPosMs = (seg.relativeStartTimeUs + 999L) / 1_000L
            if (targetUtcMs in meta.startUtcMs until meta.endUtcMs) {
                return segStartPosMs + (targetUtcMs - meta.startUtcMs)
            }
            if (targetUtcMs < meta.startUtcMs) {
                return segStartPosMs
            }
            fallbackPosMs = segStartPosMs + meta.durationMs
        }
        return fallbackPosMs
    }

    fun seekRelativeMs(deltaMs: Long) {
        val timeline = exoPlayer.currentTimeline
        if (timeline.isEmpty) return
        timeline.getWindow(exoPlayer.currentMediaItemIndex, window)
        val duration = window.durationMs
        if (duration <= 0L || duration == C.TIME_UNSET) return
        val playlist = (window.manifest as? HlsManifest)?.mediaPlaylist
        val curPos = exoPlayer.currentPosition.coerceAtLeast(0L)
        val currentResolved = resolvePlayback(window, playlist, curPos)
        val minPosMs = if (currentResolved.isAd) {
            findEarliestBufferedPosMs(playlist).coerceIn(0L, duration)
        } else {
            val minBroadcastPosMs = (findEarliestPlayableInPlaylist(playlist)?.first ?: 0L).coerceIn(0L, duration)
            val rollingFloorPosMs = if (deltaMs < 0L && trackedLiveFrontierUtcMs > 0L) {
                val targetFloorUtc = trackedLiveFrontierUtcMs - MAX_SCRUB_BACK_MS
                resolvePositionInPlaylistForUtcMs(playlist, targetFloorUtc)
                    ?.coerceIn(minBroadcastPosMs, duration)
                    ?: minBroadcastPosMs
            } else {
                minBroadcastPosMs
            }
            minOf(rollingFloorPosMs, maxOf(curPos, minBroadcastPosMs))
        }
        val nextPos = (curPos + deltaMs).coerceIn(minPosMs, duration)
        if (!currentResolved.isAd) {
            if (deltaMs < 0L) {
                isTimeshiftedBehindLive = true
            } else if (deltaMs > 0L && (duration - nextPos) <= LIVE_DRIFT_THRESHOLD_MS) {
                isTimeshiftedBehindLive = false
            }
        }
        if (nextPos != curPos) {
            exoPlayer.seekTo(nextPos)
        }
        refreshClock()
    }

    /**
     * Gently aligns live playback onto the live subtitle frontier when initial subtitles arrive
     * behind ExoPlayer (e.g. right after a pre-roll ad where playback entered RTÉ's live edge
     * only ~10s behind real time) without marking the session as timeshifted.
     */
    fun alignLivePlaybackToUtcMs(targetUtcMs: Long): Boolean {
        if (!isLiveMode || isLocalReplaySource || isTimeshiftedBehindLive) return false
        val estEdgeUtcMs = ramBuffer.getEstimatedLiveEdgeUtcMs()
        if (
            estEdgeUtcMs > 0L &&
            (estEdgeUtcMs - targetUtcMs) > DEFAULT_LIVE_OFFSET_MS + MAX_SUBTITLE_EDGE_CAP_BEHIND_FRONTIER_MS
        ) {
            return false
        }
        if (!seekInLiveTimeline(targetUtcMs)) return false
        isTimeshiftedBehindLive = false
        refreshClock()
        return true
    }

    /**
     * Seeks to a subtitle card's UTC timestamp inside the RAM buffer.
     * - When live streaming is active: scrubs seamlessly within the live RAM window.
     * - When paused: plays purely from the frozen local RAM VOD playlist (0 ABAIR/Gemini tokens,
     *   no RTÉ network ingestion) so the user can re-listen to what they just heard.
     */
    fun seekToUtcMs(targetUtcMs: Long, autoPlay: Boolean = true): Boolean {
        if (!ramBuffer.hasBufferedAudio()) return false

        if (!isLiveMode) {
            val replayPosMs = ramBuffer.resolveReplayPositionMs(targetUtcMs) ?: return false
            pausedByAudioFocusLoss = false
            if (livePausedAtElapsedMs == 0L) {
                livePausedAtElapsedMs = SystemClock.elapsedRealtime()
            }
            ramBuffer.pauseIngestion()
            _state.value = _state.value.copy(errorMessage = null)
            if (!isLocalReplaySource || exoPlayer.playbackState == Player.STATE_IDLE) {
                val replayItem = MediaItem.Builder()
                    .setUri(HlsRamBuffer.REPLAY_PLAYLIST_URI)
                    .setMimeType(MimeTypes.APPLICATION_M3U8)
                    .build()
                val replaySource = HlsMediaSource.Factory(ramBuffer.dataSourceFactory)
                    .setAllowChunklessPreparation(true)
                    .createMediaSource(replayItem)
                isLocalReplaySource = true
                isLiveMode = false
                exoPlayer.setMediaSource(replaySource, replayPosMs)
                exoPlayer.prepare()
                exoPlayer.playWhenReady = autoPlay
            } else {
                exoPlayer.seekTo(replayPosMs)
                if (autoPlay) {
                    exoPlayer.playWhenReady = true
                }
            }
            refreshClock()
            return true
        }

        if (!seekInLiveTimeline(targetUtcMs)) return false
        val estEdgeUtcMs = ramBuffer.getEstimatedLiveEdgeUtcMs()
        isTimeshiftedBehindLive = estEdgeUtcMs <= 0L || (estEdgeUtcMs - targetUtcMs) > LIVE_DRIFT_THRESHOLD_MS
        if (autoPlay) {
            exoPlayer.playWhenReady = true
        }
        refreshClock()
        return true
    }

    private fun seekInLiveTimeline(targetUtcMs: Long): Boolean {
        val timeline = exoPlayer.currentTimeline
        if (timeline.isEmpty) return false
        timeline.getWindow(exoPlayer.currentMediaItemIndex, window)
        val duration = window.durationMs
        if (duration <= 0L || duration == C.TIME_UNSET) return false

        val playlist = (window.manifest as? HlsManifest)?.mediaPlaylist ?: return false
        val earliestPosMs = findEarliestPlayableInPlaylist(playlist)?.first?.coerceIn(0L, duration) ?: return false
        val rawTargetPosMs = resolvePositionInPlaylistForUtcMs(playlist, targetUtcMs) ?: return false
        val maxPosMs = (duration - 250L).coerceAtLeast(earliestPosMs)
        val resolvedPos = rawTargetPosMs.coerceIn(earliestPosMs, maxPosMs)

        exoPlayer.seekTo(resolvedPos)
        return true
    }

    private fun findLatestRunStartPosMs(playlist: HlsMediaPlaylist?): Long {
        if (playlist == null || playlist.segments.isEmpty()) return 0L
        val firstSeq = playlist.mediaSequence
        var latestRunStartMs = 0L
        var prevIsAd: Boolean? = null
        for (i in playlist.segments.indices) {
            val seg = playlist.segments[i]
            val meta = ramBuffer.getSegmentMeta(firstSeq + i)
            val isAd = meta?.isAd ?: false
            val isDiscontinuity = i > 0 && (
                (meta?.isDiscontinuity == true) ||
                    seg.relativeDiscontinuitySequence > playlist.segments[i - 1].relativeDiscontinuitySequence ||
                    (prevIsAd != null && prevIsAd != isAd)
                )
            if (isDiscontinuity) {
                latestRunStartMs = (seg.relativeStartTimeUs + 999L) / 1_000L
            }
            prevIsAd = isAd
        }
        return latestRunStartMs
    }

    private fun findLatestBroadcastEndUtcMs(playlist: HlsMediaPlaylist?): Long {
        if (playlist == null || playlist.segments.isEmpty()) return 0L
        val firstSeq = playlist.mediaSequence
        for (i in playlist.segments.lastIndex downTo 0) {
            val meta = ramBuffer.getSegmentMetaForPlayback(firstSeq + i)
            if (meta != null && !meta.isAd) {
                return meta.endUtcMs
            }
        }
        return 0L
    }

    private fun seekToLiveFrontierInTimeline(requireFullFrontier: Boolean = false): Boolean {
        val timeline = exoPlayer.currentTimeline
        if (timeline.isEmpty) return false
        timeline.getWindow(exoPlayer.currentMediaItemIndex, window)
        val durationMs = window.durationMs
        if (durationMs == C.TIME_UNSET || durationMs <= 0L) return false
        val playlist = (window.manifest as? HlsManifest)?.mediaPlaylist ?: return false
        if (playlist.segments.isEmpty()) return false
        if (requireFullFrontier && durationMs < DEFAULT_LIVE_OFFSET_MS + 1_000L) {
            // Wait for at least two initial segments (~20s) before settling at the frontier
            // unless playback is already ready on a short stream.
            return exoPlayer.playbackState == Player.STATE_READY || exoPlayer.currentPosition > 1_500L
        }
        val minRunStartMs = findLatestRunStartPosMs(playlist)
        val timelineEndUtcMs = findLatestBroadcastEndUtcMs(playlist)
            .takeIf { it > 0L } ?: ramBuffer.getBufferWindowUtcMs().second
        val estLiveEdgeUtcMs = ramBuffer.getEstimatedLiveEdgeUtcMs()
        val staleEdgeCompMs = if (timelineEndUtcMs > 0L && estLiveEdgeUtcMs > timelineEndUtcMs) {
            (estLiveEdgeUtcMs - timelineEndUtcMs).coerceIn(0L, MAX_FRONTIER_STALE_COMP_MS)
        } else {
            0L
        }
        val effectiveOffsetMs = (DEFAULT_LIVE_OFFSET_MS - staleEdgeCompMs)
            .coerceAtLeast(MIN_FRONTIER_BUFFER_AHEAD_MS)
        val targetPosMs = (durationMs - effectiveOffsetMs)
            .coerceAtLeast(minRunStartMs)
            .coerceIn(0L, (durationMs - 250L).coerceAtLeast(0L))
        if (abs(exoPlayer.currentPosition - targetPosMs) > 500L) {
            exoPlayer.seekTo(targetPosMs)
        }
        return true
    }

    fun seekToLiveEdge(streamUrl: String, maxTargetUtcMs: Long = 0L) {
        val targetUrl = streamUrl.ifBlank { lastStreamUrl }
        isTimeshiftedBehindLive = false
        val (bufStartUtcMs, bufEndUtcMs) = ramBuffer.getBufferWindowUtcMs()
        val estLiveEdgeUtcMs = ramBuffer.getEstimatedLiveEdgeUtcMs()
        val bufferBehindRealTime = bufEndUtcMs > 0L && (estLiveEdgeUtcMs - bufEndUtcMs) > 12_000L
        val timelineEndUtcMs = if (!exoPlayer.currentTimeline.isEmpty) {
            exoPlayer.currentTimeline.getWindow(exoPlayer.currentMediaItemIndex, window)
            val playlist = (window.manifest as? HlsManifest)?.mediaPlaylist
            findLatestBroadcastEndUtcMs(playlist)
        } else {
            0L
        }
        val timelineBehindRam = bufEndUtcMs > 0L && (
            timelineEndUtcMs <= 0L ||
                (bufEndUtcMs - timelineEndUtcMs) > 3_000L
            )
        val pausedWithinBuffer = ramBuffer.isPausedBufferingActive()
        if (
            (isLiveMode || pausedWithinBuffer) &&
            !isLocalReplaySource &&
            !bufferBehindRealTime &&
            !timelineBehindRam &&
            !exoPlayer.currentTimeline.isEmpty &&
            exoPlayer.playbackState != Player.STATE_IDLE &&
            exoPlayer.playbackState != Player.STATE_ENDED
        ) {
            if (pausedWithinBuffer) {
                ramBuffer.exitPausedBuffering()
            }
            isLiveMode = true
            pausedByAudioFocusLoss = false
            livePausedAtElapsedMs = 0L
            pendingLiveSeekUtcMs = 0L
            pendingSeekToLiveFrontier = false
            forceFrontierSeek = false
            val frontierUtcMs = if (estLiveEdgeUtcMs > DEFAULT_LIVE_OFFSET_MS) {
                estLiveEdgeUtcMs - DEFAULT_LIVE_OFFSET_MS
            } else if (bufEndUtcMs > DEFAULT_LIVE_OFFSET_MS) {
                bufEndUtcMs - DEFAULT_LIVE_OFFSET_MS
            } else {
                0L
            }
            val useCappedSubtitleEdge = maxTargetUtcMs > 0L &&
                frontierUtcMs > 0L &&
                maxTargetUtcMs in (bufStartUtcMs + 2_000L) until frontierUtcMs &&
                (frontierUtcMs - maxTargetUtcMs) <= MAX_SUBTITLE_EDGE_CAP_BEHIND_FRONTIER_MS &&
                (estLiveEdgeUtcMs - maxTargetUtcMs) <= DEFAULT_LIVE_OFFSET_MS + MAX_SUBTITLE_EDGE_CAP_BEHIND_FRONTIER_MS
            val sought = if (useCappedSubtitleEdge) {
                seekInLiveTimeline(maxTargetUtcMs)
            } else {
                false
            }
            if (!sought && !seekToLiveFrontierInTimeline()) {
                exoPlayer.seekToDefaultPosition()
            }
            exoPlayer.playWhenReady = true
            refreshClock()
            return
        }
        if (ramBuffer.hasBufferedAudio()) {
            resumeLiveAtNewEdge(targetUrl)
        } else {
            startLive(targetUrl)
        }
    }

    fun refreshClock() {
        val timeline = exoPlayer.currentTimeline
        val nowElapsed = SystemClock.elapsedRealtime()
        val playing = exoPlayer.isPlaying
        val (ramBufStartUtcMs, bufEndUtcMs) = ramBuffer.getBufferWindowUtcMs()
        var bufStartUtcMs = ramBufStartUtcMs
        val estimatedLiveEdgeUtcMs = ramBuffer.getEstimatedLiveEdgeUtcMs()
        var bufferedDurationMs = ramBuffer.getBufferedDurationMs()
        val discontinuityGaps = ramBuffer.getDiscontinuityGaps()
        var utcMs = 0L
        var liveOffset = 0L
        var hasPdt = false
        var activeAdCueId = ""
        var activeAdId = ""
        var activeAdTlenMs = 0L
        var activeAdMediaPosMs = -1L

        var stillAd = _state.value.isAdPlaying
        if (stillAd) {
            if (playing && lastAdTickElapsedMs > 0L) {
                val deltaAd = (nowElapsed - lastAdTickElapsedMs).coerceIn(0L, 5_000L)
                activeAdPlayedMs += (deltaAd * _state.value.playbackSpeed).toLong()
            }
            lastAdTickElapsedMs = nowElapsed
            val adLimitMs = if (activeAdRemainingMs > 0L) activeAdRemainingMs else DEFAULT_AD_DURATION_MS
            if (activeAdPlayedMs >= adLimitMs) {
                activeAdKey?.let { expiredAdKeys.add(it) }
                activeAdKey = null
                activeAdEndPtsMs = C.TIME_UNSET
                activeAdPlayedMs = 0L
                activeAdRemainingMs = 0L
                lastAdTickElapsedMs = 0L
                stillAd = false
            }
        }

        if (!timeline.isEmpty) {
            timeline.getWindow(exoPlayer.currentMediaItemIndex, window)
            val playlist = (window.manifest as? HlsManifest)?.mediaPlaylist
            val earliestPlayable = findEarliestPlayableInPlaylist(playlist)
            if (earliestPlayable != null && bufStartUtcMs > 0L) {
                bufStartUtcMs = maxOf(bufStartUtcMs, earliestPlayable.second)
            }
        }

        if (pendingLiveSeekUtcMs > 0L) {
            // Hold target position until the reattached live timeline lands on the requested UTC
            utcMs = pendingLiveSeekUtcMs
            hasPdt = true
        } else if (!timeline.isEmpty) {
            val posMs = exoPlayer.currentPosition.coerceAtLeast(0L)
            val liveEdgePos = window.durationMs
            if (liveEdgePos != C.TIME_UNSET && liveEdgePos >= posMs) {
                liveOffset = liveEdgePos - posMs
            }
            val playlist = (window.manifest as? HlsManifest)?.mediaPlaylist
            val resolved = resolvePlayback(window, playlist, posMs)
            if (resolved.isAd) {
                stillAd = true
                utcMs = 0L
                activeAdCueId = resolved.adCueId
                activeAdId = resolved.adId
                activeAdTlenMs = resolved.adTlenMs
                activeAdMediaPosMs = resolved.adMediaPosMs
            } else if (resolved.utcMs > 0L) {
                if (resolved.hasSegmentMeta) {
                    stillAd = false
                }
                utcMs = resolved.utcMs
                if (!pendingSeekToLiveFrontier) {
                    lastKnownPlaybackUtcMs = resolved.utcMs
                }
                hasPdt = true
            }
        } else if (!playing && !pendingSeekToLiveFrontier && bufEndUtcMs > bufStartUtcMs && lastKnownPlaybackUtcMs in bufStartUtcMs..bufEndUtcMs) {
            // Keep paused playback position intact if ExoPlayer went idle after a long pause
            utcMs = lastKnownPlaybackUtcMs
            hasPdt = true
        }

        if (
            playing &&
            !stillAd &&
            !isLocalReplaySource &&
            !pendingSeekToLiveFrontier &&
            pendingLiveSeekUtcMs == 0L &&
            utcMs > 0L &&
            ramBufStartUtcMs > 0L &&
            utcMs >= ramBufStartUtcMs + PRE_ROLL_EVICT_PLAYHEAD_CUSHION_MS &&
            ramBuffer.evictLeadingPreRollAds()
        ) {
            bufferedDurationMs = ramBuffer.getBufferedDurationMs()
        }

        if (utcMs > 0L && estimatedLiveEdgeUtcMs > utcMs) {
            liveOffset = maxOf(liveOffset, estimatedLiveEdgeUtcMs - utcMs)
        }

        val wantsPlay = exoPlayer.playWhenReady &&
            exoPlayer.playbackState != Player.STATE_IDLE &&
            exoPlayer.playbackState != Player.STATE_ENDED
        val liveActive = isLiveMode && wantsPlay
        val localReplay = isLocalReplaySource && wantsPlay
        val hasBuffer = bufEndUtcMs > bufStartUtcMs
        val jumpingToFrontier = liveActive && pendingSeekToLiveFrontier && forceFrontierSeek

        if (liveActive && !stillAd && hasBuffer && !pendingSeekToLiveFrontier && pendingLiveSeekUtcMs == 0L) {
            if (playing && liveOffset > LIVE_DRIFT_THRESHOLD_MS) {
                isTimeshiftedBehindLive = true
            } else if (
                isTimeshiftedBehindLive &&
                playing &&
                _state.value.playbackSpeed > 1.01f &&
                liveOffset > 0L &&
                liveOffset <= DEFAULT_LIVE_OFFSET_MS + 1_000L
            ) {
                isTimeshiftedBehindLive = false
            }
        }
        val behindLive = hasBuffer &&
            !stillAd &&
            !jumpingToFrontier &&
            (isTimeshiftedBehindLive || liveOffset > LIVE_DRIFT_THRESHOLD_MS)

        val calibration = ramBuffer.getCalibrationStatus()
        val calOffsetMs = calibration.offsetMs
        if (playing && utcMs > 0L && (nowElapsed - lastSyncLogElapsedMs >= 15_000L || calOffsetMs != lastFrontierCalOffsetMs)) {
            lastSyncLogElapsedMs = nowElapsed
            HlsRamBuffer.logSyncDebug(
                "PLAY utc=$utcMs liveOff=${liveOffset}ms cal=${calibration.source.ifEmpty { "none" }}:" +
                    "${calibration.isLocked}:${calibration.offsetMs ?: "null"}ms(hits=${calibration.hits}) " +
                    "behind=$behindLive ad=$stillAd"
            )
        }
        if (calOffsetMs != lastFrontierCalOffsetMs) {
            val prevCal = lastFrontierCalOffsetMs ?: 0L
            val nextCal = calOffsetMs ?: 0L
            if (trackedLiveFrontierUtcMs > 0L) {
                trackedLiveFrontierUtcMs += (nextCal - prevCal)
            }
            lastFrontierCalOffsetMs = calOffsetMs
        }

        val liveFrontierUtcMs = if (!hasBuffer) {
            trackedLiveFrontierUtcMs = 0L
            lastFrontierTickElapsedMs = nowElapsed
            0L
        } else {
            val dtMs = if (lastFrontierTickElapsedMs > 0L) {
                (nowElapsed - lastFrontierTickElapsedMs).coerceIn(0L, 120_000L)
            } else {
                0L
            }
            lastFrontierTickElapsedMs = nowElapsed

            val atLivePlayhead = liveActive &&
                !stillAd &&
                !behindLive &&
                !pendingSeekToLiveFrontier &&
                pendingLiveSeekUtcMs == 0L &&
                utcMs in bufStartUtcMs..bufEndUtcMs

            val nextFrontier = when {
                atLivePlayhead -> utcMs
                ramBuffer.isActivelyIngesting() -> {
                    val baseBufFrontier = (bufEndUtcMs - DEFAULT_LIVE_OFFSET_MS)
                        .coerceIn(bufStartUtcMs, bufEndUtcMs)
                    val maxIngestFrontier = maxOf(
                        utcMs.takeIf { it in bufStartUtcMs..bufEndUtcMs } ?: bufStartUtcMs,
                        (bufEndUtcMs - MIN_FRONTIER_BUFFER_AHEAD_MS).coerceIn(bufStartUtcMs, bufEndUtcMs),
                    ).coerceAtMost(bufEndUtcMs)
                    if (trackedLiveFrontierUtcMs > 0L) {
                        val advanced = trackedLiveFrontierUtcMs + dtMs
                        val withPlayhead = if (utcMs in bufStartUtcMs..bufEndUtcMs) {
                            maxOf(advanced, utcMs)
                        } else {
                            advanced
                        }
                        withPlayhead.coerceIn(bufStartUtcMs, maxIngestFrontier)
                    } else if (!pendingSeekToLiveFrontier || playing) {
                        maxOf(
                            baseBufFrontier,
                            utcMs.takeIf { it in bufStartUtcMs..bufEndUtcMs } ?: bufStartUtcMs,
                        ).coerceIn(bufStartUtcMs, bufEndUtcMs)
                    } else {
                        0L
                    }
                }
                else -> {
                    val frozen = if (trackedLiveFrontierUtcMs > 0L) {
                        trackedLiveFrontierUtcMs
                    } else {
                        (bufEndUtcMs - DEFAULT_LIVE_OFFSET_MS).coerceIn(bufStartUtcMs, bufEndUtcMs)
                    }
                    val withPlayhead = if (utcMs in bufStartUtcMs..bufEndUtcMs) {
                        maxOf(frozen, utcMs)
                    } else {
                        frozen
                    }
                    withPlayhead.coerceIn(bufStartUtcMs, bufEndUtcMs)
                }
            }
            trackedLiveFrontierUtcMs = nextFrontier
            nextFrontier
        }

        _state.value = _state.value.copy(
            isPlaying = playing,
            playWhenReady = wantsPlay,
            isLiveStreamActive = liveActive,
            isLocalReplay = localReplay,
            hasBufferedAudio = hasBuffer,
            pausedByAudioFocusLoss = pausedByAudioFocusLoss,
            isBuffering = wantsPlay && exoPlayer.playbackState == Player.STATE_BUFFERING,
            isAdPlaying = stillAd,
            activeAdCueId = if (stillAd) activeAdCueId else "",
            activeAdId = if (stillAd) activeAdId else "",
            activeAdTlenMs = if (stillAd) activeAdTlenMs else 0L,
            activeAdMediaPosMs = if (stillAd) activeAdMediaPosMs else -1L,
            playbackUtcMs = utcMs,
            liveOffsetMs = liveOffset,
            isBehindLive = behindLive,
            bufferStartUtcMs = bufStartUtcMs,
            bufferEndUtcMs = bufEndUtcMs,
            liveFrontierUtcMs = liveFrontierUtcMs,
            bufferedDurationMs = bufferedDurationMs,
            discontinuityGaps = discontinuityGaps,
            bufferGeneration = bufferGeneration,
            hasProgramDateTime = hasPdt,
            calibration = calibration,
        )
    }

    fun release() {
        exoPlayer.removeListener(listener)
        exoPlayer.release()
        ramBuffer.release()
    }

    companion object {
        // 38s behind RTÉ's live edge gives enough runway for 10s segment capture + ~4s CDN + ~17s gate/ABAIR/translation + polling
        // so cards arrive before playback reaches their first word (no late dimmed/un-highlighted cards).
        const val DEFAULT_LIVE_OFFSET_MS = 38_000L
        private const val LIVE_DRIFT_THRESHOLD_MS = 56_000L
        private const val MAX_FRONTIER_STALE_COMP_MS = 14_000L
        private const val MIN_FRONTIER_BUFFER_AHEAD_MS = 24_000L
        private const val MAX_SUBTITLE_EDGE_CAP_BEHIND_FRONTIER_MS = 14_000L
        private const val PAUSE_RESUME_WINDOW_MS = 120_000L
        private const val MAX_SCRUB_BACK_MS = 120_000L
        private const val PRE_ROLL_EVICT_PLAYHEAD_CUSHION_MS = 3_000L
        private const val DEFAULT_AD_DURATION_MS = 35_000L
        private const val AD_END_TOLERANCE_MS = 1_500L
        // Pauses longer than ~35s exceed RTÉ's 40s upstream window so we restart cleanly instead of leaving a gap
        private const val PAUSE_FRESH_RESTART_MS = 35_000L
        private const val APPLE_PTS_PRIV_OWNER = "com.apple.streaming.transportStreamTimestamp"
    }
}
