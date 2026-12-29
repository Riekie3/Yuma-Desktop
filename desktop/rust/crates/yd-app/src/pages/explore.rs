// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/online/ExploreScreens.kt.

//! Explore (Moods & Genres), New Releases, Charts and Browse pages.

use yd_bridge::messages::{Card, Click, MoodValue, RowValue, Track};
use yd_ui::controls::{ButtonKind, button, circular_progress, filter_chip, navigation_title};
use yd_ui::icons::IconId;
use yd_ui::node::{Align, Length, Node, Role, TextSpec};
use yd_ui::theme::{Color, dimens, text};

use crate::pages::items::{
    ShelfHeader, TrackRowOptions, empty_list, item_card, page_button, page_buttons, page_failed,
    page_loading, shelf, song_shelf, track_row,
};
use crate::pages::{format_part, target_page};
use crate::shell::{Act, Page, Songs, State};
use crate::texts::Text;

/// Release type filter tab on the New Releases page (`ExploreScreens.kt::ReleaseTab`).
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum ReleaseTab {
    #[default]
    All,
    Albums,
    Singles,
    Eps,
}

impl ReleaseTab {
    const ALL: [Self; 4] = [Self::All, Self::Albums, Self::Singles, Self::Eps];

    fn label(self) -> Text {
        match self {
            Self::All => Text::FilterAll,
            Self::Albums => Text::Albums,
            Self::Singles => Text::Singles,
            Self::Eps => Text::Ep,
        }
    }

    fn wire_kind(self) -> Option<&'static str> {
        match self {
            Self::All => None,
            Self::Albums => Some("album"),
            Self::Singles => Some("single"),
            Self::Eps => Some("ep"),
        }
    }
}

fn card_tracks(cards: &[Card]) -> Vec<Track> {
    cards
        .iter()
        .filter_map(|card| match &card.click {
            Click::Play { track } => Some((**track).clone()),
            Click::Open { .. } => None,
        })
        .collect()
}

/// Builds the Explore page (`ExploreScreen`).
pub fn build_explore(state: &State, viewport_width: f32) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;

    // Quick links stay outside the page load state so they work even if moods fail or are loading.
    let top_buttons = Node::stack(vec![page_buttons(vec![
        page_button(
            texts.get(Text::NewReleases),
            IconId::NewRelease,
            Act::Go(Page::NewReleases),
            true,
            true,
            colors,
        ),
        page_button(texts.get(Text::Charts), IconId::TrendingUp, Act::Go(Page::Charts), true, true, colors),
    ])])
    .edges(24.0, 0.0, 24.0, 8.0)
    .fill_width();

    let body = match &state.explore {
        None => page_loading(colors),
        Some(page) if page.loading && page.value.is_none() => page_loading(colors),
        Some(page) if page.failed && page.value.is_none() => {
            page_failed(Act::PageRetry("explore".into()), state)
        }
        Some(page) => match &page.value {
            None => page_loading(colors),
            Some(explore) if explore.groups.iter().all(|g| g.moods.is_empty()) => {
                empty_list(IconId::MusicNote, texts.get(Text::DesktopEmptyPage), colors)
            }
            Some(explore) => {
                let inner_w = (viewport_width - 32.0).max(200.0);
                let cols = ((inner_w + 8.0) / 208.0).floor().max(1.0);
                let tile_w = ((inner_w - (cols - 1.0) * 8.0) / cols).max(160.0);

                let mut sections = Vec::new();
                for group in &explore.groups {
                    if group.moods.is_empty() {
                        continue;
                    }
                    let raw_title = format_part(&group.title, texts);
                    let title = if raw_title.trim().is_empty() {
                        texts.get(Text::MoodAndGenres).to_owned()
                    } else {
                        raw_title
                    };
                    sections.push(navigation_title(title, None, None, None, None, colors));
                    let tiles: Vec<Node<Act>> =
                        group.moods.iter().map(|mood| mood_button(mood, tile_w, state)).collect();
                    sections.push(Node::wrap(tiles).wrap_gap(8.0, 8.0).padding_xy(16.0, 0.0).fill_width());
                }
                sections.push(Node::gap_box(0.0, 24.0));
                Node::scroll(sections)
                    .key("page-list")
                    .scroll_bar(colors.on_surface.with_alpha(0.25))
                    .fill_width()
            }
        },
    };

    Node::column(vec![top_buttons, body.height(Length::Fill(1.0))]).fill_width().fill_height()
}

