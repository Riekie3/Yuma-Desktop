// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from TaskIsland popup/{place,menu,tip}.rs and
// ui/items/Menus.kt, ui/library/{Dialogs,PlaylistDialogs}.kt, ui/shell/NoticePopup.kt.

//! Overlays drawn inside the window (never a nested modal message loop, plan 7.4 no. 1):
//! menus with submenus, modal dialogs with dimmed backdrop, tooltips, and notices with an action.
//!
//! Every opened popup receives a unique [`PopupId`]. Closing by [`PopupId`] ignores stale closes
//! from an earlier popup (plan 7.4 no. 3). Escape closes only the topmost layer.

use crate::controls::spoken;
use std::rc::Rc;
use std::time::Duration;

use crate::controls::{ButtonKind, button};
use crate::geometry::{Point, Rect, Size};
use crate::icons::IconId;
use crate::input::{Mods, key};
use crate::node::{Align, Arrange, InputSpec, Kind, Length, Node, ROUND, Role, Shadow, TextSpec};
use crate::textbox::EditCommand;
use crate::theme::{Color, Colors, text};

/// Duration a plain notice stays visible (`NoticePopup.kt`).
pub const NOTICE_DURATION: Duration = Duration::from_millis(3_000);
/// Duration a notice with an action ("Undo") stays visible (`NoticePopup.kt`).
pub const NOTICE_ACTION_DURATION: Duration = Duration::from_millis(6_000);

const MENU_MIN_WIDTH: f32 = 180.0;
const MENU_MAX_WIDTH: f32 = 300.0;
const MENU_ROW_HEIGHT: f32 = 36.0;
const MENU_SEPARATOR_HEIGHT: f32 = 9.0;
const MENU_TITLE_HEIGHT: f32 = 30.0;
const MENU_PAD_Y: f32 = 6.0;
const TOOLTIP_MAX_WIDTH: f32 = 360.0;

/// Unique identifier for one opened popup; prevents a late close of an older popup from closing
/// a newer one (plan 7.4 no. 3).
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub struct PopupId(pub u64);

/// Monotonic generator of [`PopupId`]s.
#[derive(Clone, Debug, Default)]
pub struct PopupIds {
    next: u64,
}

impl PopupIds {
    pub fn fresh(&mut self) -> PopupId {
        self.next = self.next.wrapping_add(1).max(1);
        PopupId(self.next)
    }
}

/// How a popup sits next to its anchor rectangle.
#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Side {
    /// Under the anchor, start edges aligned, `gap` DIP apart; flips above near the bottom edge.
    Below { gap: f32 },
    /// Over the anchor; flips below near the top edge.
    Above { gap: f32 },
    /// Context menu at a pointer point: opens toward the end/down, flipping near the edges.
    Point,
    /// Submenu next to a parent menu row: opens to the end side, flipping to the start side near the edge.
    Submenu,
    /// Tooltip below the pointer, past `cursor` DIP; flips above near the bottom edge.
    Tooltip { cursor: f32 },
}

/// Top-left corner (in DIP) for a popup of `size` inside `bounds`, flipped to the other side
/// whenever it would run off an edge. Always clamped within `bounds`.
pub fn place(anchor: Rect, size: Size, bounds: Rect, side: Side, rtl: bool) -> Point {
    let (w, h) = (size.width, size.height);
    let fits_below = |top: f32| top + h <= bounds.bottom();
    let fits_above = |top: f32| top >= bounds.y;
    let fits_right = |left: f32| left + w <= bounds.right();
    let fits_left = |left: f32| left >= bounds.x;

    let (x, y) = match side {
        Side::Below { gap } => {
            let below = anchor.bottom() + gap;
            let above = anchor.y - gap - h;
            let y = if fits_below(below) || !fits_above(above) { below } else { above };
            let x = if rtl { anchor.right() - w } else { anchor.x };
            (x, y)
        }
        Side::Above { gap } => {
            let above = anchor.y - gap - h;
            let below = anchor.bottom() + gap;
            let y = if fits_above(above) || !fits_below(below) { above } else { below };
            let x = if rtl { anchor.right() - w } else { anchor.x };
            (x, y)
        }
        Side::Point => {
            let x = if rtl {
                let left = anchor.x - w;
                if fits_left(left) { left } else { anchor.x }
            } else if fits_right(anchor.x) {
                anchor.x
            } else {
                anchor.x - w
            };
            let y = if fits_below(anchor.y) { anchor.y } else { anchor.y - h };
            (x, y)
        }
        Side::Submenu => {
            let to_right = anchor.right() - 2.0;
            let to_left = anchor.x - w + 2.0;
            let x = if rtl {
                if fits_left(to_left) || !fits_right(to_right) { to_left } else { to_right }
            } else if fits_right(to_right) || !fits_left(to_left) {
                to_right
            } else {
                to_left
            };
            let y = if fits_below(anchor.y) { anchor.y } else { anchor.bottom() - h };
            (x, y)
        }
        Side::Tooltip { cursor } => {
            let below = anchor.y + cursor;
            let y = if fits_below(below) { below } else { anchor.y - h - 4.0 };
            let x = if rtl { anchor.x - w } else { anchor.x };
            (x, y)
        }
    };
    let max_x = (bounds.right() - w).max(bounds.x);
    let max_y = (bounds.bottom() - h).max(bounds.y);
    Point { x: x.clamp(bounds.x, max_x), y: y.clamp(bounds.y, max_y) }
}

