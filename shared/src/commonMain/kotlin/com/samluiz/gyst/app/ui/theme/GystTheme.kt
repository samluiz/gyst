package com.samluiz.gyst.app

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import gyst.shared.generated.resources.Res
import gyst.shared.generated.resources.ibm_plex_sans_medium
import gyst.shared.generated.resources.ibm_plex_sans_regular
import gyst.shared.generated.resources.ibm_plex_sans_semibold
import gyst.shared.generated.resources.plus_jakarta_sans_bold
import gyst.shared.generated.resources.plus_jakarta_sans_semibold
import org.jetbrains.compose.resources.Font

enum class GystThemePreset(
    val id: String,
    val isDark: Boolean,
    val previewBackground: Color,
    val previewSurface: Color,
    val previewAccent: Color,
) {
    OBSIDIAN_BRASS(
        id = "obsidian_brass",
        isDark = true,
        previewBackground = Color(0xFF111210),
        previewSurface = Color(0xFF191B18),
        previewAccent = Color(0xFFD4AF6A),
    ),
    PAPER_EDITORIAL(
        id = "paper_editorial",
        isDark = false,
        previewBackground = Color(0xFFF7F5F0),
        previewSurface = Color(0xFFEFECE4),
        previewAccent = Color(0xFF1E4D3B),
    ),
    MIDNIGHT_SLATE(
        id = "midnight_slate",
        isDark = true,
        previewBackground = Color(0xFF0E131B),
        previewSurface = Color(0xFF161D28),
        previewAccent = Color(0xFF7AA7E8),
    ),
    MATCHA_SAGE(
        id = "matcha_sage",
        isDark = false,
        previewBackground = Color(0xFFF2F5F1),
        previewSurface = Color(0xFFE6EDE4),
        previewAccent = Color(0xFF2E6B50),
    ),
    NORDIC_ESPRESSO(
        id = "nordic_espresso",
        isDark = true,
        previewBackground = Color(0xFF161210),
        previewSurface = Color(0xFF221C18),
        previewAccent = Color(0xFFD89C6A),
    ),
    OLED_PITCH(
        id = "oled_pitch",
        isDark = true,
        previewBackground = Color(0xFF000000),
        previewSurface = Color(0xFF0D0E0D),
        previewAccent = Color(0xFFD8D4C8),
    ),
    ;

    companion object {
        fun fromId(raw: String?): GystThemePreset =
            when (raw?.lowercase()) {
                "obsidian_brass", "dark" -> OBSIDIAN_BRASS
                "paper_editorial", "light" -> PAPER_EDITORIAL
                "midnight_slate" -> MIDNIGHT_SLATE
                "matcha_sage" -> MATCHA_SAGE
                "nordic_espresso" -> NORDIC_ESPRESSO
                "oled_pitch", "amoled" -> OLED_PITCH
                else -> OBSIDIAN_BRASS
            }
    }
}

@Immutable
data class GystExtendedPalette(
    val positive: Color,
    val negative: Color,
    val warning: Color,
    val accent: Color,
    val hairline: Color,
    val surfaceSubtle: Color,
    val surfaceElevated: Color,
    val chartIncome: Color,
    val chartExpense: Color,
    val chartCommitments: Color,
    val chartFreeLine: Color,
    val chartSeries: List<Color>,
)

private val ObsidianBrassScheme: ColorScheme =
    darkColorScheme(
        primary = Color(0xFFD4AF6A),
        onPrimary = Color(0xFF18150E),
        primaryContainer = Color(0xFF282319),
        onPrimaryContainer = Color(0xFFF3E7CE),
        secondary = Color(0xFFC2BDB2),
        onSecondary = Color(0xFF151614),
        tertiary = Color(0xFF7AD2A3),
        onTertiary = Color(0xFF0E1D15),
        background = Color(0xFF111210),
        onBackground = Color(0xFFF2F0EA),
        surface = Color(0xFF191B18),
        onSurface = Color(0xFFECEAE3),
        surfaceVariant = Color(0xFF232621),
        onSurfaceVariant = Color(0xFFAFAEA6),
        error = Color(0xFFE38374),
        onError = Color(0xFF2B100C),
        outline = Color(0xFF3E403B),
    )

