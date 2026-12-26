// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Texts laid out by DirectWrite: one line or several, with "…", kept so that each text is laid
//! out once per style and width. DirectWrite picks a Windows font for the letters ours does not
//! have, and cuts texts between letters, never inside one.

use std::collections::HashMap;
use std::rc::Rc;

use windows::Win32::Graphics::DirectWrite::*;
use windows::core::{Interface, Result};

use crate::geometry::Size;
use crate::layout::MeasureText;
use crate::node::{Align, TextSpec};
use crate::toolkit::Toolkit;

/// Layouts kept of the last two rounds of this many.
const KEPT: usize = 600;
/// "No end": DirectWrite wants a number.
const ENDLESS: f32 = 1.0e6;

/// A text laid out.
pub struct Shaped {
    pub(crate) layout: IDWriteTextLayout,
    /// The widest line.
    pub width: f32,
    /// The lines shown times the line height.
    pub height: f32,
    /// The lines the whole text needs, shown or not.
    pub lines: u32,
    /// Something was left out and "…" stands for it.
    pub trimmed: bool,
    pub(crate) utf16: Vec<u16>,
}

#[derive(Clone, PartialEq, Eq, Hash)]
struct Wanted {
    text: Rc<str>,
    /// Size, line height and letter spacing.
    style: [u32; 3],
    weight: u16,
    max_lines: u32,
    width: u32,
    align: Align,
    right_to_left: bool,
    locale: Option<(&'static str, &'static str)>,
    /// The parts in another weight: they change the width.
    weights: Vec<(usize, usize, u16)>,
    underline: bool,
}

#[derive(Default)]
pub(crate) struct Kept {
    new: HashMap<Wanted, Rc<Shaped>>,
    old: HashMap<Wanted, Rc<Shaped>>,
    /// How many were ever made.
    made: u64,
}

impl Kept {
    pub(crate) fn clear(&mut self) {
        self.new.clear();
        self.old.clear();
    }

    fn get(&mut self, wanted: &Wanted) -> Option<Rc<Shaped>> {
        if let Some(found) = self.new.get(wanted) {
            return Some(found.clone());
        }
        let found = self.old.remove(wanted)?;
        self.put(wanted.clone(), found.clone());
        Some(found)
    }

    fn put(&mut self, wanted: Wanted, shaped: Rc<Shaped>) {
        if self.new.len() >= KEPT {
            self.old = std::mem::take(&mut self.new);
        }
        self.new.insert(wanted, shaped);
    }
}

/// The byte places a caret may stand at: the edges of the clusters DirectWrite makes of `text`,
/// so never inside an emoji of several parts or between a letter and its accent. Starts with 0 and
/// ends with `text.len()`.
pub fn cluster_boundaries(text: &str) -> Vec<usize> {
    thread_local! {
        static PLAIN: Option<(IDWriteFactory, IDWriteTextFormat)> = plain();
    }
    let lengths = PLAIN.with(|plain| {
        let (write, format) = plain.as_ref()?;
        cluster_lengths(write, format, text).ok()
    });
    let mut edges = vec![0];
    let (mut units, mut bytes) = (0, 0);
    let mut letters = text.chars();
    for length in lengths.unwrap_or_default() {
        units += usize::from(length);
        while units > 0 {
            let Some(letter) = letters.next() else { break };
            units = units.saturating_sub(letter.len_utf16());
            bytes += letter.len_utf8();
        }
        // A line break of two characters is one step.
        let inside_break = text[..bytes].ends_with('\r') && text[bytes..].starts_with('\n');
        if bytes > edges.last().copied().unwrap_or(0) && !inside_break {
            edges.push(bytes);
        }
    }
    if edges.last() != Some(&text.len()) {
        // DirectWrite failed: by characters.
        return text.char_indices().map(|(place, _)| place).chain([text.len()]).collect();
    }
    edges
}

