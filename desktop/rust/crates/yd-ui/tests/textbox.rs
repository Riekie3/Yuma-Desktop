// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Many of these are the owner's TaskIsland 2.0.0 tests (ti-ui/src/controls/textbox/tests.rs).

//! Text boxes (step R3.1): keys, mouse, clipboard and the program's own words, with real letter
//! widths and a made-up clipboard.

use std::cell::RefCell;
use std::rc::Rc;
use std::time::Instant;

use yd_ui::area::{Area, BuildCx, Host};
use yd_ui::geometry::{Point, Rect, Size};
use yd_ui::input::{Button, Input, Mods, key};
use yd_ui::interact::{Interaction, Response};
use yd_ui::node::{InputSpec, Kind, Node};
use yd_ui::text::Measurer;
use yd_ui::textbox::{BoxLook, Clipboard, EditCommand};
use yd_ui::theme::Colors;
use yd_ui::toolkit::Toolkit;

#[derive(Clone, Copy, Debug, PartialEq)]
enum Act {
    Clear,
}

#[derive(Clone, Default)]
struct Fake(Rc<RefCell<String>>);

impl Clipboard for Fake {
    fn get(&mut self, _: isize) -> Option<String> {
        Some(self.0.borrow().clone())
    }

    fn set(&mut self, _: isize, text: &str) -> bool {
        *self.0.borrow_mut() = text.to_owned();
        true
    }
}

/// What the page is built from: the box's description and whether it has a button at its end.
struct Page {
    spec: RefCell<InputSpec>,
    button: bool,
}

impl Area for Page {
    type Action = Act;

    fn build(&self, _: &BuildCx) -> Node<Act> {
        let mut field = Node::new(Kind::Input(self.spec.borrow().clone())).key("box").fill_width();
        if self.button {
            field.children.push(Node::stack(vec![]).key("x").size(32.0, 32.0).on_click(Act::Clear));
        }
        Node::column(vec![field])
    }
}

/// A window of 400 x 200 with one box.
struct Rig {
    page: Page,
    host: Host<Act>,
    ui: Interaction,
    clip: Fake,
    toolkit: Rc<Toolkit>,
    cx: BuildCx,
}

impl Rig {
    fn new(value: &str, change: impl FnOnce(&mut InputSpec)) -> Self {
        Self::build(value, false, false, change)
    }

    fn build(value: &str, button: bool, right_to_left: bool, change: impl FnOnce(&mut InputSpec)) -> Self {
        let cx = BuildCx {
            window: Size { width: 400.0, height: 200.0 },
            scale: 1.0,
            colors: Colors::DARK,
            right_to_left,
            software: true,
            animations: false,
        };
        let mut spec = InputSpec::new(value, &cx.colors);
        change(&mut spec);
        let toolkit = Rc::new(Toolkit::new().expect("a toolkit"));
        let clip = Fake::default();
        let mut ui = Interaction::new();
        ui.right_to_left = right_to_left;
        ui.set_toolkit(toolkit.clone());
        ui.set_clipboard(Box::new(clip.clone()));
        let page = Page { spec: RefCell::new(spec), button };
        let mut rig = Self { page, host: Host::new(), ui, clip, toolkit, cx };
        rig.update();
        assert!(rig.ui.focus_box(&mut [&mut rig.host], "box"), "no box");
        rig
    }

    fn update(&mut self) {
        let rect = Rect::new(0.0, 0.0, 400.0, 200.0);
        let mut text = Measurer { toolkit: &self.toolkit, right_to_left: self.cx.right_to_left };
        self.host.invalidate();
        self.host.update(&self.page, &self.cx, rect, &mut text);
        self.ui.refresh(&mut [&mut self.host]);
    }

    fn send(&mut self, input: Input) -> Response<Act> {
        self.ui.input(&mut [&mut self.host], input, Instant::now())
    }

    fn key(&mut self, pressed: u16, mods: Mods) -> Response<Act> {
        self.send(Input::Key { key: pressed, down: true, repeat: false, mods })
    }

    fn plain(&mut self, pressed: u16) -> Response<Act> {
        self.key(pressed, Mods::NONE)
    }

    fn ctrl(&mut self, pressed: u16) -> Response<Act> {
        self.key(pressed, Mods::CTRL)
    }

    fn type_text(&mut self, text: &str) {
        for letter in text.chars() {
            self.send(Input::Char(letter));
        }
    }

    fn text(&mut self) -> String {
        self.ui.text_of(&mut [&mut self.host], "box").expect("a box").to_owned()
    }

    fn look(&self) -> BoxLook {
        let marks = self.ui.marks(0).expect("marks");
        marks.boxes.values().next().expect("a look").clone()
    }

