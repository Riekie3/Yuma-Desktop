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
        artists: Vec::new(),
        editable: false,
        link: None,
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

#[test]
fn network_form_wipes_password_and_storage_settings_emit_expected_actions() {
    use crate::settings::network::NetworkForm;
    use crate::settings::storage::size_text;
    use yd_bridge::services::StorageValue;

    // size_text formatting matches AccountSettings.kt::sizeText.
    assert_eq!(size_text(3 * 1024 * 1024), "3.0 MB");
    assert_eq!(size_text(256 * 1024 * 1024), "256 MB");
    assert_eq!(size_text(1024 * 1024 * 1024), "1024 MB");
    assert_eq!(size_text(20_i64 * 1024 * 1024 * 1024), "20 GB");

    // Password security: Debug never prints the password, and take_password wipes it from Rust.
    let mut form = NetworkForm::default();
    let mut state = State::new(Texts::of("en"), Colors::DARK);
    state.settings_loaded = true;
    state.settings_values.insert("proxyEnabled".into(), json!(true));
    state.settings_values.insert("proxyType".into(), json!("HTTP"));
    state.settings_values.insert("proxyHost".into(), json!("10.0.0.1"));
    state.settings_values.insert("proxyPort".into(), json!(1080));
    state.settings_values.insert("enableDnsOverHttps".into(), json!(true));
    state.settings_values.insert("dnsOverHttpsProvider".into(), json!("Custom"));
    state.settings_values.insert("customDnsUrl".into(), json!("http://not-https.example"));
    form.sync_from_settings(&state.settings_values);
    assert!(!form.proxy_incomplete());
    assert!(form.dns_incomplete(), "custom DNS must require https://");

    form.password_input = "super-secret-pass".into();
    form.password_edited = true;
    assert!(form.is_dirty());
    assert!(!format!("{form:?}").contains("super-secret-pass"), "Debug must never log password");
    assert_eq!(form.take_password().as_deref(), Some("super-secret-pass"));
    assert!(form.password_input.is_empty(), "password must be gone from Rust after send");
    assert!(!form.password_edited);
    assert_eq!(form.take_password(), None);

    // Network UI rows.
    state.settings_page = SettingsPage::Network;
    state.settings_ui.network = form;
    state.settings_ui.network.typed.proxy_type = "SOCKS".into();
    let net_tree = build_settings(&state);
    assert_eq!(
        find_named(&net_tree, "SOCKS5").unwrap().on.click,
        Some(Act::NetworkProxyType("SOCKS".into()))
    );
    assert_eq!(
        find_named(&net_tree, "Quad9").unwrap().on.click,
        Some(Act::NetworkDnsProvider("Quad9".into()))
    );
    assert_eq!(find_named(&net_tree, "Apply").unwrap().on.click, Some(Act::NetworkApply));

    // Storage UI rows.
    state.settings_page = SettingsPage::Storage;
    state.settings_values.insert("downloadAudioQuality".into(), json!("SAME"));
    state.settings_values.insert("downloadLikedSongs".into(), json!(false));
    state.settings_values.insert("maxImageCacheSize".into(), json!(512));
    state.storage = Some(StorageValue {
        data_folder: r"C:\Temp\yuma".into(),
        picture_bytes: 3 * 1024 * 1024,
        picture_limit: 256 * 1024 * 1024,
        download_bytes: 42 * 1024 * 1024,
        free_bytes: 20_i64 * 1024 * 1024 * 1024,
    });
    let storage_tree = build_settings(&state);
    assert_eq!(
        find_named(&storage_tree, "High").unwrap().on.click,
        Some(Act::SetSettingString { key: "downloadAudioQuality".into(), value: "HIGH".into() })
    );
    assert_eq!(
        find_named(&storage_tree, "Download songs I like").unwrap().on.click,
        Some(Act::SetSettingBool { key: "downloadLikedSongs".into(), value: true })
    );
    assert_eq!(
        find_named(&storage_tree, "Remove all downloads").unwrap().on.click,
        Some(Act::ConfirmDownloadRemoveAll)
    );
    assert_eq!(
        find_named(&storage_tree, "1024 MB").unwrap().on.click,
        Some(Act::SetSettingInt { key: "maxImageCacheSize".into(), value: 1024 })
    );
    assert_eq!(
        find_named(&storage_tree, "Clear image cache").unwrap().on.click,
        Some(Act::ConfirmClearImageCache)
    );
    assert_eq!(find_named(&storage_tree, "Open folder").unwrap().on.click, Some(Act::OpenDataFolder));
    let mut texts = Vec::new();
    collect_texts(&storage_tree, &mut texts);
    assert!(texts.iter().any(|t| t.contains("3.0 MB") && t.contains("256 MB")));
    assert!(texts.iter().any(|t| t.contains("42 MB") && t.contains("20 GB")));
}

