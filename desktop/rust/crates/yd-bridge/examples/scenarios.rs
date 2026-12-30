// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! The bridge with the real Java: no window, no sound, no internet, and only new temporary
//! folders. Prints a line per check and ends with `RESULT failed=N`.
//!
//! After `gradlew :brain:stage`: `cargo run -p yd-bridge --example scenarios`

use std::collections::VecDeque;
use std::path::{Path, PathBuf};
use std::process::Command as Process;
use std::sync::atomic::{AtomicU32, Ordering};
use std::sync::mpsc::{Receiver, channel};
use std::time::{Duration, Instant};
use yd_bridge::messages::*;
use yd_bridge::{BrainFiles, Bridge, FromBrain, StartError, StartOptions, ToBrain};

static FAILED: AtomicU32 = AtomicU32::new(0);

fn check(ok: bool, what: &str) {
    if !ok {
        FAILED.fetch_add(1, Ordering::SeqCst);
    }
    println!("{} {what}", if ok { "ok  " } else { "FAIL" });
}

fn main() {
    let args: Vec<String> = std::env::args().skip(1).collect();
    match args.iter().map(String::as_str).collect::<Vec<_>>().as_slice() {
        [] => all(),
        ["phase", phase, brain, data, libmpv] => {
            run_phase(phase, Path::new(brain), Path::new(data), libmpv);
            println!("phase done");
            // As the app ends: Java's threads are not waited for.
            std::process::exit(i32::from(FAILED.load(Ordering::SeqCst) > 0));
        }
        _ => panic!("run without arguments"),
    }
}

/// The checks that each need their own program, because Java starts once per program.
fn all() {
    let here = Path::new(env!("CARGO_MANIFEST_DIR"));
    let staged = here.join(r"..\..\target\brain");
    // The sound-only library if it was fetched, as the program does.
    let small = here.join(r"..\..\target\libmpv");
    let libmpv = if small.join("libmpv-2.dll").is_file() {
        small
    } else {
        here.join(r"..\..\..\app\resources\windows-x64")
    };
    assert!(staged.join(r"lib\brain.jar").is_file(), "run gradlew :brain:stage first");

    let temp = tempfile::tempdir().expect("a temporary folder");
    start_failures(temp.path());

    // The app's folder and the data folder, both with letters outside the English code page.
    let root = temp.path().join("Ünï 日本");
    let brain = root.join("brain");
    let data = root.join("data");
    copy(&staged, &brain);

    let libmpv = std::path::absolute(libmpv).expect("libmpv folder").display().to_string();
    child("first", &brain, &data, &libmpv);
    let log = std::fs::read_to_string(data.join(r"logs\yuma.log")).unwrap_or_default();
    check(log.matches("A message failed").count() >= 3, "bad JSON, a bad command, an error: log lines");
    check(log.contains("Asked to fail"), "the log names the error");
    child("again", &brain, &data, &libmpv);

    let crashed = std::fs::read_dir(data.join("logs"))
        .map(|files| files.flatten().any(|f| f.file_name().to_string_lossy().starts_with("crash-")))
        .unwrap_or(false);
    check(!crashed, "Java wrote no crash report");

    println!("RESULT failed={}", FAILED.load(Ordering::SeqCst));
    std::process::exit(i32::from(FAILED.load(Ordering::SeqCst) > 0));
}

/// The ways of failing that happen before Java is created, so they fit in this program.
fn start_failures(temp: &Path) {
    let try_start = |brain: PathBuf| {
        let files = BrainFiles { brain, logs: temp.to_path_buf(), java_options: Vec::new() };
        let options = options(&temp.join("unused"), "");
        Bridge::launch(&files, &options, Box::new(|| {})).err()
    };
    let missing = try_start(temp.join("nothing"));
    check(matches!(missing, Some(StartError::Missing(_))), "no files: a sentence saying which");

    let wrong = temp.join("wrong");
    std::fs::create_dir_all(wrong.join(r"java\bin\server")).expect("folders");
    std::fs::create_dir_all(wrong.join("lib")).expect("folders");
    std::fs::write(wrong.join(r"java\bin\server\jvm.dll"), "not a program").expect("file");
    std::fs::write(wrong.join(r"lib\brain.jar"), "").expect("file");
    let broken = try_start(wrong);
    check(matches!(broken, Some(StartError::WrongFiles(_))), "broken files: a sentence");
}