private val ObsidianBrassExtended =
    GystExtendedPalette(
        positive = Color(0xFF66CA93),
        negative = Color(0xFFE38374),
        warning = Color(0xFFE2B45E),
        accent = Color(0xFFD4AF6A),
        hairline = Color(0xFF2A2D28),
        surfaceSubtle = Color(0xFF151714),
        surfaceElevated = Color(0xFF20231E),
        chartIncome = Color(0xFF66CA93),
        chartExpense = Color(0xFFD4AF6A),
        chartCommitments = Color(0xFFE08C60),
        chartFreeLine = Color(0xFFF2F0EA),
        chartSeries =
            listOf(
                Color(0xFFD4AF6A),
                Color(0xFF66CA93),
                Color(0xFF7CA8D8),
                Color(0xFFE38374),
                Color(0xFFB394D8),
                Color(0xFF7CC8C4),
                Color(0xFFD99A6C),
            ),
    )

private val PaperEditorialScheme: ColorScheme =
    lightColorScheme(
        primary = Color(0xFF1E4D3B),
        onPrimary = Color(0xFFF7F5F0),
        primaryContainer = Color(0xFFDFEBE5),
        onPrimaryContainer = Color(0xFF112E23),
        secondary = Color(0xFF47504B),
        onSecondary = Color(0xFFF7F5F0),
        tertiary = Color(0xFF9E6614),
        onTertiary = Color(0xFFFDFBF7),
        background = Color(0xFFF7F5F0),
        onBackground = Color(0xFF171C19),
        surface = Color(0xFFEFECE4),
        onSurface = Color(0xFF191E1B),
        surfaceVariant = Color(0xFFE4E0D6),
        onSurfaceVariant = Color(0xFF545A55),
        error = Color(0xFFB63E2E),
        onError = Color(0xFFFDFBF7),
        outline = Color(0xFFC5C0B5),
    )

private val PaperEditorialExtended =
    GystExtendedPalette(
        positive = Color(0xFF1F6E4A),
        negative = Color(0xFFB63E2E),
        warning = Color(0xFFA66B14),
        accent = Color(0xFF1E4D3B),
        hairline = Color(0xFFD8D3C7),
        surfaceSubtle = Color(0xFFF3F0E9),
        surfaceElevated = Color(0xFFFAF8F4),
        chartIncome = Color(0xFF1F6E4A),
        chartExpense = Color(0xFF2B3A42),
        chartCommitments = Color(0xFFB67628),
        chartFreeLine = Color(0xFF1E4D3B),
        chartSeries =
            listOf(
                Color(0xFF1E4D3B),
                Color(0xFF9E6614),
                Color(0xFF3A5F8A),
                Color(0xFFB63E2E),
                Color(0xFF6B538C),
                Color(0xFF2C7B7A),
                Color(0xFF8C5A3C),
            ),
    )

private val MidnightSlateScheme: ColorScheme =
    darkColorScheme(
        primary = Color(0xFF7AA7E8),
        onPrimary = Color(0xFF0C1524),
        primaryContainer = Color(0xFF1B283D),
        onPrimaryContainer = Color(0xFFDCE9FC),
        secondary = Color(0xFFAAB8CC),
        onSecondary = Color(0xFF101620),
        tertiary = Color(0xFF5CD0A6),
        onTertiary = Color(0xFF0A2018),
        background = Color(0xFF0E131B),
        onBackground = Color(0xFFEAF0F7),
        surface = Color(0xFF161D28),
        onSurface = Color(0xFFE3EAF3),
        surfaceVariant = Color(0xFF1F2938),
        onSurfaceVariant = Color(0xFF9AA8BC),
        error = Color(0xFFEB7D75),
        onError = Color(0xFF2B0D0B),
        outline = Color(0xFF334054),
    )

