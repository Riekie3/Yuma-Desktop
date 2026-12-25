// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Layout with numbers (step R2.3). Texts are measured with made-up letters: each 10 wide, so
//! that every number here can be worked out by hand.

use std::time::Instant;

use yd_ui::area::{Area, BuildCx, Host};
use yd_ui::geometry::{Rect, Size};
use yd_ui::icons::IconId;
use yd_ui::layout::{MeasureText, Options, Placed, States, child_id, place};
use yd_ui::node::{Align, Arrange, CoverSpec, Length, Node, TextSpec};
use yd_ui::text::Measurer;
use yd_ui::theme::{Color, Colors, text};
use yd_ui::toolkit::Toolkit;

#[derive(Default)]
struct Letters {
    asked: usize,
}

impl MeasureText for Letters {
    fn measure(&mut self, spec: &TextSpec, width: Option<f32>) -> Size {
        self.asked += 1;
        let natural = spec.text.chars().count() as f32 * 10.0;
        let per_line = width.map_or(natural, |width| width.min(natural)).max(10.0);
        let needed = (natural / per_line).ceil().max(1.0);
        let lines = if spec.max_lines == 0 { needed } else { needed.min(spec.max_lines as f32) };
        Size {
            width: width.map_or(natural, |width| natural.min(width)),
            height: lines * spec.style.line_height,
        }
    }
}

type N = Node<u32>;

fn fixed(width: f32, height: f32) -> N {
    N::gap_box(width, height)
}

/// A box that fills the width, `height` high.
fn filling(weight: f32, height: f32) -> N {
    N::stack(vec![]).width(Length::Fill(weight)).height(Length::Fixed(height))
}

/// A box that fills the height, `width` wide.
fn tall(weight: f32, width: f32) -> N {
    N::stack(vec![]).width(Length::Fixed(width)).height(Length::Fill(weight))
}

/// A text of `letters` letters on one line: 10 wide each, 20 high.
fn words(letters: usize) -> N {
    N::text(TextSpec::new("x".repeat(letters), text::BODY_MEDIUM, Color::default()))
}

const PLAIN: Options = Options { scale: 1.0, right_to_left: false };
const MIRRORED: Options = Options { scale: 1.0, right_to_left: true };

fn run_with(root: &N, width: f32, height: f32, options: Options, states: &mut States) -> Placed {
    place(&mut root.clone(), Rect::new(0.0, 0.0, width, height), options, &mut Letters::default(), states)
}

fn run(root: &N, width: f32, height: f32) -> Placed {
    run_with(root, width, height, PLAIN, &mut States::new())
}

/// The rects of the root's children.
fn rects(placed: &Placed) -> Vec<(f32, f32, f32, f32)> {
    placed.children.iter().map(|child| tuple(child.rect)).collect()
}

fn tuple(rect: Rect) -> (f32, f32, f32, f32) {
    (rect.x, rect.y, rect.width, rect.height)
}

macro_rules! layouts {
    ($($name:ident: $root:expr, $width:expr, $height:expr => [$($rect:expr),* $(,)?];)*) => {
        $(
            #[test]
            fn $name() {
                assert_eq!(rects(&run(&$root, $width, $height)), vec![$($rect),*]);
            }
        )*
    };
}

