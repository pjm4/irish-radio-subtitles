package eu.cloisfeicgaeilge.ui

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import eu.cloisfeicgaeilge.BuildConfig
import eu.cloisfeicgaeilge.CloisApplication
import eu.cloisfeicgaeilge.R
import eu.cloisfeicgaeilge.data.AbairQuota
import eu.cloisfeicgaeilge.data.AdSubtitleCue
import eu.cloisfeicgaeilge.data.AdSubtitleEntry
import eu.cloisfeicgaeilge.data.AppSecretUnauthorizedException
import eu.cloisfeicgaeilge.data.InspectedWord
import eu.cloisfeicgaeilge.data.IrishIdiomMatcher
import eu.cloisfeicgaeilge.data.IrishMutationHelper
import eu.cloisfeicgaeilge.data.MatchedAdSubtitles
import eu.cloisfeicgaeilge.data.SubtitleRepository
import eu.cloisfeicgaeilge.data.SubtitleSegment
import eu.cloisfeicgaeilge.player.AudioLevelSource
import eu.cloisfeicgaeilge.player.PlayerSnapshot
import eu.cloisfeicgaeilge.player.RadioPlaybackBridge
import eu.cloisfeicgaeilge.player.RnagHlsPlayer
import eu.cloisfeicgaeilge.ui.theme.AppThemeMode
import java.net.URL
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

enum class EnglishDisplayMode { SHOW, BLUR, HIDE }

data class DisplayCard(
    val key: String,
    val isMusicGroup: Boolean,
    val isAd: Boolean = false,
    val isPreRollAd: Boolean = false,
    val isMissedGap: Boolean = false,
    val isAudioMissedGap: Boolean = true,
    val startUtcMs: Long,
    val endUtcMs: Long,
    val firstId: Int,
    val lastId: Int,
    val primarySegment: SubtitleSegment,
)

data class RadioUiState(
    val station: String = "RTÉ Raidió na Gaeltachta",
    val streamUrl: String = BuildConfig.RNAG_HLS_STREAM_URL,
    val feedUrl: String = BuildConfig.DEFAULT_SUBTITLES_URL,
    val presencePingUrl: String = BuildConfig.DEFAULT_PRESENCE_URL,
    val appSecret: String = BuildConfig.DEFAULT_APP_SECRET,
    val syncOffsetMs: Long = 0L,
    val englishMode: EnglishDisplayMode = EnglishDisplayMode.SHOW,
    val appLanguage: AppLanguage = AppLanguage.ENGLISH,
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val isSessionActive: Boolean = false,
    val hasEnteredBroadcast: Boolean = false,
    val player: PlayerSnapshot = PlayerSnapshot(),
    val feedStatus: String = "Tap Play to stream RnaG live",
    val feedError: String? = null,
    val isWakingServer: Boolean = false,
    val didWakeColdServer: Boolean = false,
    val isAwaitingLiveSubtitles: Boolean = false,
    val attribution: String = "Irish ASR powered by ABAIR · Trinity College Dublin",
    val abairQuota: AbairQuota? = null,
    val abairQuotaLoading: Boolean = false,
    val abairQuotaError: String? = null,
    val appBuild: String = BuildConfig.APP_BUILD,
    val serverBuild: String? = null,
    val publisherBuild: String? = null,
    val hasContactedServer: Boolean = false,
    val segments: List<SubtitleSegment> = emptyList(),
    val cards: List<DisplayCard> = emptyList(),
    val activeSegmentIndex: Int = -1,
    val activeCardKey: String? = null,
    val syncedUtcMs: Long = 0L,
    val adCards: List<DisplayCard> = emptyList(),
    val activeAdCardKey: String? = null,
    val adPlaybackMs: Long = 0L,
    val isCachingPreRollAd: Boolean = false,
    val inspectedWord: InspectedWord? = null,
    val inspectedCardKey: String? = null,
    val coachHintsDismissed: Boolean = false,
    val landscapeHintDismissed: Boolean = false,
    val coachHintsUnlocked: Boolean = false,
    val coachHintStep: Int = 0,
    val wordHighlightingEnabled: Boolean = true,
    val animateWaveforms: Boolean = true,
)

internal fun hasReachedPostResumeCard(
    activeCard: DisplayCard?,
    awaitingCardsBeforeEndUtcMs: Long,
): Boolean {
    if (activeCard == null || activeCard.isMissedGap) return false
    if (awaitingCardsBeforeEndUtcMs == Long.MIN_VALUE) return true
    return awaitingCardsBeforeEndUtcMs <= 0L || activeCard.endUtcMs > awaitingCardsBeforeEndUtcMs
}

class RadioViewModel(application: Application) : AndroidViewModel(application) {

    private val cloisApp = application as? CloisApplication
    private val prefs = application.getSharedPreferences("clois_feic_gaeilge_prefs", Context.MODE_PRIVATE)
    private val repository = cloisApp?.subtitleRepository ?: SubtitleRepository()
    private val hlsPlayer = cloisApp?.hlsPlayer ?: RnagHlsPlayer(application)
    val audioLevelSource: AudioLevelSource = hlsPlayer.audioLevelSource
    private val clientId = UUID.randomUUID().toString()
    private val presenceSeq = AtomicLong(0L)

    private var isAppInForeground = false
    private var pausedSubtitlesInBackground = false
    private var feedActive = false
    private var sessionFeedPolledOnce = false
    private var resumeAwaitingCardsBeforeEndUtcMs = Long.MIN_VALUE
    private var hasSentActivePresencePing = false
    private var cachedQuotaUtcDay: String = ""
    private var lastStopWasExplicit = false
    private var clearCardsOnNextPlay = false
    private var lastBufferGeneration = 0
    private var maxReachedPlaybackUtcMs = 0L
    private var lastAppliedCalibrationOffsetMs: Long? = null
    private var lastRawFeedSegments: List<SubtitleSegment> = emptyList()

    // Pre-roll ad subtitle cache coordination (scoped per buffer generation, isolated from live UTC timeline)
    private val adLookupStateByCue = mutableMapOf<String, String>()
    private val adCandidatesByCue = mutableMapOf<String, List<AdSubtitleEntry>>()
    private val matchedAdsByCue = mutableMapOf<String, MatchedAdSubtitles>()
    private val adRetryAfterElapsedMsByCue = mutableMapOf<String, Long>()
    private val adJobsByCue = mutableMapOf<String, Job>()
    private val adHighWaterMsByCue = mutableMapOf<String, Long>()
    private val adFirstSeenMsByCue = mutableMapOf<String, Long>()

    private val _uiState = MutableStateFlow(
        RadioUiState(
            feedUrl = BuildConfig.DEFAULT_SUBTITLES_URL,
            presencePingUrl = BuildConfig.DEFAULT_PRESENCE_URL,
            appSecret = BuildConfig.DEFAULT_APP_SECRET,
            syncOffsetMs = 0L,
            englishMode = loadSavedEnglishMode(),
            appLanguage = AppLanguagePrefs.load(application),
            themeMode = loadSavedThemeMode(),
            abairQuota = loadCachedAbairQuota(),
            coachHintsDismissed = prefs.getBoolean(KEY_COACH_HINTS_DISMISSED, false),
            landscapeHintDismissed = prefs.getBoolean(KEY_LANDSCAPE_HINT_DISMISSED, false),
            coachHintsUnlocked = true,
            wordHighlightingEnabled = prefs.getBoolean(KEY_WORD_HIGHLIGHTING, true),
            animateWaveforms = prefs.getBoolean(KEY_ANIMATE_WAVEFORMS, true),
        )
    )
    val uiState: StateFlow<RadioUiState> = _uiState.asStateFlow()

    private var clockJob: Job? = null
    private var pollJob: Job? = null
    private var presenceJob: Job? = null
    private var stopPingJob: Job? = null
    private var quotaJob: Job? = null
    private var audioFocusPauseGraceJob: Job? = null
    private var backgroundSubtitleGraceJob: Job? = null
    private var pausedServiceTimeoutJob: Job? = null
    private var pausedServiceExpired: Boolean = false
    private var wordLookupJob: Job? = null
    private var coldStartGraceUntilElapsedMs: Long = 0L
    private var lastQuotaRefreshElapsedMs: Long = 0L

    init {
        if (
            prefs.contains(KEY_FEED_URL) ||
            prefs.contains(KEY_PRESENCE_URL) ||
            prefs.contains(KEY_APP_SECRET) ||
            prefs.contains(KEY_GITHUB_WAKE_TOKEN) ||
            prefs.contains(KEY_TRANSLATION_MODE)
        ) {
            prefs.edit()
                .remove(KEY_FEED_URL)
                .remove(KEY_PRESENCE_URL)
                .remove(KEY_APP_SECRET)
                .remove(KEY_GITHUB_WAKE_TOKEN)
                .remove(KEY_TRANSLATION_MODE)
                .apply()
        }
        RadioPlaybackBridge.onPlay = {
            if (!hlsPlayer.isPlayRequested()) toggleLivePlayback()
        }
        RadioPlaybackBridge.onPause = {
            if (hlsPlayer.isPlayRequested()) toggleLivePlayback()
        }
        RadioPlaybackBridge.onStop = {
            stopLivePlayback()
        }
        // If background playback survived Activity recreation via CloisApplication, reattach UI state.
        val initialSnap = hlsPlayer.state.value
        if (hlsPlayer.isPlayRequested() || initialSnap.hasBufferedAudio) {
            _uiState.update {
                it.copy(
                    isSessionActive = true,
                    hasEnteredBroadcast = true,
                    player = initialSnap,
                )
            }
            if (hlsPlayer.isPlayRequested()) {
                syncClockTicker()
            }
        }
        viewModelScope.launch {
            hlsPlayer.state.collect { snap ->
                syncSubtitleSession(snap)

                val prevBufferedDurMs = _uiState.value.player.bufferedDurationMs
                val calFeed = if (lastRawFeedSegments.isNotEmpty()) lastRawFeedSegments else _uiState.value.segments
                val effectiveSnap = if (
                    snap.bufferedDurationMs != prevBufferedDurMs &&
                    calFeed.isNotEmpty()
                ) {
                    hlsPlayer.calibrateTimingsAsync(calFeed)
                    hlsPlayer.state.value
                } else {
                    snap
                }

                val bufferReset = effectiveSnap.bufferGeneration != lastBufferGeneration
                if (bufferReset) {
                    lastBufferGeneration = effectiveSnap.bufferGeneration
                    maxReachedPlaybackUtcMs = 0L
                    lastAppliedCalibrationOffsetMs = null
                    resetPreRollAdState()
                }
                processBufferedPreRollAds(effectiveSnap)

                val cur = _uiState.value
                val effectiveUtc = if (effectiveSnap.playbackUtcMs > 0L) effectiveSnap.playbackUtcMs + cur.syncOffsetMs else 0L
                updateMaxReachedPlaybackUtcMs(effectiveUtc, effectiveSnap.calibration.offsetMs)
                val bufStart = effectiveSnap.bufferStartUtcMs
                val rollingCutoff = computeRollingCutoffUtcMs(effectiveSnap, effectiveUtc)
                val revealCeiling = computeRevealCeilingUtcMs(effectiveUtc)
                val musicHandoffUtc = computeMusicHandoffUtcMs(cur.segments, effectiveUtc)
                val existingStartKeys = if (lastRawFeedSegments.isNotEmpty()) {
                    cur.segments.mapTo(HashSet(cur.segments.size)) { it.startUtcMs }
                } else {
                    emptySet()
                }
                val hasNewlyRevealable = bufStart > 0L && lastRawFeedSegments.any { seg ->
                    seg.startUtcMs !in existingStartKeys &&
                        isSegmentWithinVisibleAudio(
                            seg,
                            bufStart,
                            rollingCutoff,
                            effectiveUtc,
                            revealCeiling,
                            musicHandoffUtc,
                        )
                }
                val baseSegments = when {
                    bufferReset -> emptyList()
                    bufStart > 0L &&
                        (hasNewlyRevealable || cur.player.bufferStartUtcMs == 0L || bufStart < cur.player.bufferStartUtcMs - 1_500L) &&
                        lastRawFeedSegments.isNotEmpty() -> {
                        // Promote newly-reached or newly-calibrated segments immediately on the 80ms clock tick.
                        applyIdiomNotesList(
                            mergeSegments(
                                cur.segments,
                                lastRawFeedSegments.filter {
                                    isSegmentWithinVisibleAudio(
                                        it,
                                        bufStart,
                                        rollingCutoff,
                                        effectiveUtc,
                                        revealCeiling,
                                        musicHandoffUtc,
                                    )
                                },
                            ),
                        )
                    }
                    else -> cur.segments
                }
                val trimmedSegments = when {
                    bufferReset -> emptyList()
                    bufStart > 0L && baseSegments.any {
                        !isSegmentWithinVisibleAudio(
                            it,
                            bufStart,
                            rollingCutoff,
                            effectiveUtc,
                            revealCeiling,
                            musicHandoffUtc,
                        )
                    } -> {
                        baseSegments.filter {
                            isSegmentWithinVisibleAudio(
                                it,
                                bufStart,
                                rollingCutoff,
                                effectiveUtc,
                                revealCeiling,
                                musicHandoffUtc,
                            )
                        }
                    }
                    else -> baseSegments
                }
                val nextCards = if (
                    trimmedSegments !== cur.segments ||
                    effectiveSnap.discontinuityGaps != cur.player.discontinuityGaps
                ) {
                    buildDisplayCards(trimmedSegments, effectiveSnap.discontinuityGaps)
                } else {
                    cur.cards
                }
                val activeIdx = findActiveSegmentIndex(trimmedSegments, effectiveUtc)
                val activeKey = findActiveCardKey(nextCards, effectiveUtc)
                val activeCard = activeKey?.let { key -> nextCards.firstOrNull { it.key == key } }
                if (bufferReset) {
                    resumeAwaitingCardsBeforeEndUtcMs = Long.MIN_VALUE
                } else if (resumeAwaitingCardsBeforeEndUtcMs != Long.MIN_VALUE && nextCards.isEmpty()) {
                    resumeAwaitingCardsBeforeEndUtcMs = 0L
                }
                val reachedPostResumeCard = hasReachedPostResumeCard(
                    activeCard = activeCard,
                    awaitingCardsBeforeEndUtcMs = resumeAwaitingCardsBeforeEndUtcMs,
                )
                if (reachedPostResumeCard) {
                    resumeAwaitingCardsBeforeEndUtcMs = Long.MIN_VALUE
                }
                val nextAwaitingLive = when {
                    bufferReset || !feedActive || !effectiveSnap.isLiveStreamActive -> false
                    reachedPostResumeCard -> false
                    cur.isAwaitingLiveSubtitles -> true
                    sessionFeedPolledOnce &&
                        resumeAwaitingCardsBeforeEndUtcMs != Long.MIN_VALUE &&
                        activeKey == null &&
                        !effectiveSnap.isAdPlaying -> true
                    else -> false
                }
                val nextDidWakeColdServer = if (bufferReset) {
                    false
                } else {
                    cur.didWakeColdServer && (nextCards.isEmpty() || nextAwaitingLive || cur.isWakingServer)
                }
                val nextHasEnteredBroadcast = !bufferReset && (
                    cur.hasEnteredBroadcast ||
                        (!effectiveSnap.isAdPlaying && effectiveSnap.playbackUtcMs > 0L)
                    )
                val adRender = computePreRollAdUiState(snap = effectiveSnap)
                _uiState.value = cur.copy(
                    isSessionActive = cur.isSessionActive ||
                        effectiveSnap.isPlaying ||
                        effectiveSnap.isBuffering ||
                        effectiveSnap.hasBufferedAudio,
                    hasEnteredBroadcast = nextHasEnteredBroadcast,
                    player = effectiveSnap,
                    didWakeColdServer = nextDidWakeColdServer,
                    isAwaitingLiveSubtitles = nextAwaitingLive,
                    segments = trimmedSegments,
                    cards = nextCards,
                    syncedUtcMs = effectiveUtc,
                    activeSegmentIndex = activeIdx,
                    activeCardKey = activeKey,
                    adCards = adRender.cards,
                    activeAdCardKey = adRender.activeCardKey,
                    adPlaybackMs = adRender.playbackMs,
                    isCachingPreRollAd = adRender.isCaching,
                )
                val after = _uiState.value
                syncClockTicker(after)
                syncPlaybackNotification(after)
            }
        }
    }