private val MidnightSlateExtended =
    GystExtendedPalette(
        positive = Color(0xFF5CD0A6),
        negative = Color(0xFFEB7D75),
        warning = Color(0xFFE6BE6A),
        accent = Color(0xFF7AA7E8),
        hairline = Color(0xFF243044),
        surfaceSubtle = Color(0xFF121822),
        surfaceElevated = Color(0xFF1C2534),
        chartIncome = Color(0xFF5CD0A6),
        chartExpense = Color(0xFF7AA7E8),
        chartCommitments = Color(0xFFE6BE6A),
        chartFreeLine = Color(0xFFEAF0F7),
        chartSeries =
            listOf(
                Color(0xFF7AA7E8),
                Color(0xFF5CD0A6),
                Color(0xFFE6BE6A),
                Color(0xFFEB7D75),
                Color(0xFFA78CE8),
                Color(0xFF5EC2D6),
                Color(0xFFDF986E),
            ),
    )

private val MatchaSageScheme: ColorScheme =
    lightColorScheme(
        primary = Color(0xFF2E6B50),
        onPrimary = Color(0xFFF4F7F3),
        primaryContainer = Color(0xFFD9EAE0),
        onPrimaryContainer = Color(0xFF153628),
        secondary = Color(0xFF4D6055),
        onSecondary = Color(0xFFF4F7F3),
        tertiary = Color(0xFF9C6D24),
        onTertiary = Color(0xFFFAFBF9),
        background = Color(0xFFF2F5F1),
        onBackground = Color(0xFF16211B),
        surface = Color(0xFFE6EDE4),
        onSurface = Color(0xFF18241E),
        surfaceVariant = Color(0xFFDCE5DA),
        onSurfaceVariant = Color(0xFF4E5E54),
        error = Color(0xFFB44237),
        onError = Color(0xFFFAFBF9),
        outline = Color(0xFFB7C4B6),
    )

private val MatchaSageExtended =
    GystExtendedPalette(
        positive = Color(0xFF266F4B),
        negative = Color(0xFFB44237),
        warning = Color(0xFF9C6D24),
        accent = Color(0xFF2E6B50),
        hairline = Color(0xFFCFD9CD),
        surfaceSubtle = Color(0xFFECF1EA),
        surfaceElevated = Color(0xFFF8FAF7),
        chartIncome = Color(0xFF2E6B50),
        chartExpense = Color(0xFF435952),
        chartCommitments = Color(0xFFB37B2D),
        chartFreeLine = Color(0xFF1D4D38),
        chartSeries =
            listOf(
                Color(0xFF2E6B50),
                Color(0xFF9C6D24),
                Color(0xFF3E6C8A),
                Color(0xFFB44237),
                Color(0xFF6C5B8B),
                Color(0xFF3A827A),
                Color(0xFF8E6346),
            ),
    )

private val NordicEspressoScheme: ColorScheme =
    darkColorScheme(
        primary = Color(0xFFD89C6A),
        onPrimary = Color(0xFF1C130C),
        primaryContainer = Color(0xFF302319),
        onPrimaryContainer = Color(0xFFF6E3D2),
        secondary = Color(0xFFC4B3A4),
        onSecondary = Color(0xFF18130F),
        tertiary = Color(0xFF79C495),
        onTertiary = Color(0xFF0E1E14),
        background = Color(0xFF161210),
        onBackground = Color(0xFFF4ECE4),
        surface = Color(0xFF221C18),
        onSurface = Color(0xFFEEE5DC),
        surfaceVariant = Color(0xFF2E2620),
        onSurfaceVariant = Color(0xFFB6A79B),
        error = Color(0xFFE57F73),
        onError = Color(0xFF2E0F0C),
        outline = Color(0xFF4A3E36),
    )