fn copy(from: &Path, to: &Path) {
    std::fs::create_dir_all(to).expect("folder");
    for entry in std::fs::read_dir(from).expect("folder to copy").flatten() {
        let target = to.join(entry.file_name());
        if entry.path().is_dir() {
            copy(&entry.path(), &target);
        } else {
            std::fs::copy(entry.path(), target).expect("copy");
        }
    }
}

fn child(phase: &str, brain: &Path, data: &Path, libmpv: &str) {
    println!("== {phase}");
    let output = Process::new(std::env::current_exe().expect("this program"))
        .args(["phase", phase])
        .args([brain, data])
        .arg(libmpv)
        .output()
        .expect("the program did not run");
    let text = String::from_utf8_lossy(&output.stdout);
    for line in text.lines() {
        if line.starts_with("ok  ") || line.starts_with("FAIL") || line.starts_with("    ") {
            println!("{line}");
        }
    }
    let ran = text.lines().any(|line| line == "phase done");
    let failures = text.lines().filter(|line| line.starts_with("FAIL")).count() as u32;
    FAILED.fetch_add(failures, Ordering::SeqCst);
    if !ran || (!output.status.success() && failures == 0) {
        println!("{text}{}", String::from_utf8_lossy(&output.stderr));
        check(false, &format!("{phase} ended early ({})", output.status));
    }
}

fn options(data: &Path, libmpv: &str) -> StartOptions {
    StartOptions {
        data: data.display().to_string(),
        libmpv: libmpv.to_string(),
        version: "2.0.0".to_string(),
        window: 0,
        silent: true,
        dev: true,
        webview2: false,
    }
}

/// A running brain and what it said that nothing has looked at yet.
struct Session {
    bridge: Bridge,
    wakes: Receiver<()>,
    waiting: VecDeque<FromBrain>,
    ready: Ready,
}

impl Session {
    fn start(brain: &Path, data: &Path, libmpv: &str) -> Self {
        let files = BrainFiles {
            brain: brain.to_path_buf(),
            logs: data.join("logs"),
            java_options: vec!["-Dyuma.offline=true".to_string()],
        };
        let (woken, wakes) = channel();
        let begin = Instant::now();
        let bridge = Bridge::launch(
            &files,
            &options(data, libmpv),
            Box::new(move || {
                let _ = woken.send(());
            }),
        )
        .unwrap_or_else(|error| panic!("{error}"));
        let mut waiting = VecDeque::new();
        let ready = loop {
            match waiting.pop_front() {
                Some(FromBrain::Ready(event)) => break event.ready,
                Some(other) => panic!("before \"ready\": {other:?}"),
                None => {
                    wakes.recv_timeout(Duration::from_secs(40)).expect("the brain did not answer");
                    waiting.extend(bridge.take());
                }
            }
        };
        check(true, "the brain is ready");
        println!("     ready after {} ms", begin.elapsed().as_millis());
        Self { bridge, wakes, waiting, ready }
    }

    /// The next message [pick] takes, skipping others; none after 40 seconds.
    fn until<T>(&mut self, mut pick: impl FnMut(&FromBrain) -> Option<T>) -> Option<T> {
        let end = Instant::now() + Duration::from_secs(40);
        loop {
            while let Some(message) = self.waiting.pop_front() {
                if let Some(found) = pick(&message) {
                    return Some(found);
                }
            }
            self.wakes.recv_timeout(end.saturating_duration_since(Instant::now())).ok()?;
            self.waiting.extend(self.bridge.take());
        }
    }

    fn send(&self, command: Command) {
        self.bridge.send(&ToBrain::Do(command));
    }

    /// Asks the echo question; true when the same text comes back.
    fn echoes(&mut self, req: u32, text: &str) -> bool {
        self.bridge.send(&ToBrain::Ask(Ask::Echo { req, text: text.to_string() }));
        self.until(|m| match m {
            FromBrain::Answer(a) if a.re == req => Some(a.v["text"] == text),
            _ => None,
        }) == Some(true)
    }

    fn topic_text(&mut self, sub: u32, text: &str) -> bool {
        self.until(|m| match m {
            FromBrain::Topic(t) if t.sub == sub && t.v["text"] == text => Some(()),
            _ => None,
        })
        .is_some()
    }

