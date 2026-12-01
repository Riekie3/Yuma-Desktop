/*
 * Yuma Desktop: unofficial desktop port of YumaPlayer.
 * GPL-3.0 License | Contributors: see git history
 */
package app.yumadesktop.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.yumadesktop.resources.blur_intensity_value
import app.yumadesktop.resources.blur_radius
import app.yumadesktop.resources.blur_radius_desc
import app.yumadesktop.settings.BlurRadiusKey
import app.yumadesktop.ui.yds.YdsDimens
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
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
import app.yumadesktop.resources.quick_picks_display_mode
import app.yumadesktop.resources.quick_picks_display_mode_card
import app.yumadesktop.resources.quick_picks_display_mode_hero
import app.yumadesktop.resources.quick_picks_display_mode_list
import app.yumadesktop.resources.system_default
import app.yumadesktop.settings.AppLanguageKey
import app.yumadesktop.settings.DarkMode
import app.yumadesktop.settings.DarkModeKey
import app.yumadesktop.settings.DisableAnimationsKey
import app.yumadesktop.settings.DisableBlurKey
import app.yumadesktop.settings.DynamicThemeKey
import app.yumadesktop.settings.PureBlackKey
import app.yumadesktop.settings.QuickPicksDisplayMode
import app.yumadesktop.settings.QuickPicksDisplayModeKey
import app.yumadesktop.settings.SYSTEM_DEFAULT
import app.yumadesktop.settings.SettingsStore
import app.yumadesktop.ui.language.AppLanguages
import org.jetbrains.compose.resources.stringResource

/** Colours and effects. Turning off animations and blur is the "lightweight mode". */
@Composable
internal fun AppearanceSettings(settings: SettingsStore) {
    SettingsSection(stringResource(Res.string.appearance))
    LanguageSetting(settings)
    ThemeChoices(settings)
    SwitchSetting(
        settings = settings,
        key = DisableBlurKey,
        default = false,
        title = stringResource(Res.string.disable_blur),
        description = stringResource(Res.string.disable_blur_desc),
        testTag = "setting-disable-blur",
    )
    BlurStrength(settings)
    ChoiceSetting(
        settings = settings,
        key = QuickPicksDisplayModeKey,
        default = QuickPicksDisplayMode.HERO.name,
        choices =
            listOf(
                QuickPicksDisplayMode.HERO.name to stringResource(Res.string.quick_picks_display_mode_hero),
                QuickPicksDisplayMode.CARD.name to stringResource(Res.string.quick_picks_display_mode_card),
                QuickPicksDisplayMode.LIST.name to stringResource(Res.string.quick_picks_display_mode_list),
            ),
        title = stringResource(Res.string.quick_picks_display_mode),
        description = null,
        testTag = "setting-quick-picks-mode",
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

/** The language of the app's own text. */
@Composable
internal fun LanguageSetting(settings: SettingsStore) {
    val systemName = stringResource(Res.string.system_default)
    PickerSetting(
        settings = settings,
        key = AppLanguageKey,
        default = SYSTEM_DEFAULT,
        choices = listOf(SYSTEM_DEFAULT to systemName) + AppLanguages.choices,
        title = stringResource(Res.string.app_language),
        testTag = "setting-language",
    )
}

/** Dark mode, pure black and colours from the covers. */
@Composable
internal fun ThemeChoices(settings: SettingsStore) {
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
}

/** How strong the blur behind floating panels and the full player is. Saved when let go. */
@Composable
private fun BlurStrength(settings: SettingsStore) {
    val off = settings.savedValue(DisableBlurKey, false) != false
    val saved = settings.savedValue(BlurRadiusKey, YdsDimens.BlurRadiusDefault)
    var dragged by remember { mutableStateOf<Float?>(null) }
    val shown = (dragged ?: saved ?: YdsDimens.BlurRadiusDefault).coerceIn(YdsDimens.BlurRadiusMin, YdsDimens.BlurRadiusMax)
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
        SettingTexts(stringResource(Res.string.blur_radius), stringResource(Res.string.blur_radius_desc))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Slider(
                value = shown,
                onValueChange = { dragged = it.roundToInt().toFloat() },
                onValueChangeFinished = {
                    val chosen = dragged ?: return@Slider
                    scope.launch {
                        settings.set(BlurRadiusKey, chosen)
                        dragged = null
                    }
                },
                valueRange = YdsDimens.BlurRadiusMin..YdsDimens.BlurRadiusMax,
                enabled = saved != null && !off,
                modifier = Modifier.weight(1f).pointerHoverIcon(PointerIcon.Hand).testTag("setting-blur-radius"),
            )
            Text(stringResource(Res.string.blur_intensity_value, shown.roundToInt()), Modifier.testTag("blur-radius-value"))
        }
    }
}
