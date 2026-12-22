package com.cloisgaeilge.radio.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Tune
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import com.cloisgaeilge.radio.BuildConfig
import com.cloisgaeilge.radio.R
import com.cloisgaeilge.radio.data.AbairQuota
import com.cloisgaeilge.radio.data.InspectedWord
import com.cloisgaeilge.radio.data.computeWordTimings
import com.cloisgaeilge.radio.player.AudioLevelSource
import com.cloisgaeilge.radio.player.AudioLevels
import com.cloisgaeilge.radio.player.PlayerSnapshot
import com.cloisgaeilge.radio.player.RnagHlsPlayer
import com.cloisgaeilge.radio.ui.theme.AppThemeMode
import com.cloisgaeilge.radio.ui.theme.CloisFonts
import com.cloisgaeilge.radio.ui.theme.CloisTheme
import java.text.NumberFormat
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

private val LocalAudioLevelSource = staticCompositionLocalOf<AudioLevelSource?> { null }

@Composable
fun MainScreen(
    viewModel: RadioViewModel,
    onPlaybackStarted: () -> Unit = {},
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
                if (!state.player.playWhenReady) onPlaybackStarted()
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
    onRefreshQuota: () -> Unit,
) {
    val colors = CloisTheme.colors
    val listState = rememberLazyListState()
    val scrolledMusicKeys = remember { mutableSetOf<String>() }
    var lastAutoScrolledCardWasMusic by remember { mutableStateOf(false) }
    var jumpToLiveScrollTick by remember { mutableIntStateOf(0) }
    var followLatestAfterJump by remember { mutableStateOf(false) }
    var streamContainerHeightPx by remember { mutableIntStateOf(0) }
    val density = LocalDensity.current

    val isIdleEmpty = !state.isSessionActive &&
        state.cards.isEmpty() &&
        state.adCards.isEmpty() &&
        !state.player.isPlaying &&
        !state.player.isBuffering &&
        !state.player.hasBufferedAudio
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
    val transportReserveDp = 124.dp
    val streamTopPaddingDp = 10.dp
    val visibleStreamHeightPx = (streamContainerHeightPx - with(density) { transportReserveDp.roundToPx() })
        .coerceAtLeast(0)
    val streamTopPaddingPx = with(density) { streamTopPaddingDp.roundToPx() }

    // Auto-scroll to active card centered in the rolling viewport; scroll to a music section
    // whenever playback enters it from speech (including replays), while staying put during
    // ongoing music so users can browse earlier cards undisturbed.
    LaunchedEffect(displayedActiveCardKey, showEmptyCenter) {
        if (showEmptyCenter) {
            scrolledMusicKeys.clear()
            lastAutoScrolledCardWasMusic = false
            return@LaunchedEffect
        }
        val key = displayedActiveCardKey ?: return@LaunchedEffect
        val idx = displayedCards.indexOfFirst { it.key == key }
        if (idx < 0) return@LaunchedEffect
        val card = displayedCards[idx]
        if (!card.isMusicGroup) {
            scrolledMusicKeys.clear()
            lastAutoScrolledCardWasMusic = false
        } else if (!followLatestAfterJump) {
            if (scrolledMusicKeys.contains(key) || lastAutoScrolledCardWasMusic) {
                scrolledMusicKeys.add(key)
                lastAutoScrolledCardWasMusic = true
                return@LaunchedEffect
            }
            scrolledMusicKeys.add(key)
            lastAutoScrolledCardWasMusic = true
        } else {
            scrolledMusicKeys.add(key)
            lastAutoScrolledCardWasMusic = true
        }
        followLatestAfterJump = false
        listState.animateScrollToCenteredItem(
            idx = idx,
            visibleStreamHeightPx = visibleStreamHeightPx,
            topContentPaddingPx = streamTopPaddingPx,
        )
    }

    // Explicit Go Live tap: immediately scroll to active card or very end of transcript
    LaunchedEffect(jumpToLiveScrollTick) {
        if (jumpToLiveScrollTick == 0 || showEmptyCenter) return@LaunchedEffect
        scrolledMusicKeys.clear()
        lastAutoScrolledCardWasMusic = false
        followLatestAfterJump = true
        if (state.cards.isNotEmpty()) {
            val activeIdx = state.activeCardKey?.let { k -> state.cards.indexOfFirst { it.key == k } } ?: -1
            val targetIdx = if (activeIdx >= 0) activeIdx else state.cards.lastIndex
            listState.animateScrollToCenteredItem(
                idx = targetIdx,
                visibleStreamHeightPx = visibleStreamHeightPx,
                topContentPaddingPx = streamTopPaddingPx,
            )
        }
    }

    // Follow newly appended trailing cards (e.g. gap or first post-pause live card) after Go Live
    LaunchedEffect(state.cards.lastOrNull()?.key, showEmptyCenter) {
        if (!showEmptyCenter && followLatestAfterJump && state.cards.isNotEmpty()) {
            val activeIdx = state.activeCardKey?.let { k -> state.cards.indexOfFirst { it.key == k } } ?: -1
            val targetIdx = if (activeIdx >= 0) activeIdx else state.cards.lastIndex
            listState.animateScrollToCenteredItem(
                idx = targetIdx,
                visibleStreamHeightPx = visibleStreamHeightPx,
                topContentPaddingPx = streamTopPaddingPx,
            )
        }
    }

    val isQuotaExhausted = state.abairQuota?.isExhausted == true
    LaunchedEffect(isQuotaExhausted, showEmptyCenter) {
        if (isQuotaExhausted && !showEmptyCenter) {
            listState.animateScrollToCenteredItem(
                idx = state.cards.size,
                visibleStreamHeightPx = visibleStreamHeightPx,
                topContentPaddingPx = streamTopPaddingPx,
            )
        }
    }

    val hasError = state.feedError != null || state.player.errorMessage != null

    Scaffold(
        containerColor = colors.surface,
        topBar = {
            BrandHeader(
                isLowQuota = state.abairQuota?.isLow == true,
                hasError = hasError,
                onOpenSettings = onOpenSettings,
            )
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
                    onListenLive = onTogglePlay,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 16.dp),
                ) {
                    Spacer(Modifier.height(2.dp))
                    StationHeroStrip(station = state.station)

                    if (hasError) {
                        Spacer(Modifier.height(10.dp))
                        FeedErrorBanner(
                            title = when {
                                state.player.errorMessage != null -> "Audio stream interrupted"
                                !state.feedError.isNullOrBlank() -> state.feedError
                                else -> "Subtitle feed unavailable"
                            },
                            subtitle = when {
                                state.player.errorMessage != null -> state.player.errorMessage
                                else -> "Live radio continues; tap Retry to reconnect subtitles."
                            },
                            onRetry = onRetryFeed,
                        )
                    } else if (!showEmptyCenter && state.isWakingServer && !isQuotaExhausted) {
                        Spacer(Modifier.height(10.dp))
                        WakingStatusStrip(
                            text = state.feedStatus.ifBlank { "Waking subtitle server..." },
                        )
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
                            transportReserveDp = transportReserveDp,
                            visibleStreamHeightPx = visibleStreamHeightPx,
                            onContainerHeightChanged = { streamContainerHeightPx = it },
                            onCardTap = { card ->
                                followLatestAfterJump = false
                                onCardTap(card)
                            },
                            onCardDoubleTap = { card ->
                                followLatestAfterJump = false
                                onCardDoubleTap(card)
                            },
                            onWordClick = onWordClick,
                            onPhraseNoteClick = onPhraseNoteClick,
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
                        onBack10()
                    },
                    onScrubBehindSec = { sec ->
                        followLatestAfterJump = sec <= 1
                        onScrubBehindSec(sec)
                        if (sec <= 1) jumpToLiveScrollTick++
                    },
                    onJumpLive = {
                        onJumpLive()
                        jumpToLiveScrollTick++
                    },
                    onCycleSpeed = onCycleSpeed,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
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
    if (colors.isDark) {
        Image(
            painter = painterResource(id = R.drawable.art_emblem_dark),
            contentDescription = "Clois Gaeilge acoustic emblem",
            contentScale = ContentScale.Crop,
            modifier = modifier
                .size(size)
                .clip(CircleShape)
                .border(1.dp, colors.outlineVariant.copy(alpha = 0.5f), CircleShape),
        )
    } else {
        Image(
            painter = painterResource(id = R.drawable.art_emblem_light),
            contentDescription = "Clois Gaeilge acoustic emblem",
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
private fun musicHarpRes(): Int =
    if (CloisTheme.colors.isDark) R.drawable.art_music_harp_dark else R.drawable.art_music_harp_light

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LongHoldTooltip(
    text: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colors = CloisTheme.colors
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
        modifier = modifier,
        content = content,
    )
}

@Composable
private fun BrandHeader(
    isLowQuota: Boolean,
    hasError: Boolean,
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
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AcousticEmblem(size = 40.dp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Clois\u00A0Gaeilge, Feic\u00A0Gaeilge",
                    fontFamily = CloisFonts.Newsreader,
                    fontSize = 19.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = 23.sp,
                    letterSpacing = (-0.2).sp,
                    color = colors.onSurface,
                )
                Text(
                    text = "Hear Irish, See Irish",
                    fontFamily = CloisFonts.RedHatDisplay,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    lineHeight = 16.sp,
                    letterSpacing = 0.15.sp,
                    color = colors.onSurfaceVariant,
                )
            }
            LongHoldTooltip(
                text = when {
                    hasError -> "Settings · Feed issue"
                    isLowQuota -> "Settings · Daily subtitle quota low"
                    else -> "Settings, theme & daily quota"
                },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Surface(
                        color = colors.surfaceContainerLow,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, colors.outlineVariant),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .size(48.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onOpenSettings),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Tune,
                                contentDescription = if (isLowQuota) "Settings (low or exhausted token quota)" else "Open settings",
                                tint = colors.onSurface,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                    if (hasError || isLowQuota) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = (-6).dp, y = 6.dp)
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (hasError) colors.error else colors.secondary),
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
                imageVector = Icons.Outlined.Info,
                contentDescription = "Station disclaimer",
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
                        text = "Clois Gaeilge, Feic Gaeilge is not affiliated with or endorsed by RTÉ or Raidió na Gaeltachta. Audio streams directly from RTÉ’s public broadcast.",
                        fontFamily = CloisFonts.RedHatDisplay,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = colors.inverseOnSurface.copy(alpha = 0.9f),
                    )
                    Text(
                        text = "Live Irish transcription is powered by Abair.ie, hosted by Trinity College Dublin. As subtitles are generated automatically from live radio, occasional inaccuracies may occur.",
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
                imageVector = Icons.Rounded.CloudOff,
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
                    text = "Retry",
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

@Composable
private fun WakingStatusStrip(text: String) {
    val colors = CloisTheme.colors
    Surface(
        color = colors.surfaceContainerLow,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, colors.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(14.dp),
                strokeWidth = 1.8.dp,
                color = colors.primary,
            )
            Text(
                text = text,
                fontFamily = CloisFonts.RedHatDisplay,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun IdleHeroStage(
    attribution: String,
    errorMessage: String?,
    onListenLive: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = CloisTheme.colors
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
    val resolvedAttribution = remember(attribution) {
        attribution
            .ifBlank { "Irish ASR powered by ABAIR · Trinity College Dublin" }
            .replace("(abair.ie, Trinity College Dublin)", "· Trinity College Dublin")
            .trim()
    }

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
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Surface(
                    color = colors.elevatedCard,
                    shape = RoundedCornerShape(24.dp),
                    border = BorderStroke(1.dp, colors.outlineVariant),
                    shadowElevation = if (colors.isDark) 0.dp else 2.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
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
                                    if (colors.isDark) {
                                        Image(
                                            painter = painterResource(id = R.drawable.art_emblem_dark),
                                            contentDescription = "Acoustic Celtic emblem",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier
                                                .size(82.dp)
                                                .clip(CircleShape),
                                        )
                                    } else {
                                        Image(
                                            painter = painterResource(id = R.drawable.art_emblem_light),
                                            contentDescription = "Acoustic Celtic emblem",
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
                            val welcomeHeading = remember {
                                buildAnnotatedString {
                                    append("Fáilte go Raidió na Gaeltachta\u00A0")
                                    appendInlineContent("stationInfo", "[info]")
                                }
                            }
                            val welcomeInlineContent = remember(colors, showStationDisclaimer) {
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
                                                imageVector = Icons.Outlined.Info,
                                                contentDescription = "Station disclaimer",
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
                                text = "Tune in to live Irish radio with real-time Irish subtitles, English translations, and instant word help.",
                                fontFamily = CloisFonts.RedHatDisplay,
                                fontSize = 14.5.sp,
                                lineHeight = 21.5.sp,
                                color = colors.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )

                            Spacer(Modifier.height(8.dp))

                            LongHoldTooltip(text = "Stream RTÉ Raidió na Gaeltachta live") {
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
                                        imageVector = Icons.Default.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(22.dp),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Text(
                                        text = "Listen Live",
                                        fontFamily = CloisFonts.RedHatDisplay,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }

                            if (!errorMessage.isNullOrBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = errorMessage,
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

            AttributionWithAsrTooltip(
                attribution = resolvedAttribution,
                isTooltipOpen = showAsrTooltip,
                onToggleTooltip = { showAsrTooltip = !showAsrTooltip },
                onAsrCenterLocatedInRoot = { xInRootPx ->
                    asrCenterXInRootPx = xInRootPx
                },
                modifier = Modifier
                    .onSizeChanged { footerHeightPx = it.height }
                    .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 10.dp),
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

        AnimatedVisibility(
            visible = showAsrTooltip,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(bottom = with(density) { (footerHeightPx.toDp() + 2.dp).coerceAtLeast(38.dp) }),
        ) {
            val tooltipWidthPx = with(density) { 248.dp.roundToPx() }
            val sideMarginPx = with(density) { 16.dp.roundToPx() }
            val fallbackAnchorX = if (stageWidthPx > 0) stageWidthPx * 0.35f else tooltipWidthPx * 0.35f
            val anchorX = if (asrCenterXInRootPx > 0f) {
                asrCenterXInRootPx - stageLeftInRootPx
            } else {
                fallbackAnchorX
            }
            val maxX = (stageWidthPx - tooltipWidthPx - sideMarginPx).coerceAtLeast(sideMarginPx)
            val popupX = (anchorX - tooltipWidthPx * 0.35f).toInt().coerceIn(sideMarginPx, maxX)
            val arrowCenterPx = (anchorX - popupX)
                .coerceIn(tooltipWidthPx * 0.12f, tooltipWidthPx * 0.88f)

            Column(
                modifier = Modifier
                    .offset { IntOffset(x = popupX, y = 0) }
                    .width(248.dp)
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
                    Text(
                        text = buildAnnotatedString {
                            withStyle(
                                SpanStyle(
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.inverseOnSurface,
                                ),
                            ) {
                                append("Automatic Speech Recognition")
                            }
                            append(" — live Irish speech-to-text transcription.")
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
    modifier: Modifier = Modifier,
) {
    val colors = CloisTheme.colors
    val asrIndex = remember(attribution) { attribution.indexOf("ASR") }
    val mutedColor = colors.onSurfaceVariant.copy(alpha = 0.78f)

    if (asrIndex < 0) {
        Text(
            text = attribution,
            fontFamily = CloisFonts.RedHatDisplay,
            fontSize = 11.sp,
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
            .padding(vertical = 4.dp),
    ) {
        if (prefix.isNotEmpty()) {
            Text(
                text = prefix,
                fontFamily = CloisFonts.RedHatDisplay,
                fontSize = 11.sp,
                color = mutedColor,
                maxLines = 1,
                softWrap = false,
            )
        }
        Text(
            text = "ASR",
            fontFamily = CloisFonts.RedHatDisplay,
            fontSize = 11.sp,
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
                fontSize = 11.sp,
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
    modifier: Modifier = Modifier,
) {
    val colors = CloisTheme.colors
    val isSkippingPreRollAd = state.feedStatus.contains("pre-roll ad", ignoreCase = true)
    val isActiveSession = state.player.isPlaying || state.player.isBuffering || state.player.playWhenReady
    val (headlineGa, subtitleEn, progressPillText) = when {
        state.player.errorMessage != null ->
            Triple("Earráid sa sruth", state.player.errorMessage, null)
        state.player.isAdPlaying && isActiveSession -> {
            val en = when {
                state.isCachingPreRollAd ->
                    "Transcribing Irish ad for shared cache — subtitles appear shortly and load instantly next time."
                state.abairQuota?.isExhausted == true ->
                    "Ads on air — broadcast will return shortly."
                state.isWakingServer ->
                    "Ads on air — waking subtitle server from sleep (~10s)."
                state.didWakeColdServer ->
                    "Ads on air — server awake, subtitles ready when broadcast returns."
                else ->
                    "Ads on air — subtitles will appear once the broadcast returns."
            }
            val pill = when {
                state.isCachingPreRollAd -> "Transcribing Irish ad..."
                state.abairQuota?.isExhausted == true -> null
                state.isWakingServer -> "Waking subtitle server..."
                state.didWakeColdServer -> "Server awake · Waiting for broadcast"
                else -> "Ads on air · awaiting broadcast"
            }
            Triple("Fógraí ar an aer...", en, pill)
        }
        state.isWakingServer && isActiveSession && state.abairQuota?.isExhausted != true -> {
            val en = if (state.player.isPlaying) {
                "Waking subtitle server from sleep (~10s) — audio plays live while it starts."
            } else {
                "Connecting to Raidió na Gaeltachta & waking subtitle server (~10s)..."
            }
            Triple("Ag dúiseacht an fhreastalaí...", en, "Waking subtitle server...")
        }
        state.player.isPlaying -> {
            val isFeedDelayed = state.feedStatus.contains("spend cap", ignoreCase = true) ||
                state.feedStatus.contains("rate limit", ignoreCase = true)
            when {
                state.abairQuota?.isExhausted == true -> Triple(
                    "Sroicheadh teorainn laethúil na bhfotheideal",
                    "Daily subtitle quota reached. Audio plays live from RTÉ — subtitles resume automatically after Midnight UTC.",
                    null,
                )
                isFeedDelayed -> Triple(
                    "Ag éisteacht le Raidió na Gaeltachta...",
                    state.feedStatus,
                    null,
                )
                isSkippingPreRollAd -> Triple(
                    "Ag ullmhú na bhfotheideal...",
                    "Server awake — skipping RTÉ pre-roll ad before live subtitles.",
                    "Skipping pre-roll ad...",
                )
                state.didWakeColdServer -> Triple(
                    "Ag ullmhú na bhfotheideal...",
                    "Server awake — preparing first live subtitles...",
                    "Server awake · Preparing subtitles...",
                )
                else -> Triple(
                    "Ag ullmhú na bhfotheideal...",
                    "Listening live — first subtitles will appear shortly.",
                    "Preparing live subtitles...",
                )
            }
        }
        state.player.isBuffering -> {
            if (state.abairQuota?.isExhausted == true) {
                Triple(
                    "Ag ceangal le Raidió na Gaeltachta...",
                    "Connecting to live audio — daily subtitle quota reached (resets Midnight UTC).",
                    null,
                )
            } else {
                val pill = if (state.didWakeColdServer) "Server awake · Connecting..." else "Connecting to stream..."
                Triple(
                    "Ag ceangal le Raidió na Gaeltachta...",
                    "Connecting to Raidió na Gaeltachta — subtitles will appear shortly.",
                    pill,
                )
            }
        }
        else -> Triple("Ar sos", "Tap Play below to resume live Irish radio.", null)
    }

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            color = colors.elevatedCard,
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(1.dp, colors.outlineVariant),
            shadowElevation = if (colors.isDark) 0.dp else 2.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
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
                                contentDescription = "Listening emblem",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(68.dp)
                                    .clip(CircleShape),
                            )
                        } else {
                            Image(
                                painter = painterResource(id = R.drawable.art_emblem_light),
                                contentDescription = "Listening emblem",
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
                        text = subtitleEn,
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
                                imageVector = Icons.Default.GraphicEq,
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

@Composable
private fun AnimatedWaveformBars(
    animate: Boolean,
    muted: Boolean = false,
    calm: Boolean = false,
    barCount: Int = 4,
    maxHeight: Dp = 14.dp,
    barWidth: Dp = 3.dp,
) {
    val colors = CloisTheme.colors
    val context = LocalContext.current
    val audioSource = LocalAudioLevelSource.current
    val reducedMotion = remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) == 0f
        }.getOrDefault(false)
    }
    val shouldAnimate = animate && !muted && !reducedMotion
    val baseHeights = remember(barCount) {
        if (barCount == 5) floatArrayOf(0.42f, 0.78f, 1.0f, 0.65f, 0.42f)
        else floatArrayOf(0.57f, 1.0f, 0.43f, 0.86f)
    }
    val smoothedBars = remember(barCount) { FloatArray(barCount) { baseHeights[it] } }
    var frameTick by remember { mutableLongStateOf(0L) }

    LaunchedEffect(shouldAnimate, audioSource, barCount, calm) {
        if (!shouldAnimate) {
            for (i in 0 until barCount) smoothedBars[i] = baseHeights[i]
            frameTick++
            return@LaunchedEffect
        }
        var prevNanos = 0L
        var fallbackPhase = 0f
        while (true) {
            withFrameNanos { frameNanos ->
                val dt = if (prevNanos == 0L) 0.016f
                else ((frameNanos - prevNanos) / 1_000_000_000f).coerceIn(0.001f, 0.08f)
                prevNanos = frameNanos
                fallbackPhase = (fallbackPhase + dt * (if (calm) 2.4f else 5.0265f)) % 6.2831855f

                val sample = audioSource?.sampleLevels() ?: AudioLevels.SILENT
                val attack = 1f - exp(-dt * (if (calm) 7.5f else 36f))
                val release = 1f - exp(-dt * (if (calm) 4.5f else 14f))

                for (i in 0 until barCount) {
                    val target = if (sample.hasSignal) {
                        val band = if (barCount == 5) {
                            when (i) {
                                0 -> maxOf(sample.b0, sample.b1)
                                1 -> sample.b2
                                2 -> maxOf(sample.level, sample.b3)
                                3 -> sample.b4
                                else -> sample.b5
                            }
                        } else {
                            when (i) {
                                0 -> maxOf(sample.b0 * 0.75f, sample.b1)
                                1 -> sample.b2
                                2 -> sample.b3
                                else -> maxOf(sample.b4, sample.b5)
                            }
                        }
                        if (calm) {
                            (0.22f + 0.68f * band).coerceIn(0.22f, 0.90f)
                        } else {
                            (0.12f + 0.88f * band).coerceIn(0.12f, 1f)
                        }
                    } else {
                        val wave = 0.5f + 0.5f * kotlin.math.sin(fallbackPhase + i * 1.15f)
                        if (calm) {
                            (0.32f + 0.42f * (baseHeights[i] * 0.6f + wave * 0.4f)).coerceIn(0.28f, 0.78f)
                        } else {
                            (0.32f + 0.68f * (baseHeights[i] * 0.55f + wave * 0.45f)).coerceIn(0.28f, 1f)
                        }
                    }
                    val cur = smoothedBars[i]
                    val k = if (target > cur) attack else release
                    smoothedBars[i] = cur + (target - cur) * k
                }
                frameTick++
            }
        }
    }

    val spacing = when {
        barCount == 5 -> 4.dp
        calm -> 2.dp
        else -> 2.5.dp
    }
    val totalWidth = barWidth * barCount + spacing * (barCount - 1)
    val barColors = remember(colors, muted, barCount) {
        List(barCount) { i ->
            when {
                muted -> colors.onSurfaceVariant.copy(alpha = 0.50f)
                i == barCount / 2 -> colors.secondary
                i == 0 || i == barCount - 1 -> colors.primary.copy(alpha = if (barCount == 5) 0.50f else 0.85f)
                else -> colors.primary
            }
        }
    }

    Canvas(
        modifier = Modifier
            .width(totalWidth)
            .height(maxHeight),
    ) {
        @Suppress("UNUSED_VARIABLE")
        val tick = frameTick
        val barW = barWidth.toPx()
        val gap = spacing.toPx()
        val radius = CornerRadius(barW / 2f, barW / 2f)
        for (i in 0 until barCount) {
            val fraction = if (shouldAnimate) smoothedBars[i] else baseHeights[i]
            val barH = (size.height * fraction).coerceAtLeast(barW)
            val x = i * (barW + gap)
            drawRoundRect(
                color = barColors[i],
                topLeft = Offset(x, size.height - barH),
                size = Size(barW, barH),
                cornerRadius = radius,
            )
        }
    }
}

@Composable
private fun SubtitleEditorialStream(
    cards: List<DisplayCard>,
    activeCardKey: String?,
    syncedUtcMs: Long,
    englishMode: EnglishDisplayMode,
    wordHighlightingEnabled: Boolean,
    animateWaveforms: Boolean,
    gestureHintsEnabled: Boolean,
    player: PlayerSnapshot,
    isQuotaExhausted: Boolean,
    inspectedWord: InspectedWord?,
    inspectedCardKey: String?,
    listState: LazyListState,
    topContentPaddingDp: Dp,
    transportReserveDp: Dp,
    visibleStreamHeightPx: Int,
    onContainerHeightChanged: (Int) -> Unit,
    onCardTap: (DisplayCard) -> Unit,
    onCardDoubleTap: (DisplayCard) -> Unit,
    onWordClick: (DisplayCard, String) -> Unit,
    onPhraseNoteClick: (DisplayCard, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = CloisTheme.colors
    val density = LocalDensity.current
    val activeCardIndex = remember(cards, activeCardKey) {
        if (activeCardKey == null) -1 else cards.indexOfFirst { it.key == activeCardKey }
    }
    val extraCenterSlackDp = with(density) {
        (visibleStreamHeightPx * 0.42f).toDp().coerceAtLeast(130.dp)
    }
    val listBottomPaddingDp = transportReserveDp + extraCenterSlackDp

    val frontierUtcMs = remember(syncedUtcMs, player.bufferEndUtcMs, player.bufferStartUtcMs) {
        val bufFrontier = if (player.bufferEndUtcMs > 0L) {
            (player.bufferEndUtcMs - RnagHlsPlayer.DEFAULT_LIVE_OFFSET_MS)
                .coerceAtLeast(player.bufferStartUtcMs)
        } else {
            0L
        }
        maxOf(syncedUtcMs, bufFrontier)
    }

    Box(
        modifier = modifier
            .onSizeChanged { onContainerHeightChanged(it.height) },
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = topContentPaddingDp,
                bottom = listBottomPaddingDp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            itemsIndexed(items = cards, key = { _, card -> card.key }) { index, card ->
                val isActive = card.key == activeCardKey
                val isNewestMusic = card.isMusicGroup && index == cards.lastIndex
                val startCutFadeProgress = if (
                    !isActive &&
                    !card.isPreRollAd &&
                    frontierUtcMs > 0L &&
                    (activeCardIndex < 0 || index < activeCardIndex)
                ) {
                    val seg = card.primarySegment
                    val speechStart = seg.speechStartUtcMs.coerceIn(card.startUtcMs, card.endUtcMs)
                    val speechEnd = seg.speechEndUtcMs.coerceIn(speechStart, card.endUtcMs)
                    val hasSpeechSpan = !card.isMusicGroup && !card.isAd && (speechEnd - speechStart >= 400L)
                    val effectiveStart = if (hasSpeechSpan) speechStart else card.startUtcMs
                    val effectiveEnd = if (hasSpeechSpan) speechEnd else card.endUtcMs
                    val rollingEvictionUtcMs = frontierUtcMs - ROLLING_BUFFER_WINDOW_MS
                    val remainingRollingMs = effectiveEnd - rollingEvictionUtcMs
                    val remainingAudioMs = if (player.bufferStartUtcMs > 0L) {
                        if (card.isMusicGroup || card.isAd) {
                            card.endUtcMs - player.bufferStartUtcMs
                        } else {
                            effectiveStart - player.bufferStartUtcMs
                        }
                    } else {
                        Long.MAX_VALUE
                    }
                    val remainingBeforeCutMs = minOf(remainingRollingMs, remainingAudioMs)
                    (1f - (remainingBeforeCutMs.toFloat() / START_CUT_FADE_WINDOW_MS.toFloat()))
                        .coerceIn(0f, 1f)
                } else {
                    0f
                }

                val cardInspectedWord = if (inspectedCardKey == card.key) inspectedWord else null
                EditorialSubtitleCard(
                    card = card,
                    isActive = isActive,
                    showExpandedMusicArtwork = isActive || isNewestMusic,
                    isPlaying = player.isPlaying,
                    startCutFadeProgress = startCutFadeProgress,
                    syncedUtcMs = if (wordHighlightingEnabled && isActive) syncedUtcMs else 0L,
                    englishMode = englishMode,
                    wordHighlightingEnabled = wordHighlightingEnabled,
                    animateWaveforms = animateWaveforms,
                    gestureHintsEnabled = gestureHintsEnabled,
                    inspectedWord = cardInspectedWord,
                    onCardTap = { onCardTap(card) },
                    onCardDoubleTap = { onCardDoubleTap(card) },
                    onWordClick = { word -> onWordClick(card, word) },
                    onPhraseNoteClick = { note -> onPhraseNoteClick(card, note) },
                )
            }
            if (isQuotaExhausted) {
                item(key = "quota_exhausted") {
                    QuotaExhaustedCard()
                }
            }
        }

        // Subtle top fade so scrolled cards tuck smoothly beneath the Station Hero Strip
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(topContentPaddingDp + 8.dp)
                .background(
                    Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to colors.surface,
                            0.55f to colors.surface.copy(alpha = 0.72f),
                            1.0f to Color.Transparent,
                        ),
                    ),
                ),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun EditorialSubtitleCard(
    card: DisplayCard,
    isActive: Boolean,
    showExpandedMusicArtwork: Boolean,
    isPlaying: Boolean,
    startCutFadeProgress: Float,
    syncedUtcMs: Long,
    englishMode: EnglishDisplayMode,
    wordHighlightingEnabled: Boolean,
    animateWaveforms: Boolean,
    gestureHintsEnabled: Boolean,
    inspectedWord: InspectedWord?,
    onCardTap: () -> Unit,
    onCardDoubleTap: () -> Unit,
    onWordClick: (String) -> Unit,
    onPhraseNoteClick: (String) -> Unit,
) {
    val colors = CloisTheme.colors
    val clampedFade = startCutFadeProgress.coerceIn(0f, 1f)
    val targetAlpha = if (isActive || inspectedWord != null) {
        1.0f
    } else {
        0.90f - (0.45f * clampedFade)
    }
    val targetScale = if (isActive) 1.0f else 1.0f - (0.025f * clampedFade)
    val animatedAlpha by animateFloatAsState(
        targetValue = targetAlpha,
        animationSpec = tween(durationMillis = 260),
        label = "cardAlpha",
    )
    val animatedScale by animateFloatAsState(
        targetValue = targetScale,
        animationSpec = tween(durationMillis = 260),
        label = "cardScale",
    )
    val depthModifier = Modifier.graphicsLayer {
        alpha = animatedAlpha
        scaleX = animatedScale
        scaleY = animatedScale
        transformOrigin = TransformOrigin(0.5f, 0.5f)
    }

    if (card.isMissedGap) {
        MissedAudioEditorialCard(
            card = card,
            englishMode = englishMode,
            modifier = depthModifier,
        )
        return
    }

    if (card.isMusicGroup) {
        MusicBreakEditorialCard(
            card = card,
            isActive = isActive,
            isPlaying = isPlaying,
            animateWaveforms = animateWaveforms,
            showExpandedArtwork = showExpandedMusicArtwork,
            onCardTap = onCardTap,
            onCardDoubleTap = onCardDoubleTap,
            modifier = depthModifier,
        )
        return
    }

    val cardBg by animateColorAsState(
        targetValue = if (isActive) colors.elevatedCard else colors.surfaceContainerLow,
        animationSpec = tween(durationMillis = 220),
        label = "cardBg",
    )
    val cardBorder by animateColorAsState(
        targetValue = if (isActive) {
            colors.primary.copy(alpha = if (colors.isDark) 0.42f else 0.28f)
        } else {
            colors.outlineVariant
        },
        animationSpec = tween(durationMillis = 220),
        label = "cardBorder",
    )
    val cardShadow by animateDpAsState(
        targetValue = if (isActive && !colors.isDark) 2.5.dp else 0.dp,
        animationSpec = tween(durationMillis = 220),
        label = "cardShadow",
    )

    val timeLabel = remember(card.startUtcMs, card.isPreRollAd) {
        if (card.isPreRollAd) formatAdOffsetTime(card.startUtcMs) else formatBroadcastTime(card.startUtcMs)
    }
    val metaPrefix = when {
        card.isPreRollAd -> timeLabel
        card.primarySegment.id > 0 -> "#${card.primarySegment.id} · $timeLabel"
        else -> timeLabel
    }

    Surface(
        color = cardBg,
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, cardBorder),
        shadowElevation = cardShadow,
        modifier = Modifier
            .fillMaxWidth()
            .then(depthModifier)
            .clip(RoundedCornerShape(24.dp))
            .combinedClickable(
                onClick = onCardTap,
                onDoubleClick = onCardDoubleTap,
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    horizontal = if (isActive) 20.dp else 16.dp,
                    vertical = if (isActive) 18.dp else 14.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(if (isActive) 14.dp else 10.dp),
        ) {
            // Card Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = metaPrefix,
                        fontFamily = CloisFonts.RedditMono,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (isActive) colors.primary else colors.onSurfaceVariant,
                    )
                    AnimatedWaveformBars(
                        animate = animateWaveforms && isActive && isPlaying,
                        muted = !isActive,
                        calm = !card.isAd,
                        barCount = 4,
                        maxHeight = if (card.isAd) 16.dp else 12.dp,
                        barWidth = if (card.isAd) 2.4.dp else 2.dp,
                    )
                    if (card.isAd) {
                        Surface(
                            color = colors.idiomChipBg,
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(1.dp, colors.idiomChipBorder),
                        ) {
                            Text(
                                text = "Fógra · Ad",
                                fontFamily = CloisFonts.RedHatDisplay,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                }

                if (gestureHintsEnabled) {
                    if (isActive) {
                        val activeHint = if (card.primarySegment.id > 0 && card.primarySegment.id % 4 == 0) {
                            "Double-tap to replay"
                        } else {
                            "Tap any word"
                        }
                        Text(
                            text = activeHint,
                            fontFamily = CloisFonts.RedHatDisplay,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.onSurfaceVariant,
                        )
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.Replay,
                                contentDescription = null,
                                tint = colors.primary,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = "Replay line",
                                fontFamily = CloisFonts.RedHatDisplay,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.primary,
                            )
                        }
                    }
                }
            }

            // Kinetic Irish Transcript (uniform weight & horizontal padding — zero line-wrap jitter)
            val timings = remember(card.primarySegment) { computeWordTimings(card.primarySegment) }
            val fontSizeSp = if (isActive) 19.5.sp else 16.sp
            val lineHeightSp = if (isActive) 26.sp else 23.sp
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(1.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                timings.forEachIndexed { wordIndex, wt ->
                    val isLeadInFirstWord = wordIndex == 0 &&
                        wt.startUtcMs <= card.startUtcMs + 100L &&
                        syncedUtcMs >= card.startUtcMs - 400L &&
                        syncedUtcMs < wt.startUtcMs
                    val isCurrentWord = wordHighlightingEnabled && isActive && (
                        (syncedUtcMs >= wt.startUtcMs && syncedUtcMs <= wt.endUtcMs) ||
                            isLeadInFirstWord
                        )
                    val isSelectedWord = inspectedWord != null &&
                        wt.token.contains(inspectedWord.surface, ignoreCase = true)
                    val wordBg by animateColorAsState(
                        targetValue = when {
                            isCurrentWord -> colors.wordActiveBg
                            isSelectedWord -> colors.idiomChipBg
                            else -> Color.Transparent
                        },
                        animationSpec = tween(durationMillis = 120),
                        label = "wordSyncBg",
                    )
                    val wordColor by animateColorAsState(
                        targetValue = when {
                            isCurrentWord -> colors.wordActiveText
                            isSelectedWord -> colors.onSecondaryContainer
                            isActive -> colors.onSurface
                            else -> colors.onSurfaceVariant
                        },
                        animationSpec = tween(durationMillis = 120),
                        label = "wordSyncText",
                    )
                    Text(
                        text = wt.token,
                        fontFamily = CloisFonts.Newsreader,
                        fontSize = fontSizeSp,
                        fontWeight = FontWeight.Medium,
                        lineHeight = lineHeightSp,
                        color = wordColor,
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(wordBg)
                            .clickable { onWordClick(wt.token) }
                            .padding(horizontal = 3.dp),
                    )
                }
            }

            // English Translation Block
            if (englishMode != EnglishDisplayMode.HIDE && card.primarySegment.en.isNotBlank()) {
                var revealBlurred by remember(card.key) { mutableStateOf(false) }
                val isBlurredNow = englishMode == EnglishDisplayMode.BLUR && !revealBlurred
                val blurRadius by animateDpAsState(
                    targetValue = if (isBlurredNow) 6.dp else 0.dp,
                    animationSpec = tween(durationMillis = 180),
                    label = "enBlurRadius",
                )
                val fallbackBlurAlpha by animateFloatAsState(
                    targetValue = if (isBlurredNow) 0.14f else 1f,
                    animationSpec = tween(durationMillis = 180),
                    label = "enBlurAlpha",
                )
                val blurModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    if (blurRadius > 0.dp) Modifier.blur(blurRadius) else Modifier
                } else {
                    Modifier.alpha(fallbackBlurAlpha)
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (englishMode == EnglishDisplayMode.BLUR) {
                                Modifier.clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) { revealBlurred = !revealBlurred }
                            } else {
                                Modifier
                            },
                        ),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    HorizontalDivider(
                        thickness = 1.dp,
                        color = colors.outlineVariant.copy(alpha = if (isActive) 0.72f else 0.45f),
                    )
                    Text(
                        text = card.primarySegment.en,
                        fontFamily = CloisFonts.RedHatDisplay,
                        fontSize = if (isActive) 15.sp else 13.5.sp,
                        lineHeight = if (isActive) 22.sp else 19.5.sp,
                        color = if (isActive) colors.onSurfaceVariant else colors.onSurfaceVariant.copy(alpha = 0.85f),
                        modifier = blurModifier,
                    )
                }
            }

            // Idiom & Phrase Callout Chips
            if (card.primarySegment.notes.isNotEmpty() && isActive) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    card.primarySegment.notes.forEach { note ->
                        Surface(
                            color = colors.idiomChipBg,
                            shape = RoundedCornerShape(16.dp),
                            border = BorderStroke(1.dp, colors.idiomChipBorder),
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .clickable { onPhraseNoteClick(note) },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Lightbulb,
                                    contentDescription = null,
                                    tint = colors.secondary,
                                    modifier = Modifier.size(15.dp),
                                )
                                Text(
                                    text = note,
                                    fontFamily = CloisFonts.RedHatDisplay,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    lineHeight = 17.sp,
                                    color = colors.onSecondaryContainer,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WordInspectorSheetContent(
    word: InspectedWord,
    onDismiss: () -> Unit,
) {
    val colors = CloisTheme.colors
    val context = LocalContext.current
    val dictForm = word.effectiveDictionaryForm
    val showBase = !dictForm.equals(word.surface, ignoreCase = true)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header: Word + Base Form + POS + Close
        val noFontPad = remember { PlatformTextStyle(includeFontPadding = false) }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            FlowRow(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    contentAlignment = Alignment.CenterStart,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 36.dp)
                        .align(Alignment.CenterVertically),
                ) {
                    Text(
                        text = word.surface,
                        style = TextStyle(
                            fontFamily = CloisFonts.Newsreader,
                            fontSize = 24.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 28.sp,
                            color = colors.primary,
                            platformStyle = noFontPad,
                        ),
                    )
                }
                if (showBase) {
                    Surface(
                        color = colors.surfaceContainerLow,
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, colors.outlineVariant),
                        modifier = Modifier.align(Alignment.CenterVertically),
                    ) {
                        Text(
                            text = "Base: $dictForm",
                            style = TextStyle(
                                fontFamily = CloisFonts.RedditMono,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.onSurfaceVariant,
                                platformStyle = noFontPad,
                            ),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
                word.partOfSpeech?.takeIf { it.isNotBlank() }?.let { pos ->
                    Surface(
                        color = colors.idiomChipBg,
                        shape = RoundedCornerShape(999.dp),
                        border = BorderStroke(1.dp, colors.idiomChipBorder),
                        modifier = Modifier.align(Alignment.CenterVertically),
                    ) {
                        Text(
                            text = pos,
                            style = TextStyle(
                                fontFamily = CloisFonts.RedHatDisplay,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.onSecondaryContainer,
                                platformStyle = noFontPad,
                            ),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
            }
            Surface(
                color = colors.surfaceContainerLow,
                shape = CircleShape,
                border = BorderStroke(1.dp, colors.outlineVariant),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onDismiss),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close word definition",
                        tint = colors.onSurface,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        // Contextual English Translation Card
        Surface(
            color = colors.surfaceContainerLow,
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.dp, colors.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                when {
                    word.isLoadingTranslation -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            CircularProgressIndicator(
                                color = colors.primary,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = "Translating word...",
                                fontFamily = CloisFonts.RedHatDisplay,
                                fontSize = 14.5.sp,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                    !word.translation.isNullOrBlank() -> {
                        Text(
                            text = word.translation,
                            fontFamily = CloisFonts.RedHatDisplay,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 23.sp,
                            color = colors.onSurface,
                        )
                        word.usageNote?.takeIf { it.isNotBlank() }?.let { tip ->
                            Text(
                                text = tip,
                                fontFamily = CloisFonts.RedHatDisplay,
                                fontSize = 13.sp,
                                lineHeight = 18.5.sp,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                    else -> {
                        Text(
                            text = word.translationError ?: "Tap Teanglann or Foclóir below for full definition",
                            fontFamily = CloisFonts.RedHatDisplay,
                            fontSize = 13.5.sp,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }

                word.mutationNote?.let { note ->
                    Text(
                        text = note,
                        fontFamily = CloisFonts.RedHatDisplay,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.primary,
                    )
                }
            }
        }

        // Dictionary Links Row
        val openUrl: (String) -> Unit = { url ->
            runCatching {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            }.onFailure {
                Toast.makeText(context, "No browser app found to open dictionary link", Toast.LENGTH_SHORT).show()
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DictionaryLinkChip(
                label = "Teanglann",
                onClick = { openUrl(word.teanglannUrl) },
                modifier = Modifier.weight(1f),
            )
            DictionaryLinkChip(
                label = "Foclóir",
                onClick = { openUrl(word.focloirUrl) },
                modifier = Modifier.weight(1f),
            )
            DictionaryLinkChip(
                label = "Grammar",
                onClick = { openUrl(word.grammarUrl) },
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun DictionaryLinkChip(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = CloisTheme.colors
    Surface(
        color = colors.surfaceContainer,
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(1.dp, colors.outlineVariant),
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Text(
                text = label,
                fontFamily = CloisFonts.RedHatDisplay,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.primary,
                maxLines = 1,
                softWrap = false,
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(13.dp),
            )
        }
    }
}

@Composable
private fun MusicMirroredWave(
    animate: Boolean,
    muted: Boolean = false,
    barCount: Int = 11,
    maxHeight: Dp = 22.dp,
    barWidth: Dp = 2.4.dp,
    barSpacing: Dp = 2.6.dp,
) {
    val colors = CloisTheme.colors
    val context = LocalContext.current
    val audioSource = LocalAudioLevelSource.current
    val reducedMotion = remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            ) == 0f
        }.getOrDefault(false)
    }
    val shouldAnimate = animate && !muted && !reducedMotion

    val baseProfile = remember(barCount) {
        if (barCount == 11) {
            floatArrayOf(0.26f, 0.46f, 0.68f, 0.84f, 0.94f, 1.00f, 0.90f, 0.78f, 0.60f, 0.42f, 0.24f)
        } else {
            floatArrayOf(0.34f, 0.62f, 0.88f, 1.00f, 0.84f, 0.58f, 0.32f)
        }
    }
    val envelope = remember(barCount) {
        if (barCount == 11) {
            floatArrayOf(0.58f, 0.70f, 0.82f, 0.91f, 0.97f, 1.00f, 0.97f, 0.91f, 0.82f, 0.70f, 0.58f)
        } else {
            floatArrayOf(0.62f, 0.80f, 0.94f, 1.00f, 0.94f, 0.80f, 0.62f)
        }
    }
    val smoothedBars = remember(barCount) { FloatArray(barCount) { baseProfile[it] * 0.55f } }
    var frameTick by remember { mutableLongStateOf(0L) }

    LaunchedEffect(shouldAnimate, audioSource, barCount) {
        if (!shouldAnimate) {
            for (i in 0 until barCount) smoothedBars[i] = baseProfile[i] * 0.65f
            frameTick++
            return@LaunchedEffect
        }
        var prevNanos = 0L
        var fallbackPhase = 0f
        while (true) {
            withFrameNanos { frameNanos ->
                val dt = if (prevNanos == 0L) 0.016f
                else ((frameNanos - prevNanos) / 1_000_000_000f).coerceIn(0.001f, 0.08f)
                prevNanos = frameNanos
                fallbackPhase = (fallbackPhase + dt * 3.4f) % 6.2831855f

                val sample = audioSource?.sampleLevels() ?: AudioLevels.SILENT
                val attack = 1f - exp(-dt * 32f)
                val release = 1f - exp(-dt * 11f)

                for (i in 0 until barCount) {
                    val target = if (sample.hasSignal) {
                        val band = if (barCount == 11) {
                            when (i) {
                                0 -> sample.b5
                                1 -> sample.b4
                                2 -> sample.b3
                                3 -> sample.b2
                                4 -> sample.b1
                                5 -> sample.b0 * 0.55f + sample.level * 0.45f
                                6 -> sample.b2
                                7 -> sample.b3
                                8 -> sample.b4
                                9 -> sample.b1
                                else -> sample.b5
                            }
                        } else {
                            when (i) {
                                0 -> sample.b5
                                1 -> sample.b3
                                2 -> sample.b1
                                3 -> sample.b0 * 0.55f + sample.level * 0.45f
                                4 -> sample.b2
                                5 -> sample.b4
                                else -> sample.b5
                            }
                        }
                        val shaped = (band * envelope[i]).coerceIn(0f, 1f)
                        (0.09f + 0.91f * shaped).coerceIn(0.09f, 1f)
                    } else {
                        val wave = 0.5f + 0.5f * kotlin.math.sin(fallbackPhase + i * 0.75f)
                        (0.24f + 0.62f * baseProfile[i] * (0.45f + 0.55f * wave)).coerceIn(0.20f, 0.92f)
                    }
                    val cur = smoothedBars[i]
                    val k = if (target > cur) attack else release
                    smoothedBars[i] = cur + (target - cur) * k
                }
                frameTick++
            }
        }
    }

    val centerIdx = barCount / 2
    val totalWidth = barWidth * barCount + barSpacing * (barCount - 1)
    val barColors = remember(colors, muted, barCount) {
        List(barCount) { i ->
            val dist = abs(i - centerIdx)
            when {
                muted -> colors.onSurfaceVariant.copy(alpha = 0.45f)
                dist == 0 -> colors.secondary
                dist == 1 -> colors.primary
                dist <= 2 -> colors.primary.copy(alpha = 0.88f)
                dist <= 3 -> colors.primary.copy(alpha = 0.72f)
                else -> colors.primary.copy(alpha = 0.54f)
            }
        }
    }

    Canvas(
        modifier = Modifier
            .width(totalWidth)
            .height(maxHeight),
    ) {
        @Suppress("UNUSED_VARIABLE")
        val tick = frameTick
        val barW = barWidth.toPx()
        val gap = barSpacing.toPx()
        val radius = CornerRadius(barW / 2f, barW / 2f)
        val midY = size.height / 2f
        for (i in 0 until barCount) {
            val fraction = if (shouldAnimate) smoothedBars[i] else (baseProfile[i] * 0.65f)
            val barH = (size.height * fraction).coerceAtLeast(barW)
            val x = i * (barW + gap)
            drawRoundRect(
                color = barColors[i],
                topLeft = Offset(x, midY - barH / 2f),
                size = Size(barW, barH),
                cornerRadius = radius,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MusicBreakEditorialCard(
    card: DisplayCard,
    isActive: Boolean,
    isPlaying: Boolean,
    animateWaveforms: Boolean,
    showExpandedArtwork: Boolean,
    onCardTap: () -> Unit,
    onCardDoubleTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = CloisTheme.colors
    val isEnglish = card.primarySegment.ga.contains("Spoken English", ignoreCase = true)
    val musicLabel = if (isEnglish) "Spoken English" else "Ceol / Music"

    if (showExpandedArtwork && !isEnglish) {
        Surface(
            color = colors.elevatedCard,
            shape = RoundedCornerShape(24.dp),
            border = BorderStroke(
                1.dp,
                if (isActive) colors.primary.copy(alpha = 0.34f) else colors.outlineVariant,
            ),
            shadowElevation = if (colors.isDark) 0.dp else 2.dp,
            modifier = modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .combinedClickable(
                    onClick = onCardTap,
                    onDoubleClick = onCardDoubleTap,
                ),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Image(
                    painter = painterResource(id = musicHarpRes()),
                    contentDescription = "Celtic harp and Atlantic soundwaves illustration",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(148.dp),
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.MusicNote,
                                contentDescription = null,
                                tint = colors.primary,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = musicLabel,
                                fontFamily = CloisFonts.RedHatDisplay,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.primary,
                            )
                        }
                        MusicMirroredWave(
                            animate = animateWaveforms && isActive && isPlaying,
                            muted = !isActive,
                            barCount = 11,
                            maxHeight = 28.dp,
                            barWidth = 2.6.dp,
                            barSpacing = 2.8.dp,
                        )
                    }
                    Text(
                        text = "Fotheidil ar sos",
                        fontFamily = CloisFonts.Newsreader,
                        fontSize = 23.sp,
                        fontWeight = FontWeight.Medium,
                        lineHeight = 30.sp,
                        color = colors.onSurface,
                    )
                    Text(
                        text = "Subtitles paused while music plays. Speech transcription resumes automatically when the presenter returns.",
                        fontFamily = CloisFonts.RedHatDisplay,
                        fontSize = 14.sp,
                        lineHeight = 20.5.sp,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
    } else {
        Surface(
            color = if (isActive) colors.elevatedCard else colors.surfaceContainerLow,
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(
                1.dp,
                if (isActive) colors.primary.copy(alpha = 0.34f) else colors.outlineVariant,
            ),
            modifier = modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .combinedClickable(
                    onClick = onCardTap,
                    onDoubleClick = onCardDoubleTap,
                ),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.MusicNote,
                        contentDescription = null,
                        tint = if (isActive) colors.primary else colors.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = musicLabel,
                        fontFamily = CloisFonts.Newsreader,
                        fontSize = 15.sp,
                        fontStyle = FontStyle.Italic,
                        color = if (isActive) colors.onSurface else colors.onSurfaceVariant,
                    )
                }
                if (isEnglish) {
                    AnimatedWaveformBars(
                        animate = animateWaveforms && isActive && isPlaying,
                        muted = !isActive,
                        calm = true,
                        barCount = 4,
                        maxHeight = 12.dp,
                        barWidth = 2.dp,
                    )
                } else {
                    MusicMirroredWave(
                        animate = animateWaveforms && isActive && isPlaying,
                        muted = !isActive,
                        barCount = 7,
                        maxHeight = 20.dp,
                        barWidth = 2.4.dp,
                        barSpacing = 2.6.dp,
                    )
                }
            }
        }
    }
}

@Composable
private fun MissedAudioEditorialCard(
    card: DisplayCard,
    englishMode: EnglishDisplayMode,
    modifier: Modifier = Modifier,
) {
    val colors = CloisTheme.colors
    val gapSec = ((card.endUtcMs - card.startUtcMs) / 1000L).coerceAtLeast(1L)
    val durLabel = formatDurationSec(gapSec)
    Surface(
        color = colors.surfaceContainerLow,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.75f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Pause,
                    contentDescription = null,
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = if (card.isAudioMissedGap) {
                        "Fágadh ar lár · $durLabel"
                    } else {
                        "Fotheidil ar sos · $durLabel"
                    },
                    fontFamily = CloisFonts.Newsreader,
                    fontSize = 14.5.sp,
                    fontStyle = FontStyle.Italic,
                    color = colors.onSurfaceVariant,
                )
            }
            if (englishMode != EnglishDisplayMode.HIDE) {
                Text(
                    text = if (card.isAudioMissedGap) {
                        "Audio missed while paused ($durLabel)"
                    } else {
                        "Subtitles paused ($durLabel)"
                    },
                    fontFamily = CloisFonts.RedHatDisplay,
                    fontSize = 12.sp,
                    color = colors.onSurfaceVariant.copy(alpha = 0.82f),
                )
            }
        }
    }
}

@Composable
private fun QuotaExhaustedCard(
    modifier: Modifier = Modifier,
) {
    val colors = CloisTheme.colors
    Surface(
        color = colors.elevatedCard,
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, colors.idiomChipBorder),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(colors.secondary),
                )
                Text(
                    text = "DAILY SUBTITLE LIMIT REACHED",
                    fontFamily = CloisFonts.RedHatDisplay,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp,
                    color = colors.secondary,
                )
            }
            Text(
                text = "Sroicheadh teorainn laethúil na bhfotheideal",
                fontFamily = CloisFonts.Newsreader,
                fontSize = 19.sp,
                fontWeight = FontWeight.Medium,
                lineHeight = 25.sp,
                color = colors.onSurface,
            )
            Text(
                text = "Today's ABAIR transcription quota is used up. Live radio audio continues uninterrupted — subtitles will resume automatically after Midnight UTC.",
                fontFamily = CloisFonts.RedHatDisplay,
                fontSize = 13.5.sp,
                lineHeight = 19.5.sp,
                color = colors.onSurfaceVariant,
            )
            Surface(
                color = colors.idiomChipBg,
                shape = RoundedCornerShape(999.dp),
                border = BorderStroke(1.dp, colors.idiomChipBorder),
            ) {
                Text(
                    text = rememberUtcMidnightCountdown(),
                    fontFamily = CloisFonts.RedditMono,
                    fontSize = 11.5.sp,
                    color = colors.onSecondaryContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FloatingTransportDock(
    state: RadioUiState,
    showGoLive: Boolean,
    onTogglePlay: () -> Unit,
    onStop: () -> Unit,
    onBack10: () -> Unit,
    onScrubBehindSec: (Int) -> Unit,
    onJumpLive: () -> Unit,
    onCycleSpeed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = CloisTheme.colors
    val p = state.player

    val isAtLiveEdge = p.isLiveStreamActive && !p.isBehindLive
    val frontierUtcMs = remember(p.bufferStartUtcMs, p.bufferEndUtcMs, p.liveFrontierUtcMs, p.playbackUtcMs) {
        when {
            p.liveFrontierUtcMs > 0L && p.bufferStartUtcMs > 0L ->
                p.liveFrontierUtcMs.coerceIn(p.bufferStartUtcMs, maxOf(p.bufferStartUtcMs, p.bufferEndUtcMs))
            p.bufferEndUtcMs > p.bufferStartUtcMs && p.playbackUtcMs > 0L ->
                (p.bufferEndUtcMs - RnagHlsPlayer.DEFAULT_LIVE_OFFSET_MS).coerceAtLeast(p.bufferStartUtcMs)
            else -> 0L
        }
    }
    val availableWindowSec = remember(p.bufferStartUtcMs, frontierUtcMs) {
        if (frontierUtcMs > p.bufferStartUtcMs) {
            ((frontierUtcMs - p.bufferStartUtcMs) / 1000L).toInt().coerceIn(0, 120)
        } else {
            0
        }
    }
    val actualBehindSec = remember(isAtLiveEdge, p.playbackUtcMs, p.liveOffsetMs, state.syncedUtcMs, frontierUtcMs, availableWindowSec) {
        val ms = when {
            isAtLiveEdge -> 0L
            frontierUtcMs > 0L && p.playbackUtcMs > 0L -> (frontierUtcMs - p.playbackUtcMs).coerceAtLeast(0L)
            p.liveOffsetMs > 0L -> (p.liveOffsetMs - RnagHlsPlayer.DEFAULT_LIVE_OFFSET_MS).coerceAtLeast(0L)
            state.syncedUtcMs > 0L && frontierUtcMs > 0L -> (frontierUtcMs - state.syncedUtcMs).coerceAtLeast(0L)
            else -> 0L
        }
        (ms / 1000L).toInt().coerceIn(0, maxOf(availableWindowSec, 120))
    }

    var isDraggingScrubber by remember { mutableStateOf(false) }
    var dragBehindSec by remember { mutableIntStateOf(0) }
    val sliderRangeSec = availableWindowSec.coerceAtLeast(1)
    val displayedBehindSec = if (isDraggingScrubber) dragBehindSec else actualBehindSec.coerceIn(0, sliderRangeSec)
    val canScrub = p.hasBufferedAudio && availableWindowSec >= 4
    val isBehindForDock = showGoLive || (isDraggingScrubber && dragBehindSec > 1)

    val leftWindowLabel = when {
        isDraggingScrubber && dragBehindSec > 0 -> "-${formatDurationSec(dragBehindSec.toLong())}"
        availableWindowSec >= 120 -> "-2m"
        availableWindowSec == 0 -> "0s"
        else -> "-${availableWindowSec}s"
    }

    Surface(
        color = colors.dockBg,
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, colors.outlineVariant),
        shadowElevation = if (colors.isDark) 4.dp else 8.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                // Row 1: Pinned -2m ... Live Buffer Scrubber
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = leftWindowLabel,
                        fontFamily = CloisFonts.RedditMono,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.defaultMinSize(minWidth = 38.dp),
                    )
                    val activeScrubColor = if (!canScrub) {
                        colors.outlineVariant
                    } else if (isBehindForDock) {
                        colors.secondary
                    } else {
                        colors.primary
                    }
                    val inactiveScrubColor = colors.outlineVariant.copy(alpha = if (canScrub) 0.55f else 0.35f)
                    Slider(
                        value = if (canScrub) -displayedBehindSec.toFloat() else 0f,
                        onValueChange = { raw ->
                            if (canScrub) {
                                isDraggingScrubber = true
                                dragBehindSec = (-raw).roundToInt().coerceIn(0, sliderRangeSec)
                            }
                        },
                        onValueChangeFinished = {
                            if (isDraggingScrubber) {
                                val target = dragBehindSec
                                isDraggingScrubber = false
                                onScrubBehindSec(target)
                            }
                        },
                        valueRange = -sliderRangeSec.toFloat()..0f,
                        enabled = canScrub,
                        thumb = {
                            Box(
                                modifier = Modifier
                                    .size(14.dp)
                                    .clip(CircleShape)
                                    .background(activeScrubColor)
                                    .border(2.dp, colors.dockBg, CircleShape),
                            )
                        },
                        track = { sliderState ->
                            val span = (sliderState.valueRange.endInclusive - sliderState.valueRange.start)
                                .takeIf { it > 0f } ?: 1f
                            val fraction = ((sliderState.value - sliderState.valueRange.start) / span)
                                .coerceIn(0f, 1f)
                            Canvas(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp),
                            ) {
                                val radius = CornerRadius(size.height / 2f, size.height / 2f)
                                drawRoundRect(
                                    color = inactiveScrubColor,
                                    size = size,
                                    cornerRadius = radius,
                                )
                                val activeW = size.width * fraction
                                if (activeW > 0.5f) {
                                    drawRoundRect(
                                        color = activeScrubColor,
                                        size = Size(activeW, size.height),
                                        cornerRadius = radius,
                                    )
                                }
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .semantics {
                                contentDescription = "Live radio time-shift scrubber"
                                stateDescription = if (displayedBehindSec <= 1) {
                                    "Live edge"
                                } else {
                                    "$displayedBehindSec seconds behind live"
                                }
                            },
                    )
                    val livePillBg by animateColorAsState(
                        targetValue = if (isBehindForDock) colors.secondary else colors.primary,
                        animationSpec = tween(durationMillis = 150),
                        label = "goLiveBg",
                    )
                    val livePillText by animateColorAsState(
                        targetValue = if (isBehindForDock) colors.onSecondary else colors.onPrimary,
                        animationSpec = tween(durationMillis = 150),
                        label = "goLiveText",
                    )
                    LongHoldTooltip(
                        text = if (isBehindForDock) "Jump back to live broadcast" else "Playing at live edge",
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .clickable(enabled = isBehindForDock, onClick = onJumpLive),
                        ) {
                            Surface(
                                color = livePillBg,
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(livePillText),
                                    )
                                    Text(
                                        text = if (isBehindForDock) "Go Live" else "Live",
                                        fontFamily = CloisFonts.RedHatDisplay,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = livePillText,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }
                }

                HorizontalDivider(thickness = 1.dp, color = colors.outlineVariant.copy(alpha = 0.65f))

                // Row 2: Transport Buttons + Speed Chip
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        LongHoldTooltip(
                            text = if (p.isPlaying) "Pause broadcast" else "Resume live radio",
                        ) {
                            FilledIconButton(
                                onClick = onTogglePlay,
                                shape = CircleShape,
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = colors.primary,
                                    contentColor = colors.onPrimary,
                                ),
                                modifier = Modifier.size(48.dp),
                            ) {
                                if (p.isBuffering) {
                                    CircularProgressIndicator(
                                        color = colors.onPrimary,
                                        strokeWidth = 2.dp,
                                        modifier = Modifier.size(18.dp),
                                    )
                                } else {
                                    Icon(
                                        imageVector = if (p.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                        contentDescription = if (p.isPlaying) "Pause broadcast" else "Resume broadcast",
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                        }

                        val rewindEnabled = p.isPlaying || p.isBuffering || p.hasBufferedAudio
                        LongHoldTooltip(text = "Rewind 10 seconds") {
                            Surface(
                                color = if (colors.isDark) colors.surfaceContainer else colors.surfaceContainerLow,
                                shape = CircleShape,
                                border = BorderStroke(1.dp, colors.outlineVariant),
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .clickable(enabled = rewindEnabled, onClick = onBack10)
                                    .alpha(if (rewindEnabled) 1f else 0.45f),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.Replay10,
                                        contentDescription = "Rewind 10 seconds",
                                        tint = colors.onSurface,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }

                        LongHoldTooltip(text = "Stop and clear session") {
                            Surface(
                                color = if (colors.isDark) colors.surfaceContainer else colors.surfaceContainerLow,
                                shape = CircleShape,
                                border = BorderStroke(1.dp, colors.outlineVariant),
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .clickable(onClick = onStop),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.Stop,
                                        contentDescription = "Stop stream",
                                        tint = colors.secondary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }

                    LongHoldTooltip(text = "Playback speed · Tap to cycle") {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 56.dp, minHeight = 48.dp)
                                .clickable(onClick = onCycleSpeed),
                        ) {
                            Surface(
                                color = colors.surfaceContainer,
                                shape = RoundedCornerShape(999.dp),
                                border = BorderStroke(1.dp, colors.outlineVariant),
                                modifier = Modifier.defaultMinSize(minWidth = 56.dp),
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
                                ) {
                                    Text(
                                        text = formatPlaybackSpeed(p.playbackSpeed),
                                        fontFamily = CloisFonts.RedditMono,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = colors.onSurface,
                                        textAlign = TextAlign.Center,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
}

@Composable
private fun SyncModalSystemBars(isDark: Boolean) {
    val view = LocalView.current
    SideEffect {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        val controller = WindowCompat.getInsetsController(window, view)
        controller.isAppearanceLightStatusBars = !isDark
        controller.isAppearanceLightNavigationBars = !isDark
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WordInspectorBottomSheet(word: InspectedWord, onDismiss: () -> Unit) {
    val colors = CloisTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.elevatedCard,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        SyncModalSystemBars(isDark = colors.isDark)
        WordInspectorSheetContent(
            word = word,
            onDismiss = onDismiss,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsSheet(
    abairQuota: AbairQuota?,
    abairQuotaLoading: Boolean,
    abairQuotaError: String?,
    englishMode: EnglishDisplayMode,
    onSelectEnglishMode: (EnglishDisplayMode) -> Unit,
    themeMode: AppThemeMode,
    onSelectThemeMode: (AppThemeMode) -> Unit,
    appBuild: String,
    serverBuild: String?,
    publisherBuild: String?,
    hasContactedServer: Boolean,
    wordHighlightingEnabled: Boolean,
    onToggleWordHighlighting: (Boolean) -> Unit,
    animateWaveforms: Boolean,
    onToggleAnimateWaveforms: (Boolean) -> Unit,
    coachHintsEnabled: Boolean,
    onToggleCoachHints: (Boolean) -> Unit,
    onRefreshQuota: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = CloisTheme.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.elevatedCard,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        SyncModalSystemBars(isDark = colors.isDark)
        SettingsSheetContent(
            abairQuota = abairQuota,
            abairQuotaLoading = abairQuotaLoading,
            abairQuotaError = abairQuotaError,
            englishMode = englishMode,
            onSelectEnglishMode = onSelectEnglishMode,
            themeMode = themeMode,
            onSelectThemeMode = onSelectThemeMode,
            appBuild = appBuild,
            serverBuild = serverBuild,
            publisherBuild = publisherBuild,
            hasContactedServer = hasContactedServer,
            wordHighlightingEnabled = wordHighlightingEnabled,
            onToggleWordHighlighting = onToggleWordHighlighting,
            animateWaveforms = animateWaveforms,
            onToggleAnimateWaveforms = onToggleAnimateWaveforms,
            coachHintsEnabled = coachHintsEnabled,
            onToggleCoachHints = onToggleCoachHints,
            onRefreshQuota = onRefreshQuota,
            onDismiss = onDismiss,
        )
    }
}

@Composable
internal fun SettingsSheetContent(
    abairQuota: AbairQuota?,
    abairQuotaLoading: Boolean,
    abairQuotaError: String?,
    englishMode: EnglishDisplayMode,
    onSelectEnglishMode: (EnglishDisplayMode) -> Unit,
    themeMode: AppThemeMode,
    onSelectThemeMode: (AppThemeMode) -> Unit,
    appBuild: String,
    serverBuild: String?,
    publisherBuild: String?,
    hasContactedServer: Boolean,
    wordHighlightingEnabled: Boolean,
    onToggleWordHighlighting: (Boolean) -> Unit,
    animateWaveforms: Boolean,
    onToggleAnimateWaveforms: (Boolean) -> Unit,
    coachHintsEnabled: Boolean,
    onToggleCoachHints: (Boolean) -> Unit,
    onRefreshQuota: () -> Unit,
    onDismiss: () -> Unit,
    initialAdvancedExpanded: Boolean = false,
) {
    val colors = CloisTheme.colors
    val context = LocalContext.current
    val numFmt = remember { NumberFormat.getIntegerInstance(Locale.getDefault()) }
    val scrollState = rememberScrollState()
    var advancedExpanded by rememberSaveable { mutableStateOf(initialAdvancedExpanded) }
    var showLicensesDialog by rememberSaveable { mutableStateOf(false) }
    var advancedToggleTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(advancedToggleTick) {
        if (advancedToggleTick > 0 && advancedExpanded) {
            delay(230)
            scrollState.animateScrollTo(scrollState.maxValue)
        }
    }

    if (showLicensesDialog) {
        val noticesText = remember {
            runCatching {
                context.resources.openRawResource(R.raw.third_party_notices)
                    .bufferedReader(Charsets.UTF_8)
                    .use { it.readText() }
            }.getOrDefault("Licensed under Apache License 2.0.")
        }
        AlertDialog(
            onDismissRequest = { showLicensesDialog = false },
            containerColor = colors.elevatedCard,
            title = {
                Text(
                    text = "Licenses & Privacy",
                    fontFamily = CloisFonts.Newsreader,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = noticesText,
                        fontFamily = CloisFonts.RedditMono,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        color = colors.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showLicensesDialog = false }) {
                    Text(
                        text = "Close",
                        fontFamily = CloisFonts.RedHatDisplay,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.primary,
                    )
                }
            },
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(scrollState)
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Settings",
                fontFamily = CloisFonts.Newsreader,
                fontSize = 22.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
            )
            Surface(
                color = colors.surfaceContainerLow,
                shape = CircleShape,
                border = BorderStroke(1.dp, colors.outlineVariant),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onDismiss),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close settings",
                        tint = colors.onSurface,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        // 1. English Subtitles Selector (Show / Blur / Hide)
        Surface(
            color = colors.surfaceContainerLow,
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.dp, colors.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "English subtitles",
                        fontFamily = CloisFonts.RedHatDisplay,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                    )
                    Text(
                        text = when (englishMode) {
                            EnglishDisplayMode.SHOW -> "Show English translations below each Irish line"
                            EnglishDisplayMode.BLUR -> "Blur English lines — tap any line to peek"
                            EnglishDisplayMode.HIDE -> "Hide English lines for full Irish immersion"
                        },
                        fontFamily = CloisFonts.RedHatDisplay,
                        fontSize = 12.sp,
                        color = colors.onSurfaceVariant,
                    )
                }
                Surface(
                    color = colors.surfaceContainer,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, colors.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectableGroup()
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        val options = listOf(
                            EnglishDisplayMode.SHOW to "Show",
                            EnglishDisplayMode.BLUR to "Blur",
                            EnglishDisplayMode.HIDE to "Hide",
                        )
                        options.forEach { (mode, label) ->
                            val selected = englishMode == mode
                            val bg by animateColorAsState(
                                targetValue = if (selected) colors.primary else Color.Transparent,
                                animationSpec = tween(durationMillis = 150),
                                label = "enSettingBg",
                            )
                            val fg by animateColorAsState(
                                targetValue = if (selected) colors.onPrimary else colors.onSurfaceVariant,
                                animationSpec = tween(durationMillis = 150),
                                label = "enSettingFg",
                            )
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 40.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(bg)
                                    .selectable(
                                        selected = selected,
                                        role = Role.RadioButton,
                                        onClick = { onSelectEnglishMode(mode) },
                                    )
                                    .padding(vertical = 8.dp),
                            ) {
                                Text(
                                    text = label,
                                    fontFamily = CloisFonts.RedHatDisplay,
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = fg,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }
        }

        // 2. Theme Selector (Light / Dark / System)
        Surface(
            color = colors.surfaceContainerLow,
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.dp, colors.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Theme",
                        fontFamily = CloisFonts.RedHatDisplay,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                    )
                    Text(
                        text = "Aran Linen daylight or Gaeltacht Night",
                        fontFamily = CloisFonts.RedHatDisplay,
                        fontSize = 12.sp,
                        color = colors.onSurfaceVariant,
                    )
                }
                Surface(
                    color = colors.surfaceContainer,
                    shape = RoundedCornerShape(999.dp),
                    border = BorderStroke(1.dp, colors.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectableGroup()
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        val options = listOf(
                            AppThemeMode.LIGHT to "Light",
                            AppThemeMode.DARK to "Dark",
                            AppThemeMode.SYSTEM to "System",
                        )
                        options.forEach { (mode, label) ->
                            val selected = themeMode == mode
                            val bg by animateColorAsState(
                                targetValue = if (selected) colors.primary else Color.Transparent,
                                animationSpec = tween(durationMillis = 150),
                                label = "themeBtnBg",
                            )
                            val fg by animateColorAsState(
                                targetValue = if (selected) colors.onPrimary else colors.onSurfaceVariant,
                                animationSpec = tween(durationMillis = 150),
                                label = "themeBtnFg",
                            )
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 40.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(bg)
                                    .selectable(
                                        selected = selected,
                                        role = Role.RadioButton,
                                        onClick = { onSelectThemeMode(mode) },
                                    )
                                    .padding(vertical = 8.dp),
                            ) {
                                Text(
                                    text = label,
                                    fontFamily = CloisFonts.RedHatDisplay,
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = fg,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. Display & Motion Toggles (Word highlighting, Audio waves, Gesture hints)
        Surface(
            color = colors.surfaceContainerLow,
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.dp, colors.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SettingsToggleRow(
                    title = "Word highlighting",
                    subtitle = if (wordHighlightingEnabled) {
                        "Highlight each Irish word as it is spoken"
                    } else {
                        "Off — read lines without word highlights"
                    },
                    checked = wordHighlightingEnabled,
                    onCheckedChange = onToggleWordHighlighting,
                )
                HorizontalDivider(
                    thickness = 1.dp,
                    color = colors.outlineVariant.copy(alpha = 0.65f),
                    modifier = Modifier.padding(horizontal = 14.dp),
                )
                SettingsToggleRow(
                    title = "Animate audio waves",
                    subtitle = if (animateWaveforms) {
                        "Animate speech & music waves on cards"
                    } else {
                        "Static — keep card waveforms still"
                    },
                    checked = animateWaveforms,
                    onCheckedChange = onToggleAnimateWaveforms,
                )
                HorizontalDivider(
                    thickness = 1.dp,
                    color = colors.outlineVariant.copy(alpha = 0.65f),
                    modifier = Modifier.padding(horizontal = 14.dp),
                )
                SettingsToggleRow(
                    title = "Gesture hints",
                    subtitle = if (coachHintsEnabled) {
                        "Show card tap & replay hints"
                    } else {
                        "Hidden — toggle on to show card hints"
                    },
                    checked = coachHintsEnabled,
                    onCheckedChange = onToggleCoachHints,
                )
            }
        }

        // 4. Open Source Licenses & Privacy Card
        val appVersionShort = remember { BuildConfig.VERSION_NAME.substringBefore('+') }
        val serverBuildLabel = when {
            !serverBuild.isNullOrBlank() -> serverBuild
            abairQuotaLoading -> "Checking..."
            hasContactedServer -> "Older build (no ID)"
            !abairQuotaError.isNullOrBlank() && (
                abairQuotaError.contains("asleep", ignoreCase = true) ||
                    abairQuotaError.contains("waking", ignoreCase = true) ||
                    abairQuotaError.contains("starting", ignoreCase = true)
                ) -> "Server asleep"
            else -> "Not connected"
        }
        Surface(
            color = colors.surfaceContainerLow,
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.dp, colors.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .clickable { showLicensesDialog = true },
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 52.dp)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "About, Licenses & Privacy",
                        fontFamily = CloisFonts.RedHatDisplay,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.onSurface,
                    )
                    Text(
                        text = "v$appVersionShort · Apache 2.0, OFL fonts & privacy",
                        fontFamily = CloisFonts.RedHatDisplay,
                        fontSize = 12.sp,
                        color = colors.onSurfaceVariant,
                    )
                }
                Icon(
                    imageVector = Icons.Outlined.Info,
                    contentDescription = "Open licenses and privacy notice",
                    tint = colors.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        // 5. Advanced / Developer (collapsed by default)
        val chevronRotation by animateFloatAsState(
            targetValue = if (advancedExpanded) 180f else 0f,
            animationSpec = tween(durationMillis = 200),
            label = "advancedChevron",
        )
        val hasAdvancedAlert = abairQuota?.isLow == true
        val advancedAlertColor = if (abairQuota?.isExhausted == true) {
            colors.error
        } else {
            colors.secondary
        }
        Surface(
            color = colors.surfaceContainerLow,
            shape = RoundedCornerShape(20.dp),
            border = BorderStroke(1.dp, colors.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 52.dp)
                        .clickable {
                            advancedExpanded = !advancedExpanded
                            advancedToggleTick++
                        }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = "Advanced & developer",
                            fontFamily = CloisFonts.RedHatDisplay,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onSurface,
                        )
                        Text(
                            text = "ABAIR quota & build info",
                            fontFamily = CloisFonts.RedHatDisplay,
                            fontSize = 12.sp,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (hasAdvancedAlert && !advancedExpanded) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(advancedAlertColor),
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.ExpandMore,
                            contentDescription = if (advancedExpanded) {
                                "Collapse advanced settings"
                            } else {
                                "Expand advanced settings"
                            },
                            tint = colors.onSurfaceVariant,
                            modifier = Modifier
                                .size(20.dp)
                                .rotate(chevronRotation),
                        )
                    }
                }

                AnimatedVisibility(
                    visible = advancedExpanded,
                    enter = expandVertically(animationSpec = tween(durationMillis = 220)) +
                        fadeIn(animationSpec = tween(durationMillis = 180)),
                    exit = shrinkVertically(animationSpec = tween(durationMillis = 180)) +
                        fadeOut(animationSpec = tween(durationMillis = 140)),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        HorizontalDivider(
                            thickness = 1.dp,
                            color = colors.outlineVariant.copy(alpha = 0.65f),
                            modifier = Modifier.padding(horizontal = 14.dp),
                        )

                        // ABAIR API Daily Quota
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = if (abairQuota != null) {
                                        "ABAIR API v4 (${abairQuota.tier}) · ${abairQuota.status}"
                                    } else {
                                        "ABAIR API v4 Daily Quota"
                                    },
                                    fontFamily = CloisFonts.RedHatDisplay,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                val isQuotaExhausted = abairQuota?.isExhausted == true
                                LongHoldTooltip(
                                    text = if (isQuotaExhausted) "Quota resets at Midnight UTC" else "Refresh daily quota",
                                ) {
                                    IconButton(
                                        onClick = onRefreshQuota,
                                        enabled = !abairQuotaLoading && !isQuotaExhausted,
                                        modifier = Modifier.size(48.dp),
                                    ) {
                                        if (abairQuotaLoading) {
                                            CircularProgressIndicator(
                                                color = colors.primary,
                                                strokeWidth = 2.dp,
                                                modifier = Modifier.size(16.dp),
                                            )
                                        } else {
                                            Icon(
                                                imageVector = Icons.Default.Refresh,
                                                contentDescription = if (isQuotaExhausted) {
                                                    "Quota resets at Midnight UTC"
                                                } else {
                                                    "Refresh ABAIR quota"
                                                },
                                                tint = if (isQuotaExhausted) colors.outline else colors.primary,
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                    }
                                }
                            }

                            if (abairQuota != null) {
                                val barColor = if (abairQuota.isLow) colors.error else colors.primary
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = "Used: ${numFmt.format(abairQuota.spent)}",
                                        fontFamily = CloisFonts.RedditMono,
                                        fontSize = 12.sp,
                                        color = colors.onSurfaceVariant,
                                    )
                                    Text(
                                        text = "Left: ${numFmt.format(abairQuota.left)} (${abairQuota.leftPercent}% · ~${abairQuota.leftMinutesEst}m)",
                                        fontFamily = CloisFonts.RedditMono,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = barColor,
                                    )
                                }
                                LinearProgressIndicator(
                                    progress = { abairQuota.leftFraction },
                                    color = barColor,
                                    trackColor = colors.surfaceContainerHigh,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(7.dp)
                                        .clip(RoundedCornerShape(999.dp)),
                                )
                                Text(
                                    text = "Daily cap: ${numFmt.format(abairQuota.cap)} tokens (resets Midnight UTC)",
                                    fontFamily = CloisFonts.RedHatDisplay,
                                    fontSize = 11.5.sp,
                                    color = colors.onSurfaceVariant,
                                )
                                if (!abairQuotaError.isNullOrBlank()) {
                                    Text(
                                        text = abairQuotaError,
                                        fontFamily = CloisFonts.RedHatDisplay,
                                        fontSize = 11.5.sp,
                                        color = colors.onSurfaceVariant,
                                    )
                                }
                            } else if (abairQuotaError != null) {
                                val isWaking = abairQuotaError.startsWith("Waking", ignoreCase = true) ||
                                    abairQuotaError.startsWith("Server asleep", ignoreCase = true) ||
                                    abairQuotaError.startsWith("Server still", ignoreCase = true)
                                Text(
                                    text = abairQuotaError,
                                    fontFamily = CloisFonts.RedHatDisplay,
                                    fontSize = 12.5.sp,
                                    color = if (isWaking) colors.onSurfaceVariant else colors.error,
                                )
                            } else {
                                Text(
                                    text = "Checking ABAIR token balance...",
                                    fontFamily = CloisFonts.RedHatDisplay,
                                    fontSize = 12.5.sp,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                        }

                        HorizontalDivider(
                            thickness = 1.dp,
                            color = colors.outlineVariant.copy(alpha = 0.65f),
                            modifier = Modifier.padding(horizontal = 14.dp),
                        )

                        // Build Info (developer diagnostics)
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Build info",
                                    fontFamily = CloisFonts.RedHatDisplay,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.onSurface,
                                )
                                Text(
                                    text = "v$appVersionShort",
                                    fontFamily = CloisFonts.RedditMono,
                                    fontSize = 12.sp,
                                    color = colors.onSurfaceVariant,
                                )
                            }
                            BuildInfoRow(label = "App", value = appBuild)
                            BuildInfoRow(
                                label = "Server",
                                value = serverBuildLabel,
                                muted = serverBuild.isNullOrBlank(),
                            )
                            if (!publisherBuild.isNullOrBlank()) {
                                BuildInfoRow(label = "Publisher", value = publisherBuild)
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(10.dp))
    }
}

@Composable
private fun SettingsToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val colors = CloisTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 52.dp)
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(horizontal = 14.dp, vertical = 11.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                fontFamily = CloisFonts.RedHatDisplay,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.onSurface,
            )
            Text(
                text = subtitle,
                fontFamily = CloisFonts.RedHatDisplay,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = colors.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = colors.onPrimary,
                checkedTrackColor = colors.primary,
                uncheckedThumbColor = colors.onSurfaceVariant,
                uncheckedTrackColor = colors.surfaceContainerHigh,
                uncheckedBorderColor = colors.outlineVariant,
            ),
        )
    }
}

@Composable
private fun BuildInfoRow(
    label: String,
    value: String,
    muted: Boolean = false,
) {
    val colors = CloisTheme.colors
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            fontFamily = CloisFonts.RedHatDisplay,
            fontSize = 12.sp,
            color = colors.onSurfaceVariant,
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            fontFamily = CloisFonts.RedditMono,
            fontSize = 12.sp,
            color = if (muted) colors.onSurfaceVariant else colors.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private const val ROLLING_BUFFER_WINDOW_MS = 120_000L
private const val START_CUT_FADE_WINDOW_MS = 20_000L
private val TIME_FMT_HMS: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US)

private fun formatBroadcastTime(epochMs: Long): String {
    if (epochMs <= 0L) return "--:--:--"
    return Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).format(TIME_FMT_HMS)
}

private fun formatAdOffsetTime(offsetMs: Long): String {
    val totalSec = (offsetMs.coerceAtLeast(0L) / 1_000L)
    val mins = totalSec / 60L
    val secs = totalSec % 60L
    return String.format(Locale.US, "%d:%02d", mins, secs)
}

@Composable
private fun rememberUtcMidnightCountdown(): String {
    var countdown by remember { mutableStateOf(formatTimeUntilUtcMidnight()) }
    LaunchedEffect(Unit) {
        while (true) {
            val nowMs = System.currentTimeMillis()
            val msToNextMinute = 60_000L - (nowMs % 60_000L)
            delay((msToNextMinute + 50L).coerceIn(1_000L, 60_050L))
            countdown = formatTimeUntilUtcMidnight()
        }
    }
    return countdown
}

private fun formatTimeUntilUtcMidnight(now: Instant = Instant.now()): String {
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
    val countdown = if (hours > 0L) "${hours}h ${mins}m" else "${mins}m"
    return "Resets in $countdown · 00:00 UTC"
}

private suspend fun LazyListState.animateScrollToCenteredItem(
    idx: Int,
    visibleStreamHeightPx: Int,
    topContentPaddingPx: Int,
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

    val scrollOffset = if (visibleStreamHeightPx > 0) {
        val maxTopSoBottomFits = (visibleStreamHeightPx - estimatedItemHeightPx - topContentPaddingPx - 8)
            .coerceAtLeast(0)
        val centeredTop = (visibleStreamHeightPx * 0.44f - estimatedItemHeightPx * 0.5f - topContentPaddingPx)
            .toInt()
            .coerceAtLeast(0)
        val desiredTopInViewport = minOf(centeredTop, maxTopSoBottomFits)
        -desiredTopInViewport
    } else {
        0
    }
    animateScrollToItem(index = idx, scrollOffset = scrollOffset)
}

private fun formatDurationSec(totalSec: Long): String {
    val sec = totalSec.coerceAtLeast(0L)
    return if (sec >= 60L) {
        val m = sec / 60L
        val s = sec % 60L
        if (s == 0L) "${m}m" else "${m}m ${s}s"
    } else {
        "${sec}s"
    }
}

private fun formatPlaybackSpeed(speed: Float): String {
    return if (abs(speed - 1.0f) < 0.01f) {
        "1.0x"
    } else {
        String.format(Locale.US, "%.2fx", speed)
    }
}
