// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Unit and action tests for R4.1 items, marks, menus, dialogs and shelves.

use std::time::Instant;

use yd_bridge::library::{MarkState, SongMarksValue, WaitingMark};
use yd_bridge::messages::{Card, CardKind, CardPage, Click, LinePart, Track, TrackArtist};
use yd_ui::area::{Area, BuildCx, Host};
use yd_ui::geometry::{Rect, Size};
use yd_ui::interact::Interaction;
use yd_ui::layout::MeasureText;
use yd_ui::node::{Key, Node, TextSpec};
use yd_ui::popup::MenuEntry;
use yd_ui::theme::Colors;

use crate::pages::items::{
    ShelfHeader, TrackRowOptions, download_all_buttons, download_badge, item_card, like_button, result_row,
    shelf, song_shelf, track_row,
};
use crate::pages::menus::{AllSongsOp, CardTarget, DialogState, MenuTarget, build_menu, dialog_overlay};
use crate::pages::{
    DownloadMark, MarksStore, artist_page, card_open_page, format_duration, format_line, track_album_page,
};
use crate::shell::{Act, Page, State};
use crate::texts::Texts;

struct SimpleMeasure;
impl MeasureText for SimpleMeasure {
    fn measure(&mut self, spec: &TextSpec, max_width: Option<f32>) -> Size {
        let raw = spec.text.chars().count() as f32 * spec.style.size * 0.55;
        let width = max_width.map_or(raw, |limit| raw.min(limit));
        Size { width, height: spec.style.line_height }
    }
}

fn sample_track(id: &str) -> Track {
    Track {
        id: id.into(),
        title: format!("Title {id}"),
        artists: "Aster, Linden".into(),
        thumbnail_url: None,
        duration_seconds: Some(185),
        explicit: true,
        artist_list: vec![
            TrackArtist { id: Some("UC1".into()), name: "Aster".into() },
            TrackArtist { id: Some("LA2".into()), name: "Linden".into() },
        ],
        album_id: Some("MPRE123".into()),
        album_name: Some("Glass Meadow".into()),
        is_video: false,
    }
}

fn sample_song_card(id: &str) -> Card {
    let track = sample_track(id);
    Card {
        id: id.into(),
        kind: CardKind::Song,
        title: track.title.clone(),
        line: vec![
            LinePart::Text { text: track.artists.clone() },
            LinePart::Text { text: "Glass Meadow".into() },
        ],
        picture: None,
        explicit: track.explicit,
        liked: false,
        saved: false,
        downloaded: false,
        click: Click::Play { track: Box::new(track) },
        artists: Vec::new(),
        editable: false,
        link: None,
    }
}

#[test]
fn marks_store_applies_reset_and_incremental_diffs() {
    let mut store = MarksStore::default();
    store.apply(&SongMarksValue {
        reset: true,
        liked: vec!["a".into()],
        unliked: vec![],
        disliked: vec!["b".into()],
        undisliked: vec![],
        downloaded: vec!["c".into()],
        undownloaded: vec![],
        waiting: vec![
            WaitingMark { id: "d".into(), mark: MarkState::Running, percent: Some(40) },
            WaitingMark { id: "e".into(), mark: MarkState::Failed, percent: None },
        ],
        settled: vec![],
    });
    assert!(store.is_liked("a"));
    assert!(store.is_disliked("b"));
    assert_eq!(store.download_mark("c"), Some(DownloadMark::Done));
    assert_eq!(store.download_mark("d"), Some(DownloadMark::Running(Some(40))));
    assert_eq!(store.download_mark("e"), Some(DownloadMark::Failed));
    assert!(store.has_downloaded());

    store.apply(&SongMarksValue {
        reset: false,
        liked: vec![],
        unliked: vec!["a".into()],
        disliked: vec![],
        undisliked: vec!["b".into()],
        downloaded: vec!["d".into()],
        undownloaded: vec!["c".into()],
        waiting: vec![],
        settled: vec!["d".into(), "e".into()],
    });
    assert!(!store.is_liked("a"));
    assert!(!store.is_disliked("b"));
    assert_eq!(store.download_mark("c"), None);
    assert_eq!(store.download_mark("d"), Some(DownloadMark::Done));
    assert_eq!(store.download_mark("e"), None);
}

#[test]
fn formatting_durations_and_line_parts() {
    let texts = Texts::of("en");
    assert_eq!(format_duration(75), "1:15");
    assert_eq!(format_duration(3725), "1:02:05");
    let line = format_line(
        &[
            LinePart::Word { key: "desktop_song_count".into(), args: vec!["12".into()] },
            LinePart::Text { text: " ".into() },
            LinePart::Duration { seconds: 125 },
        ],
        &texts,
    );
    assert_eq!(line, "Songs: 12 • 2:05");
}

#[test]
fn track_and_card_links_distinguish_local_and_online_pages() {
    let track = sample_track("s1");
    assert_eq!(
        track_album_page(&track),
        Some(Page::Album { id: "MPRE123".into(), title: "Glass Meadow".into() })
    );
    assert_eq!(
        artist_page(&track.artist_list[0]),
        Some(Page::Artist { id: "UC1".into(), title: "Aster".into() })
    );
    assert_eq!(
        artist_page(&track.artist_list[1]),
        Some(Page::LibraryArtist { id: "LA2".into(), title: "Linden".into() })
    );
    let mut local_album_track = track.clone();
    local_album_track.album_id = Some("LOCAL1".into());
    assert_eq!(
        track_album_page(&local_album_track),
        Some(Page::LibraryAlbum { id: "LOCAL1".into(), title: "Glass Meadow".into() })
    );

    let album_card = Card {
        id: "MPRE9".into(),
        kind: CardKind::Album,
        title: "Night Tides".into(),
        line: vec![],
        picture: None,
        explicit: false,
        liked: false,
        saved: false,
        downloaded: false,
        click: Click::Open { page: CardPage::Album, id: "MPRE9".into() },
        artists: Vec::new(),
        editable: false,
        link: None,
    };
    assert_eq!(
        card_open_page(&album_card),
        Some(Page::Album { id: "MPRE9".into(), title: "Night Tides".into() })
    );
}

#[test]
fn song_menu_contains_all_expected_actions_and_respects_marks() {
    let mut state = State::new(Texts::of("en"), Colors::DARK);
    let track = sample_track("s1");
    std::rc::Rc::make_mut(&mut state.marks).liked.insert("s1".into());
    std::rc::Rc::make_mut(&mut state.marks).waiting.insert("s1".into(), (MarkState::Failed, None));
    state.pinned.insert(("song".into(), "s1".into()));

    let entries = build_menu(&MenuTarget::Song { track: Box::new(track.clone()), extra: Vec::new() }, &state);
    let labels: Vec<&str> = entries
        .iter()
        .filter_map(|entry| match entry {
            MenuEntry::Item { label, .. } => Some(label.as_ref()),
            _ => None,
        })
        .collect();
    assert!(labels.contains(&"Play next"));
    assert!(labels.contains(&"Add to queue"));
    assert!(labels.contains(&"Add to playlist"));
    assert!(labels.contains(&"Remove like"));
    assert!(labels.contains(&"Dislike"));
    assert!(labels.contains(&"Retry"));
    assert!(labels.contains(&"Remove download"));
    assert!(labels.contains(&"View album"));
    assert!(labels.contains(&"Copy link"));
    assert!(labels.contains(&"Remove from speed dial"));
    assert!(labels.iter().any(|l| l.contains("Aster")));
    assert!(labels.iter().any(|l| l.contains("Linden")));
}

#[test]
fn collection_menu_and_download_all_buttons_emit_all_songs_actions() {
    let mut state = State::new(Texts::of("en"), Colors::DARK);
    let entries = build_menu(
        &MenuTarget::Card(CardTarget {
            page: CardPage::Album,
            id: "MPRE5".into(),
            title: "Night Tides".into(),
            picture: None,
            saved: false,
            artists: Vec::new(),
            editable: false,
            link: None,
        }),
        &state,
    );
    let has_play_next = entries.iter().any(|entry| {
        matches!(
            entry,
            MenuEntry::Item { action: Some(Act::AllSongs { page, op: AllSongsOp::PlayNext }), .. }
                if page == "album:MPRE5"
        )
    });
    assert!(has_play_next);

    let tracks = vec![sample_track("t1"), sample_track("t2")];
    assert_eq!(download_all_buttons(&tracks, None, true, &state).len(), 1);
    std::rc::Rc::make_mut(&mut state.marks).downloaded.insert("t1".into());
    assert_eq!(download_all_buttons(&tracks, None, true, &state).len(), 2);
    std::rc::Rc::make_mut(&mut state.marks).downloaded.insert("t2".into());
    assert_eq!(download_all_buttons(&tracks, None, true, &state).len(), 1);
}

#[test]
fn rows_cards_marks_and_dialogs_build_cleanly() {
    let mut state = State::new(Texts::of("en"), Colors::DARK);
    let track = sample_track("s1");
    std::rc::Rc::make_mut(&mut state.marks).waiting.insert("s1".into(), (MarkState::Running, Some(50)));
    assert!(download_badge("s1", &state.marks, &state.texts, &state.colors).is_some());
    assert!(download_badge("s2", &state.marks, &state.texts, &state.colors).is_none());

    let unliked_btn = like_button(&track, false, false, &state.texts, &state.colors);
    assert!(unliked_btn.paint.show_on_hover);
    let liked_btn = like_button(&track, true, false, &state.texts, &state.colors);
    assert!(!liked_btn.paint.show_on_hover);

    let row = track_row(
        &track,
        TrackRowOptions { playing: true, on_click: Some(Act::PlayRow(0)), ..TrackRowOptions::default() },
        &state,
    );
    assert_eq!(row.on.click, Some(Act::PlayRow(0)));
    assert!(row.on.menu.is_some());

    let cards = vec![sample_song_card("s1"), sample_song_card("s2")];
    let res = result_row(&cards[1], &cards, &state);
    assert_eq!(
        res.on.click,
        Some(Act::PlayTracks { tracks: vec![sample_track("s1"), sample_track("s2")].into(), index: 1 })
    );
    let card_node = item_card(&cards[0], &cards, 160.0, &state);
    assert!(card_node.on.click.is_some());
    assert!(card_node.on.menu.is_some());

    let add_dialog = dialog_overlay(&DialogState::AddToPlaylist { tracks: vec![track] }, &state);
    assert!(!add_dialog.children.is_empty());
}

#[test]
fn shelf_scroll_button_moves_horizontal_scroll_offset() {
    struct TestShelf(State);
    impl Area for TestShelf {
        type Action = Act;
        fn build(&self, cx: &BuildCx) -> Node<Act> {
            let cards: Vec<Card> = (1..=8).map(|i| sample_song_card(&format!("s{i}"))).collect();
            let nodes: Vec<Node<Act>> = cards.iter().map(|c| item_card(c, &cards, 160.0, &self.0)).collect();
            Node::column(vec![
                shelf("test", ShelfHeader::new("Test"), nodes, &self.0),
                song_shelf("songs", ShelfHeader::new("Songs"), &cards, 2, cx.window.width, &self.0),
            ])
            .fill_width()
        }
    }

    let state = State::new(Texts::of("en"), Colors::DARK);
    let cx = BuildCx {
        window: Size { width: 600.0, height: 600.0 },
        scale: 1.0,
        colors: state.colors,
        right_to_left: false,
        software: true,
        animations: false,
    };
    let mut host = Host::new();
    let area = Rect::new(0.0, 0.0, 600.0, 600.0);
    host.update(&TestShelf(state), &cx, area, &mut SimpleMeasure);
    let mut ui = Interaction::new();
    ui.set_animations(false);
    let moved = ui.scroll_by(&mut [&mut host], Key::from("shelf:test".to_owned()), 0.8, Instant::now());
    assert!(moved);
    let id = host.find(Key::from("shelf:test".to_owned())).expect("shelf id");
    assert!(host.state(id).scroll > 0.0);
}

