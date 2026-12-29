// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Long lists and grids (step R3.2), with made-up rows, events and clock.

use std::cell::RefCell;
use std::rc::Rc;
use std::time::{Duration, Instant};

use windows::Win32::System::ProcessStatus::{
    GetProcessMemoryInfo, PROCESS_MEMORY_COUNTERS, PROCESS_MEMORY_COUNTERS_EX,
};
use windows::Win32::System::Threading::GetCurrentProcess;
use yd_ui::area::{Area, BuildCx, Host};
use yd_ui::geometry::{Point, Rect, Size};
use yd_ui::gpu::draw_picture;
use yd_ui::input::{Button, Input, Mods, key};
use yd_ui::interact::{Interaction, Moved, Response};
use yd_ui::layout::Placed;
use yd_ui::node::{Align, CoverSpec, Key, Kind, Length, Node, TextSpec};
use yd_ui::paint::{Live, paint_live};
use yd_ui::text::Measurer;
use yd_ui::theme::{Color, Colors, text};
use yd_ui::toolkit::Toolkit;

const ROW: f32 = 50.0;
const HIGH: f32 = 400.0;
const WIDE: f32 = 300.0;

#[derive(Clone, Copy, Debug, PartialEq)]
enum Act {
    Play(u64),
}

/// The rows of the page, by the key of their entry; and how the list is set up.
#[derive(Clone)]
struct Page {
    rows: Rc<RefCell<Vec<u64>>>,
    shape: Shape,
}

#[derive(Clone, Copy, PartialEq)]
enum Shape {
    Plain,
    /// Every tenth row is a header, half as high as the others are.
    Headed,
    Movable,
    Grid,
    Sideways,
    /// The first row is a head, as high as what is in it.
    Headed130,
}

impl Area for Page {
    type Action = Act;

    fn build(&self, _: &BuildCx) -> Node<Act> {
        let count = self.rows.borrow().len();
        let rows = self.rows.clone();
        let key = move |at: usize| Key::Number(rows.borrow()[at]);
        let rows = self.rows.clone();
        let shape = self.shape;
        let row = move |at: usize| {
            let id = rows.borrow()[at];
            if shape == Shape::Headed130 && at == 0 {
                return Node::gap_box(0.0, 130.0).fill_width();
            }
            let words = TextSpec::new(format!("Row {id}"), text::BODY_LARGE, Colors::DARK.on_surface);
            Node::row(vec![Node::text(words)]).fill_width().on_click(Act::Play(id))
        };
        let list = match self.shape {
            Shape::Grid => Node::grid(count, 90.0, ROW, key, row),
            Shape::Headed => Node::list(count, ROW, key, row)
                .headers(|at| at % 10 == 0)
                .lengths(|at| if at % 10 == 0 { ROW / 2.0 } else { ROW }),
            Shape::Movable => Node::list(count, ROW, key, row).movable(),
            Shape::Sideways => Node::list(count, 100.0, key, row).sideways(),
            Shape::Plain => Node::list(count, ROW, key, row),
            Shape::Headed130 => Node::list(count, ROW, key, row).measured(|at| at == 0),
        };
        list.key("list").fill_width().fill_height().scroll_bar(Color::argb(0xFF88_8888))
    }
}

struct Rig {
    page: Page,
    host: Host<Act>,
    ui: Interaction,
    toolkit: Rc<Toolkit>,
    cx: BuildCx,
    now: Instant,
}

impl Rig {
    fn new(count: u64, shape: Shape) -> Self {
        let cx = BuildCx {
            window: Size { width: WIDE, height: HIGH },
            scale: 1.0,
            colors: Colors::DARK,
            right_to_left: false,
            software: true,
            animations: false,
        };
        let mut ui = Interaction::new();
        ui.set_animations(false);
        let page = Page { rows: Rc::new(RefCell::new((0..count).collect())), shape };
        let toolkit = Rc::new(Toolkit::new().expect("a toolkit"));
        let mut rig = Self { page, host: Host::new(), ui, toolkit, cx, now: Instant::now() };
        rig.update();
        rig
    }

    /// What the window does before it draws.
    fn update(&mut self) {
        let rect = Rect::new(0.0, 0.0, WIDE, HIGH);
        let mut text = Measurer { toolkit: &self.toolkit, right_to_left: false };
        self.host.update(&self.page, &self.cx, rect, &mut text);
        self.ui.refresh(&mut [&mut self.host]);
    }

    /// The program's rows changed.
    fn changed(&mut self) {
        self.host.invalidate();
        self.update();
    }

