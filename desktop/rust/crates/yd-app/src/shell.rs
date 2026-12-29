// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/shell/{AppShell,Sidebar,Panel,NowPlayingBar,NoticePopup,WindowFrame}.kt.

//! The frame of the window: sidebar, page, side panel, now-playing bar and the three round
//! buttons. Plain functions from [`State`] to nodes, and where each part lies.

use std::collections::{BTreeMap, HashMap, HashSet};
use std::rc::Rc;
use std::time::Instant;

use serde_json::Value;

use yd_bridge::library::{
    DownloadsValue, HistoryValue, PlaylistCard, PlaylistValue as LocalPlaylistValue, StatsValue, TagsValue,
};
use yd_bridge::messages::{
    AlbumValue, ArticleValue, ArtistValue, Card, ExploreValue, HomeValue, ItemsValue, NewsValue, NoticeValue,
    PageValue, PlayerValue, PlaylistValue as OnlinePlaylistValue, QueueValue, ReleasesValue, RowsValue,
    SearchValue, SpotifyValue, Track,
};
use yd_bridge::services::{
    AccountsValue, CopyValue, LyricsValue, Release, ScrobbleValue, SignInValue,
    SpotifyValue as SpotifyAccountValue, StorageValue, SyncValue,
};
use yd_ui::area::{Area, BuildCx, Host};
use yd_ui::backdrop::Backdrop;
use yd_ui::canvas::Canvas;
use yd_ui::geometry::{Point, Rect, Size};
use yd_ui::icons::IconId;
use yd_ui::interact::Interaction;
use yd_ui::layout::MeasureText;
use yd_ui::node::{Align, CustomId, Fill, Kind, Length, Node, ROUND, TextSpec};
use yd_ui::paint::{Live, paint_live};
use yd_ui::pictures::Pictures;
use yd_ui::popup::{Overlays, PopupId, notice_node, tooltip_node};
use yd_ui::textbox::EditCommand;
use yd_ui::theme::{Color, Colors, TextStyle, text};

use crate::pages::MarksStore;
use crate::pages::explore::{ReleaseTab, build_browse, build_charts, build_explore, build_new_releases};
use crate::pages::history::build_history;
use crate::pages::home::{QuickPicksMode, RollState, build_home};
use crate::pages::library::{
    AutoPlaylistKind, LibraryPrefs, SortTarget, SpotifyListsState, build_auto_playlist, build_collection,
    build_library,
};
use crate::pages::menus::{AllSongsOp, DialogState, MenuTarget, dialog_overlay};
use crate::pages::news::{build_news, build_news_article};
use crate::pages::online::{build_album, build_artist, build_artist_items};
use crate::pages::playlists::{
    PLAYLIST_LIST_KEY, build_local_playlist, build_online_playlist, build_spotify_playlist,
};
use crate::pages::search::build_search;
use crate::pages::stats::{StatOption, StatsListKind, StatsUiState, build_stats, build_year_in_music};
use crate::player::bar::build_player_bar;
use crate::player::full::{PlayerPane, build_full_player};
use crate::player::queue::build_queue_panel;
use crate::settings::{SettingsPage, SettingsUiState, build_settings};
use crate::texts::{Text, Texts};

pub const GAP: f32 = 8.0;
const RADIUS: f32 = 18.0;
const SIDE: f32 = 232.0;
const SIDE_SMALL: f32 = 72.0;
/// Below this width the sidebar shows icons only.
const COLLAPSE_BELOW: f32 = 1000.0;
const BAR: f32 = 84.0;
pub const HEADER: f32 = 72.0;
const PANEL: f32 = 340.0;

/// The areas, in the order they are drawn (the last is on top).
pub const SIDEBAR: usize = 0;
pub const PAGE: usize = 1;
pub const QUEUE: usize = 2;
pub const PLAYER_BAR: usize = 3;
pub const FULL_PLAYER: usize = 4;
pub const BUTTONS: usize = 5;
pub const POPUPS: usize = 6;
pub const AREAS: usize = 7;

/// The seek bar and the volume bar: drawn from the live values, without a new build.
pub const SEEK: CustomId = CustomId(1);
pub const VOLUME: CustomId = CustomId(2);
/// The three round buttons.
pub const DOTS: [CustomId; 3] = [CustomId(10), CustomId(11), CustomId(12)];

#[derive(Clone, Debug, PartialEq)]
pub enum Page {
    Home,
    Search,
    Explore,
    Library,
    History,
    Stats,
    YearInMusic,
    News,
    NewsArticle { id: String, title: String },
    Settings,
    Album { id: String, title: String },
    Artist { id: String, title: String },
    ArtistItems { id: String, params: Option<String>, title: String },
    OnlinePlaylist { id: String, title: String },
    SpotifyPlaylist { id: String, title: String },
    NewReleases,
    Charts,
    Browse { id: String, params: Option<String>, title: String },
    Playlist { id: String, title: String },
    LibraryAlbum { id: String, title: String },
    LibraryArtist { id: String, title: String },
    AutoPlaylist(AutoPlaylistKind),
    DownloadedSongs,
}

impl Page {
    /// The same page, whatever title it was opened with: it learns the right one while it loads.
    pub fn is_same(&self, other: &Self) -> bool {
        let named = |page: &Self| {
            let mut page = page.clone();
            if let Self::Album { title, .. }
            | Self::Artist { title, .. }
            | Self::ArtistItems { title, .. }
            | Self::OnlinePlaylist { title, .. }
            | Self::SpotifyPlaylist { title, .. }
            | Self::Browse { title, .. }
            | Self::Playlist { title, .. }
            | Self::LibraryAlbum { title, .. }
            | Self::LibraryArtist { title, .. }
            | Self::NewsArticle { title, .. } = &mut page
            {
                title.clear();
            }
            page
        };
        named(self) == named(other)
    }

