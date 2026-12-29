// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/history/HistoryScreen.kt.

//! Listening history page: newest plays first, grouped by local day, with single-play removal
//! and confirm-to-clear-all.

use std::collections::HashSet;
use std::rc::Rc;

use yd_bridge::library::PlayRow;
use yd_bridge::messages::Track;
use yd_ui::controls::{ButtonKind, button};
use yd_ui::icons::IconId;
use yd_ui::node::{Arrange, Key, Length, Node, TextSpec};
use yd_ui::theme::text;

use crate::pages::items::{TRACK_ROW_HEIGHT, TrackRowOptions, empty_list, track_row};
use crate::pages::menus::ExtraMenuAction;
use crate::shell::{Act, Songs, State};
use crate::texts::{Text, Texts};

const DAY_HEADER_HEIGHT: f32 = 36.0;

/// Builds the History page (`HistoryScreen.kt`).
pub fn build_history(state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let Some(history) = &state.history else {
        return Node::stack(vec![]).fill_width().fill_height();
    };
    if history.plays.is_empty() {
        return empty_list(IconId::History, texts.get(Text::DesktopHistoryEmpty), colors);
    }

    let clear_row = Node::row(vec![button(
        ButtonKind::Text,
        texts.get(Text::ClearListenHistory),
        None,
        true,
        Some(Act::ConfirmClearHistory),
        colors,
    )])
    .arrange(Arrange::End)
    .fill_width();

    // Playing from history queues the listed songs, each once, in the order shown (`HistoryScreen.kt`).
    let mut seen = HashSet::new();
    let mut unique_tracks: Vec<Track> = Vec::new();
    for play in &history.plays {
        if seen.insert(play.song.id.clone()) {
            unique_tracks.push(play.song.clone());
        }
    }
    let unique_tracks = Rc::new(unique_tracks);

    #[derive(Clone)]
    enum Row {
        Day(String),
        Play(usize),
    }

    let mut items: Vec<Row> = Vec::with_capacity(history.plays.len() + 16);
    let mut lengths: Vec<f32> = Vec::with_capacity(history.plays.len() + 16);
    let mut last_day: Option<&str> = None;
    for (idx, play) in history.plays.iter().enumerate() {
        if last_day != Some(play.day.as_str()) {
            last_day = Some(play.day.as_str());
            items.push(Row::Day(play.day.clone()));
            lengths.push(DAY_HEADER_HEIGHT);
        }
        items.push(Row::Play(idx));
        lengths.push(TRACK_ROW_HEIGHT);
    }

    let plays: Rc<Vec<PlayRow>> = Rc::new(history.plays.clone());
    let items = Rc::new(items);
    let keys_items = items.clone();
    let keys_plays = plays.clone();
    let playing = state.track().map(|t| t.id.clone());
    let (today, yesterday) = today_and_yesterday();
    let locale_tag = locale_tag_of(texts);
    let snapshot = State {
        marks: state.marks.clone(),
        pinned: state.pinned.clone(),
        texts: state.texts.clone(),
        colors: *colors,
        ..State::new(state.texts.clone(), *colors)
    };
    let bar = colors.on_surface.with_alpha(0.25);

    let list = Node::list(
        items.len(),
        TRACK_ROW_HEIGHT,
        move |at| match &keys_items[at] {
            Row::Day(day) => Key::from(format!("day-{day}")),
            Row::Play(idx) => Key::Number(keys_plays[*idx].event as u64),
        },
        move |at| match &items[at] {
            Row::Day(day) => {
                let label = format_day_header(day, &today, &yesterday, &locale_tag, &snapshot.texts);
                Node::text(TextSpec::new(label, text::TITLE_SMALL, snapshot.colors.primary))
                    .fill_width()
                    .height(Length::Fixed(DAY_HEADER_HEIGHT))
                    .edges(8.0, 12.0, 0.0, 4.0)
            }
            Row::Play(idx) => {
                let play = &plays[*idx];
                let pos = unique_tracks.iter().position(|t| t.id == play.song.id).unwrap_or(0);
                let time_node = (!play.time.is_empty()).then(|| {
                    Node::text(TextSpec::new(
                        play.time.as_str(),
                        text::LABEL_SMALL,
                        snapshot.colors.text_secondary,
                    ))
                    .edges(12.0, 0.0, 0.0, 0.0)
                });
                track_row(
                    &play.song,
                    TrackRowOptions {
                        playing: playing.as_deref() == Some(play.song.id.as_str()),
                        trailing: time_node,
                        on_click: Some(Act::PlayTracks { tracks: Songs(unique_tracks.clone()), index: pos }),
                        extra_menu: vec![ExtraMenuAction::RemoveFromHistory { event: play.event }],
                        ..TrackRowOptions::default()
                    },
                    &snapshot,
                )
            }
        },
    )
    .lengths(move |at| lengths[at])
    .key("page-list")
    .named(texts.get(Text::History))
    .scroll_bar(bar)
    .fill_width();

    Node::column(vec![clear_row, list.height(Length::Fill(1.0))])
        .padding_xy(16.0, 0.0)
        .fill_width()
        .fill_height()
}

fn locale_tag_of(texts: &Texts) -> String {
    let region = texts.region();
    if region.is_empty() { texts.language().to_owned() } else { format!("{}-{region}", texts.language()) }
}

pub fn format_day_header(day: &str, today: &str, yesterday: &str, locale_tag: &str, texts: &Texts) -> String {
    if day == today {
        return texts.get(Text::Today).to_owned();
    }
    if day == yesterday {
        return texts.get(Text::Yesterday).to_owned();
    }
    if let Some((y, m, d)) = parse_ymd(day)
        && let Some(formatted) = yd_win::locale::format_long_date(y, m, d, locale_tag)
    {
        return formatted;
    }
    day.to_owned()
}

fn today_and_yesterday() -> (String, String) {
    let (y, m, d) = yd_win::locale::local_today();
    let (py, pm, pd) = prev_day(y, m, d);
    (format!("{y:04}-{m:02}-{d:02}"), format!("{py:04}-{pm:02}-{pd:02}"))
}

fn parse_ymd(day: &str) -> Option<(u16, u16, u16)> {
    let mut parts = day.split('-');
    let y = parts.next()?.parse::<u16>().ok()?;
    let m = parts.next()?.parse::<u16>().ok()?;
    let d = parts.next()?.parse::<u16>().ok()?;
    if parts.next().is_some() || !(1..=12).contains(&m) || !(1..=31).contains(&d) {
        return None;
    }
    Some((y, m, d))
}

fn prev_day(y: u16, m: u16, d: u16) -> (u16, u16, u16) {
    if d > 1 {
        return (y, m, d - 1);
    }
    let (py, pm) = if m > 1 { (y, m - 1) } else { (y.saturating_sub(1), 12) };
    let days_in_month = match pm {
        1 | 3 | 5 | 7 | 8 | 10 | 12 => 31,
        4 | 6 | 9 | 11 => 30,
        2 => {
            if (py.is_multiple_of(4) && !py.is_multiple_of(100)) || py.is_multiple_of(400) {
                29
            } else {
                28
            }
        }
        _ => 30,
    };
    (py, pm, days_in_month)
}