fn find_action(node: &Node<Act>, wanted: &Act) -> bool {
    let on = &node.on;
    if [&on.click, &on.menu].iter().any(|a| a.as_ref() == Some(wanted)) {
        return true;
    }
    // A list builds its rows only when it is placed: build them here.
    if let yd_ui::node::Kind::List(spec) = &node.kind {
        return (0..spec.count).any(|at| find_action(&(spec.row)(at), wanted));
    }
    node.children.iter().any(|child| find_action(child, wanted))
}

#[test]
fn home_builds_all_modes_chips_shelves_and_actions() {
    use crate::pages::home::{QuickPicksMode, RollState, build_home};
    use yd_bridge::messages::{HomeValue, PageValue};

    let path = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures/home.json");
    let bytes = std::fs::read(path).expect("home.json");
    let home: PageValue<HomeValue> = serde_json::from_slice(&bytes).expect("parse home.json");

    let mut state = State::new(Texts::of("en"), Colors::DARK);
    state.home = Some(home.clone());

    for mode in [QuickPicksMode::Hero, QuickPicksMode::Card, QuickPicksMode::List] {
        state.quick_picks_mode = mode;
        let tree = build_home(&state, 950.0);
        assert!(find_action(&tree, &Act::HomeRefresh));
        assert!(find_action(&tree, &Act::HomeChip("Relax".into())));
        if mode == QuickPicksMode::Hero {
            assert!(find_action(&tree, &Act::QuickPicksRoll));
        }
    }

    // Roll state highlights and lands properly.
    assert_eq!(RollState::Idle.lit_index(6), None);
    assert_eq!(RollState::Rolling { step: 3, start: 4, winner: 2 }.lit_index(6), Some(1));
    assert_eq!(RollState::Landed { winner: 2 }.lit_index(6), Some(2));

    // When a chip is selected, personal shelves are hidden and only sections remain.
    let mut filtered = home.clone();
    filtered.value.as_mut().unwrap().chips[0].selected = true;
    state.home = Some(filtered);
    state.quick_picks_mode = QuickPicksMode::Hero;
    let filtered_tree = build_home(&state, 950.0);
    assert!(!find_action(&filtered_tree, &Act::QuickPicksRoll));

    // Failed state offers Retry and, when songs are downloaded, Downloaded shortcut.
    std::rc::Rc::make_mut(&mut state.marks).downloaded.insert("h1".into());
    state.home = Some(PageValue { loading: false, failed: true, loading_more: false, value: None });
    let failed_tree = build_home(&state, 950.0);
    assert!(find_action(&failed_tree, &Act::HomeRefresh));
    assert!(find_action(&failed_tree, &Act::Go(Page::DownloadedSongs)));
}

#[test]
fn home_first_scroll_with_real_covers() {
    use std::path::Path;
    use std::time::Duration;
    use yd_bridge::messages::{HomeValue, PageValue};
    use yd_ui::gpu::draw_picture;
    use yd_ui::paint::{Live, covers_ahead, covers_on_screen, paint_live};
    use yd_ui::pictures::{Out, Pictures};
    use yd_ui::text::Measurer;
    use yd_ui::toolkit::Toolkit;

    let fixtures = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures");
    let bytes = std::fs::read(fixtures.join("home.json")).expect("home.json");
    let mut home: PageValue<HomeValue> = serde_json::from_slice(&bytes).expect("parse home.json");
    // Assign real local fixture cover URLs (c01..c20) to every card on Home.
    let mut idx = 0usize;
    let mut next_url = || {
        idx = (idx % 20) + 1;
        format!("cover:c{idx:02}")
    };
    if let Some(val) = &mut home.value {
        for card in val
            .quick_picks
            .iter_mut()
            .chain(val.keep_listening.iter_mut())
            .chain(val.account_playlists.iter_mut())
        {
            let url = next_url();
            card.picture = Some(url.clone());
            if let Click::Play { track } = &mut card.click {
                track.thumbnail_url = Some(url);
            }
        }
        for row in val.similar.iter_mut().chain(val.sections.iter_mut()) {
            row.picture = Some(next_url());
            for card in &mut row.items {
                let url = next_url();
                card.picture = Some(url.clone());
                if let Click::Play { track } = &mut card.click {
                    track.thumbnail_url = Some(url);
                }
            }
        }
    }

    let toolkit = Toolkit::new().expect("toolkit");
    let cx = BuildCx {
        window: Size { width: 1200.0, height: 900.0 },
        scale: 1.0,
        colors: Colors::DARK,
        right_to_left: false,
        software: true,
        animations: false,
    };
    let mut state = State::new(Texts::of("en"), cx.colors);
    state.page = Page::Home;
    state.home = Some(home);

    let mut hosts: [Host<Act>; crate::shell::AREAS] = Default::default();
    let mut text = Measurer { toolkit: &toolkit, right_to_left: false };
    crate::shell::update(&mut hosts, &state, &cx, &mut text);
    let list_id = hosts[crate::shell::PAGE].find(crate::shell::list_key(&Page::Home)).expect("home scroll");

    let mut pictures = Pictures::new(|| {});
    let answer = |pictures: &mut Pictures| {
        for out in pictures.take_out() {
            if let Out::Ask { req, url, .. } = out {
                let path = url
                    .strip_prefix("cover:")
                    .map(|name| fixtures.join("covers").join(format!("{name}.png")));
                pictures.answered(req, path.as_deref().and_then(Path::to_str));
            }
        }
        pictures.wait(Duration::from_secs(5));
        pictures.collect();
    };

    // Prefetch visible + next screen before scrolling (R4.2 trap).
    let page_rect = crate::shell::rects(cx.window, false, false)[crate::shell::PAGE];
    let mut visible_wants = Vec::new();
    let mut wants = Vec::new();
    if let (Some(tree), Some(placed)) = (hosts[crate::shell::PAGE].tree(), hosts[crate::shell::PAGE].placed())
    {
        covers_on_screen(tree, placed, page_rect, 1.0, &mut visible_wants);
        covers_ahead(tree, placed, page_rect, page_rect.height, 1.0, &mut wants);
    }
    assert!(
        wants.len() > visible_wants.len(),
        "expected next-screen covers to be prefetched (visible={}, ahead={})",
        visible_wants.len(),
        wants.len()
    );
    pictures.on_screen(&wants);
    answer(&mut pictures);

    let mut frame_ms = Vec::new();
    let _ = draw_picture(&toolkit, cx.window.width, cx.window.height, 1.0, true, |canvas| {
        for step in 0..20 {
            let offset = step as f32 * 60.0;
            hosts[crate::shell::PAGE].scroll_to(list_id, offset);
            crate::shell::update(&mut hosts, &state, &cx, &mut text);
            let mut now_wants = Vec::new();
            if let (Some(tree), Some(placed)) =
                (hosts[crate::shell::PAGE].tree(), hosts[crate::shell::PAGE].placed())
            {
                covers_on_screen(tree, placed, page_rect, 1.0, &mut now_wants);
            }
            pictures.on_screen(&now_wants);
            answer(&mut pictures);
            let t0 = Instant::now();
            canvas.clear(cx.colors.surface);
            if let (Some(tree), Some(placed)) =
                (hosts[crate::shell::PAGE].tree(), hosts[crate::shell::PAGE].placed())
            {
                let mut live = Live { animations: false, pictures: Some(&mut pictures), ..Live::still() };
                paint_live(canvas, tree, placed, &mut live, &mut |_, _, _| {});
            }
            frame_ms.push(t0.elapsed().as_secs_f64() * 1000.0);
        }
    })
    .expect("draw home scroll");
    frame_ms.sort_by(|a, b| a.total_cmp(b));
    let median = frame_ms[frame_ms.len() / 2];
    let p99 = frame_ms[frame_ms.len() - 1];
    eprintln!("home scroll (20 frames, software WARP, real covers): median={median:.2} ms, max={p99:.2} ms");
}

#[test]
fn search_page_builds_history_suggestions_tabs_results_and_errors() {
    use crate::pages::search::build_search;
    use yd_bridge::messages::{PageValue, SearchValue};

    let mut state = State::new(Texts::of("en"), Colors::DARK);
    state.page = Page::Search;

    // 1. History view (empty input, recent entries)
    state.search = Some(PageValue {
        loading: false,
        failed: false,
        loading_more: false,
        value: Some(SearchValue {
            input: String::new(),
            input_revision: 0,
            query: String::new(),
            tab: "songs".into(),
            show_results: false,
            suggestions: vec![],
            recent: vec!["paper boats".into(), "made up".into()],
            items: vec![],
            more_failed: false,
            has_more: false,
        }),
    });
    let hist = build_search(&state);
    assert!(find_action(&hist, &Act::SearchForgetAll));
    assert!(find_action(&hist, &Act::SearchForget("paper boats".into())));
    assert!(find_action(&hist, &Act::SearchSubmit(Some("paper boats".into()))));
    assert!(!find_action(&hist, &Act::SearchClear));

    // 2. Suggestions view (non-empty input -> Clear button + Fill + Submit, deduplicated)
    state.search_input = "glass".into();
    state.search.as_mut().unwrap().value.as_mut().unwrap().input = "glass".into();
    state.search.as_mut().unwrap().value.as_mut().unwrap().suggestions =
        vec!["glass meadow".into(), "glass meadow".into(), "glass animals".into()];
    let sugg = build_search(&state);
    assert!(find_action(&sugg, &Act::SearchClear));
    assert!(find_action(&sugg, &Act::SearchFill("glass meadow".into())));
    assert!(find_action(&sugg, &Act::SearchSubmit(Some("glass animals".into()))));

    // 3. Results view with all 4 tabs and fixture items
    let path = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures/search.json");
    let bytes = std::fs::read(path).expect("search.json");
    let search: PageValue<SearchValue> = serde_json::from_slice(&bytes).expect("parse search.json");
    state.search_input = "made up".into();
    state.search = Some(search);
    let res = build_search(&state);
    for tab in ["songs", "albums", "artists", "playlists"] {
        assert!(find_action(&res, &Act::SearchTab(tab.into())), "missing tab {tab}");
    }

    // 4. Failed search shows Retry and Downloaded shortcut when songs are downloaded
    std::rc::Rc::make_mut(&mut state.marks).downloaded.insert("d1".into());
    state.search = Some(PageValue {
        loading: false,
        failed: true,
        loading_more: false,
        value: Some(SearchValue {
            input: "fail".into(),
            input_revision: 2,
            query: "fail".into(),
            tab: "songs".into(),
            show_results: true,
            suggestions: vec![],
            recent: vec![],
            items: vec![],
            more_failed: false,
            has_more: false,
        }),
    });
    let err = build_search(&state);
    assert!(find_action(&err, &Act::SearchRetry));
    assert!(find_action(&err, &Act::Go(Page::DownloadedSongs)));
}

