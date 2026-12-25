// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Mouse, keyboard and movement (step R2.6), with made-up events and a made-up clock.

use std::cell::Cell;
use std::rc::Rc;
use std::time::{Duration, Instant};

use yd_ui::area::{Area, BuildCx, Host};
use yd_ui::geometry::{Point, Rect, Size};
use yd_ui::input::{Button, Input, Mods, key};
use yd_ui::interact::{Drag, Interaction, Response, Target};
use yd_ui::layout::{Id, MeasureText};
use yd_ui::node::{InputSpec, Kind, Node, TextSpec};
use yd_ui::theme::{Color, Colors};
use yd_ui::window::Cursor;

#[derive(Clone, Copy, Debug, PartialEq)]
enum Act {
    A,
    MenuA,
    DoubleA,
    B,
    Row(u32),
    Panel,
}

const TINT: Color = Color::argb(0x2000_0000);

struct NoText;

impl MeasureText for NoText {
    fn measure(&mut self, _: &TextSpec, _: Option<f32>) -> Size {
        Size { width: 0.0, height: 0.0 }
    }
}

/// What the page is built from.
#[derive(Default)]
struct State {
    without_a: Cell<bool>,
    b_first: Cell<bool>,
}

/// From the top: button A (0..30), button B (30..60), a scroll of four rows of 20 in 40 of
/// room (60..100), a text box (100..120), two rows that can be carried (120..160), nothing.
struct Page(Rc<State>);

impl Area for Page {
    type Action = Act;

    fn build(&self, _: &BuildCx) -> Node<Act> {
        let button = |name: &'static str, action| {
            Node::stack(vec![]).key(name).size(100.0, 30.0).on_click(action).hover(TINT)
        };
        let a = button("a", Act::A).on_menu(Act::MenuA).on_double(Act::DoubleA);
        let mut parts = Vec::new();
        if !self.0.without_a.get() {
            parts.push(a);
        }
        parts.push(button("b", Act::B));
        if self.0.b_first.get() {
            parts.reverse();
        }
        let rows = (0..4)
            .map(|i| {
                let row = Node::stack(vec![]).key(u64::from(i)).size(100.0, 20.0);
                row.on_click(Act::Row(i)).press_scale(1.0).hover(TINT)
            })
            .collect();
        parts.push(Node::scroll(rows).key("list").size(100.0, 40.0));
        let text = InputSpec { value: "".into(), placeholder: "".into() };
        parts.push(Node::new(Kind::Input(text)).key("box").size(100.0, 20.0));
        for name in ["one", "two"] {
            parts.push(Node::stack(vec![]).key(name).size(100.0, 20.0).draggable("songs"));
        }
        Node::column(parts)
    }
}

/// A pop-up over the page: a panel at the right, and nothing else in the way.
struct PopUp;

impl Area for PopUp {
    type Action = Act;

    fn build(&self, _: &BuildCx) -> Node<Act> {
        let panel = Node::stack(vec![]).size(40.0, 200.0).background(TINT).on_click(Act::Panel);
        Node::row(vec![Node::gap_box(60.0, 10.0), panel])
    }
}

fn cx() -> BuildCx {
    BuildCx {
        window: Size { width: 100.0, height: 200.0 },
        scale: 1.0,
        colors: Colors::DARK,
        right_to_left: false,
        software: true,
        animations: true,
    }
}

struct Setup {
    state: Rc<State>,
    host: Host<Act>,
    ui: Interaction,
    now: Instant,
}

const AREA: Rect = Rect { x: 0.0, y: 0.0, width: 100.0, height: 200.0 };

fn point(x: f32, y: f32) -> Point {
    Point { x, y }
}

impl Setup {
    fn new() -> Self {
        let mut setup =
            Self { state: Rc::default(), host: Host::new(), ui: Interaction::new(), now: Instant::now() };
        setup.frame(0);
        setup
    }

    /// What the program does in `draw`, `after` milliseconds later. True: still moving.
    fn frame(&mut self, after: u64) -> bool {
        self.now += Duration::from_millis(after);
        let mut areas = [&mut self.host];
        let moving = self.ui.step(&mut areas, self.now);
        self.host.update(&Page(self.state.clone()), &cx(), AREA, &mut NoText);
        let mut areas = [&mut self.host];
        self.ui.refresh(&mut areas);
        moving
    }

    fn send(&mut self, input: Input) -> Response<Act> {
        let mut areas = [&mut self.host];
        self.ui.input(&mut areas, input, self.now)
    }

    fn move_to(&mut self, x: f32, y: f32) -> Response<Act> {
        self.send(Input::Move(point(x, y)))
    }

    fn down(&mut self, button: Button, x: f32, y: f32) -> Response<Act> {
        self.send(Input::Down { button, at: point(x, y), double: false })
    }

