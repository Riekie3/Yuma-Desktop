// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

use serde_json::json;
use yd_bridge::messages::{Card, CardKind, CardPage, Click};
use yd_ui::node::{Kind, Node};
use yd_ui::theme::Colors;

use crate::settings::appearance::{BLUR_RADIUS_SLIDER, blur_from_fraction};
use crate::settings::{SettingsPage, build_settings};
use crate::shell::{Act, State};
use crate::texts::Texts;

fn find_named<'a>(node: &'a Node<Act>, name: &str) -> Option<&'a Node<Act>> {
    if node.access.name.as_deref() == Some(name) {
        return Some(node);
    }
    node.children.iter().find_map(|child| find_named(child, name))
}

fn collect_texts<'a>(node: &'a Node<Act>, out: &mut Vec<&'a str>) {
    if let Kind::Text(spec) = &node.kind {
        out.push(&spec.text);
    }
    for child in &node.children {
        collect_texts(child, out);
    }
}

#[test]
fn settings_frame_appearance_and_content_rows_emit_expected_actions() {
    let mut state = State::new(Texts::of("en"), Colors::DARK);
    state.settings_loaded = true;
    state.settings_values.insert("appLanguage".into(), json!("SYSTEM_DEFAULT"));
    state.settings_values.insert("darkMode".into(), json!("AUTO"));
    state.settings_values.insert("pureBlack".into(), json!(false));
    state.settings_values.insert("dynamicTheme".into(), json!(true));
    state.settings_values.insert("disableBlur".into(), json!(false));
    state.settings_values.insert("blurRadius".into(), json!(24.0));
    state.settings_values.insert("quickPicksDisplayMode".into(), json!("HERO"));
    state.settings_values.insert("disableAnimations".into(), json!(false));

    // 1. Settings frame lists all 9 pages in SettingsScreen.kt order and emits SelectSettingsPage.
    let tree = build_settings(&state);
    assert_eq!(
        find_named(&tree, "Content").unwrap().on.click,
        Some(Act::SelectSettingsPage(SettingsPage::Content))
    );
    assert_eq!(
        find_named(&tree, "About").unwrap().on.click,
        Some(Act::SelectSettingsPage(SettingsPage::About))
    );

    // 2. Appearance rows emit every expected setting change.
    assert!(matches!(
        find_named(&tree, "System default").unwrap().on.click,
        Some(Act::OpenSettingPicker { ref key, .. }) if key == "appLanguage"
    ));
    assert_eq!(
        find_named(&tree, "On").unwrap().on.click,
        Some(Act::SetSettingString { key: "darkMode".into(), value: "ON".into() })
    );
    assert_eq!(
        find_named(&tree, "Pure black").unwrap().on.click,
        Some(Act::SetSettingBool { key: "pureBlack".into(), value: true })
    );
    assert_eq!(
        find_named(&tree, "Enable dynamic theme").unwrap().on.click,
        Some(Act::SetSettingBool { key: "dynamicTheme".into(), value: false })
    );
    assert_eq!(
        find_named(&tree, "Disable blur effects").unwrap().on.click,
        Some(Act::SetSettingBool { key: "disableBlur".into(), value: true })
    );
    assert_eq!(
        find_named(&tree, "Card").unwrap().on.click,
        Some(Act::SetSettingString { key: "quickPicksDisplayMode".into(), value: "CARD".into() })
    );
    assert_eq!(
        find_named(&tree, "Disable animations").unwrap().on.click,
        Some(Act::SetSettingBool { key: "disableAnimations".into(), value: true })
    );
    let blur_slider = find_named(&tree, "Blur intensity").expect("blur slider");
    assert_eq!(blur_slider.key, Some(yd_ui::node::Key::from(BLUR_RADIUS_SLIDER)));
    assert!(!blur_slider.access.disabled);
    assert_eq!(blur_from_fraction(0.0), 4.0);
    assert_eq!(blur_from_fraction(1.0), 40.0);

    // Disabling blur disables the blur intensity slider.
    state.settings_values.insert("disableBlur".into(), json!(true));
    let disabled_tree = build_settings(&state);
    assert!(find_named(&disabled_tree, "Blur intensity").unwrap().access.disabled);

    // 3. Content page emits language/country pickers, explicit/video toggles, and Unblock artist.
    state.settings_page = SettingsPage::Content;
    state.settings_values.insert("contentLanguage".into(), json!("ja"));
    state.settings_values.insert("contentCountry".into(), json!("MY"));
    state.settings_values.insert("hideExplicit".into(), json!(false));
    state.settings_values.insert("hideVideo".into(), json!(true));
    state.blocked_artists = Some(vec![Card {
        id: "UC99".into(),
        kind: CardKind::Artist,
        title: "Noisy Band".into(),
        line: Vec::new(),
        picture: None,
        explicit: false,
        liked: false,
        saved: false,
        downloaded: false,
        click: Click::Open { page: CardPage::LibraryArtist, id: "UC99".into() },
    }]);

    let content_tree = build_settings(&state);
    assert!(matches!(
        find_named(&content_tree, "日本語").unwrap().on.click,
        Some(Act::OpenSettingPicker { ref key, .. }) if key == "contentLanguage"
    ));
    assert!(matches!(
        find_named(&content_tree, "Malaysia").unwrap().on.click,
        Some(Act::OpenSettingPicker { ref key, .. }) if key == "contentCountry"
    ));
    assert_eq!(
        find_named(&content_tree, "Hide explicit content").unwrap().on.click,
        Some(Act::SetSettingBool { key: "hideExplicit".into(), value: true })
    );
    assert_eq!(
        find_named(&content_tree, "Hide music videos").unwrap().on.click,
        Some(Act::SetSettingBool { key: "hideVideo".into(), value: false })
    );
    assert_eq!(
        find_named(&content_tree, "Unblock artist").unwrap().on.click,
        Some(Act::BlockArtist { id: "UC99".into(), name: "Noisy Band".into(), blocked: false })
    );

    // Empty blocked artists shows hint.
    state.blocked_artists = Some(Vec::new());
    let empty_blocked = build_settings(&state);
    let mut texts = Vec::new();
    collect_texts(&empty_blocked, &mut texts);
    assert!(texts.iter().any(|t| t.starts_with("No blocked artists")));
}

