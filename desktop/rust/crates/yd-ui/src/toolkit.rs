// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// The font rules are rebuilt from ui/theme/Type.kt.

//! What drawing needs and what survives a lost graphics device: the Direct2D and DirectWrite
//! factories, the fonts and the shapes of the icons. One for the UI thread.

use std::cell::RefCell;
use std::collections::HashMap;

use windows::Foundation::Numerics::Vector2;
use windows::Win32::Graphics::Direct2D::Common::*;
use windows::Win32::Graphics::Direct2D::*;
use windows::Win32::Graphics::DirectWrite::*;
use windows::core::{HSTRING, Interface, Result};

use crate::icons::{Cap, IconId, Join, Part};
use crate::path::Op;
use crate::text::Kept;

/// The app's font. It has one weight (regular); Windows thickens it for bold text.
static POPPINS: &[u8] = include_bytes!("../../../../app/src/main/composeResources/font/poppins.ttf");

/// The Windows font for languages Poppins has no letters for and that need one font per language.
/// The language and region of the app's text, as in `zh` and `TW`.
pub fn windows_font_for(language: &str, region: &str) -> Option<&'static str> {
    match language {
        "zh" if matches!(region, "TW" | "HK" | "MO") => Some("Microsoft JhengHei UI"),
        "zh" => Some("Microsoft YaHei UI"),
        "ja" => Some("Yu Gothic UI"),
        "ko" => Some("Malgun Gothic"),
        _ => None,
    }
}

struct Writing {
    /// `None`: Poppins. Otherwise a font of Windows.
    family: Option<&'static str>,
    locale: HSTRING,
}

pub struct Toolkit {
    pub(crate) drawing: ID2D1Factory1,
    pub(crate) write: IDWriteFactory5,
    poppins: IDWriteFontCollection1,
    loader: IDWriteInMemoryFontFileLoader,
    writing: RefCell<Writing>,
    icons: RefCell<HashMap<IconId, Vec<ID2D1PathGeometry>>>,
    strokes: RefCell<HashMap<(Cap, Join), ID2D1StrokeStyle>>,
    /// Texts laid out before.
    pub(crate) kept: RefCell<Kept>,
}

impl Toolkit {
    pub fn new() -> Result<Self> {
        // SAFETY: plain factory calls; the font bytes are static, so they outlive the loader.
        unsafe {
            let drawing: ID2D1Factory1 = D2D1CreateFactory(D2D1_FACTORY_TYPE_SINGLE_THREADED, None)?;
            let write: IDWriteFactory5 = DWriteCreateFactory(DWRITE_FACTORY_TYPE_SHARED)?;
            let loader = write.CreateInMemoryFontFileLoader()?;
            write.RegisterFontFileLoader(&loader)?;
            let file = loader.CreateInMemoryFontFileReference(
                &write,
                POPPINS.as_ptr().cast(),
                POPPINS.len() as u32,
                None,
            )?;
            let builder: IDWriteFontSetBuilder1 = write.CreateFontSetBuilder()?.cast()?;
            builder.AddFontFile(&file)?;
            let poppins = write.CreateFontCollectionFromFontSet(&builder.CreateFontSet()?)?;
            Ok(Self {
                drawing,
                write,
                poppins,
                loader,
                writing: RefCell::new(Writing { family: None, locale: HSTRING::from("en") }),
                icons: RefCell::default(),
                strokes: RefCell::default(),
                kept: RefCell::default(),
            })
        }
    }

    /// The language the texts are written in from now on: it chooses the font and, for the
    /// letters a font does not have, which of Windows' fonts steps in.
    pub fn set_language(&self, language: &str, region: &str) {
        let locale = if region.is_empty() { language.to_owned() } else { format!("{language}-{region}") };
        *self.writing.borrow_mut() =
            Writing { family: windows_font_for(language, region), locale: HSTRING::from(locale) };
        self.kept.borrow_mut().clear();
    }

    /// `other`: written in this language (and region) instead of the app's.
    pub(crate) fn text_format(
        &self,
        size: f32,
        weight: u16,
        other: Option<(&str, &str)>,
    ) -> Result<IDWriteTextFormat> {
        let writing = self.writing.borrow();
        let (family, locale) = match other {
            Some((language, region)) => (
                windows_font_for(language, region),
                HSTRING::from(if region.is_empty() {
                    language.to_owned()
                } else {
                    format!("{language}-{region}")
                }),
            ),
            None => (writing.family, writing.locale.clone()),
        };
        let poppins = family.is_none().then(|| self.poppins.cast::<IDWriteFontCollection>());
        let poppins = poppins.transpose()?;
        let family = HSTRING::from(family.unwrap_or("Poppins"));
        // SAFETY: the strings live through the call.
        unsafe {
            self.write.CreateTextFormat(
                &family,
                poppins.as_ref(),
                DWRITE_FONT_WEIGHT(i32::from(weight)),
                DWRITE_FONT_STYLE_NORMAL,
                DWRITE_FONT_STRETCH_NORMAL,
                size,
                &locale,
            )
        }
    }

