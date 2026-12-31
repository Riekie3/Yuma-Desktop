// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// The glass cards are rebuilt from ui/yds/Modifiers.kt and Glass.kt; the cover from ui/yds/Cover.kt.

//! Draws a placed tree. What lies wholly outside the clip is skipped.
//!
//! The order within a node is Compose's: shadow, background, overlay, content, children, and the
//! edge over them all.

use std::collections::HashSet;
use std::rc::Rc;
use std::time::Instant;

use crate::canvas::{Canvas, LayerSpec};
use crate::decode::Fit;
use crate::geometry::{Point, Rect};
use crate::glass::{Glass, Panel};
use crate::icons::IconId;
use crate::interact::Marks;
use crate::layout::{self, Placed};
use crate::node::{
    Border, CoverSpec, CustomId, Edges, Fill, ImageSpec, Kind, Marquee, Node, Paint, ProgressSpec, ROUND,
    SliderSpec, TextSpec, WaveSpec,
};
use crate::pictures::{Pictures, Want};
use crate::textbox;
use crate::theme::{Color, Colors, dimens};

const RING_THICKNESS: f32 = 2.0;

/// Draws [`crate::node::Kind::Custom`] parts into their rect.
pub type DrawCustom<'a> = dyn FnMut(&mut Canvas, CustomId, Rect) + 'a;

/// What painting uses besides the tree. Without any of it: covers show their placeholder, glass
/// is flat and nothing moves.
pub struct Live<'a> {
    pub now: Instant,
    /// When continuous animations (wave, shimmer, spinner) started; defaults to `now` in still shots.
    pub since: Instant,
    /// False with "Disable animations": nothing fades in, shimmers, scrolls or waves.
    pub animations: bool,
    pub pictures: Option<&'a mut Pictures>,
    /// Real glass. None with "Disable blur" and when the processor draws.
    pub glass: Option<&'a mut Glass>,
    /// The strength of the blur setting, in DIP.
    pub blur: f32,
    /// Changes whenever something behind a panel of glass does.
    pub behind: u64,
    /// What the mouse and the keyboard are doing with this area's nodes.
    pub marks: Option<&'a Marks>,
    /// The colour of the ring round the node the keyboard is on.
    pub ring: Color,
}

impl Live<'_> {
    pub fn still() -> Self {
        let now = Instant::now();
        Self {
            now,
            since: now,
            animations: true,
            pictures: None,
            glass: None,
            blur: dimens::BLUR_RADIUS_DEFAULT,
            behind: 0,
            marks: None,
            ring: Color::argb(0xFFFF_FFFF),
        }
    }

    fn elapsed(&self) -> f32 {
        self.now.saturating_duration_since(self.since).as_secs_f32()
    }
}

/// Draws the tree as it was placed. Returns how many nodes were drawn.
pub fn paint<A>(canvas: &mut Canvas, node: &Node<A>, placed: &Placed, custom: &mut DrawCustom) -> usize {
    paint_live(canvas, node, placed, &mut Live::still(), custom)
}

/// [`paint`] with pictures and glass.
pub fn paint_live<A>(
    canvas: &mut Canvas,
    node: &Node<A>,
    placed: &Placed,
    live: &mut Live,
    custom: &mut DrawCustom,
) -> usize {
    paint_node(canvas, node, placed, live, None, custom)
}