fn mood_button(mood: &MoodValue, width: f32, state: &State) -> Node<Act> {
    let colors = &state.colors;
    let stripe = Color::parse(&mood.color).unwrap_or(colors.primary);
    Node::row(vec![
        Node::stack(vec![]).width(Length::Fixed(6.0)).height(Length::Fill(1.0)).background(stripe),
        Node::text(TextSpec::new(mood.title.as_str(), text::TITLE_SMALL, colors.on_surface).lines(2))
            .padding_xy(12.0, 0.0)
            .width(Length::Fill(1.0)),
    ])
    .align_y(Align::Center)
    .size(width, 56.0)
    .background(colors.surface_container_high)
    .radius(12.0)
    .clip()
    .hover(colors.on_surface.with_alpha(0.08))
    .named(mood.title.as_str())
    .role(Role::Button)
    .on_click(Act::Go(target_page(&mood.target)))
    .press_scale(0.99)
}

/// Builds the New Releases page (`NewReleasesScreen`).
pub fn build_new_releases(state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let Some(page) = &state.new_releases else {
        return page_loading(colors);
    };
    if page.loading && page.value.is_none() {
        return page_loading(colors);
    }
    if page.failed && page.value.is_none() {
        return page_failed(Act::PageRetry("new_releases".into()), state);
    }
    let Some(releases) = &page.value else {
        return page_loading(colors);
    };
    if releases.albums.is_empty() {
        return empty_list(IconId::MusicNote, texts.get(Text::DesktopEmptyPage), colors);
    }

    let tabs: Vec<ReleaseTab> = ReleaseTab::ALL
        .into_iter()
        .filter(|tab| {
            tab.wire_kind()
                .is_none_or(|kind| releases.albums.iter().any(|r| r.kind.eq_ignore_ascii_case(kind)))
        })
        .collect();
    let chosen = if tabs.contains(&state.release_tab) { state.release_tab } else { ReleaseTab::All };
    let filtered: Vec<Card> = releases
        .albums
        .iter()
        .filter(|r| chosen.wire_kind().is_none_or(|kind| r.kind.eq_ignore_ascii_case(kind)))
        .map(|r| r.card.clone())
        .collect();

    let tab_row = Node::row(
        tabs.into_iter()
            .map(|tab| {
                filter_chip(
                    texts.get(tab.label()),
                    tab == chosen,
                    None,
                    false,
                    true,
                    Some(Act::SelectReleaseTab(tab)),
                    colors,
                )
            })
            .collect(),
    )
    .gap(8.0)
    .edges(24.0, 8.0, 16.0, 16.0)
    .fill_width();

    let cards: Vec<Node<Act>> = filtered
        .iter()
        .map(|card| item_card(card, &filtered, dimens::GRID_THUMBNAIL_HEIGHT, state))
        .collect();
    let grid = Node::scroll(vec![
        Node::wrap(cards).wrap_gap(4.0, 8.0).padding_xy(16.0, 0.0).fill_width(),
        Node::gap_box(0.0, 24.0),
    ])
    .key("page-list")
    .scroll_bar(colors.on_surface.with_alpha(0.25))
    .fill_width()
    .height(Length::Fill(1.0));

    Node::column(vec![tab_row, grid]).fill_width().fill_height()
}

/// Builds the Charts page (`ChartsScreen`).
pub fn build_charts(state: &State, viewport_width: f32) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let Some(page) = &state.charts else {
        return page_loading(colors);
    };
    if page.loading && page.value.is_none() {
        return page_loading(colors);
    }
    if page.failed && page.value.is_none() {
        return page_failed(Act::PageRetry("charts".into()), state);
    }
    let Some(charts) = &page.value else {
        return page_loading(colors);
    };
    if charts.rows.is_empty() {
        return empty_list(IconId::TrendingUp, texts.get(Text::DesktopEmptyPage), colors);
    }

    let mut sections: Vec<Node<Act>> = charts
        .rows
        .iter()
        .enumerate()
        .map(|(index, row)| build_row_section(&format!("charts-{index}"), row, viewport_width, state))
        .collect();
    if page.loading_more {
        sections.push(
            Node::stack(vec![circular_progress(None, 28.0, 2.5, colors)]).centre().fill_width().padding(16.0),
        );
    }
    sections.push(Node::gap_box(0.0, 24.0));
    Node::scroll(sections).key("page-list").scroll_bar(colors.on_surface.with_alpha(0.25)).fill_width()
}

