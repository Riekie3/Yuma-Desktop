// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Home, search and the online pages (R1.5). The other half is
//! `desktop/brain/src/main/kotlin/WirePages.kt`.

use crate::messages::{Card, LinePart, Track};
use serde::{Deserialize, Serialize};

/// A `page` is named as "album:ID", "artist:ID", "items:ID|params", "playlist:ID", "spotify:ID",
/// "explore", "new_releases", "charts", "browse:ID|params", "news" or "article:ID".
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "do", rename_all = "snake_case", deny_unknown_fields)]
pub enum PageCommand {
    HomeRefresh,
    /// The chosen chip again removes it.
    HomeChip {
        title: String,
    },
    HomeMore,
    /// The user typed in the search box.
    SearchInput {
        text: String,
    },
    /// Puts the text in the box without searching.
    SearchFill {
        text: String,
    },
    /// `None`: searches for what is in the box.
    SearchSubmit {
        text: Option<String>,
    },
    /// "songs", "albums", "artists" or "playlists".
    SearchTab {
        tab: String,
    },
    SearchRetry,
    SearchMore,
    SearchForget {
        query: String,
    },
    SearchForgetAll,
    PageRetry {
        page: String,
    },
    /// The list was scrolled to its end.
    PageMore {
        page: String,
    },
    /// Plays what a page's buttons play. `source` is "album:ID", "artist:ID", "artist_radio:ID",
    /// "playlist:ID", "playlist_radio:ID", "items:ID|params" or "spotify:ID"; `index` is the row
    /// clicked, or -1 for the start.
    PlaySource {
        source: String,
        index: i32,
        shuffle: bool,
    },
    /// The save or subscribe button: saves, or takes back.
    PageSave {
        page: String,
    },
    NewsRead,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "watch", rename_all = "snake_case", deny_unknown_fields)]
pub enum PageWatch {
    Home {
        sub: u32,
    },
    Search {
        sub: u32,
    },
    Album {
        sub: u32,
        id: String,
    },
    Artist {
        sub: u32,
        id: String,
    },
    /// The full list behind a row of an artist's page.
    ArtistItems {
        sub: u32,
        id: String,
        params: Option<String>,
    },
    OnlinePlaylist {
        sub: u32,
        id: String,
    },
    SpotifyPlaylist {
        sub: u32,
        id: String,
    },
    Explore {
        sub: u32,
    },
    NewReleases {
        sub: u32,
    },
    Charts {
        sub: u32,
    },
    /// A mood, a genre or the "more" of a row. `title` heads rows YouTube gives no title.
    Browse {
        sub: u32,
        id: String,
        params: Option<String>,
        title: String,
    },
    News {
        sub: u32,
    },
    NewsArticle {
        sub: u32,
        id: String,
    },
}

impl PageWatch {
    pub fn sub(&self) -> u32 {
        match self {
            Self::Home { sub }
            | Self::Search { sub }
            | Self::Album { sub, .. }
            | Self::Artist { sub, .. }
            | Self::ArtistItems { sub, .. }
            | Self::OnlinePlaylist { sub, .. }
            | Self::SpotifyPlaylist { sub, .. }
            | Self::Explore { sub }
            | Self::NewReleases { sub }
            | Self::Charts { sub }
            | Self::Browse { sub, .. }
            | Self::News { sub }
            | Self::NewsArticle { sub, .. } => *sub,
        }
    }
}

/// The answer to "all_songs".
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct SongsValue {
    pub songs: Vec<Track>,
}

/// The answer to "edit_online_playlist".
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct SavedPlaylistValue {
    pub id: String,
    pub title: String,
}

// The values. Every page topic is a `PageValue`.

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct PageValue<T> {
    pub loading: bool,
    pub failed: bool,
    pub loading_more: bool,
    pub value: Option<T>,
}

/// A page to open: "album", "artist", "artist_items", "online_playlist" or "browse".
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct Target {
    pub page: String,
    pub id: String,
    pub params: Option<String>,
    pub title: String,
}