/// One row of a popup menu.
#[derive(Clone, Debug, PartialEq)]
pub enum MenuEntry<A> {
    Item {
        label: Rc<str>,
        icon: Option<IconId>,
        checked: bool,
        enabled: bool,
        action: Option<A>,
        submenu: Vec<MenuEntry<A>>,
    },
    Separator,
    Title(Rc<str>),
}

impl<A> MenuEntry<A> {
    pub fn item(label: impl Into<Rc<str>>, action: A) -> Self {
        Self::Item {
            label: label.into(),
            icon: None,
            checked: false,
            enabled: true,
            action: Some(action),
            submenu: Vec::new(),
        }
    }

    pub fn submenu(label: impl Into<Rc<str>>, entries: Vec<MenuEntry<A>>) -> Self {
        Self::Item {
            label: label.into(),
            icon: None,
            checked: false,
            enabled: !entries.is_empty(),
            action: None,
            submenu: entries,
        }
    }

    pub fn title(label: impl Into<Rc<str>>) -> Self {
        Self::Title(label.into())
    }

    pub fn with_icon(mut self, icon: IconId) -> Self {
        if let Self::Item { icon: slot, .. } = &mut self {
            *slot = Some(icon);
        }
        self
    }

    pub fn checked(mut self, on: bool) -> Self {
        if let Self::Item { checked, .. } = &mut self {
            *checked = on;
        }
        self
    }

    pub fn enabled(mut self, on: bool) -> Self {
        if let Self::Item { enabled, .. } = &mut self {
            *enabled = on;
        }
        self
    }

    fn is_usable(&self) -> bool {
        matches!(self, Self::Item { enabled: true, .. })
    }

    fn has_submenu(&self) -> bool {
        matches!(self, Self::Item { enabled: true, submenu, .. } if !submenu.is_empty())
    }

    fn height(&self) -> f32 {
        match self {
            Self::Item { .. } => MENU_ROW_HEIGHT,
            Self::Separator => MENU_SEPARATOR_HEIGHT,
            Self::Title(_) => MENU_TITLE_HEIGHT,
        }
    }
}

/// Labels for the standard text-box right-click menu.
#[derive(Clone, Copy, Debug)]
pub struct TextboxMenuLabels<'a> {
    pub cut: &'a str,
    pub copy: &'a str,
    pub paste: &'a str,
    pub select_all: &'a str,
}

impl Default for TextboxMenuLabels<'static> {
    fn default() -> Self {
        Self { cut: "Cut", copy: "Copy", paste: "Paste", select_all: "Select all" }
    }
}

/// Builds the right-click edit menu for a text box (session 9 handover).
pub fn textbox_menu<A>(
    mut can: impl FnMut(EditCommand) -> bool,
    labels: TextboxMenuLabels<'_>,
    on: impl Fn(EditCommand) -> A,
) -> Vec<MenuEntry<A>> {
    vec![
        MenuEntry::item(labels.cut, on(EditCommand::Cut)).enabled(can(EditCommand::Cut)),
        MenuEntry::item(labels.copy, on(EditCommand::Copy)).enabled(can(EditCommand::Copy)),
        MenuEntry::item(labels.paste, on(EditCommand::Paste)).enabled(can(EditCommand::Paste)),
        MenuEntry::Separator,
        MenuEntry::item(labels.select_all, on(EditCommand::SelectAll)).enabled(can(EditCommand::SelectAll)),
    ]
}

/// One open menu level (index 0 is the root menu; higher indices are nested submenus).
#[derive(Clone, Debug)]
pub struct OpenMenu<A> {
    pub id: PopupId,
    pub anchor: Rect,
    pub side: Side,
    pub entries: Vec<MenuEntry<A>>,
    pub highlighted: Option<usize>,
    /// Index in the parent menu that opened this submenu.
    pub parent_row: Option<usize>,
}

/// The most height a menu takes in a window.
fn most_height(bounds: Rect) -> f32 {
    (bounds.height - 16.0).max(MENU_ROW_HEIGHT * 3.0)
}