    fn selected(&self) -> String {
        let look = self.look();
        look.text[look.selection.0..look.selection.1].to_owned()
    }

    /// A point over the words, `x` from where they start, in the first line.
    fn over(&self, x: f32) -> Point {
        Point { x: 16.0 + x, y: self.page.spec.borrow().top() + 28.0 }
    }

    fn press(&mut self, at: Point, double: bool) {
        self.send(Input::Down { button: Button::Left, at, double });
    }

    fn release(&mut self, at: Point) {
        self.send(Input::Up { button: Button::Left, at });
    }
}

#[test]
fn typed_letters_go_into_the_box_and_the_program_hears_of_each() {
    let mut rig = Rig::new("", |_| {});
    assert!(rig.ui.typing(&mut [&mut rig.host]));
    let answer = rig.send(Input::Char('a'));
    let typed = answer.typed.expect("typed");
    assert_eq!((typed.text.as_ref(), typed.submitted, answer.used), ("a", false, true));
    assert_eq!(typed.key, Some("box".into()));
    rig.type_text("é😀中");
    assert_eq!(rig.text(), "aé😀中");
    // Space arrives both as a key and as a letter: once.
    assert!(rig.plain(key::SPACE).used);
    rig.type_text(" ");
    assert_eq!(rig.text(), "aé😀中 ");
    rig.plain(key::BACKSPACE);
    rig.plain(key::BACKSPACE);
    assert_eq!(rig.text(), "aé😀");
    let answer = rig.plain(key::ENTER);
    assert!(answer.typed.expect("sent off").submitted);
    // Tab is not the box's.
    let answer = rig.plain(key::TAB);
    assert!(answer.typed.is_none());
}

#[test]
fn cut_copy_paste_and_altgr() {
    let mut rig = Rig::new("hello world", |_| {});
    rig.plain(key::HOME);
    rig.key(key::RIGHT, Mods { ctrl: true, shift: true, ..Mods::NONE });
    assert_eq!(rig.selected(), "hello ");
    assert!(rig.ctrl(key::C).typed.is_none());
    assert_eq!(*rig.clip.0.borrow(), "hello ");
    rig.plain(key::END);
    rig.ctrl(key::V);
    assert_eq!(rig.text(), "hello worldhello ");
    rig.ctrl(key::Z);
    assert_eq!(rig.text(), "hello world");
    rig.ctrl(key::Y);
    assert_eq!(rig.text(), "hello worldhello ");
    rig.ctrl(key::A);
    rig.ctrl(key::X);
    assert_eq!(rig.text(), "");
    assert_eq!(*rig.clip.0.borrow(), "hello worldhello ");
    // The older keys for the same.
    rig.key(key::INSERT, Mods::SHIFT);
    rig.ctrl(key::A);
    rig.ctrl(key::INSERT);
    rig.key(key::DELETE, Mods::SHIFT);
    assert_eq!(rig.text(), "");
    // AltGr is Ctrl and Alt: it types, it does not paste.
    let altgr = Mods { ctrl: true, alt: true, ..Mods::NONE };
    assert!(!rig.key(key::V, altgr).used);
    assert_eq!(rig.text(), "");
    // A menu runs the same.
    assert!(rig.ui.can(&mut [&mut rig.host], EditCommand::Paste));
    assert!(!rig.ui.can(&mut [&mut rig.host], EditCommand::Cut));
    let answer = rig.ui.command(&mut [&mut rig.host], EditCommand::Paste);
    assert!(answer.typed.is_some());
}

#[test]
fn a_double_click_takes_a_word_and_dragging_selects_and_scrolls() {
    let mut rig = Rig::new("alpha beta", |_| {});
    let at = rig.over(10.0);
    rig.press(at, true);
    rig.release(at);
    assert_eq!(rig.selected(), "alpha");
    let long = "word ".repeat(60);
    let mut rig = Rig::new(&long, |_| {});
    assert!(rig.look().scroll.x > 0.0, "the caret at the end is not in view");
    rig.plain(key::HOME);
    assert_eq!(rig.look().scroll.x, 0.0);
    let start = rig.over(1.0);
    rig.press(start, false);
    // Past the right edge: the end of what is seen, and further with every move.
    let far = rig.over(1000.0);
    rig.send(Input::Move(far));
    let first = rig.look();
    rig.send(Input::Move(far));
    let second = rig.look();
    rig.release(far);
    assert_eq!(first.selection.0, 0);
    assert!(second.caret > first.caret, "no further: {} {}", first.caret, second.caret);
    assert!(second.scroll.x > 0.0);
}

