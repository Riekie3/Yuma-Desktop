// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/stats/{StatsScreen,YearInMusicScreen}.kt.

//! Local listening statistics (summary figures, highlights, 24-hour & 7-day bar charts with
//! hover tooltips, ranked top songs/artists/albums) and the Year in Music recap cards.

use std::rc::Rc;

use yd_bridge::library::{RankedCard, RankedSong, StatsValue};
use yd_bridge::messages::{CardKind, Track};
use yd_ui::controls::{ButtonKind, button, cover_box_with_icon, filter_chip};
use yd_ui::icons::IconId;
use yd_ui::node::{Align, Arrange, Fill, Length, Node, ROUND, Role, TextSpec};
use yd_ui::theme::{Color, Colors, text};

use crate::pages::items::{
    TRACK_ROW_HEIGHT, TrackRowOptions, card_click_action, card_cover, empty_list, track_row,
};
use crate::shell::{Act, Page, Songs, State};
use crate::texts::{Plural, Text, Texts};

const STATS_CONTENT_WIDTH: f32 = 920.0;
const YEAR_CONTENT_WIDTH: f32 = 720.0;
const SHORT_LIST: usize = 5;
const LONG_LIST: usize = 50;
const CHART_HEIGHT: f32 = 120.0;
const RANKED_YEAR: usize = 5;

// Recap card colours: fixed across light and dark themes (`YearInMusicScreen.kt`).
const RECAP_BLACK: Color = Color::argb(0xFF07_0707);
const RECAP_RED: Color = Color::argb(0xFFFF_0033);
const RECAP_RED_DEEP: Color = Color::argb(0xFFB6_0024);
const RECAP_CREAM: Color = Color::argb(0xFFFF_F7EF);
const RECAP_YELLOW: Color = Color::argb(0xFFFF_D447);
const RECAP_GREEN: Color = Color::argb(0xFF1E_D760);
const RECAP_PURPLE: Color = Color::argb(0xFF8A_2CFF);
const RECAP_BLUE: Color = Color::argb(0xFF7C_B7FF);
const RECAP_SURFACE: Color = Color::argb(0xFF12_1212);
const RECAP_INK: Color = Color::argb(0xFF15_1515);

/// Time grouping on the Stats page (`StatPeriod.kt::StatOption`).
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum StatOption {
    #[default]
    Continuous,
    Weeks,
    Months,
    Years,
}

impl StatOption {
    pub const ALL: [Self; 4] = [Self::Continuous, Self::Weeks, Self::Months, Self::Years];

    pub fn as_str(self) -> &'static str {
        match self {
            Self::Continuous => "CONTINUOUS",
            Self::Weeks => "WEEKS",
            Self::Months => "MONTHS",
            Self::Years => "YEARS",
        }
    }

    pub fn label(self) -> Text {
        match self {
            Self::Continuous => Text::Continuous,
            Self::Weeks => Text::Weeks,
            Self::Months => Text::Months,
            Self::Years => Text::Years,
        }
    }
}

/// Which top list's "Show all / Show less" toggle was clicked.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum StatsListKind {
    Songs,
    Artists,
    Albums,
}

/// UI state owned by the Stats and Year in Music pages.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct StatsUiState {
    pub option: StatOption,
    pub index: u32,
    pub all_songs: bool,
    pub all_artists: bool,
    pub all_albums: bool,
    pub selected_year: i32,
}

impl Default for StatsUiState {
    fn default() -> Self {
        let (y, _, _) = yd_win::locale::local_today();
        Self {
            option: StatOption::Continuous,
            index: 0,
            all_songs: false,
            all_artists: false,
            all_albums: false,
            selected_year: i32::from(y),
        }
    }
}

