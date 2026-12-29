// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/online/{OnlinePlaylistScreen,SpotifyPlaylistScreen}.kt
// and ui/library/PlaylistScreen.kt.

//! Playlist pages: online YouTube playlists, Spotify playlists (matched on YouTube Music as they
//! play), and own/library playlists with rename, delete/unsave, remove song and drag-to-reorder.

use std::rc::Rc;

use yd_bridge::library::{PlaylistEntry, PlaylistValue as LocalPlaylistValue};
use yd_bridge::messages::{Card, CardKind, Click, Track};
use yd_ui::controls::{IconButton, ListItem, circular_progress, explicit_badge};
use yd_ui::icons::IconId;
use yd_ui::node::{Align, Key, Length, Node, TextSpec};
use yd_ui::theme::text;

use crate::pages::format_duration;
use crate::pages::items::{
    TRACK_ROW_HEIGHT, TrackRowOptions, card_cover, copy_link_button, download_all_buttons, empty_list,
    page_button, page_buttons, page_failed, page_loading, row_state, song_key, song_page, track_row,
};
use crate::pages::library::tag_chip;
use crate::pages::menus::{ExtraMenuAction, MenuTarget};
use crate::shell::{Act, Songs, State};
use crate::texts::Text;

/// Key of the movable list on an own playlist page (matched in `Response::moved`).
pub const PLAYLIST_LIST_KEY: &str = "playlist-list";
const ONLINE_COVER: f32 = 200.0;

fn card_tracks(cards: &[Card]) -> Vec<Track> {
    cards
        .iter()
        .filter_map(|card| match &card.click {
            Click::Play { track } => Some((**track).clone()),
            Click::Open { .. } => None,
        })
        .collect()
}

/// Applies a local drag move from `from` to `to` on `entries` and returns the `(from_key, before_key)`
/// pair for `library::Command::PlaylistMove`.
pub fn apply_playlist_move(
    entries: &mut Vec<PlaylistEntry>,
    from: usize,
    to: usize,
) -> Option<(i64, Option<i64>)> {
    if from >= entries.len() || to >= entries.len() || from == to {
        return None;
    }
    let moved = entries.remove(from);
    let from_key = moved.key;
    entries.insert(to, moved);
    let before = entries.get(to + 1).map(|entry| entry.key);
    Some((from_key, before))
}

