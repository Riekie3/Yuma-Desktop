// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! The live checks of R1.4 and R1.5 with the real Java and the real YouTube: silent, no window, a
//! new temporary data folder, and as few requests as will do. Not part of `check.ps1`.
//!
//! After `gradlew :brain:stage`: `cargo run -p yd-bridge --example live_s3 -- player` (or `-- pages`)

use std::collections::VecDeque;
use std::path::Path;
use std::sync::mpsc::{Receiver, channel};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};
use yd_bridge::messages::*;
use yd_bridge::{BrainFiles, Bridge, FromBrain, StartOptions, ToBrain};

fn check(ok: bool, what: &str) {
    println!("{} {what}", if ok { "ok  " } else { "FAIL" });
}

struct Session {
    bridge: Bridge,
    wakes: Receiver<()>,
    waiting: VecDeque<FromBrain>,
}

impl Session {
    fn send(&self, command: Command) {
        self.bridge.send(&ToBrain::Do(command));
    }

    fn next(&mut self, end: Instant) -> Option<FromBrain> {
        loop {
            if let Some(message) = self.waiting.pop_front() {
                return Some(message);
            }
            self.wakes.recv_timeout(end.saturating_duration_since(Instant::now())).ok()?;
            self.waiting.extend(self.bridge.take());
        }
    }

    /// The next value of the topic watched as `sub` that `wanted` accepts.
    fn topic<T: serde::de::DeserializeOwned>(&mut self, sub: u32, wanted: impl Fn(&T) -> bool) -> Option<T> {
        let end = Instant::now() + Duration::from_secs(60);
        while let Some(message) = self.next(end) {
            if let FromBrain::Topic(topic) = message
                && topic.sub == sub
            {
                match serde_json::from_value::<T>(topic.v) {
                    Ok(value) if wanted(&value) => return Some(value),
                    Ok(_) => {}
                    Err(error) => println!("FAIL unreadable value of {sub}: {error}"),
                }
            }
        }
        None
    }
}

fn now_ms() -> i64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_millis() as i64)
}

fn main() {
    let part = std::env::args().nth(1).unwrap_or_default();
    let here = Path::new(env!("CARGO_MANIFEST_DIR"));
    let temp = tempfile::tempdir().expect("a temporary folder");
    let data = temp.path().join("data");
    let files = BrainFiles {
        brain: here.join(r"..\..\target\brain"),
        logs: data.join("logs"),
        java_options: Vec::new(),
    };
    let options = StartOptions {
        data: data.display().to_string(),
        libmpv: std::path::absolute(here.join(r"..\..\..\app\resources\windows-x64"))
            .expect("libmpv folder")
            .display()
            .to_string(),
        version: "2.0.0".to_string(),
        window: 0,
        silent: true,
        dev: true,
        webview2: false,
    };
    let (woken, wakes) = channel();
    let bridge = Bridge::launch(
        &files,
        &options,
        Box::new(move || {
            let _ = woken.send(());
        }),
    )
    .unwrap_or_else(|error| panic!("{error}"));
    let mut session = Session { bridge, wakes, waiting: VecDeque::new() };
    session.send(Command::Set { key: "autoLoadMore".to_string(), value: false.into() });

    match part.as_str() {
        "player" => player(&mut session),
        "pages" => pages(&mut session),
        _ => println!("say which part: player or pages"),
    }

    check(session.bridge.stop(Duration::from_secs(3)), "stopped");
    let log = std::fs::read_to_string(data.join(r"logs\yuma.log")).unwrap_or_default();
    for line in log.lines().filter(|l| l.contains(" WARN ") || l.contains(" ERROR ")).take(20) {
        // Without anything after a "?": stream addresses never get printed.
        println!("     log: {}", line.split('?').next().unwrap_or_default());
    }
    std::process::exit(0);
}

/// Follows the position for `seconds`, and returns how far the window's own clock was off at most.
fn follow(session: &mut Session, last: &mut PositionValue, seconds: u64) -> (i64, u32) {
    let end = Instant::now() + Duration::from_secs(seconds);
    let (mut worst, mut messages) = (0, 0);
    while let Some(message) = session.next(end) {
        if let FromBrain::Topic(topic) = message
            && topic.sub == 2
            && let Ok(value) = serde_json::from_value::<PositionValue>(topic.v)
        {
            if last.playing && value.playing {
                worst = worst.max((last.at(value.at_ms) - value.position_ms).abs());
            }
            messages += 1;
            *last = value;
        }
    }
    (worst, messages)
}