#[test]
fn album_artist_and_artist_items_emit_expected_actions() {
    use crate::pages::online::{build_album, build_artist, build_artist_items};
    use std::path::Path;
    use yd_bridge::messages::{AlbumValue, ArtistValue, ItemsValue, PageValue};

    let fixtures = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures");
    let mut state = State::new(Texts::of("en"), Colors::DARK);

    // Album
    let album: PageValue<AlbumValue> =
        serde_json::from_slice(&std::fs::read(fixtures.join("album.json")).unwrap()).unwrap();
    state.album = Some(album);
    let tree = build_album("MPREx", &state, 960.0);
    assert!(find_action(&tree, &Act::PlaySource { source: "album:MPREx".into(), index: -1, shuffle: false }));
    assert!(find_action(&tree, &Act::PlaySource { source: "album:MPREx".into(), index: -1, shuffle: true }));
    assert!(find_action(&tree, &Act::PlaySource { source: "album:MPREx".into(), index: 0, shuffle: false }));
    assert!(find_action(&tree, &Act::PageSave("album:MPREx".into())));
    assert!(find_action(&tree, &Act::Go(Page::Artist { id: "UCArtist".into(), title: "Artist".into() })));
    assert!(find_action(
        &tree,
        &Act::Go(Page::Album { id: "MPREv2".into(), title: "Blue Hours (Deluxe)".into() })
    ));

    // Artist
    let artist: PageValue<ArtistValue> =
        serde_json::from_slice(&std::fs::read(fixtures.join("artist.json")).unwrap()).unwrap();
    state.artist = Some(artist);
    let tree = build_artist("UCx", &state, 960.0);
    assert!(find_action(&tree, &Act::PlaySource { source: "artist:UCx".into(), index: -1, shuffle: false }));
    assert!(find_action(&tree, &Act::PlaySource { source: "artist:UCx".into(), index: -1, shuffle: true }));
    assert!(find_action(
        &tree,
        &Act::PlaySource { source: "artist_radio:UCx".into(), index: -1, shuffle: false }
    ));
    assert!(find_action(&tree, &Act::PageSave("artist:UCx".into())));
    assert!(find_action(&tree, &Act::ToggleArtistDescription));
    assert!(find_action(
        &tree,
        &Act::Go(Page::ArtistItems { id: "VLall-songs".into(), params: None, title: "Top songs".into() })
    ));
    assert!(find_action(
        &tree,
        &Act::Go(Page::ArtistItems {
            id: "MPADall-albums".into(),
            params: Some("p".into()),
            title: "Albums".into(),
        })
    ));

    // Artist items (songs + grid + failed retry)
    let items: PageValue<ItemsValue> =
        serde_json::from_slice(&std::fs::read(fixtures.join("artist_items.json")).unwrap()).unwrap();
    state.artist_items = Some(items.clone());
    let tree = build_artist_items("VLall-songs", None, &state);
    assert!(find_action(
        &tree,
        &Act::PlaySource { source: "items:VLall-songs|".into(), index: -1, shuffle: false }
    ));
    assert!(find_action(
        &tree,
        &Act::PlaySource { source: "items:VLall-songs|".into(), index: 0, shuffle: false }
    ));

    let mut as_grid = items;
    as_grid.value.as_mut().unwrap().songs = false;
    state.artist_items = Some(as_grid);
    let grid_tree = build_artist_items("MPADall-albums", Some("p"), &state);
    assert!(!find_action(
        &grid_tree,
        &Act::PlaySource { source: "items:MPADall-albums|p".into(), index: -1, shuffle: false }
    ));

    state.artist_items = Some(PageValue { loading: false, failed: true, loading_more: false, value: None });
    let fail_tree = build_artist_items("VLall-songs", None, &state);
    assert!(find_action(&fail_tree, &Act::PageRetry("items:VLall-songs|".into())));
}

#[test]
fn playlist_move_keys_match_brain_before_semantics() {
    use crate::pages::playlists::apply_playlist_move;
    use yd_bridge::library::PlaylistEntry;

    let entry = |key: i64| PlaylistEntry { key, song: sample_track(&format!("s{key}")) };
    let mut entries = vec![entry(10), entry(20), entry(30), entry(40)];

    // Forward: 0 -> 2 => [20, 30, 10, 40], before = Some(40)
    assert_eq!(apply_playlist_move(&mut entries, 0, 2), Some((10, Some(40))));
    assert_eq!(entries.iter().map(|e| e.key).collect::<Vec<_>>(), vec![20, 30, 10, 40]);

    // To end: 0 -> 3 => [30, 10, 40, 20], before = None
    assert_eq!(apply_playlist_move(&mut entries, 0, 3), Some((20, None)));
    assert_eq!(entries.iter().map(|e| e.key).collect::<Vec<_>>(), vec![30, 10, 40, 20]);

    // Backward: 3 -> 1 => [30, 20, 10, 40], before = Some(10)
    assert_eq!(apply_playlist_move(&mut entries, 3, 1), Some((20, Some(10))));
    assert_eq!(entries.iter().map(|e| e.key).collect::<Vec<_>>(), vec![30, 20, 10, 40]);

    // No-op move returns None
    assert_eq!(apply_playlist_move(&mut entries, 1, 1), None);
}

#[test]
fn online_spotify_and_own_playlists_emit_expected_actions() {
    use crate::pages::menus::ExtraMenuAction;
    use crate::pages::playlists::{build_local_playlist, build_online_playlist, build_spotify_playlist};
    use std::path::Path;
    use yd_bridge::library::PlaylistValue as LocalPlaylistValue;
    use yd_bridge::messages::{PageValue, PlaylistValue as OnlinePlaylistValue, SpotifyValue};

    let fixtures = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures");
    let mut state = State::new(Texts::of("en"), Colors::DARK);

    // Online YouTube playlist
    let online: PageValue<OnlinePlaylistValue> =
        serde_json::from_slice(&std::fs::read(fixtures.join("online_playlist.json")).unwrap()).unwrap();
    state.online_playlist = Some(online);
    let tree = build_online_playlist("PLother", &state);
    assert!(find_action(
        &tree,
        &Act::PlaySource { source: "playlist:PLother".into(), index: 0, shuffle: false }
    ));
    assert!(find_action(
        &tree,
        &Act::PlaySource { source: "playlist:PLother".into(), index: -1, shuffle: true }
    ));
    assert!(find_action(&tree, &Act::PageSave("playlist:PLother".into())));

    // Spotify playlist + right-click copy link
    let spotify: PageValue<SpotifyValue> =
        serde_json::from_slice(&std::fs::read(fixtures.join("spotify_playlist.json")).unwrap()).unwrap();
    state.spotify_playlist = Some(spotify);
    let tree = build_spotify_playlist("SP1", &state);
    assert!(find_action(&tree, &Act::PlaySource { source: "spotify:SP1".into(), index: 0, shuffle: false }));
    assert!(find_action(&tree, &Act::PlaySource { source: "spotify:SP1".into(), index: -1, shuffle: true }));
    let sp_menu = build_menu(&MenuTarget::SpotifySong { list: "SP1".into(), id: "s1".into() }, &state);
    assert_eq!(sp_menu.len(), 5);

    // Own local playlist (rename, delete, pin, remove from playlist menu)
    let local: LocalPlaylistValue =
        serde_json::from_slice(&std::fs::read(fixtures.join("playlist.json")).unwrap()).unwrap();
    let name = local.name.clone();
    state.local_playlist = Some(local);
    let tree = build_local_playlist("LPseed1", &state);
    assert!(find_action(&tree, &Act::OpenRenamePlaylist { id: "LPseed1".into(), name: name.clone() }));
    assert!(find_action(&tree, &Act::ConfirmDeletePlaylist { id: "LPseed1".into(), name, editable: true }));
    assert!(find_action(&tree, &Act::Pin { kind: "playlist".into(), id: "LPseed1".into(), song: None }));

    let song_with_remove = build_menu(
        &MenuTarget::Song {
            track: Box::new(sample_track("seed0000001")),
            extra: vec![ExtraMenuAction::RemoveFromPlaylist { playlist_id: "LPseed1".into(), entry_key: 4 }],
        },
        &state,
    );
    let has_remove = song_with_remove.iter().any(|e| {
        matches!(e, MenuEntry::Item { action: Some(Act::PlaylistRemove { id, key: 4 }), .. } if id == "LPseed1")
    });
    assert!(has_remove);
}

#[test]
fn explore_new_releases_charts_and_browse_emit_expected_actions() {
    use crate::pages::explore::{ReleaseTab, build_browse, build_charts, build_explore, build_new_releases};
    use std::path::Path;
    use yd_bridge::messages::{ExploreValue, PageValue, ReleasesValue, RowsValue};

    let fixtures = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures");
    let mut state = State::new(Texts::of("en"), Colors::DARK);

    // Explore
    let explore: PageValue<ExploreValue> =
        serde_json::from_slice(&std::fs::read(fixtures.join("explore.json")).unwrap()).unwrap();
    state.explore = Some(explore);
    let tree = build_explore(&state, 960.0);
    assert!(find_action(&tree, &Act::Go(Page::NewReleases)));
    assert!(find_action(&tree, &Act::Go(Page::Charts)));
    assert!(find_action(
        &tree,
        &Act::Go(Page::Browse {
            id: "FEmusic_moods_and_genres_category".into(),
            params: Some("p-chill".into()),
            title: "Chill".into(),
        })
    ));

    // New Releases: All, Albums, Singles tabs present; Eps hidden because fixture has no EPs.
    let releases: PageValue<ReleasesValue> =
        serde_json::from_slice(&std::fs::read(fixtures.join("new_releases.json")).unwrap()).unwrap();
    state.new_releases = Some(releases);
    let tree = build_new_releases(&state);
    assert!(find_action(&tree, &Act::SelectReleaseTab(ReleaseTab::All)));
    assert!(find_action(&tree, &Act::SelectReleaseTab(ReleaseTab::Albums)));
    assert!(find_action(&tree, &Act::SelectReleaseTab(ReleaseTab::Singles)));
    assert!(!find_action(&tree, &Act::SelectReleaseTab(ReleaseTab::Eps)));
    assert!(find_action(&tree, &Act::Go(Page::Album { id: "MPREn1".into(), title: "Fresh album".into() })));
    state.release_tab = ReleaseTab::Singles;
    let singles_tree = build_new_releases(&state);
    assert!(!find_action(
        &singles_tree,
        &Act::Go(Page::Album { id: "MPREn1".into(), title: "Fresh album".into() })
    ));
    assert!(find_action(
        &singles_tree,
        &Act::Go(Page::Album { id: "MPREn2".into(), title: "Fresh single".into() })
    ));

    // Charts
    let charts: PageValue<RowsValue> =
        serde_json::from_slice(&std::fs::read(fixtures.join("charts.json")).unwrap()).unwrap();
    state.charts = Some(charts);
    let charts_tree = build_charts(&state, 960.0);
    assert!(!charts_tree.children.is_empty());

    // Browse (multi-row fixture + single-row songs + failed retry)
    let browse: PageValue<RowsValue> =
        serde_json::from_slice(&std::fs::read(fixtures.join("browse.json")).unwrap()).unwrap();
    state.browse = Some(browse.clone());
    let browse_tree = build_browse("FEmusic_moods_and_genres_category", Some("p-chill"), &state, 960.0);
    assert!(find_action(
        &browse_tree,
        &Act::Go(Page::OnlinePlaylist { id: "c1".into(), title: "Calm evening".into() })
    ));

    let mut single_songs = browse;
    single_songs.value.as_mut().unwrap().rows.remove(0);
    state.browse = Some(single_songs);
    let songs_tree = build_browse("FEmusic_moods_and_genres_category", Some("p-chill"), &state, 960.0);
    assert!(!songs_tree.children.is_empty());

    state.browse = Some(PageValue { loading: false, failed: true, loading_more: false, value: None });
    let fail_tree = build_browse("FEmusic_moods_and_genres_category", Some("p-chill"), &state, 960.0);
    assert!(find_action(
        &fail_tree,
        &Act::PageRetry("browse:FEmusic_moods_and_genres_category|p-chill".into())
    ));
}

