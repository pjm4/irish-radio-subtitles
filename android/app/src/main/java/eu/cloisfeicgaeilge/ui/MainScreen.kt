package eu.cloisfeicgaeilge.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate as drawScopeRotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import eu.cloisfeicgaeilge.BuildConfig
import eu.cloisfeicgaeilge.R
import eu.cloisfeicgaeilge.data.AbairQuota
import eu.cloisfeicgaeilge.data.InspectedWord
import eu.cloisfeicgaeilge.data.buildSpeakerTurnSlices
import eu.cloisfeicgaeilge.data.computeWordTimings
import eu.cloisfeicgaeilge.player.AudioLevelSource
import eu.cloisfeicgaeilge.player.AudioLevels
import eu.cloisfeicgaeilge.player.PlayerSnapshot
import eu.cloisfeicgaeilge.player.RnagHlsPlayer
import eu.cloisfeicgaeilge.ui.theme.AppThemeMode
import eu.cloisfeicgaeilge.ui.theme.CloisFonts
import eu.cloisfeicgaeilge.ui.theme.CloisTheme
import java.text.NumberFormat
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal val LocalAudioLevelSource = staticCompositionLocalOf<AudioLevelSource?> { null }

@Composable
fun MainScreen(
    viewModel: RadioViewModel,
) {
    val state by viewModel.uiState.collectAsState()
    var showSettings by rememberSaveable { mutableStateOf(false) }

    CompositionLocalProvider(LocalAudioLevelSource provides viewModel.audioLevelSource) {
        MainScreenContent(
            state = state,
            showSettings = showSettings,
            onOpenSettings = {
                viewModel.refreshAbairQuota()
                showSettings = true
            },
            onDismissSettings = { showSettings = false },
            onTogglePlay = {
                viewModel.toggleLivePlayback()
            },
            onStop = { viewModel.stopLivePlayback() },
            onBack10 = { viewModel.seekRelativeSec(-10) },
            onScrubBehindSec = { sec -> viewModel.scrubBehindLiveSec(sec) },
            onJumpLive = { viewModel.jumpToLive() },
            onCycleSpeed = {
                val speeds = listOf(1.0f, 1.15f, 0.85f)
                val curIdx = speeds.indexOfFirst { abs(it - state.player.playbackSpeed) < 0.03f }
                val next = speeds[(curIdx + 1).coerceAtLeast(0) % speeds.size]
                viewModel.setPlaybackSpeed(next)
            },
            onSelectEnglishMode = { mode -> viewModel.setEnglishMode(mode) },
            onSelectAppLanguage = { lang -> viewModel.setAppLanguage(lang) },
            onSelectThemeMode = { mode -> viewModel.setThemeMode(mode) },
            onCardTap = { card -> viewModel.onCardTap(card) },
            onCardDoubleTap = { card -> viewModel.onCardDoubleTap(card) },
            onWordClick = { card, word ->
                viewModel.inspectWord(
                    rawWord = word,
                    contextSentence = card.primarySegment.ga,
                    contextEnglish = card.primarySegment.en,
                    cardKey = card.key,
                )
            },
            onPhraseNoteClick = { card, note ->
                viewModel.inspectPhraseNote(
                    note = note,
                    cardKey = card.key,
                    contextSentence = card.primarySegment.ga,
                    contextEnglish = card.primarySegment.en,
                )
            },
            onDismissInspector = { viewModel.dismissInspector() },
            onRetryFeed = { viewModel.retryFeed() },
            onToggleWordHighlighting = { enabled -> viewModel.setWordHighlightingEnabled(enabled) },
            onToggleAnimateWaveforms = { enabled -> viewModel.setAnimateWaveforms(enabled) },
            onToggleCoachHints = { enabled -> viewModel.setCoachHintsEnabled(enabled) },
            onDismissLandscapeHint = { viewModel.dismissLandscapeHint() },
            onRefreshQuota = { viewModel.refreshAbairQuota(silent = false) },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MainScreenContent(
    state: RadioUiState,
    showSettings: Boolean,
    onOpenSettings: () -> Unit,
    onDismissSettings: () -> Unit,
    onTogglePlay: () -> Unit,
    onStop: () -> Unit,
    onBack10: () -> Unit,
    onScrubBehindSec: (Int) -> Unit,
    onJumpLive: () -> Unit,
    onCycleSpeed: () -> Unit,
    onSelectEnglishMode: (EnglishDisplayMode) -> Unit,
    onSelectAppLanguage: (AppLanguage) -> Unit,
    onSelectThemeMode: (AppThemeMode) -> Unit,
    onCardTap: (DisplayCard) -> Unit,
    onCardDoubleTap: (DisplayCard) -> Unit,
    onWordClick: (DisplayCard, String) -> Unit,
    onPhraseNoteClick: (DisplayCard, String) -> Unit,
    onDismissInspector: () -> Unit,
    onRetryFeed: () -> Unit,
    onToggleWordHighlighting: (Boolean) -> Unit,
    onToggleAnimateWaveforms: (Boolean) -> Unit,
    onToggleCoachHints: (Boolean) -> Unit,
    onDismissLandscapeHint: () -> Unit = {},
    onRefreshQuota: () -> Unit,
    initialLandscapeTranslationOpen: Boolean? = null,
) {
    val colors = CloisTheme.colors
    val listState = rememberLazyListState()
    val scrolledMusicKeys = remember { mutableSetOf<String>() }
    var lastAutoScrolledCardWasMusic by remember { mutableStateOf(false) }
    var jumpToLiveScrollTick by remember { mutableIntStateOf(0) }
    var followLatestAfterJump by remember { mutableStateOf(false) }
    var streamContainerHeightPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    val isLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE ||
        configuration.screenWidthDp > configuration.screenHeightDp

    val isIdleEmpty = !state.isSessionActive &&
        state.cards.isEmpty() &&
        state.adCards.isEmpty() &&
        !state.player.isPlaying &&
        !state.player.isBuffering &&
        !state.player.hasBufferedAudio
    val isLandscapeSubtitleMode = isLandscape && !isIdleEmpty

    var landscapeTranslationOpen by rememberSaveable {
        mutableStateOf(initialLandscapeTranslationOpen ?: (state.englishMode == EnglishDisplayMode.SHOW))
    }
    var lastSyncedEnglishMode by rememberSaveable { mutableStateOf(state.englishMode) }
    LaunchedEffect(state.englishMode) {
        if (state.englishMode != lastSyncedEnglishMode) {
            lastSyncedEnglishMode = state.englishMode
            landscapeTranslationOpen = state.englishMode == EnglishDisplayMode.SHOW
        }
    }

    LandscapeImmersiveSystemBars(enabled = isLandscapeSubtitleMode)

    val showingPreRollAdSubtitles = !state.hasEnteredBroadcast &&
        state.player.isAdPlaying &&
        state.adCards.isNotEmpty()
    val displayedCards = if (showingPreRollAdSubtitles) state.adCards else state.cards
    val displayedActiveCardKey = if (showingPreRollAdSubtitles) state.activeAdCardKey else state.activeCardKey
    val displayedSyncedUtcMs = if (showingPreRollAdSubtitles) state.adPlaybackMs else state.syncedUtcMs
    val showEmptyCenter = if (showingPreRollAdSubtitles) {
        false
    } else {
        state.cards.isEmpty() || !state.hasEnteredBroadcast
    }
    val showGoLive = state.hasEnteredBroadcast &&
        state.player.hasBufferedAudio &&
        (!state.player.isLiveStreamActive || state.player.isBehindLive)
    val gestureHintsEnabled = !state.coachHintsDismissed
    val transportReserveDp = if (isLandscapeSubtitleMode) 68.dp else 124.dp
    val streamTopPaddingDp = 10.dp
    var dockHeightPx by remember(isLandscapeSubtitleMode) { mutableIntStateOf(0) }
    val measuredDockReservePx = if (dockHeightPx > 0) {
        dockHeightPx + with(density) { 8.dp.roundToPx() }
    } else {
        0
    }
    val effectiveTransportReservePx = maxOf(
        with(density) { transportReserveDp.roundToPx() },
        measuredDockReservePx,
    )
    val visibleStreamHeightPx = (streamContainerHeightPx - effectiveTransportReservePx)
        .coerceAtLeast(0)
    val streamTopPaddingPx = with(density) { streamTopPaddingDp.roundToPx() }
    val activeCenterBias = if (isLandscapeSubtitleMode) 0.50f else 0.44f

    val activeWordBounds = remember { ActiveCardWordBounds() }
    var activeCardScrollCount by remember { mutableIntStateOf(0) }
    var userManuallyScrolledActiveCard by remember { mutableStateOf(false) }

    LaunchedEffect(listState.interactionSource) {
        listState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Start) {
                userManuallyScrolledActiveCard = true
            }
        }
    }

    // Re-center active card after orientation or viewport height change (e.g., rotating to landscape)
    var lastCenteredHeightPx by remember { mutableIntStateOf(0) }
    var lastCenteredLandscape by remember { mutableStateOf(isLandscapeSubtitleMode) }
    LaunchedEffect(isLandscapeSubtitleMode, visibleStreamHeightPx) {
        if (showEmptyCenter || visibleStreamHeightPx <= 0) return@LaunchedEffect
        val orientationChanged = isLandscapeSubtitleMode != lastCenteredLandscape
        val heightChanged = abs(visibleStreamHeightPx - lastCenteredHeightPx) > 40
        if (!orientationChanged && !heightChanged) return@LaunchedEffect
        lastCenteredLandscape = isLandscapeSubtitleMode
        lastCenteredHeightPx = visibleStreamHeightPx
        val key = displayedActiveCardKey ?: return@LaunchedEffect
        val idx = displayedCards.indexOfFirst { it.key == key }
        if (idx < 0) return@LaunchedEffect
        if (orientationChanged) {
            userManuallyScrolledActiveCard = false
        }
        activeCardScrollCount++
        try {
            listState.animateScrollToCenteredItem(
                idx = idx,
                visibleStreamHeightPx = visibleStreamHeightPx,
                topContentPaddingPx = streamTopPaddingPx,
                centerBias = activeCenterBias,
            )
        } finally {
            activeCardScrollCount = (activeCardScrollCount - 1).coerceAtLeast(0)
        }
    }

    LaunchedEffect(landscapeTranslationOpen) {
        if (!isLandscapeSubtitleMode || showEmptyCenter) return@LaunchedEffect
        val key = displayedActiveCardKey ?: return@LaunchedEffect
        val idx = displayedCards.indexOfFirst { it.key == key }
        if (idx < 0) return@LaunchedEffect
        val isActiveVisible = listState.layoutInfo.visibleItemsInfo.any { it.index == idx }
        if (!isActiveVisible) return@LaunchedEffect
        userManuallyScrolledActiveCard = false
        delay(270)
        activeCardScrollCount++
        try {
            listState.animateScrollToCenteredItem(
                idx = idx,
                visibleStreamHeightPx = visibleStreamHeightPx,
                topContentPaddingPx = streamTopPaddingPx,
                centerBias = activeCenterBias,
            )
        } finally {
            activeCardScrollCount = (activeCardScrollCount - 1).coerceAtLeast(0)
        }
    }

    // Auto-scroll to active card centered in the rolling viewport; scroll to a music section
    // whenever playback enters it from speech (including replays), while staying put during
    // ongoing music so users can browse earlier cards undisturbed.
    LaunchedEffect(displayedActiveCardKey, showEmptyCenter) {
        if (showEmptyCenter) {
            scrolledMusicKeys.clear()
            lastAutoScrolledCardWasMusic = false
            userManuallyScrolledActiveCard = false
            return@LaunchedEffect
        }
        val key = displayedActiveCardKey ?: return@LaunchedEffect
        val idx = displayedCards.indexOfFirst { it.key == key }
        if (idx < 0) return@LaunchedEffect
        val card = displayedCards[idx]
        if (!card.isMusicGroup) {
            scrolledMusicKeys.clear()
            lastAutoScrolledCardWasMusic = false
            userManuallyScrolledActiveCard = false
        } else if (!followLatestAfterJump) {
            if (scrolledMusicKeys.contains(key) || lastAutoScrolledCardWasMusic) {
                scrolledMusicKeys.add(key)
                lastAutoScrolledCardWasMusic = true
                return@LaunchedEffect
            }
            scrolledMusicKeys.add(key)
            lastAutoScrolledCardWasMusic = true
            userManuallyScrolledActiveCard = false
        } else {
            scrolledMusicKeys.add(key)
            lastAutoScrolledCardWasMusic = true
            userManuallyScrolledActiveCard = false
        }
        followLatestAfterJump = false
        activeCardScrollCount++
        try {
            listState.animateScrollToCenteredItem(
                idx = idx,
                visibleStreamHeightPx = visibleStreamHeightPx,
                topContentPaddingPx = streamTopPaddingPx,
                centerBias = activeCenterBias,
            )
        } finally {
            activeCardScrollCount = (activeCardScrollCount - 1).coerceAtLeast(0)
        }
    }

    // Keep the sentence containing the currently highlighted word in view inside tall cards
    // (especially multi-speaker dialogue turns in landscape) without fighting manual user scrolling.
    val activeCard = remember(displayedCards, displayedActiveCardKey) {
        displayedActiveCardKey?.let { key -> displayedCards.firstOrNull { it.key == key } }
    }
    val activeCardTimings = remember(activeCard?.primarySegment) {
        val card = activeCard
        if (card != null && !card.isMusicGroup && !card.isMissedGap) {
            computeWordTimings(card.primarySegment)
        } else {
            emptyList()
        }
    }
    val activeCardTurnSlices = remember(activeCard?.primarySegment, activeCardTimings.size) {
        val card = activeCard
        if (card != null && activeCardTimings.isNotEmpty()) {
            buildSpeakerTurnSlices(activeCardTimings.size, card.primarySegment.speakerTurns)
        } else {
            emptyList()
        }
    }
    val activeWordIndex = if (
        !showEmptyCenter &&
        state.wordHighlightingEnabled &&
        activeCard != null &&
        activeCardTimings.isNotEmpty()
    ) {
        findActiveWordIndex(activeCardTimings, activeCard.startUtcMs, displayedSyncedUtcMs)
    } else {
        -1
    }
    val activeSentenceRange = remember(activeCardTimings, activeCardTurnSlices, activeWordIndex) {
        findSentenceWordRange(activeCardTimings, activeCardTurnSlices, activeWordIndex)
    }
    val latestDisplayedCards by rememberUpdatedState(displayedCards)
    val latestActiveWordIndex by rememberUpdatedState(activeWordIndex)
    val latestSentenceRange by rememberUpdatedState(activeSentenceRange)
    val latestVisibleStreamHeightPx by rememberUpdatedState(visibleStreamHeightPx)
    val latestStreamTopPaddingPx by rememberUpdatedState(streamTopPaddingPx)
    val latestInspectedWord by rememberUpdatedState(state.inspectedWord)
    val wordFollowTopMarginPx = with(density) { 8.dp.roundToPx() }
    val wordFollowBottomMarginPx = with(density) { 10.dp.roundToPx() }
    val wordFollowDeadzonePx = with(density) { 4.dp.roundToPx() }

    LaunchedEffect(displayedActiveCardKey, showEmptyCenter, state.wordHighlightingEnabled) {
        val cardKey = displayedActiveCardKey
        if (showEmptyCenter || !state.wordHighlightingEnabled || cardKey == null) return@LaunchedEffect
        var blockedScrollKey: Any? = null
        snapshotFlow {
            ActiveWordScrollProbe(
                wordIndex = latestActiveWordIndex,
                sentenceRange = latestSentenceRange,
                layoutVersion = activeWordBounds.layoutVersion,
                visibleHeightPx = latestVisibleStreamHeightPx,
                topPaddingPx = latestStreamTopPaddingPx,
                canFollow = activeCardScrollCount == 0 &&
                    !userManuallyScrolledActiveCard &&
                    !listState.isScrollInProgress &&
                    latestInspectedWord == null,
            )
        }.collect { probe ->
            if (!probe.canFollow || probe.wordIndex < 0 || probe.sentenceRange.isEmpty() || probe.visibleHeightPx <= 0) {
                return@collect
            }
            val idx = latestDisplayedCards.indexOfFirst { it.key == cardKey }
            if (idx < 0) return@collect
            val visibleItem = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == idx }
                ?: return@collect
            val wordBoundsPx = activeWordBounds.wordBounds(cardKey, probe.wordIndex) ?: return@collect
            val sentenceBoundsPx = activeWordBounds.rangeBounds(cardKey, probe.sentenceRange) ?: wordBoundsPx
            val cardTopY = probe.topPaddingPx + visibleItem.offset
            val cardBottomY = cardTopY + visibleItem.size
            val viewportTopY = probe.topPaddingPx + wordFollowTopMarginPx
            val viewportBottomY = probe.visibleHeightPx - wordFollowBottomMarginPx
            val deltaPx = computeKeepInViewScrollDeltaPx(
                cardTopY = cardTopY,
                cardBottomY = cardBottomY,
                sentenceTopY = cardTopY + sentenceBoundsPx.first,
                sentenceBottomY = cardTopY + sentenceBoundsPx.second,
                wordTopY = cardTopY + wordBoundsPx.first,
                wordBottomY = cardTopY + wordBoundsPx.second,
                viewportTopY = viewportTopY,
                viewportBottomY = viewportBottomY,
                deadzonePx = wordFollowDeadzonePx,
            )
            if (deltaPx == 0) {
                blockedScrollKey = null
                return@collect
            }
            if ((deltaPx > 0 && !listState.canScrollForward) || (deltaPx < 0 && !listState.canScrollBackward)) {
                return@collect
            }
            val attemptKey = listOf(probe.sentenceRange, wordBoundsPx, probe.layoutVersion, probe.visibleHeightPx)
            if (attemptKey == blockedScrollKey) return@collect
            val consumed = listState.animateScrollBy(
                value = deltaPx.toFloat(),
                animationSpec = tween(
                    durationMillis = 260,
                    easing = CubicBezierEasing(0.2f, 0f, 0f, 1f),
                ),
            )
            blockedScrollKey = if (abs(consumed) < 1f) attemptKey else null
        }
    }

    // Explicit Go Live tap: immediately scroll to active card or very end of transcript
    LaunchedEffect(jumpToLiveScrollTick) {
        if (jumpToLiveScrollTick == 0 || showEmptyCenter) return@LaunchedEffect
        scrolledMusicKeys.clear()
        lastAutoScrolledCardWasMusic = false
        userManuallyScrolledActiveCard = false
        followLatestAfterJump = true
        if (state.cards.isNotEmpty()) {
            val activeIdx = state.activeCardKey?.let { k -> state.cards.indexOfFirst { it.key == k } } ?: -1
            val targetIdx = if (activeIdx >= 0) activeIdx else state.cards.lastIndex
            activeCardScrollCount++
            try {
                listState.animateScrollToCenteredItem(
                    idx = targetIdx,
                    visibleStreamHeightPx = visibleStreamHeightPx,
                    topContentPaddingPx = streamTopPaddingPx,
                    centerBias = activeCenterBias,
                )
            } finally {
                activeCardScrollCount = (activeCardScrollCount - 1).coerceAtLeast(0)
            }
        }
    }

    // Follow newly appended trailing cards (e.g. gap or first post-pause live card) after Go Live
    LaunchedEffect(state.cards.lastOrNull()?.key, showEmptyCenter) {
        if (!showEmptyCenter && followLatestAfterJump && state.cards.isNotEmpty()) {
            val activeIdx = state.activeCardKey?.let { k -> state.cards.indexOfFirst { it.key == k } } ?: -1
            val targetIdx = if (activeIdx >= 0) activeIdx else state.cards.lastIndex
            activeCardScrollCount++
            try {
                listState.animateScrollToCenteredItem(
                    idx = targetIdx,
                    visibleStreamHeightPx = visibleStreamHeightPx,
                    topContentPaddingPx = streamTopPaddingPx,
                    centerBias = activeCenterBias,
                )
            } finally {
                activeCardScrollCount = (activeCardScrollCount - 1).coerceAtLeast(0)
            }
        }
    }

    val isQuotaExhausted = state.abairQuota?.isExhausted == true
    LaunchedEffect(isQuotaExhausted, showEmptyCenter) {
        if (isQuotaExhausted && !showEmptyCenter) {
            activeCardScrollCount++
            try {
                listState.animateScrollToCenteredItem(
                    idx = state.cards.size,
                    visibleStreamHeightPx = visibleStreamHeightPx,
                    topContentPaddingPx = streamTopPaddingPx,
                    centerBias = activeCenterBias,
                )
            } finally {
                activeCardScrollCount = (activeCardScrollCount - 1).coerceAtLeast(0)
            }
        }
    }

    val hasError = state.feedError != null || state.player.errorMessage != null
    val liveStatusBannerKind = resolveLiveStatusBannerKind(
        showEmptyCenter = showEmptyCenter,
        hasError = hasError,
        isQuotaExhausted = isQuotaExhausted,
        isWakingServer = state.isWakingServer,
        didWakeColdServer = state.didWakeColdServer,
        isAwaitingLiveSubtitles = state.isAwaitingLiveSubtitles,
        isLiveStreamActive = state.player.isLiveStreamActive,
        hasEnteredBroadcast = state.hasEnteredBroadcast,
        isAdPlaying = state.player.isAdPlaying,
        activeCardKey = state.activeCardKey,
        feedStatus = state.feedStatus,
    )
    var lastLiveStatusBannerKind by remember { mutableStateOf<LiveStatusBannerKind?>(null) }
    if (liveStatusBannerKind != null) {
        lastLiveStatusBannerKind = liveStatusBannerKind
    }
    val isInPreview = LocalInspectionMode.current
    val hasDisplayedSubtitles = !showEmptyCenter &&
        !showingPreRollAdSubtitles &&
        state.cards.any { !it.isMusicGroup && !it.isMissedGap }
    var rotateHintReady by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(hasDisplayedSubtitles, isIdleEmpty) {
        if (isIdleEmpty || !hasDisplayedSubtitles) {
            rotateHintReady = false
        } else {
            delay(650L)
            rotateHintReady = true
        }
    }

    LaunchedEffect(isLandscapeSubtitleMode, hasDisplayedSubtitles, state.landscapeHintDismissed) {
        if (
            shouldAutoDismissLandscapeHint(
                isLandscapeSubtitleMode = isLandscapeSubtitleMode,
                hasDisplayedSubtitles = hasDisplayedSubtitles,
                alreadyDismissed = state.landscapeHintDismissed,
            )
        ) {
            onDismissLandscapeHint()
        }
    }

    val showLandscapeRotateHint = shouldShowLandscapeRotateHint(
        isLandscape = isLandscape,
        isIdleEmpty = isIdleEmpty,
        hasDisplayedSubtitles = hasDisplayedSubtitles,
        isReady = rotateHintReady || isInPreview,
        gestureHintsEnabled = gestureHintsEnabled,
        landscapeHintDismissed = state.landscapeHintDismissed,
        hasError = hasError,
        isWakingServer = liveStatusBannerKind != null,
        isQuotaExhausted = isQuotaExhausted,
    )

    Scaffold(
        containerColor = colors.surface,
        contentWindowInsets = if (isLandscapeSubtitleMode) {
            WindowInsets(0, 0, 0, 0)
        } else {
            ScaffoldDefaults.contentWindowInsets
        },
        topBar = {
            if (!isLandscapeSubtitleMode) {
                BrandHeader(
                    badgeState = resolveSettingsBadgeState(state.abairQuota),
                    compact = isLandscape,
                    onOpenSettings = onOpenSettings,
                )
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .displayCutoutPadding(),
        ) {
            if (isIdleEmpty) {
                IdleHeroStage(
                    attribution = state.attribution,
                    errorMessage = state.player.errorMessage ?: state.feedError,
                    isLandscape = isLandscape,
                    onListenLive = onTogglePlay,
                    modifier = Modifier.fillMaxSize(),
                )
            } else if (isLandscapeSubtitleMode) {
                val swipeThresholdPx = with(density) { 36.dp.toPx() }
                var accumulatedDragPx by remember { mutableFloatStateOf(0f) }
                val horizontalDragState = rememberDraggableState { delta ->
                    accumulatedDragPx += delta
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (!showEmptyCenter) {
                                Modifier.draggable(
                                    state = horizontalDragState,
                                    orientation = Orientation.Horizontal,
                                    onDragStarted = { accumulatedDragPx = 0f },
                                    onDragStopped = { velocity ->
                                        val shouldOpen = !landscapeTranslationOpen &&
                                            (accumulatedDragPx < -swipeThresholdPx || velocity < -600f)
                                        val shouldClose = landscapeTranslationOpen &&
                                            (accumulatedDragPx > swipeThresholdPx || velocity > 600f)
                                        if (shouldOpen) {
                                            landscapeTranslationOpen = true
                                        } else if (shouldClose) {
                                            landscapeTranslationOpen = false
                                        }
                                        accumulatedDragPx = 0f
                                    },
                                )
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    if (showEmptyCenter) {
                        ListeningStateCard(
                            state = state,
                            isLandscape = true,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(
                                    start = 24.dp,
                                    end = 24.dp,
                                    top = 12.dp,
                                    bottom = transportReserveDp,
                                ),
                        )
                    } else {
                        SubtitleEditorialStream(
                            cards = displayedCards,
                            activeCardKey = displayedActiveCardKey,
                            syncedUtcMs = displayedSyncedUtcMs,
                            englishMode = state.englishMode,
                            wordHighlightingEnabled = state.wordHighlightingEnabled,
                            animateWaveforms = state.animateWaveforms,
                            gestureHintsEnabled = false,
                            player = state.player,
                            isQuotaExhausted = isQuotaExhausted && !showingPreRollAdSubtitles,
                            inspectedWord = state.inspectedWord,
                            inspectedCardKey = state.inspectedCardKey,
                            listState = listState,
                            topContentPaddingDp = streamTopPaddingDp,
                            streamContainerHeightPx = streamContainerHeightPx,
                            minBottomPaddingPx = effectiveTransportReservePx,
                            onContainerHeightChanged = { streamContainerHeightPx = it },
                            onCardTap = { card ->
                                followLatestAfterJump = false
                                userManuallyScrolledActiveCard = false
                                onCardTap(card)
                            },
                            onCardDoubleTap = { card ->
                                followLatestAfterJump = false
                                userManuallyScrolledActiveCard = false
                                onCardDoubleTap(card)
                            },
                            onWordClick = onWordClick,
                            onPhraseNoteClick = onPhraseNoteClick,
                            activeWordBounds = activeWordBounds,
                            isLandscape = true,
                            landscapeTranslationOpen = landscapeTranslationOpen,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 16.dp),
                        )
                    }

                    if (hasError) {
                        val res = appResources()
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp),
                        ) {
                            FeedErrorBanner(
                                title = when {
                                    state.player.errorMessage != null -> appString(R.string.error_audio_interrupted)
                                    !state.feedError.isNullOrBlank() -> localizeErrorMessage(state.feedError, res)
                                    else -> appString(R.string.error_feed_unavailable)
                                },
                                subtitle = when {
                                    state.player.errorMessage != null -> localizeErrorMessage(state.player.errorMessage, res)
                                    else -> appString(R.string.error_feed_retry_hint)
                                },
                                onRetry = onRetryFeed,
                            )
                        }
                    }

                    AnimatedVisibility(
                        visible = liveStatusBannerKind != null,
                        enter = expandVertically(
                            animationSpec = tween(
                                durationMillis = 260,
                                easing = CubicBezierEasing(0.2f, 0f, 0f, 1f),
                            ),
                            expandFrom = Alignment.Top,
                        ) + fadeIn(animationSpec = tween(durationMillis = 200)),
                        exit = shrinkVertically(
                            animationSpec = tween(
                                durationMillis = 180,
                                easing = CubicBezierEasing(0.3f, 0f, 1f, 1f),
                            ),
                            shrinkTowards = Alignment.Top,
                        ) + fadeOut(animationSpec = tween(durationMillis = 130)),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        val activeKind = liveStatusBannerKind ?: lastLiveStatusBannerKind
                        if (activeKind != null) {
                            LiveStatusStrip(
                                kind = activeKind,
                                feedStatus = state.feedStatus,
                                compact = true,
                            )
                        }
                    }

                    FloatingTransportDock(
                        state = state,
                        showGoLive = showGoLive,
                        onTogglePlay = {
                            followLatestAfterJump = false
                            onTogglePlay()
                        },
                        onStop = {
                            followLatestAfterJump = false
                            onStop()
                        },
                        onBack10 = {
                            followLatestAfterJump = false
                            userManuallyScrolledActiveCard = false
                            onBack10()
                        },
                        onScrubBehindSec = { sec ->
                            followLatestAfterJump = sec <= 1
                            userManuallyScrolledActiveCard = false
                            onScrubBehindSec(sec)
                            if (sec <= 1) jumpToLiveScrollTick++
                        },
                        onJumpLive = {
                            userManuallyScrolledActiveCard = false
                            onJumpLive()
                            jumpToLiveScrollTick++
                        },
                        onCycleSpeed = onCycleSpeed,
                        isLandscape = true,
                        landscapeTranslationOpen = landscapeTranslationOpen,
                        onToggleLandscapeTranslation = {
                            landscapeTranslationOpen = !landscapeTranslationOpen
                        },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .onSizeChanged { dockHeightPx = it.height }
                            .padding(start = 16.dp, end = 16.dp, bottom = 6.dp),
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp),
                ) {
                    Spacer(Modifier.height(2.dp))
                    StationHeroStrip(station = state.station)

                    if (hasError) {
                        val res = appResources()
                        Spacer(Modifier.height(10.dp))
                        FeedErrorBanner(
                            title = when {
                                state.player.errorMessage != null -> appString(R.string.error_audio_interrupted)
                                !state.feedError.isNullOrBlank() -> localizeErrorMessage(state.feedError, res)
                                else -> appString(R.string.error_feed_unavailable)
                            },
                            subtitle = when {
                                state.player.errorMessage != null -> localizeErrorMessage(state.player.errorMessage, res)
                                else -> appString(R.string.error_feed_retry_hint)
                            },
                            onRetry = onRetryFeed,
                        )
                    }

                    AnimatedVisibility(
                        visible = liveStatusBannerKind != null,
                        enter = expandVertically(
                            animationSpec = tween(
                                durationMillis = 260,
                                easing = CubicBezierEasing(0.2f, 0f, 0f, 1f),
                            ),
                            expandFrom = Alignment.Top,
                        ) + fadeIn(animationSpec = tween(durationMillis = 200)),
                        exit = shrinkVertically(
                            animationSpec = tween(
                                durationMillis = 180,
                                easing = CubicBezierEasing(0.3f, 0f, 1f, 1f),
                            ),
                            shrinkTowards = Alignment.Top,
                        ) + fadeOut(animationSpec = tween(durationMillis = 130)),
                    ) {
                        val activeKind = liveStatusBannerKind ?: lastLiveStatusBannerKind
                        if (activeKind != null) {
                            Column {
                                Spacer(Modifier.height(10.dp))
                                LiveStatusStrip(
                                    kind = activeKind,
                                    feedStatus = state.feedStatus,
                                    compact = false,
                                )
                            }
                        }
                    }

                    AnimatedVisibility(
                        visible = showLandscapeRotateHint,
                        enter = expandVertically(
                            animationSpec = tween(
                                durationMillis = 260,
                                easing = CubicBezierEasing(0.2f, 0f, 0f, 1f),
                            ),
                            expandFrom = Alignment.Top,
                        ) + fadeIn(animationSpec = tween(durationMillis = 220, delayMillis = 40)),
                        exit = shrinkVertically(
                            animationSpec = tween(
                                durationMillis = 180,
                                easing = CubicBezierEasing(0.3f, 0f, 1f, 1f),
                            ),
                            shrinkTowards = Alignment.Top,
                        ) + fadeOut(animationSpec = tween(durationMillis = 130)),
                    ) {
                        Column {
                            Spacer(Modifier.height(8.dp))
                            LandscapeRotateHintStrip(
                                onDismiss = onDismissLandscapeHint,
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))

                    if (showEmptyCenter) {
                        ListeningStateCard(
                            state = state,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(bottom = transportReserveDp),
                        )
                    } else {
                        SubtitleEditorialStream(
                            cards = displayedCards,
                            activeCardKey = displayedActiveCardKey,
                            syncedUtcMs = displayedSyncedUtcMs,
                            englishMode = state.englishMode,
                            wordHighlightingEnabled = state.wordHighlightingEnabled,
                            animateWaveforms = state.animateWaveforms,
                            gestureHintsEnabled = gestureHintsEnabled,
                            player = state.player,
                            isQuotaExhausted = isQuotaExhausted && !showingPreRollAdSubtitles,
                            inspectedWord = state.inspectedWord,
                            inspectedCardKey = state.inspectedCardKey,
                            listState = listState,
                            topContentPaddingDp = streamTopPaddingDp,
                            streamContainerHeightPx = streamContainerHeightPx,
                            minBottomPaddingPx = effectiveTransportReservePx,
                            onContainerHeightChanged = { streamContainerHeightPx = it },
                            onCardTap = { card ->
                                followLatestAfterJump = false
                                userManuallyScrolledActiveCard = false
                                onCardTap(card)
                            },
                            onCardDoubleTap = { card ->
                                followLatestAfterJump = false
                                userManuallyScrolledActiveCard = false
                                onCardDoubleTap(card)
                            },
                            onWordClick = onWordClick,
                            onPhraseNoteClick = onPhraseNoteClick,
                            activeWordBounds = activeWordBounds,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                        )
                    }
                }

                FloatingTransportDock(
                    state = state,
                    showGoLive = showGoLive,
                    onTogglePlay = {
                        followLatestAfterJump = false
                        onTogglePlay()
                    },
                    onStop = {
                        followLatestAfterJump = false
                        onStop()
                    },
                    onBack10 = {
                        followLatestAfterJump = false
                        userManuallyScrolledActiveCard = false
                        onBack10()
                    },
                    onScrubBehindSec = { sec ->
                        followLatestAfterJump = sec <= 1
                        userManuallyScrolledActiveCard = false
                        onScrubBehindSec(sec)
                        if (sec <= 1) jumpToLiveScrollTick++
                    },
                    onJumpLive = {
                        userManuallyScrolledActiveCard = false
                        onJumpLive()
                        jumpToLiveScrollTick++
                    },
                    onCycleSpeed = onCycleSpeed,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .onSizeChanged { dockHeightPx = it.height }
                        .padding(start = 16.dp, end = 16.dp, bottom = 4.dp),
                )
            }
        }
    }

    // Slide-up Word Inspector bottom sheet (always visible above transport dock)
    state.inspectedWord?.let { inspected ->
        WordInspectorBottomSheet(
            word = inspected,
            onDismiss = onDismissInspector,
        )
    }

    if (showSettings) {
        SettingsSheet(
            abairQuota = state.abairQuota,
            abairQuotaLoading = state.abairQuotaLoading,
            abairQuotaError = state.abairQuotaError,
            englishMode = state.englishMode,
            onSelectEnglishMode = onSelectEnglishMode,
            appLanguage = state.appLanguage,
            onSelectAppLanguage = onSelectAppLanguage,
            themeMode = state.themeMode,
            onSelectThemeMode = onSelectThemeMode,
            appBuild = state.appBuild,
            serverBuild = state.serverBuild,
            publisherBuild = state.publisherBuild,
            hasContactedServer = state.hasContactedServer,
            wordHighlightingEnabled = state.wordHighlightingEnabled,
            onToggleWordHighlighting = onToggleWordHighlighting,
            animateWaveforms = state.animateWaveforms,
            onToggleAnimateWaveforms = onToggleAnimateWaveforms,
            coachHintsEnabled = !state.coachHintsDismissed,
            onToggleCoachHints = onToggleCoachHints,
            onRefreshQuota = onRefreshQuota,
            onDismiss = onDismissSettings,
        )
    }
}