/// Builds the Stats page (`StatsScreen.kt`).
pub fn build_stats(state: &State, page_width: f32) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let ui = &state.stats_ui;
    let inner_w = (page_width - 32.0).clamp(320.0, STATS_CONTENT_WIDTH);

    let option_chips: Vec<Node<Act>> = StatOption::ALL
        .into_iter()
        .map(|choice| {
            filter_chip(
                texts.get(choice.label()),
                ui.option == choice,
                None,
                false,
                true,
                Some(Act::StatsOption(choice)),
                colors,
            )
        })
        .collect();
    let period_row = Node::row(vec![
        Node::row(option_chips).gap(8.0).align_y(Align::Center).width(Length::Fill(1.0)),
        button(
            ButtonKind::Text,
            texts.get(Text::YearInMusic),
            None,
            true,
            Some(Act::Go(Page::YearInMusic)),
            colors,
        ),
    ])
    .align_y(Align::Center)
    .padding_xy(0.0, 6.0)
    .fill_width();

    let span_count = if ui.option == StatOption::Continuous {
        6
    } else {
        state.stats.as_ref().map_or(1, |s| s.steps.max(1)) as usize
    };
    let (now_y, now_m, now_d) = yd_win::locale::local_today();
    let span_chips: Vec<Node<Act>> = (0..span_count)
        .map(|choice| {
            let label = span_name(ui.option, choice as u32, (now_y, now_m, now_d), texts);
            filter_chip(
                label,
                ui.index == choice as u32,
                None,
                false,
                true,
                Some(Act::StatsIndex(choice as u32)),
                colors,
            )
        })
        .collect();
    let span_row = Node::scroll(vec![Node::row(span_chips).gap(8.0).align_y(Align::Center)])
        .sideways()
        .key("stats-spans")
        .padding_xy(0.0, 6.0)
        .fill_width();

    let mut sections: Vec<Node<Act>> = vec![wide(period_row, inner_w), wide(span_row, inner_w)];

    let Some(stats) = &state.stats else {
        return stats_scroll(sections, colors);
    };

    if stats.plays == 0 && stats.songs.is_empty() {
        sections.push(
            Node::stack(vec![empty_list(IconId::MusicNote, texts.get(Text::DesktopNoStats), colors)])
                .centre()
                .width(Length::Fixed(inner_w))
                .height(Length::Fixed(360.0)),
        );
        return stats_scroll(sections, colors);
    }

    sections.push(wide(build_summary(stats, texts, colors), inner_w));
    if let Some(hl) = build_highlights(stats, texts, colors) {
        sections.push(wide(hl, inner_w));
    }
    sections.push(wide(build_charts(stats, inner_w, state.clock24, texts, colors), inner_w));

    // Top Songs
    if !stats.songs.is_empty() {
        sections.push(wide(stats_heading(texts.get(Text::TopSongs), colors), inner_w));
        let limit = if ui.all_songs { LONG_LIST } else { SHORT_LIST };
        let tracks: Songs =
            stats.songs.iter().take(LONG_LIST).map(|s| s.song.clone()).collect::<Vec<_>>().into();
        let playing = state.track().map(|t| t.id.as_str());
        for (pos, played) in stats.songs.iter().take(limit).enumerate() {
            sections.push(wide(build_song_line(pos, played, &tracks, playing, state), inner_w));
        }
        if let Some(btn) =
            show_all_button(stats.songs.len(), ui.all_songs, StatsListKind::Songs, texts, colors)
        {
            sections.push(wide(btn, inner_w));
        }
    }

    // Top Artists
    if !stats.artists.is_empty() {
        sections.push(wide(stats_heading(texts.get(Text::TopArtists), colors), inner_w));
        let limit = if ui.all_artists { LONG_LIST } else { SHORT_LIST };
        let most = stats.artists.first().map_or(1, |a| parse_listened_seconds(&a.time).max(1));
        for (pos, artist) in stats.artists.iter().take(limit).enumerate() {
            sections.push(wide(build_artist_line(pos, artist, most, texts, colors), inner_w));
        }
        if let Some(btn) =
            show_all_button(stats.artists.len(), ui.all_artists, StatsListKind::Artists, texts, colors)
        {
            sections.push(wide(btn, inner_w));
        }
    }

    // Top Albums
    if !stats.albums.is_empty() {
        sections.push(wide(stats_heading(texts.get(Text::Albums), colors), inner_w));
        let limit = if ui.all_albums { LONG_LIST } else { SHORT_LIST };
        for (pos, album) in stats.albums.iter().take(limit).enumerate() {
            sections.push(wide(build_album_line(pos, album, texts, colors), inner_w));
        }
        if let Some(btn) =
            show_all_button(stats.albums.len(), ui.all_albums, StatsListKind::Albums, texts, colors)
        {
            sections.push(wide(btn, inner_w));
        }
    }

    stats_scroll(sections, colors)
}

fn stats_scroll(mut sections: Vec<Node<Act>>, colors: &Colors) -> Node<Act> {
    sections.push(Node::gap_box(0.0, 32.0));
    Node::scroll(sections)
        .key("page-list")
        .gap(8.0)
        .align_x(Align::Center)
        .padding_xy(16.0, 0.0)
        .scroll_bar(colors.on_surface.with_alpha(0.25))
        .fill_width()
}

fn wide(node: Node<Act>, width: f32) -> Node<Act> {
    Node::stack(vec![node]).width(Length::Fixed(width))
}

fn stats_card(node: Node<Act>, colors: &Colors) -> Node<Act> {
    Node::stack(vec![node]).padding(16.0).radius(16.0).background(colors.surface_container_high).clip()
}

fn stats_heading(title: &str, colors: &Colors) -> Node<Act> {
    Node::text(TextSpec::new(title, text::TITLE_LARGE, colors.on_surface))
        .fill_width()
        .edges(8.0, 16.0, 0.0, 0.0)
}

fn show_all_button(
    size: usize,
    all: bool,
    kind: StatsListKind,
    texts: &Texts,
    colors: &Colors,
) -> Option<Node<Act>> {
    if size <= SHORT_LIST {
        return None;
    }
    let label = texts.get(if all { Text::DesktopShowLess } else { Text::DesktopShowAll });
    Some(Node::row(vec![button(
        ButtonKind::Text,
        label,
        None,
        true,
        Some(Act::StatsToggleAll(kind)),
        colors,
    )]))
}

