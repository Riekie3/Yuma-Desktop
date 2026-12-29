// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Tests for Phase 5 player bar, menus, shortcuts and queue panel.

use std::rc::Rc;
use std::time::{Duration, Instant};

use yd_bridge::messages::{
    PlayerValue, PositionValue, QueueEntry, QueueValue, RepeatMode, SleepValue, Track,
};
use yd_ui::area::{BuildCx, Host};
use yd_ui::geometry::{Rect, Size};
use yd_ui::node::{Kind, Node};
use yd_ui::text::Measurer;
use yd_ui::theme::Colors;
use yd_ui::toolkit::Toolkit;

use crate::player::bar::{SeekGuard, build_player_bar, speed_label};
use crate::shell::{Act, PlayerBar, State};
use crate::texts::Texts;

fn sample_track(id: &str, title: &str, artist: &str) -> Track {
    Track {
        id: id.into(),
        title: title.into(),
        artists: artist.into(),
        thumbnail_url: None,
        duration_seconds: Some(200),
        explicit: false,
        artist_list: Vec::new(),
        album_id: None,
        album_name: None,
        is_video: false,
    }
}

fn find_named<'a>(node: &'a Node<Act>, name: &str) -> Option<&'a Node<Act>> {
    if node.access.name.as_deref() == Some(name) {
        return Some(node);
    }
    node.children.iter().find_map(|c| find_named(c, name))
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
fn now_playing_bar_disabled_states_loading_ring_marks_and_900px_layout() {
    let colors = Colors::DARK;
    let mut state = State::new(Texts::of("en"), colors);

    // 1. Nothing playing: Previous, Play, Next and Seek are disabled; shows "Nothing playing".
    let empty_bar = build_player_bar(&state, 900.0);
    let mut texts = Vec::new();
    collect_texts(&empty_bar, &mut texts);
    assert!(texts.contains(&"Nothing playing"));
    for label in ["Previous", "Play", "Next"] {
        let btn = find_named(&empty_bar, label).unwrap_or_else(|| panic!("missing {label}"));
        assert!(btn.access.disabled, "{label} must be disabled when nothing is playing");
        assert!(btn.on.click.is_none(), "{label} must not emit click when disabled");
    }
    assert!(find_named(&empty_bar, "Seek").unwrap().access.disabled);

    // 2. Playing with speed 1.5x, active sleep timer, shuffled, and download states.
    let a = sample_track("a", "Paper Boats", "Linden");
    let b = sample_track("b", "Slow River", "Maren");
    state.queue = Some(Rc::new(QueueValue {
        entries: vec![QueueEntry { key: 1, track: a.clone() }, QueueEntry { key: 2, track: b }],
        current_index: 0,
        shuffled: true,
        repeat: RepeatMode::One,
        has_next: true,
        has_previous: false,
    }));
    state.player = Some(PlayerValue {
        status: "playing".into(),
        shows_pause: true,
        track: Some(a.clone()),
        problem: None,
        volume: 0.0,
        speed: 1.5,
        liked: true,
        disliked: false,
        downloaded: false,
        sleep: SleepValue { mode: "song_end".into(), remaining_ms: None },
    });
    state.duration_ms = 200_000;

    let bar = build_player_bar(&state, 900.0);
    assert_eq!(speed_label(1.0), "1×");
    assert_eq!(speed_label(1.5), "1.5×");
    assert_eq!(speed_label(0.75), "0.75×");

    let mut bar_texts = Vec::new();
    collect_texts(&bar, &mut bar_texts);
    assert!(bar_texts.contains(&"1.5×"), "non-1x speed must render label, saw {bar_texts:?}");
    assert!(find_named(&bar, "Shuffle is on").is_some(), "active shuffle label matches 1.5.0");
    assert!(find_named(&bar, "Repeat current song").is_some());
    assert!(find_named(&bar, "Unmute").is_some(), "muted volume shows Unmute");
    assert_eq!(find_named(&bar, "Playback Speed").unwrap().on.click, Some(Act::OpenSpeedMenu));
    assert_eq!(find_named(&bar, "Sleep timer").unwrap().on.click, Some(Act::OpenSleepMenu));
    assert_eq!(find_named(&bar, "Now Playing").unwrap().on.click, Some(Act::OpenFullPlayer));
    assert_eq!(find_named(&bar, "Download").unwrap().on.click, Some(Act::DownloadTracks(vec![a.clone()])));

    // Failed download button retries; done download button removes.
    std::rc::Rc::make_mut(&mut state.marks)
        .waiting
        .insert("a".into(), (yd_bridge::library::MarkState::Failed, None));
    let failed_bar = build_player_bar(&state, 1200.0);
    assert_eq!(
        find_named(&failed_bar, "Download failed").unwrap().on.click,
        Some(Act::DownloadResume(vec!["a".into()]))
    );
    std::rc::Rc::make_mut(&mut state.marks).waiting.clear();
    std::rc::Rc::make_mut(&mut state.marks).downloaded.insert("a".into());
    let done_bar = build_player_bar(&state, 1200.0);
    assert_eq!(
        find_named(&done_bar, "Downloaded").unwrap().on.click,
        Some(Act::DownloadRemove(vec!["a".into()]))
    );

    // 3. Loading state: shows loading indicator and disables seek slider.
    state.player.as_mut().unwrap().status = "loading".into();
    let loading_bar = build_player_bar(&state, 1200.0);
    assert!(find_named(&loading_bar, "Loading the song").is_some());
    assert!(find_named(&loading_bar, "Seek").unwrap().access.disabled);

    // 4. Layout at 900x600: volume slider stays >= 60 dp wide and inside the 900 dp window.
    state.player.as_mut().unwrap().status = "playing".into();
    let toolkit = Toolkit::new().expect("toolkit");
    let cx = BuildCx {
        window: Size { width: 900.0, height: 600.0 },
        scale: 1.0,
        colors,
        right_to_left: false,
        software: true,
        animations: false,
    };
    let mut host = Host::new();
    let mut meas = Measurer { toolkit: &toolkit, right_to_left: false };
    let rect = Rect::new(8.0, 508.0, 884.0, 84.0);
    host.update(&PlayerBar(&state), &cx, rect, &mut meas);
    let vol_id = host.find("volume").expect("volume slider");
    let vol_rect = host.placed().unwrap().find(vol_id).unwrap().rect;
    assert!(vol_rect.width >= 60.0, "volume slider too narrow at 900px: {vol_rect:?}");
    assert!(vol_rect.right() <= 900.0, "volume slider overflowed 900px: {vol_rect:?}");
}

