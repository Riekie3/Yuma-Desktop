/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.theme

import app.yumadesktop.settings.DarkMode
import app.yumadesktop.settings.DarkModeKey
import app.yumadesktop.settings.PureBlackKey
import app.yumadesktop.settings.SettingsStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

data class ThemeSettings(
    val darkMode: DarkMode = DarkMode.AUTO,
    val pureBlack: Boolean = false,
)

/** The saved theme choice; unknown or missing values fall back to the defaults. */
val SettingsStore.themeSettings: Flow<ThemeSettings>
    get() =
        data
            .map { preferences ->
                ThemeSettings(
                    darkMode = DarkMode.entries.firstOrNull { it.name == preferences[DarkModeKey] } ?: DarkMode.AUTO,
                    pureBlack = preferences[PureBlackKey] ?: false,
                )
            }.distinctUntilChanged()