private val NordicEspressoExtended =
    GystExtendedPalette(
        positive = Color(0xFF79C495),
        negative = Color(0xFFE57F73),
        warning = Color(0xFFE4B463),
        accent = Color(0xFFD89C6A),
        hairline = Color(0xFF352C26),
        surfaceSubtle = Color(0xFF1C1714),
        surfaceElevated = Color(0xFF29221D),
        chartIncome = Color(0xFF79C495),
        chartExpense = Color(0xFFD89C6A),
        chartCommitments = Color(0xFFE4B463),
        chartFreeLine = Color(0xFFF4ECE4),
        chartSeries =
            listOf(
                Color(0xFFD89C6A),
                Color(0xFF79C495),
                Color(0xFF8AAAD4),
                Color(0xFFE57F73),
                Color(0xFFC09AD4),
                Color(0xFF7EC0B9),
                Color(0xFFE4B463),
            ),
    )

private val OledPitchScheme: ColorScheme =
    darkColorScheme(
        primary = Color(0xFFD8D4C8),
        onPrimary = Color(0xFF000000),
        primaryContainer = Color(0xFF161716),
        onPrimaryContainer = Color(0xFFF4F3EE),
        secondary = Color(0xFFB4B2AA),
        onSecondary = Color(0xFF000000),
        tertiary = Color(0xFF6FD49E),
        onTertiary = Color(0xFF000000),
        background = Color(0xFF000000),
        onBackground = Color(0xFFF2F1EC),
        surface = Color(0xFF0D0E0D),
        onSurface = Color(0xFFECEBE6),
        surfaceVariant = Color(0xFF171917),
        onSurfaceVariant = Color(0xFFA7A6A0),
        error = Color(0xFFE58275),
        onError = Color(0xFF000000),
        outline = Color(0xFF343634),
    )

private val OledPitchExtended =
    GystExtendedPalette(
        positive = Color(0xFF6FD49E),
        negative = Color(0xFFE58275),
        warning = Color(0xFFE5BE6A),
        accent = Color(0xFFD8D4C8),
        hairline = Color(0xFF212321),
        surfaceSubtle = Color(0xFF080908),
        surfaceElevated = Color(0xFF141614),
        chartIncome = Color(0xFF6FD49E),
        chartExpense = Color(0xFFD8D4C8),
        chartCommitments = Color(0xFFE5BE6A),
        chartFreeLine = Color(0xFFF2F1EC),
        chartSeries =
            listOf(
                Color(0xFFD8D4C8),
                Color(0xFF6FD49E),
                Color(0xFF82ACE8),
                Color(0xFFE58275),
                Color(0xFFB596E0),
                Color(0xFF70C9C4),
                Color(0xFFE5BE6A),
            ),
    )

internal val LocalGystPalette = staticCompositionLocalOf { ObsidianBrassExtended }

private val GystShapes =
    Shapes(
        extraSmall = RoundedCornerShape(6.dp),
        small = RoundedCornerShape(8.dp),
        medium = RoundedCornerShape(12.dp),
        large = RoundedCornerShape(16.dp),
    )

