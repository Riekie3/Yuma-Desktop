// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! The window, on a desktop that is never shown: nothing appears on the screen.

use std::cell::RefCell;
use std::rc::Rc;
use std::sync::{Arc, Mutex, MutexGuard};
use std::time::{Duration, Instant};

use windows::Win32::Foundation::{HWND, LPARAM, POINT, RECT, WPARAM};
use windows::Win32::Graphics::Gdi::{
    ClientToScreen, GetMonitorInfoW, MONITOR_DEFAULTTONEAREST, MONITORINFO, MonitorFromWindow,
};
use windows::Win32::System::ProcessStatus::{
    GetProcessMemoryInfo, PROCESS_MEMORY_COUNTERS, PROCESS_MEMORY_COUNTERS_EX,
};
use windows::Win32::System::StationsAndDesktops::{
    CloseDesktop, CreateDesktopW, DESKTOP_CONTROL_FLAGS, SetThreadDesktop,
};
use windows::Win32::System::Threading::{GR_GDIOBJECTS, GR_USEROBJECTS, GetCurrentProcess, GetGuiResources};
use windows::Win32::UI::HiDpi::{DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2, SetProcessDpiAwarenessContext};
use windows::Win32::UI::Input::Ime::{ImmGetContext, ImmReleaseContext};
use windows::Win32::UI::Input::KeyboardAndMouse::{ReleaseCapture, SetKeyboardState, VK_CONTROL};
use windows::Win32::UI::WindowsAndMessaging::*;

use yd_ui::area::{Area, BuildCx, Host};
use yd_ui::canvas::Canvas;
use yd_ui::geometry::{Point, Rect, Size};
use yd_ui::glass::Glass;
use yd_ui::input::{Button, Input, Mods};
use yd_ui::interact::Interaction;
use yd_ui::node::{CoverSpec, Kind, Node};
use yd_ui::paint::{Live, covers_on_screen, paint_live};
use yd_ui::pictures::{BUDGET, Out, Pictures};
use yd_ui::text::Measurer;
use yd_ui::theme::{Color, Colors, text};
use yd_ui::toolkit::Toolkit;
use yd_ui::window::{Waker, Window, WindowCx, WindowEvent, WindowHandler, WindowOptions};

const BACKGROUND: Color = Color { r: 0.0, g: 0.0, b: 0.0, a: 1.0 };
const RED: Color = Color { r: 1.0, g: 0.0, b: 0.0, a: 1.0 };
const BLUE: Color = Color { r: 0.0, g: 0.0, b: 1.0, a: 1.0 };
const LEFT: Rect = Rect { x: 10.0, y: 50.0, width: 20.0, height: 20.0 };
const RIGHT: Rect = Rect { x: 100.0, y: 50.0, width: 20.0, height: 20.0 };

#[derive(Clone, Copy, Debug, PartialEq)]
enum Do {
    Nothing,
    Redraw,
    RedrawPart(Rect),
    Maximise,
    Minimise,
    Close,
    Timer,
    Move,
    Caret(Option<Point>),
}

#[derive(Default)]
struct Log {
    events: Vec<WindowEvent>,
    /// What to do at the next wake.
    next: Vec<Do>,
    left: Option<Color>,
    right: Option<Color>,
    moving_frames: u32,
    drawn_size: Size,
}

struct Page(Rc<RefCell<Log>>);

impl WindowHandler for Page {
    fn event(&mut self, cx: &mut WindowCx, event: WindowEvent) {
        let mut log = self.0.borrow_mut();
        log.events.push(event);
        match event {
            WindowEvent::Resized(size) => {
                let strip = Rect::new(0.0, 0.0, size.width, 40.0);
                cx.set_drag_areas(&[strip], &[Rect::new(size.width - 80.0, 0.0, 60.0, 40.0)]);
            }
            WindowEvent::Wake => {
                for what in std::mem::take(&mut log.next) {
                    match what {
                        Do::Nothing => {}
                        Do::Redraw => cx.invalidate(),
                        Do::RedrawPart(rect) => cx.invalidate_rect(rect),
                        Do::Maximise => cx.toggle_maximise(),
                        Do::Minimise => cx.minimise(),
                        Do::Close => cx.close(),
                        Do::Timer => cx.set_timer(7, Duration::from_millis(20)),
                        Do::Move => cx.invalidate(),
                        Do::Caret(at) => cx.set_caret(at),
                    }
                }
            }
            WindowEvent::Timer(7) => cx.kill_timer(7),
            _ => {}
        }
    }

    fn draw(&mut self, canvas: &mut Canvas, _now: Instant) {
        let mut log = self.0.borrow_mut();
        log.drawn_size = canvas.size();
        canvas.clear(BACKGROUND);
        canvas.fill_rect(LEFT, log.left.unwrap_or(RED));
        canvas.fill_rect(RIGHT, log.right.unwrap_or(RED));
        canvas.text(
            "Yuma Desktop",
            Rect::new(10.0, 100.0, 300.0, 40.0),
            &text::TITLE_LARGE,
            Color::argb(0xFFFF_FFFF),
        );
        if log.moving_frames > 0 {
            log.moving_frames -= 1;
            canvas.keep_moving();
        }
    }
}

/// One window test at a time: they count what the whole process holds.
fn lock() -> MutexGuard<'static, ()> {
    static LOCK: Mutex<()> = Mutex::new(());
    LOCK.lock().unwrap_or_else(std::sync::PoisonError::into_inner)
}