    pub fn title(&self, texts: &Texts) -> String {
        let text = match self {
            Self::Home => Text::Home,
            Self::Search => Text::Search,
            Self::Explore => Text::Explore,
            Self::Library => Text::FilterLibrary,
            Self::History => Text::History,
            Self::Stats => Text::Stats,
            Self::YearInMusic => Text::YearInMusic,
            Self::News => Text::News,
            Self::Settings => Text::Settings,
            Self::NewReleases => Text::NewReleases,
            Self::Charts => Text::Charts,
            Self::DownloadedSongs => Text::DownloadedSongs,
            Self::AutoPlaylist(kind) => return kind.title(texts).to_owned(),
            Self::Album { title, .. }
            | Self::Artist { title, .. }
            | Self::ArtistItems { title, .. }
            | Self::OnlinePlaylist { title, .. }
            | Self::SpotifyPlaylist { title, .. }
            | Self::Browse { title, .. }
            | Self::Playlist { title, .. }
            | Self::LibraryAlbum { title, .. }
            | Self::LibraryArtist { title, .. }
            | Self::NewsArticle { title, .. } => return title.clone(),
        };
        texts.get(text).to_owned()
    }
}

/// The songs a click plays. Every row of a list holds the whole list, so it is shared, not copied.
#[derive(Clone, Debug)]
pub struct Songs(pub Rc<Vec<Track>>);

impl PartialEq for Songs {
    fn eq(&self, other: &Self) -> bool {
        Rc::ptr_eq(&self.0, &other.0) || self.0 == other.0
    }
}

impl From<Vec<Track>> for Songs {
    fn from(songs: Vec<Track>) -> Self {
        Self(Rc::new(songs))
    }
}

impl std::ops::Deref for Songs {
    type Target = Vec<Track>;

    fn deref(&self) -> &Vec<Track> {
        &self.0
    }
}

#[derive(Clone, Debug, PartialEq)]
pub enum Act {
    Go(Page),
    Back,
    Minimise,
    Maximise,
    Close,
    PlayPause,
    Next,
    Previous,
    Shuffle,
    Repeat,
    Like,
    Mute,
    Queue,
    QueueClose,
    OpenSpeedMenu,
    OpenSleepMenu,
    SetSpeed(f32),
    SleepIn(u32),
    SleepAtSongEnd,
    SleepOff,
    OpenFullPlayer,
    CloseFullPlayer,
    SelectPlayerPane(PlayerPane),
    OpenFullPage(Page),
    LyricsSeek(i64),
    LyricsFollow,
    LyricsToggleTranslate(bool),
    LyricsSearchAgain,
    /// A row of the library's songs.
    PlayRow(usize),
    PlayTracks {
        tracks: Songs,
        index: usize,
    },
    ShufflePlayTracks(Songs),
    PlayNext(Vec<Track>),
    AddToQueue(Vec<Track>),
    ToggleLike(Box<Track>),
    ToggleDislike(Box<Track>),
    DownloadTracks(Vec<Track>),
    DownloadPause(Vec<String>),
    DownloadResume(Vec<String>),
    DownloadRemove(Vec<String>),
    DownloadPauseAll,
    DownloadResumeAll,
    ConfirmRemoveDownloads(Vec<String>),
    ConfirmClearHistory,
    HistoryClear,
    HistoryRemove(i64),
    StatsOption(StatOption),
    StatsIndex(u32),
    StatsToggleAll(StatsListKind),
    YearSelect(i32),
    Pin {
        kind: String,
        id: String,
        song: Option<Box<Track>>,
    },
    BlockArtist {
        id: String,
        name: String,
        blocked: bool,
    },
    CopyLink(String),
    OpenLink(String),
    OpenMenu(MenuTarget),
    OpenAddToPlaylist(Vec<Track>),
    SwitchToCreatePlaylist,
    AddToPlaylist {
        playlist_id: String,
        tracks: Vec<Track>,
    },
    PlaylistRemove {
        id: String,
        key: i64,
    },
    OpenRenamePlaylist {
        id: String,
        name: String,
    },
    ConfirmDeletePlaylist {
        id: String,
        name: String,
        editable: bool,
    },
    PlaylistDeleteOrUnsave {
        id: String,
        editable: bool,
    },
    ConfirmNameDialog,
    DismissDialog,
    AllSongs {
        page: String,
        op: AllSongsOp,
    },
    ScrollShelf {
        key: String,
        fraction: f32,
    },
    PageRetry(String),
    PageSave(String),
    EditOnlinePlaylist(String),
    PlaySource {
        source: String,
        index: i32,
        shuffle: bool,
    },
    ToggleArtistDescription,
    SelectReleaseTab(ReleaseTab),
    SelectSettingsPage(SettingsPage),
    SetSettingString {
        key: String,
        value: String,
    },
    SetSettingBool {
        key: String,
        value: bool,
    },
    SetSettingFloat {
        key: String,
        value: f32,
    },
    SetSettingInt {
        key: String,
        value: i32,
    },
    SetSettingStrings {
        key: String,
        values: Vec<String>,
    },
    MoveLyricsProvider {
        id: String,
        delta: isize,
    },
    ConfirmClearSearchHistory,
    NetworkToggleProxy(bool),
    NetworkProxyType(String),
    NetworkToggleDns(bool),
    NetworkDnsProvider(String),
    NetworkApply,
    ConfirmClearImageCache,
    ClearImageCache,
    ConfirmDownloadRemoveAll,
    DownloadRemoveAll,
    OpenDataFolder,
    OpenSettingPicker {
        key: String,
        button_key: String,
        current: String,
        choices: Vec<(String, String)>,
    },
    OpenSortMenu(SortTarget),
    SaveAlbum(String),
    SaveArtist(String),
    OpenCreatePlaylist,
    ToggleTagFilter(String),
    OpenManageTags(Option<String>),
    TagSet {
        playlist: String,
        tag: String,
        tagged: bool,
    },
    TagEditStart {
        id: String,
        name: String,
        color: String,
    },
    TagEditClear,
    TagSelectColor(String),
    TagSave,
    TagDelete(String),
    SyncNow,
    SyncEnabled {
        id: String,
        enabled: bool,
    },
    OpenChooseSyncPlaylists {
        account_id: String,
        chosen: Vec<String>,
    },
    ToggleSyncPlaylist(String),
    SaveSyncPlaylists(String),
    BrowserSignIn(String),
    OpenPasteCookie {
        service: String,
    },
    SubmitPasteCookie,
    SignInCancel,
    ConfirmSignOut,
    SignOut,
    SwitchAccount(String),
    ConfirmRemoveAccount {
        id: String,
        name: String,
    },
    RemoveAccount(String),
    ConfirmSpotifySignOut,
    SpotifySignOut,
    OpenSpotifyPlaylists,
    OpenPlaylistCopy {
        playlist_id: String,
        name: String,
        picture: Option<String>,
    },
    CopyStart {
        destination: String,
    },
    CopyRetry,
    CopyDismissAndClose,
    LastFmSaveKeys,
    LastFmConnect,
    LastFmFinish,
    LastFmSignOut,
    ListenBrainzConnect,
    ListenBrainzSignOut,
    OpenLicence,
    UpdateCheckNow,
    UpdateDismiss,
    SetupNext,
    SetupBack,
    SetupFinish,
    RetrySpotifyPlaylists,
    HomeChip(String),
    HomeRefresh,
    QuickPicksRoll,
    SearchClear,
    SearchFill(String),
    SearchSubmit(Option<String>),
    SearchTab(String),
    SearchRetry,
    SearchForget(String),
    SearchForgetAll,
    QueueSelect(i64),
    QueueRemove(i64),
    QueueMoveNext(i64),
    Notice(u32),
    DismissMenu(PopupId),
    OpenSubmenu(usize, usize),
    EditBox(EditCommand),
}

