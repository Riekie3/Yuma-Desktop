// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/items/Menus.kt, ui/library/{SongControls,Dialogs,PlaylistDialogs,PinMenu}.kt.

//! Right-click menus for songs and collections, plus modal dialogs (`AddToPlaylist`,
//! `CreatePlaylist`, `RenamePlaylist`, `Confirm`).

use std::rc::Rc;

use yd_bridge::messages::{CardPage, Track, TrackArtist};
use yd_bridge::services::CopyFailureRow;
use yd_ui::controls::{ButtonKind, IconButton, button, checkbox, linear_progress, setting_texts};
use yd_ui::icons::IconId;
use yd_ui::node::{Align, CoverSpec, InputSpec, Kind, Length, Node, ROUND, Role, TextSpec};
use yd_ui::popup::{MenuEntry, NameDialog, confirm_dialog, dialog_node};
use yd_ui::theme::{Colors, text};

use crate::pages::library::{DEFAULT_TAG_COLORS, SpotifyListsState, tag_color, tag_dot};
use crate::pages::{DownloadMark, artist_page, format_line, track_album_page};
use crate::shell::{Act, Page, State};
use crate::texts::{Plural, Text, Texts};

/// A long list of artists does not fill a menu (`Menus.kt`).
const MAX_NAMED_ARTISTS: usize = 3;
const MUSIC_BASE: &str = "https://music.youtube.com";

/// Input key used by modal name dialogs (`CreatePlaylist`, `RenamePlaylist`).
pub const DIALOG_NAME_INPUT: &str = "dialog-name-input";
/// Input key used by the tag name field in `ManageTagsDialog`.
pub const DIALOG_TAG_INPUT: &str = "dialog-tag-input";
/// Input key used by the secret cookie field in `PasteCookieDialog`.
pub const DIALOG_COOKIE_INPUT: &str = "dialog-cookie-input";

/// Context-specific extra actions appended to a song's right-click menu.
#[derive(Clone, Debug, PartialEq)]
pub enum ExtraMenuAction {
    RemoveFromPlaylist { playlist_id: String, entry_key: i64 },
    RemoveFromHistory { event: i64 },
    QueueMoveNext(i64),
    RemoveFromQueue(i64),
}

/// An album, an artist or a playlist, wherever its card stands.
#[derive(Clone, Debug, PartialEq)]
pub struct CardTarget {
    pub page: CardPage,
    pub id: String,
    pub title: String,
    pub picture: Option<String>,
    pub saved: bool,
    pub artists: Vec<TrackArtist>,
    pub editable: bool,
    pub link: Option<String>,
}

/// What a right-click menu was opened on.
#[derive(Clone, Debug, PartialEq)]
pub enum MenuTarget {
    Song {
        track: Box<Track>,
        extra: Vec<ExtraMenuAction>,
    },
    QueueSong {
        track: Box<Track>,
        key: i64,
        current: bool,
    },
    Card(CardTarget),
    /// A pinned playlist in the sidebar (`PinMenu.kt`).
    PinnedPlaylist {
        id: String,
    },
    /// A song of the Spotify playlist `list`.
    SpotifySong {
        list: String,
        id: String,
    },
    SpotifyPlaylist {
        id: String,
    },
}

/// Pending action waiting for `Ask::AllSongs` from the brain.
#[derive(Clone, Debug, PartialEq)]
pub enum AllSongsOp {
    PlayNext,
    AddToQueue,
    AddToPlaylist,
    Download,
    RemoveDownloads,
    RemoveDownloadsConfirm,
    /// Likes what is not liked yet.
    Like,
}

/// Active modal dialog shown in the `POPUPS` area.
#[derive(Clone, PartialEq)]
pub enum DialogState {
    AddToPlaylist {
        tracks: Vec<Track>,
    },
    CreatePlaylist {
        tracks: Vec<Track>,
        name: String,
        revision: u64,
    },
    RenamePlaylist {
        id: String,
        name: String,
        revision: u64,
    },
    ManageTags {
        playlist_id: Option<String>,
        editing_id: Option<String>,
        name: String,
        color: String,
        revision: u64,
    },
    Confirm {
        text: String,
        confirm: String,
        on_confirm: Box<Act>,
    },
    Alert {
        title: String,
        text: String,
    },
    PasteCookie {
        service: String,
        title: String,
        help: String,
        /// Ephemeral draft; wiped immediately on submit or dismiss.
        cookie: String,
        revision: u64,
    },
    ChooseSyncPlaylists {
        account_id: String,
        ticked: Vec<String>,
    },
    SpotifyPlaylists,
    PlaylistCopy {
        playlist_id: String,
        name: String,
        picture: Option<String>,
    },
    Licence,
}

