// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/items/{ItemCards,PageParts,Shelves}.kt, search/ResultRow.kt,
// and ui/library/{TrackRow,SongControls,DownloadControls,Dialogs}.kt.

//! Reusable page items: song rows, search result rows, grid cards, horizontal shelves,
//! download & like/dislike controls, page headers, action buttons and loading/error/empty states.

use std::rc::Rc;

use yd_bridge::messages::{Card, CardKind, Click, Track};
use yd_ui::controls::{
    ButtonKind, GridItem, IconButton, YumaMood, button, circular_progress, cover_box_with_icon,
    explicit_badge, list_item_placeholder, navigation_title, shimmer_host, text_placeholder,
    yuma_empty_state,
};
use yd_ui::icons::IconId;
use yd_ui::node::{Align, Arrange, Key, Length, Node, ROUND, Role, TextSpec};
use yd_ui::theme::{Colors, dimens, text};

use crate::pages::menus::CardTarget;
use crate::pages::menus::{ExtraMenuAction, MenuTarget};
use crate::pages::{
    DownloadMark, MarksStore, card_open_page, format_duration, format_line, play_list_from_cards,
};
use crate::shell::{Act, Page, State};
use crate::texts::{Text, Texts};

/// Height of one song in a [`TrackRow`] (`TrackRow.kt`).
pub const TRACK_ROW_HEIGHT: f32 = 56.0;
/// Height of one search [`ResultRow`] (`ResultRow.kt`).
pub const RESULT_ROW_HEIGHT: f32 = 64.0;
/// Height of one song row inside a [`song_shelf`] (`Shelves.kt`).
pub const SONG_SHELF_ROW_HEIGHT: f32 = 60.0;

/// Placeholder icon for a card kind (`ItemCards.kt`, `ResultRow.kt`).
pub fn card_placeholder(kind: CardKind) -> IconId {
    match kind {
        CardKind::Song => IconId::MusicNote,
        CardKind::Album => IconId::Album,
        CardKind::Artist => IconId::Artist,
        CardKind::Playlist => IconId::QueueMusic,
    }
}

/// Cover box matching `Cover.kt` / `ResultRow.kt`: circular for artists, rounded square otherwise.
pub fn card_cover(kind: CardKind, url: Option<&str>, size: f32, radius: f32, colors: &Colors) -> Node<Act> {
    let corner = if kind == CardKind::Artist { ROUND } else { radius };
    cover_box_with_icon(url.map(Rc::from), size, corner, card_placeholder(kind), colors)
}

/// Accessible label for a [`DownloadMark`] (`DownloadControls.kt`).
pub fn download_mark_label(mark: DownloadMark, texts: &Texts) -> String {
    match mark {
        DownloadMark::Done => texts.get(Text::DesktopDownloaded).to_owned(),
        DownloadMark::Waiting => texts.get(Text::DesktopDownloadWaiting).to_owned(),
        DownloadMark::Running(percent) => {
            let value = percent.unwrap_or(0);
            texts.format(Text::DesktopDownloadRunning, &[&value])
        }
        DownloadMark::Paused => texts.get(Text::DesktopDownloadPaused).to_owned(),
        DownloadMark::Failed => texts.get(Text::DesktopDownloadFailed).to_owned(),
    }
}

/// The picture of a download mark: a ring that fills while running, or status icon.
pub fn mark_icon(mark: DownloadMark, size: f32, texts: &Texts, colors: &Colors) -> Node<Act> {
    let label = download_mark_label(mark, texts);
    if let DownloadMark::Running(percent) = mark {
        let value = percent.map(|p| (p as f32) / 100.0);
        let ring = circular_progress(value, size - 2.0, 2.0, colors);
        return Node::stack(vec![ring]).centre().size(size, size).named(label);
    }
    let (icon, tint) = match mark {
        DownloadMark::Done => (IconId::Offline, colors.primary),
        DownloadMark::Paused => (IconId::Pause, colors.text_secondary.with_alpha(0.6)),
        DownloadMark::Failed => (IconId::Error, colors.error),
        DownloadMark::Waiting | DownloadMark::Running(_) => {
            (IconId::Download, colors.text_secondary.with_alpha(0.6))
        }
    };
    Node::icon(icon, size, tint).named(label)
}