/// Everything the frame shows.
pub struct State {
    pub texts: Texts,
    pub colors: Colors,
    /// Always-dark colour scheme for the full player (`ThemeValue.player`).
    pub player_colors: Colors,
    pub page: Page,
    /// How many pages lie under this one.
    pub deep: usize,
    /// Shared with the list, which builds its rows when they come near.
    pub songs: Rc<Vec<Track>>,
    /// True once the current `LibrarySongs` topic has delivered a value.
    pub library_songs_loaded: bool,
    /// Saved preferences for Library tabs, filters, sorting, view modes and top period.
    pub library_prefs: LibraryPrefs,
    /// Library Albums tab cards (`library::Watch::LibraryAlbums`).
    pub library_albums: Option<Vec<Card>>,
    /// Library Artists tab cards (`library::Watch::LibraryArtists`).
    pub library_artists: Option<Vec<Card>>,
    /// Library Playlists tab cards (`library::Watch::LibraryPlaylists`).
    pub library_playlists: Option<Vec<PlaylistCard>>,
    /// Playlist tags and playlist-to-tags mapping (`library::Watch::Tags`).
    pub tags: TagsValue,
    /// Selected tag ids filtering the Playlists tab.
    pub chosen_tags: Vec<String>,
    /// Spotify sign-in status (`services::Watch::Spotify`).
    pub spotify: Option<SpotifyAccountValue>,
    /// Cached Spotify playlists for the Playlists tab (`services::Ask::SpotifyPlaylists`).
    pub spotify_lists: SpotifyListsState,
    /// YouTube accounts state (`services::Watch::Accounts`).
    pub accounts: Option<AccountsValue>,
    /// Active browser/cookie sign-in state (`services::Watch::SignIn`).
    pub signin: Option<SignInValue>,
    /// Library sync state (`services::Watch::Sync`).
    pub sync: Option<SyncValue>,
    /// Optional song count displayed on the "My top" auto-playlist row.
    pub top_count: Option<usize>,
    /// Songs of an open local album or artist (`LibraryAlbum` / `LibraryArtist`).
    pub collection_songs: Option<Rc<Vec<Track>>>,
    /// Songs of an open auto playlist or Downloaded tab (`AutoPlaylist`).
    pub auto_songs: Option<Rc<Vec<Track>>>,
    /// Live downloads queue (`library::Watch::Downloads`).
    pub downloads: Option<DownloadsValue>,
    /// Listening history (`library::Watch::History`).
    pub history: Option<HistoryValue>,
    /// Local listening statistics (`library::Watch::Stats`).
    pub stats: Option<StatsValue>,
    /// UI state for Stats & Year in Music pages.
    pub stats_ui: StatsUiState,
    /// Windows 24-hour clock preference from `Ready::clock24`.
    pub clock24: bool,
    /// Developer news announcements feed (`PageWatch::News`).
    pub news: Option<PageValue<NewsValue>>,
    /// Active news article markdown (`PageWatch::NewsArticle`).
    pub news_article: Option<PageValue<ArticleValue>>,
    /// Current filter text in the News search box.
    pub news_query: String,
    /// Live `(can_scroll_back, can_scroll_forward)` state per horizontal shelf key.
    pub shelf_scroll: HashMap<String, (bool, bool)>,
    /// Id and name of the pinned playlists.
    pub pins: Vec<(String, String)>,
    /// All speed dial pins as `(kind, id)`, e.g. `("SONG", "abc")`.
    pub pinned: HashSet<(String, String)>,
    /// Live liked, disliked and download marks from `SongMarks`.
    pub marks: std::rc::Rc<MarksStore>,
    /// Editable playlists for the "Add to playlist" dialog.
    pub editable_playlists: Vec<Card>,
    /// Pinned speed dial items shown on Home.
    pub speed_dial: Vec<Card>,
    /// Home feed state (`PageWatch::Home`).
    pub home: Option<PageValue<HomeValue>>,
    /// How Quick Picks is shown on Home (`HERO`, `CARD`, `LIST`).
    pub quick_picks_mode: QuickPicksMode,
    /// State of the Carousel "Roll" animation.
    pub roll: RollState,
    /// Active search page state.
    pub search: Option<PageValue<SearchValue>>,
    /// Active album page state (`PageWatch::Album`).
    pub album: Option<PageValue<AlbumValue>>,
    /// Active artist page state (`PageWatch::Artist`).
    pub artist: Option<PageValue<ArtistValue>>,
    /// Whether the artist page description is expanded.
    pub artist_desc_expanded: bool,
    /// Active artist items page state (`PageWatch::ArtistItems`).
    pub artist_items: Option<PageValue<ItemsValue>>,
    /// Active online YouTube playlist state (`PageWatch::OnlinePlaylist`).
    pub online_playlist: Option<PageValue<OnlinePlaylistValue>>,
    /// Active Spotify playlist state (`PageWatch::SpotifyPlaylist`).
    pub spotify_playlist: Option<PageValue<SpotifyValue>>,
    /// Active own/library playlist state (`library::Watch::Playlist`).
    pub local_playlist: Option<LocalPlaylistValue>,
    /// Active explore (moods & genres) state (`PageWatch::Explore`).
    pub explore: Option<PageValue<ExploreValue>>,
    /// Active new releases state (`PageWatch::NewReleases`).
    pub new_releases: Option<PageValue<ReleasesValue>>,
    /// Selected tab on the New Releases page.
    pub release_tab: ReleaseTab,
    /// Active charts state (`PageWatch::Charts`).
    pub charts: Option<PageValue<RowsValue>>,
    /// Active browse state (`PageWatch::Browse`).
    pub browse: Option<PageValue<RowsValue>>,
    /// Current text shown in the search box (updated live on typing or brain revision).
    pub search_input: String,
    /// Last `input_revision` received from the brain.
    pub search_brain_revision: u32,
    /// Monotonic revision passed to `InputSpec` whenever Rust replaces the search box text.
    pub search_box_revision: u64,
    pub player: Option<PlayerValue>,
    pub queue: Option<Rc<QueueValue>>,
    /// The last song of the run before, shown until the brain answers.
    pub last: Option<Track>,
    pub elapsed_ms: i64,
    pub duration_ms: i64,
    /// Where the hand holds the seek bar, 0 to 1.
    pub scrub: Option<f32>,
    pub queue_open: bool,
    /// True while the full-screen now-playing view covers the window.
    pub full_player_open: bool,
    /// Selected right pane when full player is narrower than 1200 dp.
    pub player_pane: PlayerPane,
    /// Backdrop blur radius in DIP (`blurRadius` setting).
    pub blur_radius: f32,
    /// Current song's lyrics (`services::Watch::Lyrics`).
    pub lyrics: Option<LyricsValue>,
    /// True while synced lyrics automatically scroll along with playback.
    pub lyrics_following: bool,
    /// Two-line karaoke strip above song name in full player (`karaokeStrip` setting).
    pub karaoke_strip: bool,
    /// Saved setting values from the brain (`SettingsValue.values`).
    pub settings_values: BTreeMap<String, Value>,
    /// Whether each secret setting is populated in the brain (`SettingsValue.secrets_set`).
    pub settings_secrets_set: BTreeMap<String, bool>,
    /// True once the initial `SETTINGS` topic or `Ready` event has populated settings.
    pub settings_loaded: bool,
    /// Active section on the Settings screen.
    pub settings_page: SettingsPage,
    /// Transient UI state for Settings controls (slider drags, etc.).
    pub settings_ui: SettingsUiState,
    /// Blocked artists watched while on Settings > Content (`library::Watch::BlockedArtists`).
    pub blocked_artists: Option<Vec<Card>>,
    /// Storage usage and data folder path watched on Settings > Storage (`services::Watch::Storage`).
    pub storage: Option<StorageValue>,
    /// True in the live app (shows Downloaded songs section on Storage settings).
    pub show_storage_downloads: bool,
    /// Last.fm and ListenBrainz connection state (`services::Watch::Scrobble`).
    pub scrobble: Option<ScrobbleValue>,
    /// True in the live app (shows Last.fm, ListenBrainz and Scrobble rules on Integration).
    pub show_scrobbling: bool,
    /// Active playlist copy state (`services::Watch::PlaylistCopy`).
    pub playlist_copy: Option<CopyValue>,
    /// Newer release available for the update banner (`services::Watch::Update`).
    pub update_available: Option<Release>,
    /// Version string displayed on Settings > About (`None` hides the version line in shots).
    pub about_version: Option<String>,
    /// True in the live app (shows Updates section inside Settings > About).
    pub show_update_settings: bool,
    /// True while first-run setup covers the window (`onboarding_completed == false`).
    pub setup_open: bool,
    /// Active step of first-run setup (`0..3`).
    pub setup_step: usize,
    pub notice: Option<NoticeValue>,
    pub notice_id: Option<PopupId>,
    pub dialog: Option<(PopupId, DialogState)>,
    pub overlays: Overlays<Act, ()>,
}