fn paint_node<A>(
    canvas: &mut Canvas,
    node: &Node<A>,
    placed: &Placed,
    live: &mut Live,
    hovered_since: Option<Instant>,
    custom: &mut DrawCustom,
) -> usize {
    let paint = &node.paint;
    // A shadow reaches outside the node.
    let reach = paint.shadow.map_or(0.0, |s| s.blur + s.dx.abs().max(s.dy.abs()));
    if paint.opacity <= 0.0 || !meets(grown(placed.bounds, reach), canvas.visible()) {
        return 0;
    }
    let rect = placed.rect;
    let mut drawn = 1;

    // A pressed node shrinks about its middle.
    let pressed = live.marks.and_then(|marks| marks.scales.get(&placed.id).copied());
    if let Some(scale) = pressed {
        let middle = Point { x: rect.x + rect.width / 2.0, y: rect.y + rect.height / 2.0 };
        canvas.push_scale(middle, scale);
    }

    let faded = paint.fade.0 > 0.0 || paint.fade.1 > 0.0;
    let grouped = paint.opacity < 1.0 || (faded && rect.width > 0.0);
    if grouped {
        let start = (paint.fade.0 / rect.width.max(1.0)).clamp(0.0, 0.5);
        let end = (paint.fade.1 / rect.width.max(1.0)).clamp(0.0, 0.5);
        let stops = [
            (0.0, if start > 0.0 { 0.0 } else { 1.0 }),
            (start, 1.0),
            (1.0 - end, 1.0),
            (1.0, if end > 0.0 { 0.0 } else { 1.0 }),
        ];
        canvas.push_layer(LayerSpec {
            rect: grown(placed.bounds, reach),
            radius: 0.0,
            opacity: paint.opacity,
            mask: faded.then_some((true, &stops[..])),
        });
    }

    // ShimmerHost: vertical fade out to transparent + sweeping light band (or 0.25 alpha when still).
    let shimmer = paint.shimmer && rect.width > 0.0 && rect.height > 0.0;
    if shimmer {
        let fade_down = [(0.0, 1.0), (1.0, 0.0)];
        canvas.push_layer(LayerSpec {
            rect: placed.bounds,
            radius: 0.0,
            opacity: if live.animations { 1.0 } else { 0.25 },
            mask: Some((false, &fade_down[..])),
        });
        if live.animations {
            // 250 ms rest, then 800 ms sweep across (Shimmer.kt).
            let cycle = live.elapsed() % 1.05;
            let progress = ((cycle - 0.25) / 0.80).clamp(0.0, 1.0);
            let center = 2.0 * progress - 0.5;
            let low = (center - 0.5).clamp(0.0, 1.0);
            let mid = center.clamp(0.0, 1.0);
            let high = (center + 0.5).clamp(0.0, 1.0);
            let band = [(0.0, 0.25), (low, 0.25), (mid, 0.50), (high, 0.25), (1.0, 0.25)];
            canvas.push_layer(LayerSpec {
                rect: placed.bounds,
                radius: 0.0,
                opacity: 1.0,
                mask: Some((true, &band[..])),
            });
            canvas.keep_moving();
        }
    }

    let is_hovered = live.marks.is_some_and(|marks| marks.hover.contains(&placed.id));
    let has_ring = live.marks.is_some_and(|marks| marks.ring == Some(placed.id));
    if paint.show_on_hover && hovered_since.is_none() && !is_hovered && !has_ring {
        return 0;
    }
    if let Some(shadow) = &paint.shadow {
        canvas.shadow(rect, paint.radius, shadow);
    }
    if let Some(color) = paint.glass {
        let panel =
            Panel { id: placed.id, rect, radius: paint.radius, color, blur: live.blur, behind: live.behind };
        let blurred = live.glass.as_mut().is_some_and(|glass| glass.draw(canvas, panel));
        if !blurred {
            canvas.fill(rect, paint.radius, &Fill::Solid(color));
        }
    }
    if let Some(fill) = &paint.background {
        canvas.fill(rect, paint.radius, fill);
    }
    if let Some(fill) = &paint.overlay {
        canvas.fill(rect, paint.radius, fill);
    }
    let own_hover = is_hovered.then(|| {
        live.marks.and_then(|marks| marks.hover_since.get(&placed.id).copied()).unwrap_or(live.since)
    });
    if let Some(color) = paint.hover
        && is_hovered
    {
        canvas.fill(rect, paint.radius, &Fill::Solid(color));
    }
    let child_hover = own_hover.or(hovered_since);

    // A scroll cuts off what has moved out of it.
    let clip = paint.clip || placed.scroll.is_some();
    let round = clip && paint.radius > 0.0;
    if round {
        canvas.push_layer(LayerSpec { rect, radius: paint.radius, opacity: 1.0, mask: None });
    } else if clip {
        canvas.push_clip(rect);
    }

    if let Kind::Input(spec) = &node.kind {
        let trailing = placed.children.iter().map(|child| child.rect.width).sum();
        let look = live.marks.and_then(|marks| marks.boxes.get(&placed.id));
        textbox::paint(canvas, spec, rect, trailing, look);
    }
    content(
        canvas,
        node,
        placed,
        inside(rect, node.style.padding, canvas.right_to_left),
        live,
        child_hover,
        custom,
    );
    // A row that is being carried is drawn last, over its neighbours.
    let carried = live.marks.and_then(|marks| marks.carried);
    let (mut over, rest): (Vec<_>, Vec<_>) =
        node.children.iter().zip(&placed.children).partition(|(_, placed)| Some(placed.id) == carried);
    for (child, placed) in rest.into_iter().chain(over.drain(..)) {
        let shift = live.marks.and_then(|marks| marks.shifts.get(&placed.id).copied());
        if let Some(down) = shift {
            canvas.push_shift(down);
        }
        drawn += paint_node(canvas, child, placed, live, child_hover, custom);
        if shift.is_some() {
            canvas.pop_shift();
        }
    }
    if let (Some(color), Some(scroll)) = (paint.bar, &placed.scroll)
        && let Some((_, thumb)) = layout::scroll_bar(rect, scroll, canvas.right_to_left)
    {
        canvas.fill(thumb, ROUND, &Fill::Solid(color));
    }

    if round {
        canvas.pop_layer();
    } else if clip {
        canvas.pop_clip();
    }
    if let Some(Border { width, fill }) = &paint.border {
        canvas.stroke(rect, paint.radius, *width, fill);
    }
    if shimmer {
        if live.animations {
            canvas.pop_layer();
        }
        canvas.pop_layer();
    }
    if grouped {
        canvas.pop_layer();
    }
    if live.marks.is_some_and(|marks| marks.ring == Some(placed.id)) {
        canvas.stroke(rect, paint.radius, RING_THICKNESS, &Fill::Solid(live.ring));
    }
    if pressed.is_some() {
        canvas.pop_scale();
    }
    drawn
}