/// Never prints pasted cookies (`Phase 6` secret-handling trap).
impl std::fmt::Debug for DialogState {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::PasteCookie { service, .. } => {
                f.debug_struct("PasteCookie").field("service", service).finish_non_exhaustive()
            }
            Self::ChooseSyncPlaylists { account_id, ticked } => f
                .debug_struct("ChooseSyncPlaylists")
                .field("account_id", account_id)
                .field("ticked", ticked)
                .finish(),
            Self::Alert { title, .. } => {
                f.debug_struct("Alert").field("title", title).finish_non_exhaustive()
            }
            Self::Confirm { confirm, .. } => f.debug_struct("Confirm").field("confirm", confirm).finish(),
            Self::AddToPlaylist { tracks } => {
                f.debug_struct("AddToPlaylist").field("count", &tracks.len()).finish()
            }
            Self::CreatePlaylist { name, .. } => {
                f.debug_struct("CreatePlaylist").field("name", name).finish()
            }
            Self::RenamePlaylist { id, name, .. } => {
                f.debug_struct("RenamePlaylist").field("id", id).field("name", name).finish()
            }
            Self::ManageTags { playlist_id, .. } => {
                f.debug_struct("ManageTags").field("playlist_id", playlist_id).finish()
            }
            Self::SpotifyPlaylists => f.write_str("SpotifyPlaylists"),
            Self::PlaylistCopy { playlist_id, name, .. } => {
                f.debug_struct("PlaylistCopy").field("playlist_id", playlist_id).field("name", name).finish()
            }
            Self::Licence => f.write_str("Licence"),
        }
    }
}

/// Builds the right-click menu entries for `target`.
pub fn build_menu(target: &MenuTarget, state: &State) -> Vec<MenuEntry<Act>> {
    match target {
        MenuTarget::Song { track, extra } => song_menu(track, extra, true, state),
        MenuTarget::QueueSong { track, key, current } => {
            let mut extra = Vec::with_capacity(2);
            if !*current {
                extra.push(ExtraMenuAction::QueueMoveNext(*key));
            }
            extra.push(ExtraMenuAction::RemoveFromQueue(*key));
            song_menu(track, &extra, false, state)
        }
        MenuTarget::Card(card) => card_menu(card, state),
        MenuTarget::PinnedPlaylist { id } => {
            let mut entries = Vec::with_capacity(1);
            add_pin_choice(&mut entries, "playlist", id, None, state);
            entries
        }
        MenuTarget::SpotifySong { list, id } => {
            let texts = &state.texts;
            let page = format!("spotify_song:{list}/{id}");
            let mut entries = Vec::with_capacity(5);
            add_all_songs_choices(&mut entries, &page, texts);
            entries.push(MenuEntry::item(
                texts.get(Text::ActionLike),
                Act::AllSongs { page, op: AllSongsOp::Like },
            ));
            entries.push(MenuEntry::item(
                texts.get(Text::CopyLink),
                Act::CopyLink(format!("https://open.spotify.com/track/{id}")),
            ));
            entries
        }
        MenuTarget::SpotifyPlaylist { id } => vec![MenuEntry::item(
            state.texts.get(Text::CopyLink),
            Act::CopyLink(format!("https://open.spotify.com/playlist/{id}")),
        )],
    }
}

fn song_menu(
    track: &Track,
    extra: &[ExtraMenuAction],
    queue_actions: bool,
    state: &State,
) -> Vec<MenuEntry<Act>> {
    let texts = &state.texts;
    let mut entries = Vec::with_capacity(14);
    let single = vec![track.clone()];

    // Queue actions (omitted inside the queue panel itself, `QueuePanel.kt`).
    if queue_actions {
        entries.push(MenuEntry::item(texts.get(Text::PlayNext), Act::PlayNext(single.clone())));
        entries.push(MenuEntry::item(texts.get(Text::AddToQueue), Act::AddToQueue(single.clone())));
    }

    // Add to playlist
    entries.push(MenuEntry::item(texts.get(Text::AddToPlaylist), Act::OpenAddToPlaylist(single)));

    // Like / Remove like
    let like_label = if state.marks.is_liked(&track.id) { Text::ActionRemoveLike } else { Text::ActionLike };
    entries.push(MenuEntry::item(texts.get(like_label), Act::ToggleLike(Box::new(track.clone()))));

    // Dislike / Remove dislike
    let dislike_label = if state.marks.is_disliked(&track.id) { Text::RemoveDislike } else { Text::Dislike };
    entries.push(MenuEntry::item(texts.get(dislike_label), Act::ToggleDislike(Box::new(track.clone()))));

    // Download choices (`DownloadControls.kt::downloadChoices`)
    match state.marks.download_mark(&track.id) {
        None => entries
            .push(MenuEntry::item(texts.get(Text::ActionDownload), Act::DownloadTracks(vec![track.clone()]))),
        Some(DownloadMark::Failed) => {
            entries
                .push(MenuEntry::item(texts.get(Text::Retry), Act::DownloadResume(vec![track.id.clone()])));
            entries.push(MenuEntry::item(
                texts.get(Text::RemoveDownload),
                Act::DownloadRemove(vec![track.id.clone()]),
            ));
        }
        Some(_) => entries.push(MenuEntry::item(
            texts.get(Text::RemoveDownload),
            Act::DownloadRemove(vec![track.id.clone()]),
        )),
    }

    // View artist(s) & View album (`Menus.kt::pageChoices`)
    add_page_choices(&mut entries, &track.artist_list, track_album_page(track), texts);

    // Copy link
    entries.push(MenuEntry::item(
        texts.get(Text::CopyLink),
        Act::CopyLink(format!("{MUSIC_BASE}/watch?v={}", track.id)),
    ));

    // Pin / Unpin to speed dial
    add_pin_choice(&mut entries, "song", &track.id, Some(Box::new(track.clone())), state);

    for item in extra {
        match item {
            ExtraMenuAction::RemoveFromPlaylist { playlist_id, entry_key } => {
                entries.push(MenuEntry::item(
                    texts.get(Text::RemoveFromPlaylist),
                    Act::PlaylistRemove { id: playlist_id.clone(), key: *entry_key },
                ));
            }
            ExtraMenuAction::RemoveFromHistory { event } => {
                entries.push(MenuEntry::item(texts.get(Text::RemoveFromHistory), Act::HistoryRemove(*event)));
            }
            ExtraMenuAction::QueueMoveNext(key) => {
                entries.push(MenuEntry::item(texts.get(Text::PlayNext), Act::QueueMoveNext(*key)));
            }
            ExtraMenuAction::RemoveFromQueue(key) => {
                entries.push(MenuEntry::item(texts.get(Text::RemoveFromQueue), Act::QueueRemove(*key)));
            }
        }
    }

    // Block artist(s)
    add_block_choices(&mut entries, &track.artist_list, texts);
    entries
}