#[test]
fn accounts_sync_tokens_and_secret_cookie_dialog_work_without_browser_download_prompt() {
    use std::collections::BTreeMap;
    use yd_bridge::services::{AccountRow, AccountsValue, SyncPlaylistRow, SyncValue};

    use crate::pages::menus::{DialogState, dialog_overlay};

    let mut state = State::new(Texts::of("en"), Colors::DARK);
    state.settings_loaded = true;
    state.settings_page = SettingsPage::Accounts;
    state.settings_values.insert("webClientPoTokenEnabled".into(), json!(false));
    state.settings_values.insert("useVisitorData".into(), json!(false));

    // 1. Signed out + PO Token switches.
    state.accounts = Some(AccountsValue { state: "signed_out".into(), id: None, accounts: Vec::new() });
    let out_tree = build_settings(&state);
    assert_eq!(
        find_named(&out_tree, "Sign in").unwrap().on.click,
        Some(Act::BrowserSignIn("youtube".into()))
    );
    assert_eq!(
        find_named(&out_tree, "Paste cookie…").unwrap().on.click,
        Some(Act::OpenPasteCookie { service: "youtube".into() })
    );
    assert_eq!(
        find_named(&out_tree, "Web Client PO Token").unwrap().on.click,
        Some(Act::SetSettingBool { key: "webClientPoTokenEnabled".into(), value: true })
    );
    assert_eq!(
        find_named(&out_tree, "Use Visitor Data").unwrap().on.click,
        Some(Act::SetSettingBool { key: "useVisitorData".into(), value: true })
    );

    // 2. Signed in with two accounts + sync summary + choose playlists dialog.
    let active = AccountRow {
        id: "acc1".into(),
        name: "Listener One".into(),
        email: Some("one@example.com".into()),
        handle: Some("@one".into()),
        picture: None,
        active: true,
        sync: true,
        playlists: vec!["PL1".into()],
        browser: false,
    };
    let other = AccountRow {
        id: "acc2".into(),
        name: "Listener Two".into(),
        email: None,
        handle: None,
        picture: None,
        active: false,
        sync: false,
        playlists: Vec::new(),
        browser: true,
    };
    state.accounts = Some(AccountsValue {
        state: "signed_in".into(),
        id: Some("acc1".into()),
        accounts: vec![active, other],
    });
    let mut counts = BTreeMap::new();
    counts.insert("LIKED_SONGS".into(), 5);
    counts.insert("PLAYLISTS".into(), 1);
    state.sync = Some(SyncValue {
        state: "done".into(),
        part: None,
        counts,
        failed: Vec::new(),
        skipped: 0,
        playlists: vec![SyncPlaylistRow { browse_id: "PL1".into(), name: "Road".into() }],
    });
    let in_tree = build_settings(&state);
    let mut in_texts = Vec::new();
    collect_texts(&in_tree, &mut in_texts);
    assert!(
        in_texts.iter().any(|t| t.contains('5') && t.contains('1')),
        "sync summary must read uppercase brain count keys: {in_texts:?}"
    );
    assert_eq!(find_named(&in_tree, "Sign out").unwrap().on.click, Some(Act::ConfirmSignOut));
    assert!(in_texts.contains(&"Signed in with a pasted cookie"), "{in_texts:?}");
    state.accounts.as_mut().unwrap().accounts[0].browser = true;
    let mut browser_texts = Vec::new();
    let browser_tree = build_settings(&state);
    collect_texts(&browser_tree, &mut browser_texts);
    assert!(!browser_texts.contains(&"Signed in with a pasted cookie"), "{browser_texts:?}");
    assert_eq!(
        find_named(&in_tree, "Auto sync with account").unwrap().on.click,
        Some(Act::SyncEnabled { id: "acc1".into(), enabled: false })
    );
    assert_eq!(find_named(&in_tree, "Sync now").unwrap().on.click, Some(Act::SyncNow));
    assert_eq!(find_named(&in_tree, "Switch").unwrap().on.click, Some(Act::SwitchAccount("acc2".into())));
    assert_eq!(
        find_named(&in_tree, "Remove account").unwrap().on.click,
        Some(Act::ConfirmRemoveAccount { id: "acc2".into(), name: "Listener Two".into() })
    );

    // 3. PasteCookie dialog Debug never logs cookie text.
    let dlg = DialogState::PasteCookie {
        service: "youtube".into(),
        title: "Paste cookie".into(),
        help: "Help".into(),
        cookie: "SAPISID=secret-cookie-value".into(),
        revision: 1,
    };
    assert!(!format!("{dlg:?}").contains("secret-cookie-value"), "Debug must never log pasted cookie");
    let dlg_node = dialog_overlay(&dlg, &state);
    assert_eq!(find_named(&dlg_node, "Sign in").unwrap().on.click, Some(Act::SubmitPasteCookie));
}