/// The small mark on a song row; returns `None` when the song has no download state.
pub fn download_badge(
    song_id: &str,
    marks: &MarksStore,
    texts: &Texts,
    colors: &Colors,
) -> Option<Node<Act>> {
    let mark = marks.download_mark(song_id)?;
    Some(Node::stack(vec![mark_icon(mark, 16.0, texts, colors)]).centre().size(24.0, 24.0))
}

/// Heart button of a song (`SongControls.kt::LikeButton`).
/// When `always_show` is false and the song is not liked, the button stays hidden until the row
/// is hovered or focused, while keeping its 36x36 space so rows never jump.
pub fn like_button(
    track: &Track,
    liked: bool,
    always_show: bool,
    texts: &Texts,
    colors: &Colors,
) -> Node<Act> {
    let (icon, tint, label) = if liked {
        (IconId::Favorite, colors.primary, texts.get(Text::ActionRemoveLike))
    } else {
        (IconId::FavoriteBorder, colors.text_secondary, texts.get(Text::ActionLike))
    };
    let mut btn = Node::stack(vec![Node::icon(icon, 18.0, tint)])
        .centre()
        .size(36.0, 36.0)
        .radius(ROUND)
        .hover(colors.on_surface.with_alpha(0.08))
        .named(label)
        .role(Role::Button)
        .selected(liked)
        .on_click(Act::ToggleLike(Box::new(track.clone())));
    if !liked && !always_show {
        btn = btn.show_on_hover();
    }
    btn
}

/// Thumb-down button of a song (`SongControls.kt::DislikeButton`).
pub fn dislike_button(track: &Track, disliked: bool, texts: &Texts, colors: &Colors) -> Node<Act> {
    let (icon, tint, label) = if disliked {
        (IconId::ThumbDown, colors.primary, texts.get(Text::RemoveDislike))
    } else {
        (IconId::ThumbDownBorder, colors.text_secondary, texts.get(Text::Dislike))
    };
    Node::stack(vec![Node::icon(icon, 18.0, tint)])
        .centre()
        .size(36.0, 36.0)
        .radius(ROUND)
        .hover(colors.on_surface.with_alpha(0.08))
        .named(label)
        .role(Role::Button)
        .selected(disliked)
        .on_click(Act::ToggleDislike(Box::new(track.clone())))
}

/// Download / remove / retry button of a song (`DownloadControls.kt::DownloadButton`).
pub fn download_button(
    track: &Track,
    mark: Option<DownloadMark>,
    texts: &Texts,
    colors: &Colors,
) -> Node<Act> {
    let (child, label, act) = match mark {
        None => (
            Node::icon(IconId::Download, 18.0, colors.text_secondary),
            texts.get(Text::ActionDownload).to_owned(),
            Act::DownloadTracks(vec![track.clone()]),
        ),
        Some(DownloadMark::Failed) => (
            mark_icon(DownloadMark::Failed, 18.0, texts, colors),
            download_mark_label(DownloadMark::Failed, texts),
            Act::DownloadResume(vec![track.id.clone()]),
        ),
        Some(other) => (
            mark_icon(other, 18.0, texts, colors),
            download_mark_label(other, texts),
            Act::DownloadRemove(vec![track.id.clone()]),
        ),
    };
    Node::stack(vec![child])
        .centre()
        .size(36.0, 36.0)
        .radius(ROUND)
        .hover(colors.on_surface.with_alpha(0.08))
        .named(label)
        .role(Role::Button)
        .on_click(act)
}

/// Options for [`track_row`] (`TrackRow.kt`).
pub struct TrackRowOptions {
    pub playing: bool,
    pub artwork: bool,
    pub leading: Option<Node<Act>>,
    pub trailing: Option<Node<Act>>,
    pub on_click: Option<Act>,
    pub extra_menu: Vec<ExtraMenuAction>,
}

impl Default for TrackRowOptions {
    fn default() -> Self {
        Self {
            playing: false,
            artwork: true,
            leading: None,
            trailing: None,
            on_click: None,
            extra_menu: Vec::new(),
        }
    }
}

