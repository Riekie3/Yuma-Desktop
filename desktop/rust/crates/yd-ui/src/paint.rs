// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// The glass cards are rebuilt from ui/yds/Modifiers.kt and Glass.kt; the cover from ui/yds/Cover.kt.

//! Draws a placed tree. What lies wholly outside the clip is skipped.
//!
//! The order within a node is Compose's: shadow, background, overlay, content, children, and the
//! edge over them all.

use std::rc::Rc;

use crate::canvas::{Canvas, LayerSpec};
use crate::geometry::Rect;
use crate::icons::IconId;
use crate::layout::Placed;
use crate::node::{Border, CustomId, Edges, Fill, Kind, Node, Paint};
use crate::theme::{Color, Colors, dimens};

/// Draws [`crate::node::Kind::Custom`] parts into their rect.
pub type DrawCustom<'a> = dyn FnMut(&mut Canvas, CustomId, Rect) + 'a;

/// Draws the tree as it was placed. Returns how many nodes were drawn.
pub fn paint<A>(canvas: &mut Canvas, node: &Node<A>, placed: &Placed, custom: &mut DrawCustom) -> usize {
    let paint = &node.paint;
    // A shadow reaches outside the node.
    let reach = paint.shadow.map_or(0.0, |s| s.blur + s.dx.abs().max(s.dy.abs()));
    if paint.opacity <= 0.0 || !meets(grown(placed.bounds, reach), canvas.visible()) {
        return 0;
    }
    let rect = placed.rect;
    let mut drawn = 1;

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
    if let Some(fill) = &paint.background {
        canvas.fill(rect, paint.radius, fill);
    }
    if let Some(fill) = &paint.overlay {
        canvas.fill(rect, paint.radius, fill);
    }

    // A scroll cuts off what has moved out of it.
    let clip = paint.clip || placed.scroll.is_some();
    let round = clip && paint.radius > 0.0;
    if round {
        canvas.push_layer(LayerSpec { rect, radius: paint.radius, opacity: 1.0, mask: None });
    } else if clip {
        canvas.push_clip(rect);
    }

    content(canvas, node, inside(rect, node.style.padding, canvas.right_to_left), custom);
    for (child, placed) in node.children.iter().zip(&placed.children) {
        drawn += self::paint(canvas, child, placed, custom);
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
    drawn
}

fn content<A>(canvas: &mut Canvas, node: &Node<A>, rect: Rect, custom: &mut DrawCustom) {
    match &node.kind {
        Kind::Text(spec) => canvas.text_block(spec, rect),
        Kind::Icon(icon, color) => canvas.icon(*icon, rect, *color),
        Kind::Cover(spec) => cover(canvas, rect, &node.paint, spec.background, spec.icon),
        Kind::Custom(id) => custom(canvas, *id, rect),
        // Lists, text boxes and sliders come with their steps (R3.1 to R3.3).
        _ => {}
    }
}

/// A cover without its picture: the note on a flat ground, with the thin light edge.
fn cover(canvas: &mut Canvas, rect: Rect, paint: &Paint, background: Color, icon: Color) {
    canvas.fill(rect, paint.radius, &Fill::Solid(background));
    let size = if rect.width < 96.0 { 22.0 } else { rect.width / 3.0 };
    let middle =
        Rect::new(rect.x + (rect.width - size) / 2.0, rect.y + (rect.height - size) / 2.0, size, size);
    canvas.icon(IconId::MusicNote, middle, icon);
    let edge = Color::argb(0xFFFF_FFFF).with_alpha(dimens::COVER_BORDER_ALPHA);
    canvas.stroke(rect, paint.radius, dimens::COVER_BORDER_THICKNESS, &Fill::Solid(edge));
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