fn content<A>(
    canvas: &mut Canvas,
    node: &Node<A>,
    placed: &Placed,
    rect: Rect,
    live: &mut Live,
    hovered_since: Option<Instant>,
    custom: &mut DrawCustom,
) {
    match &node.kind {
        Kind::Text(spec) => draw_text(canvas, spec, rect, live, hovered_since),
        Kind::Icon(icon, color) => canvas.icon(*icon, rect, *color),
        Kind::Cover(spec) => cover(canvas, rect, &node.paint, spec, live),
        Kind::Image(spec) => image(canvas, rect, &node.paint, spec, live),
        Kind::Slider(spec) => slider(canvas, rect, placed.id, *spec, live),
        Kind::Wave(spec) => wave(canvas, rect, *spec, live),
        Kind::Progress(spec) => progress(canvas, rect, *spec, live),
        Kind::Custom(id) => custom(canvas, *id, rect),
        // Text boxes are drawn above, list rows are children.
        _ => {}
    }
}

fn draw_text(canvas: &mut Canvas, spec: &TextSpec, rect: Rect, live: &Live, hovered_since: Option<Instant>) {
    match spec.marquee {
        Marquee::Off => canvas.text_block(spec, rect),
        Marquee::Always => {
            let elapsed = live.elapsed();
            if canvas.text_marquee(spec, rect, elapsed, live.animations) {
                canvas.keep_moving();
            }
        }
        Marquee::OnHover => match hovered_since {
            Some(since) if live.animations => {
                let elapsed = live.now.saturating_duration_since(since).as_secs_f32();
                if canvas.text_marquee(spec, rect, elapsed, true) {
                    canvas.keep_moving();
                }
            }
            _ => canvas.text_block(spec, rect),
        },
    }
}