impl State {
    pub fn new(texts: Texts, colors: Colors) -> Self {
        Self {
            texts,
            colors,
            player_colors: Colors::DARK,
            page: Page::Home,
            deep: 0,
            songs: Rc::default(),
            library_songs_loaded: false,
            library_prefs: LibraryPrefs::default(),
            library_albums: None,
            library_artists: None,
            library_playlists: None,
            tags: TagsValue { tags: Vec::new(), of: std::collections::BTreeMap::new() },
            chosen_tags: Vec::new(),
            spotify: None,
            spotify_lists: SpotifyListsState::Idle,
            accounts: None,
            signin: None,
            sync: None,
            top_count: None,
            collection_songs: None,
            auto_songs: None,
            downloads: None,
            history: None,
            stats: None,
            stats_ui: StatsUiState::default(),
            clock24: false,
            news: None,
            news_article: None,
            news_query: String::new(),
            shelf_scroll: HashMap::new(),
            pins: Vec::new(),
            pinned: HashSet::new(),
            marks: Default::default(),
            editable_playlists: Vec::new(),
            speed_dial: Vec::new(),
            home: None,
            quick_picks_mode: QuickPicksMode::Hero,
            roll: RollState::Idle,
            search: None,
            album: None,
            artist: None,
            artist_desc_expanded: false,
            artist_items: None,
            online_playlist: None,
            spotify_playlist: None,
            local_playlist: None,
            explore: None,
            new_releases: None,
            release_tab: ReleaseTab::All,
            charts: None,
            browse: None,
            search_input: String::new(),
            search_brain_revision: 0,
            search_box_revision: 0,
            player: None,
            queue: None,
            last: None,
            elapsed_ms: 0,
            duration_ms: 0,
            scrub: None,
            queue_open: false,
            full_player_open: false,
            player_pane: PlayerPane::Lyrics,
            blur_radius: yd_ui::theme::dimens::BLUR_RADIUS_DEFAULT,
            lyrics: None,
            lyrics_following: true,
            karaoke_strip: true,
            settings_values: BTreeMap::new(),
            settings_secrets_set: BTreeMap::new(),
            settings_loaded: false,
            settings_page: SettingsPage::Appearance,
            settings_ui: SettingsUiState::default(),
            blocked_artists: None,
            storage: None,
            show_storage_downloads: true,
            scrobble: None,
            show_scrobbling: true,
            playlist_copy: None,
            update_available: None,
            about_version: Some(env!("CARGO_PKG_VERSION").into()),
            show_update_settings: true,
            setup_open: false,
            setup_step: 0,
            notice: None,
            notice_id: None,
            dialog: None,
            overlays: Overlays::default(),
        }
    }

