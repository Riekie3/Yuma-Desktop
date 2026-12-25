// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! What a window or a picture is drawn on. All places and sizes are in DIP. The window and the
//! test pictures use the same canvas. Step R2.4 adds the rest of the painting.

use windows::Foundation::Numerics::{Matrix3x2, Vector2};
use windows::Win32::Graphics::Direct2D::Common::*;
use windows::Win32::Graphics::Direct2D::*;
use windows::Win32::Graphics::DirectWrite::*;

use crate::geometry::{Rect, Size};
use crate::icons::IconId;
use crate::node::TextSpec;
use crate::text::utf16_range;
use crate::theme::{Color, TextStyle};
use crate::toolkit::Toolkit;

pub struct Canvas<'a> {
    toolkit: &'a Toolkit,
    context: &'a ID2D1DeviceContext,
    brush: &'a ID2D1SolidColorBrush,
    size: Size,
    scale: f32,
    /// Icons that point somewhere are mirrored in right-to-left languages.
    pub right_to_left: bool,
    again: bool,
}

fn d2d_color(color: Color) -> D2D1_COLOR_F {
    D2D1_COLOR_F { r: color.r, g: color.g, b: color.b, a: color.a }
}

fn d2d_rect(rect: Rect) -> D2D_RECT_F {
    D2D_RECT_F { left: rect.x, top: rect.y, right: rect.right(), bottom: rect.bottom() }
}

impl<'a> Canvas<'a> {
    pub(crate) fn new(
        toolkit: &'a Toolkit,
        context: &'a ID2D1DeviceContext,
        brush: &'a ID2D1SolidColorBrush,
        width: f32,
        height: f32,
        scale: f32,
    ) -> Self {
        Self {
            toolkit,
            context,
            brush,
            size: Size { width, height },
            scale,
            right_to_left: false,
            again: false,
        }
    }

    pub fn size(&self) -> Size {
        self.size
    }

    /// Pixels per DIP.
    pub fn scale(&self) -> f32 {
        self.scale
    }

    fn brush(&self, color: Color) -> &ID2D1SolidColorBrush {
        // SAFETY: a brush of this context.
        unsafe { self.brush.SetColor(&d2d_color(color)) };
        self.brush
    }

    /// Something is moving: the window draws another frame after this one.
    pub fn keep_moving(&mut self) {
        self.again = true;
    }

    pub(crate) fn wants_another_frame(&self) -> bool {
        self.again
    }

    /// Nothing outside `rect` changes until [`Self::pop_clip`].
    pub fn push_clip(&mut self, rect: Rect) {
        // SAFETY: drawing between BeginDraw and EndDraw.
        unsafe { self.context.PushAxisAlignedClip(&d2d_rect(rect), D2D1_ANTIALIAS_MODE_ALIASED) };
    }

    pub fn pop_clip(&mut self) {
        // SAFETY: pairs with `push_clip`; an extra one makes EndDraw report an error.
        unsafe { self.context.PopAxisAlignedClip() };
    }

    pub fn clear(&mut self, color: Color) {
        // SAFETY: called between BeginDraw and EndDraw, as all drawing here.
        unsafe { self.context.Clear(Some(&d2d_color(color))) };
    }

    pub fn fill_rect(&mut self, rect: Rect, color: Color) {
        // SAFETY: drawing between BeginDraw and EndDraw.
        unsafe { self.context.FillRectangle(&d2d_rect(rect), self.brush(color)) };
    }

    pub fn fill_round_rect(&mut self, rect: Rect, radius: f32, color: Color) {
        let round = D2D1_ROUNDED_RECT { rect: d2d_rect(rect), radiusX: radius, radiusY: radius };
        // SAFETY: drawing between BeginDraw and EndDraw.
        unsafe { self.context.FillRoundedRectangle(&round, self.brush(color)) };
    }

