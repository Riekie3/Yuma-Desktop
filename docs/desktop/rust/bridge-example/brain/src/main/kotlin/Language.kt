/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.language
import java.util.Locale
object AppLanguages {
    /** Windows' own language, remembered before the app changes Java's default. */
    val system: Locale = Locale.getDefault()

    /** Saved value (Android's codes) to the language's own name. */
    val choices: List<Pair<String, String>> =
        listOf(
            "en" to "English",
            "id" to "Bahasa Indonesia",
            "ms" to "Bahasa Melayu",
            "jv" to "Basa Jawa",
            "de" to "Deutsch",
            "et" to "Eesti",
            "es" to "Español",
            "fr" to "Français",
            "it" to "Italiano",
            "nl" to "Nederlands",
            "pl" to "Polski",
            "pt-BR" to "Português (Brasil)",
            "ro" to "Română",
            "sk" to "Slovenčina",
            "vi" to "Tiếng Việt",
            "tr" to "Türkçe",
            "ru" to "Русский",
            "uk" to "Українська",
            "he" to "עברית",
            "ur" to "اردو",
            "ar" to "العربية",
            "arz" to "مصرى",
            "hi" to "हिन्दी",
            "ta" to "தமிழ்",
            "ml" to "മലയാളം",
            "th" to "ไทย",
            "ko" to "한국어",
            "ja" to "日本語",
            "zh-CN" to "简体中文",
            "zh-TW" to "繁體中文",
        )

    private val rightToLeft = setOf("ar", "arz", "he", "iw", "ur", "fa")

    /** The locale for a saved choice; "follow the system" and unknown values give Windows' own. */
    fun localeOf(choice: String): Locale = if (choices.any { it.first == choice }) Locale.forLanguageTag(choice) else system

    fun isRightToLeft(locale: Locale): Boolean = locale.language in rightToLeft
}