#[test]
fn shift_and_a_click_keep_the_other_end() {
    let mut rig = Rig::new("alpha beta", |_| {});
    let start = rig.over(0.0);
    rig.press(start, false);
    rig.release(start);
    rig.key(key::SHIFT, Mods::SHIFT);
    let end = rig.over(340.0);
    rig.press(end, false);
    rig.release(end);
    assert_eq!(rig.selected(), "alpha beta");
}

#[test]
fn a_click_outside_leaves_the_box() {
    let mut rig = Rig::new("a", |_| {});
    assert!(rig.look().focused);
    let below = Point { x: 10.0, y: 150.0 };
    rig.press(below, false);
    rig.release(below);
    assert!(!rig.look().focused && !rig.ui.typing(&mut [&mut rig.host]));
    assert_eq!(rig.ui.caret(), None);
    assert!(rig.send(Input::Char('x')).typed.is_none());
    assert_eq!(rig.text(), "a");
}

#[test]
fn the_programs_words_take_the_place_only_with_a_higher_revision() {
    let mut rig = Rig::new("", |spec| spec.revision = 4);
    rig.type_text("typ");
    // The program sends an older echo: the typed words stay.
    rig.page.spec.borrow_mut().value = "ty".into();
    rig.update();
    assert_eq!(rig.text(), "typ");
    rig.page.spec.borrow_mut().revision = 3;
    rig.update();
    assert_eq!(rig.text(), "typ");
    {
        let mut spec = rig.page.spec.borrow_mut();
        spec.value = "a suggestion".into();
        spec.revision = 5;
    }
    rig.update();
    assert_eq!(rig.text(), "a suggestion");
    assert_eq!(rig.look().caret, "a suggestion".len());
    // The same revision again changes nothing.
    rig.type_text("!");
    rig.update();
    assert_eq!(rig.text(), "a suggestion!");
}

#[test]
fn a_secret_shows_dots_and_cannot_be_copied_or_undone() {
    let mut rig = Rig::new("", |spec| spec.secret = true);
    *rig.clip.0.borrow_mut() = "SID=abc; é".to_owned();
    let answer = rig.ctrl(key::V);
    assert_eq!(answer.typed.as_ref().expect("typed").text.as_ref(), "SID=abc; é");
    let seen = rig.look();
    assert_eq!(seen.text.as_ref(), "•".repeat(10));
    assert_eq!(seen.caret, seen.text.len());
    // Neither the answer nor the marks show it.
    let written = format!("{answer:?} {:?}", rig.ui.marks(0));
    assert!(!written.contains("abc"), "{written}");
    *rig.clip.0.borrow_mut() = "untouched".to_owned();
    rig.ctrl(key::A);
    rig.ctrl(key::C);
    rig.ctrl(key::X);
    assert_eq!(*rig.clip.0.borrow(), "untouched");
    assert_eq!(rig.text(), "SID=abc; é");
    rig.plain(key::BACKSPACE);
    rig.ctrl(key::Z);
    assert_eq!(rig.text(), "", "undo brought a secret back");
    // The description of the node does not write it out either.
    let spec = InputSpec { secret: true, ..InputSpec::new("SID=abc", &Colors::DARK) };
    assert!(!format!("{spec:?}").contains("abc"));
    // A click and the arrows count letters, not bytes of dots.
    let mut rig = Rig::new("éé12", |spec| spec.secret = true);
    let start = rig.over(0.0);
    rig.press(start, false);
    rig.release(start);
    rig.plain(key::RIGHT);
    rig.type_text("x");
    assert_eq!(rig.text(), "éxé12");
}

#[test]
fn a_button_at_the_end_takes_its_click_and_the_program_empties_the_box() {
    let mut rig = Rig::build("tag", true, false, |_| {});
    let marks = rig.ui.caret().expect("a caret");
    let button = Point { x: 400.0 - 4.0 - 16.0, y: 28.0 };
    rig.press(button, false);
    let answer = rig.send(Input::Up { button: Button::Left, at: button });
    assert_eq!(answer.actions, [Act::Clear]);
    let answer = rig.ui.set_text(&mut [&mut rig.host], "box", "");
    assert_eq!(answer.typed.expect("typed").text.as_ref(), "");
    assert_eq!(rig.text(), "");
    // The words end before the button.
    let long = "word ".repeat(60);
    let rig = Rig::build(&long, true, false, |_| {});
    let caret = rig.ui.caret().expect("a caret");
    assert!(caret.right() <= 400.0 - 32.0 - 8.0 + 2.0, "{caret:?}");
    assert!(marks.x < caret.x);
}