#[test]
fn library_tabs_collections_auto_playlists_and_disliked_emit_expected_actions() {
    use crate::pages::library::{
        AutoPlaylistKind, CollectionFilter, LibraryTab, LibraryViewType, SongFilter, SortTarget, TopPeriod,
        build_auto_playlist, build_collection, build_library, sort_menu_entries,
    };
    use std::path::Path;
    use std::rc::Rc;
    use yd_bridge::library::{CardsValue, SongsValue};

    let fixtures = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures");
    let mut state = State::new(Texts::of("en"), Colors::DARK);
    state.page = Page::Library;

    // 1. Songs tab: tabs, filter chips, sort menu, reverse direction
    let songs: SongsValue =
        serde_json::from_slice(&std::fs::read(fixtures.join("library_songs.json")).unwrap()).unwrap();
    state.songs = Rc::new(songs.songs.clone());
    state.library_songs_loaded = true;
    let tree = build_library(&state);
    assert!(find_action(
        &tree,
        &Act::SetSettingString { key: "chipSortType".into(), value: "ALBUMS".into() }
    ));
    assert!(find_action(&tree, &Act::SetSettingString { key: "songFilter".into(), value: "LIBRARY".into() }));
    assert!(find_action(&tree, &Act::OpenSortMenu(SortTarget::Songs)));
    assert!(find_action(&tree, &Act::SetSettingBool { key: "songSortDescending".into(), value: false }));

    let entries = sort_menu_entries(SortTarget::Songs, "CREATE_DATE", &state.texts);
    assert_eq!(entries.len(), 4);

    // 2. Albums tab: list & grid views, filter chips, view toggle
    let albums: CardsValue =
        serde_json::from_slice(&std::fs::read(fixtures.join("library_albums.json")).unwrap()).unwrap();
    state.library_prefs.tab = LibraryTab::Albums;
    state.library_prefs.album_filter = CollectionFilter::Liked;
    state.library_prefs.album_view = LibraryViewType::Grid;
    state.library_albums = Some(albums.cards);
    let tree = build_library(&state);
    assert!(find_action(
        &tree,
        &Act::SetSettingString { key: "albumFilter".into(), value: "LIBRARY".into() }
    ));
    assert!(find_action(&tree, &Act::OpenSortMenu(SortTarget::Albums)));
    assert!(find_action(&tree, &Act::SetSettingString { key: "albumViewType".into(), value: "LIST".into() }));

    // 3. Artists tab: empty + populated
    let artists: CardsValue =
        serde_json::from_slice(&std::fs::read(fixtures.join("library_artists.json")).unwrap()).unwrap();
    state.library_prefs.tab = LibraryTab::Artists;
    state.library_artists = Some(artists.cards);
    let tree = build_library(&state);
    assert!(find_action(&tree, &Act::OpenSortMenu(SortTarget::Artists)));
    assert!(find_action(
        &tree,
        &Act::SetSettingString { key: "artistViewType".into(), value: "GRID".into() }
    ));

    // 4. CollectionScreen (LibraryAlbum / LibraryArtist)
    state.collection_songs = Some(Rc::new(songs.songs.clone()));
    let col_tree = build_collection(&state);
    assert!(find_action(&col_tree, &Act::PlayTracks { tracks: songs.songs.clone().into(), index: 0 }));
    assert!(find_action(&col_tree, &Act::ShufflePlayTracks(songs.songs.clone().into())));

    // 5. AutoPlaylist (My top with period chips + Disliked with single-song play & remove dislike)
    state.library_prefs.top_period = TopPeriod::Week;
    state.auto_songs = Some(Rc::new(songs.songs.clone()));
    let top_tree = build_auto_playlist(AutoPlaylistKind::Top, &state);
    assert!(find_action(
        &top_tree,
        &Act::SetSettingString { key: "desktopTopPeriod".into(), value: "YEAR".into() }
    ));
    assert!(find_action(&top_tree, &Act::PlayTracks { tracks: songs.songs.clone().into(), index: 0 }));

    let mut unnamed = sample_track("old-one");
    unnamed.title.clear();
    unnamed.artists.clear();
    let disliked_tracks = vec![sample_track("m"), unnamed];
    state.auto_songs = Some(Rc::new(disliked_tracks));
    let disliked_tree = build_auto_playlist(AutoPlaylistKind::Disliked, &state);
    assert!(!disliked_tree.children.is_empty());

    // 6. Settings round-trip into LibraryPrefs
    let mut map = std::collections::BTreeMap::new();
    map.insert("chipSortType".into(), serde_json::json!("ARTISTS"));
    map.insert("songFilter".into(), serde_json::json!("LIBRARY"));
    map.insert("albumViewType".into(), serde_json::json!("GRID"));
    map.insert("artistSortDescending".into(), serde_json::json!(false));
    map.insert("desktopTopPeriod".into(), serde_json::json!("MONTH"));
    state.library_prefs.apply_settings(&map);
    assert_eq!(state.library_prefs.tab, LibraryTab::Artists);
    assert_eq!(state.library_prefs.song_filter, SongFilter::Library);
    assert_eq!(state.library_prefs.album_view, LibraryViewType::Grid);
    assert!(!state.library_prefs.artist_desc);
    assert_eq!(state.library_prefs.top_period, TopPeriod::Month);
}

#[test]
fn library_scroll_with_real_covers() {
    use crate::pages::library::{LibraryTab, LibraryViewType};
    use std::path::Path;
    use std::rc::Rc;
    use std::time::{Duration, Instant};
    use yd_bridge::messages::{Card, CardKind, CardPage, Click, LinePart};
    use yd_ui::area::{BuildCx, Host};
    use yd_ui::geometry::Size;
    use yd_ui::gpu::draw_picture;
    use yd_ui::paint::{Live, covers_on_screen, paint_live};
    use yd_ui::pictures::{Out, Pictures};
    use yd_ui::text::Measurer;
    use yd_ui::toolkit::Toolkit;

    let fixtures = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures");
    let songs: Vec<Track> = (0..5_000)
        .map(|i| {
            let mut t = sample_track(&format!("lib-{i:05}"));
            t.thumbnail_url = Some(format!("cover:c{:02}", (i % 20) + 1));
            t
        })
        .collect();
    let albums: Vec<Card> = (0..500)
        .map(|i| Card {
            id: format!("MPRE{i:04}"),
            kind: CardKind::Album,
            title: format!("Album {i}"),
            line: vec![LinePart::Word { key: "desktop_song_count".into(), args: vec!["10".into()] }],
            picture: Some(format!("cover:c{:02}", (i % 20) + 1)),
            explicit: false,
            liked: false,
            saved: false,
            downloaded: false,
            click: Click::Open { page: CardPage::LibraryAlbum, id: format!("MPRE{i:04}") },
            artists: Vec::new(),
            editable: false,
            link: None,
        })
        .collect();

    let toolkit = Toolkit::new().expect("toolkit");
    let cx = BuildCx {
        window: Size { width: 1200.0, height: 900.0 },
        scale: 1.0,
        colors: Colors::DARK,
        right_to_left: false,
        software: true,
        animations: false,
    };
    let page_rect = crate::shell::rects(cx.window, false, false)[crate::shell::PAGE];
    let mut pictures = Pictures::new(|| {});
    let answer = |pictures: &mut Pictures| {
        for out in pictures.take_out() {
            if let Out::Ask { req, url, .. } = out {
                let path = url
                    .strip_prefix("cover:")
                    .map(|name| fixtures.join("covers").join(format!("{name}.png")));
                pictures.answered(req, path.as_deref().and_then(Path::to_str));
            }
        }
        pictures.wait(Duration::from_secs(5));
        pictures.collect();
    };

    // Measure 5,000-song list scroll and 500-album grid scroll with real covers.
    for (label, tab) in [("songs-5000", LibraryTab::Songs), ("albums-grid-500", LibraryTab::Albums)] {
        let mut state = State::new(Texts::of("en"), cx.colors);
        state.page = Page::Library;
        state.library_prefs.tab = tab;
        state.library_prefs.album_view = LibraryViewType::Grid;
        state.songs = Rc::new(songs.clone());
        state.library_songs_loaded = true;
        state.library_albums = Some(albums.clone());

        let mut hosts: [Host<Act>; crate::shell::AREAS] = Default::default();
        let mut text = Measurer { toolkit: &toolkit, right_to_left: false };
        crate::shell::update(&mut hosts, &state, &cx, &mut text);
        let list_id =
            hosts[crate::shell::PAGE].find(crate::shell::list_key(&Page::Library)).expect("library list");

        let mut frame_ms = Vec::new();
        let _ = draw_picture(&toolkit, cx.window.width, cx.window.height, 1.0, true, |canvas| {
            for step in 0..20 {
                hosts[crate::shell::PAGE].scroll_to(list_id, step as f32 * 180.0);
                crate::shell::update(&mut hosts, &state, &cx, &mut text);
                let mut wants = Vec::new();
                if let (Some(tree), Some(placed)) =
                    (hosts[crate::shell::PAGE].tree(), hosts[crate::shell::PAGE].placed())
                {
                    covers_on_screen(tree, placed, page_rect, 1.0, &mut wants);
                }
                pictures.on_screen(&wants);
                answer(&mut pictures);
                let t0 = Instant::now();
                canvas.clear(cx.colors.surface);
                if let (Some(tree), Some(placed)) =
                    (hosts[crate::shell::PAGE].tree(), hosts[crate::shell::PAGE].placed())
                {
                    let mut live = Live { animations: false, pictures: Some(&mut pictures), ..Live::still() };
                    paint_live(canvas, tree, placed, &mut live, &mut |_, _, _| {});
                }
                frame_ms.push(t0.elapsed().as_secs_f64() * 1000.0);
            }
        })
        .expect("draw library scroll");
        frame_ms.sort_by(|a, b| a.total_cmp(b));
        let median = frame_ms[frame_ms.len() / 2];
        let max = frame_ms[frame_ms.len() - 1];
        eprintln!(
            "library {label} scroll (20 frames, software WARP, real covers): median={median:.2} ms, max={max:.2} ms"
        );
    }
}