    fn send(&mut self, input: Input) -> Response<Act> {
        let answer = self.ui.input(&mut [&mut self.host], input, self.now);
        self.update();
        answer
    }

    fn key(&mut self, pressed: u16) -> Response<Act> {
        self.send(Input::Key { key: pressed, down: true, repeat: false, mods: Mods::NONE })
    }

    fn list(&self) -> &Placed {
        self.host.placed().expect("placed")
    }

    fn offset(&self) -> f32 {
        self.list().scroll.expect("a scroll").offset
    }

    fn scroll_to(&mut self, offset: f32) {
        let id = self.list().id;
        self.host.scroll_to(id, offset);
        self.update();
    }

    /// The entries of the rows that are built, in the order they are drawn.
    fn built(&self) -> Vec<u64> {
        let rows = self.page.rows.borrow();
        self.list().children.iter().map(|row| rows[row.item.expect("an item") as usize]).collect()
    }

    /// Where the row of this entry stands.
    fn rect(&self, id: u64) -> Rect {
        let rows = self.page.rows.borrow();
        let found = self.list().children.iter().find(|row| rows[row.item.expect("an item") as usize] == id);
        found.unwrap_or_else(|| panic!("row {id} is not built")).rect
    }

    /// The entry under the ring.
    fn ringed(&self) -> Option<u64> {
        let ring = self.ui.marks(0).expect("marks").ring?;
        let rows = self.page.rows.borrow();
        let row = self.list().children.iter().find(|row| row.id == ring)?;
        Some(rows[row.item? as usize])
    }

    fn down(&mut self, at: Point) -> Response<Act> {
        self.send(Input::Down { button: Button::Left, at, double: false })
    }

    fn up(&mut self, at: Point) -> Response<Act> {
        self.send(Input::Up { button: Button::Left, at })
    }

    /// Lets time pass with the mouse where it is, until nothing moves any more.
    fn settle(&mut self) {
        for _ in 0..100_000 {
            self.now += Duration::from_millis(50);
            let moving = self.ui.step(&mut [&mut self.host], self.now);
            self.update();
            if !moving {
                return;
            }
        }
        panic!("it never came to rest");
    }

    /// Picks up the row at `from`, holds it at `to` until nothing moves, and lets go.
    fn drag(&mut self, from: Point, to: Point) -> Option<Moved> {
        self.down(from);
        self.send(Input::Move(to));
        self.settle();
        // As the program does: the rows are moved before anything is placed again.
        let up = Input::Up { button: Button::Left, at: to };
        let moved = self.ui.input(&mut [&mut self.host], up, self.now).moved;
        if let Some(moved) = &moved {
            let mut rows = self.page.rows.borrow_mut();
            let row = rows.remove(moved.from);
            rows.insert(moved.to, row);
        }
        self.changed();
        moved
    }
}

#[test]
fn twenty_thousand_rows_and_only_the_seen_ones_are_built() {
    let mut rig = Rig::new(20_000, Shape::Plain);
    assert_eq!(rig.built(), (0..10).collect::<Vec<_>>(), "eight seen and two beyond");
    assert_eq!(rig.list().scroll.expect("a scroll").content, 1_000_000.0);
    rig.scroll_to(500_025.0);
    assert_eq!(rig.built(), (9_998..10_011).collect::<Vec<_>>());
    assert_eq!(rig.rect(10_000).y, -25.0);
    rig.scroll_to(f32::MAX);
    assert_eq!(rig.offset(), 1_000_000.0 - HIGH);
    assert_eq!(rig.built().last(), Some(&19_999));
    assert_eq!(rig.rect(19_999).bottom(), HIGH);
}

#[test]
fn a_head_of_its_own_height_does_not_make_a_long_list_build_every_row() {
    let mut rig = Rig::new(20_000, Shape::Headed130);
    assert_eq!(rig.list().scroll.expect("a scroll").content, 130.0 + 19_999.0 * ROW);
    assert_eq!(rig.rect(0).height, 130.0);
    assert_eq!(rig.rect(1).y, 130.0);
    assert!(rig.built().len() < 12, "only what is seen: {:?}", rig.built());
    rig.scroll_to(500_130.0);
    assert_eq!(rig.rect(10_001).y, 0.0);
}

#[test]
fn a_row_can_be_asked_for_and_the_wheel_moves_the_list() {
    let mut rig = Rig::new(1_000, Shape::Plain);
    let id = rig.list().id;
    rig.host.show_item(id, 500);
    rig.update();
    assert_eq!(rig.rect(500).bottom(), HIGH, "as little as needed: it comes in at the bottom");
    rig.host.show_item(id, 499);
    rig.update();
    assert_eq!(rig.rect(500).bottom(), HIGH, "already seen: nothing moves");
    let before = rig.offset();
    rig.send(Input::Wheel { at: Point { x: 100.0, y: 100.0 }, x: 0.0, y: 1.0 });
    assert_eq!(rig.offset(), before + 100.0);
}

