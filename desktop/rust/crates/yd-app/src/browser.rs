// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/settings/SignInWindow.kt (the window) and the browser parts of
// account/SignInBrowser.kt and potoken/BotGuardEngine.kt. Who is signed in and what the token
// page is told are decided by the brain (brain/src/main/kotlin/standin/Browser.kt and BotGuard.kt).

//! The sign-in window and the hidden token page, as the brain asks for them through "need".
//!
//! The answers can hold cookies, and the scripts and messages of the token page hold tokens:
//! nothing of them is logged.

use std::cell::RefCell;
use std::collections::VecDeque;
use std::path::{Path, PathBuf};
use std::rc::Rc;
use std::time::{Duration, Instant};

use serde_json::{Value, json};
use yd_win::webview::{Browser, BrowserOptions, Content, Event, PretendPage, Proxy, Strip};

/// How long a closed browser may take to end before it is dropped all the same.
const END_WAIT: Duration = Duration::from_secs(10);

/// How the sign-in window looks: the app's texts and colours.
pub struct Look {
    pub title: String,
    pub line: String,
    pub cancel: String,
    pub background: (u8, u8, u8),
    pub text: (u8, u8, u8),
    pub right_to_left: bool,
}

/// What the browsers have left for the app to do.
#[derive(Default)]
pub struct Outcome {
    /// Answers for the brain: the number of the "need" and its value.
    pub replies: Vec<(u32, Value)>,
    /// The person closed the sign-in window or pressed Cancel.
    pub cancel: bool,
    /// Lines for the log: hosts and what happened, never more.
    pub notes: Vec<String>,
}

enum Note {
    SignIn(u32, Event),
    Token(u32, Event),
    Reply(u32, Value),
    /// A line for the log.
    Line(String),
}

type Notes = Rc<RefCell<Vec<Note>>>;

struct SignIn {
    browser: Browser,
    folder: PathBuf,
    number: u32,
    failed: bool,
}

struct TokenPage {
    browser: Browser,
    folder: PathBuf,
    /// The brain's number of the page.
    id: u64,
    number: u32,
    messages: VecDeque<String>,
    /// The "next" that is waiting for a message.
    asked: Option<u32>,
    gone: Option<String>,
}

struct Closing {
    /// Kept until its process has ended: dropping it earlier loses that news.
    browser: Browser,
    folder: PathBuf,
    number: u32,
    since: Instant,
}

pub struct Browsers {
    folder: PathBuf,
    wake: Rc<dyn Fn()>,
    notes: Notes,
    signin: Option<SignIn>,
    token: Option<TokenPage>,
    closing: Vec<Closing>,
    count: u32,
    /// Check runs: made-up pages instead of the internet.
    pretend: Option<PathBuf>,
}

impl Browsers {
    /// `data` is the app's data folder; `wake` makes the window call [`Browsers::take`].
    pub fn new(data: &Path, wake: impl Fn() + 'static, pretend: Option<PathBuf>) -> Self {
        Self {
            folder: data.join("webview2"),
            wake: Rc::new(wake),
            notes: Rc::default(),
            signin: None,
            token: None,
            closing: Vec::new(),
            count: 0,
            pretend,
        }
    }

