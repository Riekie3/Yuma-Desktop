// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! The first try of WebView2 (step R2.9).
//!
//!   cargo run -p yd-win --example webview              sign in; prints the cookie NAMES
//!   cargo run -p yd-win --example webview -- --check   no window: loads the sign-in page and reads
//!                                                      the names of its cookies, without signing in
//!   cargo run -p yd-win --example webview -- --proxy   no window, nothing leaves this PC: a made-up
//!                                                      proxy that asks for a name and password
//!
//! Its data folder is a new one in the temporary folder, removed at the end. No cookie value is
//! ever printed.

use std::cell::RefCell;
use std::collections::BTreeSet;
use std::io::{Read, Write};
use std::net::TcpListener;
use std::path::Path;
use std::process::ExitCode;
use std::rc::Rc;
use std::sync::Arc;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::time::{Duration, Instant};

use windows::Win32::UI::HiDpi::{DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2, SetProcessDpiAwarenessContext};
use windows::Win32::UI::WindowsAndMessaging::*;
use yd_win::webview::{Browser, BrowserOptions, Content, Event, Proxy, pump_until};

// As in account/LoginCookies.kt and core/innertube (hasYouTubeLoginCookie).
const LOGIN_URL: &str = "https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fmusic.youtube.com";
const COOKIE_URLS: [&str; 3] =
    ["https://music.youtube.com", "https://www.youtube.com", "https://youtube.com"];
const LOGIN_NAMES: [&str; 4] = ["SAPISID", "__Secure-3PAPISID", "__Secure-1PAPISID", "APISID"];

#[derive(Default)]
struct State {
    loaded: bool,
    gone: bool,
    close_asked: bool,
    failed: bool,
    /// Cookie names read in this round, and how many addresses have answered.
    names: BTreeSet<String>,
    answers: usize,
    /// The check: the names of the cookies the sign-in page set, once read.
    page_cookies: Option<Vec<String>>,
}

fn main() -> ExitCode {
    let check = std::env::args().any(|argument| argument == "--check");
    let folder = std::env::temp_dir().join(format!("yuma-webview-try-{}", std::process::id()));
    // SAFETY: no window exists yet.
    unsafe {
        let _ = SetProcessDpiAwarenessContext(DPI_AWARENESS_CONTEXT_PER_MONITOR_AWARE_V2);
    }
    let passed = if std::env::args().any(|argument| argument == "--proxy") {
        through_proxy(&folder)
    } else {
        run(check, &folder)
    };
    let emptied = remove(&folder);
    println!("data folder {}", if emptied { "removed" } else { "NOT removed" });
    if !emptied {
        println!("  remove it by hand: {}", folder.display());
    }
    if passed && emptied { ExitCode::SUCCESS } else { ExitCode::FAILURE }
}

