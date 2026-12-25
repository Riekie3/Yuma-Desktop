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
use std::time::{Duration, Instant};

use crate::anim::{Animator, Motion};
use crate::area::Host;
use crate::geometry::{Point, Rect};
use crate::input::{Button, Input, Mods, key};
use crate::layout::{Id, Placed, Scrolled, child_id, child_ids};
use crate::node::{Actions, Kind, Node};
use crate::theme::motion;
use crate::window::Cursor;

/// How far the mouse goes, pressed, before it drags.
const DRAG_STARTS: f32 = 4.0;
/// A notch of the wheel with Windows' usual three lines.
const NOTCH: f32 = 100.0;
const USUAL_LINES: u32 = 3;
/// The time constant of smooth scrolling.
const SCROLL_TAU: Duration = Duration::from_millis(40);
const PRESS: Motion = Motion::Curve { time: Duration::from_millis(60), bezier: [0.25, 0.1, 0.25, 1.0] };
const RELEASE: Motion = Motion::Spring { damping: motion::PRESS_DAMPING, stiffness: motion::STIFFNESS };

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
}

impl<A> Default for Response<A> {
    fn default() -> Self {
        Self { actions: Vec::new(), redraw: false, used: false, drag: None }
    }
}

/// What painting has to show of one area.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct Marks {
    /// The nodes under the mouse that show it.
    pub hover: HashSet<Id>,
    /// The node the keyboard is on.
    pub ring: Option<Id>,
    /// Nodes that are smaller than usual.
    pub scales: HashMap<Id, f32>,
}

/// One node on the way from the one under the mouse up to the area.
struct Rung<A> {
    id: Id,
    rect: Rect,
    on: Actions<A>,
    input: bool,
    slider: bool,
    hover: bool,
    press: f32,
    scroll: Option<Scrolled>,
}

impl<A: Clone> Rung<A> {
    fn of(node: &Node<A>, placed: &Placed) -> Self {
        Self {
            id: placed.id,
            rect: placed.rect,
            on: node.on.clone(),
            input: matches!(node.kind, Kind::Input(_)),
            slider: matches!(node.kind, Kind::Slider(_)),
            hover: node.paint.hover.is_some(),
            press: node.paint.press,
            scroll: placed.scroll,
        }
    }

    /// Takes the left button.
    fn pressable(&self) -> bool {
        self.on.click.is_some() || self.on.double.is_some() || self.on.drag.is_some() || self.focusable()
    }

    fn focusable(&self) -> bool {
        self.on.click.is_some() || self.input || self.slider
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
    if node.on.click.is_some() || matches!(node.kind, Kind::Input(_) | Kind::Slider(_)) {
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

    pub fn is_moving(&self) -> bool {
        self.scales.is_active() || self.scrolls.is_active()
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
                answer.redraw |= self.hover(areas);
            }
            Input::Leave => {
                self.pointer = None;
                self.over(false, now, &mut answer);
                answer.redraw |= self.hover(areas);
            }
            Input::Down { button, at, double } => {
                self.pointer = Some(at);
                self.down(areas, button, at, double, now, &mut answer);
                answer.redraw |= self.hover(areas);
            }
            Input::Up { button, at } => {
                self.pointer = Some(at);
                self.up(areas, button, at, now, &mut answer);
                answer.redraw |= self.hover(areas);
            }
            Input::Wheel { at, x, y } => {
                self.pointer = Some(at);
                self.wheel(areas, at, x, y, now, &mut answer);
            }
            Input::Key { key, down: true, mods, .. } => self.key(areas, key, mods, now, &mut answer),
            Input::Key { .. } => {}
            Input::Cancel => self.cancel(now, &mut answer),
        }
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
        let found = hit(areas, at).and_then(|(area, way)| {
            let rung = way.into_iter().find(|rung| match button {
                Button::Left => rung.pressable(),
                _ => rung.on.menu.is_some(),
            })?;
            Some((Target { area, id: rung.id }, rung))
        });
        if button == Button::Left {
            // A click on empty space leaves the text box.
            self.focus = found.as_ref().filter(|(_, rung)| rung.focusable()).map(|(target, _)| *target);
        }
        let Some((target, rung)) = found else { return };
        answer.used = true;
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
        let action = match button {
            Button::Left if press.double && rung.on.double.is_some() => rung.on.double,
            Button::Left => rung.on.click,
            _ => rung.on.menu,
        };
        answer.actions.extend(action);
    }

    fn cancel<A>(&mut self, now: Instant, answer: &mut Response<A>) {
        let Some(press) = self.press.take() else { return };
        answer.redraw |= self.shrink(press.target, 1.0, RELEASE, now);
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
        match pressed {
            key::TAB if !mods.ctrl && !mods.alt => {
                self.tab(areas, mods.shift);
                if self.focus.is_some() {
                    (answer.redraw, answer.used) = (true, true);
                }
            }
            // Space never presses the node with the focus: it plays and pauses.
            key::ENTER if mods.plain() => self.act(areas, |on| on.click, answer),
            key::APPS if mods.plain() => self.act(areas, |on| on.menu, answer),
            key::F10 if mods == Mods::SHIFT => self.act(areas, |on| on.menu, answer),
            key::ESCAPE if self.press.as_ref().is_some_and(|press| press.dragging) => {
                self.cancel(now, answer);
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
        let action = find(areas, focus).and_then(|way| way.into_iter().next()).and_then(|r| which(r.on));
        answer.used |= action.is_some();
        answer.actions.extend(action);
    }

    fn tab<A: Clone + PartialEq>(&mut self, areas: Areas<A>, back: bool) {
        let mut all = Vec::new();
        for (area, host) in areas.iter().enumerate() {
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
    fn hover<A: Clone + PartialEq>(&mut self, areas: Areas<A>) -> bool {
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
        }
        changed
    }

    /// The hosts were updated: what is under the mouse may be another node now, without the
    /// mouse having moved. True when the marks changed.
    pub fn refresh<A: Clone + PartialEq>(&mut self, areas: Areas<A>) -> bool {
        self.marks.resize_with(areas.len(), Marks::default);
        let mut changed = false;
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
        self.hover(areas) || changed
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

/// The topmost node at `at` that takes a drop of this group.
fn drop_target<A: Clone + PartialEq>(areas: Areas<A>, at: Point, group: &str) -> Option<Target> {
    let (area, way) = hit(areas, at)?;
    let rung = way.into_iter().find(|rung| rung.on.drag.is_some_and(|drag| drag.group == group))?;
    Some(Target { area, id: rung.id })
}