/// Runs `test` on a desktop of its own that is never shown, so windows come and go unseen.
/// From TaskIsland's window tests.
fn on_hidden_desktop(test: impl FnOnce() + Send + 'static) {
    let _guard = lock();
    // SAFETY: as the program's manifest says; fails harmlessly the second time.
    let _ = unsafe { SetProcessDpiAwarenessContext(DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2) };
    let thread = std::thread::spawn(move || {
        // SAFETY: a new desktop object; the thread has no windows yet, so it may move there.
        let desktop = unsafe {
            CreateDesktopW(
                windows::core::w!("YumaRust-Test"),
                None,
                None,
                DESKTOP_CONTROL_FLAGS(0),
                0x1000_0000,
                None,
            )
        }
        .expect("desktop");
        // SAFETY: `desktop` was just created.
        unsafe { SetThreadDesktop(desktop) }.expect("move the thread");
        test();
        // SAFETY: pairs with CreateDesktopW; the windows are gone with the test.
        let _ = unsafe { CloseDesktop(desktop) };
    });
    thread.join().expect("the test on the hidden desktop");
}

fn open(software: bool, ends_the_program: bool) -> (Window, Rc<RefCell<Log>>) {
    let log = Rc::new(RefCell::new(Log::default()));
    let toolkit = Rc::new(Toolkit::new().unwrap());
    let mut options = WindowOptions::main("Yuma Desktop (test)");
    options.software = software;
    options.ends_the_program = ends_the_program;
    options.even_unseen = true;
    let window = Window::new(toolkit, options, Page(log.clone())).unwrap();
    window.show();
    window.run_for(Duration::from_millis(300));
    (window, log)
}

/// Does `what` through a wake from another thread, then lets the window work.
fn ask(window: &Window, log: &Rc<RefCell<Log>>, what: Do) {
    log.borrow_mut().next.push(what);
    let waker = window.waker();
    std::thread::spawn(move || waker.wake()).join().unwrap();
    window.run_for(Duration::from_millis(400));
}

fn hwnd(window: &Window) -> HWND {
    HWND(window.handle() as *mut _)
}

fn client_pixels(window: &Window) -> (u32, u32) {
    let mut rect = RECT::default();
    // SAFETY: a valid out pointer.
    unsafe { GetClientRect(hwnd(window), &mut rect) }.unwrap();
    (rect.right as u32, rect.bottom as u32)
}

/// The window's and the client area's rectangle on the screen.
fn places(window: &Window) -> (RECT, RECT) {
    let mut outer = RECT::default();
    let mut origin = POINT::default();
    // SAFETY: valid out pointers.
    unsafe {
        GetWindowRect(hwnd(window), &mut outer).unwrap();
        ClientToScreen(hwnd(window), &mut origin).unwrap();
    }
    let (width, height) = client_pixels(window);
    let client = RECT {
        left: origin.x,
        top: origin.y,
        right: origin.x + width as i32,
        bottom: origin.y + height as i32,
    };
    (outer, client)
}

/// GDI handles, user handles and private bytes of this process.
fn held() -> (u32, u32, usize) {
    let mut memory = PROCESS_MEMORY_COUNTERS_EX::default();
    // SAFETY: the pseudo handle of this process; the structure says its own size.
    unsafe {
        let process = GetCurrentProcess();
        GetProcessMemoryInfo(
            process,
            (&raw mut memory).cast::<PROCESS_MEMORY_COUNTERS>(),
            size_of::<PROCESS_MEMORY_COUNTERS_EX>() as u32,
        )
        .unwrap();
        (
            GetGuiResources(process, GR_GDIOBJECTS),
            GetGuiResources(process, GR_USEROBJECTS),
            memory.PrivateUsage,
        )
    }
}

#[test]
fn three_hundred_changes_of_size_hold_on_to_nothing() {
    on_hidden_desktop(|| {
        for software in [false, true] {
            let (window, log) = open(software, false);
            let resize = |i: i32| {
                // SAFETY: our own window.
                unsafe {
                    SetWindowPos(
                        hwnd(&window),
                        None,
                        0,
                        0,
                        1100 + (i * 7) % 400,
                        700 + (i * 5) % 250,
                        SWP_NOMOVE | SWP_NOZORDER | SWP_NOACTIVATE,
                    )
                }
                .unwrap();
                window.run_for(Duration::ZERO);
            };
            (0..40).for_each(resize);
            let (before, frames) = (held(), window.frames());
            (40..340).for_each(resize);
            let (after, drawn) = (held(), window.frames() - frames);
            println!(
                "software={software}: GDI {} -> {}, user {} -> {}, private {} -> {} KB, {drawn} frames",
                before.0,
                after.0,
                before.1,
                after.1,
                before.2 / 1024,
                after.2 / 1024
            );
            assert!(drawn >= 300, "drawn at once at every size: {drawn}");
            assert!(after.0 <= before.0 + 4, "GDI handles");
            assert!(after.1 <= before.1 + 4, "user handles");
            assert!(after.2 <= before.2 + 16 * 1024 * 1024, "private memory");
            // Nothing is stretched: the buffers are as big as the window's inside.
            let picture = window.snapshot().unwrap();
            assert_eq!((picture.width, picture.height), client_pixels(&window));
            assert_eq!(log.borrow().events.iter().filter(|e| **e == WindowEvent::DeviceLost).count(), 0);
        }
    });
}