/// A page of songs under a head: one list that builds only the rows near what is seen, so that
/// thousands of songs cost no more than twenty. `tail` stands after the last song.
pub fn song_page(
    head: Node<Act>,
    count: usize,
    song_key: impl Fn(usize) -> Key + 'static,
    song: impl Fn(usize) -> Node<Act> + 'static,
    tail: Vec<Node<Act>>,
    state: &State,
) -> Node<Act> {
    let total = 1 + count + tail.len();
    let part = |at: usize| if at == 0 { "page-head".to_owned() } else { format!("page-tail-{at}") };
    Node::list(
        total,
        TRACK_ROW_HEIGHT,
        move |at| if (1..=count).contains(&at) { song_key(at - 1) } else { Key::from(part(at)) },
        move |at| match at {
            0 => head.clone(),
            at if at <= count => song(at - 1),
            at => tail[at - count - 1].clone(),
        },
    )
    .measured(move |at| at == 0 || at > count)
    .key("page-list")
    .scroll_bar(state.colors.on_surface.with_alpha(0.25))
    .fill_width()
}

/// What the song rows of a long list need to be built later.
pub fn row_state(state: &State) -> State {
    State {
        marks: state.marks.clone(),
        library_prefs: state.library_prefs.clone(),
        pinned: state.pinned.clone(),
        ..State::new(state.texts.clone(), state.colors)
    }
}

/// The key of a song's row: its place as well, for a song can stand twice in a list.
pub fn song_key(tracks: &[Track], at: usize) -> Key {
    Key::from(format!("{at}-{}", tracks[at].id))
}

/// A saved or album/playlist song row (`TrackRow.kt`).
pub fn track_row(track: &Track, opts: TrackRowOptions, state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let secondary = colors.text_secondary;
    let liked = state.marks.is_liked(&track.id);

    let mut parts = Vec::with_capacity(8);
    if let Some(leading) = opts.leading {
        parts.push(leading);
    }
    if opts.artwork {
        parts.push(card_cover(CardKind::Song, track.thumbnail_url.as_deref(), 40.0, 6.0, colors));
        parts.push(Node::gap_box(12.0, 0.0));
    }

    let subtitle = [&track.artists, track.album_name.as_deref().unwrap_or_default()]
        .into_iter()
        .filter(|part| !part.trim().is_empty())
        .collect::<Vec<_>>()
        .join(" • ");
    let mut sub_parts = Vec::with_capacity(2);
    if track.explicit {
        sub_parts.push(explicit_badge(colors));
    }
    sub_parts.push(Node::text(TextSpec::new(subtitle, text::BODY_SMALL, secondary)).width(Length::Fill(1.0)));

    let title_color = if opts.playing { colors.primary } else { colors.on_surface };
    parts.push(
        Node::column(vec![
            Node::text(TextSpec::new(track.title.as_str(), text::BODY_MEDIUM, title_color)).fill_width(),
            Node::row(sub_parts).gap(4.0).align_y(Align::Center).fill_width(),
        ])
        .width(Length::Fill(1.0)),
    );

    if let Some(trailing) = opts.trailing {
        parts.push(trailing);
    }
    parts.push(Node::gap_box(8.0, 0.0));
    if let Some(badge) = download_badge(&track.id, &state.marks, texts, colors) {
        parts.push(badge);
    }
    parts.push(like_button(track, liked, false, texts, colors));

    let dur = track.duration_seconds.map(format_duration).unwrap_or_default();
    parts.push(
        Node::text(TextSpec::new(dur, text::LABEL_SMALL, secondary))
            .width(Length::Fixed(44.0))
            .edges(8.0, 0.0, 0.0, 0.0),
    );

    let mut row = Node::row(parts)
        .align_y(Align::Center)
        .fill_width()
        .height(Length::Fixed(TRACK_ROW_HEIGHT))
        .padding_xy(8.0, 0.0)
        .radius(8.0)
        .clip()
        .hover(colors.on_surface.with_alpha(0.07))
        .named(track.title.as_str())
        .role(Role::ListItem)
        .selected(opts.playing)
        .on_menu(Act::OpenMenu(MenuTarget::Song { track: Box::new(track.clone()), extra: opts.extra_menu }));
    if let Some(act) = opts.on_click {
        row = row.on_click(act).press_scale(1.0);
    }
    row
}