    /// The song playing, or the last one of the run before.
    pub fn track(&self) -> Option<&Track> {
        match &self.player {
            Some(player) => player.track.as_ref(),
            None => self.last.as_ref(),
        }
    }

    pub fn seek_part(&self) -> f32 {
        let live = if self.duration_ms > 0 { self.elapsed_ms as f32 / self.duration_ms as f32 } else { 0.0 };
        self.scrub.unwrap_or(live).clamp(0.0, 1.0)
    }

    /// True when the seek bar can be dragged or clicked (`NowPlayingBar.kt::SeekRow`).
    pub fn seek_enabled(&self) -> bool {
        let loading = self.player.as_ref().is_some_and(|p| p.status == "loading");
        self.track().is_some() && !loading && self.duration_ms > 0
    }

    pub fn volume(&self) -> f32 {
        self.player.as_ref().map_or(1.0, |player| player.volume).clamp(0.0, 1.0)
    }

    /// True when either first-run setup or the full player covers the entire window.
    pub fn full_screen_covered(&self) -> bool {
        self.setup_open || self.full_player_open
    }
}

/// Where the parts of a window of this size lie, one rect per area.
pub fn rects(window: Size, queue_open: bool, right_to_left: bool) -> [Rect; AREAS] {
    let side = if window.width < COLLAPSE_BELOW { SIDE_SMALL } else { SIDE };
    let top = window.height - BAR - 3.0 * GAP;
    let panel = if queue_open { PANEL + GAP } else { 0.0 };
    let mut all = [
        Rect::new(GAP, GAP, side, top),
        Rect::new(side + 2.0 * GAP, GAP, window.width - side - 3.0 * GAP - panel, top),
        Rect::new(window.width - GAP - PANEL, GAP, if queue_open { PANEL } else { 0.0 }, top),
        Rect::new(GAP, window.height - BAR - GAP, window.width - 2.0 * GAP, BAR),
        Rect::new(0.0, 0.0, window.width, window.height),
        Rect::new(window.width - 80.0, 18.0, 60.0, 20.0),
        Rect::new(0.0, 0.0, window.width, window.height),
    ];
    // Full player and popups span the whole window; the window buttons go along, or they would lie
    // on the app's name.
    if right_to_left {
        for rect in &mut all {
            rect.x = window.width - rect.x - rect.width;
        }
    }
    all
}

pub fn collapsed(window: Size) -> bool {
    window.width < COLLAPSE_BELOW
}

type N = Node<Act>;

fn label(words: impl Into<Rc<str>>, style: TextStyle, color: Color) -> N {
    Node::text(TextSpec::new(words, style, color))
}

/// The glass of a part of the window: a tint over the window's glow and a light edge.
fn panel(colors: &Colors, node: N) -> N {
    let dark = dark(colors);
    let white = Color::argb(0xFFFF_FFFF);
    let surface = colors.surface.with_alpha(if dark { 0.54 } else { 0.55 });
    let edge: Rc<[(f32, Color)]> = if dark {
        Rc::from([
            (0.0, white.with_alpha(0.24)),
            (0.5, white.with_alpha(0.05)),
            (1.0, white.with_alpha(0.12)),
        ])
    } else {
        Rc::from([(0.0, white), (0.5, Color::argb(0x1200_0000)), (1.0, white)])
    };
    node.background(surface).border(1.0, Fill::Vertical(edge)).radius(RADIUS).clip()
}

pub fn dark(colors: &Colors) -> bool {
    let c = colors.surface;
    0.2126 * c.r + 0.7152 * c.g + 0.0722 * c.b < 0.5
}

/// The window behind the parts: its base colour and three soft lights (`windowGlow`).
pub fn glow(canvas: &mut Canvas, window: Size, colors: &Colors, glass: bool) {
    let mix = |a: f32, b: f32| a + (b - a) * 0.55;
    let surface = colors.surface;
    let base = if dark(colors) {
        Color { r: mix(surface.r, 0.0), g: mix(surface.g, 0.0), b: mix(surface.b, 0.0), a: 1.0 }
    } else {
        colors.surface_container
    };
    canvas.clear(base);
    // No glow without blur, and none in pure black.
    if !glass || surface.r + surface.g + surface.b == 0.0 {
        return;
    }
    let strength = if dark(colors) { 1.0 } else { 0.85 };
    let longest = window.width.max(window.height);
    for (color, alpha, x, y, reach) in [
        (colors.primary, 0.68, 0.05, 0.0, 0.55),
        (colors.tertiary, 0.62, 1.0, 0.25, 0.55),
        (colors.primary, 0.52, 0.55, 1.1, 0.50),
    ] {
        let r = longest * reach;
        let rect = Rect::new(window.width * x - r, window.height * y - r, 2.0 * r, 2.0 * r);
        let stops = Rc::from([(0.0, color.with_alpha(alpha * strength)), (1.0, color.with_alpha(0.0))]);
        canvas.fill(rect, 0.0, &Fill::Radial(stops));
    }
}

fn icon_button(icon: IconId, size: f32, color: Color, colors: &Colors, name: &str, act: Act) -> N {
    Node::stack(vec![Node::icon(icon, size * 0.56, color)])
        .centre()
        .size(size, size)
        .radius(ROUND)
        .hover(colors.on_surface.with_alpha(0.08))
        .named(name)
        .on_click(act)
}

pub struct Sidebar<'a>(pub &'a State);

