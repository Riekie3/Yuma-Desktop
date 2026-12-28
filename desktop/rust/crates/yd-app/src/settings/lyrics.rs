// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/settings/LyricsSettings.kt and settings/PreferenceKeys.kt (lyrics provider order).

//! Lyrics settings: karaoke strip toggle, lyrics provider enable switches & priority ordering,
//! romanization toggles per language, translation toggle & target language picker, and queue
//! lyrics preloading.

use yd_ui::controls::{chip_row, filter_chip, hint, settings_section};
use yd_ui::icons::IconId;
use yd_ui::node::{Align, Length, Node, ROUND, Role};
use yd_ui::theme::Colors;

use crate::settings::rows::{picker_setting, switch_setting};
use crate::settings::{setting_bool, setting_i32};
use crate::shell::{Act, State};
use crate::texts::Text;

pub const TRANSLATOR_LANG_PICKER_KEY: &str = "lyrics-translate-language";
pub const DEFAULT_QUEUE_PRELOAD_COUNT: i32 = 3;
pub const MAX_QUEUE_PRELOAD_COUNT: i32 = 10;

/// Metadata for each lyrics provider (`PreferenceKeys.kt::DefaultLyricsProviderOrder` +
/// `LyricsProviders.kt`).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct LyricsProviderInfo {
    pub id: &'static str,
    pub display_name: &'static str,
    pub enabled_key: &'static str,
}

pub const DEFAULT_PROVIDERS: [LyricsProviderInfo; 6] = [
    LyricsProviderInfo {
        id: "BETTER_LYRICS",
        display_name: "BetterLyrics",
        enabled_key: "enableBetterLyrics",
    },
    LyricsProviderInfo { id: "YOULY_PLUS", display_name: "YouLyPlus", enabled_key: "enableYouLyPlusLyrics" },
    LyricsProviderInfo { id: "LRCLIB", display_name: "LrcLib", enabled_key: "enableLrclib" },
    LyricsProviderInfo { id: "KUGOU", display_name: "Kugou", enabled_key: "enableKugou" },
    LyricsProviderInfo { id: "SIMPMUSIC", display_name: "SimpMusic", enabled_key: "enableSimpMusicLyrics" },
    LyricsProviderInfo { id: "UNISON", display_name: "Unison", enabled_key: "enableUnisonLyrics" },
];

/// Parses `lyricsProviderOrder` (`PreferenceKeys.kt::deserializeLyricsProviderOrder`): keeps known
/// unique providers, migrates legacy `LRCLIB,KUGOU,BETTER_LYRICS` prefix, and appends any missing
/// providers in default order.
pub fn deserialize_provider_order(raw: Option<&str>) -> Vec<LyricsProviderInfo> {
    let Some(raw) = raw.filter(|s| !s.trim().is_empty()) else {
        return DEFAULT_PROVIDERS.to_vec();
    };
    let mut parsed: Vec<LyricsProviderInfo> = Vec::with_capacity(DEFAULT_PROVIDERS.len());
    for token in raw.split(',') {
        let name = token.trim();
        if let Some(info) = DEFAULT_PROVIDERS.iter().find(|p| p.id == name)
            && !parsed.contains(info)
        {
            parsed.push(*info);
        }
    }
    if parsed.len() >= 3 && [parsed[0].id, parsed[1].id, parsed[2].id] == ["LRCLIB", "KUGOU", "BETTER_LYRICS"]
    {
        parsed = DEFAULT_PROVIDERS.to_vec();
    }
    for info in DEFAULT_PROVIDERS {
        if !parsed.contains(&info) {
            parsed.push(info);
        }
    }
    parsed
}

/// Moves provider `id` up (`delta = -1`) or down (`delta = 1`) and returns the comma-joined value.
pub fn move_provider_order(raw: Option<&str>, id: &str, delta: isize) -> String {
    let mut order = deserialize_provider_order(raw);
    if let Some(from) = order.iter().position(|p| p.id == id) {
        let to = (from as isize + delta).clamp(0, (order.len() - 1) as isize) as usize;
        let item = order.remove(from);
        order.insert(to, item);
    }
    order.into_iter().map(|p| p.id).collect::<Vec<_>>().join(",")
}

