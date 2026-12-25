// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// The keys and the mouse come from the owner's TaskIsland 2.0.0 (ti-ui/src/controls/textbox.rs);
// the look is Material's outlined text field, as ui/settings/SettingsRows.kt uses it.

//! Text boxes (step R3.1). A box is a node ([`crate::node::InputSpec`]); what is typed into it,
//! its caret, selection and undo are kept here, by the node, from one build to the next.
//!
//! The words belong to the window while they are typed: the program's `value` takes their place
//! only when its `revision` went up.

use std::collections::{HashMap, HashSet};
use std::rc::Rc;

use windows::Win32::Graphics::DirectWrite::*;
use windows::core::{Interface, Result};

use crate::canvas::Canvas;
use crate::edit::{Editor, Source};
use crate::geometry::{Point, Rect};
use crate::input::{Mods, key};
use crate::node::{Fill, INPUT_AROUND, INPUT_LINE, InputSpec, TextSpec};
use crate::text::starts_right_to_left;
use crate::theme::{shapes, text};
use crate::toolkit::Toolkit;

/// Room at the left and right of the text, and between a button at the end and the edge.
const SIDE: f32 = 16.0;
pub(crate) const TRAILING_GAP: f32 = 4.0;
const CARET_WIDTH: f32 = 2.0;
const SELECTION_ALPHA: f32 = 0.4;
/// "No end": DirectWrite wants a number.
const ENDLESS: f32 = 1.0e6;
/// What stands for a letter of a secret.
const DOT: char = '•';

/// Where the words come from and go to, so that tests never touch the real clipboard.
pub trait Clipboard {
    fn get(&mut self, owner: isize) -> Option<String>;
    fn set(&mut self, owner: isize, text: &str) -> bool;
}

struct SystemClipboard;

impl Clipboard for SystemClipboard {
    fn get(&mut self, owner: isize) -> Option<String> {
        yd_win::clipboard::get_text(owner)
    }

    fn set(&mut self, owner: isize, text: &str) -> bool {
        yd_win::clipboard::set_text(owner, text)
    }
}

/// What a menu can do with a box (the menu itself comes with R3.4).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum EditCommand {
    Cut,
    Copy,
    Paste,
    SelectAll,
}

/// What painting shows of a box. The text is what is seen: dots for a secret.
#[derive(Clone, Debug, PartialEq)]
pub struct BoxLook {
    pub text: Rc<str>,
    /// The selection and the caret, as byte places of `text`.
    pub selection: (usize, usize),
    pub caret: usize,
    /// How far the words are moved out of the box.
    pub scroll: Point,
    pub focused: bool,
    pub caret_on: bool,
}

/// What the box draws for what it holds: the text itself, or a dot for each letter.
fn shown(text: &str, secret: bool) -> String {
    if secret { text.chars().map(|_| DOT).collect() } else { text.to_owned() }
}

/// A byte place of the text as a byte place of what is shown.
fn to_shown(text: &str, at: usize, secret: bool) -> usize {
    if secret { text[..at].chars().count() * DOT.len_utf8() } else { at }
}

fn from_shown(text: &str, at: usize, secret: bool) -> usize {
    if !secret {
        return at;
    }
    let letters = at / DOT.len_utf8();
    text.char_indices().nth(letters).map_or(text.len(), |(place, _)| place)
}

/// The edge of the box and the room of the words in it, for a node at `rect`. `trailing` is the
/// width of what stands at the end.
fn frame(spec: &InputSpec, rect: Rect, trailing: f32, right_to_left: bool) -> (Rect, Rect) {
    let edge = Rect::new(rect.x, rect.y + spec.top(), rect.width, spec.box_height());
    let end = if trailing > 0.0 { trailing + 2.0 * TRAILING_GAP } else { SIDE };
    let left = if right_to_left { end } else { SIDE };
    let words = Rect::new(
        edge.x + left,
        edge.y + INPUT_AROUND,
        (edge.width - SIDE - end).max(1.0),
        edge.height - 2.0 * INPUT_AROUND,
    );
    (edge, words)
}

