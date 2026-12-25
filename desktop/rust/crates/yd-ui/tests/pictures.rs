// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! The picture store and the glass (step R2.5), checked without a window.

use std::time::{Duration, Instant};

use yd_ui::area::{Area, BuildCx, Host};
use yd_ui::canvas::Canvas;
use yd_ui::geometry::{Rect, Size};
use yd_ui::glass::Glass;
use yd_ui::gpu::{Picture, draw_picture};
use yd_ui::node::{CoverSpec, Fill, Kind, Node};
use yd_ui::paint::{Live, glass_on_screen, paint_live};
use yd_ui::pictures::{BUDGET, FADE, Out, Pictures, Want};
use yd_ui::text::Measurer;
use yd_ui::theme::{Color, Colors};
use yd_ui::toolkit::Toolkit;

const LONG: Duration = Duration::from_secs(10);
const BLACK: Color = Color::argb(0xFF00_0000);
const RED: Color = Color::argb(0xFFFF_0000);
const BLUE: Color = Color::argb(0xFF00_00FF);
const GREY: Color = Color::argb(0xFF40_4040);

type N = Node<()>;

struct Fixed(N);

impl Area for Fixed {
    type Action = ();

    fn build(&self, _: &BuildCx) -> N {
        self.0.clone()
    }
}

/// The path of a made-up cover, 1 to 20.
fn fixture(number: u32) -> String {
    format!("{}/../../fixtures/covers/c{number:02}.png", env!("CARGO_MANIFEST_DIR"))
}

fn want(url: &str, px: u32) -> Want {
    Want { url: url.into(), px }
}

/// The question in `out` for `url`.
fn req(out: &[Out], url: &str) -> u32 {
    out.iter()
        .find_map(|out| match out {
            Out::Ask { req, url: asked, .. } if &**asked == url => Some(*req),
            _ => None,
        })
        .expect("asked")
}

/// Answers every question with a made-up cover, waits and takes the results.
fn answer_all(pictures: &mut Pictures, number: u32) {
    for out in pictures.take_out() {
        if let Out::Ask { req, .. } = out {
            assert!(pictures.answered(req, Some(&fixture(number))));
        }
    }
    assert!(pictures.wait(LONG));
    pictures.collect();
}

#[test]
fn a_picture_is_asked_for_once_and_read_at_its_size() {
    let mut pictures = Pictures::new(|| {});
    let a = want("a", 96);
    pictures.on_screen(std::slice::from_ref(&a));
    let out = pictures.take_out();
    assert_eq!(out, [Out::Ask { req: 1, url: "a".into(), px: 96 }]);
    pictures.on_screen(std::slice::from_ref(&a));
    assert!(pictures.take_out().is_empty());
    assert!(!pictures.ready(&a));

    assert!(pictures.answered(1, Some(&fixture(17))));
    assert!(pictures.wait(LONG));
    assert!(pictures.collect(), "something new to draw");
    assert!(pictures.ready(&a));
    // The 544 picture was read at 96 pixels.
    assert_eq!(pictures.bytes(), 96 * 96 * 4);
}

#[test]
fn a_picture_that_leaves_is_given_up() {
    let mut pictures = Pictures::new(|| {}).first_req(100);
    pictures.on_screen(&[want("a", 96), want("b", 96)]);
    let out = pictures.take_out();
    assert_eq!(req(&out, "a"), 101);
    pictures.on_screen(&[want("b", 96)]);
    assert_eq!(pictures.take_out(), [Out::Cancel { req: 101 }]);
    // Its answer comes all the same: nobody waits for it.
    assert!(!pictures.answered(101, Some(&fixture(1))));
    assert_eq!(pictures.len(), 1);
}

#[test]
fn a_missing_picture_is_asked_for_again_only_after_it_has_left() {
    let mut pictures = Pictures::new(|| {});
    let a = want("a", 96);
    pictures.on_screen(std::slice::from_ref(&a));
    let out = pictures.take_out();
    assert!(pictures.answered(req(&out, "a"), None));
    pictures.on_screen(std::slice::from_ref(&a));
    assert!(pictures.take_out().is_empty());
    pictures.on_screen(&[]);
    pictures.on_screen(std::slice::from_ref(&a));
    assert_eq!(pictures.take_out(), [Out::Ask { req: 2, url: "a".into(), px: 96 }]);

    // A file that is no picture ends the same way. The second question was number 2.
    assert!(pictures.answered(2, Some(env!("CARGO_MANIFEST_DIR"))));
    assert!(pictures.wait(LONG));
    pictures.collect();
    assert!(!pictures.ready(&a));
    assert_eq!(pictures.bytes(), 0);
}