impl Area for Sidebar<'_> {
    type Action = Act;

    fn build(&self, cx: &BuildCx) -> N {
        let state = self.0;
        let colors = &state.colors;
        let texts = &state.texts;
        let small = collapsed(cx.window);
        let news_unread = state.news.as_ref().and_then(|feed| feed.value.as_ref()).is_some_and(|v| v.unread);
        let item_with_badge = |page: Page, icon: IconId, badge: bool| {
            let selected = state.page.is_same(&page)
                || (page == Page::Stats && state.page == Page::YearInMusic)
                || (page == Page::News && matches!(state.page, Page::NewsArticle { .. }));
            let color = if selected { colors.primary } else { colors.on_surface_variant };
            let name =
                if page == Page::News { texts.get(Text::DesktopNews).to_owned() } else { page.title(texts) };
            let icon_node = if badge {
                let dot = Node::stack(vec![]).size(8.0, 8.0).radius(ROUND).background(colors.primary);
                Node::stack(vec![Node::icon(icon, 22.0, color), dot.self_align(Align::End, Align::Start)])
                    .size(24.0, 24.0)
                    .centre()
            } else {
                Node::icon(icon, 22.0, color)
            };
            let mut parts = vec![icon_node];
            if !small {
                parts.push(label(name.as_str(), text::TITLE_SMALL, color).width(Length::Fill(1.0)));
            }
            let row = Node::row(parts)
                .gap(14.0)
                .align_y(Align::Center)
                .fill_width()
                .height(Length::Fixed(44.0))
                .radius(12.0)
                .named(name)
                .on_click(Act::Go(page))
                .press_scale(1.0);
            let row = if small { row.centre() } else { row.padding_xy(12.0, 0.0) };
            if selected {
                row.background(colors.primary.with_alpha(0.14))
            } else {
                row.hover(colors.on_surface.with_alpha(0.07))
            }
        };
        let item = |page: Page, icon: IconId| item_with_badge(page, icon, false);
        let filled = |page: Page, on: IconId, off: IconId| {
            let icon = if state.page == page { on } else { off };
            item(page, icon)
        };
        let mark = crate::settings::about::app_icon(28.0);
        let mut brand = vec![mark];
        if !small {
            brand.push(Node::text(TextSpec::new("Yuma", text::TITLE_LARGE, colors.on_surface).weight(700)));
        }
        let brand =
            Node::row(brand).gap(10.0).align_y(Align::Center).fill_width().height(Length::Fixed(44.0));
        let brand = if small { brand.centre() } else { brand.padding_xy(8.0, 0.0) };
        let mut all = vec![
            brand,
            filled(Page::Home, IconId::IcHome, IconId::IcHomeOutline),
            item(Page::Search, IconId::IcSearch),
            item(Page::Explore, IconId::ShortcutExplore),
            filled(Page::Library, IconId::IcLibrary, IconId::IcLibraryOutline),
            item(Page::History, IconId::History),
            item(Page::Stats, IconId::TrendingUp),
            item_with_badge(Page::News, IconId::Newspaper, news_unread),
            filled(Page::Settings, IconId::IcSettings, IconId::IcSettingsOutline),
            Node::stack(vec![]).fill_width().height(Length::Fixed(1.0)).background(colors.outline_variant),
        ];
        if !small {
            let secondary = colors.text_secondary;
            all.push(
                label(texts.get(Text::DesktopPinnedPlaylists), text::LABEL_MEDIUM, secondary)
                    .padding_xy(12.0, 4.0),
            );
            if state.pins.is_empty() {
                let words =
                    TextSpec::new(texts.get(Text::DesktopNoPinnedPlaylists), text::BODY_SMALL, secondary);
                all.push(Node::text(words.lines(3)).fill_width().padding_xy(12.0, 0.0));
            }
        }
        all.extend(state.pins.iter().map(|(id, title)| {
            item(Page::Playlist { id: id.clone(), title: title.clone() }, IconId::QueueMusic)
                .on_menu(Act::OpenMenu(MenuTarget::PinnedPlaylist { id: id.clone() }))
        }));
        panel(colors, Node::scroll(all).key("pins").gap(2.0).padding(12.0).fill_width().fill_height())
    }
}

pub struct PageArea<'a>(pub &'a State);

impl Area for PageArea<'_> {
    type Action = Act;

    fn build(&self, cx: &BuildCx) -> N {
        let state = self.0;
        let colors = &state.colors;
        let page_width = rects(cx.window, state.queue_open, cx.right_to_left)[PAGE].width;
        let mut header = Vec::new();
        if state.deep > 0 {
            let name = state.texts.get(Text::BackButtonDesc);
            header.push(
                icon_button(IconId::ArrowBack, 40.0, colors.on_surface, colors, name, Act::Back).key("back"),
            );
        }
        let title = state.page.title(&state.texts);
        header.push(
            Node::text(TextSpec::new(title, text::HEADLINE_MEDIUM, colors.on_surface).weight(700))
                .width(Length::Fill(1.0))
                .edges(8.0, 0.0, 80.0, 0.0),
        );
        let header = Node::row(header)
            .gap(4.0)
            .align_y(Align::Center)
            .padding_xy(16.0, 0.0)
            .fill_width()
            .height(Length::Fixed(HEADER));
        let content = match &state.page {
            Page::Library => build_library(state),
            Page::LibraryAlbum { .. } | Page::LibraryArtist { .. } => build_collection(state),
            Page::AutoPlaylist(kind) => build_auto_playlist(*kind, state),
            Page::DownloadedSongs => build_auto_playlist(AutoPlaylistKind::Downloaded, state),
            Page::History => build_history(state),
            Page::Stats => build_stats(state, page_width),
            Page::YearInMusic => build_year_in_music(state, page_width),
            Page::News => build_news(state, page_width),
            Page::NewsArticle { id, .. } => build_news_article(id, state, page_width),
            Page::Search => build_search(state),
            Page::Home => build_home(state, page_width),
            Page::Album { id, .. } => build_album(id, state, page_width),
            Page::Artist { id, .. } => build_artist(id, state, page_width),
            Page::ArtistItems { id, params, .. } => build_artist_items(id, params.as_deref(), state),
            Page::OnlinePlaylist { id, .. } => build_online_playlist(id, state),
            Page::SpotifyPlaylist { id, .. } => build_spotify_playlist(id, state),
            Page::Playlist { id, .. } => build_local_playlist(id, state),
            Page::Explore => build_explore(state, page_width),
            Page::NewReleases => build_new_releases(state),
            Page::Charts => build_charts(state, page_width),
            Page::Browse { id, params, .. } => build_browse(id, params.as_deref(), state, page_width),
            Page::Settings => build_settings(state),
        };
        let mut all = vec![header];
        if let Some(banner) = crate::settings::about::build_update_banner(state) {
            all.push(banner);
        }
        all.push(content.height(Length::Fill(1.0)));
        panel(colors, Node::column(all).fill_width().fill_height())
    }
}

/// The key of the scrolling part of a page.
pub fn list_key(page: &Page) -> &'static str {
    match page {
        Page::Library => "library-list",
        Page::Playlist { .. } => PLAYLIST_LIST_KEY,
        _ => "page-list",
    }
}