fn figure_card(label: &str, value: String, large: bool, colors: &Colors) -> Node<Act> {
    let style = if large { text::DISPLAY_SMALL } else { text::HEADLINE_SMALL };
    let body = Node::column(vec![
        Node::text(TextSpec::new(value, style, colors.on_surface).weight(700)).fill_width(),
        Node::text(TextSpec::new(label, text::LABEL_MEDIUM, colors.on_surface_variant)).fill_width(),
    ])
    .gap(2.0)
    .fill_width();
    stats_card(body, colors)
}

fn build_summary(stats: &StatsValue, texts: &Texts, colors: &Colors) -> Node<Act> {
    let total =
        figure_card(texts.get(Text::StatsTotalTimeListened), stats.time.clone(), true, colors).fill_width();
    let row = Node::row(vec![
        figure_card(texts.get(Text::StatsTotalPlays), stats.plays.to_string(), false, colors)
            .width(Length::Fill(1.0)),
        figure_card(texts.get(Text::StatsUniqueSongs), stats.songs.len().to_string(), false, colors)
            .width(Length::Fill(1.0)),
        figure_card(texts.get(Text::StatsUniqueArtists), stats.artists.len().to_string(), false, colors)
            .width(Length::Fill(1.0)),
    ])
    .gap(8.0)
    .fill_width();
    Node::column(vec![total, row]).gap(8.0).fill_width()
}

fn build_highlights(stats: &StatsValue, texts: &Texts, colors: &Colors) -> Option<Node<Act>> {
    let mut cards = Vec::new();
    if let Some(artist) = stats.artists.first() {
        let plays_text = texts.plural(Plural::NTime, u64::from(artist.plays), &[&artist.plays]);
        let detail = format!("{plays_text} • {}", artist.time);
        let act = card_click_action(&artist.card, &[]);
        cards.push(
            highlight_card(
                texts.get(Text::StatsFavouriteArtist),
                &artist.card.title,
                &detail,
                artist.card.picture.as_deref(),
                true,
                act,
                colors,
            )
            .width(Length::Fill(1.0)),
        );
    }
    if let Some(song) = stats.songs.first() {
        let plays_text = texts.plural(Plural::NTime, u64::from(song.plays), &[&song.plays]);
        let detail = format!("{plays_text} • {}", song.time);
        let act = Some(Act::PlayTracks { tracks: vec![song.song.clone()].into(), index: 0 });
        cards.push(
            highlight_card(
                texts.get(Text::StatsFavouriteSong),
                &song.song.title,
                &detail,
                song.song.thumbnail_url.as_deref(),
                false,
                act,
                colors,
            )
            .width(Length::Fill(1.0)),
        );
    }
    if cards.is_empty() {
        return None;
    }
    Some(Node::row(cards).gap(8.0).fill_width())
}

fn highlight_card(
    label: &str,
    name: &str,
    detail: &str,
    picture: Option<&str>,
    round: bool,
    on_click: Option<Act>,
    colors: &Colors,
) -> Node<Act> {
    let corner = if round { ROUND } else { 10.0 };
    let icon = if round { IconId::Artist } else { IconId::MusicNote };
    let cover = cover_box_with_icon(picture.map(Rc::from), 72.0, corner, icon, colors);
    let content = Node::row(vec![
        cover,
        Node::column(vec![
            Node::text(TextSpec::new(label, text::LABEL_MEDIUM, colors.on_surface_variant)).fill_width(),
            Node::text(TextSpec::new(name, text::TITLE_MEDIUM, colors.on_surface)).fill_width(),
            Node::text(TextSpec::new(detail, text::BODY_SMALL, colors.on_surface_variant)).fill_width(),
        ])
        .gap(2.0)
        .width(Length::Fill(1.0)),
    ])
    .gap(16.0)
    .align_y(Align::Center)
    .fill_width();
    let mut card =
        stats_card(content, colors).hover(colors.on_surface.with_alpha(0.06)).named(name).role(Role::Button);
    if let Some(act) = on_click {
        card = card.on_click(act);
    }
    card
}