layouts! {
    // Rows.
    a_row_puts_children_side_by_side: N::row(vec![fixed(10.0, 5.0), fixed(20.0, 8.0)]), 100.0, 50.0
        => [(0.0, 0.0, 10.0, 5.0), (10.0, 0.0, 20.0, 8.0)];
    a_row_keeps_the_gap: N::row(vec![fixed(10.0, 5.0), fixed(20.0, 5.0), fixed(5.0, 5.0)]).gap(4.0), 100.0, 50.0
        => [(0.0, 0.0, 10.0, 5.0), (14.0, 0.0, 20.0, 5.0), (38.0, 0.0, 5.0, 5.0)];
    a_row_keeps_its_padding: N::row(vec![fixed(10.0, 5.0)]).edges(3.0, 4.0, 5.0, 6.0), 100.0, 50.0
        => [(3.0, 4.0, 10.0, 5.0)];
    one_filling_child_takes_the_rest: N::row(vec![fixed(30.0, 5.0), filling(1.0, 5.0)]), 100.0, 50.0
        => [(0.0, 0.0, 30.0, 5.0), (30.0, 0.0, 70.0, 5.0)];
    weights_share_the_rest: N::row(vec![filling(1.0, 5.0), filling(3.0, 5.0)]), 100.0, 50.0
        => [(0.0, 0.0, 25.0, 5.0), (25.0, 0.0, 75.0, 5.0)];
    weights_share_after_the_gaps: N::row(vec![filling(1.0, 5.0), fixed(20.0, 5.0), filling(1.0, 5.0)]).gap(10.0), 100.0, 50.0
        => [(0.0, 0.0, 30.0, 5.0), (40.0, 0.0, 20.0, 5.0), (70.0, 0.0, 30.0, 5.0)];
    a_filling_child_with_a_limit_leaves_the_rest_to_the_others:
        N::row(vec![filling(1.0, 5.0).max_width(20.0), filling(1.0, 5.0)]), 100.0, 50.0
        => [(0.0, 0.0, 20.0, 5.0), (20.0, 0.0, 80.0, 5.0)];
    a_filling_child_keeps_its_smallest_width:
        N::row(vec![words(8), filling(1.0, 5.0).min_width(40.0)]), 100.0, 50.0
        => [(0.0, 0.0, 60.0, 20.0), (60.0, 0.0, 40.0, 5.0)];
    a_text_hugs_its_letters: N::row(vec![words(3), words(2)]), 100.0, 50.0
        => [(0.0, 0.0, 30.0, 20.0), (30.0, 0.0, 20.0, 20.0)];
    filling_parts_shrink_before_texts: N::row(vec![words(8), filling(1.0, 5.0)]), 70.0, 50.0
        => [(0.0, 0.0, 70.0, 20.0), (70.0, 0.0, 0.0, 5.0)];
    a_fixed_part_never_shrinks: N::row(vec![fixed(60.0, 5.0), words(8)]), 70.0, 50.0
        => [(0.0, 0.0, 60.0, 5.0), (60.0, 0.0, 10.0, 20.0)];
    fixed_parts_stick_out_when_nothing_else_can_give: N::row(vec![fixed(60.0, 5.0), fixed(60.0, 5.0)]), 70.0, 50.0
        => [(0.0, 0.0, 60.0, 5.0), (60.0, 0.0, 60.0, 5.0)];
    the_widest_text_is_cut_first: N::row(vec![words(3), words(20)]), 100.0, 50.0
        => [(0.0, 0.0, 30.0, 20.0), (30.0, 0.0, 70.0, 20.0)];
    two_long_texts_are_cut_alike: N::row(vec![words(20), words(30)]), 100.0, 50.0
        => [(0.0, 0.0, 50.0, 20.0), (50.0, 0.0, 50.0, 20.0)];
    a_text_with_a_smallest_width_keeps_it:
        N::row(vec![words(20).min_width(80.0), words(20)]), 100.0, 50.0
        => [(0.0, 0.0, 80.0, 20.0), (80.0, 0.0, 20.0, 20.0)];
    a_row_centres_across: N::row(vec![fixed(10.0, 10.0)]).align_y(Align::Center), 100.0, 50.0
        => [(0.0, 20.0, 10.0, 10.0)];
    a_row_can_put_children_at_the_bottom: N::row(vec![fixed(10.0, 10.0)]).align_y(Align::End), 100.0, 50.0
        => [(0.0, 40.0, 10.0, 10.0)];
    a_child_can_stand_elsewhere_than_its_brothers:
        N::row(vec![fixed(10.0, 10.0), fixed(10.0, 10.0).self_align(Align::Start, Align::End)]), 100.0, 50.0
        => [(0.0, 0.0, 10.0, 10.0), (10.0, 40.0, 10.0, 10.0)];
    a_row_can_centre_along: N::row(vec![fixed(10.0, 5.0), fixed(10.0, 5.0)]).arrange(Arrange::Center), 100.0, 50.0
        => [(40.0, 0.0, 10.0, 5.0), (50.0, 0.0, 10.0, 5.0)];
    a_row_can_push_to_the_end: N::row(vec![fixed(10.0, 5.0)]).arrange(Arrange::End), 100.0, 50.0
        => [(90.0, 0.0, 10.0, 5.0)];
    a_row_can_spread_its_children:
        N::row(vec![fixed(10.0, 5.0), fixed(10.0, 5.0), fixed(10.0, 5.0)]).arrange(Arrange::SpaceBetween), 100.0, 50.0
        => [(0.0, 0.0, 10.0, 5.0), (45.0, 0.0, 10.0, 5.0), (90.0, 0.0, 10.0, 5.0)];
    a_filling_height_takes_the_row: N::row(vec![tall(1.0, 4.0)]), 100.0, 50.0
        => [(0.0, 0.0, 4.0, 50.0)];
    a_spacer_pushes_the_last_child_to_the_end:
        N::row(vec![words(2), N::hspacer(), words(2)]), 100.0, 50.0
        => [(0.0, 0.0, 20.0, 20.0), (20.0, 0.0, 60.0, 0.0), (80.0, 0.0, 20.0, 20.0)];
    a_hugging_box_that_holds_something_filling_fills:
        N::row(vec![fixed(20.0, 5.0), N::column(vec![filling(1.0, 5.0)])]), 100.0, 50.0
        => [(0.0, 0.0, 20.0, 5.0), (20.0, 0.0, 80.0, 5.0)];

    // Columns.
    a_column_puts_children_under_each_other: N::column(vec![fixed(10.0, 5.0), fixed(20.0, 8.0)]), 100.0, 50.0
        => [(0.0, 0.0, 10.0, 5.0), (0.0, 5.0, 20.0, 8.0)];
    a_column_keeps_gap_and_padding: N::column(vec![fixed(10.0, 5.0), fixed(10.0, 5.0)]).gap(3.0).padding(2.0), 100.0, 50.0
        => [(2.0, 2.0, 10.0, 5.0), (2.0, 10.0, 10.0, 5.0)];
    a_column_shares_the_height_by_weight: N::column(vec![tall(1.0, 10.0), fixed(10.0, 20.0), tall(2.0, 10.0)]), 100.0, 80.0
        => [(0.0, 0.0, 10.0, 20.0), (0.0, 20.0, 10.0, 20.0), (0.0, 40.0, 10.0, 40.0)];
    a_filling_height_shrinks_to_nothing: N::column(vec![fixed(10.0, 60.0), tall(1.0, 10.0)]), 100.0, 50.0
        => [(0.0, 0.0, 10.0, 60.0), (0.0, 60.0, 10.0, 0.0)];
    a_column_centres_across: N::column(vec![fixed(20.0, 5.0)]).align_x(Align::Center), 100.0, 50.0
        => [(40.0, 0.0, 20.0, 5.0)];
    a_column_puts_children_at_the_end: N::column(vec![fixed(20.0, 5.0)]).align_x(Align::End), 100.0, 50.0
        => [(80.0, 0.0, 20.0, 5.0)];
    a_column_can_centre_along: N::column(vec![fixed(10.0, 10.0)]).arrange(Arrange::Center), 100.0, 50.0
        => [(0.0, 20.0, 10.0, 10.0)];
    a_column_can_spread_its_children:
        N::column(vec![fixed(10.0, 10.0), fixed(10.0, 10.0)]).arrange(Arrange::SpaceBetween), 100.0, 50.0
        => [(0.0, 0.0, 10.0, 10.0), (0.0, 40.0, 10.0, 10.0)];
    a_part_of_the_width_across: N::column(vec![filling(0.25, 5.0)]), 100.0, 50.0
        => [(0.0, 0.0, 25.0, 5.0)];
    a_weight_above_one_is_all_of_the_width_across: N::column(vec![filling(3.0, 5.0)]), 100.0, 50.0
        => [(0.0, 0.0, 100.0, 5.0)];
    a_text_wider_than_the_column_gets_its_width: N::column(vec![words(30)]), 100.0, 50.0
        => [(0.0, 0.0, 100.0, 20.0)];
    a_text_of_several_lines_is_as_high_as_they_are:
        N::column(vec![N::text(TextSpec::new("x".repeat(25), text::BODY_MEDIUM, Color::default()).lines(0)), fixed(5.0, 5.0)]),
        100.0, 200.0
        => [(0.0, 0.0, 100.0, 60.0), (0.0, 60.0, 5.0, 5.0)];
    lines_stop_at_the_most_allowed:
        N::column(vec![N::text(TextSpec::new("x".repeat(90), text::BODY_MEDIUM, Color::default()).lines(2))]), 100.0, 200.0
        => [(0.0, 0.0, 100.0, 40.0)];

    a_row_with_a_smallest_height_takes_it_in_a_column:
        N::column(vec![N::row(vec![fixed(10.0, 10.0)]).min_height(40.0).align_y(Align::Center)]), 100.0, 80.0
        => [(0.0, 0.0, 10.0, 40.0)];

    // Stacks.
    a_stack_lays_children_over_each_other: N::stack(vec![fixed(30.0, 20.0), fixed(10.0, 10.0)]), 100.0, 50.0
        => [(0.0, 0.0, 30.0, 20.0), (0.0, 0.0, 10.0, 10.0)];
    a_stack_centres: N::stack(vec![fixed(30.0, 20.0)]).centre(), 100.0, 50.0
        => [(35.0, 15.0, 30.0, 20.0)];
    a_child_of_a_stack_can_sit_in_a_corner:
        N::stack(vec![fixed(10.0, 10.0).self_align(Align::End, Align::End)]), 100.0, 50.0
        => [(90.0, 40.0, 10.0, 10.0)];
    a_child_can_fill_the_whole_stack:
        N::stack(vec![N::stack(vec![]).fill_width().fill_height()]).padding(5.0), 100.0, 50.0
        => [(5.0, 5.0, 90.0, 40.0)];

    // Wrap.
    a_wrap_starts_a_new_line_when_one_is_full:
        N::wrap(vec![fixed(40.0, 10.0), fixed(40.0, 20.0), fixed(40.0, 10.0)]), 100.0, 100.0
        => [(0.0, 0.0, 40.0, 10.0), (40.0, 0.0, 40.0, 20.0), (0.0, 20.0, 40.0, 10.0)];
    a_wrap_keeps_both_gaps:
        N::wrap(vec![fixed(45.0, 10.0), fixed(45.0, 10.0), fixed(45.0, 10.0)]).wrap_gap(10.0, 4.0), 100.0, 100.0
        => [(0.0, 0.0, 45.0, 10.0), (55.0, 0.0, 45.0, 10.0), (0.0, 14.0, 45.0, 10.0)];
    a_wrap_centres_its_lines:
        N::wrap(vec![fixed(60.0, 10.0), fixed(30.0, 10.0), fixed(20.0, 10.0)]).arrange(Arrange::Center), 100.0, 100.0
        => [(5.0, 0.0, 60.0, 10.0), (65.0, 0.0, 30.0, 10.0), (40.0, 10.0, 20.0, 10.0)];
    a_wrap_centres_within_a_line:
        N::wrap(vec![fixed(20.0, 30.0), fixed(20.0, 10.0)]).align_y(Align::Center), 100.0, 100.0
        => [(0.0, 0.0, 20.0, 30.0), (20.0, 10.0, 20.0, 10.0)];
    something_wider_than_a_wrap_gets_a_line_of_its_own:
        N::wrap(vec![fixed(20.0, 10.0), fixed(150.0, 10.0), fixed(20.0, 10.0)]), 100.0, 100.0
        => [(0.0, 0.0, 20.0, 10.0), (0.0, 10.0, 150.0, 10.0), (0.0, 20.0, 20.0, 10.0)];

    // Smallest and largest sizes, aspect ratio.
    a_largest_width_holds_a_filling_part: N::column(vec![filling(1.0, 5.0).max_width(60.0)]), 100.0, 50.0
        => [(0.0, 0.0, 60.0, 5.0)];
    a_smallest_width_holds_a_short_text: N::column(vec![words(2).min_width(50.0)]), 100.0, 50.0
        => [(0.0, 0.0, 50.0, 20.0)];
    a_smallest_height_holds_a_short_box: N::column(vec![words(2).min_height(64.0)]), 100.0, 80.0
        => [(0.0, 0.0, 20.0, 64.0)];
    a_largest_height_holds_a_box: N::column(vec![fixed(10.0, 90.0).max_height(30.0)]), 100.0, 80.0
        => [(0.0, 0.0, 10.0, 30.0)];
    a_square_follows_its_width: N::column(vec![N::stack(vec![]).fill_width().aspect(1.0).max_width(40.0)]), 100.0, 80.0
        => [(0.0, 0.0, 40.0, 40.0)];
    a_wide_picture_follows_its_width: N::column(vec![N::stack(vec![]).fill_width().aspect(2.0)]), 100.0, 80.0
        => [(0.0, 0.0, 100.0, 50.0)];
    a_square_that_is_too_high_gets_narrower: N::column(vec![N::stack(vec![]).fill_width().aspect(1.0)]), 100.0, 80.0
        => [(0.0, 0.0, 80.0, 80.0)];
    a_width_follows_a_fixed_height:
        N::row(vec![N::stack(vec![]).height(Length::Fixed(30.0)).aspect(2.0), fixed(5.0, 5.0)]), 100.0, 80.0
        => [(0.0, 0.0, 60.0, 30.0), (60.0, 0.0, 5.0, 5.0)];

    // Icons and covers.
    an_icon_has_the_size_asked_for: N::row(vec![N::icon(IconId::Play, 22.0, Color::default())]), 100.0, 50.0
        => [(0.0, 0.0, 22.0, 22.0)];
    a_cover_is_square:
        N::column(vec![N::new(yd_ui::node::Kind::Cover(CoverSpec { url: None, background: Color::default(), icon: Color::default() }))
            .width(Length::Fixed(48.0))]), 100.0, 80.0
        => [(0.0, 0.0, 48.0, 48.0)];
}