    private fun isNetworkAvailable(): Boolean {
        return runCatching {
            val cm = getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }.getOrDefault(true)
    }

    private fun sanitizeStreamUrl(candidate: String, fallback: String): String {
        val clean = candidate.trim()
        if (clean.isEmpty()) return fallback
        val uri = runCatching { URL(clean) }.getOrNull() ?: return fallback
        if (!uri.protocol.equals("https", ignoreCase = true)) return fallback
        val host = uri.host.lowercase()
        val configuredHost = runCatching { URL(BuildConfig.RNAG_HLS_STREAM_URL).host.lowercase() }.getOrNull()
        val allowed = host == "rte.ie" ||
            host.endsWith(".rte.ie") ||
            host.endsWith(".streamtheworld.com") ||
            (configuredHost != null && host == configuredHost)
        return if (allowed) clean else fallback
    }

    private fun syncPlaybackNotification(state: RadioUiState) {
        val p = state.player
        val activelyPlaying = p.isPlaying || p.isBuffering || p.isLiveStreamActive
        if (activelyPlaying) {
            pausedServiceTimeoutJob?.cancel()
            pausedServiceTimeoutJob = null
            pausedServiceExpired = false
        } else if (state.isSessionActive && p.hasBufferedAudio && !lastStopWasExplicit && !pausedServiceExpired) {
            // Stop the mediaPlayback foreground service after a bounded pause window (Play Store FGS compliance)
            if (pausedServiceTimeoutJob?.isActive != true) {
                pausedServiceTimeoutJob = viewModelScope.launch {
                    delay(PAUSED_FGS_TIMEOUT_MS)
                    pausedServiceTimeoutJob = null
                    val latest = _uiState.value.player
                    if (!latest.isPlaying && !latest.isBuffering && !latest.isLiveStreamActive) {
                        pausedServiceExpired = true
                        syncPlaybackNotification(_uiState.value)
                    }
                }
            }
        } else {
            pausedServiceTimeoutJob?.cancel()
            pausedServiceTimeoutJob = null
        }

        val keepServiceAlive = activelyPlaying ||
            (state.isSessionActive && p.hasBufferedAudio && !lastStopWasExplicit && !pausedServiceExpired)
        val res = getApplication<Application>().localizedResources(state.appLanguage)
        val subtitle = when {
            p.isAdPlaying -> res.getString(R.string.notif_subtitle_preroll)
            p.isBuffering -> res.getString(R.string.notif_subtitle_buffering)
            p.isPlaying && !isAppInForeground -> res.getString(R.string.notif_subtitle_playing_bg)
            p.isPlaying -> res.getString(R.string.notif_subtitle_playing_short)
            else -> res.getString(R.string.notif_subtitle_paused)
        }
        RadioPlaybackBridge.syncService(
            context = getApplication(),
            active = keepServiceAlive,
            playing = p.isPlaying || p.isBuffering,
            station = state.station,
            subtitle = subtitle,
            language = state.appLanguage,
        )
    }

    private fun syncClockTicker(state: RadioUiState = _uiState.value) {
        val p = state.player
        // Only run the 80ms clock ticker while actively playing/buffering/live in foreground so
        // paused sessions do not trigger 12.5x/sec state updates and recompositions.
        val shouldTick = isAppInForeground && (
            p.isPlaying ||
                p.isBuffering ||
                p.isLiveStreamActive
            )
        if (shouldTick) {
            if (clockJob?.isActive != true) {
                startClockTicker()
            }
        } else {
            clockJob?.cancel()
            clockJob = null
        }
    }

    private fun effectivePresenceUrl(state: RadioUiState = _uiState.value): String {
        if (state.presencePingUrl.isNotBlank()) return state.presencePingUrl
        val fromApi = effectiveServerApiUrl("/api/hls/presence/ping", state)
        if (fromApi.isNotBlank()) return fromApi
        return ""
    }

    private fun isSubtitleSessionAllowed(): Boolean {
        return isAppInForeground || backgroundSubtitleGraceJob?.isActive == true
    }

    private fun stopSubtitlesForBackground(
        snap: PlayerSnapshot,
        stopPausedAudioBuffer: Boolean = false,
    ) {
        backgroundSubtitleGraceJob?.cancel()
        backgroundSubtitleGraceJob = null
        audioFocusPauseGraceJob?.cancel()
        audioFocusPauseGraceJob = null
        quotaJob?.cancel()
        quotaJob = null
        if (stopPausedAudioBuffer && !hlsPlayer.isLiveStreamRequested()) {
            hlsPlayer.pauseBackgroundIngestion()
        }
        if (feedActive) {
            feedActive = false
            pausedSubtitlesInBackground = snap.isLiveStreamActive || snap.pausedByAudioFocusLoss
            stopPresenceAndPolling(
                paused = true,
                statusOverride = "Subtitles paused (app in background)",
            )
        }
    }

    private fun syncSubtitleSession(snap: PlayerSnapshot) {
        // Only generate/poll subtitles while visible in foreground (plus a 10s background grace
        // window so checking a notification or dictionary link doesn't interrupt live subtitles).
        // After the grace period, background audio keeps playing with 0 ABAIR/Gemini tokens.
        if (!isAppInForeground) {
            if (!feedActive) {
                backgroundSubtitleGraceJob?.cancel()
                backgroundSubtitleGraceJob = null
                // Even after subtitles paused in background, enforce a bounded grace window on
                // audio-focus loss so RTÉ HLS downloads stop instead of draining battery forever.
                if (snap.pausedByAudioFocusLoss && !lastStopWasExplicit && hlsPlayer.isActivelyIngesting()) {
                    if (audioFocusPauseGraceJob?.isActive != true) {
                        audioFocusPauseGraceJob = viewModelScope.launch {
                            delay(AUDIO_FOCUS_PAUSE_GRACE_MS)
                            audioFocusPauseGraceJob = null
                            if (!hlsPlayer.isLiveStreamRequested()) {
                                hlsPlayer.pauseBackgroundIngestion()
                            }
                        }
                    }
                } else {
                    audioFocusPauseGraceJob?.cancel()
                    audioFocusPauseGraceJob = null
                }
                return
            }

            if (!snap.isLiveStreamActive && !snap.pausedByAudioFocusLoss) {
                backgroundSubtitleGraceJob?.cancel()
                backgroundSubtitleGraceJob = null
                audioFocusPauseGraceJob?.cancel()
                audioFocusPauseGraceJob = null
                pausedSubtitlesInBackground = false
                feedActive = false
                stopPresenceAndPolling(paused = !lastStopWasExplicit)
                return
            }

            if (snap.isLiveStreamActive) {
                audioFocusPauseGraceJob?.cancel()
                audioFocusPauseGraceJob = null
            } else if (snap.pausedByAudioFocusLoss && !lastStopWasExplicit && audioFocusPauseGraceJob == null) {
                audioFocusPauseGraceJob = viewModelScope.launch {
                    delay(AUDIO_FOCUS_PAUSE_GRACE_MS)
                    audioFocusPauseGraceJob = null
                    if (!hlsPlayer.isLiveStreamRequested() && feedActive) {
                        hlsPlayer.pauseBackgroundIngestion()
                        if (!isAppInForeground) {
                            stopSubtitlesForBackground(hlsPlayer.state.value)
                        } else {
                            feedActive = false
                            stopPresenceAndPolling(paused = true)
                        }
                    }
                }
            }

            if (backgroundSubtitleGraceJob == null) {
                backgroundSubtitleGraceJob = viewModelScope.launch {
                    delay(BACKGROUND_SUBTITLE_GRACE_MS)
                    backgroundSubtitleGraceJob = null
                    if (!isAppInForeground) {
                        stopSubtitlesForBackground(hlsPlayer.state.value)
                    }
                }
            }
            return
        }

        backgroundSubtitleGraceJob?.cancel()
        backgroundSubtitleGraceJob = null

        if (snap.isLiveStreamActive) {
            audioFocusPauseGraceJob?.cancel()
            audioFocusPauseGraceJob = null
            if (isAbairQuotaKnownExhaustedToday()) {
                val exhaustedMsg = "Daily subtitle limit reached (resets Midnight UTC)"
                if (feedActive) {
                    feedActive = false
                    stopPresenceAndPolling(paused = true, statusOverride = exhaustedMsg)
                } else if (_uiState.value.feedStatus != exhaustedMsg || _uiState.value.feedError != null) {
                    _uiState.update { it.copy(feedStatus = exhaustedMsg, feedError = null) }
                }
                return
            }
            if (!feedActive) {
                feedActive = true
                lastStopWasExplicit = false
                val resumingFromBackground = pausedSubtitlesInBackground
                pausedSubtitlesInBackground = false
                val shouldClearPrevious = clearCardsOnNextPlay
                clearCardsOnNextPlay = false
                val latestExistingEndUtcMs = if (shouldClearPrevious) {
                    0L
                } else {
                    _uiState.value.cards.lastOrNull { !it.isMissedGap }?.endUtcMs ?: 0L
                }
                resumeAwaitingCardsBeforeEndUtcMs = latestExistingEndUtcMs
                sessionFeedPolledOnce = false
                startFeedPolling()
                startPresencePings()
                _uiState.update { cur ->
                    val nextStatus = when {
                        resumingFromBackground -> "Resuming live subtitles..."
                        cur.feedStatus.startsWith("Paused") ||
                            cur.feedStatus.startsWith("Stopped") ||
                            cur.feedStatus.startsWith("Subtitles paused") -> "Syncing live subtitles..."
                        else -> cur.feedStatus
                    }
                    val nextDidWake = if (shouldClearPrevious || resumingFromBackground) {
                        false
                    } else {
                        cur.didWakeColdServer
                    }
                    if (shouldClearPrevious) {
                        cur.copy(
                            feedStatus = nextStatus,
                            didWakeColdServer = false,
                            isAwaitingLiveSubtitles = false,
                            hasEnteredBroadcast = false,
                            segments = emptyList(),
                            cards = emptyList(),
                            activeSegmentIndex = -1,
                            activeCardKey = null,
                        )
                    } else {
                        cur.copy(
                            feedStatus = nextStatus,
                            didWakeColdServer = nextDidWake,
                        )
                    }
                }
            } else if (
                _uiState.value.feedStatus.startsWith("Paused") ||
                _uiState.value.feedStatus.startsWith("Subtitles paused")
            ) {
                _uiState.update { it.copy(feedStatus = "Syncing live subtitles...") }
            }
        } else if (feedActive) {
            if (snap.pausedByAudioFocusLoss && !lastStopWasExplicit) {
                // Brief grace window before pausing publisher presence so short in-foreground
                // audio interruptions avoid publisher re-init.
                if (audioFocusPauseGraceJob == null) {
                    _uiState.update { it.copy(feedStatus = "Paused (will resume on return)") }
                    audioFocusPauseGraceJob = viewModelScope.launch {
                        delay(AUDIO_FOCUS_PAUSE_GRACE_MS)
                        audioFocusPauseGraceJob = null
                        if (!hlsPlayer.isLiveStreamRequested() && feedActive) {
                            hlsPlayer.pauseBackgroundIngestion()
                            feedActive = false
                            stopPresenceAndPolling(paused = true)
                        }
                    }
                }
            } else {
                audioFocusPauseGraceJob?.cancel()
                audioFocusPauseGraceJob = null
                feedActive = false
                stopPresenceAndPolling(paused = !lastStopWasExplicit)
            }
        }
    }