#[test]
fn spotify_playlist_copy_and_scrobbling_wipe_secrets_and_emit_expected_actions() {
    use yd_bridge::services::{
        AccountsValue, CopyFailureRow, CopyValue, ScrobbleValue, SpotifyList, SpotifyValue as SpAccount,
    };

    use crate::pages::library::SpotifyListsState;
    use crate::pages::menus::{DialogState, dialog_overlay};
    use crate::settings::integrations::ScrobbleForm;

    // 1. ScrobbleForm wipes API keys, secrets and tokens immediately and omits them from Debug.
    let mut form = ScrobbleForm {
        lastfm_key: "secret-lfm-key".into(),
        lastfm_secret: "secret-lfm-secret".into(),
        listenbrainz_token: "secret-lb-token".into(),
        ..Default::default()
    };
    let dbg = format!("{form:?}");
    assert!(!dbg.contains("secret-lfm-key"));
    assert!(!dbg.contains("secret-lfm-secret"));
    assert!(!dbg.contains("secret-lb-token"));
    assert_eq!(form.take_lastfm_keys(), Some(("secret-lfm-key".into(), "secret-lfm-secret".into())));
    assert!(form.lastfm_key.is_empty() && form.lastfm_secret.is_empty());
    assert_eq!(form.take_listenbrainz_token(), Some("secret-lb-token".into()));
    assert!(form.listenbrainz_token.is_empty());

    // wipe_secrets clears drafts when leaving the page.
    form.lastfm_key = "leftover-key".into();
    form.listenbrainz_token = "leftover-tok".into();
    form.wipe_secrets();
    assert!(form.lastfm_key.is_empty() && form.listenbrainz_token.is_empty());

    // 2. Integration page: Spotify signed-in + Last.fm/ListenBrainz connected + scrobble rules.
    let mut state = State::new(Texts::of("en"), Colors::DARK);
    state.settings_loaded = true;
    state.settings_page = SettingsPage::Integrations;
    state.spotify = Some(SpAccount {
        state: "signed_in".into(),
        name: Some("Spotify Listener".into()),
        picture: None,
        browser: false,
    });
    state.scrobble = Some(ScrobbleValue {
        last_fm_keys: true,
        last_fm_user: Some("lfm_user".into()),
        listen_brainz_user: Some("lb_user".into()),
    });
    state.settings_values.insert("lastfmScrobblingEnable".into(), json!(true));
    state.settings_values.insert("lastfmUseNowPlaying".into(), json!(false));
    state.settings_values.insert("listenbrainz_enabled".into(), json!(false));
    state.settings_values.insert("scrobbleDelayPercent".into(), json!(0.50));
    state.settings_values.insert("scrobbleMinSongDuration".into(), json!(30));
    state.settings_values.insert("scrobbleDelaySeconds".into(), json!(180));

    let tree = build_settings(&state);
    assert_eq!(find_named(&tree, "Sign out").unwrap().on.click, Some(Act::ConfirmSpotifySignOut));
    assert_eq!(find_named(&tree, "Spotify playlists").unwrap().on.click, Some(Act::OpenSpotifyPlaylists));
    assert_eq!(
        find_named(&tree, "Enable Scrobbling").unwrap().on.click,
        Some(Act::SetSettingBool { key: "lastfmScrobblingEnable".into(), value: false })
    );
    assert_eq!(
        find_named(&tree, "Update Now Playing").unwrap().on.click,
        Some(Act::SetSettingBool { key: "lastfmUseNowPlaying".into(), value: true })
    );
    assert_eq!(
        find_named(&tree, "ListenBrainz scrobbling").unwrap().on.click,
        Some(Act::SetSettingBool { key: "listenbrainz_enabled".into(), value: true })
    );
    assert_eq!(
        find_named(&tree, "70%").unwrap().on.click,
        Some(Act::SetSettingFloat { key: "scrobbleDelayPercent".into(), value: 0.70 })
    );
    assert_eq!(
        find_named(&tree, "20 s").unwrap().on.click,
        Some(Act::SetSettingInt { key: "scrobbleMinSongDuration".into(), value: 20 })
    );
    assert_eq!(
        find_named(&tree, "120 s").unwrap().on.click,
        Some(Act::SetSettingInt { key: "scrobbleDelaySeconds".into(), value: 120 })
    );

    // 3. Disconnected Last.fm with saved keys enables Connect; ListenBrainz with token enables Connect.
    state.scrobble = Some(ScrobbleValue { last_fm_keys: true, last_fm_user: None, listen_brainz_user: None });
    state.settings_ui.scrobble.listenbrainz_token = "tok".into();
    let disc_tree = build_settings(&state);
    assert_eq!(find_named(&disc_tree, "Connect to Last.fm").unwrap().on.click, Some(Act::LastFmConnect));
    assert_eq!(find_named(&disc_tree, "Check and save").unwrap().on.click, Some(Act::ListenBrainzConnect));

    // 4. SpotifyPlaylists & PlaylistCopy dialogs.
    state.spotify_lists = SpotifyListsState::Ready(vec![SpotifyList {
        id: "pl1".into(),
        name: "Morning Coffee".into(),
        owner: Some("Me".into()),
        songs: Some(12),
        picture: None,
    }]);
    let sp_dlg = dialog_overlay(&DialogState::SpotifyPlaylists, &state);
    assert_eq!(
        find_named(&sp_dlg, "Copy to a playlist").unwrap().on.click,
        Some(Act::OpenPlaylistCopy {
            playlist_id: "pl1".into(),
            name: "Morning Coffee".into(),
            picture: None
        })
    );

    state.accounts = Some(AccountsValue { state: "signed_out".into(), id: None, accounts: Vec::new() });
    state.playlist_copy = Some(CopyValue {
        state: "idle".into(),
        stage: None,
        completed: 0,
        total: 0,
        playlist_id: None,
        name: None,
        added: 0,
        failed: Vec::new(),
    });
    let copy_choose = dialog_overlay(
        &DialogState::PlaylistCopy {
            playlist_id: "pl1".into(),
            name: "Morning Coffee".into(),
            picture: None,
        },
        &state,
    );
    assert!(find_named(&copy_choose, "New YouTube playlist").unwrap().access.disabled);
    assert_eq!(
        find_named(&copy_choose, "New playlist on this computer").unwrap().on.click,
        Some(Act::CopyStart { destination: "local".into() })
    );

    state.playlist_copy = Some(CopyValue {
        state: "success".into(),
        stage: None,
        completed: 3,
        total: 3,
        playlist_id: Some("local-1".into()),
        name: Some("Morning Coffee".into()),
        added: 2,
        failed: vec![CopyFailureRow {
            title: "Missing Track".into(),
            artist: "Rare Band".into(),
            reason: "NO_MATCH".into(),
        }],
    });
    let copy_report = dialog_overlay(
        &DialogState::PlaylistCopy {
            playlist_id: "pl1".into(),
            name: "Morning Coffee".into(),
            picture: None,
        },
        &state,
    );
    assert_eq!(find_named(&copy_report, "Retry missing").unwrap().on.click, Some(Act::CopyRetry));
    assert_eq!(find_named(&copy_report, "Close").unwrap().on.click, Some(Act::CopyDismissAndClose));
}

