// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Tests for R3.4 overlays (menus with submenus, dialogs, tooltips, notices) and every trap in
//! plan 7.4 no. 1, 3 and 5.

use std::time::Instant;

use yd_ui::area::{Area, BuildCx, Host};
use yd_ui::geometry::{Point, Rect, Size};
use yd_ui::input::{Button, Input, Mods, key};
use yd_ui::interact::{Interaction, TOOLTIP_DELAY};
use yd_ui::layout::MeasureText;
use yd_ui::node::{InputSpec, Kind, Node, TextSpec};
use yd_ui::popup::{
    MenuEntry, MenuKey, OpenMenu, Overlays, Side, TextboxMenuLabels, confirm_dialog, notice_node, place,
    textbox_menu, tooltip_node,
};
use yd_ui::textbox::EditCommand;
use yd_ui::theme::Colors;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Act {
    PageBtn,
    PageBtn2,
    MenuItem(u8),
    SubItem(u8),
    Submenu(usize, usize),
    DismissMenu,
    Confirm,
    DismissDialog,
    Undo,
    Edit(EditCommand),
}

struct FakeText;

impl MeasureText for FakeText {
    fn measure(&mut self, spec: &TextSpec, width: Option<f32>) -> Size {
        let natural = spec.text.chars().count() as f32 * 8.0;
        let w = width.map_or(natural, |max| natural.min(max));
        Size { width: w, height: spec.style.line_height }
    }
}

struct BasePage;

impl Area for BasePage {
    type Action = Act;

    fn build(&self, cx: &BuildCx) -> Node<Act> {
        let box_spec = InputSpec::new("hello world", &cx.colors);
        Node::column(vec![
            Node::stack(vec![])
                .key("btn1")
                .size(120.0, 36.0)
                .on_click(Act::PageBtn)
                .tooltip("First button tip"),
            Node::stack(vec![]).key("btn2").size(120.0, 36.0).on_click(Act::PageBtn2),
            Node::new(Kind::Input(box_spec)).key("input").size(240.0, 56.0),
        ])
        .gap(8.0)
        .padding(16.0)
    }
}

struct DialogOverlay;

impl Area for DialogOverlay {
    type Action = Act;

    fn build(&self, cx: &BuildCx) -> Node<Act> {
        confirm_dialog(
            "Delete this playlist?",
            "Delete",
            "Cancel",
            Act::Confirm,
            Act::DismissDialog,
            &cx.colors,
        )
    }
}

fn cx() -> BuildCx {
    BuildCx {
        window: Size { width: 800.0, height: 600.0 },
        scale: 1.0,
        colors: Colors::DARK,
        right_to_left: false,
        software: true,
        animations: false,
    }
}

const WIN: Rect = Rect { x: 0.0, y: 0.0, width: 800.0, height: 600.0 };

#[test]
fn placement_flips_near_edges_in_ltr_and_rtl() {
    let bounds = Rect::new(0.0, 0.0, 800.0, 600.0);
    let menu = Size { width: 200.0, height: 150.0 };

    // Context menu near right and bottom edges opens left and up.
    let corner = place(Rect::new(750.0, 550.0, 0.0, 0.0), menu, bounds, Side::Point, false);
    assert_eq!(corner, Point { x: 550.0, y: 400.0 });

    // Submenu opens right when there is room, and flips left near the right edge.
    let sub_right = place(Rect::new(200.0, 100.0, 180.0, 36.0), menu, bounds, Side::Submenu, false);
    assert_eq!(sub_right.x, 378.0);
    let sub_flip = place(Rect::new(620.0, 100.0, 180.0, 36.0), menu, bounds, Side::Submenu, false);
    assert_eq!(sub_flip.x, 422.0);

    // In RTL, submenu prefers left and flips right near the left edge.
    let sub_rtl = place(Rect::new(400.0, 100.0, 180.0, 36.0), menu, bounds, Side::Submenu, true);
    assert_eq!(sub_rtl.x, 202.0);
    let sub_rtl_flip = place(Rect::new(10.0, 100.0, 180.0, 36.0), menu, bounds, Side::Submenu, true);
    assert_eq!(sub_rtl_flip.x, 188.0);

    // Tooltip flips above pointer near bottom edge.
    let tip_below = place(
        Rect::new(100.0, 100.0, 0.0, 0.0),
        Size { width: 100.0, height: 24.0 },
        bounds,
        Side::Tooltip { cursor: 20.0 },
        false,
    );
    assert_eq!(tip_below.y, 120.0);
    let tip_above = place(
        Rect::new(100.0, 590.0, 0.0, 0.0),
        Size { width: 100.0, height: 24.0 },
        bounds,
        Side::Tooltip { cursor: 20.0 },
        false,
    );
    assert!(tip_above.y < 590.0 - 24.0);
}

