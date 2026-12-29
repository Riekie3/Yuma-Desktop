// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// The press and hover effects are rebuilt from ui/yds/Modifiers.kt (yumaClickable).

//! What the mouse and the keyboard do to the nodes: hover, press, click, double and right click,
//! wheel and touchpad, drag, the keyboard's focus, and the cursor's shape.
//!
//! The areas of the window are given bottom first: the last one lies over the others. The order of
//! things for the program:
//!
//! 1. give every [`Input`] to [`Interaction::input`], run the actions it answers with and set
//!    [`Interaction::cursor`] on the window;
//! 2. in `draw`: [`Interaction::step`], update the hosts, [`Interaction::refresh`], paint with
//!    [`Interaction::marks`] and give [`Interaction::cursor`] to the canvas; while `step` said
//!    true, ask for another frame.
//!
//! Nothing here uses a timer, and nothing moves unless something was done.

use std::collections::{HashMap, HashSet};
use std::rc::Rc;
use std::time::{Duration, Instant};

use crate::anim::{Animator, Motion};
use crate::area::Host;
use crate::geometry::{Point, Rect};
use crate::input::{Button, Input, Mods, key};
use crate::layout::{Id, Placed, Scrolled, child_id, child_ids, scroll_bar};
use crate::node::{Actions, Key, Kind, Node, SliderSpec};
use crate::rows::Lines;
use crate::textbox::{BoxLook, Boxes, Clipboard, EditCommand};
use crate::theme::motion;
use crate::toolkit::Toolkit;
use crate::window::Cursor;

/// How far the mouse goes, pressed, before it drags.
const DRAG_STARTS: f32 = 4.0;
/// A notch of the wheel with Windows' usual three lines.
const NOTCH: f32 = 100.0;
const USUAL_LINES: u32 = 3;
/// The time constant of smooth scrolling.
/// How near to an end of a list a carried row starts it scrolling, and the fastest it goes, in
/// DIP per second.
const EDGE: f32 = 48.0;
const EDGE_SPEED: f32 = 900.0;
/// How long a neighbour of a carried row takes to make room.
const ROOM: Motion = Motion::Approach { tau: Duration::from_millis(50) };
const SCROLL_TAU: Duration = Duration::from_millis(40);
const PRESS: Motion = Motion::Curve { time: Duration::from_millis(60), bezier: [0.25, 0.1, 0.25, 1.0] };
const RELEASE: Motion = Motion::Spring { damping: motion::PRESS_DAMPING, stiffness: motion::STIFFNESS };

/// How long the pointer rests on a control before its tooltip appears.
pub const TOOLTIP_DELAY: Duration = Duration::from_millis(500);

/// A node of one of the areas.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub struct Target {
    pub area: usize,
    pub id: Id,
}

/// Something picked up and carried. `over` is where it could be dropped now.
#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Drag {
    Start { from: Target, at: Point },
    Move { from: Target, over: Option<Target>, at: Point },
    Drop { from: Target, over: Option<Target>, at: Point },
    Cancel { from: Target },
}

/// The words of a text box changed, or were sent off with Enter.
#[derive(Clone, PartialEq)]
pub struct Typed {
    pub target: Target,
    pub key: Option<Key>,
    pub text: Rc<str>,
    pub submitted: bool,
}

impl std::fmt::Debug for Typed {
    /// What was typed can be a cookie: it is never written out.
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("Typed")
            .field("key", &self.key)
            .field("submitted", &self.submitted)
            .finish_non_exhaustive()
    }
}

/// A row of a movable list was put somewhere else. The program moves it in its own rows at once,
/// before anything is placed again (and tells the brain): else the list jumps by a row.
#[derive(Clone, Debug, PartialEq)]
pub struct Moved {
    pub list: Target,
    /// The key of the list's node.
    pub key: Option<Key>,
    pub from: usize,
    pub to: usize,
}

/// A slider was moved with the mouse or the keyboard. `finished` is true on mouse up or a key.
#[derive(Clone, Debug, PartialEq)]
pub struct Slid {
    pub target: Target,
    pub key: Option<Key>,
    pub value: f32,
    pub finished: bool,
}

/// What one input did.
#[derive(Debug, PartialEq)]
pub struct Response<A> {
    /// To run, in order.
    pub actions: Vec<A>,
    /// Something looks different: draw again.
    pub redraw: bool,
    /// A node took it.
    pub used: bool,
    pub drag: Option<Drag>,
    pub typed: Option<Typed>,
    pub moved: Option<Moved>,
    pub slid: Option<Slid>,
    /// Right-click or menu key on a text box: open its edit menu (Cut, Copy, Paste, …) at `Point`.
    pub box_menu: Option<(Target, Point)>,
}

impl<A> Default for Response<A> {
    fn default() -> Self {
        Self {
            actions: Vec::new(),
            redraw: false,
            used: false,
            drag: None,
            typed: None,
            moved: None,
            slid: None,
            box_menu: None,
        }
    }
}

/// What painting has to show of one area.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct Marks {
    /// The nodes under the mouse that show it.
    pub hover: HashSet<Id>,
    /// When each hovered node became hovered (for marquee delay).
    pub hover_since: HashMap<Id, Instant>,
    /// The node the keyboard is on.
    pub ring: Option<Id>,
    /// Nodes that are smaller than usual.
    pub scales: HashMap<Id, f32>,
    /// What the text boxes show.
    pub boxes: HashMap<Id, BoxLook>,
    /// Sliders currently being dragged, with their live 0..=1 value.
    pub sliders: HashMap<Id, f32>,
    /// Rows that stand elsewhere than placed, by how far down: one is carried, others make room.
    pub shifts: HashMap<Id, f32>,
    /// The row that is carried; it is drawn over the others.
    pub carried: Option<Id>,
}

/// One node on the way from the one under the mouse up to the area.
struct Rung<A> {
    id: Id,
    rect: Rect,
    on: Actions<A>,
    input: bool,
    slider: Option<SliderSpec>,
    hover: bool,
    press: f32,
    scroll: Option<Scrolled>,
    /// Which item of its list this is.
    item: Option<u32>,
    /// A scroll bar.
    bar: bool,
    movable: bool,
    tooltip: Option<Rc<str>>,
}

impl<A: Clone> Rung<A> {
    fn of(node: &Node<A>, placed: &Placed) -> Self {
        Self {
            id: placed.id,
            rect: placed.rect,
            on: node.on.clone(),
            input: matches!(node.kind, Kind::Input(_)),
            slider: match node.kind {
                Kind::Slider(spec) => Some(spec),
                _ => None,
            },
            hover: node.paint.hover.is_some(),
            press: node.paint.press,
            scroll: placed.scroll,
            item: placed.item,
            bar: node.paint.bar.is_some(),
            movable: matches!(&node.kind, Kind::List(spec) if spec.movable && !spec.horizontal),
            tooltip: node.tooltip.clone(),
        }
    }

    /// Takes the left button.
    fn pressable(&self) -> bool {
        self.on.click.is_some() || self.on.double.is_some() || self.on.drag.is_some() || self.focusable()
    }

    fn focusable(&self) -> bool {
        self.on.click.is_some() || self.input || self.slider.is_some_and(|spec| spec.enabled)
    }
}

/// True when the node itself stops the mouse: what lies under it is not reached.
fn solid<A>(node: &Node<A>) -> bool {
    let on = &node.on;
    let paint = &node.paint;
    on.click.is_some()
        || on.menu.is_some()
        || on.double.is_some()
        || on.drag.is_some()
        || paint.background.is_some()
        || paint.glass.is_some()
        || paint.border.is_some()
        || matches!(node.kind, Kind::Input(_) | Kind::Slider(_) | Kind::Scroll(_))
}