fn build_charts(
    stats: &StatsValue,
    inner_w: f32,
    clock24: bool,
    texts: &Texts,
    colors: &Colors,
) -> Node<Act> {
    let peak =
        stats.by_hour.iter().enumerate().max_by_key(|&(_, v)| *v).filter(|&(_, v)| *v > 0).map(|(h, _)| h);
    let peak_detail = peak.map(|h| {
        let name = hour_name(h, clock24);
        texts.format(Text::StatsPeakHour, &[&name])
    });
    let hour_names: Vec<String> = (0..24).map(|h| hour_name(h, clock24)).collect();
    let hour_axis: Vec<String> = if clock24 {
        [0, 6, 12, 18].into_iter().map(|h| hour_name(h, true)).collect()
    } else {
        vec![
            texts.get(Text::StatsAxis12am).to_owned(),
            texts.get(Text::StatsAxis6am).to_owned(),
            texts.get(Text::StatsAxis12pm).to_owned(),
            texts.get(Text::StatsAxis6pm).to_owned(),
        ]
    };
    let hour_chart = chart_card(
        texts.get(Text::StatsListeningByHour),
        peak_detail.as_deref(),
        bars_row(&stats.by_hour, &hour_names, &stats.by_hour_text, colors),
        Node::row(
            hour_axis
                .into_iter()
                .map(|lbl| {
                    Node::text(TextSpec::new(lbl, text::LABEL_SMALL, colors.on_surface_variant))
                        .width(Length::Fill(1.0))
                })
                .collect(),
        )
        .fill_width(),
        colors,
    );

    let day_names: Vec<String> =
        [Text::DaySun, Text::DayMon, Text::DayTue, Text::DayWed, Text::DayThu, Text::DayFri, Text::DaySat]
            .into_iter()
            .map(|t| texts.get(t).to_owned())
            .collect();
    let day_axis = Node::row(
        day_names
            .iter()
            .map(|lbl| {
                Node::stack(vec![Node::text(TextSpec::new(
                    lbl.as_str(),
                    text::LABEL_SMALL,
                    colors.on_surface_variant,
                ))])
                .centre()
                .width(Length::Fill(1.0))
            })
            .collect(),
    )
    .gap(2.0)
    .fill_width();
    let day_chart = chart_card(
        texts.get(Text::StatsListeningByDay),
        None,
        bars_row(&stats.by_day, &day_names, &stats.by_day_text, colors),
        day_axis,
        colors,
    );

    if inner_w >= 640.0 {
        Node::row(vec![hour_chart.width(Length::Fill(3.0)), day_chart.width(Length::Fill(2.0))])
            .gap(8.0)
            .fill_width()
    } else {
        Node::column(vec![hour_chart.fill_width(), day_chart.fill_width()]).gap(8.0).fill_width()
    }
}

fn chart_card(
    title: &str,
    detail: Option<&str>,
    bars: Node<Act>,
    axis: Node<Act>,
    colors: &Colors,
) -> Node<Act> {
    // Keep the detail line even when empty so side-by-side charts stay equal height (`StatsScreen.kt`).
    let detail_text = detail.unwrap_or(" ");
    let body = Node::column(vec![
        Node::text(TextSpec::new(title, text::TITLE_MEDIUM, colors.on_surface)).fill_width(),
        Node::text(TextSpec::new(detail_text, text::BODY_SMALL, colors.on_surface_variant)).fill_width(),
        bars,
        axis,
    ])
    .gap(6.0)
    .fill_width();
    stats_card(body, colors)
}

fn bars_row(values: &[i64], names: &[String], texts_list: &[String], colors: &Colors) -> Node<Act> {
    let most = values.iter().copied().max().unwrap_or(1).max(1) as f32;
    let bars: Vec<Node<Act>> = values
        .iter()
        .enumerate()
        .map(|(i, &val)| {
            let h = if val <= 0 { 0.0 } else { (CHART_HEIGHT * (val as f32 / most)).max(2.0) };
            let name = names.get(i).map(String::as_str).unwrap_or("");
            let dur = texts_list.get(i).map(String::as_str).unwrap_or("0:00");
            let tip = format!("{name}: {dur}");
            let bar = Node::stack(vec![])
                .fill_width()
                .max_width(28.0)
                .height(Length::Fixed(h))
                .radius(4.0)
                .background(colors.primary.with_alpha(0.75))
                .hover(colors.primary);
            Node::stack(vec![bar])
                .align_x(Align::Center)
                .align_y(Align::End)
                .width(Length::Fill(1.0))
                .height(Length::Fixed(CHART_HEIGHT))
                .tooltip(tip.clone())
                .named(tip)
        })
        .collect();
    Node::row(bars).gap(2.0).align_y(Align::End).fill_width().height(Length::Fixed(CHART_HEIGHT))
}

fn rank_node(position: usize, colors: &Colors) -> Node<Act> {
    Node::row(vec![
        Node::stack(vec![Node::text(TextSpec::new(
            (position + 1).to_string(),
            text::TITLE_MEDIUM,
            colors.on_surface_variant,
        ))])
        .align_x(Align::End)
        .width(Length::Fixed(28.0)),
        Node::gap_box(8.0, 0.0),
    ])
    .align_y(Align::Center)
}

fn build_song_line(
    position: usize,
    played: &RankedSong,
    tracks: &Songs,
    playing: Option<&str>,
    state: &State,
) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let plays_text = texts.plural(Plural::NTime, u64::from(played.plays), &[&played.plays]);
    let trailing = Node::text(TextSpec::new(
        format!("{plays_text} • {}", played.time),
        text::BODY_SMALL,
        colors.on_surface_variant,
    ))
    .edges(0.0, 0.0, 8.0, 0.0);
    track_row(
        &played.song,
        TrackRowOptions {
            playing: playing == Some(played.song.id.as_str()),
            leading: Some(rank_node(position, colors)),
            trailing: Some(trailing),
            on_click: Some(Act::PlayTracks { tracks: tracks.clone(), index: position }),
            ..TrackRowOptions::default()
        },
        state,
    )
}