#[test]
fn player_and_lyrics_settings_rows_emit_expected_actions_and_validate_rules() {
    use crate::settings::lyrics::{deserialize_provider_order, move_provider_order};
    use crate::settings::player::{DEFAULT_SPONSORBLOCK_URL, normalize_sponsorblock_url};

    // SponsorBlock URL normalization rules match SponsorBlockModels.kt.
    assert_eq!(normalize_sponsorblock_url(""), Some(DEFAULT_SPONSORBLOCK_URL.into()));
    assert_eq!(normalize_sponsorblock_url("https://sb.example.org/"), Some("https://sb.example.org".into()));
    assert_eq!(normalize_sponsorblock_url("http://sb.example.org"), None);
    assert_eq!(normalize_sponsorblock_url("https://user@sb.example.org"), None);
    assert_eq!(normalize_sponsorblock_url("https://sb.example.org?x=1"), None);

    // Lyrics provider order migration & move semantics match PreferenceKeys.kt.
    let migrated = deserialize_provider_order(Some("LRCLIB,KUGOU,BETTER_LYRICS"));
    assert_eq!(migrated[0].id, "BETTER_LYRICS");
    assert_eq!(migrated.len(), 6);
    assert_eq!(
        move_provider_order(None, "YOULY_PLUS", -1),
        "YOULY_PLUS,BETTER_LYRICS,LRCLIB,KUGOU,SIMPMUSIC,UNISON"
    );

    let mut state = State::new(Texts::of("en"), Colors::DARK);
    state.settings_loaded = true;
    state.settings_page = SettingsPage::Player;
    state.settings_values.insert("audioQuality".into(), json!("AUTO"));
    state.settings_values.insert("networkMetered".into(), json!(false));
    state.settings_values.insert("audioNormalization".into(), json!(true));
    state.settings_values.insert("skipSilence".into(), json!(false));
    state.settings_values.insert("desktopCrossfadeSeconds".into(), json!(0));
    state.settings_values.insert("autoLoadMore".into(), json!(true));
    state.settings_values.insert("autoSkipNextOnError".into(), json!(true));
    state.settings_values.insert("persistentQueue".into(), json!(true));
    state.settings_values.insert("sponsorBlockEnabled".into(), json!(true));
    state.settings_values.insert("sponsorBlockCategories".into(), json!(["music_offtopic"]));
    state.settings_values.insert("sponsorBlockApiUrl".into(), json!(DEFAULT_SPONSORBLOCK_URL));
    state.settings_values.insert("pauseListenHistory".into(), json!(false));
    state.settings_values.insert("historyDuration".into(), json!(30));
    state.settings_values.insert("pauseSearchHistory".into(), json!(false));
    state.settings_values.insert("desktopSearchHistory".into(), json!("[\"lofi\"]"));

    let player_tree = build_settings(&state);
    assert_eq!(
        find_named(&player_tree, "High").unwrap().on.click,
        Some(Act::SetSettingString { key: "audioQuality".into(), value: "HIGH".into() })
    );
    assert_eq!(
        find_named(&player_tree, "Low Data Mode").unwrap().on.click,
        Some(Act::SetSettingBool { key: "networkMetered".into(), value: true })
    );
    assert_eq!(
        find_named(&player_tree, "Audio normalization").unwrap().on.click,
        Some(Act::SetSettingBool { key: "audioNormalization".into(), value: false })
    );
    assert_eq!(
        find_named(&player_tree, "Skip silence").unwrap().on.click,
        Some(Act::SetSettingBool { key: "skipSilence".into(), value: true })
    );
    assert_eq!(
        find_named(&player_tree, "5 s").unwrap().on.click,
        Some(Act::SetSettingInt { key: "desktopCrossfadeSeconds".into(), value: 5 })
    );
    assert_eq!(
        find_named(&player_tree, "Keep playing similar songs").unwrap().on.click,
        Some(Act::SetSettingBool { key: "autoLoadMore".into(), value: false })
    );
    assert_eq!(
        find_named(&player_tree, "Intro").unwrap().on.click,
        Some(Act::SetSettingStrings {
            key: "sponsorBlockCategories".into(),
            values: vec!["intro".into(), "music_offtopic".into()],
        })
    );
    assert_eq!(
        find_named(&player_tree, "Clear search history").unwrap().on.click,
        Some(Act::ConfirmClearSearchHistory)
    );

    // Low data mode disables audio quality chips.
    state.settings_values.insert("networkMetered".into(), json!(true));
    let low_data_tree = build_settings(&state);
    assert!(find_named(&low_data_tree, "High").unwrap().access.disabled);

    // Lyrics settings page rows.
    state.settings_page = SettingsPage::Lyrics;
    state.settings_values.insert("karaokeStrip".into(), json!(true));
    state.settings_values.insert("preload_queue_lyrics_enabled".into(), json!(true));
    state.settings_values.insert("queue_lyrics_preload_count".into(), json!(3));
    state.settings_ui.translator_languages = vec![("de".into(), "German".into())];
    let lyrics_tree = build_settings(&state);
    assert_eq!(
        find_named(&lyrics_tree, "Lyrics strip in the player").unwrap().on.click,
        Some(Act::SetSettingBool { key: "karaokeStrip".into(), value: false })
    );
    assert_eq!(
        find_named(&lyrics_tree, "BetterLyrics").unwrap().on.click,
        Some(Act::SetSettingBool { key: "enableBetterLyrics".into(), value: false })
    );
    assert_eq!(
        find_named(&lyrics_tree, "Move down").unwrap().on.click,
        Some(Act::MoveLyricsProvider { id: "BETTER_LYRICS".into(), delta: 1 })
    );
    assert_eq!(
        find_named(&lyrics_tree, "Romanize japanese lyrics").unwrap().on.click,
        Some(Act::SetSettingBool { key: "lyricsRomanizeJapanese".into(), value: false })
    );
    assert_eq!(
        find_named(&lyrics_tree, "Translate Lyrics").unwrap().on.click,
        Some(Act::SetSettingBool { key: "translateLyrics".into(), value: true })
    );
    assert_eq!(
        find_named(&lyrics_tree, "5").unwrap().on.click,
        Some(Act::SetSettingInt { key: "queue_lyrics_preload_count".into(), value: 5 })
    );
}
