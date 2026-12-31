// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Mouse, keyboard and screen-reader metadata tests for R3.3 controls.

use std::rc::Rc;
use std::time::{Duration, Instant};

use yd_ui::area::{Area, BuildCx, Host};
use yd_ui::controls::{
    ButtonKind, IconButton, IconButtonKind, ListItem, YumaMood, badge_dot, badge_pill, button, checkbox_row,
    chip_row, chips_row, circular_progress, compact_slider, cover_box, explicit_badge, filter_chip,
    linear_progress, marquee_text, navigation_title, picker_row, radio_row, settings_group,
    settings_group_row, shimmer_host, sine_wave_line, slider, switch, tabs, text_placeholder, toggle_row,
    yds_grid_item, yuma_empty_state,
};
use yd_ui::geometry::{Point, Rect, Size};
use yd_ui::gpu::draw_picture;
use yd_ui::icons::IconId;
use yd_ui::input::{Button, Input, Mods, key};
use yd_ui::interact::Interaction;
use yd_ui::layout::MeasureText;
use yd_ui::node::{Kind, Marquee, Node, Role, TextSpec};
use yd_ui::paint::{Live, paint_live};
use yd_ui::pictures::Pictures;
use yd_ui::text::Measurer;
use yd_ui::theme::{Colors, text};
use yd_ui::toolkit::Toolkit;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Act {
    Filled,
    Tonal,
    Outlined,
    Text,
    Disabled,
    Icon,
    Chip(u8),
    Switch,
    Check,
    Radio(u8),
    Tab(u8),
    Picker,
    GroupRow,
    Nav,
    List,
    Grid,
}

struct FakeText;

impl MeasureText for FakeText {
    fn measure(&mut self, spec: &TextSpec, width: Option<f32>) -> Size {
        let natural = spec.text.chars().count() as f32 * 8.0;
        let w = width.map_or(natural, |max| natural.min(max));
        Size { width: w, height: spec.style.line_height }
    }
}

struct ControlsPage {
    slider: f32,
}

impl Area for ControlsPage {
    type Action = Act;

    fn build(&self, cx: &BuildCx) -> Node<Act> {
        let c = &cx.colors;
        Node::column(vec![
            Node::row(vec![
                button(ButtonKind::Filled, "Filled", None, true, Some(Act::Filled), c).key("filled"),
                button(ButtonKind::Tonal, "Tonal", None, true, Some(Act::Tonal), c).key("tonal"),
                button(ButtonKind::Outlined, "Outlined", None, true, Some(Act::Outlined), c).key("outlined"),
                button(ButtonKind::Text, "Text", None, true, Some(Act::Text), c).key("text"),
                button(ButtonKind::Filled, "Off", None, false, Some(Act::Disabled), c).key("disabled"),
                IconButton::new(IconId::Favorite, "Like")
                    .kind(IconButtonKind::Filled)
                    .on_click(Act::Icon)
                    .build(c)
                    .key("icon"),
            ])
            .gap(8.0),
            chips_row(vec![
                filter_chip("A", true, None, true, true, Some(Act::Chip(0)), c).key("chip0"),
                filter_chip("B", false, None, true, true, Some(Act::Chip(1)), c).key("chip1"),
            ]),
            toggle_row(true, "Dark mode", Some("Use dark theme".into()), true, Some(Act::Switch), c)
                .key("switch"),
            checkbox_row(false, "Sync", None, true, Some(Act::Check), c).key("check"),
            radio_row(true, "High", None, true, Some(Act::Radio(0)), c).key("radio0"),
            radio_row(false, "Low", None, true, Some(Act::Radio(1)), c).key("radio1"),
            tabs([("Songs".into(), None, true, Act::Tab(0)), ("Albums".into(), None, false, Act::Tab(1))], c),
            slider(self.slider, true, "Volume", c).key("slider"),
            compact_slider(0.25, true, "Seek", c).key("compact"),
            slider(0.5, false, "Locked", c).key("locked-slider"),
            picker_row("Language", None, "English", true, Some(Act::Picker), c),
            chip_row(
                "Mode",
                None,
                vec![filter_chip("Auto", true, None, false, true, Some(Act::Chip(2)), c)],
                c,
            ),
            settings_group(
                Some("Group".into()),
                vec![
                    settings_group_row("Row", Some(IconId::Speed), None, None, Some(Act::GroupRow), c)
                        .key("group-row"),
                    settings_group_row(
                        "With switch",
                        None,
                        None,
                        Some(switch(false, true, Some("Inline switch".into()), Some(Act::Switch), c)),
                        None,
                        c,
                    ),
                ],
                c,
            ),
            navigation_title("Heading", None, None, None, Some(Act::Nav), c).key("nav"),
            ListItem::new("Track", cover_box(None, 48.0, 10.0, c))
                .subtitle("Artist")
                .on_click(Act::List)
                .build(c)
                .key("list-item"),
            yds_grid_item(
                "Album",
                Some("2026".into()),
                80.0,
                cover_box(None, 80.0, 14.0, c),
                Some(Act::Grid),
                c,
            )
            .key("grid-item"),
            linear_progress(Some(0.5), c).key("lin-prog"),
            circular_progress(None, 24.0, 2.0, c).key("circ-prog"),
            Node::row(vec![
                badge_pill("NEW", c.primary, c.on_primary),
                badge_dot(c.primary),
                explicit_badge(c),
            ]),
            marquee_text("Very long song title", text::BODY_LARGE, c.on_surface, Marquee::Always),
            sine_wave_line(c.primary, true),
            shimmer_host(vec![text_placeholder(12.0, 0.5, c)]),
            yuma_empty_state("Empty", YumaMood::Chill, None, None, c),
        ])
        .gap(4.0)
        .padding(8.0)
    }
}

