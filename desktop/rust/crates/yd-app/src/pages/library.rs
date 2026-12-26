// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/library/{LibraryScreen,LibraryItems,SortControl,CollectionScreen,CollectionRow,
// AutoPlaylistScreen,DislikedList}.kt.

//! Library tabs (Songs, Albums, Artists, Playlists, Downloaded), sorting & filtering controls,
//! list/grid views, local album/artist collection screens, auto playlists and disliked songs.

use std::rc::Rc;

use yd_bridge::library::{DownloadRow, MarkState, TagValue};
use yd_bridge::messages::{Card, CardKind, Track};
use yd_bridge::services::SpotifyList;
use yd_ui::controls::{
    ButtonKind, GridItem, IconButton, button, circular_progress, cover_box_with_icon, filter_chip,
};
use yd_ui::icons::IconId;
use yd_ui::node::{Align, Key, Length, Node, ROUND, Role, TextSpec};
use yd_ui::popup::MenuEntry;
use yd_ui::theme::{Color, Colors, dimens, text};

use crate::pages::items::{
    TRACK_ROW_HEIGHT, TrackRowOptions, card_click_action, card_cover, card_menu_target, download_all_buttons,
    empty_list, mark_icon, track_row,
};
use crate::pages::menus::MenuTarget;
use crate::pages::{DownloadMark, format_line};
use crate::shell::{Act, Page, State};
use crate::texts::{Text, Texts};

/// Special Spotify playlist id for the user's liked songs (`SpotifyWeb.kt::SPOTIFY_LIKED_ID`).
pub const SPOTIFY_LIKED_ID: &str = "spotify:liked";

/// Default tag swatch colours (`TagEntity.kt::DEFAULT_COLORS`).
pub const DEFAULT_TAG_COLORS: [&str; 14] = [
    "#FF6B6B", "#4ECDC4", "#45B7D1", "#FFA07A", "#98D8C8", "#F7DC6F", "#BB8FCE", "#85C1E2", "#F8B739",
    "#52B788", "#E63946", "#457B9D", "#F4A261", "#2A9D8F",
];

/// Source filter on the Playlists tab (`PlaylistsTab.kt::PlaylistSource`).
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum PlaylistSource {
    #[default]
    All,
    Device,
    YouTube,
    Spotify,
}

impl PlaylistSource {
    pub const ALL: [Self; 4] = [Self::All, Self::Device, Self::YouTube, Self::Spotify];

    pub fn as_str(self) -> &'static str {
        match self {
            Self::All => "ALL",
            Self::Device => "DEVICE",
            Self::YouTube => "YOUTUBE",
            Self::Spotify => "SPOTIFY",
        }
    }

    pub fn from_setting(value: &str) -> Self {
        match value {
            "DEVICE" => Self::Device,
            "YOUTUBE" => Self::YouTube,
            "SPOTIFY" => Self::Spotify,
            _ => Self::All,
        }
    }

    pub fn label(self) -> Text {
        match self {
            Self::All => Text::FilterAll,
            Self::Device => Text::DesktopSourceThisPc,
            Self::YouTube => Text::DesktopSourceYtm,
            Self::Spotify => Text::SpotifyIntegration,
        }
    }
}

/// Loading state of the signed-in user's Spotify playlists (`Ask::SpotifyPlaylists`).
#[derive(Clone, Debug, Default, PartialEq)]
pub enum SpotifyListsState {
    #[default]
    Idle,
    Loading,
    Failed,
    Ready(Vec<SpotifyList>),
}

/// Parses a `#RRGGBB` or `#AARRGGBB` tag hex colour (`Tags.kt::tagColor`).
pub fn tag_color(hex: &str, fallback: Color) -> Color {
    let digits = hex.strip_prefix('#').unwrap_or(hex);
    let Ok(value) = u32::from_str_radix(digits, 16) else { return fallback };
    match digits.len() {
        6 => Color::argb(0xFF00_0000 | value),
        8 => Color::argb(value),
        _ => fallback,
    }
}

/// 10 dp circular colour dot for a tag (`Tags.kt::TagDot`).
pub fn tag_dot(hex: &str, colors: &Colors) -> Node<Act> {
    Node::stack(vec![]).size(10.0, 10.0).radius(ROUND).background(tag_color(hex, colors.text_secondary))
}

/// Tag chip with leading coloured dot (`Tags.kt::TagChip`).
pub fn tag_chip(tag: &TagValue, selected: bool, on_click: Act, colors: &Colors) -> Node<Act> {
    let (bg, fg, border) = if selected {
        (Some(colors.secondary_container), colors.on_secondary_container, None)
    } else {
        (None, colors.on_surface_variant, Some(colors.outline))
    };
    let mut chip = Node::row(vec![
        tag_dot(&tag.color, colors),
        Node::text(TextSpec::new(tag.name.as_str(), text::LABEL_LARGE, fg)),
    ])
    .gap(8.0)
    .align_y(Align::Center)
    .height(Length::Fixed(32.0))
    .padding_xy(12.0, 0.0)
    .radius(8.0)
    .hover(colors.on_surface.with_alpha(0.08))
    .named(tag.name.as_str())
    .role(Role::Button)
    .selected(selected)
    .on_click(on_click);
    if let Some(bg) = bg {
        chip = chip.background(bg);
    }
    if let Some(border) = border {
        chip = chip.border(1.0, border);
    }
    chip
}

/// Height of one album, artist or playlist row in list view (`CollectionRow.kt`).
pub const COLLECTION_ROW_HEIGHT: f32 = 64.0;
/// Grid cell width (`GridCells.Adaptive(width + 16.dp)` in `LibraryItems.kt`).
pub const LIBRARY_GRID_CELL_WIDTH: f32 = dimens::GRID_THUMBNAIL_HEIGHT + 16.0;
/// Grid cell height (`GridItem` cover + gap + title + subtitle + padding + vertical spacing).
pub const LIBRARY_GRID_CELL_HEIGHT: f32 = dimens::GRID_THUMBNAIL_HEIGHT + 64.0;

/// Active tab of the Library page (`LibraryScreen.kt::LibraryTab`).
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum LibraryTab {
    #[default]
    Songs,
    Albums,
    Artists,
    Playlists,
    Downloaded,
}

impl LibraryTab {
    pub const ALL: [Self; 5] = [Self::Songs, Self::Albums, Self::Artists, Self::Playlists, Self::Downloaded];

    pub fn as_str(self) -> &'static str {
        match self {
            Self::Songs => "SONGS",
            Self::Albums => "ALBUMS",
            Self::Artists => "ARTISTS",
            Self::Playlists => "PLAYLISTS",
            Self::Downloaded => "DOWNLOADED",
        }
    }

    pub fn from_setting(value: &str) -> Self {
        match value {
            "ALBUMS" => Self::Albums,
            "ARTISTS" => Self::Artists,
            "PLAYLISTS" => Self::Playlists,
            "DOWNLOADED" => Self::Downloaded,
            _ => Self::Songs,
        }
    }

    pub fn label(self) -> Text {
        match self {
            Self::Songs => Text::Songs,
            Self::Albums => Text::Albums,
            Self::Artists => Text::Artists,
            Self::Playlists => Text::Playlists,
            Self::Downloaded => Text::FilterDownloaded,
        }
    }
}

/// Filter of the Songs tab (`SongFilter.kt`).
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum SongFilter {
    #[default]
    Liked,
    Library,
}

impl SongFilter {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Liked => "LIKED",
            Self::Library => "LIBRARY",
        }
    }

    pub fn from_setting(value: &str) -> Self {
        match value {
            "LIBRARY" => Self::Library,
            _ => Self::Liked,
        }
    }
}

