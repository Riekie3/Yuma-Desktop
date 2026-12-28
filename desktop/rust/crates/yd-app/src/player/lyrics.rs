// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/lyrics/LyricsPanel.kt and lyrics/LrcParser.kt.

//! Synchronized and plain lyrics panel: line highlighting, word-by-word lighting, click-to-seek,
//! romanization (Latin letters), translation, refetch, and 5-second manual-scroll follow pause.

use std::rc::Rc;
use std::time::Duration;

use yd_bridge::services::{LyricsLine, LyricsValue};
use yd_ui::controls::{ButtonKind, button, circular_progress};
use yd_ui::icons::IconId;
use yd_ui::node::{Align, Arrange, Length, Node, ROUND, Role, TextSpec};
use yd_ui::theme::{Colors, text};

use crate::shell::{Act, State};
use crate::texts::{Text, Texts};

/// Node key of the lyrics scroll view.
pub const LYRICS_LIST_KEY: &str = "lyrics-list";
/// A line lights up this long before its timestamp (`LyricsPanel.kt::LineLeadMs`).
pub const LINE_LEAD_MS: i64 = 300;
/// Manual scrolling pauses automatic following for this long (`LyricsPanel.kt::FollowAgainAfter`).
pub const FOLLOW_AGAIN_AFTER: Duration = Duration::from_secs(5);
const INSTRUMENTAL_MARK: &str = "• • •";

/// The line being sung at `position_ms`, or `None` before the first line starts
/// (`LyricsPanel.kt::currentLine` + `LrcParser.kt::findCurrentLineIndex`).
pub fn current_line(lines: &[LyricsLine], position_ms: i64) -> Option<usize> {
    if lines.is_empty() {
        return None;
    }
    let target = position_ms.saturating_add(LINE_LEAD_MS);
    let mut low: isize = 0;
    let mut high: isize = lines.len() as isize - 1;
    while low <= high {
        let mid = ((low + high) / 2) as usize;
        if lines[mid].time < target {
            low = mid as isize + 1;
        } else {
            high = mid as isize - 1;
        }
    }
    let index = high.clamp(0, lines.len() as isize - 1) as usize;
    if index == 0 && lines[0].time >= target { None } else { Some(index) }
}

/// Returns `(active_line_index, lit_word_count)` for synced lyrics at `position_ms`. Used by the
/// window tick to redraw lyrics only when a line or timed word actually changes.
pub fn active_lyrics_mark(lyrics: &LyricsValue, position_ms: i64) -> (Option<usize>, usize) {
    if lyrics.state != "found" || !lyrics.synced {
        return (None, 0);
    }
    let idx = current_line(&lyrics.lines, position_ms);
    let lit = idx.and_then(|i| lyrics.lines.get(i)).and_then(|line| line.words.as_ref()).map_or(0, |words| {
        let seconds = position_ms as f64 / 1000.0;
        words.iter().filter(|w| !w.background && seconds >= w.start).count()
    });
    (idx, lit)
}

/// True when the active synced line has multiple word timings that animate during playback.
pub fn has_word_timings(lyrics: &LyricsValue, position_ms: i64) -> bool {
    if lyrics.state != "found" || !lyrics.synced {
        return false;
    }
    current_line(&lyrics.lines, position_ms)
        .and_then(|i| lyrics.lines.get(i))
        .and_then(|line| line.words.as_ref())
        .is_some_and(|words| words.iter().filter(|w| !w.background).count() > 1)
}