/// About how wide a label is: Chinese, Japanese and Korean characters are square, about twice as
/// wide as a Latin letter.
fn label_width(label: &str, latin: f32) -> f32 {
    label.chars().map(|c| if c >= '\u{2E80}' { 15.0 } else { latin }).sum()
}

impl<A> OpenMenu<A> {
    /// Approximate visual size of this menu panel, for placement against window edges.
    pub fn estimated_size(&self) -> Size {
        let widest = self
            .entries
            .iter()
            .map(|entry| match entry {
                MenuEntry::Item { label, icon, checked, submenu, .. } => {
                    let chars = label_width(label, 7.8);
                    let extras = 28.0
                        + if icon.is_some() { 28.0 } else { 0.0 }
                        + if *checked || !submenu.is_empty() { 26.0 } else { 0.0 };
                    chars + extras
                }
                MenuEntry::Title(label) => label_width(label, 7.0) + 28.0,
                MenuEntry::Separator => 0.0,
            })
            .fold(MENU_MIN_WIDTH, f32::max)
            .clamp(MENU_MIN_WIDTH, MENU_MAX_WIDTH);
        let height = MENU_PAD_Y * 2.0 + self.entries.iter().map(MenuEntry::height).sum::<f32>();
        Size { width: widest, height }
    }

    /// What of the menu fits in the window; a longer one scrolls.
    pub fn shown_size(&self, bounds: Rect) -> Size {
        let whole = self.estimated_size();
        Size { width: whole.width, height: whole.height.min(most_height(bounds)) }
    }

    /// The menu is longer than the window: its rows scroll.
    pub fn scrolls(&self, bounds: Rect) -> bool {
        self.estimated_size().height > most_height(bounds)
    }

    /// Rectangle of row `index` inside the placed menu panel.
    pub fn row_rect(&self, origin: Point, width: f32, index: usize) -> Rect {
        let top: f32 = MENU_PAD_Y + self.entries[..index].iter().map(MenuEntry::height).sum::<f32>();
        Rect::new(origin.x, origin.y + top, width, self.entries[index].height())
    }

    fn step(&self, forward: bool) -> Option<usize> {
        let n = self.entries.len();
        if n == 0 {
            return None;
        }
        let order: Vec<usize> = match (forward, self.highlighted) {
            (true, Some(at)) => (1..=n).map(|k| (at + k) % n).collect(),
            (false, Some(at)) => (1..=n).map(|k| (at + n - k) % n).collect(),
            (true, None) => (0..n).collect(),
            (false, None) => (0..n).rev().collect(),
        };
        order.into_iter().find(|&i| self.entries[i].is_usable())
    }

    fn jump_char(&self, ch: char) -> Option<usize> {
        let want: Vec<char> = ch.to_lowercase().collect();
        let n = self.entries.len();
        if n == 0 {
            return None;
        }
        let start = self.highlighted.map_or(0, |i| i + 1);
        (0..n).map(|k| (start + k) % n).find(|&i| match &self.entries[i] {
            MenuEntry::Item { label, enabled: true, .. } => {
                label.chars().next().is_some_and(|first| first.to_lowercase().eq(want.iter().copied()))
            }
            _ => false,
        })
    }
}

/// Outcome of handling a key while a menu is open.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum MenuKey<A> {
    /// Key was ignored by the menu.
    Ignored,
    /// Highlight or submenu changed; redraw.
    Updated,
    /// Only a submenu closed; the parent menu stays open.
    ClosedSubmenu,
    /// The root menu closed.
    ClosedAll,
    /// The user chose an item; the whole menu stack closed.
    Chosen(A),
}

/// Manages a menu and any open submenus.
#[derive(Clone, Debug)]
pub struct MenuStack<A> {
    levels: Vec<OpenMenu<A>>,
}

impl<A> Default for MenuStack<A> {
    fn default() -> Self {
        Self { levels: Vec::new() }
    }
}

impl<A: Clone> MenuStack<A> {
    pub fn is_open(&self) -> bool {
        !self.levels.is_empty()
    }

    pub fn depth(&self) -> usize {
        self.levels.len()
    }

    pub fn root_id(&self) -> Option<PopupId> {
        self.levels.first().map(|menu| menu.id)
    }

    pub fn top_id(&self) -> Option<PopupId> {
        self.levels.last().map(|menu| menu.id)
    }

    pub fn levels(&self) -> &[OpenMenu<A>] {
        &self.levels
    }

    pub fn root_mut(&mut self) -> Option<&mut OpenMenu<A>> {
        self.levels.first_mut()
    }

    pub fn open(
        &mut self,
        ids: &mut PopupIds,
        anchor: Rect,
        side: Side,
        entries: Vec<MenuEntry<A>>,
    ) -> PopupId {
        let id = ids.fresh();
        self.levels.clear();
        self.levels.push(OpenMenu { id, anchor, side, entries, highlighted: None, parent_row: None });
        id
    }