/// Filter of the Albums or Artists tab (`CollectionFilter`).
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum CollectionFilter {
    #[default]
    Library,
    Liked,
}

impl CollectionFilter {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Library => "LIBRARY",
            Self::Liked => "LIKED",
        }
    }

    pub fn from_setting(value: &str) -> Self {
        match value {
            "LIKED" => Self::Liked,
            _ => Self::Library,
        }
    }
}

/// Row list or card grid (`LibraryItems.kt::LibraryViewType`).
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum LibraryViewType {
    #[default]
    List,
    Grid,
}

impl LibraryViewType {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::List => "LIST",
            Self::Grid => "GRID",
        }
    }

    pub fn from_setting(value: &str) -> Self {
        match value {
            "GRID" => Self::Grid,
            _ => Self::List,
        }
    }

    pub fn toggled(self) -> Self {
        match self {
            Self::List => Self::Grid,
            Self::Grid => Self::List,
        }
    }
}

/// App-generated playlists (`AutoPlaylistKind.kt`).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum AutoPlaylistKind {
    Liked,
    Top,
    Downloaded,
    Disliked,
}

impl AutoPlaylistKind {
    pub fn as_str(self) -> &'static str {
        match self {
            Self::Liked => "LIKED",
            Self::Top => "TOP",
            Self::Downloaded => "DOWNLOADED",
            Self::Disliked => "DISLIKED",
        }
    }

    pub fn title(self, texts: &Texts) -> &'static str {
        match self {
            Self::Liked => texts.get(Text::LikedSongs),
            Self::Top => texts.get(Text::MyTop),
            Self::Downloaded => texts.get(Text::DownloadedSongs),
            Self::Disliked => texts.get(Text::DislikedSongs),
        }
    }
}

/// Period chips on "My top" (`AutoPlaylistScreen.kt::TopPeriod`).
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum TopPeriod {
    #[default]
    AllTime,
    Day,
    Week,
    Month,
    Year,
}

impl TopPeriod {
    pub const ALL: [Self; 5] = [Self::AllTime, Self::Day, Self::Week, Self::Month, Self::Year];

    pub fn as_str(self) -> &'static str {
        match self {
            Self::AllTime => "ALL_TIME",
            Self::Day => "DAY",
            Self::Week => "WEEK",
            Self::Month => "MONTH",
            Self::Year => "YEAR",
        }
    }

    pub fn from_setting(value: &str) -> Self {
        match value {
            "DAY" => Self::Day,
            "WEEK" => Self::Week,
            "MONTH" => Self::Month,
            "YEAR" => Self::Year,
            _ => Self::AllTime,
        }
    }

    pub fn label(self) -> Text {
        match self {
            Self::AllTime => Text::AllTime,
            Self::Day => Text::Past24Hours,
            Self::Week => Text::PastWeek,
            Self::Month => Text::PastMonth,
            Self::Year => Text::PastYear,
        }
    }
}

/// Which sort dropdown menu is being opened (`SortControl.kt`).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum SortTarget {
    Songs,
    Albums,
    Artists,
    Playlists,
    Downloads,
}

impl SortTarget {
    pub fn type_key(self) -> &'static str {
        match self {
            Self::Songs => "songSortType",
            Self::Albums => "albumSortType",
            Self::Artists => "artistSortType",
            Self::Playlists => "playlistSortType",
            Self::Downloads => "downloadSortType",
        }
    }

    pub fn desc_key(self) -> &'static str {
        match self {
            Self::Songs => "songSortDescending",
            Self::Albums => "albumSortDescending",
            Self::Artists => "artistSortDescending",
            Self::Playlists => "playlistSortDescending",
            Self::Downloads => "downloadSortDescending",
        }
    }

    pub fn options(self) -> &'static [(&'static str, Text)] {
        match self {
            Self::Songs => &[
                ("CREATE_DATE", Text::SortByCreateDate),
                ("NAME", Text::SortByName),
                ("ARTIST", Text::SortByArtist),
                ("PLAY_TIME", Text::SortByPlayTime),
            ],
            Self::Downloads => &[
                ("CREATE_DATE", Text::SortByCreateDate),
                ("NAME", Text::SortByName),
                ("ARTIST", Text::SortByArtist),
            ],
            Self::Albums | Self::Artists => &[
                ("CREATE_DATE", Text::SortByCreateDate),
                ("NAME", Text::SortByName),
                ("SONG_COUNT", Text::DesktopSortSongCount),
                ("PLAY_TIME", Text::SortByPlayTime),
            ],
            Self::Playlists => &[
                ("CREATE_DATE", Text::SortByCreateDate),
                ("NAME", Text::SortByName),
                ("SONG_COUNT", Text::DesktopSortSongCount),
                ("LAST_UPDATED", Text::SortByLastUpdated),
            ],
        }
    }
}

/// Persisted Library preferences (defaults mirror `brain/topics/Settings.kt`).
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct LibraryPrefs {
    pub tab: LibraryTab,
    pub song_filter: SongFilter,
    pub song_sort: String,
    pub song_desc: bool,
    pub album_filter: CollectionFilter,
    pub album_sort: String,
    pub album_desc: bool,
    pub album_view: LibraryViewType,
    pub artist_filter: CollectionFilter,
    pub artist_sort: String,
    pub artist_desc: bool,
    pub artist_view: LibraryViewType,
    pub playlist_source: PlaylistSource,
    pub playlist_sort: String,
    pub playlist_desc: bool,
    pub playlist_view: LibraryViewType,
    pub download_sort: String,
    pub download_desc: bool,
    pub top_period: TopPeriod,
    /// True in the real app (where `Downloads` is always present); screenshots of Compose tests
    /// that omit the download service can set this to false.
    pub show_downloaded_tab: bool,
}

impl Default for LibraryPrefs {
    fn default() -> Self {
        Self {
            tab: LibraryTab::Songs,
            song_filter: SongFilter::Liked,
            song_sort: "CREATE_DATE".into(),
            song_desc: true,
            album_filter: CollectionFilter::Library,
            album_sort: "CREATE_DATE".into(),
            album_desc: true,
            album_view: LibraryViewType::List,
            artist_filter: CollectionFilter::Library,
            artist_sort: "CREATE_DATE".into(),
            artist_desc: true,
            artist_view: LibraryViewType::List,
            playlist_source: PlaylistSource::All,
            playlist_sort: "CREATE_DATE".into(),
            playlist_desc: true,
            playlist_view: LibraryViewType::List,
            download_sort: "CREATE_DATE".into(),
            download_desc: true,
            top_period: TopPeriod::AllTime,
            show_downloaded_tab: true,
        }
    }
}

