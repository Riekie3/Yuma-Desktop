// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/home/{HomeScreen,QuickPicksCards}.kt.

//! The Home page: mood filter chips, refresh button, Quick Picks (Carousel / Cards / List) with
//! roll animation, Speed Dial, Keep Listening, Account Playlists, Forgotten Favorites,
//! "Similar to …" shelves, general feed sections, shimmer loading, error retry and infinite scroll.

use std::rc::Rc;

use yd_bridge::messages::{Card, CardKind, Click, HomeValue, PageValue, RowValue, Track};
use yd_ui::controls::{
    ButtonKind, IconButton, YumaMood, button, chips_row, circular_progress, cover_box_with_icon, filter_chip,
    grid_item_placeholder, list_item_placeholder, navigation_title, shimmer_host, text_placeholder,
    yuma_empty_state,
};
use yd_ui::icons::IconId;
use yd_ui::node::{Align, Fill, Key, Length, Node, ROUND, Role, TextSpec};
use yd_ui::theme::{Color, Colors, dimens, text};

use crate::pages::items::{ShelfHeader, card_cover, empty_list, item_card, shelf, song_shelf};
use crate::pages::{format_part, target_page};
use crate::shell::{Act, Page, Songs, State};
use crate::texts::Text;

const SPEED_DIAL_WIDTH: f32 = 140.0;
const HERO_COVER: f32 = 280.0;
const CARD_COVER: f32 = 190.0;

/// How Home displays Quick Picks (`PreferenceKeys.kt::QuickPicksDisplayMode`).
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum QuickPicksMode {
    #[default]
    Hero,
    Card,
    List,
}

impl QuickPicksMode {
    pub fn from_setting(value: &str) -> Self {
        match value {
            "CARD" => Self::Card,
            "LIST" => Self::List,
            _ => Self::Hero,
        }
    }
}

/// State of the Carousel "Roll" animation (`QuickPicksCards.kt`).
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum RollState {
    #[default]
    Idle,
    Rolling {
        step: usize,
        start: usize,
        winner: usize,
    },
    Landed {
        winner: usize,
    },
}

impl RollState {
    pub const STEPS: usize = 14;
    pub const STEP_MS: u64 = 90;

    pub fn lit_index(self, len: usize) -> Option<usize> {
        if len == 0 {
            return None;
        }
        match self {
            Self::Idle => None,
            Self::Rolling { step, start, .. } => Some((start + step) % len),
            Self::Landed { winner } => (winner < len).then_some(winner),
        }
    }

    pub fn is_rolling(self) -> bool {
        matches!(self, Self::Rolling { .. })
    }
}

/// Builds the full Home page content inside `PageArea`.
pub fn build_home(state: &State, viewport_width: f32) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;

    let Some(home) = &state.home else {
        if state.speed_dial.is_empty() {
            return empty_list(IconId::MusicNote, texts.get(Text::DesktopHomeEmpty), colors);
        }
        return Node::scroll(vec![speed_dial_section(&state.speed_dial, state)])
            .key("page-list")
            .scroll_bar(colors.on_surface.with_alpha(0.25))
            .fill_width();
    };

    let mut sections: Vec<Node<Act>> = Vec::new();
    sections.push(top_row(home, state));

    if home.failed && !home.loading {
        sections.push(home_failed(state));
    }

    if let Some(value) = &home.value {
        let filtered = value.chips.iter().any(|chip| chip.selected);
        if !filtered {
            if !value.quick_picks.is_empty() {
                sections.push(quick_picks_section(&value.quick_picks, viewport_width, state));
            }
            if !state.speed_dial.is_empty() {
                sections.push(speed_dial_section(&state.speed_dial, state));
            }
            if !value.keep_listening.is_empty() {
                sections.push(card_shelf(
                    "keep-listening",
                    ShelfHeader::new(texts.get(Text::KeepListening)),
                    &value.keep_listening,
                    viewport_width,
                    state,
                ));
            }
            if !value.account_playlists.is_empty() {
                sections.push(card_shelf(
                    "account-playlists",
                    ShelfHeader::new(texts.get(Text::YourYoutubePlaylists)),
                    &value.account_playlists,
                    viewport_width,
                    state,
                ));
            }
            if !value.forgotten.is_empty() {
                sections.push(song_block_with_play_all(
                    "forgotten",
                    texts.get(Text::ForgottenFavorites),
                    None,
                    &value.forgotten,
                    viewport_width,
                    state,
                ));
            }
            for (index, row) in value.similar.iter().enumerate() {
                sections.push(similar_row(index, row, viewport_width, state));
            }
        }
        for (index, section) in value.sections.iter().enumerate() {
            sections.push(feed_section(index, section, viewport_width, state));
        }
    }

    if home.loading {
        sections.push(loading_rows(colors));
    } else if home.loading_more {
        sections.push(
            Node::stack(vec![circular_progress(None, 28.0, 2.5, colors)]).centre().fill_width().padding(16.0),
        );
    }

    sections.push(Node::gap_box(0.0, 24.0));
    Node::scroll(sections).key("page-list").scroll_bar(colors.on_surface.with_alpha(0.25)).fill_width()
}