/// Where the line starts that DirectWrite's box of letters at `y` belongs to.
fn line_top(y: f32) -> f32 {
    (y / INPUT_LINE).round() * INPUT_LINE
}

/// The words of a box laid out: one line as long as it is, or lines that wrap.
struct Lines {
    layout: IDWriteTextLayout,
    text: String,
    width: f32,
    height: f32,
}

impl Lines {
    fn new(toolkit: &Toolkit, shown: String, room: f32, wraps: bool, right_to_left: bool) -> Result<Self> {
        let style = text::BODY_LARGE;
        let utf16: Vec<u16> = shown.encode_utf16().collect();
        let format = toolkit.text_format(style.size, style.weight, None)?;
        // SAFETY: the text and the format live through the calls.
        unsafe {
            let layout = toolkit.write.CreateTextLayout(&utf16, &format, room, ENDLESS)?;
            if !wraps {
                layout.SetWordWrapping(DWRITE_WORD_WRAPPING_NO_WRAP)?;
            }
            layout.SetLineSpacing(
                DWRITE_LINE_SPACING_METHOD_UNIFORM,
                style.line_height,
                style.line_height / 2.0 + style.size * 0.34,
            )?;
            if let Ok(layout) = layout.cast::<IDWriteTextLayout1>() {
                let all = DWRITE_TEXT_RANGE { startPosition: 0, length: utf16.len() as u32 };
                layout.SetCharacterSpacing(0.0, style.letter_spacing, 0.0, all)?;
            }
            if starts_right_to_left(&shown).unwrap_or(right_to_left) {
                layout.SetReadingDirection(DWRITE_READING_DIRECTION_RIGHT_TO_LEFT)?;
            }
            let mut metrics = DWRITE_TEXT_METRICS::default();
            layout.GetMetrics(&mut metrics)?;
            let mut width = room;
            if !wraps && metrics.widthIncludingTrailingWhitespace > room {
                width = metrics.widthIncludingTrailingWhitespace;
                layout.SetMaxWidth(width)?;
            }
            let height = metrics.lineCount.max(1) as f32 * style.line_height;
            Ok(Self { layout, text: shown, width, height })
        }
    }

    fn units(&self, byte: usize) -> u32 {
        self.text[..byte].encode_utf16().count() as u32
    }

    /// Where the caret stands before the byte place `at`.
    fn caret(&self, at: usize) -> Rect {
        let (mut x, mut y) = (0.0, 0.0);
        let mut metrics = DWRITE_HIT_TEST_METRICS::default();
        // SAFETY: a live layout and three values of ours.
        let found =
            unsafe { self.layout.HitTestTextPosition(self.units(at), false, &mut x, &mut y, &mut metrics) };
        if found.is_err() {
            return Rect::new(0.0, 0.0, CARET_WIDTH, INPUT_LINE);
        }
        Rect::new(x, line_top(metrics.top), CARET_WIDTH, INPUT_LINE)
    }

    /// The byte place nearest to a point of the layout.
    fn hit(&self, x: f32, y: f32) -> usize {
        let (mut trailing, mut inside) = Default::default();
        let mut metrics = DWRITE_HIT_TEST_METRICS::default();
        // SAFETY: as above.
        let found = unsafe { self.layout.HitTestPoint(x, y, &mut trailing, &mut inside, &mut metrics) };
        if found.is_err() {
            return 0;
        }
        let after = if trailing.as_bool() { metrics.length } else { 0 };
        let wanted = metrics.textPosition + after;
        let mut units = 0;
        for (place, letter) in self.text.char_indices() {
            if units >= wanted {
                return place;
            }
            units += letter.len_utf16() as u32;
        }
        self.text.len()
    }