#[test]
fn updates_about_banner_and_first_run_setup_emit_expected_actions() {
    use yd_bridge::services::{AccountsValue, Release};

    use crate::pages::menus::{DialogState, dialog_overlay};
    use crate::settings::about::{
        OPEN_SOURCE_PARTS, SOURCE_URL, UpdateCheckResult, build_update_banner, contributors, licence_lines,
    };
    use crate::settings::setup::build_setup;

    // 1. About page: version, disclaimer, updates, licence, source link, credits, Rust libs.
    let mut state = State::new(Texts::of("en"), Colors::DARK);
    state.settings_loaded = true;
    state.settings_page = SettingsPage::About;
    state.about_version = Some("2.0.0".into());
    state.settings_values.insert("desktopUpdateCheck".into(), json!(true));
    state.settings_ui.update_check_result = Some(UpdateCheckResult::UpToDate);

    let about_tree = build_settings(&state);
    let mut about_texts = Vec::new();
    collect_texts(&about_tree, &mut about_texts);
    assert!(about_texts.iter().any(|t| t.contains("2.0.0")));
    assert!(
        about_texts.iter().any(|t| t.contains("Unofficial, not affiliated with YouTube, Google or Spotify")),
        "missing unofficial disclaimer"
    );
    for required in ["YumaPlayer", "ArchiveTune", "Metrolist", "SimpMusic"] {
        assert!(about_texts.iter().any(|t| t.contains(required)), "missing required credit: {required}");
    }
    assert!(
        OPEN_SOURCE_PARTS.iter().any(|(part, _)| part.contains("windows-rs") && part.contains("serde")),
        "new Rust crates must be listed with licences"
    );
    assert!(
        OPEN_SOURCE_PARTS.iter().any(|(part, _)| part.contains("AccessKit")),
        "AccessKit must be listed with its licence"
    );
    assert!(
        OPEN_SOURCE_PARTS.iter().any(|(part, _)| part.contains("webview2-com")),
        "webview2-com must be listed with its licence"
    );
    assert!(!contributors().is_empty(), "bundled contributors.json must parse");
    assert!(licence_lines().len() > 500, "bundled GPL-3.0 LICENSE must load");

    assert_eq!(
        find_named(&about_tree, "Check for updates").unwrap().on.click,
        Some(Act::SetSettingBool { key: "desktopUpdateCheck".into(), value: false })
    );
    assert_eq!(find_named(&about_tree, "Check now").unwrap().on.click, Some(Act::UpdateCheckNow));
    assert_eq!(find_named(&about_tree, "Read the licence").unwrap().on.click, Some(Act::OpenLicence));
    assert_eq!(
        find_named(&about_tree, "Source code").unwrap().on.click,
        Some(Act::OpenLink(SOURCE_URL.into()))
    );

    // Licence dialog renders Close button.
    let lic_dlg = dialog_overlay(&DialogState::Licence, &state);
    assert_eq!(find_named(&lic_dlg, "Close").unwrap().on.click, Some(Act::DismissDialog));

    // 2. UpdateBanner shows Download (HTTPS link) and Dismiss.
    assert!(build_update_banner(&state).is_none());
    state.update_available = Some(Release {
        version: "2.1.0".into(),
        url: "https://github.com/Riekie3/Yuma-Desktop/releases/tag/v2.1.0".into(),
    });
    let banner = build_update_banner(&state).expect("update banner");
    assert_eq!(
        find_named(&banner, "Download").unwrap().on.click,
        Some(Act::OpenLink("https://github.com/Riekie3/Yuma-Desktop/releases/tag/v2.1.0".into()))
    );
    assert_eq!(find_named(&banner, "Dismiss").unwrap().on.click, Some(Act::UpdateDismiss));

    // 3. First-run setup steps 0, 1, 2.
    state.setup_open = true;
    state.setup_step = 0;
    state.settings_values.insert("appLanguage".into(), json!("SYSTEM_DEFAULT"));
    let step0 = build_setup(&state);
    assert_eq!(find_named(&step0, "Skip setup").unwrap().on.click, Some(Act::SetupFinish));
    assert_eq!(find_named(&step0, "Next").unwrap().on.click, Some(Act::SetupNext));
    assert!(matches!(
        find_named(&step0, "System default").unwrap().on.click,
        Some(Act::OpenSettingPicker { ref key, .. }) if key == "appLanguage"
    ));

    state.setup_step = 1;
    state.settings_values.insert("darkMode".into(), json!("AUTO"));
    state.settings_values.insert("pureBlack".into(), json!(false));
    state.settings_values.insert("dynamicTheme".into(), json!(true));
    let step1 = build_setup(&state);
    assert_eq!(find_named(&step1, "Back").unwrap().on.click, Some(Act::SetupBack));
    assert_eq!(find_named(&step1, "Next").unwrap().on.click, Some(Act::SetupNext));
    assert_eq!(
        find_named(&step1, "Pure black").unwrap().on.click,
        Some(Act::SetSettingBool { key: "pureBlack".into(), value: true })
    );

    state.setup_step = 2;
    state.accounts = Some(AccountsValue { state: "signed_out".into(), id: None, accounts: Vec::new() });
    let step2 = build_setup(&state);
    assert_eq!(find_named(&step2, "Back").unwrap().on.click, Some(Act::SetupBack));
    assert_eq!(find_named(&step2, "Start listening").unwrap().on.click, Some(Act::SetupFinish));
    assert_eq!(
        find_named(&step2, "Paste cookie…").unwrap().on.click,
        Some(Act::OpenPasteCookie { service: "youtube".into() })
    );
}

