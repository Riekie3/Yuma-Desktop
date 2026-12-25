// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Tests for R3.5 screen-reader support (AccessKit tree, list place/count, lazy activation,
//! key-press change notifications, and cross-thread action delivery).

use std::cell::Cell;
use std::rc::Rc;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use windows::Win32::Foundation::{HWND, LPARAM, WPARAM};
use windows::Win32::System::StationsAndDesktops::{
    CloseDesktop, CreateDesktopW, DESKTOP_CONTROL_FLAGS, SetThreadDesktop,
};
use windows::Win32::UI::WindowsAndMessaging::{OBJID_CLIENT, PostMessageW, SendMessageW, WM_GETOBJECT};
use yd_ui::access::{AccessAction, AccessRole, Action, Tree, WM_ACCESS_ACTION, build_tree};
use yd_ui::area::{Area, BuildCx, Host};
use yd_ui::canvas::Canvas;
use yd_ui::controls::{ButtonKind, button, checkbox_row, radio_row, slider, tabs, toggle_row};
use yd_ui::geometry::{Rect, Size};
use yd_ui::input::{Input, Mods, key};
use yd_ui::interact::Interaction;
use yd_ui::layout::MeasureText;
use yd_ui::node::{InputSpec, Key, Kind, Node, Role, TextSpec};
use yd_ui::theme::Colors;
use yd_ui::toolkit::Toolkit;
use yd_ui::window::{Window, WindowCx, WindowEvent, WindowHandler, WindowOptions};

struct FakeText;

