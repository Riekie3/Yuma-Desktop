// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/library/{LibraryScreen,LibraryItems,SortControl,CollectionScreen,CollectionRow,
// AutoPlaylistScreen,DislikedList}.kt.

//! Library tabs (Songs, Albums, Artists, Playlists, Downloaded), sorting & filtering controls,
//! list/grid views, local album/artist collection screens, auto playlists and disliked songs.

use std::rc::Rc;

use yd_bridge::messages::{Card, CardKind, Track};
use yd_ui::controls::{ButtonKind, GridItem, IconButton, button, cover_box_with_icon, filter_chip};
use yd_ui::icons::IconId;
use yd_ui::node::{Align, Key, Length, Node, ROUND, Role, TextSpec};
use yd_ui::popup::MenuEntry;
use yd_ui::theme::{Color, Colors, dimens, text};

use crate::pages::format_line;
use crate::pages::items::{
    TRACK_ROW_HEIGHT, TrackRowOptions, card_click_action, card_menu_target, download_all_buttons, empty_list,
    track_row,
};
use crate::shell::{Act, Page, State};
use crate::texts::{Text, Texts};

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
    Downloads,
}

impl SortTarget {
    pub fn type_key(self) -> &'static str {
        match self {
            Self::Songs => "songSortType",
            Self::Albums => "albumSortType",
            Self::Artists => "artistSortType",
            Self::Downloads => "downloadSortType",
        }
    }

    pub fn desc_key(self) -> &'static str {
        match self {
            Self::Songs => "songSortDescending",
            Self::Albums => "albumSortDescending",
            Self::Artists => "artistSortDescending",
            Self::Downloads => "downloadSortDescending",
        }
    }

    pub fn options(self) -> &'static [(&'static str, Text)] {
        match self {
            Self::Songs | Self::Downloads => &[
                ("CREATE_DATE", Text::SortByCreateDate),
                ("NAME", Text::SortByName),
                ("ARTIST", Text::SortByArtist),
                ("PLAY_TIME", Text::SortByPlayTime),
            ],
            Self::Albums | Self::Artists => &[
                ("CREATE_DATE", Text::SortByCreateDate),
                ("NAME", Text::SortByName),
                ("SONG_COUNT", Text::DesktopSortSongCount),
                ("PLAY_TIME", Text::SortByPlayTime),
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
        // Playlists tab is built in R4.8.
        LibraryTab::Playlists => Node::stack(vec![]).fill_width().height(Length::Fill(1.0)),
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
    let colors = &state.colors;
    let texts = &state.texts;
    let prefs = &state.library_prefs;
    let bar = controls_bar(
        Vec::new(),
        vec![sort_control(SortTarget::Downloads, &prefs.download_sort, prefs.download_desc, texts, colors)],
    );
    let body = match &state.auto_songs {
        None => Node::stack(vec![]).fill_width(),
        Some(tracks) if tracks.is_empty() => {
            empty_list(IconId::Offline, texts.get(Text::DesktopNoLibrarySongs), colors)
        }
        Some(tracks) => song_list(tracks.clone(), "library-list", state, None),
    };
    Node::column(vec![bar, body.height(Length::Fill(1.0))]).fill_width().fill_height()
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
        AutoPlaylistKind::Downloaded => {
            Node::column(vec![build_downloaded_tab(state)]).padding_xy(16.0, 0.0).fill_width().fill_height()
        }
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