#[test]
fn seek_guard_prevents_flick_back_until_brain_confirms_seek() {
    let mut guard = SeekGuard::default();
    let t0 = Instant::now();
    let mut pos = Some(PositionValue {
        position_ms: 10_000,
        duration_ms: Some(200_000),
        at_ms: 1_000_000,
        speed: 1.0,
        playing: true,
    });
    let mut elapsed = 10_000;

    // User clicks at 100s -> optimistic update immediately moves position to 100s.
    guard.on_seek(100_000, &mut pos, &mut elapsed, 1_000_500, t0);
    assert_eq!(elapsed, 100_000);
    assert_eq!(pos.unwrap().position_ms, 100_000);

    // Stale pre-seek report from brain (10.2s) 100ms later is rejected.
    let stale = PositionValue {
        position_ms: 10_200,
        duration_ms: Some(200_000),
        at_ms: 1_000_600,
        speed: 1.0,
        playing: true,
    };
    assert!(!guard.accept(&stale, t0 + Duration::from_millis(100)));

    // Confirmation near target (100.3s) is accepted and disarms the guard.
    let landed = PositionValue {
        position_ms: 100_300,
        duration_ms: Some(200_000),
        at_ms: 1_000_700,
        speed: 1.0,
        playing: true,
    };
    assert!(guard.accept(&landed, t0 + Duration::from_millis(200)));
}