/// A row of a list as the app draws it: cover, two lines of text, a button.
fn song_row(title: usize) -> N {
    N::row(vec![
        fixed(48.0, 48.0),
        N::column(vec![words(title), words(8)]).gap(2.0).padding_xy(12.0, 0.0).fill_width(),
        fixed(24.0, 24.0),
    ])
    .height(Length::Fixed(64.0))
    .padding_xy(8.0, 0.0)
    .align_y(Align::Center)
}

#[test]
fn a_song_row_left_to_right() {
    let placed = run(&N::column(vec![song_row(10)]), 400.0, 300.0);
    let row = &placed.children[0];
    assert_eq!(
        rects(row),
        vec![(8.0, 8.0, 48.0, 48.0), (56.0, 11.0, 312.0, 42.0), (368.0, 20.0, 24.0, 24.0)]
    );
    assert_eq!(tuple(row.children[1].children[0].rect), (68.0, 11.0, 100.0, 20.0));
}

#[test]
fn the_same_song_row_mirrored() {
    let placed = run_with(&N::column(vec![song_row(10)]), 400.0, 300.0, MIRRORED, &mut States::new());
    let row = &placed.children[0];
    // Every x is 400 less the old x and width; nothing else changes.
    assert_eq!(
        rects(row),
        vec![(344.0, 8.0, 48.0, 48.0), (32.0, 11.0, 312.0, 42.0), (8.0, 20.0, 24.0, 24.0)]
    );
    assert_eq!(tuple(row.children[1].children[0].rect), (232.0, 11.0, 100.0, 20.0));
}