fn player(session: &mut Session) {
    session.bridge.send(&ToBrain::Watch(Watch::Player(PlayerWatch::Player { sub: 1 })));
    session.bridge.send(&ToBrain::Watch(Watch::Player(PlayerWatch::Position { sub: 2 })));
    // A long-standing public song, asked for by its id: no search needed.
    let track = Track {
        id: "dQw4w9WgXcQ".to_string(),
        title: "Never Gonna Give You Up".to_string(),
        artists: "Rick Astley".to_string(),
        thumbnail_url: None,
        duration_seconds: Some(213),
        explicit: false,
        artist_list: Vec::new(),
        album_id: None,
        album_name: None,
        is_video: false,
    };
    let began = Instant::now();
    session.send(Command::Player(PlayerCommand::Play { tracks: vec![track], index: 0 }));
    let playing = session.topic(2, |p: &PositionValue| p.playing && p.position_ms > 0);
    let Some(mut last) = playing else {
        let state = session.topic(1, |_: &PlayerValue| true);
        check(false, &format!("the song plays ({:?})", state.map(|s| (s.status, s.problem))));
        return;
    };
    check(true, &format!("one real song plays, silent, after {} ms", began.elapsed().as_millis()));

    let (worst, messages) = follow(session, &mut last, 12);
    check(
        worst <= 150 && messages >= 8,
        &format!("12 s of playing: {messages} position messages, the clock at most {worst} ms off"),
    );

    session.send(Command::Player(PlayerCommand::Seek { ms: 90_000 }));
    let sought = session.topic(2, |p: &PositionValue| p.playing && p.position_ms >= 90_000);
    check(sought.is_some(), "it seeks");
    if let Some(value) = sought {
        last = value;
    }
    let (worst, messages) = follow(session, &mut last, 8);
    check(
        worst <= 150 && last.position_ms > 95_000,
        &format!("after the seek: {messages} messages, at most {worst} ms off"),
    );

    session.send(Command::Player(PlayerCommand::PlayPause));
    let paused = session.topic(2, |p: &PositionValue| !p.playing);
    let Some(mut last) = paused else {
        check(false, "it pauses");
        return;
    };
    let held = last.at(now_ms());
    let (_, messages) = follow(session, &mut last, 3);
    check(
        (last.position_ms - held).abs() <= 150 && !last.playing,
        &format!(
            "it pauses: {messages} more messages in 3 s, the place moved {} ms",
            last.position_ms - held
        ),
    );
}

/// Home, one search, one album.
fn pages(session: &mut Session) {
    let began = Instant::now();
    session.bridge.send(&ToBrain::Watch(Watch::Page(PageWatch::Home { sub: 3 })));
    let home = session.topic(3, |p: &PageValue<HomeValue>| !p.loading);
    let rows = home.as_ref().and_then(|p| p.value.as_ref()).map_or(0, |v| v.sections.len());
    check(
        rows > 0 && home.as_ref().is_some_and(|p| !p.failed),
        &format!("Home: {rows} rows after {} ms", began.elapsed().as_millis()),
    );
    session.bridge.send(&ToBrain::Unwatch(Unwatch { unwatch: 3 }));

    session.bridge.send(&ToBrain::Watch(Watch::Page(PageWatch::Search { sub: 4 })));
    session.send(Command::Page(PageCommand::SearchSubmit { text: Some("daft punk get lucky".to_string()) }));
    let found = session.topic(4, |p: &PageValue<SearchValue>| {
        !p.loading && p.value.as_ref().is_some_and(|v| v.show_results && !v.items.is_empty())
    });
    let items = found.and_then(|p| p.value).map_or_else(Vec::new, |v| v.items);
    check(!items.is_empty(), &format!("one search: {} songs", items.len()));
    let album = items.iter().find_map(|card| match &card.click {
        Click::Play { track } => track.album_id.clone(),
        _ => None,
    });
    let Some(id) = album else {
        check(false, "a result names its album");
        return;
    };

    session.bridge.send(&ToBrain::Watch(Watch::Page(PageWatch::Album { sub: 5, id })));
    let opened = session.topic(5, |p: &PageValue<AlbumValue>| !p.loading);
    match opened.and_then(|p| p.value) {
        Some(album) => check(
            !album.songs.is_empty(),
            &format!("one album: {} songs, {} s", album.songs.len(), album.seconds),
        ),
        None => check(false, "the album opens"),
    }
}