fn plain() -> Option<(IDWriteFactory, IDWriteTextFormat)> {
    // SAFETY: plain factory calls with static strings.
    unsafe {
        let write: IDWriteFactory = DWriteCreateFactory(DWRITE_FACTORY_TYPE_SHARED).ok()?;
        let format = write
            .CreateTextFormat(
                windows::core::w!("Segoe UI"),
                None,
                DWRITE_FONT_WEIGHT_NORMAL,
                DWRITE_FONT_STYLE_NORMAL,
                DWRITE_FONT_STRETCH_NORMAL,
                13.0,
                windows::core::w!("en"),
            )
            .ok()?;
        Some((write, format))
    }
}

/// The length of each cluster, in UTF-16 units.
fn cluster_lengths(write: &IDWriteFactory, format: &IDWriteTextFormat, text: &str) -> Result<Vec<u16>> {
    let utf16: Vec<u16> = text.encode_utf16().collect();
    // SAFETY: the text and the format live through the calls; the buffer has the size asked for.
    unsafe {
        let layout = write.CreateTextLayout(&utf16, format, ENDLESS, ENDLESS)?;
        let mut count = 0;
        // The first call only counts and "fails" for want of room.
        let _ = layout.GetClusterMetrics(None, &mut count);
        let mut each = vec![DWRITE_CLUSTER_METRICS::default(); count as usize];
        layout.GetClusterMetrics(Some(&mut each), &mut count)?;
        Ok(each.iter().map(|cluster| cluster.length).collect())
    }
}

/// True when the first letter with a direction of its own runs from right to left.
pub fn starts_right_to_left(text: &str) -> Option<bool> {
    text.chars().find_map(|letter| match letter {
        // Hebrew, Arabic and their presentation forms.
        '\u{0590}'..='\u{08FF}' | '\u{FB1D}'..='\u{FDFF}' | '\u{FE70}'..='\u{FEFF}' => {
            letter.is_alphabetic().then_some(true)
        }
        _ => letter.is_alphabetic().then_some(false),
    })
}

/// A byte place of `text` as a place in its UTF-16 form.
fn utf16_place(text: &str, byte: usize) -> u32 {
    let mut end = byte.min(text.len());
    while !text.is_char_boundary(end) {
        end -= 1;
    }
    text[..end].encode_utf16().count() as u32
}

pub(crate) fn utf16_range(text: &str, start: usize, end: usize) -> DWRITE_TEXT_RANGE {
    let from = utf16_place(text, start);
    DWRITE_TEXT_RANGE { startPosition: from, length: utf16_place(text, end).saturating_sub(from) }
}

impl Toolkit {
    /// The text laid out `width` wide (none: as wide as it likes). `right_to_left` is the
    /// direction of the window: `Align::Start` is its right side then.
    pub fn shape(&self, spec: &TextSpec, width: Option<f32>, right_to_left: bool) -> Result<Rc<Shaped>> {
        let wanted = Wanted {
            text: spec.text.clone(),
            style: [spec.style.size, spec.style.line_height, spec.style.letter_spacing].map(f32::to_bits),
            weight: spec.style.weight,
            max_lines: spec.max_lines,
            width: width.map_or(u32::MAX, f32::to_bits),
            // Neither matters while there is no width to stand in.
            align: if width.is_some() { spec.align } else { Align::Start },
            right_to_left: width.is_some() && right_to_left,
            locale: spec.locale,
            weights: spec
                .spans
                .iter()
                .filter_map(|span| Some((span.start, span.end, span.weight?)))
                .collect(),
            underline: spec.underline,
        };
        if let Some(found) = self.kept.borrow_mut().get(&wanted) {
            return Ok(found);
        }
        let shaped = Rc::new(self.make(spec, width, right_to_left)?);
        let mut kept = self.kept.borrow_mut();
        kept.made += 1;
        kept.put(wanted, shaped.clone());
        Ok(shaped)
    }

    /// How many layouts were made since the start.
    pub fn layouts_made(&self) -> u64 {
        self.kept.borrow().made
    }