#[test]
fn no_more_than_the_budget_is_kept_and_the_oldest_goes_first() {
    let mut pictures = Pictures::new(|| {});
    let one = 544 * 544 * 4;
    let count = BUDGET / one + 10;
    let wants: Vec<Want> = (0..count).map(|i| want(&format!("{i}"), 544)).collect();
    for want in &wants {
        pictures.on_screen(std::slice::from_ref(want));
        answer_all(&mut pictures, 17);
        assert!(pictures.ready(want));
        assert!(pictures.bytes() <= BUDGET, "{} bytes", pictures.bytes());
    }
    assert!(!pictures.ready(&wants[0]), "the oldest went");
    assert!(pictures.ready(&wants[count - 2]), "the one before the last stayed");

    // What is on screen is never thrown out, even over the budget.
    pictures.on_screen(&wants[..count]);
    answer_all(&mut pictures, 17);
    assert!(wants.iter().all(|want| pictures.ready(want)));
}

#[test]
fn a_minimised_window_keeps_the_current_cover_only() {
    let mut pictures = Pictures::new(|| {});
    let all = [want("now", 96), want("now", 544), want("b", 96), want("c", 96)];
    pictures.on_screen(&all);
    answer_all(&mut pictures, 1);
    pictures.on_screen(&[want("now", 96), want("d", 96)]);
    pictures.take_out();
    pictures.trim(Some("now"));
    assert_eq!(pictures.len(), 2);
    assert!(pictures.ready(&all[0]) && pictures.ready(&all[1]));
    // The question for the fourth is taken back.
    assert!(matches!(pictures.take_out()[..], [Out::Cancel { .. }]));
}

#[test]
fn only_the_newest_colour_question_counts() {
    let mut pictures = Pictures::new(|| {});
    pictures.ask_colour("a".into());
    let first = req(&pictures.take_out(), "a");
    pictures.ask_colour("b".into());
    let out = pictures.take_out();
    assert_eq!(out[0], Out::Cancel { req: first });
    assert!(!pictures.answered(first, Some(&fixture(1))));
    assert!(pictures.answered(req(&out, "b"), Some(&fixture(3))));
    assert!(pictures.wait(LONG));
    pictures.collect();
    let colours = pictures.take_colours();
    assert_eq!(colours.len(), 1);
    assert_eq!((&*colours[0].0, colours[0].1), ("b", 0x0030_C040));

    // A cover that cannot be read says nothing: the colour of before stays.
    pictures.ask_colour("c".into());
    let asked = req(&pictures.take_out(), "c");
    assert!(pictures.answered(asked, Some("Z:/no/such/file")));
    assert!(pictures.wait(LONG));
    pictures.collect();
    assert!(pictures.take_colours().is_empty());
}

/// A cover 100 x 100 of the picture at `url`.
fn cover(url: &str) -> N {
    let spec = CoverSpec { url: Some(url.into()), background: GREY, icon: Color::argb(0xFFFF_FFFF) };
    Node::column(vec![Node::new(Kind::Cover(spec)).size(100.0, 100.0)])
}

fn host(toolkit: &Toolkit, root: N) -> Host<()> {
    let cx = BuildCx {
        window: Size { width: 100.0, height: 100.0 },
        scale: 1.0,
        colors: Colors::DARK,
        right_to_left: false,
        software: true,
        animations: true,
    };
    let mut host = Host::new();
    let area = Rect::new(0.0, 0.0, 100.0, 100.0);
    host.update(&Fixed(root), &cx, area, &mut Measurer { toolkit, right_to_left: false });
    host
}

fn paint_host(canvas: &mut Canvas, host: &Host<()>, live: &mut Live) {
    let (tree, placed) = (host.tree().expect("a tree"), host.placed().expect("placed"));
    paint_live(canvas, tree, placed, live, &mut |_, _, _| {});
}