#[test]
fn start_and_end_padding_change_sides_when_mirrored() {
    let tree = N::row(vec![fixed(10.0, 5.0)]).edges(20.0, 0.0, 2.0, 0.0);
    assert_eq!(rects(&run(&tree, 100.0, 50.0)), vec![(20.0, 0.0, 10.0, 5.0)]);
    let mirrored = run_with(&tree, 100.0, 50.0, MIRRORED, &mut States::new());
    assert_eq!(rects(&mirrored), vec![(70.0, 0.0, 10.0, 5.0)]);
}

#[test]
fn every_node_of_a_tree_is_mirrored_exactly() {
    let tree =
        N::column(vec![song_row(3), song_row(40), N::wrap(vec![fixed(90.0, 10.0); 7]).wrap_gap(8.0, 8.0)])
            .padding(16.0)
            .gap(8.0);
    let left = run(&tree, 500.0, 400.0);
    let right = run_with(&tree, 500.0, 400.0, MIRRORED, &mut States::new());
    fn check(a: &Placed, b: &Placed) {
        assert_eq!(b.rect.x, 500.0 - a.rect.x - a.rect.width, "{:?}", a.rect);
        assert_eq!((a.rect.y, a.rect.width, a.rect.height), (b.rect.y, b.rect.width, b.rect.height));
        assert_eq!(a.children.len(), b.children.len());
        for (a, b) in a.children.iter().zip(&b.children) {
            check(a, b);
        }
    }
    check(&left, &right);
}