/// The way down to the topmost node at `at`, that node first.
fn path<A: Clone>(node: &Node<A>, placed: &Placed, at: Point) -> Option<Vec<Rung<A>>> {
    let cut = node.paint.clip || placed.scroll.is_some();
    if node.paint.opacity <= 0.0 || !placed.bounds.contains(at) || (cut && !placed.rect.contains(at)) {
        return None;
    }
    // The last child lies on top.
    for (child, placed_child) in node.children.iter().zip(&placed.children).rev() {
        if let Some(mut way) = path(child, placed_child, at) {
            way.push(Rung::of(node, placed));
            return Some(way);
        }
    }
    (solid(node) && placed.rect.contains(at)).then(|| vec![Rung::of(node, placed)])
}

fn way_to<A: Clone>(node: &Node<A>, placed: &Placed, id: Id) -> Option<Vec<Rung<A>>> {
    if placed.id == id {
        return Some(vec![Rung::of(node, placed)]);
    }
    for (child, placed_child) in node.children.iter().zip(&placed.children) {
        if let Some(mut way) = way_to(child, placed_child, id) {
            way.push(Rung::of(node, placed));
            return Some(way);
        }
    }
    None
}

/// The nodes the keyboard can go to, in the order of the tree.
fn focusables<A>(node: &Node<A>, id: Id, area: usize, into: &mut Vec<Target>) {
    if node.paint.opacity <= 0.0 {
        return;
    }
    if node.on.click.is_some()
        || matches!(node.kind, Kind::Input(_))
        || matches!(node.kind, Kind::Slider(spec) if spec.enabled)
    {
        into.push(Target { area, id });
    }
    let ids = child_ids(id, &node.children, &mut Vec::new());
    for (child, id) in node.children.iter().zip(ids) {
        focusables(child, id, area, into);
    }
}

type Areas<'a, 'b, A> = &'a mut [&'b mut Host<A>];

fn hit<A: Clone + PartialEq>(areas: Areas<A>, at: Point) -> Option<(usize, Vec<Rung<A>>)> {
    areas
        .iter()
        .enumerate()
        .rev()
        .find_map(|(area, host)| path(host.tree()?, host.placed()?, at).map(|way| (area, way)))
}

fn find<A: Clone + PartialEq>(areas: Areas<A>, target: Target) -> Option<Vec<Rung<A>>> {
    let host = areas.get(target.area)?;
    way_to(host.tree()?, host.placed()?, target.id)
}

struct Press {
    button: Button,
    target: Target,
    at: Point,
    double: bool,
    /// The mouse is still on the node.
    over: bool,
    /// The group it can be dropped on, and whether it is being carried.
    group: Option<&'static str>,
    dragging: bool,
    shrinks_to: f32,
    /// In a text box: moving the mouse selects.
    text: bool,
    /// On a slider: dragging changes the value.
    slider: Option<SliderSpec>,
    /// On a scroll bar: how far under the thumb's top it was taken.
    bar: Option<f32>,
    /// On a row of a movable list.
    carry: Option<Carry>,
}

/// A row of a list that may be, or is being, moved.
#[derive(Clone, Copy, Debug)]
struct Carry {
    list: Target,
    from: usize,
    to: usize,
    /// How far the list was scrolled when it was picked up.
    scrolled: f32,
}

pub struct Interaction {
    pointer: Option<Point>,
    marks: Vec<Marks>,
    cursor: Cursor,
    press: Option<Press>,
    focus: Option<Target>,
    /// The ring shows: the keyboard was used last.
    ring: bool,
    scales: Animator<Target>,
    scrolls: Animator<Target>,
    animations: bool,
    /// Lines a notch of the wheel moves, as Windows is set; `u32::MAX`: a page.
    pub wheel_lines: u32,
    pub right_to_left: bool,
    boxes: Boxes<Target>,
    shift: bool,
    /// Where the neighbours of a carried row are on their way to.
    room: Animator<Target>,
    /// While a list scrolls because a row is held at its end: when it last did.
    edge: Option<Instant>,
    /// The keyboard goes to this item of a list as soon as it is built.
    awaited: Option<(Target, u32)>,
    /// When each hovered target first became hovered.
    hover_since: HashMap<Target, Instant>,
    /// Stack of modal focus traps: `(trapped_area, previous_focus, previous_ring)`.
    focus_traps: Vec<(usize, Option<Target>, bool)>,
    /// Hovered node carrying a tooltip, with when hover started.
    hovered_tip: Option<(Target, Rc<str>, Rect, Instant)>,
}

impl Default for Interaction {
    fn default() -> Self {
        Self {
            pointer: None,
            marks: Vec::new(),
            cursor: Cursor::Arrow,
            press: None,
            focus: None,
            ring: false,
            scales: Animator::default(),
            scrolls: Animator::default(),
            animations: true,
            wheel_lines: USUAL_LINES,
            right_to_left: false,
            boxes: Boxes::default(),
            shift: false,
            room: Animator::default(),
            edge: None,
            awaited: None,
            hover_since: HashMap::new(),
            focus_traps: Vec::new(),
            hovered_tip: None,
        }
    }
}

impl Interaction {
    pub fn new() -> Self {
        Self::default()
    }

    /// False with "Disable animations" or Windows' own setting: end values at once.
    pub fn set_animations(&mut self, on: bool) {
        self.animations = on;
        // A scroll on its way arrives at the next `step`.
        if !on {
            self.scales = Animator::default();
            self.marks.iter_mut().for_each(|marks| marks.scales.clear());
        }
    }

    pub fn marks(&self, area: usize) -> Option<&Marks> {
        self.marks.get(area)
    }

    pub fn cursor(&self) -> Cursor {
        self.cursor
    }

    pub fn focused(&self) -> Option<Target> {
        self.focus
    }

    /// Window-space rectangle (in DIP) of the currently focused node, if any.
    pub fn focused_rect<A: Clone + PartialEq>(&self, areas: Areas<A>) -> Option<Rect> {
        let focus = self.focus?;
        find(areas, focus).and_then(|way| way.into_iter().next()).map(|rung| rung.rect)
    }

    /// Traps keyboard focus inside `area` (e.g. a dialog or menu), remembering the previous focus
    /// so [`Self::pop_focus_trap`] restores it when the popup closes (plan 7.4 no. 5).
    pub fn push_focus_trap<A: Clone + PartialEq>(&mut self, areas: Areas<A>, area: usize) {
        self.marks.resize_with(areas.len(), Marks::default);
        self.focus_traps.push((area, self.focus, self.ring));
        let mut inside = Vec::new();
        if let Some(tree) = areas.get(area).and_then(|host| host.tree()) {
            focusables(tree, child_id(0, tree, 0), area, &mut inside);
        }
        self.focus = inside.first().copied();
        self.boxes.caret_on = true;
        self.show_ring();
        self.show_boxes();
    }

    /// Ends the topmost focus trap and restores the focus that was active before it opened.
    pub fn pop_focus_trap<A: Clone + PartialEq>(&mut self, areas: Areas<A>) {
        let Some((_, prev_focus, prev_ring)) = self.focus_traps.pop() else { return };
        self.focus = prev_focus.filter(|&target| find(areas, target).is_some());
        self.ring = prev_ring && self.focus.is_some();
        self.boxes.caret_on = true;
        self.show_ring();
        self.show_boxes();
    }

    /// The area currently trapping Tab focus, if a modal popup is open.
    pub fn focus_trapped(&self) -> Option<usize> {
        self.focus_traps.last().map(|&(area, ..)| area)
    }

    /// The hovered node's tooltip right now (regardless of delay), with its anchor rect and start time.
    pub fn hovered_tooltip(&self) -> Option<(&str, Rect, Instant)> {
        self.hovered_tip.as_ref().map(|(_, text, rect, since)| (text.as_ref(), *rect, *since))
    }