    fn make(&self, spec: &TextSpec, width: Option<f32>, right_to_left: bool) -> Result<Shaped> {
        let style = spec.style;
        let utf16: Vec<u16> = spec.text.encode_utf16().collect();
        let format = self.text_format(style.size, style.weight, spec.locale)?;
        let box_width = width.map_or(ENDLESS, |width| width.max(0.0));
        let box_height = match spec.max_lines {
            0 => ENDLESS,
            lines => lines as f32 * style.line_height + 0.5,
        };
        // SAFETY: the text, the format and the sign live through the calls; all ranges are
        // inside the text or ignored.
        unsafe {
            let layout = self.write.CreateTextLayout(&utf16, &format, box_width, box_height)?;
            if spec.max_lines == 1 {
                layout.SetWordWrapping(DWRITE_WORD_WRAPPING_NO_WRAP)?;
            }
            if width.is_some() && spec.max_lines != 0 {
                let sign = self.write.CreateEllipsisTrimmingSign(&format)?;
                let trimming = DWRITE_TRIMMING {
                    granularity: DWRITE_TRIMMING_GRANULARITY_CHARACTER,
                    delimiter: 0,
                    delimiterCount: 0,
                };
                layout.SetTrimming(&trimming, &sign)?;
            }
            layout.SetLineSpacing(
                DWRITE_LINE_SPACING_METHOD_UNIFORM,
                style.line_height,
                // Where the letters stand within the line.
                style.line_height / 2.0 + style.size * 0.34,
            )?;
            if let Ok(layout) = layout.cast::<IDWriteTextLayout1>() {
                let all = DWRITE_TEXT_RANGE { startPosition: 0, length: utf16.len() as u32 };
                layout.SetCharacterSpacing(0.0, style.letter_spacing, 0.0, all)?;
            }
            let runs_left = starts_right_to_left(&spec.text).unwrap_or(right_to_left);
            if runs_left {
                layout.SetReadingDirection(DWRITE_READING_DIRECTION_RIGHT_TO_LEFT)?;
            }
            if width.is_some() {
                let alignment = match spec.align {
                    Align::Center => DWRITE_TEXT_ALIGNMENT_CENTER,
                    align => {
                        // "Leading" is the side the text's own direction starts on.
                        let wanted_right = (align == Align::Start) == right_to_left;
                        if wanted_right == runs_left {
                            DWRITE_TEXT_ALIGNMENT_LEADING
                        } else {
                            DWRITE_TEXT_ALIGNMENT_TRAILING
                        }
                    }
                };
                layout.SetTextAlignment(alignment)?;
            }
            for span in &spec.spans {
                if let Some(weight) = span.weight {
                    let range = utf16_range(&spec.text, span.start, span.end);
                    layout.SetFontWeight(DWRITE_FONT_WEIGHT(i32::from(weight)), range)?;
                }
            }
            if spec.underline {
                let all = DWRITE_TEXT_RANGE { startPosition: 0, length: utf16.len() as u32 };
                layout.SetUnderline(true, all)?;
            }
            let mut metrics = DWRITE_TEXT_METRICS::default();
            layout.GetMetrics(&mut metrics)?;
            let lines = metrics.lineCount.max(1);
            let shown = if spec.max_lines == 0 { lines } else { lines.min(spec.max_lines) };
            let mut count = 0;
            // The first call only counts and "fails" for want of room.
            let _ = layout.GetLineMetrics(None, &mut count);
            let mut each = vec![DWRITE_LINE_METRICS::default(); count as usize];
            layout.GetLineMetrics(Some(&mut each), &mut count)?;
            let trimmed = each.iter().any(|line| line.isTrimmed.as_bool());
            Ok(Shaped {
                width: metrics.widthIncludingTrailingWhitespace,
                height: shown as f32 * style.line_height,
                lines,
                trimmed,
                layout,
                utf16,
            })
        }
    }
}

/// Measures with DirectWrite, for the layout of the window and of pictures.
pub struct Measurer<'a> {
    pub toolkit: &'a Toolkit,
    pub right_to_left: bool,
}