#[test]
fn the_root_takes_the_whole_area_wherever_it_is() {
    let placed = place(
        &mut N::row(vec![fixed(10.0, 5.0)]),
        Rect::new(200.0, 48.0, 300.0, 100.0),
        PLAIN,
        &mut Letters::default(),
        &mut States::new(),
    );
    assert_eq!(tuple(placed.rect), (200.0, 48.0, 300.0, 100.0));
    assert_eq!(rects(&placed), vec![(200.0, 48.0, 10.0, 5.0)]);
}

#[test]
fn edges_fall_on_whole_pixels_at_125_and_150_percent() {
    for scale in [1.25, 1.5] {
        let tree =
            N::row(vec![filling(1.0, 13.0), filling(1.0, 13.0), filling(1.0, 13.0), words(3)]).gap(1.0);
        let placed =
            run_with(&tree, 101.0, 33.0, Options { scale, right_to_left: false }, &mut States::new());
        for child in &placed.children {
            let rect = child.rect;
            for edge in [rect.x, rect.right(), rect.y, rect.bottom()] {
                let pixels = edge * scale;
                assert!((pixels - pixels.round()).abs() < 0.001, "{edge} at {scale}");
            }
        }
        // The text is never cut by rounding: its width only grows, to the next pixel.
        let text = placed.children[3].rect.width;
        assert!(text >= 30.0 - 0.001 && text < 30.0 + 1.0 / scale, "{text}");
    }
}