#[test]
fn speed_and_sleep_menus_match_player_menus_kt() {
    use crate::player::menus::{sleep_menu_entries, sleep_menu_title, speed_menu_entries};
    use yd_ui::popup::{MenuEntry, Overlays, Side};

    let texts = Texts::of("en");

    // Speed menu: title + 7 presets, with 1.5x checked.
    let speed = speed_menu_entries(1.5, &texts);
    assert_eq!(speed.len(), 8);
    assert!(matches!(&speed[0], MenuEntry::Title(t) if t.as_ref() == "Playback Speed"));
    let checked: Vec<&str> = speed
        .iter()
        .filter_map(|e| match e {
            MenuEntry::Item { label, checked: true, .. } => Some(label.as_ref()),
            _ => None,
        })
        .collect();
    assert_eq!(checked, vec!["1.5×"]);
    assert!(speed.iter().any(|e| matches!(
        e,
        MenuEntry::Item { label, action: Some(Act::SetSpeed(v)), .. } if label.as_ref() == "1.5×" && (*v - 1.5).abs() < 0.001
    )));

    // Sleep menu when off: title + 4 minute presets + end of song, NO "Turn off".
    let off = SleepValue { mode: "off".into(), remaining_ms: None };
    let off_entries = sleep_menu_entries(Some(&off), &texts);
    assert_eq!(off_entries.len(), 6);
    assert_eq!(sleep_menu_title(Some(&off), &texts), "Sleep timer");
    assert!(!off_entries.iter().any(|e| matches!(e, MenuEntry::Item { action: Some(Act::SleepOff), .. })));

    // Sleep menu when counting: rounds up ms -> 15:00 at 900_000 ms, 0:01 at 1 ms, includes Turn off.
    let counting = SleepValue { mode: "counting".into(), remaining_ms: Some(899_001) };
    assert_eq!(sleep_menu_title(Some(&counting), &texts), "Stops in 15:00");
    let last_ms = SleepValue { mode: "counting".into(), remaining_ms: Some(1) };
    assert_eq!(sleep_menu_title(Some(&last_ms), &texts), "Stops in 0:01");
    let counting_entries = sleep_menu_entries(Some(&counting), &texts);
    assert_eq!(counting_entries.len(), 7);
    assert!(
        counting_entries.iter().any(|e| matches!(e, MenuEntry::Item { action: Some(Act::SleepOff), .. }))
    );
    assert!(
        counting_entries.iter().any(|e| matches!(e, MenuEntry::Item { action: Some(Act::SleepIn(15)), .. }))
    );

    // Sleep menu at end of song: exact title, checked End of song item, includes Turn off.
    let eos = SleepValue { mode: "song_end".into(), remaining_ms: None };
    assert_eq!(sleep_menu_title(Some(&eos), &texts), "Stops when this song ends");
    let eos_entries = sleep_menu_entries(Some(&eos), &texts);
    assert!(
        eos_entries
            .iter()
            .any(|e| matches!(e, MenuEntry::Item { checked: true, action: Some(Act::SleepAtSongEnd), .. }))
    );
    assert!(eos_entries.iter().any(|e| matches!(e, MenuEntry::Item { action: Some(Act::SleepOff), .. })));

    // Opening above the player bar at 900x600 keeps the menu cleanly inside window bounds.
    let mut overlays: Overlays<Act, ()> = Overlays::default();
    let _ = overlays.open_menu(Rect::new(660.0, 532.0, 34.0, 36.0), Side::Above { gap: 4.0 }, eos_entries);
    let root = &overlays.menu.levels()[0];
    let size = root.estimated_size();
    let origin = yd_ui::popup::place(root.anchor, size, Rect::new(0.0, 0.0, 900.0, 600.0), root.side, false);
    assert!(origin.y + size.height <= 532.0, "menu should open above player bar: {origin:?}");
    assert!(origin.x + size.width <= 900.0, "menu should stay inside 900px width: {origin:?}");
}