    /// An icon stretched into `rect`, in one colour.
    pub fn icon(&mut self, icon: IconId, rect: Rect, color: Color) {
        let data = icon.data();
        let Ok(shapes) = self.toolkit.icon(icon) else { return };
        let (mut x_scale, y_scale) = (rect.width / data.view_width, rect.height / data.view_height);
        let mut left = rect.x;
        if data.mirrored && self.right_to_left {
            x_scale = -x_scale;
            left = rect.right();
        }
        let mut before = Matrix3x2::default();
        let place = Matrix3x2 { m11: x_scale, m12: 0.0, m21: 0.0, m22: y_scale, m31: left, m32: rect.y };
        // SAFETY: drawing between BeginDraw and EndDraw with shapes of the context's factory.
        // The transform is put back.
        unsafe {
            self.context.GetTransform(&mut before);
            self.context.SetTransform(&(place * before));
            for (part, shape) in data.parts.iter().zip(shapes.iter()) {
                if let Some(solid) = part.fill {
                    self.context.FillGeometry(shape, self.brush(color.with_alpha(color.a * solid)), None);
                }
                if let Some(stroke) = part.stroke
                    && let Ok(style) = self.toolkit.stroke_style(stroke.cap, stroke.join)
                {
                    let brush = self.brush(color.with_alpha(color.a * stroke.alpha));
                    self.context.DrawGeometry(shape, brush, stroke.width, &style);
                }
            }
            self.context.SetTransform(&before);
        }
    }

    /// One line of text at the top of `rect`, ending in "…" when it does not fit.
    pub fn text(&mut self, text: &str, rect: Rect, style: &TextStyle, color: Color) {
        let spec = TextSpec::new(text, *style, color);
        self.text_block(&spec, rect);
    }

    /// A text in the width of `rect`, from its top.
    pub fn text_block(&mut self, spec: &TextSpec, rect: Rect) {
        let Ok(shaped) = self.toolkit.shape(spec, Some(rect.width), self.right_to_left) else { return };
        // Lines past the last allowed one are not drawn.
        let cut = spec.max_lines > 0 && shaped.lines > spec.max_lines;
        if cut {
            self.push_clip(Rect { height: shaped.height, ..rect });
        }
        // SAFETY: drawing between BeginDraw and EndDraw with a layout of the toolkit's factory.
        // What is set on the layout for this drawing is taken off again, so that no brush of
        // this device stays in the kept layout.
        unsafe {
            for span in &spec.spans {
                if let Some(color) = span.color
                    && let Ok(brush) = self.context.CreateSolidColorBrush(&d2d_color(color), None)
                {
                    let _ =
                        shaped.layout.SetDrawingEffect(&brush, utf16_range(&spec.text, span.start, span.end));
                }
            }
            if let Some(shadow) = spec.shadow {
                // A soft edge of one letter: the same text a few times around, faintly.
                let spread = shadow.blur / 4.0;
                let faint = shadow.color.with_alpha(shadow.color.a / 3.0);
                for (x, y) in [(-spread, 0.0), (spread, 0.0), (0.0, spread)] {
                    self.context.DrawTextLayout(
                        Vector2 { x: rect.x + shadow.dx + x, y: rect.y + shadow.dy + y },
                        &shaped.layout,
                        self.brush(faint),
                        D2D1_DRAW_TEXT_OPTIONS_NONE,
                    );
                }
            }
            self.context.DrawTextLayout(
                Vector2 { x: rect.x, y: rect.y },
                &shaped.layout,
                self.brush(spec.color),
                D2D1_DRAW_TEXT_OPTIONS_ENABLE_COLOR_FONT,
            );
            if spec.spans.iter().any(|span| span.color.is_some()) {
                let all = DWRITE_TEXT_RANGE { startPosition: 0, length: shaped.utf16.len() as u32 };
                let _ = shaped.layout.SetDrawingEffect(None, all);
            }
        }
        if cut {
            self.pop_clip();
        }
    }
}
