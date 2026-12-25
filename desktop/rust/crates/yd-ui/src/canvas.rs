// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! What a window or a picture is drawn on. All places and sizes are in DIP. The window and the
//! test pictures use the same canvas. Glass that blurs is in `glass.rs`.

use std::mem::ManuallyDrop;

use windows::Foundation::Numerics::{Matrix3x2, Vector2};
use windows::Win32::Graphics::Direct2D::Common::*;
use windows::Win32::Graphics::Direct2D::*;
use windows::Win32::Graphics::DirectWrite::*;
use windows::core::Interface;

use crate::geometry::{Point, Rect, Size};
use crate::gpu::{Picture, properties};
use crate::icons::{Cap, IconId, Join};
use crate::node::{Fill, Shadow, TextSpec};
use crate::text::utf16_range;
use crate::theme::{Color, TextStyle};
use crate::toolkit::Toolkit;
use crate::window::Cursor;

pub struct Canvas<'a> {
    toolkit: &'a Toolkit,
    context: &'a ID2D1DeviceContext,
    brush: &'a ID2D1SolidColorBrush,
    size: Size,
    scale: f32,
    /// Icons that point somewhere are mirrored in right-to-left languages.
    pub right_to_left: bool,
    again: bool,
    /// The part of the picture this frame draws afresh; the rest is as it was.
    redrawn: Rect,
    /// What can still be seen, after each clip and layer.
    clips: Vec<Rect>,
    /// Made for a layer and kept until it is popped.
    layers: Vec<Layer>,
    /// What [`Self::pop_scale`] goes back to.
    transforms: Vec<Matrix3x2>,
    cursor: Option<Cursor>,
}

/// What [`Canvas::push_layer`] makes of everything drawn until [`Canvas::pop_layer`].
#[derive(Clone, Copy, Debug)]
pub struct LayerSpec<'m> {
    /// Nothing outside is kept.
    pub rect: Rect,
    /// How round its corners are.
    pub radius: f32,
    pub opacity: f32,
    /// How solid it is from place to place: across when the flag is true, else downwards. Places
    /// and solidity are from 0 to 1.
    pub mask: Option<(bool, &'m [(f32, f32)])>,
}

/// The geometry and brush of a layer, which live until it is popped.
struct Layer {
    _shape: Option<ID2D1Geometry>,
    _mask: Option<ID2D1Brush>,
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
            redrawn: Rect::new(0.0, 0.0, width, height),
            clips: vec![Rect::new(0.0, 0.0, width, height)],
            layers: Vec::new(),
            transforms: Vec::new(),
            cursor: None,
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

    /// Only `part` is drawn afresh in this frame.
    pub(crate) fn only_redraws(&mut self, part: Rect) {
        self.redrawn = part;
    }

    /// True when all of `rect` is drawn afresh in this frame.
    pub(crate) fn redrawn(&self, rect: Rect) -> bool {
        let part = self.redrawn;
        rect.x >= part.x
            && rect.y >= part.y
            && rect.right() <= part.right() + 0.001
            && rect.bottom() <= part.bottom() + 0.001
    }

