/*
 * YumaPlayer (2026) | Modified work by MuwMix
 * ArchiveTune (2026) | Original work by © Rukamori
 * GPL-3.0 License | Contributors: see git history
 *
 * Ported from designsystem/src/main/kotlin/moe/rukamori/archivetune/ui/theme/Type.kt @ 525b6cf
 * The upstream lyrics font (Apple SF Pro) is not shipped; see docs/desktop/DECISIONS.md.
 */
package app.yumadesktop.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.platform.SystemFont
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.poppins
import org.jetbrains.compose.resources.Font
import java.util.Locale

/**
 * The app typography in Poppins. In Chinese, Japanese and Korean it uses the Windows font for
 * that language instead: picking letter by letter would mix fonts within one word. Other
 * text falls back to Windows fonts.
 */
@Composable
fun yumaTypography(): Typography {
    val font = Font(Res.font.poppins)
    val locale = Locale.getDefault()
    return remember(font, locale) {
        val windowsFont = windowsFontFor(locale)
        val family = if (windowsFont == null) FontFamily(font) else systemFamily(windowsFont)
        buildTypography(family, LocaleList(locale.toLanguageTag()))
    }
}

/** The Windows font for languages Poppins has no letters for and that need one font per language. */
internal fun windowsFontFor(locale: Locale): String? =
    when (locale.language) {
        "zh" -> if (locale.country in setOf("TW", "HK", "MO")) "Microsoft JhengHei UI" else "Microsoft YaHei UI"
        "ja" -> "Yu Gothic UI"
        "ko" -> "Malgun Gothic"
        else -> null
    }

@OptIn(ExperimentalTextApi::class)
private fun systemFamily(name: String): FontFamily =
    FontFamily(
        listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold).map { SystemFont(name, it) },
    )

private fun buildTypography(
    fontFamily: FontFamily,
    locales: LocaleList,
): Typography {
    fun style(
        weight: FontWeight,
        size: Int,
        lineHeight: Int,
        spacing: TextUnit,
    ) = TextStyle(
        fontFamily = fontFamily,
        fontWeight = weight,
        fontSize = size.sp,
        lineHeight = lineHeight.sp,
        letterSpacing = spacing,
        localeList = locales,
    )

    val normal = FontWeight.Normal
    val medium = FontWeight.Medium
    return Typography(
        displayLarge = style(normal, 57, 64, 0.sp),
        displayMedium = style(normal, 45, 52, 0.sp),
        displaySmall = style(normal, 36, 44, 0.sp),
        headlineLarge = style(normal, 32, 40, 0.sp),
        headlineMedium = style(normal, 28, 36, 0.sp),
        headlineSmall = style(normal, 24, 32, 0.sp),
        titleLarge = style(normal, 22, 28, 0.sp),
        titleMedium = style(medium, 16, 24, 0.15.sp),
        titleSmall = style(medium, 14, 20, 0.1.sp),
        bodyLarge = style(normal, 16, 24, 0.5.sp),
        bodyMedium = style(normal, 14, 20, 0.25.sp),
        bodySmall = style(normal, 12, 16, 0.4.sp),
        labelLarge = style(medium, 14, 20, 0.1.sp),
        labelMedium = style(medium, 12, 16, 0.5.sp),
        labelSmall = style(medium, 11, 16, 0.5.sp),
    )
}
