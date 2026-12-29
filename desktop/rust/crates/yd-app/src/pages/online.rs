// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/online/{AlbumScreen,ArtistScreen,ArtistItemsScreen}.kt.

//! Online detail pages: Album, Artist and Artist Items ("See all" songs or discography grid).

use std::rc::Rc;

use yd_bridge::messages::{AlbumValue, ArtistValue, Card, CardKind, Click, ItemsValue, PageValue, Track};
use yd_ui::controls::{ButtonKind, button, circular_progress, navigation_title};
use yd_ui::icons::IconId;
use yd_ui::node::{Align, Length, Node, ROUND, Role, TextSpec};
use yd_ui::theme::{dimens, text};

use crate::pages::items::{
    ShelfHeader, TrackRowOptions, card_cover, copy_link_button, download_all_buttons, empty_list, item_card,
    page_button, page_buttons, page_failed, page_loading, row_state, shelf, song_key, song_page, track_row,
};
use crate::pages::{format_duration, format_part, target_page, text_by_name};
use crate::shell::{Act, Page, Songs, State};
use crate::texts::Text;

const ALBUM_COVER: f32 = 220.0;
const ARTIST_COVER: f32 = 180.0;
/// How many songs of an artist section show before "See all" (`ArtistScreen.kt`).
const SONGS_SHOWN: usize = 5;

fn card_tracks(cards: &[Card]) -> Vec<Track> {
    cards
        .iter()
        .filter_map(|card| match &card.click {
            Click::Play { track } => Some((**track).clone()),
            Click::Open { .. } => None,
        })
        .collect()
}

