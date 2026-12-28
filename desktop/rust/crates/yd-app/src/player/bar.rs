// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/shell/NowPlayingBar.kt and ui/shell/PlayerMenus.kt (buttons).

//! The now-playing bar along the bottom of the window, plus reusable transport, seek,
//! volume, speed and sleep controls shared with the full player (R5.6).

use std::rc::Rc;
use std::time::{Duration, Instant};

use yd_bridge::messages::{PositionValue, RepeatMode, SleepValue};
use yd_ui::controls::circular_progress;
use yd_ui::icons::IconId;
use yd_ui::node::{Align, Arrange, CoverSpec, Length, Node, ROUND, Role, TextSpec};
use yd_ui::theme::{Color, Colors, text};

use crate::pages::DownloadMark;
use crate::pages::items::{dislike_button, download_button, like_button};
use crate::shell::{Act, SEEK, State, VOLUME, clock, collapsed};
use crate::texts::{Text, Texts};

/// How long to ignore stale pre-seek position reports from the brain (Gate A #7).
const SEEK_GUARD_WINDOW: Duration = Duration::from_millis(1_500);
/// Distance (ms) within which an incoming position report confirms the seek landed.
const SEEK_LANDED_MS: i64 = 1_500;

/// Prevents the seek bar from flicking back to the pre-seek position while the brain processes
/// `PlayerCommand::Seek` (Gate A #7).
#[derive(Clone, Debug, Default)]
pub struct SeekGuard {
    pending: Option<(i64, Instant)>,
}

impl SeekGuard {
    /// Updates optimistic playback position immediately and arms the stale-report guard.
    pub fn on_seek(
        &mut self,
        target_ms: i64,
        position: &mut Option<PositionValue>,
        elapsed_ms: &mut i64,
        now_unix_ms: i64,
        now: Instant,
    ) {
        *elapsed_ms = target_ms;
        if let Some(pos) = position {
            pos.position_ms = target_ms;
            pos.at_ms = now_unix_ms;
        }
        self.pending = Some((target_ms, now));
    }

    /// Returns `false` when `incoming` looks like an in-flight pre-seek report that should be
    /// ignored so the seek bar does not jump backwards.
    pub fn accept(&mut self, incoming: &PositionValue, now: Instant) -> bool {
        let Some((target, since)) = self.pending else { return true };
        if now.saturating_duration_since(since) >= SEEK_GUARD_WINDOW {
            self.pending = None;
            return true;
        }
        if (incoming.position_ms - target).abs() <= SEEK_LANDED_MS {
            self.pending = None;
            return true;
        }
        false
    }

    pub fn reset(&mut self) {
        self.pending = None;
    }
}

/// Formats playback speed as in `PlayerMenus.kt::speedLabel`: `1.0` -> `"1×"`, `1.25` -> `"1.25×"`.
pub fn speed_label(speed: f32) -> String {
    let raw = format!("{speed}");
    let trimmed = raw.strip_suffix(".0").unwrap_or(&raw);
    format!("{trimmed}×")
}

/// Maps a brain problem code to its localized error message (`NowPlayingBar.kt::PlaybackProblem.message`).
pub fn problem_text(problem: &str) -> Text {
    match problem {
        "bot_check" => Text::DesktopErrorBotCheck,
        "sign_in_required" => Text::DesktopErrorSignIn,
        "unavailable" => Text::DesktopErrorUnavailable,
        "network" => Text::DesktopErrorNetwork,
        "no_stream" => Text::DesktopErrorNoStream,
        _ => Text::DesktopErrorPlayer,
    }
}

/// Speed button: icon at 1×, primary bold label otherwise (`PlayerMenus.kt::SpeedButton`).
pub fn speed_button(speed: f32, size: f32, texts: &Texts, colors: &Colors) -> Node<Act> {
    let title = texts.get(Text::PlaybackSpeedLabel);
    let content = if (speed - 1.0).abs() < 0.001 {
        Node::icon(IconId::Speed, 20.0, colors.text_secondary)
    } else {
        Node::text(TextSpec::new(speed_label(speed), text::LABEL_SMALL, colors.primary).weight(700))
    };
    Node::stack(vec![content])
        .key("speed")
        .centre()
        .size(size, 36.0)
        .radius(ROUND)
        .hover(colors.on_surface.with_alpha(0.08))
        .named(title)
        .role(Role::Button)
        .on_click(Act::OpenSpeedMenu)
}