fn build_host(slider_val: f32, rtl: bool) -> (Host<Act>, Interaction) {
    let cx = BuildCx {
        window: Size { width: 800.0, height: 1600.0 },
        scale: 1.0,
        colors: Colors::DARK,
        right_to_left: rtl,
        software: true,
        animations: true,
    };
    let mut host = Host::new();
    host.update(&ControlsPage { slider: slider_val }, &cx, Rect::new(0.0, 0.0, 800.0, 1600.0), &mut FakeText);
    let mut ui = Interaction::new();
    ui.right_to_left = rtl;
    ui.refresh(&mut [&mut host]);
    (host, ui)
}

fn centre_of(host: &Host<Act>, key: &'static str) -> Point {
    let id = host.find(key).expect("key exists");
    let rect = host.placed().expect("placed").find(id).expect("placed id").rect;
    Point { x: rect.x + rect.width / 2.0, y: rect.y + rect.height / 2.0 }
}

fn click(ui: &mut Interaction, host: &mut Host<Act>, at: Point, now: Instant) -> Vec<Act> {
    let mut actions =
        ui.input(&mut [host], Input::Down { button: Button::Left, at, double: false }, now).actions;
    actions.extend(ui.input(&mut [host], Input::Up { button: Button::Left, at }, now).actions);
    actions
}

fn click_key(ui: &mut Interaction, host: &mut Host<Act>, key: &'static str, now: Instant) -> Vec<Act> {
    let at = centre_of(host, key);
    click(ui, host, at, now)
}

#[test]
fn mouse_clicks_every_control_and_skips_disabled() {
    let (mut host, mut ui) = build_host(0.5, false);
    let now = Instant::now();

    assert_eq!(click_key(&mut ui, &mut host, "filled", now), vec![Act::Filled]);
    assert_eq!(click_key(&mut ui, &mut host, "tonal", now), vec![Act::Tonal]);
    assert_eq!(click_key(&mut ui, &mut host, "outlined", now), vec![Act::Outlined]);
    assert_eq!(click_key(&mut ui, &mut host, "text", now), vec![Act::Text]);
    assert_eq!(click_key(&mut ui, &mut host, "disabled", now), Vec::new());
    assert_eq!(click_key(&mut ui, &mut host, "icon", now), vec![Act::Icon]);
    assert_eq!(click_key(&mut ui, &mut host, "chip1", now), vec![Act::Chip(1)]);
    assert_eq!(click_key(&mut ui, &mut host, "switch", now), vec![Act::Switch]);
    assert_eq!(click_key(&mut ui, &mut host, "check", now), vec![Act::Check]);
    assert_eq!(click_key(&mut ui, &mut host, "radio1", now), vec![Act::Radio(1)]);
    assert_eq!(click_key(&mut ui, &mut host, "group-row", now), vec![Act::GroupRow]);
    assert_eq!(click_key(&mut ui, &mut host, "nav", now), vec![Act::Nav]);
    assert_eq!(click_key(&mut ui, &mut host, "list-item", now), vec![Act::List]);
    assert_eq!(click_key(&mut ui, &mut host, "grid-item", now), vec![Act::Grid]);
}

