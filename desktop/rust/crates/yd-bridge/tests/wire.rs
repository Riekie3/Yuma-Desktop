// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Reads every example the Kotlin test wrote into `fixtures/wire/`. A new message on either side
//! fails here until the other side knows it too.

use serde::Serialize;
use serde::de::DeserializeOwned;
use serde_json::Value;
use std::collections::BTreeSet;
use std::path::{Path, PathBuf};
use std::time::Duration;
use yd_bridge::messages::*;
use yd_bridge::{FakeBridge, FromBrain, StartOptions, ToBrain};

/// Every file there must be: one for each message, topic and shared shape.
const FILES: &[&str] = &[
    "from-brain/answer.echo.json",
    "from-brain/answer.error.json",
    "from-brain/failed.json",
    "from-brain/need.json",
    "from-brain/ready.json",
    "from-brain/stopped.json",
    "from-brain/storm.json",
    "from-brain/topic.clock.json",
    "from-brain/topic.echo.json",
    "from-brain/topic.notices.json",
    "from-brain/topic.player.json",
    "from-brain/topic.position.json",
    "from-brain/topic.queue.json",
    "from-brain/topic.settings.json",
    "from-brain/topic.theme.json",
    "shared/card.album.json",
    "shared/card.song.json",
    "shared/track.json",
    "to-brain/ask.echo.json",
    "to-brain/ask.test_fail.json",
    "to-brain/do.echo.json",
    "to-brain/do.add_to_queue.json",
    "to-brain/do.mute.json",
    "to-brain/do.next.json",
    "to-brain/do.play.json",
    "to-brain/do.play_next.json",
    "to-brain/do.play_pause.json",
    "to-brain/do.previous.json",
    "to-brain/do.queue_move.json",
    "to-brain/do.queue_move_next.json",
    "to-brain/do.queue_remove.json",
    "to-brain/do.queue_select.json",
    "to-brain/do.repeat.json",
    "to-brain/do.seek.json",
    "to-brain/do.shuffle.json",
    "to-brain/do.sleep_at_song_end.json",
    "to-brain/do.sleep_in.json",
    "to-brain/do.sleep_off.json",
    "to-brain/do.speed.json",
    "to-brain/do.volume.json",
    "to-brain/do.notice_action.json",
    "to-brain/do.reply.json",
    "to-brain/do.seed.json",
    "to-brain/do.set.json",
    "to-brain/do.set_all.json",
    "to-brain/do.shown.json",
    "to-brain/do.stop.json",
    "to-brain/do.system_theme.json",
    "to-brain/do.resumed.json",
    "to-brain/do.test_fail.json",
    "to-brain/do.test_gc.json",
    "to-brain/do.test_need.json",
    "to-brain/do.test_notice.json",
    "to-brain/do.test_po_token.json",
    "to-brain/do.test_storm.json",
    "to-brain/start-options.json",
    "to-brain/unwatch.json",
    "to-brain/watch.clock.json",
    "to-brain/watch.echo.json",
    "to-brain/watch.notices.json",
    "to-brain/watch.player.json",
    "to-brain/watch.position.json",
    "to-brain/watch.queue.json",
    "to-brain/watch.settings.json",
    "to-brain/watch.theme.json",
    "from-brain/answer.all_songs.json",
    "from-brain/answer.edit_online_playlist.json",
    "from-brain/topic.home.json",
    "from-brain/topic.search.json",
    "from-brain/topic.album.json",
    "from-brain/topic.artist.json",
    "from-brain/topic.artist_items.json",
    "from-brain/topic.online_playlist.json",
    "from-brain/topic.spotify_playlist.json",
    "from-brain/topic.explore.json",
    "from-brain/topic.new_releases.json",
    "from-brain/topic.charts.json",
    "from-brain/topic.browse.json",
    "from-brain/topic.news.json",
    "from-brain/topic.news_article.json",
    "to-brain/ask.all_songs.json",
    "to-brain/ask.edit_online_playlist.json",
    "to-brain/do.home_refresh.json",
    "to-brain/do.home_chip.json",
    "to-brain/do.home_more.json",
    "to-brain/do.search_input.json",
    "to-brain/do.search_fill.json",
    "to-brain/do.search_submit.json",
    "to-brain/do.search_tab.json",
    "to-brain/do.search_retry.json",
    "to-brain/do.search_more.json",
    "to-brain/do.search_forget.json",
    "to-brain/do.search_forget_all.json",
    "to-brain/do.page_retry.json",
    "to-brain/do.page_more.json",
    "to-brain/do.play_source.json",
    "to-brain/do.page_save.json",
    "to-brain/do.news_read.json",
    "to-brain/watch.home.json",
    "to-brain/watch.search.json",
    "to-brain/watch.album.json",
    "to-brain/watch.artist.json",
    "to-brain/watch.artist_items.json",
    "to-brain/watch.online_playlist.json",
    "to-brain/watch.spotify_playlist.json",
    "to-brain/watch.explore.json",
    "to-brain/watch.new_releases.json",
    "to-brain/watch.charts.json",
    "to-brain/watch.browse.json",
    "to-brain/watch.news.json",
    "to-brain/watch.news_article.json",
];