fn notice_bar(state: &State, notice: &NoticeValue) -> N {
    let text_of = Text::ALL.iter().find(|text| text.name() == notice.code);
    let words = match text_of {
        Some(text) => {
            let args: Vec<&dyn std::fmt::Display> =
                notice.args.iter().map(|arg| arg as &dyn std::fmt::Display).collect();
            state.texts.format(*text, &args)
        }
        None => notice.code.clone(),
    };
    let (action_label, on_action) = if notice.action.as_deref() == Some("undo") {
        (Some(Rc::from(state.texts.get(Text::Undo))), Some(Act::Notice(notice.n)))
    } else {
        (None, None)
    };
    notice_node(words, action_label, on_action, &state.colors)
}

/// Overlays drawn inside the window over everything else: notices, tooltips, dialogs, menus.
pub struct PopupArea<'a>(pub &'a State);

impl Area for PopupArea<'_> {
    type Action = Act;

    fn build(&self, cx: &BuildCx) -> N {
        let state = self.0;
        let colors =
            if state.full_player_open && !state.setup_open { &state.player_colors } else { &state.colors };
        let bounds = Rect::new(0.0, 0.0, cx.window.width, cx.window.height);
        let mut layers = Vec::new();
        if let Some(notice) = &state.notice {
            let area_rect = if state.full_screen_covered() {
                bounds
            } else {
                rects(cx.window, state.queue_open, cx.right_to_left)[PAGE]
            };
            let positioned = Node::stack(vec![notice_bar(state, notice)])
                .align_x(Align::Center)
                .align_y(Align::End)
                .size(area_rect.width, area_rect.height)
                .padding(12.0)
                .at(Point { x: area_rect.x, y: area_rect.y });
            layers.push(positioned);
        }
        if !state.overlays.has_modal()
            && let Some((_, tip, anchor)) = state.overlays.tooltip()
        {
            layers.push(tooltip_node(tip, anchor, bounds, cx.right_to_left, colors));
        }
        if let Some((_, dialog)) = &state.dialog {
            layers.push(dialog_overlay(dialog, state));
        }
        if let Some(root_id) = state.overlays.menu.root_id() {
            layers.extend(state.overlays.menu.build_nodes(
                bounds,
                cx.right_to_left,
                colors,
                Act::DismissMenu(root_id),
                Act::OpenSubmenu,
            ));
        }
        Node::stack(layers).fill_width().fill_height()
    }
}

pub struct FullPlayerArea<'a>(pub &'a State);

impl Area for FullPlayerArea<'_> {
    type Action = Act;

    fn build(&self, cx: &BuildCx) -> N {
        if self.0.setup_open {
            return crate::settings::setup::build_setup(self.0);
        }
        if !self.0.full_player_open {
            return Node::stack(vec![]);
        }
        build_full_player(self.0, cx.window)
    }
}

pub struct QueueArea<'a>(pub &'a State);

impl Area for QueueArea<'_> {
    type Action = Act;

    fn build(&self, _cx: &BuildCx) -> N {
        let state = self.0;
        if !state.queue_open {
            return Node::stack(vec![]);
        }
        panel(&state.colors, build_queue_panel(state))
    }
}

pub fn clock(ms: i64) -> String {
    let seconds = ms.max(0) / 1000;
    let (hours, minutes, seconds) = (seconds / 3600, seconds / 60 % 60, seconds % 60);
    if hours > 0 { format!("{hours}:{minutes:02}:{seconds:02}") } else { format!("{minutes}:{seconds:02}") }
}

pub struct PlayerBar<'a>(pub &'a State);

impl Area for PlayerBar<'_> {
    type Action = Act;

    fn build(&self, cx: &BuildCx) -> N {
        panel(&self.0.colors, build_player_bar(self.0, cx.window.width))
    }
}

pub struct WindowButtons<'a>(pub &'a State);

impl Area for WindowButtons<'_> {
    type Action = Act;

    fn build(&self, _cx: &BuildCx) -> N {
        let texts = &self.0.texts;
        // In Windows' order: minimise, maximise, close.
        let dot = |id: CustomId, key: &'static str, name: Text, act: Act| {
            Node::new(Kind::Custom(id)).key(key).size(20.0, 20.0).named(texts.get(name)).on_click(act)
        };
        Node::row(vec![
            dot(DOTS[0], "min", Text::DesktopWindowMinimize, Act::Minimise),
            dot(DOTS[1], "max", Text::DesktopWindowMaximize, Act::Maximise),
            dot(DOTS[2], "close", Text::Close, Act::Close),
        ])
    }
}

/// Draws the seek bar, the volume bar and the round buttons. `over_buttons`: the mouse is over
/// the three buttons, which then show their signs.
pub fn draw_custom(canvas: &mut Canvas, id: CustomId, rect: Rect, state: &State, over_buttons: bool) {
    let colors = if state.full_player_open { &state.player_colors } else { &state.colors };
    if id == SEEK || id == VOLUME {
        let enabled = if id == SEEK { state.seek_enabled() } else { true };
        let part = if id == SEEK { state.seek_part() } else { state.volume() };
        let track_color =
            if enabled { colors.primary.with_alpha(0.3) } else { colors.on_surface.with_alpha(0.12) };
        let fill_color = if enabled { colors.primary } else { colors.on_surface.with_alpha(0.38) };
        let line =
            Rect::new(rect.x + 6.0, rect.y + rect.height / 2.0 - 2.0, (rect.width - 12.0).max(0.0), 4.0);
        canvas.fill_round_rect(line, 2.0, track_color);
        let done = line.width * part;
        let from = if canvas.right_to_left { line.x + line.width - done } else { line.x };
        if done > 0.5 {
            canvas.fill_round_rect(Rect::new(from, line.y, done, line.height), 2.0, fill_color);
        }
        let knob = if canvas.right_to_left { line.x + line.width - done } else { line.x + done };
        canvas.fill_round_rect(Rect::new(knob - 6.0, line.y - 4.0, 12.0, 12.0), 6.0, fill_color);
        return;
    }
    let Some(which) = DOTS.iter().position(|dot| *dot == id) else { return };
    let color = Color::argb([0xFFFE_BC2E, 0xFF28_C840, 0xFFFF_5F57][which]);
    let centre = Point { x: rect.x + rect.width / 2.0, y: rect.y + rect.height / 2.0 };
    canvas.fill_round_rect(Rect::new(centre.x - 6.0, centre.y - 6.0, 12.0, 12.0), 6.0, color);
    if !over_buttons {
        return;
    }
    let ink = Color::argb(0xB300_0000);
    let at = |x: f32, y: f32| Point { x: centre.x + x, y: centre.y + y };
    let mut line = |from: Point, to: Point| canvas.polyline(&[from, to], 1.4, ink);
    match which {
        0 => line(at(-3.0, 0.0), at(3.0, 0.0)),
        1 => {
            line(at(-3.0, 0.0), at(3.0, 0.0));
            line(at(0.0, -3.0), at(0.0, 3.0));
        }
        _ => {
            line(at(-2.5, -2.5), at(2.5, 2.5));
            line(at(2.5, -2.5), at(-2.5, 2.5));
        }
    }
}

