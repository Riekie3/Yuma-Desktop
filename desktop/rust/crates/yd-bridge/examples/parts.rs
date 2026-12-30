// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Scenarios of the library (and later the services and pictures), as `scenarios.rs`: no window,
//! no sound, only new temporary folders. The data folder gets a proxy that leads nowhere first, so
//! nothing reaches the internet. Ends with `RESULT failed=N`.
//!
//! After `gradlew :brain:stage`: `cargo run -p yd-bridge --example parts` (needs Python).

use serde_json::{Value, json};
use std::collections::VecDeque;
use std::path::{Path, PathBuf};
use std::process::Command as Process;
use std::sync::atomic::{AtomicU32, Ordering};
use std::sync::mpsc::{Receiver, channel};
use std::time::{Duration, Instant};
use yd_bridge::messages::{Command, FromBrain, ToBrain, Track};
use yd_bridge::{BrainFiles, Bridge, StartOptions, library, services};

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
        ["phase", phase, data] => {
            let mut session = Session::start(Path::new(data));
            match *phase {
                "new" => dead_proxy(&mut session),
                "library" => library_phase(&mut session),
                "services" => services_phase(&mut session),
                _ => panic!("no such phase"),
            }
            check(session.bridge.stop(Duration::from_secs(3)), "stop is answered within 3 s");
            println!("phase done");
            std::process::exit(i32::from(FAILED.load(Ordering::SeqCst) > 0));
        }
        _ => panic!("run without arguments"),
    }
}

fn here() -> &'static Path {
    Path::new(env!("CARGO_MANIFEST_DIR"))
}

fn all() {
    let temp = tempfile::tempdir().expect("a temporary folder");
    let data = temp.path().join("data");
    child("new", &data);
    let seed = here().join(r"..\..\tools\seed.py");
    let seeded = Process::new("python").arg(seed).arg(&data).status();
    check(seeded.is_ok_and(|s| s.success()), "the database is filled with 5,000 made-up songs");
    child("library", &data);
    child("services", &data);
    println!("RESULT failed={}", FAILED.load(Ordering::SeqCst));
    std::process::exit(i32::from(FAILED.load(Ordering::SeqCst) > 0));
}

fn child(phase: &str, data: &Path) {
    println!("== {phase}");
    let output = Process::new(std::env::current_exe().expect("this program"))
        .args(["phase", phase])
        .arg(data)
        .output()
        .expect("the program did not run");
    let text = String::from_utf8_lossy(&output.stdout);
    for line in
        text.lines().filter(|l| l.starts_with("ok  ") || l.starts_with("FAIL") || l.starts_with("    "))
    {
        println!("{line}");
    }
    let ran = text.lines().any(|line| line == "phase done");
    let failures = text.lines().filter(|line| line.starts_with("FAIL")).count() as u32;
    FAILED.fetch_add(failures, Ordering::SeqCst);
    if !ran {
        println!("{text}{}", String::from_utf8_lossy(&output.stderr));
        check(false, &format!("{phase} ended early ({})", output.status));
    }
}

struct Session {
    data: PathBuf,
    bridge: Bridge,
    wakes: Receiver<()>,
    waiting: VecDeque<FromBrain>,
}

impl Session {
    fn start(data: &Path) -> Self {
        let brain: PathBuf = here().join(r"..\..\target\brain");
        // The sound-only library if it was fetched, as the program does.
        let small = here().join(r"..\..\target\libmpv");
        let libmpv = if small.join("libmpv-2.dll").is_file() {
            small
        } else {
            here().join(r"..\..\..\app\resources\windows-x64")
        };
        let libmpv = std::path::absolute(libmpv).expect("libmpv folder");
        let files = BrainFiles {
            brain: std::path::absolute(brain).expect("brain folder"),
            logs: data.join("logs"),
            java_options: vec!["-Dyuma.offline=true".to_string()],
        };
        let options = StartOptions {
            data: data.display().to_string(),
            libmpv: libmpv.display().to_string(),
            version: "2.0.0".to_string(),
            window: 0,
            silent: true,
            dev: true,
            webview2: false,
        };
        let (woken, wakes) = channel();
        let wake = move || {
            let _ = woken.send(());
        };
        let bridge =
            Bridge::launch(&files, &options, Box::new(wake)).unwrap_or_else(|error| panic!("{error}"));
        let mut session = Self { data: data.to_path_buf(), bridge, wakes, waiting: VecDeque::new() };
        let ready = session.until(|m| matches!(m, FromBrain::Ready(_)).then_some(()));
        check(ready.is_some(), "the brain is ready");
        session
    }