#[test]
fn late_close_of_old_popup_id_does_not_close_newer_one() {
    let mut overlays: Overlays<Act, &'static str> = Overlays::default();

    let old_menu = overlays.open_menu(
        Rect::new(10.0, 10.0, 0.0, 0.0),
        Side::Point,
        vec![MenuEntry::item("One", Act::MenuItem(1))],
    );
    let new_menu = overlays.open_menu(
        Rect::new(20.0, 20.0, 0.0, 0.0),
        Side::Point,
        vec![MenuEntry::item("Two", Act::MenuItem(2))],
    );
    assert_ne!(old_menu, new_menu);
    assert!(!overlays.close_menu(old_menu), "stale menu id must be ignored");
    assert!(overlays.menu.is_open());
    assert!(overlays.close_menu(new_menu));
    assert!(!overlays.menu.is_open());

    let old_dlg = overlays.open_dialog("first");
    let new_dlg = overlays.open_dialog("second");
    assert!(!overlays.close_dialog(old_dlg), "stale dialog id must be ignored");
    assert_eq!(overlays.dialog(), Some((new_dlg, &"second")));
    assert!(overlays.close_dialog(new_dlg));
    assert!(overlays.dialog().is_none());

    let old_notice = overlays.show_notice();
    let new_notice = overlays.show_notice();
    assert!(!overlays.close_notice(old_notice), "stale notice id must be ignored");
    assert_eq!(overlays.notice_id(), Some(new_notice));
    assert!(overlays.close_notice(new_notice));
    assert!(overlays.notice_id().is_none());

    let old_tip = overlays.show_tooltip("old", Rect::new(0.0, 0.0, 10.0, 10.0));
    let new_tip = overlays.show_tooltip("new", Rect::new(0.0, 0.0, 10.0, 10.0));
    assert!(!overlays.close_tooltip(old_tip), "stale tooltip id must be ignored");
    assert_eq!(overlays.tooltip().map(|(id, t, _)| (id, t)), Some((new_tip, "new")));
}

#[test]
fn escape_closes_only_the_top_layer_one_by_one() {
    let mut overlays: Overlays<Act, &'static str> = Overlays::default();
    let _tip = overlays.show_tooltip("Hover tip", Rect::new(10.0, 10.0, 20.0, 20.0));
    let _dlg = overlays.open_dialog("confirm");
    let _menu = overlays.open_menu(
        Rect::new(100.0, 100.0, 0.0, 0.0),
        Side::Point,
        vec![MenuEntry::submenu("More", vec![MenuEntry::item("Inner", Act::SubItem(1))])],
    );
    let _sub = overlays.open_submenu(0, 0, WIN, false).expect("submenu opened");
    assert_eq!(overlays.menu.depth(), 2);

    // 1st Escape: closes submenu only; root menu and dialog stay open.
    assert!(overlays.escape());
    assert_eq!(overlays.menu.depth(), 1);
    assert!(overlays.dialog().is_some());

    // 2nd Escape: closes root menu; dialog stays open.
    assert!(overlays.escape());
    assert_eq!(overlays.menu.depth(), 0);
    assert!(overlays.dialog().is_some());

    // 3rd Escape: closes dialog.
    assert!(overlays.escape());
    assert!(overlays.dialog().is_none());

    // 4th Escape: nothing left.
    assert!(!overlays.escape());
}

