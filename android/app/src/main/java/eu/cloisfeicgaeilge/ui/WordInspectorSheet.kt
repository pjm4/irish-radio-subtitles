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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WordInspectorBottomSheet(word: InspectedWord, onDismiss: () -> Unit) {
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WordInspectorSheetContent(
    word: InspectedWord,
    onDismiss: () -> Unit,
) {
    val colors = CloisTheme.colors
    val context = LocalContext.current
    val language = LocalAppLanguage.current
    val res = appResources()
    val isIrishUi = language == AppLanguage.IRISH
    val dictForm = word.effectiveDictionaryForm
    val showBase = !dictForm.equals(word.surface, ignoreCase = true)
    val mutationNoteText = formatMutationNote(word, res)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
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
                            text = appString(R.string.word_base_form, dictForm),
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
                            text = localizePartOfSpeech(pos, language),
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
                        imageVector = CloisIcons.Close,
                        contentDescription = appString(R.string.cd_close_word_definition),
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
                                text = appString(R.string.word_translating),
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
                            text = word.translationError?.let { localizeErrorMessage(it, res) }
                                ?: appString(R.string.word_fallback_hint),
                            fontFamily = CloisFonts.RedHatDisplay,
                            fontSize = 13.5.sp,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }

                mutationNoteText?.let { note ->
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
                Toast.makeText(
                    context,
                    res.getString(R.string.toast_no_browser_dictionary),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            DictionaryLinkChip(
                label = appString(R.string.dict_teanglann),
                onClick = { openUrl(word.teanglannUrl(isIrishUi)) },
                modifier = Modifier.weight(1f),
            )
            DictionaryLinkChip(
                label = appString(R.string.dict_focloir),
                onClick = { openUrl(word.focloirUrl(isIrishUi)) },
                modifier = Modifier.weight(1f),
            )
            DictionaryLinkChip(
                label = appString(R.string.dict_grammar),
                onClick = { openUrl(word.grammarUrl(isIrishUi)) },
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
                imageVector = CloisIcons.OpenInNew,
                contentDescription = null,
                tint = colors.primary,
                modifier = Modifier.size(13.dp),
            )
        }
    }
}
