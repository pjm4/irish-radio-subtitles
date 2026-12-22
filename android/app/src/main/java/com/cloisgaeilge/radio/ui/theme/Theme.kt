package com.cloisgaeilge.radio.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.cloisgaeilge.radio.R

enum class AppThemeMode { SYSTEM, LIGHT, DARK }

object CloisFonts {
    val Newsreader: FontFamily = FontFamily(
        Font(R.font.newsreader_regular, FontWeight.Normal, FontStyle.Normal),
        Font(R.font.newsreader_medium, FontWeight.Medium, FontStyle.Normal),
        Font(R.font.newsreader_semibold, FontWeight.SemiBold, FontStyle.Normal),
        Font(R.font.newsreader_italic, FontWeight.Normal, FontStyle.Italic),
    )

    val RedHatDisplay: FontFamily = FontFamily(
        Font(R.font.red_hat_display_regular, FontWeight.Normal, FontStyle.Normal),
        Font(R.font.red_hat_display_medium, FontWeight.Medium, FontStyle.Normal),
        Font(R.font.red_hat_display_semibold, FontWeight.SemiBold, FontStyle.Normal),
        Font(R.font.red_hat_display_bold, FontWeight.Bold, FontStyle.Normal),
    )

    val RedditMono: FontFamily = FontFamily(
        Font(R.font.reddit_mono_regular, FontWeight.Normal, FontStyle.Normal),
        Font(R.font.reddit_mono_medium, FontWeight.Medium, FontStyle.Normal),
        Font(R.font.reddit_mono_semibold, FontWeight.SemiBold, FontStyle.Normal),
    )
}

@Immutable
data class CloisColors(
    val isDark: Boolean,
    val accent: Color,
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val secondary: Color,
    val onSecondary: Color,
    val secondaryContainer: Color,
    val onSecondaryContainer: Color,
    val tertiary: Color,
    val onTertiary: Color,
    val tertiaryContainer: Color,
    val onTertiaryContainer: Color,
    val error: Color,
    val onError: Color,
    val errorContainer: Color,
    val onErrorContainer: Color,
    val background: Color,
    val onBackground: Color,
    val surface: Color,
    val surfaceDim: Color,
    val surfaceBright: Color,
    val surfaceContainerLowest: Color,
    val surfaceContainerLow: Color,
    val surfaceContainer: Color,
    val surfaceContainerHigh: Color,
    val surfaceContainerHighest: Color,
    val onSurface: Color,
    val surfaceVariant: Color,
    val onSurfaceVariant: Color,
    val outline: Color,
    val outlineVariant: Color,
    val inverseSurface: Color,
    val inverseOnSurface: Color,
    val inversePrimary: Color,
    // Semantic convenience tokens derived directly from Stitch DESIGN.md
    val elevatedCard: Color,
    val wordActiveBg: Color,
    val wordActiveText: Color,
    val idiomChipBg: Color,
    val idiomChipBorder: Color,
    val liveBadgeBg: Color,
    val liveBadgeBorder: Color,
    val dockBg: Color,
)

val AranLinenLightColors = CloisColors(
    isDark = false,
    accent = Color(0xFFE07A5F),
    primary = Color(0xFF004349),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF0D5C63),
    onPrimaryContainer = Color(0xFF90D2DA),
    secondary = Color(0xFF9A442D),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFFC9174),
    onSecondaryContainer = Color(0xFF742814),
    tertiary = Color(0xFF5C310D),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFF784722),
    onTertiaryContainer = Color(0xFFFCB88A),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF93000A),
    background = Color(0xFFF6FAFB),
    onBackground = Color(0xFF181C1D),
    surface = Color(0xFFF6FAFB),
    surfaceDim = Color(0xFFD6DBDC),
    surfaceBright = Color(0xFFF6FAFB),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF0F4F5),
    surfaceContainer = Color(0xFFEAEFF0),
    surfaceContainerHigh = Color(0xFFE5E9EA),
    surfaceContainerHighest = Color(0xFFDFE3E4),
    onSurface = Color(0xFF181C1D),
    surfaceVariant = Color(0xFFDBE4E5),
    onSurfaceVariant = Color(0xFF3F484A),
    outline = Color(0xFF6F797A),
    outlineVariant = Color(0xFFBFC8C9),
    inverseSurface = Color(0xFF2C3132),
    inverseOnSurface = Color(0xFFEDF1F2),
    inversePrimary = Color(0xFF8FD1D9),
    elevatedCard = Color(0xFFFFFFFF),
    wordActiveBg = Color(0xFF004349).copy(alpha = 0.15f),
    wordActiveText = Color(0xFF004349),
    idiomChipBg = Color(0xFFFC9174).copy(alpha = 0.28f),
    idiomChipBorder = Color(0xFF9A442D).copy(alpha = 0.22f),
    liveBadgeBg = Color(0xFFFC9174).copy(alpha = 0.34f),
    liveBadgeBorder = Color(0xFF9A442D).copy(alpha = 0.28f),
    dockBg = Color(0xFFFFFFFF).copy(alpha = 0.96f),
)

