// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! The messages of lyrics, accounts and services. The other half is
//! `desktop/brain/src/main/kotlin/ServiceWire.kt`; `tests/wire_parts.rs` keeps the two in step.
//! Cookies, keys and tokens only travel to the brain: never log these messages or keep them.

use crate::messages::Track;
use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;

/// `{"watch":"…","sub":7}`
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "watch", rename_all = "snake_case", deny_unknown_fields)]
pub enum Watch {
    Lyrics {
        sub: u32,
        song: Box<Track>,
    },
    Accounts {
        sub: u32,
    },
    #[serde(rename = "signin")]
    SignIn {
        sub: u32,
    },
    Sync {
        sub: u32,
    },
    Spotify {
        sub: u32,
    },
    Scrobble {
        sub: u32,
    },
    PlaylistCopy {
        sub: u32,
    },
    Update {
        sub: u32,
    },
    Storage {
        sub: u32,
    },
}

impl Watch {
    pub fn sub(&self) -> u32 {
        match self {
            Self::Lyrics { sub, .. }
            | Self::Accounts { sub }
            | Self::SignIn { sub }
            | Self::Sync { sub }
            | Self::Spotify { sub }
            | Self::Scrobble { sub }
            | Self::PlaylistCopy { sub }
            | Self::Update { sub }
            | Self::Storage { sub } => *sub,
        }
    }
}

/// `{"do":"…"}`
#[derive(Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "do", rename_all = "snake_case", deny_unknown_fields)]
pub enum Command {
    LyricsSearchAgain {
        song: Box<Track>,
    },
    Translate {
        on: bool,
    },
    /// `service`: "youtube" or "spotify".
    #[serde(rename = "signin_cookie")]
    SignInCookie {
        service: String,
        cookie: String,
    },
    #[serde(rename = "signin_cancel")]
    SignInCancel,
    /// "Sign in": the sign-in window. `service` is "youtube" or "spotify".
    #[serde(rename = "signin_browser")]
    SignInBrowser {
        service: String,
    },
    SwitchAccount {
        id: String,
    },
    SignOut,
    RemoveAccount {
        id: String,
    },
    SpotifySignOut,
    SyncNow,
    SyncStop,
    SyncEnabled {
        id: String,
        enabled: bool,
    },
    SyncPlaylists {
        id: String,
        ids: Vec<String>,
    },
    #[serde(rename = "lastfm_keys")]
    LastFmKeys {
        key: String,
        secret: String,
    },
    #[serde(rename = "lastfm_sign_out")]
    LastFmSignOut,
    #[serde(rename = "listenbrainz_sign_out")]
    ListenBrainzSignOut,
    /// `destination`: "youtube" or "local" (a new playlist named `target`) or "existing".
    CopyStart {
        #[serde(rename = "playlistId")]
        playlist_id: String,
        name: String,
        picture: Option<String>,
        destination: String,
        target: String,
    },
    CopyRetry,
    CopyDismiss,
    UpdateDismiss,
}

/// Never shows what may be secret.
impl std::fmt::Debug for Command {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str("services::Command")
    }
}

/// `{"ask":"…","req":12}`
#[derive(Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "ask", rename_all = "snake_case", deny_unknown_fields)]
pub enum Ask {
    SpotifyPlaylists {
        req: u32,
    },
    #[serde(rename = "lastfm_start")]
    LastFmStart {
        req: u32,
    },
    #[serde(rename = "lastfm_finish")]
    LastFmFinish {
        req: u32,
    },
    #[serde(rename = "listenbrainz_connect")]
    ListenBrainzConnect {
        req: u32,
        token: String,
    },
    UpdateCheck {
        req: u32,
    },
    TranslatorLanguages {
        req: u32,
    },
}

impl Ask {
    pub fn req(&self) -> u32 {
        match self {
            Self::SpotifyPlaylists { req }
            | Self::LastFmStart { req }
            | Self::LastFmFinish { req }
            | Self::ListenBrainzConnect { req, .. }
            | Self::UpdateCheck { req }
            | Self::TranslatorLanguages { req } => *req,
        }
    }
}

impl std::fmt::Debug for Ask {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(f, "services::Ask {}", self.req())
    }
}

// Values.

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct LyricsWord {
    pub text: String,
    /// Seconds.
    pub start: f64,
    pub end: f64,
    pub background: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct LyricsLine {
    /// Milliseconds; -1 for lyrics without times.
    pub time: i64,
    pub text: String,
    pub duration: i64,
    pub instrumental: bool,
    pub agent: Option<String>,
    pub words: Option<Vec<LyricsWord>>,
    pub translation: Option<String>,
    pub romanized: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct LyricsValue {
    pub id: String,
    pub state: String,
    pub synced: bool,
    pub translating: String,
    pub lines: Vec<LyricsLine>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct AccountRow {
    pub id: String,
    pub name: String,
    pub email: Option<String>,
    pub handle: Option<String>,
    pub picture: Option<String>,
    pub active: bool,
    pub sync: bool,
    pub playlists: Vec<String>,
    /// Signed in in the browser; otherwise with a pasted cookie.
    pub browser: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct AccountsValue {
    pub state: String,
    pub id: Option<String>,
    pub accounts: Vec<AccountRow>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct SignInValue {
    pub state: String,
    pub service: String,
    pub problem: Option<String>,
    pub done_bytes: i64,
    pub total_bytes: i64,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct SyncPlaylistRow {
    pub browse_id: String,
    pub name: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct SyncValue {
    pub state: String,
    pub part: Option<String>,
    pub counts: BTreeMap<String, u32>,
    pub failed: Vec<String>,
    pub skipped: u32,
    pub playlists: Vec<SyncPlaylistRow>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct SpotifyValue {
    pub state: String,
    pub name: Option<String>,
    pub picture: Option<String>,
    /// Signed in in the browser; otherwise with a pasted cookie.
    pub browser: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct ScrobbleValue {
    #[serde(rename = "lastFmKeys")]
    pub last_fm_keys: bool,
    #[serde(rename = "lastFmUser")]
    pub last_fm_user: Option<String>,
    #[serde(rename = "listenBrainzUser")]
    pub listen_brainz_user: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct CopyFailureRow {
    pub title: String,
    pub artist: String,
    pub reason: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct CopyValue {
    pub state: String,
    pub stage: Option<String>,
    pub completed: u32,
    pub total: u32,
    pub playlist_id: Option<String>,
    pub name: Option<String>,
    pub added: u32,
    pub failed: Vec<CopyFailureRow>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Release {
    pub version: String,
    pub url: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct UpdateValue {
    pub available: Option<Release>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct StorageValue {
    pub data_folder: String,
    pub picture_bytes: i64,
    pub picture_limit: i64,
    pub download_bytes: i64,
    pub free_bytes: i64,
}

// Answers.

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct SpotifyList {
    pub id: String,
    pub name: String,
    pub owner: Option<String>,
    pub songs: Option<u32>,
    pub picture: Option<String>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct SpotifyListsAnswer {
    pub playlists: Vec<SpotifyList>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct AddressAnswer {
    pub url: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct NameAnswer {
    pub name: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct UpdateAnswer {
    pub result: String,
    pub release: Option<Release>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Language {
    pub code: String,
    pub name: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct LanguagesAnswer {
    pub languages: Vec<Language>,
}