    /// The tooltip ready to show at `now` (after [`TOOLTIP_DELAY`]).
    pub fn tooltip(&self, now: Instant) -> Option<(&str, Rect)> {
        self.hovered_tip
            .as_ref()
            .filter(|(_, _, _, since)| now.saturating_duration_since(*since) >= TOOLTIP_DELAY)
            .map(|(_, text, rect, _)| (text.as_ref(), *rect))
    }

    pub fn is_moving(&self) -> bool {
        self.scales.is_active() || self.scrolls.is_active() || self.room.is_active() || self.edge.is_some()
    }

    /// Text boxes need it to know where their letters stand.
    pub fn set_toolkit(&mut self, toolkit: Rc<Toolkit>) {
        self.boxes.toolkit = Some(toolkit);
    }

    /// Instead of Windows' clipboard, for tests.
    pub fn set_clipboard(&mut self, clipboard: Box<dyn Clipboard>) {
        self.boxes.clipboard = clipboard;
    }

    /// The window the clipboard is opened for.
    pub fn set_owner(&mut self, window: isize) {
        self.boxes.owner = window;
    }

    /// What is in the box with this key.
    pub fn text_of<A: Clone + PartialEq>(&mut self, areas: Areas<A>, key: impl Into<Key>) -> Option<&str> {
        let target = self.box_of(areas, &key.into())?;
        self.boxes.text(target)
    }

    /// Puts another text into the box with this key, as a button of the program does.
    pub fn set_text<A: Clone + PartialEq>(
        &mut self,
        areas: Areas<A>,
        key: impl Into<Key>,
        text: &str,
    ) -> Response<A> {
        let mut answer = Response::default();
        if let Some(target) = self.box_of(areas, &key.into())
            && self.boxes.set_text(target, text)
        {
            self.typed(areas, target, false, &mut answer);
            self.show_boxes();
        }
        answer
    }

    /// Gives keyboard focus to a specific node (e.g. from a screen reader's `Action::Focus`).
    pub fn focus_target<A: Clone + PartialEq>(&mut self, areas: Areas<A>, target: Target) -> bool {
        if find(areas, target).is_none() {
            return false;
        }
        self.focus = Some(target);
        self.ring = true;
        self.boxes.caret_on = true;
        self.show_ring();
        self.show_boxes();
        self.scroll_into_view(areas, target);
        true
    }

    /// What a click on `target` does, wherever it lies: also scrolled away or under something else.
    /// `None`: nothing, or it cannot be clicked now.
    pub fn click_of<A: Clone + PartialEq>(&self, areas: Areas<A>, target: Target) -> Option<A> {
        if self.focus_trapped().is_some_and(|area| area != target.area) {
            return None;
        }
        find(areas, target)?.into_iter().next()?.on.click
    }

    /// Gives the keyboard to the box with this key. False: there is none.
    pub fn focus_box<A: Clone + PartialEq>(&mut self, areas: Areas<A>, key: impl Into<Key>) -> bool {
        let Some(target) = self.box_of(areas, &key.into()) else { return false };
        self.focus = Some(target);
        self.boxes.caret_on = true;
        self.show_ring();
        self.show_boxes();
        true
    }

    /// Removes keyboard focus from any control (e.g. after submitting Search so player shortcuts work).
    pub fn clear_focus(&mut self) {
        self.focus = None;
        self.ring = false;
        self.show_ring();
        self.show_boxes();
    }

    /// Moves a scroll container (identified by `key`) by `fraction * viewport` (e.g. `±0.8` for
    /// shelf left/right buttons). Smoothly animates when animations are enabled.
    pub fn scroll_by<A: Clone + PartialEq>(
        &mut self,
        areas: Areas<A>,
        key: impl Into<Key>,
        fraction: f32,
        now: Instant,
    ) -> bool {
        let key = key.into();
        let found = areas.iter().enumerate().find_map(|(area, host)| {
            let id = host.find(key.clone())?;
            let scroll = host.placed()?.find(id)?.scroll?;
            Some((Target { area, id }, scroll))
        });
        let Some((target, scroll)) = found else { return false };
        let most = (scroll.content - scroll.viewport).max(0.0);
        if most <= 0.01 {
            return false;
        }
        let offset = areas[target.area].state(target.id).scroll;
        let goal = self.scrolls.goal(target).unwrap_or(offset);
        let to = (goal + fraction * scroll.viewport).clamp(0.0, most);
        if (to - offset).abs() < 0.5 && self.scrolls.goal(target).is_none() {
            return false;
        }
        if self.animations {
            let how = Motion::Approach { tau: SCROLL_TAU };
            self.scrolls.to(target, offset, to, how, 0.5, now);
        } else {
            self.scrolls.stop(target);
            areas[target.area].scroll_to(target.id, to);
        }
        true
    }

    /// Lets a scroll container glide to `offset`, or puts it there when animations are off.
    pub fn glide_to<A: Clone + PartialEq>(
        &mut self,
        host: &mut Host<A>,
        area: usize,
        id: Id,
        offset: f32,
        now: Instant,
    ) {
        let target = Target { area, id };
        if self.animations {
            let how = Motion::Approach { tau: SCROLL_TAU };
            self.scrolls.to(target, host.state(id).scroll, offset, how, 0.5, now);
        } else {
            self.scrolls.stop(target);
            host.scroll_to(id, offset);
        }
    }

    /// The mouse has taken the scroll bar of the container `id`.
    pub fn holds_scroll_bar(&self, area: usize, id: Id) -> bool {
        self.press.as_ref().is_some_and(|press| press.bar.is_some() && press.target == Target { area, id })
    }

    /// Runs an entry of a box's menu on the box with the keyboard.
    pub fn command<A: Clone + PartialEq>(&mut self, areas: Areas<A>, command: EditCommand) -> Response<A> {
        let mut answer = Response::default();
        if let Some(target) = self.focused_box(areas) {
            if self.boxes.command(target, command) {
                self.typed(areas, target, false, &mut answer);
            }
            (answer.redraw, answer.used) = (true, true);
            self.show_boxes();
        }
        answer
    }

    /// Whether that entry would do something.
    pub fn can<A: Clone + PartialEq>(&mut self, areas: Areas<A>, command: EditCommand) -> bool {
        self.focused_box(areas).is_some_and(|target| self.boxes.can(target, command))
    }

    /// Where the caret stands, while a text box has the keyboard and the window too.
    pub fn caret(&self) -> Option<Rect> {
        self.focus.filter(|_| self.boxes.active).and_then(|focus| self.boxes.caret_rect(focus))
    }

    /// The caret blinks: shows what it hid, or hides it.
    pub fn blink(&mut self) {
        self.boxes.caret_on = !self.boxes.caret_on;
        self.show_boxes();
    }

    /// The box with this key, taken in if it is new.
    fn box_of<A: Clone + PartialEq>(&mut self, areas: Areas<A>, key: &Key) -> Option<Target> {
        let target = areas
            .iter()
            .enumerate()
            .find_map(|(area, host)| Some(Target { area, id: host.find(key.clone())? }))?;
        self.see(areas, target).then_some(target)
    }

    fn focused_box<A: Clone + PartialEq>(&mut self, areas: Areas<A>) -> Option<Target> {
        let focus = self.focus?;
        self.see(areas, focus).then_some(focus)
    }