impl LibraryPrefs {
    pub fn apply_settings(&mut self, values: &std::collections::BTreeMap<String, serde_json::Value>) {
        let str_of = |key: &str| values.get(key).and_then(serde_json::Value::as_str);
        let bool_of = |key: &str| values.get(key).and_then(serde_json::Value::as_bool);
        if let Some(v) = str_of("chipSortType") {
            self.tab = LibraryTab::from_setting(v);
        }
        if let Some(v) = str_of("songFilter") {
            self.song_filter = SongFilter::from_setting(v);
        }
        if let Some(v) = str_of("songSortType") {
            self.song_sort = v.to_owned();
        }
        if let Some(v) = bool_of("songSortDescending") {
            self.song_desc = v;
        }
        if let Some(v) = str_of("albumFilter") {
            self.album_filter = CollectionFilter::from_setting(v);
        }
        if let Some(v) = str_of("albumSortType") {
            self.album_sort = v.to_owned();
        }
        if let Some(v) = bool_of("albumSortDescending") {
            self.album_desc = v;
        }
        if let Some(v) = str_of("albumViewType") {
            self.album_view = LibraryViewType::from_setting(v);
        }
        if let Some(v) = str_of("artistFilter") {
            self.artist_filter = CollectionFilter::from_setting(v);
        }
        if let Some(v) = str_of("artistSortType") {
            self.artist_sort = v.to_owned();
        }
        if let Some(v) = bool_of("artistSortDescending") {
            self.artist_desc = v;
        }
        if let Some(v) = str_of("artistViewType") {
            self.artist_view = LibraryViewType::from_setting(v);
        }
        if let Some(v) = str_of("desktopPlaylistSource") {
            self.playlist_source = PlaylistSource::from_setting(v);
        }
        if let Some(v) = str_of("playlistSortType") {
            self.playlist_sort = v.to_owned();
        }
        if let Some(v) = bool_of("playlistSortDescending") {
            self.playlist_desc = v;
        }
        if let Some(v) = str_of("playlistViewType") {
            self.playlist_view = LibraryViewType::from_setting(v);
        }
        if let Some(v) = str_of("downloadSortType") {
            self.download_sort = v.to_owned();
        }
        if let Some(v) = bool_of("downloadSortDescending") {
            self.download_desc = v;
        }
        if let Some(v) = str_of("desktopTopPeriod") {
            self.top_period = TopPeriod::from_setting(v);
        }
    }

    pub fn current_sort(&self, target: SortTarget) -> (&str, bool) {
        match target {
            SortTarget::Songs => (&self.song_sort, self.song_desc),
            SortTarget::Albums => (&self.album_sort, self.album_desc),
            SortTarget::Artists => (&self.artist_sort, self.artist_desc),
            SortTarget::Playlists => (&self.playlist_sort, self.playlist_desc),
            SortTarget::Downloads => (&self.download_sort, self.download_desc),
        }
    }
}

/// Builds the dropdown menu entries for a [`SortTarget`] (`SortControl.kt`).
pub fn sort_menu_entries(target: SortTarget, current: &str, texts: &Texts) -> Vec<MenuEntry<Act>> {
    target
        .options()
        .iter()
        .map(|&(value, text_id)| {
            let mut entry = MenuEntry::item(
                texts.get(text_id),
                Act::SetSettingString { key: target.type_key().into(), value: value.into() },
            );
            if let MenuEntry::Item { checked, .. } = &mut entry {
                *checked = value == current;
            }
            entry
        })
        .collect()
}

/// One clickable album, artist or playlist item in a library list or grid.
pub struct LibraryEntry {
    pub key: String,
    pub title: String,
    pub detail: String,
    pub picture: Option<String>,
    pub icon: IconId,
    pub round: bool,
    pub on_click: Option<Act>,
    pub on_menu: Option<Act>,
}

/// Main Library screen with tabs (`LibraryScreen.kt`).
pub fn build_library(state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let prefs = &state.library_prefs;

    let tabs: Vec<Node<Act>> = LibraryTab::ALL
        .into_iter()
        .filter(|&tab| tab != LibraryTab::Downloaded || prefs.show_downloaded_tab)
        .map(|tab| {
            filter_chip(
                texts.get(tab.label()),
                prefs.tab == tab,
                None,
                false,
                true,
                Some(Act::SetSettingString { key: "chipSortType".into(), value: tab.as_str().into() }),
                colors,
            )
        })
        .collect();

    let body = match prefs.tab {
        LibraryTab::Songs => build_songs_tab(state),
        LibraryTab::Albums => build_albums_tab(state),
        LibraryTab::Artists => build_artists_tab(state),
        LibraryTab::Downloaded => build_downloaded_tab(state),
        LibraryTab::Playlists => build_playlists_tab(state),
    };

    Node::column(vec![
        Node::row(tabs).gap(8.0).align_y(Align::Center).fill_width(),
        Node::gap_box(0.0, 4.0),
        body.height(Length::Fill(1.0)),
    ])
    .padding_xy(16.0, 0.0)
    .fill_width()
    .fill_height()
}

/// Filter chips on the left, sort/view controls on the right (`LibraryScreen.kt::Controls`).
pub fn controls_bar(left: Vec<Node<Act>>, right: Vec<Node<Act>>) -> Node<Act> {
    Node::row(vec![
        Node::row(left).gap(8.0).align_y(Align::Center).width(Length::Fill(1.0)),
        Node::row(right).align_y(Align::Center),
    ])
    .align_y(Align::Center)
    .fill_width()
    .height(Length::Fixed(48.0))
}

/// "Sort by ..." text button + ascending/descending arrow (`SortControl.kt`).
pub fn sort_control(
    target: SortTarget,
    sort_type: &str,
    descending: bool,
    texts: &Texts,
    colors: &Colors,
) -> Node<Act> {
    let label = target
        .options()
        .iter()
        .find(|&&(k, _)| k == sort_type)
        .map(|&(_, t)| t)
        .unwrap_or_else(|| target.options()[0].1);
    let sort_btn =
        button(ButtonKind::Text, texts.get(label), None, true, Some(Act::OpenSortMenu(target)), colors);
    let dir_icon = if descending { IconId::ArrowDownward } else { IconId::ArrowUpward };
    let dir_btn = IconButton::new(dir_icon, texts.get(Text::DesktopReverseOrder))
        .on_click(Act::SetSettingBool { key: target.desc_key().into(), value: !descending })
        .build(colors);
    Node::row(vec![sort_btn, dir_btn]).align_y(Align::Center)
}

/// List / Grid view toggle icon button (`LibraryScreen.kt::ViewButton`).
pub fn view_button(
    setting_key: &'static str,
    view: LibraryViewType,
    texts: &Texts,
    colors: &Colors,
) -> Node<Act> {
    let next = view.toggled();
    let (icon, label) = match next {
        LibraryViewType::Grid => (IconId::GridView, Text::GridView),
        LibraryViewType::List => (IconId::List, Text::ListView),
    };
    IconButton::new(icon, texts.get(label))
        .on_click(Act::SetSettingString { key: setting_key.into(), value: next.as_str().into() })
        .build(colors)
}

fn collection_filter_chips(
    setting_key: &'static str,
    filter: CollectionFilter,
    texts: &Texts,
    colors: &Colors,
) -> Vec<Node<Act>> {
    [(CollectionFilter::Library, Text::FilterLibrary), (CollectionFilter::Liked, Text::FilterLiked)]
        .into_iter()
        .map(|(choice, label)| {
            filter_chip(
                texts.get(label),
                filter == choice,
                None,
                false,
                true,
                Some(Act::SetSettingString { key: setting_key.into(), value: choice.as_str().into() }),
                colors,
            )
        })
        .collect()
}

fn build_songs_tab(state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let prefs = &state.library_prefs;

    let left: Vec<Node<Act>> =
        [(SongFilter::Liked, Text::FilterLiked), (SongFilter::Library, Text::FilterLibrary)]
            .into_iter()
            .map(|(choice, label)| {
                filter_chip(
                    texts.get(label),
                    prefs.song_filter == choice,
                    None,
                    false,
                    true,
                    Some(Act::SetSettingString { key: "songFilter".into(), value: choice.as_str().into() }),
                    colors,
                )
            })
            .collect();
    let right = vec![sort_control(SortTarget::Songs, &prefs.song_sort, prefs.song_desc, texts, colors)];
    let bar = controls_bar(left, right);

    let list_node = if state.library_songs_loaded && state.songs.is_empty() {
        let (icon, msg) = match prefs.song_filter {
            SongFilter::Liked => (IconId::FavoriteBorder, Text::DesktopNoLikedSongs),
            SongFilter::Library => (IconId::MusicNote, Text::DesktopNoLibrarySongs),
        };
        empty_list(icon, texts.get(msg), colors)
    } else {
        song_list(state.songs.clone(), "library-list", state, None)
    };

    Node::column(vec![bar, list_node.height(Length::Fill(1.0))]).fill_width().fill_height()
}

