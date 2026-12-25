// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from themeSeed in Main.kt and artworkThemeColor in ui/yds/ArtworkColors.kt.

//! The colour of the cover playing, which the brain is told with `seed`. Whether the theme takes
//! it is the brain's business (the "dynamic theme" setting).

use std::rc::Rc;

use yd_ui::palette::seed_text;
use yd_ui::pictures::Pictures;

/// What to send: the `color` of `seed`, none for "no cover".
pub type Send = Option<String>;

#[derive(Default)]
pub struct Seed {
    /// The cover of the song playing.
    cover: Option<Rc<str>>,
}

impl Seed {
    /// The song playing has this cover, or none. Gives what to send at once.
    pub fn cover(&mut self, url: Option<&str>, pictures: &mut Pictures) -> Option<Send> {
        let url = url.filter(|url| !url.trim().is_empty());
        if self.cover.as_deref() == url {
            return None;
        }
        self.cover = url.map(Rc::from);
        match &self.cover {
            Some(url) => {
                pictures.ask_colour(url.clone());
                None
            }
            None => Some(None),
        }
    }

    /// A colour has been worked out (`Pictures::take_colours`). A cover that could not be read
    /// gives none, and the colour of before stays.
    pub fn colour(&self, url: &str, rgb: u32) -> Option<Send> {
        (self.cover.as_deref() == Some(url)).then(|| Some(seed_text(rgb)))
    }
}

#[cfg(test)]
mod tests {
    use yd_ui::pictures::Out;

    use super::*;

    #[test]
    fn the_colour_of_the_current_cover_is_sent_and_no_other() {
        let mut pictures = Pictures::new(|| {});
        let mut seed = Seed::default();
        // Nothing playing at the start: the brain has no cover either.
        assert_eq!(seed.cover(None, &mut pictures), None);

        assert_eq!(seed.cover(Some("a"), &mut pictures), None);
        assert!(matches!(pictures.take_out()[..], [Out::Ask { .. }]));
        assert_eq!(seed.cover(Some("a"), &mut pictures), None);
        assert!(pictures.take_out().is_empty(), "asked once");

        seed.cover(Some("b"), &mut pictures);
        assert_eq!(seed.colour("a", 0x0010_2030), None, "the song has changed");
        assert_eq!(seed.colour("b", 0x0010_2030), Some(Some("#FF102030".to_owned())));

        assert_eq!(seed.cover(Some(" "), &mut pictures), Some(None), "no cover: the usual colour");
    }
}