/// The menu of something that stands for several songs (`Menus.kt::CollectionMenu`), in its order.
fn card_menu(card: &CardTarget, state: &State) -> Vec<MenuEntry<Act>> {
    let texts = &state.texts;
    let id = card.id.as_str();
    let mut entries = Vec::with_capacity(12);
    let source = match card.page {
        CardPage::Album => "album",
        CardPage::Artist => "artist",
        CardPage::OnlinePlaylist => "playlist",
        CardPage::LibraryAlbum => "library_album",
        CardPage::LibraryArtist => "library_artist",
        CardPage::Playlist => "library_playlist",
    };
    let songs = format!("{source}:{id}");
    let online = matches!(card.page, CardPage::Album | CardPage::Artist | CardPage::OnlinePlaylist);
    let artist = matches!(card.page, CardPage::Artist | CardPage::LibraryArtist);
    add_all_songs_choices(&mut entries, &songs, texts);

    let save = match card.page {
        CardPage::Playlist => None,
        CardPage::OnlinePlaylist | CardPage::LibraryAlbum if card.editable => None,
        CardPage::LibraryAlbum => Some(Act::SaveAlbum(id.to_owned())),
        CardPage::LibraryArtist => Some(Act::SaveArtist(id.to_owned())),
        _ => Some(Act::PageSave(songs.clone())),
    };
    if let Some(save) = save {
        let label = match (artist, card.saved) {
            (true, true) => Text::DesktopUnsubscribe,
            (true, false) => Text::Subscribe,
            (false, true) => Text::RemoveFromLibrary,
            (false, false) => Text::AddToLibrary,
        };
        entries.push(MenuEntry::item(texts.get(label), save));
    }
    if !artist {
        entries.push(MenuEntry::item(
            texts.get(Text::DesktopDownloadAll),
            Act::AllSongs { page: songs.clone(), op: AllSongsOp::Download },
        ));
        if !online {
            entries.push(MenuEntry::item(
                texts.get(Text::DesktopRemoveDownloads),
                Act::AllSongs { page: songs, op: AllSongsOp::RemoveDownloads },
            ));
        }
    }
    let itself = [TrackArtist { id: Some(id.to_owned()), name: card.title.clone() }];
    let artists: &[TrackArtist] = if artist { &itself } else { &card.artists };
    add_page_choices(&mut entries, artists, None, texts);

    let link = match card.page {
        CardPage::Album => Some(format!("{MUSIC_BASE}/browse/{id}")),
        CardPage::LibraryAlbum => id.starts_with("MPRE").then(|| format!("{MUSIC_BASE}/browse/{id}")),
        CardPage::Artist => Some(format!("{MUSIC_BASE}/channel/{id}")),
        // An artist added on this computer has no page to link to.
        CardPage::LibraryArtist => (!id.starts_with("LA")).then(|| format!("{MUSIC_BASE}/channel/{id}")),
        CardPage::OnlinePlaylist => Some(format!("{MUSIC_BASE}/playlist?list={id}")),
        CardPage::Playlist => None,
    };
    if let Some(link) = card.link.clone().or(link) {
        entries.push(MenuEntry::item(texts.get(Text::CopyLink), Act::CopyLink(link)));
    }
    let pin = match card.page {
        CardPage::LibraryAlbum => Some("album"),
        CardPage::LibraryArtist => Some("artist"),
        CardPage::Playlist => Some("playlist"),
        _ => None,
    };
    if let Some(kind) = pin {
        add_pin_choice(&mut entries, kind, id, None, state);
    }
    add_block_choices(&mut entries, artists, texts);
    entries
}

fn add_all_songs_choices(entries: &mut Vec<MenuEntry<Act>>, page: &str, texts: &Texts) {
    for (label, op) in [
        (Text::PlayNext, AllSongsOp::PlayNext),
        (Text::AddToQueue, AllSongsOp::AddToQueue),
        (Text::AddToPlaylist, AllSongsOp::AddToPlaylist),
    ] {
        entries.push(MenuEntry::item(texts.get(label), Act::AllSongs { page: page.to_owned(), op }));
    }
}