fn fixtures() -> PathBuf {
    Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures")
}

/// Writing what was read must give the same JSON: nothing lost, nothing made up.
fn same<T: Serialize>(read: &T, written: &Value, name: &str) {
    assert_eq!(&serde_json::to_value(read).unwrap(), written, "{name} is not read in full");
}

fn typed<T: Serialize + DeserializeOwned>(value: &Value, name: &str) {
    let read: T = serde_json::from_value(value.clone()).unwrap_or_else(|e| panic!("{name}: {e}"));
    same(&read, value, name);
}

/// The value of the page topic watched by `watch` ("home.json" or "home").
fn page_value(watch: &str, value: &Value, name: &str) {
    match watch.trim_end_matches(".json") {
        "home" => typed::<PageValue<HomeValue>>(value, name),
        "search" => typed::<PageValue<SearchValue>>(value, name),
        "album" => typed::<PageValue<AlbumValue>>(value, name),
        "artist" => typed::<PageValue<ArtistValue>>(value, name),
        "artist_items" => typed::<PageValue<ItemsValue>>(value, name),
        "online_playlist" => typed::<PageValue<PlaylistValue>>(value, name),
        "spotify_playlist" => typed::<PageValue<SpotifyValue>>(value, name),
        "explore" => typed::<PageValue<ExploreValue>>(value, name),
        "new_releases" => typed::<PageValue<ReleasesValue>>(value, name),
        "charts" => typed::<PageValue<RowsValue>>(value, name),
        "browse" => typed::<PageValue<RowsValue>>(value, name),
        "news" => typed::<PageValue<NewsValue>>(value, name),
        "news_article" => typed::<PageValue<ArticleValue>>(value, name),
        _ => panic!("{name}: no value type for this topic"),
    }
}

#[test]
fn every_message_has_a_type_and_every_type_a_message() {
    let wire = fixtures().join("wire");
    let mut found = BTreeSet::new();
    for folder in ["from-brain", "shared", "to-brain"] {
        for entry in std::fs::read_dir(wire.join(folder)).expect("run the Kotlin tests first") {
            let file = entry.unwrap().file_name().into_string().unwrap();
            found.insert(format!("{folder}/{file}"));
        }
    }
    assert_eq!(found, FILES.iter().map(|f| f.to_string()).collect(), "the list of messages changed");

    for name in FILES {
        let bytes = std::fs::read(wire.join(name)).unwrap();
        let value: Value = serde_json::from_slice(&bytes).unwrap();
        let (folder, file) = name.split_once('/').unwrap();
        match (folder, file.trim_end_matches(".json")) {
            ("to-brain", "start-options") => typed::<StartOptions>(&value, name),
            ("to-brain", _) => {
                let read = ToBrain::from_json(&bytes).unwrap_or_else(|e| panic!("{name}: {e}"));
                same(&read, &value, name);
            }
            ("from-brain", _) => {
                let read = FromBrain::from_json(&bytes).unwrap_or_else(|e| panic!("{name}: {e}"));
                same(&read, &value, name);
                match read {
                    FromBrain::Topic(topic) => match file {
                        "topic.echo.json" => typed::<EchoValue>(&topic.v, name),
                        "topic.clock.json" => typed::<ClockValue>(&topic.v, name),
                        "topic.settings.json" => typed::<SettingsValue>(&topic.v, name),
                        "topic.theme.json" => typed::<ThemeValue>(&topic.v, name),
                        "topic.notices.json" => typed::<NoticeValue>(&topic.v, name),
                        "topic.player.json" => typed::<PlayerValue>(&topic.v, name),
                        "topic.position.json" => typed::<PositionValue>(&topic.v, name),
                        "topic.queue.json" => typed::<QueueValue>(&topic.v, name),
                        _ => page_value(file.trim_start_matches("topic."), &topic.v, name),
                    },
                    FromBrain::Answer(answer) if file == "answer.all_songs.json" => {
                        typed::<SongsValue>(&answer.v, name)
                    }
                    FromBrain::Answer(answer) if file == "answer.edit_online_playlist.json" => {
                        typed::<SavedPlaylistValue>(&answer.v, name)
                    }
                    FromBrain::Answer(answer) => typed::<EchoValue>(&answer.v, name),
                    FromBrain::Need(need) => typed::<EchoValue>(&need.v, name),
                    _ => {}
                }
            }
            ("shared", "track") => typed::<Track>(&value, name),
            ("shared", _) => typed::<Card>(&value, name),
            _ => panic!("{name}: no type for this file"),
        }
    }
}