/// Click action for a [`Card`]: plays songs (with `siblings`) or opens a page.
pub fn card_click_action(card: &Card, siblings: &[Card]) -> Option<Act> {
    match &card.click {
        Click::Play { track } => {
            let (tracks, index) = if siblings.is_empty() {
                (vec![(**track).clone()], 0)
            } else {
                play_list_from_cards(siblings, &track.id)
            };
            Some(Act::PlayTracks { tracks: tracks.into(), index })
        }
        Click::Open { .. } => card_open_page(card).map(Act::Go),
    }
}

/// Right-click menu target for a [`Card`].
pub fn card_menu_target(card: &Card) -> MenuTarget {
    match &card.click {
        Click::Play { track } => MenuTarget::Song { track: track.clone(), extra: Vec::new() },
        Click::Open { page, id } => MenuTarget::Card(CardTarget {
            page: *page,
            id: id.clone(),
            title: card.title.clone(),
            picture: card.picture.clone(),
            saved: card.saved,
            artists: card.artists.clone(),
            editable: card.editable,
            link: card.link.clone(),
        }),
    }
}

/// One search or shelf song result row (`ResultRow.kt`).
pub fn result_row(card: &Card, siblings: &[Card], state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let secondary = colors.text_secondary;
    let track = match &card.click {
        Click::Play { track } => Some(track.as_ref()),
        Click::Open { .. } => None,
    };
    let playing = track.is_some_and(|t| state.track().is_some_and(|now| now.id == t.id));
    let title_color = if playing { colors.primary } else { colors.on_surface };

    let mut sub_parts = Vec::with_capacity(2);
    if card.explicit {
        sub_parts.push(explicit_badge(colors));
    }
    let subtitle = format_line(&card.line, texts);
    sub_parts.push(Node::text(TextSpec::new(subtitle, text::BODY_SMALL, secondary)).width(Length::Fill(1.0)));

    let mut parts = vec![
        card_cover(card.kind, card.picture.as_deref(), 48.0, 4.0, colors),
        Node::gap_box(14.0, 0.0),
        Node::column(vec![
            Node::text(TextSpec::new(card.title.as_str(), text::BODY_LARGE, title_color)).fill_width(),
            Node::row(sub_parts).gap(4.0).align_y(Align::Center).fill_width(),
        ])
        .width(Length::Fill(1.0)),
    ];

    if let Some(track) = track {
        parts.push(Node::gap_box(8.0, 0.0));
        let liked = state.marks.is_liked(&track.id) || card.liked;
        if let Some(badge) = download_badge(&track.id, &state.marks, texts, colors) {
            parts.push(badge);
        } else if card.downloaded {
            parts.push(
                Node::stack(vec![mark_icon(DownloadMark::Done, 16.0, texts, colors)])
                    .centre()
                    .size(24.0, 24.0),
            );
        }
        parts.push(like_button(track, liked, false, texts, colors));
        if let Some(seconds) = track.duration_seconds {
            parts.push(Node::gap_box(16.0, 0.0));
            parts.push(Node::text(TextSpec::new(format_duration(seconds), text::BODY_SMALL, secondary)));
        }
    }

    let mut row = Node::row(parts)
        .align_y(Align::Center)
        .fill_width()
        .height(Length::Fixed(RESULT_ROW_HEIGHT))
        .padding_xy(8.0, 0.0)
        .radius(8.0)
        .clip()
        .hover(colors.on_surface.with_alpha(0.07))
        .named(card.title.as_str())
        .role(Role::ListItem)
        .selected(playing)
        .on_menu(Act::OpenMenu(card_menu_target(card)));
    if let Some(act) = card_click_action(card, siblings) {
        row = row.on_click(act).press_scale(1.0);
    }
    row
}