val GaeltachtNightDarkColors = CloisColors(
    isDark = true,
    accent = Color(0xFFE07A5F),
    primary = Color(0xFF8FD1D9),
    onPrimary = Color(0xFF00363B),
    primaryContainer = Color(0xFF0D5C63),
    onPrimaryContainer = Color(0xFF90D2DA),
    secondary = Color(0xFFFFB4A1),
    onSecondary = Color(0xFF5D1805),
    secondaryContainer = Color(0xFF7F301B),
    onSecondaryContainer = Color(0xFFFFA087),
    tertiary = Color(0xFFFCB889),
    onTertiary = Color(0xFF4E2503),
    tertiaryContainer = Color(0xFF784722),
    onTertiaryContainer = Color(0xFFFCB88A),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF0F1415),
    onBackground = Color(0xFFDFE3E4),
    surface = Color(0xFF0F1415),
    surfaceDim = Color(0xFF0F1415),
    surfaceBright = Color(0xFF353A3B),
    surfaceContainerLowest = Color(0xFF0A0F10),
    surfaceContainerLow = Color(0xFF181C1D),
    surfaceContainer = Color(0xFF1C2021),
    surfaceContainerHigh = Color(0xFF262B2C),
    surfaceContainerHighest = Color(0xFF313637),
    onSurface = Color(0xFFDFE3E4),
    surfaceVariant = Color(0xFF3F484A),
    onSurfaceVariant = Color(0xFFBFC8C9),
    outline = Color(0xFF899294),
    outlineVariant = Color(0xFF3F484A),
    inverseSurface = Color(0xFFDFE3E4),
    inverseOnSurface = Color(0xFF2C3132),
    inversePrimary = Color(0xFF20686F),
    elevatedCard = Color(0xFF1C2021),
    wordActiveBg = Color(0xFF8FD1D9).copy(alpha = 0.22f),
    wordActiveText = Color(0xFF8FD1D9),
    idiomChipBg = Color(0xFF7F301B).copy(alpha = 0.42f),
    idiomChipBorder = Color(0xFFFFB4A1).copy(alpha = 0.30f),
    liveBadgeBg = Color(0xFF7F301B).copy(alpha = 0.44f),
    liveBadgeBorder = Color(0xFFFFB4A1).copy(alpha = 0.32f),
    dockBg = Color(0xFF181C1D).copy(alpha = 0.96f),
)

private val AranLightMaterialScheme = lightColorScheme(
    primary = AranLinenLightColors.primary,
    onPrimary = AranLinenLightColors.onPrimary,
    primaryContainer = AranLinenLightColors.primaryContainer,
    onPrimaryContainer = AranLinenLightColors.onPrimaryContainer,
    secondary = AranLinenLightColors.secondary,
    onSecondary = AranLinenLightColors.onSecondary,
    secondaryContainer = AranLinenLightColors.secondaryContainer,
    onSecondaryContainer = AranLinenLightColors.onSecondaryContainer,
    tertiary = AranLinenLightColors.tertiary,
    onTertiary = AranLinenLightColors.onTertiary,
    tertiaryContainer = AranLinenLightColors.tertiaryContainer,
    onTertiaryContainer = AranLinenLightColors.onTertiaryContainer,
    error = AranLinenLightColors.error,
    onError = AranLinenLightColors.onError,
    errorContainer = AranLinenLightColors.errorContainer,
    onErrorContainer = AranLinenLightColors.onErrorContainer,
    background = AranLinenLightColors.background,
    onBackground = AranLinenLightColors.onBackground,
    surface = AranLinenLightColors.surface,
    onSurface = AranLinenLightColors.onSurface,
    surfaceVariant = AranLinenLightColors.surfaceVariant,
    onSurfaceVariant = AranLinenLightColors.onSurfaceVariant,
    outline = AranLinenLightColors.outline,
    outlineVariant = AranLinenLightColors.outlineVariant,
    inverseSurface = AranLinenLightColors.inverseSurface,
    inverseOnSurface = AranLinenLightColors.inverseOnSurface,
    inversePrimary = AranLinenLightColors.inversePrimary,
)