/// The picture of `root` with what `pictures` has of it.
fn drawn(toolkit: &Toolkit, root: N, pictures: &mut Pictures, now: Instant, animations: bool) -> Picture {
    let host = host(toolkit, root);
    draw_picture(toolkit, 100.0, 100.0, 1.0, true, |canvas| {
        canvas.clear(BLACK);
        let mut live = Live { now, animations, pictures: Some(pictures), ..Live::still() };
        paint_host(canvas, &host, &mut live);
    })
    .expect("a picture")
}

/// The red, green and blue of a pixel, 0 to 255.
fn at(picture: &Picture, x: u32, y: u32) -> [u8; 3] {
    let color = picture.pixel(x, y);
    [color.r, color.g, color.b].map(|part| (part * 255.0).round() as u8)
}

/// A place inside the cover that the note icon does not reach.
const CORNER: (u32, u32) = (12, 12);
const EMPTY: [u8; 3] = [0x40; 3];

#[test]
fn a_cover_shows_its_picture_and_never_the_one_of_before() {
    let toolkit = Toolkit::new().expect("a toolkit");
    let mut pictures = Pictures::new(|| {});
    let now = Instant::now();
    let first = drawn(&toolkit, cover("a"), &mut pictures, now, false);
    assert_eq!(at(&first, CORNER.0, CORNER.1), EMPTY, "only the placeholder while it is away");
    answer_all(&mut pictures, 1);
    // Every picture here has a device of its own, so the bitmaps of the one before are dead.
    pictures.lose_device();
    let shown = drawn(&toolkit, cover("a"), &mut pictures, now, false);
    assert_ne!(at(&shown, CORNER.0, CORNER.1), EMPTY, "the picture");
    // The same cell, another song.
    let reused = drawn(&toolkit, cover("b"), &mut pictures, now, false);
    assert_eq!(at(&reused, CORNER.0, CORNER.1), EMPTY, "not the old cover");
}

#[test]
fn a_new_picture_fades_in_and_a_lost_device_reads_it_again() {
    let toolkit = Toolkit::new().expect("a toolkit");
    let mut pictures = Pictures::new(|| {});
    let a = want("a", 100);
    pictures.on_screen(std::slice::from_ref(&a));
    answer_all(&mut pictures, 1);
    let start = Instant::now();
    // One device for the whole fade.
    let host = host(&toolkit, cover("a"));
    let mut seen = Vec::new();
    for after in [Duration::ZERO, FADE / 2, FADE] {
        let picture = draw_picture(&toolkit, 100.0, 100.0, 1.0, true, |canvas| {
            // Twice on the same device: the first draw makes the bitmap and starts the fade.
            for now in [start, start + after] {
                canvas.clear(BLACK);
                let mut live = Live { now, pictures: Some(&mut pictures), ..Live::still() };
                paint_host(canvas, &host, &mut live);
            }
        })
        .expect("a picture");
        seen.push(at(&picture, CORNER.0, CORNER.1));
        // The next device has no bitmaps yet, and the fade starts again.
        pictures.lose_device();
        assert!(!pictures.ready(&a), "read again from its file");
        assert!(pictures.wait(LONG));
        pictures.collect();
        assert!(pictures.ready(&a));
    }
    assert_eq!(seen[0], EMPTY, "not there yet");
    assert_ne!(seen[2], EMPTY, "there");
    let between =
        |i: usize| u16::from(seen[1][i]).abs_diff((u16::from(seen[0][i]) + u16::from(seen[2][i])) / 2);
    assert!((0..3).all(|i| between(i) <= 3), "half way: {seen:?}");
}

/// Stripes 10 wide, red and blue.
fn stripes(canvas: &mut Canvas) {
    canvas.clear(BLACK);
    for i in 0..10 {
        let color = if i % 2 == 0 { RED } else { BLUE };
        canvas.fill(Rect::new(i as f32 * 10.0, 0.0, 10.0, 100.0), 0.0, &Fill::Solid(color));
    }
}

/// A panel of black glass over the middle.
fn panel() -> N {
    Node::column(vec![Node::gap_box(100.0, 30.0), Node::gap_box(100.0, 40.0).glass(BLACK)])
}