#[test]
fn queue_panel_reorder_menu_disliked_dimming_and_auto_scroll() {
    use crate::pages::menus::{MenuTarget, build_menu};
    use crate::player::queue::{QUEUE_LIST_KEY, apply_queue_move, build_queue_panel};
    use crate::shell::QueueArea;
    use yd_ui::popup::MenuEntry;

    let colors = Colors::DARK;
    let mut state = State::new(Texts::of("en"), colors);
    state.queue_open = true;

    // 1. Empty queue message matches 1.5.0.
    let empty = build_queue_panel(&state);
    let mut empty_texts = Vec::new();
    collect_texts(&empty, &mut empty_texts);
    assert!(empty_texts.iter().any(|t| t.contains("The queue is empty")));
    assert_eq!(find_named(&empty, "Close").unwrap().on.click, Some(Act::QueueClose));

    // 2. apply_queue_move matches QueueManager.move (from=3 to=1: abcde -> adbce, current stays on a).
    let mut q = QueueValue {
        entries: ["a", "b", "c", "d", "e"]
            .into_iter()
            .zip(10..)
            .map(|(id, key)| QueueEntry { key, track: sample_track(id, &format!("Song {id}"), "Art") })
            .collect(),
        current_index: 0,
        shuffled: false,
        repeat: RepeatMode::Off,
        has_next: true,
        has_previous: false,
    };
    let moved = apply_queue_move(&mut q, 3, 1).expect("valid move");
    assert_eq!(moved, (13, 11));
    let ids: String = q.entries.iter().map(|e| e.track.id.as_str()).collect();
    assert_eq!(ids, "adbce");
    assert_eq!(q.current_index, 0);

    // Moving the current song (index 0 -> 2) moves current_index with it.
    let moved2 = apply_queue_move(&mut q, 0, 2).expect("valid move");
    assert_eq!(moved2, (10, 11));
    assert_eq!(q.current_index, 2);
    assert_eq!(q.entries[2].track.id, "a");

    // 3. Queue song menu: queueActions=false omits Add to queue, adds Remove from queue,
    //    and adds Play next (QueueMoveNext) ONLY for non-current rows.
    let non_current_menu = build_menu(
        &MenuTarget::QueueSong { track: Box::new(q.entries[0].track.clone()), key: 13, current: false },
        &state,
    );
    assert!(
        !non_current_menu
            .iter()
            .any(|e| matches!(e, MenuEntry::Item { action: Some(Act::AddToQueue(_)), .. }))
    );
    assert!(
        non_current_menu
            .iter()
            .any(|e| matches!(e, MenuEntry::Item { action: Some(Act::QueueMoveNext(13)), .. }))
    );
    assert!(
        non_current_menu
            .iter()
            .any(|e| matches!(e, MenuEntry::Item { action: Some(Act::QueueRemove(13)), .. }))
    );

    let current_menu = build_menu(
        &MenuTarget::QueueSong { track: Box::new(q.entries[2].track.clone()), key: 10, current: true },
        &state,
    );
    assert!(
        !current_menu
            .iter()
            .any(|e| matches!(e, MenuEntry::Item { action: Some(Act::QueueMoveNext(_)), .. }))
    );
    assert!(
        current_menu.iter().any(|e| matches!(e, MenuEntry::Item { action: Some(Act::QueueRemove(10)), .. }))
    );

    // 4. Layout + disliked dimming + auto-scroll to current song (item 30 of 40).
    let entries: Vec<QueueEntry> = (0..40)
        .map(|i| QueueEntry {
            key: 100 + i as i64,
            track: sample_track(&format!("s{i}"), &format!("Track {i}"), "Artist"),
        })
        .collect();
    std::rc::Rc::make_mut(&mut state.marks).disliked.insert("s29".into());
    state.queue = Some(Rc::new(QueueValue {
        entries,
        current_index: 30,
        shuffled: false,
        repeat: RepeatMode::Off,
        has_next: true,
        has_previous: true,
    }));
    let toolkit = Toolkit::new().expect("toolkit");
    let cx = BuildCx {
        window: Size { width: 1100.0, height: 700.0 },
        scale: 1.0,
        colors,
        right_to_left: false,
        software: true,
        animations: false,
    };
    let mut host = Host::new();
    let mut meas = Measurer { toolkit: &toolkit, right_to_left: false };
    let rect = Rect::new(752.0, 8.0, 340.0, 600.0);
    host.update(&QueueArea(&state), &cx, rect, &mut meas);
    let list_id = host.find(QUEUE_LIST_KEY).expect("queue-list");
    host.show_item(list_id, 30);
    host.update(&QueueArea(&state), &cx, rect, &mut meas);

    let tree = host.tree().unwrap();
    let row30 = find_named(tree, "Track 30").expect("current Track 30 scrolled into view");
    assert_eq!(row30.access.selected, Some(true));
    assert_eq!(row30.on.click, Some(Act::QueueSelect(130)));
    let row29 = find_named(tree, "Track 29").expect("disliked Track 29 visible above Track 30");
    assert!((row29.paint.opacity - 0.45).abs() < 0.01, "disliked non-current row must be 0.45 opacity");
}