/// Builds and places the parts that changed. When the full player is open, the pages underneath
/// stay as they are without rebuilding (`AppShell.kt`).
pub fn update(hosts: &mut [Host<Act>; AREAS], state: &State, cx: &BuildCx, text: &mut dyn MeasureText) {
    let rects = rects(cx.window, state.queue_open, cx.right_to_left);
    let [side, page, queue, bar, full_player, buttons, popups] = hosts;
    if state.full_screen_covered() {
        full_player.update(&FullPlayerArea(state), cx, rects[FULL_PLAYER], text);
        buttons.update(&WindowButtons(state), cx, rects[BUTTONS], text);
        popups.update(&PopupArea(state), cx, rects[POPUPS], text);
    } else {
        side.update(&Sidebar(state), cx, rects[SIDEBAR], text);
        page.update(&PageArea(state), cx, rects[PAGE], text);
        queue.update(&QueueArea(state), cx, rects[QUEUE], text);
        bar.update(&PlayerBar(state), cx, rects[PLAYER_BAR], text);
        full_player.update(&FullPlayerArea(state), cx, Rect::default(), text);
        buttons.update(&WindowButtons(state), cx, rects[BUTTONS], text);
        popups.update(&PopupArea(state), cx, rects[POPUPS], text);
    }
}

/// Draws the window: either first-run setup, the full player over its cached backdrop, or the
/// normal shell over the window glow. Both the live window and `--shot` use this.
#[allow(clippy::too_many_arguments)]
pub fn paint(
    canvas: &mut Canvas,
    hosts: &[Host<Act>; AREAS],
    state: &State,
    window: Size,
    blur: bool,
    over_buttons: bool,
    now: Instant,
    animations: bool,
    pictures: &mut Pictures,
    backdrop: &mut Backdrop,
    ui: Option<&Interaction>,
) {
    if state.setup_open {
        canvas.clear(state.colors.surface);
        for area in [FULL_PLAYER, BUTTONS, POPUPS] {
            let host = &hosts[area];
            let (Some(tree), Some(placed)) = (host.tree(), host.placed()) else { continue };
            let mut live = Live {
                now,
                animations,
                pictures: Some(&mut *pictures),
                marks: ui.and_then(|ui| ui.marks(area)),
                ring: state.colors.primary,
                ..Live::still()
            };
            paint_live(canvas, tree, placed, &mut live, &mut |canvas, id, rect| {
                draw_custom(canvas, id, rect, state, over_buttons);
            });
        }
        return;
    }

    if state.full_player_open {
        let cover = state.track().and_then(|t| t.thumbnail_url.as_deref());
        backdrop.draw(canvas, cover, blur, state.blur_radius, pictures, now);
        for area in [FULL_PLAYER, BUTTONS, POPUPS] {
            let host = &hosts[area];
            let (Some(tree), Some(placed)) = (host.tree(), host.placed()) else { continue };
            let mut live = Live {
                now,
                animations,
                pictures: Some(&mut *pictures),
                marks: ui.and_then(|ui| ui.marks(area)),
                ring: state.player_colors.primary,
                ..Live::still()
            };
            paint_live(canvas, tree, placed, &mut live, &mut |canvas, id, rect| {
                draw_custom(canvas, id, rect, state, over_buttons);
            });
        }
        return;
    }

    glow(canvas, window, &state.colors, blur);
    for area in [SIDEBAR, PAGE, QUEUE, PLAYER_BAR, BUTTONS, POPUPS] {
        let host = &hosts[area];
        let (Some(tree), Some(placed)) = (host.tree(), host.placed()) else { continue };
        let mut live = Live {
            now,
            animations,
            pictures: Some(&mut *pictures),
            marks: ui.and_then(|ui| ui.marks(area)),
            ring: state.colors.primary,
            ..Live::still()
        };
        paint_live(canvas, tree, placed, &mut live, &mut |canvas, id, rect| {
            draw_custom(canvas, id, rect, state, over_buttons);
        });
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_parts_fill_the_window_and_the_sidebar_folds_below_1000() {
        let wide = rects(Size { width: 1400.0, height: 700.0 }, false, false);
        assert_eq!((wide[SIDEBAR].width, wide[PAGE].x), (232.0, 248.0));
        assert_eq!(wide[PAGE].x + wide[PAGE].width, 1392.0);
        assert_eq!(wide[PLAYER_BAR].y + wide[PLAYER_BAR].height, 692.0);
        let narrow = rects(Size { width: 900.0, height: 600.0 }, true, false);
        assert_eq!(narrow[SIDEBAR].width, 72.0);
        assert_eq!(narrow[PAGE].x + narrow[PAGE].width + GAP, narrow[QUEUE].x);
        let mirrored = rects(Size { width: 900.0, height: 600.0 }, false, true);
        assert_eq!(mirrored[SIDEBAR].x + mirrored[SIDEBAR].width, 892.0);
        // The window buttons are never on the sidebar, which holds the app's name.
        for rects in [&wide, &narrow, &mirrored] {
            let (buttons, side) = (rects[BUTTONS], rects[SIDEBAR]);
            assert!(buttons.x >= side.x + side.width || buttons.x + buttons.width <= side.x);
        }
    }

    #[test]
    fn times_are_written_as_the_app_writes_them() {
        assert_eq!(clock(0), "0:00");
        assert_eq!(clock(200_999), "3:20");
        assert_eq!(clock(3_725_000), "1:02:05");
    }
}