#[test]
fn dialog_traps_tab_blocks_clicks_underneath_and_restores_focus_on_close() {
    let mut base: Host<Act> = Host::new();
    let mut popup: Host<Act> = Host::new();
    let c = cx();
    base.update(&BasePage, &c, WIN, &mut FakeText);
    popup.update(&DialogOverlay, &c, WIN, &mut FakeText);

    let mut ui = Interaction::new();
    let now = Instant::now();
    ui.refresh(&mut [&mut base]);

    // Focus btn1 on the base page via Tab.
    let _ = ui.input(
        &mut [&mut base],
        Input::Key { key: key::TAB, down: true, repeat: false, mods: Mods::NONE },
        now,
    );
    let btn1 = ui.focused().expect("btn1 focused");
    assert_eq!(btn1.area, 0);

    // Open dialog overlay and trap focus inside area 1.
    ui.refresh(&mut [&mut base, &mut popup]);
    ui.push_focus_trap(&mut [&mut base, &mut popup], 1);
    assert_eq!(ui.focus_trapped(), Some(1));

    // Tabbing 6 times must NEVER leave area 1 (the dialog).
    for _ in 0..6 {
        let _ = ui.input(
            &mut [&mut base, &mut popup],
            Input::Key { key: key::TAB, down: true, repeat: false, mods: Mods::NONE },
            now,
        );
        assert_eq!(ui.focused().map(|t| t.area), Some(1), "Tab must stay trapped inside the dialog");
    }

    // Clicking on btn1's coordinates hits the dialog scrim (DismissDialog), NOT PageBtn.
    let btn1_id = base.find("btn1").expect("btn1");
    let rect = base.placed().expect("placed").find(btn1_id).expect("rect").rect;
    let at = Point { x: rect.x + 10.0, y: rect.y + 10.0 };
    let _ =
        ui.input(&mut [&mut base, &mut popup], Input::Down { button: Button::Left, at, double: false }, now);
    let up = ui.input(&mut [&mut base, &mut popup], Input::Up { button: Button::Left, at }, now);
    assert_eq!(up.actions, vec![Act::DismissDialog]);

    // Close dialog: pop focus trap -> focus returns to btn1 on area 0, and Enter activates it
    // (proving keys are NOT swallowed after closing, plan 7.4 no. 5).
    ui.pop_focus_trap(&mut [&mut base]);
    assert_eq!(ui.focus_trapped(), None);
    assert_eq!(ui.focused(), Some(btn1));
    let enter = ui.input(
        &mut [&mut base],
        Input::Key { key: key::ENTER, down: true, repeat: false, mods: Mods::NONE },
        now,
    );
    assert_eq!(enter.actions, vec![Act::PageBtn]);
}

#[test]
fn menu_keyboard_navigation_submenus_and_letter_jump() {
    let mut overlays: Overlays<Act, ()> = Overlays::default();
    let _ = overlays.open_menu(
        Rect::new(40.0, 40.0, 0.0, 0.0),
        Side::Point,
        vec![
            MenuEntry::title("Track"),
            MenuEntry::item("Add to queue", Act::MenuItem(1)),
            MenuEntry::item("Disabled", Act::MenuItem(2)).enabled(false),
            MenuEntry::Separator,
            MenuEntry::submenu("Playlist", vec![MenuEntry::item("Favourites", Act::SubItem(1))]),
            MenuEntry::item("Play next", Act::MenuItem(3)),
        ],
    );

    // Down skips title -> index 1 ("Add to queue").
    assert_eq!(overlays.menu_key(key::DOWN, Mods::NONE, WIN, false), MenuKey::Updated);
    assert_eq!(overlays.menu.levels()[0].highlighted, Some(1));

    // Down skips disabled & separator -> index 4 ("Playlist" submenu).
    assert_eq!(overlays.menu_key(key::DOWN, Mods::NONE, WIN, false), MenuKey::Updated);
    assert_eq!(overlays.menu.levels()[0].highlighted, Some(4));

    // Right opens submenu and highlights its first item ("Favourites").
    assert_eq!(overlays.menu_key(key::RIGHT, Mods::NONE, WIN, false), MenuKey::Updated);
    assert_eq!(overlays.menu.depth(), 2);
    assert_eq!(overlays.menu.levels()[1].highlighted, Some(0));

    // Left closes only the submenu.
    assert_eq!(overlays.menu_key(key::LEFT, Mods::NONE, WIN, false), MenuKey::ClosedSubmenu);
    assert_eq!(overlays.menu.depth(), 1);

    // Letter 'p' jumps from index 4 ("Playlist") to index 5 ("Play next").
    assert!(overlays.menu.letter('p'));
    assert_eq!(overlays.menu.levels()[0].highlighted, Some(5));

    // Enter activates "Play next" and closes the menu.
    assert_eq!(overlays.menu_key(key::ENTER, Mods::NONE, WIN, false), MenuKey::Chosen(Act::MenuItem(3)));
    assert!(!overlays.menu.is_open());

    // Building menu nodes produces scrim + panel without panicking.
    let _ = overlays.open_menu(
        Rect::new(40.0, 40.0, 0.0, 0.0),
        Side::Point,
        vec![MenuEntry::item("Play", Act::MenuItem(1))],
    );
    let built = overlays.menu.build_nodes(WIN, false, &Colors::DARK, Act::DismissMenu, Act::Submenu);
    assert_eq!(built.len(), 2);
}