    /// Takes the node in as a text box. False: it is none.
    fn see<A: Clone + PartialEq>(&mut self, areas: Areas<A>, target: Target) -> bool {
        self.boxes.right_to_left = self.right_to_left;
        let Some(host) = areas.get(target.area) else { return false };
        let (Some(tree), Some(placed)) = (host.tree(), host.placed()) else { return false };
        let Some((node, placed)) = node_at(tree, placed, target.id) else { return false };
        let Kind::Input(spec) = &node.kind else { return false };
        self.boxes.see(target, spec, placed.rect, trailing(placed));
        true
    }

    /// All boxes that are built now; the others are forgotten.
    fn see_all<A: Clone + PartialEq>(&mut self, areas: Areas<A>) {
        fn walk<A>(
            node: &Node<A>,
            placed: &Placed,
            area: usize,
            into: &mut Boxes<Target>,
            there: &mut HashSet<Target>,
        ) {
            if let Kind::Input(spec) = &node.kind {
                let target = Target { area, id: placed.id };
                into.see(target, spec, placed.rect, trailing(placed));
                there.insert(target);
            }
            for (child, placed) in node.children.iter().zip(&placed.children) {
                walk(child, placed, area, into, there);
            }
        }
        self.boxes.right_to_left = self.right_to_left;
        let mut there = HashSet::new();
        for (area, host) in areas.iter().enumerate() {
            if let (Some(tree), Some(placed)) = (host.tree(), host.placed()) {
                walk(tree, placed, area, &mut self.boxes, &mut there);
            }
        }
        self.boxes.keep(&there);
    }

    /// Writes what the boxes look like into the marks. True when that changed.
    fn show_boxes(&mut self) -> bool {
        self.boxes.set_focus(self.focus);
        let mut looks: Vec<HashMap<Id, BoxLook>> = vec![HashMap::new(); self.marks.len()];
        for (target, look) in self.boxes.looks(self.focus) {
            if let Some(area) = looks.get_mut(target.area) {
                area.insert(target.id, look);
            }
        }
        let mut changed = false;
        for (marks, looks) in self.marks.iter_mut().zip(looks) {
            changed |= marks.boxes != looks;
            marks.boxes = looks;
        }
        changed
    }

    /// Says what is in a box now.
    fn typed<A: Clone + PartialEq>(
        &mut self,
        areas: Areas<A>,
        target: Target,
        submitted: bool,
        answer: &mut Response<A>,
    ) {
        let key = areas
            .get(target.area)
            .and_then(|host| node_at(host.tree()?, host.placed()?, target.id))
            .and_then(|(node, _)| node.key.clone());
        let Some(text) = self.boxes.text(target) else { return };
        answer.typed = Some(Typed { target, key, text: text.into(), submitted });
        (answer.redraw, answer.used) = (true, true);
    }

    /// True while the keyboard is in a text box: Space and the arrows type.
    pub fn typing<A: Clone + PartialEq>(&self, areas: Areas<A>) -> bool {
        self.focus
            .and_then(|focus| find(areas, focus))
            .is_some_and(|way| way.first().is_some_and(|rung| rung.input))
    }

    pub fn input<A: Clone + PartialEq>(
        &mut self,
        areas: Areas<A>,
        input: Input,
        now: Instant,
    ) -> Response<A> {
        self.marks.resize_with(areas.len(), Marks::default);
        let mut answer = Response::default();
        match input {
            Input::Move(at) => {
                self.pointer = Some(at);
                self.moved(areas, at, now, &mut answer);
                answer.redraw |= self.hover(areas, now);
            }
            Input::Leave => {
                self.pointer = None;
                self.over(false, now, &mut answer);
                answer.redraw |= self.hover(areas, now);
            }
            Input::Down { button, at, double } => {
                self.pointer = Some(at);
                self.down(areas, button, at, double, now, &mut answer);
                answer.redraw |= self.hover(areas, now);
            }
            Input::Up { button, at } => {
                self.pointer = Some(at);
                self.up(areas, button, at, now, &mut answer);
                answer.redraw |= self.hover(areas, now);
            }
            Input::Wheel { at, x, y } => {
                self.pointer = Some(at);
                self.wheel(areas, at, x, y, now, &mut answer);
            }
            Input::Key { key: key::SHIFT, down, .. } => self.shift = down,
            Input::Key { key, down: true, mods, .. } => {
                self.shift = mods.shift;
                self.key(areas, key, mods, now, &mut answer);
            }
            Input::Key { .. } => {}
            Input::Char(letter) => {
                if let Some(target) = self.focused_box(areas) {
                    if self.boxes.letter(target, letter) {
                        self.typed(areas, target, false, &mut answer);
                    }
                    (answer.redraw, answer.used) = (true, true);
                }
            }
            Input::Active(active) => {
                answer.redraw |= self.boxes.active != active && self.focus.is_some();
                (self.boxes.active, self.boxes.caret_on) = (active, true);
                self.shift = false;
            }
            Input::Cancel => self.cancel(areas, now, &mut answer),
        }
        self.show_boxes();
        answer
    }

    fn down<A: Clone + PartialEq>(
        &mut self,
        areas: Areas<A>,
        button: Button,
        at: Point,
        double: bool,
        now: Instant,
        answer: &mut Response<A>,
    ) {
        // A mouse was used: no ring.
        if std::mem::take(&mut self.ring) {
            self.show_ring();
            answer.redraw = true;
        }
        if self.press.is_some() || button == Button::Middle {
            return;
        }
        self.awaited = None;
        if button == Button::Left && self.take_bar(areas, at, answer) {
            return;
        }
        let found = hit(areas, at).and_then(|(area, way)| {
            let rung = way.into_iter().find(|rung| match button {
                Button::Left => rung.pressable(),
                Button::Right => rung.on.menu.is_some() || rung.input,
                _ => rung.on.menu.is_some(),
            })?;
            Some((Target { area, id: rung.id }, rung))
        });
        // A row of a movable list can be picked up, whether or not it can be clicked.
        let picked = if button == Button::Left { carried_row(areas, at) } else { None };
        let mut carry = None;
        let found = match picked {
            Some((row, rung, start)) => {
                carry = Some(start);
                found.or_else(|| Some((row, Rung { on: Actions::default(), ..rung })))
            }
            None => found,
        };
        if button == Button::Left {
            // A click on empty space leaves the text box.
            self.focus = found.as_ref().filter(|(_, rung)| rung.focusable()).map(|(target, _)| *target);
        } else if button == Button::Right
            && let Some((target, rung)) = &found
            && rung.input
        {
            self.focus = Some(*target);
            self.see(areas, *target);
        }
        let Some((target, rung)) = found else { return };
        answer.used = true;
        let text = button == Button::Left && rung.input && self.see(areas, target);
        if text {
            self.boxes.press(target, at, double, self.shift);
            answer.redraw = true;
        }
        let slider = (button == Button::Left).then_some(rung.slider).flatten().filter(|spec| spec.enabled);
        if let Some(spec) = slider {
            let value = slider_value(rung.rect, spec, at.x, self.right_to_left);
            self.set_slider(areas, target, value, false, answer);
        }
        let shrinks_to = if button == Button::Left { rung.press } else { 1.0 };
        self.press = Some(Press {
            button,
            target,
            at,
            double,
            over: true,
            group: rung.on.drag.filter(|_| button == Button::Left).map(|drag| drag.group),
            dragging: false,
            shrinks_to,
            text,
            slider,
            bar: None,
            carry,
        });
        answer.redraw |= self.shrink(target, shrinks_to, PRESS, now);
    }

    /// Starts `target` on its way to a size. True when something will be seen of it.
    fn shrink(&mut self, target: Target, to: f32, how: Motion, now: Instant) -> bool {
        let at = self
            .marks
            .get(target.area)
            .and_then(|marks| marks.scales.get(&target.id).copied())
            .unwrap_or(1.0);
        if !self.animations || (to == at && self.scales.goal(target).is_none()) {
            return false;
        }
        self.scales.to(target, at, to, how, 0.001, now);
        true
    }