    /// The shapes of an icon, in the units of its viewport. Made once.
    pub(crate) fn icon(&self, icon: IconId) -> Result<std::cell::Ref<'_, Vec<ID2D1PathGeometry>>> {
        if !self.icons.borrow().contains_key(&icon) {
            let shapes =
                icon.data().parts.iter().map(|part| self.icon_shape(part)).collect::<Result<Vec<_>>>()?;
            self.icons.borrow_mut().insert(icon, shapes);
        }
        Ok(std::cell::Ref::map(self.icons.borrow(), |icons| &icons[&icon]))
    }

    pub(crate) fn stroke_style(&self, cap: Cap, join: Join) -> Result<ID2D1StrokeStyle> {
        if let Some(style) = self.strokes.borrow().get(&(cap, join)) {
            return Ok(style.clone());
        }
        let cap_style = match cap {
            Cap::Butt => D2D1_CAP_STYLE_FLAT,
            Cap::Round => D2D1_CAP_STYLE_ROUND,
            Cap::Square => D2D1_CAP_STYLE_SQUARE,
        };
        let properties = D2D1_STROKE_STYLE_PROPERTIES {
            startCap: cap_style,
            endCap: cap_style,
            dashCap: cap_style,
            lineJoin: match join {
                // Android cuts a corner that is too sharp off, as SVG does.
                Join::Miter => D2D1_LINE_JOIN_MITER_OR_BEVEL,
                Join::Round => D2D1_LINE_JOIN_ROUND,
                Join::Bevel => D2D1_LINE_JOIN_BEVEL,
            },
            miterLimit: 4.0,
            ..Default::default()
        };
        // SAFETY: `properties` lives through the call.
        let style: ID2D1StrokeStyle =
            unsafe { ID2D1Factory::CreateStrokeStyle(&self.drawing, &properties, None)? };
        self.strokes.borrow_mut().insert((cap, join), style.clone());
        Ok(style)
    }

    fn icon_shape(&self, part: &Part) -> Result<ID2D1PathGeometry> {
        let point = |x, y| Vector2 { x, y };
        // SAFETY: a new geometry, written once through its own sink on this thread.
        unsafe {
            let geometry: ID2D1PathGeometry = self.drawing.CreatePathGeometry()?.into();
            let sink = geometry.Open()?;
            sink.SetFillMode(if part.even_odd { D2D1_FILL_MODE_ALTERNATE } else { D2D1_FILL_MODE_WINDING });
            let mut open = false;
            for op in part.ops {
                match *op {
                    Op::Move(x, y) => {
                        if open {
                            sink.EndFigure(D2D1_FIGURE_END_OPEN);
                        }
                        sink.BeginFigure(point(x, y), D2D1_FIGURE_BEGIN_FILLED);
                        open = true;
                    }
                    Op::Line(x, y) => sink.AddLine(point(x, y)),
                    Op::Cubic([a, b, c, d, x, y]) => sink.AddBezier(&D2D1_BEZIER_SEGMENT {
                        point1: point(a, b),
                        point2: point(c, d),
                        point3: point(x, y),
                    }),
                    Op::Quad([a, b, x, y]) => sink.AddQuadraticBezier(&D2D1_QUADRATIC_BEZIER_SEGMENT {
                        point1: point(a, b),
                        point2: point(x, y),
                    }),
                    Op::Arc { rx, ry, rotation, large, sweep, x, y } => sink.AddArc(&D2D1_ARC_SEGMENT {
                        point: point(x, y),
                        size: D2D_SIZE_F { width: rx, height: ry },
                        rotationAngle: rotation,
                        sweepDirection: if sweep {
                            D2D1_SWEEP_DIRECTION_CLOCKWISE
                        } else {
                            D2D1_SWEEP_DIRECTION_COUNTER_CLOCKWISE
                        },
                        arcSize: if large { D2D1_ARC_SIZE_LARGE } else { D2D1_ARC_SIZE_SMALL },
                    }),
                    Op::Close => {
                        sink.EndFigure(D2D1_FIGURE_END_CLOSED);
                        open = false;
                    }
                }
            }
            if open {
                sink.EndFigure(D2D1_FIGURE_END_OPEN);
            }
            sink.Close()?;
            Ok(geometry)
        }
    }
}

impl Drop for Toolkit {
    fn drop(&mut self) {
        // SAFETY: the loader registered in `new`. The shared DirectWrite factory outlives us.
        let _ = unsafe { self.write.UnregisterFontFileLoader(&self.loader) };
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use windows::core::w;

    #[test]
    fn chinese_japanese_and_korean_use_the_windows_font_of_the_language() {
        assert_eq!(windows_font_for("zh", "CN"), Some("Microsoft YaHei UI"));
        assert_eq!(windows_font_for("zh", ""), Some("Microsoft YaHei UI"));
        assert_eq!(windows_font_for("zh", "TW"), Some("Microsoft JhengHei UI"));
        assert_eq!(windows_font_for("zh", "HK"), Some("Microsoft JhengHei UI"));
        assert_eq!(windows_font_for("ja", "JP"), Some("Yu Gothic UI"));
        assert_eq!(windows_font_for("ko", "KR"), Some("Malgun Gothic"));
        assert_eq!(windows_font_for("ar", "EG"), None);
    }

    #[test]
    fn every_icon_becomes_a_shape_and_poppins_is_loaded() {
        let toolkit = Toolkit::new().expect("a toolkit");
        for icon in IconId::ALL {
            let shapes = toolkit.icon(icon).unwrap_or_else(|error| panic!("{}: {error}", icon.data().name));
            assert_eq!(shapes.len(), icon.data().parts.len());
        }
        let name = w!("Poppins");
        let (mut index, mut found) = (0, Default::default());
        // SAFETY: the two out values are ours.
        unsafe { toolkit.poppins.FindFamilyName(name, &mut index, &mut found) }.expect("asked");
        assert!(found.as_bool(), "the font in the program is not called Poppins");
    }
}
