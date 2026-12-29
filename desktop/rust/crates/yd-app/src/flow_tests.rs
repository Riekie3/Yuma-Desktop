// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! The whole of [`App`] in a window on a desktop nobody sees, against the fixtures: what it sends
//! to the brain and what is left of its state. Draws in software, plays nothing.

use std::cell::{Cell, RefCell};
use std::panic::{AssertUnwindSafe, catch_unwind, resume_unwind};

use yd_ui::input::Mods;
use yd_ui::textbox::{Clipboard, EditCommand};

use super::*;

const FIXTURES: &str = concat!(env!("CARGO_MANIFEST_DIR"), "/../../fixtures");
const LONG: Duration = Duration::from_secs(5);

/// The brain of the fixtures, which keeps what it was told.
pub(super) struct Brain {
    fake: FakeBridge,
    sent: RefCell<Vec<Value>>,
    /// Takes messages but says nothing back.
    silent: Cell<bool>,
}

impl Brain {
    pub(super) fn send(&self, message: &ToBrain) {
        self.sent.borrow_mut().push(serde_json::to_value(message).unwrap());
        if !self.silent.get() {
            self.fake.send(message);
        }
    }

    pub(super) fn decode_songs(&self, sub: u32) {
        self.fake.decode_songs(sub);
    }

    pub(super) fn forget_sub(&self, sub: u32) {
        self.fake.forget_sub(sub);
    }

    pub(super) fn take(&self) -> Vec<FromBrain> {
        self.fake.take()
    }
}

struct Paper(String);

impl Clipboard for Paper {
    fn get(&mut self, _: isize) -> Option<String> {
        Some(self.0.clone())
    }

    fn set(&mut self, _: isize, text: &str) -> bool {
        self.0 = text.to_owned();
        true
    }
}

type Job = Box<dyn FnOnce(&mut Handler, &mut WindowCx)>;

/// The real handler, with a door for the tests: jobs run at the next wake.
struct Doors {
    handler: Handler,
    jobs: Rc<RefCell<Vec<Job>>>,
}

impl WindowHandler for Doors {
    fn event(&mut self, cx: &mut WindowCx, event: WindowEvent) {
        if event == WindowEvent::Wake {
            for job in self.jobs.take() {
                job(&mut self.handler, cx);
            }
        }
        self.handler.event(cx, event);
    }

    fn draw(&mut self, canvas: &mut Canvas, now: Instant) {
        self.handler.draw(canvas, now);
    }

    fn accessibility(&mut self) -> Option<AccessTree> {
        self.handler.accessibility()
    }

    fn access_action(&mut self, cx: &mut WindowCx, action: AccessAction) {
        self.handler.access_action(cx, action);
    }
}

struct Bench {
    window: Window,
    brain: Rc<Brain>,
    jobs: Rc<RefCell<Vec<Job>>>,
}

impl Bench {
    /// Does `what` on the program, then lets the window draw and take what the brain answers.
    fn with<R: 'static>(&self, what: impl FnOnce(&mut App, &mut WindowCx) -> R + 'static) -> R {
        let slot: Rc<RefCell<Option<std::thread::Result<R>>>> = Rc::default();
        let into = slot.clone();
        self.jobs.borrow_mut().push(Box::new(move |handler, cx| {
            // Caught here: a panic may not go through Windows, which calls this.
            let work = AssertUnwindSafe(|| what(&mut handler.0, cx));
            *into.borrow_mut() = Some(catch_unwind(work));
        }));
        self.window.waker().wake();
        let end = Instant::now() + LONG;
        while slot.borrow().is_none() {
            assert!(Instant::now() < end, "the window did not wake");
            self.window.run_for(Duration::from_millis(5));
        }
        // What came of it: a frame, and the answers of the fixtures.
        self.window.run_for(Duration::from_millis(40));
        slot.take().unwrap().unwrap_or_else(|panic| resume_unwind(panic))
    }

    fn act(&self, act: Act) {
        self.with(move |app, cx| app.run(cx, act));
    }

    fn input(&self, input: Input) {
        self.with(move |app, cx| app.input(cx, input));
    }

    fn key(&self, key: u16) {
        for down in [true, false] {
            self.input(Input::Key { key, down, repeat: false, mods: Mods::default() });
        }
    }

    fn topic(&self, sub: u32, value: Value) {
        self.with(move |app, cx| app.topic(cx, sub, value));
    }

    /// What the program sent since the last look.
    fn sent(&self) -> Vec<Value> {
        self.brain.sent.take()
    }

    fn sent_with(&self, name: &str) -> Vec<Value> {
        self.sent().into_iter().filter(|message| message.get(name).is_some()).collect()
    }
}