/// Grid card (`ItemCards.kt::YtItemCard` / `LocalItemCard`).
pub fn item_card(card: &Card, siblings: &[Card], width: f32, state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let subtitle = format_line(&card.line, texts);
    let thumb =
        card_cover(card.kind, card.picture.as_deref(), width, dimens::GRID_THUMBNAIL_CORNER_RADIUS, colors);
    let click = card_click_action(card, siblings);
    let mut item = GridItem::new(card.title.as_str(), thumb)
        .width(width)
        .subtitle(subtitle)
        .on_menu(Act::OpenMenu(card_menu_target(card)));
    if card.explicit {
        item = item.badges(vec![explicit_badge(colors)]);
    }
    if let Some(act) = click {
        if card.kind == CardKind::Song {
            item = item.on_play(act.clone(), texts.get(Text::Play));
        }
        item = item.on_click(act);
    }
    item.build(colors)
}

/// Options for [`shelf`] / [`song_shelf`] headers (`Shelves.kt`).
pub struct ShelfHeader {
    pub title: Rc<str>,
    pub label: Option<Rc<str>>,
    pub subtitle: Option<Rc<str>>,
    pub thumbnail: Option<Node<Act>>,
    pub on_title_click: Option<Act>,
    pub actions: Vec<Node<Act>>,
    pub show_scroll: bool,
}

impl ShelfHeader {
    pub fn new(title: impl Into<Rc<str>>) -> Self {
        Self {
            title: title.into(),
            label: None,
            subtitle: None,
            thumbnail: None,
            on_title_click: None,
            actions: Vec::new(),
            show_scroll: true,
        }
    }
}

fn shelf_header_row(key: &str, header: ShelfHeader, state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let title = navigation_title(
        header.title,
        header.label,
        header.subtitle,
        header.thumbnail,
        header.on_title_click,
        colors,
    )
    .width(Length::Fill(1.0));
    let mut row = vec![title];
    row.extend(header.actions);
    if header.show_scroll {
        let (can_back, can_forward) = state.shelf_scroll.get(key).copied().unwrap_or((false, true));
        if can_back || can_forward {
            row.push(
                IconButton::new(IconId::ArrowBack, texts.get(Text::DesktopScrollLeft))
                    .size(36.0)
                    .enabled(can_back)
                    .on_click(Act::ScrollShelf { key: key.to_owned(), fraction: -0.8 })
                    .build(colors),
            );
            row.push(
                IconButton::new(IconId::ArrowForward, texts.get(Text::DesktopScrollRight))
                    .size(36.0)
                    .enabled(can_forward)
                    .on_click(Act::ScrollShelf { key: key.to_owned(), fraction: 0.8 })
                    .build(colors),
            );
        }
    }
    row.push(Node::gap_box(8.0, 0.0));
    Node::row(row).align_y(Align::Center).fill_width()
}

/// Walks the placed page tree and records `(can_scroll_back, can_scroll_forward)` for every
/// horizontal shelf scroll node. Returns `true` when any shelf's arrow state changed.
pub fn sync_shelf_scroll(host: &yd_ui::area::Host<Act>, state: &mut State) -> bool {
    fn walk(
        node: &Node<Act>,
        placed: &yd_ui::layout::Placed,
        out: &mut std::collections::HashMap<String, (bool, bool)>,
    ) {
        if let Some(scrolled) = placed.scroll
            && scrolled.horizontal
            && let Some(Key::Text(k)) = &node.key
            && (k.starts_with("shelf:") || k.starts_with("song-shelf:"))
        {
            let can_back = scrolled.offset > 0.5;
            let can_forward = scrolled.offset + scrolled.viewport < scrolled.content - 0.5;
            out.insert(k.to_string(), (can_back, can_forward));
        }
        for (child, child_placed) in node.children.iter().zip(&placed.children) {
            walk(child, child_placed, out);
        }
    }

    let (Some(tree), Some(placed)) = (host.tree(), host.placed()) else {
        return false;
    };
    let mut found = std::collections::HashMap::new();
    walk(tree, placed, &mut found);
    let mut changed = false;
    for (k, v) in found {
        if state.shelf_scroll.get(&k).copied() != Some(v) {
            state.shelf_scroll.insert(k, v);
            changed = true;
        }
    }
    changed
}

/// Titled horizontal shelf of cards (`Shelves.kt::Shelf`).
pub fn shelf(key: &str, header: ShelfHeader, cards: Vec<Node<Act>>, state: &State) -> Node<Act> {
    let scroll_key = format!("shelf:{key}");
    let head = shelf_header_row(&scroll_key, header, state);
    let strip = Node::scroll_row(cards).key(Key::from(scroll_key)).padding_xy(8.0, 0.0).fill_width();
    Node::column(vec![head, strip]).fill_width()
}

