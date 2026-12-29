// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! The test options that draw a page into a file without a window (plan 5.3). The drawing code
//! is the one of the window.

use std::path::{Path, PathBuf};
use std::rc::Rc;
use std::time::{Duration, Instant};

use yd_bridge::library::PlaylistValue as LocalPlaylistValue;
use yd_bridge::messages::{
    AlbumValue, ArtistValue, ExploreValue, HomeValue, ItemsValue, NoticeValue, PageValue, PlayerValue,
    PlaylistValue as OnlinePlaylistValue, QueueEntry, QueueValue, ReleasesValue, RepeatMode, RowsValue,
    SearchValue, SleepValue, SpotifyValue, Track,
};
use yd_ui::area::{BuildCx, Host};
use yd_ui::backdrop::Backdrop;
use yd_ui::geometry::{Rect, Size};
use yd_ui::glass::Glass;
use yd_ui::gpu::draw_picture;
use yd_ui::input::{Input, Mods, key};
use yd_ui::interact::Interaction;
use yd_ui::paint::{Live, paint_live};
use yd_ui::pictures::{Out, Pictures};
use yd_ui::png;
use yd_ui::text::Measurer;
use yd_ui::theme::{Color, Colors};
use yd_ui::toolkit::Toolkit;

use crate::gallery::{FOCUSED_BOX, Gallery, Inputs, OverlaysShowcase, PICTURE, YdsGallery, draw_custom};
use crate::shell::{self, Act, Page, State};
use crate::texts::Texts;

#[derive(Debug, PartialEq)]
pub struct Options {
    /// Page name and file, in the order given.
    pub shots: Vec<(String, PathBuf)>,
    pub size: Size,
    pub scale: f32,
    pub theme: String,
    pub language: String,
    pub software: bool,
}

impl Options {
    /// Reads the arguments after the program's name. Options it does not know, and their values,
    /// are passed over: later steps add theirs (`--data`, `--fixtures`, …).
    pub fn read(arguments: impl IntoIterator<Item = String>) -> Result<Self, String> {
        let mut options = Self {
            shots: Vec::new(),
            size: Size { width: 1200.0, height: 780.0 },
            scale: 1.0,
            theme: "dark".into(),
            language: "en".into(),
            software: false,
        };
        let mut arguments = arguments.into_iter();
        while let Some(name) = arguments.next() {
            let mut value = || arguments.next().ok_or_else(|| format!("{name} needs a value"));
            match name.as_str() {
                "--shot" => {
                    let shot = value()?;
                    let (page, file) =
                        shot.split_once('=').ok_or_else(|| format!("--shot {shot}: not page=file"))?;
                    options.shots.push((page.to_owned(), PathBuf::from(file)));
                }
                "--size" => {
                    let size = value()?;
                    let read = size.split_once('x').and_then(|(width, height)| {
                        Some(Size { width: width.parse().ok()?, height: height.parse().ok()? })
                    });
                    options.size = read
                        .filter(|size| size.width >= 1.0 && size.height >= 1.0)
                        .ok_or_else(|| format!("--size {size}: not like 1200x780"))?;
                }
                "--scale" => {
                    let scale = value()?;
                    options.scale = scale
                        .parse()
                        .ok()
                        .filter(|scale| (0.5..=4.0).contains(scale))
                        .ok_or_else(|| format!("--scale {scale}: not between 0.5 and 4"))?;
                }
                "--theme" => options.theme = value()?,
                "--language" => options.language = value()?,
                "--software" => options.software = true,
                _ => {}
            }
        }
        Ok(options)
    }

    fn colors(&self) -> Colors {
        match self.theme.as_str() {
            "light" => Colors::LIGHT,
            "black" => {
                let black = Color::argb(0xFF00_0000);
                Colors { background: black, surface: black, surface_container_lowest: black, ..Colors::DARK }
            }
            _ => Colors::DARK,
        }
    }
}

/// Draws one page into `file`. A page this program cannot draw yet: nothing is written.
pub fn take(options: &Options, page: &str, file: &Path) -> Result<(), String> {
    if page == "items-showcase" {
        return take_items_showcase(options, page, file);
    }
    if matches!(
        page,
        "shell-900"
            | "shell-1400"
            | "player-bar-900"
            | "player-speed-menu"
            | "player-sleep-menu"
            | "queue-900"
            | "window-frame-queue"
            | "shell-list"
            | "dislike"
            | "search-songs"
            | "search-suggestions"
            | "search-history"
            | "home-fake"
            | "quick-picks-list"
            | "quick-picks-cards"
            | "quick-picks-carousel"
            | "album-fake"
            | "artist-fake"
            | "artist-items-fake"
            | "playlist-online-fake"
            | "playlist-spotify-fake"
            | "playlist-own-fake"
            | "explore-fake"
            | "charts-fake"
            | "new-releases-fake"
            | "browse-fake"
            | "library-albums-grid"
            | "library-top"
            | "disliked-list"
            | "library-songs-fake"
            | "library-artists-fake"
            | "library-playlists"
            | "library-playlists-grid"
            | "manage-tags-dialog"
            | "downloads-page"
            | "history-fake"
            | "stats-top"
            | "stats-lists"
            | "year-top"
            | "year-songs"
            | "news-list-fake"
            | "news-article-fake"
            | "news-badge"
            | "full-player-1400"
            | "full-player-900"
            | "full-player-no-blur"
            | "lyrics-1400"
            | "lyrics-900"
            | "lyrics-japanese"
            | "lyrics-scrolled"
            | "lyrics-translated"
            | "karaoke-strip-900"
            | "settings-900"
            | "settings-appearance"
            | "settings-content"
            | "settings-player"
            | "settings-storage"
            | "settings-po-token"
            | "account-signed-out"
            | "account-signed-in"
            | "account-two"
            | "account-synced"
            | "account-choose-playlists"
            | "spotify-signed-out"
            | "spotify-signed-in"
            | "spotify-playlists"
            | "spotify-playlists-failed"
            | "playlist-copy-choose"
            | "playlist-copy-report"
            | "settings-about-900"
            | "setup-welcome"
            | "setup-theme"
            | "setup-sign-in"
            | "lyrics-settings"
            | "language-arabic"
            | "language-chinese"
    ) {
        return take_shell(options, page, file);
    }
    if matches!(page, "about-credits" | "about-licence") {
        return take_about_standalone(options, page, file);
    }
    if page == "lyrics-panel-fake" {
        return take_lyrics_panel(options, page, file);
    }
    if page == "karaoke-strip-fake" {
        return take_karaoke_strip(options, page, file);
    }
    if page == "inputs" {
        return take_inputs(options, page, file);
    }
    if page == "overlays" {
        return take_overlays(options, page, file);
    }
    if matches!(page, "yds-gallery-dark" | "yds-gallery-light" | "yds-gallery-lightweight") {
        return take_yds_gallery(options, page, file);
    }
    if page != "gallery" {
        return Ok(());
    }
    let failed = |error: yd_ui::Error| format!("{page}: {error}");
    let toolkit = Toolkit::new().map_err(failed)?;
    let texts = Texts::of(&options.language);
    toolkit.set_language(texts.language(), texts.region());
    let right_to_left = texts.right_to_left();
    let cx = BuildCx {
        window: options.size,
        scale: options.scale,
        colors: options.colors(),
        right_to_left,
        software: options.software,
        animations: true,
    };
    let area = Rect::new(0.0, 0.0, options.size.width, options.size.height);
    let mut host = Host::new();
    host.update(&Gallery { texts }, &cx, area, &mut Measurer { toolkit: &toolkit, right_to_left });
    let (Some(tree), Some(placed)) = (host.tree(), host.placed()) else {
        return Err(format!("{page}: nothing to draw"));
    };
    let mut pictures = Pictures::new(|| {});
    // The processor draws the flat look.
    let mut glass = (!options.software).then(Glass::default);
    let picture = draw_picture(
        &toolkit,
        options.size.width,
        options.size.height,
        options.scale,
        options.software,
        |canvas| {
            canvas.right_to_left = right_to_left;
            let wave = cx.colors.primary;
            // Twice: drawing asks for the covers, and the second time they are there.
            for behind in 0..2 {
                canvas.clear(cx.colors.background);
                let mut live = Live {
                    animations: false,
                    pictures: Some(&mut pictures),
                    glass: glass.as_mut(),
                    behind,
                    ..Live::still()
                };
                paint_live(canvas, tree, placed, &mut live, &mut |canvas, id, rect| {
                    draw_custom(canvas, id, rect, wave);
                });
                answer(&mut pictures);
            }
        },
    )
    .map_err(failed)?;
    png::save(&picture, file).map_err(failed)
}

/// The R3.4 overlays showcase (`--shot overlays=…`).
fn take_overlays(options: &Options, page: &str, file: &Path) -> Result<(), String> {
    let failed = |error: yd_ui::Error| format!("{page}: {error}");
    let toolkit = Toolkit::new().map_err(failed)?;
    let texts = Texts::of(&options.language);
    toolkit.set_language(texts.language(), texts.region());
    let right_to_left = texts.right_to_left();
    let cx = BuildCx {
        window: options.size,
        scale: options.scale,
        colors: options.colors(),
        right_to_left,
        software: options.software,
        animations: false,
    };
    let area = Rect::new(0.0, 0.0, options.size.width, options.size.height);
    let mut host = Host::new();
    host.update(&OverlaysShowcase, &cx, area, &mut Measurer { toolkit: &toolkit, right_to_left });
    let (Some(tree), Some(placed)) = (host.tree(), host.placed()) else {
        return Err(format!("{page}: nothing to draw"));
    };
    let picture = draw_picture(
        &toolkit,
        options.size.width,
        options.size.height,
        options.scale,
        options.software,
        |canvas| {
            canvas.right_to_left = right_to_left;
            canvas.clear(cx.colors.background);
            let mut live = Live { animations: false, ..Live::still() };
            paint_live(canvas, tree, placed, &mut live, &mut |_, _, _| {});
        },
    )
    .map_err(failed)?;
    png::save(&picture, file).map_err(failed)
}