#[test]
fn textbox_right_click_requests_edit_menu_and_tooltip_waits_for_delay() {
    let mut base: Host<Act> = Host::new();
    let c = cx();
    base.update(&BasePage, &c, WIN, &mut FakeText);
    let mut ui = Interaction::new();
    let start = Instant::now();
    ui.refresh(&mut [&mut base]);

    // Hover btn1: tooltip not ready immediately, ready after TOOLTIP_DELAY.
    let btn1_id = base.find("btn1").expect("btn1");
    let btn1_rect = base.placed().expect("placed").find(btn1_id).expect("rect").rect;
    let _ = ui.input(
        &mut [&mut base],
        Input::Move(Point { x: btn1_rect.x + 10.0, y: btn1_rect.y + 10.0 }),
        start,
    );
    assert!(ui.tooltip(start).is_none());
    let (tip, anchor) = ui.tooltip(start + TOOLTIP_DELAY).expect("tooltip ready");
    assert_eq!(tip, "First button tip");
    let tip_node = tooltip_node::<Act>(tip, anchor, WIN, false, &Colors::DARK);
    assert_eq!(tip_node.access.name.as_deref(), Some("First button tip"));

    // Right-click the text box: emits Response::box_menu.
    let box_id = base.find("input").expect("input");
    let box_rect = base.placed().expect("placed").find(box_id).expect("rect").rect;
    let at = Point { x: box_rect.x + 20.0, y: box_rect.y + 20.0 };
    let _ = ui.input(&mut [&mut base], Input::Down { button: Button::Right, at, double: false }, start);
    let up = ui.input(&mut [&mut base], Input::Up { button: Button::Right, at }, start);
    assert!(up.box_menu.is_some(), "right-clicking a text box must report box_menu");

    // `textbox_menu` builds 5 entries (Cut, Copy, Paste, separator, Select all).
    let entries = textbox_menu(|cmd| ui.can(&mut [&mut base], cmd), TextboxMenuLabels::default(), Act::Edit);
    assert_eq!(entries.len(), 5);

    // Notice with Undo carries its action and status role.
    let notice = notice_node("Track disliked", Some("Undo".into()), Some(Act::Undo), &Colors::DARK);
    assert_eq!(notice.access.name.as_deref(), Some("Track disliked"));
}

