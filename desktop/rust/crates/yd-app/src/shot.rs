// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! The test options that draw a page into a file without a window (plan 5.3). The drawing code
//! is the one of the window.

use std::path::{Path, PathBuf};

use yd_ui::area::{BuildCx, Host};
use yd_ui::geometry::{Rect, Size};
use yd_ui::gpu::draw_picture;
use yd_ui::paint::paint;
use yd_ui::png;
use yd_ui::text::Measurer;
use yd_ui::theme::{Color, Colors};
use yd_ui::toolkit::Toolkit;

use crate::gallery::{Gallery, draw_custom};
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
    let picture = draw_picture(
        &toolkit,
        options.size.width,
        options.size.height,
        options.scale,
        options.software,
        |canvas| {
            canvas.right_to_left = right_to_left;
            canvas.clear(cx.colors.background);
            let wave = cx.colors.primary;
            paint(canvas, tree, placed, &mut |canvas, id, rect| draw_custom(canvas, id, rect, wave));
        },
    )
    .map_err(failed)?;
    png::save(&picture, file).map_err(failed)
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