/// Builds the lyrics panel using `colors` (always-dark player palette inside the full player)
/// (`LyricsPanel.kt::LyricsPanel`).
pub fn build_lyrics_panel(state: &State, viewport_height: f32, colors: &Colors) -> Node<Act> {
    let texts = &state.texts;
    if state.track().is_none() {
        return centred_quiet(texts.get(Text::TogetherPlaybackEmpty), colors);
    }
    let Some(lyrics) = &state.lyrics else {
        return centred(circular_progress(None, 36.0, 3.0, colors));
    };
    match lyrics.state.as_str() {
        "loading" => centred(circular_progress(None, 36.0, 3.0, colors)),
        "found" => build_found(lyrics, state, viewport_height, colors),
        _ => centred(
            Node::column(vec![
                quiet_text(texts.get(Text::LyricsNotFound), colors),
                button(
                    ButtonKind::Outlined,
                    texts.get(Text::Retry),
                    None,
                    true,
                    Some(Act::LyricsSearchAgain),
                    colors,
                ),
            ])
            .gap(12.0)
            .align_x(Align::Center),
        ),
    }
}

fn build_found(lyrics: &LyricsValue, state: &State, viewport_height: f32, colors: &Colors) -> Node<Act> {
    let texts = &state.texts;
    let position_ms = state.elapsed_ms;
    let current = if lyrics.synced { current_line(&lyrics.lines, position_ms) } else { None };
    let following = state.lyrics_following;

    let mut rows = Vec::with_capacity(lyrics.lines.len() + 1);
    for (index, line) in lyrics.lines.iter().enumerate() {
        rows.push(line_node(line, index, lyrics.synced, current == Some(index), position_ms, colors));
    }
    let bottom_pad = if lyrics.synced { (viewport_height * 0.6).max(160.0) } else { 16.0 };
    rows.push(Node::gap_box(0.0, bottom_pad));

    let list = Node::scroll(rows)
        .key(LYRICS_LIST_KEY)
        .named(texts.get(Text::Lyrics))
        .scroll_bar(colors.on_surface.with_alpha(0.25))
        .edges(0.0, 8.0, 12.0, 0.0)
        .fill_width()
        .fill_height();

    let mut area_layers = vec![list];
    if lyrics.synced && !following {
        let follow = button(
            ButtonKind::Tonal,
            texts.get(Text::DesktopLyricsFollow),
            None,
            true,
            Some(Act::LyricsFollow),
            colors,
        );
        area_layers.push(
            Node::stack(vec![follow])
                .align_x(Align::Center)
                .align_y(Align::End)
                .edges(0.0, 0.0, 0.0, 8.0)
                .fill_width()
                .fill_height(),
        );
    }

    let lines_area = Node::stack(area_layers).fill_width().height(Length::Fill(1.0));
    let toolbar = bottom_toolbar(lyrics.translating.as_str(), texts, colors);
    Node::column(vec![lines_area, toolbar]).fill_width().fill_height()
}