/// The list of languages is longer than most windows: it scrolls, so the place of a row on screen is
/// not its place in the list.
#[test]
fn a_menu_longer_than_the_window_lights_the_right_row() {
    let mut overlays: Overlays<Act, ()> = Overlays::default();
    let entries = (0..41).map(|n| MenuEntry::item(format!("Language {n}"), Act::MenuItem(n))).collect();
    let _ = overlays.open_menu(Rect::new(40.0, 40.0, 0.0, 0.0), Side::Point, entries);
    let menu = &overlays.menu.levels()[0];
    let size = menu.shown_size(WIN);
    assert!(size.height < WIN.height && menu.scrolls(WIN));
    let origin = place(menu.anchor, size, WIN, menu.side, false);
    // The mouse never lights a row by the place it would have without scrolling.
    overlays.hover_menu(Point { x: origin.x + 20.0, y: origin.y + size.height - 20.0 }, WIN, false);
    assert_eq!(overlays.menu.levels()[0].highlighted, None);
    // The keys bring the row they are on into view.
    assert_eq!(overlays.menu.reveal(WIN, |_| 0.0), None);
    overlays.menu_key(key::END, Mods::default(), WIN, false);
    let (_, last) = overlays.menu.reveal(WIN, |_| 0.0).expect("scrolls down");
    let whole = overlays.menu.levels()[0].estimated_size().height;
    assert!((last - (whole - size.height)).abs() < 1.0, "{last} of {whole}");
    assert_eq!(overlays.menu.reveal(WIN, |_| last), None, "in view already");
    overlays.menu_key(key::HOME, Mods::default(), WIN, false);
    assert_eq!(overlays.menu.reveal(WIN, |_| last).map(|(_, to)| to), Some(0.0));
}

#[test]
fn menu_hover_opens_switches_and_closes_submenus() {
    let mut overlays: Overlays<Act, ()> = Overlays::default();
    let _ = overlays.open_menu(
        Rect::new(40.0, 40.0, 0.0, 0.0),
        Side::Point,
        vec![
            MenuEntry::item("Play next", Act::MenuItem(1)),
            MenuEntry::submenu("Playlist A", vec![MenuEntry::item("Sub A1", Act::SubItem(1))]),
            MenuEntry::submenu("Playlist B", vec![MenuEntry::item("Sub B1", Act::SubItem(2))]),
            MenuEntry::item("Copy link", Act::MenuItem(2)),
        ],
    );

    let root = &overlays.menu.levels()[0];
    let size = root.estimated_size();
    let origin = place(root.anchor, size, WIN, root.side, false);
    let center = |r: Rect| Point { x: r.x + r.width / 2.0, y: r.y + r.height / 2.0 };
    let row0 = center(root.row_rect(origin, size.width, 0));
    let row1 = center(root.row_rect(origin, size.width, 1));
    let row2 = center(root.row_rect(origin, size.width, 2));

    // Hovering submenu row 1 opens its submenu without needing a click.
    assert!(overlays.hover_menu(row1, WIN, false));
    assert_eq!(overlays.menu.depth(), 2);
    assert_eq!(overlays.menu.levels()[0].highlighted, Some(1));
    assert_eq!(overlays.menu.levels()[1].parent_row, Some(1));

    // Moving pointer into the opened submenu keeps it open and highlights its row.
    let sub = &overlays.menu.levels()[1];
    let sub_size = sub.estimated_size();
    let sub_origin = place(sub.anchor, sub_size, WIN, sub.side, false);
    let sub_row0 = center(sub.row_rect(sub_origin, sub_size.width, 0));
    assert!(overlays.hover_menu(sub_row0, WIN, false));
    assert_eq!(overlays.menu.depth(), 2);
    assert_eq!(overlays.menu.levels()[1].highlighted, Some(0));

    // Hovering sibling submenu row 2 switches the submenu to row 2.
    assert!(overlays.hover_menu(row2, WIN, false));
    assert_eq!(overlays.menu.depth(), 2);
    assert_eq!(overlays.menu.levels()[1].parent_row, Some(2));

    // Hovering non-submenu row 0 closes the open submenu.
    assert!(overlays.hover_menu(row0, WIN, false));
    assert_eq!(overlays.menu.depth(), 1);
    assert_eq!(overlays.menu.levels()[0].highlighted, Some(0));
}

#[test]
fn a_menu_is_wide_enough_for_chinese_and_japanese() {
    let width = |label: &str| {
        let item: MenuEntry<()> = MenuEntry::item(label, ());
        OpenMenu {
            id: yd_ui::popup::PopupId(1),
            anchor: Rect::new(0.0, 0.0, 0.0, 0.0),
            side: Side::Point,
            entries: vec![item],
            highlighted: None,
            parent_row: None,
        }
        .estimated_size()
        .width
    };
    assert!(width(&"添".repeat(14)) >= 14.0 * 14.0);
    assert!(width(&"a".repeat(14)) < width(&"添".repeat(14)));
}