#[test]
fn a_lost_device_gives_the_same_picture_again() {
    on_hidden_desktop(|| {
        for software in [false, true] {
            let (window, log) = open(software, false);
            let before = window.snapshot().unwrap();
            assert!(before.pixel(before.width / 2, before.height / 2) == BACKGROUND);
            for _ in 0..3 {
                window.lose_device();
                assert!(window.shown().is_none(), "everything of the device is gone");
                window.run_for(Duration::from_millis(100));
                let shown = window.shown().unwrap();
                assert!(shown == before, "software={software}: a different picture after the loss");
            }
            let lost = log.borrow().events.iter().filter(|e| **e == WindowEvent::DeviceLost).count();
            assert_eq!(lost, 3);
        }
    });
}

#[test]
fn sharp_at_every_scale() {
    on_hidden_desktop(|| {
        let (window, log) = open(false, false);
        for percent in [100u32, 150, 200, 100] {
            let dpi = 96 * percent / 100;
            let scale = percent as f32 / 100.0;
            let suggested =
                RECT { left: 0, top: 0, right: (1200.0 * scale) as i32, bottom: (780.0 * scale) as i32 };
            // SAFETY: what Windows sends when the window reaches a screen with another scale.
            unsafe {
                SendMessageW(
                    hwnd(&window),
                    WM_DPICHANGED,
                    Some(WPARAM((dpi | dpi << 16) as usize)),
                    Some(LPARAM(&raw const suggested as isize)),
                );
            }
            window.run_for(Duration::from_millis(200));
            assert!(log.borrow().events.contains(&WindowEvent::ScaleChanged(scale)));
            let picture = window.shown().unwrap();
            assert_eq!((picture.width, picture.height), client_pixels(&window), "{percent}%");
            // One pixel of the buffer is one pixel of the screen, so the canvas is that much
            // smaller in DIP.
            let drawn = log.borrow().drawn_size;
            assert!((drawn.width * scale - picture.width as f32).abs() < 0.5, "{percent}%");
            // The square has hard edges, exactly where the scale puts them.
            let (x0, y0) = ((10.0 * scale) as u32, (50.0 * scale) as u32);
            let (x1, y1) = ((30.0 * scale) as u32, (70.0 * scale) as u32);
            for (x, y, inside) in [
                (x0, y0, true),
                (x1 - 1, y1 - 1, true),
                (x0 - 1, y0, false),
                (x0, y0 - 1, false),
                (x1, y0, false),
                (x0, y1, false),
            ] {
                let expected = if inside { RED } else { BACKGROUND };
                assert!(picture.pixel(x, y) == expected, "{percent}%: pixel {x},{y}");
            }
        }
    });
}

#[test]
fn nothing_is_drawn_while_nothing_happens() {
    on_hidden_desktop(|| {
        let (window, log) = open(false, false);
        window.run_for(Duration::from_secs(1));
        let frames = window.frames();
        assert!(frames >= 1);
        window.run_for(Duration::from_secs(10));
        assert_eq!(window.frames(), frames, "frames in ten quiet seconds");

        // A wake that changes nothing draws nothing; one that asks for a redraw draws once.
        ask(&window, &log, Do::Nothing);
        assert_eq!(window.frames(), frames);
        ask(&window, &log, Do::Redraw);
        assert_eq!(window.frames(), frames + 1);

        // Something moving is drawn until it stops.
        log.borrow_mut().moving_frames = 5;
        ask(&window, &log, Do::Move);
        window.run_for(Duration::from_millis(500));
        assert_eq!(window.frames(), frames + 1 + 6);
    });
}

#[test]
fn a_part_drawn_again_is_right_in_both_buffers() {
    on_hidden_desktop(|| {
        let (window, log) = open(false, false);
        let colors = |window: &Window| {
            let picture = window.shown().unwrap();
            let scale = window.scale();
            let at =
                |rect: Rect| picture.pixel(((rect.x + 5.0) * scale) as u32, ((rect.y + 5.0) * scale) as u32);
            (at(LEFT) == BLUE, at(RIGHT) == BLUE)
        };
        ask(&window, &log, Do::Redraw);
        ask(&window, &log, Do::Redraw);
        assert_eq!(colors(&window), (false, false));
        log.borrow_mut().left = Some(BLUE);
        ask(&window, &log, Do::RedrawPart(LEFT));
        assert_eq!(colors(&window), (true, false));
        // The other buffer still has the old left square: the next part must bring it along.
        log.borrow_mut().right = Some(BLUE);
        ask(&window, &log, Do::RedrawPart(RIGHT));
        assert_eq!(colors(&window), (true, true));
        // Outside the part nothing is drawn, whatever the drawing code does.
        log.borrow_mut().left = Some(RED);
        ask(&window, &log, Do::RedrawPart(RIGHT));
        assert_eq!(colors(&window), (true, true));
    });
}