fn build_artist_line(
    position: usize,
    artist: &RankedCard,
    most_seconds: u64,
    texts: &Texts,
    colors: &Colors,
) -> Node<Act> {
    let secs = parse_listened_seconds(&artist.time);
    let ratio = (secs as f32 / most_seconds.max(1) as f32).clamp(0.0, 1.0);
    let fill = if ratio > 0.001 {
        let mut bar_parts = vec![
            Node::stack(vec![])
                .width(Length::Fill(ratio))
                .height(Length::Fixed(6.0))
                .radius(4.0)
                .background(colors.primary.with_alpha(0.75)),
        ];
        if 1.0 - ratio > 0.001 {
            bar_parts.push(Node::stack(vec![]).width(Length::Fill(1.0 - ratio)).height(Length::Fixed(6.0)));
        }
        Node::row(bar_parts).fill_width().height(Length::Fixed(6.0))
    } else {
        Node::stack(vec![]).fill_width().height(Length::Fixed(6.0))
    };

    let plays_text = texts.plural(Plural::NTime, u64::from(artist.plays), &[&artist.plays]);
    let detail = format!("{plays_text} • {}", artist.time);
    let mut row = Node::row(vec![
        rank_node(position, colors),
        card_cover(CardKind::Artist, artist.card.picture.as_deref(), 48.0, ROUND, colors),
        Node::column(vec![
            Node::text(TextSpec::new(artist.card.title.as_str(), text::TITLE_SMALL, colors.on_surface))
                .fill_width(),
            fill,
        ])
        .gap(4.0)
        .width(Length::Fill(1.0)),
        Node::text(TextSpec::new(detail, text::BODY_SMALL, colors.on_surface_variant)),
    ])
    .gap(12.0)
    .align_y(Align::Center)
    .fill_width()
    .height(Length::Fixed(60.0))
    .padding_xy(8.0, 6.0)
    .radius(10.0)
    .clip()
    .hover(colors.on_surface.with_alpha(0.07))
    .named(artist.card.title.as_str())
    .role(Role::ListItem);
    if let Some(act) = card_click_action(&artist.card, &[]) {
        row = row.on_click(act).press_scale(1.0);
    }
    row
}

fn build_album_line(position: usize, album: &RankedCard, texts: &Texts, colors: &Colors) -> Node<Act> {
    let plays_text = texts.plural(Plural::NTime, u64::from(album.plays), &[&album.plays]);
    let detail = format!("{plays_text} • {}", album.time);
    let mut row = Node::row(vec![
        rank_node(position, colors),
        card_cover(CardKind::Album, album.card.picture.as_deref(), 48.0, 8.0, colors),
        Node::column(vec![
            Node::text(TextSpec::new(album.card.title.as_str(), text::TITLE_SMALL, colors.on_surface))
                .fill_width(),
        ])
        .width(Length::Fill(1.0)),
        Node::text(TextSpec::new(detail, text::BODY_SMALL, colors.on_surface_variant)),
    ])
    .gap(12.0)
    .align_y(Align::Center)
    .fill_width()
    .height(Length::Fixed(TRACK_ROW_HEIGHT))
    .padding_xy(8.0, 6.0)
    .radius(10.0)
    .clip()
    .hover(colors.on_surface.with_alpha(0.07))
    .named(album.card.title.as_str())
    .role(Role::ListItem);
    if let Some(act) = card_click_action(&album.card, &[]) {
        row = row.on_click(act).press_scale(1.0);
    }
    row
}