/// Never on the desktop of whoever sits here.
fn bench(test: impl FnOnce(&Bench) + Send + 'static) {
    yd_win::hidden::on_hidden_desktop("YumaRust-AppTest", move || on_this_desktop(test));
}

fn on_this_desktop(test: impl FnOnce(&Bench)) {
    let toolkit = Rc::new(Toolkit::new().unwrap());
    let texts = Texts::of("en-US");
    let mut ui = Interaction::new();
    ui.set_toolkit(toolkit.clone());
    ui.set_clipboard(Box::new(Paper("SID=made-up".into())));
    let waker: Arc<OnceLock<Waker>> = Arc::default();
    let wake = {
        let waker = waker.clone();
        move || {
            if let Some(waker) = waker.get() {
                waker.wake();
            }
        }
    };
    let brain = Rc::new(Brain {
        fake: FakeBridge::new(FIXTURES, Box::new(wake.clone())),
        sent: RefCell::default(),
        silent: Cell::new(false),
    });
    let args = Args { software: true, even_unseen: true, steps: vec!["wait:9999".into()], ..Args::default() };
    let (_launch, launched) = channel();
    let data =
        std::env::temp_dir().join("yuma-rust-flow-tests").join(format!("{:?}", std::thread::current().id()));
    fs::create_dir_all(&data).unwrap();
    let state = State::new(texts, Colors::DARK);
    let mut app = App::new(toolkit.clone(), state, ui, launched, wake, data, None, &args, Instant::now());
    app.link = Link::Test(brain.clone());
    app.start_watching();
    app.watch_page();

    let jobs: Rc<RefCell<Vec<Job>>> = Rc::default();
    let mut options = WindowOptions::main("Yuma Desktop (test)");
    options.software = true;
    options.even_unseen = true;
    options.ends_the_program = false;
    let window = Window::new(toolkit, options, Doors { handler: Handler(app), jobs: jobs.clone() }).unwrap();
    let _ = waker.set(window.waker());
    window.show();
    let bench = Bench { window, brain, jobs };
    bench.with(|_, _| ());
    assert!(bench.with(|app, _| app.ready), "the brain of the fixtures is ready");
    bench.sent();
    test(&bench);
}

fn page_sub(app: &App) -> Option<u32> {
    app.page_sub.as_ref().map(|(sub, ..)| *sub)
}

#[test]
fn pasting_with_the_mouse_reaches_the_program() {
    bench(|b| {
        b.act(Act::OpenPasteCookie { service: "youtube".into() });
        b.with(|app, _| assert!(app.ui.focus_box(&mut areas(&mut app.hosts), DIALOG_COOKIE_INPUT)));
        b.act(Act::EditBox(EditCommand::Paste));
        b.with(|app, _| match &app.state.dialog {
            Some((_, DialogState::PasteCookie { cookie, .. })) => assert_eq!(cookie, "SID=made-up"),
            other => panic!("{other:?}"),
        });
    });
}

#[test]
fn a_page_that_learns_its_title_is_not_loaded_again() {
    bench(|b| {
        b.act(Act::Go(Page::Album { id: "MPREb_1".into(), title: String::new() }));
        let (sub, title) = b.with(|app, _| (page_sub(app), app.state.page.title(&app.state.texts)));
        assert!(!title.is_empty(), "the fixture gives the page its title");
        b.sent();
        // Any change of a setting looks at the watched page again.
        b.act(Act::SetSettingBool { key: "dynamicTheme".into(), value: true });
        b.with(move |app, _| {
            assert_eq!(page_sub(app), sub);
            assert!(app.state.album.is_some());
        });
        assert_eq!(b.sent_with("watch"), Vec::<Value>::new());
        // Nor is it a second page to go back from.
        b.act(Act::Go(Page::Album { id: "MPREb_1".into(), title: "Another spelling".into() }));
        b.with(|app, _| assert_eq!(app.back.len(), 1));
    });
}