#[test]
fn slider_works_with_mouse_drag_and_keyboard_including_rtl() {
    let (mut host, mut ui) = build_host(0.5, false);
    let now = Instant::now();
    let id = host.find("slider").expect("slider");
    let rect = host.placed().expect("placed").find(id).expect("rect").rect;

    // Click near the left quarter -> emits finished: false on down, finished: true on up.
    let down = ui.input(
        &mut [&mut host],
        Input::Down {
            button: Button::Left,
            at: Point { x: rect.x + rect.width * 0.25, y: rect.y + rect.height / 2.0 },
            double: false,
        },
        now,
    );
    let slid = down.slid.expect("down slid");
    assert!(!slid.finished);
    assert!((slid.value - 0.25).abs() < 0.05, "value was {}", slid.value);
    assert!(ui.marks(0).expect("marks").sliders.contains_key(&id));

    // Drag to right end.
    let mv = ui.input(
        &mut [&mut host],
        Input::Move(Point { x: rect.right(), y: rect.y + rect.height / 2.0 }),
        now,
    );
    assert_eq!(mv.slid.expect("move slid").value, 1.0);

    // Release -> finished: true and drag mark cleared.
    let up = ui.input(
        &mut [&mut host],
        Input::Up { button: Button::Left, at: Point { x: rect.right(), y: rect.y + rect.height / 2.0 } },
        now,
    );
    let done = up.slid.expect("up slid");
    assert!(done.finished);
    assert_eq!(done.value, 1.0);
    assert!(!ui.marks(0).expect("marks").sliders.contains_key(&id));

    // Keyboard: Right increases by step (0.05), Home goes to 0, End goes to 1.
    let right = ui.input(
        &mut [&mut host],
        Input::Key { key: key::RIGHT, down: true, repeat: false, mods: Mods::NONE },
        now,
    );
    let stepped = right.slid.expect("key right");
    assert!(stepped.finished);
    assert!((stepped.value - 0.55).abs() < 1e-4, "was {}", stepped.value);

    let home = ui.input(
        &mut [&mut host],
        Input::Key { key: key::HOME, down: true, repeat: false, mods: Mods::NONE },
        now,
    );
    assert_eq!(home.slid.expect("home").value, 0.0);

    let end = ui.input(
        &mut [&mut host],
        Input::Key { key: key::END, down: true, repeat: false, mods: Mods::NONE },
        now,
    );
    assert_eq!(end.slid.expect("end").value, 1.0);

    // Disabled slider ignores mouse clicks.
    let locked_at = centre_of(&host, "locked-slider");
    let locked =
        ui.input(&mut [&mut host], Input::Down { button: Button::Left, at: locked_at, double: false }, now);
    assert!(locked.slid.is_none());

    // In RTL, Right decreases and Left increases.
    let (mut rtl_host, mut rtl_ui) = build_host(0.5, true);
    let rtl_at = centre_of(&rtl_host, "slider");
    let _ = click(&mut rtl_ui, &mut rtl_host, rtl_at, now);
    let rtl_left = rtl_ui.input(
        &mut [&mut rtl_host],
        Input::Key { key: key::LEFT, down: true, repeat: false, mods: Mods::NONE },
        now,
    );
    assert!((rtl_left.slid.expect("rtl left").value - 0.55).abs() < 1e-4);
}