    /// The rects that cover the bytes from `from` to `to`.
    fn selected(&self, from: usize, to: usize) -> Vec<Rect> {
        let (start, length) = (self.units(from), self.units(to) - self.units(from));
        if length == 0 {
            return Vec::new();
        }
        let mut count = 0;
        // SAFETY: the first call only counts; the second writes into a buffer of that size.
        unsafe {
            let _ = self.layout.HitTestTextRange(start, length, 0.0, 0.0, None, &mut count);
            let mut each = vec![DWRITE_HIT_TEST_METRICS::default(); count as usize];
            if self.layout.HitTestTextRange(start, length, 0.0, 0.0, Some(&mut each), &mut count).is_err() {
                return Vec::new();
            }
            each.truncate(count as usize);
            each.iter().map(|m| Rect::new(m.left, line_top(m.top), m.width, INPUT_LINE)).collect()
        }
    }
}

/// One box's own state.
struct Field {
    editor: Editor,
    spec: InputSpec,
    /// The room of the words on the screen.
    words: Rect,
    scroll: Point,
    /// Where Up and Down aim, kept while they are pressed one after the other.
    column: Option<f32>,
}

impl Field {
    fn new(spec: InputSpec) -> Self {
        let mut editor = Editor::new(spec.value.to_string());
        if spec.lines > 1 {
            editor.set_multiline();
        }
        if spec.secret {
            editor.set_secret();
        }
        Self { editor, spec, words: Rect::default(), scroll: Point { x: 0.0, y: 0.0 }, column: None }
    }

    fn lines(&self, toolkit: &Toolkit, right_to_left: bool) -> Option<Lines> {
        let text = shown(self.editor.text(), self.spec.secret);
        Lines::new(toolkit, text, self.words.width, self.spec.lines > 1, right_to_left).ok()
    }

    fn shown_at(&self, at: usize) -> usize {
        to_shown(self.editor.text(), at, self.spec.secret)
    }

    /// The caret, in the layout's own places.
    fn caret(&self, lines: &Lines) -> Rect {
        lines.caret(self.shown_at(self.editor.caret()))
    }

    /// The most the words can be moved.
    fn most_scroll(&self, lines: &Lines) -> Point {
        Point {
            x: if self.spec.lines > 1 {
                0.0
            } else {
                (lines.width + CARET_WIDTH - self.words.width).max(0.0)
            },
            y: (lines.height - self.words.height).max(0.0),
        }
    }

    /// Moves the words so that the caret is seen, without leaving a gap after them.
    fn follow_caret(&mut self, toolkit: &Toolkit, right_to_left: bool) {
        let Some(lines) = self.lines(toolkit, right_to_left) else { return };
        let caret = self.caret(&lines);
        let most = self.most_scroll(&lines);
        let room = self.words;
        self.scroll.x = self.scroll.x.min(caret.x).max(caret.x + CARET_WIDTH - room.width).clamp(0.0, most.x);
        self.scroll.y =
            self.scroll.y.min(caret.y).max(caret.y + caret.height - room.height).clamp(0.0, most.y);
    }

    /// The byte place of the text under a point of the window.
    fn place_at(&self, toolkit: &Toolkit, right_to_left: bool, at: Point) -> usize {
        let Some(lines) = self.lines(toolkit, right_to_left) else { return 0 };
        let y = if self.spec.lines > 1 { at.y - self.words.y + self.scroll.y } else { INPUT_LINE / 2.0 };
        let hit = lines.hit(at.x - self.words.x + self.scroll.x, y);
        from_shown(self.editor.text(), hit, self.spec.secret)
    }

    /// Up or Down by one line, aiming at the same column.
    fn line_step(&mut self, toolkit: &Toolkit, right_to_left: bool, down: bool, extend: bool) {
        let Some(lines) = self.lines(toolkit, right_to_left) else { return };
        let caret = self.caret(&lines);
        let column = *self.column.get_or_insert(caret.x);
        let y = if down { caret.y + INPUT_LINE * 1.5 } else { caret.y - INPUT_LINE * 0.5 };
        if y < 0.0 || y > lines.height {
            return;
        }
        let at = from_shown(self.editor.text(), lines.hit(column, y), self.spec.secret);
        self.editor.move_to(at, extend);
    }

