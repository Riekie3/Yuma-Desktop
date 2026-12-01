/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.theme

import app.yumadesktop.settings.AppLanguageKey
import app.yumadesktop.settings.BlurRadiusKey
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.settings.DarkModeKey
import app.yumadesktop.settings.DisableAnimationsKey
import app.yumadesktop.settings.DisableBlurKey
import app.yumadesktop.settings.DynamicThemeKey
import app.yumadesktop.settings.PureBlackKey
import app.yumadesktop.settings.SYSTEM_DEFAULT
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.ui.yds.YdsDimens
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

data class ThemeSettings(
    val darkMode: DarkMode = DarkMode.AUTO,
    val pureBlack: Boolean = false,
    /** Colours from the cover of the song playing. */
    val dynamicTheme: Boolean = true,
    val disableAnimations: Boolean = false,
    val disableBlur: Boolean = false,
    val blurRadius: Float = YdsDimens.BlurRadiusDefault,
    /** The language of the app's text (read with the theme, so the first frame is right). */
    val language: String = SYSTEM_DEFAULT,
)

/** The saved theme choice; unknown or missing values fall back to the defaults. */
val SettingsStore.themeSettings: Flow<ThemeSettings>
    get() =
        data
            .map { preferences ->
                ThemeSettings(
                    darkMode = DarkMode.entries.firstOrNull { it.name == preferences[DarkModeKey] } ?: DarkMode.AUTO,
                    pureBlack = preferences[PureBlackKey] ?: false,
                    dynamicTheme = preferences[DynamicThemeKey] ?: true,
                    disableAnimations = preferences[DisableAnimationsKey] ?: false,
                    disableBlur = preferences[DisableBlurKey] ?: false,
                    language = preferences[AppLanguageKey] ?: SYSTEM_DEFAULT,
                    blurRadius =
                        (preferences[BlurRadiusKey] ?: YdsDimens.BlurRadiusDefault)
                            .coerceIn(YdsDimens.BlurRadiusMin, YdsDimens.BlurRadiusMax),
                )
            }.distinctUntilChanged()
