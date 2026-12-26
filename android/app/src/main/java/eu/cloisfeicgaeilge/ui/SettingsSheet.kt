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

private const val PRIVACY_POLICY_URL = "https://cloisfeicgaeilge.eu/privacy"

@Composable
internal fun SyncModalSystemBars(isDark: Boolean) {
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
                    text = "Licenses",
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
                        imageVector = CloisIcons.Close,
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

        // 4. Open Source Licenses & Privacy Policy Card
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
                .clip(RoundedCornerShape(20.dp)),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showLicensesDialog = true }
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
                            text = "Open Source Licenses",
                            fontFamily = CloisFonts.RedHatDisplay,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onSurface,
                        )
                        Text(
                            text = "v$appVersionShort · Apache 2.0 & OFL fonts",
                            fontFamily = CloisFonts.RedHatDisplay,
                            fontSize = 12.sp,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    Icon(
                        imageVector = CloisIcons.InfoOutlined,
                        contentDescription = "Open source licenses",
                        tint = colors.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                HorizontalDivider(
                    thickness = 1.dp,
                    color = colors.outlineVariant.copy(alpha = 0.65f),
                    modifier = Modifier.padding(horizontal = 14.dp),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse(PRIVACY_POLICY_URL))
                                )
                            }.onFailure {
                                Toast.makeText(
                                    context,
                                    "No browser app found to open privacy policy",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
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
                            text = "Privacy Policy",
                            fontFamily = CloisFonts.RedHatDisplay,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onSurface,
                        )
                        Text(
                            text = "cloisfeicgaeilge.eu/privacy",
                            fontFamily = CloisFonts.RedHatDisplay,
                            fontSize = 12.sp,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    Icon(
                        imageVector = CloisIcons.OpenInNew,
                        contentDescription = "Open privacy policy in browser",
                        tint = colors.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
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
                            imageVector = CloisIcons.ExpandMore,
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
                                                imageVector = CloisIcons.Refresh,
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