fn image(canvas: &mut Canvas, rect: Rect, paint: &Paint, spec: &ImageSpec, live: &mut Live) {
    let Some(pictures) = live.pictures.as_mut() else { return };
    let px = (rect.width.max(rect.height) * canvas.scale()).round().max(1.0) as u32;
    let Some(bitmap) = pictures.static_bitmap(canvas, spec.key, spec.bytes, px, spec.fit) else {
        return;
    };
    let place = match spec.fit {
        Fit::Cover => rect,
        Fit::Inside => {
            let side = rect.width.min(rect.height);
            Rect::new(rect.x + (rect.width - side) / 2.0, rect.y + (rect.height - side) / 2.0, side, side)
        }
    };
    canvas.bitmap_in(&bitmap, place, rect, paint.radius, 1.0);
}

/// One side of the thick slider: round at its outer end, nearly square (2) beside the handle.
fn slider_part(canvas: &mut Canvas, rect: Rect, outer_left: bool, color: Color) {
    canvas.push_clip(rect);
    // Longer than the part: the round end that sticks out is cut off by the clip.
    let long = rect.width + 16.0;
    let x = if outer_left { rect.x } else { rect.x - 16.0 };
    canvas.fill(Rect::new(x, rect.y, long, rect.height), rect.height / 2.0, &Fill::Solid(color));
    canvas.pop_clip();
}

fn slider(canvas: &mut Canvas, rect: Rect, id: layout::Id, spec: SliderSpec, live: &Live) {
    let value =
        live.marks.and_then(|marks| marks.sliders.get(&id).copied()).unwrap_or(spec.value).clamp(0.0, 1.0);
    let thumb = spec.thumb_diameter();
    let half = thumb / 2.0;
    let track_h = 4.0;
    let track_y = rect.y + (rect.height - track_h) / 2.0;
    let track_x = rect.x + half;
    let track_w = (rect.width - thumb).max(0.0);
    let active_color = if spec.enabled { spec.active } else { spec.disabled_color };
    let thumb_color = if spec.enabled { spec.thumb } else { spec.disabled_color };
    let track_color = if spec.enabled { spec.track } else { spec.disabled_color.with_alpha(0.18) };

    if spec.thick {
        // Track 16 high, a gap of 6 on each side of the 4 x 44 handle (`SliderDefaults`).
        let at = if canvas.right_to_left { 1.0 - value } else { value };
        let centre = track_x + track_w * at;
        let (left, right) = (centre - half - 6.0, centre + half + 6.0);
        let colors =
            if canvas.right_to_left { (track_color, active_color) } else { (active_color, track_color) };
        let y = rect.y + (rect.height - 16.0) / 2.0;
        let end = rect.x + rect.width;
        if left - rect.x > 0.5 {
            slider_part(canvas, Rect::new(rect.x, y, left - rect.x, 16.0), true, colors.0);
        }
        if end - right > 0.5 {
            slider_part(canvas, Rect::new(right, y, end - right, 16.0), false, colors.1);
        }
        // The dot at the far end of the part still to fill, when there is room for it.
        let (room, dot_x) = if canvas.right_to_left {
            (left - rect.x, rect.x + 8.0 - 2.0)
        } else {
            (end - right, end - 8.0 - 2.0)
        };
        if room > 16.0 {
            canvas.fill(Rect::new(dot_x, y + 6.0, 4.0, 4.0), ROUND, &Fill::Solid(active_color));
        }
        canvas.fill(Rect::new(centre - half, rect.y, thumb, rect.height), 2.0, &Fill::Solid(thumb_color));
        return;
    }

    canvas.fill(Rect::new(track_x, track_y, track_w, track_h), ROUND, &Fill::Solid(track_color));
    let active_w = track_w * value;
    let active_x = if canvas.right_to_left { track_x + track_w - active_w } else { track_x };
    if active_w > 0.5 {
        canvas.fill(Rect::new(active_x, track_y, active_w, track_h), ROUND, &Fill::Solid(active_color));
    }
    let thumb_x =
        if canvas.right_to_left { track_x + track_w - active_w - half } else { track_x + active_w - half };
    let thumb_y = rect.y + (rect.height - thumb) / 2.0;
    canvas.fill(Rect::new(thumb_x, thumb_y, thumb, thumb), ROUND, &Fill::Solid(thumb_color));
}