/// The pages the Kotlin test made from made-up answers: what pages are built from without Java.
#[test]
fn the_page_fixtures_are_read_in_full() {
    for watch in [
        "home",
        "search",
        "album",
        "artist",
        "artist_items",
        "online_playlist",
        "spotify_playlist",
        "explore",
        "new_releases",
        "charts",
        "browse",
        "news",
        "news_article",
    ] {
        let name = format!("{watch}.json");
        let bytes = std::fs::read(fixtures().join(&name)).expect("run the Kotlin tests first");
        page_value(watch, &serde_json::from_slice(&bytes).unwrap(), &name);
    }
}

#[test]
fn the_theme_holds_all_54_colours() {
    let bytes = std::fs::read(fixtures().join("wire/from-brain/topic.theme.json")).unwrap();
    let value: Value = serde_json::from_slice(&bytes).unwrap();
    let theme: ThemeValue = serde_json::from_value(value["v"].clone()).unwrap();
    for colors in [&theme.colors, &theme.player] {
        assert_eq!(colors.len(), 54);
        for name in ["primary", "onTertiaryFixedVariant", "surfaceContainerHigh", "rippleColor"] {
            let color = &colors[name];
            assert!(color.len() == 9 && color.starts_with('#'), "{name}: {color}");
        }
    }
}

#[test]
fn an_unknown_field_or_message_is_refused() {
    assert!(ToBrain::from_json(br#"{"do":"echo","text":"a","more":1}"#).is_err());
    assert!(ToBrain::from_json(br#"{"do":"nonsense"}"#).is_err());
    assert!(FromBrain::from_json(br#"{"sub":1,"v":{},"more":1}"#).is_err());
    assert!(FromBrain::from_json(br#"{"nonsense":1}"#).is_err());
}

#[test]
fn the_fake_brain_answers_from_the_files() {
    let (woken, wakes) = std::sync::mpsc::channel();
    let fake = FakeBridge::new(
        fixtures(),
        Box::new(move || {
            let _ = woken.send(());
        }),
    );
    assert!(wakes.recv_timeout(Duration::from_secs(1)).is_ok(), "ready did not wake");
    assert!(matches!(fake.take().as_slice(), [FromBrain::Ready(_)]));

    fake.send(&ToBrain::Watch(Watch::Echo { sub: 40 }));
    fake.send(&ToBrain::Ask(Ask::Echo { req: 41, text: "x".into() }));
    fake.send(&ToBrain::Ask(Ask::TestFail { req: 42 }));
    fake.send(&ToBrain::Do(Command::Stop));
    let said = fake.take();
    assert!(matches!(&said[0], FromBrain::Topic(t) if t.sub == 40));
    assert!(matches!(&said[1], FromBrain::Answer(a) if a.re == 41));
    assert!(matches!(&said[2], FromBrain::AnswerError(a) if a.re == 42));
    assert!(matches!(&said[3], FromBrain::Stopped(_)));
    assert_eq!(said.len(), 4);
}
