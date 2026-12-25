// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! The icons of `composeResources/drawable`, turned into drawing steps by `build.rs`.

use crate::path::Op;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub enum Cap {
    Butt,
    Round,
    Square,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub enum Join {
    Miter,
    Round,
    Bevel,
}

/// A line along a path, as wide as `width` in the units of the icon's viewport.
#[derive(Clone, Copy, Debug)]
pub struct Stroke {
    pub width: f32,
    pub alpha: f32,
    pub cap: Cap,
    pub join: Join,
}

#[derive(Debug)]
pub struct Part {
    pub ops: &'static [Op],
    pub even_odd: bool,
    /// How solid the inside is; `None`: not filled.
    pub fill: Option<f32>,
    pub stroke: Option<Stroke>,
}

#[derive(Debug)]
pub struct IconData {
    pub name: &'static str,
    /// The size in DIP when nothing else is asked for.
    pub width: f32,
    pub height: f32,
    pub view_width: f32,
    pub view_height: f32,
    /// Drawn mirrored in right-to-left languages.
    pub mirrored: bool,
    pub parts: &'static [Part],
}

include!(concat!(env!("OUT_DIR"), "/icons.rs"));

impl IconId {
    pub fn data(self) -> &'static IconData {
        &ICONS[self as usize]
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_table_is_in_the_order_of_the_names() {
        assert_eq!(IconId::ALL.len(), 64);
        assert_eq!(IconId::Add.data().name, "add");
        assert_eq!(IconId::VolumeUp.data().name, "volume_up");
        assert_eq!(IconId::IcHomeOutline.data().name, "ic_home_outline");
        for (index, icon) in IconId::ALL.iter().enumerate() {
            assert_eq!(*icon as usize, index);
        }
    }

    #[test]
    fn every_icon_has_something_solid_inside_its_viewport() {
        for icon in IconId::ALL {
            let data = icon.data();
            assert!(data.width > 0.0 && data.height > 0.0, "{}", data.name);
            assert!(
                data.parts.iter().any(|part| part.fill.is_some() || part.stroke.is_some()),
                "{}",
                data.name
            );
            for part in data.parts {
                assert!(matches!(part.ops.first(), Some(Op::Move(..))), "{}", data.name);
                for op in part.ops {
                    let end = match *op {
                        Op::Move(x, y) | Op::Line(x, y) | Op::Arc { x, y, .. } => (x, y),
                        Op::Cubic([.., x, y]) | Op::Quad([.., x, y]) => (x, y),
                        Op::Close => continue,
                    };
                    // A point far outside says a relative command was read as absolute.
                    let inside = |value: f32, size: f32| (-0.1 * size..=1.1 * size).contains(&value);
                    assert!(
                        inside(end.0, data.view_width) && inside(end.1, data.view_height),
                        "{}: {end:?}",
                        data.name
                    );
                }
            }
        }
    }
}