    fn stop(mut self) {
        let begin = Instant::now();
        let answered = self.bridge.stop(Duration::from_secs(3));
        check(answered, "stop is answered within 3 s");
        println!("     stopped after {} ms", begin.elapsed().as_millis());
        let stopped = self.until(|m| matches!(m, FromBrain::Stopped(_)).then_some(()));
        check(stopped.is_some(), "and says \"stopped\"");
    }
}

fn run_phase(phase: &str, brain: &Path, data: &Path, libmpv: &str) {
    let mut session = Session::start(brain, data, libmpv);
    match phase {
        "first" => first(&mut session),
        "again" => again(&session.ready),
        _ => panic!("no such phase"),
    }
    session.stop();
}

fn first(session: &mut Session) {
    let letters = "Ünï 日本 🎵 العربية 𝄞";
    session.bridge.send(&ToBrain::Watch(Watch::Echo { sub: 1 }));
    session.send(Command::Echo { text: letters.to_string() });
    check(session.topic_text(1, letters), "letters and emoji come back unchanged");

    storm(session);

    let big = "é🎵x".repeat(2 * 1024 * 1024 / 7 + 1);
    check(session.echoes(2, &big), "a 2 MB message there and back");

    session.bridge.send_raw(b"{not json".to_vec());
    session.bridge.send_raw(br#"{"do":"nonsense"}"#.to_vec());
    session.send(Command::TestFail);
    check(session.echoes(3, "still here"), "bad JSON, an unknown command and an error: still working");

    session.bridge.send(&ToBrain::Ask(Ask::TestFail { req: 4 }));
    let error = session.until(|m| match m {
        FromBrain::AnswerError(a) if a.re == 4 => Some(a.error.clone()),
        _ => None,
    });
    check(error.as_deref() == Some("UNKNOWN"), "a failed question is answered with an error");

    clock(session);

    session.send(Command::TestNeed { text: "please".to_string() });
    let req = session.until(|m| match m {
        FromBrain::Need(need) if need.v["text"] == "please" => Some(need.req),
        _ => None,
    });
    if let Some(req) = req {
        session.send(Command::Reply { req, v: serde_json::json!({ "text": "done" }) });
    }
    check(req.is_some() && session.topic_text(1, "done"), "a need is answered by a reply");

    session.send(Command::Shown);
    check(session.echoes(5, "shown"), "after \"shown\": still working");

    send_while_cleaning(session);
    settings_theme_notices(session);
}

/// Ten settings (and a password) of every kind, as JSON texts.
const SETTINGS: [(&str, &str); 11] = [
    ("darkMode", r#""ON""#),
    ("pureBlack", "true"),
    ("blurRadius", "12.5"),
    ("playerVolume", "0.5"),
    ("historyDuration", "45"),
    ("hideExplicit", "true"),
    ("appLanguage", r#""ms""#),
    ("contentCountry", r#""MY""#),
    ("sponsorBlockCategories", r#"["intro","sponsor"]"#),
    ("proxyHost", r#""proxy.example.invalid""#),
    ("proxyPassword", r#""made-up-password""#),
];

fn json(text: &str) -> serde_json::Value {
    serde_json::from_str(text).expect("JSON")
}

/// True when the settings hold every value of [`SETTINGS`], the password only as "set".
fn has_all(values: &SettingsValue) -> bool {
    SETTINGS.iter().all(|(name, value)| match *name {
        "proxyPassword" => values.secrets_set.get(*name) == Some(&true) && !values.values.contains_key(*name),
        _ => values.values.get(*name) == Some(&json(value)),
    })
}

fn settings_theme_notices(session: &mut Session) {
    session.bridge.send(&ToBrain::Watch(Watch::Settings { sub: 7 }));
    for (name, value) in SETTINGS {
        session.send(Command::Set { key: name.to_string(), value: json(value) });
    }
    let mut leaked = false;
    let changed = session.until(|m| match m {
        FromBrain::Topic(t) if t.sub == 7 => {
            leaked |= t.v.to_string().contains("made-up-password");
            let values: SettingsValue = serde_json::from_value(t.v.clone()).ok()?;
            has_all(&values).then_some(values.language.tag)
        }
        _ => None,
    });
    check(changed.as_deref() == Some("ms"), "ten settings changed, and the language with them");
    check(!leaked, "the password does not leave the brain");

    session.bridge.send(&ToBrain::Watch(Watch::Theme { sub: 8 }));
    let theme = |session: &mut Session| {
        session.until(|m| match m {
            FromBrain::Topic(t) if t.sub == 8 => serde_json::from_value::<ThemeValue>(t.v.clone()).ok(),
            _ => None,
        })
    };
    let before = theme(session);
    session.send(Command::Seed { color: Some("#FF0000FF".to_string()) });
    let after = theme(session);
    check(
        matches!(&before, Some(t) if t.dark && t.colors["surface"] == "#FF000000")
            && matches!((&before, &after), (Some(a), Some(b)) if a.colors["primary"] != b.colors["primary"]),
        "the theme: pure black, and the cover's colour changes it",
    );

    session.bridge.send(&ToBrain::Watch(Watch::Notices { sub: 9 }));
    session.send(Command::TestNotice { title: "日本 🎵".to_string() });
    let notice = session.until(|m| match m {
        FromBrain::Topic(t) if t.sub == 9 => serde_json::from_value::<NoticeValue>(t.v.clone()).ok(),
        _ => None,
    });
    check(
        matches!(&notice, Some(n) if n.code == "desktop_song_skipped" && n.args == ["日本 🎵"]),
        "a notice arrives as the name of a text and its values",
    );

    // Asked for and then "stop" at once: it has to be saved all the same.
    session.send(Command::Set { key: "autoLoadMore".to_string(), value: json("false") });
}

/// After the restart.
fn again(ready: &Ready) {
    check(has_all(&ready.settings), "the settings are back after a restart");
    check(ready.settings.values["autoLoadMore"] == json("false"), "also the one saved just before \"stop\"");
    check(ready.settings.language.tag == "ms" && ready.theme.dark, "\"ready\" carries language and theme");
}

/// 1,000 messages from 8 of Java's threads.
fn storm(session: &mut Session) {
    const THREADS: u32 = 8;
    const EACH: u32 = 125;
    session.send(Command::TestStorm { threads: THREADS, count: EACH });
    let mut next = [0u32; THREADS as usize];
    let mut in_order = true;
    let mut seen = 0;
    session.until(|m| {
        if let FromBrain::Storm(s) = m {
            let thread = s.storm.thread as usize;
            in_order &= next.get(thread) == Some(&s.storm.n);
            if let Some(next) = next.get_mut(thread) {
                *next += 1;
            }
            seen += 1;
        }
        (seen == THREADS * EACH).then_some(())
    });
    check(seen == THREADS * EACH && in_order, "1,000 messages from 8 threads: all, in order per thread");
}

/// A topic that changes faster than it is sent.
fn clock(session: &mut Session) {
    session.bridge.send(&ToBrain::Watch(Watch::Clock { sub: 6, every_ms: 2, count: 200 }));
    let mut values = Vec::new();
    session.until(|m| match m {
        FromBrain::Topic(t) if t.sub == 6 => {
            values.push(t.v["n"].as_u64().unwrap_or(0));
            (values.last() == Some(&200)).then_some(())
        }
        _ => None,
    });
    session.bridge.send(&ToBrain::Unwatch(Unwatch { unwatch: 6 }));
    let ordered = values.windows(2).all(|w| w[0] < w[1]);
    check(
        values.last() == Some(&200) && ordered && values.len() < 60,
        &format!("200 quick changes joined into {} messages, the last one arrives", values.len()),
    );
}

/// The window's thread must not wait while Java cleans up.
fn send_while_cleaning(session: &mut Session) {
    const TIMES: u32 = 100;
    session.send(Command::TestGc { times: TIMES });
    let message = ToBrain::Do(Command::Echo { text: "busy".to_string() });
    let mut times: Vec<Duration> = (0..3000)
        .map(|_| {
            let begin = Instant::now();
            session.bridge.send(&message);
            let took = begin.elapsed();
            while begin.elapsed() < Duration::from_micros(300) {
                std::hint::spin_loop();
            }
            took
        })
        .collect();
    times.sort();
    let (most, worst) = (times[times.len() * 99 / 100], times[times.len() - 1]);
    let micro = |d: Duration| d.as_secs_f64() * 1e6;
    check(
        most < Duration::from_micros(50),
        &format!(
            "sending while Java cleans up: 99 of 100 under {:.1} µs (worst {:.0} µs), limit 50 µs",
            micro(most),
            micro(worst)
        ),
    );
    // Waited for, so that the next check does not meet a Java that is still cleaning.
    let done = session.until(|m| matches!(m, FromBrain::Storm(s) if s.storm.n == TIMES).then_some(()));
    check(done.is_some(), "the cleaning ran to its end");
}