fn line_node(
    line: &LyricsLine,
    index: usize,
    synced: bool,
    current: bool,
    position_ms: i64,
    colors: &Colors,
) -> Node<Act> {
    let bright = colors.on_surface;
    let main_color = if !synced || current { bright } else { bright.with_alpha(0.4) };

    let mut parts = Vec::with_capacity(3);
    let main_style = if synced { text::HEADLINE_SMALL } else { text::BODY_LARGE };

    // Word-by-word lighting when timed words exist on the active synced line.
    let timed_words: Option<Vec<_>> = if synced && current && !line.instrumental {
        line.words.as_ref().and_then(|words| {
            let fg: Vec<_> = words.iter().filter(|w| !w.background).collect();
            (fg.len() > 1).then_some(fg)
        })
    } else {
        None
    };

    if let Some(words) = timed_words {
        let seconds = position_ms as f64 / 1000.0;
        let spans = words
            .into_iter()
            .map(|word| {
                let color = if seconds >= word.start { bright } else { bright.with_alpha(0.4) };
                Node::text(TextSpec::new(word.text.as_str(), main_style, color).weight(700).lines(0))
            })
            .collect();
        parts.push(Node::wrap(spans).fill_width());
    } else {
        let body = if line.instrumental { INSTRUMENTAL_MARK } else { line.text.as_str() };
        let mut spec = TextSpec::new(body, main_style, main_color).lines(0);
        if synced {
            spec = spec.weight(700);
        }
        parts.push(Node::text(spec).fill_width());
    }

    if let Some(latin) = line.romanized.as_deref().filter(|s| !s.is_empty()) {
        let style = if synced { text::TITLE_MEDIUM } else { text::BODY_MEDIUM };
        let alpha = if !synced || current { 0.75 } else { 0.35 };
        parts.push(Node::text(TextSpec::new(latin, style, bright.with_alpha(alpha)).lines(0)).fill_width());
    }

    if let Some(translated) = line.translation.as_deref().filter(|s| !s.is_empty()) {
        let style = if synced { text::BODY_LARGE } else { text::BODY_MEDIUM };
        let alpha = if !synced || current { 1.0 } else { 0.5 };
        parts.push(
            Node::text(TextSpec::new(translated, style, colors.primary.with_alpha(alpha)).lines(0))
                .fill_width(),
        );
    }

    let pad_y = if synced { 8.0 } else { 3.0 };
    let mut inner = Node::column(parts)
        .key(format!("lyrics-line-{index}"))
        .fill_width()
        .padding_xy(8.0, pad_y)
        .radius(8.0)
        .clip();
    if synced {
        let label: Rc<str> =
            if line.instrumental { INSTRUMENTAL_MARK.into() } else { line.text.as_str().into() };
        inner = inner
            .hover(colors.on_surface.with_alpha(0.08))
            .named(label)
            .role(Role::ListItem)
            .selected(current)
            .on_click(Act::LyricsSeek(line.time))
            .press_scale(1.0);
    }
    Node::stack(vec![inner]).padding_xy(8.0, 0.0).fill_width()
}

fn bottom_toolbar(translating: &str, texts: &Texts, colors: &Colors) -> Node<Act> {
    let status = match translating {
        "working" => Node::stack(vec![circular_progress(None, 18.0, 2.0, colors)])
            .edges(8.0, 0.0, 0.0, 0.0)
            .width(Length::Fill(1.0)),
        "failed" => Node::stack(vec![Node::text(TextSpec::new(
            texts.get(Text::TranslationFailed),
            text::BODY_LARGE,
            colors.text_secondary,
        ))])
        .edges(8.0, 0.0, 0.0, 0.0)
        .width(Length::Fill(1.0)),
        _ => Node::stack(vec![]).width(Length::Fill(1.0)),
    };
    let on = translating != "off";
    let mut translate_btn = Node::stack(vec![Node::icon(
        IconId::Translate,
        20.0,
        if on { colors.primary } else { colors.on_surface },
    )])
    .centre()
    .size(40.0, 40.0)
    .radius(ROUND)
    .hover(colors.on_surface.with_alpha(0.08))
    .named(texts.get(Text::TranslateLyrics))
    .role(Role::Button)
    .selected(on)
    .on_click(Act::LyricsToggleTranslate(!on));
    if on {
        translate_btn = translate_btn.background(colors.primary.with_alpha(0.16));
    }

    let refetch_btn = Node::stack(vec![Node::icon(IconId::Sync, 20.0, colors.on_surface)])
        .centre()
        .size(40.0, 40.0)
        .radius(ROUND)
        .hover(colors.on_surface.with_alpha(0.08))
        .named(texts.get(Text::Refetch))
        .role(Role::Button)
        .on_click(Act::LyricsSearchAgain);

    Node::row(vec![status, translate_btn, refetch_btn])
        .arrange(Arrange::End)
        .align_y(Align::Center)
        .padding_xy(8.0, 4.0)
        .fill_width()
}

fn centred(child: Node<Act>) -> Node<Act> {
    Node::stack(vec![child]).centre().padding(24.0).fill_width().fill_height()
}

fn quiet_text(words: &str, colors: &Colors) -> Node<Act> {
    let mut spec = TextSpec::new(words, text::BODY_LARGE, colors.text_secondary).lines(0);
    spec.align = Align::Center;
    Node::text(spec).fill_width()
}

fn centred_quiet(words: &str, colors: &Colors) -> Node<Act> {
    centred(quiet_text(words, colors))
}