/// `YdsGallery` of the old tests (`yds-gallery-dark`, `yds-gallery-light`, `yds-gallery-lightweight`).
fn take_yds_gallery(options: &Options, page: &str, file: &Path) -> Result<(), String> {
    let failed = |error: yd_ui::Error| format!("{page}: {error}");
    let toolkit = Toolkit::new().map_err(failed)?;
    let texts = Texts::of(&options.language);
    toolkit.set_language(texts.language(), texts.region());
    let right_to_left = texts.right_to_left();
    let lightweight = page == "yds-gallery-lightweight";
    let cx = BuildCx {
        window: options.size,
        scale: options.scale,
        colors: options.colors(),
        right_to_left,
        software: options.software,
        animations: !lightweight,
    };
    let area = Rect::new(0.0, 0.0, options.size.width, options.size.height);
    let mut host = Host::new();
    host.update(
        &YdsGallery { blur: !lightweight && !options.software },
        &cx,
        area,
        &mut Measurer { toolkit: &toolkit, right_to_left },
    );
    let (Some(tree), Some(placed)) = (host.tree(), host.placed()) else {
        return Err(format!("{page}: nothing to draw"));
    };
    let mut pictures = Pictures::new(|| {});
    let mut glass = (!lightweight && !options.software).then(Glass::default);
    let picture = draw_picture(
        &toolkit,
        options.size.width,
        options.size.height,
        options.scale,
        options.software,
        |canvas| {
            canvas.right_to_left = right_to_left;
            canvas.clear(cx.colors.surface);
            let mut live = Live {
                animations: !lightweight,
                pictures: Some(&mut pictures),
                glass: glass.as_mut(),
                ..Live::still()
            };
            paint_live(canvas, tree, placed, &mut live, &mut |_, _, _| {});
        },
    )
    .map_err(failed)?;
    png::save(&picture, file).map_err(failed)
}

/// The text boxes, one of them with the keyboard and part of its words selected.
fn take_inputs(options: &Options, page: &str, file: &Path) -> Result<(), String> {
    let failed = |error: yd_ui::Error| format!("{page}: {error}");
    let toolkit = Rc::new(Toolkit::new().map_err(failed)?);
    let texts = Texts::of(&options.language);
    toolkit.set_language(texts.language(), texts.region());
    let right_to_left = texts.right_to_left();
    let cx = BuildCx {
        window: options.size,
        scale: options.scale,
        colors: options.colors(),
        right_to_left,
        software: options.software,
        animations: false,
    };
    let area = Rect::new(0.0, 0.0, options.size.width, options.size.height);
    let mut host: Host<()> = Host::new();
    host.update(&Inputs, &cx, area, &mut Measurer { toolkit: &toolkit, right_to_left });
    let mut ui = Interaction::new();
    ui.right_to_left = right_to_left;
    ui.set_toolkit(toolkit.clone());
    ui.refresh(&mut [&mut host]);
    ui.focus_box(&mut [&mut host], FOCUSED_BOX);
    // Five letters back from the end, with Shift: they are selected.
    for _ in 0..5 {
        let back = Input::Key { key: key::LEFT, down: true, repeat: false, mods: Mods::SHIFT };
        ui.input(&mut [&mut host], back, Instant::now());
    }
    let (Some(tree), Some(placed)) = (host.tree(), host.placed()) else {
        return Err(format!("{page}: nothing to draw"));
    };
    let picture = draw_picture(
        &toolkit,
        options.size.width,
        options.size.height,
        options.scale,
        options.software,
        |canvas| {
            canvas.right_to_left = right_to_left;
            canvas.clear(cx.colors.background);
            let mut live = Live { animations: false, marks: ui.marks(0), ..Live::still() };
            paint_live(canvas, tree, placed, &mut live, &mut |_, _, _| {});
        },
    )
    .map_err(failed)?;
    png::save(&picture, file).map_err(failed)
}

/// Exercises R4.1 building blocks (`item_card`, `shelf`, `song_shelf`, `page_buttons`,
/// `download_all_buttons`, `copy_link_button`, `page_loading`, `page_failed`, `load_more_row`).
fn take_items_showcase(options: &Options, page: &str, file: &Path) -> Result<(), String> {
    use yd_bridge::messages::{Card, CardKind, CardPage, Click, LinePart};
    use yd_ui::area::Area;
    use yd_ui::icons::IconId;
    use yd_ui::node::Node;
    use yd_ui::theme::dimens;

    use crate::pages::items::{
        ShelfHeader, copy_link_button, download_all_buttons, item_card, load_more_row, page_button,
        page_buttons, page_failed, page_loading, shelf, song_shelf,
    };

    struct Showcase(State);
    impl Area for Showcase {
        type Action = Act;
        fn build(&self, cx: &BuildCx) -> Node<Act> {
            let state = &self.0;
            let colors = &state.colors;
            let sample_track = |id: &str, title: &str| Track {
                id: id.into(),
                title: title.into(),
                artists: "Test Artist".into(),
                thumbnail_url: None,
                duration_seconds: Some(195),
                explicit: id == "s2",
                artist_list: Vec::new(),
                album_id: None,
                album_name: None,
                is_video: false,
            };
            let songs: Vec<Card> = (1..=6)
                .map(|i| {
                    let id = format!("s{i}");
                    let t = sample_track(&id, &format!("Song {i}"));
                    Card {
                        id,
                        kind: CardKind::Song,
                        title: t.title.clone(),
                        line: vec![LinePart::Text { text: t.artists.clone() }],
                        picture: None,
                        explicit: t.explicit,
                        liked: i == 1,
                        saved: false,
                        downloaded: i == 2,
                        click: Click::Play { track: Box::new(t) },
                        artists: Vec::new(),
                        editable: false,
                        link: None,
                    }
                })
                .collect();
            let cards = vec![
                songs[0].clone(),
                Card {
                    id: "MPRE1".into(),
                    kind: CardKind::Album,
                    title: "Night Tides".into(),
                    line: vec![
                        LinePart::Word { key: "sort_by_album".into(), args: Vec::new() },
                        LinePart::Text { text: "2026".into() },
                    ],
                    picture: None,
                    explicit: false,
                    liked: false,
                    saved: false,
                    downloaded: false,
                    click: Click::Open { page: CardPage::Album, id: "MPRE1".into() },
                    artists: Vec::new(),
                    editable: false,
                    link: None,
                },
                Card {
                    id: "UC1".into(),
                    kind: CardKind::Artist,
                    title: "Linden".into(),
                    line: vec![LinePart::Text { text: "120K subscribers".into() }],
                    picture: None,
                    explicit: false,
                    liked: false,
                    saved: false,
                    downloaded: false,
                    click: Click::Open { page: CardPage::Artist, id: "UC1".into() },
                    artists: Vec::new(),
                    editable: false,
                    link: None,
                },
            ];
            let tracks: Vec<Track> =
                (1..=2).map(|i| sample_track(&format!("s{i}"), &format!("Song {i}"))).collect();
            let mut btns = vec![page_button(
                "Play",
                IconId::Play,
                Act::PlayTracks { tracks: tracks.clone().into(), index: 0 },
                true,
                true,
                colors,
            )];
            btns.extend(download_all_buttons(&tracks, Some("album:MPRE1".into()), true, state));
            btns.push(copy_link_button(
                "https://music.youtube.com/browse/MPRE1".into(),
                &state.texts,
                colors,
            ));

            let card_nodes: Vec<Node<Act>> =
                cards.iter().map(|c| item_card(c, &cards, dimens::GRID_THUMBNAIL_HEIGHT, state)).collect();
            let mut body = vec![
                page_buttons(btns),
                shelf("cards", ShelfHeader::new("Shelves"), card_nodes, state),
                song_shelf("songs", ShelfHeader::new("Song shelf"), &songs, 3, cx.window.width, state),
                page_failed(Act::PageRetry("home".into()), state),
                page_loading(colors),
            ];
            if let Some(more) =
                load_more_row(false, true, false, Act::PageRetry("more".into()), &state.texts, colors)
            {
                body.push(more);
            }
            Node::scroll(body).gap(12.0).padding(16.0).fill_width().fill_height()
        }
    }

    let failed = |error: yd_ui::Error| format!("{page}: {error}");
    let toolkit = Toolkit::new().map_err(failed)?;
    let texts = Texts::of(&options.language);
    toolkit.set_language(texts.language(), texts.region());
    let right_to_left = texts.right_to_left();
    let cx = BuildCx {
        window: options.size,
        scale: options.scale,
        colors: options.colors(),
        right_to_left,
        software: options.software,
        animations: false,
    };
    let mut state = State::new(texts, cx.colors);
    std::rc::Rc::make_mut(&mut state.marks).downloaded.insert("s2".into());
    let mut host = Host::new();
    let area = Rect::new(0.0, 0.0, options.size.width, options.size.height);
    host.update(&Showcase(state), &cx, area, &mut Measurer { toolkit: &toolkit, right_to_left });
    let (Some(tree), Some(placed)) = (host.tree(), host.placed()) else {
        return Err(format!("{page}: nothing to draw"));
    };
    let mut pictures = Pictures::new(|| {});
    let picture = draw_picture(
        &toolkit,
        options.size.width,
        options.size.height,
        options.scale,
        options.software,
        |canvas| {
            canvas.right_to_left = right_to_left;
            canvas.clear(cx.colors.surface);
            let mut live = Live { animations: false, pictures: Some(&mut pictures), ..Live::still() };
            paint_live(canvas, tree, placed, &mut live, &mut |_, _, _| {});
        },
    )
    .map_err(failed)?;
    png::save(&picture, file).map_err(failed)
}