#[test]
fn lyrics_panel_timing_words_translation_romanization_and_follow_pause() {
    use crate::player::lyrics::{build_lyrics_panel, current_line};
    use yd_bridge::services::{LyricsLine, LyricsValue, LyricsWord};

    let colors = Colors::DARK;
    let mut state = State::new(Texts::of("en"), colors);

    // 1. Nothing playing -> "Nothing playing".
    let empty = build_lyrics_panel(&state, 600.0, &colors);
    let mut texts = Vec::new();
    collect_texts(&empty, &mut texts);
    assert!(texts.contains(&"Nothing playing"));

    // 2. Loading & Not found -> loading indicator, then Retry button.
    let track = sample_track("t1", "A Long Song", "The Examples");
    state.player = Some(PlayerValue {
        status: "playing".into(),
        shows_pause: true,
        track: Some(track),
        problem: None,
        volume: 1.0,
        speed: 1.0,
        liked: false,
        disliked: false,
        downloaded: false,
        sleep: SleepValue { mode: "off".into(), remaining_ms: None },
    });
    state.lyrics = Some(LyricsValue {
        id: "t1".into(),
        state: "loading".into(),
        synced: false,
        translating: "off".into(),
        lines: Vec::new(),
    });
    let loading = build_lyrics_panel(&state, 600.0, &colors);
    fn has_progress(node: &Node<Act>) -> bool {
        matches!(node.kind, Kind::Progress(_)) || node.children.iter().any(has_progress)
    }
    assert!(has_progress(&loading));

    state.lyrics.as_mut().unwrap().state = "not_found".into();
    let none = build_lyrics_panel(&state, 600.0, &colors);
    assert_eq!(find_named(&none, "Retry").unwrap().on.click, Some(Act::LyricsSearchAgain));

    // 3. current_line matches LrcParser + 300 ms lead, returning None before first line.
    let lines = vec![
        LyricsLine {
            time: 1_000,
            text: "First line".into(),
            duration: 3_000,
            instrumental: false,
            agent: None,
            words: Some(vec![
                LyricsWord { text: "First ".into(), start: 1.0, end: 2.0, background: false },
                LyricsWord { text: "line".into(), start: 2.0, end: 3.0, background: false },
            ]),
            translation: Some("Erste Zeile".into()),
            romanized: Some("faasuto".into()),
        },
        LyricsLine {
            time: 5_000,
            text: "".into(),
            duration: 2_000,
            instrumental: true,
            agent: None,
            words: None,
            translation: None,
            romanized: None,
        },
    ];
    assert_eq!(current_line(&lines, 699), None, "before 1000 - 300ms lead");
    assert_eq!(current_line(&lines, 701), Some(0), "within 300ms lead");
    assert_eq!(current_line(&lines, 4_701), Some(1));

    // 4. Found synced lyrics with romanization, translation, click-to-seek, translate toggle,
    //    and "Follow the song" button when manual scroll paused following.
    state.elapsed_ms = 1_500;
    state.lyrics_following = false;
    state.lyrics = Some(LyricsValue {
        id: "t1".into(),
        state: "found".into(),
        synced: true,
        translating: "done".into(),
        lines,
    });
    let panel = build_lyrics_panel(&state, 600.0, &colors);
    let mut found_texts = Vec::new();
    collect_texts(&panel, &mut found_texts);
    assert!(found_texts.contains(&"First "));
    assert!(found_texts.contains(&"line"));
    assert!(found_texts.contains(&"faasuto"));
    assert!(found_texts.contains(&"Erste Zeile"));
    assert!(found_texts.contains(&"• • •"));
    assert_eq!(find_named(&panel, "First line").unwrap().on.click, Some(Act::LyricsSeek(1_000)));
    assert_eq!(find_named(&panel, "Follow the song").unwrap().on.click, Some(Act::LyricsFollow));
    assert_eq!(
        find_named(&panel, "Translate Lyrics").unwrap().on.click,
        Some(Act::LyricsToggleTranslate(false))
    );
    assert_eq!(find_named(&panel, "Refetch").unwrap().on.click, Some(Act::LyricsSearchAgain));
}

