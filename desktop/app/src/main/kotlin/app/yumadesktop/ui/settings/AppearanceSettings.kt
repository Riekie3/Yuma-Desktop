/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.settings

import androidx.compose.runtime.Composable
import app.yumadesktop.resources.Res
import app.yumadesktop.resources.app_language
import app.yumadesktop.resources.appearance
import app.yumadesktop.resources.dark_theme
import app.yumadesktop.resources.dark_theme_follow_system
import app.yumadesktop.resources.dark_theme_off
import app.yumadesktop.resources.dark_theme_on
import app.yumadesktop.resources.desktop_dynamic_theme_description
import app.yumadesktop.resources.disable_animations
import app.yumadesktop.resources.disable_animations_desc
import app.yumadesktop.resources.disable_blur
import app.yumadesktop.resources.disable_blur_desc
import app.yumadesktop.resources.enable_dynamic_theme
import app.yumadesktop.resources.pure_black
import app.yumadesktop.resources.system_default
import app.yumadesktop.settings.AppLanguageKey
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.settings.DarkModeKey
import app.yumadesktop.settings.DisableAnimationsKey
import app.yumadesktop.settings.DisableBlurKey
import app.yumadesktop.settings.DynamicThemeKey
import app.yumadesktop.settings.PureBlackKey
import app.yumadesktop.settings.SYSTEM_DEFAULT
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.ui.language.AppLanguages
import org.jetbrains.compose.resources.stringResource

/** Colours and effects. Turning off animations and blur is the "lightweight mode". */
@Composable
internal fun AppearanceSettings(settings: SettingsStore) {
    SettingsSection(stringResource(Res.string.appearance))
    val systemName = stringResource(Res.string.system_default)
    PickerSetting(
        settings = settings,
        key = AppLanguageKey,
        default = SYSTEM_DEFAULT,
        choices = listOf(SYSTEM_DEFAULT to systemName) + AppLanguages.choices,
        title = stringResource(Res.string.app_language),
        testTag = "setting-language",
    )
    ChoiceSetting(
        settings = settings,
        key = DarkModeKey,
        default = DarkMode.AUTO.name,
        choices =
            listOf(
                DarkMode.AUTO.name to stringResource(Res.string.dark_theme_follow_system),
                DarkMode.ON.name to stringResource(Res.string.dark_theme_on),
                DarkMode.OFF.name to stringResource(Res.string.dark_theme_off),
            ),
        title = stringResource(Res.string.dark_theme),
        description = null,
        testTag = "setting-dark-mode",
    )
    SwitchSetting(
        settings = settings,
        key = PureBlackKey,
        default = false,
        title = stringResource(Res.string.pure_black),
        description = null,
        testTag = "setting-pure-black",
    )
    SwitchSetting(
        settings = settings,
        key = DynamicThemeKey,
        default = true,
        title = stringResource(Res.string.enable_dynamic_theme),
        description = stringResource(Res.string.desktop_dynamic_theme_description),
        testTag = "setting-dynamic-theme",
    )
    SwitchSetting(
        settings = settings,
        key = DisableBlurKey,
        default = false,
        title = stringResource(Res.string.disable_blur),
        description = stringResource(Res.string.disable_blur_desc),
        testTag = "setting-disable-blur",
    )
    SwitchSetting(
        settings = settings,
        key = DisableAnimationsKey,
        default = false,
        title = stringResource(Res.string.disable_animations),
        description = stringResource(Res.string.disable_animations_desc),
        testTag = "setting-disable-animations",
    )
}