/// Builds the Year in Music recap screen (`YearInMusicScreen.kt`).
pub fn build_year_in_music(state: &State, page_width: f32) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let year = state.stats_ui.selected_year;
    let inner_w = (page_width - 32.0).clamp(320.0, YEAR_CONTENT_WIDTH);

    let (now_y, _, _) = yd_win::locale::local_today();
    let years: Vec<i32> = state
        .stats
        .as_ref()
        .filter(|s| !s.years.is_empty())
        .map(|s| s.years.clone())
        .unwrap_or_else(|| vec![i32::from(now_y)]);

    let year_chips: Vec<Node<Act>> = years
        .into_iter()
        .map(|choice| {
            filter_chip(
                choice.to_string(),
                choice == year,
                None,
                false,
                true,
                Some(Act::YearSelect(choice)),
                colors,
            )
        })
        .collect();

    let mut sections: Vec<Node<Act>> =
        vec![wide(Node::row(year_chips).gap(8.0).align_y(Align::Center).fill_width(), inner_w)];

    let Some(recap) = &state.stats else {
        return year_scroll(sections, colors);
    };

    if recap.plays == 0 && recap.songs.is_empty() {
        let msg = format!(
            "{}\n{}",
            texts.get(Text::YearInMusicEmptyTitle),
            texts.format(Text::YearInMusicEmptySubtitle, &[&year])
        );
        sections.push(
            Node::stack(vec![empty_list(IconId::MusicNote, &msg, colors)])
                .centre()
                .width(Length::Fixed(inner_w))
                .height(Length::Fixed(360.0)),
        );
        return year_scroll(sections, colors);
    }

    // 1. Intro card (red -> deep red -> black horizontal gradient)
    let intro_fill =
        Fill::Horizontal(Rc::from([(0.0, RECAP_RED), (0.5, RECAP_RED_DEEP), (1.0, RECAP_BLACK)]));
    sections.push(recap_card(
        inner_w,
        intro_fill,
        vec![
            Node::text(TextSpec::new(texts.get(Text::YearInMusicRecap), text::TITLE_MEDIUM, RECAP_CREAM))
                .fill_width(),
            Node::text(TextSpec::new(year.to_string(), text::DISPLAY_LARGE, RECAP_CREAM).weight(900))
                .fill_width(),
            Node::text(
                TextSpec::new(texts.get(Text::YearInMusicIntroHero), text::HEADLINE_SMALL, RECAP_CREAM)
                    .weight(700),
            )
            .fill_width(),
            Node::text(
                TextSpec::new(texts.get(Text::YearInMusicIntroDetails), text::BODY_LARGE, RECAP_CREAM)
                    .lines(3),
            )
            .fill_width(),
        ],
    ));

    // 2. Totals card (yellow -> cream vertical gradient, dark ink)
    let minutes = parse_listened_seconds(&recap.time) / 60;
    let totals_fill = Fill::Vertical(Rc::from([(0.0, RECAP_YELLOW), (1.0, RECAP_CREAM)]));
    sections.push(recap_card(
        inner_w,
        totals_fill,
        vec![
            Node::text(
                TextSpec::new(texts.get(Text::YearInMusicTotalsTitle), text::HEADLINE_SMALL, RECAP_INK)
                    .weight(700),
            )
            .fill_width(),
            Node::row(vec![
                Node::column(vec![
                    Node::text(TextSpec::new(
                        texts.get(Text::YearInMusicMinutesLabel),
                        text::LABEL_LARGE,
                        RECAP_INK,
                    )),
                    Node::text(
                        TextSpec::new(format_grouped(minutes), text::DISPLAY_MEDIUM, RECAP_INK).weight(900),
                    ),
                    Node::text(TextSpec::new(
                        texts.get(Text::YearInMusicMinutesUnit),
                        text::BODY_LARGE,
                        RECAP_INK,
                    )),
                ]),
                Node::column(vec![
                    Node::text(TextSpec::new(
                        texts.get(Text::YearInMusicPlaysLabel),
                        text::LABEL_LARGE,
                        RECAP_INK,
                    )),
                    Node::text(
                        TextSpec::new(
                            format_grouped(u64::from(recap.plays)),
                            text::DISPLAY_MEDIUM,
                            RECAP_INK,
                        )
                        .weight(900),
                    ),
                ]),
            ])
            .gap(48.0),
        ],
    ));

    // 3. Top track & Top songs cards
    if let Some(top) = recap.songs.first() {
        let top_fill = Fill::Horizontal(Rc::from([(0.0, RECAP_GREEN), (1.0, RECAP_SURFACE)]));
        let top_plays = texts.plural(Plural::NTime, u64::from(top.plays), &[&top.plays]);
        let cover = cover_box_with_icon(
            top.song.thumbnail_url.as_deref().map(Rc::from),
            160.0,
            16.0,
            IconId::MusicNote,
            colors,
        );
        sections.push(recap_card(
            inner_w,
            top_fill,
            vec![
                Node::text(TextSpec::new(
                    texts.get(Text::YearInMusicTopTrack),
                    text::TITLE_MEDIUM,
                    RECAP_CREAM,
                ))
                .fill_width(),
                Node::row(vec![
                    cover,
                    Node::column(vec![
                        Node::text(
                            TextSpec::new(top.song.title.as_str(), text::HEADLINE_MEDIUM, RECAP_CREAM)
                                .weight(900)
                                .lines(3),
                        )
                        .fill_width(),
                        Node::text(
                            TextSpec::new(top.song.artists.as_str(), text::TITLE_MEDIUM, RECAP_CREAM)
                                .lines(2),
                        )
                        .fill_width(),
                        Node::text(TextSpec::new(top_plays, text::BODY_LARGE, RECAP_CREAM)).fill_width(),
                    ])
                    .gap(6.0)
                    .width(Length::Fill(1.0)),
                ])
                .gap(20.0)
                .align_y(Align::Center)
                .fill_width(),
            ],
        ));

        let tracks: Vec<Track> = recap.songs.iter().take(RANKED_YEAR).map(|s| s.song.clone()).collect();
        let mut song_items = vec![
            Node::text(
                TextSpec::new(texts.get(Text::TopSongs), text::HEADLINE_SMALL, RECAP_CREAM).weight(700),
            )
            .fill_width(),
        ];
        for (pos, played) in recap.songs.iter().take(RANKED_YEAR).enumerate() {
            let detail = texts.plural(Plural::NTime, u64::from(played.plays), &[&played.plays]);
            song_items.push(year_ranked_row(
                pos,
                &played.song.title,
                &detail,
                played.song.thumbnail_url.as_deref(),
                false,
                RECAP_CREAM,
                colors,
            ));
        }
        let play_all_btn = Node::row(vec![Node::text(
            TextSpec::new(texts.get(Text::PlayAll), text::LABEL_LARGE, RECAP_INK).weight(600),
        )])
        .arrange(Arrange::Center)
        .align_y(Align::Center)
        .height(Length::Fixed(40.0))
        .padding_xy(24.0, 0.0)
        .radius(ROUND)
        .background(RECAP_CREAM)
        .hover(RECAP_CREAM.with_alpha(0.9))
        .named(texts.get(Text::PlayAll))
        .role(Role::Button)
        .on_click(Act::PlayTracks { tracks: tracks.into(), index: 0 });
        song_items.push(Node::row(vec![play_all_btn]));
        let songs_fill = Fill::Vertical(Rc::from([(0.0, RECAP_RED_DEEP), (1.0, RECAP_BLACK)]));
        sections.push(recap_card(inner_w, songs_fill, song_items));
    }

    // 4. Ranked artists card (purple -> dark surface)
    if !recap.artists.is_empty() {
        let mut items = vec![
            Node::text(
                TextSpec::new(texts.get(Text::YearInMusicRankedArtists), text::HEADLINE_SMALL, RECAP_CREAM)
                    .weight(700),
            )
            .fill_width(),
        ];
        for (pos, artist) in recap.artists.iter().take(RANKED_YEAR).enumerate() {
            let detail = texts.plural(Plural::NTime, u64::from(artist.plays), &[&artist.plays]);
            items.push(year_ranked_row(
                pos,
                &artist.card.title,
                &detail,
                artist.card.picture.as_deref(),
                true,
                RECAP_CREAM,
                colors,
            ));
        }
        let fill = Fill::Vertical(Rc::from([(0.0, RECAP_PURPLE), (1.0, RECAP_SURFACE)]));
        sections.push(recap_card(inner_w, fill, items));
    }

    // 5. Ranked albums card (blue -> cream, dark ink)
    if !recap.albums.is_empty() {
        let mut items = vec![
            Node::text(
                TextSpec::new(texts.get(Text::YearInMusicRankedAlbums), text::HEADLINE_SMALL, RECAP_INK)
                    .weight(700),
            )
            .fill_width(),
        ];
        for (pos, album) in recap.albums.iter().take(RANKED_YEAR).enumerate() {
            let detail = texts.plural(Plural::NTime, u64::from(album.plays), &[&album.plays]);
            items.push(year_ranked_row(
                pos,
                &album.card.title,
                &detail,
                album.card.picture.as_deref(),
                false,
                RECAP_INK,
                colors,
            ));
        }
        let fill = Fill::Vertical(Rc::from([(0.0, RECAP_BLUE), (1.0, RECAP_CREAM)]));
        sections.push(recap_card(inner_w, fill, items));
    }

    year_scroll(sections, colors)
}

