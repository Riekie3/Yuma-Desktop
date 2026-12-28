// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/settings/PlayerSettings.kt and sponsorblock/SponsorBlockModels.kt.

//! Player and audio settings: audio quality, low data mode, normalization, skip silence,
//! crossfade, endless playback, auto-skip on error, persistent queue, SponsorBlock (toggle,
//! categories, custom API URL), and listening / search history controls.

use std::rc::Rc;

use serde_json::Value;
use yd_ui::controls::{ButtonKind, button, chip_row, filter_chip, hint, settings_section};
use yd_ui::node::Node;

use crate::settings::rows::{choice_setting, setting_field, switch_setting};
use crate::settings::{setting_bool, setting_i32, setting_str, setting_str_set};
use crate::shell::{Act, State};
use crate::texts::Text;

pub const DEFAULT_SPONSORBLOCK_URL: &str = "https://sponsor.ajay.app";
pub const SPONSORBLOCK_URL_BOX: &str = "setting-sponsorblock-url";

const CROSSFADE_CHOICES: [i32; 5] = [0, 3, 5, 8, 12];
const HISTORY_SECONDS: [i32; 5] = [5, 15, 30, 45, 60];

/// All 9 SponsorBlock categories in the exact order of `SponsorBlockModels.kt`.
pub const SPONSORBLOCK_CATEGORIES: [(&str, Text); 9] = [
    ("music_offtopic", Text::SponsorBlockMusicOffTopic),
    ("sponsor", Text::SponsorBlockSponsors),
    ("intro", Text::SponsorBlockIntro),
    ("outro", Text::SponsorBlockOutro),
    ("selfpromo", Text::SponsorBlockSelfPromotions),
    ("preview", Text::SponsorBlockPreviews),
    ("filler", Text::SponsorBlockFillers),
    ("interaction", Text::SponsorBlockSubscriptionReminders),
    ("hook", Text::SponsorBlockHooks),
];

/// Normalizes a SponsorBlock API URL (`SponsorBlockModels.kt::normalizeSponsorBlockApiUrl`):
/// empty -> default; must be `https://` with non-blank host and no userinfo, query or fragment.
pub fn normalize_sponsorblock_url(value: &str) -> Option<String> {
    let trimmed = value.trim();
    let candidate = if trimmed.is_empty() { DEFAULT_SPONSORBLOCK_URL } else { trimmed };
    let rest = candidate.strip_prefix("https://").or_else(|| {
        candidate.get(..8).filter(|s| s.eq_ignore_ascii_case("https://")).map(|_| &candidate[8..])
    })?;
    if rest.is_empty()
        || rest.contains('@')
        || rest.contains('?')
        || rest.contains('#')
        || rest.chars().any(char::is_whitespace)
    {
        return None;
    }
    let authority = rest.split('/').next()?;
    let host = if authority.starts_with('[') {
        authority.split(']').next()?.strip_prefix('[')?
    } else {
        authority.split(':').next()?
    };
    if host.is_empty() {
        return None;
    }
    Some(candidate.trim_end_matches('/').to_owned())
}