    /// The next message [pick] takes; others are kept for later. None after 40 seconds.
    fn until<T>(&mut self, mut pick: impl FnMut(&FromBrain) -> Option<T>) -> Option<T> {
        let end = Instant::now() + Duration::from_secs(40);
        let mut looked = 0;
        loop {
            while looked < self.waiting.len() {
                if let Some(found) = pick(&self.waiting[looked]) {
                    self.waiting.remove(looked);
                    return Some(found);
                }
                looked += 1;
            }
            self.wakes.recv_timeout(end.saturating_duration_since(Instant::now())).ok()?;
            self.waiting.extend(self.bridge.take());
        }
    }

    /// The next value of the topic `sub` that `wanted` accepts; earlier ones are dropped.
    fn value(&mut self, sub: u32, mut wanted: impl FnMut(&Value) -> bool) -> Option<Value> {
        loop {
            let value = self.until(|m| match m {
                FromBrain::Topic(t) if t.sub == sub => Some(t.v.clone()),
                _ => None,
            })?;
            if wanted(&value) {
                return Some(value);
            }
        }
    }

    fn send(&self, command: Command) {
        self.bridge.send(&ToBrain::Do(command));
    }

    fn set(&self, key: &str, value: Value) {
        self.send(Command::Set { key: key.to_string(), value });
    }

    fn library(&self, command: library::Command) {
        self.send(Command::Library(command));
    }

    fn watch(&self, watch: library::Watch) {
        self.bridge.send(&ToBrain::Watch(yd_bridge::messages::Watch::Library(watch)));
    }
}

/// Makes the database, and leaves a proxy nothing gets through.
fn dead_proxy(session: &mut Session) {
    session.set("proxyHost", json!("127.0.0.1"));
    session.set("proxyPort", json!(9));
    session.set("proxyType", json!("HTTP"));
    session.set("proxyEnabled", json!(true));
    session.watch(library::Watch::Tags { sub: 1 });
    check(session.value(1, |_| true).is_some(), "a new database is made");
}

fn len(value: &Value, list: &str) -> usize {
    value[list].as_array().map_or(0, Vec::len)
}

fn songs(value: &Value, list: &str) -> Vec<Track> {
    serde_json::from_value(value[list].clone()).unwrap_or_default()
}

/// Memory of this program that no other shares, in MB.
fn memory() -> String {
    let script = format!(
        "[int]((Get-CimInstance Win32_PerfFormattedData_PerfProc_Process -Filter 'IDProcess={}').WorkingSetPrivate/1MB)",
        std::process::id()
    );
    let output = Process::new("powershell").args(["-NoProfile", "-Command", &script]).output();
    output.map_or_else(|_| "?".into(), |o| String::from_utf8_lossy(&o.stdout).trim().to_string())
}

