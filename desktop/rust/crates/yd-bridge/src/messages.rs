// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! The messages between the window and the brain (plan section 4.5). The other half is
//! `desktop/brain/src/main/kotlin/Wire.kt`; `tests/wire.rs` keeps the two in step.

pub use crate::messages_pages::*;
pub use crate::messages_player::*;
use serde::de::Error as _;
use serde::{Deserialize, Serialize};
use serde_json::Value;
use std::collections::BTreeMap;

// From the window to the brain.

/// What `start` is given.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct StartOptions {
    /// The data folder.
    pub data: String,
    /// The folder of `libmpv-2.dll`.
    pub libmpv: String,
    pub version: String,
    /// The window's handle, for the media keys; 0 = no window.
    pub window: i64,
    pub silent: bool,
    /// A development build: the brain refuses the data folder of the installed app.
    pub dev: bool,
    /// WebView2 is on this PC: sign-in can use a browser window, and tokens can be made.
    pub webview2: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(untagged)]
pub enum ToBrain {
    Do(Command),
    Watch(Watch),
    Unwatch(Unwatch),
    Ask(Ask),
}

impl ToBrain {
    pub fn from_json(bytes: &[u8]) -> serde_json::Result<Self> {
        let value: Value = serde_json::from_slice(bytes)?;
        let kind = ["do", "watch", "unwatch", "ask"].into_iter().find(|key| value.get(key).is_some());
        match kind {
            Some("do") => serde_json::from_value(value).map(Self::Do),
            Some("watch") => serde_json::from_value(value).map(Self::Watch),
            Some("unwatch") => serde_json::from_value(value).map(Self::Unwatch),
            Some("ask") => serde_json::from_value(value).map(Self::Ask),
            _ => Err(serde_json::Error::custom("not a message to the brain")),
        }
    }
}

/// `{"do":"…"}`: something to do.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "do", rename_all = "snake_case", deny_unknown_fields)]
pub enum Command {
    Stop,
    /// The window has drawn its first frame.
    Shown,
    /// The answer to a "need" with the same `req`.
    Reply {
        req: u32,
        v: Value,
    },
    /// Saves one setting; `value` null removes it. Refused for names the brain does not know.
    Set {
        key: String,
        value: Value,
    },
    /// Saves several settings in one step, or none when one of them is refused.
    SetAll {
        values: std::collections::BTreeMap<String, Value>,
    },
    /// The colour read from the cover playing, `#AARRGGBB`; `None` when there is none.
    Seed {
        color: Option<String>,
    },
    /// Windows changed its light or dark setting (`WM_SETTINGCHANGE`): look again.
    SystemTheme,
    /// The PC woke from sleep.
    Resumed,
    /// The button of notice `n` was pressed.
    NoticeAction {
        n: u32,
    },
    Echo {
        text: String,
    },
    // The "test_…" commands are for checks: only a development build takes them.
    TestStorm {
        threads: u32,
        count: u32,
    },
    TestFail,
    TestGc {
        times: u32,
    },
    TestNeed {
        text: String,
    },
    TestNotice {
        title: String,
    },
    /// Makes one token and plays one song found for `query` with it, silently, once.
    TestPoToken {
        query: String,
    },
    #[serde(untagged)]
    Player(PlayerCommand),
    #[serde(untagged)]
    Page(PageCommand),
    // Messages of other parts; these have to stay last.
    #[serde(untagged)]
    Library(crate::library::Command),
    #[serde(untagged)]
    Services(crate::services::Command),
    #[serde(untagged)]
    Covers(crate::covers::Command),
}

/// `{"watch":"…","sub":7}`: tell me now and whenever this changes.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "watch", rename_all = "snake_case", deny_unknown_fields)]
pub enum Watch {
    Echo {
        sub: u32,
    },
    Clock {
        sub: u32,
        #[serde(rename = "everyMs")]
        every_ms: u32,
        count: u32,
    },
    Settings {
        sub: u32,
    },
    Theme {
        sub: u32,
    },
    /// One value per notice, from the moment of watching on.
    Notices {
        sub: u32,
    },
    #[serde(untagged)]
    Player(PlayerWatch),
    #[serde(untagged)]
    Page(PageWatch),
    #[serde(untagged)]
    Library(crate::library::Watch),
    #[serde(untagged)]
    Services(crate::services::Watch),
}