#[test]
fn several_lines_up_down_home_end_and_the_wheel() {
    let mut rig = Rig::new("one long line\r\nab\r\nanother long line\r\nfour\r\nfive", |spec| spec.lines = 3);
    rig.ctrl(key::HOME);
    assert_eq!(rig.look().scroll.y, 0.0);
    rig.plain(key::END);
    assert_eq!(rig.look().caret, "one long line".len());
    // Down and down keeps the column through the short line.
    rig.plain(key::DOWN);
    assert_eq!(rig.look().caret, "one long line\r\nab".len());
    rig.plain(key::DOWN);
    let caret = rig.look().caret;
    assert!(caret > "one long line\r\nab\r\nanother".len(), "{caret}");
    rig.plain(key::HOME);
    assert_eq!(rig.look().caret, "one long line\r\nab\r\n".len());
    // Enter makes a line and does not send off.
    rig.ctrl(key::END);
    let answer = rig.plain(key::ENTER);
    assert!(!answer.typed.expect("typed").submitted);
    assert!(rig.text().ends_with("five\r\n"));
    assert_eq!(rig.look().scroll.y, 3.0 * 24.0);
    let over = rig.over(5.0);
    rig.send(Input::Wheel { at: over, x: 0.0, y: -1.0 });
    assert_eq!(rig.look().scroll.y, 0.0);
}

#[test]
fn end_stays_on_a_wrapped_line() {
    let mut rig = Rig::new(&"wrapped words ".repeat(12), |spec| spec.lines = 4);
    rig.ctrl(key::HOME);
    let top = rig.ui.caret().expect("a caret");
    rig.plain(key::END);
    let end = rig.ui.caret().expect("a caret");
    assert_eq!(end.y, top.y, "End went to the next line");
    assert!(end.x > top.x + 100.0);
}

#[test]
fn right_to_left_words_start_at_the_right_and_the_arrows_follow_the_eye() {
    let mut rig = Rig::build("", false, true, |_| {});
    let empty = rig.ui.caret().expect("a caret");
    assert!(empty.x > 300.0, "{empty:?}");
    rig.type_text("שלום");
    let after = rig.ui.caret().expect("a caret");
    assert!(after.x < empty.x);
    // To the right is back in the word.
    rig.plain(key::RIGHT);
    assert_eq!(rig.look().caret, "שלו".len());
    rig.plain(key::LEFT);
    assert_eq!(rig.look().caret, "שלום".len());
    // Latin words in such a window run from left to right as ever.
    let mut rig = Rig::build("abc", false, true, |_| {});
    rig.plain(key::LEFT);
    assert_eq!(rig.look().caret, 2);
}

#[test]
fn the_label_and_the_error_need_room_and_the_box_says_where_its_caret_is() {
    let mut rig = Rig::new("", |spec| {
        spec.label = Some("Cookie".into());
        spec.error = Some("Not accepted".into());
    });
    let placed = rig.host.placed().expect("placed").children[0].rect;
    assert_eq!(placed.height, 8.0 + 56.0 + 20.0);
    let caret = rig.ui.caret().expect("a caret");
    assert_eq!((caret.x, caret.y, caret.height), (16.0, 24.0, 24.0));
    rig.send(Input::Active(false));
    assert_eq!(rig.ui.caret(), None);
    assert!(!rig.look().caret_on);
    rig.send(Input::Active(true));
    assert!(rig.look().caret_on);
    rig.ui.blink();
    assert!(!rig.look().caret_on);
    // Typing shows it again.
    rig.type_text("a");
    assert!(rig.look().caret_on);
}

#[test]
fn a_box_that_is_gone_is_forgotten() {
    let mut rig = Rig::new("", |_| {});
    rig.type_text("abc");
    let mut empty: Host<Act> = Host::new();
    rig.ui.refresh(&mut [&mut empty]);
    assert!(rig.ui.marks(0).expect("marks").boxes.is_empty());
    // Built again it starts from the program's value.
    rig.ui.refresh(&mut [&mut rig.host]);
    assert_eq!(rig.text(), "");
}

#[test]
fn a_box_without_the_keyboard_shows_its_start() {
    let long = "first\nsecond\nthird\nfourth\nfifth";
    let mut rig = Rig::new(long, |spec| spec.lines = 2);
    let down = rig.look().scroll.y;
    assert!(down > 0.0, "with the keyboard the caret, at the end, is in sight");
    // Another revision of the words while the box does not have the keyboard.
    rig.send(Input::Down { button: Button::Left, at: Point { x: 390.0, y: 190.0 }, double: false });
    {
        let mut spec = rig.page.spec.borrow_mut();
        spec.revision = 1;
        spec.value = long.into();
    }
    rig.update();
    assert_eq!(rig.look().scroll.y, 0.0);
    assert!(rig.ui.focus_box(&mut [&mut rig.host], "box"));
    assert_eq!(rig.look().scroll.y, down);
}