/// Builds a YouTube online playlist page (`OnlinePlaylistScreen.kt`).
pub fn build_online_playlist(id: &str, state: &State) -> Node<Act> {
    let page_key = format!("playlist:{id}");
    let Some(page) = &state.online_playlist else {
        return page_loading(&state.colors);
    };
    if page.loading && page.value.is_none() {
        return page_loading(&state.colors);
    }
    if page.failed && page.value.is_none() {
        return page_failed(Act::PageRetry(page_key), state);
    }
    let Some(playlist) = &page.value else {
        return page_loading(&state.colors);
    };

    let colors = &state.colors;
    let texts = &state.texts;
    let tracks = card_tracks(&playlist.songs);
    let playing = state.track().map(|t| t.id.as_str());
    let can_play = !tracks.is_empty() && !playlist.busy;

    let mut info = vec![
        Node::text(
            TextSpec::new(playlist.title.as_str(), text::HEADLINE_MEDIUM, colors.on_surface)
                .weight(700)
                .lines(2),
        )
        .fill_width(),
    ];
    let about: Vec<&str> =
        playlist.about.iter().map(String::as_str).filter(|s| !s.trim().is_empty()).collect();
    if !about.is_empty() {
        info.push(
            Node::text(TextSpec::new(about.join(" • "), text::BODY_MEDIUM, colors.text_secondary))
                .fill_width(),
        );
    }
    if let Some(desc) = playlist.description.as_deref().filter(|s| !s.trim().is_empty()) {
        info.push(
            Node::text(TextSpec::new(desc, text::BODY_SMALL, colors.text_secondary).lines(2)).fill_width(),
        );
    }

    let mut btns = vec![
        page_button(
            texts.get(Text::PlayAll),
            IconId::Play,
            Act::PlaySource { source: page_key.clone(), index: 0, shuffle: false },
            true,
            can_play,
            colors,
        ),
        page_button(
            texts.get(Text::Shuffle),
            IconId::Shuffle,
            Act::PlaySource { source: page_key.clone(), index: -1, shuffle: true },
            false,
            can_play,
            colors,
        ),
    ];
    if playlist.has_radio {
        btns.push(page_button(
            texts.get(Text::Radio),
            IconId::Radio,
            Act::PlaySource { source: format!("playlist_radio:{id}"), index: -1, shuffle: false },
            false,
            can_play,
            colors,
        ));
    }
    btns.extend(download_all_buttons(&tracks, Some(page_key.clone()), !playlist.busy, state));
    if playlist.editable {
        btns.push(page_button(
            texts.get(Text::DesktopEditPlaylist),
            IconId::Edit,
            Act::EditOnlinePlaylist(id.to_owned()),
            false,
            !playlist.busy,
            colors,
        ));
    } else {
        btns.push(page_button(
            texts.get(if playlist.saved { Text::DesktopSavedToLibrary } else { Text::DesktopSaveToLibrary }),
            if playlist.saved { IconId::Check } else { IconId::Add },
            Act::PageSave(page_key.clone()),
            false,
            !playlist.busy,
            colors,
        ));
    }
    if !playlist.link.trim().is_empty() {
        btns.push(copy_link_button(playlist.link.clone(), texts, colors));
    }
    info.push(Node::stack(vec![page_buttons(btns)]).edges(0.0, 8.0, 0.0, 0.0).fill_width());
    if playlist.busy {
        info.push(Node::text(TextSpec::new(
            texts.get(Text::DesktopLoadingAll),
            text::BODY_SMALL,
            colors.text_secondary,
        )));
    }

    let header = Node::row(vec![
        card_cover(CardKind::Playlist, playlist.picture.as_deref(), ONLINE_COVER, 12.0, colors),
        Node::column(info).gap(6.0).width(Length::Fill(1.0)),
    ])
    .gap(24.0)
    .align_y(Align::End)
    .edges(16.0, 0.0, 16.0, 16.0)
    .fill_width();

    let mut tail = Vec::new();
    if page.loading_more {
        tail.push(
            Node::stack(vec![circular_progress(None, 28.0, 2.5, colors)]).centre().fill_width().padding(16.0),
        );
    }
    tail.push(Node::gap_box(0.0, 24.0));

    let tracks = Rc::new(tracks);
    let keys = tracks.clone();
    let rows = row_state(state);
    let playing = playing.map(str::to_owned);
    song_page(
        header,
        tracks.len(),
        move |at| song_key(&keys, at),
        move |at| {
            let track = &tracks[at];
            let row = track_row(
                track,
                TrackRowOptions {
                    playing: playing.as_deref() == Some(track.id.as_str()),
                    on_click: Some(Act::PlaySource {
                        source: page_key.clone(),
                        index: at as i32,
                        shuffle: false,
                    }),
                    ..TrackRowOptions::default()
                },
                &rows,
            );
            Node::stack(vec![row]).padding_xy(8.0, 0.0).fill_width()
        },
        tail,
        state,
    )
    .named(playlist.title.as_str())
}