    fun onAppForegrounded() {
        if (isAppInForeground) return
        isAppInForeground = true
        backgroundSubtitleGraceJob?.cancel()
        backgroundSubtitleGraceJob = null
        hlsPlayer.refreshClock()
        syncClockTicker()
        syncPlaybackNotification(_uiState.value)
        syncSubtitleSession(hlsPlayer.state.value)
        // Only auto-refresh quota when a listening session is active so opening the Idle screen
        // does not unnecessarily wake a scale-to-zero Fly.io backend.
        val sessionOrFeedActive = _uiState.value.isSessionActive || feedActive
        val now = SystemClock.elapsedRealtime()
        val quotaMissing = _uiState.value.abairQuota == null || !isQuotaFromTodayUtc(_uiState.value.abairQuota)
        val missingCooldownElapsed = lastQuotaRefreshElapsedMs == 0L ||
            (now - lastQuotaRefreshElapsedMs) >= QUOTA_RETRY_COOLDOWN_MS
        if (
            sessionOrFeedActive &&
            _uiState.value.feedUrl.isNotBlank() &&
            !isAbairQuotaKnownExhaustedToday() &&
            quotaJob?.isActive != true &&
            ((quotaMissing && missingCooldownElapsed) ||
                lastQuotaRefreshElapsedMs == 0L ||
                now - lastQuotaRefreshElapsedMs > QUOTA_AUTO_REFRESH_MS)
        ) {
            refreshAbairQuota(silent = true)
        }
    }

    fun onAppBackgrounded(immediate: Boolean = false) {
        if (!isAppInForeground) {
            if (immediate) stopSubtitlesForBackground(hlsPlayer.state.value, stopPausedAudioBuffer = true)
            return
        }
        isAppInForeground = false
        syncClockTicker()
        syncPlaybackNotification(_uiState.value)
        if (immediate) {
            stopSubtitlesForBackground(hlsPlayer.state.value, stopPausedAudioBuffer = true)
        } else {
            syncSubtitleSession(hlsPlayer.state.value)
        }
    }

    fun onAppResumed() {
        // Comply with Android audio focus guidelines: never auto-resume unsolicited playback after
        // permanent AUDIO_FOCUS_LOSS when returning to the app (transient focus loss is already
        // resumed automatically by Media3 ExoPlayer).
        hlsPlayer.refreshClock()
    }

    fun toggleLivePlayback() {
        val state = _uiState.value
        if (hlsPlayer.isPlayRequested()) {
            audioFocusPauseGraceJob?.cancel()
            audioFocusPauseGraceJob = null
            hlsPlayer.pause()
        } else {
            lastStopWasExplicit = false
            _uiState.update { it.copy(isSessionActive = true) }
            syncClockTicker()
            if (state.player.isLocalReplay && state.player.hasBufferedAudio) {
                val lastPlayable = state.cards.lastOrNull { !it.isMissedGap }
                val onLastCard = lastPlayable != null && state.activeCardKey == lastPlayable.key
                if (onLastCard) {
                    if (state.syncedUtcMs >= lastPlayable.startUtcMs && state.syncedUtcMs < lastPlayable.endUtcMs - 500L) {
                        hlsPlayer.resumeLiveFromUtcMs(state.streamUrl, state.syncedUtcMs - state.syncOffsetMs)
                    } else {
                        hlsPlayer.resumeLiveAtNewEdge(state.streamUrl)
                    }
                    return
                }
            }
            hlsPlayer.play(state.streamUrl)
        }
    }

    fun stopLivePlayback() {
        backgroundSubtitleGraceJob?.cancel()
        backgroundSubtitleGraceJob = null
        audioFocusPauseGraceJob?.cancel()
        audioFocusPauseGraceJob = null
        pausedServiceTimeoutJob?.cancel()
        pausedServiceTimeoutJob = null
        pausedServiceExpired = false
        quotaJob?.cancel()
        quotaJob = null
        lastStopWasExplicit = true
        clearCardsOnNextPlay = true
        maxReachedPlaybackUtcMs = 0L
        lastAppliedCalibrationOffsetMs = null
        pausedSubtitlesInBackground = false
        feedActive = false
        sessionFeedPolledOnce = false
        resumeAwaitingCardsBeforeEndUtcMs = Long.MIN_VALUE
        lastRawFeedSegments = emptyList()
        resetPreRollAdState()
        repository.resetCache()
        hlsPlayer.stop()
        stopPresenceAndPolling(paused = false)
        _uiState.update {
            it.copy(
                isSessionActive = false,
                hasEnteredBroadcast = false,
                isWakingServer = false,
                didWakeColdServer = false,
                isAwaitingLiveSubtitles = false,
                segments = emptyList(),
                cards = emptyList(),
                activeSegmentIndex = -1,
                activeCardKey = null,
                syncedUtcMs = 0L,
                adCards = emptyList(),
                activeAdCardKey = null,
                adPlaybackMs = 0L,
                isCachingPreRollAd = false,
                inspectedWord = null,
                inspectedCardKey = null,
            )
        }
        syncClockTicker()
        syncPlaybackNotification(_uiState.value)
    }

    private fun stopPresenceAndPolling(
        paused: Boolean,
        statusOverride: String? = null,
    ) {
        pollJob?.cancel()
        pollJob = null
        presenceJob?.cancel()
        presenceJob = null
        val pingUrl = effectivePresenceUrl()
        val secret = _uiState.value.appSecret
        if (hasSentActivePresencePing && pingUrl.isNotBlank()) {
            hasSentActivePresencePing = false
            val seq = presenceSeq.incrementAndGet()
            val repo = repository
            val cid = clientId
            stopPingJob?.cancel()
            stopPingJob = stopPingScope.launch {
                repo.sendPresencePing(pingUrl, cid, stop = true, appSecret = secret, seq = seq)
            }
        } else {
            hasSentActivePresencePing = false
        }
        val statusText = statusOverride
            ?: if (paused) "Paused" else "Stopped"
        coldStartGraceUntilElapsedMs = 0L
        sessionFeedPolledOnce = false
        resumeAwaitingCardsBeforeEndUtcMs = Long.MIN_VALUE
        _uiState.update {
            it.copy(
                feedStatus = statusText,
                isWakingServer = false,
                isAwaitingLiveSubtitles = false,
                didWakeColdServer = if (paused && it.cards.isEmpty()) it.didWakeColdServer else false,
            )
        }
    }

    fun setPlaybackSpeed(speed: Float) {
        hlsPlayer.setPlaybackSpeed(speed)
    }

    fun seekRelativeSec(deltaSec: Int) {
        hlsPlayer.seekRelativeMs(deltaSec * 1000L)
    }

    fun scrubBehindLiveSec(secondsBehind: Int) {
        val clampedSec = secondsBehind.coerceIn(0, 120)
        if (clampedSec <= 1) {
            jumpToLive()
            return
        }
        val state = _uiState.value
        val p = state.player
        if (!p.hasBufferedAudio || p.bufferEndUtcMs <= p.bufferStartUtcMs) return
        val frontierUtcMs = if (p.liveFrontierUtcMs > 0L) {
            p.liveFrontierUtcMs.coerceIn(p.bufferStartUtcMs, p.bufferEndUtcMs)
        } else {
            (p.bufferEndUtcMs - RnagHlsPlayer.DEFAULT_LIVE_OFFSET_MS)
                .coerceAtLeast(p.bufferStartUtcMs)
        }
        val targetUtcMs = (frontierUtcMs - clampedSec * 1000L)
            .coerceIn(p.bufferStartUtcMs, frontierUtcMs)
        hlsPlayer.seekToUtcMs(targetUtcMs, autoPlay = true)
    }

    fun retryFeed() {
        val state = _uiState.value
        if (state.player.errorMessage != null) {
            lastStopWasExplicit = false
            _uiState.update { it.copy(feedError = null) }
            hlsPlayer.play(state.streamUrl)
            return
        }
        if (isAbairQuotaKnownExhaustedToday()) {
            _uiState.update {
                it.copy(
                    feedError = null,
                    isWakingServer = false,
                    feedStatus = "Daily subtitle limit reached (resets Midnight UTC)",
                )
            }
            return
        }
        repository.resetCache()
        _uiState.update { it.copy(feedError = null, feedStatus = "Reconnecting subtitle feed...") }
        if (state.isSessionActive) {
            feedActive = true
            sessionFeedPolledOnce = false
            resumeAwaitingCardsBeforeEndUtcMs = state.cards.lastOrNull { !it.isMissedGap }?.endUtcMs ?: 0L
            startFeedPolling()
            startPresencePings()
        }
        refreshAbairQuota(silent = false)
    }

    private fun cardSeekTargetUtcMs(
        card: DisplayCard,
        syncOffsetMs: Long,
        bufferStartUtcMs: Long = 0L,
    ): Long {
        val baseUtc = if (
            !card.isMusicGroup &&
            !card.isMissedGap &&
            card.primarySegment.speechStartUtcMs > card.startUtcMs + 1_200L &&
            card.primarySegment.speechStartUtcMs < card.endUtcMs - 500L
        ) {
            (card.primarySegment.speechStartUtcMs - 150L).coerceAtLeast(card.startUtcMs)
        } else {
            card.startUtcMs + 50L
        }
        val target = baseUtc - syncOffsetMs
        return if (bufferStartUtcMs > 0L) maxOf(target, bufferStartUtcMs) else target
    }