    /// A "need" of the kind "signin" or "botguard". The answer comes out of [`Browsers::take`].
    pub fn need(&mut self, kind: &str, req: u32, value: &Value, look: &Look) {
        let step = value.get("step").and_then(Value::as_str).unwrap_or_default();
        match (kind, step) {
            ("signin", "open") => self.open_signin(req, value, look),
            ("signin", "page") => {
                let answer = match &self.signin {
                    Some(signin) => json!({
                        "open": !signin.failed,
                        "origin": signin.browser.origin(),
                        "loading": signin.browser.loading(),
                    }),
                    None => json!({ "open": false }),
                };
                self.reply(req, answer);
            }
            ("signin", "cookies") => self.cookies(req, value),
            ("signin", "source") => self.source(req),
            ("signin", "close") => {
                if let Some(signin) = self.signin.take() {
                    self.close(signin.browser, signin.folder, signin.number);
                }
                self.reply(req, json!({}));
            }
            ("signin", "clear") => {
                if let Some(signin) = &self.signin {
                    signin.browser.delete_cookies();
                }
                self.remove_leftovers();
                self.reply(req, json!({}));
            }
            ("botguard", "open") => self.open_token_page(req, value),
            ("botguard", "run") => {
                let script = value.get("script").and_then(Value::as_str).unwrap_or_default();
                let ran = self.page(value).is_some_and(|page| {
                    page.gone.is_none() && page.browser.run_script(script, |_| {}).is_ok()
                });
                self.reply(req, json!({ "ok": ran }));
            }
            ("botguard", "next") => {
                match self.page(value) {
                    Some(page) => page.asked = Some(req),
                    None => self.reply(req, json!({ "closed": true })),
                }
                self.hand_out();
            }
            ("botguard", "close") => {
                if self.page(value).is_some() {
                    self.close_token_page();
                }
                self.reply(req, json!({}));
            }
            // Nothing this window can do: an empty answer, so that nobody waits.
            _ => self.reply(req, Value::Null),
        }
    }

    /// What has happened since the last call.
    pub fn take(&mut self) -> Outcome {
        let mut outcome = Outcome::default();
        loop {
            let notes = std::mem::take(&mut *self.notes.borrow_mut());
            if notes.is_empty() {
                return outcome;
            }
            for note in notes {
                match note {
                    Note::Reply(req, value) => outcome.replies.push((req, value)),
                    Note::Line(line) => outcome.notes.push(line),
                    Note::SignIn(number, event) => self.signin_event(number, event, &mut outcome),
                    Note::Token(number, event) => self.token_event(number, event, &mut outcome),
                }
            }
            self.hand_out();
        }
    }

    /// Browsers that were closed and whose processes have not ended yet.
    pub fn closing(&self) -> bool {
        !self.closing.is_empty()
    }

    /// Drops the closed browsers that have taken too long.
    pub fn tick(&mut self) {
        let late: Vec<u32> =
            self.closing.iter().filter(|c| c.since.elapsed() >= END_WAIT).map(|c| c.number).collect();
        for number in late {
            self.ended(number);
        }
    }

    /// At the end of the program: closes every browser and waits, at most `limit`, for them to go.
    pub fn close_all(&mut self, limit: Duration) -> bool {
        if let Some(signin) = self.signin.take() {
            self.close(signin.browser, signin.folder, signin.number);
        }
        self.close_token_page();
        if self.closing.is_empty() {
            return true;
        }
        let notes = self.notes.clone();
        let waiting: Vec<u32> = self.closing.iter().map(|c| c.number).collect();
        let gone = yd_win::webview::pump_until(limit, || {
            let notes = notes.borrow();
            waiting.iter().all(|number| {
                notes.iter().any(|note| {
                    matches!(note, Note::SignIn(n, Event::Gone) | Note::Token(n, Event::Gone) if n == number)
                })
            })
        });
        for closing in self.closing.drain(..) {
            drop(closing.browser);
            remove(&closing.folder);
        }
        let _ = std::fs::remove_dir(&self.folder);
        gone
    }

    fn reply(&mut self, req: u32, value: Value) {
        self.notes.borrow_mut().push(Note::Reply(req, value));
        (self.wake)();
    }