#[test]
fn tab_and_enter_activate_controls_and_every_clickable_is_named() {
    let (mut host, mut ui) = build_host(0.5, false);
    let now = Instant::now();

    // Tab to first control ("Filled") and press Enter.
    let tab = ui.input(
        &mut [&mut host],
        Input::Key { key: key::TAB, down: true, repeat: false, mods: Mods::NONE },
        now,
    );
    assert!(tab.used);
    let enter = ui.input(
        &mut [&mut host],
        Input::Key { key: key::ENTER, down: true, repeat: false, mods: Mods::NONE },
        now,
    );
    assert_eq!(enter.actions, vec![Act::Filled]);

    // Walk the whole tree: every clickable or slider node must carry a non-empty accessible name
    // and semantic role.
    fn check(node: &Node<Act>) {
        if node.on.click.is_some() || matches!(node.kind, Kind::Slider(_)) {
            let name = node.access.name.as_deref().unwrap_or("");
            assert!(
                !name.is_empty(),
                "interactive node with role {:?} has no accessible name",
                node.access.role
            );
            assert_ne!(node.access.role, Role::Default, "interactive node {name:?} has Default role");
        }
        for child in &node.children {
            check(child);
        }
    }
    check(host.tree().expect("tree"));
}

#[test]
fn animated_controls_paint_and_respect_disable_animations() {
    let toolkit = Toolkit::new().expect("toolkit");
    let cx = BuildCx {
        window: Size { width: 400.0, height: 200.0 },
        scale: 1.0,
        colors: Colors::DARK,
        right_to_left: false,
        software: true,
        animations: true,
    };
    struct AnimArea;
    impl Area for AnimArea {
        type Action = ();
        fn build(&self, cx: &BuildCx) -> Node<()> {
            let c = &cx.colors;
            Node::column(vec![
                slider(0.4, true, "Slider", c),
                linear_progress(None, c),
                circular_progress(None, 24.0, 2.0, c),
                sine_wave_line(c.primary, true),
                shimmer_host(vec![text_placeholder(12.0, 0.5, c)]),
                marquee_text(
                    "A very very long title that definitely overflows two hundred pixels by quite a lot",
                    text::BODY_LARGE,
                    c.on_surface,
                    Marquee::Always,
                )
                .width(yd_ui::node::Length::Fixed(180.0)),
            ])
            .gap(8.0)
            .padding(8.0)
        }
    }
    let mut host = Host::new();
    host.update(
        &AnimArea,
        &cx,
        Rect::new(0.0, 0.0, 400.0, 200.0),
        &mut Measurer { toolkit: &toolkit, right_to_left: false },
    );
    let (tree, placed) = (host.tree().expect("tree"), host.placed().expect("placed"));
    let mut pictures = Pictures::new(|| {});
    let start = Instant::now();
    let mut moved_when_on = false;
    let mut moved_when_off = false;
    let _ = draw_picture(&toolkit, 400.0, 200.0, 1.0, true, |canvas| {
        let mut live = Live {
            now: start + Duration::from_millis(800),
            since: start,
            animations: true,
            pictures: Some(&mut pictures),
            ..Live::still()
        };
        paint_live(canvas, tree, placed, &mut live, &mut |_, _, _| {});
        moved_when_on = canvas.wants_another_frame();
    })
    .expect("paint on");
    let _ = draw_picture(&toolkit, 400.0, 200.0, 1.0, true, |canvas| {
        let mut live = Live {
            now: start + Duration::from_millis(800),
            since: start,
            animations: false,
            pictures: Some(&mut pictures),
            ..Live::still()
        };
        paint_live(canvas, tree, placed, &mut live, &mut |_, _, _| {});
        moved_when_off = canvas.wants_another_frame();
    })
    .expect("paint off");
    assert!(moved_when_on, "animated controls should request another frame when animations are on");
    assert!(!moved_when_off, "no control should keep animating when animations are disabled");
    let _ = Rc::new(());
}

#[test]
fn the_unfilled_part_of_a_slider_is_material_secondary_container() {
    for colors in [Colors::DARK, Colors::LIGHT] {
        assert_eq!(yd_ui::node::SliderSpec::new(0.5, &colors).track, colors.secondary_container);
    }
}