/// Sleep timer button: lit in primary when active (`PlayerMenus.kt::SleepButton`).
pub fn sleep_button(sleep: Option<&SleepValue>, size: f32, texts: &Texts, colors: &Colors) -> Node<Act> {
    let active = sleep.is_some_and(|s| s.mode != "off");
    let tint = if active { colors.primary } else { colors.text_secondary };
    Node::stack(vec![Node::icon(IconId::IcSleepTimer, 20.0, tint)])
        .key("sleep")
        .centre()
        .size(size, 36.0)
        .radius(ROUND)
        .hover(colors.on_surface.with_alpha(0.08))
        .named(texts.get(Text::SleepTimer))
        .role(Role::Button)
        .selected(active)
        .on_click(Act::OpenSleepMenu)
}

fn bar_button(icon: IconId, label: &str, enabled: bool, size: f32, act: Act, colors: &Colors) -> Node<Act> {
    let tint = if enabled { colors.on_surface } else { colors.on_surface.with_alpha(0.38) };
    let mut node = Node::stack(vec![Node::icon(icon, size * 2.0 / 3.0, tint)])
        .centre()
        .size(size, size)
        .radius(ROUND)
        .named(label)
        .role(Role::Button)
        .disabled(!enabled);
    if enabled {
        node = node.hover(colors.on_surface.with_alpha(0.08)).on_click(act);
    }
    node
}

fn toggle_button(
    icon: IconId,
    label: &str,
    active: bool,
    width: f32,
    height: f32,
    act: Act,
    colors: &Colors,
) -> Node<Act> {
    let tint = if active { colors.primary } else { colors.text_secondary };
    Node::stack(vec![Node::icon(icon, height * 0.55, tint)])
        .centre()
        .size(width, height)
        .radius(ROUND)
        .hover(colors.on_surface.with_alpha(0.08))
        .named(label)
        .role(Role::Button)
        .selected(active)
        .on_click(act)
}

fn play_button(
    shows_pause: bool,
    loading: bool,
    enabled: bool,
    size: f32,
    texts: &Texts,
    colors: &Colors,
) -> Node<Act> {
    let (bg, fg) = if enabled {
        (colors.primary, colors.on_primary)
    } else {
        (colors.on_surface.with_alpha(0.12), colors.on_surface.with_alpha(0.38))
    };
    let label = texts.get(if shows_pause { Text::WidgetPause } else { Text::Play });
    let mut btn =
        Node::stack(vec![Node::icon(if shows_pause { IconId::Pause } else { IconId::Play }, size * 0.6, fg)])
            .centre()
            .size(size, size)
            .radius(ROUND)
            .background(bg)
            .named(label)
            .role(Role::Button)
            .disabled(!enabled);
    if enabled {
        btn = btn.on_click(Act::PlayPause);
    }
    let outer = size + 8.0;
    let mut layers = vec![btn];
    if loading {
        layers.push(circular_progress(None, outer, 2.0, colors).named(texts.get(Text::DesktopLoadingSong)));
    }
    Node::stack(layers).centre().size(outer, outer)
}