fn top_row(home: &PageValue<HomeValue>, state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let chips: Vec<Node<Act>> = home
        .value
        .as_ref()
        .map(|val| {
            val.chips
                .iter()
                .map(|chip| {
                    filter_chip(
                        chip.title.as_str(),
                        chip.selected,
                        None,
                        true,
                        true,
                        Some(Act::HomeChip(chip.title.clone())),
                        colors,
                    )
                })
                .collect()
        })
        .unwrap_or_default();
    let chips_node =
        if chips.is_empty() { Node::hspacer() } else { chips_row(chips).width(Length::Fill(1.0)) };
    let refresh =
        IconButton::new(IconId::Sync, texts.get(Text::Refresh)).on_click(Act::HomeRefresh).build(colors);
    Node::row(vec![chips_node, Node::stack(vec![refresh]).edges(0.0, 0.0, 12.0, 0.0)])
        .align_y(Align::Center)
        .fill_width()
}

fn home_failed(state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let mut actions =
        vec![button(ButtonKind::Text, texts.get(Text::Retry), None, true, Some(Act::HomeRefresh), colors)];
    if state.marks.has_downloaded() {
        actions.push(Node::gap_box(0.0, 8.0));
        actions.push(
            Node::text(
                TextSpec::new(texts.get(Text::DesktopOfflineHint), text::BODY_MEDIUM, colors.text_secondary)
                    .centred()
                    .lines(0),
            )
            .fill_width(),
        );
        actions.push(Node::gap_box(0.0, 8.0));
        actions.push(button(
            ButtonKind::Filled,
            texts.get(Text::DownloadedSongs),
            None,
            true,
            Some(Act::Go(Page::DownloadedSongs)),
            colors,
        ));
    }
    yuma_empty_state(
        texts.get(Text::DesktopLoadFailed),
        YumaMood::Stress,
        Some(Rc::from(texts.get(Text::DesktopLoadFailedHint))),
        Some(Node::column(actions).align_x(Align::Center)),
        colors,
    )
}

fn tracks_from_cards(cards: &[Card]) -> Vec<Track> {
    cards
        .iter()
        .filter_map(|card| match &card.click {
            Click::Play { track } => Some((**track).clone()),
            Click::Open { .. } => None,
        })
        .collect()
}

fn play_all_button(tracks: Songs, state: &State) -> Node<Act> {
    button(
        ButtonKind::Text,
        state.texts.get(Text::PlayAll),
        None,
        !tracks.is_empty(),
        Some(Act::PlayTracks { tracks, index: 0 }),
        &state.colors,
    )
}