/// Standalone R5.4 LyricsPanel preview (synced + romanization + translation + Follow button).
fn take_lyrics_panel(options: &Options, page: &str, file: &Path) -> Result<(), String> {
    use yd_bridge::services::{LyricsLine, LyricsValue};
    use yd_ui::area::Area;
    use yd_ui::node::Node;

    struct PanelArea(State);
    impl Area for PanelArea {
        type Action = Act;
        fn build(&self, cx: &BuildCx) -> Node<Act> {
            crate::player::lyrics::build_lyrics_panel(&self.0, cx.window.height, &cx.colors)
        }
    }

    let failed = |error: yd_ui::Error| format!("{page}: {error}");
    let toolkit = Toolkit::new().map_err(failed)?;
    let texts = Texts::of(&options.language);
    toolkit.set_language(texts.language(), texts.region());
    let right_to_left = texts.right_to_left();
    let cx = BuildCx {
        window: options.size,
        scale: options.scale,
        colors: Colors::DARK,
        right_to_left,
        software: options.software,
        animations: false,
    };
    let mut state = State::new(texts, cx.colors);
    state.player = Some(PlayerValue {
        status: "playing".into(),
        shows_pause: true,
        track: Some(Track {
            id: "t1".into(),
            title: "A Long Song".into(),
            artists: "The Examples".into(),
            thumbnail_url: None,
            duration_seconds: Some(205),
            explicit: false,
            artist_list: Vec::new(),
            album_id: None,
            album_name: None,
            is_video: false,
        }),
        problem: None,
        volume: 1.0,
        speed: 1.0,
        liked: false,
        disliked: false,
        downloaded: false,
        sleep: SleepValue { mode: "off".into(), remaining_ms: None },
    });
    state.elapsed_ms = 2_000;
    state.lyrics_following = false;
    state.lyrics = Some(LyricsValue {
        id: "t1".into(),
        state: "found".into(),
        synced: true,
        translating: "done".into(),
        lines: vec![
            LyricsLine {
                time: 500,
                text: "君の名前を呼んだ".into(),
                duration: 1_500,
                instrumental: false,
                agent: None,
                words: None,
                translation: Some("Called your name".into()),
                romanized: Some("kimi no namae o yon da".into()),
            },
            LyricsLine {
                time: 2_000,
                text: "夜空に星が光る".into(),
                duration: 2_000,
                instrumental: false,
                agent: None,
                words: None,
                translation: Some("Stars shine in the night sky".into()),
                romanized: Some("yozora ni hoshi ga hikaru".into()),
            },
            LyricsLine {
                time: 4_000,
                text: "忘れないで".into(),
                duration: 2_000,
                instrumental: false,
                agent: None,
                words: None,
                translation: Some("Do not forget".into()),
                romanized: Some("wasure nai de".into()),
            },
            LyricsLine {
                time: 6_000,
                text: String::new(),
                duration: 2_000,
                instrumental: true,
                agent: None,
                words: None,
                translation: None,
                romanized: None,
            },
        ],
    });
    let mut host = Host::new();
    let area = Rect::new(0.0, 0.0, options.size.width, options.size.height);
    host.update(&PanelArea(state), &cx, area, &mut Measurer { toolkit: &toolkit, right_to_left });
    let (Some(tree), Some(placed)) = (host.tree(), host.placed()) else {
        return Err(format!("{page}: nothing to draw"));
    };
    let mut pictures = Pictures::new(|| {});
    let picture = draw_picture(
        &toolkit,
        options.size.width,
        options.size.height,
        options.scale,
        options.software,
        |canvas| {
            canvas.right_to_left = right_to_left;
            canvas.clear(Color::argb(0xFF0B_0B0F));
            let mut live = Live { animations: false, pictures: Some(&mut pictures), ..Live::still() };
            paint_live(canvas, tree, placed, &mut live, &mut |_, _, _| {});
        },
    )
    .map_err(failed)?;
    png::save(&picture, file).map_err(failed)
}

/// Standalone R5.5 KaraokeStrip preview (word-synced current line + dimmed next line).
fn take_karaoke_strip(options: &Options, page: &str, file: &Path) -> Result<(), String> {
    use yd_bridge::services::{LyricsLine, LyricsValue, LyricsWord};
    use yd_ui::area::Area;
    use yd_ui::node::Node;

    struct StripArea(State);
    impl Area for StripArea {
        type Action = Act;
        fn build(&self, cx: &BuildCx) -> Node<Act> {
            let strip = crate::player::karaoke::build_karaoke_strip(&self.0, &cx.colors)
                .unwrap_or_else(|| Node::stack(vec![]));
            Node::stack(vec![strip]).centre().padding(16.0).fill_width().fill_height()
        }
    }

    let failed = |error: yd_ui::Error| format!("{page}: {error}");
    let toolkit = Toolkit::new().map_err(failed)?;
    let texts = Texts::of(&options.language);
    toolkit.set_language(texts.language(), texts.region());
    let right_to_left = texts.right_to_left();
    let cx = BuildCx {
        window: options.size,
        scale: options.scale,
        colors: Colors::DARK,
        right_to_left,
        software: options.software,
        animations: false,
    };
    let mut state = State::new(texts, cx.colors);
    state.player = Some(PlayerValue {
        status: "playing".into(),
        shows_pause: true,
        track: Some(Track {
            id: "t1".into(),
            title: "A Long Song".into(),
            artists: "The Examples".into(),
            thumbnail_url: None,
            duration_seconds: Some(205),
            explicit: false,
            artist_list: Vec::new(),
            album_id: None,
            album_name: None,
            is_video: false,
        }),
        problem: None,
        volume: 1.0,
        speed: 1.0,
        liked: false,
        disliked: false,
        downloaded: false,
        sleep: SleepValue { mode: "off".into(), remaining_ms: None },
    });
    state.elapsed_ms = 7_500;
    state.lyrics = Some(LyricsValue {
        id: "t1".into(),
        state: "found".into(),
        synced: true,
        translating: "off".into(),
        lines: vec![
            LyricsLine {
                time: 7_000,
                text: "Second line follows".into(),
                duration: 3_000,
                instrumental: false,
                agent: None,
                words: Some(vec![
                    LyricsWord { text: "Second ".into(), start: 7.0, end: 7.4, background: false },
                    LyricsWord { text: "line ".into(), start: 7.4, end: 7.8, background: false },
                    LyricsWord { text: "follows".into(), start: 7.8, end: 8.5, background: false },
                ]),
                translation: None,
                romanized: None,
            },
            LyricsLine {
                time: 10_000,
                text: "And a third one".into(),
                duration: 3_000,
                instrumental: false,
                agent: None,
                words: None,
                translation: None,
                romanized: None,
            },
        ],
    });
    let mut host = Host::new();
    let area = Rect::new(0.0, 0.0, options.size.width, options.size.height);
    host.update(&StripArea(state), &cx, area, &mut Measurer { toolkit: &toolkit, right_to_left });
    let (Some(tree), Some(placed)) = (host.tree(), host.placed()) else {
        return Err(format!("{page}: nothing to draw"));
    };
    let mut pictures = Pictures::new(|| {});
    let picture = draw_picture(
        &toolkit,
        options.size.width,
        options.size.height,
        options.scale,
        options.software,
        |canvas| {
            canvas.right_to_left = right_to_left;
            canvas.clear(Color::argb(0xFF0B_0B0F));
            let mut live = Live { animations: false, pictures: Some(&mut pictures), ..Live::still() };
            paint_live(canvas, tree, placed, &mut live, &mut |_, _, _| {});
        },
    )
    .map_err(failed)?;
    png::save(&picture, file).map_err(failed)
}