    fn up(&mut self, button: Button, x: f32, y: f32) -> Response<Act> {
        self.send(Input::Up { button, at: point(x, y) })
    }

    fn click(&mut self, button: Button, x: f32, y: f32) -> Vec<Act> {
        self.down(button, x, y);
        self.up(button, x, y).actions
    }

    fn press(&mut self, pressed: u16, mods: Mods) -> Response<Act> {
        self.send(Input::Key { key: pressed, down: true, repeat: false, mods })
    }

    fn wheel(&mut self, y: f32) -> Response<Act> {
        self.send(Input::Wheel { at: point(10.0, 70.0), x: 0.0, y })
    }

    fn id(&self, name: &'static str) -> Id {
        self.host.find(name).expect("a node with this key")
    }

    fn row(&self, number: u64) -> Id {
        self.host.find(number).expect("a row")
    }

    fn scrolled(&self) -> f32 {
        self.host.state(self.id("list")).scroll
    }

    fn hovered(&self) -> Vec<Id> {
        self.ui.marks(0).expect("marks").hover.iter().copied().collect()
    }

    fn scale(&self, id: Id) -> Option<f32> {
        self.ui.marks(0).expect("marks").scales.get(&id).copied()
    }

    fn target(&self, name: &'static str) -> Target {
        Target { area: 0, id: self.id(name) }
    }
}

#[test]
fn the_mouse_finds_the_node_under_it() {
    let mut s = Setup::new();
    let moved = s.move_to(10.0, 10.0);
    assert!(moved.redraw);
    assert_eq!(s.hovered(), [s.id("a")]);
    assert_eq!(s.ui.cursor(), Cursor::Hand);
    // Inside the same node nothing changes: no frame is asked for.
    assert!(!s.move_to(50.0, 20.0).redraw);
    s.move_to(10.0, 45.0);
    assert_eq!(s.hovered(), [s.id("b")]);
    // Nothing there: no hover, the arrow.
    s.move_to(10.0, 180.0);
    assert!(s.hovered().is_empty());
    assert_eq!(s.ui.cursor(), Cursor::Arrow);
    s.move_to(10.0, 110.0);
    assert_eq!(s.ui.cursor(), Cursor::Text);
    s.move_to(10.0, 10.0);
    assert!(s.send(Input::Leave).redraw);
    assert!(s.hovered().is_empty());
}

#[test]
fn a_click_needs_both_ends_on_the_node() {
    let mut s = Setup::new();
    assert_eq!(s.click(Button::Left, 10.0, 10.0), [Act::A]);
    s.down(Button::Left, 10.0, 10.0);
    s.move_to(10.0, 45.0);
    assert!(s.up(Button::Left, 10.0, 45.0).actions.is_empty(), "let go elsewhere");
    assert!(!s.down(Button::Left, 10.0, 180.0).used);
    s.up(Button::Left, 10.0, 180.0);
    assert!(s.click(Button::Middle, 10.0, 10.0).is_empty());
}

#[test]
fn double_and_right_clicks() {
    let mut s = Setup::new();
    assert_eq!(s.click(Button::Left, 10.0, 10.0), [Act::A], "the first of the two");
    s.send(Input::Down { button: Button::Left, at: point(10.0, 10.0), double: true });
    assert_eq!(s.up(Button::Left, 10.0, 10.0).actions, [Act::DoubleA]);
    // A node without a double action is simply clicked again.
    s.send(Input::Down { button: Button::Left, at: point(10.0, 45.0), double: true });
    assert_eq!(s.up(Button::Left, 10.0, 45.0).actions, [Act::B]);
    assert_eq!(s.click(Button::Right, 10.0, 10.0), [Act::MenuA]);
    assert!(!s.down(Button::Right, 10.0, 45.0).used, "no menu there");
}

#[test]
fn a_pressed_node_shrinks_and_springs_back() {
    let mut s = Setup::new();
    let a = s.id("a");
    assert!(s.down(Button::Left, 10.0, 10.0).redraw);
    assert!(s.frame(30));
    let half = s.scale(a).expect("on its way");
    assert!(half < 1.0 && half > 0.96, "{half}");
    assert!(!s.frame(40), "at rest while held: no more frames");
    assert_eq!(s.scale(a), Some(0.96));
    // Off the node it comes back; on again it shrinks again.
    s.move_to(10.0, 180.0);
    assert!(s.ui.is_moving());
    s.frame(500);
    assert_eq!(s.scale(a), None);
    s.move_to(10.0, 10.0);
    s.frame(100);
    assert_eq!(s.scale(a), Some(0.96));
    s.up(Button::Left, 10.0, 10.0);
    assert!(s.frame(20));
    assert!(!s.frame(500));
    assert_eq!(s.scale(a), None);
    // A node that does not shrink stays as it is.
    s.down(Button::Left, 10.0, 70.0);
    assert!(!s.ui.is_moving());
}