fn add_page_choices(
    entries: &mut Vec<MenuEntry<Act>>,
    artists: &[TrackArtist],
    album: Option<Page>,
    texts: &Texts,
) {
    let pages: Vec<(&str, Page)> = artists
        .iter()
        .filter_map(|artist| Some((artist.name.as_str(), artist_page(artist)?)))
        .take(MAX_NAMED_ARTISTS)
        .collect();
    for (name, page) in &pages {
        let label = if pages.len() == 1 {
            texts.get(Text::ViewArtist).to_owned()
        } else {
            texts.format(Text::DesktopViewNamed, &[name])
        };
        entries.push(MenuEntry::item(label, Act::Go(page.clone())));
    }
    if let Some(album_page) = album {
        entries.push(MenuEntry::item(texts.get(Text::ViewAlbum), Act::Go(album_page)));
    }
}

fn add_pin_choice(
    entries: &mut Vec<MenuEntry<Act>>,
    kind: &str,
    id: &str,
    song: Option<Box<Track>>,
    state: &State,
) {
    let pinned = state.pinned.contains(&(kind.to_owned(), id.to_owned()));
    let label = if pinned {
        state.texts.get(Text::RemoveFromSpeedDial)
    } else {
        state.texts.get(Text::PinToSpeedDial)
    };
    entries.push(MenuEntry::item(label, Act::Pin { kind: kind.to_owned(), id: id.to_owned(), song }));
}

fn add_block_choices(entries: &mut Vec<MenuEntry<Act>>, artists: &[TrackArtist], texts: &Texts) {
    for artist in artists
        .iter()
        .filter(|a| a.id.as_deref().is_some_and(|id| !id.trim().is_empty()) && !a.name.trim().is_empty())
        .take(MAX_NAMED_ARTISTS)
    {
        let Some(id) = artist.id.clone() else { continue };
        let label = texts.format(Text::DesktopBlockNamed, &[&artist.name]);
        entries
            .push(MenuEntry::item(label, Act::BlockArtist { id, name: artist.name.clone(), blocked: true }));
    }
}

/// Renders the active modal dialog in `POPUPS`.
pub fn dialog_overlay(dialog: &DialogState, state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    match dialog {
        DialogState::Confirm { text: body, confirm, on_confirm } => confirm_dialog(
            body.as_str(),
            confirm.as_str(),
            texts.get(Text::Cancel),
            (**on_confirm).clone(),
            Act::DismissDialog,
            colors,
        ),
        DialogState::CreatePlaylist { name, revision, .. } => {
            let mut field = InputSpec::new(name.as_str(), colors);
            field.revision = *revision;
            field.label = Some(Rc::from(texts.get(Text::PlaylistName)));
            NameDialog {
                title: Rc::from(texts.get(Text::CreatePlaylist)),
                field_key: DIALOG_NAME_INPUT,
                field,
                confirm_label: Rc::from(texts.get(Text::Save)),
                cancel_label: Rc::from(texts.get(Text::Cancel)),
                confirm_enabled: !name.trim().is_empty(),
                on_confirm: Act::ConfirmNameDialog,
                on_dismiss: Act::DismissDialog,
            }
            .build(colors)
        }
        DialogState::RenamePlaylist { name, revision, .. } => {
            let mut field = InputSpec::new(name.as_str(), colors);
            field.revision = *revision;
            field.label = Some(Rc::from(texts.get(Text::PlaylistName)));
            NameDialog {
                title: Rc::from(texts.get(Text::DesktopRename)),
                field_key: DIALOG_NAME_INPUT,
                field,
                confirm_label: Rc::from(texts.get(Text::Save)),
                cancel_label: Rc::from(texts.get(Text::Cancel)),
                confirm_enabled: !name.trim().is_empty(),
                on_confirm: Act::ConfirmNameDialog,
                on_dismiss: Act::DismissDialog,
            }
            .build(colors)
        }
        DialogState::AddToPlaylist { tracks } => add_to_playlist_dialog(tracks, state, colors),
        DialogState::ManageTags { playlist_id, editing_id, name, color, revision } => manage_tags_dialog(
            playlist_id.as_deref(),
            editing_id.as_deref(),
            name,
            color,
            *revision,
            state,
            colors,
        ),
        DialogState::Alert { title, text } => {
            let body =
                Node::text(TextSpec::new(text.as_str(), text::BODY_MEDIUM, colors.on_surface).lines(0))
                    .width(Length::Fixed(380.0));
            let close = button(
                ButtonKind::Text,
                texts.get(Text::Close),
                None,
                true,
                Some(Act::DismissDialog),
                colors,
            );
            dialog_node(Some(Rc::from(title.as_str())), body, vec![close], Act::DismissDialog, colors)
        }
        DialogState::PasteCookie { title, help, cookie, revision, .. } => {
            let mut field = InputSpec::new(cookie.as_str(), colors);
            field.label = Some(Rc::from(texts.get(Text::DesktopCookie)));
            field.secret = true;
            field.revision = *revision;
            let body = Node::column(vec![
                Node::text(TextSpec::new(help.as_str(), text::BODY_SMALL, colors.text_secondary).lines(0))
                    .fill_width(),
                Node::new(Kind::Input(field))
                    .key(DIALOG_COOKIE_INPUT)
                    .named(texts.get(Text::DesktopCookie))
                    .fill_width(),
            ])
            .gap(12.0)
            .width(Length::Fixed(420.0));
            let cancel = button(
                ButtonKind::Text,
                texts.get(Text::Cancel),
                None,
                true,
                Some(Act::DismissDialog),
                colors,
            );
            let sign_in = button(
                ButtonKind::Text,
                texts.get(Text::DesktopSignIn),
                None,
                !cookie.trim().is_empty(),
                Some(Act::SubmitPasteCookie),
                colors,
            );
            dialog_node(
                Some(Rc::from(title.as_str())),
                body,
                vec![cancel, sign_in],
                Act::DismissDialog,
                colors,
            )
        }
        DialogState::ChooseSyncPlaylists { account_id, ticked } => {
            choose_sync_playlists_dialog(account_id, ticked, state, colors)
        }
        DialogState::SpotifyPlaylists => spotify_playlists_dialog(state, colors),
        DialogState::PlaylistCopy { .. } => playlist_copy_dialog(state, colors),
        DialogState::Licence => licence_dialog(state, colors),
    }
}