#[test]
fn rows_added_or_removed_above_do_not_move_what_is_seen() {
    let mut rig = Rig::new(1_000, Shape::Plain);
    rig.scroll_to(5_010.0);
    let seen = rig.rect(100);
    rig.page.rows.borrow_mut().splice(0..0, [5_000, 5_001, 5_002]);
    rig.changed();
    assert_eq!(rig.rect(100), seen);
    assert_eq!(rig.offset(), 5_160.0);
    rig.page.rows.borrow_mut().drain(10..30);
    rig.changed();
    assert_eq!(rig.rect(100), seen);
    // The first row seen is gone: the list stays where it is.
    rig.page.rows.borrow_mut().retain(|&id| id != 100);
    let offset = rig.offset();
    rig.changed();
    assert_eq!(rig.offset(), offset);
}

#[test]
fn an_entry_twice_in_a_list_is_two_rows() {
    let mut rig = Rig::new(5, Shape::Plain);
    // The same key twice is a mistake of the program; it must still not break the list.
    rig.page.rows.borrow_mut()[3] = 1;
    rig.changed();
    let ids: Vec<_> = rig.list().children.iter().map(|row| row.id).collect();
    assert_eq!(ids.len(), 5);
    assert!(ids.iter().enumerate().all(|(at, id)| !ids[..at].contains(id)));
}

#[test]
fn a_header_stays_at_the_top_until_the_next_one_pushes_it_away() {
    let mut rig = Rig::new(100, Shape::Headed);
    // A header is 25 high and nine rows of 50 follow: the next header stands at 475.
    rig.scroll_to(100.0);
    assert_eq!(rig.rect(0), Rect::new(0.0, 0.0, WIDE, 25.0));
    assert_eq!(rig.built().last(), Some(&0), "drawn over the rows");
    rig.scroll_to(460.0);
    assert_eq!(rig.rect(10).y, 15.0);
    assert_eq!(rig.rect(0).y, -10.0, "pushed up");
    rig.scroll_to(475.0 + 30.0);
    assert_eq!(rig.rect(10).y, 0.0);
    assert!(!rig.built().contains(&0));
}

#[test]
fn a_grid_fills_its_lines_and_keeps_its_place() {
    let mut rig = Rig::new(1_000, Shape::Grid);
    // Three cells of at least 90 fit into 300.
    assert_eq!(rig.rect(1), Rect::new(100.0, 0.0, 100.0, ROW));
    assert_eq!(rig.rect(3), Rect::new(0.0, ROW, 100.0, ROW));
    rig.scroll_to(1_000.0);
    assert_eq!(rig.rect(60).y, 0.0);
    rig.page.rows.borrow_mut().splice(0..0, [5_000, 5_001, 5_002]);
    rig.changed();
    assert_eq!(rig.rect(60).y, 0.0);
}

#[test]
fn a_sideways_list_goes_sideways() {
    let mut rig = Rig::new(100, Shape::Sideways);
    assert_eq!(rig.rect(1).x, 100.0);
    assert_eq!(rig.built(), (0..5).collect::<Vec<_>>());
    rig.send(Input::Wheel { at: Point { x: 100.0, y: 10.0 }, x: 1.0, y: 0.0 });
    assert_eq!(rig.offset(), 100.0);
}

#[test]
fn the_keyboard_walks_from_row_to_row() {
    let mut rig = Rig::new(20_000, Shape::Plain);
    rig.key(key::TAB);
    assert_eq!(rig.ringed(), Some(0));
    for expected in 1..=12 {
        rig.key(key::DOWN);
        assert_eq!(rig.ringed(), Some(expected));
    }
    assert_eq!(rig.rect(12).bottom(), HIGH);
    rig.key(key::PAGE_DOWN);
    assert_eq!(rig.ringed(), Some(20));
    rig.key(key::END);
    assert_eq!(rig.ringed(), Some(19_999));
    assert_eq!(rig.rect(19_999).bottom(), HIGH);
    rig.key(key::DOWN);
    assert_eq!(rig.ringed(), Some(19_999));
    rig.key(key::UP);
    assert_eq!(rig.ringed(), Some(19_998));
    rig.key(key::HOME);
    assert_eq!((rig.ringed(), rig.offset()), (Some(0), 0.0));
    assert_eq!(rig.key(key::ENTER).actions, [Act::Play(0)]);
}