fn build_albums_tab(state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let prefs = &state.library_prefs;

    let left = collection_filter_chips("albumFilter", prefs.album_filter, texts, colors);
    let right = vec![
        sort_control(SortTarget::Albums, &prefs.album_sort, prefs.album_desc, texts, colors),
        view_button("albumViewType", prefs.album_view, texts, colors),
    ];
    let bar = controls_bar(left, right);

    let body = match &state.library_albums {
        None => Node::stack(vec![]).fill_width(),
        Some(cards) if cards.is_empty() => {
            let msg = match prefs.album_filter {
                CollectionFilter::Liked => Text::DesktopNoSavedAlbums,
                CollectionFilter::Library => Text::DesktopNoLibraryAlbums,
            };
            empty_list(IconId::Album, texts.get(msg), colors)
        }
        Some(cards) => {
            let entries = cards_to_entries(cards, false, texts);
            library_entries("library-list", prefs.album_view, entries, texts.get(Text::Albums), colors)
        }
    };

    Node::column(vec![bar, body.height(Length::Fill(1.0))]).fill_width().fill_height()
}

fn build_artists_tab(state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let prefs = &state.library_prefs;

    let left = collection_filter_chips("artistFilter", prefs.artist_filter, texts, colors);
    let right = vec![
        sort_control(SortTarget::Artists, &prefs.artist_sort, prefs.artist_desc, texts, colors),
        view_button("artistViewType", prefs.artist_view, texts, colors),
    ];
    let bar = controls_bar(left, right);

    let body = match &state.library_artists {
        None => Node::stack(vec![]).fill_width(),
        Some(cards) if cards.is_empty() => {
            let msg = match prefs.artist_filter {
                CollectionFilter::Liked => Text::DesktopNoSubscriptions,
                CollectionFilter::Library => Text::DesktopNoLibraryArtists,
            };
            empty_list(IconId::Artist, texts.get(msg), colors)
        }
        Some(cards) => {
            let entries = cards_to_entries(cards, true, texts);
            library_entries("library-list", prefs.artist_view, entries, texts.get(Text::Artists), colors)
        }
    };

    Node::column(vec![bar, body.height(Length::Fill(1.0))]).fill_width().fill_height()
}

fn build_downloaded_tab(state: &State) -> Node<Act> {
    build_downloads_list(state, "library-list")
}

fn queue_stop_text(code: &str) -> Text {
    match code {
        "BOT_CHECK" => Text::DesktopDownloadsStoppedBot,
        "SIGN_IN_REQUIRED" => Text::DesktopDownloadsStoppedSignIn,
        "RATE_LIMITED" => Text::DesktopDownloadsStoppedRate,
        "NETWORK" => Text::DesktopDownloadsStoppedNetwork,
        "DISK_FULL" => Text::DesktopDownloadsStoppedDisk,
        _ => Text::DesktopDownloadsStoppedUser,
    }
}

fn download_problem_text(problem: Option<&str>) -> Text {
    match problem {
        Some("UNAVAILABLE") => Text::DesktopProblemUnavailable,
        Some("SIGN_IN_REQUIRED") => Text::DesktopProblemSignIn,
        Some("NO_STREAM") => Text::DesktopProblemNoStream,
        Some("SERVER") => Text::DesktopProblemServer,
        _ => Text::DesktopProblemDamaged,
    }
}

/// Active download queue + downloaded songs list (`DownloadsScreen.kt::DownloadsList`).
/// Uses one virtualized `Node::list` with per-item heights so scrolling stays smooth while
/// download progress updates arrive.
pub fn build_downloads_list(state: &State, list_key: &'static str) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let Some(tracks) = &state.auto_songs else {
        return Node::stack(vec![]).fill_width().fill_height();
    };
    let queue_rows: &[DownloadRow] = state.downloads.as_ref().map(|d| d.rows.as_slice()).unwrap_or(&[]);
    let stopped = state.downloads.as_ref().and_then(|d| d.stopped.clone());

    if tracks.is_empty() && queue_rows.is_empty() {
        let msg = format!("{}\n{}", texts.get(Text::NoDownloads), texts.get(Text::DesktopDownloadsEmptyHint));
        return empty_list(IconId::Download, &msg, colors);
    }

    #[derive(Clone)]
    enum Entry {
        QueueHeader,
        QueueItem(usize),
        QueueGap,
        DownloadedHeader,
        Track(usize),
    }

    let mut entries = Vec::with_capacity(queue_rows.len() + tracks.len() + 3);
    let mut lengths = Vec::with_capacity(queue_rows.len() + tracks.len() + 3);

    if !queue_rows.is_empty() {
        entries.push(Entry::QueueHeader);
        lengths.push(if stopped.is_some() { 68.0 } else { 44.0 });
        for i in 0..queue_rows.len() {
            entries.push(Entry::QueueItem(i));
            lengths.push(TRACK_ROW_HEIGHT);
        }
        entries.push(Entry::QueueGap);
        lengths.push(16.0);
    }
    if !tracks.is_empty() {
        entries.push(Entry::DownloadedHeader);
        lengths.push(96.0);
        for i in 0..tracks.len() {
            entries.push(Entry::Track(i));
            lengths.push(TRACK_ROW_HEIGHT);
        }
    }

    let entries = Rc::new(entries);
    let queue = Rc::new(queue_rows.to_vec());
    let tracks_rc = tracks.clone();
    let keys_entries = entries.clone();
    let keys_queue = queue.clone();
    let keys_tracks = tracks_rc.clone();
    let playing = state.track().map(|t| t.id.clone());
    let snapshot = State {
        marks: state.marks.clone(),
        texts: state.texts.clone(),
        colors: *colors,
        library_prefs: state.library_prefs.clone(),
        ..State::new(state.texts.clone(), *colors)
    };
    let bar = bar_color(colors);
    let access_name = texts.get(Text::DownloadedSongs);

    Node::list(
        entries.len(),
        TRACK_ROW_HEIGHT,
        move |at| match keys_entries[at] {
            Entry::QueueHeader => Key::from("queue-header"),
            Entry::QueueItem(i) => Key::from(format!("queue-{}", keys_queue[i].song.id)),
            Entry::QueueGap => Key::from("queue-gap"),
            Entry::DownloadedHeader => Key::from("downloaded-header"),
            Entry::Track(i) => Key::from(keys_tracks[i].id.clone()),
        },
        move |at| match entries[at] {
            Entry::QueueHeader => {
                queue_header(stopped.as_deref(), queue.len(), &snapshot.texts, &snapshot.colors)
            }
            Entry::QueueItem(i) => {
                queue_line(&queue[i], stopped.is_some(), &snapshot.texts, &snapshot.colors)
            }
            Entry::QueueGap => Node::gap_box(0.0, 16.0),
            Entry::DownloadedHeader => downloaded_header(&tracks_rc, &snapshot),
            Entry::Track(i) => {
                let track = &tracks_rc[i];
                let lit = playing.as_deref() == Some(track.id.as_str());
                track_row(
                    track,
                    TrackRowOptions {
                        playing: lit,
                        on_click: Some(Act::PlayTracks { tracks: (*tracks_rc).clone(), index: i }),
                        ..TrackRowOptions::default()
                    },
                    &snapshot,
                )
            }
        },
    )
    .lengths(move |at| lengths[at])
    .key(list_key)
    .named(access_name)
    .scroll_bar(bar)
    .fill_width()
}

