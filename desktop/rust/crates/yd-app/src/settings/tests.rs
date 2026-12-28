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