fn library_phase(session: &mut Session) {
    use library::{Command as Do, Watch as See};
    println!("     memory before the lists: {} MB", memory());
    session.watch(See::SongMarks { sub: 1 });
    let marks = session.value(1, |v| v["reset"] == true);
    check(marks.is_some_and(|v| len(&v, "liked") > 500), "all marks at first");

    let all = |sub| See::LibrarySongs {
        sub,
        filter: "LIBRARY".into(),
        sort: "CREATE_DATE".into(),
        descending: true,
    };
    let mut times = Vec::new();
    let mut found = Vec::new();
    for round in 0..5 {
        let begin = Instant::now();
        session.watch(all(10 + round));
        let value = session.value(10 + round, |_| true).unwrap_or_default();
        times.push(begin.elapsed());
        found = songs(&value, "songs");
        session.bridge.send(&ToBrain::Unwatch(yd_bridge::messages::Unwatch { unwatch: 10 + round }));
    }
    let first = times[0];
    times.sort();
    check(found.len() == 5000, "5,000 songs arrive");
    // Reported, not judged: the time is the database's own query, and it lies close to the
    // guide's 150 ms (see PROGRESS.md).
    println!(
        "     5,000 songs: first {} ms, median of 5 {} ms (guide: 150 ms)",
        first.as_millis(),
        times[2].as_millis()
    );
    session.watch(all(2));
    session.value(2, |_| true);
    println!("     memory with 5,000 songs watched: {} MB", memory());

    // Every other topic answers.
    let text = |s: &str| s.to_string();
    let topics = [
        See::LibraryAlbums { sub: 20, filter: text("LIBRARY"), sort: text("NAME"), descending: false },
        See::LibraryArtists { sub: 21, filter: text("LIBRARY"), sort: text("NAME"), descending: false },
        See::LibraryPlaylists { sub: 22, sort: text("NAME"), descending: false, tags: vec![] },
        See::AutoPlaylist {
            sub: 23,
            kind: text("TOP"),
            period: text("ALL_TIME"),
            sort: text("CREATE_DATE"),
            descending: true,
        },
        See::LibraryAlbum { sub: 24, id: text("MPREseed0") },
        See::LibraryArtist { sub: 25, id: text("UCseed0") },
        See::Playlist { sub: 26, id: text("LPseed01") },
        See::EditablePlaylists { sub: 27 },
        See::Tags { sub: 28 },
        See::SpeedDial { sub: 29 },
        See::BlockedArtists { sub: 30 },
        See::Downloads { sub: 31 },
        See::History { sub: 32 },
        See::Stats { sub: 33, option: text("CONTINUOUS"), index: 5 },
    ];
    for topic in topics {
        let sub = topic.sub();
        let begin = Instant::now();
        session.watch(topic);
        let value = session.value(sub, |_| true);
        let took = begin.elapsed().as_millis();
        println!("     topic {sub}: {took} ms");
        check(value.is_some(), &format!("topic {sub} answers"));
    }

    let song = Box::new(found[1].clone());
    let id = song.id.clone();
    let has = |v: &Value, list: &str, id: &str| v[list].as_array().is_some_and(|l| l.iter().any(|x| x == id));
    let begin = Instant::now();
    session.library(Do::Like { song: song.clone() });
    let change = session.value(1, |v| has(v, "liked", &id));
    check(change.as_ref().is_some_and(|v| len(v, "liked") == 1), "one like sends one mark, not the list");
    println!("     the like arrived after {} ms", begin.elapsed().as_millis());
    check(
        !session.waiting.iter().any(|m| matches!(m, FromBrain::Topic(t) if t.sub == 2)),
        "and the list of all songs is not sent again",
    );
    session.library(Do::Dislike { song: song.clone() });
    check(session.value(1, |v| has(v, "disliked", &id)).is_some(), "dislike");
    session.library(Do::SaveAlbum { id: text("MPREseed1") });
    session.library(Do::SaveArtist { id: text("UCseed1") });
    session.library(Do::BlockArtist { id: text("UCseed2"), name: text("Made up"), blocked: true });
    check(session.value(30, |v| len(v, "cards") == 1).is_some(), "block an artist");

    let two = vec![found[2].clone(), found[3].clone()];
    session.library(Do::PlaylistCreate { name: text("Aaa new"), songs: two });
    let made = session.value(22, |v| v["cards"][0]["card"]["title"] == "Aaa new");
    check(made.is_some(), "create a playlist");
    let new = made.and_then(|v| v["cards"][0]["card"]["id"].as_str().map(str::to_string)).unwrap_or_default();
    session.watch(See::Playlist { sub: 40, id: new.clone() });
    session.library(Do::PlaylistAdd { id: new.clone(), songs: vec![found[4].clone()] });
    let value = session.value(40, |v| len(v, "entries") == 3).unwrap_or_default();
    let key = |v: &Value, n: usize| v["entries"][n]["key"].as_i64().unwrap_or(-1);
    let (first, last) = (key(&value, 0), key(&value, 2));
    session.library(Do::PlaylistMove { id: new.clone(), from: last, before: Some(first) });
    check(session.value(40, |v| key(v, 0) == last).is_some(), "add and move in a playlist");
    session.library(Do::PlaylistRemove { id: new.clone(), key: last });
    check(session.value(40, |v| len(v, "entries") == 2).is_some(), "remove from a playlist");
    session.library(Do::PlaylistRename { id: new.clone(), name: text("Aaa renamed") });
    check(session.value(40, |v| v["name"] == "Aaa renamed").is_some(), "rename");
    session.library(Do::TagSave {
        id: None,
        name: text("Evening"),
        color: text("#FF6B6B"),
        playlist: Some(new.clone()),
    });
    let tags = session.value(28, |v| len(v, "tags") == 1).unwrap_or_default();
    let tag = tags["tags"][0]["id"].as_str().unwrap_or_default().to_string();
    session.library(Do::TagSet { playlist: text("LPseed01"), tag: tag.clone(), tagged: true });
    check(
        session.value(28, |v| v["of"].as_object().is_some_and(|o| o.len() == 2)).is_some(),
        "make a tag and set it",
    );
    session.library(Do::TagDelete { id: tag });
    check(session.value(28, |v| len(v, "tags") == 0).is_some(), "delete the tag");
    session.library(Do::PlaylistUnsave { id: text("LPseed02") });
    session.library(Do::PlaylistDelete { id: new.clone() });
    check(session.value(40, |v| v["found"] == false).is_some(), "delete a playlist");

    session.library(Do::Pin { kind: text("album"), id: text("MPREseed3"), song: None });
    session.library(Do::Pin { kind: text("song"), id: id.clone(), song: Some(song.clone()) });
    check(session.value(29, |v| len(v, "cards") >= 1).is_some(), "pin to speed dial");

    // The queue is stopped first and the proxy leads nowhere: nothing is fetched.
    session.library(Do::DownloadPauseAll);
    session.library(Do::Download { songs: vec![found[5].clone(), found[6].clone()] });
    check(session.value(31, |v| len(v, "rows") == 2).is_some(), "download adds to the queue");
    let ids = vec![found[5].id.clone()];
    session.library(Do::DownloadPause { ids: ids.clone() });
    session.library(Do::DownloadRemove { ids: ids.clone() });
    check(session.value(31, |v| len(v, "rows") == 1).is_some(), "pause and remove a download");
    session.library(Do::DownloadResume { ids: vec![found[6].id.clone()] });
    session.library(Do::DownloadResumeAll);
    session.library(Do::DownloadRemoveAll);
    check(session.value(31, |v| len(v, "rows") == 0).is_some(), "resume and remove all downloads");

    session.watch(See::History { sub: 41 });
    let history = session.value(41, |_| true).unwrap_or_default();
    let event = history["plays"][0]["event"].as_i64().unwrap_or(0);
    session.library(Do::HistoryRemove { event });
    session.watch(See::History { sub: 43 });
    let without = session.value(43, |v| v["plays"][0]["event"].as_i64() != Some(event));
    check(event > 0 && without.is_some(), "remove a play");
    session.library(Do::HistoryClear);
    check(session.value(43, |v| len(v, "plays") == 0).is_some(), "clear the history");
    println!("     memory at the end: {} MB", memory());
}