fn queue_header(stopped: Option<&str>, count: usize, texts: &Texts, colors: &Colors) -> Node<Act> {
    let title = texts.format(Text::DesktopDownloadsInProgress, &[&count]);
    let (btn_label, btn_act) = if stopped.is_none() {
        (texts.get(Text::DesktopPauseAll), Act::DownloadPauseAll)
    } else {
        (texts.get(Text::DesktopResumeAll), Act::DownloadResumeAll)
    };
    let top = Node::row(vec![
        Node::text(TextSpec::new(title, text::TITLE_MEDIUM, colors.on_surface)).width(Length::Fill(1.0)),
        button(ButtonKind::Text, btn_label, None, true, Some(btn_act), colors),
    ])
    .align_y(Align::Center)
    .fill_width();

    let mut rows = vec![top];
    if let Some(code) = stopped {
        let color = if code == "BY_USER" { colors.text_secondary } else { colors.error };
        rows.push(
            Node::text(TextSpec::new(texts.get(queue_stop_text(code)), text::BODY_SMALL, color)).fill_width(),
        );
    }
    Node::column(rows).edges(0.0, 4.0, 0.0, 0.0).fill_width()
}

fn queue_line(item: &DownloadRow, queue_stopped: bool, texts: &Texts, colors: &Colors) -> Node<Act> {
    let track = &item.song;
    let status = match item.mark {
        MarkState::Waiting => texts.get(Text::DesktopDownloadWaiting).to_owned(),
        MarkState::Paused => texts.get(Text::DesktopDownloadPaused).to_owned(),
        MarkState::Running => {
            let p = item.percent.unwrap_or(0);
            texts.format(Text::DesktopDownloadRunning, &[&p])
        }
        MarkState::Failed => texts.get(download_problem_text(item.problem.as_deref())).to_owned(),
    };
    let sub = [track.artists.as_str(), status.as_str()]
        .into_iter()
        .filter(|s| !s.trim().is_empty())
        .collect::<Vec<_>>()
        .join(" • ");
    let sub_color = if item.mark == MarkState::Failed { colors.error } else { colors.text_secondary };

    let dl_mark = match item.mark {
        MarkState::Waiting => DownloadMark::Waiting,
        MarkState::Running => DownloadMark::Running(item.percent),
        MarkState::Paused => DownloadMark::Paused,
        MarkState::Failed => DownloadMark::Failed,
    };
    let badge = Node::stack(vec![mark_icon(dl_mark, 16.0, texts, colors)]).centre().size(24.0, 24.0);

    let mut parts = vec![
        card_cover(CardKind::Song, track.thumbnail_url.as_deref(), 40.0, 6.0, colors),
        Node::gap_box(12.0, 0.0),
        Node::column(vec![
            Node::text(TextSpec::new(track.title.as_str(), text::BODY_MEDIUM, colors.on_surface))
                .fill_width(),
            Node::text(TextSpec::new(sub, text::BODY_SMALL, sub_color)).fill_width(),
        ])
        .width(Length::Fill(1.0)),
        badge,
    ];

    let ids = vec![track.id.clone()];
    match item.mark {
        MarkState::Failed => {
            parts.push(
                IconButton::new(IconId::Sync, texts.get(Text::Retry))
                    .on_click(Act::DownloadResume(ids.clone()))
                    .build(colors),
            );
        }
        MarkState::Paused => {
            parts.push(
                IconButton::new(IconId::Play, texts.get(Text::ResumeDownload))
                    .on_click(Act::DownloadResume(ids.clone()))
                    .build(colors),
            );
        }
        MarkState::Waiting | MarkState::Running => {
            if !queue_stopped {
                parts.push(
                    IconButton::new(IconId::Pause, texts.get(Text::PauseDownload))
                        .on_click(Act::DownloadPause(ids.clone()))
                        .build(colors),
                );
            }
        }
    }
    parts.push(
        IconButton::new(IconId::Close, texts.get(Text::RemoveDownload))
            .on_click(Act::DownloadRemove(ids))
            .build(colors),
    );

    Node::row(parts)
        .align_y(Align::Center)
        .fill_width()
        .height(Length::Fixed(TRACK_ROW_HEIGHT))
        .padding_xy(8.0, 0.0)
        .named(track.title.as_str())
        .role(Role::ListItem)
}

fn downloaded_header(tracks: &[Track], state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let prefs = &state.library_prefs;
    let top = controls_bar(
        vec![Node::text(TextSpec::new(
            texts.get(Text::DownloadedSongs),
            text::TITLE_MEDIUM,
            colors.on_surface,
        ))],
        vec![sort_control(SortTarget::Downloads, &prefs.download_sort, prefs.download_desc, texts, colors)],
    );
    Node::column(vec![top, play_buttons(tracks, Vec::new(), state)]).fill_width()
}

enum PlaylistLine {
    Title(String),
    Entry(Box<LibraryEntry>),
}