    /// Home and End go to the ends of the line one sees.
    fn line_end(&mut self, toolkit: &Toolkit, right_to_left: bool, end: bool, extend: bool) {
        if self.spec.lines <= 1 {
            let at = if end { self.editor.text().len() } else { 0 };
            self.editor.move_to(at, extend);
            return;
        }
        let Some(lines) = self.lines(toolkit, right_to_left) else { return };
        let caret = self.caret(&lines);
        // The side a line ends on depends on the way it runs.
        let runs_left = starts_right_to_left(self.editor.text()).unwrap_or(right_to_left);
        let x = if end != runs_left { ENDLESS } else { -ENDLESS };
        let hit = lines.hit(x, caret.y + INPUT_LINE / 2.0);
        self.editor.move_to(from_shown(self.editor.text(), hit, self.spec.secret), extend);
        // The end of a wrapped line is also the start of the next one: stay on this line.
        if end && self.caret(&lines).y > caret.y + 1.0 {
            self.editor.left(false, extend);
        }
    }
}

/// What a key did to a box.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub(crate) struct Did {
    /// The box took it.
    pub used: bool,
    /// The text is another one.
    pub changed: bool,
    /// Enter in a box of one line.
    pub submitted: bool,
}

/// All boxes of the window. `T` says which node a box is.
pub(crate) struct Boxes<T> {
    /// The box with the keyboard: only its words move to keep the caret in sight. Another one
    /// shows its start.
    focus: Option<T>,
    fields: HashMap<T, Field>,
    pub toolkit: Option<Rc<Toolkit>>,
    pub clipboard: Box<dyn Clipboard>,
    /// The window the clipboard is opened for.
    pub owner: isize,
    pub right_to_left: bool,
    /// The window has the keyboard.
    pub active: bool,
    pub caret_on: bool,
}

impl<T> Default for Boxes<T> {
    fn default() -> Self {
        Self {
            focus: None,
            fields: HashMap::new(),
            toolkit: None,
            clipboard: Box::new(SystemClipboard),
            owner: 0,
            right_to_left: false,
            active: true,
            caret_on: true,
        }
    }
}

impl<T: Copy + Eq + std::hash::Hash> Boxes<T> {
    /// Takes a box in as it is now built and placed: new ones start with their value, others
    /// take it only with a higher revision.
    pub fn see(&mut self, which: T, spec: &InputSpec, rect: Rect, trailing: f32) {
        let has_keyboard = self.focus == Some(which);
        let words = frame(spec, rect, trailing, self.right_to_left).1;
        let field = self.fields.entry(which).or_insert_with(|| Field::new(spec.clone()));
        let replaced = spec.revision > field.spec.revision;
        if replaced {
            field.editor.set_text(spec.value.to_string());
            field.scroll = Point { x: 0.0, y: 0.0 };
            field.column = None;
        }
        let moved = field.words != words;
        // A lower revision never takes the higher one's place.
        let revision = field.spec.revision.max(spec.revision);
        field.spec = InputSpec { revision, ..spec.clone() };
        field.words = words;
        if (replaced || moved)
            && has_keyboard
            && let Some(toolkit) = &self.toolkit
        {
            field.follow_caret(toolkit, self.right_to_left);
        }
    }

    /// Says which box has the keyboard now; one that just got it brings its caret into sight.
    pub fn set_focus(&mut self, focus: Option<T>) {
        if self.focus == focus {
            return;
        }
        self.focus = focus;
        if let Some(field) = focus.and_then(|which| self.fields.get_mut(&which))
            && let Some(toolkit) = &self.toolkit
        {
            field.follow_caret(toolkit, self.right_to_left);
        }
    }

    /// Forgets the boxes that are gone.
    pub fn keep(&mut self, there: &HashSet<T>) {
        self.fields.retain(|which, _| there.contains(which));
    }

    pub fn text(&self, which: T) -> Option<&str> {
        self.fields.get(&which).map(|field| field.editor.text())
    }

    /// What painting shows of every box.
    pub fn looks(&self, focus: Option<T>) -> impl Iterator<Item = (T, BoxLook)> {
        self.fields.iter().map(move |(&which, field)| {
            let (from, to) = field.editor.selection();
            let look = BoxLook {
                text: shown(field.editor.text(), field.spec.secret).into(),
                selection: (field.shown_at(from), field.shown_at(to)),
                caret: field.shown_at(field.editor.caret()),
                scroll: field.scroll,
                focused: focus == Some(which),
                caret_on: self.active && self.caret_on,
            };
            (which, look)
        })
    }