/// Builds the Lyrics settings page (`LyricsSettings.kt::LyricsSettings`).
pub fn build_lyrics(state: &State) -> Vec<Node<Act>> {
    let texts = &state.texts;
    let colors = &state.colors;
    let ready = state.settings_loaded;

    let mut rows = Vec::with_capacity(22);

    // 1. Karaoke strip.
    rows.push(settings_section(texts.get(Text::Lyrics), colors));
    rows.push(switch_setting(
        state,
        "karaokeStrip",
        true,
        texts.get(Text::DesktopKaraokeStrip),
        Some(texts.get(Text::DesktopKaraokeStripDescription)),
    ));

    // 2. Lyrics providers + priority arrows.
    rows.push(settings_section(texts.get(Text::LyricsProvider), colors));
    rows.push(hint(texts.get(Text::DesktopLyricsOrderDescription), colors));
    let raw_order = state.settings_values.get("lyricsProviderOrder").and_then(serde_json::Value::as_str);
    let order = deserialize_provider_order(raw_order);
    let last_idx = order.len().saturating_sub(1);
    for (idx, provider) in order.into_iter().enumerate() {
        let toggle = switch_setting(state, provider.enabled_key, true, provider.display_name, None)
            .width(Length::Fill(1.0));
        let up = move_button(
            true,
            ready && idx > 0,
            texts.get(Text::DesktopMoveUp),
            Act::MoveLyricsProvider { id: provider.id.to_owned(), delta: -1 },
            colors,
        );
        let down = move_button(
            false,
            ready && idx < last_idx,
            texts.get(Text::DesktopMoveDown),
            Act::MoveLyricsProvider { id: provider.id.to_owned(), delta: 1 },
            colors,
        );
        rows.push(Node::row(vec![toggle, up, down]).align_y(Align::Center).fill_width());
    }

    // 3. Romanization.
    rows.push(settings_section(texts.get(Text::Romanization), colors));
    for (key, label) in [
        ("lyricsRomanizeJapanese", Text::LyricsRomanizeJapanese),
        ("lyricsRomanizeKorean", Text::LyricsRomanizeKorean),
        ("lyricsRomanizeChinese", Text::LyricsRomanizeChinese),
        ("lyricsRomanizeHindi", Text::LyricsRomanizeHindi),
        ("lyricsRomanizeOtherLanguages", Text::LyricsRomanizeOtherLanguages),
    ] {
        rows.push(switch_setting(state, key, true, texts.get(label), None));
    }

    // 4. Translation.
    rows.push(settings_section(texts.get(Text::Translate), colors));
    rows.push(switch_setting(
        state,
        "translateLyrics",
        false,
        texts.get(Text::TranslateLyrics),
        Some(texts.get(Text::DesktopTranslateLyricsDescription)),
    ));
    let mut lang_choices = Vec::with_capacity(1 + state.settings_ui.translator_languages.len());
    lang_choices.push((String::new(), texts.get(Text::SystemDefault).to_owned()));
    lang_choices.extend(state.settings_ui.translator_languages.iter().cloned());
    rows.push(picker_setting(
        state,
        "translatorTargetLang",
        TRANSLATOR_LANG_PICKER_KEY,
        "",
        lang_choices,
        texts.get(Text::DesktopTranslateInto),
        None,
    ));

    // 5. Queue lyrics preloading.
    rows.push(settings_section(texts.get(Text::Queue), colors));
    rows.push(switch_setting(
        state,
        "preload_queue_lyrics_enabled",
        true,
        texts.get(Text::PreloadQueueLyrics),
        Some(texts.get(Text::DesktopPreloadQueueLyricsDescription)),
    ));
    if setting_bool(&state.settings_values, "preload_queue_lyrics_enabled", true) {
        let saved =
            setting_i32(&state.settings_values, "queue_lyrics_preload_count", DEFAULT_QUEUE_PRELOAD_COUNT);
        let chips: Vec<Node<Act>> = (1..=MAX_QUEUE_PRELOAD_COUNT)
            .map(|count| {
                filter_chip(
                    count.to_string(),
                    saved == count,
                    None,
                    false,
                    ready,
                    Some(Act::SetSettingInt { key: "queue_lyrics_preload_count".into(), value: count }),
                    colors,
                )
            })
            .collect();
        rows.push(chip_row(texts.get(Text::QueueLyricsPreloadCount), None, chips, colors));
    }

    rows
}

fn move_button(up: bool, enabled: bool, label: &str, act: Act, colors: &Colors) -> Node<Act> {
    let icon = if up { IconId::ArrowUpward } else { IconId::ArrowDownward };
    let tint = if enabled { colors.on_surface } else { colors.on_surface.with_alpha(0.38) };
    let mut btn = Node::stack(vec![Node::icon(icon, 20.0, tint)])
        .centre()
        .size(40.0, 40.0)
        .radius(ROUND)
        .named(label)
        .role(Role::Button)
        .disabled(!enabled);
    if enabled {
        btn = btn.hover(colors.on_surface.with_alpha(0.08)).on_click(act);
    }
    btn
}
