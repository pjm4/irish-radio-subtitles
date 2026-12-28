package eu.cloisfeicgaeilge.ui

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
import androidx.compose.material3.SliderState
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
import androidx.compose.ui.platform.LocalConfiguration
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
import eu.cloisfeicgaeilge.BuildConfig
import eu.cloisfeicgaeilge.R
import eu.cloisfeicgaeilge.data.AbairQuota
import eu.cloisfeicgaeilge.data.InspectedWord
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
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FloatingTransportDock(
    state: RadioUiState,
    showGoLive: Boolean,
    onTogglePlay: () -> Unit,
    onStop: () -> Unit,
    onBack10: () -> Unit,
    onScrubBehindSec: (Int) -> Unit,
    onJumpLive: () -> Unit,
    onCycleSpeed: () -> Unit,
    isLandscape: Boolean = false,
    landscapeTranslationOpen: Boolean = true,
    onToggleLandscapeTranslation: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = CloisTheme.colors
    val language = LocalAppLanguage.current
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
        isDraggingScrubber && dragBehindSec > 0 -> "-${formatDurationSec(dragBehindSec.toLong(), language)}"
        availableWindowSec >= 120 -> if (language == AppLanguage.IRISH) "-2n" else "-2m"
        availableWindowSec == 0 -> "0s"
        else -> "-${availableWindowSec}s"
    }
    val pauseTooltip = if (p.isPlaying) appString(R.string.tooltip_pause_broadcast) else appString(R.string.tooltip_resume_live_radio)
    val pauseCd = if (p.isPlaying) appString(R.string.cd_pause_broadcast) else appString(R.string.cd_resume_broadcast)
    val rewind10Tooltip = appString(R.string.tooltip_rewind_10)
    val rewind10Cd = appString(R.string.cd_rewind_10)
    val stopTooltip = appString(R.string.tooltip_stop_clear)
    val stopCd = appString(R.string.cd_stop_stream)
    val scrubberCd = appString(R.string.cd_scrubber)
    val scrubberStateDesc = if (displayedBehindSec <= 1) {
        appString(R.string.state_live_edge)
    } else {
        appString(R.string.state_seconds_behind_live, displayedBehindSec)
    }
    val liveTooltip = if (isBehindForDock) appString(R.string.tooltip_jump_live) else appString(R.string.tooltip_at_live_edge)
    val liveLabel = if (isBehindForDock) appString(R.string.action_go_live) else appString(R.string.status_live)
    val speedTooltip = appString(R.string.tooltip_playback_speed)
    val activeScrubColor = if (!canScrub) {
        colors.outlineVariant
    } else if (isBehindForDock) {
        colors.secondary
    } else {
        colors.primary
    }
    val inactiveScrubColor = colors.outlineVariant.copy(alpha = if (canScrub) 0.55f else 0.35f)
    val targetFraction = if (canScrub) {
        (1f - (displayedBehindSec.toFloat() / sliderRangeSec.toFloat())).coerceIn(0f, 1f)
    } else {
        1f
    }
    val scrubberState = remember {
        SliderState(targetFraction, 0, 0f..1f)
    }
    LaunchedEffect(targetFraction, isDraggingScrubber) {
        if (!isDraggingScrubber) {
            scrubberState.value = targetFraction
        }
    }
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
    val rewindEnabled = p.isPlaying || p.isBuffering || p.hasBufferedAudio

    if (isLandscape) {
        val compactLabel = LocalConfiguration.current.screenWidthDp < 720
        val enPillBg by animateColorAsState(
            targetValue = if (landscapeTranslationOpen) {
                colors.wordActiveBg
            } else {
                if (colors.isDark) colors.surfaceContainer else colors.surfaceContainerLow
            },
            animationSpec = tween(durationMillis = 180),
            label = "landscapeEnBg",
        )
        val enPillBorder by animateColorAsState(
            targetValue = if (landscapeTranslationOpen) {
                colors.primary.copy(alpha = if (colors.isDark) 0.52f else 0.36f)
            } else {
                colors.outlineVariant
            },
            animationSpec = tween(durationMillis = 180),
            label = "landscapeEnBorder",
        )
        val enPillFg by animateColorAsState(
            targetValue = if (landscapeTranslationOpen) colors.primary else colors.onSurfaceVariant,
            animationSpec = tween(durationMillis = 180),
            label = "landscapeEnFg",
        )

        Surface(
            color = colors.dockBg,
            shape = RoundedCornerShape(999.dp),
            border = BorderStroke(1.dp, colors.outlineVariant),
            shadowElevation = if (colors.isDark) 4.dp else 8.dp,
            modifier = modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // Primary transport controls
                LongHoldTooltip(
                    text = pauseTooltip,
                ) {
                    FilledIconButton(
                        onClick = onTogglePlay,
                        shape = CircleShape,
                        colors = IconButtonDefaults.filledIconButtonColors(
                            containerColor = colors.primary,
                            contentColor = colors.onPrimary,
                        ),
                        modifier = Modifier.size(44.dp),
                    ) {
                        if (p.isBuffering) {
                            CircularProgressIndicator(
                                color = colors.onPrimary,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(17.dp),
                            )
                        } else {
                            Icon(
                                imageVector = if (p.isPlaying) CloisIcons.Pause else CloisIcons.PlayArrow,
                                contentDescription = pauseCd,
                                modifier = Modifier.size(21.dp),
                            )
                        }
                    }
                }

                LongHoldTooltip(text = rewind10Tooltip) {
                    Surface(
                        color = if (colors.isDark) colors.surfaceContainer else colors.surfaceContainerLow,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, colors.outlineVariant),
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable(enabled = rewindEnabled, onClick = onBack10)
                            .alpha(if (rewindEnabled) 1f else 0.45f),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = CloisIcons.Replay10,
                                contentDescription = rewind10Cd,
                                tint = colors.onSurface,
                                modifier = Modifier.size(19.dp),
                            )
                        }
                    }
                }

                LongHoldTooltip(text = stopTooltip) {
                    Surface(
                        color = if (colors.isDark) colors.surfaceContainer else colors.surfaceContainerLow,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, colors.outlineVariant),
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onStop),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = CloisIcons.Stop,
                                contentDescription = stopCd,
                                tint = colors.secondary,
                                modifier = Modifier.size(19.dp),
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .padding(horizontal = 2.dp)
                        .width(1.dp)
                        .height(22.dp)
                        .background(colors.outlineVariant.copy(alpha = 0.65f)),
                )

                // Live buffer scrubber + Live / Go Live status pill
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = leftWindowLabel,
                        fontFamily = CloisFonts.RedditMono,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.defaultMinSize(minWidth = 34.dp),
                    )
                    Slider(
                        state = scrubberState,
                        onValueChange = { rawFraction: Float ->
                            if (canScrub) {
                                val clamped = rawFraction.coerceIn(0f, 1f)
                                scrubberState.value = clamped
                                isDraggingScrubber = true
                                dragBehindSec = ((1f - clamped) * sliderRangeSec).roundToInt()
                                    .coerceIn(0, sliderRangeSec)
                            }
                        },
                        onValueChangeFinished = {
                            if (isDraggingScrubber) {
                                val target = dragBehindSec
                                isDraggingScrubber = false
                                onScrubBehindSec(target)
                            }
                        },
                        enabled = canScrub,
                        thumb = { _: SliderState ->
                            Box(
                                modifier = Modifier
                                    .size(13.dp)
                                    .clip(CircleShape)
                                    .background(activeScrubColor)
                                    .border(2.dp, colors.dockBg, CircleShape),
                            )
                        },
                        track = { sliderState: SliderState ->
                            val fraction = sliderState.coercedValueAsFraction.coerceIn(0f, 1f)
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
                            .heightIn(min = 44.dp)
                            .semantics {
                                contentDescription = scrubberCd
                                stateDescription = scrubberStateDesc
                            },
                    )
                    LongHoldTooltip(
                        text = liveTooltip,
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 44.dp, minHeight = 44.dp)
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
                                        text = liveLabel,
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

                Box(
                    modifier = Modifier
                        .padding(horizontal = 2.dp)
                        .width(1.dp)
                        .height(22.dp)
                        .background(colors.outlineVariant.copy(alpha = 0.65f)),
                )

                // Speed chip
                LongHoldTooltip(text = speedTooltip) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 44.dp)
                            .clickable(onClick = onCycleSpeed),
                    ) {
                        Surface(
                            color = colors.surfaceContainer,
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(1.dp, colors.outlineVariant),
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp),
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                            ) {
                                Text(
                                    text = formatPlaybackSpeed(p.playbackSpeed),
                                    fontFamily = CloisFonts.RedditMono,
                                    fontSize = 11.5.sp,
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

                // Integrated English side-panel toggle pill
                if (onToggleLandscapeTranslation != null) {
                    val enToggleTooltip = if (landscapeTranslationOpen) {
                        appString(R.string.tooltip_hide_en_panel)
                    } else {
                        appString(R.string.tooltip_show_en_panel)
                    }
                    val enToggleCd = if (landscapeTranslationOpen) {
                        appString(R.string.cd_hide_en_translation)
                    } else {
                        appString(R.string.cd_show_en_translation)
                    }
                    val enToggleState = if (landscapeTranslationOpen) {
                        appString(R.string.state_on)
                    } else {
                        appString(R.string.state_off)
                    }
                    val enPillLabel = if (compactLabel) {
                        appString(R.string.label_english_short)
                    } else {
                        appString(R.string.label_english_full)
                    }
                    LongHoldTooltip(
                        text = enToggleTooltip,
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 44.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .clickable(
                                    role = Role.Switch,
                                    onClick = onToggleLandscapeTranslation,
                                )
                                .semantics {
                                    contentDescription = enToggleCd
                                    stateDescription = enToggleState
                                },
                        ) {
                            Surface(
                                color = enPillBg,
                                shape = RoundedCornerShape(999.dp),
                                border = BorderStroke(1.dp, enPillBorder),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = if (landscapeTranslationOpen) {
                                            CloisIcons.SidePanelOpen
                                        } else {
                                            CloisIcons.SidePanelClosed
                                        },
                                        contentDescription = null,
                                        tint = enPillFg,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        text = enPillLabel,
                                        fontFamily = CloisFonts.RedHatDisplay,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = enPillFg,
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
        return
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
                    Slider(
                        state = scrubberState,
                        onValueChange = { rawFraction: Float ->
                            if (canScrub) {
                                val clamped = rawFraction.coerceIn(0f, 1f)
                                scrubberState.value = clamped
                                isDraggingScrubber = true
                                dragBehindSec = ((1f - clamped) * sliderRangeSec).roundToInt()
                                    .coerceIn(0, sliderRangeSec)
                            }
                        },
                        onValueChangeFinished = {
                            if (isDraggingScrubber) {
                                val target = dragBehindSec
                                isDraggingScrubber = false
                                onScrubBehindSec(target)
                            }
                        },
                        enabled = canScrub,
                        thumb = { _: SliderState ->
                            Box(
                                modifier = Modifier
                                    .size(14.dp)
                                    .clip(CircleShape)
                                    .background(activeScrubColor)
                                    .border(2.dp, colors.dockBg, CircleShape),
                            )
                        },
                        track = { sliderState: SliderState ->
                            val fraction = sliderState.coercedValueAsFraction.coerceIn(0f, 1f)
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
                                contentDescription = scrubberCd
                                stateDescription = scrubberStateDesc
                            },
                    )
                    LongHoldTooltip(
                        text = liveTooltip,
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
                                        text = liveLabel,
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
                            text = pauseTooltip,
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
                                        imageVector = if (p.isPlaying) CloisIcons.Pause else CloisIcons.PlayArrow,
                                        contentDescription = pauseCd,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                        }

                        LongHoldTooltip(text = rewind10Tooltip) {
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
                                        imageVector = CloisIcons.Replay10,
                                        contentDescription = rewind10Cd,
                                        tint = colors.onSurface,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }

                        LongHoldTooltip(text = stopTooltip) {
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
                                        imageVector = CloisIcons.Stop,
                                        contentDescription = stopCd,
                                        tint = colors.secondary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }

                    LongHoldTooltip(text = speedTooltip) {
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