/// Playlists tab: auto playlists, device/YouTube playlists, Spotify playlists, tags & sync
/// (`PlaylistsTab.kt`).
fn build_playlists_tab(state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let prefs = &state.library_prefs;
    let source = prefs.playlist_source;
    let view = prefs.playlist_view;

    let source_chips: Vec<Node<Act>> = PlaylistSource::ALL
        .into_iter()
        .map(|choice| {
            filter_chip(
                texts.get(choice.label()),
                source == choice,
                None,
                false,
                true,
                Some(Act::SetSettingString {
                    key: "desktopPlaylistSource".into(),
                    value: choice.as_str().into(),
                }),
                colors,
            )
        })
        .collect();

    let mut left_controls = Vec::new();
    if source != PlaylistSource::Spotify {
        left_controls.push(button(
            ButtonKind::Filled,
            texts.get(Text::CreatePlaylist),
            Some(IconId::Add),
            true,
            Some(Act::OpenCreatePlaylist),
            colors,
        ));
    }
    let yt_signed_in = state.accounts.as_ref().is_some_and(|a| a.accounts.iter().any(|r| r.active));
    if source == PlaylistSource::YouTube && yt_signed_in {
        let running = state.sync.as_ref().is_some_and(|s| s.state == "running");
        let icon = (!running).then_some(IconId::Sync);
        let mut sync_btn = button(
            ButtonKind::Outlined,
            texts.get(Text::DesktopSyncNow),
            icon,
            !running,
            (!running).then_some(Act::SyncNow),
            colors,
        );
        if running {
            sync_btn = Node::row(vec![
                circular_progress(None, 16.0, 2.0, colors),
                Node::gap_box(6.0, 0.0),
                sync_btn,
            ])
            .align_y(Align::Center);
        }
        left_controls.push(sync_btn);
    }

    let mut right_controls = Vec::new();
    if source != PlaylistSource::Spotify {
        right_controls.push(sort_control(
            SortTarget::Playlists,
            &prefs.playlist_sort,
            prefs.playlist_desc,
            texts,
            colors,
        ));
    }
    right_controls.push(view_button("playlistViewType", view, texts, colors));
    let bar = controls_bar(left_controls, right_controls);

    let filtering: Vec<&String> = if source == PlaylistSource::Spotify {
        Vec::new()
    } else {
        state.chosen_tags.iter().filter(|id| state.tags.tags.iter().any(|t| &t.id == *id)).collect()
    };

    let mut col = vec![Node::row(source_chips).gap(8.0).align_y(Align::Center).fill_width(), bar];

    if source != PlaylistSource::Spotify {
        let mut tag_row = Vec::new();
        for tag in &state.tags.tags {
            let selected = filtering.contains(&&tag.id);
            tag_row.push(tag_chip(tag, selected, Act::ToggleTagFilter(tag.id.clone()), colors));
        }
        let manage = button(
            ButtonKind::Text,
            texts.get(Text::ManageTags),
            None,
            true,
            Some(Act::OpenManageTags(None)),
            colors,
        );
        let tags_line = Node::row(vec![Node::row(tag_row).gap(8.0).align_y(Align::Center), manage])
            .gap(8.0)
            .align_y(Align::Center)
            .fill_width()
            .height(Length::Fixed(40.0));
        col.push(tags_line);
    }

    let spotify_signed_in = state.spotify.as_ref().is_some_and(|s| s.state == "signed_in");
    let show_spotify =
        source == PlaylistSource::Spotify || (source == PlaylistSource::All && filtering.is_empty());

    let mut lines: Vec<PlaylistLine> = Vec::new();
    if source == PlaylistSource::All && filtering.is_empty() {
        let liked_count = state.marks.liked.len();
        let disliked_count = state.marks.disliked.len();
        let top_detail =
            state.top_count.map(|n| texts.format(Text::DesktopSongCount, &[&n])).unwrap_or_default();
        lines.push(PlaylistLine::Entry(Box::new(LibraryEntry {
            key: "auto-liked".into(),
            title: texts.get(Text::LikedSongs).to_owned(),
            detail: texts.format(Text::DesktopSongCount, &[&liked_count]),
            picture: None,
            icon: IconId::Favorite,
            round: false,
            on_click: Some(Act::Go(Page::AutoPlaylist(AutoPlaylistKind::Liked))),
            on_menu: None,
        })));
        lines.push(PlaylistLine::Entry(Box::new(LibraryEntry {
            key: "auto-top".into(),
            title: texts.get(Text::MyTop).to_owned(),
            detail: top_detail,
            picture: None,
            icon: IconId::TrendingUp,
            round: false,
            on_click: Some(Act::Go(Page::AutoPlaylist(AutoPlaylistKind::Top))),
            on_menu: None,
        })));
        lines.push(PlaylistLine::Entry(Box::new(LibraryEntry {
            key: "auto-disliked".into(),
            title: texts.get(Text::DislikedSongs).to_owned(),
            detail: texts.format(Text::DesktopSongCount, &[&disliked_count]),
            picture: None,
            icon: IconId::ThumbDown,
            round: false,
            on_click: Some(Act::Go(Page::AutoPlaylist(AutoPlaylistKind::Disliked))),
            on_menu: None,
        })));
    }

    if source != PlaylistSource::Spotify
        && let Some(cards) = &state.library_playlists
    {
        let editable_ids: std::collections::HashSet<&str> =
            state.editable_playlists.iter().map(|c| c.id.as_str()).collect();
        let yt_suffix = texts.get(Text::DesktopSourceYtm);
        for item in cards {
            let card = &item.card;
            let is_editable = editable_ids.is_empty() || editable_ids.contains(card.id.as_str());
            let include = match source {
                PlaylistSource::All => true,
                PlaylistSource::Device => is_editable,
                PlaylistSource::YouTube => !is_editable,
                PlaylistSource::Spotify => false,
            };
            if !include {
                continue;
            }
            let base_detail = format_line(&card.line, texts);
            let detail = if !is_editable && !base_detail.contains(yt_suffix) {
                format!("{base_detail} • {yt_suffix}")
            } else {
                base_detail
            };
            lines.push(PlaylistLine::Entry(Box::new(LibraryEntry {
                key: card.id.clone(),
                title: card.title.clone(),
                detail,
                picture: card.picture.clone().or_else(|| item.pictures.first().cloned()),
                icon: IconId::QueueMusic,
                round: false,
                on_click: card_click_action(card, &[]),
                on_menu: Some(Act::OpenMenu(card_menu_target(card))),
            })));
        }
    }

    if show_spotify
        && spotify_signed_in
        && let SpotifyListsState::Ready(lists) = &state.spotify_lists
    {
        if source == PlaylistSource::All {
            lines.push(PlaylistLine::Title(texts.get(Text::SpotifyIntegration).to_owned()));
        }
        let liked_title = texts.get(Text::SpotifyLikedSongs).to_owned();
        lines.push(PlaylistLine::Entry(Box::new(LibraryEntry {
            key: "spotify-liked".into(),
            title: liked_title.clone(),
            detail: texts.get(Text::SpotifyIntegration).to_owned(),
            picture: None,
            icon: IconId::Favorite,
            round: false,
            on_click: Some(Act::Go(Page::SpotifyPlaylist {
                id: SPOTIFY_LIKED_ID.into(),
                title: liked_title,
            })),
            on_menu: None,
        })));
        for pl in lists {
            let mut parts = Vec::new();
            if let Some(count) = pl.songs {
                parts.push(texts.format(Text::DesktopSongCount, &[&count]));
            }
            if let Some(owner) = pl.owner.as_deref().filter(|s| !s.trim().is_empty()) {
                parts.push(owner.to_owned());
            }
            lines.push(PlaylistLine::Entry(Box::new(LibraryEntry {
                key: format!("spotify-{}", pl.id),
                title: pl.name.clone(),
                detail: parts.join(" • "),
                picture: pl.picture.clone(),
                icon: IconId::QueueMusic,
                round: false,
                on_click: Some(Act::Go(Page::SpotifyPlaylist { id: pl.id.clone(), title: pl.name.clone() })),
                on_menu: Some(Act::OpenMenu(MenuTarget::SpotifyPlaylist { id: pl.id.clone() })),
            })));
        }
    }

    let body = if source == PlaylistSource::Spotify
        && (!spotify_signed_in || !matches!(state.spotify_lists, SpotifyListsState::Ready(_)))
    {
        if !spotify_signed_in {
            sign_in_hint(texts.get(Text::DesktopSpotifySignIn), texts, colors)
        } else {
            match &state.spotify_lists {
                SpotifyListsState::Idle | SpotifyListsState::Loading => {
                    Node::stack(vec![circular_progress(None, 28.0, 2.5, colors)]).padding(16.0)
                }
                SpotifyListsState::Failed => Node::row(vec![
                    Node::text(TextSpec::new(
                        texts.get(Text::DesktopLoadFailed),
                        text::BODY_LARGE,
                        colors.on_surface,
                    )),
                    button(
                        ButtonKind::Text,
                        texts.get(Text::Retry),
                        None,
                        true,
                        Some(Act::RetrySpotifyPlaylists),
                        colors,
                    ),
                ])
                .gap(8.0)
                .align_y(Align::Center),
                SpotifyListsState::Ready(_) => Node::stack(vec![]),
            }
        }
    } else if !lines.is_empty() {
        mixed_playlist_items("library-list", view, &lines, colors)
    } else if !filtering.is_empty() {
        empty_list(IconId::QueueMusic, texts.get(Text::DesktopNoTaggedPlaylists), colors)
    } else if source == PlaylistSource::YouTube {
        if yt_signed_in {
            empty_list(IconId::QueueMusic, texts.get(Text::DesktopNoSyncedPlaylists), colors)
        } else {
            sign_in_hint(texts.get(Text::DesktopYtmSignIn), texts, colors)
        }
    } else if state.library_playlists.is_some() {
        empty_list(IconId::QueueMusic, texts.get(Text::DesktopNoPlaylists), colors)
    } else {
        Node::stack(vec![]).fill_width()
    };

    col.push(body.height(Length::Fill(1.0)));
    Node::column(col).fill_width().fill_height()
}