@Composable
private fun AcousticEmblem(
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val colors = CloisTheme.colors
    val emblemDesc = appString(R.string.cd_brand_emblem)
    if (colors.isDark) {
        Image(
            painter = painterResource(id = R.drawable.art_emblem_dark),
            contentDescription = emblemDesc,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .border(1.dp, colors.outlineVariant.copy(alpha = 0.5f), CircleShape),
        )
    } else {
        Image(
            painter = painterResource(id = R.drawable.art_emblem_light),
            contentDescription = emblemDesc,
            contentScale = ContentScale.Fit,
            modifier = modifier.size(size),
        )
    }
}

@DrawableRes
@Composable
private fun knotworkBannerRes(): Int =
    if (CloisTheme.colors.isDark) R.drawable.art_knotwork_banner_dark else R.drawable.art_knotwork_banner_light

@DrawableRes
@Composable
internal fun musicHarpRes(): Int =
    if (CloisTheme.colors.isDark) R.drawable.art_music_harp_dark else R.drawable.art_music_harp_light

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LongHoldTooltip(
    text: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colors = CloisTheme.colors
    Box(modifier = modifier) {
        TooltipBox(
            positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
            tooltip = {
                PlainTooltip(
                    containerColor = colors.inverseSurface,
                    contentColor = colors.inverseOnSurface,
                    shape = RoundedCornerShape(10.dp),
                    shadowElevation = 6.dp,
                ) {
                    Text(
                        text = text,
                        fontFamily = CloisFonts.RedHatDisplay,
                        fontSize = 12.sp,
                        color = colors.inverseOnSurface,
                    )
                }
            },
            state = rememberTooltipState(),
            content = content,
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

@Composable
private fun LandscapeImmersiveSystemBars(enabled: Boolean) {
    val view = LocalView.current
    if (view.isInEditMode) return
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(enabled, view, lifecycleOwner) {
        val window = view.context.findActivity()?.window
        val controller = window?.let { WindowCompat.getInsetsController(it, view) }
        fun apply() {
            controller ?: return
            if (enabled) {
                controller.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        apply()
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && enabled) {
                apply()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            if (enabled) {
                controller?.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }
}

internal enum class SettingsBadgeState { NONE, LOW_QUOTA, QUOTA_EXHAUSTED }

internal fun resolveSettingsBadgeState(abairQuota: AbairQuota?): SettingsBadgeState = when {
    abairQuota?.isExhausted == true -> SettingsBadgeState.QUOTA_EXHAUSTED
    abairQuota?.isLow == true -> SettingsBadgeState.LOW_QUOTA
    else -> SettingsBadgeState.NONE
}

@Composable
private fun BrandHeader(
    badgeState: SettingsBadgeState,
    compact: Boolean = false,
    onOpenSettings: () -> Unit,
) {
    val colors = CloisTheme.colors
    Surface(
        color = colors.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .displayCutoutPadding()
                .padding(horizontal = 16.dp, vertical = if (compact) 4.dp else 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AcousticEmblem(size = if (compact) 34.dp else 40.dp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = appString(R.string.app_brand_title_nbsp),
                    fontFamily = CloisFonts.Newsreader,
                    fontSize = if (compact) 18.sp else 19.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = if (compact) 21.sp else 23.sp,
                    letterSpacing = (-0.2).sp,
                    color = colors.onSurface,
                )
                Text(
                    text = appString(R.string.app_brand_subtitle),
                    fontFamily = CloisFonts.RedHatDisplay,
                    fontSize = if (compact) 11.5.sp else 12.sp,
                    fontWeight = FontWeight.Medium,
                    lineHeight = if (compact) 14.5.sp else 16.sp,
                    letterSpacing = 0.15.sp,
                    color = colors.onSurfaceVariant,
                )
            }
            LongHoldTooltip(
                text = when (badgeState) {
                    SettingsBadgeState.QUOTA_EXHAUSTED -> appString(R.string.tooltip_settings_quota_exhausted)
                    SettingsBadgeState.LOW_QUOTA -> appString(R.string.tooltip_settings_low_quota)
                    SettingsBadgeState.NONE -> appString(R.string.tooltip_settings_default)
                },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Surface(
                        color = colors.surfaceContainerLow,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, colors.outlineVariant),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .size(if (compact) 42.dp else 48.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onOpenSettings),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = CloisIcons.Tune,
                                contentDescription = if (badgeState != SettingsBadgeState.NONE) {
                                    appString(R.string.cd_settings_low_quota)
                                } else {
                                    appString(R.string.cd_open_settings)
                                },
                                tint = colors.onSurface,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    if (badgeState != SettingsBadgeState.NONE) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = (-6).dp, y = 6.dp)
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(
                                    if (badgeState == SettingsBadgeState.QUOTA_EXHAUSTED) {
                                        colors.error
                                    } else {
                                        colors.secondary
                                    },
                                ),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StationHeroStrip(
    station: String,
) {
    val colors = CloisTheme.colors

    Surface(
        color = colors.elevatedCard,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, colors.outlineVariant),
        shadowElevation = if (colors.isDark) 0.dp else 1.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clipToBounds(),
        ) {
            Image(
                painter = painterResource(id = knotworkBannerRes()),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .matchParentSize()
                    .scale(1.06f)
                    .alpha(if (colors.isDark) 0.52f else 0.36f),
            )
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.horizontalGradient(
                            colorStops = arrayOf(
                                0.0f to colors.elevatedCard,
                                0.52f to colors.elevatedCard.copy(alpha = if (colors.isDark) 0.84f else 0.88f),
                                1.0f to colors.elevatedCard.copy(alpha = if (colors.isDark) 0.52f else 0.60f),
                            ),
                        ),
                    ),
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                StationNameWithDisclaimerInfo(
                    station = station,
                    textStyle = TextStyle(
                        fontFamily = CloisFonts.RedHatDisplay,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 20.sp,
                        color = colors.onSurface,
                    ),
                    iconSize = 16.dp,
                    iconTint = colors.onSurfaceVariant.copy(alpha = 0.8f),
                    iconSpacing = 6.dp,
                )
            }
        }
    }
}

@Composable
private fun StationNameWithDisclaimerInfo(
    station: String,
    textStyle: TextStyle,
    iconSize: Dp,
    iconTint: Color,
    iconSpacing: Dp,
    centered: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = CloisTheme.colors
    var showPopover by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { showPopover = !showPopover }
            .padding(vertical = 2.dp),
        horizontalArrangement = if (centered) {
            Arrangement.spacedBy(iconSpacing, Alignment.CenterHorizontally)
        } else {
            Arrangement.spacedBy(iconSpacing)
        },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = station,
            style = textStyle,
            textAlign = if (centered) TextAlign.Center else TextAlign.Start,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = CloisIcons.InfoOutlined,
                contentDescription = appString(R.string.cd_station_disclaimer),
                tint = if (showPopover) colors.primary else iconTint,
                modifier = Modifier.size(iconSize),
            )
            StationDisclaimerPopup(
                show = showPopover,
                onDismiss = { showPopover = false },
            )
        }
    }
}

@Composable
private fun StationDisclaimerPopup(
    show: Boolean,
    onDismiss: () -> Unit,
) {
    if (!show) return
    val colors = CloisTheme.colors
    val density = LocalDensity.current
    var arrowCenterInPopupPx by remember { mutableFloatStateOf(-1f) }
    var showAboveAnchor by remember { mutableStateOf(false) }

    val marginPx = with(density) { 16.dp.roundToPx() }
    val verticalGapPx = with(density) { 6.dp.roundToPx() }
    val positionProvider = remember(marginPx, verticalGapPx) {
        object : PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: IntRect,
                windowSize: IntSize,
                layoutDirection: LayoutDirection,
                popupContentSize: IntSize,
            ): IntOffset {
                val maxX = (windowSize.width - popupContentSize.width - marginPx)
                    .coerceAtLeast(marginPx)
                val desiredX = anchorBounds.center.x - popupContentSize.width / 2
                val clampedX = desiredX.coerceIn(marginPx, maxX)
                val belowY = anchorBounds.bottom + verticalGapPx
                val fitsBelow = belowY + popupContentSize.height + marginPx <= windowSize.height
                val finalY = if (fitsBelow) {
                    showAboveAnchor = false
                    belowY
                } else {
                    showAboveAnchor = true
                    (anchorBounds.top - popupContentSize.height - verticalGapPx)
                        .coerceAtLeast(marginPx)
                }
                arrowCenterInPopupPx = (anchorBounds.center.x - clampedX).toFloat()
                return IntOffset(clampedX, finalY)
            }
        }
    }

    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = onDismiss,
        properties = PopupProperties(focusable = true),
    ) {
        Column(
            modifier = Modifier
                .width(280.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
        ) {
            if (!showAboveAnchor) {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(7.dp)
                        .offset(y = 1.dp),
                ) {
                    val rawCx = if (arrowCenterInPopupPx >= 0f) arrowCenterInPopupPx else size.width / 2f
                    val cx = rawCx.coerceIn(14.dp.toPx(), size.width - 14.dp.toPx())
                    val halfW = 6.dp.toPx()
                    val triangle = Path().apply {
                        moveTo(cx - halfW, size.height)
                        lineTo(cx, 0.5.dp.toPx())
                        lineTo(cx + halfW, size.height)
                        close()
                    }
                    drawPath(path = triangle, color = colors.inverseSurface)
                }
            }
            Surface(
                color = colors.inverseSurface,
                shape = RoundedCornerShape(12.dp),
                shadowElevation = 8.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = appString(R.string.disclaimer_affiliation),
                        fontFamily = CloisFonts.RedHatDisplay,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = colors.inverseOnSurface.copy(alpha = 0.9f),
                    )
                    Text(
                        text = appString(R.string.disclaimer_abair),
                        fontFamily = CloisFonts.RedHatDisplay,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = colors.inverseOnSurface.copy(alpha = 0.9f),
                    )
                }
            }
            if (showAboveAnchor) {
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(7.dp)
                        .offset(y = (-1).dp),
                ) {
                    val rawCx = if (arrowCenterInPopupPx >= 0f) arrowCenterInPopupPx else size.width / 2f
                    val cx = rawCx.coerceIn(14.dp.toPx(), size.width - 14.dp.toPx())
                    val halfW = 6.dp.toPx()
                    val triangle = Path().apply {
                        moveTo(cx - halfW, 0f)
                        lineTo(cx, size.height - 0.5.dp.toPx())
                        lineTo(cx + halfW, 0f)
                        close()
                    }
                    drawPath(path = triangle, color = colors.inverseSurface)
                }
            }
        }
    }
}