#[test]
fn playlists_tab_tags_pins_and_manage_tags_dialog_emit_expected_actions() {
    use crate::pages::library::{
        AutoPlaylistKind, DEFAULT_TAG_COLORS, LibraryTab, LibraryViewType, PlaylistSource, SPOTIFY_LIKED_ID,
        SortTarget, SpotifyListsState, build_library,
    };
    use crate::pages::menus::{DialogState, dialog_overlay};
    use crate::pages::playlists::build_local_playlist;
    use std::path::Path;
    use yd_bridge::library::{PlaylistValue, PlaylistsValue, TagsValue};
    use yd_bridge::services::{AccountRow, AccountsValue, SpotifyList, SpotifyValue};

    let fixtures = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures");
    let playlists: PlaylistsValue =
        serde_json::from_slice(&std::fs::read(fixtures.join("library_playlists.json")).unwrap()).unwrap();
    let tags: TagsValue =
        serde_json::from_slice(&std::fs::read(fixtures.join("tags.json")).unwrap()).unwrap();
    let local: PlaylistValue =
        serde_json::from_slice(&std::fs::read(fixtures.join("playlist.json")).unwrap()).unwrap();

    let mut state = State::new(Texts::of("en"), Colors::DARK);
    state.page = Page::Library;
    state.library_prefs.tab = LibraryTab::Playlists;
    state.library_playlists = Some(playlists.cards);
    state.tags = tags;
    state.spotify = Some(SpotifyValue {
        state: "signed_in".into(),
        name: Some("Listener".into()),
        picture: None,
        browser: true,
    });
    state.spotify_lists = SpotifyListsState::Ready(vec![SpotifyList {
        id: "37i9".into(),
        name: "Spotify road trip".into(),
        owner: Some("Someone".into()),
        songs: Some(12),
        picture: None,
    }]);

    // 1. All source: Create playlist, Sort, View toggle, Tag filter, Manage tags, Auto playlists, Spotify
    let tree = build_library(&state);
    assert!(find_action(&tree, &Act::OpenCreatePlaylist));
    assert!(find_action(&tree, &Act::OpenSortMenu(SortTarget::Playlists)));
    assert!(find_action(
        &tree,
        &Act::SetSettingString { key: "playlistViewType".into(), value: "GRID".into() }
    ));
    assert!(find_action(&tree, &Act::ToggleTagFilter("TAGseed".into())));
    assert!(find_action(&tree, &Act::OpenManageTags(None)));
    assert!(find_action(&tree, &Act::Go(Page::AutoPlaylist(AutoPlaylistKind::Liked))));
    assert!(find_action(&tree, &Act::Go(Page::AutoPlaylist(AutoPlaylistKind::Top))));
    assert!(find_action(&tree, &Act::Go(Page::AutoPlaylist(AutoPlaylistKind::Disliked))));
    assert!(find_action(
        &tree,
        &Act::Go(Page::SpotifyPlaylist { id: SPOTIFY_LIKED_ID.into(), title: "Liked Songs".into() })
    ));
    assert!(find_action(
        &tree,
        &Act::Go(Page::SpotifyPlaylist { id: "37i9".into(), title: "Spotify road trip".into() })
    ));

    // 2. Grid view & tag filter hides auto playlists
    state.library_prefs.playlist_view = LibraryViewType::Grid;
    state.chosen_tags = vec!["TAGseed".into()];
    let filtered = build_library(&state);
    assert!(!find_action(&filtered, &Act::Go(Page::AutoPlaylist(AutoPlaylistKind::Liked))));

    // 3. YouTube source with signed-in account shows Sync now; signed-out Spotify shows Open Settings
    state.chosen_tags.clear();
    state.library_prefs.playlist_source = PlaylistSource::YouTube;
    state.accounts = Some(AccountsValue {
        state: "signed_in".into(),
        id: Some("a1".into()),
        accounts: vec![AccountRow {
            id: "a1".into(),
            name: "User".into(),
            email: None,
            handle: None,
            picture: None,
            active: true,
            sync: true,
            playlists: vec![],
            browser: false,
        }],
    });
    let yt_tree = build_library(&state);
    assert!(find_action(&yt_tree, &Act::SyncNow));

    state.library_prefs.playlist_source = PlaylistSource::Spotify;
    state.spotify =
        Some(SpotifyValue { state: "signed_out".into(), name: None, picture: None, browser: false });
    let sp_out = build_library(&state);
    assert!(find_action(&sp_out, &Act::Go(Page::Settings)));

    // 4. Local playlist page shows Manage tags button & tag chip
    state.local_playlist = Some(local);
    let own = build_local_playlist("LPseed1", &state);
    assert!(find_action(&own, &Act::OpenManageTags(Some("LPseed1".into()))));

    // 5. ManageTagsDialog emits TagSet, TagEditStart, TagDelete, TagSelectColor, TagSave
    let dialog = DialogState::ManageTags {
        playlist_id: Some("LPseed1".into()),
        editing_id: None,
        name: "Road".into(),
        color: DEFAULT_TAG_COLORS[0].into(),
        revision: 1,
    };
    let dlg_tree = dialog_overlay(&dialog, &state);
    assert!(find_action(
        &dlg_tree,
        &Act::TagSet { playlist: "LPseed1".into(), tag: "TAGseed".into(), tagged: false }
    ));
    assert!(find_action(&dlg_tree, &Act::TagDelete("TAGseed".into())));
    assert!(find_action(&dlg_tree, &Act::TagSelectColor(DEFAULT_TAG_COLORS[1].into())));
    assert!(find_action(&dlg_tree, &Act::TagSave));
}

#[test]
fn downloads_page_emits_queue_and_downloaded_actions() {
    use crate::pages::library::{LibraryTab, build_downloads_list, build_library};
    use std::rc::Rc;
    use yd_bridge::library::{DownloadRow, DownloadsValue, MarkState};

    let mut state = State::new(Texts::of("en"), Colors::DARK);
    state.page = Page::Library;
    state.library_prefs.tab = LibraryTab::Downloaded;

    // 1. Empty state
    state.auto_songs = Some(Rc::new(Vec::new()));
    state.downloads = Some(DownloadsValue { rows: Vec::new(), stopped: None });
    let empty = build_library(&state);
    assert!(!empty.children.is_empty());

    // 2. Active queue + downloaded songs (running, paused, failed)
    state.downloads = Some(DownloadsValue {
        rows: vec![
            DownloadRow {
                song: sample_track("r1"),
                mark: MarkState::Running,
                percent: Some(42),
                problem: None,
            },
            DownloadRow { song: sample_track("p1"), mark: MarkState::Paused, percent: None, problem: None },
            DownloadRow {
                song: sample_track("f1"),
                mark: MarkState::Failed,
                percent: None,
                problem: Some("UNAVAILABLE".into()),
            },
        ],
        stopped: None,
    });
    state.auto_songs = Some(Rc::new(vec![sample_track("d1"), sample_track("d2")]));
    let node = build_downloads_list(&state, "library-list");
    // List builds rows lazily; build every row via its Kind::List closure to inspect actions.
    let yd_ui::node::Kind::List(spec) = &node.kind else { panic!("expected List") };
    let mut found_pause_all = false;
    let mut found_pause_r1 = false;
    let mut found_resume_p1 = false;
    let mut found_retry_f1 = false;
    let mut found_remove_f1 = false;
    let mut found_play_d1 = false;
    for i in 0..spec.count {
        let row = (spec.row)(i);
        found_pause_all |= find_action(&row, &Act::DownloadPauseAll);
        found_pause_r1 |= find_action(&row, &Act::DownloadPause(vec!["r1".into()]));
        found_resume_p1 |= find_action(&row, &Act::DownloadResume(vec!["p1".into()]));
        found_retry_f1 |= find_action(&row, &Act::DownloadResume(vec!["f1".into()]));
        found_remove_f1 |= find_action(&row, &Act::DownloadRemove(vec!["f1".into()]));
        found_play_d1 |= find_action(
            &row,
            &Act::PlayTracks { tracks: vec![sample_track("d1"), sample_track("d2")].into(), index: 0 },
        );
    }
    assert!(
        found_pause_all
            && found_pause_r1
            && found_resume_p1
            && found_retry_f1
            && found_remove_f1
            && found_play_d1
    );

    // 3. Stopped queue switches Pause all -> Resume all and hides individual Pause buttons
    state.downloads.as_mut().unwrap().stopped = Some("BY_USER".into());
    let stopped = build_downloads_list(&state, "library-list");
    let yd_ui::node::Kind::List(spec) = &stopped.kind else { panic!("expected List") };
    let mut found_resume_all = false;
    let mut found_pause_while_stopped = false;
    for i in 0..spec.count {
        let row = (spec.row)(i);
        found_resume_all |= find_action(&row, &Act::DownloadResumeAll);
        found_pause_while_stopped |= find_action(&row, &Act::DownloadPause(vec!["r1".into()]));
    }
    assert!(found_resume_all);
    assert!(!found_pause_while_stopped);
}

#[test]
fn downloads_scroll_while_downloading_with_real_covers() {
    use crate::pages::library::LibraryTab;
    use std::path::Path;
    use std::rc::Rc;
    use std::time::{Duration, Instant};
    use yd_bridge::library::{DownloadRow, DownloadsValue, MarkState};
    use yd_ui::area::{BuildCx, Host};
    use yd_ui::geometry::Size;
    use yd_ui::gpu::draw_picture;
    use yd_ui::paint::{Live, covers_on_screen, paint_live};
    use yd_ui::pictures::{Out, Pictures};
    use yd_ui::text::Measurer;
    use yd_ui::toolkit::Toolkit;

    let fixtures = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures");
    let downloaded: Vec<Track> = (0..1_000)
        .map(|i| {
            let mut t = sample_track(&format!("dl-{i:04}"));
            t.thumbnail_url = Some(format!("cover:c{:02}", (i % 20) + 1));
            t
        })
        .collect();
    let mut state = State::new(Texts::of("en"), Colors::DARK);
    state.page = Page::Library;
    state.library_prefs.tab = LibraryTab::Downloaded;
    state.auto_songs = Some(Rc::new(downloaded));
    state.downloads = Some(DownloadsValue {
        rows: (0..4)
            .map(|i| {
                let mut t = sample_track(&format!("q-{i}"));
                t.thumbnail_url = Some(format!("cover:c{:02}", (i % 20) + 1));
                DownloadRow {
                    song: t,
                    mark: if i < 2 { MarkState::Running } else { MarkState::Waiting },
                    percent: if i < 2 { Some(10) } else { None },
                    problem: None,
                }
            })
            .collect(),
        stopped: None,
    });

    let toolkit = Toolkit::new().expect("toolkit");
    let cx = BuildCx {
        window: Size { width: 1200.0, height: 900.0 },
        scale: 1.0,
        colors: Colors::DARK,
        right_to_left: false,
        software: true,
        animations: false,
    };
    let page_rect = crate::shell::rects(cx.window, false, false)[crate::shell::PAGE];
    let mut hosts: [Host<Act>; crate::shell::AREAS] = Default::default();
    let mut text = Measurer { toolkit: &toolkit, right_to_left: false };
    crate::shell::update(&mut hosts, &state, &cx, &mut text);
    let list_id =
        hosts[crate::shell::PAGE].find(crate::shell::list_key(&Page::Library)).expect("downloads list");

    let mut pictures = Pictures::new(|| {});
    let answer = |pictures: &mut Pictures| {
        for out in pictures.take_out() {
            if let Out::Ask { req, url, .. } = out {
                let path = url
                    .strip_prefix("cover:")
                    .map(|name| fixtures.join("covers").join(format!("{name}.png")));
                pictures.answered(req, path.as_deref().and_then(Path::to_str));
            }
        }
        pictures.wait(Duration::from_secs(5));
        pictures.collect();
    };

    let mut frame_ms = Vec::new();
    let _ = draw_picture(&toolkit, cx.window.width, cx.window.height, 1.0, true, |canvas| {
        for step in 0..30 {
            // Simulate live progress updates arriving while scrolling (R4.9 trap).
            if let Some(dl) = &mut state.downloads {
                for row in dl.rows.iter_mut().take(2) {
                    row.percent = Some(((step * 3) % 100) as u32);
                }
            }
            hosts[crate::shell::PAGE].invalidate();
            hosts[crate::shell::PAGE].scroll_to(list_id, step as f32 * 150.0);
            crate::shell::update(&mut hosts, &state, &cx, &mut text);
            let mut wants = Vec::new();
            if let (Some(tree), Some(placed)) =
                (hosts[crate::shell::PAGE].tree(), hosts[crate::shell::PAGE].placed())
            {
                covers_on_screen(tree, placed, page_rect, 1.0, &mut wants);
            }
            pictures.on_screen(&wants);
            answer(&mut pictures);
            let t0 = Instant::now();
            canvas.clear(cx.colors.surface);
            if let (Some(tree), Some(placed)) =
                (hosts[crate::shell::PAGE].tree(), hosts[crate::shell::PAGE].placed())
            {
                let mut live = Live { animations: false, pictures: Some(&mut pictures), ..Live::still() };
                paint_live(canvas, tree, placed, &mut live, &mut |_, _, _| {});
            }
            frame_ms.push(t0.elapsed().as_secs_f64() * 1000.0);
        }
    })
    .expect("draw downloads scroll");
    let over_17 = frame_ms.iter().filter(|&&ms| ms > 17.5).count();
    frame_ms.sort_by(|a, b| a.total_cmp(b));
    let median = frame_ms[frame_ms.len() / 2];
    let p95 = frame_ms[(frame_ms.len() * 95) / 100];
    let max = frame_ms[frame_ms.len() - 1];
    eprintln!(
        "downloads scroll while downloading (30 frames, 1000 tracks, software WARP, real covers): median={median:.2} ms, p95={p95:.2} ms, max={max:.2} ms, over_17.5ms={over_17}/30"
    );
}