#[test]
fn movement_stays_with_its_node_in_a_new_tree() {
    let mut s = Setup::new();
    let a = s.id("a");
    s.down(Button::Left, 10.0, 10.0);
    s.frame(100);
    // B moves before A.
    s.state.b_first.set(true);
    s.host.invalidate();
    s.frame(16);
    assert_eq!(s.scale(a), Some(0.96));
    assert_eq!(s.id("a"), a);
    // The mouse has not moved, and it is over B now.
    assert_eq!(s.hovered(), [s.id("b")]);
}

#[test]
fn a_node_that_is_gone_takes_its_hover_and_press_with_it() {
    let mut s = Setup::new();
    s.down(Button::Left, 10.0, 10.0);
    s.state.without_a.set(true);
    s.host.invalidate();
    s.frame(16);
    assert_eq!(s.hovered(), [s.id("b")], "B moved up under the mouse");
    assert!(s.up(Button::Left, 10.0, 10.0).actions.is_empty(), "B was never pressed");
    assert_eq!(s.ui.focused(), None);
    // And it comes back at its usual size.
    s.state.without_a.set(false);
    s.host.invalidate();
    s.frame(16);
    assert_eq!(s.scale(s.id("a")), None);
}

#[test]
fn a_wheel_notch_glides_and_hover_follows_without_the_mouse_moving() {
    let mut s = Setup::new();
    s.move_to(10.0, 70.0);
    assert_eq!(s.hovered(), [s.row(0)]);
    let turned = s.wheel(1.0);
    assert!(turned.used && turned.redraw);
    assert_eq!(s.scrolled(), 0.0, "not yet");
    assert!(s.frame(20));
    let soon = s.scrolled();
    assert!(soon > 5.0 && soon < 35.0, "{soon}");
    assert!(!s.frame(1000));
    assert_eq!(s.scrolled(), 40.0, "the end: the content is 80 in 40");
    assert_eq!(s.hovered(), [s.row(2)]);
    // At the end the wheel moves nothing and asks for nothing.
    assert!(!s.wheel(1.0).used);
    assert!(!s.ui.is_moving());
}

#[test]
fn a_touchpads_small_steps_add_up() {
    let mut s = Setup::new();
    for _ in 0..50 {
        assert!(s.wheel(0.001).used);
        s.frame(4);
    }
    // Fifty steps of a tenth of a DIP.
    assert!((s.scrolled() - 5.0).abs() < 0.001, "{}", s.scrolled());
    assert!(!s.ui.is_moving());
    s.wheel(-0.02);
    s.frame(4);
    assert!((s.scrolled() - 3.0).abs() < 0.001, "{}", s.scrolled());
    // Windows set to more lines a notch moves further.
    s.ui.wheel_lines = 1;
    s.wheel(0.3);
    s.frame(4);
    assert!((s.scrolled() - 13.0).abs() < 0.001, "{}", s.scrolled());
}

#[test]
fn with_animations_off_everything_is_there_at_once() {
    let mut s = Setup::new();
    // Switched off in the middle of a glide: it arrives.
    s.wheel(1.0);
    s.ui.set_animations(false);
    assert!(!s.frame(1));
    assert_eq!(s.scrolled(), 40.0);
    s.wheel(-1.0);
    assert_eq!(s.scrolled(), 0.0);
    s.down(Button::Left, 10.0, 10.0);
    assert!(!s.frame(16));
    assert_eq!(s.scale(s.id("a")), None);
}

#[test]
fn something_can_be_carried_and_dropped() {
    let mut s = Setup::new();
    let (one, two) = (s.target("one"), s.target("two"));
    s.down(Button::Left, 10.0, 125.0);
    assert_eq!(s.move_to(10.0, 128.0).drag, None, "a shaky hand is no drag");
    let at = point(10.0, 125.0);
    assert_eq!(s.move_to(10.0, 132.0).drag, Some(Drag::Start { from: one, at }));
    let at = point(10.0, 150.0);
    let over = s.move_to(at.x, at.y);
    assert_eq!(over.drag, Some(Drag::Move { from: one, over: Some(two), at }));
    assert_eq!(s.ui.cursor(), Cursor::Arrow);
    let at = point(10.0, 10.0);
    let off = s.move_to(at.x, at.y);
    assert_eq!(off.drag, Some(Drag::Move { from: one, over: None, at }));
    assert_eq!(s.ui.cursor(), Cursor::No);
    let dropped = s.up(Button::Left, 10.0, 150.0);
    assert_eq!(dropped.drag, Some(Drag::Drop { from: one, over: Some(two), at: point(10.0, 150.0) }));
    assert!(dropped.actions.is_empty());

    // Esc and a lost mouse give it up.
    for end in [Input::Key { key: key::ESCAPE, down: true, repeat: false, mods: Mods::NONE }, Input::Cancel] {
        s.down(Button::Left, 10.0, 125.0);
        s.move_to(10.0, 150.0);
        let ended = s.send(end);
        assert_eq!((ended.drag, ended.used), (Some(Drag::Cancel { from: one }), true));
        assert_eq!(s.up(Button::Left, 10.0, 150.0).drag, None);
    }
}