fn licence_dialog(state: &State, colors: &Colors) -> Node<Act> {
    let texts = &state.texts;
    let lines = crate::settings::about::licence_lines();
    let lines_for_row = lines;
    let text_color = colors.on_surface;
    let list = Node::list(
        lines.len(),
        18.0,
        |i| yd_ui::node::Key::from(format!("lic-{i}")),
        move |i| {
            let line = lines_for_row.get(i).map(String::as_str).unwrap_or("");
            Node::text(TextSpec::new(line, text::BODY_SMALL, text_color)).fill_width()
        },
    )
    .key("licence-text")
    .scroll_bar(colors.on_surface.with_alpha(0.25))
    .width(Length::Fixed(520.0))
    .height(Length::Fixed(420.0));
    let close =
        button(ButtonKind::Text, texts.get(Text::Close), None, true, Some(Act::DismissDialog), colors);
    dialog_node(
        Some(Rc::from(texts.get(Text::DesktopLicenceTitle))),
        list,
        vec![close],
        Act::DismissDialog,
        colors,
    )
}

/// The most failed songs listed by name; the rest are counted (`PlaylistCopyDialog.kt`).
const MAX_LISTED_COPY_FAILURES: usize = 5;

fn spotify_playlists_dialog(state: &State, colors: &Colors) -> Node<Act> {
    let texts = &state.texts;
    let body = match &state.spotify_lists {
        SpotifyListsState::Idle | SpotifyListsState::Loading => Node::column(vec![
            Node::text(TextSpec::new(
                texts.get(Text::DesktopSpotifyLoading),
                text::BODY_MEDIUM,
                colors.on_surface,
            )),
            linear_progress(None, colors),
        ])
        .gap(8.0)
        .width(Length::Fixed(460.0)),
        SpotifyListsState::Failed => Node::column(vec![
            Node::text(
                TextSpec::new(
                    texts.get(Text::DesktopSpotifyPlaylistsFailed),
                    text::BODY_MEDIUM,
                    colors.on_surface,
                )
                .lines(0),
            )
            .fill_width(),
        ])
        .width(Length::Fixed(460.0)),
        SpotifyListsState::Ready(lists) => {
            if lists.is_empty() {
                Node::column(vec![
                    Node::text(
                        TextSpec::new(
                            texts.get(Text::DesktopSpotifyPlaylistsNone),
                            text::BODY_MEDIUM,
                            colors.on_surface,
                        )
                        .lines(0),
                    )
                    .fill_width(),
                ])
                .width(Length::Fixed(460.0))
            } else {
                let mut rows = Vec::with_capacity(lists.len());
                for pl in lists {
                    let cover = match pl.picture.as_deref().filter(|u| !u.trim().is_empty()) {
                        Some(url) => Node::new(Kind::Cover(CoverSpec {
                            url: Some(Rc::from(url)),
                            background: colors.surface_variant,
                            icon: colors.text_secondary,
                        }))
                        .cover_border(false)
                        .size(40.0, 40.0)
                        .radius(4.0)
                        .clip(),
                        None => Node::stack(vec![])
                            .size(40.0, 40.0)
                            .radius(4.0)
                            .background(colors.surface_variant),
                    };
                    let mut detail_parts = Vec::new();
                    if let Some(owner) = pl.owner.as_deref().filter(|s| !s.is_empty()) {
                        detail_parts.push(texts.format(Text::DesktopSpotifyPlaylistBy, &[&owner]));
                    }
                    if let Some(count) = pl.songs {
                        detail_parts.push(texts.format(Text::DesktopSpotifyPlaylistSongs, &[&count]));
                    }
                    let mut col = vec![
                        Node::text(TextSpec::new(pl.name.as_str(), text::BODY_MEDIUM, colors.on_surface))
                            .fill_width(),
                    ];
                    if !detail_parts.is_empty() {
                        col.push(
                            Node::text(TextSpec::new(
                                detail_parts.join("  ·  "),
                                text::BODY_SMALL,
                                colors.text_secondary,
                            ))
                            .fill_width(),
                        );
                    }
                    rows.push(
                        Node::row(vec![
                            cover,
                            Node::column(col).width(Length::Fill(1.0)),
                            button(
                                ButtonKind::Text,
                                texts.get(Text::DesktopCopyToPlaylist),
                                None,
                                true,
                                Some(Act::OpenPlaylistCopy {
                                    playlist_id: pl.id.clone(),
                                    name: pl.name.clone(),
                                    picture: pl.picture.clone(),
                                }),
                                colors,
                            ),
                        ])
                        .gap(12.0)
                        .align_y(Align::Center)
                        .fill_width(),
                    );
                }
                Node::scroll(rows)
                    .key("spotify-playlists-list")
                    .gap(8.0)
                    .width(Length::Fixed(460.0))
                    .max_height(420.0)
            }
        }
    };

    let mut actions = Vec::new();
    if matches!(state.spotify_lists, SpotifyListsState::Failed) {
        actions.push(button(
            ButtonKind::Text,
            texts.get(Text::Retry),
            None,
            true,
            Some(Act::RetrySpotifyPlaylists),
            colors,
        ));
    }
    actions.push(button(
        ButtonKind::Text,
        texts.get(Text::Close),
        None,
        true,
        Some(Act::DismissDialog),
        colors,
    ));

    dialog_node(
        Some(Rc::from(texts.get(Text::DesktopSpotifyPlaylists))),
        body,
        actions,
        Act::DismissDialog,
        colors,
    )
}