#[test]
fn the_frame_is_ours_and_windows_still_knows_its_parts() {
    on_hidden_desktop(|| {
        let (window, log) = open(false, false);
        let (outer, client) = places(&window);
        assert_eq!(client.top, outer.top, "no title bar");
        assert!(client.left > outer.left && client.right < outer.right && client.bottom < outer.bottom);
        // SAFETY: our own window.
        let style = unsafe { GetWindowLongW(hwnd(&window), GWL_STYLE) } as u32;
        assert_eq!(
            style & (WS_THICKFRAME | WS_MAXIMIZEBOX | WS_MINIMIZEBOX).0,
            (WS_THICKFRAME | WS_MAXIMIZEBOX | WS_MINIMIZEBOX).0
        );

        let (scale, width) = (window.scale(), window.size().width);
        let part = |x: f32, y: f32| window.part_at(Point { x, y });
        assert_eq!(part(300.0, 2.0), HTTOP);
        assert_eq!(part(1.0, 1.0), HTTOPLEFT);
        assert_eq!(part(width - 1.0, 1.0), HTTOPRIGHT);
        assert_eq!(part(300.0, 20.0), HTCAPTION);
        assert_eq!(part(width - 50.0, 20.0), HTCLIENT, "a button in the strip");
        assert_eq!(part(300.0, 200.0), HTCLIENT);
        assert_eq!(part(-3.0 / scale, 200.0), HTLEFT);
        assert_eq!(part(width + 3.0 / scale, 200.0), HTRIGHT);

        // Smallest size.
        // SAFETY: our own window.
        unsafe { SetWindowPos(hwnd(&window), None, 0, 0, 200, 100, SWP_NOMOVE | SWP_NOZORDER) }.unwrap();
        let (outer, _) = places(&window);
        assert_eq!(
            ((outer.right - outer.left) as f32, (outer.bottom - outer.top) as f32),
            ((900.0 * scale).round(), (600.0 * scale).round())
        );

        // Maximised, the inside is exactly the screen without the taskbar.
        ask(&window, &log, Do::Maximise);
        let (_, client) = places(&window);
        let mut screen = MONITORINFO { cbSize: size_of::<MONITORINFO>() as u32, ..Default::default() };
        // SAFETY: the structure says its own size.
        unsafe {
            let monitor = MonitorFromWindow(hwnd(&window), MONITOR_DEFAULTTONEAREST);
            GetMonitorInfoW(monitor, &mut screen).unwrap();
        }
        let hidden = yd_win::monitors::hidden_taskbar_sides(hwnd(&window)).map(i32::from);
        let work = screen.rcWork;
        println!("maximised: inside {client:?}, work area {work:?}, hidden taskbar {hidden:?}");
        assert_eq!(client.top, work.top + hidden[1]);
        assert_eq!(client.left, work.left + hidden[0]);
        assert_eq!(client.right, work.right - hidden[2]);
        assert_eq!(client.bottom, work.bottom - hidden[3]);
        assert_ne!(part(300.0, 2.0), HTTOP, "a maximised window is not resized at the top");
        assert_eq!(part(300.0, 2.0), HTCAPTION);
        ask(&window, &log, Do::Maximise);
        // SAFETY: our own window.
        assert!(!unsafe { IsZoomed(hwnd(&window)) }.as_bool());

        // Minimised, nothing is drawn.
        ask(&window, &log, Do::Minimise);
        assert!(log.borrow().events.contains(&WindowEvent::Visible(false)));
        let frames = window.frames();
        ask(&window, &log, Do::Redraw);
        assert_eq!(window.frames(), frames);
        // SAFETY: our own window.
        let _ = unsafe { ShowWindow(hwnd(&window), SW_RESTORE) };
        window.run_for(Duration::from_millis(300));
        assert!(log.borrow().events.contains(&WindowEvent::Visible(true)));
        assert!(window.frames() > frames);
    });
}

#[test]
fn sleep_screens_and_the_end_of_the_session_are_heard() {
    on_hidden_desktop(|| {
        let (window, log) = open(false, false);
        let send = |message: u32, wparam: usize| {
            // SAFETY: our own window, on this thread; none of these messages carries a pointer.
            unsafe { SendMessageW(hwnd(&window), message, Some(WPARAM(wparam)), Some(LPARAM(0))).0 }
        };
        let heard =
            |wanted: WindowEvent| log.borrow().events.iter().filter(|event| **event == wanted).count();
        window.run_for(Duration::from_millis(100));

        // Going to sleep, woken by nobody (18), and then the person coming back (7): once.
        for part in [4, 18, 7] {
            send(WM_POWERBROADCAST, part);
        }
        assert_eq!(heard(WindowEvent::Resumed), 1);

        // Another screen, or remote desktop: drawn again, though nothing else changed.
        let drawn = window.frames();
        send(WM_DISPLAYCHANGE, 32);
        window.run_for(Duration::from_millis(100));
        assert!(window.frames() > drawn);

        // A contrast theme is switched on: heard as any other setting.
        send(WM_SETTINGCHANGE, 0x43);
        assert_eq!(heard(WindowEvent::SettingsChanged), 1);

        // Windows asks whether it may sign out, then does not after all.
        assert_eq!(send(WM_QUERYENDSESSION, 0), 1);
        send(WM_ENDSESSION, 0);
        assert_eq!(heard(WindowEvent::Closing), 0);
        // SAFETY: a plain question about our own window.
        assert!(unsafe { IsWindow(Some(hwnd(&window))) }.as_bool());
        // It does.
        send(WM_ENDSESSION, 1);
        assert_eq!(heard(WindowEvent::Closing), 1);
        // SAFETY: as above.
        assert!(!unsafe { IsWindow(Some(hwnd(&window))) }.as_bool());
    });
}

#[test]
fn alt_f4_closes_the_window() {
    on_hidden_desktop(|| {
        let (window, log) = open(false, false);
        window.run_for(Duration::from_millis(100));
        // F4 with Alt held: bit 29 of the last number says so.
        // SAFETY: our own window; no pointer in the message.
        unsafe { PostMessageW(Some(hwnd(&window)), WM_SYSKEYDOWN, WPARAM(0x73), LPARAM(0x203E_0001)) }
            .unwrap();
        window.run_for(Duration::from_millis(100));
        assert!(log.borrow().events.contains(&WindowEvent::Closing));
    });
}