fn year_scroll(mut sections: Vec<Node<Act>>, colors: &Colors) -> Node<Act> {
    sections.push(Node::gap_box(0.0, 32.0));
    Node::scroll(sections)
        .key("page-list")
        .gap(16.0)
        .align_x(Align::Center)
        .padding_xy(16.0, 0.0)
        .scroll_bar(colors.on_surface.with_alpha(0.25))
        .fill_width()
}

fn recap_card(width: f32, fill: Fill, children: Vec<Node<Act>>) -> Node<Act> {
    Node::column(children)
        .gap(12.0)
        .padding(28.0)
        .width(Length::Fixed(width))
        .radius(24.0)
        .background(fill)
        .clip()
}

fn year_ranked_row(
    position: usize,
    name: &str,
    detail: &str,
    picture: Option<&str>,
    round: bool,
    fg: Color,
    colors: &Colors,
) -> Node<Act> {
    let corner = if round { ROUND } else { 8.0 };
    let icon = if round { IconId::Artist } else { IconId::MusicNote };
    let cover = cover_box_with_icon(picture.map(Rc::from), 52.0, corner, icon, colors);
    Node::row(vec![
        Node::text(TextSpec::new((position + 1).to_string(), text::HEADLINE_SMALL, fg).weight(900))
            .width(Length::Fixed(28.0)),
        cover,
        Node::column(vec![
            Node::text(TextSpec::new(name, text::TITLE_MEDIUM, fg)).fill_width(),
            Node::text(TextSpec::new(detail, text::BODY_SMALL, fg)).fill_width(),
        ])
        .width(Length::Fill(1.0)),
    ])
    .gap(14.0)
    .align_y(Align::Center)
    .fill_width()
}