    /// The mouse went on or off the pressed node.
    fn over<A>(&mut self, over: bool, now: Instant, answer: &mut Response<A>) {
        let Some(press) = self.press.as_mut().filter(|press| !press.dragging) else { return };
        if press.over == over {
            return;
        }
        press.over = over;
        let (target, to) = (press.target, if over { press.shrinks_to } else { 1.0 });
        answer.redraw |= self.shrink(target, to, if over { PRESS } else { RELEASE }, now);
    }

    fn moved<A: Clone + PartialEq>(
        &mut self,
        areas: Areas<A>,
        at: Point,
        now: Instant,
        answer: &mut Response<A>,
    ) {
        let Some(press) = self.press.as_mut() else { return };
        let from = press.target;
        if press.text {
            self.boxes.drag(from, at);
            (answer.redraw, answer.used) = (true, true);
            return;
        }
        if let Some(spec) = press.slider {
            if let Some(way) = find(areas, from)
                && let Some(rung) = way.first()
            {
                let value = slider_value(rung.rect, spec, at.x, self.right_to_left);
                self.set_slider(areas, from, value, false, answer);
            }
            return;
        }
        if let Some(grab) = press.bar {
            drag_bar(areas, from, at.y - grab, self.right_to_left);
            (answer.redraw, answer.used) = (true, true);
            return;
        }
        if let Some(carry) = press.carry {
            if !press.dragging && (at.x - press.at.x).hypot(at.y - press.at.y) <= DRAG_STARTS {
                return;
            }
            if !std::mem::replace(&mut press.dragging, true) {
                if let Some(host) = areas.get_mut(carry.list.area) {
                    host.pin(carry.list.id, Some(carry.from as u32));
                }
                self.shrink(from, 1.0, RELEASE, now);
            }
            self.carry(areas, at, now);
            (answer.redraw, answer.used) = (true, true);
            return;
        }
        if let Some(group) = press.group {
            let far = (at.x - press.at.x).hypot(at.y - press.at.y) > DRAG_STARTS;
            if press.dragging {
                let over = drop_target(areas, at, group);
                answer.drag = Some(Drag::Move { from, over, at });
                (answer.redraw, answer.used) = (true, true);
                return;
            }
            if far {
                press.dragging = true;
                answer.drag = Some(Drag::Start { from, at: press.at });
                (answer.redraw, answer.used) = (true, true);
                self.shrink(from, 1.0, RELEASE, now);
                return;
            }
        }
        let over = find(areas, from).is_some_and(|way| way.first().is_some_and(|r| r.rect.contains(at)));
        self.over(over, now, answer);
    }

    fn up<A: Clone + PartialEq>(
        &mut self,
        areas: Areas<A>,
        button: Button,
        at: Point,
        now: Instant,
        answer: &mut Response<A>,
    ) {
        if self.press.as_ref().is_none_or(|press| press.button != button) {
            return;
        }
        let Some(press) = self.press.take() else { return };
        answer.used = true;
        answer.redraw |= self.shrink(press.target, 1.0, RELEASE, now);
        if press.bar.is_some() {
            return;
        }
        if let Some(spec) = press.slider {
            let value = find(areas, press.target)
                .and_then(|way| {
                    way.first().map(|rung| slider_value(rung.rect, spec, at.x, self.right_to_left))
                })
                .or_else(|| self.marks.get(press.target.area)?.sliders.get(&press.target.id).copied())
                .unwrap_or(spec.value);
            if let Some(marks) = self.marks.get_mut(press.target.area) {
                marks.sliders.remove(&press.target.id);
            }
            self.emit_slider(areas, press.target, value, true, answer);
            return;
        }
        if let Some(carry) = press.carry.filter(|_| press.dragging) {
            self.put_down(areas, carry.list);
            answer.redraw = true;
            if carry.to != carry.from {
                // The rows are moved by the program now: none of them holds the list's place.
                if let Some(host) = areas.get_mut(carry.list.area) {
                    host.release_anchor(carry.list.id);
                }
                let key = areas
                    .get(carry.list.area)
                    .and_then(|host| node_at(host.tree()?, host.placed()?, carry.list.id))
                    .and_then(|(node, _)| node.key.clone());
                answer.moved = Some(Moved { list: carry.list, key, from: carry.from, to: carry.to });
            }
            return;
        }
        if press.dragging {
            let over = press.group.and_then(|group| drop_target(areas, at, group));
            answer.drag = Some(Drag::Drop { from: press.target, over, at });
            answer.redraw = true;
            return;
        }
        // Let go on the same node: a click.
        let Some((area, way)) = hit(areas, at) else { return };
        let Some(rung) = way.into_iter().find(|rung| rung.id == press.target.id) else { return };
        if area != press.target.area {
            return;
        }
        if button == Button::Right && rung.input && rung.on.menu.is_none() {
            answer.box_menu = Some((press.target, at));
            answer.redraw = true;
            return;
        }
        let action = match button {
            Button::Left if press.double && rung.on.double.is_some() => rung.on.double,
            Button::Left => rung.on.click,
            _ => rung.on.menu,
        };
        answer.actions.extend(action);
    }

    fn cancel<A: Clone + PartialEq>(&mut self, areas: Areas<A>, now: Instant, answer: &mut Response<A>) {
        let Some(press) = self.press.take() else { return };
        answer.redraw |= self.shrink(press.target, 1.0, RELEASE, now);
        if let Some(carry) = press.carry.filter(|_| press.dragging) {
            self.put_down(areas, carry.list);
            (answer.redraw, answer.used) = (true, true);
            return;
        }
        if press.slider.is_some() {
            if let Some(marks) = self.marks.get_mut(press.target.area) {
                marks.sliders.remove(&press.target.id);
            }
            (answer.redraw, answer.used) = (true, true);
            return;
        }
        if press.dragging {
            answer.drag = Some(Drag::Cancel { from: press.target });
            (answer.redraw, answer.used) = (true, true);
        }
    }

    fn wheel<A: Clone + PartialEq>(
        &mut self,
        areas: Areas<A>,
        at: Point,
        x: f32,
        y: f32,
        now: Instant,
        answer: &mut Response<A>,
    ) {
        let Some((area, way)) = hit(areas, at) else { return };
        // A box of several lines moves its own words first.
        if let Some(rung) = way.first().filter(|rung| rung.input) {
            let lines = if self.wheel_lines == u32::MAX { 3.0 } else { self.wheel_lines as f32 };
            if self.boxes.wheel(Target { area, id: rung.id }, y * lines) {
                (answer.redraw, answer.used) = (true, true);
                return;
            }
        }
        // To the right is towards the start where text runs to the left.
        let x = if self.right_to_left { -x } else { x };
        for (amount, horizontal) in [(x, true), (y, false)] {
            if amount == 0.0 {
                continue;
            }
            // The innermost part that runs this way and can still move; else one around it.
            let found = way.iter().find_map(|rung| {
                let scroll = rung.scroll.filter(|scroll| scroll.horizontal == horizontal)?;
                let target = Target { area, id: rung.id };
                let most = (scroll.content - scroll.viewport).max(0.0);
                let offset = areas[area].state(rung.id).scroll;
                // Small steps of a touchpad add up to the goal exactly: nothing is rounded.
                let goal = self.scrolls.goal(target).unwrap_or(offset);
                let can = if amount > 0.0 { goal < most - 0.01 } else { goal > 0.01 };
                can.then_some((target, offset, goal, most, scroll.viewport))
            });
            let Some((target, offset, goal, most, viewport)) = found else { continue };
            let notch = if self.wheel_lines == u32::MAX {
                viewport
            } else {
                NOTCH * self.wheel_lines as f32 / USUAL_LINES as f32
            };
            let to = (goal + amount * notch).clamp(0.0, most);
            // A wheel's notch glides; a touchpad is smooth by itself.
            if self.animations && amount.abs() >= 1.0 {
                let how = Motion::Approach { tau: SCROLL_TAU };
                self.scrolls.to(target, offset, to, how, 0.5, now);
            } else {
                self.scrolls.stop(target);
                areas[area].scroll_to(target.id, to);
            }
            (answer.redraw, answer.used) = (true, true);
        }
    }