    /// Opens the submenu of `entries[row]` at `level`, replacing any deeper submenus.
    pub fn open_submenu(
        &mut self,
        ids: &mut PopupIds,
        level: usize,
        row: usize,
        bounds: Rect,
        rtl: bool,
    ) -> Option<PopupId> {
        let menu = self.levels.get(level)?;
        let entries = match menu.entries.get(row)? {
            MenuEntry::Item { enabled: true, submenu, .. } if !submenu.is_empty() => submenu.clone(),
            _ => return None,
        };
        let size = menu.shown_size(bounds);
        let origin = place(menu.anchor, size, bounds, menu.side, rtl);
        let anchor = menu.row_rect(origin, size.width, row);
        self.levels.truncate(level + 1);
        if let Some(parent) = self.levels.get_mut(level) {
            parent.highlighted = Some(row);
        }
        let id = ids.fresh();
        self.levels.push(OpenMenu {
            id,
            anchor,
            side: Side::Submenu,
            entries,
            highlighted: None,
            parent_row: Some(row),
        });
        Some(id)
    }

    /// Updates hover highlight and opens/closes submenus as the pointer moves over open menus.
    /// Returns true if any highlight or submenu changed.
    pub fn hover_point(&mut self, ids: &mut PopupIds, point: Point, bounds: Rect, rtl: bool) -> bool {
        if self.levels.is_empty() {
            return false;
        }
        // Check from topmost submenu down to root so overlapping borders prefer the child level.
        for level in (0..self.levels.len()).rev() {
            let size = self.levels[level].shown_size(bounds);
            let origin = place(self.levels[level].anchor, size, bounds, self.levels[level].side, rtl);
            let panel = Rect::new(origin.x, origin.y, size.width, size.height);
            if !panel.contains(point) {
                continue;
            }
            if self.levels[level].scrolls(bounds) {
                // Which row lies under the mouse depends on the scrolling: the row lights up by
                // itself (its hover colour), and the keys start afresh from there.
                let changed = self.levels.len() > level + 1 || self.levels[level].highlighted.is_some();
                self.levels.truncate(level + 1);
                self.levels[level].highlighted = None;
                return changed;
            }
            let row = (0..self.levels[level].entries.len())
                .find(|&i| self.levels[level].row_rect(origin, size.width, i).contains(point));
            let Some(row) = row else {
                return false;
            };
            if !self.levels[level].entries[row].is_usable() {
                return false;
            }
            if self.levels[level].entries[row].has_submenu() {
                let already_open = self.levels.get(level + 1).and_then(|child| child.parent_row) == Some(row);
                if already_open {
                    let changed = self.levels[level].highlighted != Some(row);
                    self.levels[level].highlighted = Some(row);
                    return changed;
                }
                return self.open_submenu(ids, level, row, bounds, rtl).is_some();
            }
            let truncated = self.levels.len() > level + 1;
            self.levels.truncate(level + 1);
            let changed = self.levels[level].highlighted != Some(row);
            self.levels[level].highlighted = Some(row);
            return truncated || changed;
        }
        // Pointer moved outside all panels: clear highlight on the leaf level (leaving parent
        // submenu highlight intact if a submenu is open).
        if let Some(top) = self.levels.last_mut()
            && top.highlighted.is_some()
        {
            top.highlighted = None;
            return true;
        }
        false
    }

    /// Where a menu that scrolls has to be, coming from `offset`, to show the row the keys are on:
    /// the key of its panel and the new offset. `None`: nothing to move.
    pub fn reveal(&self, bounds: Rect, offset: impl Fn(u64) -> f32) -> Option<(u64, f32)> {
        let menu = self.levels.last().filter(|menu| menu.scrolls(bounds))?;
        let row = menu.row_rect(Point { x: 0.0, y: 0.0 }, 0.0, menu.highlighted?);
        let now = offset(menu.id.0);
        let to = now.max(row.bottom() + MENU_PAD_Y - menu.shown_size(bounds).height).min(row.y - MENU_PAD_Y);
        ((to - now).abs() > 0.5).then_some((menu.id.0, to.max(0.0)))
    }

    /// Closes the menu with `id` (and any submenus above it). Returns false if `id` is stale.
    pub fn close(&mut self, id: PopupId) -> bool {
        let Some(pos) = self.levels.iter().position(|menu| menu.id == id) else { return false };
        self.levels.truncate(pos);
        true
    }

    /// Closes ONLY the topmost menu level (a submenu if one is open, else the root menu).
    pub fn close_top(&mut self) -> bool {
        self.levels.pop().is_some()
    }

