// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Painting a tree, checked by the pixels of pictures drawn into memory (step R2.4).

use std::rc::Rc;

use yd_ui::area::{Area, BuildCx, Host};
use yd_ui::geometry::{Rect, Size};
use yd_ui::gpu::{Picture, draw_picture};
use yd_ui::icons::IconId;
use yd_ui::interact::Marks;
use yd_ui::node::{Fill, Length, Node, ROUND, Span, TextSpec};
use yd_ui::paint::{Live, Segment, paint, paint_live};
use yd_ui::text::Measurer;
use yd_ui::theme::{Color, Colors, text};
use yd_ui::toolkit::Toolkit;

const BLACK: Color = Color::argb(0xFF00_0000);
const RED: Color = Color::argb(0xFFFF_0000);
const BLUE: Color = Color::argb(0xFF00_00FF);
const CLEAR: Color = Color::argb(0x00FF_0000);

type N = Node<()>;

/// Builds the node it holds.
struct Fixed(N);

impl Area for Fixed {
    type Action = ();

    fn build(&self, _: &BuildCx) -> N {
        self.0.clone()
    }
}

/// The picture of a tree 100 x 100 on black, and how many nodes were drawn.
fn drawn(root: N, scale: f32, right_to_left: bool) -> (Picture, usize) {
    let toolkit = Toolkit::new().expect("a toolkit");
    let cx = BuildCx {
        window: Size { width: 100.0, height: 100.0 },
        scale,
        colors: Colors::DARK,
        right_to_left,
        software: true,
        animations: true,
    };
    let mut host = Host::new();
    let area = Rect::new(0.0, 0.0, 100.0, 100.0);
    host.update(&Fixed(root), &cx, area, &mut Measurer { toolkit: &toolkit, right_to_left });
    let mut count = 0;
    let picture = draw_picture(&toolkit, 100.0, 100.0, scale, true, |canvas| {
        canvas.right_to_left = right_to_left;
        canvas.clear(BLACK);
        let (tree, placed) = (host.tree().expect("a tree"), host.placed().expect("placed"));
        count = paint(canvas, tree, placed, &mut |_, _, _| {});
    })
    .expect("a picture");
    (picture, count)
}

fn square(size: f32, color: Color) -> N {
    Node::stack(vec![]).size(size, size).background(color)
}

/// The red, green and blue of a pixel, 0 to 255.
fn at(picture: &Picture, x: u32, y: u32) -> [u8; 3] {
    let color = picture.pixel(x, y);
    [color.r, color.g, color.b].map(|part| (part * 255.0).round() as u8)
}

fn stops(list: &[(f32, Color)]) -> Rc<[(f32, Color)]> {
    Rc::from(list)
}

#[test]
fn a_background_covers_its_rect_and_nothing_else() {
    let (picture, _) = drawn(Node::column(vec![square(40.0, RED)]), 1.0, false);
    assert_eq!(at(&picture, 20, 20), [255, 0, 0]);
    assert_eq!(at(&picture, 39, 39), [255, 0, 0]);
    assert_eq!(at(&picture, 40, 20), [0, 0, 0]);
    assert_eq!(at(&picture, 20, 40), [0, 0, 0]);
}

#[test]
fn at_150_percent_the_picture_has_half_as_many_pixels_again() {
    let (picture, _) = drawn(Node::column(vec![square(40.0, RED)]), 1.5, false);
    assert_eq!((picture.width, picture.height), (150, 150));
    assert_eq!(at(&picture, 59, 59), [255, 0, 0]);
    assert_eq!(at(&picture, 60, 30), [0, 0, 0]);
}

#[test]
fn a_mirrored_tree_is_drawn_on_the_right() {
    let (picture, _) = drawn(Node::column(vec![square(40.0, RED)]), 1.0, true);
    assert_eq!(at(&picture, 80, 20), [255, 0, 0]);
    assert_eq!(at(&picture, 20, 20), [0, 0, 0]);
}

#[test]
fn round_corners_and_circles() {
    let (picture, _) = drawn(square(100.0, RED).radius(ROUND), 1.0, false);
    assert_eq!(at(&picture, 2, 2), [0, 0, 0]);
    assert_eq!(at(&picture, 50, 50), [255, 0, 0]);
    assert_eq!(at(&picture, 50, 1), [255, 0, 0]);
}

