// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Reads what `PartFixturesTest` wrote: the requests in `fixtures/wire4/` and the topic values in
//! `fixtures/<topic>.json`. (The first messages are checked by `wire.rs`.)

use serde::Serialize;
use serde::de::DeserializeOwned;
use serde_json::Value;
use std::path::{Path, PathBuf};
use yd_bridge::ToBrain;
use yd_bridge::library::*;
use yd_bridge::services::*;

fn fixtures() -> PathBuf {
    Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures")
}

fn read(path: &Path) -> Value {
    serde_json::from_slice(&std::fs::read(path).expect("run the Kotlin tests first")).unwrap()
}

/// Writing what was read must give the same JSON: nothing lost, nothing made up.
fn typed<T: Serialize + DeserializeOwned>(name: &str) {
    let value = read(&fixtures().join(format!("{name}.json")));
    let read: T = serde_json::from_value(value.clone()).unwrap_or_else(|e| panic!("{name}: {e}"));
    assert_eq!(serde_json::to_value(&read).unwrap(), value, "{name} is not read in full");
}

#[test]
fn every_request_is_read_in_full() {
    let mut count = 0;
    for entry in std::fs::read_dir(fixtures().join("wire4")).expect("run the Kotlin tests first") {
        let path = entry.unwrap().path();
        let bytes = std::fs::read(&path).unwrap();
        let message = ToBrain::from_json(&bytes).unwrap_or_else(|e| panic!("{path:?}: {e}"));
        assert_eq!(serde_json::to_value(&message).unwrap(), read(&path), "{path:?}");
        count += 1;
    }
    assert!(count >= 75, "only {count} requests");
}

#[test]
fn every_library_value_is_read_in_full() {
    typed::<SongsValue>("library_songs");
    typed::<CardsValue>("library_albums");
    typed::<CardsValue>("library_artists");
    typed::<PlaylistsValue>("library_playlists");
    typed::<SongsValue>("auto_playlist");
    typed::<SongsValue>("library_album");
    typed::<SongsValue>("library_artist");
    typed::<PlaylistValue>("playlist");
    typed::<CardsValue>("editable_playlists");
    typed::<TagsValue>("tags");
    typed::<PinsValue>("speed_dial");
    typed::<CardsValue>("blocked_artists");
    typed::<SongMarksValue>("song_marks");
    typed::<DownloadsValue>("downloads");
    typed::<HistoryValue>("history");
    typed::<StatsValue>("stats");
}

#[test]
fn every_service_value_is_read_in_full() {
    typed::<LyricsValue>("lyrics");
    typed::<AccountsValue>("accounts");
    typed::<SignInValue>("signin");
    typed::<SyncValue>("sync");
    typed::<SpotifyValue>("spotify");
    typed::<ScrobbleValue>("scrobble");
    typed::<CopyValue>("playlist_copy");
    typed::<UpdateValue>("update");
    typed::<StorageValue>("storage");
}