fn playlist_copy_dialog(state: &State, colors: &Colors) -> Node<Act> {
    let texts = &state.texts;
    let yt_signed_in = state.accounts.as_ref().is_some_and(|a| a.state == "signed_in");
    let copy_state = state.playlist_copy.as_ref().map(|c| c.state.as_str()).unwrap_or("idle");

    let mut content = Vec::new();
    let mut actions = Vec::new();

    match copy_state {
        "running" => {
            if let Some(copy) = state.playlist_copy.as_ref() {
                let stage_text = match copy.stage.as_deref() {
                    Some("READING") => texts.get(Text::CopyReading).to_owned(),
                    Some("MATCHING") => texts.format(Text::CopyMatching, &[&copy.completed, &copy.total]),
                    _ => texts.get(Text::CopyWriting).to_owned(),
                };
                content.push(Node::text(
                    TextSpec::new(stage_text, text::BODY_MEDIUM, colors.on_surface).lines(0),
                ));
                let progress = (copy.stage.as_deref() == Some("MATCHING") && copy.total > 0)
                    .then(|| copy.completed as f32 / copy.total as f32);
                content.push(linear_progress(progress, colors));
            }
            actions.push(button(
                ButtonKind::Text,
                texts.get(Text::Cancel),
                None,
                true,
                Some(Act::CopyDismissAndClose),
                colors,
            ));
        }
        "success" => {
            if let Some(copy) = state.playlist_copy.as_ref() {
                content.push(Node::text(
                    TextSpec::new(
                        texts.plural(Plural::CopyComplete, copy.added as u64, &[&copy.added]),
                        text::TITLE_SMALL,
                        colors.on_surface,
                    )
                    .lines(0),
                ));
                let matched = copy.total.saturating_sub(copy.failed.len() as u32);
                content.push(Node::text(
                    TextSpec::new(
                        texts.format(Text::DesktopCopyMatched, &[&matched, &copy.total]),
                        text::BODY_MEDIUM,
                        colors.on_surface,
                    )
                    .lines(0),
                ));
                append_copy_failures(&mut content, &copy.failed, texts, colors);
                if !copy.failed.is_empty() {
                    actions.push(button(
                        ButtonKind::Text,
                        texts.get(Text::CopyRetryMissing),
                        None,
                        true,
                        Some(Act::CopyRetry),
                        colors,
                    ));
                }
            }
            actions.push(button(
                ButtonKind::Text,
                texts.get(Text::Close),
                None,
                true,
                Some(Act::CopyDismissAndClose),
                colors,
            ));
        }
        "failure" => {
            content.push(Node::text(
                TextSpec::new(texts.get(Text::CopyFailed), text::BODY_MEDIUM, colors.on_surface).lines(0),
            ));
            if let Some(copy) = state.playlist_copy.as_ref() {
                append_copy_failures(&mut content, &copy.failed, texts, colors);
            }
            actions.push(button(
                ButtonKind::Text,
                texts.get(Text::Retry),
                None,
                true,
                Some(Act::CopyRetry),
                colors,
            ));
            actions.push(button(
                ButtonKind::Text,
                texts.get(Text::Close),
                None,
                true,
                Some(Act::CopyDismissAndClose),
                colors,
            ));
        }
        _ => {
            content.push(Node::text(
                TextSpec::new(texts.get(Text::CopyChooseTarget), text::BODY_MEDIUM, colors.on_surface)
                    .lines(0),
            ));
            content.push(copy_target_row(
                texts.get(Text::CopyNewYoutube),
                texts.get(Text::DesktopCopyNewYoutubeDescription),
                yt_signed_in,
                Act::CopyStart { destination: "youtube".into() },
                colors,
            ));
            if !yt_signed_in {
                content.push(Node::text(
                    TextSpec::new(
                        texts.get(Text::DesktopCopyNeedsSignIn),
                        text::BODY_SMALL,
                        colors.on_surface,
                    )
                    .lines(0),
                ));
            }
            content.push(copy_target_row(
                texts.get(Text::DesktopCopyNewLocal),
                texts.get(Text::DesktopCopyNewLocalDescription),
                true,
                Act::CopyStart { destination: "local".into() },
                colors,
            ));
            actions.push(button(
                ButtonKind::Text,
                texts.get(Text::Cancel),
                None,
                true,
                Some(Act::CopyDismissAndClose),
                colors,
            ));
        }
    }

    let body =
        Node::scroll(content).key("copy-dialog").gap(8.0).width(Length::Fixed(420.0)).max_height(420.0);

    dialog_node(
        Some(Rc::from(texts.get(Text::DesktopCopyToPlaylist))),
        body,
        actions,
        Act::CopyDismissAndClose,
        colors,
    )
}

