// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/settings/SettingsScreen.kt.

//! Settings screen: left-hand page navigation rail (180 dp) and right-hand scrollable page content
//! (max 640 dp wide). Every change saves immediately via `Command::Set` (except Network, which
//! saves on Apply in R6.3).

pub mod about;
pub mod account;
pub mod appearance;
pub mod content;
pub mod integrations;
pub mod lyrics;
pub mod network;
pub mod player;
pub mod rows;
pub mod setup;
pub mod storage;

#[cfg(test)]
mod tests;

use std::collections::BTreeMap;

use serde_json::Value;
use yd_ui::node::{Align, Length, Node, Role, TextSpec};
use yd_ui::theme::{Colors, text};

use crate::shell::{Act, State};
use crate::texts::{Text, Texts};

/// The parts of Settings, in the exact order of `SettingsScreen.kt::SettingsPage`.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Default)]
pub enum SettingsPage {
    #[default]
    Appearance,
    Content,
    Player,
    Lyrics,
    Network,
    Accounts,
    Storage,
    Integrations,
    About,
}

impl SettingsPage {
    pub const ALL: [Self; 9] = [
        Self::Appearance,
        Self::Content,
        Self::Player,
        Self::Lyrics,
        Self::Network,
        Self::Accounts,
        Self::Storage,
        Self::Integrations,
        Self::About,
    ];

    pub fn title(self, texts: &Texts) -> &'static str {
        match self {
            Self::Appearance => texts.get(Text::Appearance),
            Self::Content => texts.get(Text::Content),
            Self::Player => texts.get(Text::PlayerAndAudio),
            Self::Lyrics => texts.get(Text::Lyrics),
            Self::Network => texts.get(Text::DesktopNetwork),
            Self::Accounts => texts.get(Text::Account),
            Self::Storage => texts.get(Text::Storage),
            Self::Integrations => texts.get(Text::Integration),
            Self::About => texts.get(Text::About),
        }
    }

    pub fn key(self) -> &'static str {
        match self {
            Self::Appearance => "appearance",
            Self::Content => "content",
            Self::Player => "player",
            Self::Lyrics => "lyrics",
            Self::Network => "network",
            Self::Accounts => "accounts",
            Self::Storage => "storage",
            Self::Integrations => "integrations",
            Self::About => "about",
        }
    }
}

/// Transient UI state owned by the settings pages (slider drags before mouse release, etc.).
#[derive(Clone, Debug, Default)]
pub struct SettingsUiState {
    /// Live drag value for the blur intensity slider (`4.0..=40.0`), cleared once released.
    pub blur_drag: Option<f32>,
    /// Uncommitted SponsorBlock API URL text while editing.
    pub sponsorblock_url: Option<String>,
    /// Revision counter for the SponsorBlock URL text box.
    pub sponsorblock_url_rev: u64,
    /// Available translator languages fetched via `services::Ask::TranslatorLanguages`.
    pub translator_languages: Vec<(String, String)>,
    /// True once `TranslatorLanguages` has been requested in this session.
    pub translator_languages_asked: bool,
    /// Proxy and DNS-over-HTTPS draft form (saved only on Apply).
    pub network: network::NetworkForm,
    /// Last.fm and ListenBrainz ephemeral credentials and sign-in progress.
    pub scrobble: integrations::ScrobbleForm,
    /// True while a manual "Check now" update request is in flight.
    pub update_checking: bool,
    /// Last result of clicking "Check now" on About > Updates.
    pub update_check_result: Option<about::UpdateCheckResult>,
}

/// Typed lookup helpers over `State::settings_values`.
pub fn setting_str<'a>(values: &'a BTreeMap<String, Value>, key: &str, default: &'a str) -> &'a str {
    values.get(key).and_then(Value::as_str).unwrap_or(default)
}

pub fn setting_bool(values: &BTreeMap<String, Value>, key: &str, default: bool) -> bool {
    values.get(key).and_then(Value::as_bool).unwrap_or(default)
}

pub fn setting_f32(values: &BTreeMap<String, Value>, key: &str, default: f32) -> f32 {
    values.get(key).and_then(Value::as_f64).map_or(default, |v| v as f32)
}

pub fn setting_i32(values: &BTreeMap<String, Value>, key: &str, default: i32) -> i32 {
    values.get(key).and_then(Value::as_i64).map_or(default, |v| v as i32)
}

pub fn setting_str_set(values: &BTreeMap<String, Value>, key: &str, default: &[&str]) -> Vec<String> {
    match values.get(key).and_then(Value::as_array) {
        Some(arr) => arr.iter().filter_map(|v| v.as_str().map(str::to_owned)).collect(),
        None => default.iter().map(|s| (*s).to_owned()).collect(),
    }
}

/// Builds the full Settings screen (`SettingsScreen.kt::SettingsScreen`).
pub fn build_settings(state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let active = state.settings_page;

    let nav_items: Vec<Node<Act>> = SettingsPage::ALL
        .into_iter()
        .map(|entry| page_name_row(entry.title(texts), entry == active, entry, colors))
        .collect();
    let nav = Node::scroll(nav_items)
        .key("settings-nav")
        .gap(2.0)
        .edges(0.0, 8.0, 0.0, 0.0)
        .width(Length::Fixed(180.0))
        .fill_height();

    let rows = match active {
        SettingsPage::Appearance => appearance::build_appearance(state),
        SettingsPage::Content => content::build_content(state),
        SettingsPage::Player => player::build_player(state),
        SettingsPage::Lyrics => lyrics::build_lyrics(state),
        SettingsPage::Network => network::build_network(state),
        SettingsPage::Accounts => account::build_accounts_page(state),
        SettingsPage::Storage => storage::build_storage(state),
        SettingsPage::Integrations => integrations::build_integrations(state),
        SettingsPage::About => about::build_about(state),
    };

    let content_col = Node::column(rows).max_width(640.0).edges(0.0, 0.0, 0.0, 24.0).fill_width();
    let content = Node::scroll(vec![content_col])
        .key(format!("settings-list-{}", active.key()))
        .scroll_bar(colors.on_surface.with_alpha(0.25))
        .padding_xy(24.0, 0.0)
        .width(Length::Fill(1.0))
        .fill_height();

    Node::row(vec![nav, content]).padding_xy(16.0, 0.0).fill_width().fill_height()
}

fn page_name_row(name: &str, selected: bool, page: SettingsPage, colors: &Colors) -> Node<Act> {
    let fg = if selected { colors.primary } else { colors.on_surface };
    let mut row = Node::row(vec![Node::text(TextSpec::new(name, text::BODY_MEDIUM, fg)).fill_width()])
        .align_y(Align::Center)
        .fill_width()
        .padding_xy(12.0, 10.0)
        .radius(12.0)
        .named(name)
        .role(Role::Tab)
        .selected(selected)
        .on_click(Act::SelectSettingsPage(page))
        .press_scale(1.0);
    if selected {
        row = row.background(colors.primary.with_alpha(0.14));
    } else {
        row = row.hover(colors.on_surface.with_alpha(0.07));
    }
    row
}