/// Shuffle, previous, play/pause (with loading ring), next and repeat (`NowPlayingBar.kt::TransportRow`).
pub fn transport_row(state: &State, large: bool) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let track_present = state.track().is_some();
    let queue = state.queue.as_ref();
    let shuffled = queue.is_some_and(|q| q.shuffled);
    let repeat = queue.map_or(RepeatMode::Off, |q| q.repeat);
    let has_next = queue.is_some_and(|q| q.has_next);
    let shows_pause = state.player.as_ref().is_some_and(|p| p.shows_pause);
    let loading = state.player.as_ref().is_some_and(|p| matches!(p.status.as_str(), "loading" | "buffering"));

    let button_size = if large { 48.0 } else { 36.0 };
    let play_size = if large { 64.0 } else { 40.0 };
    let gap = if large { 12.0 } else { 4.0 };

    let shuffle_label = texts.get(if shuffled { Text::DesktopShuffleOn } else { Text::Shuffle });
    let repeat_icon = if repeat == RepeatMode::One { IconId::RepeatOne } else { IconId::Repeat };
    let repeat_label = texts.get(match repeat {
        RepeatMode::Off => Text::RepeatModeOff,
        RepeatMode::All => Text::RepeatModeAll,
        RepeatMode::One => Text::RepeatModeOne,
    });

    Node::row(vec![
        toggle_button(
            IconId::Shuffle,
            shuffle_label,
            shuffled,
            button_size,
            button_size,
            Act::Shuffle,
            colors,
        ),
        bar_button(
            IconId::SkipPrevious,
            texts.get(Text::WidgetPrevious),
            track_present,
            button_size,
            Act::Previous,
            colors,
        ),
        play_button(shows_pause, loading, track_present, play_size, texts, colors),
        bar_button(IconId::SkipNext, texts.get(Text::Next), has_next, button_size, Act::Next, colors),
        toggle_button(
            repeat_icon,
            repeat_label,
            repeat != RepeatMode::Off,
            button_size,
            button_size,
            Act::Repeat,
            colors,
        ),
    ])
    .gap(gap)
    .align_y(Align::Center)
}

fn time_label(ms: i64, end_aligned: bool, secondary: Color) -> Node<Act> {
    let text_node = Node::text(TextSpec::new(clock(ms), text::LABEL_SMALL, secondary));
    Node::row(vec![text_node])
        .arrange(if end_aligned { Arrange::End } else { Arrange::Start })
        .align_y(Align::Center)
        .width(Length::Fixed(48.0))
}

/// Position, seek slider and duration (`NowPlayingBar.kt::SeekRow`).
pub fn seek_row(state: &State) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let enabled = state.seek_enabled();
    let shown = state.scrub.map_or(state.elapsed_ms, |part| (part as f64 * state.duration_ms as f64) as i64);
    let slider = Node::new(yd_ui::node::Kind::Custom(SEEK))
        .key("seek")
        .named(texts.get(Text::DesktopSeek))
        .role(Role::Slider)
        .disabled(!enabled)
        .value_text(clock(shown))
        .width(Length::Fill(1.0))
        .height(Length::Fixed(20.0));
    Node::row(vec![
        time_label(shown, true, colors.text_secondary),
        slider,
        time_label(state.duration_ms, false, colors.text_secondary),
    ])
    .gap(8.0)
    .align_y(Align::Center)
    .fill_width()
    .max_width(640.0)
}

