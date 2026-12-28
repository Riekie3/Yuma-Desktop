// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from lyrics/KaraokeStrip.kt and ui/lyrics/KaraokeStrip.kt.

//! Two-line karaoke strip shown above the song name in the full player when the lyrics panel is
//! hidden (window < 1200 dp on the Queue tab): current line word-by-word + next line dimmed.

use yd_bridge::services::LyricsLine;
use yd_ui::node::{Align, Arrange, Node, TextSpec};
use yd_ui::theme::{Colors, text};

use crate::player::lyrics::current_line;
use crate::shell::{Act, State};

/// One word of the line being sung; `lit` once its start time has arrived (`KaraokeStrip.kt`).
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct KaraokeWord {
    pub text: String,
    pub lit: bool,
}

/// The two lines of the karaoke strip at one moment (`KaraokeStrip.kt::KaraokeView`).
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct KaraokeView {
    pub current: Vec<KaraokeWord>,
    pub next: Option<String>,
}

/// Computes the two lines of the strip at `position_ms`, or `None` when there are no lines
/// (`lyrics/KaraokeStrip.kt::karaokeView`).
pub fn karaoke_view(lines: &[LyricsLine], position_ms: i64) -> Option<KaraokeView> {
    if lines.is_empty() {
        return None;
    }
    let index = current_line(lines, position_ms);
    let next_index = match index {
        None => 0,
        Some(i) => i + 1,
    };
    let next =
        lines.get(next_index).map(|l| l.text.as_str()).filter(|s| !s.trim().is_empty()).map(str::to_owned);
    let Some(i) = index else {
        return Some(KaraokeView { current: Vec::new(), next });
    };
    let line = &lines[i];
    let seconds = position_ms as f64 / 1000.0;
    let words = line
        .words
        .as_ref()
        .map(|ws| {
            ws.iter()
                .filter(|w| !w.background)
                .map(|w| KaraokeWord { text: w.text.clone(), lit: seconds >= w.start })
                .collect::<Vec<_>>()
        })
        .filter(|ws| !ws.is_empty())
        .unwrap_or_else(|| vec![KaraokeWord { text: line.text.clone(), lit: true }]);
    Some(KaraokeView { current: words, next })
}

/// Builds the two-line karaoke strip when the current song has synced lyrics and the setting is
/// enabled (`ui/lyrics/KaraokeStrip.kt::KaraokeStrip`).
pub fn build_karaoke_strip(state: &State, colors: &Colors) -> Option<Node<Act>> {
    if !state.karaoke_strip || state.track().is_none() {
        return None;
    }
    let lyrics = state.lyrics.as_ref()?;
    if lyrics.state != "found" || !lyrics.synced {
        return None;
    }
    let view = karaoke_view(&lyrics.lines, state.elapsed_ms)?;
    Some(strip_node(&view, colors))
}

fn strip_node(view: &KaraokeView, colors: &Colors) -> Node<Act> {
    let bright = colors.on_surface;
    let dim = bright.with_alpha(0.4);
    let mut rows = Vec::with_capacity(2);

    if view.current.len() > 1 {
        let spans = view
            .current
            .iter()
            .map(|word| {
                let color = if word.lit { bright } else { dim };
                Node::text(TextSpec::new(word.text.as_str(), text::TITLE_MEDIUM, color).weight(700))
            })
            .collect();
        rows.push(Node::wrap(spans).arrange(Arrange::Center).fill_width());
    } else if let Some(only) = view.current.first() {
        let color = if only.lit { bright } else { dim };
        let mut spec = TextSpec::new(only.text.as_str(), text::TITLE_MEDIUM, color).weight(700).lines(2);
        spec.align = Align::Center;
        rows.push(Node::text(spec).fill_width());
    }

    if let Some(next) = &view.next {
        let mut spec = TextSpec::new(next.as_str(), text::BODY_MEDIUM, dim).lines(1);
        spec.align = Align::Center;
        rows.push(Node::text(spec).fill_width());
    }

    Node::column(rows)
        .key("karaoke-strip")
        .align_x(Align::Center)
        .fill_width()
        .max_width(560.0)
        .min_height(64.0)
        .edges(0.0, 0.0, 0.0, 12.0)
}