fn sign_in_hint(message: &str, texts: &Texts, colors: &Colors) -> Node<Act> {
    Node::row(vec![
        Node::text(TextSpec::new(message, text::BODY_LARGE, colors.on_surface)),
        Node::gap_box(12.0, 0.0),
        button(
            ButtonKind::Outlined,
            texts.get(Text::DesktopOpenSettings),
            None,
            true,
            Some(Act::Go(Page::Settings)),
            colors,
        ),
    ])
    .align_y(Align::Center)
    .padding_xy(0.0, 8.0)
    .fill_width()
}

fn mixed_playlist_items(
    list_key: &'static str,
    view: LibraryViewType,
    lines: &[PlaylistLine],
    colors: &Colors,
) -> Node<Act> {
    let mut children = Vec::new();
    if view == LibraryViewType::List {
        for line in lines {
            match line {
                PlaylistLine::Title(label) => {
                    children.push(
                        Node::text(TextSpec::new(label.as_str(), text::TITLE_MEDIUM, colors.text_secondary))
                            .fill_width()
                            .edges(8.0, 12.0, 0.0, 4.0),
                    );
                }
                PlaylistLine::Entry(entry) => {
                    children.push(collection_row(entry, None, colors));
                }
            }
        }
    } else {
        let mut grid_group = Vec::new();
        for line in lines {
            match line {
                PlaylistLine::Title(label) => {
                    if !grid_group.is_empty() {
                        children.push(Node::wrap(std::mem::take(&mut grid_group)).gap(8.0).fill_width());
                    }
                    children.push(
                        Node::text(TextSpec::new(label.as_str(), text::TITLE_MEDIUM, colors.text_secondary))
                            .fill_width()
                            .edges(8.0, 12.0, 0.0, 4.0),
                    );
                }
                PlaylistLine::Entry(entry) => {
                    grid_group.push(library_grid_card(entry, colors));
                }
            }
        }
        if !grid_group.is_empty() {
            children.push(Node::wrap(grid_group).gap(8.0).fill_width());
        }
    }
    children.push(Node::gap_box(0.0, 16.0));
    Node::scroll(children).key(list_key).scroll_bar(bar_color(colors)).fill_width()
}

fn cards_to_entries(cards: &[Card], round: bool, texts: &Texts) -> Vec<LibraryEntry> {
    cards
        .iter()
        .map(|card| LibraryEntry {
            key: card.id.clone(),
            title: card.title.clone(),
            detail: format_line(&card.line, texts),
            picture: card.picture.clone(),
            icon: match card.kind {
                CardKind::Album => IconId::Album,
                CardKind::Artist => IconId::Artist,
                CardKind::Playlist => IconId::QueueMusic,
                CardKind::Song => IconId::MusicNote,
            },
            round,
            on_click: card_click_action(card, &[]),
            on_menu: Some(Act::OpenMenu(card_menu_target(card))),
        })
        .collect()
}

/// Virtualized list or card grid of library entries (`LibraryItems.kt`).
pub fn library_entries(
    list_key: &'static str,
    view: LibraryViewType,
    entries: Vec<LibraryEntry>,
    access_name: &'static str,
    colors: &Colors,
) -> Node<Act> {
    let entries = Rc::new(entries);
    let keys = entries.clone();
    let c = *colors;
    if view == LibraryViewType::List {
        Node::list(
            entries.len(),
            COLLECTION_ROW_HEIGHT,
            move |at| Key::from(keys[at].key.clone()),
            move |at| collection_row(&entries[at], None, &c),
        )
        .key(list_key)
        .named(access_name)
        .scroll_bar(bar_color(colors))
        .fill_width()
    } else {
        Node::grid(
            entries.len(),
            LIBRARY_GRID_CELL_WIDTH,
            LIBRARY_GRID_CELL_HEIGHT,
            move |at| Key::from(keys[at].key.clone()),
            move |at| library_grid_card(&entries[at], &c),
        )
        .key(list_key)
        .named(access_name)
        .scroll_bar(bar_color(colors))
        .fill_width()
    }
}

/// One collection row: 48 dp cover, title, detail, optional trailing (`CollectionRow.kt`).
pub fn collection_row(entry: &LibraryEntry, trailing: Option<Node<Act>>, colors: &Colors) -> Node<Act> {
    let secondary = colors.text_secondary;
    let corner = if entry.round { ROUND } else { 4.0 };
    let cover = cover_box_with_icon(entry.picture.as_deref().map(Rc::from), 48.0, corner, entry.icon, colors);
    let mut parts = vec![
        cover,
        Node::gap_box(14.0, 0.0),
        Node::column(vec![
            Node::text(TextSpec::new(entry.title.as_str(), text::BODY_LARGE, colors.on_surface)).fill_width(),
            Node::text(TextSpec::new(entry.detail.as_str(), text::BODY_SMALL, secondary)).fill_width(),
        ])
        .width(Length::Fill(1.0)),
    ];
    if let Some(t) = trailing {
        parts.push(t);
    }
    let mut row = Node::row(parts)
        .align_y(Align::Center)
        .fill_width()
        .height(Length::Fixed(COLLECTION_ROW_HEIGHT))
        .padding_xy(8.0, 0.0)
        .radius(8.0)
        .clip()
        .hover(colors.on_surface.with_alpha(0.07))
        .named(entry.title.as_str())
        .role(Role::ListItem);
    if let Some(act) = &entry.on_click {
        row = row.on_click(act.clone()).press_scale(1.0);
    }
    if let Some(menu) = &entry.on_menu {
        row = row.on_menu(menu.clone());
    }
    row
}

fn library_grid_card(entry: &LibraryEntry, colors: &Colors) -> Node<Act> {
    let width = dimens::GRID_THUMBNAIL_HEIGHT;
    let corner = if entry.round { ROUND } else { dimens::GRID_THUMBNAIL_CORNER_RADIUS };
    let thumb =
        cover_box_with_icon(entry.picture.as_deref().map(Rc::from), width, corner, entry.icon, colors);
    let mut item = GridItem::new(entry.title.as_str(), thumb).width(width);
    if !entry.detail.is_empty() {
        item = item.subtitle(entry.detail.as_str());
    }
    if let Some(act) = &entry.on_click {
        item = item.on_click(act.clone());
    }
    if let Some(menu) = &entry.on_menu {
        item = item.on_menu(menu.clone());
    }
    item.build(colors)
}

/// Play, Shuffle, Download all, and song count above a local song list (`CollectionScreen.kt`).
pub fn play_buttons(tracks: &[Track], end: Vec<Node<Act>>, state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let can_play = !tracks.is_empty();
    let mut row = vec![
        button(
            ButtonKind::Filled,
            texts.get(Text::Play),
            Some(IconId::Play),
            can_play,
            can_play.then(|| Act::PlayTracks { tracks: tracks.to_vec(), index: 0 }),
            colors,
        ),
        button(
            ButtonKind::Outlined,
            texts.get(Text::Shuffle),
            Some(IconId::Shuffle),
            can_play,
            can_play.then(|| Act::ShufflePlayTracks(tracks.to_vec())),
            colors,
        ),
    ];
    row.extend(download_all_buttons(tracks, None, can_play, state));
    let count = tracks.len();
    row.push(
        Node::text(TextSpec::new(
            texts.format(Text::DesktopSongCount, &[&count]),
            text::BODY_SMALL,
            colors.text_secondary,
        ))
        .width(Length::Fill(1.0))
        .edges(8.0, 0.0, 0.0, 0.0),
    );
    row.extend(end);
    Node::row(row).gap(8.0).align_y(Align::Center).fill_width().edges(0.0, 0.0, 0.0, 8.0)
}