@Composable
private fun FeedErrorBanner(
    title: String,
    subtitle: String,
    onRetry: () -> Unit,
) {
    val colors = CloisTheme.colors
    Surface(
        color = colors.errorContainer,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, colors.error.copy(alpha = 0.32f)),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = CloisIcons.CloudOff,
                contentDescription = null,
                tint = colors.error,
                modifier = Modifier.size(20.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    fontFamily = CloisFonts.RedHatDisplay,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onErrorContainer,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotBlank() && subtitle != title) {
                    Text(
                        text = subtitle,
                        fontFamily = CloisFonts.RedHatDisplay,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = colors.onErrorContainer.copy(alpha = 0.9f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Surface(
                color = colors.error,
                shape = RoundedCornerShape(999.dp),
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .clickable(onClick = onRetry),
            ) {
                Text(
                    text = appString(R.string.action_retry),
                    fontFamily = CloisFonts.RedHatDisplay,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onError,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

internal enum class LiveStatusBannerKind {
    WAKING_SERVER,
    SERVER_AWAKE_SKIPPING_AD,
    SKIPPING_AD,
    SERVER_AWAKE_PREPARING,
    RESUMING_SUBTITLES,
    FEED_DELAYED,
}

internal fun resolveLiveStatusBannerKind(
    showEmptyCenter: Boolean,
    hasError: Boolean,
    isQuotaExhausted: Boolean,
    isWakingServer: Boolean,
    didWakeColdServer: Boolean,
    isAwaitingLiveSubtitles: Boolean,
    isLiveStreamActive: Boolean,
    hasEnteredBroadcast: Boolean,
    isAdPlaying: Boolean,
    activeCardKey: String?,
    feedStatus: String,
): LiveStatusBannerKind? {
    if (showEmptyCenter || hasError || isQuotaExhausted) return null
    if (isWakingServer) return LiveStatusBannerKind.WAKING_SERVER
    val awaitingBroadcastCard = isAwaitingLiveSubtitles &&
        isLiveStreamActive &&
        hasEnteredBroadcast &&
        !isAdPlaying &&
        activeCardKey == null
    if (!awaitingBroadcastCard) return null
    val isFeedDelayed = feedStatus.contains("spend cap", ignoreCase = true) ||
        feedStatus.contains("rate limit", ignoreCase = true)
    if (isFeedDelayed) return LiveStatusBannerKind.FEED_DELAYED
    val isSkippingPreRollAd = feedStatus.contains("pre-roll ad", ignoreCase = true)
    return when {
        isSkippingPreRollAd && didWakeColdServer -> LiveStatusBannerKind.SERVER_AWAKE_SKIPPING_AD
        isSkippingPreRollAd -> LiveStatusBannerKind.SKIPPING_AD
        didWakeColdServer -> LiveStatusBannerKind.SERVER_AWAKE_PREPARING
        else -> LiveStatusBannerKind.RESUMING_SUBTITLES
    }
}

@Composable
private fun LiveStatusStrip(
    kind: LiveStatusBannerKind,
    feedStatus: String,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = CloisTheme.colors
    val res = appResources()
    val (title, subtitle) = when (kind) {
        LiveStatusBannerKind.WAKING_SERVER ->
            appString(R.string.status_waking_server) to appString(R.string.status_waking_server_sub)
        LiveStatusBannerKind.SERVER_AWAKE_SKIPPING_AD ->
            appString(R.string.status_awake_skipping_ad) to appString(R.string.status_skipping_ad_sub)
        LiveStatusBannerKind.SKIPPING_AD ->
            appString(R.string.listening_pill_skipping_ad) to appString(R.string.status_skipping_ad_sub)
        LiveStatusBannerKind.SERVER_AWAKE_PREPARING ->
            appString(R.string.listening_pill_awake_preparing) to appString(R.string.status_awake_preparing_sub)
        LiveStatusBannerKind.RESUMING_SUBTITLES ->
            appString(R.string.status_resuming_subtitles) to appString(R.string.status_resuming_subtitles_sub)
        LiveStatusBannerKind.FEED_DELAYED ->
            localizeErrorMessage(feedStatus, res) to null
    }

    Surface(
        color = if (compact) colors.dockBg else colors.surfaceContainerLow,
        shape = if (compact) RoundedCornerShape(999.dp) else RoundedCornerShape(16.dp),
        border = BorderStroke(
            1.dp,
            colors.primary.copy(alpha = if (colors.isDark) 0.28f else 0.18f),
        ),
        shadowElevation = if (compact) {
            if (colors.isDark) 4.dp else 6.dp
        } else {
            0.dp
        },
        modifier = if (compact) {
            modifier.widthIn(max = 520.dp)
        } else {
            modifier.fillMaxWidth()
        },
    ) {
        Row(
            modifier = Modifier
                .then(if (compact) Modifier else Modifier.fillMaxWidth())
                .padding(
                    horizontal = 14.dp,
                    vertical = if (compact) 8.dp else 10.dp,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(if (compact) 14.dp else 16.dp),
                strokeWidth = if (compact) 1.8.dp else 2.dp,
                color = colors.primary,
            )
            AnimatedContent(
                targetState = title to subtitle,
                transitionSpec = {
                    fadeIn(animationSpec = tween(durationMillis = 150)) togetherWith
                        fadeOut(animationSpec = tween(durationMillis = 110))
                },
                label = "liveStatusCopy",
                modifier = if (compact) Modifier else Modifier.weight(1f),
            ) { (currentTitle, currentSubtitle) ->
                if (compact || currentSubtitle.isNullOrBlank()) {
                    Text(
                        text = currentTitle,
                        fontFamily = CloisFonts.RedHatDisplay,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 16.5.sp,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        Text(
                            text = currentTitle,
                            fontFamily = CloisFonts.RedHatDisplay,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 17.sp,
                            color = colors.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = currentSubtitle,
                            fontFamily = CloisFonts.RedHatDisplay,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Normal,
                            lineHeight = 15.5.sp,
                            color = colors.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

internal fun shouldShowLandscapeRotateHint(
    isLandscape: Boolean,
    isIdleEmpty: Boolean,
    hasDisplayedSubtitles: Boolean,
    isReady: Boolean,
    gestureHintsEnabled: Boolean,
    landscapeHintDismissed: Boolean,
    hasError: Boolean,
    isWakingServer: Boolean,
    isQuotaExhausted: Boolean,
): Boolean {
    return !isLandscape &&
        !isIdleEmpty &&
        hasDisplayedSubtitles &&
        isReady &&
        gestureHintsEnabled &&
        !landscapeHintDismissed &&
        !hasError &&
        !isWakingServer &&
        !isQuotaExhausted
}

internal fun shouldAutoDismissLandscapeHint(
    isLandscapeSubtitleMode: Boolean,
    hasDisplayedSubtitles: Boolean,
    alreadyDismissed: Boolean,
): Boolean {
    return isLandscapeSubtitleMode && hasDisplayedSubtitles && !alreadyDismissed
}

@Composable
private fun LandscapeRotateHintStrip(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = CloisTheme.colors
    val dismissCd = appString(R.string.cd_dismiss_rotate_hint)
    val glyphCd = appString(R.string.cd_rotate_device_animation)

    Surface(
        color = colors.surfaceContainerLow,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(
            1.dp,
            colors.primary.copy(alpha = if (colors.isDark) 0.24f else 0.16f),
        ),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AnimatedRotatePhoneGlyph(
                contentDescription = glyphCd,
                modifier = Modifier.size(34.dp),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                Text(
                    text = appString(R.string.hint_rotate_landscape_title),
                    fontFamily = CloisFonts.RedHatDisplay,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 17.sp,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = appString(R.string.hint_rotate_landscape_subtitle),
                    fontFamily = CloisFonts.RedHatDisplay,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Normal,
                    lineHeight = 15.sp,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .clickable(
                        role = Role.Button,
                        onClick = onDismiss,
                    ),
            ) {
                Icon(
                    imageVector = CloisIcons.Close,
                    contentDescription = dismissCd,
                    tint = colors.onSurfaceVariant.copy(alpha = 0.78f),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun AnimatedRotatePhoneGlyph(
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    val colors = CloisTheme.colors
    val context = LocalContext.current
    val isInPreview = LocalInspectionMode.current
    val reducedMotion = remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) == 0f
        }.getOrDefault(false)
    }
    val shouldAnimate = !reducedMotion && !isInPreview

    val rotationDeg = remember { Animatable(if (shouldAnimate) 0f else -28f) }
    val portraitLinesAlpha = remember { Animatable(if (shouldAnimate) 1f else 0.85f) }
    val landscapeSplitAlpha = remember { Animatable(0f) }
    val arcSweep = remember { Animatable(if (shouldAnimate) 0f else 1f) }
    val arcAlpha = remember { Animatable(if (shouldAnimate) 0f else 0.78f) }

    LaunchedEffect(shouldAnimate) {
        if (!shouldAnimate) {
            rotationDeg.snapTo(-28f)
            portraitLinesAlpha.snapTo(0.85f)
            landscapeSplitAlpha.snapTo(0f)
            arcSweep.snapTo(1f)
            arcAlpha.snapTo(0.78f)
            return@LaunchedEffect
        }
        val turnEase = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
        val returnEase = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)
        rotationDeg.snapTo(0f)
        portraitLinesAlpha.snapTo(1f)
        landscapeSplitAlpha.snapTo(0f)
        arcSweep.snapTo(0f)
        arcAlpha.snapTo(0f)

        while (true) {
            delay(850L)
            // Smoothly rotate phone counterclockwise into landscape and reveal split layout
            coroutineScope {
                launch {
                    rotationDeg.animateTo(-90f, tween(durationMillis = 720, easing = turnEase))
                }
                launch {
                    arcSweep.snapTo(0f)
                    arcSweep.animateTo(1f, tween(durationMillis = 560, easing = turnEase))
                }
                launch {
                    arcAlpha.animateTo(0.82f, tween(durationMillis = 180))
                    delay(220L)
                    arcAlpha.animateTo(0f, tween(durationMillis = 280))
                }
                launch {
                    portraitLinesAlpha.animateTo(0f, tween(durationMillis = 220))
                }
                launch {
                    delay(360L)
                    landscapeSplitAlpha.animateTo(1f, tween(durationMillis = 320))
                }
            }
            // Calm hold in landscape showcasing the side-by-side Irish & English panes
            delay(1750L)
            // Gentle return to portrait
            coroutineScope {
                launch {
                    landscapeSplitAlpha.animateTo(0f, tween(durationMillis = 160))
                }
                launch {
                    rotationDeg.animateTo(0f, tween(durationMillis = 580, easing = returnEase))
                }
                launch {
                    delay(300L)
                    portraitLinesAlpha.animateTo(1f, tween(durationMillis = 260))
                }
            }
            delay(850L)
        }
    }

    Canvas(
        modifier = modifier.semantics {
            this.contentDescription = contentDescription
        },
    ) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val phoneW = 14.dp.toPx()
        val phoneH = 21.5.dp.toPx()
        val cornerR = CornerRadius(3.dp.toPx(), 3.dp.toPx())
        val bezelStroke = 1.45.dp.toPx()

        // Delicate terracotta rotation arc sweeping counterclockwise above-left of the device
        val curArcAlpha = arcAlpha.value.coerceIn(0f, 1f)
        val curArcSweep = arcSweep.value.coerceIn(0f, 1f)
        if (curArcAlpha > 0.02f && curArcSweep > 0.02f) {
            val arcRadius = 14.4.dp.toPx()
            val arcStartDeg = -76f
            val sweepDeg = -66f * curArcSweep
            val arcColor = colors.secondary.copy(alpha = curArcAlpha)
            val arcStroke = 1.35.dp.toPx()
            drawArc(
                color = arcColor,
                startAngle = arcStartDeg,
                sweepAngle = sweepDeg,
                useCenter = false,
                topLeft = Offset(cx - arcRadius, cy - arcRadius),
                size = Size(arcRadius * 2f, arcRadius * 2f),
                style = Stroke(width = arcStroke, cap = StrokeCap.Round),
            )
            if (curArcSweep > 0.18f) {
                val tipRad = Math.toRadians((arcStartDeg + sweepDeg).toDouble())
                val tipX = cx + (arcRadius * cos(tipRad)).toFloat()
                val tipY = cy + (arcRadius * sin(tipRad)).toFloat()
                val wingLen = 2.9.dp.toPx() * ((curArcSweep - 0.18f) / 0.82f).coerceIn(0.4f, 1f)
                val backRad = tipRad + Math.PI / 2.0
                val wing1 = backRad - 0.56
                val wing2 = backRad + 0.56
                drawLine(
                    color = arcColor,
                    start = Offset(tipX, tipY),
                    end = Offset(
                        tipX + (wingLen * cos(wing1)).toFloat(),
                        tipY + (wingLen * sin(wing1)).toFloat(),
                    ),
                    strokeWidth = arcStroke,
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = arcColor,
                    start = Offset(tipX, tipY),
                    end = Offset(
                        tipX + (wingLen * cos(wing2)).toFloat(),
                        tipY + (wingLen * sin(wing2)).toFloat(),
                    ),
                    strokeWidth = arcStroke,
                    cap = StrokeCap.Round,
                )
            }
        }

        // Rotating phone chassis + portrait miniature subtitle stack
        drawScopeRotate(degrees = rotationDeg.value, pivot = Offset(cx, cy)) {
            val left = cx - phoneW / 2f
            val top = cy - phoneH / 2f
            drawRoundRect(
                color = colors.elevatedCard,
                topLeft = Offset(left, top),
                size = Size(phoneW, phoneH),
                cornerRadius = cornerR,
            )
            drawRoundRect(
                color = colors.primary,
                topLeft = Offset(left, top),
                size = Size(phoneW, phoneH),
                cornerRadius = cornerR,
                style = Stroke(width = bezelStroke),
            )
            // Subtle top speaker capsule so orientation reads immediately as the device turns
            val speakerHalfW = 1.9.dp.toPx()
            val speakerY = top + 2.2.dp.toPx()
            drawLine(
                color = colors.primary.copy(alpha = 0.45f),
                start = Offset(cx - speakerHalfW, speakerY),
                end = Offset(cx + speakerHalfW, speakerY),
                strokeWidth = 1.dp.toPx(),
                cap = StrokeCap.Round,
            )

            val pAlpha = portraitLinesAlpha.value.coerceIn(0f, 1f)
            if (pAlpha > 0.02f) {
                val lineLeft = cx - 4.0.dp.toPx()
                val primaryBar = colors.primary.copy(alpha = 0.85f * pAlpha)
                val mutedBar = colors.onSurfaceVariant.copy(alpha = 0.48f * pAlpha)
                drawLine(
                    color = primaryBar,
                    start = Offset(lineLeft, cy - 2.6.dp.toPx()),
                    end = Offset(cx + 4.0.dp.toPx(), cy - 2.6.dp.toPx()),
                    strokeWidth = 1.4.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = primaryBar,
                    start = Offset(lineLeft, cy + 0.1.dp.toPx()),
                    end = Offset(cx + 1.8.dp.toPx(), cy + 0.1.dp.toPx()),
                    strokeWidth = 1.4.dp.toPx(),
                    cap = StrokeCap.Round,
                )
                drawLine(
                    color = mutedBar,
                    start = Offset(lineLeft, cy + 3.4.dp.toPx()),
                    end = Offset(cx + 3.1.dp.toPx(), cy + 3.4.dp.toPx()),
                    strokeWidth = 1.15.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
        }

        // Upright landscape two-column split preview (Irish left | English right)
        val lAlpha = landscapeSplitAlpha.value.coerceIn(0f, 1f)
        if (lAlpha > 0.02f) {
            val contentLeft = cx - 6.8.dp.toPx()
            val contentRight = cx + 8.0.dp.toPx()
            val dividerX = cx + 1.0.dp.toPx()
            drawLine(
                color = colors.outlineVariant.copy(alpha = 0.9f * lAlpha),
                start = Offset(dividerX, cy - 3.6.dp.toPx()),
                end = Offset(dividerX, cy + 3.6.dp.toPx()),
                strokeWidth = 0.9.dp.toPx(),
                cap = StrokeCap.Round,
            )
            // Left column: Irish lines + warm highlight accent
            drawLine(
                color = colors.primary.copy(alpha = 0.92f * lAlpha),
                start = Offset(contentLeft, cy - 2.3.dp.toPx()),
                end = Offset(dividerX - 1.9.dp.toPx(), cy - 2.3.dp.toPx()),
                strokeWidth = 1.4.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawLine(
                color = colors.primary.copy(alpha = 0.78f * lAlpha),
                start = Offset(contentLeft, cy + 0.2.dp.toPx()),
                end = Offset(dividerX - 3.0.dp.toPx(), cy + 0.2.dp.toPx()),
                strokeWidth = 1.4.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawLine(
                color = colors.secondary.copy(alpha = 0.85f * lAlpha),
                start = Offset(contentLeft, cy + 2.7.dp.toPx()),
                end = Offset(dividerX - 2.3.dp.toPx(), cy + 2.7.dp.toPx()),
                strokeWidth = 1.4.dp.toPx(),
                cap = StrokeCap.Round,
            )
            // Right column: English side panel lines
            drawLine(
                color = colors.onSurfaceVariant.copy(alpha = 0.58f * lAlpha),
                start = Offset(dividerX + 1.9.dp.toPx(), cy - 1.5.dp.toPx()),
                end = Offset(contentRight, cy - 1.5.dp.toPx()),
                strokeWidth = 1.2.dp.toPx(),
                cap = StrokeCap.Round,
            )
            drawLine(
                color = colors.onSurfaceVariant.copy(alpha = 0.45f * lAlpha),
                start = Offset(dividerX + 1.9.dp.toPx(), cy + 1.4.dp.toPx()),
                end = Offset(contentRight - 1.4.dp.toPx(), cy + 1.4.dp.toPx()),
                strokeWidth = 1.2.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
    }
}

@Composable
private fun IdleHeroStage(
    attribution: String,
    errorMessage: String?,
    isLandscape: Boolean = false,
    onListenLive: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = CloisTheme.colors
    val language = LocalAppLanguage.current
    val res = appResources()
    var showAsrTooltip by remember { mutableStateOf(false) }
    var showStationDisclaimer by remember { mutableStateOf(false) }
    BackHandler(enabled = showAsrTooltip) {
        showAsrTooltip = false
    }
    var stageWidthPx by remember { mutableIntStateOf(0) }
    var stageLeftInRootPx by remember { mutableFloatStateOf(0f) }
    var footerHeightPx by remember { mutableIntStateOf(0) }
    var asrCenterXInRootPx by remember { mutableFloatStateOf(-1f) }
    val density = LocalDensity.current
    val defaultAttribution = appString(R.string.attribution_abair)
    val resolvedAttribution = remember(attribution, language, defaultAttribution) {
        if (language == AppLanguage.IRISH) {
            defaultAttribution
        } else {
            attribution
                .ifBlank { defaultAttribution }
                .replace("(abair.ie, Trinity College Dublin)", "· Trinity College Dublin")
                .trim()
        }
    }
    val localizedError = errorMessage?.takeIf { it.isNotBlank() }?.let { localizeErrorMessage(it, res) }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .onGloballyPositioned { coords ->
                stageWidthPx = coords.size.width
                stageLeftInRootPx = coords.positionInRoot().x
            },
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(
                        horizontal = 16.dp,
                        vertical = if (isLandscape) 6.dp else 16.dp,
                    ),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Surface(
                    color = colors.elevatedCard,
                    shape = RoundedCornerShape(24.dp),
                    border = BorderStroke(1.dp, colors.outlineVariant),
                    shadowElevation = if (colors.isDark) 0.dp else 2.dp,
                    modifier = if (isLandscape) {
                        Modifier.widthIn(max = 680.dp).fillMaxWidth()
                    } else {
                        Modifier.fillMaxWidth()
                    },
                ) {
                    val welcomeText = appString(R.string.welcome_heading)
                    val welcomeHeading = remember(welcomeText) {
                        buildAnnotatedString {
                            append(welcomeText)
                            append("\u00A0")
                            appendInlineContent("stationInfo", "[info]")
                        }
                    }
                    val disclaimerDesc = appString(R.string.cd_station_disclaimer)
                    val welcomeInlineContent = remember(colors, showStationDisclaimer, disclaimerDesc) {
                        mapOf(
                            "stationInfo" to InlineTextContent(
                                Placeholder(
                                    width = 20.sp,
                                    height = 20.sp,
                                    placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter,
                                ),
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.fillMaxSize(),
                                ) {
                                    Icon(
                                        imageVector = CloisIcons.InfoOutlined,
                                        contentDescription = disclaimerDesc,
                                        tint = if (showStationDisclaimer) {
                                            colors.primary
                                        } else {
                                            colors.onSurfaceVariant.copy(alpha = 0.72f)
                                        },
                                        modifier = Modifier.size(17.dp),
                                    )
                                    StationDisclaimerPopup(
                                        show = showStationDisclaimer,
                                        onDismiss = { showStationDisclaimer = false },
                                    )
                                }
                            },
                        )
                    }

                    if (isLandscape) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(IntrinsicSize.Min),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(0.38f)
                                    .fillMaxHeight()
                                    .heightIn(min = 160.dp)
                                    .clipToBounds()
                                    .background(colors.surfaceContainerLow),
                                contentAlignment = Alignment.Center,
                            ) {
                                Image(
                                    painter = painterResource(id = knotworkBannerRes()),
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .scale(1.06f)
                                        .alpha(if (colors.isDark) 0.82f else 0.68f),
                                )
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.CenterEnd)
                                        .fillMaxHeight()
                                        .width(36.dp)
                                        .background(
                                            Brush.horizontalGradient(
                                                colors = listOf(Color.Transparent, colors.elevatedCard),
                                            ),
                                        ),
                                )
                                Surface(
                                    color = if (colors.isDark) {
                                        colors.surface.copy(alpha = 0.92f)
                                    } else {
                                        colors.surfaceContainerLowest.copy(alpha = 0.94f)
                                    },
                                    shape = CircleShape,
                                    border = BorderStroke(1.dp, colors.outlineVariant),
                                    shadowElevation = if (colors.isDark) 0.dp else 4.dp,
                                    modifier = Modifier.size(72.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        val celticEmblemDesc = appString(R.string.cd_celtic_emblem)
                                        if (colors.isDark) {
                                            Image(
                                                painter = painterResource(id = R.drawable.art_emblem_dark),
                                                contentDescription = celticEmblemDesc,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .size(62.dp)
                                                    .clip(CircleShape),
                                            )
                                        } else {
                                            Image(
                                                painter = painterResource(id = R.drawable.art_emblem_light),
                                                contentDescription = celticEmblemDesc,
                                                contentScale = ContentScale.Fit,
                                                modifier = Modifier.size(46.dp),
                                            )
                                        }
                                    }
                                }
                            }

                            Column(
                                modifier = Modifier
                                    .weight(0.62f)
                                    .padding(horizontal = 20.dp, vertical = 14.dp),
                                horizontalAlignment = Alignment.Start,
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = welcomeHeading,
                                    inlineContent = welcomeInlineContent,
                                    fontFamily = CloisFonts.Newsreader,
                                    fontSize = 21.sp,
                                    fontWeight = FontWeight.Medium,
                                    lineHeight = 26.sp,
                                    letterSpacing = (-0.2).sp,
                                    color = colors.onSurface,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                        ) { showStationDisclaimer = !showStationDisclaimer },
                                )
                                Text(
                                    text = appString(R.string.idle_hero_body),
                                    fontFamily = CloisFonts.RedHatDisplay,
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp,
                                    color = colors.onSurfaceVariant,
                                )

                                Spacer(Modifier.height(2.dp))

                                LongHoldTooltip(text = appString(R.string.tooltip_listen_live)) {
                                    Button(
                                        onClick = onListenLive,
                                        shape = RoundedCornerShape(999.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = colors.primary,
                                            contentColor = colors.onPrimary,
                                        ),
                                        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 10.dp),
                                        elevation = ButtonDefaults.buttonElevation(
                                            defaultElevation = if (colors.isDark) 0.dp else 2.dp,
                                        ),
                                        modifier = Modifier.heightIn(min = 44.dp),
                                    ) {
                                        Icon(
                                            imageVector = CloisIcons.PlayArrow,
                                            contentDescription = null,
                                            modifier = Modifier.size(20.dp),
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = appString(R.string.action_listen_live),
                                            fontFamily = CloisFonts.RedHatDisplay,
                                            fontSize = 14.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }

                                if (!localizedError.isNullOrBlank()) {
                                    Text(
                                        text = localizedError,
                                        fontFamily = CloisFonts.RedHatDisplay,
                                        fontSize = 12.sp,
                                        color = colors.error,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            // Atmospheric Acoustic Celtic Artwork Header
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(188.dp)
                                    .clipToBounds()
                                    .background(colors.surfaceContainerLow),
                                contentAlignment = Alignment.Center,
                            ) {
                                Image(
                                    painter = painterResource(id = knotworkBannerRes()),
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .scale(1.06f)
                                        .alpha(if (colors.isDark) 0.82f else 0.68f),
                                )
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .background(
                                            Brush.verticalGradient(
                                                colors = listOf(Color.Transparent, colors.elevatedCard),
                                            ),
                                        ),
                                )
                                Surface(
                                    color = if (colors.isDark) {
                                        colors.surface.copy(alpha = 0.92f)
                                    } else {
                                        colors.surfaceContainerLowest.copy(alpha = 0.94f)
                                    },
                                    shape = CircleShape,
                                    border = BorderStroke(1.dp, colors.outlineVariant),
                                    shadowElevation = if (colors.isDark) 0.dp else 4.dp,
                                    modifier = Modifier.size(96.dp),
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        val celticEmblemDesc = appString(R.string.cd_celtic_emblem)
                                        if (colors.isDark) {
                                            Image(
                                                painter = painterResource(id = R.drawable.art_emblem_dark),
                                                contentDescription = celticEmblemDesc,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .size(82.dp)
                                                    .clip(CircleShape),
                                            )
                                        } else {
                                            Image(
                                                painter = painterResource(id = R.drawable.art_emblem_light),
                                                contentDescription = celticEmblemDesc,
                                                contentScale = ContentScale.Fit,
                                                modifier = Modifier.size(62.dp),
                                            )
                                        }
                                    }
                                }
                            }

                            // Warm Bilingual Welcome & Single Primary Listen Live CTA
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 24.dp, vertical = 26.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Text(
                                    text = welcomeHeading,
                                    inlineContent = welcomeInlineContent,
                                    fontFamily = CloisFonts.Newsreader,
                                    fontSize = 26.sp,
                                    fontWeight = FontWeight.Medium,
                                    lineHeight = 33.sp,
                                    letterSpacing = (-0.2).sp,
                                    color = colors.onSurface,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null,
                                        ) { showStationDisclaimer = !showStationDisclaimer },
                                )
                                Text(
                                    text = appString(R.string.idle_hero_body),
                                    fontFamily = CloisFonts.RedHatDisplay,
                                    fontSize = 14.5.sp,
                                    lineHeight = 21.5.sp,
                                    color = colors.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                )

                                Spacer(Modifier.height(8.dp))

                                LongHoldTooltip(text = appString(R.string.tooltip_listen_live)) {
                                    Button(
                                        onClick = onListenLive,
                                        shape = RoundedCornerShape(999.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = colors.primary,
                                            contentColor = colors.onPrimary,
                                        ),
                                        contentPadding = PaddingValues(horizontal = 30.dp, vertical = 14.dp),
                                        elevation = ButtonDefaults.buttonElevation(
                                            defaultElevation = if (colors.isDark) 0.dp else 2.dp,
                                        ),
                                        modifier = Modifier.heightIn(min = 52.dp),
                                    ) {
                                        Icon(
                                            imageVector = CloisIcons.PlayArrow,
                                            contentDescription = null,
                                            modifier = Modifier.size(22.dp),
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = appString(R.string.action_listen_live),
                                            fontFamily = CloisFonts.RedHatDisplay,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                }

                                if (!localizedError.isNullOrBlank()) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = localizedError,
                                        fontFamily = CloisFonts.RedHatDisplay,
                                        fontSize = 12.sp,
                                        color = colors.error,
                                        textAlign = TextAlign.Center,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            AttributionWithAsrTooltip(
                attribution = resolvedAttribution,
                isTooltipOpen = showAsrTooltip,
                onToggleTooltip = { showAsrTooltip = !showAsrTooltip },
                onAsrCenterLocatedInRoot = { xInRootPx ->
                    asrCenterXInRootPx = xInRootPx
                },
                compact = isLandscape,
                modifier = Modifier
                    .onSizeChanged { footerHeightPx = it.height }
                    .padding(
                        start = 12.dp,
                        end = 12.dp,
                        top = if (isLandscape) 0.dp else 6.dp,
                        bottom = if (isLandscape) 2.dp else 10.dp,
                    ),
            )
        }

        if (showAsrTooltip) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { showAsrTooltip = false },
            )
        }

        val tooltipWidthDp = 248.dp
        val tooltipShadowPadDp = 12.dp
        val tooltipWidthPx = with(density) { tooltipWidthDp.roundToPx() }
        val tooltipShadowPadPx = with(density) { tooltipShadowPadDp.roundToPx() }
        val sideMarginPx = with(density) { 16.dp.roundToPx() }
        val fallbackAnchorX = if (stageWidthPx > 0) stageWidthPx * 0.35f else tooltipWidthPx * 0.35f
        val anchorX = if (asrCenterXInRootPx > 0f) {
            asrCenterXInRootPx - stageLeftInRootPx
        } else {
            fallbackAnchorX
        }
        val maxX = (stageWidthPx - tooltipWidthPx - sideMarginPx).coerceAtLeast(sideMarginPx)
        val popupX = (anchorX - tooltipWidthPx * 0.35f).toInt().coerceIn(sideMarginPx, maxX)
        val tooltipStartPx = (popupX - tooltipShadowPadPx).coerceAtLeast(0)
        val actualPopupLeftPx = tooltipStartPx + tooltipShadowPadPx
        val arrowCenterPx = (anchorX - actualPopupLeftPx)
            .coerceIn(tooltipWidthPx * 0.12f, tooltipWidthPx * 0.88f)
        val desiredBottomDp = with(density) {
            (footerHeightPx.toDp() + 2.dp)
                .coerceAtLeast(if (isLandscape) 20.dp else 38.dp)
        }
        val tooltipStartDp = with(density) { tooltipStartPx.toDp() }
        val tooltipOuterBottomDp = (desiredBottomDp - tooltipShadowPadDp).coerceAtLeast(0.dp)

        // Position outside AnimatedVisibility (with shadow padding inside) so the fade
        // RenderNode covers the full tooltip and its elevation shadow instead of clipping
        // offset content on the right while alpha < 1f.
        AnimatedVisibility(
            visible = showAsrTooltip,
            enter = fadeIn(animationSpec = tween(durationMillis = 120)),
            exit = fadeOut(animationSpec = tween(durationMillis = 90)),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = tooltipStartDp, bottom = tooltipOuterBottomDp),
        ) {
            Column(
                modifier = Modifier
                    .padding(tooltipShadowPadDp)
                    .width(tooltipWidthDp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { showAsrTooltip = false },
            ) {
                Surface(
                    color = colors.inverseSurface,
                    shape = RoundedCornerShape(12.dp),
                    shadowElevation = 8.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    val asrTooltipTitle = appString(R.string.asr_tooltip_title)
                    val asrTooltipBody = appString(R.string.asr_tooltip_body)
                    Text(
                        text = buildAnnotatedString {
                            withStyle(
                                SpanStyle(
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.inverseOnSurface,
                                ),
                            ) {
                                append(asrTooltipTitle)
                            }
                            append(" ")
                            append(asrTooltipBody)
                        },
                        fontFamily = CloisFonts.RedHatDisplay,
                        fontSize = 12.sp,
                        lineHeight = 16.5.sp,
                        color = colors.inverseOnSurface.copy(alpha = 0.88f),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                    )
                }
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(7.dp)
                        .offset(y = (-1).dp),
                ) {
                    val cx = arrowCenterPx.coerceIn(12.dp.toPx(), size.width - 12.dp.toPx())
                    val halfW = 6.dp.toPx()
                    val tipY = size.height - 0.5.dp.toPx()
                    val triangle = Path().apply {
                        moveTo(cx - halfW, 0f)
                        lineTo(cx, tipY)
                        lineTo(cx + halfW, 0f)
                        close()
                    }
                    drawPath(path = triangle, color = colors.inverseSurface)
                }
            }
        }
    }
}

@Composable
private fun AttributionWithAsrTooltip(
    attribution: String,
    isTooltipOpen: Boolean,
    onToggleTooltip: () -> Unit,
    onAsrCenterLocatedInRoot: (Float) -> Unit,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = CloisTheme.colors
    val asrIndex = remember(attribution) { attribution.indexOf("ASR") }
    val mutedColor = colors.onSurfaceVariant.copy(alpha = 0.78f)
    val fontSize = if (compact) 10.sp else 11.sp
    val rowVerticalPadding = if (compact) 1.dp else 4.dp

    if (asrIndex < 0) {
        Text(
            text = attribution,
            fontFamily = CloisFonts.RedHatDisplay,
            fontSize = fontSize,
            color = mutedColor,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = modifier.fillMaxWidth(),
        )
        return
    }

    val prefix = attribution.substring(0, asrIndex)
    val suffix = attribution.substring(asrIndex + 3)
    val dottedColor = colors.outline.copy(alpha = 0.7f)

    Row(
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onToggleTooltip,
            )
            .padding(vertical = rowVerticalPadding),
    ) {
        if (prefix.isNotEmpty()) {
            Text(
                text = prefix,
                fontFamily = CloisFonts.RedHatDisplay,
                fontSize = fontSize,
                color = mutedColor,
                maxLines = 1,
                softWrap = false,
            )
        }
        Text(
            text = "ASR",
            fontFamily = CloisFonts.RedHatDisplay,
            fontSize = fontSize,
            fontWeight = FontWeight.SemiBold,
            color = if (isTooltipOpen) colors.primary else colors.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .onGloballyPositioned { coords ->
                    onAsrCenterLocatedInRoot(coords.positionInRoot().x + coords.size.width / 2f)
                }
                .padding(bottom = 1.dp)
                .drawBehind {
                    val strokeWidth = 1.dp.toPx()
                    val y = size.height - 0.5.dp.toPx()
                    drawLine(
                        color = dottedColor,
                        start = Offset(0f, y),
                        end = Offset(size.width, y),
                        strokeWidth = strokeWidth,
                        pathEffect = PathEffect.dashPathEffect(
                            floatArrayOf(2.dp.toPx(), 2.5.dp.toPx()),
                            0f,
                        ),
                    )
                },
        )
        if (suffix.isNotEmpty()) {
            Text(
                text = suffix,
                fontFamily = CloisFonts.RedHatDisplay,
                fontSize = fontSize,
                color = mutedColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ListeningStateCard(
    state: RadioUiState,
    isLandscape: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val colors = CloisTheme.colors
    val res = appResources()
    val isSkippingPreRollAd = state.feedStatus.contains("pre-roll ad", ignoreCase = true)
    val isActiveSession = state.player.isPlaying || state.player.isBuffering || state.player.playWhenReady
    val (headlineGa, subtitleText, progressPillText) = when {
        state.player.errorMessage != null ->
            Triple(
                appString(R.string.listening_headline_error),
                localizeErrorMessage(state.player.errorMessage, res),
                null,
            )
        state.player.isAdPlaying && isActiveSession -> {
            val sub = when {
                state.isCachingPreRollAd -> appString(R.string.listening_sub_ad_caching)
                state.abairQuota?.isExhausted == true -> appString(R.string.listening_sub_ad_quota)
                state.isWakingServer -> appString(R.string.listening_sub_ad_waking)
                else -> appString(R.string.listening_sub_ad_waiting)
            }
            val pill = when {
                state.isCachingPreRollAd -> appString(R.string.listening_pill_ad_caching)
                state.abairQuota?.isExhausted == true -> null
                state.isWakingServer -> appString(R.string.listening_pill_waking)
                state.didWakeColdServer -> appString(R.string.listening_pill_awake_waiting)
                else -> appString(R.string.listening_pill_ads_waiting)
            }
            Triple(appString(R.string.listening_headline_ads), sub, pill)
        }
        state.isWakingServer && isActiveSession && state.abairQuota?.isExhausted != true -> {
            val sub = if (state.player.isPlaying) {
                appString(R.string.listening_sub_waking_playing)
            } else {
                appString(R.string.listening_sub_waking_connecting)
            }
            Triple(
                appString(R.string.listening_headline_waking),
                sub,
                appString(R.string.listening_pill_waking),
            )
        }
        state.player.isPlaying -> {
            val isFeedDelayed = state.feedStatus.contains("spend cap", ignoreCase = true) ||
                state.feedStatus.contains("rate limit", ignoreCase = true)
            when {
                state.abairQuota?.isExhausted == true -> Triple(
                    appString(R.string.listening_headline_quota_exhausted),
                    appString(R.string.listening_sub_quota_playing),
                    null,
                )
                isFeedDelayed -> Triple(
                    appString(R.string.listening_headline_listening),
                    localizeErrorMessage(state.feedStatus, res),
                    null,
                )
                isSkippingPreRollAd -> Triple(
                    appString(R.string.listening_headline_preparing),
                    appString(R.string.listening_sub_skipping_ad),
                    appString(R.string.listening_pill_skipping_ad),
                )
                else -> Triple(
                    appString(R.string.listening_headline_preparing),
                    appString(R.string.listening_sub_preparing),
                    if (state.didWakeColdServer) {
                        appString(R.string.listening_pill_awake_preparing)
                    } else {
                        appString(R.string.listening_pill_preparing)
                    },
                )
            }
        }
        state.player.isBuffering || state.player.playWhenReady -> {
            if (state.abairQuota?.isExhausted == true) {
                Triple(
                    appString(R.string.listening_headline_connecting),
                    appString(R.string.listening_sub_buffering_quota),
                    null,
                )
            } else {
                val pill = if (state.didWakeColdServer) {
                    appString(R.string.listening_pill_awake_connecting)
                } else {
                    appString(R.string.listening_pill_connecting)
                }
                Triple(
                    appString(R.string.listening_headline_connecting),
                    appString(R.string.listening_sub_buffering),
                    pill,
                )
            }
        }
        else -> Triple(
            appString(R.string.listening_headline_paused),
            appString(R.string.listening_sub_paused),
            null,
        )
    }
    val listeningEmblemDesc = appString(R.string.cd_listening_emblem)

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = colors.elevatedCard,
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.dp, colors.outlineVariant),
            shadowElevation = if (colors.isDark) 0.dp else 2.dp,
            modifier = if (isLandscape) {
                Modifier.widthIn(max = 600.dp).fillMaxWidth()
            } else {
                Modifier.fillMaxWidth()
            },
        ) {
            if (isLandscape) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(22.dp),
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Surface(
                            color = colors.surfaceContainerLow,
                            shape = CircleShape,
                            border = BorderStroke(1.dp, colors.outlineVariant),
                            modifier = Modifier.size(72.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                if (colors.isDark) {
                                    Image(
                                        painter = painterResource(id = R.drawable.art_emblem_dark),
                                        contentDescription = listeningEmblemDesc,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(62.dp)
                                            .clip(CircleShape),
                                    )
                                } else {
                                    Image(
                                        painter = painterResource(id = R.drawable.art_emblem_light),
                                        contentDescription = listeningEmblemDesc,
                                        contentScale = ContentScale.Fit,
                                        modifier = Modifier.size(46.dp),
                                    )
                                }
                            }
                        }
                        AnimatedWaveformBars(
                            animate = state.animateWaveforms && isActiveSession && state.player.errorMessage == null,
                            barCount = 5,
                            maxHeight = 18.dp,
                        )
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.Start,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = headlineGa,
                            fontFamily = CloisFonts.Newsreader,
                            fontSize = 21.sp,
                            fontWeight = FontWeight.Medium,
                            lineHeight = 27.sp,
                            color = colors.onSurface,
                        )
                        Text(
                            text = subtitleText,
                            fontFamily = CloisFonts.RedHatDisplay,
                            fontSize = 14.sp,
                            lineHeight = 20.sp,
                            color = colors.onSurfaceVariant,
                        )
                        if (
                            state.abairQuota?.isExhausted == true &&
                            state.player.isPlaying &&
                            !state.player.isAdPlaying &&
                            state.player.errorMessage == null
                        ) {
                            Surface(
                                color = colors.idiomChipBg,
                                shape = RoundedCornerShape(999.dp),
                                border = BorderStroke(1.dp, colors.idiomChipBorder),
                            ) {
                                Text(
                                    text = rememberUtcMidnightCountdown(),
                                    fontFamily = CloisFonts.RedditMono,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.onSecondaryContainer,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                                )
                            }
                        } else if (progressPillText != null && state.feedError == null) {
                            Surface(
                                color = colors.surfaceContainerLow,
                                shape = RoundedCornerShape(999.dp),
                                border = BorderStroke(1.dp, colors.outlineVariant),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = CloisIcons.GraphicEq,
                                        contentDescription = null,
                                        tint = colors.primary,
                                        modifier = Modifier.size(15.dp),
                                    )
                                    Text(
                                        text = progressPillText,
                                        fontFamily = CloisFonts.RedHatDisplay,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 30.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Surface(
                        color = colors.surfaceContainerLow,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, colors.outlineVariant),
                        modifier = Modifier.size(80.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (colors.isDark) {
                                Image(
                                    painter = painterResource(id = R.drawable.art_emblem_dark),
                                    contentDescription = listeningEmblemDesc,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(68.dp)
                                        .clip(CircleShape),
                                )
                            } else {
                                Image(
                                    painter = painterResource(id = R.drawable.art_emblem_light),
                                    contentDescription = listeningEmblemDesc,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.size(50.dp),
                                )
                            }
                        }
                    }

                    AnimatedWaveformBars(
                        animate = state.animateWaveforms && isActiveSession && state.player.errorMessage == null,
                        barCount = 5,
                        maxHeight = 20.dp,
                    )

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = headlineGa,
                            fontFamily = CloisFonts.Newsreader,
                            fontSize = 23.sp,
                            fontWeight = FontWeight.Medium,
                            lineHeight = 30.sp,
                            color = colors.onSurface,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = subtitleText,
                            fontFamily = CloisFonts.RedHatDisplay,
                            fontSize = 14.5.sp,
                            lineHeight = 21.sp,
                            color = colors.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }

                    if (
                        state.abairQuota?.isExhausted == true &&
                        state.player.isPlaying &&
                        !state.player.isAdPlaying &&
                        state.player.errorMessage == null
                    ) {
                        Surface(
                            color = colors.idiomChipBg,
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(1.dp, colors.idiomChipBorder),
                        ) {
                            Text(
                                text = rememberUtcMidnightCountdown(),
                                fontFamily = CloisFonts.RedditMono,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                            )
                        }
                    } else if (progressPillText != null && state.feedError == null) {
                        Surface(
                            color = colors.surfaceContainerLow,
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(1.dp, colors.outlineVariant),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    imageVector = CloisIcons.GraphicEq,
                                    contentDescription = null,
                                    tint = colors.primary,
                                    modifier = Modifier.size(15.dp),
                                )
                                Text(
                                    text = progressPillText,
                                    fontFamily = CloisFonts.RedHatDisplay,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

internal const val ROLLING_BUFFER_WINDOW_MS = 120_000L
internal const val START_CUT_FADE_WINDOW_MS = 20_000L
private val TIME_FMT_HMS: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US)

internal fun formatBroadcastTime(epochMs: Long): String {
    if (epochMs <= 0L) return "--:--:--"
    return Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).format(TIME_FMT_HMS)
}

internal fun formatAdOffsetTime(offsetMs: Long): String {
    val totalSec = (offsetMs.coerceAtLeast(0L) / 1_000L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return String.format(Locale.US, "%d:%02d", mins, secs)
}

@Composable
internal fun rememberUtcMidnightCountdown(): String {
    val language = LocalAppLanguage.current
    val res = appResources()
    var countdown by remember(language, res) {
        mutableStateOf(
            res.getString(R.string.countdown_resets_in, formatTimeUntilUtcMidnightDuration(language = language)),
        )
    }
    LaunchedEffect(language, res) {
        while (true) {
            val nowMs = System.currentTimeMillis()
            val msToNextMinute = 60_000L - (nowMs % 60_000L)
            delay((msToNextMinute + 50L).coerceIn(1_000L, 60_050L))
            countdown = res.getString(
                R.string.countdown_resets_in,
                formatTimeUntilUtcMidnightDuration(language = language),
            )
        }
    }
    return countdown
}

internal fun formatTimeUntilUtcMidnightDuration(
    now: Instant = Instant.now(),
    language: AppLanguage = AppLanguage.ENGLISH,
): String {
    val nextMidnight = now.atOffset(ZoneOffset.UTC)
        .toLocalDate()
        .plusDays(1)
        .atStartOfDay()
        .toInstant(ZoneOffset.UTC)
    val remaining = Duration.between(now, nextMidnight)
    val remainingSec = remaining.seconds + if (remaining.nano > 0) 1L else 0L
    val totalMinutes = ((remainingSec + 59L) / 60L).coerceAtLeast(1L)
    val hours = totalMinutes / 60L
    val mins = totalMinutes % 60L
    val hUnit = if (language == AppLanguage.IRISH) "u" else "h"
    val mUnit = if (language == AppLanguage.IRISH) "n" else "m"
    return if (hours > 0L) "${hours}$hUnit ${mins}$mUnit" else "${mins}$mUnit"
}

internal fun formatTimeUntilUtcMidnight(
    now: Instant = Instant.now(),
    language: AppLanguage = AppLanguage.ENGLISH,
): String {
    val countdown = formatTimeUntilUtcMidnightDuration(now, language)
    return if (language == AppLanguage.IRISH) {
        "Athshocrú i gceann $countdown · 00:00 UTC"
    } else {
        "Resets in $countdown · 00:00 UTC"
    }
}

private data class ActiveWordScrollProbe(
    val wordIndex: Int,
    val sentenceRange: IntRange,
    val layoutVersion: Int,
    val visibleHeightPx: Int,
    val topPaddingPx: Int,
    val canFollow: Boolean,
)

internal fun computeStreamBottomPaddingPx(
    streamContainerHeightPx: Int,
    topContentPaddingPx: Int,
    minBottomPaddingPx: Int,
    lastItemHeightPx: Int,
    centerSingleMusicCard: Boolean = false,
): Int {
    val safeMinBottom = minBottomPaddingPx.coerceAtLeast(0)
    if (centerSingleMusicCard || streamContainerHeightPx <= 0 || lastItemHeightPx <= 0) {
        return safeMinBottom
    }
    val safeTop = topContentPaddingPx.coerceAtLeast(0)
    // Size trailing padding so maximum scroll stops the last card cleanly at topContentPaddingPx
    // (showing only that card), while keeping at least minBottomPaddingPx for cards taller than
    // the visible viewport so their bottom stays readable above the transport dock.
    val stopAtTopPadding = streamContainerHeightPx - safeTop - lastItemHeightPx
    return maxOf(safeMinBottom, stopAtTopPadding)
}

internal fun computeCenteredScrollOffsetPx(
    itemHeightPx: Int,
    visibleStreamHeightPx: Int,
    topContentPaddingPx: Int,
    centerBias: Float = 0.44f,
): Int {
    if (visibleStreamHeightPx <= 0) return 0
    val maxTopSoBottomFits = (visibleStreamHeightPx - itemHeightPx - topContentPaddingPx - 8)
        .coerceAtLeast(0)
    val centeredTop = (visibleStreamHeightPx * centerBias - itemHeightPx * 0.5f - topContentPaddingPx)
        .toInt()
        .coerceAtLeast(0)
    val desiredTopInViewport = minOf(centeredTop, maxTopSoBottomFits)
    return -desiredTopInViewport
}

internal fun computeKeepInViewScrollDeltaPx(
    cardTopY: Int,
    cardBottomY: Int,
    sentenceTopY: Int,
    sentenceBottomY: Int,
    wordTopY: Int,
    wordBottomY: Int,
    viewportTopY: Int,
    viewportBottomY: Int,
    deadzonePx: Int = 0,
): Int {
    val viewportHeight = viewportBottomY - viewportTopY
    if (viewportHeight <= 0) return 0
    val safeDeadzone = deadzonePx.coerceAtLeast(0)
    val sentenceHeight = (sentenceBottomY - sentenceTopY).coerceAtLeast(0)

    if (sentenceHeight <= viewportHeight) {
        if (sentenceTopY >= viewportTopY - safeDeadzone && sentenceBottomY <= viewportBottomY + safeDeadzone) {
            return 0
        }
        val viewportCenter = (viewportTopY + viewportBottomY) / 2
        val sentenceCenter = (sentenceTopY + sentenceBottomY) / 2
        if (sentenceBottomY > viewportBottomY + safeDeadzone) {
            val minDown = sentenceBottomY - viewportBottomY
            val maxDown = (sentenceTopY - viewportTopY).coerceAtLeast(minDown)
            val cardBottomDown = cardBottomY - viewportBottomY
            val upperBound = maxOf(minDown, minOf(maxDown, cardBottomDown))
            val centerDown = sentenceCenter - viewportCenter
            return centerDown.coerceIn(minDown, upperBound)
        }
        val minUp = sentenceTopY - viewportTopY
        val maxUp = (sentenceBottomY - viewportBottomY).coerceAtMost(minUp)
        val cardTopUp = cardTopY - viewportTopY
        val lowerBound = minOf(minUp, maxOf(maxUp, cardTopUp))
        val centerUp = sentenceCenter - viewportCenter
        return centerUp.coerceIn(lowerBound, minUp)
    }

    // Sentence itself is taller than the visible viewport: keep the highlighted word's line in view
    // anchored in the upper third so upcoming lines stay visible below.
    if (wordTopY >= viewportTopY - safeDeadzone && wordBottomY <= viewportBottomY + safeDeadzone) {
        return 0
    }
    val anchorY = viewportTopY + (viewportHeight * 0.28f).roundToInt()
    if (wordBottomY > viewportBottomY + safeDeadzone) {
        val minDown = wordBottomY - viewportBottomY
        val maxDown = (wordTopY - viewportTopY).coerceAtLeast(minDown)
        val cardBottomDown = cardBottomY - viewportBottomY
        val upperBound = maxOf(minDown, minOf(maxDown, cardBottomDown))
        val targetDown = wordTopY - anchorY
        return targetDown.coerceIn(minDown, upperBound)
    }
    val minUp = wordTopY - viewportTopY
    val maxUp = (wordBottomY - viewportBottomY).coerceAtMost(minUp)
    val cardTopUp = cardTopY - viewportTopY
    val lowerBound = minOf(minUp, maxOf(maxUp, cardTopUp))
    val targetUp = wordTopY - anchorY
    return targetUp.coerceIn(lowerBound, minUp)
}

internal suspend fun LazyListState.animateScrollToCenteredItem(
    idx: Int,
    visibleStreamHeightPx: Int,
    topContentPaddingPx: Int,
    centerBias: Float = 0.44f,
) {
    if (idx < 0) return
    if (layoutInfo.totalItemsCount <= idx) {
        withTimeoutOrNull(1_500L) {
            snapshotFlow { layoutInfo.totalItemsCount }.first { it > idx }
        }
    }
    withFrameNanos { }
    withFrameNanos { }
    if (idx >= layoutInfo.totalItemsCount) return

    val visibleItem = layoutInfo.visibleItemsInfo.firstOrNull { it.index == idx }
    val estimatedItemHeightPx = visibleItem?.size
        ?: layoutInfo.visibleItemsInfo
            .takeIf { it.isNotEmpty() }
            ?.let { items -> items.sumOf { it.size } / items.size }
        ?: (visibleStreamHeightPx * 0.30f).toInt()

    val scrollOffset = computeCenteredScrollOffsetPx(
        itemHeightPx = estimatedItemHeightPx,
        visibleStreamHeightPx = visibleStreamHeightPx,
        topContentPaddingPx = topContentPaddingPx,
        centerBias = centerBias,
    )
    animateScrollToItem(index = idx, scrollOffset = scrollOffset)

    // If the item was estimated off-screen, resized on becoming active, or expanded trailing
    // padding once the last item was measured, refine once layout settles.
    withFrameNanos { }
    withFrameNanos { }
    val measuredItem = layoutInfo.visibleItemsInfo.firstOrNull { it.index == idx } ?: return
    val refinedScrollOffset = computeCenteredScrollOffsetPx(
        itemHeightPx = measuredItem.size,
        visibleStreamHeightPx = visibleStreamHeightPx,
        topContentPaddingPx = topContentPaddingPx,
        centerBias = centerBias,
    )
    val desiredItemOffset = -refinedScrollOffset
    val needsDown = measuredItem.offset > desiredItemOffset + 12 && canScrollForward
    val needsUp = measuredItem.offset < desiredItemOffset - 12 && canScrollBackward
    if (abs(refinedScrollOffset - scrollOffset) > 12 || needsDown || needsUp) {
        animateScrollToItem(index = idx, scrollOffset = refinedScrollOffset)
    }
}

internal fun formatDurationSec(
    totalSec: Long,
    language: AppLanguage = AppLanguage.ENGLISH,
): String {
    val sec = totalSec.coerceAtLeast(0L)
    val mUnit = if (language == AppLanguage.IRISH) "n" else "m"
    return if (sec >= 60L) {
        val m = sec / 60L
        val s = sec % 60L
        if (s == 0L) "${m}$mUnit" else "${m}$mUnit ${s}s"
    } else {
        "${sec}s"
    }
}

internal fun formatPlaybackSpeed(speed: Float): String {
    return if (abs(speed - 1.0f) < 0.01f) {
        "1.0x"
    } else {
        String.format(Locale.US, "%.2fx", speed)
    }
}