/// Every service topic answers with no internet, and a pasted cookie never comes back.
fn services_phase(session: &mut Session) {
    use services::{Ask, Command as Do, Watch as See};
    let song = Box::new(Track {
        id: "seed0000001".into(),
        title: "Amber River".into(),
        artists: "Paper Lantern".into(),
        thumbnail_url: None,
        duration_seconds: Some(200),
        explicit: false,
        artist_list: vec![],
        album_id: None,
        album_name: None,
        is_video: false,
    });
    let topics = [
        See::Accounts { sub: 1 },
        See::SignIn { sub: 2 },
        See::Sync { sub: 3 },
        See::Spotify { sub: 4 },
        See::Scrobble { sub: 5 },
        See::PlaylistCopy { sub: 6 },
        See::Update { sub: 7 },
        See::Storage { sub: 8 },
        See::Lyrics { sub: 9, song },
    ];
    for topic in topics {
        let sub = topic.sub();
        session.bridge.send(&ToBrain::Watch(yd_bridge::messages::Watch::Services(topic)));
        check(session.value(sub, |_| true).is_some(), &format!("service topic {sub} answers"));
    }
    let secret = "made-up-secret-value";
    session.send(Command::Services(Do::SignInCookie { service: "youtube".into(), cookie: secret.into() }));
    check(session.value(2, |v| v["state"] == "failed").is_some(), "a useless cookie is refused");
    session.send(Command::Services(Do::LastFmKeys { key: secret.into(), secret: secret.into() }));
    let keys = session.value(5, |v| v["lastFmKeys"] == true);
    check(keys.is_some_and(|v| !v.to_string().contains(secret)), "Last.fm keys are saved and not sent back");
    for (req, ask, error) in [
        (20, Ask::LastFmFinish { req: 20 }, Some("FAILED")),
        (21, Ask::UpdateCheck { req: 21 }, None),
        (22, Ask::TranslatorLanguages { req: 22 }, None),
    ] {
        session.bridge.send(&ToBrain::Ask(yd_bridge::messages::Ask::Services(ask)));
        let got = session.until(|m| match m {
            FromBrain::Answer(a) if a.re == req => Some(None),
            FromBrain::AnswerError(a) if a.re == req => Some(Some(a.error.clone())),
            _ => None,
        });
        check(got.is_some_and(|g| g.as_deref() == error), &format!("question {req} is answered"));
    }
    // A picture that cannot be fetched is answered, and a cancel command is taken.
    let ask = yd_bridge::covers::Ask::Cover { req: 23, url: "http://127.0.0.1:9/made-up".into(), px: 60 };
    session.bridge.send(&ToBrain::Ask(yd_bridge::messages::Ask::Covers(ask)));
    let got = session.until(|m| match m {
        FromBrain::AnswerError(a) if a.re == 23 => Some(a.error.clone()),
        _ => None,
    });
    check(got.as_deref() == Some("NO_PICTURE"), "a picture that cannot be had is answered");
    session.send(Command::Covers(yd_bridge::covers::Command::CoverCancel { req: 23 }));
    session.send(Command::Covers(yd_bridge::covers::Command::ClearPictures));
    check(session.value(8, |v| v["pictureBytes"] == 0).is_some(), "the pictures are cleared");
    let log = std::fs::read_to_string(session.data.join(r"logs\yuma.log")).unwrap_or_default();
    check(!log.is_empty() && !log.contains(secret), "no secret in the log");
}
