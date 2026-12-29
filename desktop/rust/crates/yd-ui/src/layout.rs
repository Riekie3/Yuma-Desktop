// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Measures and places a tree of nodes.
//!
//! Widths are decided from the top down, heights from the bottom up. First every node says how
//! narrow it can get and how wide it would like to be; then each parent hands its children their
//! width and learns their height.
//!
//! **Too little room** has one rule: parts that fill shrink first, then the parts that hug (texts
//! end in "…"), the widest first; a fixed size never shrinks. Heights are never squeezed: what
//! does not fit sticks out and is cut off where a parent clips.
//!
//! Right-to-left languages are mirrored once, at the end. Edges fall on whole pixels.

use std::collections::{HashMap, HashSet};
use std::hash::{DefaultHasher, Hash, Hasher};

use crate::geometry::{Rect, Size};
use crate::node::{Align, Arrange, InputSpec, Kind, Length, Node, TextSpec};
use crate::rows::{self, Lines, OVER};
use crate::textbox::TRAILING_GAP;

/// Which node this is, from one build to the next: from its key, or else from where it stands.
pub type Id = u64;

/// Asks how large a text is. The window asks DirectWrite; tests use made-up letters.
pub trait MeasureText {
    /// The size of the text with at most `width` (none: as wide as it likes), as the lines of
    /// its `max_lines` allow.
    fn measure(&mut self, spec: &TextSpec, width: Option<f32>) -> Size;
}