    fn key<A: Clone + PartialEq>(
        &mut self,
        areas: Areas<A>,
        pressed: u16,
        mods: Mods,
        now: Instant,
        answer: &mut Response<A>,
    ) {
        if let Some(target) = self.focused_box(areas) {
            let did = self.boxes.key(target, pressed, mods);
            if did.used {
                if did.changed || did.submitted {
                    self.typed(areas, target, did.submitted, answer);
                }
                (answer.redraw, answer.used) = (true, true);
                return;
            }
        }
        if mods.plain() && self.move_slider(areas, pressed, answer) {
            return;
        }
        if mods.plain() && self.move_in_list(areas, pressed) {
            (answer.redraw, answer.used) = (true, true);
            return;
        }
        match pressed {
            key::TAB if !mods.ctrl && !mods.alt => {
                self.tab(areas, mods.shift);
                if self.focus.is_some() {
                    (answer.redraw, answer.used) = (true, true);
                }
            }
            // Space never presses the node with the focus: it plays and pauses.
            key::ENTER if mods.plain() => self.act(areas, |on| on.click, answer),
            key::APPS if mods.plain() => self.menu_key(areas, answer),
            key::F10 if mods == Mods::SHIFT => self.menu_key(areas, answer),
            key::ESCAPE if self.press.as_ref().is_some_and(|press| press.dragging) => {
                self.cancel(areas, now, answer);
            }
            _ => {}
        }
    }

    /// Runs an action of the node with the ring.
    fn act<A: Clone + PartialEq>(
        &mut self,
        areas: Areas<A>,
        which: fn(Actions<A>) -> Option<A>,
        answer: &mut Response<A>,
    ) {
        let Some(focus) = self.focus.filter(|_| self.ring) else { return };
        if self.focus_trapped().is_some_and(|area| area != focus.area) {
            return;
        }
        let action = find(areas, focus).and_then(|way| way.into_iter().next()).and_then(|r| which(r.on));
        answer.used |= action.is_some();
        answer.actions.extend(action);
    }

    /// Opens either an explicit `on.menu` or a text box's own edit menu via Apps / Shift+F10.
    fn menu_key<A: Clone + PartialEq>(&mut self, areas: Areas<A>, answer: &mut Response<A>) {
        let Some(focus) = self.focus else { return };
        if self.focus_trapped().is_some_and(|area| area != focus.area) {
            return;
        }
        let Some(rung) = find(areas, focus).and_then(|way| way.into_iter().next()) else { return };
        if let Some(action) = rung.on.menu {
            answer.used = true;
            answer.actions.push(action);
        } else if rung.input {
            let at = self
                .caret()
                .map(|c| Point { x: c.x, y: c.bottom() })
                .unwrap_or(Point { x: rung.rect.x, y: rung.rect.bottom() });
            answer.box_menu = Some((focus, at));
            (answer.used, answer.redraw) = (true, true);
        }
    }

    /// Takes a scroll bar under the mouse. A press beside its thumb brings the thumb there.
    fn take_bar<A: Clone + PartialEq>(
        &mut self,
        areas: Areas<A>,
        at: Point,
        answer: &mut Response<A>,
    ) -> bool {
        let right_to_left = self.right_to_left;
        let Some((target, grab, rect_y)) = hit(areas, at).and_then(|(area, way)| {
            way.iter().filter(|rung| rung.bar).find_map(|rung| {
                let (track, thumb) = scroll_bar(rung.rect, rung.scroll.as_ref()?, right_to_left)?;
                track.contains(at).then(|| {
                    let on_it = at.y >= thumb.y && at.y < thumb.bottom();
                    let grab = if on_it { at.y - thumb.y } else { thumb.height / 2.0 };
                    (Target { area, id: rung.id }, grab, at.y - grab)
                })
            })
        }) else {
            return false;
        };
        self.scrolls.stop(target);
        drag_bar(areas, target, rect_y, right_to_left);
        self.press = Some(Press {
            button: Button::Left,
            target,
            at,
            double: false,
            over: true,
            group: None,
            dragging: false,
            shrinks_to: 1.0,
            text: false,
            slider: None,
            bar: Some(grab),
            carry: None,
        });
        (answer.redraw, answer.used) = (true, true);
        true
    }

    /// Puts the carried row where the mouse is now, and lets its neighbours make room.
    fn carry<A: Clone + PartialEq>(&mut self, areas: Areas<A>, at: Point, now: Instant) {
        let Some(press) = self.press.as_mut().filter(|press| press.dragging) else { return };
        let Some(carry) = press.carry.as_mut() else { return };
        let Some(host) = areas.get(carry.list.area) else { return };
        let scrolled = host.state(carry.list.id).scroll;
        let Some((tree, placed)) = host.tree().zip(host.placed()) else { return };
        let Some((node, placed)) = node_at(tree, placed, carry.list.id) else { return };
        let Some(lines) = Lines::of(node, placed.rect.width - node.style.padding.horizontal()) else {
            return;
        };
        let down = at.y - press.at.y + scrolled - carry.scrolled;
        let length = lines.length(carry.from);
        carry.to = lines.line_at(lines.top(carry.from) + length / 2.0 + down);
        let (from, to, room) = (carry.from, carry.to, length + lines.gap);
        let area = carry.list.area;
        let Some(marks) = self.marks.get_mut(area) else { return };
        for row in &placed.children {
            let Some(item) = row.item.map(|item| item as usize) else { continue };
            if item == from {
                marks.carried = Some(row.id);
                marks.shifts.insert(row.id, down);
                continue;
            }
            let goal = if from < item && item <= to {
                -room
            } else if to <= item && item < from {
                room
            } else {
                0.0
            };
            let target = Target { area, id: row.id };
            let stands = marks.shifts.get(&row.id).copied().unwrap_or(0.0);
            if self.room.goal(target).unwrap_or(stands) == goal {
                continue;
            }
            if self.animations {
                self.room.to(target, stands, goal, ROOM, 0.5, now);
            } else {
                marks.shifts.insert(row.id, goal);
            }
        }
    }

    fn put_down<A: Clone + PartialEq>(&mut self, areas: Areas<A>, list: Target) {
        if let Some(host) = areas.get_mut(list.area) {
            host.pin(list.id, None);
        }
        self.room = Animator::default();
        self.edge = None;
        for marks in &mut self.marks {
            marks.shifts.clear();
            marks.carried = None;
        }
    }

    /// A list scrolls while a row is carried near one of its ends: faster the nearer.
    fn scroll_at_edge<A: Clone + PartialEq>(&mut self, areas: Areas<A>, now: Instant) {
        let carry = self.press.as_ref().filter(|press| press.dragging).and_then(|press| press.carry);
        let (Some(carry), Some(at)) = (carry, self.pointer) else {
            self.edge = None;
            return;
        };
        let Some(host) = areas.get_mut(carry.list.area) else { return };
        let offset = host.state(carry.list.id).scroll;
        let found = host.placed().and_then(|placed| placed.find(carry.list.id));
        let Some((rect, scroll)) = found.and_then(|list| Some((list.rect, list.scroll?))) else { return };
        let near = |distance: f32| ((EDGE - distance) / EDGE).clamp(0.0, 1.0);
        let speed = (near(rect.bottom() - at.y) - near(at.y - rect.y)) * EDGE_SPEED;
        let most = (scroll.content - scroll.viewport).max(0.0);
        let can = (speed > 0.0 && offset < most) || (speed < 0.0 && offset > 0.0);
        if !can {
            self.edge = None;
            return;
        }
        // The first frame only starts the clock; a long pause does not make a long jump.
        let passed = self.edge.replace(now).map_or(0.0, |last| (now - last).as_secs_f32().min(0.05));
        if passed > 0.0 {
            host.scroll_to(carry.list.id, (offset + speed * passed).clamp(0.0, most));
            self.carry(areas, at, now);
        }
    }