#[test]
fn an_edge_stays_inside_its_rect() {
    let root = Node::column(vec![Node::stack(vec![]).size(50.0, 50.0).border(2.0, RED)]);
    let (picture, _) = drawn(root, 1.0, false);
    assert_eq!(at(&picture, 0, 25), [255, 0, 0]);
    assert_eq!(at(&picture, 49, 25), [255, 0, 0]);
    assert_eq!(at(&picture, 25, 25), [0, 0, 0]);
    assert_eq!(at(&picture, 50, 25), [0, 0, 0]);
}

#[test]
fn a_clip_with_round_corners_cuts_the_children() {
    let child = square(100.0, RED);
    let root = Node::stack(vec![child]).size(100.0, 100.0).radius(40.0).clip();
    let (picture, _) = drawn(root, 1.0, false);
    assert_eq!(at(&picture, 3, 3), [0, 0, 0]);
    assert_eq!(at(&picture, 50, 50), [255, 0, 0]);
}

#[test]
fn a_clip_cuts_what_sticks_out() {
    let root = Node::column(vec![Node::stack(vec![square(100.0, RED)]).size(30.0, 30.0).clip()]);
    let (picture, _) = drawn(root, 1.0, false);
    assert_eq!(at(&picture, 15, 15), [255, 0, 0]);
    assert_eq!(at(&picture, 45, 15), [0, 0, 0]);
}

#[test]
fn half_opacity_lets_the_ground_through_once() {
    // Two red squares over each other, as one group: not darker or lighter where they overlap.
    let root = Node::stack(vec![square(60.0, RED), square(30.0, RED)]).size(60.0, 60.0).opacity(0.5);
    let (picture, _) = drawn(Node::column(vec![root]), 1.0, false);
    let [both, one] = [at(&picture, 15, 15), at(&picture, 45, 45)];
    assert_eq!(both, one);
    assert!((126..=129).contains(&both[0]) && both[1] == 0, "{both:?}");
}

#[test]
fn faded_ends_and_gradients_go_left_to_right_even_when_mirrored() {
    for right_to_left in [false, true] {
        let faded = square(100.0, RED).fade(40.0, 0.0);
        let (picture, _) = drawn(faded, 1.0, right_to_left);
        assert!(at(&picture, 2, 50)[0] < 30, "{right_to_left}");
        assert_eq!(at(&picture, 97, 50), [255, 0, 0], "{right_to_left}");

        let across = Node::stack(vec![])
            .size(100.0, 100.0)
            .background(Fill::Horizontal(stops(&[(0.0, RED), (1.0, BLUE)])));
        let (picture, _) = drawn(across, 1.0, right_to_left);
        assert!(at(&picture, 2, 50)[0] > 240 && at(&picture, 97, 50)[2] > 240, "{right_to_left}");
    }
}

#[test]
fn a_gradient_goes_downwards_and_from_the_middle() {
    let down = square(100.0, CLEAR).background(Fill::Vertical(stops(&[(0.0, RED), (1.0, BLUE)])));
    let (picture, _) = drawn(down, 1.0, false);
    assert!(at(&picture, 50, 2)[0] > 240 && at(&picture, 50, 97)[2] > 240);
    let round = square(100.0, CLEAR).background(Fill::Radial(stops(&[(0.0, RED), (1.0, CLEAR)])));
    let (picture, _) = drawn(round, 1.0, false);
    assert!(at(&picture, 50, 50)[0] > 240);
    assert_eq!(at(&picture, 2, 2), [0, 0, 0]);
}

#[test]
fn a_shadow_shows_around_its_node_and_fades_out() {
    let inner = square(40.0, BLUE).shadow(yd_ui::node::Shadow { dx: 0.0, dy: 0.0, blur: 10.0, color: RED });
    let (picture, _) = drawn(Node::stack(vec![inner]).size(100.0, 100.0).centre(), 1.0, false);
    // The square is 30 to 70.
    assert_eq!(at(&picture, 50, 50), [0, 0, 255]);
    let (near, far) = (at(&picture, 72, 50)[0], at(&picture, 77, 50)[0]);
    assert!(near > far && far > 0, "{near} {far}");
    assert_eq!(at(&picture, 85, 50), [0, 0, 0]);
}

#[test]
fn what_is_outside_the_clip_is_not_drawn_at_all() {
    let rows: Vec<N> = (0..1000u64).map(|row| square(20.0, RED).key(row)).collect();
    let (picture, count) = drawn(Node::scroll(rows).size(100.0, 100.0), 1.0, false);
    // The scroll and the five rows that are seen.
    assert_eq!(count, 6);
    assert_eq!(at(&picture, 10, 99), [255, 0, 0]);
}