/// What a node keeps between builds.
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct NodeState {
    /// How far a `Scroll`, list or grid is moved, in DIP.
    pub scroll: f32,
    /// The first row seen in a list, so that rows added above it do not move it.
    pub anchor: Option<Anchor>,
    /// A list is asked to show this item at the next layout.
    pub want: Option<u32>,
    /// A list builds this item wherever it is: it is being carried with the mouse.
    pub pin: Option<u32>,
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Anchor {
    /// The key of the row, as a number ([`rows::mark`]).
    mark: u64,
    item: u32,
    /// Where its line started.
    top: f32,
}

pub type States = HashMap<Id, NodeState>;

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Scrolled {
    pub offset: f32,
    /// The length of everything inside, and of the part that is seen.
    pub content: f32,
    pub viewport: f32,
    pub horizontal: bool,
    /// In a list or grid: how many items there are and how many stand in a line. Else 0.
    pub items: u32,
    pub per_line: u32,
}

/// Where a node ended up. The children are in the order of the node's children.
#[derive(Clone, Debug, PartialEq)]
pub struct Placed {
    pub id: Id,
    /// In DIP, from the top left of the window.
    pub rect: Rect,
    /// The rect and everything inside that sticks out of it: outside this nothing is drawn.
    pub bounds: Rect,
    pub scroll: Option<Scrolled>,
    /// Which item of its list or grid this row is.
    pub item: Option<u32>,
    pub children: Vec<Placed>,
}

impl Placed {
    /// The node with this id, anywhere below.
    pub fn find(&self, id: Id) -> Option<&Placed> {
        if self.id == id {
            return Some(self);
        }
        self.children.iter().find_map(|child| child.find(id))
    }
}

/// The settings of one layout.
#[derive(Clone, Copy, Debug)]
pub struct Options {
    /// Pixels per DIP.
    pub scale: f32,
    pub right_to_left: bool,
}

/// The width of the thumb of a scroll bar, and the room on each side of it.
pub const BAR_WIDTH: f32 = 6.0;
pub const BAR_MARGIN: f32 = 2.0;
const BAR_LEAST: f32 = 32.0;

/// The strip a scroll bar runs in, at the end side of `rect`, and its thumb. None: there is
/// nothing to scroll, or it goes sideways.
pub fn scroll_bar(rect: Rect, scroll: &Scrolled, right_to_left: bool) -> Option<(Rect, Rect)> {
    let most = scroll.content - scroll.viewport;
    if scroll.horizontal || most <= 0.5 || rect.height <= 0.0 {
        return None;
    }
    let width = BAR_WIDTH + 2.0 * BAR_MARGIN;
    let x = if right_to_left { rect.x } else { rect.right() - width };
    let track = Rect::new(x, rect.y, width, rect.height);
    let length = (rect.height * scroll.viewport / scroll.content).max(BAR_LEAST).min(rect.height);
    let y = rect.y + (rect.height - length) * (scroll.offset / most).clamp(0.0, 1.0);
    Some((track, Rect::new(x + BAR_MARGIN, y, BAR_WIDTH, length)))
}

/// Places `root` into `area`. `root` takes the whole area, whatever its own size says. The rows of
/// lists and grids are built here, into the tree.
pub fn place<A>(
    root: &mut Node<A>,
    area: Rect,
    options: Options,
    text: &mut dyn MeasureText,
    states: &mut States,
) -> Placed {
    let mut layouter =
        Layouter { text, states, scale: options.scale.max(0.01), right_to_left: options.right_to_left };
    let id = child_id(0, root, 0);
    let info = layouter.intrinsic(root);
    let exact = Some(area.height);
    let mut placed = layouter.lay(root, &info, id, area.width, exact, area.height);
    placed.rect = Rect::new(area.x, area.y, area.width, area.height);
    finish(&mut placed, (0.0, 0.0), area, options);
    placed
}

/// The id of a node: from its parent and its key, or its place among the parent's children.
pub fn child_id<A>(parent: Id, node: &Node<A>, index: usize) -> Id {
    let mut hasher = DefaultHasher::new();
    parent.hash(&mut hasher);
    match &node.key {
        Some(key) => key.hash(&mut hasher),
        None => (index, std::mem::discriminant(&node.kind)).hash(&mut hasher),
    }
    hasher.finish()
}

/// The ids of a node's children. Two equal keys would be one node: the second gets another id and
/// is reported.
pub fn child_ids<A>(parent: Id, children: &[Node<A>], duplicates: &mut Vec<Id>) -> Vec<Id> {
    let mut seen = HashSet::new();
    children
        .iter()
        .enumerate()
        .map(|(index, child)| {
            let mut id = child_id(parent, child, index);
            if !seen.insert(id) {
                duplicates.push(id);
                #[cfg(debug_assertions)]
                eprintln!("two nodes with the key {:?}", child.key);
                let mut hasher = DefaultHasher::new();
                (id, index).hash(&mut hasher);
                id = hasher.finish();
                seen.insert(id);
            }
            id
        })
        .collect()
}

/// From places within the parent to places in the window: mirrored, on whole pixels, with bounds.
fn finish(placed: &mut Placed, origin: (f32, f32), area: Rect, options: Options) {
    let x = origin.0 + placed.rect.x;
    let y = origin.1 + placed.rect.y;
    placed.rect.x = x;
    placed.rect.y = y;
    // Children first: they count from this node's place before it is mirrored and rounded.
    let mut bounds: Option<Rect> = None;
    for child in &mut placed.children {
        finish(child, (x, y), area, options);
        bounds = Some(bounds.map_or(child.bounds, |bounds| union(bounds, child.bounds)));
    }
    placed.rect = settle(placed.rect, area, options);
    // A scroll shows nothing outside itself.
    placed.bounds = match bounds {
        Some(bounds) if placed.scroll.is_none() => union(placed.rect, bounds),
        _ => placed.rect,
    };
}

/// Mirrors a rect for right-to-left languages and puts its edges on pixels.
fn settle(mut rect: Rect, area: Rect, options: Options) -> Rect {
    if options.right_to_left {
        rect.x = area.x + area.width - (rect.x - area.x) - rect.width;
    }
    let scale = options.scale.max(0.01);
    // A half pixel goes the same way in both directions, so neighbours stay flush.
    let snap = |value: f32| (value * scale + 0.5 + 0.001).floor() / scale;
    let (left, top) = (snap(rect.x), snap(rect.y));
    Rect::new(left, top, snap(rect.x + rect.width) - left, snap(rect.y + rect.height) - top)
}

fn union(a: Rect, b: Rect) -> Rect {
    let x = a.x.min(b.x);
    let y = a.y.min(b.y);
    Rect::new(x, y, a.right().max(b.right()) - x, a.bottom().max(b.bottom()) - y)
}

/// How narrow a node can get and how wide it would like to be. Infinity: as wide as there is.
struct Info {
    min: f32,
    natural: f32,
    children: Vec<Info>,
}

/// The room inside a node: its width, its height if decided, and the most and least height.
#[derive(Clone, Copy)]
struct Room {
    inner: f32,
    exact: Option<f32>,
    most: f32,
    least: f32,
}

struct Layouter<'a> {
    text: &'a mut dyn MeasureText,
    states: &'a mut States,
    scale: f32,
    right_to_left: bool,
}