pub fn browse_key(id: &str, params: Option<&str>) -> String {
    format!("browse:{id}|{}", params.unwrap_or_default())
}

/// Builds a Browse (mood/genre/"more") page (`BrowseScreen`).
pub fn build_browse(id: &str, params: Option<&str>, state: &State, viewport_width: f32) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let page_key = browse_key(id, params);
    let Some(page) = &state.browse else {
        return page_loading(colors);
    };
    if page.loading && page.value.is_none() {
        return page_loading(colors);
    }
    if page.failed && page.value.is_none() {
        return page_failed(Act::PageRetry(page_key), state);
    }
    let Some(browse) = &page.value else {
        return page_loading(colors);
    };
    if browse.rows.is_empty() {
        return empty_list(IconId::MusicNote, texts.get(Text::DesktopEmptyPage), colors);
    }
    if browse.rows.len() == 1 {
        let only = &browse.rows[0];
        if only.as_songs {
            let tracks = Songs::from(card_tracks(&only.items));
            let playing = state.track().map(|t| t.id.as_str());
            let mut rows = vec![
                Node::stack(vec![page_buttons(vec![
                    page_button(
                        texts.get(Text::PlayAll),
                        IconId::Play,
                        Act::PlayTracks { tracks: tracks.clone(), index: 0 },
                        true,
                        !tracks.is_empty(),
                        colors,
                    ),
                    page_button(
                        texts.get(Text::Shuffle),
                        IconId::Shuffle,
                        Act::ShufflePlayTracks(tracks.clone()),
                        false,
                        !tracks.is_empty(),
                        colors,
                    ),
                ])])
                .edges(0.0, 0.0, 0.0, 12.0)
                .fill_width(),
            ];
            for (index, track) in tracks.iter().enumerate() {
                rows.push(track_row(
                    track,
                    TrackRowOptions {
                        playing: playing == Some(track.id.as_str()),
                        on_click: Some(Act::PlayTracks { tracks: tracks.clone(), index }),
                        ..TrackRowOptions::default()
                    },
                    state,
                ));
            }
            rows.push(Node::gap_box(0.0, 24.0));
            return Node::scroll(rows)
                .key("page-list")
                .scroll_bar(colors.on_surface.with_alpha(0.25))
                .padding_xy(16.0, 0.0)
                .fill_width();
        }
        let cards: Vec<Node<Act>> = only
            .items
            .iter()
            .map(|card| item_card(card, &only.items, dimens::GRID_THUMBNAIL_HEIGHT, state))
            .collect();
        return Node::scroll(vec![
            Node::wrap(cards).wrap_gap(4.0, 8.0).padding_xy(16.0, 0.0).fill_width(),
            Node::gap_box(0.0, 24.0),
        ])
        .key("page-list")
        .scroll_bar(colors.on_surface.with_alpha(0.25))
        .fill_width();
    }

    let mut sections: Vec<Node<Act>> = browse
        .rows
        .iter()
        .enumerate()
        .map(|(index, row)| build_row_section(&format!("browse-{index}"), row, viewport_width, state))
        .collect();
    sections.push(Node::gap_box(0.0, 24.0));
    Node::scroll(sections).key("page-list").scroll_bar(colors.on_surface.with_alpha(0.25)).fill_width()
}

fn build_row_section(key: &str, row: &RowValue, viewport_width: f32, state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let title = format_part(&row.title, texts);
    let on_title_click = row.more.as_ref().map(|target| Act::Go(target_page(target)));
    if row.as_songs {
        let tracks = card_tracks(&row.items);
        let mut header = ShelfHeader::new(title);
        header.on_title_click = on_title_click;
        if !tracks.is_empty() {
            header.actions.push(button(
                ButtonKind::Text,
                texts.get(Text::PlayAll),
                None,
                true,
                Some(Act::PlayTracks { tracks: tracks.into(), index: 0 }),
                colors,
            ));
        }
        return song_shelf(key, header, &row.items, 4, viewport_width, state);
    }
    let card_w = dimens::GRID_THUMBNAIL_HEIGHT + 16.0;
    let mut header = ShelfHeader::new(title);
    header.on_title_click = on_title_click;
    header.show_scroll = (row.items.len() as f32 * card_w) > (viewport_width - 16.0);
    let cards: Vec<Node<Act>> = row
        .items
        .iter()
        .map(|card| item_card(card, &row.items, dimens::GRID_THUMBNAIL_HEIGHT, state))
        .collect();
    shelf(key, header, cards, state)
}
