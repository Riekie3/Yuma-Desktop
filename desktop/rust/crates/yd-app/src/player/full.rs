// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/player/FullPlayer.kt.

//! Full-screen now-playing view over the cached blurred/gradient backdrop:
//! - >= 1200 dp wide: 3 columns (cover + controls | Lyrics card | Queue card)
//! - < 1200 dp wide: 2 columns (cover + optional karaoke strip + controls | Lyrics/Queue switcher)
//!
//! Always rendered with the dark player palette (`state.player_colors`).

use std::rc::Rc;

use yd_bridge::messages::Track;
use yd_ui::controls::filter_chip;
use yd_ui::geometry::Size;
use yd_ui::icons::IconId;
use yd_ui::node::{Align, Arrange, CoverSpec, Fill, Kind, Length, Node, ROUND, Role, TextSpec};
use yd_ui::theme::{Color, Colors, text};

use crate::pages::DownloadMark;
use crate::pages::items::{dislike_button, download_button, like_button};
use crate::player::bar::{problem_text, seek_row, sleep_button, speed_button, transport_row};
use crate::player::karaoke::build_karaoke_strip;
use crate::player::lyrics::build_lyrics_panel;
use crate::player::queue::build_queue_list;
use crate::shell::{Act, Page, State, VOLUME};
use crate::texts::Text;

/// Window width from which Lyrics and Queue sit side by side (`Dimens.kt::PlayerPanesSideBySideFrom`).
pub const SIDE_BY_SIDE_FROM: f32 = 1200.0;
/// Height of the top header / drag strip (`FullPlayer.kt::Header`).
pub const FULL_HEADER: f32 = 64.0;
const LARGEST_COVER: f32 = 520.0;

/// Selected right-hand pane when the window is narrower than [`SIDE_BY_SIDE_FROM`].
#[derive(Clone, Copy, Debug, PartialEq, Eq, Default)]
pub enum PlayerPane {
    #[default]
    Lyrics,
    Queue,
}

/// True when the full player shows Lyrics and Queue in two separate columns.
pub fn side_by_side(window: Size) -> bool {
    window.width >= SIDE_BY_SIDE_FROM
}

/// Builds the full-player overlay (`FullPlayer.kt::FullPlayer`).
pub fn build_full_player(state: &State, window: Size) -> Node<Act> {
    let colors = &state.player_colors;
    let texts = &state.texts;
    let wide = side_by_side(window);

    let close_btn = Node::stack(vec![Node::icon(IconId::ExpandMore, 24.0, colors.on_surface)])
        .key("full-player-close")
        .centre()
        .size(40.0, 40.0)
        .radius(ROUND)
        .hover(colors.on_surface.with_alpha(0.08))
        .named(texts.get(Text::Close))
        .role(Role::Button)
        .on_click(Act::CloseFullPlayer);

    let header = Node::row(vec![
        close_btn,
        Node::gap_box(12.0, 0.0),
        Node::text(TextSpec::new(texts.get(Text::NowPlaying), text::TITLE_MEDIUM, colors.on_surface)),
    ])
    .align_y(Align::Center)
    .padding_xy(16.0, 0.0)
    .fill_width()
    .height(Length::Fixed(FULL_HEADER));

    let pane_height = (window.height - FULL_HEADER - 20.0).max(200.0);
    let body = if wide {
        let lyrics_card = panel_card(
            vec![
                Node::text(TextSpec::new(texts.get(Text::Lyrics), text::TITLE_LARGE, colors.on_surface))
                    .edges(8.0, 4.0, 8.0, 8.0),
                build_lyrics_panel(state, pane_height, colors).height(Length::Fill(1.0)),
            ],
            colors,
        )
        .width(Length::Fill(1.0))
        .fill_height();

        let queue_card = panel_card(
            vec![
                Node::text(TextSpec::new(texts.get(Text::Queue), text::TITLE_LARGE, colors.on_surface))
                    .edges(8.0, 4.0, 8.0, 8.0),
                build_queue_list(state, colors).height(Length::Fill(1.0)),
            ],
            colors,
        )
        .width(Length::Fill(1.0))
        .fill_height();

        let main = main_column(state, window, true, false, colors).width(Length::Fill(1.2)).fill_height();

        Node::row(vec![main, lyrics_card, queue_card])
            .gap(20.0)
            .edges(24.0, 0.0, 24.0, 20.0)
            .fill_width()
            .height(Length::Fill(1.0))
    } else {
        // Beside the lyrics panel a strip would say the same twice (`FullPlayer.kt`).
        let show_karaoke = state.player_pane != PlayerPane::Lyrics;
        let main =
            main_column(state, window, false, show_karaoke, colors).width(Length::Fill(1.0)).fill_height();

        let chips = Node::row(vec![
            filter_chip(
                texts.get(Text::Lyrics),
                state.player_pane == PlayerPane::Lyrics,
                None,
                false,
                true,
                Some(Act::SelectPlayerPane(PlayerPane::Lyrics)),
                colors,
            ),
            filter_chip(
                texts.get(Text::Queue),
                state.player_pane == PlayerPane::Queue,
                None,
                false,
                true,
                Some(Act::SelectPlayerPane(PlayerPane::Queue)),
                colors,
            ),
        ])
        .gap(8.0)
        .edges(0.0, 0.0, 0.0, 8.0);

        let pane_content = match state.player_pane {
            PlayerPane::Lyrics => build_lyrics_panel(state, pane_height, colors),
            PlayerPane::Queue => build_queue_list(state, colors),
        };
        let pane_card = panel_card(vec![pane_content.height(Length::Fill(1.0))], colors)
            .fill_width()
            .height(Length::Fill(1.0));
        let right_col = Node::column(vec![chips, pane_card]).gap(4.0).width(Length::Fill(1.1)).fill_height();

        Node::row(vec![main, right_col])
            .gap(20.0)
            .edges(24.0, 0.0, 24.0, 20.0)
            .fill_width()
            .height(Length::Fill(1.0))
    };

    // Transparent background makes the root node solid for hit-testing so clicks never leak through
    // to hidden areas underneath (`interact::solid`).
    Node::column(vec![header, body]).background(Color::argb(0x0000_0000)).fill_width().fill_height()
}