impl MeasureText for FakeText {
    fn measure(&mut self, spec: &TextSpec, width: Option<f32>) -> Size {
        let natural = spec.text.chars().count() as f32 * 8.0;
        let w = width.map_or(natural, |max| natural.min(max));
        Size { width: w, height: spec.style.line_height }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Act {
    Play,
    Toggle,
    Check,
    Radio,
    Tab(u8),
    Song(usize),
}

struct SamplePage {
    slider: f32,
}

impl Area for SamplePage {
    type Action = Act;

    fn build(&self, cx: &BuildCx) -> Node<Act> {
        let c = &cx.colors;
        let mut secret = InputSpec::new("top-secret", c);
        secret.label = Some("Cookie".into());
        secret.secret = true;
        let mut search = InputSpec::new("jazz", c);
        search.label = Some("Search".into());

        Node::column(vec![
            button(ButtonKind::Filled, "Play", None, true, Some(Act::Play), c).key("play"),
            toggle_row(true, "Dark mode", None, true, Some(Act::Toggle), c).key("dark"),
            checkbox_row(false, "Sync", None, true, Some(Act::Check), c).key("sync"),
            radio_row(true, "High", None, true, Some(Act::Radio), c).key("high"),
            tabs([("Songs".into(), None, true, Act::Tab(0)), ("Albums".into(), None, false, Act::Tab(1))], c),
            slider(self.slider, true, "Volume", c).key("vol"),
            Node::new(Kind::Input(search)).key("search").size(240.0, 56.0),
            Node::new(Kind::Input(secret)).key("cookie").size(240.0, 56.0),
            Node::list(
                50,
                40.0,
                |i| Key::Number(i as u64),
                |i| {
                    Node::stack(vec![])
                        .size(200.0, 40.0)
                        .named(format!("Song {}", i + 1))
                        .role(Role::ListItem)
                        .on_click(Act::Song(i))
                },
            )
            .key("songs")
            .named("Library songs")
            .size(240.0, 120.0),
        ])
        .gap(4.0)
    }
}

#[test]
fn access_tree_carries_roles_states_values_focus_and_list_place_and_count() {
    let cx = BuildCx {
        window: Size { width: 600.0, height: 800.0 },
        scale: 1.5,
        colors: Colors::DARK,
        right_to_left: false,
        software: true,
        animations: false,
    };
    let mut host = Host::new();
    host.update(&SamplePage { slider: 0.4 }, &cx, Rect::new(0.0, 0.0, 600.0, 800.0), &mut FakeText);
    let mut ui = Interaction::new();
    ui.refresh(&mut [&mut host]);

    // Press Tab to focus the first button ("Play"), and check tree reflects focus (plan 7.4 #7).
    let now = Instant::now();
    let _ = ui.input(
        &mut [&mut host],
        Input::Key { key: key::TAB, down: true, repeat: false, mods: Mods::NONE },
        now,
    );

    let tree = build_tree("Yuma Desktop (Rust)", 1.5, &[&host], &ui);
    let update = tree.update();

    let find_by_name = |name: &str| {
        tree.nodes
            .iter()
            .find(|n| n.name == name)
            .unwrap_or_else(|| panic!("missing accessible node named {name:?}"))
    };

    let play = find_by_name("Play");
    assert_eq!(play.role, AccessRole::Button);
    assert!(play.focused, "Tab must move focus to Play in the accessibility tree");
    assert_eq!(update.focus.0, play.id);

    let dark = find_by_name("Dark mode");
    assert_eq!(dark.role, AccessRole::Switch);
    assert_eq!(dark.toggled, Some(true));

    let sync = find_by_name("Sync");
    assert_eq!(sync.role, AccessRole::CheckBox);
    assert_eq!(sync.toggled, Some(false));

    let high = find_by_name("High");
    assert_eq!(high.role, AccessRole::RadioButton);
    assert_eq!(high.toggled, Some(true));

    let songs_tab = find_by_name("Songs");
    assert_eq!(songs_tab.role, AccessRole::Tab);
    assert_eq!(songs_tab.selected, Some(true));

    let vol = find_by_name("Volume");
    assert_eq!(vol.role, AccessRole::Slider);
    assert_eq!(vol.range.map(|r| r[0]), Some(f64::from(0.4f32)));

    let search = find_by_name("Search");
    assert_eq!(search.role, AccessRole::TextInput);
    assert_eq!(search.value.as_deref(), Some("jazz"));

    let cookie = find_by_name("Cookie");
    assert_eq!(cookie.role, AccessRole::TextInput);
    assert_ne!(cookie.value.as_deref(), Some("top-secret"), "secret must be masked for screen readers");

    // List reports total count (50) and each visible item reports 1-based position and total count.
    let list = find_by_name("Library songs");
    assert_eq!(list.role, AccessRole::List);
    assert_eq!(list.size_of_set, Some(50));
    let song1 = find_by_name("Song 1");
    assert_eq!(song1.role, AccessRole::ListItem);
    assert_eq!(song1.position_in_set, Some(1));
    assert_eq!(song1.size_of_set, Some(50));
    let song2 = find_by_name("Song 2");
    assert_eq!(song2.position_in_set, Some(2));
    assert_eq!(song2.size_of_set, Some(50));

    // Pixel bounds are scaled by 1.5.
    let ak_play =
        update.nodes.iter().find(|(id, _)| id.0 == play.id).expect("ak play").1.bounds().expect("bounds");
    assert!((ak_play.x1 - ak_play.x0 - f64::from(play.bounds.width * 1.5)).abs() < 0.01);
}

#[test]
fn tree_is_built_only_when_screen_reader_is_active_and_wm_getobject_activates_it() {
    // Runs on a hidden desktop so nothing appears on screen.
    let result = std::thread::spawn(move || {
        let built_count = Rc::new(Cell::new(0u32));
        let actions_seen = Arc::new(Mutex::new(Vec::<AccessAction>::new()));
        let built_clone = built_count.clone();
        let actions_clone = actions_seen.clone();
        // SAFETY: hidden desktop for this worker thread only.
        unsafe {
            let name = windows::core::w!("yd-access-test");
            let desk = CreateDesktopW(name, None, None, DESKTOP_CONTROL_FLAGS(0), 0x1000_0000, None)
                .expect("create hidden desktop");
            SetThreadDesktop(desk).expect("set thread desktop");

            struct Probe {
                built: Rc<Cell<u32>>,
                actions: Arc<Mutex<Vec<AccessAction>>>,
                host: Host<Act>,
                ui: Interaction,
            }

            impl WindowHandler for Probe {
                fn event(&mut self, _cx: &mut WindowCx, _event: WindowEvent) {}
                fn draw(&mut self, canvas: &mut Canvas, _now: Instant) {
                    canvas.clear(Colors::DARK.background);
                }
                fn accessibility(&mut self) -> Option<Tree> {
                    self.built.set(self.built.get() + 1);
                    Some(build_tree("Probe", 1.0, &[&self.host], &self.ui))
                }
                fn access_action(&mut self, _cx: &mut WindowCx, action: AccessAction) {
                    if let Ok(mut list) = self.actions.lock() {
                        list.push(action);
                    }
                }
            }

            let toolkit = Rc::new(Toolkit::new().expect("toolkit"));
            let cx = BuildCx {
                window: Size { width: 400.0, height: 300.0 },
                scale: 1.0,
                colors: Colors::DARK,
                right_to_left: false,
                software: true,
                animations: false,
            };
            let mut host = Host::new();
            host.update(&SamplePage { slider: 0.5 }, &cx, Rect::new(0.0, 0.0, 400.0, 300.0), &mut FakeText);
            let mut options = WindowOptions::main("Probe");
            options.software = true;
            options.even_unseen = true;
            let probe = Probe { built: built_clone, actions: actions_clone, host, ui: Interaction::new() };
            let window = Window::new(toolkit, options, probe).expect("window");

            // Before any WM_GETOBJECT (including after ScaleChanged and Resized events in
            // Window::new): screen reader is NOT active and the tree was NEVER built.
            let before_listening = window.access_listening();
            let before_builds = built_count.get();

            // Non-client WM_GETOBJECT (e.g. OBJID_SYSMENU = -1) must NOT build the tree or activate.
            let hwnd = HWND(window.handle() as *mut core::ffi::c_void);
            let _ = SendMessageW(hwnd, WM_GETOBJECT, Some(WPARAM(0)), Some(LPARAM(-1)));
            let after_ignored_builds = built_count.get();

            // Simulate UI Automation querying WM_GETOBJECT (OBJID_CLIENT).
            let _ = SendMessageW(hwnd, WM_GETOBJECT, Some(WPARAM(0)), Some(LPARAM(OBJID_CLIENT.0 as isize)));
            let after_listening = window.access_listening();
            let after_builds = built_count.get();

            // Posting WM_ACCESS_ACTION wakes the window safely without panicking.
            let _ = PostMessageW(Some(hwnd), WM_ACCESS_ACTION, WPARAM(0), LPARAM(0));
            window.run_for(Duration::from_millis(30));

            let _ = CloseDesktop(desk);
            (before_listening, before_builds, after_ignored_builds, after_listening, after_builds)
        }
    })
    .join()
    .expect("thread");

    let (before_listening, before_builds, after_ignored_builds, after_listening, after_builds) = result;
    assert!(!before_listening, "access should not be active before WM_GETOBJECT");
    assert_eq!(before_builds, 0, "accessibility tree must NOT be built while no screen reader is active");
    assert_eq!(after_ignored_builds, 0, "non-client WM_GETOBJECT must not build the tree");
    assert!(after_listening, "WM_GETOBJECT(OBJID_CLIENT) must activate screen-reader listening");
    assert!(after_builds >= 1, "WM_GETOBJECT must build the initial accessibility tree");
    let _ = Action::Click;
}