#[test]
fn a_window_that_comes_back_still_shows_its_page() {
    bench(|b| {
        b.act(Act::Go(Page::Album { id: "MPREb_1".into(), title: String::new() }));
        b.brain.silent.set(true);
        b.with(|app, cx| {
            app.visible = false;
            app.watch_page();
            app.visible = true;
            app.watch_page();
            cx.invalidate();
        });
        b.with(|app, _| assert!(app.state.album.is_some(), "until the brain has said it again"));
    });
}

/// Everything closed again: the keyboard may go everywhere.
fn assert_free(b: &Bench) {
    b.with(|app, _| {
        assert!(!app.state.overlays.has_modal());
        assert!(app.state.dialog.is_none());
        assert_eq!(app.ui.focus_trapped(), None);
    });
}

#[test]
fn a_dialog_over_another_leaves_the_keyboard_free() {
    bench(|b| {
        let song = b.with(|app, _| app.state.track().cloned()).expect("a song");
        b.act(Act::OpenAddToPlaylist(vec![song.clone()]));
        // A sign-in that fails says so whatever is open.
        b.with(|app, _| app.open_dialog(DialogState::Alert { title: "No".into(), text: "No".into() }));
        b.act(Act::DismissDialog);
        assert_free(b);
        b.act(Act::OpenSpeedMenu);
        b.act(Act::OpenAddToPlaylist(vec![song]));
        b.act(Act::DismissDialog);
        assert_free(b);
        b.act(Act::OpenSpeedMenu);
        b.act(Act::OpenSleepMenu);
        b.key(key::ESCAPE);
        assert_free(b);
    });
}

#[test]
fn escape_ends_the_playlist_copy_like_its_button() {
    bench(|b| {
        let open = || Act::OpenPlaylistCopy { playlist_id: "p".into(), name: "n".into(), picture: None };
        b.act(open());
        assert!(b.with(|app, _| app.playlist_copy_sub.is_some()));
        b.sent();
        b.key(key::ESCAPE);
        assert_free(b);
        assert!(b.with(|app, _| app.playlist_copy_sub.is_none() && app.state.playlist_copy.is_none()));
        let escaped = b.sent();
        b.act(open());
        b.sent();
        b.act(Act::CopyDismissAndClose);
        let names = |sent: Vec<Value>| -> Vec<String> {
            sent.iter().filter_map(|m| m["do"].as_str().map(str::to_owned)).collect()
        };
        assert_eq!(names(escaped), names(b.sent()));
    });
}

#[test]
fn the_back_button_of_the_mouse_leaves_the_page_under_a_dialog() {
    bench(|b| {
        b.act(Act::Go(Page::Stats));
        b.act(Act::OpenLicence);
        let at = Point { x: 5.0, y: 5.0 };
        b.input(Input::Down { button: Button::Back, at, double: false });
        b.with(|app, _| assert_eq!(app.state.page, Page::Stats));
        b.key(key::ESCAPE);
        assert_free(b);
        b.act(Act::OpenSpeedMenu);
        b.input(Input::Down { button: Button::Back, at, double: false });
        b.with(|app, _| assert_eq!(app.state.page, Page::Stats));
        b.key(key::ESCAPE);
        assert_free(b);
        b.input(Input::Down { button: Button::Back, at, double: false });
        b.with(|app, _| assert_eq!(app.state.page, Page::Home));
    });
}

#[test]
fn every_failed_sign_in_says_so() {
    bench(|b| {
        let state = |state: &str| json!({ "state": state, "service": "youtube", "problem": null, "doneBytes": 0, "totalBytes": 0 });
        let failed = || json!({ "state": "failed", "service": "youtube", "problem": "NO_LOGIN_COOKIE", "doneBytes": 0, "totalBytes": 0 });
        b.act(Act::DismissDialog);
        for _ in 0..2 {
            b.topic(SIGNIN, state("finishing"));
            b.topic(SIGNIN, failed());
            b.with(|app, _| assert!(matches!(app.state.dialog, Some((_, DialogState::Alert { .. })))));
            b.act(Act::DismissDialog);
        }
        // The same words again, the steps between them joined: a pasted cookie refused twice.
        b.act(Act::OpenPasteCookie { service: "youtube".into() });
        b.with(|app, _| {
            if let Some((_, DialogState::PasteCookie { cookie, .. })) = &mut app.state.dialog {
                *cookie = "SID=made-up".into();
            }
        });
        b.act(Act::SubmitPasteCookie);
        b.topic(SIGNIN, failed());
        b.with(|app, _| assert!(matches!(app.state.dialog, Some((_, DialogState::Alert { .. })))));
    });
}