private val GaeltachtDarkMaterialScheme = darkColorScheme(
    primary = GaeltachtNightDarkColors.primary,
    onPrimary = GaeltachtNightDarkColors.onPrimary,
    primaryContainer = GaeltachtNightDarkColors.primaryContainer,
    onPrimaryContainer = GaeltachtNightDarkColors.onPrimaryContainer,
    secondary = GaeltachtNightDarkColors.secondary,
    onSecondary = GaeltachtNightDarkColors.onSecondary,
    secondaryContainer = GaeltachtNightDarkColors.secondaryContainer,
    onSecondaryContainer = GaeltachtNightDarkColors.onSecondaryContainer,
    tertiary = GaeltachtNightDarkColors.tertiary,
    onTertiary = GaeltachtNightDarkColors.onTertiary,
    tertiaryContainer = GaeltachtNightDarkColors.tertiaryContainer,
    onTertiaryContainer = GaeltachtNightDarkColors.onTertiaryContainer,
    error = GaeltachtNightDarkColors.error,
    onError = GaeltachtNightDarkColors.onError,
    errorContainer = GaeltachtNightDarkColors.errorContainer,
    onErrorContainer = GaeltachtNightDarkColors.onErrorContainer,
    background = GaeltachtNightDarkColors.background,
    onBackground = GaeltachtNightDarkColors.onBackground,
    surface = GaeltachtNightDarkColors.surface,
    onSurface = GaeltachtNightDarkColors.onSurface,
    surfaceVariant = GaeltachtNightDarkColors.surfaceVariant,
    onSurfaceVariant = GaeltachtNightDarkColors.onSurfaceVariant,
    outline = GaeltachtNightDarkColors.outline,
    outlineVariant = GaeltachtNightDarkColors.outlineVariant,
    inverseSurface = GaeltachtNightDarkColors.inverseSurface,
    inverseOnSurface = GaeltachtNightDarkColors.inverseOnSurface,
    inversePrimary = GaeltachtNightDarkColors.inversePrimary,
)

val CloisTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = CloisFonts.Newsreader,
        fontWeight = FontWeight.SemiBold,
        fontSize = 28.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.25).sp,
    ),
    headlineLarge = TextStyle(
        fontFamily = CloisFonts.Newsreader,
        fontWeight = FontWeight.Medium,
        fontSize = 26.sp,
        lineHeight = 34.sp,
        letterSpacing = (-0.2).sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = CloisFonts.Newsreader,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 25.sp,
        letterSpacing = (-0.15).sp,
    ),
    titleMedium = TextStyle(
        fontFamily = CloisFonts.RedHatDisplay,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = CloisFonts.Newsreader,
        fontWeight = FontWeight.Medium,
        fontSize = 20.sp,
        lineHeight = 30.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = CloisFonts.RedHatDisplay,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = CloisFonts.RedHatDisplay,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        letterSpacing = 0.1.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = CloisFonts.RedHatDisplay,
        fontWeight = FontWeight.Medium,
        fontSize = 12.5.sp,
        lineHeight = 17.sp,
        letterSpacing = 0.15.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = CloisFonts.RedHatDisplay,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.2.sp,
    ),
)

val LocalCloisColors = staticCompositionLocalOf { AranLinenLightColors }

object CloisTheme {
    val colors: CloisColors
        @Composable
        @ReadOnlyComposable
        get() = LocalCloisColors.current
}

@Composable
fun CloisGaeilgeTheme(
    themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    content: @Composable () -> Unit,
) {
    val isDark = when (themeMode) {
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val cloisColors = if (isDark) GaeltachtNightDarkColors else AranLinenLightColors
    val materialScheme = if (isDark) GaeltachtDarkMaterialScheme else AranLightMaterialScheme

    CompositionLocalProvider(LocalCloisColors provides cloisColors) {
        MaterialTheme(
            colorScheme = materialScheme,
            typography = CloisTypography,
            content = content,
        )
    }
}