/// A proxy on this PC that answers every request itself, and only after the name and password.
/// Gives back its port and how often a page was handed out.
fn made_up_proxy() -> std::io::Result<(u16, Arc<AtomicUsize>)> {
    // "name:secret" as the browser sends it.
    const LOGIN: &str = "Basic bmFtZTpzZWNyZXQ=";
    let listener = TcpListener::bind("127.0.0.1:0")?;
    let port = listener.local_addr()?.port();
    let served = Arc::new(AtomicUsize::new(0));
    let count = served.clone();
    std::thread::spawn(move || {
        for mut stream in listener.incoming().flatten() {
            let count = count.clone();
            std::thread::spawn(move || {
                let mut request = [0_u8; 8192];
                let length = stream.read(&mut request).unwrap_or(0);
                let request = String::from_utf8_lossy(&request[..length]).into_owned();
                let ours = request.starts_with("GET http://proxy-check.test/");
                let answer = if !request.contains(LOGIN) {
                    "HTTP/1.1 407 Proxy Authentication Required\r\nProxy-Authenticate: Basic realm=\"made up\"\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                } else if ours {
                    count.fetch_add(1, Ordering::Relaxed);
                    "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: 15\r\nConnection: close\r\n\r\n<p>made up</p>\n"
                } else {
                    "HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                };
                let _ = stream.write_all(answer.as_bytes());
            });
        }
    });
    Ok((port, served))
}

fn through_proxy(folder: &Path) -> bool {
    let Ok((port, served)) = made_up_proxy() else {
        println!("no local proxy could be started");
        return false;
    };
    let status = Rc::new(RefCell::new(None));
    let seen = status.clone();
    let gone = Rc::new(std::cell::Cell::new(false));
    let ended = gone.clone();
    let options = BrowserOptions {
        title: "Yuma Desktop (Rust): proxy check".into(),
        url: "http://proxy-check.test/".into(),
        data_folder: folder.to_path_buf(),
        visible: false,
        proxy: Some(Proxy {
            server: format!("http://127.0.0.1:{port}"),
            user: "name".into(),
            password: "secret".into(),
        }),
        strip: None,
        content: Content::Web,
    };
    let browser = Browser::open(options, move |event| match event {
        Event::Loaded { status, .. } => *seen.borrow_mut() = Some(status),
        Event::Failed(message) => println!("browser failed: {message}"),
        Event::Gone => ended.set(true),
        _ => {}
    });
    let browser = match browser {
        Ok(browser) => browser,
        Err(error) => {
            println!("browser could not be opened: {error}");
            return false;
        }
    };
    pump_until(Duration::from_secs(20), || *status.borrow() == Some(200));
    let status = *status.borrow();
    // `close` is true while the browser's processes are still ending: give them time.
    if browser.close() {
        pump_until(Duration::from_secs(5), || gone.get());
    }
    println!(
        "page status {status:?}, pages handed out after the password: {}",
        served.load(Ordering::Relaxed)
    );
    status == Some(200) && served.load(Ordering::Relaxed) > 0
}

fn run(check: bool, folder: &Path) -> bool {
    let state = Rc::new(RefCell::new(State::default()));
    let seen = state.clone();
    let options = BrowserOptions {
        title: "Yuma Desktop (Rust): sign-in try".into(),
        url: LOGIN_URL.into(),
        data_folder: folder.to_path_buf(),
        visible: !check,
        proxy: None,
        strip: None,
        content: Content::Web,
    };
    let browser = Browser::open(options, move |event| {
        let mut state = seen.borrow_mut();
        match event {
            Event::Loaded { host, status, success } => {
                println!("page loaded: {host} (status {status}, {})", if success { "ok" } else { "failed" });
                state.loaded |= success && status < 400;
            }
            Event::CloseAsked => state.close_asked = true,
            Event::Gone => state.gone = true,
            Event::Failed(message) => {
                println!("browser failed: {message}");
                state.failed = true;
            }
            Event::Crashed => state.failed = true,
            Event::Message(_) => {}
        }
    });
    let browser = match browser {
        Ok(browser) => browser,
        Err(error) => {
            println!("browser failed: {error}");
            return false;
        }
    };

    let started = Instant::now();
    let limit = Duration::from_secs(if check { 60 } else { 600 });
    let mut waited_for_page = 0;
    let mut found = None;
    // SAFETY: a timer of this thread without a window; it only wakes the message loop.
    let timer = unsafe { SetTimer(None, 0, 1_000, None) };
    let mut message = MSG::default();
    // SAFETY: the usual message loop of this thread.
    while unsafe { GetMessageW(&mut message, None, 0, 0) }.0 > 0 {
        // SAFETY: `message` was just filled.
        unsafe {
            let _ = TranslateMessage(&message);
            DispatchMessageW(&message);
        }
        if message.message != WM_TIMER || !message.hwnd.0.is_null() {
            let state = state.borrow();
            if state.failed || state.close_asked {
                break;
            }
            continue;
        }
        let (stop, answered) = {
            let state = state.borrow();
            let stop = state.failed || state.close_asked || state.page_cookies.is_some();
            (stop || started.elapsed() > limit, state.answers == COOKIE_URLS.len())
        };
        if stop {
            break;
        }
        if check {
            if state.borrow().loaded {
                let seen = state.clone();
                let _ = browser.cookies("https://accounts.google.com", move |cookies| {
                    seen.borrow_mut().page_cookies = Some(cookies.into_iter().map(|c| c.name).collect());
                });
            }
            continue;
        }
        // Once a second: look at the last round of answers, then ask again.
        if answered && LOGIN_NAMES.iter().any(|name| state.borrow().names.contains(*name)) {
            // The cookie is set on the way back to YouTube Music; give that page a moment.
            let on_youtube = browser.host().is_some_and(|host| host.ends_with("youtube.com"));
            waited_for_page += 1;
            if on_youtube || waited_for_page > 10 {
                found = Some(state.borrow().names.clone());
                break;
            }
        }
        state.borrow_mut().answers = 0;
        state.borrow_mut().names.clear();
        for url in COOKIE_URLS {
            let seen = state.clone();
            // Fails only while the browser is still starting; the next second asks again.
            let _ = browser.cookies(url, move |cookies| {
                let mut state = seen.borrow_mut();
                state.answers += 1;
                state.names.extend(cookies.into_iter().filter(|c| !c.value.is_empty()).map(|c| c.name));
            });
        }
    }

    let passed = if check {
        let state = state.borrow();
        let names = state.page_cookies.as_deref().unwrap_or_default();
        println!("cookies of the page: {} ({})", names.len(), names.join(", "));
        let passed = state.loaded && !names.is_empty();
        println!("{}", if passed { "CHECK PASSED: the sign-in page loads" } else { "CHECK FAILED" });
        passed
    } else if let Some(names) = found {
        println!("SIGNED IN. Cookie names: {}", names.into_iter().collect::<Vec<_>>().join(", "));
        true
    } else {
        println!("NOT signed in (window closed, browser failed, or 10 minutes passed)");
        false
    };

    // Ask the browser to end and keep the messages moving until it has, at most 10 seconds.
    if browser.close() {
        let closing = Instant::now();
        // SAFETY: as above.
        while !state.borrow().gone
            && closing.elapsed() < Duration::from_secs(10)
            && unsafe { GetMessageW(&mut message, None, 0, 0) }.0 > 0
        {
            // SAFETY: `message` was just filled.
            unsafe {
                DispatchMessageW(&message);
            }
        }
        println!("browser {}", if state.borrow().gone { "ended" } else { "did NOT end in 10 seconds" });
    }
    // SAFETY: the timer of this thread made above.
    unsafe {
        let _ = KillTimer(None, timer);
    }
    passed
}

/// The browser can hold its files a moment longer than its process.
fn remove(folder: &Path) -> bool {
    for _ in 0..20 {
        if !folder.exists() || std::fs::remove_dir_all(folder).is_ok() {
            return true;
        }
        std::thread::sleep(Duration::from_millis(250));
    }
    false
}