@Composable
private fun rememberGystTypography(): Typography {
    val displayFamily =
        FontFamily(
            Font(Res.font.plus_jakarta_sans_semibold, FontWeight.SemiBold),
            Font(Res.font.plus_jakarta_sans_bold, FontWeight.Bold),
        )
    val bodyFamily =
        FontFamily(
            Font(Res.font.ibm_plex_sans_regular, FontWeight.Normal),
            Font(Res.font.ibm_plex_sans_medium, FontWeight.Medium),
            Font(Res.font.ibm_plex_sans_semibold, FontWeight.SemiBold),
        )
    return remember(displayFamily, bodyFamily) {
        Typography(
            displaySmall =
                TextStyle(
                    fontFamily = displayFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 34.sp,
                    lineHeight = 38.sp,
                    letterSpacing = (-0.8).sp,
                    fontFeatureSettings = "tnum",
                ),
            headlineLarge =
                TextStyle(
                    fontFamily = displayFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 28.sp,
                    lineHeight = 32.sp,
                    letterSpacing = (-0.5).sp,
                    fontFeatureSettings = "tnum",
                ),
            headlineMedium =
                TextStyle(
                    fontFamily = displayFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 22.sp,
                    lineHeight = 26.sp,
                    letterSpacing = (-0.3).sp,
                    fontFeatureSettings = "tnum",
                ),
            titleLarge =
                TextStyle(
                    fontFamily = displayFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 18.sp,
                    lineHeight = 23.sp,
                    letterSpacing = (-0.2).sp,
                    fontFeatureSettings = "tnum",
                ),
            titleMedium =
                TextStyle(
                    fontFamily = displayFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    lineHeight = 20.sp,
                    fontFeatureSettings = "tnum",
                ),
            titleSmall =
                TextStyle(
                    fontFamily = displayFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    letterSpacing = 0.2.sp,
                ),
            bodyLarge =
                TextStyle(
                    fontFamily = bodyFamily,
                    fontWeight = FontWeight.Normal,
                    fontSize = 15.sp,
                    lineHeight = 21.sp,
                    fontFeatureSettings = "tnum",
                ),
            bodyMedium =
                TextStyle(
                    fontFamily = bodyFamily,
                    fontWeight = FontWeight.Normal,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    fontFeatureSettings = "tnum",
                ),
            bodySmall =
                TextStyle(
                    fontFamily = bodyFamily,
                    fontWeight = FontWeight.Normal,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp,
                    fontFeatureSettings = "tnum",
                ),
            labelLarge =
                TextStyle(
                    fontFamily = bodyFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    lineHeight = 16.sp,
                    letterSpacing = 0.2.sp,
                    fontFeatureSettings = "tnum",
                ),
            labelMedium =
                TextStyle(
                    fontFamily = bodyFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 11.5.sp,
                    lineHeight = 14.sp,
                    letterSpacing = 0.4.sp,
                    fontFeatureSettings = "tnum",
                ),
            labelSmall =
                TextStyle(
                    fontFamily = bodyFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 10.5.sp,
                    lineHeight = 13.sp,
                    letterSpacing = 0.45.sp,
                    fontFeatureSettings = "tnum",
                ),
        )
    }
}

@Composable
internal fun gystPositiveColor(): Color = LocalGystPalette.current.positive

@Composable
internal fun gystWarningColor(): Color = LocalGystPalette.current.warning

@Composable
internal fun gystNegativeColor(): Color = LocalGystPalette.current.negative

@Composable
fun GystTheme(
    themeMode: String = "obsidian_brass",
    content: @Composable () -> Unit,
) {
    val preset =
        if (themeMode.equals("system", ignoreCase = true)) {
            if (isSystemInDarkTheme()) GystThemePreset.OBSIDIAN_BRASS else GystThemePreset.PAPER_EDITORIAL
        } else {
            GystThemePreset.fromId(themeMode)
        }
    val (colors, extended) =
        when (preset) {
            GystThemePreset.OBSIDIAN_BRASS -> ObsidianBrassScheme to ObsidianBrassExtended
            GystThemePreset.PAPER_EDITORIAL -> PaperEditorialScheme to PaperEditorialExtended
            GystThemePreset.MIDNIGHT_SLATE -> MidnightSlateScheme to MidnightSlateExtended
            GystThemePreset.MATCHA_SAGE -> MatchaSageScheme to MatchaSageExtended
            GystThemePreset.NORDIC_ESPRESSO -> NordicEspressoScheme to NordicEspressoExtended
            GystThemePreset.OLED_PITCH -> OledPitchScheme to OledPitchExtended
        }
    val typography = rememberGystTypography()
    CompositionLocalProvider(LocalGystPalette provides extended) {
        MaterialTheme(
            colorScheme = colors,
            typography = typography,
            shapes = GystShapes,
            content = content,
        )
    }
}