/// Builds a Spotify playlist page (`SpotifyPlaylistScreen.kt`).
pub fn build_spotify_playlist(id: &str, state: &State) -> Node<Act> {
    let page_key = format!("spotify:{id}");
    let Some(page) = &state.spotify_playlist else {
        return page_loading(&state.colors);
    };
    if page.loading && page.value.is_none() {
        return page_loading(&state.colors);
    }
    if page.failed && page.value.is_none() {
        return page_failed(Act::PageRetry(page_key), state);
    }
    let Some(spotify) = &page.value else {
        return page_loading(&state.colors);
    };

    let colors = &state.colors;
    let texts = &state.texts;
    if spotify.songs.is_empty() {
        return empty_list(IconId::MusicNote, texts.get(Text::DesktopEmptyPage), colors);
    }

    let count = spotify.songs.len();
    let note = format!(
        "{} • {}",
        texts.format(Text::DesktopSongCount, &[&count]),
        texts.get(if spotify.nothing_found {
            Text::DesktopSpotifyNoMatch
        } else {
            Text::DesktopSpotifyMatching
        })
    );
    let header = Node::column(vec![
        page_buttons(vec![
            page_button(
                texts.get(Text::PlayAll),
                IconId::Play,
                Act::PlaySource { source: page_key.clone(), index: 0, shuffle: false },
                true,
                true,
                colors,
            ),
            page_button(
                texts.get(Text::Shuffle),
                IconId::Shuffle,
                Act::PlaySource { source: page_key.clone(), index: -1, shuffle: true },
                false,
                true,
                colors,
            ),
        ]),
        Node::text(TextSpec::new(note, text::BODY_SMALL, colors.text_secondary))
            .edges(0.0, 8.0, 0.0, 0.0)
            .fill_width(),
    ])
    .padding_xy(16.0, 8.0)
    .fill_width();

    let songs = Rc::new(spotify.songs.clone());
    let keys = songs.clone();
    let c = *colors;
    let list_id = id.to_owned();
    song_page(
        header,
        songs.len(),
        move |at| Key::from(format!("{at}-{}", keys[at].id)),
        move |at| {
            let song = &songs[at];
            let thumb = card_cover(CardKind::Song, song.picture.as_deref(), 48.0, 8.0, &c);
            let mut item = ListItem::new(song.title.as_str(), thumb)
                .subtitle(song.artists.as_str())
                .on_click(Act::PlaySource { source: page_key.clone(), index: at as i32, shuffle: false });
            if song.explicit {
                item = item.badges(vec![explicit_badge(&c)]);
            }
            if song.duration_ms > 0 {
                let dur = format_duration(song.duration_ms / 1000);
                item =
                    item.trailing(vec![Node::text(TextSpec::new(dur, text::LABEL_SMALL, c.text_secondary))]);
            }
            item.build(&c).on_menu(Act::OpenMenu(MenuTarget::SpotifySong {
                list: list_id.clone(),
                id: song.id.clone(),
            }))
        },
        vec![Node::gap_box(0.0, 24.0)],
        state,
    )
    .named(texts.get(Text::Songs))
}

/// Builds an own / saved library playlist page with rename, delete/unsave, remove and drag reorder
/// (`PlaylistScreen.kt`).
pub fn build_local_playlist(id: &str, state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let Some(playlist) = &state.local_playlist else {
        return page_loading(colors);
    };
    if !playlist.found {
        return empty_list(IconId::QueueMusic, texts.get(Text::DesktopPlaylistEmpty), colors);
    }

    let tracks: Vec<Track> = playlist.entries.iter().map(|entry| entry.song.clone()).collect();
    let header = local_playlist_header(id, playlist, &tracks, state);

    if playlist.entries.is_empty() {
        return Node::column(vec![
            header,
            empty_list(IconId::QueueMusic, texts.get(Text::DesktopPlaylistEmpty), colors)
                .height(Length::Fill(1.0)),
        ])
        .padding_xy(16.0, 0.0)
        .fill_width()
        .fill_height();
    }

    let entries = Rc::new(playlist.entries.clone());
    let keys = entries.clone();
    let all_tracks = Rc::new(tracks);
    let playing = state.track().map(|t| t.id.clone());
    let playlist_id = id.to_owned();
    let snapshot = State {
        marks: state.marks.clone(),
        pinned: state.pinned.clone(),
        ..State::new(state.texts.clone(), *colors)
    };
    let list = Node::list(
        entries.len(),
        TRACK_ROW_HEIGHT,
        move |at| Key::Number(keys[at].key as u64),
        move |at| {
            let entry = &entries[at];
            let handle = Node::row(vec![
                Node::icon(IconId::DragHandle, 18.0, snapshot.colors.text_secondary)
                    .named(snapshot.texts.get(Text::DesktopDragToReorder)),
                Node::gap_box(8.0, 0.0),
            ])
            .align_y(Align::Center);
            track_row(
                &entry.song,
                TrackRowOptions {
                    playing: playing.as_deref() == Some(entry.song.id.as_str()),
                    leading: Some(handle),
                    on_click: Some(Act::PlayTracks { tracks: Songs(all_tracks.clone()), index: at }),
                    extra_menu: vec![ExtraMenuAction::RemoveFromPlaylist {
                        playlist_id: playlist_id.clone(),
                        entry_key: entry.key,
                    }],
                    ..TrackRowOptions::default()
                },
                &snapshot,
            )
        },
    )
    .key(PLAYLIST_LIST_KEY)
    .movable()
    .named(playlist.name.as_str())
    .scroll_bar(colors.on_surface.with_alpha(0.25))
    .fill_width()
    .height(Length::Fill(1.0));

    Node::column(vec![header, list]).padding_xy(16.0, 0.0).fill_width().fill_height()
}