/// Titled horizontal block of songs in columns of up to `rows` (default 4), matching `SongShelf`.
pub fn song_shelf(
    key: &str,
    header: ShelfHeader,
    cards: &[Card],
    rows: usize,
    viewport_width: f32,
    state: &State,
) -> Node<Act> {
    let scroll_key = format!("song-shelf:{key}");
    let shown_rows = cards.len().clamp(1, rows.max(1));
    let available = (viewport_width - 16.0).max(340.0);
    let cols_fit = ((available / 340.0).floor() as usize).max(1);
    let column_width = if cards.len() <= shown_rows * cols_fit {
        (available / cols_fit as f32 - 16.0).max(260.0)
    } else {
        (available / cols_fit as f32 - 40.0).max(260.0)
    };
    let show_scroll = cards.len() > shown_rows * cols_fit;
    let mut header = header;
    header.show_scroll = show_scroll;
    let head = shelf_header_row(&scroll_key, header, state);

    let mut columns = Vec::new();
    for chunk in cards.chunks(shown_rows) {
        let mut col_rows = Vec::with_capacity(chunk.len());
        for card in chunk {
            let row = song_shelf_row(card, cards, state);
            col_rows.push(row);
        }
        columns.push(Node::column(col_rows).width(Length::Fixed(column_width)));
    }
    let strip = Node::scroll_row(columns)
        .key(Key::from(scroll_key))
        .gap(8.0)
        .padding_xy(8.0, 0.0)
        .fill_width()
        .height(Length::Fixed(SONG_SHELF_ROW_HEIGHT * shown_rows as f32));
    Node::column(vec![head, strip]).fill_width()
}

/// Compact 60dp song row used inside `SongShelf` (`HomeScreen.kt::ShelfSong`).
fn song_shelf_row(card: &Card, siblings: &[Card], state: &State) -> Node<Act> {
    if let Click::Play { track } = &card.click {
        let playing = state.track().is_some_and(|now| now.id == track.id);
        let row = track_row(
            track,
            TrackRowOptions {
                playing,
                on_click: card_click_action(card, siblings),
                ..TrackRowOptions::default()
            },
            state,
        );
        return Node::stack(vec![row])
            .align_y(Align::Center)
            .fill_width()
            .height(Length::Fixed(SONG_SHELF_ROW_HEIGHT));
    }
    result_row(card, siblings, state)
}

/// Shimmer placeholder while an online page is loading (`PageParts.kt::PageLoading`).
pub fn page_loading(colors: &Colors) -> Node<Act> {
    let mut rows = Vec::with_capacity(9);
    rows.push(
        Node::stack(vec![text_placeholder(28.0, 1.0, colors).width(Length::Fixed(280.0))])
            .padding_xy(16.0, 12.0)
            .fill_width(),
    );
    for _ in 0..8 {
        rows.push(list_item_placeholder(colors));
    }
    shimmer_host(rows).padding_xy(8.0, 0.0).fill_width().fill_height()
}

/// Error view with Yuma Stress mascot, Retry button and optional Downloaded Songs shortcut.
pub fn page_failed(retry: Act, state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let mut actions = vec![button(ButtonKind::Text, texts.get(Text::Retry), None, true, Some(retry), colors)];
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
    let action_col = Node::column(actions).align_x(Align::Center);
    Node::scroll(vec![yuma_empty_state(
        texts.get(Text::DesktopLoadFailed),
        YumaMood::Stress,
        Some(Rc::from(texts.get(Text::DesktopLoadFailedHint))),
        Some(action_col),
        colors,
    )])
    .fill_width()
    .fill_height()
}

/// Centered empty-state view for a list page (`Dialogs.kt::EmptyList`).
pub fn empty_list(icon: IconId, message: &str, colors: &Colors) -> Node<Act> {
    Node::stack(vec![
        Node::column(vec![
            Node::icon(icon, 48.0, colors.text_secondary),
            Node::text(TextSpec::new(message, text::BODY_LARGE, colors.text_secondary).centred().lines(0))
                .padding_xy(24.0, 0.0),
        ])
        .gap(12.0)
        .align_x(Align::Center),
    ])
    .centre()
    .fill_width()
    .fill_height()
}