fn clamp(value: f32, least: f32, most: f32) -> f32 {
    value.min(most).max(least)
}

impl Layouter<'_> {
    /// Up to a whole pixel, so that a text given its own width is not cut.
    fn up(&self, value: f32) -> f32 {
        (value * self.scale - 0.001).ceil() / self.scale
    }

    fn intrinsic<A>(&mut self, node: &Node<A>) -> Info {
        // The rows of a list are measured when they are built.
        let rows = matches!(node.kind, Kind::List(_) | Kind::Grid(_));
        let children: Vec<Info> =
            if rows { Vec::new() } else { node.children.iter().map(|child| self.intrinsic(child)).collect() };
        let style = &node.style;
        let padding = style.padding.horizontal();
        let gaps = style.gap * children.len().saturating_sub(1) as f32;
        let widest = |pick: fn(&Info) -> f32| children.iter().map(pick).fold(0.0, f32::max);
        let sum = |pick: fn(&Info) -> f32| children.iter().map(pick).sum::<f32>();

        let (min, natural) = match style.width {
            Length::Fixed(width) => (width, width),
            Length::Fill(_) => (0.0, f32::INFINITY),
            Length::Hug => {
                let (min, natural) = match &node.kind {
                    Kind::Text(spec) => {
                        let width = self.text.measure(spec, None).width;
                        (0.0, self.up(width))
                    }
                    Kind::Row => (sum(|c| c.min) + gaps, sum(|c| c.natural) + gaps),
                    Kind::Scroll(spec) if spec.horizontal => (0.0, sum(|c| c.natural) + gaps),
                    Kind::Wrap => (widest(|c| c.min), sum(|c| c.natural) + gaps),
                    Kind::Column | Kind::Stack | Kind::Scroll(_) => {
                        (widest(|c| c.min), widest(|c| c.natural))
                    }
                    // A list, slider, wave and linear progress take what there is.
                    Kind::List(_) | Kind::Grid(_) | Kind::Input(_) | Kind::Slider(_) | Kind::Wave(_) => {
                        (0.0, f32::INFINITY)
                    }
                    Kind::Progress(spec) if !spec.circular => (0.0, f32::INFINITY),
                    Kind::Progress(_) => (40.0, 40.0),
                    Kind::Icon(icon, _) => (icon.data().width, icon.data().width),
                    Kind::Cover(_) | Kind::Image(_) | Kind::Custom(_) => (0.0, 0.0),
                };
                match (style.aspect, style.height) {
                    // As wide as the height asks for.
                    (Some(aspect), Length::Fixed(height)) => (height * aspect, height * aspect),
                    // As wide as there is; the height follows.
                    (Some(_), _) => (0.0, f32::INFINITY),
                    _ => (min + padding, natural + padding),
                }
            }
        };
        Info {
            min: clamp(min, style.min_width, style.max_width),
            natural: clamp(natural, style.min_width, style.max_width),
            children,
        }
    }

    /// The width a child of a column or stack gets out of `room`.
    fn across<A>(&self, child: &Node<A>, info: &Info, room: f32) -> f32 {
        let style = &child.style;
        let width = match style.width {
            Length::Fixed(width) => width,
            Length::Fill(part) => room * part.min(1.0),
            Length::Hug => info.natural.min(room),
        };
        clamp(width, style.min_width, style.max_width)
    }

    /// Lays out a node of the given width. `exact` is a height the parent has decided, `most` the
    /// largest height there is room for (infinity inside a scroll). The result's rect has the
    /// size; its children's rects count from its top left.
    fn lay<A>(
        &mut self,
        node: &mut Node<A>,
        info: &Info,
        id: Id,
        mut width: f32,
        exact: Option<f32>,
        most: f32,
    ) -> Placed {
        let style = node.style;
        let most = most.min(style.max_height);
        let mut exact = exact.or(match style.height {
            Length::Fixed(height) => Some(height),
            Length::Fill(part) if most.is_finite() => Some(most * part.min(1.0)),
            _ => None,
        });
        if let Some(aspect) = style.aspect
            && !matches!(style.height, Length::Fixed(_))
            && aspect > 0.0
        {
            let mut height = width / aspect;
            if height > most {
                height = most;
                width = height * aspect;
            }
            exact = Some(height);
        }
        let exact = exact.map(|height| clamp(height, style.min_height, style.max_height));

        let padding = style.padding;
        let inner = (width - padding.horizontal()).max(0.0);
        // The height of the room inside: decided, or the most there may be.
        let inner_exact = exact.map(|height| (height - padding.vertical()).max(0.0));
        let inner_most = inner_exact.unwrap_or_else(|| (most - padding.vertical()).max(0.0));
        // Children are centred and spread within the smallest height too.
        let least = (style.min_height - padding.vertical()).max(0.0);
        let room = Room { inner, exact: inner_exact, most: inner_most, least };

        let mut duplicates = Vec::new();
        let rows = matches!(node.kind, Kind::List(_) | Kind::Grid(_));
        let ids = if rows { Vec::new() } else { child_ids(id, &node.children, &mut duplicates) };
        let mut scroll = None;
        // Scrolls first: they borrow the node in their own way.
        let lazy = rows.then(|| self.lazy(node, id, inner, inner_exact, inner_most));
        let (mut children, content) = if let Some((children, height, scrolled)) = lazy {
            scroll = Some(scrolled);
            (children, height)
        } else {
            match &node.kind {
                Kind::Row => self.row(node, info, &ids, room),
                Kind::Column => self.column(node, info, &ids, room),
                Kind::Stack => self.stack(node, info, &ids, room),
                Kind::Wrap => self.wrap(node, info, &ids, inner, inner_most),
                Kind::Scroll(spec) => {
                    let spec = *spec;
                    let wanted = self.states.get(&id).map_or(0.0, |state| state.scroll);
                    let (mut children, viewport, along, height) = if spec.horizontal {
                        let (children, along, height) =
                            self.sideways(node, info, &ids, inner, inner_exact, inner_most);
                        (children, inner, along, height)
                    } else {
                        // No end downwards: fill is hug there.
                        let (children, along) =
                            self.column(node, info, &ids, Room { exact: None, most: f32::INFINITY, ..room });
                        let viewport = inner_exact.unwrap_or_else(|| along.min(inner_most));
                        (children, viewport, along, viewport)
                    };
                    let offset = clamp(wanted, 0.0, (along - viewport).max(0.0));
                    self.states.entry(id).or_default().scroll = offset;
                    for child in &mut children {
                        if spec.horizontal {
                            child.rect.x -= offset;
                        } else {
                            child.rect.y -= offset;
                        }
                    }
                    let horizontal = spec.horizontal;
                    scroll = Some(Scrolled {
                        offset,
                        content: along,
                        viewport,
                        horizontal,
                        items: 0,
                        per_line: 0,
                    });
                    (children, height)
                }
                Kind::Text(spec) => {
                    let height = if spec.max_lines == 1 {
                        spec.style.line_height
                    } else {
                        // Whole pixels, downwards: the drawn box may be that much narrower.
                        let whole = (inner * self.scale + 0.001).floor() / self.scale;
                        self.text.measure(spec, Some(whole)).height
                    };
                    (Vec::new(), self.up(height))
                }
                Kind::Icon(icon, _) => (Vec::new(), icon.data().height),
                Kind::Cover(_) | Kind::Image(_) => (Vec::new(), inner),
                Kind::Input(spec) => {
                    let spec = spec.clone();
                    (self.trailing(node, info, &ids, inner, &spec), spec.height())
                }
                Kind::Slider(spec) => (Vec::new(), spec.height()),
                Kind::Wave(spec) => (Vec::new(), (spec.amplitude * 2.0 + spec.stroke_width).max(16.0)),
                Kind::Progress(spec) => {
                    let height = if spec.circular { inner.max(16.0) } else { spec.stroke.max(4.0) };
                    (Vec::new(), height)
                }
                // Lists and grids were done above.
                Kind::List(_) | Kind::Grid(_) | Kind::Custom(_) => (Vec::new(), 0.0),
            }
        };

        // Content that does not fit sticks out; only the node's own limits hold it.
        let height =
            exact.unwrap_or_else(|| clamp(content + padding.vertical(), style.min_height, style.max_height));
        for child in &mut children {
            child.rect.x += padding.start;
            child.rect.y += padding.top;
        }
        let rect = Rect::new(0.0, 0.0, width, height);
        Placed { id, rect, bounds: rect, scroll, item: None, children }
    }

    /// The rows of a list or grid that are near the part that is seen: built into the node and
    /// placed. Returns their places, the height of the whole node inside, and the scroll.
    fn lazy<A>(
        &mut self,
        node: &mut Node<A>,
        id: Id,
        inner: f32,
        exact: Option<f32>,
        most: f32,
    ) -> (Vec<Placed>, f32, Scrolled) {
        node.children.clear();
        let (count, row, key, header, horizontal, extent) = match &node.kind {
            Kind::List(spec) => (
                spec.count,
                spec.row.clone(),
                spec.key.clone(),
                spec.header.clone().filter(|_| !spec.horizontal),
                spec.horizontal,
                spec.extent,
            ),
            Kind::Grid(spec) => (spec.count, spec.cell.clone(), spec.key.clone(), None, false, 0.0),
            _ => unreachable!("only lists and grids come here"),
        };
        let gap = node.style.gap;
        let Some(mut lines) = Lines::of(node, inner) else {
            unreachable!("only lists and grids come here")
        };
        if let Kind::List(spec) = &node.kind
            && let Some(which) = spec.measured.clone()
            && !spec.horizontal
        {
            let mut heights = Vec::new();
            for item in (0..count).filter(|&item| which(item)) {
                let mut built = row(item);
                built.key = Some(key(item));
                let id = child_ids(id, std::slice::from_ref(&built), &mut Vec::new())[0];
                let info = self.intrinsic(&built);
                let placed = self.lay(&mut built, &info, id, inner, None, f32::INFINITY);
                heights.push((item, placed.rect.height));
            }
            let known = spec.lengths.clone();
            let extent = spec.extent;
            lines = Lines::uneven(count, gap, move |item| {
                match heights.binary_search_by_key(&item, |&(at, _)| at) {
                    Ok(at) => heights[at].1,
                    Err(_) => known.as_ref().map_or(extent, |length| length(item)),
                }
            });
        }
        let total = lines.total();
        // The length of the part that is seen. Inside a scroll there is no end to it, and every
        // row is built: a long list must not be put into one.
        let viewport = match exact {
            _ if horizontal => inner,
            Some(height) => height,
            None => total.min(most),
        };
        let state = self.states.get(&id).copied().unwrap_or_default();
        let mut offset = state.scroll;
        // Rows were added or removed above: the one that was first stays where it was.
        if let Some(anchor) = state.anchor
            && let Some(at) = rows::find(&key, count, anchor.item as usize, anchor.mark)
        {
            offset += lines.top(lines.line_of(at)) - anchor.top;
        }
        if let Some(want) = state.want {
            offset = lines.show(want as usize, offset, viewport);
        }
        let offset = clamp(offset, 0.0, (total - viewport).max(0.0));

        let (first, last) = (lines.line_at(offset), lines.line_at(offset + viewport - 0.01));
        let columns = lines.per_line;
        let seen = first.saturating_sub(OVER) * columns..((last + OVER + 1) * columns).min(count);
        let mut items: Vec<usize> = seen.collect();
        if let Some(pin) = state.pin.map(|pin| pin as usize)
            && pin < count
            && !items.contains(&pin)
        {
            items.push(pin);
            items.sort_unstable();
        }
        // The header of the rows at the top stands at the top, until the next one pushes it away.
        // It is built last, so that it lies over them.
        let mut stuck = None;
        if let Some(header) = &header
            && count > 0
            && let Some(at) = (0..=first.min(count - 1)).rev().find(|&at| header(at))
        {
            let length = lines.length(at);
            let mut y = (lines.top(at) - offset).max(0.0);
            let next = (at + 1..=(last + 1).min(count - 1)).find(|&next| header(next));
            if let Some(next) = next {
                y = y.min(lines.top(next) - offset - length);
            }
            items.retain(|&item| item != at);
            items.push(at);
            stuck = Some((at, y));
        }

        let width = if horizontal {
            extent
        } else {
            ((inner - gap * (columns - 1) as f32) / columns as f32).max(0.0)
        };
        node.children = items
            .iter()
            .map(|&item| {
                let mut built = row(item);
                built.key = Some(key(item));
                built
            })
            .collect();
        let ids = child_ids(id, &node.children, &mut Vec::new());
        let mut placed: Vec<Placed> = Vec::with_capacity(items.len());
        for ((child, &item), child_id) in node.children.iter_mut().zip(&items).zip(ids) {
            let line = lines.line_of(item);
            let info = self.intrinsic(child);
            let mut row = if horizontal {
                self.lay(child, &info, child_id, extent, exact, exact.unwrap_or(most))
            } else {
                let length = lines.length(line);
                self.lay(child, &info, child_id, width, Some(length), length)
            };
            row.item = Some(item as u32);
            let along = match stuck {
                Some((at, y)) if at == item => y,
                _ => lines.top(line) - offset,
            };
            if horizontal {
                row.rect.x = along;
            } else {
                row.rect.x = (item % columns) as f32 * (width + gap);
                row.rect.y = along;
            }
            placed.push(row);
        }

        let height = match exact {
            _ if !horizontal => viewport,
            Some(height) => height,
            None => placed.iter().map(|row| row.rect.height).fold(0.0, f32::max),
        };
        let anchor = (count > 0).then(|| {
            let item = (first * columns).min(count - 1);
            Anchor { mark: rows::mark(&key(item)), item: item as u32, top: lines.top(first) }
        });
        let state = self.states.entry(id).or_default();
        (state.scroll, state.anchor, state.want) = (offset, anchor, None);
        let scrolled = Scrolled {
            offset,
            content: total,
            viewport,
            horizontal,
            items: count as u32,
            per_line: columns as u32,
        };
        (placed, height, scrolled)
    }

    /// What stands at the end of a text box, in the middle of its height.
    fn trailing<A>(
        &mut self,
        node: &mut Node<A>,
        info: &Info,
        ids: &[Id],
        inner: f32,
        spec: &InputSpec,
    ) -> Vec<Placed> {
        let mut placed: Vec<Placed> = Vec::with_capacity(node.children.len());
        for (index, child) in node.children.iter_mut().enumerate() {
            let info = &info.children[index];
            let width = self.across(child, info, inner);
            placed.push(self.lay(child, info, ids[index], width, None, spec.box_height()));
        }
        let mut x = inner - placed.iter().map(|p| p.rect.width).sum::<f32>() - TRAILING_GAP;
        for child in &mut placed {
            child.rect.x = x;
            child.rect.y = spec.top() + (spec.box_height() - child.rect.height) / 2.0;
            x += child.rect.width;
        }
        placed
    }

    /// The widths of the children of a row.
    fn share<A>(&self, children: &[Node<A>], infos: &[Info], room: f32) -> Vec<f32> {
        let mut widths = vec![0.0; children.len()];
        let mut flex: Vec<(usize, f32)> = Vec::new();
        let mut hug: Vec<usize> = Vec::new();
        let mut taken = 0.0;
        for (index, (child, info)) in children.iter().zip(infos).enumerate() {
            let style = &child.style;
            match style.width {
                Length::Fixed(width) => {
                    widths[index] = clamp(width, style.min_width, style.max_width);
                    taken += widths[index];
                }
                Length::Fill(weight) => flex.push((index, weight.max(0.0))),
                // A part that hugs something which fills behaves as if it filled.
                Length::Hug if info.natural.is_infinite() => flex.push((index, 1.0)),
                Length::Hug => hug.push(index),
            }
        }
        let flex_least: f32 = flex.iter().map(|&(index, _)| infos[index].min).sum();
        let hug_natural: f32 = hug.iter().map(|&index| infos[index].natural).sum();
        if room - taken - hug_natural >= flex_least {
            for &index in &hug {
                widths[index] = infos[index].natural;
            }
            // Those that cannot take their share keep their limit; the others share again.
            let mut rest = room - taken - hug_natural;
            while !flex.is_empty() {
                let weights: f32 = flex.iter().map(|&(_, weight)| weight).sum();
                let unit = if weights > 0.0 { rest / weights } else { 0.0 };
                let limit = flex.iter().position(|&(index, weight)| {
                    let share = unit * weight;
                    share < infos[index].min || share > children[index].style.max_width
                });
                match limit {
                    Some(at) => {
                        let (index, weight) = flex.remove(at);
                        widths[index] =
                            clamp(unit * weight, infos[index].min, children[index].style.max_width);
                        rest = (rest - widths[index]).max(0.0);
                    }
                    None => {
                        for &(index, weight) in &flex {
                            widths[index] = (unit * weight).max(0.0);
                        }
                        break;
                    }
                }
            }
        } else {
            for &(index, _) in &flex {
                widths[index] = infos[index].min;
            }
            // Cut the widest first: everything gets the same largest width.
            let mut rest = room - taken - flex_least;
            while !hug.is_empty() {
                let level = (rest / hug.len() as f32).max(0.0);
                let fits = hug.iter().position(|&index| infos[index].natural <= level);
                let needs = hug.iter().position(|&index| infos[index].min > level);
                let (at, width) = match (fits, needs) {
                    (Some(at), _) => (at, infos[hug[at]].natural),
                    (None, Some(at)) => (at, infos[hug[at]].min),
                    (None, None) => {
                        for &index in &hug {
                            widths[index] = level;
                        }
                        break;
                    }
                };
                widths[hug.remove(at)] = width;
                rest -= width;
            }
        }
        widths
    }

    fn row<A>(&mut self, node: &mut Node<A>, info: &Info, ids: &[Id], room: Room) -> (Vec<Placed>, f32) {
        let Room { inner, exact, most, least } = room;
        let style = &node.style;
        let gaps = style.gap * node.children.len().saturating_sub(1) as f32;
        let widths = self.share(&node.children, &info.children, inner - gaps);
        let mut placed: Vec<Placed> = node
            .children
            .iter_mut()
            .enumerate()
            .map(|(index, child)| {
                self.lay(child, &info.children[index], ids[index], widths[index], None, most)
            })
            .collect();
        let height = exact.unwrap_or_else(|| placed.iter().map(|p| p.rect.height).fold(least, f32::max));
        let used: f32 = placed.iter().map(|p| p.rect.width).sum::<f32>() + gaps;
        let (mut x, between) = arranged(style.arrange, inner - used, placed.len());
        for (child, placed) in node.children.iter().zip(&mut placed) {
            placed.rect.x = x;
            placed.rect.y = aligned(child.style.self_y.unwrap_or(style.align_y), height - placed.rect.height);
            x += placed.rect.width + style.gap + between;
        }
        (placed, height)
    }

    /// The children of a sideways scroll: each as wide as it likes. Returns their places, the
    /// length of them all and the height.
    fn sideways<A>(
        &mut self,
        node: &mut Node<A>,
        info: &Info,
        ids: &[Id],
        inner: f32,
        exact: Option<f32>,
        most: f32,
    ) -> (Vec<Placed>, f32, f32) {
        let style = &node.style;
        let mut placed: Vec<Placed> = Vec::with_capacity(node.children.len());
        for (index, child) in node.children.iter_mut().enumerate() {
            let info = &info.children[index];
            // No end to the right: fill is as wide as it likes, or the viewport if it has no wish.
            let width = match child.style.width {
                Length::Fixed(width) => width,
                _ if info.natural.is_finite() => info.natural,
                _ => inner,
            };
            let width = clamp(width, child.style.min_width, child.style.max_width);
            placed.push(self.lay(child, info, ids[index], width, None, most));
        }
        let height = exact.unwrap_or_else(|| placed.iter().map(|p| p.rect.height).fold(0.0, f32::max));
        let mut x = 0.0;
        for (index, (child, placed)) in node.children.iter().zip(&mut placed).enumerate() {
            if index > 0 {
                x += style.gap;
            }
            placed.rect.x = x;
            placed.rect.y = aligned(child.style.self_y.unwrap_or(style.align_y), height - placed.rect.height);
            x += placed.rect.width;
        }
        (placed, x, height)
    }

    fn column<A>(&mut self, node: &mut Node<A>, info: &Info, ids: &[Id], room: Room) -> (Vec<Placed>, f32) {
        let Room { inner, exact, most, least } = room;
        let style = &node.style;
        let gaps = style.gap * node.children.len().saturating_sub(1) as f32;
        let weight = |child: &Node<A>| match child.style.height {
            Length::Fill(weight) => Some(weight.max(0.0)),
            _ => None,
        };
        let weights: f32 = node.children.iter().filter_map(weight).sum();
        // The height the filling parts share: the decided one, or the most there is.
        let shared = exact.or_else(|| (weights > 0.0 && most.is_finite()).then_some(most));

        let mut placed: Vec<Option<Placed>> = node.children.iter().map(|_| None).collect();
        let mut used = gaps;
        for (index, child) in node.children.iter_mut().enumerate() {
            if shared.is_some() && weight(child).is_some() {
                continue;
            }
            let info = &info.children[index];
            let width = self.across(child, info, inner);
            let room = (most - used).max(0.0);
            let child = self.lay(child, info, ids[index], width, None, room);
            used += child.rect.height;
            placed[index] = Some(child);
        }
        if let Some(shared) = shared {
            let left = (shared - used).max(0.0);
            for (index, child) in node.children.iter_mut().enumerate() {
                let Some(part) = weight(child) else { continue };
                let height = if weights > 0.0 { left * part / weights } else { 0.0 };
                let info = &info.children[index];
                let width = self.across(child, info, inner);
                placed[index] = Some(self.lay(child, info, ids[index], width, Some(height), height));
            }
        }
        // Every entry is filled: the first loop skips exactly what the second does.
        let mut placed: Vec<Placed> = placed.into_iter().flatten().collect();
        let used: f32 = placed.iter().map(|p| p.rect.height).sum::<f32>() + gaps;
        let height = shared.unwrap_or_else(|| used.max(least));
        let (mut y, between) = arranged(style.arrange, height - used, placed.len());
        for (child, placed) in node.children.iter().zip(&mut placed) {
            placed.rect.y = y;
            placed.rect.x = aligned(child.style.self_x.unwrap_or(style.align_x), inner - placed.rect.width);
            y += placed.rect.height + style.gap + between;
        }
        (placed, height)
    }

    fn stack<A>(&mut self, node: &mut Node<A>, info: &Info, ids: &[Id], room: Room) -> (Vec<Placed>, f32) {
        let Room { inner, exact, most, least } = room;
        let style = &node.style;
        let mut placed: Vec<Placed> = Vec::with_capacity(node.children.len());
        for (index, child) in node.children.iter_mut().enumerate() {
            let info = &info.children[index];
            let width = self.across(child, info, inner);
            placed.push(self.lay(child, info, ids[index], width, None, most));
        }
        let height = exact.unwrap_or_else(|| placed.iter().map(|p| p.rect.height).fold(least, f32::max));
        for (child, placed) in node.children.iter().zip(&mut placed) {
            if let Some(at) = child.style.offset {
                placed.rect.x = if self.right_to_left { inner - at.x - placed.rect.width } else { at.x };
                placed.rect.y = at.y;
            } else {
                placed.rect.x =
                    aligned(child.style.self_x.unwrap_or(style.align_x), inner - placed.rect.width);
                placed.rect.y =
                    aligned(child.style.self_y.unwrap_or(style.align_y), height - placed.rect.height);
            }
        }
        (placed, height)
    }

    fn wrap<A>(
        &mut self,
        node: &mut Node<A>,
        info: &Info,
        ids: &[Id],
        inner: f32,
        most: f32,
    ) -> (Vec<Placed>, f32) {
        let style = &node.style;
        let mut placed: Vec<Placed> = Vec::with_capacity(node.children.len());
        for (index, child) in node.children.iter_mut().enumerate() {
            let info = &info.children[index];
            let width = self.across(child, info, inner);
            placed.push(self.lay(child, info, ids[index], width, None, most));
        }
        let mut top = 0.0;
        let mut start = 0;
        while start < placed.len() {
            let mut width = placed[start].rect.width;
            let mut end = start + 1;
            // Half a pixel of slack: shares of a width do not add up exactly.
            while end < placed.len() && width + style.gap + placed[end].rect.width <= inner + 0.5 / self.scale
            {
                width += style.gap + placed[end].rect.width;
                end += 1;
            }
            let height = placed[start..end].iter().map(|p| p.rect.height).fold(0.0, f32::max);
            let (mut x, between) = arranged(style.arrange, inner - width, end - start);
            for index in start..end {
                let align = node.children[index].style.self_y.unwrap_or(style.align_y);
                let rect = &mut placed[index].rect;
                rect.x = x;
                rect.y = top + aligned(align, height - rect.height);
                x += rect.width + style.gap + between;
            }
            top += height;
            start = end;
            if start < placed.len() {
                top += style.run_gap;
            }
        }
        (placed, top)
    }
}

/// How far from the start a child stands when `room` is left over.
fn aligned(align: Align, room: f32) -> f32 {
    match align {
        Align::Start => 0.0,
        Align::Center => room / 2.0,
        Align::End => room,
    }
}

/// Where the first child starts and what is added between two.
fn arranged(arrange: Arrange, room: f32, count: usize) -> (f32, f32) {
    let spare = room.max(0.0);
    match arrange {
        Arrange::Start => (0.0, 0.0),
        Arrange::Center => (room / 2.0, 0.0),
        Arrange::End => (room, 0.0),
        Arrange::SpaceBetween if count > 1 => (0.0, spare / (count - 1) as f32),
        Arrange::SpaceBetween => (0.0, 0.0),
    }
}