    /// Records a slider's live dragged value and reports it in `answer`.
    fn set_slider<A: Clone + PartialEq>(
        &mut self,
        areas: Areas<A>,
        target: Target,
        value: f32,
        finished: bool,
        answer: &mut Response<A>,
    ) {
        if let Some(marks) = self.marks.get_mut(target.area) {
            marks.sliders.insert(target.id, value);
        }
        self.emit_slider(areas, target, value, finished, answer);
    }

    fn emit_slider<A: Clone + PartialEq>(
        &mut self,
        areas: Areas<A>,
        target: Target,
        value: f32,
        finished: bool,
        answer: &mut Response<A>,
    ) {
        let key = areas
            .get(target.area)
            .and_then(|host| node_at(host.tree()?, host.placed()?, target.id))
            .and_then(|(node, _)| node.key.clone());
        answer.slid = Some(Slid { target, key, value, finished });
        (answer.redraw, answer.used) = (true, true);
    }

    /// Arrows, Home, End and page keys adjust a focused slider.
    fn move_slider<A: Clone + PartialEq>(
        &mut self,
        areas: Areas<A>,
        pressed: u16,
        answer: &mut Response<A>,
    ) -> bool {
        let Some(focus) = self.focus else { return false };
        let Some(way) = find(areas, focus) else { return false };
        let Some(spec) = way.first().and_then(|rung| rung.slider).filter(|spec| spec.enabled) else {
            return false;
        };
        let current = self
            .marks
            .get(focus.area)
            .and_then(|marks| marks.sliders.get(&focus.id).copied())
            .unwrap_or(spec.value);
        let dir = if self.right_to_left { -1.0 } else { 1.0 };
        let big = (spec.step * 2.0).max(0.1);
        let next = match pressed {
            key::LEFT => current - spec.step * dir,
            key::RIGHT => current + spec.step * dir,
            key::DOWN => current - spec.step,
            key::UP => current + spec.step,
            key::PAGE_DOWN => current - big,
            key::PAGE_UP => current + big,
            key::HOME => 0.0,
            key::END => 1.0,
            _ => return false,
        }
        .clamp(0.0, 1.0);
        self.ring = true;
        self.show_ring();
        self.emit_slider(areas, focus, next, true, answer);
        true
    }

    /// Arrows, Home, End and the page keys move the keyboard from row to row of its list.
    fn move_in_list<A: Clone + PartialEq>(&mut self, areas: Areas<A>, pressed: u16) -> bool {
        let Some(focus) = self.focus else { return false };
        let Some(way) = find(areas, focus) else { return false };
        // The nearest list around the node, and the row of it the node is in.
        let found = way.windows(2).find_map(|pair| {
            let scroll = pair[1].scroll.filter(|scroll| scroll.items > 0)?;
            Some((pair[1].id, scroll, pair[0].item?, pair[0].rect))
        });
        let Some((list, scroll, item, row)) = found else { return false };
        let (count, line) = (scroll.items as i64, i64::from(scroll.per_line.max(1)));
        let across = if self.right_to_left { -1 } else { 1 };
        let length = if scroll.horizontal { row.width } else { row.height };
        let page = ((scroll.viewport / length.max(1.0)) as i64).max(1) * line;
        let by = match pressed {
            key::UP if !scroll.horizontal => -line,
            key::DOWN if !scroll.horizontal => line,
            key::LEFT if scroll.horizontal || line > 1 => -across,
            key::RIGHT if scroll.horizontal || line > 1 => across,
            key::PAGE_UP => -page,
            key::PAGE_DOWN => page,
            key::HOME => -count,
            key::END => count,
            _ => return false,
        };
        let next = (i64::from(item) + by).clamp(0, (count - 1).max(0)) as u32;
        let list = Target { area: focus.area, id: list };
        self.scrolls.stop(list);
        areas[focus.area].show_item(list.id, next as usize);
        self.ring = true;
        self.awaited = Some((list, next));
        self.arrive(areas);
        self.show_ring();
        true
    }

    /// Gives the keyboard to the awaited row, once it is built.
    fn arrive<A: Clone + PartialEq>(&mut self, areas: Areas<A>) {
        let Some((list, item)) = self.awaited else { return };
        let Some(host) = areas.get(list.area) else { return };
        let row = host
            .tree()
            .zip(host.placed())
            .and_then(|(tree, placed)| node_at(tree, placed, list.id))
            .and_then(|(node, placed)| {
                node.children.iter().zip(&placed.children).find(|(_, row)| row.item == Some(item))
            });
        let Some((node, placed)) = row else { return };
        let mut all = Vec::new();
        focusables(node, placed.id, list.area, &mut all);
        if let Some(&first) = all.first() {
            self.focus = Some(first);
        }
        self.awaited = None;
    }

    fn tab<A: Clone + PartialEq>(&mut self, areas: Areas<A>, back: bool) {
        let mut all = Vec::new();
        let trapped = self.focus_trapped();
        for (area, host) in areas.iter().enumerate() {
            if trapped.is_some_and(|only| only != area) {
                continue;
            }
            if let Some(tree) = host.tree() {
                focusables(tree, child_id(0, tree, 0), area, &mut all);
            }
        }
        if all.is_empty() {
            return;
        }
        let now = self.focus.and_then(|focus| all.iter().position(|&target| target == focus));
        let next = match (now, back) {
            (Some(i), false) => (i + 1) % all.len(),
            (Some(i), true) => (i + all.len() - 1) % all.len(),
            (None, false) => 0,
            (None, true) => all.len() - 1,
        };
        self.focus = Some(all[next]);
        self.boxes.caret_on = true;
        self.ring = true;
        self.show_ring();
        self.scroll_into_view(areas, all[next]);
    }

    fn scroll_into_view<A: Clone + PartialEq>(&mut self, areas: Areas<A>, target: Target) {
        let Some(way) = find(areas, target) else { return };
        let Some(mut rect) = way.first().map(|rung| rung.rect) else { return };
        for rung in &way[1..] {
            let Some(scroll) = rung.scroll else { continue };
            let view = rung.rect;
            // Where the node begins and ends, counted from where the scroll begins.
            let (start, end, size) = match (scroll.horizontal, self.right_to_left) {
                (false, _) => (rect.y - view.y, rect.bottom() - view.y, view.height),
                (true, false) => (rect.x - view.x, rect.right() - view.x, view.width),
                (true, true) => (view.right() - rect.right(), view.right() - rect.x, view.width),
            };
            let by = if start < 0.0 {
                start
            } else if end > size {
                (end - size).min(start)
            } else {
                continue;
            };
            let outer = Target { area: target.area, id: rung.id };
            let offset = areas[target.area].state(rung.id).scroll;
            let to = (offset + by).clamp(0.0, (scroll.content - scroll.viewport).max(0.0));
            self.scrolls.stop(outer);
            areas[target.area].scroll_to(rung.id, to);
            match (scroll.horizontal, self.right_to_left) {
                (false, _) => rect.y -= to - offset,
                (true, false) => rect.x -= to - offset,
                (true, true) => rect.x += to - offset,
            }
        }
    }