/// The frame of the window with the made-up content of the old window's test pictures.
fn take_shell(options: &Options, page: &str, file: &Path) -> Result<(), String> {
    let failed = |error: yd_ui::Error| format!("{page}: {error}");
    let toolkit = Toolkit::new().map_err(failed)?;
    let texts = Texts::of(&options.language);
    toolkit.set_language(texts.language(), texts.region());
    let right_to_left = texts.right_to_left();
    let cx = BuildCx {
        window: options.size,
        scale: options.scale,
        colors: options.colors(),
        right_to_left,
        software: options.software,
        animations: false,
    };
    let mut state = State::new(texts, cx.colors);
    let mut scroll_offset: Option<f32> = None;
    if matches!(page, "news-list-fake" | "news-article-fake" | "news-badge") {
        let items = vec![
            yd_bridge::messages::NewsItemValue {
                id: "new.md".into(),
                title: "Fresh update".into(),
                description: "What changed".into(),
                pictures: Vec::new(),
                important: true,
                author: "Maker".into(),
                timestamp: 1_790_000_000,
            },
            yd_bridge::messages::NewsItemValue {
                id: "old.md".into(),
                title: "Older note".into(),
                description: String::new(),
                pictures: Vec::new(),
                important: false,
                author: "Someone".into(),
                timestamp: 1_700_000_000,
            },
        ];
        state.news = Some(PageValue {
            loading: false,
            failed: false,
            loading_more: false,
            value: Some(yd_bridge::messages::NewsValue { items, unread: page == "news-badge" }),
        });
        if page == "news-list-fake" {
            state.page = Page::News;
            state.deep = 1;
        } else if page == "news-article-fake" {
            state.page = Page::NewsArticle { id: "new.md".into(), title: "Fresh update".into() };
            state.deep = 1;
            state.news_article = Some(PageValue {
                loading: false,
                failed: false,
                loading_more: false,
                value: Some(yd_bridge::messages::ArticleValue {
                    text: "# Heading of new.md\n\nSome **bold** words.\n\n- First point\n- A [link](https://example.invalid)".into(),
                }),
            });
        } else {
            state.page = Page::Home;
            state.deep = 0;
        }
    } else if matches!(page, "stats-top" | "stats-lists" | "year-top" | "year-songs") {
        let mk_track = |id: &str, title: &str, artist: &str| Track {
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
        };
        let mut by_hour = vec![0i64; 24];
        by_hour[5] = 600_000;
        let mut by_hour_text = vec!["0:00".into(); 24];
        by_hour_text[5] = "10:00".into();
        let mut by_day = vec![0i64; 7];
        by_day[5] = 600_000;
        let mut by_day_text = vec!["0:00".into(); 7];
        by_day_text[5] = "10:00".into();
        let stats = yd_bridge::library::StatsValue {
            steps: 3,
            years: vec![2026, 2025, 2024],
            plays: 4,
            time: "10:00".into(),
            songs: vec![
                yd_bridge::library::RankedSong {
                    song: mk_track("s1", "Favourite", "Top Band"),
                    plays: 3,
                    time: "9:00".into(),
                },
                yd_bridge::library::RankedSong {
                    song: mk_track("s2", "Second", "Other Band"),
                    plays: 1,
                    time: "1:00".into(),
                },
            ],
            artists: vec![
                yd_bridge::library::RankedCard {
                    card: yd_bridge::messages::Card {
                        id: "UC1".into(),
                        kind: yd_bridge::messages::CardKind::Artist,
                        title: "Top Band".into(),
                        line: Vec::new(),
                        picture: None,
                        explicit: false,
                        liked: false,
                        saved: false,
                        downloaded: false,
                        click: yd_bridge::messages::Click::Open {
                            page: yd_bridge::messages::CardPage::LibraryArtist,
                            id: "UC1".into(),
                        },
                        artists: Vec::new(),
                        editable: false,
                        link: None,
                    },
                    plays: 3,
                    time: "9:00".into(),
                },
                yd_bridge::library::RankedCard {
                    card: yd_bridge::messages::Card {
                        id: "UC2".into(),
                        kind: yd_bridge::messages::CardKind::Artist,
                        title: "Other Band".into(),
                        line: Vec::new(),
                        picture: None,
                        explicit: false,
                        liked: false,
                        saved: false,
                        downloaded: false,
                        click: yd_bridge::messages::Click::Open {
                            page: yd_bridge::messages::CardPage::LibraryArtist,
                            id: "UC2".into(),
                        },
                        artists: Vec::new(),
                        editable: false,
                        link: None,
                    },
                    plays: 1,
                    time: "1:00".into(),
                },
            ],
            albums: Vec::new(),
            by_hour,
            by_day,
            by_hour_text,
            by_day_text,
        };
        state.stats = Some(stats);
        state.stats_ui.selected_year = 2026;
        state.deep = 1;
        if matches!(page, "stats-top" | "stats-lists") {
            state.page = Page::Stats;
            if page == "stats-lists" {
                scroll_offset = Some(195.0);
            }
        } else {
            state.page = Page::YearInMusic;
            if page == "year-songs" {
                scroll_offset = Some(495.0);
            }
        }
    } else if page == "history-fake" {
        let mk = |id: &str, title: &str, artist: &str| Track {
            id: id.into(),
            title: title.into(),
            artists: artist.into(),
            thumbnail_url: None,
            duration_seconds: Some(201),
            explicit: false,
            artist_list: Vec::new(),
            album_id: None,
            album_name: Some("Quiet Harbour".into()),
            is_video: false,
        };
        let (y, m, d) = yd_win::locale::local_today();
        let today = format!("{y:04}-{m:02}-{d:02}");
        state.page = Page::History;
        state.deep = 1;
        state.history = Some(yd_bridge::library::HistoryValue {
            plays: vec![
                yd_bridge::library::PlayRow {
                    event: 3,
                    day: today.clone(),
                    time: "2:45 PM".into(),
                    song: mk("s2", "Amber River", "Paper Lantern"),
                },
                yd_bridge::library::PlayRow {
                    event: 2,
                    day: today,
                    time: "2:40 PM".into(),
                    song: mk("s1", "Morning Light", "Aster"),
                },
                yd_bridge::library::PlayRow {
                    event: 1,
                    day: "2026-12-20".into(),
                    time: "9:15 AM".into(),
                    song: mk("s3", "Slow Harbour", "Linden"),
                },
            ],
        });
    } else if page == "downloads-page" {
        let mk = |id: &str, title: &str| Track {
            id: id.into(),
            title: title.into(),
            artists: "Paper Lantern".into(),
            thumbnail_url: None,
            duration_seconds: Some(200),
            explicit: false,
            artist_list: Vec::new(),
            album_id: None,
            album_name: Some("Quiet Harbour".into()),
            is_video: false,
        };
        state.page = Page::Library;
        state.deep = 1;
        state.library_prefs.tab = crate::pages::library::LibraryTab::Downloaded;
        state.downloads = Some(yd_bridge::library::DownloadsValue {
            rows: vec![
                yd_bridge::library::DownloadRow {
                    song: mk("songCharlie", "Charlie"),
                    mark: yd_bridge::library::MarkState::Running,
                    percent: Some(50),
                    problem: None,
                },
                yd_bridge::library::DownloadRow {
                    song: mk("songDelta", "Delta"),
                    mark: yd_bridge::library::MarkState::Running,
                    percent: Some(50),
                    problem: None,
                },
                yd_bridge::library::DownloadRow {
                    song: mk("songEcho", "Echo"),
                    mark: yd_bridge::library::MarkState::Failed,
                    percent: None,
                    problem: Some("UNAVAILABLE".into()),
                },
            ],
            stopped: None,
        });
        let done = vec![mk("songAlpha", "Alpha"), mk("songBravo", "Bravo")];
        std::rc::Rc::make_mut(&mut state.marks).downloaded.insert("songAlpha".into());
        std::rc::Rc::make_mut(&mut state.marks).downloaded.insert("songBravo".into());
        state.auto_songs = Some(Rc::new(done));
    } else if matches!(page, "library-playlists" | "library-playlists-grid" | "manage-tags-dialog") {
        let fixtures = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures");
        let pl_bytes = std::fs::read(fixtures.join("library_playlists.json")).map_err(|e| e.to_string())?;
        let playlists: yd_bridge::library::PlaylistsValue =
            serde_json::from_slice(&pl_bytes).map_err(|e| e.to_string())?;
        let tag_bytes = std::fs::read(fixtures.join("tags.json")).map_err(|e| e.to_string())?;
        let tags: yd_bridge::library::TagsValue =
            serde_json::from_slice(&tag_bytes).map_err(|e| e.to_string())?;
        let sp_bytes = std::fs::read(fixtures.join("spotify.json")).map_err(|e| e.to_string())?;
        let spotify: yd_bridge::services::SpotifyValue =
            serde_json::from_slice(&sp_bytes).map_err(|e| e.to_string())?;
        state.page = Page::Library;
        state.deep = 1;
        state.library_prefs.tab = crate::pages::library::LibraryTab::Playlists;
        state.library_prefs.show_downloaded_tab = false;
        state.library_prefs.playlist_view = if page == "library-playlists-grid" {
            crate::pages::library::LibraryViewType::Grid
        } else {
            crate::pages::library::LibraryViewType::List
        };
        std::rc::Rc::make_mut(&mut state.marks).liked.insert("s1".into());
        state.top_count = Some(2);
        state.tags = tags;
        state.library_playlists = Some(playlists.cards);
        state.spotify = Some(spotify);
        state.spotify_lists =
            crate::pages::library::SpotifyListsState::Ready(vec![yd_bridge::services::SpotifyList {
                id: "37i9".into(),
                name: "Spotify road trip".into(),
                owner: Some("Someone".into()),
                songs: Some(12),
                picture: None,
            }]);
        if page == "manage-tags-dialog" {
            let id = state.overlays.open_dialog(());
            state.dialog = Some((
                id,
                crate::pages::menus::DialogState::ManageTags {
                    playlist_id: Some("LPseed1".into()),
                    editing_id: None,
                    name: String::new(),
                    color: crate::pages::library::DEFAULT_TAG_COLORS[0].into(),
                    revision: 1,
                },
            ));
        }
    } else if page == "library-albums-grid" {
        let fixtures = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures");
        let bytes = std::fs::read(fixtures.join("library_albums.json")).map_err(|e| e.to_string())?;
        let albums: yd_bridge::library::CardsValue =
            serde_json::from_slice(&bytes).map_err(|e| e.to_string())?;
        state.page = Page::Library;
        state.deep = 1;
        state.library_prefs.tab = crate::pages::library::LibraryTab::Albums;
        state.library_prefs.album_filter = crate::pages::library::CollectionFilter::Liked;
        state.library_prefs.album_view = crate::pages::library::LibraryViewType::Grid;
        state.library_prefs.show_downloaded_tab = false;
        state.library_albums = Some(albums.cards);
    } else if page == "library-top" {
        let fixtures = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures");
        let bytes = std::fs::read(fixtures.join("auto_playlist.json")).map_err(|e| e.to_string())?;
        let songs: yd_bridge::library::SongsValue =
            serde_json::from_slice(&bytes).map_err(|e| e.to_string())?;
        state.page = Page::AutoPlaylist(crate::pages::library::AutoPlaylistKind::Top);
        state.deep = 1;
        state.library_prefs.top_period = crate::pages::library::TopPeriod::Week;
        state.auto_songs = Some(Rc::new(songs.songs));
    } else if page == "disliked-list" {
        let tracks = vec![
            Track {
                id: "m".into(),
                title: "Morning Light".into(),
                artists: "Aster".into(),
                thumbnail_url: None,
                duration_seconds: Some(200),
                explicit: false,
                artist_list: Vec::new(),
                album_id: None,
                album_name: None,
                is_video: false,
            },
            Track {
                id: "old-one".into(),
                title: String::new(),
                artists: String::new(),
                thumbnail_url: None,
                duration_seconds: None,
                explicit: false,
                artist_list: Vec::new(),
                album_id: None,
                album_name: None,
                is_video: false,
            },
        ];
        state.page = Page::AutoPlaylist(crate::pages::library::AutoPlaylistKind::Disliked);
        state.deep = 1;
        state.auto_songs = Some(Rc::new(tracks));
    } else if page == "library-songs-fake" {
        let fixtures = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures");
        let bytes = std::fs::read(fixtures.join("library_songs.json")).map_err(|e| e.to_string())?;
        let songs: yd_bridge::library::SongsValue =
            serde_json::from_slice(&bytes).map_err(|e| e.to_string())?;
        state.page = Page::Library;
        state.deep = 1;
        state.songs = Rc::new(songs.songs);
        state.library_songs_loaded = true;
    } else if page == "library-artists-fake" {
        let fixtures = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures");
        let bytes = std::fs::read(fixtures.join("library_artists.json")).map_err(|e| e.to_string())?;
        let artists: yd_bridge::library::CardsValue =
            serde_json::from_slice(&bytes).map_err(|e| e.to_string())?;
        state.page = Page::Library;
        state.deep = 1;
        state.library_prefs.tab = crate::pages::library::LibraryTab::Artists;
        state.library_artists = Some(artists.cards);
    } else if page == "explore-fake" {
        let fixtures = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures");
        let bytes = std::fs::read(fixtures.join("explore.json")).map_err(|e| e.to_string())?;
        let explore: PageValue<ExploreValue> = serde_json::from_slice(&bytes).map_err(|e| e.to_string())?;
        state.page = Page::Explore;
        state.deep = 1;
        state.explore = Some(explore);
    } else if page == "charts-fake" {
        let fixtures = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures");
        let bytes = std::fs::read(fixtures.join("charts.json")).map_err(|e| e.to_string())?;
        let charts: PageValue<RowsValue> = serde_json::from_slice(&bytes).map_err(|e| e.to_string())?;
        state.page = Page::Charts;
        state.deep = 1;
        state.charts = Some(charts);
    } else if page == "new-releases-fake" {
        let fixtures = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures");
        let bytes = std::fs::read(fixtures.join("new_releases.json")).map_err(|e| e.to_string())?;
        let releases: PageValue<ReleasesValue> = serde_json::from_slice(&bytes).map_err(|e| e.to_string())?;
        state.page = Page::NewReleases;
        state.deep = 1;
        state.new_releases = Some(releases);
    } else if page == "browse-fake" {
        let fixtures = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures");
        let bytes = std::fs::read(fixtures.join("browse.json")).map_err(|e| e.to_string())?;
        let browse: PageValue<RowsValue> = serde_json::from_slice(&bytes).map_err(|e| e.to_string())?;
        state.page = Page::Browse {
            id: "FEmusic_moods_and_genres_category".into(),
            params: Some("p-chill".into()),
            title: "Chill".into(),
        };
        state.deep = 1;
        state.browse = Some(browse);
    } else if page == "playlist-online-fake" {
        let fixtures = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures");
        let bytes = std::fs::read(fixtures.join("online_playlist.json")).map_err(|e| e.to_string())?;
        let playlist: PageValue<OnlinePlaylistValue> =
            serde_json::from_slice(&bytes).map_err(|e| e.to_string())?;
        let title = playlist.value.as_ref().map_or_else(|| "Playlist".into(), |p| p.title.clone());
        state.page = Page::OnlinePlaylist { id: "PLother".into(), title };
        state.deep = 1;
        state.online_playlist = Some(playlist);
    } else if page == "playlist-spotify-fake" {
        let fixtures = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures");
        let bytes = std::fs::read(fixtures.join("spotify_playlist.json")).map_err(|e| e.to_string())?;
        let spotify: PageValue<SpotifyValue> = serde_json::from_slice(&bytes).map_err(|e| e.to_string())?;
        state.page = Page::SpotifyPlaylist { id: "SP1".into(), title: "Road trip".into() };
        state.deep = 1;
        state.spotify_playlist = Some(spotify);
    } else if page == "playlist-own-fake" {
        let fixtures = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures");
        let bytes = std::fs::read(fixtures.join("playlist.json")).map_err(|e| e.to_string())?;
        let local: LocalPlaylistValue = serde_json::from_slice(&bytes).map_err(|e| e.to_string())?;
        state.page = Page::Playlist { id: "LPseed1".into(), title: local.name.clone() };
        state.deep = 1;
        state.local_playlist = Some(local);
    } else if page == "album-fake" {
        let fixtures = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures");
        let bytes = std::fs::read(fixtures.join("album.json")).map_err(|e| e.to_string())?;
        let album: PageValue<AlbumValue> = serde_json::from_slice(&bytes).map_err(|e| e.to_string())?;
        let title = album.value.as_ref().map_or_else(|| "Album".into(), |a| a.title.clone());
        state.page = Page::Album { id: "MPREx".into(), title };
        state.deep = 1;
        state.album = Some(album);
    } else if page == "artist-fake" {
        let fixtures = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures");
        let bytes = std::fs::read(fixtures.join("artist.json")).map_err(|e| e.to_string())?;
        let artist: PageValue<ArtistValue> = serde_json::from_slice(&bytes).map_err(|e| e.to_string())?;
        let title = artist.value.as_ref().map_or_else(|| "Artist".into(), |a| a.title.clone());
        state.page = Page::Artist { id: "UCx".into(), title };
        state.deep = 1;
        state.artist = Some(artist);
    } else if page == "artist-items-fake" {
        let fixtures = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures");
        let bytes = std::fs::read(fixtures.join("artist_items.json")).map_err(|e| e.to_string())?;
        let items: PageValue<ItemsValue> = serde_json::from_slice(&bytes).map_err(|e| e.to_string())?;
        state.page = Page::ArtistItems { id: "VLall-songs".into(), params: None, title: "Top songs".into() };
        state.deep = 1;
        state.artist_items = Some(items);
    } else if matches!(page, "home-fake" | "quick-picks-list" | "quick-picks-cards" | "quick-picks-carousel")
    {
        let fixtures = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures");
        let bytes = std::fs::read(fixtures.join("home.json")).map_err(|e| e.to_string())?;
        let home: PageValue<HomeValue> = serde_json::from_slice(&bytes).map_err(|e| e.to_string())?;
        state.page = Page::Home;
        state.home = Some(home);
        state.quick_picks_mode = match page {
            "quick-picks-list" => crate::pages::home::QuickPicksMode::List,
            "quick-picks-cards" => crate::pages::home::QuickPicksMode::Card,
            _ => crate::pages::home::QuickPicksMode::Hero,
        };
    } else if page == "dislike" {
        let track = |id: &str, title: &str, artist: &str| Track {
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
        };
        let tracks = [
            track("m", "Morning Light", "Aster"),
            track("p", "Paper Boats", "Linden"),
            track("s", "Slow River", "Maren"),
        ];
        state.page = Page::Home;
        state.queue_open = true;
        std::rc::Rc::make_mut(&mut state.marks).disliked.insert("m".into());
        state.queue = Some(Rc::new(QueueValue {
            entries: tracks.iter().cloned().zip(0..).map(|(track, key)| QueueEntry { key, track }).collect(),
            current_index: 1,
            shuffled: false,
            repeat: RepeatMode::Off,
            has_next: true,
            has_previous: true,
        }));
        state.player = Some(PlayerValue {
            status: "playing".into(),
            shows_pause: true,
            track: Some(tracks[1].clone()),
            problem: None,
            volume: 1.0,
            speed: 1.0,
            liked: false,
            disliked: false,
            downloaded: false,
            sleep: SleepValue { mode: "off".into(), remaining_ms: None },
        });
        state.duration_ms = 200_000;
        state.notice = Some(NoticeValue {
            n: 1,
            code: "disliked_track".into(),
            args: Vec::new(),
            action: Some("undo".into()),
        });
    } else if page == "search-songs" {
        let fixtures = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures");
        let search_bytes = std::fs::read(fixtures.join("search.json")).map_err(|e| e.to_string())?;
        let mut search: PageValue<SearchValue> =
            serde_json::from_slice(&search_bytes).map_err(|e| e.to_string())?;
        if let Some(val) = &mut search.value {
            if let Some(first) = val.items.first_mut() {
                first.liked = true;
            }
            if let Some(second) = val.items.get_mut(1) {
                second.downloaded = true;
            }
            if let Some(third) = val.items.get_mut(2) {
                third.explicit = true;
                std::rc::Rc::make_mut(&mut state.marks)
                    .waiting
                    .insert(third.id.clone(), (yd_bridge::library::MarkState::Running, Some(45)));
            }
        }
        state.page = Page::Search;
        state.search_input = search.value.as_ref().map_or_else(String::new, |v| v.input.clone());
        state.search = Some(search);
    } else if page == "search-suggestions" {
        state.page = Page::Search;
        state.search_input = "glass".into();
        state.search = Some(PageValue {
            loading: false,
            failed: false,
            loading_more: false,
            value: Some(SearchValue {
                input: "glass".into(),
                input_revision: 1,
                query: String::new(),
                tab: "songs".into(),
                show_results: false,
                suggestions: vec![
                    "glass meadow".into(),
                    "glass animals".into(),
                    "glass river acoustic".into(),
                ],
                recent: vec!["paper boats".into()],
                items: Vec::new(),
                more_failed: false,
                has_more: false,
            }),
        });
    } else if page == "search-history" {
        state.page = Page::Search;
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
                suggestions: Vec::new(),
                recent: vec!["paper boats".into(), "made up".into(), "glass meadow".into()],
                items: Vec::new(),
                more_failed: false,
                has_more: false,
            }),
        });
    } else if page == "queue-900" {
        let song = |id: &str| Track {
            id: id.into(),
            title: format!("Song {id}"),
            artists: format!("Artist {id}"),
            thumbnail_url: None,
            duration_seconds: Some(200),
            explicit: false,
            artist_list: Vec::new(),
            album_id: None,
            album_name: None,
            is_video: false,
        };
        let entries: Vec<QueueEntry> = ["a", "b", "c", "d", "e"]
            .into_iter()
            .zip(1..)
            .map(|(id, key)| QueueEntry { key, track: song(id) })
            .collect();
        state.page = Page::Home;
        state.queue_open = true;
        state.player = Some(PlayerValue {
            status: "playing".into(),
            shows_pause: true,
            track: Some(entries[1].track.clone()),
            problem: None,
            volume: 1.0,
            speed: 1.0,
            liked: false,
            disliked: false,
            downloaded: false,
            sleep: SleepValue { mode: "off".into(), remaining_ms: None },
        });
        state.queue = Some(Rc::new(QueueValue {
            entries,
            current_index: 1,
            shuffled: false,
            repeat: RepeatMode::Off,
            has_next: true,
            has_previous: true,
        }));
        state.elapsed_ms = 70_000;
        state.duration_ms = 200_000;
    } else if page == "window-frame-queue" {
        state.page = Page::Home;
        state.queue_open = true;
    } else if matches!(page, "player-bar-900" | "player-speed-menu" | "player-sleep-menu") {
        let song = |id: &str| Track {
            id: id.into(),
            title: format!("Song {id}"),
            artists: format!("Artist {id}"),
            thumbnail_url: None,
            duration_seconds: Some(200),
            explicit: false,
            artist_list: Vec::new(),
            album_id: None,
            album_name: None,
            is_video: false,
        };
        let a = song("a");
        let b = song("b");
        state.queue = Some(Rc::new(QueueValue {
            entries: vec![QueueEntry { key: 1, track: a.clone() }, QueueEntry { key: 2, track: b }],
            current_index: 0,
            shuffled: false,
            repeat: RepeatMode::Off,
            has_next: true,
            has_previous: false,
        }));
        state.player = Some(PlayerValue {
            status: "playing".into(),
            shows_pause: true,
            track: Some(a),
            problem: None,
            volume: 1.0,
            speed: 1.5,
            liked: false,
            disliked: false,
            downloaded: false,
            sleep: SleepValue { mode: "song_end".into(), remaining_ms: None },
        });
        state.duration_ms = 200_000;
    } else {
        state.page = Page::Library;
        state.deep = 1;
    }
    if matches!(
        page,
        "full-player-1400"
            | "full-player-900"
            | "full-player-no-blur"
            | "lyrics-1400"
            | "lyrics-900"
            | "lyrics-japanese"
            | "lyrics-scrolled"
            | "lyrics-translated"
            | "karaoke-strip-900"
    ) {
        use yd_bridge::messages::TrackArtist;
        use yd_bridge::services::{LyricsLine, LyricsValue, LyricsWord};

        let sample_track = |id: &str, title: &str, artists: &str, dur: u32, pic: Option<String>| Track {
            id: id.into(),
            title: title.into(),
            artists: artists.into(),
            thumbnail_url: pic,
            duration_seconds: Some(dur),
            explicit: false,
            artist_list: vec![TrackArtist { id: Some("UC1".into()), name: artists.into() }],
            album_id: Some("MPRE1".into()),
            album_name: Some("Harbour Light".into()),
            is_video: false,
        };
        let cover = Some(format!("{PICTURE}1"));
        let current = sample_track("s1", "Midnight Lantern", "The Paper Boats", 214, cover);
        let q2 = sample_track("s2", "Quiet Pier", "The Paper Boats", 189, Some(format!("{PICTURE}2")));
        let q3 = sample_track("s3", "Morning Ferry", "Linden", 242, Some(format!("{PICTURE}3")));

        state.full_player_open = true;
        state.player_colors = Colors::DARK;
        state.elapsed_ms = if page == "karaoke-strip-900" { 7_500 } else { 42_000 };
        state.duration_ms = 214_000;
        state.player = Some(PlayerValue {
            status: "playing".into(),
            shows_pause: true,
            track: Some(current.clone()),
            problem: None,
            volume: 0.72,
            speed: 1.0,
            liked: true,
            disliked: false,
            downloaded: false,
            sleep: SleepValue { mode: "off".into(), remaining_ms: None },
        });
        std::rc::Rc::make_mut(&mut state.marks).liked.insert("s1".into());
        state.queue = Some(Rc::new(QueueValue {
            entries: vec![
                QueueEntry { key: 1, track: current },
                QueueEntry { key: 2, track: q2 },
                QueueEntry { key: 3, track: q3 },
            ],
            current_index: 0,
            shuffled: false,
            repeat: RepeatMode::Off,
            has_next: true,
            has_previous: false,
        }));
        state.player_pane = if page == "karaoke-strip-900" {
            crate::player::full::PlayerPane::Queue
        } else {
            crate::player::full::PlayerPane::Lyrics
        };
        state.lyrics_following = page != "lyrics-scrolled";
        state.karaoke_strip = true;

        let lyrics_lines = match page {
            "lyrics-japanese" => vec![
                LyricsLine {
                    time: 20_000,
                    text: "君の名前を呼んだ".into(),
                    duration: 15_000,
                    instrumental: false,
                    agent: None,
                    words: None,
                    translation: None,
                    romanized: Some("kimi no namae o yon da".into()),
                },
                LyricsLine {
                    time: 40_000,
                    text: "夜空に星が光る".into(),
                    duration: 15_000,
                    instrumental: false,
                    agent: None,
                    words: None,
                    translation: None,
                    romanized: Some("yozora ni hoshi ga hikaru".into()),
                },
                LyricsLine {
                    time: 60_000,
                    text: "忘れないで".into(),
                    duration: 15_000,
                    instrumental: false,
                    agent: None,
                    words: None,
                    translation: None,
                    romanized: Some("wasure nai de".into()),
                },
            ],
            "lyrics-translated" => vec![
                LyricsLine {
                    time: 20_000,
                    text: "Lanterns drift across the bay".into(),
                    duration: 15_000,
                    instrumental: false,
                    agent: None,
                    words: None,
                    translation: Some("Laternen treiben ueber die Bucht".into()),
                    romanized: None,
                },
                LyricsLine {
                    time: 40_000,
                    text: "Silver water holds the night".into(),
                    duration: 15_000,
                    instrumental: false,
                    agent: None,
                    words: None,
                    translation: Some("Silbernes Wasser haelt die Nacht".into()),
                    romanized: None,
                },
                LyricsLine {
                    time: 60_000,
                    text: "Wait until the harbour wakes".into(),
                    duration: 15_000,
                    instrumental: false,
                    agent: None,
                    words: None,
                    translation: Some("Warte bis der Hafen erwacht".into()),
                    romanized: None,
                },
            ],
            "karaoke-strip-900" => vec![
                LyricsLine {
                    time: 7_000,
                    text: "Second line follows".into(),
                    duration: 3_000,
                    instrumental: false,
                    agent: None,
                    words: Some(vec![
                        LyricsWord { text: "Second ".into(), start: 7.0, end: 7.4, background: false },
                        LyricsWord { text: "line ".into(), start: 7.4, end: 7.8, background: false },
                        LyricsWord { text: "follows".into(), start: 7.8, end: 8.5, background: false },
                    ]),
                    translation: None,
                    romanized: None,
                },
                LyricsLine {
                    time: 10_000,
                    text: "And a third one".into(),
                    duration: 3_000,
                    instrumental: false,
                    agent: None,
                    words: None,
                    translation: None,
                    romanized: None,
                },
            ],
            _ => vec![
                LyricsLine {
                    time: 10_000,
                    text: "Soft wind over quiet water".into(),
                    duration: 15_000,
                    instrumental: false,
                    agent: None,
                    words: None,
                    translation: None,
                    romanized: None,
                },
                LyricsLine {
                    time: 25_000,
                    text: "Every window glows in amber".into(),
                    duration: 15_000,
                    instrumental: false,
                    agent: None,
                    words: None,
                    translation: None,
                    romanized: None,
                },
                LyricsLine {
                    time: 40_000,
                    text: "Walking home beneath the harbour lights".into(),
                    duration: 15_000,
                    instrumental: false,
                    agent: None,
                    words: None,
                    translation: None,
                    romanized: None,
                },
                LyricsLine {
                    time: 58_000,
                    text: "Keeping time with distant bells".into(),
                    duration: 15_000,
                    instrumental: false,
                    agent: None,
                    words: None,
                    translation: None,
                    romanized: None,
                },
                LyricsLine {
                    time: 75_000,
                    text: String::new(),
                    duration: 10_000,
                    instrumental: true,
                    agent: None,
                    words: None,
                    translation: None,
                    romanized: None,
                },
                LyricsLine {
                    time: 90_000,
                    text: "Morning comes across the quiet pier".into(),
                    duration: 15_000,
                    instrumental: false,
                    agent: None,
                    words: None,
                    translation: None,
                    romanized: None,
                },
            ],
        };
        state.lyrics = Some(LyricsValue {
            id: "s1".into(),
            state: "found".into(),
            synced: true,
            translating: if page == "lyrics-translated" { "done" } else { "off" }.into(),
            lines: lyrics_lines,
        });
    }
    if matches!(
        page,
        "settings-900"
            | "settings-appearance"
            | "settings-content"
            | "settings-player"
            | "settings-storage"
            | "settings-po-token"
            | "account-signed-out"
            | "account-signed-in"
            | "account-two"
            | "account-synced"
            | "account-choose-playlists"
            | "spotify-signed-out"
            | "spotify-signed-in"
            | "spotify-playlists"
            | "spotify-playlists-failed"
            | "playlist-copy-choose"
            | "playlist-copy-report"
            | "settings-about-900"
            | "setup-welcome"
            | "setup-theme"
            | "setup-sign-in"
            | "lyrics-settings"
            | "language-arabic"
            | "language-chinese"
    ) {
        use serde_json::json;
        state.page = Page::Settings;
        state.deep = 1;
        state.settings_loaded = true;
        state.settings_values.insert("darkMode".into(), json!("AUTO"));
        state.settings_values.insert("pureBlack".into(), json!(false));
        state.settings_values.insert("dynamicTheme".into(), json!(true));
        state.settings_values.insert("disableBlur".into(), json!(false));
        state.settings_values.insert("quickPicksDisplayMode".into(), json!("HERO"));
        state.settings_values.insert("disableAnimations".into(), json!(false));
        match page {
            "settings-900" => {
                state.settings_page = crate::settings::SettingsPage::Network;
                state.settings_values.insert("proxyEnabled".into(), json!(true));
                state.settings_values.insert("proxyType".into(), json!("SOCKS"));
                state.settings_values.insert("proxyHost".into(), json!("10.0.0.1"));
                state.settings_values.insert("proxyPort".into(), json!(1080));
                state.settings_values.insert("proxyUsername".into(), json!(""));
                state.settings_secrets_set.insert("proxyPassword".into(), true);
                state.settings_values.insert("enableDnsOverHttps".into(), json!(true));
                state.settings_values.insert("dnsOverHttpsProvider".into(), json!("Quad9"));
                state.settings_values.insert("customDnsUrl".into(), json!(""));
                state.settings_ui.network.sync_from_settings(&state.settings_values);
                state.settings_ui.network.just_saved = true;
                scroll_offset = Some(130.0);
            }
            "settings-storage" => {
                state.settings_page = crate::settings::SettingsPage::Storage;
                state.show_storage_downloads = false;
                state.settings_values.insert("maxImageCacheSize".into(), json!(512));
                state.storage = Some(yd_bridge::services::StorageValue {
                    data_folder: r"C:\Users\example\AppData\Local\Temp\yuma-test".into(),
                    picture_bytes: 3 * 1024 * 1024,
                    picture_limit: 256 * 1024 * 1024,
                    download_bytes: 0,
                    free_bytes: 50_i64 * 1024 * 1024 * 1024,
                });
            }
            "settings-po-token"
            | "account-signed-out"
            | "account-signed-in"
            | "account-two"
            | "account-synced"
            | "account-choose-playlists" => {
                use std::collections::BTreeMap;
                use yd_bridge::services::{AccountRow, AccountsValue, SyncPlaylistRow, SyncValue};

                state.settings_page = crate::settings::SettingsPage::Accounts;
                let po_on = page == "settings-po-token";
                state.settings_values.insert("webClientPoTokenEnabled".into(), json!(po_on));
                state.settings_values.insert("useVisitorData".into(), json!(po_on));

                let first = AccountRow {
                    id: "acc1".into(),
                    name: "Test Listener".into(),
                    email: Some("listener@example.com".into()),
                    handle: Some("@listener".into()),
                    picture: None,
                    active: page != "account-two",
                    sync: matches!(page, "account-synced" | "account-choose-playlists"),
                    playlists: vec!["PLroad".into()],
                    browser: false,
                };
                let second = AccountRow {
                    id: "acc2".into(),
                    name: "Second Listener".into(),
                    email: Some("second@example.com".into()),
                    handle: Some("@second".into()),
                    picture: None,
                    active: true,
                    sync: false,
                    playlists: Vec::new(),
                    browser: true,
                };
                state.accounts = Some(match page {
                    "account-signed-out" | "settings-po-token" => {
                        AccountsValue { state: "signed_out".into(), id: None, accounts: Vec::new() }
                    }
                    "account-two" => AccountsValue {
                        state: "signed_in".into(),
                        id: Some("acc2".into()),
                        accounts: vec![second, first],
                    },
                    _ => AccountsValue {
                        state: "signed_in".into(),
                        id: Some("acc1".into()),
                        accounts: vec![first],
                    },
                });
                if matches!(page, "account-synced" | "account-choose-playlists") {
                    let mut counts = BTreeMap::new();
                    counts.insert("LIKED_SONGS".into(), 2);
                    counts.insert("LIBRARY_SONGS".into(), 0);
                    counts.insert("ALBUMS".into(), 0);
                    counts.insert("ARTISTS".into(), 0);
                    counts.insert("PLAYLISTS".into(), 1);
                    state.sync = Some(SyncValue {
                        state: "done".into(),
                        part: None,
                        counts,
                        failed: Vec::new(),
                        skipped: 0,
                        playlists: vec![SyncPlaylistRow {
                            browse_id: "PLroad".into(),
                            name: "Playlist PLroad".into(),
                        }],
                    });
                }
                if page == "account-choose-playlists" {
                    let id = state.overlays.open_dialog(());
                    state.dialog = Some((
                        id,
                        crate::pages::menus::DialogState::ChooseSyncPlaylists {
                            account_id: "acc1".into(),
                            ticked: vec!["PLroad".into()],
                        },
                    ));
                }
            }
            "spotify-signed-out"
            | "spotify-signed-in"
            | "spotify-playlists"
            | "spotify-playlists-failed"
            | "playlist-copy-choose"
            | "playlist-copy-report" => {
                use yd_bridge::services::{
                    AccountsValue, CopyFailureRow, CopyValue, SpotifyList, SpotifyValue as SpAccount,
                };

                state.settings_page = crate::settings::SettingsPage::Integrations;
                state.show_scrobbling = false;
                if page == "spotify-signed-out" {
                    state.spotify = Some(SpAccount {
                        state: "signed_out".into(),
                        name: None,
                        picture: None,
                        browser: false,
                    });
                } else {
                    state.spotify = Some(SpAccount {
                        state: "signed_in".into(),
                        name: Some("Spotify Listener".into()),
                        picture: None,
                        browser: false,
                    });
                }
                match page {
                    "spotify-playlists" => {
                        state.spotify_lists = crate::pages::library::SpotifyListsState::Ready(vec![
                            SpotifyList {
                                id: "pl1".into(),
                                name: "Morning Coffee".into(),
                                owner: Some("Spotify Listener".into()),
                                songs: Some(12),
                                picture: None,
                            },
                            SpotifyList {
                                id: "pl2".into(),
                                name: "Night Drive".into(),
                                owner: Some("Friend".into()),
                                songs: Some(45),
                                picture: None,
                            },
                        ]);
                        let id = state.overlays.open_dialog(());
                        state.dialog = Some((id, crate::pages::menus::DialogState::SpotifyPlaylists));
                    }
                    "spotify-playlists-failed" => {
                        state.spotify_lists = crate::pages::library::SpotifyListsState::Failed;
                        let id = state.overlays.open_dialog(());
                        state.dialog = Some((id, crate::pages::menus::DialogState::SpotifyPlaylists));
                    }
                    "playlist-copy-choose" => {
                        state.accounts = Some(AccountsValue {
                            state: "signed_out".into(),
                            id: None,
                            accounts: Vec::new(),
                        });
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
                        let id = state.overlays.open_dialog(());
                        state.dialog = Some((
                            id,
                            crate::pages::menus::DialogState::PlaylistCopy {
                                playlist_id: "pl1".into(),
                                name: "Morning Coffee".into(),
                                picture: None,
                            },
                        ));
                    }
                    "playlist-copy-report" => {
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
                        let id = state.overlays.open_dialog(());
                        state.dialog = Some((
                            id,
                            crate::pages::menus::DialogState::PlaylistCopy {
                                playlist_id: "pl1".into(),
                                name: "Morning Coffee".into(),
                                picture: None,
                            },
                        ));
                    }
                    _ => {}
                }
            }
            "settings-about-900" => {
                state.settings_page = crate::settings::SettingsPage::About;
                state.about_version = None;
                state.show_update_settings = false;
            }
            "setup-welcome" => {
                state.setup_open = true;
                state.setup_step = 0;
                state.settings_values.insert("appLanguage".into(), json!("SYSTEM_DEFAULT"));
            }
            "setup-theme" => {
                state.setup_open = true;
                state.setup_step = 1;
                state.settings_values.insert("darkMode".into(), json!("OFF"));
                state.settings_values.insert("pureBlack".into(), json!(false));
                state.settings_values.insert("dynamicTheme".into(), json!(true));
            }
            "setup-sign-in" => {
                state.setup_open = true;
                state.setup_step = 2;
                state.accounts = Some(yd_bridge::services::AccountsValue {
                    state: "signed_out".into(),
                    id: None,
                    accounts: Vec::new(),
                });
            }
            "settings-appearance" => {
                state.settings_page = crate::settings::SettingsPage::Appearance;
                state.settings_values.insert("appLanguage".into(), json!("SYSTEM_DEFAULT"));
                state.settings_values.insert("blurRadius".into(), json!(40.0));
            }
            "settings-content" => {
                state.settings_page = crate::settings::SettingsPage::Content;
                state.settings_values.insert("contentLanguage".into(), json!("ja"));
                state.settings_values.insert("contentCountry".into(), json!("MY"));
                state.settings_values.insert("hideExplicit".into(), json!(false));
                state.settings_values.insert("hideVideo".into(), json!(false));
            }
            "settings-player" => {
                state.settings_page = crate::settings::SettingsPage::Player;
                state.settings_values.insert("audioQuality".into(), json!("AUTO"));
                state.settings_values.insert("networkMetered".into(), json!(false));
                state.settings_values.insert("audioNormalization".into(), json!(true));
                state.settings_values.insert("skipSilence".into(), json!(false));
                state.settings_values.insert("desktopCrossfadeSeconds".into(), json!(0));
                state.settings_values.insert("autoLoadMore".into(), json!(true));
                state.settings_values.insert("autoSkipNextOnError".into(), json!(true));
                state.settings_values.insert("persistentQueue".into(), json!(true));
                state.settings_values.insert("sponsorBlockEnabled".into(), json!(true));
                state.settings_values.insert("sponsorBlockCategories".into(), json!(["intro"]));
                state.settings_values.insert("sponsorBlockApiUrl".into(), json!("https://sponsor.ajay.app"));
                scroll_offset = Some(380.0);
            }
            "lyrics-settings" => {
                state.settings_page = crate::settings::SettingsPage::Lyrics;
                state.settings_values.insert("karaokeStrip".into(), json!(true));
                state.settings_values.insert(
                    "lyricsProviderOrder".into(),
                    json!("BETTER_LYRICS,YOULY_PLUS,KUGOU,LRCLIB,SIMPMUSIC,UNISON"),
                );
                state.settings_values.insert("enableBetterLyrics".into(), json!(true));
                state.settings_values.insert("enableYouLyPlusLyrics".into(), json!(true));
                state.settings_values.insert("enableKugou".into(), json!(false));
                state.settings_values.insert("enableLrclib".into(), json!(true));
                state.settings_values.insert("enableSimpMusicLyrics".into(), json!(true));
                state.settings_values.insert("enableUnisonLyrics".into(), json!(true));
                state.settings_values.insert("lyricsRomanizeJapanese".into(), json!(true));
                state.settings_values.insert("lyricsRomanizeKorean".into(), json!(true));
                state.settings_values.insert("lyricsRomanizeChinese".into(), json!(true));
                state.settings_values.insert("lyricsRomanizeHindi".into(), json!(true));
                state.settings_values.insert("lyricsRomanizeOtherLanguages".into(), json!(true));
                state.settings_values.insert("translateLyrics".into(), json!(false));
                state.settings_values.insert("preload_queue_lyrics_enabled".into(), json!(true));
                state.settings_values.insert("queue_lyrics_preload_count".into(), json!(3));
            }
            "language-arabic" => {
                state.settings_page = crate::settings::SettingsPage::Appearance;
                state.settings_values.insert("appLanguage".into(), json!("ar"));
                state.settings_values.insert("blurRadius".into(), json!(24.0));
            }
            "language-chinese" => {
                state.settings_page = crate::settings::SettingsPage::Appearance;
                state.settings_values.insert("appLanguage".into(), json!("zh-CN"));
                state.settings_values.insert("blurRadius".into(), json!(24.0));
            }
            _ => {}
        }
    }
    // Not in the old pictures: the song list and the queue, with the made-up library.
    if page == "shell-list" {
        let path = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures/library_songs.json");
        let read = std::fs::read(path).map_err(|e| e.to_string())?;
        let songs: yd_bridge::library::SongsValue =
            serde_json::from_slice(&read).map_err(|e| e.to_string())?;
        state.songs = Rc::new(songs.songs);
        state.library_songs_loaded = true;
        state.queue_open = true;
        state.queue = Some(Rc::new(QueueValue {
            entries: state
                .songs
                .iter()
                .cloned()
                .zip(0..)
                .map(|(track, key)| QueueEntry { key, track })
                .collect(),
            current_index: 0,
            shuffled: true,
            repeat: RepeatMode::All,
            has_next: true,
            has_previous: false,
        }));
        state.last = state.songs.first().cloned();
    }
    let mut hosts: [Host<Act>; shell::AREAS] = Default::default();
    shell::update(&mut hosts, &state, &cx, &mut Measurer { toolkit: &toolkit, right_to_left });
    if matches!(page, "player-speed-menu" | "player-sleep-menu") {
        let key = if page == "player-speed-menu" { "speed" } else { "sleep" };
        if let Some(id) = hosts[shell::PLAYER_BAR].find(key)
            && let Some(rect) = hosts[shell::PLAYER_BAR].placed().and_then(|p| p.find(id)).map(|p| p.rect)
        {
            let entries = if page == "player-speed-menu" {
                crate::player::menus::speed_menu_entries(1.5, &state.texts)
            } else {
                let counting = SleepValue { mode: "counting".into(), remaining_ms: Some(900_000) };
                crate::player::menus::sleep_menu_entries(Some(&counting), &state.texts)
            };
            state.overlays.open_menu(rect, yd_ui::popup::Side::Above { gap: 4.0 }, entries);
            hosts[shell::POPUPS].invalidate();
            shell::update(&mut hosts, &state, &cx, &mut Measurer { toolkit: &toolkit, right_to_left });
        }
    }
    if crate::pages::items::sync_shelf_scroll(&hosts[shell::PAGE], &mut state) {
        hosts[shell::PAGE].invalidate();
        shell::update(&mut hosts, &state, &cx, &mut Measurer { toolkit: &toolkit, right_to_left });
    }
    if let Some(offset) = scroll_offset {
        let key = if state.page == Page::Settings {
            yd_ui::node::Key::from(format!("settings-list-{}", state.settings_page.key()))
        } else {
            yd_ui::node::Key::from(shell::list_key(&state.page))
        };
        if let Some(id) = hosts[shell::PAGE].find(key) {
            hosts[shell::PAGE].scroll_to(id, offset);
            shell::update(&mut hosts, &state, &cx, &mut Measurer { toolkit: &toolkit, right_to_left });
        }
    }
    let mut pictures = Pictures::new(|| {});
    let mut backdrop = Backdrop::default();
    let picture = draw_picture(
        &toolkit,
        options.size.width,
        options.size.height,
        options.scale,
        options.software,
        |canvas| {
            canvas.right_to_left = right_to_left;
            let glass = !options.software && page != "full-player-no-blur";
            let now = Instant::now();
            let passes = if state.full_player_open { 2 } else { 1 };
            for _ in 0..passes {
                shell::paint(
                    canvas,
                    &hosts,
                    &state,
                    options.size,
                    glass,
                    false,
                    now,
                    false,
                    &mut pictures,
                    &mut backdrop,
                    None,
                );
                if state.full_player_open {
                    answer(&mut pictures);
                }
            }
        },
    )
    .map_err(failed)?;
    png::save(&picture, file).map_err(failed)
}