#[test]
fn a_third_of_a_row_has_no_crack_between_neighbours() {
    let tree = N::row(vec![filling(1.0, 10.0), filling(1.0, 10.0), filling(1.0, 10.0)]);
    let placed =
        run_with(&tree, 100.0, 10.0, Options { scale: 1.5, right_to_left: false }, &mut States::new());
    for pair in placed.children.windows(2) {
        assert_eq!(pair[0].rect.right(), pair[1].rect.x);
    }
    assert_eq!(placed.children[2].rect.right(), 100.0);
}

fn long_list(rows: usize) -> N {
    N::scroll((0..rows).map(|row| fixed(100.0, 30.0).key(row as u64)).collect()).key("list")
}

#[test]
fn a_scroll_moves_its_content_and_stops_at_both_ends() {
    let tree = long_list(10);
    let id = child_id(0, &tree, 0);
    let mut states = States::new();
    for (asked, given) in [(0.0, 0.0), (50.0, 50.0), (1000.0, 200.0), (-7.0, 0.0)] {
        states.entry(id).or_default().scroll = asked;
        let placed = run_with(&tree, 200.0, 100.0, PLAIN, &mut states);
        let scrolled = placed.scroll.expect("a scroll");
        assert_eq!((scrolled.offset, scrolled.content, scrolled.viewport), (given, 300.0, 100.0));
        assert_eq!(placed.children[0].rect.y, -given);
        assert_eq!(states[&id].scroll, given);
        // What is outside the scroll is not its business.
        assert_eq!(tuple(placed.bounds), (0.0, 0.0, 200.0, 100.0));
    }
}

#[test]
fn a_scroll_takes_only_the_height_its_content_needs() {
    let tree = N::column(vec![N::scroll(vec![fixed(10.0, 30.0)]), fixed(10.0, 10.0)]);
    let placed = run(&tree, 100.0, 200.0);
    assert_eq!(rects(&placed), vec![(0.0, 0.0, 10.0, 30.0), (0.0, 30.0, 10.0, 10.0)]);
}

#[test]
fn a_scroll_in_a_column_gets_what_is_left() {
    let tree = N::column(vec![fixed(10.0, 50.0), long_list(10).fill_height().fill_width()]);
    let placed = run(&tree, 100.0, 200.0);
    assert_eq!(tuple(placed.children[1].rect), (0.0, 50.0, 100.0, 150.0));
    assert_eq!(placed.children[1].scroll.map(|s| s.viewport), Some(150.0));
}

#[test]
fn a_scroll_no_higher_than_its_limit() {
    let tree = N::column(vec![long_list(10).max_height(90.0)]);
    let placed = run(&tree, 100.0, 500.0);
    assert_eq!(placed.children[0].rect.height, 90.0);
}

#[test]
fn a_sideways_scroll_lets_texts_keep_their_length() {
    let tree = N::column(vec![N::scroll_row(vec![words(8), words(8), words(8)]).gap(5.0).fill_width()]);
    let id = child_id(child_id(0, &tree, 0), &tree.children[0], 0);
    let mut states = States::new();
    states.entry(id).or_default().scroll = 500.0;
    let placed = run_with(&tree, 100.0, 80.0, PLAIN, &mut states);
    let shelf = &placed.children[0];
    assert_eq!(shelf.scroll.map(|s| (s.content, s.viewport, s.offset)), Some((250.0, 100.0, 150.0)));
    assert_eq!(
        rects(shelf),
        vec![(-150.0, 0.0, 80.0, 20.0), (-65.0, 0.0, 80.0, 20.0), (20.0, 0.0, 80.0, 20.0)]
    );
}

#[test]
fn a_mirrored_sideways_scroll_starts_at_the_right() {
    let tree = N::scroll_row(vec![fixed(60.0, 10.0), fixed(60.0, 10.0)]);
    let placed = run_with(&tree, 100.0, 40.0, MIRRORED, &mut States::new());
    assert_eq!(rects(&placed), vec![(40.0, 0.0, 60.0, 10.0), (-20.0, 0.0, 60.0, 10.0)]);
}

#[test]
fn bounds_take_in_what_sticks_out() {
    let tree = N::column(vec![N::row(vec![fixed(60.0, 5.0), fixed(60.0, 5.0)])]);
    let placed = run(&tree, 100.0, 50.0);
    assert_eq!(placed.children[0].bounds.width, 120.0);
}