    fun onCardTap(card: DisplayCard) {
        if (card.isMissedGap) return
        val state = _uiState.value
        if (card.isPreRollAd) {
            val isActive = card.key == state.activeAdCardKey
            val isPlayingNow = hlsPlayer.isPlayRequested()
            if (isActive && isPlayingNow) {
                audioFocusPauseGraceJob?.cancel()
                audioFocusPauseGraceJob = null
                hlsPlayer.pause()
                return
            }
            if (isActive && !isPlayingNow) {
                hlsPlayer.play(state.streamUrl)
                return
            }
            val matched = matchedAdsByCue[state.player.activeAdCueId] ?: return
            val targetOffsetMs = cardSeekTargetUtcMs(card, 0L, 0L)
            hlsPlayer.seekToAdMediaPosMs(matched.adOriginMediaMs + targetOffsetMs, autoPlay = true)
            return
        }
        val isActive = card.key == state.activeCardKey
        val isPlayingNow = hlsPlayer.isPlayRequested()
        val lastPlayable = state.cards.lastOrNull { !it.isMissedGap }
        val isLastCard = lastPlayable != null && card.key == lastPlayable.key

        if (isActive && isPlayingNow) {
            audioFocusPauseGraceJob?.cancel()
            audioFocusPauseGraceJob = null
            hlsPlayer.pause()
            return
        }

        val targetPlaybackUtcMs = cardSeekTargetUtcMs(card, state.syncOffsetMs, state.player.bufferStartUtcMs)
        if (isActive && !isPlayingNow) {
            val inCardMidway = state.syncedUtcMs >= card.startUtcMs &&
                state.syncedUtcMs < (card.endUtcMs - 500L)
            if (inCardMidway) {
                val resumeUtcMs = state.syncedUtcMs - state.syncOffsetMs
                if (isLastCard) {
                    lastStopWasExplicit = false
                    hlsPlayer.resumeLiveFromUtcMs(state.streamUrl, resumeUtcMs)
                } else {
                    hlsPlayer.resumeCurrentReplay()
                }
            } else if (isLastCard) {
                lastStopWasExplicit = false
                hlsPlayer.resumeLiveFromUtcMs(state.streamUrl, targetPlaybackUtcMs)
            } else {
                hlsPlayer.seekToUtcMs(targetPlaybackUtcMs, autoPlay = true)
            }
            return
        }

        if (!state.player.isLiveStreamActive && isLastCard) {
            lastStopWasExplicit = false
            hlsPlayer.resumeLiveFromUtcMs(state.streamUrl, targetPlaybackUtcMs)
        } else {
            hlsPlayer.seekToUtcMs(targetPlaybackUtcMs, autoPlay = true)
        }
    }

    fun onCardDoubleTap(card: DisplayCard) {
        if (card.isMissedGap) return
        val state = _uiState.value
        if (card.isPreRollAd) {
            val matched = matchedAdsByCue[state.player.activeAdCueId] ?: return
            val targetOffsetMs = cardSeekTargetUtcMs(card, 0L, 0L)
            hlsPlayer.seekToAdMediaPosMs(matched.adOriginMediaMs + targetOffsetMs, autoPlay = true)
            return
        }
        val lastPlayable = state.cards.lastOrNull { !it.isMissedGap }
        val isLastCard = lastPlayable != null && card.key == lastPlayable.key
        val targetPlaybackUtcMs = cardSeekTargetUtcMs(card, state.syncOffsetMs, state.player.bufferStartUtcMs)
        if (!state.player.isLiveStreamActive && isLastCard) {
            lastStopWasExplicit = false
            hlsPlayer.resumeLiveFromUtcMs(state.streamUrl, targetPlaybackUtcMs)
        } else {
            hlsPlayer.seekToUtcMs(targetPlaybackUtcMs, autoPlay = true)
        }
    }

    fun jumpToLive() {
        lastStopWasExplicit = false
        val state = _uiState.value
        _uiState.update { it.copy(isSessionActive = true) }
        val maxSubtitleTargetUtcMs = if (feedActive && state.player.isLiveStreamActive) {
            val latestSeg = lastRawFeedSegments.lastOrNull { !it.isAd }
            val latestPlayable = state.cards.lastOrNull { !it.isMissedGap && !it.isAd }
            val targetStartUtc = latestSeg?.startUtcMs ?: latestPlayable?.startUtcMs ?: 0L
            val targetEndUtc = latestSeg?.endUtcMs ?: latestPlayable?.endUtcMs ?: 0L
            if (targetEndUtc > 0L) {
                val safeEnd = maxOf(targetStartUtc + 50L, targetEndUtc - 3_500L)
                (safeEnd - state.syncOffsetMs).coerceAtLeast(state.player.bufferStartUtcMs)
            } else {
                0L
            }
        } else {
            0L
        }
        hlsPlayer.seekToLiveEdge(state.streamUrl, maxTargetUtcMs = maxSubtitleTargetUtcMs)
        if (feedActive && isSubtitleSessionAllowed() && !isAbairQuotaKnownExhaustedToday()) {
            val pingUrl = effectivePresenceUrl()
            val secret = _uiState.value.appSecret
            if (pingUrl.isNotBlank()) {
                hasSentActivePresencePing = true
                val seq = presenceSeq.incrementAndGet()
                viewModelScope.launch {
                    repository.sendPresencePing(
                        pingUrl,
                        clientId,
                        stop = false,
                        appSecret = secret,
                        seq = seq,
                        behindMs = 0L,
                    )
                }
            }
        }
    }

    fun setEnglishMode(mode: EnglishDisplayMode) {
        prefs.edit().putString(KEY_ENGLISH_MODE, mode.name).apply()
        _uiState.update { it.copy(englishMode = mode) }
    }

    private fun loadSavedEnglishMode(): EnglishDisplayMode {
        val raw = prefs.getString(KEY_ENGLISH_MODE, null) ?: return EnglishDisplayMode.SHOW
        return runCatching { EnglishDisplayMode.valueOf(raw) }.getOrDefault(EnglishDisplayMode.SHOW)
    }

    private fun applyIdiomNotes(segment: SubtitleSegment): SubtitleSegment {
        if (segment.isMusic || segment.ga.isBlank() || segment.notes.isNotEmpty()) return segment
        val extracted = IrishIdiomMatcher.extract(segment.ga)
        return if (extracted.isEmpty()) segment else segment.copy(notes = extracted)
    }

    private fun applyIdiomNotesList(segments: List<SubtitleSegment>): List<SubtitleSegment> {
        if (segments.isEmpty()) return segments
        var changed = false
        val out = ArrayList<SubtitleSegment>(segments.size)
        for (seg in segments) {
            val updated = applyIdiomNotes(seg)
            if (updated !== seg) changed = true
            out.add(updated)
        }
        return if (changed) out else segments
    }

    fun setAppLanguage(language: AppLanguage) {
        AppLanguagePrefs.save(getApplication(), language)
        _uiState.update { it.copy(appLanguage = language) }
        RadioPlaybackBridge.updateNotificationChannelLocale(getApplication(), language)
        syncPlaybackNotification(_uiState.value)
    }

    fun setThemeMode(mode: AppThemeMode) {
        prefs.edit().putString(KEY_THEME_MODE, mode.name).apply()
        _uiState.update { it.copy(themeMode = mode) }
    }

    private fun loadSavedThemeMode(): AppThemeMode {
        val raw = prefs.getString(KEY_THEME_MODE, null) ?: return AppThemeMode.SYSTEM
        return runCatching { AppThemeMode.valueOf(raw) }.getOrDefault(AppThemeMode.SYSTEM)
    }

    fun dismissCoachHints() {
        prefs.edit().putBoolean(KEY_COACH_HINTS_DISMISSED, true).apply()
        _uiState.update { it.copy(coachHintsDismissed = true, coachHintStep = 0) }
    }

    fun dismissLandscapeHint() {
        if (_uiState.value.landscapeHintDismissed) return
        prefs.edit().putBoolean(KEY_LANDSCAPE_HINT_DISMISSED, true).apply()
        _uiState.update { it.copy(landscapeHintDismissed = true) }
    }

    fun setCoachHintsEnabled(enabled: Boolean) {
        if (enabled) {
            prefs.edit()
                .putBoolean(KEY_COACH_HINTS_DISMISSED, false)
                .putBoolean(KEY_LANDSCAPE_HINT_DISMISSED, false)
                .apply()
            _uiState.update {
                it.copy(
                    coachHintsDismissed = false,
                    landscapeHintDismissed = false,
                    coachHintStep = 0,
                )
            }
        } else {
            dismissCoachHints()
        }
    }

