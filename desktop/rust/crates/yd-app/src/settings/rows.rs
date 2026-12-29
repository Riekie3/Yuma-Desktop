// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/settings/SettingsRows.kt.

//! Reusable settings row builders: choice chips, drop-down picker, toggle switch and slider rows.

use std::rc::Rc;

use yd_ui::controls::{chip_row, filter_chip, picker_row, setting_texts, thick_slider, toggle_row};
use yd_ui::node::{Align, InputSpec, Kind, Length, Node, TextSpec};
use yd_ui::popup::MenuEntry;
use yd_ui::theme::{Colors, text};

use crate::settings::{setting_bool, setting_str};
use crate::shell::{Act, State};

/// `ChoiceSetting` of `SettingsRows.kt`: one of a few string choices rendered as wrapping chips.
pub fn choice_setting(
    state: &State,
    key: &'static str,
    default: &'static str,
    choices: &[(&str, &str)],
    title: &str,
    description: Option<&str>,
    enabled: bool,
) -> Node<Act> {
    let colors = &state.colors;
    let saved = setting_str(&state.settings_values, key, default);
    let ready = state.settings_loaded && enabled;
    let chips = choices
        .iter()
        .map(|&(val, name)| {
            let selected = val == saved;
            filter_chip(
                name,
                selected,
                None,
                false,
                ready,
                Some(Act::SetSettingString { key: key.to_owned(), value: val.to_owned() }),
                colors,
            )
        })
        .collect();
    chip_row(title, description.map(Rc::from), chips, colors)
}

/// `PickerSetting` of `SettingsRows.kt`: title/description on the start side and an outlined
/// button on the end that opens a scrollable dropdown menu of `choices`.
pub fn picker_setting(
    state: &State,
    key: &'static str,
    button_key: &'static str,
    default: &'static str,
    choices: Vec<(String, String)>,
    title: &str,
    description: Option<&str>,
) -> Node<Act> {
    let colors = &state.colors;
    let saved = setting_str(&state.settings_values, key, default).to_owned();
    let label = choices
        .iter()
        .find(|(v, _)| *v == saved)
        .or_else(|| choices.first())
        .map(|(_, name)| name.clone())
        .unwrap_or_default();
    let ready = state.settings_loaded;
    picker_row(
        title,
        description.map(Rc::from),
        label,
        ready,
        Some(Act::OpenSettingPicker {
            key: key.to_owned(),
            button_key: button_key.to_owned(),
            current: saved,
            choices,
        }),
        colors,
    )
    .key(button_key)
}

/// Builds dropdown `MenuEntry` items for a `PickerSetting`.
pub fn picker_menu_entries(key: &str, choices: &[(String, String)], current: &str) -> Vec<MenuEntry<Act>> {
    choices
        .iter()
        .map(|(value, label)| {
            MenuEntry::item(
                label.as_str(),
                Act::SetSettingString { key: key.to_owned(), value: value.clone() },
            )
            .checked(value == current)
        })
        .collect()
}

/// `SwitchSetting` of `SettingsRows.kt`: clicking anywhere on the row flips the boolean setting.
pub fn switch_setting(
    state: &State,
    key: &'static str,
    default: bool,
    title: &str,
    description: Option<&str>,
) -> Node<Act> {
    let colors = &state.colors;
    let checked = setting_bool(&state.settings_values, key, default);
    let ready = state.settings_loaded;
    toggle_row(
        checked,
        title,
        description.map(Rc::from),
        ready,
        Some(Act::SetSettingBool { key: key.to_owned(), value: !checked }),
        colors,
    )
}

/// Slider setting row (`BlurStrength` and numeric sliders in R6.2): title, description, full-width
/// Material3 slider (`0.0..=1.0`), and trailing formatted value label.
#[allow(clippy::too_many_arguments)]
pub fn slider_setting(
    slider_key: &'static str,
    title: &str,
    description: Option<&str>,
    fraction: f32,
    value_label: String,
    enabled: bool,
    colors: &Colors,
) -> Node<Act> {
    let bar = Node::row(vec![
        thick_slider(fraction.clamp(0.0, 1.0), enabled, title, colors)
            .key(slider_key)
            .value_text(value_label.clone())
            .width(Length::Fill(1.0)),
        Node::text(TextSpec::new(value_label, text::BODY_MEDIUM, colors.on_surface)),
    ])
    .gap(16.0)
    .align_y(Align::Center)
    .fill_width();

    Node::column(vec![setting_texts(title, description.map(Rc::from), colors), bar])
        .gap(4.0)
        .padding_xy(0.0, 10.0)
        .fill_width()
}

/// `Field` of `SettingsRows.kt`: single-line outlined text field with label and optional secret
/// masking (password/token dots).
pub fn setting_field(
    box_key: &'static str,
    value: &str,
    revision: u64,
    label: &str,
    secret: bool,
    error: bool,
    colors: &Colors,
) -> Node<Act> {
    let mut spec = InputSpec::new(value, colors);
    spec.label = Some(label.into());
    spec.revision = revision;
    spec.secret = secret;
    if error {
        spec.error = Some("".into());
    }
    Node::new(Kind::Input(spec)).key(box_key).named(label).fill_width().edges(0.0, 6.0, 0.0, 4.0)
}