    pub fn clear(&mut self) {
        self.levels.clear();
    }

    /// Keyboard navigation for the topmost menu level.
    pub fn key(
        &mut self,
        ids: &mut PopupIds,
        pressed: u16,
        mods: Mods,
        bounds: Rect,
        rtl: bool,
    ) -> MenuKey<A> {
        if self.levels.is_empty() {
            return MenuKey::Ignored;
        }
        if pressed == key::ESCAPE {
            self.levels.pop();
            return if self.levels.is_empty() { MenuKey::ClosedAll } else { MenuKey::ClosedSubmenu };
        }
        if !mods.plain() {
            return MenuKey::Ignored;
        }
        let open_dir = if rtl { key::LEFT } else { key::RIGHT };
        let close_dir = if rtl { key::RIGHT } else { key::LEFT };
        let top = self.levels.len() - 1;
        match pressed {
            key::DOWN => {
                if let Some(next) = self.levels[top].step(true) {
                    self.levels[top].highlighted = Some(next);
                }
                MenuKey::Updated
            }
            key::UP => {
                if let Some(next) = self.levels[top].step(false) {
                    self.levels[top].highlighted = Some(next);
                }
                MenuKey::Updated
            }
            key::HOME => {
                self.levels[top].highlighted =
                    (0..self.levels[top].entries.len()).find(|&i| self.levels[top].entries[i].is_usable());
                MenuKey::Updated
            }
            key::END => {
                self.levels[top].highlighted = (0..self.levels[top].entries.len())
                    .rev()
                    .find(|&i| self.levels[top].entries[i].is_usable());
                MenuKey::Updated
            }
            k if k == open_dir => {
                if let Some(row) = self.levels[top].highlighted
                    && self.levels[top].entries.get(row).is_some_and(MenuEntry::has_submenu)
                    && self.open_submenu(ids, top, row, bounds, rtl).is_some()
                {
                    if let Some(sub) = self.levels.last_mut() {
                        sub.highlighted = sub.step(true);
                    }
                    return MenuKey::Updated;
                }
                MenuKey::Updated
            }
            k if k == close_dir && self.levels.len() > 1 => {
                self.levels.pop();
                MenuKey::ClosedSubmenu
            }
            key::ENTER | key::SPACE => {
                let Some(row) = self.levels[top].highlighted else { return MenuKey::Updated };
                let Some(entry) = self.levels[top].entries.get(row) else { return MenuKey::Updated };
                if entry.has_submenu() {
                    if self.open_submenu(ids, top, row, bounds, rtl).is_some()
                        && let Some(sub) = self.levels.last_mut()
                    {
                        sub.highlighted = sub.step(true);
                    }
                    return MenuKey::Updated;
                }
                if let MenuEntry::Item { enabled: true, action: Some(act), .. } = entry {
                    let chosen = act.clone();
                    self.levels.clear();
                    return MenuKey::Chosen(chosen);
                }
                MenuKey::Updated
            }
            _ => MenuKey::Ignored,
        }
    }

    /// Type-ahead jump to the next item starting with `ch`.
    pub fn letter(&mut self, ch: char) -> bool {
        if ch.is_control() || ch == ' ' {
            return false;
        }
        let Some(top) = self.levels.last_mut() else { return false };
        if let Some(index) = top.jump_char(ch) {
            top.highlighted = Some(index);
            return true;
        }
        false
    }