fn glass_picture(glass: Option<&mut Glass>) -> Picture {
    let toolkit = Toolkit::new().expect("a toolkit");
    let host = host(&toolkit, panel());
    draw_picture(&toolkit, 100.0, 100.0, 1.0, true, |canvas| {
        stripes(canvas);
        let mut live = Live { glass, ..Live::still() };
        paint_host(canvas, &host, &mut live);
    })
    .expect("a picture")
}

#[test]
fn glass_blurs_what_is_behind_it_and_is_flat_without() {
    let flat = glass_picture(None);
    assert_eq!(at(&flat, 45, 50), [0, 0, 0], "the panel's own colour");
    assert_eq!(at(&flat, 45, 15), [255, 0, 0], "outside it, the stripes");

    let mut glass = Glass::default();
    let real = glass_picture(Some(&mut glass));
    assert_eq!(glass.blurred, 1);
    assert_eq!(at(&real, 45, 15), [255, 0, 0]);
    // Red and blue run into each other, and the tint takes 65 % of them.
    for x in [45, 55] {
        let [r, g, b] = at(&real, x, 50);
        assert!((28..=62).contains(&r) && g < 10 && (28..=62).contains(&b), "at {x}: {r} {g} {b}");
        assert!(r.abs_diff(b) < 30, "mixed at {x}: {r} {b}");
    }
}

#[test]
fn the_blur_lies_where_the_things_behind_it_are() {
    // Red left of x = 50 and blue right of it, at two scales: the glass must show the same
    // places, only soft.
    let toolkit = Toolkit::new().expect("a toolkit");
    let host = host(&toolkit, panel());
    for scale in [1.0, 1.5] {
        let mut glass = Glass::default();
        let picture = draw_picture(&toolkit, 100.0, 100.0, scale, true, |canvas| {
            canvas.clear(RED);
            canvas.fill(Rect::new(50.0, 0.0, 50.0, 100.0), 0.0, &Fill::Solid(BLUE));
            let mut live = Live { glass: Some(&mut glass), blur: 4.0, ..Live::still() };
            paint_host(canvas, &host, &mut live);
        })
        .expect("a picture");
        let pixel = |x: f32| at(&picture, (x * scale) as u32, (50.0 * scale) as u32);
        let ([left, _, not_left], [not_right, _, right]) = (pixel(25.0), pixel(75.0));
        assert!(left > 60 && not_left < 12, "at {scale}: {left} {not_left}");
        assert!(right > 60 && not_right < 12, "at {scale}: {not_right} {right}");
    }
}

#[test]
fn a_blur_is_made_again_only_when_what_is_behind_changes() {
    let toolkit = Toolkit::new().expect("a toolkit");
    let host = host(&toolkit, panel());
    let mut glass = Glass::default();
    let mut made = Vec::new();
    draw_picture(&toolkit, 100.0, 100.0, 1.0, true, |canvas| {
        for behind in [1, 1, 1, 2, 2] {
            stripes(canvas);
            let mut live = Live { glass: Some(&mut glass), behind, ..Live::still() };
            paint_host(canvas, &host, &mut live);
            made.push(glass.blurred);
        }
    })
    .expect("a picture");
    assert_eq!(made, [1, 1, 1, 2, 2]);
}

#[test]
fn glass_drops_strips_of_panels_that_are_gone() {
    let toolkit = Toolkit::new().expect("a toolkit");
    let with_panel = host(&toolkit, panel());
    let without_panel = host(&toolkit, Node::stack(vec![]).size(100.0, 100.0));
    let mut glass = Glass::default();
    let _ = draw_picture(&toolkit, 100.0, 100.0, 1.0, true, |canvas| {
        stripes(canvas);
        let mut live = Live { glass: Some(&mut glass), ..Live::still() };
        paint_host(canvas, &with_panel, &mut live);
    })
    .expect("a picture");
    assert_eq!(glass.len(), 1);

    let mut live_ids = std::collections::HashSet::new();
    glass_on_screen(
        without_panel.tree().expect("tree"),
        without_panel.placed().expect("placed"),
        &mut live_ids,
    );
    glass.retain(&live_ids);
    assert!(glass.is_empty(), "gone panel's blur strip must be dropped");
}