#[test]
fn the_keyboard_walks_a_grid_both_ways() {
    let mut rig = Rig::new(100, Shape::Grid);
    rig.key(key::TAB);
    rig.key(key::DOWN);
    rig.key(key::RIGHT);
    assert_eq!(rig.ringed(), Some(4));
    rig.key(key::UP);
    rig.key(key::LEFT);
    assert_eq!(rig.ringed(), Some(0));
}

#[test]
fn the_scroll_bar_can_be_dragged_and_clicked() {
    let mut rig = Rig::new(1_000, Shape::Plain);
    // The thumb is 32 high at least, in the strip of 10 at the right.
    let thumb = Point { x: WIDE - 5.0, y: 10.0 };
    let pressed = rig.down(thumb);
    assert!(pressed.used && pressed.actions.is_empty());
    rig.send(Input::Move(Point { x: 100.0, y: 10.0 + (HIGH - 32.0) / 2.0 }));
    assert_eq!(rig.offset(), (50_000.0 - HIGH) / 2.0);
    assert_eq!(rig.up(Point { x: 100.0, y: 200.0 }).actions, [], "the row under it was not clicked");
    rig.down(Point { x: WIDE - 5.0, y: HIGH - 1.0 });
    assert_eq!(rig.offset(), 50_000.0 - HIGH);
}

#[test]
fn a_row_is_moved_with_the_mouse_and_its_neighbours_make_room() {
    let mut rig = Rig::new(100, Shape::Movable);
    let first = Point { x: 50.0, y: 25.0 };
    rig.down(first);
    rig.send(Input::Move(Point { x: 50.0, y: 125.0 }));
    let marks = rig.ui.marks(0).expect("marks");
    let rows = &rig.host.placed().expect("placed").children;
    let shifts: Vec<f32> =
        rows[..4].iter().map(|row| marks.shifts.get(&row.id).copied().unwrap_or(0.0)).collect();
    assert_eq!(shifts, [100.0, -ROW, -ROW, 0.0]);
    assert_eq!(marks.carried, Some(rows[0].id));
    let answer = rig.up(Point { x: 50.0, y: 125.0 });
    assert!(answer.actions.is_empty(), "a row that was carried is not clicked");
    assert_eq!(answer.moved.map(|moved| (moved.from, moved.to)), Some((0, 2)));
    assert!(rig.ui.marks(0).expect("marks").shifts.is_empty());
}

#[test]
fn a_press_that_hardly_moves_is_still_a_click() {
    let mut rig = Rig::new(100, Shape::Movable);
    rig.down(Point { x: 50.0, y: 75.0 });
    rig.send(Input::Move(Point { x: 51.0, y: 76.0 }));
    let answer = rig.up(Point { x: 51.0, y: 76.0 });
    assert_eq!((answer.actions, answer.moved), (vec![Act::Play(1)], None));
}

#[test]
fn escape_puts_a_carried_row_back() {
    let mut rig = Rig::new(100, Shape::Movable);
    rig.down(Point { x: 50.0, y: 25.0 });
    rig.send(Input::Move(Point { x: 50.0, y: 125.0 }));
    rig.send(Input::Cancel);
    assert!(rig.ui.marks(0).expect("marks").shifts.is_empty());
    assert_eq!(rig.up(Point { x: 50.0, y: 125.0 }).moved, None);
}

#[test]
fn the_first_row_is_moved_to_the_end_of_the_list_and_back() {
    let mut rig = Rig::new(200, Shape::Movable);
    // Held at the bottom edge, the list scrolls until its end.
    let moved = rig.drag(Point { x: 50.0, y: 25.0 }, Point { x: 50.0, y: HIGH - 2.0 });
    assert_eq!(moved.map(|moved| (moved.from, moved.to)), Some((0, 199)));
    assert_eq!(rig.offset(), 200.0 * ROW - HIGH, "the list stayed where the drag left it");
    assert_eq!(rig.page.rows.borrow().last(), Some(&0));
    assert_eq!(rig.rect(0).bottom(), HIGH);
    // And from there back to the top.
    let moved = rig.drag(Point { x: 50.0, y: HIGH - 25.0 }, Point { x: 50.0, y: 2.0 });
    assert_eq!(moved.map(|moved| (moved.from, moved.to)), Some((199, 0)));
    assert_eq!(rig.offset(), 0.0);
    assert_eq!(*rig.page.rows.borrow(), (0..200).collect::<Vec<_>>());
}

/// A row as heavy as a song's: a cover, a title and the artists.
struct Songs;

impl Area for Songs {
    type Action = Act;