impl MeasureText for Measurer<'_> {
    fn measure(&mut self, spec: &TextSpec, width: Option<f32>) -> Size {
        match self.toolkit.shape(spec, width, self.right_to_left) {
            Ok(shaped) => Size {
                width: width.map_or(shaped.width, |width| shaped.width.min(width)),
                height: shaped.height,
            },
            // Out of memory or a broken font: the node gets its line and no width.
            Err(_) => Size { width: 0.0, height: spec.style.line_height },
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::theme::{Color, text};

    const LONG: &str = "A very long song title that cannot possibly fit into a narrow row of a list";

    fn spec(words: &str) -> TextSpec {
        TextSpec::new(words, text::BODY_LARGE, Color::default())
    }

    #[test]
    fn a_text_is_laid_out_once_per_style_and_width() {
        let toolkit = Toolkit::new().expect("a toolkit");
        let first = toolkit.shape(&spec("Play"), None, false).expect("shaped");
        let again = toolkit.shape(&spec("Play"), None, false).expect("shaped");
        assert!(Rc::ptr_eq(&first, &again));
        assert_eq!(toolkit.layouts_made(), 1);
        toolkit.shape(&spec("Play"), Some(100.0), false).expect("shaped");
        toolkit.shape(&spec("Play").weight(700), None, false).expect("shaped");
        assert_eq!(toolkit.layouts_made(), 3);
        // The colour changes nothing about the places.
        let mut red = spec("Play");
        red.color = Color::argb(0xFFFF_0000);
        toolkit.shape(&red, None, false).expect("shaped");
        assert_eq!(toolkit.layouts_made(), 3);
        // Another language may mean another font.
        toolkit.set_language("ja", "JP");
        toolkit.shape(&spec("Play"), None, false).expect("shaped");
        assert_eq!(toolkit.layouts_made(), 4);
    }

    #[test]
    fn one_line_ends_in_dots_when_it_does_not_fit() {
        let toolkit = Toolkit::new().expect("a toolkit");
        let free = toolkit.shape(&spec(LONG), None, false).expect("shaped");
        assert!(!free.trimmed && free.lines == 1 && free.width > 400.0, "{}", free.width);
        let narrow = toolkit.shape(&spec(LONG), Some(200.0), false).expect("shaped");
        assert!(narrow.trimmed && narrow.lines == 1 && narrow.width <= 200.0, "{}", narrow.width);
        assert_eq!(narrow.height, 24.0);
        // Its own width, rounded up, cuts nothing.
        let exact = toolkit.shape(&spec(LONG), Some(free.width.ceil()), false).expect("shaped");
        assert!(!exact.trimmed);
    }

    #[test]
    fn several_lines_stop_at_the_last_one_allowed_with_dots() {
        let toolkit = Toolkit::new().expect("a toolkit");
        let all = toolkit.shape(&spec(LONG).lines(0), Some(150.0), false).expect("shaped");
        assert!(all.lines > 2 && !all.trimmed, "{}", all.lines);
        assert_eq!(all.height, all.lines as f32 * 24.0);
        let two = toolkit.shape(&spec(LONG).lines(2), Some(150.0), false).expect("shaped");
        assert!(two.trimmed, "no dots on the second line");
        assert_eq!(two.height, 48.0);
    }

    #[test]
    fn the_direction_comes_from_the_first_letter() {
        assert_eq!(starts_right_to_left("12. Yuma"), Some(false));
        assert_eq!(starts_right_to_left("(שלום) world"), Some(true));
        assert_eq!(starts_right_to_left("مرحبا"), Some(true));
        assert_eq!(starts_right_to_left("1:23 — …"), None);
    }

    #[test]
    fn byte_places_become_utf16_places() {
        let words = "a€𝄞b";
        // a: 1 byte, €: 3 bytes, the clef: 4 bytes and 2 units.
        let range = utf16_range(words, 1, 8);
        assert_eq!((range.startPosition, range.length), (1, 3));
        // Inside a letter counts as before it; past the end as the end.
        assert_eq!(utf16_range(words, 2, 99).startPosition, 1);
        assert_eq!(utf16_range(words, 2, 99).length, 4);
    }
}