fn panel_card(children: Vec<Node<Act>>, colors: &Colors) -> Node<Act> {
    Node::column(children)
        .padding_xy(16.0, 12.0)
        .background(colors.surface.with_alpha(0.45))
        .radius(18.0)
        .clip()
}

fn main_column(state: &State, window: Size, wide: bool, show_karaoke: bool, colors: &Colors) -> Node<Act> {
    let texts = &state.texts;
    let track = state.track();
    let karaoke = if show_karaoke { build_karaoke_strip(state, colors) } else { None };

    // Size the square cover to fit comfortably above the controls at both 900x600 and 1400x860.
    let avail_h = (window.height - FULL_HEADER - 20.0).max(200.0);
    let avail_w = if wide {
        (window.width - 48.0 - 40.0) * (1.2 / 3.2)
    } else {
        (window.width - 48.0 - 20.0) * (1.0 / 2.1)
    };
    let controls_h = 260.0 + if karaoke.is_some() { 76.0 } else { 0.0 };
    let cover_side = (avail_h - controls_h).min(avail_w).clamp(140.0, LARGEST_COVER);

    let cover = Node::new(Kind::Cover(CoverSpec {
        url: track.and_then(|t| t.thumbnail_url.as_deref()).map(Rc::from),
        background: colors.surface_container_highest,
        icon: colors.text_secondary,
    }))
    .size(cover_side, cover_side)
    .radius(18.0)
    .border(1.0, Fill::Solid(colors.on_surface.with_alpha(0.12)))
    .clip();

    let mut controls = Vec::with_capacity(8);
    if let Some(track) = track {
        controls.push(song_names_row(track, state, colors));
        if let Some(problem) = state.player.as_ref().and_then(|p| p.problem.as_deref()) {
            let msg = texts.get(problem_text(problem));
            controls.push(
                Node::text(TextSpec::new(msg, text::BODY_SMALL, colors.error).lines(2))
                    .fill_width()
                    .edges(0.0, 4.0, 0.0, 0.0),
            );
        }
    } else {
        let mut spec =
            TextSpec::new(texts.get(Text::TogetherPlaybackEmpty), text::TITLE_MEDIUM, colors.text_secondary);
        spec.align = Align::Center;
        controls.push(Node::text(spec).fill_width());
    }

    controls.push(Node::gap_box(0.0, 12.0));
    controls.push(seek_row(state, colors));
    controls.push(Node::gap_box(0.0, 8.0));
    controls.push(transport_row(state, true, colors));
    controls.push(Node::gap_box(0.0, 12.0));
    controls.push(bottom_controls(state, colors));

    let controls_col = Node::column(controls).align_x(Align::Center).fill_width().max_width(560.0);

    let mut col = vec![cover, Node::gap_box(0.0, 20.0)];
    if let Some(strip) = karaoke {
        col.push(strip);
    }
    col.push(controls_col);

    Node::column(col).align_x(Align::Center).arrange(Arrange::Center).fill_width()
}