    /// Where the caret of this box stands on the screen.
    pub fn caret_rect(&self, which: T) -> Option<Rect> {
        let field = self.fields.get(&which)?;
        let toolkit = self.toolkit.as_ref()?;
        let lines = field.lines(toolkit, self.right_to_left)?;
        let caret = field.caret(&lines);
        Some(Rect::new(
            field.words.x + caret.x - field.scroll.x,
            field.words.y + caret.y - field.scroll.y,
            caret.width,
            caret.height,
        ))
    }

    /// The caret shows again and is brought into view.
    fn settle(&mut self, which: T) {
        self.caret_on = true;
        if let (Some(field), Some(toolkit)) = (self.fields.get_mut(&which), &self.toolkit) {
            field.follow_caret(toolkit, self.right_to_left);
        }
    }

    /// A press of the left button: the caret goes there, Shift keeps the other end, and a
    /// double click takes the word.
    pub fn press(&mut self, which: T, at: Point, double: bool, shift: bool) {
        let (Some(field), Some(toolkit)) = (self.fields.get_mut(&which), &self.toolkit) else { return };
        let place = field.place_at(toolkit, self.right_to_left, at);
        if double && !field.spec.secret {
            field.editor.select_word(place);
        } else if double {
            field.editor.select_all();
        } else {
            field.editor.move_to(place, shift);
        }
        field.column = None;
        self.settle(which);
    }

    /// The mouse moves with the button held: the selection follows.
    pub fn drag(&mut self, which: T, at: Point) {
        let (Some(field), Some(toolkit)) = (self.fields.get_mut(&which), &self.toolkit) else { return };
        let place = field.place_at(toolkit, self.right_to_left, at);
        field.editor.move_to(place, true);
        self.settle(which);
    }

    /// The wheel over a box of several lines, in lines. True when it could move.
    pub fn wheel(&mut self, which: T, lines: f32) -> bool {
        let (Some(field), Some(toolkit)) = (self.fields.get_mut(&which), &self.toolkit) else {
            return false;
        };
        if field.spec.lines <= 1 {
            return false;
        }
        let Some(laid) = field.lines(toolkit, self.right_to_left) else { return false };
        let to = (field.scroll.y + lines * INPUT_LINE).clamp(0.0, field.most_scroll(&laid).y);
        let moved = to != field.scroll.y;
        field.scroll.y = to;
        moved
    }

    /// A typed letter. True when the text changed.
    pub fn letter(&mut self, which: T, letter: char) -> bool {
        let Some(field) = self.fields.get_mut(&which) else { return false };
        field.column = None;
        let changed = field.editor.insert(letter.encode_utf8(&mut [0; 4]), Source::Typing);
        self.settle(which);
        changed
    }

    /// Puts another text into a box, as the program's own button does (a clear button).
    pub fn set_text(&mut self, which: T, text: &str) -> bool {
        let Some(field) = self.fields.get_mut(&which) else { return false };
        if field.editor.text() == text {
            return false;
        }
        field.editor.select_all();
        if text.is_empty() {
            field.editor.delete_selection();
        } else {
            field.editor.insert(text, Source::Other);
        }
        self.settle(which);
        true
    }

    /// Whether a menu's entry would do something.
    pub fn can(&mut self, which: T, command: EditCommand) -> bool {
        let Some(field) = self.fields.get(&which) else { return false };
        let (from, to) = field.editor.selection();
        match command {
            EditCommand::Cut | EditCommand::Copy => from < to && !field.spec.secret,
            EditCommand::Paste => self.clipboard.get(self.owner).is_some_and(|text| !text.is_empty()),
            EditCommand::SelectAll => !field.editor.text().is_empty(),
        }
    }