/// Builds the full now-playing bar (`NowPlayingBar.kt`).
pub fn build_player_bar(state: &State, window_width: f32) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let secondary = colors.text_secondary;
    let track = state.track();
    let narrow = collapsed(yd_ui::geometry::Size { width: window_width, height: 0.0 });

    // Left: SongInfo (cover + title/artist or error + Like + Dislike + Download).
    let mut cover = Node::new(yd_ui::node::Kind::Cover(CoverSpec {
        url: track.and_then(|t| t.thumbnail_url.as_deref()).map(Rc::from),
        background: colors.surface_container_highest,
        icon: secondary,
    }))
    .key("bar-cover")
    .size(56.0, 56.0)
    .radius(10.0);
    if track.is_some() {
        cover = cover
            .named(texts.get(Text::NowPlaying))
            .role(Role::Button)
            .on_click(Act::OpenFullPlayer)
            .press_scale(1.0);
    }

    let mut info_parts = vec![cover, Node::gap_box(12.0, 0.0)];
    match track {
        None => {
            info_parts.push(Node::text(TextSpec::new(
                texts.get(Text::TogetherPlaybackEmpty),
                text::BODY_MEDIUM,
                secondary,
            )));
        }
        Some(track) => {
            let problem = state.player.as_ref().and_then(|p| p.problem.as_deref());
            let title = Node::text(TextSpec::new(track.title.as_str(), text::BODY_LARGE, colors.on_surface))
                .radius(6.0)
                .on_click(Act::OpenFullPlayer)
                .press_scale(1.0);
            let under = match problem.map(problem_text) {
                Some(text_of) => {
                    Node::text(TextSpec::new(texts.get(text_of), text::BODY_SMALL, colors.error).lines(2))
                }
                None => Node::text(TextSpec::new(track.artists.as_str(), text::BODY_SMALL, secondary)),
            };
            info_parts.push(Node::column(vec![title, under]));
            info_parts.push(Node::gap_box(4.0, 0.0));
            let liked = state.marks.is_liked(&track.id) || state.player.as_ref().is_some_and(|p| p.liked);
            let disliked =
                state.marks.is_disliked(&track.id) || state.player.as_ref().is_some_and(|p| p.disliked);
            let dl_mark = state.marks.download_mark(&track.id).or_else(|| {
                state.player.as_ref().is_some_and(|p| p.downloaded).then_some(DownloadMark::Done)
            });
            info_parts.push(like_button(track, liked, true, texts, colors));
            info_parts.push(dislike_button(track, disliked, texts, colors));
            info_parts.push(download_button(track, dl_mark, texts, colors));
        }
    }
    let info = Node::row(info_parts).align_y(Align::Center).width(Length::Fill(1.0));

    // Middle: TransportRow + SeekRow (up to 640 dp wide).
    let middle = Node::column(vec![transport_row(state, false), seek_row(state)])
        .align_x(Align::Center)
        .padding_xy(12.0, 0.0)
        .width(Length::Fill(1.6));

    // Right: Speed, Sleep, Queue, Open full player, Mute, Volume slider.
    // Slightly tighter button width below 1000 dp guarantees the volume slider stays >= 60 dp
    // inside a 900 dp window (`PlayerMenusUiTest`).
    let btn_w = if narrow { 34.0 } else { 36.0 };
    let speed = state.player.as_ref().map_or(1.0, |p| p.speed);
    let sleep = state.player.as_ref().map(|p| &p.sleep);
    let muted = state.volume() <= 0.0;
    let mute_label = texts.get(if muted { Text::DesktopUnmute } else { Text::DesktopMute });
    let mute = Node::stack(vec![Node::icon(
        if muted { IconId::VolumeOff } else { IconId::VolumeUp },
        20.0,
        secondary,
    )])
    .centre()
    .size(btn_w, 36.0)
    .radius(ROUND)
    .hover(colors.on_surface.with_alpha(0.08))
    .named(mute_label)
    .role(Role::Button)
    .on_click(Act::Mute);

    let volume_pct = (state.volume() * 100.0).round() as u32;
    let volume_slider = Node::new(yd_ui::node::Kind::Custom(VOLUME))
        .key("volume")
        .named(texts.get(Text::Volume))
        .role(Role::Slider)
        .value_text(format!("{volume_pct}%"))
        .width(Length::Fill(1.0))
        .min_width(60.0)
        .max_width(110.0)
        .height(Length::Fixed(20.0));

    let right = Node::row(vec![
        speed_button(speed, btn_w, texts, colors),
        sleep_button(sleep, btn_w, texts, colors),
        toggle_button(
            IconId::QueueMusic,
            texts.get(Text::Queue),
            state.queue_open,
            btn_w,
            36.0,
            Act::Queue,
            colors,
        ),
        toggle_button(
            IconId::ExpandLess,
            texts.get(Text::NowPlaying),
            false,
            btn_w,
            36.0,
            Act::OpenFullPlayer,
            colors,
        ),
        mute,
        volume_slider,
    ])
    .align_y(Align::Center)
    .arrange(Arrange::End)
    .width(Length::Fill(1.0));

    Node::row(vec![info, middle, right])
        .align_y(Align::Center)
        .padding_xy(14.0, 0.0)
        .fill_width()
        .fill_height()
}
