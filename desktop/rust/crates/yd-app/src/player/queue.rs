// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/queue/QueuePanel.kt.

//! Side queue panel and reusable queue song list (shared with the full player in R5.6):
//! click to play, drag to reorder, right-click to move next or remove, and auto-scroll to current.

use std::rc::Rc;

use yd_bridge::messages::{CardKind, QueueEntry, QueueValue, RepeatMode};
use yd_ui::icons::IconId;
use yd_ui::node::{Align, Key, Length, Node, ROUND, Role, TextSpec};
use yd_ui::theme::{Colors, text};

use crate::pages::format_duration;
use crate::pages::items::{card_cover, download_badge};
use crate::pages::menus::MenuTarget;
use crate::shell::{Act, State};
use crate::texts::Text;

/// Node key of the virtualized movable queue list.
pub const QUEUE_LIST_KEY: &str = "queue-list";
/// Height of one song row in [`QueuePanel.kt`].
pub const QUEUE_ROW_HEIGHT: f32 = 56.0;

/// Moves entry `from` to index `to` in `queue` immediately (matching `QueueManager.kt::move`)
/// and returns `(moved_key, over_key)` for `PlayerCommand::QueueMove`.
pub fn apply_queue_move(queue: &mut QueueValue, from: usize, to: usize) -> Option<(i64, i64)> {
    if from >= queue.entries.len() || to >= queue.entries.len() || from == to {
        return None;
    }
    let key = queue.entries[from].key;
    let over_key = queue.entries[to].key;
    let current_key =
        usize::try_from(queue.current_index).ok().and_then(|i| queue.entries.get(i)).map(|entry| entry.key);
    let moved = queue.entries.remove(from);
    queue.entries.insert(to, moved);
    if let Some(cur) = current_key
        && let Some(pos) = queue.entries.iter().position(|e| e.key == cur)
    {
        queue.current_index = pos as i32;
        queue.has_previous = pos > 0 || queue.repeat == RepeatMode::All;
        queue.has_next = pos + 1 < queue.entries.len() || queue.repeat == RepeatMode::All;
    }
    Some((key, over_key))
}

/// Builds the full side queue panel with top spacer for window buttons, header + close button,
/// and the queue list (`QueuePanel.kt::QueuePanel`).
pub fn build_queue_panel(state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let close = Node::stack(vec![Node::icon(IconId::Close, 20.0, colors.on_surface)])
        .centre()
        .size(40.0, 40.0)
        .radius(ROUND)
        .hover(colors.on_surface.with_alpha(0.08))
        .named(texts.get(Text::Close))
        .role(Role::Button)
        .on_click(Act::QueueClose);
    let header = Node::row(vec![
        Node::text(TextSpec::new(texts.get(Text::Queue), text::TITLE_LARGE, colors.on_surface))
            .width(Length::Fill(1.0)),
        close,
    ])
    .align_y(Align::Center)
    .edges(16.0, 0.0, 8.0, 0.0)
    .fill_width()
    .height(Length::Fixed(64.0));

    Node::column(vec![
        // Room for the window buttons, which sit over this corner (`QueuePanel.kt`).
        Node::gap_box(0.0, 32.0),
        header,
        build_queue_list(state, colors).height(Length::Fill(1.0)),
    ])
    .fill_width()
    .fill_height()
}

/// Builds the virtualized, movable queue song list (or empty-queue message) (`QueuePanel.kt::QueueList`).
pub fn build_queue_list(state: &State, colors: &Colors) -> Node<Act> {
    let texts = &state.texts;
    let Some(queue) = &state.queue else {
        return empty_queue(state, colors);
    };
    if queue.entries.is_empty() {
        return empty_queue(state, colors);
    }

    let queue_rc = queue.clone();
    let keys = queue.clone();
    let snapshot = State {
        marks: state.marks.clone(),
        texts: state.texts.clone(),
        colors: *colors,
        ..State::new(state.texts.clone(), *colors)
    };
    let bar = colors.on_surface.with_alpha(0.25);

    Node::list(
        queue.entries.len(),
        QUEUE_ROW_HEIGHT,
        move |at| Key::Number(keys.entries[at].key as u64),
        move |at| {
            let entry = &queue_rc.entries[at];
            let current = at as i32 == queue_rc.current_index;
            queue_row(entry, current, &snapshot)
        },
    )
    .movable()
    .key(QUEUE_LIST_KEY)
    .named(texts.get(Text::Queue))
    .scroll_bar(bar)
    .edges(8.0, 0.0, 12.0, 16.0)
    .fill_width()
}

fn empty_queue(state: &State, colors: &Colors) -> Node<Act> {
    let mut text_spec =
        TextSpec::new(state.texts.get(Text::DesktopQueueEmpty), text::BODY_MEDIUM, colors.text_secondary)
            .lines(0);
    text_spec.align = Align::Center;
    Node::stack(vec![Node::text(text_spec).fill_width()]).centre().padding(24.0).fill_width()
}

fn queue_row(entry: &QueueEntry, current: bool, state: &State) -> Node<Act> {
    let colors: &Colors = &state.colors;
    let texts = &state.texts;
    let secondary = colors.text_secondary;
    let track = &entry.track;
    let disliked = state.marks.is_disliked(&track.id);

    let title_color = if current { colors.primary } else { colors.on_surface };
    let mut parts = vec![
        Node::icon(IconId::DragHandle, 18.0, secondary),
        Node::gap_box(8.0, 0.0),
        card_cover(CardKind::Song, track.thumbnail_url.as_deref(), 40.0, 6.0, colors),
        Node::gap_box(10.0, 0.0),
        Node::column(vec![
            Node::text(TextSpec::new(track.title.as_str(), text::BODY_MEDIUM, title_color)).fill_width(),
            Node::text(TextSpec::new(track.artists.as_str(), text::BODY_SMALL, secondary)).fill_width(),
        ])
        .width(Length::Fill(1.0)),
    ];
    if let Some(badge) = download_badge(&track.id, &state.marks, texts, colors) {
        parts.push(badge);
    }
    parts.push(Node::gap_box(8.0, 0.0));
    if current {
        parts.push(Node::icon(IconId::Play, 18.0, colors.primary).named(texts.get(Text::PlayingDesc)));
    } else if let Some(seconds) = track.duration_seconds {
        parts.push(Node::text(TextSpec::new(
            Rc::<str>::from(format_duration(seconds)),
            text::LABEL_SMALL,
            secondary,
        )));
    }

    let mut row = Node::row(parts)
        .align_y(Align::Center)
        .fill_width()
        .height(Length::Fixed(QUEUE_ROW_HEIGHT))
        .padding_xy(8.0, 0.0)
        .radius(8.0)
        .clip()
        .named(track.title.as_str())
        .role(Role::ListItem)
        .selected(current)
        .on_click(Act::QueueSelect(entry.key))
        .press_scale(1.0)
        .on_menu(Act::OpenMenu(MenuTarget::QueueSong {
            track: Box::new(track.clone()),
            key: entry.key,
            current,
        }));
    if current {
        row = row.background(colors.primary.with_alpha(0.14));
    } else {
        row = row.hover(colors.on_surface.with_alpha(0.07));
    }
    if disliked && !current {
        row = row.opacity(0.45);
    }
    row
}