/// Virtualized song list (`LibraryScreen.kt::SongList`).
pub fn song_list(
    tracks: Rc<Vec<Track>>,
    list_key: &'static str,
    state: &State,
    play_list_override: Option<Rc<Vec<Track>>>,
) -> Node<Act> {
    let colors = state.colors;
    let playing = state.track().map(|t| t.id.clone());
    let snapshot = State {
        marks: state.marks.clone(),
        texts: state.texts.clone(),
        colors,
        ..State::new(state.texts.clone(), colors)
    };
    let keys = tracks.clone();
    let click_tracks = play_list_override.unwrap_or_else(|| tracks.clone());
    let use_play_row = matches!(state.page, Page::Library)
        && state.library_prefs.tab == LibraryTab::Songs
        && Rc::ptr_eq(&tracks, &state.songs);
    Node::list(
        tracks.len(),
        TRACK_ROW_HEIGHT,
        move |at| Key::from(keys[at].id.clone()),
        move |at| {
            let track = &tracks[at];
            let lit = playing.as_deref() == Some(track.id.as_str());
            let act = if use_play_row {
                Act::PlayRow(at)
            } else {
                Act::PlayTracks { tracks: (*click_tracks).clone(), index: at }
            };
            track_row(
                track,
                TrackRowOptions { playing: lit, on_click: Some(act), ..TrackRowOptions::default() },
                &snapshot,
            )
        },
    )
    .key(list_key)
    .named(state.texts.get(Text::Songs))
    .scroll_bar(bar_color(&colors))
    .fill_width()
}

/// Local album or artist songs page (`CollectionScreen.kt`).
pub fn build_collection(state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let Some(tracks) = &state.collection_songs else {
        return Node::stack(vec![]).fill_width().fill_height();
    };
    if tracks.is_empty() {
        return empty_list(IconId::MusicNote, texts.get(Text::DesktopNoLibrarySongs), colors);
    }
    Node::column(vec![
        play_buttons(tracks, Vec::new(), state),
        song_list(tracks.clone(), "page-list", state, None).height(Length::Fill(1.0)),
    ])
    .padding_xy(16.0, 0.0)
    .fill_width()
    .fill_height()
}

/// Auto-generated playlists: Liked, My top, Downloaded, Disliked (`AutoPlaylistScreen.kt`).
pub fn build_auto_playlist(kind: AutoPlaylistKind, state: &State) -> Node<Act> {
    match kind {
        AutoPlaylistKind::Disliked => build_disliked_list(state),
        AutoPlaylistKind::Downloaded => Node::column(vec![build_downloads_list(state, "page-list")])
            .padding_xy(16.0, 0.0)
            .fill_width()
            .fill_height(),
        AutoPlaylistKind::Liked | AutoPlaylistKind::Top => {
            let colors = &state.colors;
            let texts = &state.texts;
            let period = state.library_prefs.top_period;
            let mut col = Vec::with_capacity(3);
            if kind == AutoPlaylistKind::Top {
                let chips: Vec<Node<Act>> = TopPeriod::ALL
                    .into_iter()
                    .map(|choice| {
                        filter_chip(
                            texts.get(choice.label()),
                            period == choice,
                            None,
                            false,
                            true,
                            Some(Act::SetSettingString {
                                key: "desktopTopPeriod".into(),
                                value: choice.as_str().into(),
                            }),
                            colors,
                        )
                    })
                    .collect();
                col.push(
                    Node::row(chips).gap(8.0).align_y(Align::Center).fill_width().edges(0.0, 0.0, 0.0, 8.0),
                );
            }
            match &state.auto_songs {
                None => {}
                Some(tracks) if tracks.is_empty() => {
                    let (icon, msg) = if kind == AutoPlaylistKind::Liked {
                        (IconId::FavoriteBorder, Text::DesktopNoLikedSongs)
                    } else {
                        (IconId::TrendingUp, Text::DesktopNoTopSongs)
                    };
                    col.push(empty_list(icon, texts.get(msg), colors).height(Length::Fill(1.0)));
                }
                Some(tracks) => {
                    col.push(play_buttons(tracks, Vec::new(), state));
                    col.push(song_list(tracks.clone(), "page-list", state, None).height(Length::Fill(1.0)));
                }
            }
            Node::column(col).padding_xy(16.0, 0.0).fill_width().fill_height()
        }
    }
}

/// Disliked songs list with a single-click "Remove dislike" button (`DislikedList.kt`).
pub fn build_disliked_list(state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let Some(tracks) = &state.auto_songs else {
        return Node::stack(vec![]).fill_width().fill_height();
    };
    if tracks.is_empty() {
        return empty_list(IconId::ThumbDownBorder, texts.get(Text::NoDislikedSongs), colors);
    }

    let hint =
        Node::text(TextSpec::new(texts.get(Text::DislikedHint), text::BODY_SMALL, colors.text_secondary))
            .fill_width()
            .edges(8.0, 0.0, 0.0, 8.0);

    let unknown = texts.get(Text::UnknownSong).to_owned();
    let playing = state.track().map(|t| t.id.clone());
    let list_tracks = tracks.clone();
    let keys = tracks.clone();
    let snapshot = State {
        marks: state.marks.clone(),
        texts: state.texts.clone(),
        colors: *colors,
        ..State::new(state.texts.clone(), *colors)
    };
    let c = *colors;
    let remove_label = texts.get(Text::RemoveDislike);

    let list = Node::list(
        list_tracks.len(),
        TRACK_ROW_HEIGHT,
        move |at| Key::from(keys[at].id.clone()),
        move |at| {
            let saved = &list_tracks[at];
            // A song disliked before its details were kept has only its id (`DislikedList.kt`).
            let track = if saved.title.trim().is_empty() {
                let mut t = saved.clone();
                t.title = unknown.clone();
                t.artists = saved.id.clone();
                t
            } else {
                saved.clone()
            };
            let lit = playing.as_deref() == Some(track.id.as_str());
            let trailing = Node::stack(vec![Node::icon(IconId::ThumbDown, 18.0, c.primary)])
                .centre()
                .size(36.0, 36.0)
                .radius(ROUND)
                .hover(c.on_surface.with_alpha(0.08))
                .named(remove_label)
                .role(Role::Button)
                .on_click(Act::ToggleDislike(Box::new(track.clone())));
            // Clicking plays that song alone: the rest of the disliked list would be skipped anyway.
            track_row(
                &track,
                TrackRowOptions {
                    playing: lit,
                    trailing: Some(trailing),
                    on_click: Some(Act::PlayTracks { tracks: vec![track.clone()], index: 0 }),
                    ..TrackRowOptions::default()
                },
                &snapshot,
            )
        },
    )
    .key("page-list")
    .named(texts.get(Text::DislikedSongs))
    .scroll_bar(bar_color(colors))
    .fill_width();

    Node::column(vec![hint, list.height(Length::Fill(1.0))]).padding_xy(16.0, 0.0).fill_width().fill_height()
}

fn bar_color(colors: &Colors) -> Color {
    colors.on_surface.with_alpha(0.25)
}
