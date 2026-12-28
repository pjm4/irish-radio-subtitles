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
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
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
import androidx.compose.foundation.layout.IntrinsicSize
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
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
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
import eu.cloisfeicgaeilge.data.WordTiming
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
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

@Composable
internal fun AnimatedWaveformBars(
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

internal class ActiveCardWordBounds {
    var cardKey: String? = null
        private set
    private var topPx: IntArray = IntArray(0)
    private var bottomPx: IntArray = IntArray(0)
    var layoutVersion: Int by mutableIntStateOf(0)
        private set

    fun bindCard(key: String, wordCount: Int) {
        if (cardKey == key && topPx.size == wordCount) return
        cardKey = key
        topPx = IntArray(wordCount) { Int.MIN_VALUE }
        bottomPx = IntArray(wordCount) { Int.MIN_VALUE }
        layoutVersion++
    }

    fun recordWord(key: String, wordCount: Int, wordIndex: Int, top: Int, bottom: Int) {
        if (wordIndex !in 0 until wordCount) return
        if (cardKey != key || topPx.size != wordCount) {
            cardKey = key
            topPx = IntArray(wordCount) { Int.MIN_VALUE }
            bottomPx = IntArray(wordCount) { Int.MIN_VALUE }
        }
        if (topPx[wordIndex] != top || bottomPx[wordIndex] != bottom) {
            topPx[wordIndex] = top
            bottomPx[wordIndex] = bottom
            layoutVersion++
        }
    }

    fun wordBounds(key: String, wordIndex: Int): Pair<Int, Int>? {
        if (cardKey != key || wordIndex !in topPx.indices) return null
        val t = topPx[wordIndex]
        val b = bottomPx[wordIndex]
        if (t == Int.MIN_VALUE || b == Int.MIN_VALUE) return null
        return t to b
    }

    fun rangeBounds(key: String, range: IntRange): Pair<Int, Int>? {
        if (cardKey != key || range.isEmpty()) return null
        var minTop = Int.MAX_VALUE
        var maxBottom = Int.MIN_VALUE
        for (i in range) {
            if (i !in topPx.indices) return null
            val t = topPx[i]
            val b = bottomPx[i]
            if (t == Int.MIN_VALUE || b == Int.MIN_VALUE) return null
            if (t < minTop) minTop = t
            if (b > maxBottom) maxBottom = b
        }
        return if (minTop <= maxBottom) minTop to maxBottom else null
    }
}

private val SENTENCE_END_PUNCT_REGEX = Regex("[.?!…][\"'»)\\]]*$")

internal fun isWordActiveAt(
    timings: List<WordTiming>,
    wordIndex: Int,
    cardStartUtcMs: Long,
    syncedUtcMs: Long,
): Boolean {
    if (wordIndex !in timings.indices) return false
    val wt = timings[wordIndex]
    val isLeadInFirstWord = wordIndex == 0 &&
        wt.startUtcMs <= cardStartUtcMs + 100L &&
        syncedUtcMs >= cardStartUtcMs - 400L &&
        syncedUtcMs < wt.startUtcMs
    return (syncedUtcMs >= wt.startUtcMs &&
        (syncedUtcMs < wt.endUtcMs || (wordIndex == timings.lastIndex && syncedUtcMs <= wt.endUtcMs))) ||
        isLeadInFirstWord
}

internal fun findActiveWordIndex(
    timings: List<WordTiming>,
    cardStartUtcMs: Long,
    syncedUtcMs: Long,
): Int {
    if (timings.isEmpty()) return -1
    for (i in timings.lastIndex downTo 0) {
        if (isWordActiveAt(timings, i, cardStartUtcMs, syncedUtcMs)) return i
    }
    return -1
}

internal fun findSentenceWordRange(
    timings: List<WordTiming>,
    turnSlices: List<eu.cloisfeicgaeilge.data.SpeakerTurnSlice>,
    wordIndex: Int,
): IntRange {
    if (timings.isEmpty() || wordIndex !in timings.indices) return IntRange.EMPTY
    val containingTurn = if (turnSlices.size >= 2) {
        turnSlices.firstOrNull { wordIndex in it.startWordIndex until it.endWordIndexExclusive }
    } else {
        null
    }
    val turnStart = containingTurn?.startWordIndex ?: 0
    val turnEndExclusive = containingTurn?.endWordIndexExclusive ?: timings.size

    var start = turnStart
    for (i in (wordIndex - 1) downTo turnStart) {
        if (SENTENCE_END_PUNCT_REGEX.containsMatchIn(timings[i].token.trim())) {
            start = i + 1
            break
        }
    }
    var end = turnEndExclusive - 1
    for (i in wordIndex until turnEndExclusive) {
        if (SENTENCE_END_PUNCT_REGEX.containsMatchIn(timings[i].token.trim())) {
            end = i
            break
        }
    }
    return if (start <= end) start..end else wordIndex..wordIndex
}

@Composable
internal fun SubtitleEditorialStream(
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
    streamContainerHeightPx: Int,
    minBottomPaddingPx: Int,
    onContainerHeightChanged: (Int) -> Unit,
    onCardTap: (DisplayCard) -> Unit,
    onCardDoubleTap: (DisplayCard) -> Unit,
    onWordClick: (DisplayCard, String) -> Unit,
    onPhraseNoteClick: (DisplayCard, String) -> Unit,
    activeWordBounds: ActiveCardWordBounds? = null,
    isLandscape: Boolean = false,
    landscapeTranslationOpen: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val colors = CloisTheme.colors
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current
    var streamWidthPx by remember { mutableIntStateOf(0) }
    val activeCardIndex = remember(cards, activeCardKey) {
        if (activeCardKey == null) -1 else cards.indexOfFirst { it.key == activeCardKey }
    }
    val centerSingleMusicCard = cards.size == 1 &&
        cards.first().isMusicGroup &&
        !isQuotaExhausted
    val lastItemKey: Any? = if (isQuotaExhausted) "quota_exhausted" else cards.lastOrNull()?.key
    var measuredLastItemHeightPx by remember { mutableIntStateOf(0) }
    LaunchedEffect(listState, lastItemKey) {
        if (lastItemKey == null) {
            measuredLastItemHeightPx = 0
            return@LaunchedEffect
        }
        snapshotFlow {
            listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == lastItemKey }?.size
        }.collect { visibleSize ->
            if (visibleSize != null && visibleSize > 0) {
                measuredLastItemHeightPx = visibleSize
            }
        }
    }
    val topContentPaddingPx = with(density) { topContentPaddingDp.roundToPx() }
    val listBottomPaddingDp = with(density) {
        computeStreamBottomPaddingPx(
            streamContainerHeightPx = streamContainerHeightPx,
            topContentPaddingPx = topContentPaddingPx,
            minBottomPaddingPx = minBottomPaddingPx,
            lastItemHeightPx = measuredLastItemHeightPx,
            centerSingleMusicCard = centerSingleMusicCard,
        ).toDp()
    }
    val fallbackStreamWidthDp = (configuration.screenWidthDp.dp - 32.dp).coerceAtLeast(320.dp)
    val measuredStreamWidthDp = if (streamWidthPx > 0) {
        with(density) { streamWidthPx.toDp() }
    } else {
        fallbackStreamWidthDp
    }
    val landscapeEnglishColumnWidthDp = ((measuredStreamWidthDp - 40.dp) * 0.42f)
        .coerceIn(190.dp, 360.dp)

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
            .onSizeChanged {
                streamWidthPx = it.width
                onContainerHeightChanged(it.height)
            },
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = topContentPaddingDp,
                bottom = listBottomPaddingDp,
            ),
            verticalArrangement = if (centerSingleMusicCard) {
                Arrangement.Center
            } else {
                Arrangement.spacedBy(if (isLandscape) 10.dp else 12.dp)
            },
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
                val isLastStreamItem = !isQuotaExhausted && index == cards.lastIndex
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
                    activeWordBounds = if (isActive && wordHighlightingEnabled) activeWordBounds else null,
                    isLandscape = isLandscape,
                    landscapeTranslationOpen = landscapeTranslationOpen,
                    landscapeEnglishColumnWidthDp = landscapeEnglishColumnWidthDp,
                    onCardTap = { onCardTap(card) },
                    onCardDoubleTap = { onCardDoubleTap(card) },
                    onWordClick = { word -> onWordClick(card, word) },
                    onPhraseNoteClick = { note -> onPhraseNoteClick(card, note) },
                    modifier = if (isLastStreamItem) {
                        Modifier.onSizeChanged { measuredLastItemHeightPx = it.height }
                    } else {
                        Modifier
                    },
                )
            }
            if (isQuotaExhausted) {
                item(key = "quota_exhausted") {
                    QuotaExhaustedCard(
                        modifier = Modifier.onSizeChanged { measuredLastItemHeightPx = it.height },
                    )
                }
            }
        }

        // Subtle top fade confined to topContentPaddingDp so cards resting at the top edge stay crisp
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(topContentPaddingDp)
                .background(
                    Brush.verticalGradient(
                        colorStops = arrayOf(
                            0.0f to colors.surface,
                            0.45f to colors.surface.copy(alpha = 0.72f),
                            1.0f to Color.Transparent,
                        ),
                    ),
                ),
        )

        if (isLandscape) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(14.dp)
                    .background(
                        Brush.verticalGradient(
                            colorStops = arrayOf(
                                0.0f to Color.Transparent,
                                0.55f to colors.surface.copy(alpha = 0.72f),
                                1.0f to colors.surface,
                            ),
                        ),
                    ),
            )
        }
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
    activeWordBounds: ActiveCardWordBounds? = null,
    isLandscape: Boolean = false,
    landscapeTranslationOpen: Boolean = true,
    landscapeEnglishColumnWidthDp: Dp = 280.dp,
    onCardTap: () -> Unit,
    onCardDoubleTap: () -> Unit,
    onWordClick: (String) -> Unit,
    onPhraseNoteClick: (String) -> Unit,
    modifier: Modifier = Modifier,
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
            showEnglish = if (isLandscape) landscapeTranslationOpen else englishMode != EnglishDisplayMode.HIDE,
            modifier = modifier.then(depthModifier),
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
            isLandscape = isLandscape,
            onCardTap = onCardTap,
            onCardDoubleTap = onCardDoubleTap,
            modifier = modifier.then(depthModifier),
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
    val timings = remember(card.primarySegment) { computeWordTimings(card.primarySegment) }
    val turnSlices = remember(card.primarySegment, timings.size) {
        buildSpeakerTurnSlices(timings.size, card.primarySegment.speakerTurns)
    }
    val cardCoordsRef = remember(card.key) {
        object {
            var value: LayoutCoordinates? = null
        }
    }
    val reportWordPlaced: ((Int, LayoutCoordinates) -> Unit)? = if (isActive && activeWordBounds != null) {
        remember(card.key, timings.size, activeWordBounds) {
            { wordIndex, wordCoords ->
                val parent = cardCoordsRef.value
                if (parent != null && parent.isAttached && wordCoords.isAttached) {
                    val top = parent.localPositionOf(wordCoords, Offset.Zero).y.roundToInt()
                    val bottom = top + wordCoords.size.height
                    activeWordBounds.recordWord(
                        key = card.key,
                        wordCount = timings.size,
                        wordIndex = wordIndex,
                        top = top,
                        bottom = bottom,
                    )
                }
            }
        }
    } else {
        null
    }

    Surface(
        color = cardBg,
        shape = RoundedCornerShape(if (isLandscape) 22.dp else 24.dp),
        border = BorderStroke(1.dp, cardBorder),
        shadowElevation = cardShadow,
        modifier = modifier
            .fillMaxWidth()
            .then(depthModifier)
            .clip(RoundedCornerShape(if (isLandscape) 22.dp else 24.dp))
            .combinedClickable(
                onClick = onCardTap,
                onDoubleClick = onCardDoubleTap,
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .onPlaced { coords ->
                    cardCoordsRef.value = coords
                    if (isActive && activeWordBounds != null) {
                        activeWordBounds.bindCard(card.key, timings.size)
                    }
                }
                .padding(
                    horizontal = if (isActive) 20.dp else 16.dp,
                    vertical = when {
                        isLandscape && isActive -> 15.dp
                        isLandscape -> 12.dp
                        isActive -> 18.dp
                        else -> 14.dp
                    },
                ),
            verticalArrangement = Arrangement.spacedBy(
                when {
                    isLandscape && isActive -> 10.dp
                    isLandscape -> 7.dp
                    isActive -> 14.dp
                    else -> 10.dp
                },
            ),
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
                        fontSize = if (isLandscape) 11.5.sp else 12.sp,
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
                                text = appString(R.string.badge_ad),
                                fontFamily = CloisFonts.RedHatDisplay,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                }

                if (gestureHintsEnabled && !isLandscape) {
                    if (isActive) {
                        val activeHint = if (card.primarySegment.id > 0 && card.primarySegment.id % 4 == 0) {
                            appString(R.string.hint_double_tap_replay)
                        } else {
                            appString(R.string.hint_tap_any_word)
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
                                imageVector = CloisIcons.Replay,
                                contentDescription = null,
                                tint = colors.primary,
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = appString(R.string.hint_replay_line),
                                fontFamily = CloisFonts.RedHatDisplay,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.primary,
                            )
                        }
                    }
                }
            }

            if (isLandscape) {
                val density = LocalDensity.current
                val hasEnglishContent = card.primarySegment.en.isNotBlank() ||
                    (isActive && card.primarySegment.notes.isNotEmpty())
                val showEnglishSide = landscapeTranslationOpen && hasEnglishContent
                val targetEnglishWidthPx = with(density) { landscapeEnglishColumnWidthDp.toPx() }
                var rightPaneWidthPx by remember(card.key) {
                    mutableIntStateOf(if (showEnglishSide) targetEnglishWidthPx.roundToInt() else 0)
                }

                LaunchedEffect(showEnglishSide) {
                    if (!showEnglishSide) {
                        delay(200)
                        rightPaneWidthPx = 0
                    }
                }

                val leftEndPadding by animateDpAsState(
                    targetValue = if (showEnglishSide) 16.dp else 0.dp,
                    animationSpec = tween(durationMillis = if (showEnglishSide) 240 else 160),
                    label = "landscapeIrishEndPadding",
                )
                val dividerColor = colors.outlineVariant.copy(alpha = if (isActive) 0.72f else 0.45f)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .drawBehind {
                            if (rightPaneWidthPx > 4) {
                                val dividerX = (size.width - rightPaneWidthPx.toFloat())
                                    .coerceIn(0f, size.width)
                                val alphaFactor = (rightPaneWidthPx.toFloat() / targetEnglishWidthPx.coerceAtLeast(1f))
                                    .coerceIn(0f, 1f)
                                drawLine(
                                    color = dividerColor.copy(alpha = dividerColor.alpha * alphaFactor),
                                    start = Offset(dividerX, 2.dp.toPx()),
                                    end = Offset(dividerX, size.height - 2.dp.toPx()),
                                    strokeWidth = 1.dp.toPx(),
                                )
                            }
                        },
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = leftEndPadding),
                    ) {
                        IrishTranscriptContent(
                            timings = timings,
                            turnSlices = turnSlices,
                            cardStartUtcMs = card.startUtcMs,
                            syncedUtcMs = syncedUtcMs,
                            isActive = isActive,
                            wordHighlightingEnabled = wordHighlightingEnabled,
                            inspectedWord = inspectedWord,
                            fontSizeSp = if (isActive) 22.sp else 17.sp,
                            lineHeightSp = if (isActive) 30.sp else 24.sp,
                            onWordClick = onWordClick,
                            onWordPlaced = reportWordPlaced,
                        )
                    }

                    AnimatedVisibility(
                        visible = showEnglishSide,
                        enter = expandHorizontally(
                            animationSpec = tween(
                                durationMillis = 260,
                                easing = CubicBezierEasing(0.2f, 0f, 0f, 1f),
                            ),
                            expandFrom = Alignment.Start,
                        ) + fadeIn(animationSpec = tween(durationMillis = 200, delayMillis = 40)),
                        exit = shrinkHorizontally(
                            animationSpec = tween(
                                durationMillis = 180,
                                easing = CubicBezierEasing(0.3f, 0f, 1f, 1f),
                            ),
                            shrinkTowards = Alignment.Start,
                        ) + fadeOut(animationSpec = tween(durationMillis = 110)),
                        modifier = Modifier.onSizeChanged { rightPaneWidthPx = it.width },
                    ) {
                        Column(
                            modifier = Modifier
                                .width(landscapeEnglishColumnWidthDp)
                                .padding(start = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            if (card.primarySegment.en.isNotBlank()) {
                                Text(
                                    text = card.primarySegment.en,
                                    fontFamily = CloisFonts.RedHatDisplay,
                                    fontSize = if (isActive) 16.5.sp else 14.sp,
                                    lineHeight = if (isActive) 23.5.sp else 20.sp,
                                    color = if (isActive) {
                                        colors.onSurfaceVariant
                                    } else {
                                        colors.onSurfaceVariant.copy(alpha = 0.82f)
                                    },
                                )
                            }
                            if (card.primarySegment.notes.isNotEmpty() && isActive) {
                                PhraseNoteChips(
                                    notes = card.primarySegment.notes,
                                    onPhraseNoteClick = onPhraseNoteClick,
                                )
                            }
                        }
                    }
                }
            } else {
                // Kinetic Irish Transcript (uniform weight & horizontal padding — zero line-wrap jitter)
                IrishTranscriptContent(
                    timings = timings,
                    turnSlices = turnSlices,
                    cardStartUtcMs = card.startUtcMs,
                    syncedUtcMs = syncedUtcMs,
                    isActive = isActive,
                    wordHighlightingEnabled = wordHighlightingEnabled,
                    inspectedWord = inspectedWord,
                    fontSizeSp = if (isActive) 19.5.sp else 16.sp,
                    lineHeightSp = if (isActive) 26.sp else 23.sp,
                    onWordClick = onWordClick,
                    onWordPlaced = reportWordPlaced,
                )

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
                    PhraseNoteChips(
                        notes = card.primarySegment.notes,
                        onPhraseNoteClick = onPhraseNoteClick,
                    )
                }
            }
        }
    }
}