    /// Renders the scrim + all open menu levels into nodes placed inside `bounds`.
    /// `on_dismiss` runs when clicking outside; `on_submenu(level, row)` runs when clicking a
    /// submenu row.
    pub fn build_nodes(
        &self,
        bounds: Rect,
        rtl: bool,
        colors: &Colors,
        on_dismiss: A,
        mut on_submenu: impl FnMut(usize, usize) -> A,
    ) -> Vec<Node<A>> {
        if self.levels.is_empty() {
            return Vec::new();
        }
        let mut nodes = Vec::with_capacity(1 + self.levels.len());
        // Transparent scrim catches clicks outside the menu so nothing leaks to the page below.
        nodes.push(
            Node::stack(vec![])
                .key("menu-scrim")
                .fill_width()
                .fill_height()
                .background(Color::argb(0x0000_0000))
                .on_click(on_dismiss)
                .press_scale(1.0),
        );
        let shadow = Shadow { dx: 0.0, dy: 4.0, blur: 10.0, color: Color::argb(0x5500_0000) };
        for (level, menu) in self.levels.iter().enumerate() {
            let overflows = menu.scrolls(bounds);
            let size = menu.shown_size(bounds);
            let origin = place(menu.anchor, size, bounds, menu.side, rtl);
            let mut rows = Vec::with_capacity(menu.entries.len());
            for (index, entry) in menu.entries.iter().enumerate() {
                match entry {
                    MenuEntry::Separator => {
                        rows.push(
                            Node::stack(vec![
                                Node::stack(vec![])
                                    .fill_width()
                                    .height(Length::Fixed(1.0))
                                    .background(colors.outline_variant),
                            ])
                            .centre()
                            .fill_width()
                            .height(Length::Fixed(MENU_SEPARATOR_HEIGHT))
                            .padding_xy(8.0, 0.0),
                        );
                    }
                    MenuEntry::Title(title) => {
                        rows.push(
                            Node::row(vec![Node::text(
                                TextSpec::new(title.clone(), text::LABEL_MEDIUM, colors.text_secondary)
                                    .weight(600),
                            )])
                            .align_y(Align::Center)
                            .fill_width()
                            .height(Length::Fixed(MENU_TITLE_HEIGHT))
                            .padding_xy(14.0, 0.0),
                        );
                    }
                    MenuEntry::Item { label, icon, checked, enabled, action, submenu } => {
                        let fg = if !enabled {
                            colors.on_surface.with_alpha(0.38)
                        } else if *checked {
                            colors.primary
                        } else {
                            colors.on_surface
                        };
                        let mut parts = Vec::with_capacity(3);
                        if let Some(icon) = *icon {
                            parts.push(Node::icon(icon, 18.0, fg));
                        }
                        parts.push(
                            Node::text(TextSpec::new(label.clone(), text::BODY_MEDIUM, fg))
                                .width(Length::Fill(1.0)),
                        );
                        if *checked {
                            parts.push(Node::icon(IconId::Check, 18.0, colors.primary));
                        } else if !submenu.is_empty() {
                            parts.push(Node::icon(IconId::ArrowForward, 16.0, colors.on_surface_variant));
                        }
                        let mut row = Node::row(parts)
                            .key(menu.id.0.wrapping_mul(1000).wrapping_add(index as u64))
                            .gap(10.0)
                            .align_y(Align::Center)
                            .fill_width()
                            .height(Length::Fixed(MENU_ROW_HEIGHT))
                            .padding_xy(12.0, 0.0)
                            .radius(8.0)
                            .named(label.clone())
                            .role(Role::MenuItem)
                            .checked(*checked)
                            .disabled(!enabled);
                        if menu.highlighted == Some(index) {
                            row = row.background(colors.on_surface.with_alpha(0.10));
                        }
                        if *enabled {
                            if menu.highlighted != Some(index) {
                                row = row.hover(colors.on_surface.with_alpha(0.10));
                            }
                            if !submenu.is_empty() {
                                row = row.on_click(on_submenu(level, index)).press_scale(1.0);
                            } else if let Some(act) = action.clone() {
                                row = row.on_click(act).press_scale(1.0);
                            }
                        }
                        rows.push(row);
                    }
                }
            }
            let inner = if overflows {
                Node::scroll(rows)
                    .key(menu.id.0)
                    .scroll_bar(colors.on_surface.with_alpha(0.25))
                    .width(Length::Fixed(size.width))
                    .height(Length::Fixed(size.height))
                    .clip()
            } else {
                Node::column(rows).key(menu.id.0).width(Length::Fixed(size.width))
            };
            let panel = inner
                .padding_xy(4.0, MENU_PAD_Y)
                .background(colors.surface_container_highest)
                .border(1.0, colors.outline_variant)
                .radius(12.0)
                .shadow(shadow)
                .role(Role::Menu)
                .at(origin);
            nodes.push(panel);
        }
        nodes
    }
}

/// Modal dialog rendered inside the window over a dimmed scrim (`AlertDialog`).
pub fn dialog_node<A>(
    title: Option<Rc<str>>,
    body: Node<A>,
    actions: Vec<Node<A>>,
    on_dismiss: A,
    colors: &Colors,
) -> Node<A> {
    let mut parts = Vec::with_capacity(3);
    if let Some(title) = title.clone() {
        parts.push(
            Node::text(TextSpec::new(title.clone(), text::HEADLINE_SMALL, colors.on_surface).lines(0))
                .fill_width()
                .named(title)
                .role(Role::Heading),
        );
    }
    parts.push(body);
    if !actions.is_empty() {
        parts.push(Node::row(actions).gap(8.0).arrange(Arrange::End).fill_width().edges(0.0, 8.0, 0.0, 0.0));
    }
    let shadow = Shadow { dx: 0.0, dy: 8.0, blur: 16.0, color: Color::argb(0x6600_0000) };
    let mut card = Node::column(parts)
        .key("dialog-card")
        .gap(16.0)
        .padding(24.0)
        .min_width(312.0)
        .max_width(560.0)
        .background(colors.surface_container_high)
        .border(1.0, colors.outline_variant)
        .radius(28.0)
        .shadow(shadow)
        .role(Role::Dialog);
    if let Some(title) = title {
        card = card.named(title);
    }
    let scrim = Node::stack(vec![])
        .key("dialog-scrim")
        .fill_width()
        .fill_height()
        .background(colors.scrim.with_alpha(0.50))
        .named(spoken::close())
        .on_click(on_dismiss)
        .press_scale(1.0);
    Node::stack(vec![scrim, Node::stack(vec![card]).centre().fill_width().fill_height()])
        .fill_width()
        .fill_height()
}