fn wave(canvas: &mut Canvas, rect: Rect, spec: WaveSpec, live: &Live) {
    if rect.width <= 1.0 {
        return;
    }
    let phase = if spec.animate && live.animations && spec.duration_ms > 0 {
        canvas.keep_moving();
        let period = spec.duration_ms as f32 / 1000.0;
        (live.elapsed() % period) / period * std::f32::consts::TAU
    } else {
        0.0
    };
    let mid = rect.y + rect.height / 2.0;
    let samples = ((rect.width / 2.5).ceil() as usize).clamp(16, 400);
    let points: Vec<Point> = (0..samples)
        .map(|i| {
            let part = i as f32 / (samples - 1) as f32;
            Point {
                x: rect.x + part * rect.width,
                y: mid + spec.amplitude * (part * std::f32::consts::TAU * spec.waves + phase).sin(),
            }
        })
        .collect();
    canvas.polyline(&points, spec.stroke_width, spec.color);
}

fn progress(canvas: &mut Canvas, rect: Rect, spec: ProgressSpec, live: &Live) {
    if spec.circular {
        let side = rect.width.min(rect.height);
        let radius = (side - spec.stroke) / 2.0;
        if radius <= 0.5 {
            return;
        }
        let centre = Point { x: rect.x + rect.width / 2.0, y: rect.y + rect.height / 2.0 };
        let top = -std::f32::consts::FRAC_PI_2;
        if let Some(value) = spec.value {
            let v = value.clamp(0.0, 1.0);
            if spec.track.a > 0.0 {
                canvas.arc(centre, radius, 0.0, std::f32::consts::TAU, spec.stroke, spec.track);
            }
            if v > 0.0 {
                canvas.arc(centre, radius, top, v * std::f32::consts::TAU, spec.stroke, spec.color);
            }
        } else {
            let angle = if live.animations {
                canvas.keep_moving();
                live.elapsed() * 4.2
            } else {
                0.0
            };
            let sweep = std::f32::consts::TAU * 0.7;
            canvas.arc(centre, radius, top + angle, sweep, spec.stroke, spec.color);
        }
        return;
    }
    // Linear progress bar.
    let height = spec.stroke.max(4.0).min(rect.height);
    let y = rect.y + (rect.height - height) / 2.0;
    canvas.fill(Rect::new(rect.x, y, rect.width, height), ROUND, &Fill::Solid(spec.track));
    if let Some(value) = spec.value {
        let w = rect.width * value.clamp(0.0, 1.0);
        let x = if canvas.right_to_left { rect.right() - w } else { rect.x };
        if w > 0.5 {
            canvas.fill(Rect::new(x, y, w, height), ROUND, &Fill::Solid(spec.color));
        }
    } else {
        let part = if live.animations {
            canvas.keep_moving();
            (live.elapsed() % 1.4) / 1.4
        } else {
            0.25
        };
        let band = rect.width * 0.35;
        let x = rect.x + (rect.width + band) * part - band;
        let left = x.max(rect.x);
        let right = (x + band).min(rect.right());
        if right > left {
            canvas.fill(Rect::new(left, y, right - left, height), ROUND, &Fill::Solid(spec.color));
        }
    }
}

