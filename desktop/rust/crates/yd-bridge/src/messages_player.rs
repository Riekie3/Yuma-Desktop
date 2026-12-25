// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Player and queue (R1.4). The other half is `desktop/brain/src/main/kotlin/WirePlayer.kt`.

use crate::messages::{RepeatMode, Track};
use serde::{Deserialize, Serialize};

/// A `key` names one place in the queue.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "do", rename_all = "snake_case", deny_unknown_fields)]
pub enum PlayerCommand {
    /// Replaces the queue and plays the song at `index`; -1: the first that is not disliked.
    Play {
        tracks: Vec<Track>,
        index: i32,
    },
    PlayPause,
    Next,
    Previous,
    /// Sent once, when the seek bar is let go.
    Seek {
        ms: i64,
    },
    /// 0 to 1.
    Volume {
        volume: f32,
    },
    Mute,
    Speed {
        speed: f32,
    },
    Shuffle,
    Repeat,
    QueueSelect {
        key: i64,
    },
    QueueRemove {
        key: i64,
    },
    /// `key` takes the place where `over_key` is now.
    QueueMove {
        key: i64,
        #[serde(rename = "overKey")]
        over_key: i64,
    },
    QueueMoveNext {
        key: i64,
    },
    PlayNext {
        tracks: Vec<Track>,
    },
    AddToQueue {
        tracks: Vec<Track>,
    },
    SleepIn {
        minutes: u32,
    },
    SleepAtSongEnd,
    SleepOff,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "watch", rename_all = "snake_case", deny_unknown_fields)]
pub enum PlayerWatch {
    Player { sub: u32 },
    Position { sub: u32 },
    Queue { sub: u32 },
}

impl PlayerWatch {
    pub fn sub(&self) -> u32 {
        match self {
            Self::Player { sub } | Self::Position { sub } | Self::Queue { sub } => *sub,
        }
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct SleepValue {
    /// "off", "counting" or "song_end".
    pub mode: String,
    pub remaining_ms: Option<i64>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct PlayerValue {
    /// "idle", "loading", "playing", "paused" or "ended".
    pub status: String,
    /// The main button offers "pause".
    pub shows_pause: bool,
    pub track: Option<Track>,
    /// "bot_check", "sign_in_required", "unavailable", "network", "no_stream" or "player".
    pub problem: Option<String>,
    pub volume: f32,
    pub speed: f32,
    pub liked: bool,
    pub disliked: bool,
    pub downloaded: bool,
    pub sleep: SleepValue,
}

#[derive(Debug, Clone, Copy, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct PositionValue {
    pub position_ms: i64,
    pub duration_ms: Option<i64>,
    /// When that was, in Unix time.
    pub at_ms: i64,
    pub speed: f32,
    pub playing: bool,
}

impl PositionValue {
    /// The window's own clock: where the song is at `now_ms` (Unix time).
    pub fn at(&self, now_ms: i64) -> i64 {
        let passed = if self.playing { ((now_ms - self.at_ms) as f32 * self.speed) as i64 } else { 0 };
        let position = self.position_ms + passed;
        self.duration_ms.map_or(position, |end| position.min(end))
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct QueueEntry {
    /// Stays the same when the song moves.
    pub key: i64,
    pub track: Track,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct QueueValue {
    pub entries: Vec<QueueEntry>,
    /// -1 when the queue is empty.
    pub current_index: i32,
    pub shuffled: bool,
    pub repeat: RepeatMode,
    pub has_next: bool,
    pub has_previous: bool,
}