#[test]
fn history_page_groups_days_deduplicates_play_queue_and_emits_remove_and_clear() {
    use crate::pages::history::{build_history, format_day_header};
    use crate::pages::menus::{ExtraMenuAction, MenuTarget, build_menu};
    use yd_bridge::library::{HistoryValue, PlayRow};

    let texts = Texts::of("en");
    assert_eq!(format_day_header("2026-12-27", "2026-12-27", "2026-12-26", "en-US", &texts), "Today");
    assert_eq!(format_day_header("2026-12-26", "2026-12-27", "2026-12-26", "en-US", &texts), "Yesterday");
    let older = format_day_header("2026-12-20", "2026-12-27", "2026-12-26", "en-US", &texts);
    assert!(older.contains("2026"), "{older}");

    let mut state = State::new(texts, Colors::DARK);
    state.page = Page::History;
    // Two plays of song `b` and one play of song `a` across two days.
    let ta = sample_track("a");
    let tb = sample_track("b");
    state.history = Some(HistoryValue {
        plays: vec![
            PlayRow { event: 30, day: "2026-12-27".into(), time: "14:30".into(), song: tb.clone() },
            PlayRow { event: 20, day: "2026-12-27".into(), time: "14:15".into(), song: ta.clone() },
            PlayRow { event: 10, day: "2026-12-20".into(), time: "09:05".into(), song: tb.clone() },
        ],
    });
    let tree = build_history(&state);
    assert!(find_action(&tree, &Act::ConfirmClearHistory));

    // Find the Kind::List child inside the column and verify 2 day headers + 3 play rows = 5 items.
    let list = tree.children.iter().find(|n| matches!(n.kind, yd_ui::node::Kind::List(_))).expect("list");
    let yd_ui::node::Kind::List(spec) = &list.kind else { unreachable!() };
    assert_eq!(spec.count, 5);
    // Play row 1 (event 30, song b) queues deduplicated [b, a] starting at index 0 and shows its time of day.
    let first_play = (spec.row)(1);
    assert!(find_action(
        &first_play,
        &Act::PlayTracks { tracks: vec![tb.clone(), ta.clone()].into(), index: 0 }
    ));
    fn has_text<A>(node: &yd_ui::node::Node<A>, wanted: &str) -> bool {
        if let yd_ui::node::Kind::Text(spec) = &node.kind
            && spec.text.as_ref() == wanted
        {
            return true;
        }
        node.children.iter().any(|c| has_text(c, wanted))
    }
    assert!(has_text(&first_play, "14:30"), "HistoryRow should render localized time of day");
    // Play row 2 (event 20, song a) queues [b, a] starting at index 1.
    let second_play = (spec.row)(2);
    assert!(find_action(&second_play, &Act::PlayTracks { tracks: vec![tb.clone(), ta].into(), index: 1 }));
    // Song menu with RemoveFromHistory emits Act::HistoryRemove(30).
    let menu = build_menu(
        &MenuTarget::Song {
            track: Box::new(tb),
            extra: vec![ExtraMenuAction::RemoveFromHistory { event: 30 }],
        },
        &state,
    );
    assert!(
        menu.iter()
            .any(|e| matches!(e, yd_ui::popup::MenuEntry::Item { action: Some(Act::HistoryRemove(30)), .. }))
    );
}

#[test]
fn stats_and_year_in_music_emit_expected_actions_and_format_helpers() {
    use crate::pages::stats::{
        StatOption, StatsListKind, build_stats, build_year_in_music, hour_name, parse_listened_seconds,
        span_name,
    };
    use std::path::Path;
    use yd_bridge::library::StatsValue;

    let texts = Texts::of("en");
    assert_eq!(hour_name(0, false), "12 AM");
    assert_eq!(hour_name(5, false), "5 AM");
    assert_eq!(hour_name(12, false), "12 PM");
    assert_eq!(hour_name(18, false), "6 PM");
    assert_eq!(hour_name(5, true), "05:00");
    assert_eq!(parse_listened_seconds("9:00"), 540);
    assert_eq!(parse_listened_seconds("1h 2m 3s"), 3_723);
    assert_eq!(parse_listened_seconds("2d 0h 0m 5s"), 172_805);
    assert_eq!(span_name(StatOption::Continuous, 0, (2026, 12, 27), &texts), "1 week");
    assert_eq!(span_name(StatOption::Continuous, 5, (2026, 12, 27), &texts), "All");
    assert_eq!(span_name(StatOption::Years, 1, (2026, 12, 27), &texts), "2025");
    assert_eq!(span_name(StatOption::Months, 0, (2026, 12, 27), &texts), "Dec");
    assert_eq!(span_name(StatOption::Months, 12, (2026, 12, 27), &texts), "Dec 2025");

    let fixtures = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures");
    let mut stats: StatsValue =
        serde_json::from_slice(&std::fs::read(fixtures.join("stats.json")).unwrap()).unwrap();
    // Add 6 songs so "Show all" appears.
    while stats.songs.len() < 6 {
        let mut s = stats.songs[0].clone();
        s.song.id = format!("extra-{}", stats.songs.len());
        stats.songs.push(s);
    }

    let mut state = State::new(texts, Colors::DARK);
    state.page = Page::Stats;
    state.stats = Some(stats.clone());
    let tree = build_stats(&state, 960.0);
    assert!(find_action(&tree, &Act::StatsOption(StatOption::Weeks)));
    assert!(find_action(&tree, &Act::StatsIndex(1)));
    assert!(find_action(&tree, &Act::Go(Page::YearInMusic)));
    assert!(find_action(&tree, &Act::StatsToggleAll(StatsListKind::Songs)));
    assert!(find_action(
        &tree,
        &Act::Go(Page::LibraryArtist { id: "UCseed1".into(), title: "Paper Lantern".into() })
    ));
    assert!(find_action(
        &tree,
        &Act::Go(Page::LibraryAlbum { id: "MPREseed1".into(), title: "Quiet Harbour".into() })
    ));

    // Year in Music
    state.page = Page::YearInMusic;
    state.stats_ui.selected_year = 2026;
    let ytree = build_year_in_music(&state, 960.0);
    assert!(find_action(&ytree, &Act::YearSelect(2025)));
    let top5: Vec<Track> = stats.songs.iter().take(5).map(|s| s.song.clone()).collect();
    assert!(find_action(&ytree, &Act::PlayTracks { tracks: top5.into(), index: 0 }));
}

#[test]
fn news_markdown_parser_links_search_and_pages_behave_safely() {
    use crate::pages::news::{
        InlineSpan, MarkdownBlock, build_news, build_news_article, format_news_date, inline_spans,
        markdown_blocks, search_news,
    };
    use yd_bridge::messages::{ArticleValue, NewsItemValue, NewsValue, PageValue};

    // Block parsing: headings, bullets, numbered lists, fenced code, rule, pictures, paragraphs.
    let md = "# Welcome\n\nIntro paragraph.\n\n- First bullet\n* Second bullet\n1. Step one\n\n---\n\n```rust\nlet x = 1;\n```\n\n![Banner](https://example.com/banner.png)\n![Local](file:///C:/secret.png)\n";
    let blocks = markdown_blocks(md);
    assert!(blocks.contains(&MarkdownBlock::Heading { level: 1, text: "Welcome".into() }));
    assert!(blocks.contains(&MarkdownBlock::Paragraph("Intro paragraph.".into())));
    assert!(
        blocks.contains(&MarkdownBlock::ListItem { mark: "\u{2022}".into(), text: "First bullet".into() })
    );
    assert!(
        blocks.contains(&MarkdownBlock::ListItem { mark: "\u{2022}".into(), text: "Second bullet".into() })
    );
    assert!(blocks.contains(&MarkdownBlock::ListItem { mark: "1.".into(), text: "Step one".into() }));
    assert!(blocks.contains(&MarkdownBlock::Rule));
    assert!(blocks.contains(&MarkdownBlock::Code("let x = 1;".into())));
    assert!(blocks.contains(&MarkdownBlock::Picture {
        url: "https://example.com/banner.png".into(),
        description: "Banner".into(),
    }));
    // Non-https picture URL is not emitted as a Picture.
    assert!(
        !blocks.iter().any(|b| matches!(b, MarkdownBlock::Picture { url, .. } if url.starts_with("file:")))
    );

    // Inline parsing: https links allowed; http, file, javascript rejected; HTML stays literal text.
    let spans = inline_spans(
        "Read [safe](https://example.com/ok), [http](http://example.com), [js](javascript:alert(1)), [file](file:///C:/a), and **bold** *italic* `code` <script>alert(1)</script>.",
    );
    assert!(spans.contains(&InlineSpan::Link { label: "safe".into(), url: "https://example.com/ok".into() }));
    assert!(!spans.iter().any(|s| matches!(s, InlineSpan::Link { url, .. } if !url.starts_with("https://"))));
    assert!(spans.contains(&InlineSpan::Bold("bold".into())));
    assert!(spans.contains(&InlineSpan::Italic("italic".into())));
    assert!(spans.contains(&InlineSpan::Code("code".into())));
    assert!(
        spans.iter().any(|s| matches!(s, InlineSpan::Plain(t) if t.contains("<script>alert(1)</script>")))
    );

    // Date formatting & client-side search (title + author).
    let date = format_news_date(1_760_000_000, &Texts::of("en"));
    assert!(!date.is_empty());

    let items = vec![
        NewsItemValue {
            id: "a1".into(),
            title: "Rust Rebuild Release".into(),
            author: "Yuma Team".into(),
            timestamp: 1_760_000_000,
            description: "Fast and light.".into(),
            important: true,
            pictures: vec!["https://example.com/cover.png".into()],
        },
        NewsItemValue {
            id: "a2".into(),
            title: "Summer Mixes".into(),
            author: "Rie".into(),
            timestamp: 1_759_000_000,
            description: "Fresh playlists.".into(),
            important: false,
            pictures: vec![],
        },
    ];
    assert_eq!(search_news(&items, "").len(), 2);
    assert_eq!(search_news(&items, "rust").len(), 1);
    assert_eq!(search_news(&items, "rie").len(), 1);
    assert_eq!(search_news(&items, "missing").len(), 0);

    // News list & article views emit expected navigation, retry, and safe OpenLink actions.
    let mut state = State::new(Texts::of("en"), Colors::DARK);
    state.page = Page::News;
    state.news = Some(PageValue { loading: false, loading_more: false, failed: true, value: None });
    let failed_tree = build_news(&state, 960.0);
    assert!(find_action(&failed_tree, &Act::PageRetry("news".into())));

    state.news = Some(PageValue {
        loading: false,
        loading_more: false,
        failed: false,
        value: Some(NewsValue { items: items.clone(), unread: true }),
    });
    let list_tree = build_news(&state, 960.0);
    assert!(find_action(
        &list_tree,
        &Act::Go(Page::NewsArticle { id: "a1".into(), title: "Rust Rebuild Release".into() })
    ));

    state.page = Page::NewsArticle { id: "a1".into(), title: "Rust Rebuild Release".into() };
    state.news_article = Some(PageValue {
        loading: false,
        loading_more: false,
        failed: false,
        value: Some(ArticleValue {
            text: "# Notes\n\nSee [docs](https://example.com/docs) and [bad](javascript:alert(1)).".into(),
        }),
    });
    let article_tree = build_news_article("a1", &state, 960.0);
    assert!(find_action(&article_tree, &Act::OpenLink("https://example.com/docs".into())));
    assert!(!find_action(&article_tree, &Act::OpenLink("javascript:alert(1)".into())));
}