#[test]
fn a_cover_without_a_picture_shows_the_note_on_its_ground() {
    let cover = Node::new(yd_ui::node::Kind::Cover(yd_ui::node::CoverSpec {
        url: None,
        background: BLUE,
        icon: RED,
    }))
    .size(100.0, 100.0)
    .radius(10.0);
    let (picture, _) = drawn(cover, 1.0, false);
    assert_eq!(at(&picture, 10, 50), [0, 0, 255]);
    // The note is a third of the cover, in the middle.
    let red = (34..66).any(|x| (34..66).any(|y| at(&picture, x, y) == [255, 0, 0]));
    assert!(red, "no note");
}

#[test]
fn a_text_and_its_highlighted_part_are_drawn_in_their_colours() {
    let mut spec = TextSpec::new("MM MM", text::TITLE_MEDIUM, RED);
    spec.spans = vec![Span { start: 3, end: 5, color: Some(BLUE), weight: None }];
    let (picture, _) = drawn(Node::column(vec![Node::text(spec).width(Length::Fill(1.0))]), 1.0, false);
    // Every pixel of a letter, soft edges too: which colour is it, and how far right.
    let columns = |part: usize| -> Vec<u32> {
        (0..100).filter(|&x| (0..24).any(|y| at(&picture, x, y)[part] > 128)).collect()
    };
    let (red, blue) = (columns(0), columns(2));
    assert!(!red.is_empty() && !blue.is_empty(), "{red:?} {blue:?}");
    assert!(red.last() < blue.first(), "{red:?} {blue:?}");
}

#[test]
fn a_mirrored_icon_is_drawn_the_other_way_round() {
    let icon = || Node::icon(IconId::ArrowBack, 100.0, RED);
    let (left, _) = drawn(icon(), 1.0, false);
    let (right, _) = drawn(icon(), 1.0, true);
    let red = |picture: &Picture, x: u32| (0..100).filter(|&y| at(picture, x, y)[0] > 200).count();
    // The arrow's head is on the side it points to.
    assert!(red(&left, 25) != red(&left, 75));
    assert_eq!(red(&left, 25), red(&right, 74));
}

#[test]
fn the_cards_of_a_stack_know_their_place() {
    assert_eq!(Segment::of(0, 1), Segment::Single);
    assert_eq!([0, 1, 2].map(|i| Segment::of(i, 3)), [Segment::First, Segment::Middle, Segment::Last]);
    assert_eq!(Segment::First.alphas(), (0.20, 0.08));
}

#[test]
fn hover_press_and_the_focus_ring_are_painted() {
    let toolkit = Toolkit::new().expect("a toolkit");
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
    let root = Node::column(vec![square(50.0, RED).key("square").hover(BLUE.with_alpha(0.5))]);
    host.update(&Fixed(root), &cx, area, &mut Measurer { toolkit: &toolkit, right_to_left: false });
    let id = host.find("square").expect("the square");
    let painted = |marks: &Marks| {
        draw_picture(&toolkit, 100.0, 100.0, 1.0, true, |canvas| {
            canvas.clear(BLACK);
            let (tree, placed) = (host.tree().expect("a tree"), host.placed().expect("placed"));
            let ring = Color::argb(0xFF00_FF00);
            let mut live = Live { marks: Some(marks), ring, ..Live::still() };
            paint_live(canvas, tree, placed, &mut live, &mut |_, _, _| {});
            // What follows is not shrunk.
            canvas.fill_rect(Rect::new(90.0, 90.0, 10.0, 10.0), BLUE);
        })
        .expect("a picture")
    };

    let hovered = painted(&Marks { hover: [id].into(), ..Marks::default() });
    assert_eq!(at(&hovered, 25, 25), [127, 0, 128]);
    let ringed = painted(&Marks { ring: Some(id), ..Marks::default() });
    assert_eq!((at(&ringed, 0, 25), at(&ringed, 25, 25)), ([0, 255, 0], [255, 0, 0]));
    // Half its size, about its middle.
    let small = painted(&Marks { scales: [(id, 0.5)].into(), ..Marks::default() });
    assert_eq!(at(&small, 25, 25), [255, 0, 0]);
    assert_eq!((at(&small, 6, 25), at(&small, 44, 25)), ([0, 0, 0], [0, 0, 0]));
    assert_eq!(at(&small, 14, 14), [255, 0, 0]);
    assert_eq!(at(&small, 95, 95), [0, 0, 255]);
}