#[test]
fn wakes_timers_and_closing_reach_the_handler() {
    on_hidden_desktop(|| {
        let (window, log) = open(false, true);
        let waker = window.waker();
        std::thread::spawn(move || (0..1000).for_each(|_| waker.wake())).join().unwrap();
        window.run_for(Duration::from_millis(300));
        let wakes = log.borrow().events.iter().filter(|e| **e == WindowEvent::Wake).count();
        assert_eq!(wakes, 1, "one message on its way at a time");

        ask(&window, &log, Do::Timer);
        let timers = log.borrow().events.iter().filter(|e| **e == WindowEvent::Timer(7)).count();
        assert_eq!(timers, 1);

        log.borrow_mut().next.push(Do::Close);
        window.waker().wake();
        let started = Instant::now();
        // Ends by itself once the window is closed.
        window.run_for(Duration::from_secs(30));
        assert!(started.elapsed() < Duration::from_secs(5));
        assert_eq!(log.borrow().events.last(), Some(&WindowEvent::Closing));
        // A wake after the end does no harm.
        window.waker().wake();
    });
}

#[test]
fn typed_letters_arrive_whole_and_the_input_method_is_on_only_with_a_caret() {
    on_hidden_desktop(|| {
        let (window, log) = open(false, false);
        log.borrow_mut().events.clear();
        // A letter, an emoji in its two halves, Backspace and Ctrl+A (which are keys, not letters).
        for unit in [0x61, 0xD83D, 0xDE00, 0x8, 0x1, 0x4E2D] {
            // SAFETY: our own window, on this thread: the procedure runs at once.
            unsafe { SendMessageW(hwnd(&window), WM_CHAR, Some(WPARAM(unit)), Some(LPARAM(0))) };
        }
        let letters: Vec<char> = log
            .borrow()
            .events
            .iter()
            .filter_map(|event| match event {
                WindowEvent::Input(Input::Char(letter)) => Some(*letter),
                _ => None,
            })
            .collect();
        assert_eq!(letters, ['a', '😀', '中']);

        // The window's input method, by the number Windows gives it; 0 when it has none.
        let input_method = || {
            // SAFETY: asks about our own window and gives the context back.
            unsafe {
                let context = ImmGetContext(hwnd(&window));
                if !context.is_invalid() {
                    let _ = ImmReleaseContext(hwnd(&window), context);
                }
                context.0 as isize
            }
        };
        let own = input_method();
        assert_ne!(own, 0);
        // Twice: off and on again has to work every time a box gets the keyboard.
        for _ in 0..2 {
            ask(&window, &log, Do::Caret(None));
            assert_eq!(input_method(), 0, "letters would start a composition with no text box");
            ask(&window, &log, Do::Caret(Some(Point { x: 40.0, y: 60.0 })));
            assert_eq!(input_method(), own);
        }
        ask(&window, &log, Do::Caret(None));
        assert_eq!(input_method(), 0);
    });
}

#[test]
fn nothing_is_drawn_while_the_window_cannot_be_seen() {
    on_hidden_desktop(|| {
        // As in the program: Windows says "covered" about every frame on this desktop.
        let log = Rc::new(RefCell::new(Log::default()));
        let toolkit = Rc::new(Toolkit::new().unwrap());
        let mut options = WindowOptions::main("Yuma Desktop (test)");
        options.ends_the_program = false;
        let window = Window::new(toolkit, options, Page(log.clone())).unwrap();
        window.show();
        window.run_for(Duration::from_millis(500));
        let frames = window.frames();
        log.borrow_mut().moving_frames = 100;
        ask(&window, &log, Do::Redraw);
        window.run_for(Duration::from_millis(2500));
        assert_eq!(window.frames(), frames, "covered: not one frame more");
    });
}

const COVERS: usize = 1000;
const IN_A_ROW: usize = 3;
const SIDE: f32 = 200.0;

/// A thousand covers, each with an address of its own.
struct Covers;

impl Area for Covers {
    type Action = ();

    fn build(&self, _: &BuildCx) -> Node<()> {
        let cover = |i: usize| {
            let url = Some(format!("cover {i}").into());
            let spec = CoverSpec { url, background: BACKGROUND, icon: RED };
            Node::new(Kind::Cover(spec)).size(SIDE, SIDE)
        };
        let rows = (0..COVERS.div_ceil(IN_A_ROW))
            .map(|row| Node::row((row * IN_A_ROW..COVERS.min((row + 1) * IN_A_ROW)).map(cover).collect()))
            .collect();
        Node::scroll(rows).key("shelf").fill_width().fill_height()
    }
}

struct Shelf {
    toolkit: Rc<Toolkit>,
    host: Host<()>,
    pictures: Pictures,
    offset: Rc<RefCell<f32>>,
    /// The most bytes of pictures seen, and whether everything on screen is there.
    held: Rc<RefCell<(usize, bool)>>,
}

impl WindowHandler for Shelf {
    fn event(&mut self, cx: &mut WindowCx, event: WindowEvent) {
        match event {
            WindowEvent::Wake => {
                self.pictures.collect();
                cx.invalidate();
            }
            WindowEvent::DeviceLost => self.pictures.lose_device(),
            _ => {}
        }
    }