fn song_names_row(track: &Track, state: &State, colors: &Colors) -> Node<Act> {
    let texts = &state.texts;
    let secondary = colors.text_secondary;

    let mut meta = Vec::with_capacity(3);
    meta.push(
        Node::text(
            TextSpec::new(track.title.as_str(), text::HEADLINE_SMALL, colors.on_surface).weight(700).lines(2),
        )
        .fill_width(),
    );

    if !track.artist_list.is_empty() {
        let mut links = Vec::with_capacity(track.artist_list.len() * 2);
        for (idx, artist) in track.artist_list.iter().enumerate() {
            if idx > 0 {
                links.push(Node::text(TextSpec::new(", ", text::BODY_LARGE, secondary)));
            }
            let mut node = Node::text(TextSpec::new(artist.name.as_str(), text::BODY_LARGE, secondary))
                .radius(4.0)
                .press_scale(1.0);
            if let Some(id) = &artist.id {
                node = node
                    .hover(colors.on_surface.with_alpha(0.08))
                    .named(artist.name.as_str())
                    .role(Role::Button)
                    .on_click(Act::OpenFullPage(Page::Artist { id: id.clone(), title: artist.name.clone() }));
            }
            links.push(node);
        }
        meta.push(Node::wrap(links).fill_width());
    } else if !track.artists.is_empty() {
        meta.push(
            Node::text(TextSpec::new(track.artists.as_str(), text::BODY_LARGE, secondary)).fill_width(),
        );
    }

    if let (Some(album_id), Some(album_name)) =
        (track.album_id.as_deref(), track.album_name.as_deref().filter(|s| !s.is_empty()))
    {
        meta.push(
            Node::text(TextSpec::new(album_name, text::BODY_LARGE, secondary))
                .radius(4.0)
                .hover(colors.on_surface.with_alpha(0.08))
                .named(album_name)
                .role(Role::Button)
                .on_click(Act::OpenFullPage(Page::Album {
                    id: album_id.to_owned(),
                    title: album_name.to_owned(),
                }))
                .press_scale(1.0),
        );
    }

    let liked = state.marks.is_liked(&track.id) || state.player.as_ref().is_some_and(|p| p.liked);
    let disliked = state.marks.is_disliked(&track.id) || state.player.as_ref().is_some_and(|p| p.disliked);
    let dl_mark = state
        .marks
        .download_mark(&track.id)
        .or_else(|| state.player.as_ref().is_some_and(|p| p.downloaded).then_some(DownloadMark::Done));

    // Order matches FullPlayer.kt: Download, Like, Dislike.
    let actions = Node::row(vec![
        download_button(track, dl_mark, texts, colors),
        like_button(track, liked, true, texts, colors),
        dislike_button(track, disliked, texts, colors),
    ])
    .align_y(Align::Center);

    Node::row(vec![Node::column(meta).width(Length::Fill(1.0)), actions])
        .gap(8.0)
        .align_y(Align::Center)
        .fill_width()
}

fn bottom_controls(state: &State, colors: &Colors) -> Node<Act> {
    let texts = &state.texts;
    let speed = state.player.as_ref().map_or(1.0, |p| p.speed);
    let sleep = state.player.as_ref().map(|p| &p.sleep);
    let muted = state.volume() <= 0.0;
    let mute_label = texts.get(if muted { Text::DesktopUnmute } else { Text::DesktopMute });

    let mute = Node::stack(vec![Node::icon(
        if muted { IconId::VolumeOff } else { IconId::VolumeUp },
        20.0,
        colors.text_secondary,
    )])
    .centre()
    .size(36.0, 36.0)
    .radius(ROUND)
    .hover(colors.on_surface.with_alpha(0.08))
    .named(mute_label)
    .role(Role::Button)
    .on_click(Act::Mute);

    let volume_pct = (state.volume() * 100.0).round() as u32;
    let volume_slider = Node::new(Kind::Custom(VOLUME))
        .key("volume")
        .named(texts.get(Text::Volume))
        .role(Role::Slider)
        .value_text(format!("{volume_pct}%"))
        .width(Length::Fixed(110.0))
        .height(Length::Fixed(20.0));

    Node::row(vec![
        speed_button(speed, 40.0, texts, colors),
        sleep_button(sleep, 40.0, texts, colors),
        Node::gap_box(16.0, 0.0),
        mute,
        volume_slider,
    ])
    .gap(4.0)
    .align_y(Align::Center)
    .arrange(Arrange::Center)
    .fill_width()
}