    /// Runs a menu's entry. True when the text changed.
    pub fn command(&mut self, which: T, command: EditCommand) -> bool {
        let Some(field) = self.fields.get_mut(&which) else { return false };
        let changed = match command {
            EditCommand::SelectAll => {
                field.editor.select_all();
                false
            }
            // A secret never leaves its box.
            EditCommand::Copy | EditCommand::Cut if field.spec.secret => false,
            EditCommand::Copy | EditCommand::Cut => {
                let selected = field.editor.selected();
                !selected.is_empty()
                    && self.clipboard.set(self.owner, selected)
                    && command == EditCommand::Cut
                    && field.editor.delete_selection()
            }
            EditCommand::Paste => {
                self.clipboard.get(self.owner).is_some_and(|text| field.editor.insert(&text, Source::Other))
            }
        };
        field.column = None;
        self.settle(which);
        changed
    }

    /// A key while the box has the keyboard.
    pub fn key(&mut self, which: T, pressed: u16, mods: Mods) -> Did {
        let Some(field) = self.fields.get_mut(&which) else { return Did::default() };
        let several = field.spec.lines > 1;
        let (ctrl, shift) = (mods.ctrl, mods.shift);
        let used = Did { used: true, ..Did::default() };
        // AltGr arrives as Ctrl+Alt and types a letter, so it is no shortcut.
        if mods.alt || mods.win {
            return Did::default();
        }
        let command = match pressed {
            key::A if ctrl => Some(EditCommand::SelectAll),
            key::C | key::INSERT if ctrl && !shift => Some(EditCommand::Copy),
            key::X if ctrl => Some(EditCommand::Cut),
            key::DELETE if shift && !ctrl => Some(EditCommand::Cut),
            key::V if ctrl => Some(EditCommand::Paste),
            key::INSERT if shift && !ctrl => Some(EditCommand::Paste),
            _ => None,
        };
        if let Some(command) = command {
            return Did { changed: self.command(which, command), ..used };
        }
        let toolkit = self.toolkit.clone();
        let right_to_left = self.right_to_left;
        // In a line that runs from right to left, the arrow to the right goes back.
        let runs_left = starts_right_to_left(field.editor.text()).unwrap_or(right_to_left);
        let mut column = None;
        let changed = match pressed {
            key::Z if ctrl && shift => field.editor.redo(),
            key::Z if ctrl => field.editor.undo(),
            key::Y if ctrl => field.editor.redo(),
            key::LEFT | key::RIGHT => {
                if (pressed == key::LEFT) != runs_left {
                    field.editor.left(ctrl, shift);
                } else {
                    field.editor.right(ctrl, shift);
                }
                false
            }
            key::UP | key::DOWN if several && !ctrl => {
                if let Some(toolkit) = &toolkit {
                    field.line_step(toolkit, right_to_left, pressed == key::DOWN, shift);
                }
                column = field.column;
                false
            }
            key::HOME | key::END => {
                let end = pressed == key::END;
                if ctrl {
                    let at = if end { field.editor.text().len() } else { 0 };
                    field.editor.move_to(at, shift);
                } else if let Some(toolkit) = &toolkit {
                    field.line_end(toolkit, right_to_left, end, shift);
                }
                false
            }
            key::ENTER if several && !ctrl => field.editor.insert("\n", Source::Other),
            key::ENTER if !several && mods.plain() => return Did { submitted: true, ..used },
            key::BACKSPACE => field.editor.backspace(ctrl),
            key::DELETE => field.editor.delete(ctrl),
            // Space types (it arrives as a letter too) and is nobody else's key here.
            key::SPACE => return used,
            _ => return Did::default(),
        };
        field.column = column;
        self.settle(which);
        Did { changed, ..used }
    }
}