/// `ConfirmDialog` of `ui/library/Dialogs.kt`.
pub fn confirm_dialog<A: Clone>(
    message: impl Into<Rc<str>>,
    confirm_label: impl Into<Rc<str>>,
    cancel_label: impl Into<Rc<str>>,
    on_confirm: A,
    on_dismiss: A,
    colors: &Colors,
) -> Node<A> {
    let body = Node::text(TextSpec::new(message, text::BODY_MEDIUM, colors.on_surface_variant).lines(0))
        .fill_width();
    let actions = vec![
        button(ButtonKind::Text, cancel_label, None, true, Some(on_dismiss.clone()), colors)
            .key("dialog-cancel"),
        button(ButtonKind::Text, confirm_label, None, true, Some(on_confirm), colors).key("dialog-confirm"),
    ];
    dialog_node(None, body, actions, on_dismiss, colors)
}

/// `NameDialog` of `ui/library/PlaylistDialogs.kt`: title, one-line text box, cancel + confirm.
pub struct NameDialog<A> {
    pub title: Rc<str>,
    pub field_key: &'static str,
    pub field: InputSpec,
    pub confirm_label: Rc<str>,
    pub cancel_label: Rc<str>,
    pub confirm_enabled: bool,
    pub on_confirm: A,
    pub on_dismiss: A,
}

impl<A: Clone> NameDialog<A> {
    pub fn build(self, colors: &Colors) -> Node<A> {
        let body = Node::new(Kind::Input(self.field)).key(self.field_key).width(Length::Fixed(340.0));
        let actions = vec![
            button(ButtonKind::Text, self.cancel_label, None, true, Some(self.on_dismiss.clone()), colors)
                .key("dialog-cancel"),
            button(
                ButtonKind::Text,
                self.confirm_label,
                None,
                self.confirm_enabled,
                Some(self.on_confirm),
                colors,
            )
            .key("dialog-confirm"),
        ];
        dialog_node(Some(self.title), body, actions, self.on_dismiss, colors)
    }
}

/// Tooltip floating near `anchor` inside `bounds` (flips above near the bottom edge).
pub fn tooltip_node<A>(
    words: impl Into<Rc<str>>,
    anchor: Rect,
    bounds: Rect,
    rtl: bool,
    colors: &Colors,
) -> Node<A> {
    let words: Rc<str> = words.into();
    let est_w = (words.chars().count() as f32 * 6.8 + 16.0).min(TOOLTIP_MAX_WIDTH);
    let est_h = 26.0;
    let origin =
        place(anchor, Size { width: est_w, height: est_h }, bounds, Side::Tooltip { cursor: 20.0 }, rtl);
    let shadow = Shadow { dx: 0.0, dy: 2.0, blur: 6.0, color: Color::argb(0x4400_0000) };
    Node::stack(vec![Node::text(
        TextSpec::new(words.clone(), text::BODY_SMALL, colors.inverse_on_surface).lines(0),
    )])
    .max_width(TOOLTIP_MAX_WIDTH)
    .padding_xy(8.0, 4.0)
    .background(colors.inverse_surface)
    .radius(6.0)
    .shadow(shadow)
    .named(words)
    .role(Role::Tooltip)
    .at(origin)
}

/// `NoticePopup` of `ui/shell/NoticePopup.kt`: inverse surface pill with optional "Undo" button.
pub fn notice_node<A>(
    message: impl Into<Rc<str>>,
    action_label: Option<Rc<str>>,
    on_action: Option<A>,
    colors: &Colors,
) -> Node<A> {
    let message: Rc<str> = message.into();
    let has_action = action_label.is_some() && on_action.is_some();
    let mut parts = vec![
        Node::text(TextSpec::new(message.clone(), text::BODY_MEDIUM, colors.inverse_on_surface).lines(2))
            .edges(16.0, 10.0, if has_action { 8.0 } else { 16.0 }, 10.0),
    ];
    if let (Some(label), Some(act)) = (action_label, on_action) {
        parts.push(
            Node::stack(vec![Node::text(TextSpec::new(
                label.clone(),
                text::LABEL_LARGE,
                colors.inverse_primary,
            ))])
            .centre()
            .padding_xy(12.0, 8.0)
            .radius(ROUND)
            .hover(colors.inverse_on_surface.with_alpha(0.08))
            .named(label)
            .role(Role::Button)
            .on_click(act),
        );
    }
    let shadow = Shadow { dx: 0.0, dy: 4.0, blur: 8.0, color: Color::argb(0x4D00_0000) };
    Node::row(parts)
        .align_y(Align::Center)
        .edges(0.0, 0.0, if has_action { 6.0 } else { 0.0 }, 0.0)
        .max_width(520.0)
        .background(colors.inverse_surface)
        .radius(12.0)
        .shadow(shadow)
        .named(message)
        .role(Role::Status)
}