impl Watch {
    pub fn sub(&self) -> u32 {
        match self {
            Self::Echo { sub }
            | Self::Clock { sub, .. }
            | Self::Settings { sub }
            | Self::Theme { sub }
            | Self::Notices { sub } => *sub,
            Self::Player(watch) => watch.sub(),
            Self::Page(watch) => watch.sub(),
            Self::Library(watch) => watch.sub(),
            Self::Services(watch) => watch.sub(),
        }
    }
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Unwatch {
    pub unwatch: u32,
}

/// `{"ask":"…","req":12}`: one question, one answer.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "ask", rename_all = "snake_case", deny_unknown_fields)]
pub enum Ask {
    Echo {
        req: u32,
        text: String,
    },
    TestFail {
        req: u32,
    },
    /// Every song of a page; the answer is a [`SongsValue`].
    AllSongs {
        req: u32,
        page: String,
    },
    /// Saves an editable online playlist to the library; the answer is a [`SavedPlaylistValue`].
    EditOnlinePlaylist {
        req: u32,
        id: String,
    },
    #[serde(untagged)]
    Services(crate::services::Ask),
    #[serde(untagged)]
    Covers(crate::covers::Ask),
}

impl Ask {
    pub fn req(&self) -> u32 {
        match self {
            Self::Echo { req, .. }
            | Self::TestFail { req }
            | Self::AllSongs { req, .. }
            | Self::EditOnlinePlaylist { req, .. } => *req,
            Self::Services(ask) => ask.req(),
            Self::Covers(ask) => ask.req(),
        }
    }
}

// From the brain to the window.

#[derive(Debug, Clone, PartialEq, Serialize)]
#[serde(untagged)]
pub enum FromBrain {
    /// The brain has started; everything the first picture needs.
    Ready(Box<ReadyEvent>),
    Stopped(StoppedEvent),
    Failed(FailedEvent),
    /// The whole new value of a watched topic.
    Topic(TopicEvent),
    /// Single-pass typed value for a large song list topic registered via `decode_songs`.
    #[serde(skip)]
    Songs {
        sub: u32,
        value: Box<crate::library::SongsValue>,
    },
    Answer(AnswerEvent),
    AnswerError(AnswerErrorEvent),
    /// Something only the window can do; answer with [`Command::Reply`].
    Need(NeedEvent),
    Storm(StormEvent),
}

impl FromBrain {
    pub fn from_json(bytes: &[u8]) -> serde_json::Result<Self> {
        let mut value: Value = serde_json::from_slice(bytes)?;
        let kind = ["sub", "re", "need", "ready", "stopped", "failed", "storm"]
            .into_iter()
            .find(|key| value.get(key).is_some());
        match kind {
            Some("sub") => {
                // Take fields directly out of the object so large topic trees are not walked twice.
                if let Value::Object(ref mut map) = value
                    && map.len() == 2
                    && let (Some(sub), Some(v)) = (map.remove("sub"), map.remove("v"))
                    && let Some(sub) = sub.as_u64().and_then(|n| u32::try_from(n).ok())
                {
                    return Ok(Self::Topic(TopicEvent { sub, v }));
                }
                serde_json::from_value(value).map(Self::Topic)
            }
            Some("re") if value.get("error").is_some() => {
                serde_json::from_value(value).map(Self::AnswerError)
            }
            Some("re") => {
                if let Value::Object(ref mut map) = value
                    && map.len() == 2
                    && let (Some(re), Some(v)) = (map.remove("re"), map.remove("v"))
                    && let Some(re) = re.as_u64().and_then(|n| u32::try_from(n).ok())
                {
                    return Ok(Self::Answer(AnswerEvent { re, v }));
                }
                serde_json::from_value(value).map(Self::Answer)
            }
            Some("need") => serde_json::from_value(value).map(Self::Need),
            Some("ready") => serde_json::from_value(value).map(|ready| Self::Ready(Box::new(ready))),
            Some("stopped") => serde_json::from_value(value).map(Self::Stopped),
            Some("failed") => serde_json::from_value(value).map(Self::Failed),
            Some("storm") => serde_json::from_value(value).map(Self::Storm),
            _ => Err(serde_json::Error::custom("not a message from the brain")),
        }
    }
}

/// Peeks the topic `sub` number from the start of a JSON object (`{"sub":123,...}`) without
/// building a `Value` tree.
pub(crate) fn peek_sub(bytes: &[u8]) -> Option<u32> {
    let mut i = 0;
    let skip_ws = |i: &mut usize| {
        while *i < bytes.len() && bytes[*i].is_ascii_whitespace() {
            *i += 1;
        }
    };
    skip_ws(&mut i);
    if bytes.get(i) != Some(&b'{') {
        return None;
    }
    i += 1;
    skip_ws(&mut i);
    if !bytes.get(i..)?.starts_with(b"\"sub\"") {
        return None;
    }
    i += 5;
    skip_ws(&mut i);
    if bytes.get(i) != Some(&b':') {
        return None;
    }
    i += 1;
    skip_ws(&mut i);
    let start = i;
    while i < bytes.len() && bytes[i].is_ascii_digit() {
        i += 1;
    }
    if i == start {
        return None;
    }
    std::str::from_utf8(&bytes[start..i]).ok()?.parse::<u32>().ok()
}

/// Parses a `{"sub":N,"v":SongsValue}` message in a single pass without a `serde_json::Value` tree.
pub(crate) fn parse_songs_topic(bytes: &[u8]) -> serde_json::Result<(u32, crate::library::SongsValue)> {
    #[derive(Deserialize)]
    #[serde(deny_unknown_fields)]
    struct RawSongsTopic {
        sub: u32,
        v: crate::library::SongsValue,
    }
    let parsed: RawSongsTopic = serde_json::from_slice(bytes)?;
    Ok((parsed.sub, parsed.v))
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct ReadyEvent {
    pub ready: Ready,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Ready {
    /// First run: the window shows the setup pages.
    pub needs_setup: bool,
    /// Windows shows times as 14:00 rather than 2:00 PM.
    pub clock24: bool,
    pub settings: SettingsValue,
    pub theme: ThemeValue,
    /// The queue of last time, not playing.
    pub queue: SavedQueue,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct StoppedEvent {
    pub stopped: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct FailedEvent {
    pub failed: Failure,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Failure {
    /// REAL_DATA_FOLDER, BAD_OPTIONS or START.
    pub code: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct TopicEvent {
    pub sub: u32,
    /// Read it as the value type of the watched topic.
    pub v: Value,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct AnswerEvent {
    pub re: u32,
    pub v: Value,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct AnswerErrorEvent {
    pub re: u32,
    pub error: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct NeedEvent {
    pub need: String,
    pub req: u32,
    pub v: Value,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct StormEvent {
    pub storm: Storm,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Storm {
    pub thread: u32,
    pub n: u32,
}

// The values of the topics.

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct EchoValue {
    pub text: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct ClockValue {
    pub n: u32,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct SettingsValue {
    /// Every setting by the name it is saved under, with the default where nothing is saved.
    pub values: BTreeMap<String, Value>,
    /// For settings that never leave the brain: only whether something is saved.
    pub secrets_set: BTreeMap<String, bool>,
    pub language: LanguageValue,
}

/// The language of the app's texts, as the setting "appLanguage" comes out on this PC.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct LanguageValue {
    /// The saved choice (Android's codes, or "SYSTEM_DEFAULT").
    pub choice: String,
    /// The language tag to use, such as "ms-MY".
    pub tag: String,
    pub rtl: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct ThemeValue {
    pub dark: bool,
    /// `#AARRGGBB` under the names of the Kotlin properties (`ColorScheme`, `YumaColorScheme`).
    pub colors: BTreeMap<String, String>,
    /// The same names for the full-screen player, which is always dark.
    pub player: BTreeMap<String, String>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct NoticeValue {
    /// Counts up; [`Command::NoticeAction`] names it.
    pub n: u32,
    /// The name of the text in the app's texts.
    pub code: String,
    pub args: Vec<String>,
    /// "undo" or nothing.
    pub action: Option<String>,
}

// The shapes that songs and things to open travel in, for every page.

/// A song, in both directions: the window sends it back unchanged in commands such as "like".
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Track {
    pub id: String,
    pub title: String,
    /// The names, already joined.
    pub artists: String,
    pub thumbnail_url: Option<String>,
    pub duration_seconds: Option<u32>,
    pub explicit: bool,
    pub artist_list: Vec<TrackArtist>,
    pub album_id: Option<String>,
    pub album_name: Option<String>,
    pub is_video: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct TrackArtist {
    pub id: Option<String>,
    pub name: String,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "UPPERCASE")]
pub enum RepeatMode {
    Off,
    All,
    One,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct SavedQueue {
    pub tracks: Vec<Track>,
    /// -1 when nothing is chosen.
    pub current_index: i32,
    pub shuffled: bool,
    pub repeat: RepeatMode,
    /// The order without shuffle; empty when not shuffled.
    pub normal_order: Vec<u32>,
    pub position_ms: i64,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum CardKind {
    Song,
    Album,
    Artist,
    Playlist,
}

/// One part of the line under a title. The window joins the parts with " • ".
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "type", rename_all = "snake_case", deny_unknown_fields)]
pub enum LinePart {
    /// Text as it is.
    Text { text: String },
    /// A word or sentence of the app: look `key` up in the texts.
    Word { key: String, args: Vec<String> },
    /// A length, written as minutes and seconds.
    Duration { seconds: u32 },
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum CardPage {
    Album,
    Artist,
    OnlinePlaylist,
    LibraryAlbum,
    LibraryArtist,
    Playlist,
}

/// What a click on a card does.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "type", rename_all = "snake_case", deny_unknown_fields)]
pub enum Click {
    /// Plays the songs of the same row, starting with this one.
    Play { track: Box<Track> },
    /// Opens a page, headed by the card's title until it has loaded.
    Open { page: CardPage, id: String },
}

/// A song, album, artist or playlist as a card.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Card {
    pub id: String,
    pub kind: CardKind,
    pub title: String,
    pub line: Vec<LinePart>,
    pub picture: Option<String>,
    pub explicit: bool,
    pub liked: bool,
    pub saved: bool,
    pub downloaded: bool,
    pub click: Click,
    /// An album's artists, for its menu.
    #[serde(default)]
    pub artists: Vec<TrackArtist>,
    /// The account's own online playlist: it is in the library already.
    #[serde(default)]
    pub editable: bool,
    /// Its page on YouTube Music, where the id alone does not say it.
    #[serde(default)]
    pub link: Option<String>,
}