#[test]
fn turning_the_wheel_over_the_lyrics_stops_the_following() {
    bench(|b| {
        b.act(Act::OpenFullPlayer);
        b.with(|app, cx| {
            let id = app.state.track().expect("a song").id.clone();
            let line = |n: i64| {
                json!({ "time": n * 2000, "text": format!("Invented line {n}"), "duration": 2000,
                    "instrumental": false, "agent": null, "words": null, "translation": null, "romanized": null })
            };
            let lines: Vec<Value> = (0..80).map(line).collect();
            let sub = app.lyrics_sub.as_ref().expect("lyrics are watched").0;
            let found = json!({ "id": id, "state": "found", "synced": true, "translating": "off", "lines": lines });
            app.topic(cx, sub, found);
        });
        let middle = b.with(|app, _| {
            assert_eq!(app.state.lyrics.as_ref().map(|l| l.lines.len()), Some(80));
            let id = app.hosts[shell::FULL_PLAYER].find(LYRICS_LIST_KEY).expect("the list of lines");
            let list = app.hosts[shell::FULL_PLAYER].placed().unwrap().find(id).unwrap().rect;
            Point { x: list.x + list.width / 2.0, y: list.y + list.height / 2.0 }
        });
        b.input(Input::Move(middle));
        assert!(b.with(|app, _| app.state.lyrics_following), "moving the mouse is not scrolling");
        b.input(Input::Wheel { at: middle, x: 0.0, y: 3.0 });
        b.window.run_for(Duration::from_millis(500));
        assert!(!b.with(|app, _| app.state.lyrics_following));
    });
}

#[test]
fn the_network_form_is_saved_in_one_message() {
    bench(|b| {
        b.act(Act::Go(Page::Settings));
        b.act(Act::SelectSettingsPage(SettingsPage::Network));
        b.with(|app, _| {
            let form = &mut app.state.settings_ui.network;
            form.typed.host = " proxy.invalid ".into();
            form.typed.port = "8080".into();
        });
        b.act(Act::NetworkToggleProxy(true));
        b.sent();
        b.act(Act::NetworkApply);
        let sent = b.sent();
        assert_eq!(sent.len(), 1, "a proxy half saved is a proxy half used");
        assert_eq!(sent[0]["values"]["proxyHost"], json!("proxy.invalid"));
        assert_eq!(sent[0]["values"]["proxyPort"], json!(8080));
        assert_eq!(sent[0]["values"]["proxyEnabled"], json!(true));
    });
}

/// A screen reader presses what it names, not what happens to lie at that place: here a card of Home
/// that is scrolled out of the window.
#[test]
fn a_screen_reader_presses_the_control_itself() {
    bench(|b| {
        let action = b.with(|app, _| {
            let tree = build_tree("t", 1.0, &app.hosts.iter().collect::<Vec<_>>(), &app.ui);
            let below = |bounds: Rect| bounds.y > app.window.height;
            let card = tree.nodes.iter().find(|node| {
                let act =
                    tree.target_of(node.id).and_then(|at| app.ui.click_of(&mut areas(&mut app.hosts), at));
                below(node.bounds) && matches!(act, Some(Act::Go(_)))
            });
            let node_id = card.expect("a card below the window").id;
            app.last_access = Some(tree.clone());
            AccessAction { node_id, action: AkAction::Click, value: None }
        });
        assert_eq!(b.with(|app, _| app.back.len()), 0);
        b.with(move |app, cx| app.asked_by_reader(cx, &action));
        assert_eq!(b.with(|app, _| app.back.len()), 1, "the card's page is open");
    });
}