#[test]
fn equal_keys_among_brothers_are_told_apart() {
    let tree = N::column(vec![fixed(1.0, 1.0).key("song"), fixed(1.0, 1.0).key("song")]);
    let placed = run(&tree, 10.0, 10.0);
    assert_ne!(placed.children[0].id, placed.children[1].id);
}

/// An area whose tree is whatever the test puts in it.
struct Page {
    keys: Vec<&'static str>,
    height: f32,
}

impl Area for Page {
    type Action = u32;

    fn build(&self, _: &BuildCx) -> N {
        N::scroll(self.keys.iter().map(|&key| fixed(100.0, self.height).key(key)).collect()).key("page")
    }
}

fn cx() -> BuildCx {
    BuildCx {
        window: Size { width: 1200.0, height: 780.0 },
        scale: 1.0,
        colors: Colors::DARK,
        right_to_left: false,
        software: false,
        animations: true,
    }
}

const PAGE: Rect = Rect::new(0.0, 0.0, 200.0, 100.0);

#[test]
fn nothing_is_built_until_something_says_so() {
    let mut host = Host::new();
    let mut page = Page { keys: vec!["a", "b"], height: 30.0 };
    let first = host.update(&page, &cx(), PAGE, &mut Letters::default());
    assert!(first.built && first.laid_out && first.any());
    assert_eq!(first.added.len(), 3);
    page.keys.push("c");
    let second = host.update(&page, &cx(), PAGE, &mut Letters::default());
    assert!(!second.built && !second.any());
    host.invalidate();
    let third = host.update(&page, &cx(), PAGE, &mut Letters::default());
    assert!(third.built && third.any());
    assert_eq!(third.added, vec![host.find("c").expect("c")]);
}

#[test]
fn a_build_that_changed_nothing_asks_for_no_drawing() {
    let mut host = Host::new();
    let page = Page { keys: vec!["a"], height: 30.0 };
    host.update(&page, &cx(), PAGE, &mut Letters::default());
    host.invalidate();
    let again = host.update(&page, &cx(), PAGE, &mut Letters::default());
    assert!(again.built && !again.laid_out && !again.any());
}

#[test]
fn a_node_that_moves_keeps_its_id_and_the_change_is_told() {
    let mut host = Host::new();
    let mut page = Page { keys: vec!["a", "b", "c"], height: 30.0 };
    host.update(&page, &cx(), PAGE, &mut Letters::default());
    let c = host.find("c").expect("c");
    let a = host.find("a").expect("a");
    page.keys = vec!["c", "b"];
    host.invalidate();
    let changes = host.update(&page, &cx(), PAGE, &mut Letters::default());
    assert_eq!(host.find("c"), Some(c));
    assert_eq!(changes.moved, vec![c]);
    assert_eq!(changes.removed, vec![a]);
    assert!(changes.added.is_empty() && changes.duplicates.is_empty());
}

#[test]
fn a_changed_look_is_told_and_drawn() {
    let mut host = Host::new();
    let mut page = Page { keys: vec!["a"], height: 30.0 };
    host.update(&page, &cx(), PAGE, &mut Letters::default());
    page.height = 40.0;
    host.invalidate();
    let changes = host.update(&page, &cx(), PAGE, &mut Letters::default());
    assert_eq!(changes.changed, vec![host.find("a").expect("a")]);
    assert!(changes.laid_out);
}

#[test]
fn two_equal_keys_are_reported() {
    let mut host = Host::new();
    let mut page = Page { keys: vec!["a"], height: 30.0 };
    host.update(&page, &cx(), PAGE, &mut Letters::default());
    page.keys = vec!["a", "a"];
    host.invalidate();
    let changes = host.update(&page, &cx(), PAGE, &mut Letters::default());
    assert_eq!(changes.duplicates.len(), 1);
}

#[test]
fn another_size_places_again_and_keeps_the_scroll() {
    let mut host = Host::new();
    let page = Page { keys: vec!["a", "b", "c", "d", "e", "f"], height: 30.0 };
    host.update(&page, &cx(), PAGE, &mut Letters::default());
    let id = host.find("page").expect("page");
    host.scroll_to(id, 60.0);
    let changes = host.update(&page, &cx(), PAGE, &mut Letters::default());
    assert!(!changes.built && changes.laid_out);
    assert_eq!(host.placed().expect("placed").scroll.map(|s| s.offset), Some(60.0));
    let wider = Rect::new(0.0, 0.0, 300.0, 100.0);
    host.update(&page, &cx(), wider, &mut Letters::default());
    assert_eq!(host.placed().expect("placed").scroll.map(|s| s.offset), Some(60.0));
    assert_eq!(host.state(id).scroll, 60.0);
}

