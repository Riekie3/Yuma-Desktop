// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// The glass cards are rebuilt from ui/yds/Modifiers.kt and Glass.kt; the cover from ui/yds/Cover.kt.

//! Draws a placed tree. What lies wholly outside the clip is skipped.
//!
//! The order within a node is Compose's: shadow, background, overlay, content, children, and the
//! edge over them all.

use std::rc::Rc;
use std::time::Instant;

use crate::canvas::{Canvas, LayerSpec};
use crate::geometry::{Point, Rect};
use crate::glass::{Glass, Panel};
use crate::icons::IconId;
use crate::interact::Marks;
use crate::layout::{self, Placed};
use crate::node::{Border, CoverSpec, CustomId, Edges, Fill, Kind, Node, Paint, ROUND};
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
    /// False with "Disable animations": nothing fades in.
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
        Self {
            now: Instant::now(),
            animations: true,
            pictures: None,
            glass: None,
            blur: dimens::BLUR_RADIUS_DEFAULT,
            behind: 0,
            marks: None,
            ring: Color::argb(0xFFFF_FFFF),
        }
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
    if let Some(color) = paint.hover
        && live.marks.is_some_and(|marks| marks.hover.contains(&placed.id))
    {
        canvas.fill(rect, paint.radius, &Fill::Solid(color));
    }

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
    content(canvas, node, inside(rect, node.style.padding, canvas.right_to_left), live, custom);
    // A row that is being carried is drawn last, over its neighbours.
    let carried = live.marks.and_then(|marks| marks.carried);
    let (mut over, rest): (Vec<_>, Vec<_>) =
        node.children.iter().zip(&placed.children).partition(|(_, placed)| Some(placed.id) == carried);
    for (child, placed) in rest.into_iter().chain(over.drain(..)) {
        let shift = live.marks.and_then(|marks| marks.shifts.get(&placed.id).copied());
        if let Some(down) = shift {
            canvas.push_shift(down);
        }
        drawn += paint_live(canvas, child, placed, live, custom);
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

fn content<A>(canvas: &mut Canvas, node: &Node<A>, rect: Rect, live: &mut Live, custom: &mut DrawCustom) {
    match &node.kind {
        Kind::Text(spec) => canvas.text_block(spec, rect),
        Kind::Icon(icon, color) => canvas.icon(*icon, rect, *color),
        Kind::Cover(spec) => cover(canvas, rect, &node.paint, spec, live),
        Kind::Custom(id) => custom(canvas, *id, rect),
        // Text boxes are drawn above, list rows are children; sliders come with R3.3.
        _ => {}
    }
}

/// The note on a flat ground, with the thin light edge, and the picture over it when it is
/// there.
fn cover(canvas: &mut Canvas, rect: Rect, paint: &Paint, spec: &CoverSpec, live: &mut Live) {
    canvas.fill(rect, paint.radius, &Fill::Solid(spec.background));
    let size = if rect.width < 96.0 { 22.0 } else { rect.width / 3.0 };
    let middle =
        Rect::new(rect.x + (rect.width - size) / 2.0, rect.y + (rect.height - size) / 2.0, size, size);
    canvas.icon(IconId::MusicNote, middle, spec.icon);
    let edge = Color::argb(0xFFFF_FFFF).with_alpha(dimens::COVER_BORDER_ALPHA);
    let edge = Fill::Solid(edge);
    canvas.stroke(rect, paint.radius, dimens::COVER_BORDER_THICKNESS, &edge);
    let Some(want) = want(spec, rect, canvas.scale()) else { return };
    let Some(pictures) = live.pictures.as_mut() else { return };
    if let Some((bitmap, solid)) = pictures.bitmap(canvas, &want, live.now, live.animations) {
        canvas.bitmap_in(&bitmap, rect, rect, paint.radius, solid);
        // The picture has the edge of its own, over the one of the box.
        canvas.stroke(rect, paint.radius, dimens::COVER_BORDER_THICKNESS, &edge);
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

/// The pictures of the covers that can be seen in `clip`, for [`Pictures::on_screen`].
pub fn covers_on_screen<A>(node: &Node<A>, placed: &Placed, clip: Rect, scale: f32, into: &mut Vec<Want>) {
    if node.paint.opacity <= 0.0 || !meets(placed.bounds, clip) {
        return;
    }
    if let Kind::Cover(spec) = &node.kind
        && meets(placed.rect, clip)
        && let Some(want) = want(spec, inside(placed.rect, node.style.padding, false), scale)
        && !into.contains(&want)
    {
        into.push(want);
    }
    let clip = if node.paint.clip || placed.scroll.is_some() { shared(clip, placed.rect) } else { clip };
    for (child, placed) in node.children.iter().zip(&placed.children) {
        covers_on_screen(child, placed, clip, scale, into);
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