fn local_playlist_header(
    id: &str,
    playlist: &LocalPlaylistValue,
    tracks: &[Track],
    state: &State,
) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let can_play = !tracks.is_empty();
    let songs = Songs::from(tracks.to_vec());
    let pinned = state.pinned.contains(&("playlist".into(), id.to_owned()));

    let mut btns = vec![
        page_button(
            texts.get(Text::PlayAll),
            IconId::Play,
            Act::PlayTracks { tracks: songs.clone(), index: 0 },
            true,
            can_play,
            colors,
        ),
        page_button(
            texts.get(Text::Shuffle),
            IconId::Shuffle,
            Act::ShufflePlayTracks(songs.clone()),
            false,
            can_play,
            colors,
        ),
    ];
    btns.extend(download_all_buttons(tracks, None, can_play, state));

    btns.push(
        IconButton::new(IconId::Label, texts.get(Text::ManageTags))
            .on_click(Act::OpenManageTags(Some(id.to_owned())))
            .build(colors),
    );

    let pin_label = texts.get(if pinned { Text::RemoveFromSpeedDial } else { Text::PinToSpeedDial });
    let mut pin_btn = IconButton::new(IconId::PushPin, pin_label).on_click(Act::Pin {
        kind: "playlist".into(),
        id: id.to_owned(),
        song: None,
    });
    if pinned {
        pin_btn = pin_btn.tint(colors.primary);
    }
    btns.push(pin_btn.build(colors));

    if playlist.editable {
        btns.push(
            IconButton::new(IconId::Edit, texts.get(Text::DesktopRename))
                .on_click(Act::OpenRenamePlaylist { id: id.to_owned(), name: playlist.name.clone() })
                .build(colors),
        );
    }
    btns.push(
        IconButton::new(IconId::Delete, texts.get(Text::Delete))
            .on_click(Act::ConfirmDeletePlaylist {
                id: id.to_owned(),
                name: playlist.name.clone(),
                editable: playlist.editable,
            })
            .build(colors),
    );
    if let Some(browse_id) = playlist.browse_id.as_deref().filter(|s| !s.trim().is_empty()) {
        btns.push(copy_link_button(
            format!("https://music.youtube.com/playlist?list={browse_id}"),
            texts,
            colors,
        ));
    }

    let mut header_rows = vec![page_buttons(btns)];
    if let Some(tag_ids) = state.tags.of.get(id) {
        let chips: Vec<Node<Act>> = tag_ids
            .iter()
            .filter_map(|tid| state.tags.tags.iter().find(|t| &t.id == tid))
            .map(|tag| tag_chip(tag, true, Act::OpenManageTags(Some(id.to_owned())), colors))
            .collect();
        if !chips.is_empty() {
            header_rows.push(Node::wrap(chips).gap(8.0).edges(0.0, 8.0, 0.0, 0.0).fill_width());
        }
    }
    Node::column(header_rows).edges(0.0, 0.0, 0.0, 12.0).fill_width()
}