/// The note on a flat ground, with the thin light edge, and the picture over it when it is
/// there.
fn cover(canvas: &mut Canvas, rect: Rect, paint: &Paint, spec: &CoverSpec, live: &mut Live) {
    canvas.fill(rect, paint.radius, &Fill::Solid(spec.background));
    let size = if rect.width < 96.0 { 22.0 } else { rect.width / 3.0 };
    let middle =
        Rect::new(rect.x + (rect.width - size) / 2.0, rect.y + (rect.height - size) / 2.0, size, size);
    canvas.icon(paint.cover_icon.unwrap_or(IconId::MusicNote), middle, spec.icon);
    let edge = Color::argb(0xFFFF_FFFF).with_alpha(dimens::COVER_BORDER_ALPHA);
    let edge = Fill::Solid(edge);
    if paint.cover_border {
        canvas.stroke(rect, paint.radius, dimens::COVER_BORDER_THICKNESS, &edge);
    }
    let Some(want) = want(spec, rect, canvas.scale()) else { return };
    let Some(pictures) = live.pictures.as_mut() else { return };
    if let Some((bitmap, solid)) = pictures.bitmap(canvas, &want, live.now, live.animations) {
        canvas.bitmap_in(&bitmap, rect, rect, paint.radius, solid);
        // The picture has the edge of its own, over the one of the box.
        if paint.cover_border {
            canvas.stroke(rect, paint.radius, dimens::COVER_BORDER_THICKNESS, &edge);
        }
        if solid < 1.0 {
            canvas.keep_moving();
        }
    }
}

/// The picture a cover of this rect shows.
fn want(spec: &CoverSpec, rect: Rect, scale: f32) -> Option<Want> {
    let url = spec.url.as_ref().filter(|url| !url.trim().is_empty())?;
    let side = rect.width.max(rect.height);
    (side >= 1.0).then(|| Want::new(url.clone(), side, scale))
}

/// Collects the ids of all visible glass panels in `node`, for [`Glass::retain`].
pub fn glass_on_screen<A>(node: &Node<A>, placed: &Placed, into: &mut HashSet<layout::Id>) {
    if node.paint.opacity <= 0.0 {
        return;
    }
    if node.paint.glass.is_some() {
        into.insert(placed.id);
    }
    for (child, placed) in node.children.iter().zip(&placed.children) {
        glass_on_screen(child, placed, into);
    }
}

/// The pictures of the covers that can be seen in `clip`, for [`Pictures::on_screen`].
pub fn covers_on_screen<A>(node: &Node<A>, placed: &Placed, clip: Rect, scale: f32, into: &mut Vec<Want>) {
    covers_in(node, placed, clip, 0.0, scale, into);
}

/// Like [`covers_on_screen`], but looks `margin_y` DIP past the bottom of vertical scroll views
/// so the next screen's covers can be prefetched while idle (step R4.2).
pub fn covers_ahead<A>(
    node: &Node<A>,
    placed: &Placed,
    clip: Rect,
    margin_y: f32,
    scale: f32,
    into: &mut Vec<Want>,
) {
    covers_in(node, placed, clip, margin_y.max(0.0), scale, into);
}

fn covers_in<A>(
    node: &Node<A>,
    placed: &Placed,
    clip: Rect,
    margin_y: f32,
    scale: f32,
    into: &mut Vec<Want>,
) {
    let check_clip =
        if margin_y > 0.0 { Rect::new(clip.x, clip.y, clip.width, clip.height + margin_y) } else { clip };
    if node.paint.opacity <= 0.0 || !meets(placed.bounds, check_clip) {
        return;
    }
    if let Kind::Cover(spec) = &node.kind
        && meets(placed.rect, check_clip)
        && let Some(want) = want(spec, inside(placed.rect, node.style.padding, false), scale)
        && !into.contains(&want)
    {
        into.push(want);
    }
    let vertical_scroll = placed.scroll.is_some_and(|s| !s.horizontal);
    let child_clip = if vertical_scroll && margin_y > 0.0 {
        let extended =
            Rect::new(placed.rect.x, placed.rect.y, placed.rect.width, placed.rect.height + margin_y);
        shared(check_clip, extended)
    } else if node.paint.clip || placed.scroll.is_some() {
        shared(check_clip, placed.rect)
    } else {
        clip
    };
    let next_margin = if vertical_scroll { 0.0 } else { margin_y };
    for (child, placed) in node.children.iter().zip(&placed.children) {
        covers_in(child, placed, child_clip, next_margin, scale, into);
    }
}