/// Header action button (`PageParts.kt::PageButton`).
pub fn page_button(
    label: impl Into<Rc<str>>,
    icon: IconId,
    on_click: Act,
    primary: bool,
    enabled: bool,
    colors: &Colors,
) -> Node<Act> {
    let kind = if primary { ButtonKind::Filled } else { ButtonKind::Outlined };
    button(kind, label, Some(icon), enabled, Some(on_click), colors)
}

/// Icon button that copies `link` to the clipboard and shows the "Link copied" notice.
pub fn copy_link_button(link: String, texts: &Texts, colors: &Colors) -> Node<Act> {
    IconButton::new(IconId::Link, texts.get(Text::CopyLink)).on_click(Act::CopyLink(link)).build(colors)
}

/// Wrapping row of header action buttons (`PageParts.kt::PageButtons`).
pub fn page_buttons(children: Vec<Node<Act>>) -> Node<Act> {
    Node::wrap(children).wrap_gap(8.0, 4.0).fill_width()
}

/// "Download all" and "Remove downloads" header buttons (`DownloadControls.kt::DownloadAllButtons`).
pub fn download_all_buttons(
    tracks: &[Track],
    all_songs_page: Option<String>,
    enabled: bool,
    state: &State,
) -> Vec<Node<Act>> {
    if tracks.is_empty() {
        return Vec::new();
    }
    let colors = &state.colors;
    let texts = &state.texts;
    let here = tracks.iter().filter(|track| state.marks.download_mark(&track.id).is_some()).count();
    let mut buttons = Vec::new();
    if here < tracks.len() {
        let act = match &all_songs_page {
            Some(page) => Act::AllSongs { page: page.clone(), op: crate::pages::menus::AllSongsOp::Download },
            None => Act::DownloadTracks(tracks.to_vec()),
        };
        buttons.push(page_button(
            texts.get(Text::DesktopDownloadAll),
            IconId::Download,
            act,
            false,
            enabled,
            colors,
        ));
    }
    if here > 0 {
        let act = match all_songs_page {
            Some(page) => Act::AllSongs { page, op: crate::pages::menus::AllSongsOp::RemoveDownloadsConfirm },
            None => {
                let ids: Vec<String> = tracks
                    .iter()
                    .filter(|t| state.marks.download_mark(&t.id).is_some())
                    .map(|t| t.id.clone())
                    .collect();
                Act::ConfirmRemoveDownloads(ids)
            }
        };
        buttons.push(page_button(
            texts.get(Text::DesktopRemoveDownloads),
            IconId::Delete,
            act,
            false,
            enabled,
            colors,
        ));
    }
    buttons
}

/// Footer row for paginated lists: spinner while loading more, Retry on error, or "Load more".
pub fn load_more_row(
    loading_more: bool,
    has_more: bool,
    more_failed: bool,
    on_more: Act,
    texts: &Texts,
    colors: &Colors,
) -> Option<Node<Act>> {
    if loading_more {
        return Some(
            Node::stack(vec![circular_progress(None, 24.0, 2.5, colors)])
                .centre()
                .fill_width()
                .padding_xy(0.0, 16.0),
        );
    }
    if more_failed {
        return Some(
            Node::row(vec![
                Node::text(TextSpec::new(
                    texts.get(Text::DesktopLoadFailed),
                    text::BODY_SMALL,
                    colors.text_secondary,
                )),
                button(ButtonKind::Text, texts.get(Text::Retry), None, true, Some(on_more), colors),
            ])
            .gap(8.0)
            .align_y(Align::Center)
            .arrange(Arrange::Center)
            .fill_width()
            .padding_xy(0.0, 12.0),
        );
    }
    if has_more {
        return Some(
            Node::stack(vec![button(
                ButtonKind::Outlined,
                texts.get(Text::SeeAll),
                None,
                true,
                Some(on_more),
                colors,
            )])
            .centre()
            .fill_width()
            .padding_xy(0.0, 12.0),
        );
    }
    None
}