    fun setWordHighlightingEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WORD_HIGHLIGHTING, enabled).apply()
        _uiState.update { it.copy(wordHighlightingEnabled = enabled) }
    }

    fun setAnimateWaveforms(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ANIMATE_WAVEFORMS, enabled).apply()
        _uiState.update { it.copy(animateWaveforms = enabled) }
    }

    private fun effectiveAbairStatusUrl(state: RadioUiState = _uiState.value): String =
        effectiveServerApiUrl("/api/abair/status", state)

    private fun currentUtcDayKey(): String {
        return Instant.now().atOffset(ZoneOffset.UTC).toLocalDate().toString()
    }

    private fun utcDayKey(epochMs: Long): String {
        return Instant.ofEpochMilli(epochMs).atOffset(ZoneOffset.UTC).toLocalDate().toString()
    }

    private fun isQuotaFromTodayUtc(quota: AbairQuota?): Boolean {
        if (quota == null) return false
        return quota.updatedAtMs > 0L && utcDayKey(quota.updatedAtMs) == currentUtcDayKey()
    }

    private fun resolveFreshFeedQuota(feedQuota: AbairQuota?, feedUpdatedAtMs: Long): AbairQuota? {
        if (feedQuota == null) return null
        val feedQuotaTs = feedQuota.updatedAtMs.takeIf { it > 0L } ?: feedUpdatedAtMs
        if (feedQuotaTs <= 0L || utcDayKey(feedQuotaTs) != currentUtcDayKey()) {
            // Ignore stale quota embedded in a subtitles.json written on a prior UTC day
            return null
        }
        val current = _uiState.value.abairQuota
        if (isQuotaFromTodayUtc(current) && feedQuotaTs < (current?.updatedAtMs ?: 0L)) {
            // Never let an older subtitles.json snapshot overwrite a fresher /api/abair/status balance
            return null
        }
        return if (feedQuota.updatedAtMs == feedQuotaTs) feedQuota else feedQuota.copy(updatedAtMs = feedQuotaTs)
    }

    private fun isAbairQuotaKnownExhaustedToday(): Boolean {
        val quota = _uiState.value.abairQuota ?: return false
        val today = currentUtcDayKey()
        val staleByCachedDay = cachedQuotaUtcDay.isNotEmpty() && cachedQuotaUtcDay != today
        val staleByTimestamp = quota.updatedAtMs > 0L && utcDayKey(quota.updatedAtMs) != today
        if (staleByCachedDay || staleByTimestamp) {
            // Midnight UTC passed — ABAIR daily quota has reset; clear stale cached balance
            cachedQuotaUtcDay = ""
            _uiState.update { it.copy(abairQuota = null, abairQuotaError = null) }
            return false
        }
        return quota.isExhausted
    }

    private fun loadCachedAbairQuota(): AbairQuota? {
        val savedDay = prefs.getString(KEY_CACHED_QUOTA_DAY, null) ?: return null
        val today = currentUtcDayKey()
        if (savedDay != today) return null
        val updatedAtMs = prefs.getLong(KEY_CACHED_QUOTA_UPDATED_AT, 0L)
        if (updatedAtMs <= 0L || utcDayKey(updatedAtMs) != today) return null
        val cap = prefs.getLong(KEY_CACHED_QUOTA_CAP, 0L)
        if (cap <= 0L) return null
        cachedQuotaUtcDay = savedDay
        val spent = prefs.getLong(KEY_CACHED_QUOTA_SPENT, 0L)
        val left = prefs.getLong(KEY_CACHED_QUOTA_LEFT, (cap - spent).coerceAtLeast(0L))
        return AbairQuota(
            tier = prefs.getString(KEY_CACHED_QUOTA_TIER, "BASIC") ?: "BASIC",
            status = prefs.getString(KEY_CACHED_QUOTA_STATUS, "active") ?: "active",
            spent = spent,
            cap = cap,
            left = left,
            leftMinutesEst = prefs.getInt(KEY_CACHED_QUOTA_LEFT_MIN, (left / (33L * 60L)).toInt()),
            updatedAtMs = updatedAtMs,
        )
    }

    private fun saveCachedAbairQuota(quota: AbairQuota) {
        val today = currentUtcDayKey()
        val effectiveTs = quota.updatedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
        if (utcDayKey(effectiveTs) != today) return
        cachedQuotaUtcDay = today
        prefs.edit()
            .putString(KEY_CACHED_QUOTA_DAY, today)
            .putString(KEY_CACHED_QUOTA_TIER, quota.tier)
            .putString(KEY_CACHED_QUOTA_STATUS, quota.status)
            .putLong(KEY_CACHED_QUOTA_SPENT, quota.spent)
            .putLong(KEY_CACHED_QUOTA_CAP, quota.cap)
            .putLong(KEY_CACHED_QUOTA_LEFT, quota.left)
            .putInt(KEY_CACHED_QUOTA_LEFT_MIN, quota.leftMinutesEst)
            .putLong(KEY_CACHED_QUOTA_UPDATED_AT, effectiveTs)
            .apply()
    }

    fun refreshAbairQuota(silent: Boolean = false) {
        if (isAbairQuotaKnownExhaustedToday()) {
            quotaJob?.cancel()
            quotaJob = null
            if (!silent) {
                _uiState.update {
                    it.copy(
                        abairQuotaLoading = false,
                        abairQuotaError = "Daily limit reached — server stays asleep until Midnight UTC",
                    )
                }
            }
            return
        }
        val statusUrl = effectiveAbairStatusUrl()
        val feedUrl = _uiState.value.feedUrl.trim()
        val secret = _uiState.value.appSecret
        if (statusUrl.isBlank() && feedUrl.isBlank()) {
            if (!silent) {
                _uiState.update {
                    it.copy(
                        abairQuotaLoading = false,
                        abairQuotaError = "No HTTPS subtitle server configured for this build",
                    )
                }
            }
            return
        }
        lastQuotaRefreshElapsedMs = SystemClock.elapsedRealtime()
        quotaJob?.cancel()
        quotaJob = viewModelScope.launch {
            if (!silent) {
                _uiState.update { it.copy(abairQuotaLoading = true, abairQuotaError = null) }
            }
            if (statusUrl.isNotBlank()) {
                val wakeHintJob = if (!silent) {
                    launch {
                        delay(COLD_WAKE_HINT_DELAY_MS)
                        _uiState.update { cur ->
                            if (cur.abairQuotaLoading) {
                                cur.copy(abairQuotaError = "Waking subtitle server...")
                            } else {
                                cur
                            }
                        }
                    }
                } else {
                    null
                }
                var attemptRes = repository.fetchAbairStatus(statusUrl, appSecret = secret)
                val firstErr = attemptRes.exceptionOrNull()
                val retryableColdStart = firstErr != null &&
                    firstErr !is AppSecretUnauthorizedException &&
                    (firstErr is java.io.IOException ||
                        firstErr.message?.contains("502") == true ||
                        firstErr.message?.contains("503") == true)
                if (!silent && retryableColdStart) {
                    _uiState.update { cur ->
                        cur.copy(abairQuotaError = "Waking subtitle server...")
                    }
                    delay(2_500L)
                    attemptRes = repository.fetchAbairStatus(statusUrl, appSecret = secret)
                }
                wakeHintJob?.cancel()
                if (attemptRes.isSuccess) {
                    val resp = attemptRes.getOrThrow()
                    saveCachedAbairQuota(resp.quota)
                    _uiState.update { cur ->
                        cur.copy(
                            abairQuota = resp.quota,
                            abairQuotaLoading = false,
                            abairQuotaError = null,
                            serverBuild = resp.serverBuild ?: repository.lastServerBuild ?: cur.serverBuild,
                            publisherBuild = resp.publisherBuild ?: repository.lastPublisherBuild ?: cur.publisherBuild,
                            hasContactedServer = true,
                        )
                    }
                    syncSubtitleSession(hlsPlayer.state.value)
                    return@launch
                }

                val err = attemptRes.exceptionOrNull()
                if (!silent) {
                    _uiState.update { cur ->
                        cur.copy(
                            abairQuotaLoading = false,
                            abairQuotaError = err?.message ?: "Quota check failed",
                            serverBuild = repository.lastServerBuild ?: cur.serverBuild,
                            publisherBuild = repository.lastPublisherBuild ?: cur.publisherBuild,
                            hasContactedServer = cur.hasContactedServer || repository.lastServerBuild != null,
                        )
                    }
                } else if (repository.lastServerBuild != null || repository.lastPublisherBuild != null) {
                    _uiState.update { cur ->
                        cur.copy(
                            serverBuild = repository.lastServerBuild ?: cur.serverBuild,
                            publisherBuild = repository.lastPublisherBuild ?: cur.publisherBuild,
                            hasContactedServer = cur.hasContactedServer || repository.lastServerBuild != null,
                        )
                    }
                }
            } else {
                // In R2-only mode, pull latest quota snapshot embedded in subtitles.json
                repository.fetchFeed(feedUrl, appSecret = secret)
                    .onSuccess { feed ->
                        val freshQuota = resolveFreshFeedQuota(feed.abairQuota, feed.updatedAtMs)
                        freshQuota?.let { saveCachedAbairQuota(it) }
                        _uiState.update {
                            it.copy(
                                abairQuota = freshQuota ?: it.abairQuota,
                                abairQuotaLoading = false,
                                serverBuild = feed.serverBuild ?: repository.lastServerBuild ?: it.serverBuild,
                                publisherBuild = feed.publisherBuild ?: repository.lastPublisherBuild ?: it.publisherBuild,
                                hasContactedServer = true,
                                abairQuotaError = if (!silent && freshQuota == null) {
                                    "Quota updates once live subtitles start"
                                } else {
                                    it.abairQuotaError
                                },
                            )
                        }
                        if (freshQuota != null) {
                            syncSubtitleSession(hlsPlayer.state.value)
                        }
                    }
                    .onFailure { err ->
                        if (!silent) {
                            _uiState.update {
                                it.copy(abairQuotaLoading = false, abairQuotaError = err.message ?: "Quota check failed")
                            }
                        }
                    }
            }
        }
    }

    private fun effectiveServerApiUrl(path: String, state: RadioUiState = _uiState.value): String {
        val explicitBase = BuildConfig.DEFAULT_API_BASE_URL.trim().trimEnd('/')
        if (explicitBase.isNotEmpty()) {
            return "$explicitBase$path"
        }
        if (state.feedUrl.contains("/data/live_hls_subtitles.json")) {
            return runCatching {
                val u = URL(state.feedUrl)
                val portPart = if (u.port > 0) ":${u.port}" else ""
                "${u.protocol}://${u.host}$portPart$path"
            }.getOrDefault("")
        }
        return ""
    }

    private fun effectiveWordTranslateUrl(state: RadioUiState = _uiState.value): String =
        effectiveServerApiUrl("/api/translate-word", state)

    private data class PreRollAdUiRender(
        val cards: List<DisplayCard> = emptyList(),
        val activeCardKey: String? = null,
        val playbackMs: Long = 0L,
        val isCaching: Boolean = false,
    )

    private fun resetPreRollAdState() {
        adJobsByCue.values.forEach { it.cancel() }
        adJobsByCue.clear()
        adLookupStateByCue.clear()
        adCandidatesByCue.clear()
        matchedAdsByCue.clear()
        adRetryAfterElapsedMsByCue.clear()
        adHighWaterMsByCue.clear()
        adFirstSeenMsByCue.clear()
    }

    private fun computePreRollAdUiState(snap: PlayerSnapshot): PreRollAdUiRender {
        if (!snap.isAdPlaying || snap.activeAdCueId.isEmpty()) {
            return PreRollAdUiRender()
        }
        val cueId = snap.activeAdCueId
        val matched = matchedAdsByCue[cueId]
        if (matched == null || !matched.entry.isIrish) {
            return PreRollAdUiRender(isCaching = false)
        }
        val adPlaybackMs = if (snap.activeAdMediaPosMs >= 0L) {
            (snap.activeAdMediaPosMs - matched.adOriginMediaMs).coerceAtLeast(0L)
        } else {
            0L
        }
        val firstSeen = adFirstSeenMsByCue.getOrPut(cueId) { adPlaybackMs }
        val prevHighWater = adHighWaterMsByCue[cueId] ?: adPlaybackMs
        val highWater = maxOf(prevHighWater, adPlaybackMs)
        adHighWaterMsByCue[cueId] = highWater

        val bufferedAdRange = hlsPlayer.getBufferedAdMediaRangeMs(cueId)
        val bufferedMinAdMs = if (bufferedAdRange != null) {
            (bufferedAdRange.first - matched.adOriginMediaMs).coerceAtLeast(0L)
        } else {
            0L
        }
        val revealCeiling = highWater + UPCOMING_REVEAL_LEAD_MS
        val visibleCues = matched.entry.cues.filter { cue ->
            val isCurrentCue = adPlaybackMs >= cue.startMs && adPlaybackMs < cue.endMs
            if (isCurrentCue) {
                true
            } else {
                val withinFirstSeen = cue.endMs > (firstSeen - 1_500L)
                val withinBufferedAudio = bufferedAdRange == null ||
                    cue.endMs > (bufferedMinAdMs + BUFFER_BOUNDARY_TOLERANCE_MS)
                cue.startMs <= revealCeiling && withinFirstSeen && withinBufferedAudio
            }
        }.ifEmpty {
            matched.entry.cues.filter { cue -> cue.endMs > adPlaybackMs }.take(1)
        }
        val cards = visibleCues.map { cue ->
            val resolvedNotes = cue.notes.ifEmpty { IrishIdiomMatcher.extract(cue.ga) }
            DisplayCard(
                key = "ad:${cueId}:${cue.id}",
                isMusicGroup = false,
                isAd = true,
                isPreRollAd = true,
                startUtcMs = cue.startMs,
                endUtcMs = cue.endMs,
                firstId = cue.id,
                lastId = cue.id,
                primarySegment = SubtitleSegment(
                    id = cue.id,
                    seq = cue.id,
                    startUtcMs = cue.startMs,
                    endUtcMs = cue.endMs,
                    speechStartUtcMs = cue.speechStartMs,
                    speechEndUtcMs = cue.speechEndMs,
                    isMusic = false,
                    isAd = true,
                    ga = cue.ga,
                    en = cue.en,
                    notes = resolvedNotes,
                ),
            )
        }
        val activeKey = findActiveCardKey(cards, adPlaybackMs)
            ?: cards.firstOrNull { adPlaybackMs >= it.startUtcMs && adPlaybackMs < it.endUtcMs }?.key
            ?: cards.lastOrNull()?.key
        return PreRollAdUiRender(
            cards = cards,
            activeCardKey = activeKey,
            playbackMs = adPlaybackMs,
            isCaching = false,
        )
    }

    private fun processBufferedPreRollAds(snap: PlayerSnapshot) {
        if (!isSubtitleSessionAllowed()) return
        if (!snap.isPlaying && !snap.isBuffering && !snap.playWhenReady) return
        val lookupUrl = effectiveServerApiUrl("/api/ads/lookup")
        if (lookupUrl.isBlank()) return
        val runs = hlsPlayer.getBufferedAdRuns()
        if (runs.isEmpty()) return

        val nowElapsed = SystemClock.elapsedRealtime()
        val secret = _uiState.value.appSecret
        val genAtLaunch = snap.bufferGeneration

        for (run in runs) {
            val cueId = run.cueId
            if (matchedAdsByCue.containsKey(cueId)) continue

            // Re-run local ADTS fingerprint match as additional segments of this ad land in RAM
            val cachedCandidates = adCandidatesByCue[cueId]
            if (!cachedCandidates.isNullOrEmpty()) {
                val localMatch = hlsPlayer.matchAdCandidates(cueId, cachedCandidates)
                if (localMatch != null) {
                    matchedAdsByCue[cueId] = localMatch
                    adLookupStateByCue[cueId] = "hit"
                    continue
                }
            }

            val lookupState = adLookupStateByCue[cueId]
            val retryAfter = adRetryAfterElapsedMsByCue[cueId] ?: 0L
            if (lookupState == null || (lookupState == "failed" && nowElapsed >= retryAfter)) {
                adLookupStateByCue[cueId] = "pending"
                adJobsByCue[cueId]?.cancel()
                adJobsByCue[cueId] = viewModelScope.launch {
                    val res = repository.lookupAdSubtitles(
                        lookupUrl = lookupUrl,
                        adId = run.adId,
                        tlenMs = run.tlenMs,
                        appSecret = secret,
                    )
                    if (genAtLaunch != lastBufferGeneration) return@launch
                    res.onSuccess { candidates ->
                        adCandidatesByCue[cueId] = candidates
                        val matched = hlsPlayer.matchAdCandidates(cueId, candidates)
                        if (matched != null) {
                            matchedAdsByCue[cueId] = matched
                            adLookupStateByCue[cueId] = "hit"
                        } else {
                            adLookupStateByCue[cueId] = "miss"
                        }
                        hlsPlayer.refreshClock()
                    }.onFailure {
                        adLookupStateByCue[cueId] = "failed"
                        adRetryAfterElapsedMsByCue[cueId] = SystemClock.elapsedRealtime() + AD_LOOKUP_RETRY_MS
                    }
                }
                continue
            }
            // Client stays strictly read-only on /api/ads/lookup (zero audio leaves the phone);
            // the backend HLS publisher populates the shared pre-roll ad cache server-side.
        }
    }

    fun inspectWord(
        rawWord: String,
        contextSentence: String,
        contextEnglish: String = "",
        cardKey: String? = null,
    ) {
        val base = IrishMutationHelper.inspect(rawWord, contextSentence, contextEnglish) ?: return
        val translateUrl = effectiveWordTranslateUrl()
        val quotaExhausted = isAbairQuotaKnownExhaustedToday()
        wordLookupJob?.cancel()
        wordLookupJob = null

        val canCallBackend = translateUrl.isNotBlank() && !quotaExhausted
        if (!canCallBackend) {
            val errMsg = if (quotaExhausted) {
                "Daily quota reached — tap Teanglann or Foclóir below"
            } else {
                "Translation unavailable — tap Teanglann or Foclóir below"
            }
            _uiState.update {
                it.copy(
                    inspectedWord = base.copy(
                        isLoadingTranslation = false,
                        translationError = errMsg,
                    ),
                    inspectedCardKey = cardKey,
                )
            }
            return
        }

        val initial = base.copy(
            isLoadingTranslation = true,
            translationError = null,
        )
        _uiState.update { it.copy(inspectedWord = initial, inspectedCardKey = cardKey) }

        val secret = _uiState.value.appSecret
        wordLookupJob = viewModelScope.launch {
            val serverRes = repository.translateWord(
                translateUrl = translateUrl,
                word = base.surface,
                root = base.lookupRoot,
                contextGa = contextSentence,
                contextEn = contextEnglish,
                appSecret = secret,
            )
            val data = serverRes.getOrNull()
            if (data != null && data.meaning.isNotBlank()) {
                _uiState.update { cur ->
                    val current = cur.inspectedWord
                    if (current != null && current.surface == base.surface && current.contextSentence == contextSentence) {
                        cur.copy(
                            inspectedWord = current.copy(
                                translation = data.meaning,
                                lemma = data.lemma.ifBlank { null },
                                partOfSpeech = data.partOfSpeech.ifBlank { null },
                                usageNote = data.note.ifBlank { null },
                                isLoadingTranslation = false,
                                translationError = null,
                            )
                        )
                    } else {
                        cur
                    }
                }
                return@launch
            }
            val serverError = serverRes.exceptionOrNull()?.message
            _uiState.update { cur ->
                val current = cur.inspectedWord
                if (current != null && current.surface == base.surface && current.contextSentence == contextSentence) {
                    cur.copy(
                        inspectedWord = current.copy(
                            isLoadingTranslation = false,
                            translationError = serverError?.takeIf { it.isNotBlank() }
                                ?: "Translation unavailable — tap Teanglann or Foclóir below",
                        )
                    )
                } else {
                    cur
                }
            }
        }
    }

    fun inspectPhraseNote(
        note: String,
        cardKey: String,
        contextSentence: String,
        contextEnglish: String = "",
    ) {
        val clean = note.trim()
        if (clean.isEmpty()) return
        wordLookupJob?.cancel()
        wordLookupJob = null

        val parts = clean.split(Regex("\\s*(?:=|—|–|:)\\s*"), limit = 2)
        val phrase = parts.getOrNull(0)?.trim().orEmpty().ifEmpty { clean }
        val meaning = parts.getOrNull(1)?.trim().orEmpty().ifEmpty { null }
        val firstToken = phrase.split(Regex("\\s+")).firstOrNull().orEmpty()
        val mutatedBase = IrishMutationHelper.inspect(firstToken, contextSentence, contextEnglish)
        val lookupRoot = mutatedBase?.lookupRoot?.takeIf { it.isNotBlank() } ?: phrase

        val inspected = InspectedWord(
            surface = phrase,
            lookupRoot = lookupRoot,
            mutationNote = null,
            contextSentence = contextSentence,
            contextEnglish = contextEnglish,
            translation = meaning ?: clean,
            partOfSpeech = "idiom",
            isLoadingTranslation = false,
        )
        _uiState.update { it.copy(inspectedWord = inspected, inspectedCardKey = cardKey) }
    }

    fun dismissInspector() {
        wordLookupJob?.cancel()
        wordLookupJob = null
        _uiState.update { it.copy(inspectedWord = null, inspectedCardKey = null) }
    }

    private fun startClockTicker() {
        clockJob?.cancel()
        clockJob = viewModelScope.launch {
            while (isActive) {
                hlsPlayer.refreshClock()
                delay(80L)
            }
        }
    }

    private fun startFeedPolling() {
        pollJob?.cancel()
        if (isAbairQuotaKnownExhaustedToday()) {
            pollJob = null
            return
        }
        pollJob = viewModelScope.launch {
            var sessionContactedServer = false
            sessionFeedPolledOnce = false
            var consecutiveFailures = 0
            coldStartGraceUntilElapsedMs = SystemClock.elapsedRealtime() + COLD_START_GRACE_MS
            while (isActive && feedActive && isSubtitleSessionAllowed() && !isAbairQuotaKnownExhaustedToday()) {
                val url = _uiState.value.feedUrl.trim()
                if (url.isEmpty()) {
                    _uiState.update {
                        it.copy(
                            isWakingServer = false,
                            isAwaitingLiveSubtitles = false,
                            feedStatus = "Subtitle server not configured",
                            feedError = "No HTTPS subtitle server configured for this build.",
                        )
                    }
                    delay(10_000L)
                    continue
                }
                if (!isNetworkAvailable()) {
                    consecutiveFailures = (consecutiveFailures + 1).coerceAtMost(4)
                    _uiState.update {
                        it.copy(
                            isWakingServer = false,
                            isAwaitingLiveSubtitles = false,
                            feedError = "No internet connection",
                        )
                    }
                    delay((FEED_POLL_INTERVAL_MS * (1L shl (consecutiveFailures - 1))).coerceAtMost(15_000L))
                    continue
                }
                val secret = _uiState.value.appSecret
                val resumeHintJob = if (!sessionContactedServer && !_uiState.value.isAwaitingLiveSubtitles) {
                    launch {
                        delay(RESUME_FEEDBACK_DELAY_MS)
                        if (!sessionContactedServer && feedActive && isSubtitleSessionAllowed()) {
                            _uiState.update { cur ->
                                if (cur.feedError != null || cur.activeCardKey != null) {
                                    cur
                                } else {
                                    cur.copy(isAwaitingLiveSubtitles = true)
                                }
                            }
                        }
                    }
                } else {
                    null
                }
                val wakeHintJob = if (!sessionContactedServer) {
                    launch {
                        delay(COLD_WAKE_HINT_DELAY_MS)
                        if (!sessionContactedServer && feedActive && isSubtitleSessionAllowed()) {
                            _uiState.update { cur ->
                                if (cur.feedError != null) {
                                    cur
                                } else {
                                    cur.copy(
                                        isWakingServer = true,
                                        didWakeColdServer = true,
                                        isAwaitingLiveSubtitles = true,
                                        feedStatus = "Waking subtitle server...",
                                    )
                                }
                            }
                        }
                    }
                } else {
                    null
                }
                val result = repository.fetchFeed(url, appSecret = secret)
                resumeHintJob?.cancel()
                wakeHintJob?.cancel()
                if (!feedActive || !isSubtitleSessionAllowed()) break
                result.onSuccess { feed ->
                    consecutiveFailures = 0
                    val wasFirstSessionContact = !sessionContactedServer
                    val wasColdWaking = _uiState.value.isWakingServer
                    sessionContactedServer = true
                    sessionFeedPolledOnce = true
                    coldStartGraceUntilElapsedMs = 0L
                    val wasWaking = wasColdWaking
                    val freshFeedQuota = resolveFreshFeedQuota(feed.abairQuota, feed.updatedAtMs)
                    val feedReportsExhaustedToday = feed.statusMsg.contains("daily token limit", ignoreCase = true) &&
                        feed.updatedAtMs > 0L &&
                        utcDayKey(feed.updatedAtMs) == currentUtcDayKey()
                    val effectiveQuota = freshFeedQuota ?: if (feedReportsExhaustedToday) {
                        val existing = _uiState.value.abairQuota
                        AbairQuota(
                            tier = existing?.tier ?: "BASIC",
                            status = "exhausted",
                            spent = existing?.cap ?: 100_000L,
                            cap = existing?.cap ?: 100_000L,
                            left = 0L,
                            leftMinutesEst = 0,
                            updatedAtMs = feed.updatedAtMs,
                        )
                    } else {
                        null
                    }
                    effectiveQuota?.let { saveCachedAbairQuota(it) }
                    if (effectiveQuota?.isExhausted == true) {
                        _uiState.update { cur ->
                            cur.copy(
                                abairQuota = effectiveQuota,
                                serverBuild = feed.serverBuild ?: repository.lastServerBuild ?: cur.serverBuild,
                                publisherBuild = feed.publisherBuild ?: repository.lastPublisherBuild ?: cur.publisherBuild,
                                hasContactedServer = true,
                                feedError = null,
                            )
                        }
                        feedActive = false
                        stopPresenceAndPolling(
                            paused = true,
                            statusOverride = "Daily subtitle limit reached (resets Midnight UTC)",
                        )
                        return@onSuccess
                    }
                    if ((wasWaking || wasFirstSessionContact) && feedActive && isSubtitleSessionAllowed()) {
                        val pingUrl = effectivePresenceUrl()
                        if (pingUrl.isNotBlank()) {
                            hasSentActivePresencePing = true
                            val seq = presenceSeq.incrementAndGet()
                            val behindMs = currentBehindFrontierMs()
                            viewModelScope.launch {
                                repository.sendPresencePing(
                                    pingUrl,
                                    clientId,
                                    stop = false,
                                    appSecret = secret,
                                    seq = seq,
                                    behindMs = behindMs,
                                )
                            }
                        }
                    }
                    val needsQuotaRefresh = wasWaking ||
                        _uiState.value.abairQuota == null ||
                        !isQuotaFromTodayUtc(_uiState.value.abairQuota)
                    if (needsQuotaRefresh && quotaJob?.isActive != true) {
                        val nowElapsed = SystemClock.elapsedRealtime()
                        val cooldownElapsed = lastQuotaRefreshElapsedMs == 0L ||
                            (nowElapsed - lastQuotaRefreshElapsedMs) >= QUOTA_RETRY_COOLDOWN_MS
                        if (wasWaking || cooldownElapsed) {
                            refreshAbairQuota(silent = true)
                        }
                    }
                    lastRawFeedSegments = feed.segments
                    hlsPlayer.calibrateTimingsAsync(feed.segments)
                    _uiState.update { cur ->
                        val curPlayer = hlsPlayer.state.value
                        val effectiveUtc = if (curPlayer.playbackUtcMs > 0L) curPlayer.playbackUtcMs + cur.syncOffsetMs else 0L
                        updateMaxReachedPlaybackUtcMs(effectiveUtc, curPlayer.calibration.offsetMs)
                        val bufStart = curPlayer.bufferStartUtcMs
                        val rollingCutoff = computeRollingCutoffUtcMs(curPlayer, effectiveUtc)
                        val revealCeiling = computeRevealCeilingUtcMs(effectiveUtc)
                        val musicHandoffUtc = computeMusicHandoffUtcMs(cur.segments, effectiveUtc)
                        val mergedSegments = if (bufStart > 0L) {
                            val visibleSegments = feed.segments.filter {
                                isSegmentWithinVisibleAudio(
                                    it,
                                    bufStart,
                                    rollingCutoff,
                                    effectiveUtc,
                                    revealCeiling,
                                    musicHandoffUtc,
                                )
                            }
                            applyIdiomNotesList(
                                mergeSegments(cur.segments, visibleSegments)
                                    .filter {
                                        isSegmentWithinVisibleAudio(
                                            it,
                                            bufStart,
                                            rollingCutoff,
                                            effectiveUtc,
                                            revealCeiling,
                                            musicHandoffUtc,
                                        )
                                    },
                            )
                        } else {
                            cur.segments
                        }
                        val mergedCards = if (mergedSegments === cur.segments) {
                            cur.cards
                        } else {
                            buildDisplayCards(mergedSegments, curPlayer.discontinuityGaps)
                        }
                        val rawStatus = feed.statusMsg.trim()
                        val staleQuotaStatus = freshFeedQuota == null &&
                            rawStatus.contains("daily token limit", ignoreCase = true)
                        val displayStatus = when {
                            staleQuotaStatus -> "Listening for live Irish..."
                            curPlayer.playWhenReady && (
                                rawStatus.startsWith("Paused", ignoreCase = true) ||
                                    rawStatus.startsWith("Stopped", ignoreCase = true)
                                ) -> "Resuming live subtitles..."
                            (curPlayer.isPlaying || curPlayer.hasBufferedAudio) &&
                                rawStatus.startsWith("Connecting", ignoreCase = true) -> "Listening for live Irish..."
                            rawStatus.isNotBlank() -> rawStatus
                            else -> "Synced (${mergedSegments.size} segments)"
                        }
                        val nextActiveKey = findActiveCardKey(mergedCards, effectiveUtc)
                        val activeCard = nextActiveKey?.let { key -> mergedCards.firstOrNull { it.key == key } }
                        if (resumeAwaitingCardsBeforeEndUtcMs != Long.MIN_VALUE && mergedCards.isEmpty()) {
                            resumeAwaitingCardsBeforeEndUtcMs = 0L
                        }
                        val reachedPostResumeCard = hasReachedPostResumeCard(
                            activeCard = activeCard,
                            awaitingCardsBeforeEndUtcMs = resumeAwaitingCardsBeforeEndUtcMs,
                        )
                        if (reachedPostResumeCard) {
                            resumeAwaitingCardsBeforeEndUtcMs = Long.MIN_VALUE
                        }
                        val stillAwaitingLive = when {
                            reachedPostResumeCard -> false
                            wasFirstSessionContact &&
                                nextActiveKey == null &&
                                curPlayer.isLiveStreamActive &&
                                !curPlayer.isAdPlaying -> true
                            cur.isAwaitingLiveSubtitles && curPlayer.isLiveStreamActive -> true
                            resumeAwaitingCardsBeforeEndUtcMs != Long.MIN_VALUE &&
                                nextActiveKey == null &&
                                curPlayer.isLiveStreamActive &&
                                !curPlayer.isAdPlaying -> true
                            else -> false
                        }
                        val nextDidWakeColdServer = cur.didWakeColdServer &&
                            (mergedCards.isEmpty() || stillAwaitingLive)
                        cur.copy(
                            hasEnteredBroadcast = cur.hasEnteredBroadcast ||
                                (!curPlayer.isAdPlaying && curPlayer.playbackUtcMs > 0L),
                            player = curPlayer,
                            station = feed.station.ifBlank { cur.station },
                            streamUrl = sanitizeStreamUrl(feed.streamUrl, cur.streamUrl),
                            attribution = feed.attribution.ifBlank { cur.attribution },
                            feedStatus = displayStatus,
                            feedError = null,
                            isWakingServer = false,
                            didWakeColdServer = nextDidWakeColdServer,
                            isAwaitingLiveSubtitles = stillAwaitingLive,
                            abairQuota = freshFeedQuota ?: cur.abairQuota,
                            serverBuild = feed.serverBuild ?: repository.lastServerBuild ?: cur.serverBuild,
                            publisherBuild = feed.publisherBuild ?: repository.lastPublisherBuild ?: cur.publisherBuild,
                            hasContactedServer = true,
                            segments = mergedSegments,
                            cards = mergedCards,
                            syncedUtcMs = effectiveUtc,
                            activeSegmentIndex = findActiveSegmentIndex(mergedSegments, effectiveUtc),
                            activeCardKey = nextActiveKey,
                        )
                    }
                }.onFailure { err ->
                    consecutiveFailures = (consecutiveFailures + 1).coerceAtMost(4)
                    if (err is AppSecretUnauthorizedException) {
                        coldStartGraceUntilElapsedMs = 0L
                        _uiState.update {
                            it.copy(
                                isWakingServer = false,
                                isAwaitingLiveSubtitles = false,
                                feedError = err.message ?: "Unauthorized (check App Secret)",
                            )
                        }
                    } else {
                        val stillWakingColdServer = !sessionContactedServer &&
                            SystemClock.elapsedRealtime() < coldStartGraceUntilElapsedMs
                        if (stillWakingColdServer) {
                            _uiState.update { cur ->
                                cur.copy(
                                    isWakingServer = true,
                                    didWakeColdServer = true,
                                    isAwaitingLiveSubtitles = true,
                                    feedStatus = "Waking subtitle server...",
                                    feedError = null,
                                )
                            }
                        } else {
                            _uiState.update {
                                it.copy(
                                    isWakingServer = false,
                                    isAwaitingLiveSubtitles = false,
                                    feedError = err.message ?: "Unable to fetch subtitles",
                                )
                            }
                        }
                    }
                }
                val stillWakingColdServer = !sessionContactedServer &&
                    coldStartGraceUntilElapsedMs > 0L &&
                    SystemClock.elapsedRealtime() < coldStartGraceUntilElapsedMs
                val nextDelayMs = when {
                    consecutiveFailures > 0 && stillWakingColdServer -> COLD_WAKE_POLL_RETRY_MS
                    consecutiveFailures > 0 ->
                        (FEED_POLL_INTERVAL_MS * (1L shl (consecutiveFailures - 1))).coerceAtMost(15_000L)
                    else -> FEED_POLL_INTERVAL_MS
                }
                delay(nextDelayMs)
            }
        }
    }

    private fun currentBehindFrontierMs(snap: PlayerSnapshot = hlsPlayer.state.value): Long {
        if (snap.isLiveStreamActive && !snap.isBehindLive) return 0L
        if (snap.liveOffsetMs > 0L) {
            return (snap.liveOffsetMs - RnagHlsPlayer.DEFAULT_LIVE_OFFSET_MS).coerceAtLeast(0L)
        }
        return 0L
    }

    private fun computeRollingCutoffUtcMs(
        snap: PlayerSnapshot,
        effectiveUtcMs: Long,
    ): Long {
        val bufStart = snap.bufferStartUtcMs
        if (bufStart <= 0L) return 0L
        val bufFrontier = if (snap.bufferEndUtcMs > 0L) {
            (snap.bufferEndUtcMs - RnagHlsPlayer.DEFAULT_LIVE_OFFSET_MS).coerceAtLeast(bufStart)
        } else {
            0L
        }
        val frontierUtcMs = maxOf(effectiveUtcMs, bufFrontier)
        if (frontierUtcMs <= 0L) return 0L
        val rollingCutoff = frontierUtcMs - ROLLING_VISIBLE_WINDOW_MS
        return if (effectiveUtcMs > 0L) {
            minOf(rollingCutoff, effectiveUtcMs - ACTIVE_CARD_PROTECT_MS)
        } else {
            rollingCutoff
        }
    }

    private fun updateMaxReachedPlaybackUtcMs(
        effectiveUtcMs: Long,
        calibrationOffsetMs: Long?,
    ) {
        if (calibrationOffsetMs != lastAppliedCalibrationOffsetMs) {
            val prevOffset = lastAppliedCalibrationOffsetMs ?: 0L
            val nextOffset = calibrationOffsetMs ?: 0L
            if (maxReachedPlaybackUtcMs > 0L) {
                maxReachedPlaybackUtcMs = (maxReachedPlaybackUtcMs + (nextOffset - prevOffset))
                    .coerceAtLeast(0L)
            }
            lastAppliedCalibrationOffsetMs = calibrationOffsetMs
        }
        if (effectiveUtcMs > 0L) {
            maxReachedPlaybackUtcMs = maxOf(maxReachedPlaybackUtcMs, effectiveUtcMs)
        }
    }

    private fun computeRevealCeilingUtcMs(effectiveUtcMs: Long): Long {
        val highWater = maxOf(effectiveUtcMs, maxReachedPlaybackUtcMs)
        return if (highWater > 0L) highWater + UPCOMING_REVEAL_LEAD_MS else Long.MIN_VALUE
    }

    private fun computeMusicHandoffUtcMs(
        segments: List<SubtitleSegment>,
        effectiveUtcMs: Long,
    ): Long {
        if (effectiveUtcMs <= 0L || segments.isEmpty()) return 0L
        val active = segments.firstOrNull {
            !it.isMusic && !it.isAd && effectiveUtcMs >= it.startUtcMs && effectiveUtcMs < it.endUtcMs
        } ?: return 0L
        val speechStart = active.speechStartUtcMs.coerceIn(active.startUtcMs, active.endUtcMs)
        val speechEnd = active.speechEndUtcMs.coerceIn(speechStart, active.endUtcMs)
        if (speechEnd - speechStart >= 400L && speechEnd < active.endUtcMs - 400L && effectiveUtcMs >= speechEnd + MUSIC_HANDOFF_GRACE_MS) {
            return active.endUtcMs
        }
        return 0L
    }

    /**
     * Keeps displayed subtitles strictly aligned with playable audio still at the start of the
     * RAM buffer and holds back future segments until playback reaches them so upcoming cards
     * appear already active and highlighting instead of sitting dimmed ahead of speech.
     */
    private fun isSegmentWithinVisibleAudio(
        seg: SubtitleSegment,
        audioStartUtcMs: Long,
        rollingCutoffUtcMs: Long,
        activePlaybackUtcMs: Long = 0L,
        revealCeilingUtcMs: Long = 0L,
        musicHandoffEndUtcMs: Long = 0L,
    ): Boolean {
        if (audioStartUtcMs <= 0L) return false
        // Never remove the card currently under the playhead (playing or paused) even if its
        // start sits slightly before audioStartUtcMs; once playback moves past seg.endUtcMs it
        // drops cleanly.
        if (
            activePlaybackUtcMs > 0L &&
            activePlaybackUtcMs >= seg.startUtcMs &&
            activePlaybackUtcMs < seg.endUtcMs
        ) {
            return true
        }
        val allowMusicHandoff = seg.isMusic &&
            !seg.isAd &&
            musicHandoffEndUtcMs > 0L &&
            seg.startUtcMs <= musicHandoffEndUtcMs + 2_000L
        if (!allowMusicHandoff) {
            if (revealCeilingUtcMs == Long.MIN_VALUE) return false
            if (revealCeilingUtcMs > 0L && seg.startUtcMs > revealCeilingUtcMs) return false
        }
        if (seg.isMusic || seg.isAd) {
            val effectiveFloor = maxOf(audioStartUtcMs, rollingCutoffUtcMs)
            return seg.endUtcMs > effectiveFloor + BUFFER_BOUNDARY_TOLERANCE_MS
        }
        val speechStart = seg.speechStartUtcMs.coerceIn(seg.startUtcMs, seg.endUtcMs)
        val speechEnd = seg.speechEndUtcMs.coerceIn(speechStart, seg.endUtcMs)
        val hasSpeechSpan = (speechEnd - speechStart) >= 400L
        val effectiveStart = if (hasSpeechSpan) speechStart else seg.startUtcMs
        val effectiveEnd = if (hasSpeechSpan) speechEnd else seg.endUtcMs

        if (effectiveStart < audioStartUtcMs - AUDIO_START_SPEECH_TOLERANCE_MS) return false
        if (effectiveEnd <= audioStartUtcMs + BUFFER_BOUNDARY_TOLERANCE_MS) return false
        if (rollingCutoffUtcMs > 0L && effectiveEnd <= rollingCutoffUtcMs) return false
        return true
    }

    private fun startPresencePings() {
        stopPingJob?.cancel()
        stopPingJob = null
        presenceJob?.cancel()
        if (isAbairQuotaKnownExhaustedToday()) {
            presenceJob = null
            return
        }
        presenceJob = viewModelScope.launch {
            var firstPing = true
            while (isActive && feedActive && isSubtitleSessionAllowed() && !isAbairQuotaKnownExhaustedToday()) {
                val pingUrl = effectivePresenceUrl()
                val secret = _uiState.value.appSecret
                var pingOk = true
                if (pingUrl.isNotBlank()) {
                    hasSentActivePresencePing = true
                    val seq = presenceSeq.incrementAndGet()
                    val behindMs = currentBehindFrontierMs()
                    pingOk = repository.sendPresencePing(
                        pingUrl,
                        clientId,
                        stop = false,
                        appSecret = secret,
                        seq = seq,
                        behindMs = behindMs,
                    )
                }
                if (!pingOk) {
                    // Retry promptly while Fly.io wakes from cold stop instead of waiting 25s
                    delay(COLD_WAKE_POLL_RETRY_MS)
                } else if (firstPing) {
                    // Quick follow-up ping guards against any in-flight pause stop=1 racing on quick resume
                    firstPing = false
                    delay(1_500L)
                } else {
                    delay(PRESENCE_PING_INTERVAL_MS)
                }
            }
        }
    }

    private fun mergeSegments(
        existing: List<SubtitleSegment>,
        incoming: List<SubtitleSegment>,
    ): List<SubtitleSegment> {
        if (incoming.isEmpty()) return existing
        val merged = existing.toMutableList()
        for (seg in incoming) {
            // Remove any prior segment with the same start or substantial time overlap (> 2.5s)
            // so shifted HLS segment boundaries on reconnect never create duplicate/overlapping cards.
            merged.removeAll { old ->
                val sameStart = kotlin.math.abs(old.startUtcMs - seg.startUtcMs) <= 1_500L
                val overlapMs = minOf(old.endUtcMs, seg.endUtcMs) - maxOf(old.startUtcMs, seg.startUtcMs)
                sameStart || overlapMs > 2_500L
            }
            merged.add(seg)
        }
        merged.sortBy { it.startUtcMs }
        return if (merged.size > MAX_SESSION_SEGMENTS) {
            merged.takeLast(MAX_SESSION_SEGMENTS)
        } else {
            merged
        }
    }

    private fun isSameNonAdMusic(a: DisplayCard, b: DisplayCard): Boolean {
        if (!a.isMusicGroup || !b.isMusicGroup || a.isAd || b.isAd) return false
        val aEnglish = a.primarySegment.ga.contains("Spoken English", ignoreCase = true)
        val bEnglish = b.primarySegment.ga.contains("Spoken English", ignoreCase = true)
        return !aEnglish && !bEnglish
    }

    private fun buildDisplayCards(
        segments: List<SubtitleSegment>,
        audioGaps: List<Pair<Long, Long>>,
    ): List<DisplayCard> {
        val playable = collapseContiguousMusic(segments)
        if (playable.isEmpty()) return emptyList()

        val result = ArrayList<DisplayCard>(playable.size + audioGaps.size)
        for (idx in playable.indices) {
            val card = playable[idx]
            val prev = result.lastOrNull()
            if (prev != null && !prev.isMissedGap) {
                val segGapMs = card.startUtcMs - prev.endUtcMs
                val matchesAudioGap = audioGaps.any { (gStart, gEnd) ->
                    val audioGapDur = gEnd - gStart
                    val overlapMs = minOf(gEnd, card.startUtcMs) - maxOf(gStart, prev.endUtcMs)
                    val nearBounds = gStart >= prev.endUtcMs - GAP_MATCH_TOLERANCE_MS &&
                        gEnd <= card.startUtcMs + GAP_MATCH_TOLERANCE_MS
                    audioGapDur >= MISSED_GAP_THRESHOLD_MS && (overlapMs >= AUDIO_GAP_OVERLAP_MS || nearBounds)
                }
                if (!matchesAudioGap && isSameNonAdMusic(prev, card)) {
                    // Audio played continuously with music on both sides — keep a single
                    // Ceol / Music row instead of inserting a misleading "Subtitles paused" gap.
                    result[result.lastIndex] = prev.copy(
                        endUtcMs = maxOf(prev.endUtcMs, card.endUtcMs),
                        lastId = card.lastId,
                    )
                    continue
                }
                if (segGapMs >= MISSED_GAP_THRESHOLD_MS || (matchesAudioGap && segGapMs >= 2_500L)) {
                    result.add(
                        makeMissedGapCard(
                            startUtcMs = prev.endUtcMs,
                            endUtcMs = card.startUtcMs,
                            isAudioMissed = matchesAudioGap,
                        )
                    )
                }
            }
            result.add(card)
        }

        // If live ingestion already resumed across a pause gap before the first new subtitle arrives,
        // show the missed-audio card immediately below the last pre-pause card.
        val lastCard = result.lastOrNull { !it.isMissedGap } ?: return result
        val trailingGap = audioGaps.firstOrNull { (gStart, gEnd) ->
            gStart >= lastCard.endUtcMs - GAP_MATCH_TOLERANCE_MS &&
                gEnd - lastCard.endUtcMs >= MISSED_GAP_THRESHOLD_MS
        }
        if (trailingGap != null) {
            result.add(
                makeMissedGapCard(
                    startUtcMs = lastCard.endUtcMs,
                    endUtcMs = trailingGap.second,
                    isAudioMissed = true,
                )
            )
        }

        return result
    }

    private fun makeMissedGapCard(
        startUtcMs: Long,
        endUtcMs: Long,
        isAudioMissed: Boolean,
    ): DisplayCard {
        val safeEnd = maxOf(endUtcMs, startUtcMs)
        return DisplayCard(
            key = "gap:$startUtcMs",
            isMusicGroup = false,
            isAd = false,
            isMissedGap = true,
            isAudioMissedGap = isAudioMissed,
            startUtcMs = startUtcMs,
            endUtcMs = safeEnd,
            firstId = -1,
            lastId = -1,
            primarySegment = SubtitleSegment(
                id = -1,
                seq = -1,
                startUtcMs = startUtcMs,
                endUtcMs = safeEnd,
                isMusic = false,
                isAd = false,
                ga = if (isAudioMissed) "Fágadh ar lár agus ar sos" else "Fotheidil ar sos",
                en = if (isAudioMissed) "Audio missed while paused" else "Subtitles paused",
            ),
        )
    }

    private fun collapseContiguousMusic(segments: List<SubtitleSegment>): List<DisplayCard> {
        val result = mutableListOf<DisplayCard>()
        var i = 0
        while (i < segments.size) {
            val seg = segments[i]
            if (seg.isMusic) {
                var j = i
                while (
                    j + 1 < segments.size &&
                    segments[j + 1].isMusic &&
                    segments[j + 1].isAd == seg.isAd &&
                    segments[j + 1].startUtcMs - segments[j].endUtcMs <= MISSED_GAP_THRESHOLD_MS &&
                    segments[j + 1].id >= segments[j].id
                ) {
                    j++
                }
                val last = segments[j]
                result.add(
                    DisplayCard(
                        key = "music:${seg.startUtcMs}",
                        isMusicGroup = true,
                        isAd = seg.isAd,
                        startUtcMs = seg.startUtcMs,
                        endUtcMs = last.endUtcMs,
                        firstId = seg.id,
                        lastId = last.id,
                        primarySegment = seg,
                    )
                )
                i = j + 1
            } else {
                result.add(
                    DisplayCard(
                        key = "seg:${seg.startUtcMs}",
                        isMusicGroup = false,
                        isAd = seg.isAd,
                        startUtcMs = seg.startUtcMs,
                        endUtcMs = seg.endUtcMs,
                        firstId = seg.id,
                        lastId = seg.id,
                        primarySegment = seg,
                    )
                )
                i++
            }
        }
        return result
    }

    private fun findActiveSegmentIndex(segments: List<SubtitleSegment>, utcMs: Long): Int {
        if (utcMs <= 0L || segments.isEmpty()) return -1
        return segments.indexOfFirst { utcMs >= it.startUtcMs && utcMs < it.endUtcMs }
    }

    private fun findActiveCardKey(cards: List<DisplayCard>, utcMs: Long): String? {
        if (utcMs <= 0L || cards.isEmpty()) return null
        val exactIdx = cards.indexOfFirst { !it.isMissedGap && utcMs >= it.startUtcMs && utcMs < it.endUtcMs }
        val idx = if (exactIdx >= 0) {
            exactIdx
        } else {
            // Smoothly activate a newly-revealed card during its brief pre-start lead-in window
            // so it never flashes inactive/dimmed right before speech begins.
            cards.indexOfFirst {
                !it.isMissedGap && utcMs >= it.startUtcMs - ACTIVE_CARD_LEAD_IN_MS && utcMs < it.startUtcMs
            }
        }
        if (idx < 0) return null
        val card = cards[idx]
        if (!card.isMusicGroup && !card.isAd) {
            val seg = card.primarySegment
            val effectiveStart = seg.speechStartUtcMs.coerceIn(card.startUtcMs, card.endUtcMs)
            val effectiveEnd = seg.speechEndUtcMs.coerceIn(effectiveStart, card.endUtcMs)
            if (effectiveEnd - effectiveStart >= 400L) {
                if (effectiveEnd < card.endUtcMs - 400L && utcMs >= effectiveEnd + MUSIC_HANDOFF_GRACE_MS) {
                    val next = cards.getOrNull(idx + 1)
                    if (next != null && next.isMusicGroup && !next.isAd && next.startUtcMs <= card.endUtcMs + 2_000L) {
                        return next.key
                    }
                }
                if (effectiveStart > card.startUtcMs + 400L && utcMs < effectiveStart - SPEECH_LEAD_IN_MS) {
                    val prev = cards.getOrNull(idx - 1)
                    if (prev != null && prev.isMusicGroup && !prev.isAd && prev.endUtcMs >= card.startUtcMs - 2_000L) {
                        return prev.key
                    }
                }
            }
        }
        return card.key
    }

    override fun onCleared() {
        val keepAliveInBackground = cloisApp != null &&
            hlsPlayer.isPlayRequested() &&
            RadioPlaybackBridge.isActive

        isAppInForeground = false
        pausedSubtitlesInBackground = false
        backgroundSubtitleGraceJob?.cancel()
        backgroundSubtitleGraceJob = null
        audioFocusPauseGraceJob?.cancel()
        audioFocusPauseGraceJob = null
        pausedServiceTimeoutJob?.cancel()
        pausedServiceTimeoutJob = null
        quotaJob?.cancel()
        quotaJob = null
        feedActive = false
        resetPreRollAdState()
        clockJob?.cancel()
        pollJob?.cancel()
        presenceJob?.cancel()

        val pingUrl = effectivePresenceUrl()
        val secret = _uiState.value.appSecret
        if (hasSentActivePresencePing && pingUrl.isNotBlank()) {
            hasSentActivePresencePing = false
            val seq = presenceSeq.incrementAndGet()
            val repo = repository
            val cid = clientId
            stopPingJob?.cancel()
            stopPingScope.launch {
                repo.sendPresencePing(pingUrl, cid, stop = true, appSecret = secret, seq = seq)
            }
        }

        if (keepAliveInBackground) {
            cloisApp?.bindDetachedPlaybackControls(_uiState.value.streamUrl)
        } else {
            RadioPlaybackBridge.onPlay = null
            RadioPlaybackBridge.onPause = null
            RadioPlaybackBridge.onStop = null
            RadioPlaybackBridge.syncService(getApplication(), active = false, playing = false)
            if (cloisApp != null) {
                hlsPlayer.stop()
            } else {
                hlsPlayer.release()
            }
        }
        super.onCleared()
    }

    companion object {
        private val stopPingScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private const val KEY_FEED_URL = "feed_url"
        private const val KEY_PRESENCE_URL = "presence_ping_url"
        private const val KEY_APP_SECRET = "app_secret"
        private const val KEY_GITHUB_WAKE_TOKEN = "github_wake_token"
        private const val KEY_CACHED_QUOTA_DAY = "cached_quota_utc_day"
        private const val KEY_CACHED_QUOTA_TIER = "cached_quota_tier"
        private const val KEY_CACHED_QUOTA_STATUS = "cached_quota_status"
        private const val KEY_CACHED_QUOTA_SPENT = "cached_quota_spent"
        private const val KEY_CACHED_QUOTA_CAP = "cached_quota_cap"
        private const val KEY_CACHED_QUOTA_LEFT = "cached_quota_left"
        private const val KEY_CACHED_QUOTA_LEFT_MIN = "cached_quota_left_min"
        private const val KEY_CACHED_QUOTA_UPDATED_AT = "cached_quota_updated_at"
        private const val KEY_COACH_HINTS_DISMISSED = "coach_hints_dismissed"
        private const val KEY_LANDSCAPE_HINT_DISMISSED = "landscape_hint_dismissed"
        private const val KEY_WORD_HIGHLIGHTING = "word_highlighting_enabled"
        private const val KEY_ANIMATE_WAVEFORMS = "animate_waveforms_enabled"
        private const val KEY_ENGLISH_MODE = "english_display_mode"
        private const val KEY_TRANSLATION_MODE = "translation_engine_mode_v2"
        private const val KEY_THEME_MODE = "app_theme_mode"
        private const val MAX_SESSION_SEGMENTS = 120
        private const val AUDIO_FOCUS_PAUSE_GRACE_MS = 12_000L
        private const val BACKGROUND_SUBTITLE_GRACE_MS = 10_000L
        private const val BUFFER_BOUNDARY_TOLERANCE_MS = 1_500L
        private const val AUDIO_START_SPEECH_TOLERANCE_MS = 750L
        private const val ROLLING_VISIBLE_WINDOW_MS = 122_000L
        private const val ACTIVE_CARD_PROTECT_MS = 12_000L
        private const val MISSED_GAP_THRESHOLD_MS = 5_000L
        private const val AUDIO_GAP_OVERLAP_MS = 3_000L
        private const val GAP_MATCH_TOLERANCE_MS = 3_000L
        private const val RESUME_FEEDBACK_DELAY_MS = 600L
        private const val COLD_WAKE_HINT_DELAY_MS = 1_500L
        private const val COLD_WAKE_POLL_RETRY_MS = 3_000L
        private const val COLD_START_GRACE_MS = 25_000L
        private const val PAUSED_FGS_TIMEOUT_MS = 3L * 60L * 1000L
        private const val MUSIC_HANDOFF_GRACE_MS = 250L
        private const val SPEECH_LEAD_IN_MS = 250L
        private const val UPCOMING_REVEAL_LEAD_MS = 250L
        private const val ACTIVE_CARD_LEAD_IN_MS = 350L
        private const val QUOTA_AUTO_REFRESH_MS = 60_000L
        private const val QUOTA_RETRY_COOLDOWN_MS = 15_000L
        private const val AD_LOOKUP_RETRY_MS = 3_500L
        private const val FEED_POLL_INTERVAL_MS = 2_500L
        private const val PRESENCE_PING_INTERVAL_MS = 25_000L
    }
}