#[test]
fn karaoke_strip_lights_words_and_shows_next_line_like_150() {
    use crate::player::karaoke::{KaraokeView, KaraokeWord, build_karaoke_strip, karaoke_view};
    use yd_bridge::services::{LyricsLine, LyricsValue, LyricsWord};

    let lines = vec![
        LyricsLine {
            time: 2_000,
            text: "Hello world".into(),
            duration: 3_000,
            instrumental: false,
            agent: None,
            words: Some(vec![
                LyricsWord { text: "Hello ".into(), start: 2.0, end: 2.5, background: false },
                LyricsWord { text: "(bg)".into(), start: 2.2, end: 2.8, background: true },
                LyricsWord { text: "world".into(), start: 3.0, end: 3.5, background: false },
            ]),
            translation: None,
            romanized: None,
        },
        LyricsLine {
            time: 6_000,
            text: "Next line".into(),
            duration: 2_000,
            instrumental: false,
            agent: None,
            words: None,
            translation: None,
            romanized: None,
        },
    ];

    // Before first line: current is empty, first line shows as `next`.
    assert_eq!(
        karaoke_view(&lines, 500),
        Some(KaraokeView { current: Vec::new(), next: Some("Hello world".into()) })
    );

    // Mid-first-line: background word skipped; "Hello " lit, "world" still dim; next is "Next line".
    assert_eq!(
        karaoke_view(&lines, 2_500),
        Some(KaraokeView {
            current: vec![
                KaraokeWord { text: "Hello ".into(), lit: true },
                KaraokeWord { text: "world".into(), lit: false },
            ],
            next: Some("Next line".into()),
        })
    );

    // Line-synced line (no words) lights whole line; no next line on last line.
    assert_eq!(
        karaoke_view(&lines, 6_500),
        Some(KaraokeView { current: vec![KaraokeWord { text: "Next line".into(), lit: true }], next: None })
    );

    // build_karaoke_strip respects `karaoke_strip` setting and `synced` flag.
    let colors = Colors::DARK;
    let mut state = State::new(Texts::of("en"), colors);
    state.player = Some(PlayerValue {
        status: "playing".into(),
        shows_pause: true,
        track: Some(sample_track("t1", "Song", "Art")),
        problem: None,
        volume: 1.0,
        speed: 1.0,
        liked: false,
        disliked: false,
        downloaded: false,
        sleep: SleepValue { mode: "off".into(), remaining_ms: None },
    });
    state.elapsed_ms = 2_500;
    state.lyrics = Some(LyricsValue {
        id: "t1".into(),
        state: "found".into(),
        synced: true,
        translating: "off".into(),
        lines,
    });
    let strip = build_karaoke_strip(&state, &colors).expect("synced karaoke strip built");
    let mut texts = Vec::new();
    collect_texts(&strip, &mut texts);
    assert_eq!(texts, vec!["Hello ", "world", "Next line"]);

    state.karaoke_strip = false;
    assert!(build_karaoke_strip(&state, &colors).is_none());
    state.karaoke_strip = true;
    state.lyrics.as_mut().unwrap().synced = false;
    assert!(build_karaoke_strip(&state, &colors).is_none());
}