/// Builds the Player and audio settings page (`PlayerSettings.kt::PlayerSettings`).
pub fn build_player(state: &State) -> Vec<Node<Act>> {
    let texts = &state.texts;
    let colors = &state.colors;
    let ready = state.settings_loaded;

    let low_data = setting_bool(&state.settings_values, "networkMetered", false);
    let quality_desc =
        texts.get(if low_data { Text::DesktopQualityLowData } else { Text::DesktopQualityDescription });

    let mut rows = vec![
        settings_section(texts.get(Text::SettingsPlaybackTitle), colors),
        choice_setting(
            state,
            "audioQuality",
            "AUTO",
            &[
                ("AUTO", texts.get(Text::AudioQualityAuto)),
                ("HIGH", texts.get(Text::DesktopQualityHigh)),
                ("LOW", texts.get(Text::DesktopQualityLow)),
            ],
            texts.get(Text::AudioQuality),
            Some(quality_desc),
            !low_data,
        ),
        switch_setting(
            state,
            "networkMetered",
            false,
            texts.get(Text::LowDataModeTitle),
            Some(texts.get(Text::DesktopLowDataDescription)),
        ),
        switch_setting(
            state,
            "audioNormalization",
            true,
            texts.get(Text::AudioNormalization),
            Some(texts.get(Text::DesktopNormalizationDescription)),
        ),
        switch_setting(
            state,
            "skipSilence",
            false,
            texts.get(Text::SkipSilence),
            Some(texts.get(Text::DesktopSkipSilenceDescription)),
        ),
        crossfade_row(state, ready),
        switch_setting(
            state,
            "autoLoadMore",
            true,
            texts.get(Text::DesktopEndless),
            Some(texts.get(Text::DesktopEndlessDescription)),
        ),
        switch_setting(
            state,
            "autoSkipNextOnError",
            true,
            texts.get(Text::AutoSkipNextOnError),
            Some(texts.get(Text::DesktopAutoSkipDescription)),
        ),
        switch_setting(
            state,
            "persistentQueue",
            true,
            texts.get(Text::PersistentQueue),
            Some(texts.get(Text::PersistentQueueDesc)),
        ),
    ];

    // SponsorBlock group.
    rows.push(settings_section(texts.get(Text::SponsorBlockGroup), colors));
    rows.push(switch_setting(
        state,
        "sponsorBlockEnabled",
        true,
        texts.get(Text::SponsorBlockUse),
        Some(texts.get(Text::DesktopSponsorblockDescription)),
    ));
    let sb_enabled = setting_bool(&state.settings_values, "sponsorBlockEnabled", true);
    let sb_categories =
        setting_str_set(&state.settings_values, "sponsorBlockCategories", &["music_offtopic"]);
    let cat_desc = sb_categories.is_empty().then(|| Rc::from(texts.get(Text::DesktopSponsorblockNone)));
    let cat_chips: Vec<Node<Act>> = SPONSORBLOCK_CATEGORIES
        .iter()
        .map(|&(api_val, label)| {
            let selected = sb_categories.iter().any(|c| c == api_val);
            let mut next = sb_categories.clone();
            if selected {
                next.retain(|c| c != api_val);
            } else {
                next.push(api_val.to_owned());
                next.sort();
            }
            filter_chip(
                texts.get(label),
                selected,
                None,
                false,
                ready && sb_enabled,
                Some(Act::SetSettingStrings { key: "sponsorBlockCategories".into(), values: next }),
                colors,
            )
        })
        .collect();
    rows.push(chip_row(texts.get(Text::SponsorBlockCategories), cat_desc, cat_chips, colors));

    if sb_enabled {
        let saved_url = setting_str(&state.settings_values, "sponsorBlockApiUrl", DEFAULT_SPONSORBLOCK_URL);
        let shown_url = state.settings_ui.sponsorblock_url.as_deref().unwrap_or(saved_url);
        let invalid = normalize_sponsorblock_url(shown_url).is_none();
        rows.push(setting_field(
            SPONSORBLOCK_URL_BOX,
            shown_url,
            state.settings_ui.sponsorblock_url_rev,
            texts.get(Text::SponsorBlockApiUrl),
            false,
            invalid,
            colors,
        ));
        if invalid {
            rows.push(hint(texts.get(Text::DesktopSponsorblockUrlInvalid), colors));
        }
    }

    // Listening history group.
    rows.push(settings_section(texts.get(Text::ListenHistory), colors));
    rows.push(switch_setting(
        state,
        "pauseListenHistory",
        false,
        texts.get(Text::PauseListenHistory),
        Some(texts.get(Text::DesktopPauseHistoryDescription)),
    ));
    rows.push(history_duration_row(state, ready));

    // Search history group.
    rows.push(settings_section(texts.get(Text::SearchHistory), colors));
    rows.push(switch_setting(
        state,
        "pauseSearchHistory",
        false,
        texts.get(Text::PauseSearchHistory),
        Some(texts.get(Text::DesktopPauseSearchDescription)),
    ));
    let has_search_history = has_desktop_search_history(&state.settings_values);
    rows.push(
        Node::row(vec![button(
            ButtonKind::Outlined,
            texts.get(Text::ClearSearchHistory),
            None,
            ready && has_search_history,
            Some(Act::ConfirmClearSearchHistory),
            colors,
        )])
        .edges(0.0, 4.0, 0.0, 4.0),
    );
    if !has_search_history {
        rows.push(hint(texts.get(Text::DesktopSearchHistoryCleared), colors));
    }

    rows
}

fn crossfade_row(state: &State, ready: bool) -> Node<Act> {
    let texts = &state.texts;
    let colors = &state.colors;
    let saved = setting_i32(&state.settings_values, "desktopCrossfadeSeconds", 0);
    let chips: Vec<Node<Act>> = CROSSFADE_CHOICES
        .iter()
        .map(|&secs| {
            let label = if secs == 0 {
                texts.get(Text::DarkThemeOff).to_owned()
            } else {
                let s = secs.to_string();
                texts.format(Text::HistoryDurationSeconds, &[&s])
            };
            filter_chip(
                label,
                saved == secs,
                None,
                false,
                ready,
                Some(Act::SetSettingInt { key: "desktopCrossfadeSeconds".into(), value: secs }),
                colors,
            )
        })
        .collect();
    chip_row(
        texts.get(Text::DesktopCrossfade),
        Some(Rc::from(texts.get(Text::DesktopCrossfadeDescription))),
        chips,
        colors,
    )
}

fn history_duration_row(state: &State, ready: bool) -> Node<Act> {
    let texts = &state.texts;
    let colors = &state.colors;
    let saved = setting_i32(&state.settings_values, "historyDuration", 30);
    let chips: Vec<Node<Act>> = HISTORY_SECONDS
        .iter()
        .map(|&secs| {
            let s = secs.to_string();
            let label = texts.format(Text::HistoryDurationSeconds, &[&s]);
            filter_chip(
                label,
                saved == secs,
                None,
                false,
                ready,
                Some(Act::SetSettingInt { key: "historyDuration".into(), value: secs }),
                colors,
            )
        })
        .collect();
    chip_row(
        texts.get(Text::HistoryDuration),
        Some(Rc::from(texts.get(Text::HistoryDurationDesc))),
        chips,
        colors,
    )
}

fn has_desktop_search_history(values: &std::collections::BTreeMap<String, Value>) -> bool {
    let raw = setting_str(values, "desktopSearchHistory", "");
    serde_json::from_str::<Vec<String>>(raw).is_ok_and(|list| !list.is_empty())
}
