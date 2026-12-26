// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! The messages of the library, history, stats and downloads. The other half is
//! `desktop/brain/src/main/kotlin/LibraryWire.kt`; `tests/wire_parts.rs` keeps the two in step.
//! The sort names are those of the Kotlin enums, such as "CREATE_DATE".

use crate::messages::{Card, Track};
use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;

/// `{"watch":"…","sub":7}`
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "watch", rename_all = "snake_case", deny_unknown_fields)]
pub enum Watch {
    LibrarySongs {
        sub: u32,
        filter: String,
        sort: String,
        descending: bool,
    },
    LibraryAlbums {
        sub: u32,
        filter: String,
        sort: String,
        descending: bool,
    },
    LibraryArtists {
        sub: u32,
        filter: String,
        sort: String,
        descending: bool,
    },
    LibraryPlaylists {
        sub: u32,
        sort: String,
        descending: bool,
        tags: Vec<String>,
    },
    /// `kind`: LIKED, TOP, DOWNLOADED or DISLIKED.
    AutoPlaylist {
        sub: u32,
        kind: String,
        period: String,
        sort: String,
        descending: bool,
    },
    LibraryAlbum {
        sub: u32,
        id: String,
    },
    LibraryArtist {
        sub: u32,
        id: String,
    },
    Playlist {
        sub: u32,
        id: String,
    },
    EditablePlaylists {
        sub: u32,
    },
    Tags {
        sub: u32,
    },
    SpeedDial {
        sub: u32,
    },
    BlockedArtists {
        sub: u32,
    },
    /// First all marks, then only what changed: every value counts.
    SongMarks {
        sub: u32,
    },
    Downloads {
        sub: u32,
    },
    History {
        sub: u32,
    },
    Stats {
        sub: u32,
        option: String,
        index: u32,
    },
}

impl Watch {
    pub fn sub(&self) -> u32 {
        match self {
            Self::LibrarySongs { sub, .. }
            | Self::LibraryAlbums { sub, .. }
            | Self::LibraryArtists { sub, .. }
            | Self::LibraryPlaylists { sub, .. }
            | Self::AutoPlaylist { sub, .. }
            | Self::LibraryAlbum { sub, .. }
            | Self::LibraryArtist { sub, .. }
            | Self::Playlist { sub, .. }
            | Self::EditablePlaylists { sub }
            | Self::Tags { sub }
            | Self::SpeedDial { sub }
            | Self::BlockedArtists { sub }
            | Self::SongMarks { sub }
            | Self::Downloads { sub }
            | Self::History { sub }
            | Self::Stats { sub, .. } => *sub,
        }
    }
}

/// `{"do":"…"}`
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "do", rename_all = "snake_case", deny_unknown_fields)]
pub enum Command {
    Like {
        song: Box<Track>,
    },
    Dislike {
        song: Box<Track>,
    },
    SaveAlbum {
        id: String,
    },
    SaveArtist {
        id: String,
    },
    BlockArtist {
        id: String,
        name: String,
        blocked: bool,
    },
    PlaylistCreate {
        name: String,
        songs: Vec<Track>,
    },
    PlaylistRename {
        id: String,
        name: String,
    },
    PlaylistDelete {
        id: String,
    },
    PlaylistUnsave {
        id: String,
    },
    PlaylistAdd {
        id: String,
        songs: Vec<Track>,
    },
    PlaylistRemove {
        id: String,
        key: i64,
    },
    /// `before`: the entry to stand in front of; `None`: the end.
    PlaylistMove {
        id: String,
        from: i64,
        before: Option<i64>,
    },
    /// `id` `None`: a new tag.
    TagSave {
        id: Option<String>,
        name: String,
        color: String,
        playlist: Option<String>,
    },
    TagDelete {
        id: String,
    },
    TagSet {
        playlist: String,
        tag: String,
        tagged: bool,
    },
    /// Pins or unpins; `kind` is "song", "album", "artist" or "playlist".
    Pin {
        kind: String,
        id: String,
        song: Option<Box<Track>>,
    },
    Download {
        songs: Vec<Track>,
    },
    DownloadPause {
        ids: Vec<String>,
    },
    DownloadResume {
        ids: Vec<String>,
    },
    DownloadRemove {
        ids: Vec<String>,
    },
    DownloadPauseAll,
    DownloadResumeAll,
    DownloadRemoveAll,
    HistoryRemove {
        event: i64,
    },
    HistoryClear,
}

// Values.

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct SongsValue {
    pub title: Option<String>,
    pub songs: Vec<Track>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct CardsValue {
    pub cards: Vec<Card>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct PlaylistCard {
    pub card: Card,
    pub pictures: Vec<String>,
    pub browse_id: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct PlaylistsValue {
    pub cards: Vec<PlaylistCard>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct PinCard {
    pub kind: String,
    pub card: Card,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct PinsValue {
    pub cards: Vec<PinCard>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct PlaylistEntry {
    pub key: i64,
    pub song: Track,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct PlaylistValue {
    pub found: bool,
    pub name: String,
    pub editable: bool,
    pub browse_id: Option<String>,
    pub picture: Option<String>,
    pub entries: Vec<PlaylistEntry>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct TagValue {
    pub id: String,
    pub name: String,
    pub color: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct TagsValue {
    pub tags: Vec<TagValue>,
    /// Playlist id to the ids of its tags.
    pub of: BTreeMap<String, Vec<String>>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum MarkState {
    Waiting,
    Running,
    Paused,
    Failed,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct WaitingMark {
    pub id: String,
    pub mark: MarkState,
    pub percent: Option<u32>,
}

/// Apply to what is known; with `reset`, to nothing.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct SongMarksValue {
    pub reset: bool,
    pub liked: Vec<String>,
    pub unliked: Vec<String>,
    pub disliked: Vec<String>,
    pub undisliked: Vec<String>,
    pub downloaded: Vec<String>,
    pub undownloaded: Vec<String>,
    pub waiting: Vec<WaitingMark>,
    pub settled: Vec<String>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct DownloadRow {
    pub song: Track,
    pub mark: MarkState,
    pub percent: Option<u32>,
    pub problem: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct DownloadsValue {
    pub rows: Vec<DownloadRow>,
    pub stopped: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct PlayRow {
    pub event: i64,
    /// The local day, "2026-12-25".
    pub day: String,
    /// Localized short time of day in the app's language.
    pub time: String,
    pub song: Track,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct HistoryValue {
    pub plays: Vec<PlayRow>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct RankedSong {
    pub song: Track,
    pub plays: u32,
    pub time: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct RankedCard {
    pub card: Card,
    pub plays: u32,
    pub time: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct StatsValue {
    pub steps: u32,
    pub years: Vec<i32>,
    pub plays: u32,
    pub time: String,
    pub songs: Vec<RankedSong>,
    pub artists: Vec<RankedCard>,
    pub albums: Vec<RankedCard>,
    pub by_hour: Vec<i64>,
    pub by_day: Vec<i64>,
    pub by_hour_text: Vec<String>,
    pub by_day_text: Vec<String>,
}