/// Standalone About view for `about-credits` and `about-licence` (matches `AboutSettingsTest`).
fn take_about_standalone(options: &Options, page: &str, file: &Path) -> Result<(), String> {
    struct AboutArea<'a> {
        state: &'a State,
        licence: bool,
    }
    impl yd_ui::area::Area for AboutArea<'_> {
        type Action = crate::shell::Act;
        fn build(&self, _cx: &BuildCx) -> yd_ui::node::Node<Self::Action> {
            let colors = &self.state.colors;
            let mut layers = vec![
                yd_ui::node::Node::column(crate::settings::about::build_about(self.state))
                    .padding(24.0)
                    .background(colors.surface)
                    .fill_width()
                    .fill_height(),
            ];
            if self.licence {
                layers.push(crate::pages::menus::dialog_overlay(
                    &crate::pages::menus::DialogState::Licence,
                    self.state,
                ));
            }
            yd_ui::node::Node::stack(layers).fill_width().fill_height()
        }
    }

    let failed = |error: yd_ui::Error| format!("{page}: {error}");
    let toolkit = Toolkit::new().map_err(failed)?;
    let texts = Texts::of(&options.language);
    toolkit.set_language(texts.language(), texts.region());
    let right_to_left = texts.right_to_left();
    let colors = match options.theme.as_str() {
        "light" => Colors::LIGHT,
        _ => Colors::DARK,
    };
    let mut state = State::new(texts, colors);
    state.settings_loaded = true;
    state.about_version = Some("9.8.7".into());
    state.show_update_settings = false;

    let area = AboutArea { state: &state, licence: page == "about-licence" };
    let cx = BuildCx {
        window: options.size,
        scale: options.scale,
        right_to_left,
        colors: state.colors,
        animations: false,
        software: options.software,
    };
    let mut host = Host::new();
    let mut measurer = Measurer { toolkit: &toolkit, right_to_left };
    host.update(&area, &cx, Rect::new(0.0, 0.0, options.size.width, options.size.height), &mut measurer);

    let mut pictures = Pictures::new(|| {});
    let picture = draw_picture(
        &toolkit,
        options.size.width,
        options.size.height,
        options.scale,
        options.software,
        |canvas| {
            canvas.right_to_left = right_to_left;
            canvas.clear(colors.surface);
            if let (Some(tree), Some(placed)) = (host.tree(), host.placed()) {
                let mut live = Live {
                    now: Instant::now(),
                    animations: false,
                    pictures: Some(&mut pictures),
                    ring: colors.primary,
                    ..Live::still()
                };
                paint_live(canvas, tree, placed, &mut live, &mut |_, _, _| {});
            }
        },
    )
    .map_err(failed)?;
    png::save(&picture, file).map_err(failed)
}

