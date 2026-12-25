// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from search/SearchScreen.kt.

//! The Search page: single-line search box with clear button, search history and live suggestions,
//! category filter tabs (songs, albums, artists, playlists), results list, loading/error/empty
//! states and pagination.

use std::collections::HashSet;
use std::rc::Rc;

use yd_bridge::messages::{PageValue, SearchValue};
use yd_ui::controls::{ButtonKind, IconButton, button, circular_progress, filter_chip};
use yd_ui::icons::IconId;
use yd_ui::node::{Align, Arrange, InputSpec, Kind, Length, Node, Role, TextSpec};
use yd_ui::theme::{Colors, text};

use crate::pages::items::{empty_list, result_row};
use crate::shell::{Act, Page, State};
use crate::texts::{Text, Texts};

/// Key of the search input box (`textbox.rs` + `focus_box`).
pub const SEARCH_BOX: &str = "search-box";

const TABS: [(&str, Text); 4] = [
    ("songs", Text::FilterSongs),
    ("albums", Text::FilterAlbums),
    ("artists", Text::FilterArtists),
    ("playlists", Text::FilterPlaylists),
];

/// Builds the full Search page content inside `PageArea`.
pub fn build_search(state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;

    let mut col = vec![search_box(state), Node::gap_box(0.0, 8.0)];
    let body = match &state.search {
        Some(page) if page.value.as_ref().is_some_and(|v| v.show_results) => results_view(page, state),
        Some(page) => suggestions_view(page.value.as_ref(), state),
        None => Node::stack(vec![]).fill_width(),
    };
    col.push(body.height(Length::Fill(1.0)));

    let _ = (colors, texts);
    Node::column(col).padding_xy(16.0, 0.0).fill_width().fill_height()
}

fn search_box(state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let mut spec = InputSpec::new(state.search_input.as_str(), colors);
    spec.revision = state.search_box_revision;
    spec.placeholder = Rc::from(texts.get(Text::SearchYtMusic));

    let mut trailing = Vec::new();
    if !state.search_input.is_empty() {
        trailing.push(
            IconButton::new(IconId::Close, texts.get(Text::Clear))
                .size(36.0)
                .on_click(Act::SearchClear)
                .build(colors),
        );
    }
    let mut input = Node::new(Kind::Input(spec))
        .key(SEARCH_BOX)
        .named(texts.get(Text::SearchYtMusic))
        .role(Role::TextInput)
        .width(Length::Fill(1.0));
    input.children = trailing;

    Node::row(vec![Node::icon(IconId::Search, 20.0, colors.text_secondary), input])
        .gap(10.0)
        .align_y(Align::Center)
        .max_width(640.0)
        .fill_width()
}

fn suggestions_view(value: Option<&SearchValue>, state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let Some(val) = value else {
        return Node::stack(vec![]).fill_width();
    };
    let show_recent = state.search_input.trim().is_empty() && val.input.trim().is_empty();
    let mut rows = Vec::new();

    if show_recent && !val.recent.is_empty() {
        rows.push(
            Node::row(vec![
                Node::text(TextSpec::new(
                    texts.get(Text::SearchHistory),
                    text::TITLE_SMALL,
                    colors.text_secondary,
                ))
                .width(Length::Fill(1.0)),
                button(
                    ButtonKind::Text,
                    texts.get(Text::ClearSearchHistory),
                    None,
                    true,
                    Some(Act::SearchForgetAll),
                    colors,
                ),
            ])
            .align_y(Align::Center)
            .edges(12.0, 0.0, 0.0, 0.0)
            .fill_width(),
        );
        for entry in &val.recent {
            rows.push(suggestion_row(
                entry,
                IconId::History,
                IconId::Close,
                texts.get(Text::DesktopRemove),
                Act::SearchForget(entry.clone()),
                Act::SearchSubmit(Some(entry.clone())),
                colors,
            ));
        }
    } else if !show_recent {
        let mut seen = HashSet::new();
        for suggestion in &val.suggestions {
            if seen.insert(suggestion.as_str()) {
                rows.push(suggestion_row(
                    suggestion,
                    IconId::Search,
                    IconId::ArrowTopLeft,
                    texts.get(Text::DesktopEditSearch),
                    Act::SearchFill(suggestion.clone()),
                    Act::SearchSubmit(Some(suggestion.clone())),
                    colors,
                ));
            }
        }
    }

    rows.push(Node::gap_box(0.0, 16.0));
    Node::scroll(rows).key("search-suggestions").max_width(640.0).fill_width().fill_height()
}