#[test]
fn every_kotlin_settings_key_has_a_rust_settings_row() {
    use std::collections::BTreeMap;
    use std::fs;
    use std::path::Path;

    let app_kt = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../../app/src/main/kotlin/app/yumadesktop");
    let pref_src = fs::read_to_string(app_kt.join("settings/PreferenceKeys.kt")).expect("PreferenceKeys.kt");
    let audio_src = fs::read_to_string(app_kt.join("player/AudioOptions.kt")).expect("AudioOptions.kt");

    // Extract every `val FooKey = ...PreferencesKey("wireName")` from PreferenceKeys.kt + AudioOptions.kt.
    let mut key_map: BTreeMap<String, String> = BTreeMap::new();
    for src in [&pref_src, &audio_src] {
        for line in src.lines() {
            let trimmed = line.trim();
            if let Some(rest) = trimmed.strip_prefix("val ")
                && let Some((name_part, rhs)) = rest.split_once('=')
                && let Some(idx) = rhs.find("PreferencesKey(\"")
            {
                let after = &rhs[idx + "PreferencesKey(\"".len()..];
                if let Some(end) = after.find('"') {
                    let kotlin_name = name_part.trim().to_owned();
                    let wire_name = after[..end].to_owned();
                    key_map.insert(kotlin_name, wire_name);
                }
            }
        }
    }

    // Collect every Kotlin key referenced anywhere in ui/settings/*.kt, ui/setup/*.kt, and lyrics/LyricsProviders.kt.
    let mut kotlin_sources = String::new();
    for dir in ["ui/settings", "ui/setup"] {
        for entry in fs::read_dir(app_kt.join(dir)).expect("ui dir") {
            let path = entry.expect("dir entry").path();
            if path.extension().and_then(|e| e.to_str()) == Some("kt") {
                kotlin_sources.push_str(&fs::read_to_string(path).expect("read kt"));
                kotlin_sources.push('\n');
            }
        }
    }
    kotlin_sources
        .push_str(&fs::read_to_string(app_kt.join("lyrics/LyricsProviders.kt")).expect("LyricsProviders.kt"));

    // Read all Rust settings + app.rs sources.
    let rust_settings_dir = Path::new(env!("CARGO_MANIFEST_DIR")).join("src/settings");
    let mut rust_sources =
        fs::read_to_string(Path::new(env!("CARGO_MANIFEST_DIR")).join("src/app.rs")).expect("app.rs");
    for entry in fs::read_dir(&rust_settings_dir).expect("rust settings dir") {
        let path = entry.expect("dir entry").path();
        if path.extension().and_then(|e| e.to_str()) == Some("rs")
            && path.file_name().and_then(|n| n.to_str()) != Some("tests.rs")
        {
            rust_sources.push_str(&fs::read_to_string(path).expect("read rs"));
            rust_sources.push('\n');
        }
    }

    let mut checked = 0usize;
    let mut missing = Vec::new();
    for (kotlin_name, wire_name) in &key_map {
        // Word-boundary check so short keys don't false-match substrings.
        let used =
            kotlin_sources.split(|c: char| !c.is_alphanumeric() && c != '_').any(|tok| tok == kotlin_name);
        if used {
            checked += 1;
            let quoted = format!("\"{wire_name}\"");
            if !rust_sources.contains(&quoted) {
                missing.push(format!("{kotlin_name} ({wire_name})"));
            }
        }
    }

    assert!(checked >= 55, "expected at least 55 settings keys in Kotlin ui/settings, found {checked}");
    assert!(missing.is_empty(), "Kotlin settings keys missing in Rust settings: {missing:?}");
}