#[test]
fn synced_editable_youtube_playlist_belongs_to_youtube_and_shows_source_label() {
    use crate::pages::library::{LibraryTab, PlaylistSource, build_library};
    use yd_bridge::library::PlaylistCard;
    use yd_bridge::messages::{Card, CardKind, CardPage, Click, LinePart};

    let make_card = |id: &str, title: &str| Card {
        id: id.into(),
        kind: CardKind::Playlist,
        title: title.into(),
        line: vec![LinePart::Word { key: "desktop_song_count".into(), args: vec!["5".into()] }],
        picture: None,
        explicit: false,
        liked: false,
        saved: false,
        downloaded: false,
        click: Click::Open { page: CardPage::Playlist, id: id.into() },
        artists: Vec::new(),
        editable: false,
        link: None,
    };

    let device_card = make_card("LPdev", "On PC Mix");
    let synced_yt_card = make_card("LPyt", "Synced YT Mix");

    let mut state = State::new(Texts::of("en"), Colors::DARK);
    state.page = Page::Library;
    state.library_prefs.tab = LibraryTab::Playlists;
    // Both playlists are editable, but LPyt has a YouTube browseId.
    state.editable_playlists = vec![device_card.clone(), synced_yt_card.clone()];
    state.library_playlists = Some(vec![
        PlaylistCard { card: device_card, pictures: vec![], browse_id: None },
        PlaylistCard { card: synced_yt_card, pictures: vec![], browse_id: Some("VLPLyt1".into()) },
    ]);

    fn collect_texts<A>(node: &yd_ui::node::Node<A>, out: &mut Vec<String>) {
        if let yd_ui::node::Kind::Text(spec) = &node.kind {
            out.push(spec.text.to_string());
        }
        if let yd_ui::node::Kind::List(spec) = &node.kind {
            for i in 0..spec.count {
                collect_texts(&(spec.row)(i), out);
            }
        }
        for c in &node.children {
            collect_texts(c, out);
        }
    }

    // 1. "On this PC" must show ONLY LPdev (browse_id == None), NOT the synced editable YT playlist.
    state.library_prefs.playlist_source = PlaylistSource::Device;
    let mut texts = Vec::new();
    collect_texts(&build_library(&state), &mut texts);
    assert!(texts.iter().any(|t| t == "On PC Mix"), "{texts:?}");
    assert!(!texts.iter().any(|t| t == "Synced YT Mix"), "synced YT playlist leaked into Device: {texts:?}");

    // 2. "YouTube Music" must show LPyt with "YouTube Music" in its detail line.
    state.library_prefs.playlist_source = PlaylistSource::YouTube;
    texts.clear();
    collect_texts(&build_library(&state), &mut texts);
    assert!(texts.iter().any(|t| t == "Synced YT Mix"), "synced YT playlist missing from YouTube: {texts:?}");
    assert!(!texts.iter().any(|t| t == "On PC Mix"), "{texts:?}");
    assert!(
        texts.iter().any(|t| t.contains("YouTube Music") && t.contains("Songs: 5")),
        "expected 'Songs: 5 • YouTube Music' detail: {texts:?}"
    );
}

#[test]
fn saved_album_and_artist_menus_show_remove_and_unsubscribe() {
    let state = State::new(Texts::of("en"), Colors::DARK);
    let labels = |target: MenuTarget| -> Vec<String> {
        build_menu(&target, &state)
            .into_iter()
            .filter_map(|e| match e {
                MenuEntry::Item { label, .. } => Some(label.to_string()),
                _ => None,
            })
            .collect()
    };

    let unsaved_album = labels(MenuTarget::Card(CardTarget {
        page: CardPage::LibraryAlbum,
        id: "MPRE1".into(),
        title: "A".into(),
        picture: None,
        saved: false,
        artists: Vec::new(),
        editable: false,
        link: None,
    }));
    assert!(unsaved_album.contains(&"Add to library".to_owned()), "{unsaved_album:?}");
    assert!(!unsaved_album.contains(&"Remove from library".to_owned()));

    let saved_album = labels(MenuTarget::Card(CardTarget {
        page: CardPage::LibraryAlbum,
        id: "MPRE1".into(),
        title: "A".into(),
        picture: None,
        saved: true,
        artists: Vec::new(),
        editable: false,
        link: None,
    }));
    assert!(saved_album.contains(&"Remove from library".to_owned()), "{saved_album:?}");
    assert!(!saved_album.contains(&"Add to library".to_owned()));

    let unsaved_artist = labels(MenuTarget::Card(CardTarget {
        page: CardPage::LibraryArtist,
        id: "UC1".into(),
        title: "B".into(),
        picture: None,
        saved: false,
        artists: Vec::new(),
        editable: false,
        link: None,
    }));
    assert!(unsaved_artist.contains(&"Subscribe".to_owned()), "{unsaved_artist:?}");
    assert!(!unsaved_artist.contains(&"Unsubscribe".to_owned()));

    let saved_artist = labels(MenuTarget::Card(CardTarget {
        page: CardPage::LibraryArtist,
        id: "UC1".into(),
        title: "B".into(),
        picture: None,
        saved: true,
        artists: Vec::new(),
        editable: false,
        link: None,
    }));
    assert!(saved_artist.contains(&"Unsubscribe".to_owned()), "{saved_artist:?}");
    assert!(!saved_artist.contains(&"Subscribe".to_owned()));
}

#[test]
fn stats_span_names_localize_months_for_all_30_languages() {
    use crate::pages::stats::{StatOption, span_name};
    use crate::texts::CHOICES;

    assert_eq!(CHOICES.len(), 30);
    for (code, _) in CHOICES {
        let win_month = yd_win::locale::short_month(12, code);
        assert!(win_month.is_some(), "Windows rejected locale {code}");
        let texts = Texts::of(code);
        let month = span_name(StatOption::Months, 0, (2026, 12, 27), &texts);
        let week = span_name(StatOption::Weeks, 0, (2026, 12, 27), &texts);
        assert!(!month.is_empty(), "empty month for {code}");
        assert!(week.contains("21") && week.contains("27"), "bad week for {code}: {week}");
    }
    // Non-English locales must not fall back to English "Dec".
    for code in [
        "de", "fr", "ja", "zh-CN", "zh-TW", "ko", "ru", "uk", "ar", "arz", "he", "th", "hi", "pl", "es", "tr",
    ] {
        let texts = Texts::of(code);
        let month = span_name(StatOption::Months, 0, (2026, 12, 27), &texts);
        let week = span_name(StatOption::Weeks, 0, (2026, 12, 27), &texts);
        assert_ne!(month, "Dec", "month stayed English for {code}: {month}");
        assert!(!week.contains("Dec"), "week stayed English for {code}: {week}");
    }
}

#[test]
fn news_dates_use_local_timezone_and_app_language() {
    use crate::pages::news::build_news;
    use yd_bridge::messages::{NewsItemValue, NewsValue, PageValue};

    fn collect_texts<A>(node: &yd_ui::node::Node<A>, out: &mut Vec<String>) {
        if let yd_ui::node::Kind::Text(spec) = &node.kind {
            out.push(spec.text.to_string());
        }
        for c in &node.children {
            collect_texts(c, out);
        }
    }

    // 1_798_372_800 = 2026-12-27T12:00:00Z (December 27 in every timezone).
    // 1_700_000_000 = 2023-11-14T22:13:20Z (Nov 15 in UTC+2..+14, Nov 14 in UTC-12..+1).
    let items = vec![
        NewsItemValue {
            id: "d1".into(),
            title: "Dec Note".into(),
            author: "Maker".into(),
            timestamp: 1_798_372_800,
            description: String::new(),
            important: false,
            pictures: vec![],
        },
        NewsItemValue {
            id: "d2".into(),
            title: "Older Note".into(),
            author: "Someone".into(),
            timestamp: 1_700_000_000,
            description: String::new(),
            important: false,
            pictures: vec![],
        },
    ];

    // German UI must localize December (not English "Dec").
    let mut state = State::new(Texts::of("de"), Colors::DARK);
    state.page = Page::News;
    state.news = Some(PageValue {
        loading: false,
        loading_more: false,
        failed: false,
        value: Some(NewsValue { items: items.clone(), unread: false }),
    });
    let mut de_texts = Vec::new();
    collect_texts(&build_news(&state, 960.0), &mut de_texts);
    let de_byline = de_texts.iter().find(|t| t.contains("Maker")).expect("Maker byline");
    assert!(!de_byline.contains("Dec"), "German news date stayed English: {de_byline}");

    // Local timezone day for 1_700_000_000 matches Windows local timezone (15 Nov 2023 on UTC+8).
    let (ly, _, ld) = yd_win::locale::unix_to_local_ymd(1_700_000_000);
    let mut en_state = State::new(Texts::of("en"), Colors::DARK);
    en_state.page = Page::News;
    en_state.news = state.news.clone();
    let mut en_texts = Vec::new();
    collect_texts(&build_news(&en_state, 960.0), &mut en_texts);
    let older_byline = en_texts.iter().find(|t| t.contains("Someone")).expect("Someone byline");
    assert!(
        older_byline.contains(&ld.to_string()) && older_byline.contains(&ly.to_string()),
        "expected local date day={ld} year={ly} in {older_byline}"
    );
    // All 30 app languages format cleanly without falling back.
    for (code, _) in crate::texts::CHOICES {
        assert!(
            yd_win::locale::format_medium_date(2026, 12, 27, code).is_some(),
            "medium date failed for {code}"
        );
    }
}