    /// A handler that leaves the browser's events in the notes and wakes the window.
    fn handler(&self, note: impl Fn(Event) -> Note + 'static) -> impl FnMut(Event) + 'static {
        let (notes, wake) = (self.notes.clone(), self.wake.clone());
        move |event| {
            notes.borrow_mut().push(note(event));
            wake();
        }
    }

    /// The next folder of its own, and its number.
    fn fresh(&mut self, kind: &str) -> (u32, PathBuf) {
        self.count += 1;
        (self.count, self.folder.join(format!("{kind}-{}-{}", std::process::id(), self.count)))
    }

    fn open_signin(&mut self, req: u32, value: &Value, look: &Look) {
        if let Some(signin) = self.signin.take() {
            self.close(signin.browser, signin.folder, signin.number);
        }
        let (number, folder) = self.fresh("signin");
        let url = value.get("url").and_then(Value::as_str).unwrap_or_default().to_owned();
        let proxy = value.get("proxy").filter(|p| !p.is_null()).map(|proxy| {
            let text = |name: &str| proxy.get(name).and_then(Value::as_str).unwrap_or_default().to_owned();
            Proxy { server: text("server"), user: text("user"), password: text("password") }
        });
        let options = BrowserOptions {
            title: look.title.clone(),
            url,
            data_folder: folder.clone(),
            visible: true,
            proxy,
            strip: Some(Strip {
                line: look.line.clone(),
                cancel: look.cancel.clone(),
                background: look.background,
                text: look.text,
                right_to_left: look.right_to_left,
            }),
            content: self.content(),
        };
        let handler = self.handler(move |event| Note::SignIn(number, event));
        match Browser::open(options, handler) {
            Ok(browser) => {
                self.signin = Some(SignIn { browser, folder, number, failed: false });
                self.reply(req, json!({ "ok": true }));
            }
            Err(error) => {
                self.note_line(&format!("sign-in browser did not open: {}", error.code()));
                remove_later(folder);
                self.reply(req, json!({ "ok": false }));
            }
        }
    }

    fn content(&self) -> Content {
        match &self.pretend {
            Some(folder) => Content::Pretend(pretend_pages(folder)),
            None => Content::Web,
        }
    }

    fn open_token_page(&mut self, req: u32, value: &Value) {
        self.close_token_page();
        let (number, folder) = self.fresh("token");
        let text = |name: &str| value.get(name).and_then(Value::as_str).unwrap_or_default().to_owned();
        let options = BrowserOptions {
            title: "Yuma".into(),
            url: text("url"),
            data_folder: folder.clone(),
            visible: false,
            proxy: None,
            strip: None,
            content: Content::Own { script: text("script") },
        };
        let handler = self.handler(move |event| Note::Token(number, event));
        match Browser::open(options, handler) {
            Ok(browser) => {
                self.token = Some(TokenPage {
                    browser,
                    folder,
                    id: value.get("id").and_then(Value::as_u64).unwrap_or_default(),
                    number,
                    messages: VecDeque::new(),
                    asked: None,
                    gone: None,
                });
                self.note_line("token page opened");
                self.reply(req, json!({ "ok": true }));
            }
            Err(error) => {
                self.note_line(&format!("token page did not open: {}", error.code()));
                remove_later(folder);
                self.reply(req, json!({ "ok": false }));
            }
        }
    }

    /// The token page, when it is the one the brain means.
    fn page(&mut self, value: &Value) -> Option<&mut TokenPage> {
        let id = value.get("id").and_then(Value::as_u64)?;
        self.token.as_mut().filter(|page| page.id == id)
    }

    fn close_token_page(&mut self) {
        if let Some(mut page) = self.token.take() {
            if let Some(req) = page.asked.take() {
                self.reply(req, json!({ "closed": true }));
            }
            self.close(page.browser, page.folder, page.number);
            self.note_line("token page closed");
        }
    }

    /// Answers the waiting "next" when there is something to say.
    fn hand_out(&mut self) {
        let Some(page) = &mut self.token else { return };
        if page.messages.is_empty() && page.gone.is_none() {
            return;
        }
        let Some(req) = page.asked.take() else { return };
        let messages: Vec<String> = page.messages.drain(..).collect();
        let answer = json!({ "messages": messages, "gone": page.gone });
        self.reply(req, answer);
    }

    fn cookies(&mut self, req: u32, value: &Value) {
        let urls: Vec<String> = value
            .get("urls")
            .and_then(Value::as_array)
            .map(|urls| urls.iter().filter_map(Value::as_str).map(str::to_owned).collect())
            .unwrap_or_default();
        let none = json!({ "cookies": [] });
        let Some(signin) = &self.signin else { return self.reply(req, none) };
        // One header for each address, in the order asked; sent when the last one has arrived.
        let headers = Rc::new(RefCell::new((vec![String::new(); urls.len()], urls.len())));
        for (index, url) in urls.iter().enumerate() {
            let (headers, notes, wake) = (headers.clone(), self.notes.clone(), self.wake.clone());
            let asked = signin.browser.cookies(url, move |cookies| {
                let header: Vec<String> = cookies.iter().map(|c| format!("{}={}", c.name, c.value)).collect();
                let mut headers = headers.borrow_mut();
                headers.0[index] = header.join("; ");
                headers.1 -= 1;
                if headers.1 == 0 {
                    let cookies = std::mem::take(&mut headers.0);
                    notes.borrow_mut().push(Note::Reply(req, json!({ "cookies": cookies })));
                    wake();
                }
            });
            // Not up yet: there are no cookies to have.
            if asked.is_err() {
                return self.reply(req, none);
            }
        }
        if urls.is_empty() {
            self.reply(req, none);
        }
    }

    fn source(&mut self, req: u32) {
        let none = json!({});
        let Some(signin) = &self.signin else { return self.reply(req, none) };
        let (notes, wake) = (self.notes.clone(), self.wake.clone());
        let asked = signin.browser.run_script("document.documentElement.outerHTML", move |json_text| {
            let html: Option<String> = json_text.and_then(|text| serde_json::from_str(&text).ok());
            notes.borrow_mut().push(Note::Reply(req, json!({ "html": html })));
            wake();
        });
        if asked.is_err() {
            self.reply(req, none);
        }
    }

    fn signin_event(&mut self, number: u32, event: Event, outcome: &mut Outcome) {
        if matches!(event, Event::Gone) {
            outcome.notes.push("sign-in browser ended".into());
            if self.signin.as_ref().is_some_and(|s| s.number == number) {
                // It ended by itself.
                if let Some(signin) = self.signin.take() {
                    drop(signin.browser);
                    remove_later(signin.folder);
                }
            }
            return self.ended(number);
        }
        let Some(signin) = self.signin.as_mut().filter(|s| s.number == number) else { return };
        match event {
            // The host only: addresses on the way can hold one-time codes.
            Event::Loaded { host, status, .. } => {
                outcome.notes.push(format!("sign-in page loaded: {host} ({status})"));
            }
            Event::CloseAsked => outcome.cancel = true,
            Event::Failed(message) => {
                outcome.notes.push(format!("sign-in browser failed: {message}"));
                signin.failed = true;
            }
            Event::Crashed => {
                outcome.notes.push("sign-in page stopped".into());
                signin.failed = true;
            }
            Event::Message(_) | Event::Gone => {}
        }
    }

    fn token_event(&mut self, number: u32, event: Event, outcome: &mut Outcome) {
        if matches!(event, Event::Gone) {
            outcome.notes.push("token browser ended".into());
        }
        let current = self.token.as_mut().filter(|page| page.number == number);
        match event {
            Event::Message(text) => {
                if let Some(page) = current {
                    page.messages.push_back(text);
                }
            }
            Event::Failed(message) => {
                outcome.notes.push(format!("token browser failed: {message}"));
                if let Some(page) = current {
                    page.gone = Some("the browser did not start".into());
                }
            }
            Event::Crashed => {
                outcome.notes.push("token page stopped".into());
                if let Some(page) = current {
                    page.gone = Some("the page stopped".into());
                }
            }
            Event::Gone => match current {
                Some(page) => page.gone = Some("the browser ended".into()),
                None => self.ended(number),
            },
            Event::Loaded { .. } | Event::CloseAsked => {}
        }
    }

    fn close(&mut self, browser: Browser, folder: PathBuf, number: u32) {
        if browser.close() {
            self.closing.push(Closing { browser, folder, number, since: Instant::now() });
        } else {
            drop(browser);
            remove_later(folder);
        }
    }

    /// The process of a closed browser has ended (or never will): its folder can go.
    fn ended(&mut self, number: u32) {
        if let Some(index) = self.closing.iter().position(|c| c.number == number) {
            let closing = self.closing.swap_remove(index);
            drop(closing.browser);
            remove_later(closing.folder);
        }
    }

    /// Folders of runs that ended badly. Those of this run's open browsers stay.
    fn remove_leftovers(&mut self) {
        let in_use: Vec<&PathBuf> = self
            .signin
            .iter()
            .map(|s| &s.folder)
            .chain(self.token.iter().map(|t| &t.folder))
            .chain(self.closing.iter().map(|c| &c.folder))
            .collect();
        let Ok(found) = std::fs::read_dir(&self.folder) else { return };
        for entry in found.flatten() {
            if !in_use.contains(&&entry.path()) && !of_another_yuma(&entry.file_name()) {
                remove_later(entry.path());
            }
        }
    }

    fn note_line(&mut self, line: &str) {
        self.notes.borrow_mut().push(Note::Line(line.to_owned()));
        (self.wake)();
    }
}

/// Whether a second copy of the program, running now, made this folder: its name holds the
/// number of the process that did (`{kind}-{process}-{count}`).
fn of_another_yuma(name: &std::ffi::OsStr) -> bool {
    name.to_str()
        .and_then(|name| name.split('-').nth(1))
        .and_then(|process| process.parse().ok())
        .is_some_and(|process| process != std::process::id() && yd_win::process::is_running(process))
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

/// Off the window's thread: removing can take a while.
fn remove_later(folder: PathBuf) {
    let _ = std::thread::Builder::new().name("remove".into()).spawn(move || {
        remove(&folder);
    });
}

/// The pages of a check run: `<host>.js` in `folder` is the script of `https://<host>`, and
/// `<host>.headers` more lines for the header of its answer.
fn pretend_pages(folder: &Path) -> Vec<PretendPage> {
    let Ok(found) = std::fs::read_dir(folder) else { return Vec::new() };
    let mut pages = Vec::new();
    for entry in found.flatten() {
        let path = entry.path();
        let (Some(host), Some("js")) =
            (path.file_stem().and_then(|s| s.to_str()), path.extension().and_then(|e| e.to_str()))
        else {
            continue;
        };
        let headers = std::fs::read_to_string(path.with_extension("headers")).unwrap_or_default();
        pages.push(PretendPage {
            host: host.to_owned(),
            headers: headers.lines().filter(|l| !l.is_empty()).map(|l| format!("{l}\r\n")).collect(),
            script: std::fs::read_to_string(&path).unwrap_or_default(),
        });
    }
    pages
}

#[cfg(test)]
mod tests {
    use super::of_another_yuma;
    use std::ffi::OsStr;
    use std::process::{Command, Stdio};

    #[test]
    fn folders_of_a_second_copy_that_runs_are_left_alone() {
        let folder = |process: u32| of_another_yuma(OsStr::new(&format!("signin-{process}-1")));
        assert!(!folder(std::process::id()));
        assert!(!folder(u32::MAX - 2));
        assert!(!of_another_yuma(OsStr::new("something")));
        // Any other program that runs stands in for a second copy.
        let mut other = Command::new("ping")
            .args(["-n", "60", "127.0.0.1"])
            .stdout(Stdio::null())
            .spawn()
            .expect("a second program");
        assert!(folder(other.id()));
        let _ = other.kill();
        let _ = other.wait();
    }
}