fn copy_target_row(
    title: &str,
    description: &str,
    enabled: bool,
    on_click: Act,
    colors: &Colors,
) -> Node<Act> {
    let mut row = Node::column(vec![setting_texts(title, Some(Rc::from(description)), colors)])
        .padding_xy(0.0, 8.0)
        .fill_width()
        .named(title)
        .role(Role::Button)
        .disabled(!enabled)
        .opacity(if enabled { 1.0 } else { 0.5 })
        .press_scale(1.0);
    if enabled {
        row = row.radius(8.0).hover(colors.on_surface.with_alpha(0.06)).on_click(on_click);
    }
    row
}

fn append_copy_failures(out: &mut Vec<Node<Act>>, failed: &[CopyFailureRow], texts: &Texts, colors: &Colors) {
    if failed.is_empty() {
        return;
    }
    let count = failed.len();
    out.push(
        Node::text(TextSpec::new(
            texts.plural(Plural::CopyMissing, count as u64, &[&count]),
            text::BODY_MEDIUM,
            colors.on_surface,
        ))
        .edges(0.0, 8.0, 0.0, 0.0),
    );
    for failure in failed.iter().take(MAX_LISTED_COPY_FAILURES) {
        let reason = texts.get(if failure.reason == "SEARCH_FAILED" {
            Text::CopyReasonSearchFailed
        } else {
            Text::CopyReasonNoMatch
        });
        out.push(
            Node::text(
                TextSpec::new(
                    texts.format(Text::CopyFailureItem, &[&failure.title, &failure.artist, &reason]),
                    text::BODY_SMALL,
                    colors.on_surface,
                )
                .lines(2),
            )
            .fill_width(),
        );
    }
    if count > MAX_LISTED_COPY_FAILURES {
        let more = count - MAX_LISTED_COPY_FAILURES;
        out.push(Node::text(TextSpec::new(
            texts.format(Text::DesktopCopyMore, &[&more]),
            text::BODY_SMALL,
            colors.on_surface,
        )));
    }
}

fn choose_sync_playlists_dialog(
    account_id: &str,
    ticked: &[String],
    state: &State,
    colors: &Colors,
) -> Node<Act> {
    let texts = &state.texts;
    let playlists = state.sync.as_ref().map(|s| s.playlists.as_slice()).unwrap_or(&[]);
    let help = if playlists.is_empty() {
        texts.get(Text::DesktopChoosePlaylistsNone)
    } else {
        texts.get(Text::DesktopChoosePlaylistsHelp)
    };
    let mut rows = Vec::with_capacity(playlists.len());
    for pl in playlists {
        let is_ticked = ticked.iter().any(|id| id == &pl.browse_id);
        rows.push(
            Node::row(vec![
                checkbox(is_ticked, true, None, None, colors),
                Node::text(TextSpec::new(pl.name.as_str(), text::BODY_MEDIUM, colors.on_surface))
                    .width(Length::Fill(1.0)),
            ])
            .gap(8.0)
            .align_y(Align::Center)
            .fill_width()
            .padding_xy(4.0, 6.0)
            .radius(8.0)
            .hover(colors.on_surface.with_alpha(0.06))
            .named(pl.name.as_str())
            .role(Role::CheckBox)
            .checked(is_ticked)
            .on_click(Act::ToggleSyncPlaylist(pl.browse_id.clone()))
            .press_scale(1.0),
        );
    }
    let body = Node::column(vec![
        Node::text(TextSpec::new(help, text::BODY_SMALL, colors.text_secondary).lines(0)).fill_width(),
        Node::scroll(rows).key("sync-playlist-list").fill_width().max_height(320.0),
    ])
    .gap(8.0)
    .width(Length::Fixed(420.0));

    let cancel =
        button(ButtonKind::Text, texts.get(Text::Cancel), None, true, Some(Act::DismissDialog), colors);
    let save = button(
        ButtonKind::Text,
        texts.get(Text::Save),
        None,
        !playlists.is_empty(),
        Some(Act::SaveSyncPlaylists(account_id.to_owned())),
        colors,
    );
    dialog_node(
        Some(Rc::from(texts.get(Text::DesktopChoosePlaylists))),
        body,
        vec![cancel, save],
        Act::DismissDialog,
        colors,
    )
}