    fn build(&self, _: &BuildCx) -> Node<Act> {
        let colors = Colors::DARK;
        let row = move |at: usize| {
            let cover = Node::new(Kind::Cover(CoverSpec {
                url: None,
                background: colors.surface_container_highest,
                icon: colors.text_secondary,
            }))
            .size(48.0, 48.0)
            .radius(10.0);
            let line =
                |words: String, style, color| Node::text(TextSpec::new(words, style, color)).fill_width();
            let words = Node::column(vec![
                line(format!("Song number {at} of a very long library"), text::BODY_LARGE, colors.on_surface),
                line(format!("Artist {}", at % 700), text::BODY_SMALL, colors.text_secondary),
            ])
            .width(Length::Fill(1.0));
            Node::row(vec![cover, words]).gap(12.0).align_y(Align::Center).fill_width().on_click(Act::Play(0))
        };
        Node::list(20_000, 56.0, |at| Key::Number(at as u64), row)
            .key("list")
            .scroll_bar(colors.on_surface.with_alpha(0.25))
            .fill_width()
            .fill_height()
    }
}

fn private_bytes() -> usize {
    let mut memory = PROCESS_MEMORY_COUNTERS_EX::default();
    // SAFETY: the pseudo handle of this process; the structure says its own size.
    unsafe {
        GetProcessMemoryInfo(
            GetCurrentProcess(),
            (&raw mut memory).cast::<PROCESS_MEMORY_COUNTERS>(),
            size_of::<PROCESS_MEMORY_COUNTERS_EX>() as u32,
        )
        .expect("memory");
    }
    memory.PrivateUsage
}

/// The done check of step R3.2, to be run by hand on a release build:
/// `cargo test --release -p yd-ui --test list frames -- --ignored --nocapture`.
#[test]
#[ignore = "measures time: for a release build on a quiet computer"]
fn frames_of_a_list_of_20000_rows() {
    let toolkit = Toolkit::new().expect("a toolkit");
    let cx = BuildCx {
        window: Size { width: 640.0, height: 780.0 },
        scale: 1.5,
        colors: Colors::DARK,
        right_to_left: false,
        software: false,
        animations: false,
    };
    let area = Rect::new(0.0, 0.0, cx.window.width, cx.window.height);
    let mut host: Host<Act> = Host::new();
    let mut ui = Interaction::new();
    let mut measure = Measurer { toolkit: &toolkit, right_to_left: false };
    host.update(&Songs, &cx, area, &mut measure);
    let id = host.placed().expect("placed").id;
    // Frames at a wheel's pace, and frames after a jump, where every row is new.
    let (mut scrolling, mut jumping): (Vec<Duration>, Vec<Duration>) = (Vec::new(), Vec::new());
    let mut memory = Vec::new();
    draw_picture(&toolkit, area.width, area.height, cx.scale, false, |canvas| {
        // Down the whole list, six times over.
        for round in 0..6 {
            for step in 0..3_000_u32 {
                let steady = step < 1_500;
                let offset = if steady { step as f32 * 17.0 } else { (step - 1_500) as f32 * 747.0 };
                let start = Instant::now();
                host.scroll_to(id, offset);
                host.update(&Songs, &cx, area, &mut measure);
                ui.refresh(&mut [&mut host]);
                canvas.clear(cx.colors.background);
                let (tree, placed) = (host.tree().expect("tree"), host.placed().expect("placed"));
                let mut live = Live { marks: ui.marks(0), ..Live::still() };
                paint_live(canvas, tree, placed, &mut live, &mut |_, _, _| {});
                if round > 0 || step > 10 {
                    if steady { &mut scrolling } else { &mut jumping }.push(start.elapsed());
                }
            }
            memory.push((private_bytes() as f64 / 104_857.6).round() / 10.0);
        }
    })
    .expect("a picture");
    let report = |name: &str, frames: &mut Vec<Duration>| {
        frames.sort_unstable();
        let at = |part: f64| frames[((frames.len() - 1) as f64 * part) as usize].as_secs_f64() * 1000.0;
        println!(
            "{name}: {} frames, middle {:.2} ms, 99 of 100 under {:.2} ms, worst {:.2} ms",
            frames.len(),
            at(0.5),
            at(0.99),
            at(1.0)
        );
        at(0.99)
    };
    let steady = report("scrolling", &mut scrolling);
    report("jumping", &mut jumping);
    println!("private memory after each of 6 rounds, MB: {memory:?}");
    assert!(steady < 3.0, "frame work while scrolling");
    assert!(memory[5] - memory[1] < 4.0, "memory is not level");
}