/// What the brain would do: a made-up picture for each cover the gallery asks for.
fn answer(pictures: &mut Pictures) {
    let fixtures = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures/covers");
    for out in pictures.take_out() {
        if let Out::Ask { req, url, .. } = out {
            let number = url.strip_prefix(PICTURE).and_then(|number| number.parse::<u32>().ok());
            let path = number.map(|number| fixtures.join(format!("c{number:02}.png")));
            pictures.answered(req, path.as_deref().and_then(Path::to_str));
        }
    }
    // A cover that does not arrive keeps its placeholder.
    pictures.wait(Duration::from_secs(5));
    pictures.collect();
}

#[cfg(test)]
mod tests {
    use super::*;

    fn read(line: &str) -> Result<Options, String> {
        Options::read(line.split_whitespace().map(str::to_owned))
    }

    #[test]
    fn the_options_of_compare_ps1_are_read() {
        let options = read(
            "--data d --fixtures f --size 1000x700 --scale 1.5 --theme light --language ar \
             --shot gallery=a.png --shot home-fake=b.png",
        )
        .expect("options");
        assert_eq!(options.size, Size { width: 1000.0, height: 700.0 });
        assert_eq!((options.scale, options.theme.as_str(), options.language.as_str()), (1.5, "light", "ar"));
        assert_eq!(options.shots.len(), 2);
        assert_eq!(options.shots[1], ("home-fake".to_owned(), PathBuf::from("b.png")));
    }

    #[test]
    fn broken_values_are_refused() {
        for line in ["--size 12", "--size 0x9", "--scale 9", "--shot gallery", "--theme"] {
            assert!(read(line).is_err(), "{line}");
        }
    }

    #[test]
    fn a_page_that_cannot_be_drawn_yet_writes_nothing() {
        let file = std::env::temp_dir().join("yd-no-such-page.png");
        let _ = std::fs::remove_file(&file);
        take(&read("").expect("options"), "no-such-page-yet", &file).expect("no error");
        assert!(!file.exists());
    }
}