fn manage_tags_dialog(
    playlist_id: Option<&str>,
    editing_id: Option<&str>,
    name: &str,
    color: &str,
    revision: u64,
    state: &State,
    colors: &Colors,
) -> Node<Act> {
    let texts = &state.texts;
    let own_tags: &[String] =
        playlist_id.and_then(|pid| state.tags.of.get(pid)).map(Vec::as_slice).unwrap_or(&[]);

    let mut tag_rows = Vec::with_capacity(state.tags.tags.len());
    for tag in &state.tags.tags {
        let mut parts = Vec::with_capacity(6);
        if let Some(pid) = playlist_id {
            let ticked = own_tags.iter().any(|id| id == &tag.id);
            parts.push(checkbox(
                ticked,
                true,
                Some(Rc::from(tag.name.as_str())),
                Some(Act::TagSet { playlist: pid.to_owned(), tag: tag.id.clone(), tagged: !ticked }),
                colors,
            ));
        }
        parts.push(tag_dot(&tag.color, colors));
        parts.push(Node::gap_box(8.0, 0.0));
        parts.push(
            Node::text(TextSpec::new(tag.name.as_str(), text::BODY_MEDIUM, colors.on_surface))
                .width(Length::Fill(1.0)),
        );
        parts.push(
            IconButton::new(IconId::Edit, texts.get(Text::EditTag))
                .on_click(Act::TagEditStart {
                    id: tag.id.clone(),
                    name: tag.name.clone(),
                    color: tag.color.clone(),
                })
                .build(colors),
        );
        parts.push(
            IconButton::new(IconId::Delete, texts.get(Text::Delete))
                .on_click(Act::TagDelete(tag.id.clone()))
                .build(colors),
        );
        tag_rows.push(Node::row(parts).align_y(Align::Center).fill_width());
    }

    let mut field = InputSpec::new(name, colors);
    field.revision = revision;
    field.label = Some(Rc::from(texts.get(Text::TagName)));
    let mut input_children = Vec::new();
    if editing_id.is_some() {
        input_children.push(
            IconButton::new(IconId::Close, texts.get(Text::Close)).on_click(Act::TagEditClear).build(colors),
        );
    }
    let mut input = Node::new(Kind::Input(field)).key(DIALOG_TAG_INPUT).fill_width();
    input.children = input_children;

    let swatches: Vec<Node<Act>> = DEFAULT_TAG_COLORS
        .iter()
        .map(|&hex| {
            let selected = hex.eq_ignore_ascii_case(color);
            let ring = if selected { colors.on_surface } else { yd_ui::theme::Color::argb(0) };
            let dot = Node::stack(vec![])
                .fill_width()
                .fill_height()
                .radius(ROUND)
                .background(tag_color(hex, colors.text_secondary));
            Node::stack(vec![dot])
                .size(26.0, 26.0)
                .padding(4.0)
                .radius(ROUND)
                .border(2.0, ring)
                .named(hex)
                .role(Role::Button)
                .selected(selected)
                .on_click(Act::TagSelectColor(hex.to_owned()))
        })
        .collect();

    let save_label = texts.get(if editing_id.is_some() { Text::Save } else { Text::AddTag });
    let save_enabled = !name.trim().is_empty();
    let save_btn = button(
        ButtonKind::Text,
        save_label,
        None,
        save_enabled,
        save_enabled.then_some(Act::TagSave),
        colors,
    );

    let body = Node::column(vec![
        Node::scroll(tag_rows).key("manage-tags-list").fill_width().max_height(220.0),
        Node::gap_box(0.0, 8.0),
        input,
        Node::wrap(swatches).gap(8.0).edges(0.0, 10.0, 0.0, 6.0).fill_width(),
        save_btn,
    ])
    .width(Length::Fixed(400.0));

    let close =
        button(ButtonKind::Text, texts.get(Text::Close), None, true, Some(Act::DismissDialog), colors);
    dialog_node(Some(Rc::from(texts.get(Text::ManageTags))), body, vec![close], Act::DismissDialog, colors)
}

fn add_to_playlist_dialog(tracks: &[Track], state: &State, colors: &Colors) -> Node<Act> {
    let texts = &state.texts;
    let mut rows = Vec::with_capacity(state.editable_playlists.len() + 1);
    rows.push(choice_line(
        IconId::Add,
        texts.get(Text::CreatePlaylist),
        None,
        Act::SwitchToCreatePlaylist,
        colors,
    ));
    // Newest first (`PlaylistDialogs.kt`).
    let mut list_rows = Vec::with_capacity(state.editable_playlists.len());
    for card in state.editable_playlists.iter().rev() {
        let detail = format_line(&card.line, texts);
        list_rows.push(choice_line(
            IconId::QueueMusic,
            &card.title,
            (!detail.is_empty()).then_some(detail.as_str()),
            Act::AddToPlaylist { playlist_id: card.id.clone(), tracks: tracks.to_vec() },
            colors,
        ));
    }
    rows.push(Node::scroll(list_rows).key("add-to-playlist-list").fill_width().max_height(320.0));
    let body = Node::column(rows).width(Length::Fixed(360.0));
    let cancel =
        button(ButtonKind::Text, texts.get(Text::Cancel), None, true, Some(Act::DismissDialog), colors);
    dialog_node(
        Some(Rc::from(texts.get(Text::AddToPlaylist))),
        body,
        vec![cancel],
        Act::DismissDialog,
        colors,
    )
}

fn choice_line(icon: IconId, title: &str, detail: Option<&str>, on_click: Act, colors: &Colors) -> Node<Act> {
    let mut parts = vec![
        Node::icon(icon, 20.0, colors.on_surface),
        Node::gap_box(12.0, 0.0),
        Node::text(TextSpec::new(title, text::BODY_LARGE, colors.on_surface)).width(Length::Fill(1.0)),
    ];
    if let Some(detail) = detail {
        parts.push(Node::text(TextSpec::new(detail, text::BODY_SMALL, colors.text_secondary)));
    }
    Node::row(parts)
        .align_y(Align::Center)
        .fill_width()
        .height(Length::Fixed(48.0))
        .padding_xy(8.0, 0.0)
        .radius(8.0)
        .hover(colors.on_surface.with_alpha(0.08))
        .named(title)
        .role(Role::Button)
        .on_click(on_click)
        .press_scale(1.0)
}