    fn draw(&mut self, canvas: &mut Canvas, now: Instant) {
        let size = canvas.size();
        let area = Rect::new(0.0, 0.0, size.width, size.height);
        let build = BuildCx {
            window: size,
            scale: canvas.scale(),
            colors: Colors::DARK,
            right_to_left: false,
            software: true,
            animations: false,
        };
        let mut measurer = Measurer { toolkit: &self.toolkit, right_to_left: false };
        self.host.update(&Covers, &build, area, &mut measurer);
        if let Some(id) = self.host.find("shelf") {
            self.host.scroll_to(id, *self.offset.borrow());
            self.host.update(&Covers, &build, area, &mut measurer);
        }
        let (Some(tree), Some(placed)) = (self.host.tree(), self.host.placed()) else { return };
        let mut wants = Vec::new();
        covers_on_screen(tree, placed, area, canvas.scale(), &mut wants);
        self.pictures.on_screen(&wants);
        // As the brain would answer: one of the 20 made-up covers.
        for out in self.pictures.take_out() {
            if let Out::Ask { req, url, .. } = out {
                let number: usize = url.trim_start_matches("cover ").parse().unwrap();
                let path = format!(
                    "{}/../../fixtures/covers/c{:02}.png",
                    env!("CARGO_MANIFEST_DIR"),
                    number % 20 + 1
                );
                self.pictures.answered(req, Some(&path));
            }
        }
        canvas.clear(BACKGROUND);
        let mut live = Live { now, animations: false, pictures: Some(&mut self.pictures), ..Live::still() };
        paint_live(canvas, tree, placed, &mut live, &mut |_, _, _| {});
        let mut held = self.held.borrow_mut();
        held.0 = held.0.max(self.pictures.bytes());
        held.1 = !wants.is_empty() && wants.iter().all(|want| self.pictures.ready(want));
    }
}

#[test]
fn a_thousand_covers_scrolled_through_stay_within_the_budget() {
    on_hidden_desktop(|| {
        let toolkit = Rc::new(Toolkit::new().unwrap());
        let mut options = WindowOptions::main("Yuma Desktop (test)");
        // Drawn by the processor: the bitmaps are then in the memory that is measured.
        options.software = true;
        options.ends_the_program = false;
        options.even_unseen = true;
        let offset = Rc::new(RefCell::new(0.0f32));
        let held_pictures = Rc::new(RefCell::new((0, false)));
        let slot: Arc<Mutex<Option<Waker>>> = Arc::default();
        let theirs = slot.clone();
        let shelf = Shelf {
            toolkit: toolkit.clone(),
            host: Host::new(),
            pictures: Pictures::new(move || {
                if let Some(waker) = theirs.lock().unwrap().as_ref() {
                    waker.wake();
                }
            }),
            offset: offset.clone(),
            held: held_pictures.clone(),
        };
        let window = Window::new(toolkit, options, shelf).unwrap();
        *slot.lock().unwrap() = Some(window.waker());
        window.show();
        window.run_for(Duration::from_millis(300));

        let end = COVERS.div_ceil(IN_A_ROW) as f32 * SIDE - window.size().height;
        let step = window.size().height * 0.8;
        let through = || {
            let mut at = 0.0;
            loop {
                *offset.borrow_mut() = at;
                window.waker().wake();
                let start = Instant::now();
                held_pictures.borrow_mut().1 = false;
                while !held_pictures.borrow().1 && start.elapsed() < Duration::from_secs(5) {
                    window.run_for(Duration::from_millis(5));
                }
                assert!(held_pictures.borrow().1, "the covers at {at} arrived");
                if at >= end {
                    break;
                }
                at = (at + step).min(end);
            }
        };
        through();
        let (first_gdi, first_user, first) = held();
        through();
        through();
        let (gdi, user, last) = held();
        let most = held_pictures.borrow().0;
        let mb = |bytes: usize| bytes as f64 / (1 << 20) as f64;
        println!(
            "1,000 covers: pictures at most {:.1} MB, private {:.1} MB after once, {:.1} MB after three times",
            mb(most),
            mb(first),
            mb(last)
        );
        assert!(most <= BUDGET, "{most} bytes of pictures");
        assert!(mb(last) - mb(first) < 8.0, "{:.1} MB more", mb(last) - mb(first));
        assert!(gdi <= first_gdi && user <= first_user);
    });
}

/// Red and blue halves with a panel of black glass over their middle.
struct Pane {
    host: Host<()>,
    toolkit: Rc<Toolkit>,
    glass: Glass,
    /// Red on the right instead, and how often the panel was blurred.
    swapped: Rc<RefCell<(bool, u64)>>,
    next: Rc<RefCell<Option<Rect>>>,
}

struct Panel;

impl Area for Panel {
    type Action = ();

    fn build(&self, _: &BuildCx) -> Node<()> {
        let glass = Node::gap_box(200.0, 60.0).glass(Color::argb(0xFF00_0000));
        Node::column(vec![Node::gap_box(1.0, 100.0), Node::row(vec![Node::gap_box(100.0, 1.0), glass])])
    }
}

impl WindowHandler for Pane {
    fn event(&mut self, cx: &mut WindowCx, event: WindowEvent) {
        match event {
            WindowEvent::Wake => match self.next.borrow_mut().take() {
                Some(part) => cx.invalidate_rect(part),
                None => cx.invalidate(),
            },
            WindowEvent::DeviceLost => self.glass.lose_device(),
            _ => {}
        }
    }

    fn draw(&mut self, canvas: &mut Canvas, _now: Instant) {
        let size = canvas.size();
        let cx = BuildCx {
            window: size,
            scale: canvas.scale(),
            colors: Colors::DARK,
            right_to_left: false,
            software: false,
            animations: true,
        };
        let mut measurer = Measurer { toolkit: &self.toolkit, right_to_left: false };
        self.host.update(&Panel, &cx, Rect::new(0.0, 0.0, size.width, size.height), &mut measurer);
        let swapped = self.swapped.borrow().0;
        canvas.clear(if swapped { BLUE } else { RED });
        let right = Rect::new(200.0, 0.0, size.width - 200.0, size.height);
        canvas.fill_rect(right, if swapped { RED } else { BLUE });
        let (Some(tree), Some(placed)) = (self.host.tree(), self.host.placed()) else { return };
        let mut live = Live { glass: Some(&mut self.glass), behind: u64::from(swapped), ..Live::still() };
        paint_live(canvas, tree, placed, &mut live, &mut |_, _, _| {});
        self.swapped.borrow_mut().1 = self.glass.blurred;
    }
}

