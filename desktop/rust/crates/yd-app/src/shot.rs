// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! The test options that draw a page into a file without a window (plan 5.3). The drawing code
//! is the one of the window.

use std::path::{Path, PathBuf};
use std::rc::Rc;
use std::time::{Duration, Instant};

use yd_bridge::messages::{PlayerValue, QueueEntry, QueueValue, RepeatMode, SleepValue, Track};
use yd_ui::area::{BuildCx, Host};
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
    if matches!(page, "shell-900" | "shell-1400" | "player-bar-900" | "shell-list") {
        return take_shell(options, page, file);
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
    if page == "player-bar-900" {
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
        state.player = Some(PlayerValue {
            status: "playing".into(),
            shows_pause: true,
            track: Some(song("a")),
            problem: None,
            volume: 1.0,
            speed: 1.0,
            liked: false,
            disliked: false,
            downloaded: false,
            sleep: SleepValue { mode: "off".into(), remaining_ms: None },
        });
        state.duration_ms = 200_000;
    } else {
        state.page = Page::Library;
        state.deep = 1;
    }
    // Not in the old pictures: the song list and the queue, with the made-up library.
    if page == "shell-list" {
        let path = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures/library_songs.json");
        let read = std::fs::read(path).map_err(|e| e.to_string())?;
        let songs: yd_bridge::library::SongsValue =
            serde_json::from_slice(&read).map_err(|e| e.to_string())?;
        state.songs = Rc::new(songs.songs);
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
    let mut pictures = Pictures::new(|| {});
    let picture = draw_picture(
        &toolkit,
        options.size.width,
        options.size.height,
        options.scale,
        options.software,
        |canvas| {
            canvas.right_to_left = right_to_left;
            let glass = !options.software;
            let now = Instant::now();
            shell::paint(canvas, &hosts, &state, options.size, glass, false, now, false, &mut pictures, None);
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
        take(&read("").expect("options"), "home-fake", &file).expect("no error");
        assert!(!file.exists());
    }
}