/// Formats an hour 0..23 in 12h or 24h style (`StatsScreen.kt::hourName`).
pub fn hour_name(hour: usize, clock24: bool) -> String {
    if clock24 {
        return format!("{hour:02}:00");
    }
    let twelve = if hour.is_multiple_of(12) { 12 } else { hour % 12 };
    let suffix = if hour < 12 { "AM" } else { "PM" };
    format!("{twelve} {suffix}")
}

/// Parses `listenedTime` text (`"2d 3h 4m 5s"`, `"3h 4m 5s"`, or `"9:00"`) into seconds.
pub fn parse_listened_seconds(text: &str) -> u64 {
    if let Some((m, s)) = text.trim().split_once(':')
        && let (Ok(m), Ok(s)) = (m.parse::<u64>(), s.parse::<u64>())
    {
        return m * 60 + s;
    }
    let mut total = 0u64;
    for part in text.split_whitespace() {
        if let Some(v) = part.strip_suffix('d').and_then(|n| n.parse::<u64>().ok()) {
            total += v * 86_400;
        } else if let Some(v) = part.strip_suffix('h').and_then(|n| n.parse::<u64>().ok()) {
            total += v * 3_600;
        } else if let Some(v) = part.strip_suffix('m').and_then(|n| n.parse::<u64>().ok()) {
            total += v * 60;
        } else if let Some(v) = part.strip_suffix('s').and_then(|n| n.parse::<u64>().ok()) {
            total += v;
        }
    }
    total
}

fn format_grouped(value: u64) -> String {
    let s = value.to_string();
    let mut out = String::with_capacity(s.len() + s.len() / 3);
    for (i, ch) in s.chars().enumerate() {
        if i > 0 && (s.len() - i).is_multiple_of(3) {
            out.push(',');
        }
        out.push(ch);
    }
    out
}

/// Human-readable label for a Stats span chip (`StatsScreen.kt::spanName` / `datesName`).
pub fn span_name(option: StatOption, index: u32, now: (u16, u16, u16), texts: &Texts) -> String {
    const FALLBACK_MONTHS: [&str; 12] =
        ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];
    let locale_tag = if texts.region().is_empty() {
        texts.language().to_owned()
    } else {
        format!("{}-{}", texts.language(), texts.region())
    };
    let month_name = |m: u16| -> String {
        yd_win::locale::short_month(m, &locale_tag).unwrap_or_else(|| {
            FALLBACK_MONTHS.get((m as usize).saturating_sub(1)).copied().unwrap_or("Jan").to_owned()
        })
    };
    match option {
        StatOption::Continuous => match index {
            0 => texts.plural(Plural::NWeek, 1, &[&1]),
            1 => texts.plural(Plural::NMonth, 1, &[&1]),
            2 => texts.plural(Plural::NMonth, 3, &[&3]),
            3 => texts.plural(Plural::NMonth, 6, &[&6]),
            4 => texts.plural(Plural::NYear, 1, &[&1]),
            _ => texts.get(Text::FilterAll).to_owned(),
        },
        StatOption::Years => (i32::from(now.0) - index as i32).to_string(),
        StatOption::Months => {
            let total_months = i32::from(now.0) * 12 + i32::from(now.1) - 1 - index as i32;
            let y = total_months.div_euclid(12);
            let m = (total_months.rem_euclid(12) + 1) as u16;
            let name = month_name(m);
            if y != i32::from(now.0) { format!("{name} {y}") } else { name }
        }
        StatOption::Weeks => {
            let jdn = ymd_to_jdn(i32::from(now.0), i32::from(now.1), i32::from(now.2));
            let last_jdn = jdn - (index as i64) * 7;
            let from_jdn = last_jdn - 6;
            let (fy, fm, fd) = jdn_to_ymd(from_jdn);
            let (_, lm, ld) = jdn_to_ymd(last_jdn);
            let yr = if fy != i32::from(now.0) { format!(" {fy}") } else { String::new() };
            format!("{fd} {} – {ld} {}{yr}", month_name(fm as u16), month_name(lm as u16))
        }
    }
}

fn ymd_to_jdn(y: i32, m: i32, d: i32) -> i64 {
    let a = (14 - m) / 12;
    let y = i64::from(y + 4800 - a);
    let m = i64::from(m + 12 * a - 3);
    i64::from(d) + (153 * m + 2) / 5 + 365 * y + y / 4 - y / 100 + y / 400 - 32045
}

fn jdn_to_ymd(jdn: i64) -> (i32, i32, i32) {
    let a = jdn + 32044;
    let b = (4 * a + 3) / 146097;
    let c = a - (146097 * b) / 4;
    let d = (4 * c + 3) / 1461;
    let e = c - (1461 * d) / 4;
    let m = (5 * e + 2) / 153;
    let day = (e - (153 * m + 2) / 5 + 1) as i32;
    let month = (m + 3 - 12 * (m / 10)) as i32;
    let year = (100 * b + d - 4800 + (m / 10)) as i32;
    (year, month, day)
}