/// Builds the Album page (`AlbumScreen.kt`).
pub fn build_album(id: &str, state: &State, viewport_width: f32) -> Node<Act> {
    let page_key = format!("album:{id}");
    let Some(page) = &state.album else {
        return page_loading(&state.colors);
    };
    if page.loading && page.value.is_none() {
        return page_loading(&state.colors);
    }
    if page.failed && page.value.is_none() {
        return page_failed(Act::PageRetry(page_key), state);
    }
    let Some(album) = &page.value else {
        return page_loading(&state.colors);
    };

    let colors = &state.colors;
    let texts = &state.texts;
    let tracks = card_tracks(&album.songs);
    let playing = state.track().map(|t| t.id.as_str());

    let head = album_header(&page_key, album, &tracks, state);
    let mut tail = Vec::new();

    if !album.other_versions.is_empty() {
        let card_w = dimens::GRID_THUMBNAIL_HEIGHT + 16.0;
        let mut header = ShelfHeader::new(texts.get(Text::OtherVersions));
        header.show_scroll = (album.other_versions.len() as f32 * card_w) > (viewport_width - 16.0);
        let cards: Vec<Node<Act>> = album
            .other_versions
            .iter()
            .map(|card| item_card(card, &album.other_versions, dimens::GRID_THUMBNAIL_HEIGHT, state))
            .collect();
        tail.push(shelf("other-versions", header, cards, state));
    }
    tail.push(Node::gap_box(0.0, 24.0));

    let tracks = Rc::new(tracks);
    let keys = tracks.clone();
    let rows = row_state(state);
    let c = *colors;
    let playing = playing.map(str::to_owned);
    song_page(
        head,
        tracks.len(),
        move |at| song_key(&keys, at),
        move |at| {
            let track = &tracks[at];
            let num = Node::text(
                TextSpec::new(format!("{}", at + 1), text::BODY_MEDIUM, c.text_secondary).centred(),
            )
            .width(Length::Fixed(40.0))
            .edges(0.0, 0.0, 12.0, 0.0);
            let row = track_row(
                track,
                TrackRowOptions {
                    playing: playing.as_deref() == Some(track.id.as_str()),
                    artwork: false,
                    leading: Some(num),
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
    .named(album.title.as_str())
}

fn album_header(page_key: &str, album: &AlbumValue, tracks: &[Track], state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let can_play = !tracks.is_empty();

    let artist_nodes: Vec<Node<Act>> = album
        .artists
        .iter()
        .map(|artist| {
            let mut node =
                Node::text(TextSpec::new(artist.name.as_str(), text::TITLE_MEDIUM, colors.primary));
            if let Some(id) = artist.id.as_deref().filter(|s| !s.trim().is_empty()) {
                node = node
                    .named(artist.name.as_str())
                    .role(Role::Button)
                    .on_click(Act::Go(Page::Artist { id: id.to_owned(), title: artist.name.clone() }));
            }
            node
        })
        .collect();

    let kind_word = text_by_name(&album.kind).map_or(album.kind.as_str(), |t| texts.get(t));
    let count = tracks.len();
    let count_word = texts.format(Text::DesktopSongCount, &[&count]);
    let mut meta_parts = vec![kind_word.to_owned()];
    if let Some(year) = album.year {
        meta_parts.push(year.to_string());
    }
    meta_parts.push(count_word);
    if album.seconds > 0 {
        meta_parts.push(format_duration(album.seconds));
    }

    let mut btns = vec![
        page_button(
            texts.get(Text::PlayAll),
            IconId::Play,
            Act::PlaySource { source: page_key.to_owned(), index: -1, shuffle: false },
            true,
            can_play,
            colors,
        ),
        page_button(
            texts.get(Text::Shuffle),
            IconId::Shuffle,
            Act::PlaySource { source: page_key.to_owned(), index: -1, shuffle: true },
            false,
            can_play,
            colors,
        ),
    ];
    btns.extend(download_all_buttons(tracks, None, can_play, state));
    btns.push(page_button(
        texts.get(if album.saved { Text::DesktopSavedToLibrary } else { Text::DesktopSaveToLibrary }),
        if album.saved { IconId::Check } else { IconId::Add },
        Act::PageSave(page_key.to_owned()),
        false,
        true,
        colors,
    ));
    if !album.link.trim().is_empty() {
        btns.push(copy_link_button(album.link.clone(), texts, colors));
    }

    let info = Node::column(vec![
        Node::text(
            TextSpec::new(album.title.as_str(), text::HEADLINE_MEDIUM, colors.on_surface)
                .weight(700)
                .lines(2),
        )
        .fill_width(),
        Node::wrap(artist_nodes).wrap_gap(12.0, 4.0).fill_width(),
        Node::text(TextSpec::new(meta_parts.join(" • "), text::BODY_MEDIUM, colors.text_secondary))
            .fill_width(),
        Node::stack(vec![page_buttons(btns)]).edges(0.0, 8.0, 0.0, 0.0).fill_width(),
    ])
    .gap(6.0)
    .width(Length::Fill(1.0));

    Node::row(vec![card_cover(CardKind::Album, album.picture.as_deref(), ALBUM_COVER, 12.0, colors), info])
        .gap(24.0)
        .align_y(Align::End)
        .edges(16.0, 0.0, 16.0, 16.0)
        .fill_width()
}

/// Builds the Artist page (`ArtistScreen.kt`).
pub fn build_artist(id: &str, state: &State, viewport_width: f32) -> Node<Act> {
    let page_key = format!("artist:{id}");
    let Some(page) = &state.artist else {
        return page_loading(&state.colors);
    };
    if page.loading && page.value.is_none() {
        return page_loading(&state.colors);
    }
    if page.failed && page.value.is_none() {
        return page_failed(Act::PageRetry(page_key), state);
    }
    let Some(artist) = &page.value else {
        return page_loading(&state.colors);
    };

    let colors = &state.colors;
    let texts = &state.texts;
    let playing = state.track().map(|t| t.id.as_str());

    let mut rows = vec![artist_header(id, &page_key, artist, state)];

    // "From your library" section (`ArtistScreen.kt`)
    if !artist.library.is_empty() {
        let lib_tracks = Songs::from(card_tracks(&artist.library));
        rows.push(navigation_title(
            texts.get(Text::DesktopFromYourLibrary),
            None,
            None,
            None,
            Some(Act::Go(Page::LibraryArtist { id: id.to_owned(), title: artist.title.clone() })),
            colors,
        ));
        for (index, track) in lib_tracks.iter().take(SONGS_SHOWN).enumerate() {
            let row = track_row(
                track,
                TrackRowOptions {
                    playing: playing == Some(track.id.as_str()),
                    on_click: Some(Act::PlayTracks { tracks: lib_tracks.clone(), index }),
                    ..TrackRowOptions::default()
                },
                state,
            );
            rows.push(Node::stack(vec![row]).padding_xy(8.0, 0.0).fill_width());
        }
    }

    // Online sections
    for (index, section) in artist.sections.iter().enumerate() {
        let title = format_part(&section.title, texts);
        let see_all = section.more.as_ref().map(|target| Act::Go(target_page(target)));
        if section.as_songs {
            let mut head =
                vec![navigation_title(title, None, None, None, None, colors).width(Length::Fill(1.0))];
            if let Some(act) = see_all {
                head.push(
                    Node::stack(vec![button(
                        ButtonKind::Text,
                        texts.get(Text::SeeAll),
                        None,
                        true,
                        Some(act),
                        colors,
                    )])
                    .edges(0.0, 0.0, 8.0, 0.0),
                );
            }
            rows.push(Node::row(head).align_y(Align::Center).fill_width());
            let tracks = Songs::from(card_tracks(&section.items));
            for (idx, track) in tracks.iter().take(SONGS_SHOWN).enumerate() {
                let row = track_row(
                    track,
                    TrackRowOptions {
                        playing: playing == Some(track.id.as_str()),
                        on_click: Some(Act::PlayTracks { tracks: tracks.clone(), index: idx }),
                        ..TrackRowOptions::default()
                    },
                    state,
                );
                rows.push(Node::stack(vec![row]).padding_xy(8.0, 0.0).fill_width());
            }
        } else {
            let card_w = dimens::GRID_THUMBNAIL_HEIGHT + 16.0;
            let mut header = ShelfHeader::new(title);
            header.on_title_click = see_all;
            header.show_scroll = (section.items.len() as f32 * card_w) > (viewport_width - 16.0);
            let cards: Vec<Node<Act>> = section
                .items
                .iter()
                .map(|card| item_card(card, &section.items, dimens::GRID_THUMBNAIL_HEIGHT, state))
                .collect();
            rows.push(shelf(&format!("artist-section-{index}"), header, cards, state));
        }
    }

    rows.push(Node::gap_box(0.0, 24.0));
    Node::scroll(rows).key("page-list").scroll_bar(colors.on_surface.with_alpha(0.25)).fill_width()
}

fn artist_header(id: &str, page_key: &str, artist: &ArtistValue, state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let enabled = !artist.busy;

    let mut info = vec![
        Node::text(
            TextSpec::new(artist.title.as_str(), text::HEADLINE_LARGE, colors.on_surface)
                .weight(700)
                .lines(2),
        )
        .fill_width(),
    ];
    let numbers: Vec<&str> =
        artist.numbers.iter().map(String::as_str).filter(|s| !s.trim().is_empty()).collect();
    if !numbers.is_empty() {
        info.push(
            Node::text(TextSpec::new(numbers.join(" • "), text::BODY_MEDIUM, colors.text_secondary))
                .fill_width(),
        );
    }
    if let Some(desc) = artist.description.as_deref().filter(|s| !s.trim().is_empty()) {
        let open = state.artist_desc_expanded;
        let long = desc.chars().count() > 210 || desc.lines().count() > 3;
        let mut desc_col = vec![
            Node::text(TextSpec::new(desc, text::BODY_SMALL, colors.text_secondary).lines(if open {
                0
            } else {
                3
            }))
            .fill_width(),
        ];
        if long || open {
            desc_col.push(button(
                ButtonKind::Text,
                texts.get(if open { Text::DesktopShowLess } else { Text::More }),
                None,
                true,
                Some(Act::ToggleArtistDescription),
                colors,
            ));
        }
        info.push(Node::column(desc_col).max_width(720.0).fill_width());
    }

    let mut btns = vec![page_button(
        texts.get(Text::Play),
        IconId::Play,
        Act::PlaySource { source: page_key.to_owned(), index: -1, shuffle: false },
        true,
        enabled && artist.can_play,
        colors,
    )];
    if artist.can_shuffle {
        btns.push(page_button(
            texts.get(Text::Shuffle),
            IconId::Shuffle,
            Act::PlaySource { source: page_key.to_owned(), index: -1, shuffle: true },
            false,
            enabled,
            colors,
        ));
    }
    if artist.has_radio {
        btns.push(page_button(
            texts.get(Text::Radio),
            IconId::Radio,
            Act::PlaySource { source: format!("artist_radio:{id}"), index: -1, shuffle: false },
            false,
            enabled,
            colors,
        ));
    }
    btns.push(page_button(
        texts.get(if artist.subscribed { Text::Subscribed } else { Text::Subscribe }),
        if artist.subscribed { IconId::Check } else { IconId::Add },
        Act::PageSave(page_key.to_owned()),
        false,
        true,
        colors,
    ));
    if !artist.link.trim().is_empty() {
        btns.push(copy_link_button(artist.link.clone(), texts, colors));
    }
    info.push(Node::stack(vec![page_buttons(btns)]).edges(0.0, 8.0, 0.0, 0.0).fill_width());

    Node::row(vec![
        card_cover(CardKind::Artist, artist.picture.as_deref(), ARTIST_COVER, ROUND, colors),
        Node::column(info).gap(6.0).width(Length::Fill(1.0)),
    ])
    .gap(24.0)
    .align_y(Align::Center)
    .edges(16.0, 0.0, 16.0, 16.0)
    .fill_width()
}

/// Builds the Artist Items page (`ArtistItemsScreen.kt`).
pub fn build_artist_items(id: &str, params: Option<&str>, state: &State) -> Node<Act> {
    let page_key = artist_items_key(id, params);
    let Some(page) = &state.artist_items else {
        return page_loading(&state.colors);
    };
    if page.loading && page.value.is_none() {
        return page_loading(&state.colors);
    }
    if page.failed && page.value.is_none() {
        return page_failed(Act::PageRetry(page_key), state);
    }
    let Some(value) = &page.value else {
        return page_loading(&state.colors);
    };
    build_items_page(&page_key, page, value, state)
}

pub fn artist_items_key(id: &str, params: Option<&str>) -> String {
    format!("items:{id}|{}", params.unwrap_or_default())
}

fn build_items_page(
    page_key: &str,
    page: &PageValue<ItemsValue>,
    value: &ItemsValue,
    state: &State,
) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    if value.items.is_empty() {
        return empty_list(IconId::MusicNote, texts.get(Text::DesktopEmptyPage), colors);
    }
    if value.songs {
        let tracks = card_tracks(&value.items);
        let playing = state.track().map(|t| t.id.as_str());
        let head =
            Node::stack(vec![page_buttons(vec![
                page_button(
                    texts.get(Text::PlayAll),
                    IconId::Play,
                    Act::PlaySource { source: page_key.to_owned(), index: -1, shuffle: false },
                    true,
                    !tracks.is_empty(),
                    colors,
                ),
                page_button(
                    texts.get(Text::Shuffle),
                    IconId::Shuffle,
                    Act::PlaySource { source: page_key.to_owned(), index: -1, shuffle: true },
                    false,
                    !tracks.is_empty(),
                    colors,
                ),
            ])])
            .edges(0.0, 0.0, 0.0, 12.0)
            .fill_width();
        let mut tail = Vec::new();
        if page.loading_more {
            tail.push(
                Node::stack(vec![circular_progress(None, 28.0, 2.5, colors)])
                    .centre()
                    .fill_width()
                    .padding(16.0),
            );
        }
        tail.push(Node::gap_box(0.0, 24.0));
        let tracks = Rc::new(tracks);
        let keys = tracks.clone();
        let rows = row_state(state);
        let playing = playing.map(str::to_owned);
        let source = page_key.to_owned();
        song_page(
            head,
            tracks.len(),
            move |at| song_key(&keys, at),
            move |at| {
                let track = &tracks[at];
                track_row(
                    track,
                    TrackRowOptions {
                        playing: playing.as_deref() == Some(track.id.as_str()),
                        on_click: Some(Act::PlaySource {
                            source: source.clone(),
                            index: at as i32,
                            shuffle: false,
                        }),
                        ..TrackRowOptions::default()
                    },
                    &rows,
                )
            },
            tail,
            state,
        )
        .padding_xy(16.0, 0.0)
    } else {
        let cards: Vec<Node<Act>> = value
            .items
            .iter()
            .map(|card| item_card(card, &value.items, dimens::GRID_THUMBNAIL_HEIGHT, state))
            .collect();
        let mut body = vec![Node::wrap(cards).wrap_gap(4.0, 8.0).fill_width()];
        if page.loading_more {
            body.push(
                Node::stack(vec![circular_progress(None, 28.0, 2.5, colors)])
                    .centre()
                    .fill_width()
                    .padding(16.0),
            );
        }
        body.push(Node::gap_box(0.0, 24.0));
        Node::scroll(body)
            .key("page-list")
            .scroll_bar(colors.on_surface.with_alpha(0.25))
            .padding_xy(16.0, 0.0)
            .fill_width()
    }
}