#[test]
fn glass_shows_what_is_behind_it_in_a_window_too() {
    on_hidden_desktop(|| {
        for software in [false, true] {
            let toolkit = Rc::new(Toolkit::new().unwrap());
            let mut options = WindowOptions::main("Yuma Desktop (test)");
            options.software = software;
            options.ends_the_program = false;
            options.even_unseen = true;
            let state = Rc::new(RefCell::new((false, 0)));
            let next: Rc<RefCell<Option<Rect>>> = Rc::default();
            let pane = Pane {
                host: Host::new(),
                toolkit: toolkit.clone(),
                glass: Glass::default(),
                swapped: state.clone(),
                next: next.clone(),
            };
            let window = Window::new(toolkit, options, pane).unwrap();
            window.show();
            window.run_for(Duration::from_millis(300));
            // Red and blue at the left and the right of the panel, as they are on screen.
            let sides = || {
                let shown = window.shown().expect("the window's picture");
                let scale = window.scale();
                let at = |x: f32| shown.pixel((x * scale) as u32, (130.0 * scale) as u32);
                (at(130.0), at(270.0))
            };
            let redraw = |part: Option<Rect>| {
                *next.borrow_mut() = part;
                window.waker().wake();
                window.run_for(Duration::from_millis(300));
            };
            let (left, right) = sides();
            assert!(left.r > 0.2 && left.b < 0.1, "software {software}: {left:?}");
            assert!(right.b > 0.2 && right.r < 0.1, "software {software}: {right:?}");

            // A part inside the panel is drawn again: the blur of before is used.
            let blurred = state.borrow().1;
            redraw(Some(Rect::new(120.0, 120.0, 20.0, 20.0)));
            assert_eq!(sides(), (left, right), "software {software}");
            assert_eq!(state.borrow().1, blurred);

            state.borrow_mut().0 = true;
            redraw(None);
            let (left, right) = sides();
            assert!(left.b > 0.2 && right.r > 0.2, "software {software}: {left:?} {right:?}");
            assert_eq!(state.borrow().1, blurred + 1);
        }
    });
}

/// Rows that can be hovered and clicked, in a scroll.
struct Rows;

impl Area for Rows {
    type Action = u32;

    fn build(&self, _: &BuildCx) -> Node<u32> {
        let row = |i: u32| Node::stack(vec![]).size(200.0, 40.0).background(RED).on_click(i);
        let rows = (0..40).map(|i| row(i).hover(BLUE)).collect();
        Node::scroll(rows).fill_width().fill_height()
    }
}

#[derive(Default)]
struct Heard {
    input: Vec<Input>,
    clicked: Vec<u32>,
    scrolled: f32,
    /// Set by the test: ask for a timer, to see that the check for one works.
    timer: bool,
}

/// The program's loop in small (see `yd_ui::interact`).
struct Live2 {
    host: Host<u32>,
    ui: Interaction,
    toolkit: Rc<Toolkit>,
    heard: Rc<RefCell<Heard>>,
}

impl WindowHandler for Live2 {
    fn event(&mut self, cx: &mut WindowCx, event: WindowEvent) {
        match event {
            WindowEvent::Input(input) => {
                let answer = self.ui.input(&mut [&mut self.host], input, Instant::now());
                let mut heard = self.heard.borrow_mut();
                heard.input.push(input);
                heard.clicked.extend(answer.actions);
                if answer.redraw {
                    cx.invalidate();
                }
                cx.set_cursor(self.ui.cursor());
            }
            WindowEvent::SettingsChanged => self.ui.set_animations(yd_win::settings::animations()),
            WindowEvent::Wake if self.heard.borrow().timer => {
                cx.set_timer(3, Duration::from_millis(100));
            }
            _ => {}
        }
    }

    fn draw(&mut self, canvas: &mut Canvas, now: Instant) {
        let size = canvas.size();
        let build = BuildCx {
            window: size,
            scale: canvas.scale(),
            colors: Colors::DARK,
            right_to_left: false,
            software: false,
            animations: true,
        };
        let moving = self.ui.step(&mut [&mut self.host], now);
        let mut measurer = Measurer { toolkit: &self.toolkit, right_to_left: false };
        let area = Rect::new(0.0, 0.0, size.width, size.height);
        self.host.update(&Rows, &build, area, &mut measurer);
        self.ui.refresh(&mut [&mut self.host]);
        canvas.clear(BACKGROUND);
        let (Some(tree), Some(placed)) = (self.host.tree(), self.host.placed()) else { return };
        let mut live = Live { marks: self.ui.marks(0), ..Live::still() };
        paint_live(canvas, tree, placed, &mut live, &mut |_, _, _| {});
        canvas.set_cursor(self.ui.cursor());
        self.heard.borrow_mut().scrolled = placed.scroll.map_or(0.0, |scroll| scroll.offset);
        if moving {
            canvas.keep_moving();
        }
    }
}

/// True when a timer of this thread has run out since the queue was last emptied.
fn a_timer_is_waiting() -> bool {
    // SAFETY: asks about this thread's message queue.
    let status = unsafe { GetQueueStatus(QS_TIMER) };
    status >> 16 & QS_TIMER.0 != 0
}