#[test]
fn edit_online_playlist_button_emits_edit_action_not_plain_save() {
    use crate::pages::playlists::build_online_playlist;
    use yd_bridge::messages::{PageValue, PlaylistValue as OnlinePlaylistValue};

    let mut state = State::new(Texts::of("en"), Colors::DARK);
    state.page = Page::OnlinePlaylist { id: "PL1".into(), title: "My YT List".into() };
    state.online_playlist = Some(PageValue {
        loading: false,
        failed: false,
        loading_more: false,
        value: Some(OnlinePlaylistValue {
            title: "My YT List".into(),
            picture: None,
            about: vec![],
            description: None,
            songs: vec![sample_song_card("s1")],
            has_more: false,
            editable: true,
            saved: false,
            has_radio: false,
            busy: false,
            link: String::new(),
        }),
    });

    let editable_tree = build_online_playlist("PL1", &state);
    assert!(
        find_action(&editable_tree, &Act::EditOnlinePlaylist("PL1".into())),
        "Edit playlist button should emit Act::EditOnlinePlaylist"
    );
    assert!(
        !find_action(&editable_tree, &Act::PageSave("playlist:PL1".into())),
        "Edit playlist button should not emit plain Act::PageSave"
    );

    // Non-editable playlist keeps Save to library -> Act::PageSave.
    state.online_playlist.as_mut().unwrap().value.as_mut().unwrap().editable = false;
    let readonly_tree = build_online_playlist("PL1", &state);
    assert!(find_action(&readonly_tree, &Act::PageSave("playlist:PL1".into())));
}

#[test]
fn shelf_left_arrow_is_disabled_at_start_and_enables_after_scroll() {
    use crate::pages::items::{ShelfHeader, item_card, shelf, sync_shelf_scroll};
    use yd_ui::area::{Area, BuildCx, Host};
    use yd_ui::geometry::{Rect, Size};
    use yd_ui::text::Measurer;
    use yd_ui::toolkit::Toolkit;

    let mut state = State::new(Texts::of("en"), Colors::DARK);
    let cards: Vec<Card> = (0..8).map(|i| sample_song_card(&format!("s{i}"))).collect();

    struct ShelfArea<'a> {
        cards: &'a [Card],
        state: &'a State,
    }
    impl Area for ShelfArea<'_> {
        type Action = Act;
        fn build(&self, _cx: &BuildCx) -> yd_ui::node::Node<Act> {
            let nodes: Vec<_> =
                self.cards.iter().map(|c| item_card(c, self.cards, 160.0, self.state)).collect();
            shelf("demo", ShelfHeader::new("Quick picks"), nodes, self.state)
        }
    }

    fn find_named<'a, A>(node: &'a yd_ui::node::Node<A>, name: &str) -> Option<&'a yd_ui::node::Node<A>> {
        if node.access.name.as_deref() == Some(name) {
            return Some(node);
        }
        node.children.iter().find_map(|c| find_named(c, name))
    }

    let toolkit = Toolkit::new().expect("toolkit");
    let cx = BuildCx {
        window: Size { width: 600.0, height: 400.0 },
        scale: 1.0,
        colors: Colors::DARK,
        right_to_left: false,
        software: true,
        animations: false,
    };
    let mut host = Host::new();
    let mut meas = Measurer { toolkit: &toolkit, right_to_left: false };
    host.update(
        &ShelfArea { cards: &cards, state: &state },
        &cx,
        Rect::new(0.0, 0.0, 600.0, 400.0),
        &mut meas,
    );
    let _ = sync_shelf_scroll(&host, &mut state);
    assert_eq!(state.shelf_scroll.get("shelf:demo"), Some(&(false, true)));

    // 1. At offset 0: left arrow is disabled, right arrow is enabled.
    let tree = host.tree().unwrap();
    let left = find_named(tree, "Scroll left").expect("Scroll left button");
    let right = find_named(tree, "Scroll right").expect("Scroll right button");
    assert!(left.on.click.is_none(), "left arrow should be disabled at start");
    assert!(right.on.click.is_some(), "right arrow should be enabled at start");

    // 2. After scrolling right past start: both arrows are enabled.
    let mut ui = yd_ui::interact::Interaction::new();
    ui.set_animations(false);
    assert!(ui.scroll_by(
        &mut [&mut host],
        yd_ui::node::Key::from("shelf:demo".to_owned()),
        0.5,
        Instant::now()
    ));
    host.update(
        &ShelfArea { cards: &cards, state: &state },
        &cx,
        Rect::new(0.0, 0.0, 600.0, 400.0),
        &mut meas,
    );
    assert!(sync_shelf_scroll(&host, &mut state));
    assert_eq!(state.shelf_scroll.get("shelf:demo"), Some(&(true, true)));
    host.invalidate();
    host.update(
        &ShelfArea { cards: &cards, state: &state },
        &cx,
        Rect::new(0.0, 0.0, 600.0, 400.0),
        &mut meas,
    );
    let tree = host.tree().unwrap();
    assert!(find_named(tree, "Scroll left").unwrap().on.click.is_some());
    assert!(find_named(tree, "Scroll right").unwrap().on.click.is_some());

    // 3. After scrolling to the far end: left is enabled, right is disabled.
    assert!(ui.scroll_by(
        &mut [&mut host],
        yd_ui::node::Key::from("shelf:demo".to_owned()),
        20.0,
        Instant::now()
    ));
    host.update(
        &ShelfArea { cards: &cards, state: &state },
        &cx,
        Rect::new(0.0, 0.0, 600.0, 400.0),
        &mut meas,
    );
    assert!(sync_shelf_scroll(&host, &mut state));
    assert_eq!(state.shelf_scroll.get("shelf:demo"), Some(&(true, false)));
    host.invalidate();
    host.update(
        &ShelfArea { cards: &cards, state: &state },
        &cx,
        Rect::new(0.0, 0.0, 600.0, 400.0),
        &mut meas,
    );
    let tree = host.tree().unwrap();
    assert!(find_named(tree, "Scroll left").unwrap().on.click.is_some());
    assert!(find_named(tree, "Scroll right").unwrap().on.click.is_none());
}

#[test]
fn library_chips_spacing_borders_and_collection_covers_match_150() {
    use crate::pages::library::{LibraryEntry, LibraryTab, build_library, collection_row, tag_chip};
    use yd_bridge::library::TagValue;
    use yd_ui::controls::filter_chip;
    use yd_ui::icons::IconId;
    use yd_ui::node::{Border, Fill, Kind, Length};

    let colors = Colors::DARK;

    // 1. Outlined FilterChip and TagChip use dim `outline_variant`, not bright `outline`.
    let chip = filter_chip::<Act>("Songs", false, None, false, true, None, &colors);
    assert_eq!(chip.paint.border, Some(Border { width: 1.0, fill: Fill::Solid(colors.outline_variant) }));
    let tag = TagValue { id: "t1".into(), name: "Chill".into(), color: "#FF6B6B".into() };
    let tchip = tag_chip(&tag, false, Act::ToggleTagFilter("t1".into()), &colors);
    assert_eq!(tchip.paint.border, Some(Border { width: 1.0, fill: Fill::Solid(colors.outline_variant) }));

    // 2. Library tab row and Playlists source chip row use 48 dp height (Material3 FilterChip target).
    let mut state = State::new(Texts::of("en"), colors);
    state.page = Page::Library;
    state.library_prefs.tab = LibraryTab::Playlists;
    let lib = build_library(&state);
    assert_eq!(lib.children[0].style.height, Length::Fixed(48.0), "Library tab row should be 48 dp");
    let playlists_col = &lib.children[2];
    assert_eq!(
        playlists_col.children[0].style.height,
        Length::Fixed(48.0),
        "Playlists source chip row should be 48 dp"
    );

    // 3. CollectionRow small cover has no cover border edge (matches CollectionRow.kt).
    let row = collection_row(
        &LibraryEntry {
            key: "k1".into(),
            title: "Liked songs".into(),
            detail: "Songs: 1".into(),
            picture: None,
            icon: IconId::Favorite,
            round: false,
            on_click: None,
            on_menu: None,
        },
        None,
        &colors,
    );
    let cover =
        row.children.iter().find(|n| matches!(n.kind, Kind::Cover(_))).expect("cover in CollectionRow");
    assert!(!cover.paint.cover_border, "CollectionRow 48dp cover should not draw an edge");
}

/// `ui/items/Menus.kt::CollectionMenu`: the same choices in the same order, for every kind of card.
#[test]
fn the_menus_of_cards_have_every_choice_of_1_5_0() {
    let state = State::new(Texts::of("en"), Colors::DARK);
    let labels = |page: CardPage, id: &str, editable: bool, link: Option<&str>| -> Vec<String> {
        let card = CardTarget {
            page,
            id: id.into(),
            title: "Linden".into(),
            picture: None,
            saved: false,
            artists: vec![yd_bridge::messages::TrackArtist { id: Some("UC9".into()), name: "Linden".into() }],
            editable,
            link: link.map(Into::into),
        };
        build_menu(&MenuTarget::Card(card), &state)
            .into_iter()
            .filter_map(|e| match e {
                MenuEntry::Item { label, .. } => Some(label.to_string()),
                _ => None,
            })
            .collect()
    };
    let start = ["Play next", "Add to queue", "Add to playlist"];
    let is = |got: Vec<String>, rest: &[&str]| assert_eq!(got, [&start[..], rest].concat());
    is(
        labels(CardPage::Album, "MPRE1", false, None),
        &["Add to library", "Download all", "View artist", "Copy link", "Block Linden"],
    );
    is(
        labels(CardPage::Artist, "UC9", false, None),
        &["Subscribe", "View artist", "Copy link", "Block Linden"],
    );
    is(
        labels(CardPage::OnlinePlaylist, "PL1", false, None),
        &["Add to library", "Download all", "View artist", "Copy link", "Block Linden"],
    );
    let own = labels(CardPage::OnlinePlaylist, "PL1", true, None);
    assert!(!own.contains(&"Add to library".to_owned()), "{own:?}");
    is(
        labels(CardPage::LibraryArtist, "LA1", false, None),
        &["Subscribe", "View artist", "Pin to speed dial", "Block Linden"],
    );
    let copy = labels(CardPage::Playlist, "LP1", false, Some("https://music.youtube.com/playlist?list=PL1"));
    for label in ["Download all", "Remove downloads", "Copy link", "Pin to speed dial"] {
        assert!(copy.contains(&label.to_owned()), "{label} in {copy:?}");
    }
    assert!(!labels(CardPage::Playlist, "LP1", false, None).contains(&"Copy link".to_owned()));
}

/// Every row of a list can play the whole list: they share it, or a playlist of a thousand songs
/// would be copied for every row that scrolls by.
#[test]
fn rows_share_the_songs_they_play() {
    let mut state = State::new(Texts::of("en"), Colors::DARK);
    let fixtures = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures");
    let mut playlist: yd_bridge::library::PlaylistValue =
        serde_json::from_slice(&std::fs::read(fixtures.join("playlist.json")).unwrap()).unwrap();
    let again = playlist.entries[0].clone();
    playlist.entries.push(again);
    state.local_playlist = Some(playlist);
    let tree = crate::pages::playlists::build_local_playlist("LPseed1", &state);
    let Some(yd_ui::node::Kind::List(list)) = tree.children.iter().map(|c| &c.kind).nth(1) else {
        panic!("a list under the header")
    };
    let songs = |at: usize| match (list.row)(at).on.click {
        Some(Act::PlayTracks { tracks, .. }) => tracks.0,
        other => panic!("{other:?}"),
    };
    assert!(std::rc::Rc::ptr_eq(&songs(0), &songs(1)));
}