/// A titled row of cards.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct RowValue {
    pub title: LinePart,
    /// Small text above the title.
    pub label: Option<String>,
    pub picture: Option<String>,
    pub round: bool,
    /// Shown as a list of songs rather than as cards.
    pub as_songs: bool,
    pub items: Vec<Card>,
    /// Where the title leads ("see all").
    pub more: Option<Target>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct ChipValue {
    pub title: String,
    pub selected: bool,
}

/// While a chip is chosen, only `sections` is filled.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct HomeValue {
    pub chips: Vec<ChipValue>,
    pub quick_picks: Vec<Card>,
    pub keep_listening: Vec<Card>,
    pub account_playlists: Vec<Card>,
    pub forgotten: Vec<Card>,
    /// "Similar to …".
    pub similar: Vec<RowValue>,
    pub sections: Vec<RowValue>,
    pub has_more: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct SearchValue {
    pub input: String,
    /// Goes up when the brain changed `input`: the box then takes it over.
    pub input_revision: u32,
    pub query: String,
    pub tab: String,
    pub show_results: bool,
    pub suggestions: Vec<String>,
    pub recent: Vec<String>,
    pub items: Vec<Card>,
    pub more_failed: bool,
    pub has_more: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct ArtistName {
    pub id: Option<String>,
    pub name: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct AlbumValue {
    pub title: String,
    pub picture: Option<String>,
    pub artists: Vec<ArtistName>,
    /// The name of the text for album, single or EP.
    pub kind: String,
    pub year: Option<i32>,
    pub songs: Vec<Card>,
    pub seconds: u32,
    pub other_versions: Vec<Card>,
    pub saved: bool,
    pub link: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct ArtistValue {
    pub title: String,
    pub picture: Option<String>,
    /// Subscribers and listeners, as YouTube writes them.
    pub numbers: Vec<String>,
    pub description: Option<String>,
    pub subscribed: bool,
    pub link: String,
    pub can_play: bool,
    pub can_shuffle: bool,
    pub has_radio: bool,
    /// Play was pressed and the songs are on their way.
    pub busy: bool,
    /// The artist's songs saved on this computer.
    pub library: Vec<Card>,
    pub sections: Vec<RowValue>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct ItemsValue {
    pub items: Vec<Card>,
    /// All songs: shown as a list with play buttons; else a grid.
    pub songs: bool,
    pub has_more: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct PlaylistValue {
    pub title: String,
    pub picture: Option<String>,
    /// Who made it and how many songs, as YouTube writes them.
    pub about: Vec<String>,
    pub description: Option<String>,
    pub songs: Vec<Card>,
    pub has_more: bool,
    /// The account's own: the button is "Edit" (R4.5), not "Save".
    pub editable: bool,
    pub saved: bool,
    pub has_radio: bool,
    /// The whole list is being read for a button.
    pub busy: bool,
    pub link: String,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct SpotifyRow {
    pub id: String,
    pub title: String,
    pub artists: String,
    pub picture: Option<String>,
    pub explicit: bool,
    pub duration_ms: u32,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct SpotifyValue {
    pub songs: Vec<SpotifyRow>,
    /// None of them was found on YouTube Music.
    pub nothing_found: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct MoodValue {
    pub title: String,
    /// `#AARRGGBB`, the stripe YouTube gives it.
    pub color: String,
    pub target: Target,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct MoodGroupValue {
    pub title: LinePart,
    pub moods: Vec<MoodValue>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct ExploreValue {
    pub groups: Vec<MoodGroupValue>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct ReleaseValue {
    /// "album", "single" or "ep".
    #[serde(rename = "type")]
    pub kind: String,
    pub card: Card,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct ReleasesValue {
    pub albums: Vec<ReleaseValue>,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct RowsValue {
    pub rows: Vec<RowValue>,
    pub has_more: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct NewsItemValue {
    pub id: String,
    pub title: String,
    pub description: String,
    pub pictures: Vec<String>,
    pub important: bool,
    pub author: String,
    /// Seconds, Unix time.
    pub timestamp: i64,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct NewsValue {
    pub items: Vec<NewsItemValue>,
    pub unread: bool,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", deny_unknown_fields)]
pub struct ArticleValue {
    /// Markdown.
    pub text: String,
}