#[test]
fn mouse_and_keys_arrive_and_a_quiet_window_draws_nothing() {
    on_hidden_desktop(|| {
        let toolkit = Rc::new(Toolkit::new().unwrap());
        let mut options = WindowOptions::main("Yuma Desktop (test)");
        options.ends_the_program = false;
        options.even_unseen = true;
        let heard: Rc<RefCell<Heard>> = Rc::default();
        let handler = Live2 {
            host: Host::new(),
            ui: Interaction::new(),
            toolkit: toolkit.clone(),
            heard: heard.clone(),
        };
        let window = Window::new(toolkit, options, handler).unwrap();
        window.show();
        window.run_for(Duration::from_millis(300));

        let scale = window.scale();
        let pixels = |x: f32, y: f32| {
            let (x, y) = ((x * scale) as i32, (y * scale) as i32);
            LPARAM(((y as isize) << 16) | (x as isize & 0xFFFF))
        };
        let send = |message: u32, wparam: usize, lparam: LPARAM| {
            // SAFETY: our own window, on this thread: the procedure runs at once.
            unsafe { SendMessageW(hwnd(&window), message, Some(WPARAM(wparam)), Some(lparam)) }
        };
        let taken = || std::mem::take(&mut heard.borrow_mut().input);
        // Opening the window gave it the keyboard.
        window.run_for(Duration::from_millis(100));
        taken();

        send(WM_MOUSEMOVE, 0, pixels(20.0, 60.0));
        send(WM_LBUTTONDOWN, 1, pixels(20.0, 60.0));
        send(WM_LBUTTONUP, 0, pixels(20.0, 60.0));
        send(WM_LBUTTONDBLCLK, 1, pixels(20.0, 60.0));
        send(WM_LBUTTONUP, 0, pixels(20.0, 60.0));
        let at = Point { x: 20.0, y: 60.0 };
        let button = Button::Left;
        assert_eq!(
            taken(),
            [
                Input::Move(at),
                Input::Down { button, at, double: false },
                Input::Up { button, at },
                Input::Down { button, at, double: true },
                Input::Up { button, at },
            ]
        );
        assert_eq!(heard.borrow().clicked, [1, 1], "the second row, twice");

        // The mouse is taken away while a button is down.
        send(WM_RBUTTONDOWN, 2, pixels(20.0, 60.0));
        // SAFETY: fine when the mouse is not ours.
        let _ = unsafe { ReleaseCapture() };
        assert_eq!(taken().last(), Some(&Input::Cancel));

        // A wheel message carries the place on the screen; one notch towards the user.
        let mut point = POINT { x: (20.0 * scale) as i32, y: (60.0 * scale) as i32 };
        // SAFETY: a plain point.
        let _ = unsafe { ClientToScreen(hwnd(&window), &mut point) };
        let place = LPARAM(((point.y as isize) << 16) | (point.x as isize & 0xFFFF));
        let notch = (-120i16 as u16 as usize) << 16;
        send(WM_MOUSEWHEEL, notch, place);
        assert!(matches!(taken()[..], [Input::Wheel { x: 0.0, y: 1.0, .. }]));
        window.run_for(Duration::from_millis(600));
        assert_eq!(heard.borrow().scrolled, 100.0 * yd_win::settings::wheel_lines().min(30) as f32 / 3.0);
        // With Shift it turns sideways.
        taken(); // the mouse "left" meanwhile: the real one is not over the window
        send(WM_MOUSEWHEEL, notch | 4, place);
        assert!(matches!(taken()[..], [Input::Wheel { x: 1.0, y: 0.0, .. }]));

        let mut keys = [0u8; 256];
        keys[VK_CONTROL.0 as usize] = 0x80;
        // SAFETY: this thread's own table of keys.
        unsafe { SetKeyboardState(&keys) }.unwrap();
        send(WM_KEYDOWN, 0x46, LPARAM(0));
        send(WM_KEYDOWN, 0x46, LPARAM(1 << 30));
        // SAFETY: as above.
        unsafe { SetKeyboardState(&[0; 256]) }.unwrap();
        send(WM_KEYUP, 0x46, LPARAM(0));
        send(WM_SYSKEYDOWN, 0x25, LPARAM(0));
        // Alt alone must not open the window's menu.
        send(WM_SYSCOMMAND, SC_KEYMENU as usize, LPARAM(0));
        let keyed =
            |key, down, repeat, ctrl| Input::Key { key, down, repeat, mods: Mods { ctrl, ..Mods::NONE } };
        let got: Vec<Input> =
            taken().into_iter().filter(|input| matches!(input, Input::Key { .. })).collect();
        assert_eq!(
            got,
            [
                keyed(0x46, true, false, true),
                keyed(0x46, true, true, true),
                keyed(0x46, false, false, false),
                keyed(0x25, true, false, false),
            ]
        );

        // Everything has come to rest: not one frame more, and no timer.
        window.run_for(Duration::from_millis(1000));
        let frames = window.frames();
        window.run_for(Duration::from_millis(2000));
        assert_eq!(window.frames(), frames, "quiet");
        std::thread::sleep(Duration::from_millis(1500));
        assert!(!a_timer_is_waiting(), "no timer runs");
        // The check does see one.
        heard.borrow_mut().timer = true;
        window.waker().wake();
        window.run_for(Duration::from_millis(20));
        std::thread::sleep(Duration::from_millis(300));
        assert!(a_timer_is_waiting());
    });
}