#[test]
fn tab_goes_round_and_only_the_keyboard_shows_the_ring() {
    let mut s = Setup::new();
    let ring = |s: &Setup| s.ui.marks(0).expect("marks").ring;
    // Enter does nothing to what was clicked with the mouse.
    s.click(Button::Left, 10.0, 10.0);
    assert_eq!(ring(&s), None);
    assert!(!s.press(key::ENTER, Mods::NONE).used);
    // Tab goes on from there.
    assert!(s.press(key::TAB, Mods::NONE).used);
    assert_eq!(ring(&s), Some(s.id("b")));
    assert_eq!(s.press(key::ENTER, Mods::NONE).actions, [Act::B]);
    // Space is the program's (play and pause): it presses nothing here.
    assert!(s.press(key::SPACE, Mods::NONE).actions.is_empty());

    let order: Vec<Id> = (0..5)
        .map(|_| {
            s.press(key::TAB, Mods::NONE);
            s.frame(16);
            ring(&s).expect("a ring")
        })
        .collect();
    assert_eq!(order, [s.row(0), s.row(1), s.row(2), s.row(3), s.id("box")]);
    // The rows that were out of sight were brought in.
    assert_eq!(s.scrolled(), 40.0);
    s.press(key::TAB, Mods::NONE);
    assert_eq!(ring(&s), Some(s.id("a")), "round to the first");
    s.press(key::TAB, Mods::SHIFT);
    assert_eq!(ring(&s), Some(s.id("box")), "and back to the last");
    s.press(key::TAB, Mods::SHIFT);
    s.press(key::TAB, Mods::SHIFT);
    s.press(key::TAB, Mods::SHIFT);
    s.press(key::TAB, Mods::SHIFT);
    s.frame(16);
    assert_eq!((ring(&s), s.scrolled()), (Some(s.row(0)), 0.0), "brought back up");

    s.press(key::TAB, Mods::NONE);
    s.press(key::TAB, Mods::SHIFT);
    s.press(key::TAB, Mods::SHIFT);
    s.press(key::TAB, Mods::SHIFT);
    assert_eq!(ring(&s), Some(s.id("a")));
    assert_eq!(s.press(key::APPS, Mods::NONE).actions, [Act::MenuA]);
    assert_eq!(s.press(key::F10, Mods::SHIFT).actions, [Act::MenuA]);
    // The mouse takes the ring away.
    assert!(s.down(Button::Left, 10.0, 180.0).redraw);
    assert_eq!(ring(&s), None);
}

#[test]
fn a_text_box_keeps_the_keyboard_until_a_click_elsewhere() {
    let mut s = Setup::new();
    s.click(Button::Left, 10.0, 110.0);
    let mut areas = [&mut s.host];
    assert!(s.ui.typing(&mut areas));
    s.click(Button::Left, 10.0, 180.0);
    let mut areas = [&mut s.host];
    assert!(!s.ui.typing(&mut areas));
}

#[test]
fn what_lies_on_top_takes_the_mouse() {
    let mut s = Setup::new();
    let mut top: Host<Act> = Host::new();
    top.update(&PopUp, &cx(), AREA, &mut NoText);
    let mut click = |x: f32| {
        let mut areas = [&mut s.host, &mut top];
        let at = point(x, 10.0);
        let down = Input::Down { button: Button::Left, at, double: false };
        s.ui.input(&mut areas, down, s.now);
        s.ui.input(&mut areas, Input::Up { button: Button::Left, at }, s.now).actions
    };
    assert_eq!(click(80.0), [Act::Panel], "not the button under it");
    assert_eq!(click(30.0), [Act::A], "the pop-up is empty there");
}

#[test]
fn quiet_after_everything() {
    let mut s = Setup::new();
    s.click(Button::Left, 10.0, 10.0);
    s.wheel(1.0);
    s.frame(2000);
    assert!(!s.ui.is_moving());
    assert!(!s.frame(2000));
    s.move_to(10.0, 180.0);
    assert!(!s.move_to(11.0, 181.0).redraw);
    assert!(!s.send(Input::Key { key: key::SPACE, down: false, repeat: false, mods: Mods::NONE }).redraw);
}