#[test]
fn full_player_adapts_layout_at_1200_dp_and_controls_karaoke_strip_visibility() {
    use crate::player::full::{PlayerPane, SIDE_BY_SIDE_FROM, build_full_player, side_by_side};
    use crate::player::lyrics::{active_lyrics_mark, has_word_timings};
    use yd_bridge::messages::TrackArtist;
    use yd_bridge::services::{LyricsLine, LyricsValue, LyricsWord};

    assert!(side_by_side(Size { width: SIDE_BY_SIDE_FROM, height: 800.0 }));
    assert!(!side_by_side(Size { width: 1199.0, height: 800.0 }));

    let mut state = State::new(Texts::of("en"), Colors::LIGHT);
    state.player_colors = Colors::DARK;
    state.full_player_open = true;
    let mut track = sample_track("s1", "Harbour Night", "Paper Boats");
    track.artist_list = vec![TrackArtist { id: Some("UC1".into()), name: "Paper Boats".into() }];
    track.album_id = Some("MPRE1".into());
    track.album_name = Some("Harbour Light".into());
    state.player = Some(PlayerValue {
        status: "playing".into(),
        shows_pause: true,
        track: Some(track.clone()),
        problem: None,
        volume: 0.8,
        speed: 1.25,
        liked: false,
        disliked: false,
        downloaded: false,
        sleep: SleepValue { mode: "off".into(), remaining_ms: None },
    });
    state.queue = Some(Rc::new(QueueValue {
        entries: vec![QueueEntry { key: 1, track }],
        current_index: 0,
        shuffled: false,
        repeat: RepeatMode::Off,
        has_next: false,
        has_previous: false,
    }));
    state.elapsed_ms = 2_500;
    state.duration_ms = 180_000;
    let lyrics = LyricsValue {
        id: "s1".into(),
        state: "found".into(),
        synced: true,
        translating: "off".into(),
        lines: vec![
            LyricsLine {
                time: 2_000,
                text: "First line".into(),
                duration: 2_000,
                instrumental: false,
                agent: None,
                words: Some(vec![
                    LyricsWord { text: "First ".into(), start: 2.0, end: 2.5, background: false },
                    LyricsWord { text: "line".into(), start: 2.8, end: 3.5, background: false },
                ]),
                translation: None,
                romanized: None,
            },
            LyricsLine {
                time: 5_000,
                text: "Second line".into(),
                duration: 2_000,
                instrumental: false,
                agent: None,
                words: None,
                translation: None,
                romanized: None,
            },
        ],
    };
    assert_eq!(active_lyrics_mark(&lyrics, 2_200), (Some(0), 1));
    assert_eq!(active_lyrics_mark(&lyrics, 2_900), (Some(0), 2));
    assert!(has_word_timings(&lyrics, 2_500));
    assert!(!has_word_timings(&lyrics, 5_500));
    state.lyrics = Some(lyrics);

    // 1. Wide (>= 1200 dp): Lyrics & Queue side by side, no karaoke strip duplicate, artist/album links work.
    let wide = build_full_player(&state, Size { width: 1400.0, height: 860.0 });
    assert_eq!(find_named(&wide, "Close").unwrap().on.click, Some(Act::CloseFullPlayer));
    assert_eq!(
        find_named(&wide, "Paper Boats").unwrap().on.click,
        Some(Act::OpenFullPage(crate::shell::Page::Artist { id: "UC1".into(), title: "Paper Boats".into() }))
    );
    assert_eq!(
        find_named(&wide, "Harbour Light").unwrap().on.click,
        Some(Act::OpenFullPage(crate::shell::Page::Album {
            id: "MPRE1".into(),
            title: "Harbour Light".into(),
        }))
    );
    // An artist and an album known only on this computer open the library's own pages (TrackLinks.kt).
    let saved = state.player.clone();
    if let Some(track) = state.player.as_mut().and_then(|p| p.track.as_mut()) {
        track.artist_list[0].id = Some("LA7".into());
        track.album_id = Some("LB7".into());
    }
    let local = build_full_player(&state, Size { width: 1400.0, height: 860.0 });
    assert_eq!(
        find_named(&local, "Paper Boats").unwrap().on.click,
        Some(Act::OpenFullPage(crate::shell::Page::LibraryArtist {
            id: "LA7".into(),
            title: "Paper Boats".into(),
        }))
    );
    assert_eq!(
        find_named(&local, "Harbour Light").unwrap().on.click,
        Some(Act::OpenFullPage(crate::shell::Page::LibraryAlbum {
            id: "LB7".into(),
            title: "Harbour Light".into(),
        }))
    );
    state.player = saved;
    assert!(find_named(&wide, "Translate Lyrics").is_some());
    assert!(find_named(&wide, "Queue").is_some());
    fn has_key(node: &Node<Act>, target: &'static str) -> bool {
        node.key == Some(yd_ui::node::Key::from(target)) || node.children.iter().any(|c| has_key(c, target))
    }
    assert!(!has_key(&wide, "karaoke-strip"), "wide layout must not duplicate lyrics panel");

    // 2. Narrow (< 1200 dp) on Lyrics tab: switcher chips shown, karaoke strip still hidden.
    state.player_pane = PlayerPane::Lyrics;
    let narrow_lyrics = build_full_player(&state, Size { width: 900.0, height: 600.0 });
    assert_eq!(
        find_named(&narrow_lyrics, "Queue").unwrap().on.click,
        Some(Act::SelectPlayerPane(PlayerPane::Queue))
    );
    assert!(!has_key(&narrow_lyrics, "karaoke-strip"), "karaoke strip hidden while lyrics tab visible");

    // 3. Narrow (< 1200 dp) on Queue tab: karaoke strip IS shown above song name.
    state.player_pane = PlayerPane::Queue;
    let narrow_queue = build_full_player(&state, Size { width: 900.0, height: 860.0 });
    assert!(has_key(&narrow_queue, "karaoke-strip"), "karaoke strip shown on queue tab");
}