#[test]
fn another_colour_scheme_builds_again() {
    let mut host = Host::new();
    let page = Page { keys: vec!["a"], height: 30.0 };
    host.update(&page, &cx(), PAGE, &mut Letters::default());
    let light = BuildCx { colors: Colors::LIGHT, ..cx() };
    assert!(host.update(&page, &light, PAGE, &mut Letters::default()).built);
}

/// A page of about 400 nodes: a header, a row of chips and 55 song rows of 7 nodes each.
struct Busy;

impl Area for Busy {
    type Action = u32;

    fn build(&self, cx: &BuildCx) -> N {
        let color = cx.colors.on_surface;
        let label = |words: String| N::text(TextSpec::new(words, text::BODY_MEDIUM, color));
        let mut rows = vec![
            label("Your library".into()),
            N::wrap(
                (0..8).map(|chip| label(format!("Chip {chip}")).padding_xy(12.0, 6.0).radius(16.0)).collect(),
            )
            .wrap_gap(8.0, 8.0)
            .fill_width(),
        ];
        rows.extend((0..55).map(|song| {
            N::row(vec![
                N::stack(vec![]).size(48.0, 48.0).background(color),
                N::column(vec![
                    label(format!("A song with a rather long title, number {song}")),
                    label(format!("Some artist and some album {song}")),
                ])
                .gap(2.0)
                .padding_xy(12.0, 0.0)
                .fill_width(),
                label("3:45".into()),
                N::icon(IconId::Favorite, 24.0, color),
            ])
            .key(song as u64)
            .height(Length::Fixed(64.0))
            .padding_xy(8.0, 0.0)
            .align_y(Align::Center)
            .fill_width()
            .on_click(song)
        }));
        N::scroll(rows).fill_width().fill_height().padding(16.0).gap(4.0)
    }
}

fn count(node: &N) -> usize {
    1 + node.children.iter().map(count).sum::<usize>()
}

/// Run in a release build for the number that counts:
/// `cargo test --release -p yd-ui --test layout -- --nocapture`.
#[test]
fn building_and_placing_400_nodes_is_quick() {
    let toolkit = Toolkit::new().expect("a toolkit");
    let mut measure = Measurer { toolkit: &toolkit, right_to_left: false };
    let area = Rect::new(0.0, 0.0, 900.0, 700.0);
    let mut host = Host::new();
    host.update(&Busy, &cx(), area, &mut measure);
    let nodes = count(host.tree().expect("a tree"));
    assert!((390..=420).contains(&nodes), "{nodes} nodes");
    let made = toolkit.layouts_made();
    let mut times: Vec<u128> = (0..51)
        .map(|_| {
            // A new height, so that everything is placed again.
            let taller = Rect { height: area.height + 1.0, ..area };
            host.invalidate();
            host.update(&Busy, &cx(), taller, &mut measure);
            host.invalidate();
            let start = Instant::now();
            let changes = host.update(&Busy, &cx(), area, &mut measure);
            assert!(changes.built && changes.laid_out);
            start.elapsed().as_micros()
        })
        .collect();
    times.sort_unstable();
    println!("build and place {nodes} nodes: middle {} µs, slowest {} µs", times[25], times[50]);
    // Every text was measured once, however often the page was built.
    assert_eq!(toolkit.layouts_made(), made);
    let limit = if cfg!(debug_assertions) { 20_000 } else { 1_000 };
    assert!(times[25] < limit, "{} µs", times[25]);
}

#[test]
fn a_smallest_height_is_where_children_are_centred() {
    let tree = N::column(vec![
        N::row(vec![fixed(10.0, 10.0)]).min_height(40.0).align_y(Align::Center),
        N::column(vec![fixed(10.0, 10.0)]).min_height(30.0).padding(2.0).arrange(Arrange::End),
    ]);
    let placed = run(&tree, 100.0, 200.0);
    assert_eq!(rects(&placed.children[0]), vec![(0.0, 15.0, 10.0, 10.0)]);
    assert_eq!(rects(&placed.children[1]), vec![(2.0, 58.0, 10.0, 10.0)]);
}

#[test]
fn a_new_direction_places_the_same_tree_again() {
    let mut host = Host::new();
    let page = Page { keys: vec!["a"], height: 30.0 };
    host.update(&page, &cx(), PAGE, &mut Letters::default());
    let mirrored = BuildCx { right_to_left: true, ..cx() };
    let changes = host.update(&page, &mirrored, PAGE, &mut Letters::default());
    assert!(changes.changed.is_empty() && changes.laid_out);
    assert_eq!(host.placed().expect("placed").children[0].rect.x, 100.0);
}