fn quick_picks_section(cards: &[Card], viewport_width: f32, state: &State) -> Node<Act> {
    let texts = &state.texts;
    let mode = state.quick_picks_mode;
    if mode == QuickPicksMode::List {
        return song_block_with_play_all(
            "quick-picks",
            texts.get(Text::QuickPicks),
            None,
            cards,
            viewport_width,
            state,
        );
    }

    let hero = mode == QuickPicksMode::Hero;
    let cover_size = if hero { HERO_COVER } else { CARD_COVER };
    let tracks = Songs::from(tracks_from_cards(cards));
    let lit = state.roll.lit_index(tracks.len());
    let now_playing = state.track().map(|t| t.id.as_str());

    let mut header = ShelfHeader::new(texts.get(Text::QuickPicks));
    header.show_scroll = (tracks.len() as f32 * (cover_size + 12.0)) > (viewport_width - 16.0);
    if hero {
        header.actions.push(roll_controls(state.roll, lit.and_then(|i| tracks.get(i)), state));
    } else if !tracks.is_empty() {
        header.actions.push(play_all_button(tracks.clone(), state));
    }

    let items: Vec<Node<Act>> = tracks
        .iter()
        .enumerate()
        .map(|(index, track)| {
            quick_pick_card(
                track,
                cover_size,
                lit == Some(index) && state.roll != RollState::Idle,
                now_playing == Some(track.id.as_str()),
                Act::PlayTracks { tracks: tracks.clone(), index },
                &state.colors,
            )
        })
        .collect();
    shelf("quick-picks", header, items, state)
}

fn roll_controls(roll: RollState, pick: Option<&Track>, state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let mut parts = Vec::with_capacity(2);
    if matches!(roll, RollState::Landed { .. })
        && let Some(track) = pick
    {
        let label = format!("{}: {}", texts.get(Text::QuickPicksHeroRollResult), track.title);
        parts.push(
            Node::text(TextSpec::new(label, text::BODY_SMALL, colors.on_surface)).edges(0.0, 0.0, 4.0, 0.0),
        );
    }
    let btn_label = match roll {
        RollState::Idle => texts.get(Text::QuickPicksHeroRollAction),
        RollState::Rolling { .. } => texts.get(Text::QuickPicksHeroRolling),
        RollState::Landed { .. } => texts.get(Text::QuickPicksHeroRollAgain),
    };
    parts.push(button(
        ButtonKind::Tonal,
        btn_label,
        None,
        !roll.is_rolling(),
        Some(Act::QuickPicksRoll),
        colors,
    ));
    Node::row(parts).gap(12.0).align_y(Align::Center)
}

/// One cover card in Quick Picks Carousel/Cards (`QuickPicksCards.kt::QuickPickCard`).
fn quick_pick_card(
    track: &Track,
    size: f32,
    lit: bool,
    playing: bool,
    on_click: Act,
    colors: &Colors,
) -> Node<Act> {
    let (border_w, border_color) = if lit {
        (3.0, colors.primary)
    } else if playing {
        (2.0, colors.primary.with_alpha(0.7))
    } else {
        (1.0, colors.outline_variant.with_alpha(0.72))
    };
    let black = Color::argb(0xFF00_0000);
    let scrim: Rc<[(f32, Color)]> = Rc::from([
        (0.0, black.with_alpha(0.0)),
        (0.5, black.with_alpha(0.08)),
        (1.0, black.with_alpha(0.84)),
    ]);
    let white = Color::argb(0xFFFF_FFFF);

    let mut layers = Vec::with_capacity(3);
    if let Some(url) = track.thumbnail_url.as_deref().filter(|u| !u.trim().is_empty()) {
        layers.push(cover_box_with_icon(Some(Rc::from(url)), size, 20.0, IconId::MusicNote, colors));
    }
    layers.push(Node::stack(vec![]).fill_width().fill_height().background(Fill::Vertical(scrim)));
    layers.push(
        Node::column(vec![
            Node::text(TextSpec::new(track.title.as_str(), text::TITLE_MEDIUM, white).weight(600).lines(2))
                .fill_width(),
            Node::text(TextSpec::new(track.artists.as_str(), text::BODY_SMALL, white.with_alpha(0.8)))
                .fill_width(),
        ])
        .gap(2.0)
        .padding(14.0)
        .fill_width()
        .self_align(Align::Start, Align::End),
    );

    let card = Node::stack(layers)
        .size(size, size)
        .background(colors.surface_variant)
        .radius(20.0)
        .clip()
        .border(border_w, border_color)
        .named(track.title.as_str())
        .role(Role::Button)
        .on_click(on_click)
        .on_menu(Act::OpenMenu(crate::pages::menus::MenuTarget::Song {
            track: Box::new(track.clone()),
            extra: Vec::new(),
        }));
    Node::stack(vec![card]).padding_xy(6.0, 4.0)
}