/// Coordinates all active overlays in one window so Escape closes only the topmost layer and
/// stale [`PopupId`]s never dismiss a newer overlay.
#[derive(Clone, Debug)]
pub struct Overlays<A, D> {
    ids: PopupIds,
    pub menu: MenuStack<A>,
    dialog: Option<(PopupId, D)>,
    tooltip: Option<(PopupId, Rc<str>, Rect)>,
    notice: Option<PopupId>,
}

impl<A, D> Default for Overlays<A, D> {
    fn default() -> Self {
        Self {
            ids: PopupIds::default(),
            menu: MenuStack::default(),
            dialog: None,
            tooltip: None,
            notice: None,
        }
    }
}

impl<A: Clone, D> Overlays<A, D> {
    pub fn open_menu(&mut self, anchor: Rect, side: Side, entries: Vec<MenuEntry<A>>) -> PopupId {
        self.tooltip = None;
        self.menu.open(&mut self.ids, anchor, side, entries)
    }

    pub fn open_submenu(&mut self, level: usize, row: usize, bounds: Rect, rtl: bool) -> Option<PopupId> {
        self.menu.open_submenu(&mut self.ids, level, row, bounds, rtl)
    }

    pub fn hover_menu(&mut self, point: Point, bounds: Rect, rtl: bool) -> bool {
        self.menu.hover_point(&mut self.ids, point, bounds, rtl)
    }

    pub fn close_menu(&mut self, id: PopupId) -> bool {
        self.menu.close(id)
    }

    pub fn open_dialog(&mut self, dialog: D) -> PopupId {
        self.menu.clear();
        self.tooltip = None;
        let id = self.ids.fresh();
        self.dialog = Some((id, dialog));
        id
    }

    pub fn dialog(&self) -> Option<(PopupId, &D)> {
        self.dialog.as_ref().map(|(id, dialog)| (*id, dialog))
    }

    pub fn dialog_mut(&mut self) -> Option<(PopupId, &mut D)> {
        self.dialog.as_mut().map(|(id, dialog)| (*id, dialog))
    }

    pub fn close_dialog(&mut self, id: PopupId) -> bool {
        if self.dialog.as_ref().is_some_and(|(open, _)| *open == id) {
            self.dialog = None;
            return true;
        }
        false
    }

    pub fn show_tooltip(&mut self, text: impl Into<Rc<str>>, anchor: Rect) -> PopupId {
        let id = self.ids.fresh();
        self.tooltip = Some((id, text.into(), anchor));
        id
    }

    pub fn tooltip(&self) -> Option<(PopupId, &str, Rect)> {
        self.tooltip.as_ref().map(|(id, text, rect)| (*id, text.as_ref(), *rect))
    }

    pub fn close_tooltip(&mut self, id: PopupId) -> bool {
        if self.tooltip.as_ref().is_some_and(|(open, _, _)| *open == id) {
            self.tooltip = None;
            return true;
        }
        false
    }

    pub fn show_notice(&mut self) -> PopupId {
        let id = self.ids.fresh();
        self.notice = Some(id);
        id
    }

    pub fn notice_id(&self) -> Option<PopupId> {
        self.notice
    }

    pub fn close_notice(&mut self, id: PopupId) -> bool {
        if self.notice == Some(id) {
            self.notice = None;
            return true;
        }
        false
    }

    /// True while a menu or modal dialog is open.
    pub fn has_modal(&self) -> bool {
        self.menu.is_open() || self.dialog.is_some()
    }

    /// Handles a key for the menu stack, if one is open.
    pub fn menu_key(&mut self, pressed: u16, mods: Mods, bounds: Rect, rtl: bool) -> MenuKey<A> {
        self.menu.key(&mut self.ids, pressed, mods, bounds, rtl)
    }

    /// Escape closes ONLY the topmost layer: submenu -> menu -> dialog -> tooltip.
    /// Returns true if something closed.
    pub fn escape(&mut self) -> bool {
        if self.menu.close_top() {
            return true;
        }
        if self.dialog.take().is_some() {
            return true;
        }
        self.tooltip.take().is_some()
    }
}