fn suggestion_row(
    label: &str,
    leading: IconId,
    action_icon: IconId,
    action_label: &str,
    on_action: Act,
    on_click: Act,
    colors: &Colors,
) -> Node<Act> {
    let action_btn = IconButton::new(action_icon, action_label).size(36.0).on_click(on_action).build(colors);
    Node::row(vec![
        Node::icon(leading, 20.0, colors.text_secondary),
        Node::gap_box(14.0, 0.0),
        Node::text(TextSpec::new(label, text::BODY_LARGE, colors.on_surface)).width(Length::Fill(1.0)),
        action_btn,
    ])
    .align_y(Align::Center)
    .edges(12.0, 0.0, 4.0, 0.0)
    .fill_width()
    .height(Length::Fixed(48.0))
    .radius(8.0)
    .hover(colors.on_surface.with_alpha(0.07))
    .named(label)
    .role(Role::ListItem)
    .on_click(on_click)
    .press_scale(1.0)
}

fn results_view(page: &PageValue<SearchValue>, state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let active_tab = page.value.as_ref().map_or("songs", |v| v.tab.as_str());

    let tabs_row = Node::row(
        TABS.iter()
            .map(|&(id, text_key)| {
                filter_chip(
                    texts.get(text_key),
                    active_tab.eq_ignore_ascii_case(id),
                    None,
                    false,
                    true,
                    Some(Act::SearchTab(id.to_owned())),
                    colors,
                )
            })
            .collect(),
    )
    .gap(8.0)
    .fill_width();

    let body = match &page.value {
        Some(val) if !val.items.is_empty() => result_list(page, val, state),
        _ if page.failed => search_error(texts, state, colors),
        _ if page.loading => {
            Node::stack(vec![circular_progress(None, 36.0, 3.0, colors)]).centre().fill_width().fill_height()
        }
        Some(val) if val.more_failed => search_error(texts, state, colors),
        _ => empty_list(IconId::SearchOff, texts.get(Text::NoResultsFound), colors),
    };

    Node::column(vec![tabs_row, Node::gap_box(0.0, 8.0), body.height(Length::Fill(1.0))])
        .fill_width()
        .fill_height()
}

fn result_list(page: &PageValue<SearchValue>, val: &SearchValue, state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let mut rows: Vec<Node<Act>> = val.items.iter().map(|card| result_row(card, &val.items, state)).collect();

    if page.loading_more {
        rows.push(
            Node::stack(vec![circular_progress(None, 28.0, 2.5, colors)]).centre().fill_width().padding(12.0),
        );
    } else if val.more_failed {
        rows.push(
            Node::row(vec![button(
                ButtonKind::Text,
                texts.get(Text::Retry),
                None,
                true,
                Some(Act::SearchRetry),
                colors,
            )])
            .arrange(Arrange::Center)
            .fill_width()
            .padding(12.0),
        );
    }
    rows.push(Node::gap_box(0.0, 16.0));
    Node::scroll(rows)
        .key("page-list")
        .scroll_bar(colors.on_surface.with_alpha(0.25))
        .edges(0.0, 0.0, 12.0, 0.0)
        .fill_width()
        .fill_height()
}

fn search_error(texts: &Texts, state: &State, colors: &Colors) -> Node<Act> {
    let mut parts = vec![
        Node::icon(IconId::Error, 48.0, colors.text_secondary),
        Node::text(
            TextSpec::new(texts.get(Text::DesktopSearchError), text::BODY_LARGE, colors.text_secondary)
                .centred()
                .lines(0),
        ),
        button(ButtonKind::Text, texts.get(Text::Retry), None, true, Some(Act::SearchRetry), colors),
    ];
    if state.marks.has_downloaded() {
        parts.push(
            Node::text(
                TextSpec::new(texts.get(Text::DesktopOfflineHint), text::BODY_MEDIUM, colors.text_secondary)
                    .centred()
                    .lines(0),
            )
            .fill_width(),
        );
        parts.push(button(
            ButtonKind::Filled,
            texts.get(Text::DownloadedSongs),
            None,
            true,
            Some(Act::Go(Page::DownloadedSongs)),
            colors,
        ));
    }
    Node::stack(vec![Node::column(parts).gap(12.0).align_x(Align::Center)])
        .centre()
        .fill_width()
        .fill_height()
}