/// The room two rects share.
fn shared(a: Rect, b: Rect) -> Rect {
    let (x, y) = (a.x.max(b.x), a.y.max(b.y));
    Rect::new(x, y, (a.right().min(b.right()) - x).max(0.0), (a.bottom().min(b.bottom()) - y).max(0.0))
}

/// The rect without the padding.
fn inside(rect: Rect, padding: Edges, right_to_left: bool) -> Rect {
    let left = if right_to_left { padding.end } else { padding.start };
    Rect::new(
        rect.x + left,
        rect.y + padding.top,
        (rect.width - padding.horizontal()).max(0.0),
        (rect.height - padding.vertical()).max(0.0),
    )
}

fn grown(rect: Rect, by: f32) -> Rect {
    Rect::new(rect.x - by, rect.y - by, rect.width + 2.0 * by, rect.height + 2.0 * by)
}

/// True when the two share some room. A rect without width or height meets nothing, but its
/// children may stick out of it, and then its bounds are not empty.
fn meets(a: Rect, b: Rect) -> bool {
    a.x < b.right() && b.x < a.right() && a.y < b.bottom() && b.y < a.bottom()
}

/// Where a card sits in a stack of cards, which decides how bright its edges are.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Segment {
    Single,
    First,
    Middle,
    Last,
}

impl Segment {
    pub fn of(index: usize, count: usize) -> Self {
        match index {
            _ if count <= 1 => Segment::Single,
            0 => Segment::First,
            last if last + 1 == count => Segment::Last,
            _ => Segment::Middle,
        }
    }

    /// The solidity of the top and bottom edge.
    pub fn alphas(self) -> (f32, f32) {
        match self {
            Segment::Single => (0.20, 0.04),
            Segment::First => (0.20, 0.08),
            Segment::Middle => (0.08, 0.08),
            Segment::Last => (0.08, 0.04),
        }
    }
}

/// A panel of real glass (`glassPanel`): what is behind it blurred, in round corners, with the
/// light top and dark bottom edge.
pub fn glass_panel<A>(node: Node<A>, color: Color) -> Node<A> {
    let edge: Rc<[(f32, Color)]> = Rc::from([
        (0.0, Color::argb(0xFFFF_FFFF).with_alpha(0.20)),
        (1.0, Color::argb(0xFF00_0000).with_alpha(0.08)),
    ]);
    node.glass(color)
        .border(dimens::GLASS_BORDER_THICKNESS, Fill::Vertical(edge))
        .radius(dimens::GLASS_CORNER_RADIUS)
        .clip()
}

/// Glass without blurring (`yumaGlassCard`): a tint, a soft light from above, a light top edge
/// and a dark bottom edge.
pub fn glass_card<A>(node: Node<A>, colors: &Colors, segment: Segment) -> Node<A> {
    let (top, bottom) = segment.alphas();
    let white = Color::argb(0xFFFF_FFFF);
    let black = Color::argb(0xFF00_0000);
    let highlight: Rc<[(f32, Color)]> = Rc::from([
        (0.0, white.with_alpha(0.06)),
        (0.4, white.with_alpha(0.0)),
        (1.0, black.with_alpha(0.04)),
    ]);
    let edge: Rc<[(f32, Color)]> =
        Rc::from([(0.0, colors.glass_border.with_alpha(top)), (1.0, black.with_alpha(bottom))]);
    node.background(colors.glass_background)
        .overlay(Fill::Vertical(highlight))
        .border(dimens::GLASS_BORDER_THICKNESS, Fill::Vertical(edge))
        .radius(dimens::GLASS_CORNER_RADIUS)
        .clip()
}
