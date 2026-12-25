// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! The window, on a desktop that is never shown: nothing appears on the screen.

use std::cell::RefCell;
use std::rc::Rc;
use std::sync::{Mutex, MutexGuard};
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
use windows::Win32::UI::WindowsAndMessaging::*;

use yd_ui::canvas::Canvas;
use yd_ui::geometry::{Point, Rect, Size};
use yd_ui::theme::{Color, text};
use yd_ui::toolkit::Toolkit;
use yd_ui::window::{Window, WindowCx, WindowEvent, WindowHandler, WindowOptions};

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
