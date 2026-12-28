// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/settings/AppearanceSettings.kt.

//! Appearance settings: app language, dark theme, pure black, dynamic theme, blur toggle and
//! strength slider, Quick Picks display mode, and animations toggle.

use yd_ui::controls::settings_section;
use yd_ui::node::Node;
use yd_ui::theme::dimens;

use crate::settings::rows::{choice_setting, picker_setting, slider_setting, switch_setting};
use crate::settings::{setting_bool, setting_f32};
use crate::shell::{Act, State};
use crate::texts::{self, Text};

pub const SYSTEM_DEFAULT: &str = "SYSTEM_DEFAULT";
pub const BLUR_RADIUS_SLIDER: &str = "setting-blur-radius";
pub const LANGUAGE_PICKER_KEY: &str = "setting-language";

/// Builds the Appearance settings page (`AppearanceSettings.kt::AppearanceSettings`).
pub fn build_appearance(state: &State) -> Vec<Node<Act>> {
    let texts = &state.texts;
    let colors = &state.colors;

    let mut rows = Vec::with_capacity(9);
    rows.push(settings_section(texts.get(Text::Appearance), colors));
    rows.push(language_setting(state));
    rows.extend(theme_choices(state));
    rows.push(switch_setting(
        state,
        "disableBlur",
        false,
        texts.get(Text::DisableBlur),
        Some(texts.get(Text::DisableBlurDesc)),
    ));
    rows.push(blur_strength_row(state));
    rows.push(choice_setting(
        state,
        "quickPicksDisplayMode",
        "HERO",
        &[
            ("HERO", texts.get(Text::QuickPicksDisplayModeHero)),
            ("CARD", texts.get(Text::QuickPicksDisplayModeCard)),
            ("LIST", texts.get(Text::QuickPicksDisplayModeList)),
        ],
        texts.get(Text::QuickPicksDisplayMode),
        None,
        true,
    ));
    rows.push(switch_setting(
        state,
        "disableAnimations",
        false,
        texts.get(Text::DisableAnimations),
        Some(texts.get(Text::DisableAnimationsDesc)),
    ));
    rows
}

/// App language picker (`AppearanceSettings.kt::LanguageSetting`, reused in R6.6 Setup).
pub fn language_setting(state: &State) -> Node<Act> {
    let texts = &state.texts;
    let mut choices = Vec::with_capacity(1 + texts::CHOICES.len());
    choices.push((SYSTEM_DEFAULT.to_owned(), texts.get(Text::SystemDefault).to_owned()));
    choices.extend(texts::CHOICES.iter().map(|&(code, name)| (code.to_owned(), name.to_owned())));
    picker_setting(
        state,
        "appLanguage",
        LANGUAGE_PICKER_KEY,
        SYSTEM_DEFAULT,
        choices,
        texts.get(Text::AppLanguage),
        None,
    )
}

/// Dark theme, pure black and dynamic theme controls (`AppearanceSettings.kt::ThemeChoices`,
/// reused in R6.6 Setup).
pub fn theme_choices(state: &State) -> Vec<Node<Act>> {
    let texts = &state.texts;
    vec![
        choice_setting(
            state,
            "darkMode",
            "AUTO",
            &[
                ("AUTO", texts.get(Text::DarkThemeFollowSystem)),
                ("ON", texts.get(Text::DarkThemeOn)),
                ("OFF", texts.get(Text::DarkThemeOff)),
            ],
            texts.get(Text::DarkTheme),
            None,
            true,
        ),
        switch_setting(state, "pureBlack", false, texts.get(Text::PureBlack), None),
        switch_setting(
            state,
            "dynamicTheme",
            true,
            texts.get(Text::EnableDynamicTheme),
            Some(texts.get(Text::DesktopDynamicThemeDescription)),
        ),
    ]
}

fn blur_strength_row(state: &State) -> Node<Act> {
    let texts = &state.texts;
    let off = setting_bool(&state.settings_values, "disableBlur", false);
    let saved = setting_f32(&state.settings_values, "blurRadius", dimens::BLUR_RADIUS_DEFAULT);
    let shown =
        state.settings_ui.blur_drag.unwrap_or(saved).clamp(dimens::BLUR_RADIUS_MIN, dimens::BLUR_RADIUS_MAX);
    let fraction = (shown - dimens::BLUR_RADIUS_MIN) / (dimens::BLUR_RADIUS_MAX - dimens::BLUR_RADIUS_MIN);
    let dp = shown.round() as i32;
    let label = texts.format(Text::BlurIntensityValue, &[&dp]);
    slider_setting(
        BLUR_RADIUS_SLIDER,
        texts.get(Text::BlurRadius),
        Some(texts.get(Text::BlurRadiusDesc)),
        fraction,
        label,
        state.settings_loaded && !off,
        &state.colors,
    )
}

/// Converts a normalized `0.0..=1.0` slider fraction back to an integer blur radius in
/// `[BLUR_RADIUS_MIN, BLUR_RADIUS_MAX]`.
pub fn blur_from_fraction(fraction: f32) -> f32 {
    let raw = dimens::BLUR_RADIUS_MIN
        + fraction.clamp(0.0, 1.0) * (dimens::BLUR_RADIUS_MAX - dimens::BLUR_RADIUS_MIN);
    raw.round().clamp(dimens::BLUR_RADIUS_MIN, dimens::BLUR_RADIUS_MAX)
}