    pub(crate) fn toolkit(&self) -> &'a Toolkit {
        self.toolkit
    }

    /// A text that is laid out already, with its top left at `at`.
    pub(crate) fn layout(&mut self, layout: &IDWriteTextLayout, at: Point, color: Color) {
        // SAFETY: drawing between BeginDraw and EndDraw with a layout of the toolkit's factory.
        unsafe {
            self.context.DrawTextLayout(
                Vector2 { x: at.x, y: at.y },
                layout,
                self.brush(color),
                D2D1_DRAW_TEXT_OPTIONS_ENABLE_COLOR_FONT,
            );
        }
    }

    pub(crate) fn context(&self) -> &ID2D1DeviceContext {
        self.context
    }

    /// A bitmap of this device with the pixels of `picture`.
    pub(crate) fn bitmap_from(&self, picture: &Picture) -> Option<ID2D1Bitmap1> {
        if picture.pixels.len() != picture.width as usize * picture.height as usize * 4 {
            return None;
        }
        let size = D2D_SIZE_U { width: picture.width, height: picture.height };
        let look = properties(D2D1_BITMAP_OPTIONS_NONE);
        // SAFETY: the pixels are `height` rows of `width * 4` bytes, checked above, and are
        // copied during the call.
        unsafe {
            self.context
                .CreateBitmap(size, Some(picture.pixels.as_ptr().cast()), picture.width * 4, &look)
                .ok()
        }
    }

    /// `bitmap` laid over `place`, seen through the rect with round corners.
    pub(crate) fn bitmap_in(
        &mut self,
        bitmap: &ID2D1Bitmap1,
        place: Rect,
        rect: Rect,
        radius: f32,
        opacity: f32,
    ) {
        // SAFETY: asks a live bitmap.
        let size = unsafe { bitmap.GetSize() };
        let lies = Matrix3x2 {
            m11: place.width / size.width.max(1.0),
            m12: 0.0,
            m21: 0.0,
            m22: place.height / size.height.max(1.0),
            m31: place.x,
            m32: place.y,
        };
        self.bitmap_brush(bitmap, lies, D2D1_EXTEND_MODE_CLAMP, rect, radius, opacity);
    }

    /// `bitmap` again and again across the rect.
    pub(crate) fn tiled(&mut self, bitmap: &ID2D1Bitmap1, rect: Rect, radius: f32, opacity: f32) {
        let lies = Matrix3x2 { m11: 1.0, m12: 0.0, m21: 0.0, m22: 1.0, m31: rect.x, m32: rect.y };
        self.bitmap_brush(bitmap, lies, D2D1_EXTEND_MODE_WRAP, rect, radius, opacity);
    }

    fn bitmap_brush(
        &mut self,
        bitmap: &ID2D1Bitmap1,
        lies: Matrix3x2,
        extend: D2D1_EXTEND_MODE,
        rect: Rect,
        radius: f32,
        opacity: f32,
    ) {
        let how = D2D1_BITMAP_BRUSH_PROPERTIES1 {
            extendModeX: extend,
            extendModeY: extend,
            interpolationMode: D2D1_INTERPOLATION_MODE_LINEAR,
        };
        let look = D2D1_BRUSH_PROPERTIES { opacity, transform: lies };
        // SAFETY: the properties live through the call; bitmap and brush are of this device.
        let Ok(brush) = (unsafe { self.context.CreateBitmapBrush(bitmap, Some(&how), Some(&look)) }) else {
            return;
        };
        let radius = radius.min(rect.width.min(rect.height) / 2.0).max(0.0);
        // SAFETY: drawing between BeginDraw and EndDraw with a brush of this context.
        unsafe {
            if radius > 0.0 {
                let round = D2D1_ROUNDED_RECT { rect: d2d_rect(rect), radiusX: radius, radiusY: radius };
                self.context.FillRoundedRectangle(&round, &brush);
            } else {
                self.context.FillRectangle(&d2d_rect(rect), &brush);
            }
        }
    }

    pub fn wants_another_frame(&self) -> bool {
        self.again
    }

    /// What can still be seen here: the window, cut down by the clips and layers that are open.
    pub fn visible(&self) -> Rect {
        self.clips.last().copied().unwrap_or_default()
    }

    fn narrow(&mut self, rect: Rect) {
        let now = self.visible();
        let (x, y) = (now.x.max(rect.x), now.y.max(rect.y));
        let width = (now.right().min(rect.right()) - x).max(0.0);
        let height = (now.bottom().min(rect.bottom()) - y).max(0.0);
        self.clips.push(Rect::new(x, y, width, height));
    }

    /// Nothing outside `rect` changes until [`Self::pop_clip`].
    pub fn push_clip(&mut self, rect: Rect) {
        self.narrow(rect);
        // SAFETY: drawing between BeginDraw and EndDraw.
        unsafe { self.context.PushAxisAlignedClip(&d2d_rect(rect), D2D1_ANTIALIAS_MODE_ALIASED) };
    }

    pub fn pop_clip(&mut self) {
        self.clips.pop();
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

    /// A rect with round corners filled; `radius` may be [`ROUND`] for a circle or pill.
    pub fn fill(&mut self, rect: Rect, radius: f32, fill: &Fill) {
        let Some(brush) = self.paint_brush(rect, fill) else { return };
        let radius = radius.min(rect.width.min(rect.height) / 2.0).max(0.0);
        // SAFETY: drawing between BeginDraw and EndDraw with a brush of this context.
        unsafe {
            if radius > 0.0 {
                let round = D2D1_ROUNDED_RECT { rect: d2d_rect(rect), radiusX: radius, radiusY: radius };
                self.context.FillRoundedRectangle(&round, &brush);
            } else {
                self.context.FillRectangle(&d2d_rect(rect), &brush);
            }
        }
    }

    /// A line along the edge of a rect, inside it.
    pub fn stroke(&mut self, rect: Rect, radius: f32, width: f32, fill: &Fill) {
        let Some(brush) = self.paint_brush(rect, fill) else { return };
        let radius = radius.min(rect.width.min(rect.height) / 2.0).max(0.0);
        let half = width / 2.0;
        let inside = Rect::new(rect.x + half, rect.y + half, rect.width - width, rect.height - width);
        // SAFETY: drawing between BeginDraw and EndDraw with a brush of this context.
        unsafe {
            if radius > 0.0 {
                let radius = (radius - half).max(0.0);
                let round = D2D1_ROUNDED_RECT { rect: d2d_rect(inside), radiusX: radius, radiusY: radius };
                self.context.DrawRoundedRectangle(&round, &brush, width, None);
            } else {
                self.context.DrawRectangle(&d2d_rect(inside), &brush, width, None);
            }
        }
    }

    /// The brush for a fill over `rect`. None: nothing to draw.
    fn paint_brush(&mut self, rect: Rect, fill: &Fill) -> Option<ID2D1Brush> {
        let (left, top) = (rect.x, rect.y);
        let linear = |end_x, end_y| D2D1_LINEAR_GRADIENT_BRUSH_PROPERTIES {
            startPoint: Vector2 { x: left, y: top },
            endPoint: Vector2 { x: end_x, y: end_y },
        };
        match fill {
            Fill::Solid(color) => self.brush(*color).cast().ok(),
            Fill::Vertical(stops) => self.linear_brush(linear(left, rect.bottom()), stops),
            // Left to right in every language, as Compose does it.
            Fill::Horizontal(stops) => self.linear_brush(linear(rect.right(), top), stops),
            Fill::Radial(stops) => {
                let radius = rect.width.min(rect.height) / 2.0;
                let properties = D2D1_RADIAL_GRADIENT_BRUSH_PROPERTIES {
                    center: Vector2 { x: left + rect.width / 2.0, y: top + rect.height / 2.0 },
                    gradientOriginOffset: Vector2::default(),
                    radiusX: radius,
                    radiusY: radius,
                };
                let stops = self.stop_collection(stops.iter().copied())?;
                // SAFETY: the properties and the stops live through the call.
                unsafe { self.target().CreateRadialGradientBrush(&properties, None, &stops) }
                    .ok()?
                    .cast()
                    .ok()
            }
        }
    }

    /// The context as the older kind of target, whose gradient calls are the simple ones.
    fn target(&self) -> &ID2D1RenderTarget {
        // Every device context is a render target.
        self.context
    }

    fn stop_collection(
        &self,
        stops: impl Iterator<Item = (f32, Color)>,
    ) -> Option<ID2D1GradientStopCollection> {
        let stops: Vec<D2D1_GRADIENT_STOP> =
            stops.map(|(position, color)| D2D1_GRADIENT_STOP { position, color: d2d_color(color) }).collect();
        // SAFETY: the stops live through the call.
        unsafe { self.target().CreateGradientStopCollection(&stops, D2D1_GAMMA_2_2, D2D1_EXTEND_MODE_CLAMP) }
            .ok()
    }

    fn linear_brush(
        &self,
        ends: D2D1_LINEAR_GRADIENT_BRUSH_PROPERTIES,
        stops: &[(f32, Color)],
    ) -> Option<ID2D1Brush> {
        let stops = self.stop_collection(stops.iter().copied())?;
        // SAFETY: the properties and the stops live through the call.
        unsafe { self.target().CreateLinearGradientBrush(&ends, None, &stops) }.ok()?.cast().ok()
    }

    /// An arc of a circle with round ends, angles in radians (0 = right, clockwise).
    pub fn arc(
        &mut self,
        centre: Point,
        radius: f32,
        start_angle: f32,
        sweep_angle: f32,
        width: f32,
        color: Color,
    ) {
        if radius <= 0.0 || sweep_angle.abs() < 1e-4 {
            return;
        }
        let steps = ((sweep_angle.abs() * radius / 3.0).ceil() as usize).clamp(8, 72);
        let points: Vec<Point> = (0..=steps)
            .map(|i| {
                let angle = start_angle + sweep_angle * (i as f32 / steps as f32);
                Point { x: centre.x + radius * angle.cos(), y: centre.y + radius * angle.sin() }
            })
            .collect();
        self.polyline(&points, width, color);
    }

    /// Lines from point to point, with round ends and corners.
    pub fn polyline(&mut self, points: &[Point], width: f32, color: Color) {
        let [first, rest @ ..] = points else { return };
        let Ok(style) = self.toolkit.stroke_style(Cap::Round, Join::Round) else { return };
        let at = |p: &Point| Vector2 { x: p.x, y: p.y };
        // SAFETY: a new geometry, written once through its own sink, then drawn.
        unsafe {
            let Ok(shape) = self.toolkit.drawing.CreatePathGeometry() else { return };
            let Ok(sink) = shape.Open() else { return };
            sink.BeginFigure(at(first), D2D1_FIGURE_BEGIN_HOLLOW);
            for point in rest {
                sink.AddLine(at(point));
            }
            sink.EndFigure(D2D1_FIGURE_END_OPEN);
            if sink.Close().is_ok() {
                self.context.DrawGeometry(&shape, self.brush(color), width, &style);
            }
        }
    }

    /// The soft shadow of a rect with round corners: rings, each fainter than the one inside.
    pub fn shadow(&mut self, rect: Rect, radius: f32, shadow: &Shadow) {
        let radius = radius.min(rect.width.min(rect.height) / 2.0).max(0.0);
        let at = Rect { x: rect.x + shadow.dx, y: rect.y + shadow.dy, ..rect };
        let blur = shadow.blur.max(0.5);
        let grown = |by: f32| Rect::new(at.x - by, at.y - by, at.width + 2.0 * by, at.height + 2.0 * by);
        // Full inside; around the edge it falls off like a blurred edge does.
        let core = grown(-blur.min(at.width.min(at.height) / 2.0));
        self.fill(core, (radius - blur).max(0.0), &Fill::Solid(shadow.color));
        let step = 1.0;
        let mut distance = -blur;
        while distance < blur {
            let part = (distance + step / 2.0) / blur;
            let solid = (1.0 - part).clamp(0.0, 2.0) / 2.0;
            let color = shadow.color.with_alpha(shadow.color.a * solid * solid * (3.0 - 2.0 * solid));
            self.stroke(grown(distance + step), (radius + distance).max(0.0), step, &Fill::Solid(color));
            distance += step;
        }
    }

    /// From here to [`Self::pop_layer`] everything is drawn as one: cut to the round rect,
    /// see-through, faded. Dearer than a clip.
    pub fn push_layer(&mut self, spec: LayerSpec) {
        self.narrow(spec.rect);
        let radius = spec.radius.min(spec.rect.width.min(spec.rect.height) / 2.0).max(0.0);
        let shape: Option<ID2D1Geometry> = (radius > 0.0)
            .then(|| {
                let round = D2D1_ROUNDED_RECT { rect: d2d_rect(spec.rect), radiusX: radius, radiusY: radius };
                // SAFETY: the description lives through the call.
                unsafe { self.toolkit.drawing.CreateRoundedRectangleGeometry(&round) }.ok()?.cast().ok()
            })
            .flatten();
        let mask: Option<ID2D1Brush> = spec.mask.and_then(|(across, stops)| {
            let ends = D2D1_LINEAR_GRADIENT_BRUSH_PROPERTIES {
                startPoint: Vector2 { x: spec.rect.x, y: spec.rect.y },
                endPoint: if across {
                    Vector2 { x: spec.rect.right(), y: spec.rect.y }
                } else {
                    Vector2 { x: spec.rect.x, y: spec.rect.bottom() }
                },
            };
            let white: Vec<(f32, Color)> =
                stops.iter().map(|&(at, solid)| (at, Color { r: 1.0, g: 1.0, b: 1.0, a: solid })).collect();
            self.linear_brush(ends, &white)
        });
        let mut parameters = D2D1_LAYER_PARAMETERS1 {
            contentBounds: d2d_rect(spec.rect),
            geometricMask: ManuallyDrop::new(shape.clone()),
            maskAntialiasMode: D2D1_ANTIALIAS_MODE_PER_PRIMITIVE,
            maskTransform: Matrix3x2 { m11: 1.0, m12: 0.0, m21: 0.0, m22: 1.0, m31: 0.0, m32: 0.0 },
            opacity: spec.opacity,
            opacityBrush: ManuallyDrop::new(mask.clone()),
            layerOptions: D2D1_LAYER_OPTIONS1_NONE,
        };
        // SAFETY: drawing between BeginDraw and EndDraw; the shape and the brush are kept in
        // `layers` until the layer is popped, and the two references in the parameters are
        // given back right after the call.
        unsafe {
            self.context.PushLayer(&parameters, None);
            ManuallyDrop::drop(&mut parameters.geometricMask);
            ManuallyDrop::drop(&mut parameters.opacityBrush);
        }
        self.layers.push(Layer { _shape: shape, _mask: mask });
    }

    pub fn pop_layer(&mut self) {
        self.clips.pop();
        // SAFETY: pairs with `push_layer`; an extra one makes EndDraw report an error.
        unsafe { self.context.PopLayer() };
        self.layers.pop();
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

    /// The cursor the mouse should have over what is being drawn: content that moves under a
    /// still mouse changes it, and Windows only asks when the mouse moves.
    pub fn set_cursor(&mut self, cursor: Cursor) {
        self.cursor = Some(cursor);
    }

    pub(crate) fn wanted_cursor(&self) -> Option<Cursor> {
        self.cursor
    }

    /// Everything drawn until [`Self::pop_shift`] stands this much lower: a row being moved.
    pub fn push_shift(&mut self, down: f32) {
        let mut before = Matrix3x2::default();
        // SAFETY: a plain question and setting; `pop_shift` puts it back.
        unsafe { self.context.GetTransform(&mut before) };
        let about = Matrix3x2 { m11: 1.0, m12: 0.0, m21: 0.0, m22: 1.0, m31: 0.0, m32: down };
        // SAFETY: as above.
        unsafe { self.context.SetTransform(&(about * before)) };
        self.transforms.push(before);
        // What can be seen, counted as the shifted things count.
        let now = self.visible();
        self.clips.push(Rect::new(now.x, now.y - down, now.width, now.height));
    }

    pub fn pop_shift(&mut self) {
        self.clips.pop();
        self.pop_scale();
    }

    /// Everything drawn until [`Self::pop_scale`] is this much smaller or larger about `centre`.
    pub fn push_scale(&mut self, centre: Point, scale: f32) {
        let mut before = Matrix3x2::default();
        // SAFETY: a plain question and setting; `pop_scale` puts it back.
        unsafe { self.context.GetTransform(&mut before) };
        let about = Matrix3x2 {
            m11: scale,
            m12: 0.0,
            m21: 0.0,
            m22: scale,
            m31: centre.x * (1.0 - scale),
            m32: centre.y * (1.0 - scale),
        };
        // SAFETY: as above.
        unsafe { self.context.SetTransform(&(about * before)) };
        self.transforms.push(before);
    }

    pub fn pop_scale(&mut self) {
        if let Some(before) = self.transforms.pop() {
            // SAFETY: as above.
            unsafe { self.context.SetTransform(&before) };
        }
    }

    /// One line of text that scrolls sideways with faded ends when it overflows `rect.width`.
    /// Returns true if the text overflowed (so the caller can keep animating).
    pub fn text_marquee(&mut self, spec: &TextSpec, rect: Rect, elapsed_secs: f32, animate: bool) -> bool {
        if !animate || rect.width <= 1.0 {
            self.text_block(spec, rect);
            return false;
        }
        let Ok(full) = self.toolkit.shape(spec, None, self.right_to_left) else {
            self.text_block(spec, rect);
            return false;
        };
        if full.width <= rect.width + 0.5 {
            self.text_block(spec, rect);
            return false;
        }
        // Matches MarqueeText.kt: 600 ms delay, 32 dp gap, 30 dp/s velocity, 4 dp / 24 dp faded ends.
        let spacing = 32.0;
        let cycle = full.width + spacing;
        let offset = ((elapsed_secs - 0.6).max(0.0) * 30.0) % cycle;
        let (left_fade, right_fade) = if self.right_to_left { (24.0, 4.0) } else { (4.0, 24.0) };
        let fits_fade = rect.width > left_fade + right_fade;
        let stops = [
            (0.0, 0.0),
            ((left_fade / rect.width).clamp(0.0, 0.5), 1.0),
            (1.0 - (right_fade / rect.width).clamp(0.0, 0.5), 1.0),
            (1.0, 0.0),
        ];
        self.push_layer(LayerSpec {
            rect,
            radius: 0.0,
            opacity: 1.0,
            mask: fits_fade.then_some((true, &stops[..])),
        });
        let dir = if self.right_to_left { 1.0 } else { -1.0 };
        let first_x = if self.right_to_left { rect.right() - full.width + offset } else { rect.x - offset };
        let second_x = first_x - dir * cycle;
        let base = Point { x: first_x, y: rect.y };
        let repeat = Point { x: second_x, y: rect.y };
        self.layout(&full.layout, base, spec.color);
        if second_x < rect.right() && second_x + full.width > rect.x {
            self.layout(&full.layout, repeat, spec.color);
        }
        self.pop_layer();
        true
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