@Composable
private fun IrishTranscriptContent(
    timings: List<WordTiming>,
    turnSlices: List<eu.cloisfeicgaeilge.data.SpeakerTurnSlice>,
    cardStartUtcMs: Long,
    syncedUtcMs: Long,
    isActive: Boolean,
    wordHighlightingEnabled: Boolean,
    inspectedWord: InspectedWord?,
    fontSizeSp: androidx.compose.ui.unit.TextUnit,
    lineHeightSp: androidx.compose.ui.unit.TextUnit,
    onWordClick: (String) -> Unit,
    onWordPlaced: ((Int, LayoutCoordinates) -> Unit)? = null,
) {
    val colors = CloisTheme.colors
    if (turnSlices.size >= 2) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            turnSlices.forEachIndexed { sliceIdx, slice ->
                val firstWt = timings[slice.startWordIndex]
                val lastWt = timings[slice.endWordIndexExclusive - 1]
                val isLeadInTurn = sliceIdx == 0 &&
                    firstWt.startUtcMs <= cardStartUtcMs + 100L &&
                    syncedUtcMs >= cardStartUtcMs - 400L &&
                    syncedUtcMs < firstWt.startUtcMs
                val isTurnActive = wordHighlightingEnabled && isActive && (
                    (syncedUtcMs >= firstWt.startUtcMs &&
                        (syncedUtcMs < lastWt.endUtcMs ||
                            (sliceIdx == turnSlices.lastIndex && syncedUtcMs <= lastWt.endUtcMs))) ||
                        isLeadInTurn
                    )
                val baseRailColor = when (slice.speaker % 3) {
                    0 -> colors.primary
                    1 -> colors.secondary
                    else -> colors.outline
                }
                val railAlpha by animateFloatAsState(
                    targetValue = when {
                        isTurnActive -> 0.95f
                        isActive -> 0.42f
                        else -> 0.28f
                    },
                    animationSpec = tween(durationMillis = 120),
                    label = "speakerRailAlpha",
                )
                val railColor = baseRailColor.copy(alpha = railAlpha)
                WordFlowBlock(
                    timings = timings,
                    startIndex = slice.startWordIndex,
                    endIndexExclusive = slice.endWordIndexExclusive,
                    cardStartUtcMs = cardStartUtcMs,
                    syncedUtcMs = syncedUtcMs,
                    isActive = isActive,
                    wordHighlightingEnabled = wordHighlightingEnabled,
                    inspectedWord = inspectedWord,
                    fontSizeSp = fontSizeSp,
                    lineHeightSp = lineHeightSp,
                    onWordClick = onWordClick,
                    onWordPlaced = onWordPlaced,
                    modifier = Modifier
                        .fillMaxWidth()
                        .drawBehind {
                            val barW = 2.5.dp.toPx()
                            val vInset = 3.dp.toPx()
                            val barH = (size.height - vInset * 2f).coerceAtLeast(barW * 2f)
                            drawRoundRect(
                                color = railColor,
                                topLeft = Offset(0f, vInset),
                                size = Size(barW, barH),
                                cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                            )
                        }
                        .padding(start = 10.dp),
                )
            }
        }
    } else {
        WordFlowBlock(
            timings = timings,
            startIndex = 0,
            endIndexExclusive = timings.size,
            cardStartUtcMs = cardStartUtcMs,
            syncedUtcMs = syncedUtcMs,
            isActive = isActive,
            wordHighlightingEnabled = wordHighlightingEnabled,
            inspectedWord = inspectedWord,
            fontSizeSp = fontSizeSp,
            lineHeightSp = lineHeightSp,
            onWordClick = onWordClick,
            onWordPlaced = onWordPlaced,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PhraseNoteChips(
    notes: List<String>,
    onPhraseNoteClick: (String) -> Unit,
) {
    val colors = CloisTheme.colors
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        notes.forEach { note ->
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
                        imageVector = CloisIcons.LightbulbOutlined,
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WordFlowBlock(
    timings: List<WordTiming>,
    startIndex: Int,
    endIndexExclusive: Int,
    cardStartUtcMs: Long,
    syncedUtcMs: Long,
    isActive: Boolean,
    wordHighlightingEnabled: Boolean,
    inspectedWord: InspectedWord?,
    fontSizeSp: androidx.compose.ui.unit.TextUnit,
    lineHeightSp: androidx.compose.ui.unit.TextUnit,
    onWordClick: (String) -> Unit,
    onWordPlaced: ((Int, LayoutCoordinates) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val colors = CloisTheme.colors
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(1.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        for (wordIndex in startIndex until endIndexExclusive) {
            val wt = timings[wordIndex]
            val isCurrentWord = wordHighlightingEnabled && isActive &&
                isWordActiveAt(timings, wordIndex, cardStartUtcMs, syncedUtcMs)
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
                    .then(
                        if (onWordPlaced != null) {
                            Modifier.onPlaced { onWordPlaced(wordIndex, it) }
                        } else {
                            Modifier
                        },
                    )
                    .clip(RoundedCornerShape(7.dp))
                    .background(wordBg)
                    .clickable { onWordClick(wt.token) }
                    .padding(horizontal = 3.dp),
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
    isLandscape: Boolean = false,
    onCardTap: () -> Unit,
    onCardDoubleTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = CloisTheme.colors
    val isEnglish = card.primarySegment.ga.contains("Spoken English", ignoreCase = true)
    val musicLabel = if (isEnglish) appString(R.string.label_spoken_english) else appString(R.string.label_music)
    val harpDesc = appString(R.string.cd_music_harp)
    val breakHeadline = appString(R.string.music_break_headline)
    val breakBody = appString(R.string.music_break_body)

    if (showExpandedArtwork && !isEnglish) {
        Surface(
            color = colors.elevatedCard,
            shape = RoundedCornerShape(if (isLandscape) 22.dp else 24.dp),
            border = BorderStroke(
                1.dp,
                if (isActive) colors.primary.copy(alpha = 0.34f) else colors.outlineVariant,
            ),
            shadowElevation = if (colors.isDark) 0.dp else 2.dp,
            modifier = modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(if (isLandscape) 22.dp else 24.dp))
                .combinedClickable(
                    onClick = onCardTap,
                    onDoubleClick = onCardDoubleTap,
                ),
        ) {
            if (isLandscape) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                ) {
                    Image(
                        painter = painterResource(id = musicHarpRes()),
                        contentDescription = harpDesc,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .width(204.dp)
                            .fillMaxHeight(),
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 20.dp, vertical = 14.dp),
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
                                    imageVector = CloisIcons.MusicNote,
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
                                maxHeight = 26.dp,
                                barWidth = 2.6.dp,
                                barSpacing = 2.8.dp,
                            )
                        }
                        Text(
                            text = breakHeadline,
                            fontFamily = CloisFonts.Newsreader,
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Medium,
                            lineHeight = 28.sp,
                            color = colors.onSurface,
                        )
                        Text(
                            text = breakBody,
                            fontFamily = CloisFonts.RedHatDisplay,
                            fontSize = 13.5.sp,
                            lineHeight = 19.5.sp,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            } else {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Image(
                        painter = painterResource(id = musicHarpRes()),
                        contentDescription = harpDesc,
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
                                    imageVector = CloisIcons.MusicNote,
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
                            text = breakHeadline,
                            fontFamily = CloisFonts.Newsreader,
                            fontSize = 23.sp,
                            fontWeight = FontWeight.Medium,
                            lineHeight = 30.sp,
                            color = colors.onSurface,
                        )
                        Text(
                            text = breakBody,
                            fontFamily = CloisFonts.RedHatDisplay,
                            fontSize = 14.sp,
                            lineHeight = 20.5.sp,
                            color = colors.onSurfaceVariant,
                        )
                    }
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
                        imageVector = CloisIcons.MusicNote,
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
    showEnglish: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = CloisTheme.colors
    val language = LocalAppLanguage.current
    val gapSec = ((card.endUtcMs - card.startUtcMs) / 1000L).coerceAtLeast(1L)
    val durLabel = formatDurationSec(gapSec, language)
    val showSubline = when (language) {
        AppLanguage.ENGLISH -> showEnglish
        AppLanguage.IRISH -> card.isAudioMissedGap
    }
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
                    imageVector = CloisIcons.Pause,
                    contentDescription = null,
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = if (card.isAudioMissedGap) {
                        appString(R.string.gap_audio_missed_ga, durLabel)
                    } else {
                        appString(R.string.gap_subtitles_paused_ga, durLabel)
                    },
                    fontFamily = CloisFonts.Newsreader,
                    fontSize = 14.5.sp,
                    fontStyle = FontStyle.Italic,
                    color = colors.onSurfaceVariant,
                )
            }
            if (showSubline) {
                Text(
                    text = if (card.isAudioMissedGap) {
                        appString(R.string.gap_audio_missed_sub, durLabel)
                    } else {
                        appString(R.string.gap_subtitles_paused_sub, durLabel)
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
                    text = appString(R.string.quota_card_eyebrow),
                    fontFamily = CloisFonts.RedHatDisplay,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp,
                    color = colors.secondary,
                )
            }
            Text(
                text = appString(R.string.quota_card_headline),
                fontFamily = CloisFonts.Newsreader,
                fontSize = 19.sp,
                fontWeight = FontWeight.Medium,
                lineHeight = 25.sp,
                color = colors.onSurface,
            )
            Text(
                text = appString(R.string.quota_card_body),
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