/// Draws a box into its node's rect. Without a `look` (a picture drawn without a window): its
/// value, not focused.
pub(crate) fn paint(
    canvas: &mut Canvas,
    spec: &InputSpec,
    rect: Rect,
    trailing: f32,
    look: Option<&BoxLook>,
) {
    let right_to_left = canvas.right_to_left;
    let (edge, words) = frame(spec, rect, trailing, right_to_left);
    let colors = spec.colors;
    let focused = look.is_some_and(|look| look.focused);
    let held: Rc<str>;
    let seen = match look {
        Some(look) => &look.text,
        None => {
            held = shown(&spec.value, spec.secret).into();
            &held
        }
    };
    let strong = if spec.error.is_some() { colors.error } else { colors.focus };
    let line = if spec.error.is_some() {
        colors.error
    } else if focused {
        colors.focus
    } else {
        colors.outline
    };
    let thickness = if focused { 2.0 } else { 1.0 };

    // The label stands on the edge once there is something to label.
    let raised = focused || !seen.is_empty();
    let mut notch = None;
    if let Some(label) = &spec.label
        && raised
    {
        let color = if spec.error.is_some() || focused { strong } else { colors.hint };
        let words_spec = TextSpec::new(label.clone(), text::BODY_SMALL, color);
        let width = canvas
            .toolkit()
            .shape(&words_spec, None, right_to_left)
            .map_or(0.0, |shaped| shaped.width.ceil())
            .min(edge.width - 2.0 * SIDE);
        let left = if right_to_left { edge.right() - SIDE - width } else { edge.x + SIDE };
        let line_height = text::BODY_SMALL.line_height;
        canvas.text_block(&words_spec, Rect::new(left, edge.y - line_height / 2.0, width, line_height));
        notch = Some((left - 4.0, left + width + 4.0));
    }
    let round = |canvas: &mut Canvas| canvas.stroke(edge, shapes::EXTRA_SMALL, thickness, &Fill::Solid(line));
    match notch {
        // The edge is left open where the label stands.
        Some((from, to)) => {
            let parts = [
                Rect::new(edge.x, edge.y - 1.0, from - edge.x, edge.height + 2.0),
                Rect::new(to, edge.y - 1.0, edge.right() - to, edge.height + 2.0),
                Rect::new(from, edge.y + 8.0, to - from, edge.height),
            ];
            for part in parts {
                canvas.push_clip(part);
                round(canvas);
                canvas.pop_clip();
            }
        }
        None => round(canvas),
    }

    if seen.is_empty() {
        let resting = spec.label.as_ref().filter(|_| !raised);
        let hint = resting.unwrap_or(&spec.placeholder);
        if !hint.is_empty() {
            let words_spec = TextSpec::new(hint.clone(), text::BODY_LARGE, colors.hint);
            canvas.text_block(&words_spec, Rect { height: INPUT_LINE, ..words });
        }
    }

    let laid = Lines::new(canvas.toolkit(), seen.to_string(), words.width, spec.lines > 1, right_to_left);
    if let Ok(laid) = laid {
        let scroll = look.map_or(Point { x: 0.0, y: 0.0 }, |look| look.scroll);
        let at = Point { x: words.x - scroll.x, y: words.y - scroll.y };
        canvas.push_clip(Rect { width: words.width + CARET_WIDTH, ..words });
        if let Some(look) = look.filter(|look| look.focused) {
            let tint = strong.with_alpha(SELECTION_ALPHA);
            for part in laid.selected(look.selection.0, look.selection.1) {
                canvas.fill_rect(Rect { x: at.x + part.x, y: at.y + part.y, ..part }, tint);
            }
        }
        canvas.layout(&laid.layout, at, colors.text);
        if let Some(look) = look.filter(|look| look.focused && look.caret_on) {
            let caret = laid.caret(look.caret);
            // At the very end of a right-to-left line the caret would be half outside.
            let x = (at.x + caret.x).min(words.right());
            canvas.fill_rect(Rect { x, y: at.y + caret.y, ..caret }, strong);
        }
        canvas.pop_clip();
    }

    if let Some(error) = &spec.error {
        let words_spec = TextSpec::new(error.clone(), text::BODY_SMALL, colors.error);
        let under = Rect::new(
            edge.x + SIDE,
            edge.bottom() + 4.0,
            (edge.width - 2.0 * SIDE).max(1.0),
            text::BODY_SMALL.line_height,
        );
        canvas.text_block(&words_spec, under);
    }
}