fn song_block_with_play_all(
    key: &str,
    title: &str,
    on_title_click: Option<Act>,
    cards: &[Card],
    viewport_width: f32,
    state: &State,
) -> Node<Act> {
    let tracks = tracks_from_cards(cards);
    let mut header = ShelfHeader::new(title);
    header.on_title_click = on_title_click;
    if !tracks.is_empty() {
        header.actions.push(play_all_button(tracks.into(), state));
    }
    song_shelf(key, header, cards, 4, viewport_width, state)
}

fn card_shelf(
    key: &str,
    mut header: ShelfHeader,
    cards: &[Card],
    viewport_width: f32,
    state: &State,
) -> Node<Act> {
    let card_w = dimens::GRID_THUMBNAIL_HEIGHT + 16.0;
    header.show_scroll = (cards.len() as f32 * card_w) > (viewport_width - 16.0);
    let nodes: Vec<Node<Act>> =
        cards.iter().map(|card| item_card(card, cards, dimens::GRID_THUMBNAIL_HEIGHT, state)).collect();
    shelf(key, header, nodes, state)
}

fn similar_row(index: usize, row: &RowValue, viewport_width: f32, state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let title = format_part(&row.title, texts);
    let kind = if row.round { CardKind::Artist } else { CardKind::Song };
    let thumb = card_cover(kind, row.picture.as_deref(), 44.0, if row.round { ROUND } else { 8.0 }, colors);
    let mut header = ShelfHeader::new(title);
    header.label = Some(Rc::from(texts.get(Text::SimilarTo)));
    header.thumbnail = Some(thumb);
    card_shelf(&format!("similar-{index}"), header, &row.items, viewport_width, state)
}

fn feed_section(index: usize, row: &RowValue, viewport_width: f32, state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let title = format_part(&row.title, texts);
    let on_title_click = row.more.as_ref().map(|target| Act::Go(target_page(target)));
    if row.as_songs {
        return song_block_with_play_all(
            &format!("section-{index}"),
            &title,
            on_title_click,
            &row.items,
            viewport_width,
            state,
        );
    }
    let mut header = ShelfHeader::new(title);
    header.label = row.label.as_deref().map(Rc::from);
    header.on_title_click = on_title_click;
    if let Some(url) = row.picture.as_deref().filter(|u| !u.trim().is_empty()) {
        header.thumbnail = Some(card_cover(CardKind::Artist, Some(url), 44.0, ROUND, colors));
    }
    card_shelf(&format!("section-{index}"), header, &row.items, viewport_width, state)
}

fn speed_dial_section(cards: &[Card], state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let tiles: Vec<Node<Act>> =
        cards.iter().map(|card| item_card(card, cards, SPEED_DIAL_WIDTH, state)).collect();
    Node::column(vec![
        navigation_title(texts.get(Text::SpeedDial), None, None, None, None, colors),
        Node::wrap(tiles).wrap_gap(4.0, 4.0).padding_xy(8.0, 0.0).fill_width(),
    ])
    .fill_width()
}

fn loading_rows(colors: &Colors) -> Node<Act> {
    let mut rows = Vec::with_capacity(5);
    for _ in 0..2 {
        rows.push(
            Node::stack(vec![text_placeholder(20.0, 1.0, colors).width(Length::Fixed(220.0))])
                .padding_xy(16.0, 12.0)
                .fill_width(),
        );
        let cards = (0..6).map(|_| grid_item_placeholder(colors)).collect();
        rows.push(Node::row(cards).padding_xy(8.0, 0.0).fill_width());
    }
    rows.push(list_item_placeholder(colors));
    shimmer_host(rows).fill_width()
}

/// Key of the Quick Picks horizontal shelf, for scrolling to the rolled winner.
pub fn quick_picks_shelf_key() -> Key {
    Key::from("shelf:quick-picks".to_owned())
}