    fn show_ring(&mut self) {
        let ring = self.focus.filter(|_| self.ring);
        for (area, marks) in self.marks.iter_mut().enumerate() {
            marks.ring = ring.filter(|target| target.area == area).map(|target| target.id);
        }
    }

    /// Works out what is under the mouse again. True when something looks different.
    fn hover<A: Clone + PartialEq>(&mut self, areas: Areas<A>, now: Instant) -> bool {
        let found = self.pointer.and_then(|at| hit(areas, at));
        let dragged = self.press.as_ref().filter(|press| press.dragging).and_then(|press| press.group);
        self.cursor = match (&found, dragged) {
            (found, Some(group)) => {
                let fits = found.as_ref().is_some_and(|(_, way)| {
                    way.iter().any(|rung| rung.on.drag.is_some_and(|drag| drag.group == group))
                });
                if fits { Cursor::Arrow } else { Cursor::No }
            }
            (Some((_, way)), None) => way
                .iter()
                .find_map(|rung| {
                    if rung.input { Some(Cursor::Text) } else { rung.pressable().then_some(Cursor::Hand) }
                })
                .unwrap_or_default(),
            (None, None) => Cursor::Arrow,
        };
        let mut live_hover = HashSet::new();
        let mut changed = false;
        for (area, marks) in self.marks.iter_mut().enumerate() {
            let hover: HashSet<Id> = match &found {
                Some((under, way)) if *under == area => {
                    way.iter().filter(|rung| rung.hover).map(|rung| rung.id).collect()
                }
                _ => HashSet::new(),
            };
            changed |= marks.hover != hover;
            marks.hover = hover;
            marks.hover_since.clear();
            for &id in &marks.hover {
                let target = Target { area, id };
                let since = *self.hover_since.entry(target).or_insert(now);
                live_hover.insert(target);
                marks.hover_since.insert(id, since);
            }
        }
        self.hover_since.retain(|target, _| live_hover.contains(target));
        let next_tip = found.as_ref().and_then(|(area, way)| {
            way.iter().find_map(|rung| {
                let text = rung.tooltip.as_ref()?;
                Some((Target { area: *area, id: rung.id }, text.clone(), rung.rect))
            })
        });
        self.hovered_tip = match (next_tip, self.hovered_tip.take()) {
            (Some((target, text, rect)), Some((prev, _, _, since))) if prev == target => {
                Some((target, text, rect, since))
            }
            (Some((target, text, rect)), _) => Some((target, text, rect, now)),
            (None, _) => None,
        };
        changed
    }

    /// The hosts were updated: what is under the mouse may be another node now, without the
    /// mouse having moved. True when the marks changed.
    pub fn refresh<A: Clone + PartialEq>(&mut self, areas: Areas<A>) -> bool {
        self.marks.resize_with(areas.len(), Marks::default);
        let mut changed = false;
        // Everything is placed: a row the keyboard waits for is there now, or never comes.
        self.arrive(areas);
        self.awaited = None;
        if self.focus.is_some_and(|focus| find(areas, focus).is_none()) {
            self.focus = None;
            changed |= std::mem::take(&mut self.ring);
        }
        self.show_ring();
        let gone = |press: &Press| !press.dragging && find(areas, press.target).is_none();
        if self.press.as_ref().is_some_and(gone)
            && let Some(Press { target, .. }) = self.press.take()
        {
            // Back at its usual size, should the node ever come again.
            self.scales.stop(target);
            if let Some(marks) = self.marks.get_mut(target.area) {
                marks.scales.remove(&target.id);
            }
        }
        self.see_all(areas);
        changed |= self.show_boxes();
        if let Some(at) = self.pointer {
            self.carry(areas, at, Instant::now());
        }
        self.hover(areas, Instant::now()) || changed
    }

    /// Moves what is on its way to where it is at `now`. True while something still moves.
    pub fn step<A: Clone + PartialEq>(&mut self, areas: Areas<A>, now: Instant) -> bool {
        self.marks.resize_with(areas.len(), Marks::default);
        let scrolls = if self.animations { self.scrolls.step(now) } else { self.scrolls.finish() };
        for (target, offset) in scrolls {
            if let Some(host) = areas.get_mut(target.area) {
                host.scroll_to(target.id, offset);
            }
        }
        self.scroll_at_edge(areas, now);
        let room = if self.animations { self.room.step(now) } else { self.room.finish() };
        for (target, down) in room {
            if let Some(marks) = self.marks.get_mut(target.area) {
                marks.shifts.insert(target.id, down);
            }
        }
        for (target, scale) in self.scales.step(now) {
            let Some(marks) = self.marks.get_mut(target.area) else { continue };
            if (scale - 1.0).abs() < 1e-4 {
                marks.scales.remove(&target.id);
            } else {
                marks.scales.insert(target.id, scale);
            }
        }
        self.is_moving()
    }
}

/// The row of a movable list under the mouse: where it is, its node, and the carry it would start.
fn carried_row<A: Clone + PartialEq>(areas: Areas<A>, at: Point) -> Option<(Target, Rung<A>, Carry)> {
    let (area, way) = hit(areas, at)?;
    let index = way.windows(2).position(|pair| pair[1].movable && pair[0].item.is_some())?;
    let list = Target { area, id: way[index + 1].id };
    let from = way[index].item? as usize;
    let scrolled = way[index + 1].scroll?.offset;
    let row = way.into_iter().nth(index)?;
    Some((Target { area, id: row.id }, row, Carry { list, from, to: from, scrolled }))
}

/// Moves a scroll so that its bar's thumb starts at `top`.
fn drag_bar<A: Clone + PartialEq>(areas: Areas<A>, target: Target, top: f32, right_to_left: bool) {
    let Some(host) = areas.get_mut(target.area) else { return };
    let offset = host.state(target.id).scroll;
    let Some(node) = host.placed().and_then(|placed| placed.find(target.id)) else { return };
    let Some(scroll) = node.scroll else { return };
    let now = Scrolled { offset, ..scroll };
    let Some((track, thumb)) = scroll_bar(node.rect, &now, right_to_left) else { return };
    let part = (top - track.y) / (track.height - thumb.height).max(1.0);
    host.scroll_to(target.id, part.clamp(0.0, 1.0) * (scroll.content - scroll.viewport));
}

/// The node with this id and where it is.
fn node_at<'a, A>(node: &'a Node<A>, placed: &'a Placed, id: Id) -> Option<(&'a Node<A>, &'a Placed)> {
    if placed.id == id {
        return Some((node, placed));
    }
    node.children.iter().zip(&placed.children).find_map(|(node, placed)| node_at(node, placed, id))
}

/// The width of what stands at the end of a text box.
fn trailing(placed: &Placed) -> f32 {
    placed.children.iter().map(|child| child.rect.width).sum()
}

/// The topmost node at `at` that takes a drop of this group.
fn drop_target<A: Clone + PartialEq>(areas: Areas<A>, at: Point, group: &str) -> Option<Target> {
    let (area, way) = hit(areas, at)?;
    let rung = way.into_iter().find(|rung| rung.on.drag.is_some_and(|drag| drag.group == group))?;
    Some(Target { area, id: rung.id })
}

/// Converts a pointer X coordinate inside a slider's rect into a clamped 0..=1 value.
fn slider_value(rect: Rect, spec: SliderSpec, x: f32, right_to_left: bool) -> f32 {
    let half = spec.thumb_diameter() / 2.0;
    let width = (rect.width - 2.0 * half).max(1.0);
    let raw = ((x - (rect.x + half)) / width).clamp(0.0, 1.0);
    if right_to_left { 1.0 - raw } else { raw }
}
