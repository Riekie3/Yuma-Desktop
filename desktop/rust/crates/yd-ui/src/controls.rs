// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/settings/SettingsRows.kt and
// ui/yds/{Items,SettingsGroup,Headers,Modifiers,MarqueeText,SineWaveLine,Shimmer,Mascot}.kt.

//! Ready-made Material3 and YDS controls built out of plain [`Node`]s. Every interactive control
//! carries its screen-reader role, name and state, and works with mouse and keyboard.

use std::rc::Rc;

use crate::decode::Fit;
use crate::icons::IconId;
use crate::node::{
    Align, Arrange, CoverSpec, Fill, ImageSpec, Kind, Length, Marquee, Node, ProgressSpec, ROUND, Role,
    SliderSpec, TextSpec, WaveSpec,
};
use crate::theme::{Color, Colors, TextStyle, dimens, text};

const ITEM_CORNER: f32 = 12.0;
const ACTIVE_ALPHA: f32 = 0.2;

/// The four Material3 button styles used in the app.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ButtonKind {
    Filled,
    Tonal,
    Outlined,
    Text,
}

/// A Material3 button (`Button`, `FilledTonalButton`, `OutlinedButton`, `TextButton`).
pub fn button<A>(
    kind: ButtonKind,
    label: impl Into<Rc<str>>,
    icon: Option<IconId>,
    enabled: bool,
    on_click: Option<A>,
    colors: &Colors,
) -> Node<A> {
    let label: Rc<str> = label.into();
    let (bg, fg, border, hover) = if !enabled {
        let fg = colors.on_surface.with_alpha(0.38);
        let bg = match kind {
            ButtonKind::Filled | ButtonKind::Tonal => Some(colors.on_surface.with_alpha(0.12)),
            ButtonKind::Outlined | ButtonKind::Text => None,
        };
        let border = (kind == ButtonKind::Outlined).then_some(colors.on_surface.with_alpha(0.12));
        (bg, fg, border, None)
    } else {
        match kind {
            ButtonKind::Filled => {
                (Some(colors.primary), colors.on_primary, None, Some(colors.on_primary.with_alpha(0.08)))
            }
            ButtonKind::Tonal => (
                Some(colors.secondary_container),
                colors.on_secondary_container,
                None,
                Some(colors.on_secondary_container.with_alpha(0.08)),
            ),
            ButtonKind::Outlined => {
                let fg = colors.on_surface_variant;
                (None, fg, Some(colors.outline_variant), Some(fg.with_alpha(0.08)))
            }
            ButtonKind::Text => (None, colors.primary, None, Some(colors.primary.with_alpha(0.08))),
        }
    };
    let mut parts = Vec::with_capacity(2);
    if let Some(icon) = icon {
        parts.push(Node::icon(icon, 18.0, fg));
    }
    parts.push(Node::text(TextSpec::new(label.clone(), text::LABEL_LARGE, fg)));
    let (start_pad, end_pad) = match (kind, icon.is_some()) {
        (ButtonKind::Text, true) => (12.0, 16.0),
        (ButtonKind::Text, false) => (12.0, 12.0),
        (_, true) => (16.0, 24.0),
        (_, false) => (24.0, 24.0),
    };
    let mut node = Node::row(parts)
        .gap(8.0)
        .align_y(Align::Center)
        .arrange(Arrange::Center)
        .edges(start_pad, 0.0, end_pad, 0.0)
        .height(Length::Fixed(40.0))
        .radius(ROUND)
        .named(label)
        .role(Role::Button)
        .disabled(!enabled);
    if let Some(bg) = bg {
        node = node.background(bg);
    }
    if let Some(border) = border {
        node = node.border(1.0, border);
    }
    if let Some(hover) = hover {
        node = node.hover(hover);
    }
    if enabled && let Some(act) = on_click {
        node = node.on_click(act);
    }
    node
}

/// The four Material3 icon-button styles.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum IconButtonKind {
    Standard,
    Filled,
    Tonal,
    Outlined,
}

/// A round icon button; `name` is what screen readers and tooltips show.
pub struct IconButton<A> {
    pub kind: IconButtonKind,
    pub icon: IconId,
    pub name: Rc<str>,
    pub size: f32,
    pub tint: Option<Color>,
    pub enabled: bool,
    pub on_click: Option<A>,
}

impl<A> IconButton<A> {
    pub fn new(icon: IconId, name: impl Into<Rc<str>>) -> Self {
        Self {
            kind: IconButtonKind::Standard,
            icon,
            name: name.into(),
            size: 40.0,
            tint: None,
            enabled: true,
            on_click: None,
        }
    }

    pub fn kind(mut self, kind: IconButtonKind) -> Self {
        self.kind = kind;
        self
    }

    pub fn size(mut self, size: f32) -> Self {
        self.size = size;
        self
    }

    pub fn tint(mut self, tint: Color) -> Self {
        self.tint = Some(tint);
        self
    }

    pub fn enabled(mut self, enabled: bool) -> Self {
        self.enabled = enabled;
        self
    }

    pub fn on_click(mut self, action: A) -> Self {
        self.on_click = Some(action);
        self
    }

    pub fn build(self, colors: &Colors) -> Node<A> {
        let (bg, default_fg, border, hover) = if !self.enabled {
            let fg = colors.on_surface.with_alpha(0.38);
            let bg = matches!(self.kind, IconButtonKind::Filled | IconButtonKind::Tonal)
                .then_some(colors.on_surface.with_alpha(0.12));
            let border =
                (self.kind == IconButtonKind::Outlined).then_some(colors.on_surface.with_alpha(0.12));
            (bg, fg, border, None)
        } else {
            match self.kind {
                IconButtonKind::Standard => {
                    (None, colors.on_surface_variant, None, Some(colors.on_surface.with_alpha(0.08)))
                }
                IconButtonKind::Filled => {
                    (Some(colors.primary), colors.on_primary, None, Some(colors.on_primary.with_alpha(0.08)))
                }
                IconButtonKind::Tonal => (
                    Some(colors.secondary_container),
                    colors.on_secondary_container,
                    None,
                    Some(colors.on_secondary_container.with_alpha(0.08)),
                ),
                IconButtonKind::Outlined => (
                    None,
                    colors.on_surface_variant,
                    Some(colors.outline),
                    Some(colors.on_surface.with_alpha(0.08)),
                ),
            }
        };
        let fg = if self.enabled { self.tint.unwrap_or(default_fg) } else { default_fg };
        let icon_size = (self.size * 0.55).round().clamp(16.0, 28.0);
        let mut node = Node::stack(vec![Node::icon(self.icon, icon_size, fg)])
            .centre()
            .size(self.size, self.size)
            .radius(ROUND)
            .named(self.name)
            .role(Role::Button)
            .disabled(!self.enabled);
        if let Some(bg) = bg {
            node = node.background(bg);
        }
        if let Some(border) = border {
            node = node.border(1.0, border);
        }
        if let Some(hover) = hover {
            node = node.hover(hover);
        }
        if self.enabled
            && let Some(act) = self.on_click
        {
            node = node.on_click(act);
        }
        node
    }
}

/// Material's `AssistChip`: a name to click, 48 high with the room around it.
pub fn assist_chip<A>(label: impl Into<Rc<str>>, on_click: A, colors: &Colors) -> Node<A> {
    let label: Rc<str> = label.into();
    let chip =
        Node::row(vec![Node::text(TextSpec::new(label.clone(), text::LABEL_LARGE, colors.on_surface))])
            .align_y(Align::Center)
            .padding_xy(16.0, 0.0)
            .height(Length::Fixed(32.0))
            .radius(8.0)
            .border(1.0, colors.outline_variant)
            .hover(colors.on_surface.with_alpha(0.08))
            .named(label)
            .role(Role::Button)
            .on_click(on_click);
    Node::stack(vec![chip]).padding_xy(0.0, 8.0)
}

/// A filter chip: `pill` matches `ChipsRow` (`20 dp` corners, no border), else Material's outlined
/// `FilterChip` (`8 dp` corners, border when unselected).
pub fn filter_chip<A>(
    label: impl Into<Rc<str>>,
    selected: bool,
    icon: Option<IconId>,
    pill: bool,
    enabled: bool,
    on_click: Option<A>,
    colors: &Colors,
) -> Node<A> {
    let label: Rc<str> = label.into();
    let leading = if selected && pill { Some(IconId::Check) } else { icon };
    let (bg, fg, border) = if !enabled {
        let fg = colors.on_surface.with_alpha(0.38);
        let bg = if selected || pill { Some(colors.on_surface.with_alpha(0.12)) } else { None };
        let border = (!pill && !selected).then_some(colors.on_surface.with_alpha(0.12));
        (bg, fg, border)
    } else if selected {
        (Some(colors.secondary_container), colors.on_secondary_container, None)
    } else if pill {
        (Some(colors.surface_container_high), colors.on_surface_variant, None)
    } else {
        (None, colors.on_surface_variant, Some(colors.outline_variant))
    };
    let mut parts = Vec::with_capacity(2);
    if let Some(icon) = leading {
        parts.push(Node::icon(icon, 18.0, fg));
    }
    parts.push(Node::text(TextSpec::new(label.clone(), text::LABEL_LARGE, fg)));
    let start_pad = if leading.is_some() { 8.0 } else { 16.0 };
    let height = if pill { 36.0 } else { 32.0 };
    let radius = if pill { 20.0 } else { 8.0 };
    let mut node = Node::row(parts)
        .gap(8.0)
        .align_y(Align::Center)
        .edges(start_pad, 0.0, 16.0, 0.0)
        .height(Length::Fixed(height))
        .radius(radius)
        .named(label)
        .role(Role::Button)
        .selected(selected)
        .checked(selected)
        .disabled(!enabled);
    if let Some(bg) = bg {
        node = node.background(bg);
    }
    if let Some(border) = border {
        node = node.border(1.0, border);
    }
    if enabled {
        node = node.hover(colors.on_surface.with_alpha(0.08));
        if let Some(act) = on_click {
            node = node.on_click(act);
        }
    }
    node
}

/// One row of filter chips that scrolls sideways (`ChipsRow` in `Headers.kt`).
pub fn chips_row<A>(chips: Vec<Node<A>>) -> Node<A> {
    Node::scroll_row(chips).gap(8.0).padding_xy(16.0, 8.0).fill_width()
}

/// A Material3 switch (`52 × 32` track, `24` or `16` round thumb). Pass `on_click = None` when
/// the enclosing row handles toggling (as in `ToggleRow`).
pub fn switch<A>(
    checked: bool,
    enabled: bool,
    name: Option<Rc<str>>,
    on_click: Option<A>,
    colors: &Colors,
) -> Node<A> {
    let (track, border, thumb_color, thumb_size, inset) = if !enabled {
        if checked {
            (colors.on_surface.with_alpha(0.12), None, colors.surface, 24.0, 4.0)
        } else {
            (
                colors.surface_container_highest.with_alpha(0.12),
                Some(colors.on_surface.with_alpha(0.12)),
                colors.on_surface.with_alpha(0.38),
                16.0,
                8.0,
            )
        }
    } else if checked {
        (colors.primary, None, colors.on_primary, 24.0, 4.0)
    } else {
        (colors.surface_container_highest, Some(colors.outline), colors.outline, 16.0, 8.0)
    };
    let thumb = Node::stack(vec![]).size(thumb_size, thumb_size).background(thumb_color).radius(ROUND);
    let mut node = Node::row(vec![thumb])
        .size(52.0, 32.0)
        .align_y(Align::Center)
        .arrange(if checked { Arrange::End } else { Arrange::Start })
        .padding_xy(inset, 0.0)
        .background(track)
        .radius(ROUND)
        .role(Role::Switch)
        .checked(checked)
        .disabled(!enabled);
    if let Some(border) = border {
        node = node.border(2.0, border);
    }
    if let Some(name) = name {
        node = node.named(name);
    }
    if enabled && let Some(act) = on_click {
        node = node.on_click(act);
    }
    node
}

/// A Material3 check box (`18 × 18` square inside a `40 × 40` target).
pub fn checkbox<A>(
    checked: bool,
    enabled: bool,
    name: Option<Rc<str>>,
    on_click: Option<A>,
    colors: &Colors,
) -> Node<A> {
    let inner = if checked {
        let bg = if enabled { colors.primary } else { colors.on_surface.with_alpha(0.38) };
        let fg = if enabled { colors.on_primary } else { colors.surface };
        Node::stack(vec![Node::icon(IconId::Check, 14.0, fg)])
            .centre()
            .size(18.0, 18.0)
            .background(bg)
            .radius(2.0)
    } else {
        let edge = if enabled { colors.on_surface_variant } else { colors.on_surface.with_alpha(0.38) };
        Node::stack(vec![]).size(18.0, 18.0).border(2.0, edge).radius(2.0)
    };
    let mut node = Node::stack(vec![inner])
        .centre()
        .size(40.0, 40.0)
        .radius(ROUND)
        .role(Role::CheckBox)
        .checked(checked)
        .disabled(!enabled);
    if let Some(name) = name {
        node = node.named(name);
    }
    if enabled {
        node = node.hover(colors.on_surface.with_alpha(0.08));
        if let Some(act) = on_click {
            node = node.on_click(act);
        }
    }
    node
}

/// A clickable row with a check box and label.
pub fn checkbox_row<A>(
    checked: bool,
    title: impl Into<Rc<str>>,
    description: Option<Rc<str>>,
    enabled: bool,
    on_click: Option<A>,
    colors: &Colors,
) -> Node<A> {
    let title: Rc<str> = title.into();
    let mut row = Node::row(vec![
        checkbox(checked, enabled, None, None, colors),
        setting_texts(title.clone(), description, colors).width(Length::Fill(1.0)),
    ])
    .gap(8.0)
    .align_y(Align::Center)
    .fill_width()
    .padding_xy(8.0, 4.0)
    .radius(8.0)
    .named(title)
    .role(Role::CheckBox)
    .checked(checked)
    .disabled(!enabled);
    if enabled {
        row = row.hover(colors.on_surface.with_alpha(0.06));
        if let Some(act) = on_click {
            row = row.on_click(act).press_scale(0.99);
        }
    }
    row
}

/// A Material3 radio indicator (`20 × 20` outer circle, `10 × 10` inner dot when selected).
pub fn radio_button<A>(selected: bool, enabled: bool, colors: &Colors) -> Node<A> {
    let color = if !enabled {
        colors.on_surface.with_alpha(0.38)
    } else if selected {
        colors.primary
    } else {
        colors.on_surface_variant
    };
    let children = if selected {
        vec![Node::stack(vec![]).size(10.0, 10.0).background(color).radius(ROUND)]
    } else {
        Vec::new()
    };
    Node::stack(children).centre().size(20.0, 20.0).border(2.0, color).radius(ROUND)
}

/// A radio choice row: clicking anywhere on the row selects it.
pub fn radio_row<A>(
    selected: bool,
    title: impl Into<Rc<str>>,
    description: Option<Rc<str>>,
    enabled: bool,
    on_click: Option<A>,
    colors: &Colors,
) -> Node<A> {
    let title: Rc<str> = title.into();
    let mut row = Node::row(vec![
        radio_button(selected, enabled, colors),
        setting_texts(title.clone(), description, colors).width(Length::Fill(1.0)),
    ])
    .gap(12.0)
    .align_y(Align::Center)
    .fill_width()
    .padding_xy(12.0, 8.0)
    .radius(8.0)
    .named(title)
    .role(Role::RadioButton)
    .checked(selected)
    .selected(selected)
    .disabled(!enabled);
    if enabled {
        row = row.hover(colors.on_surface.with_alpha(0.06));
        if let Some(act) = on_click {
            row = row.on_click(act).press_scale(0.99);
        }
    }
    row
}

/// A row of tabs with an underline indicator under the active tab.
pub fn tabs<A>(
    items: impl IntoIterator<Item = (Rc<str>, Option<IconId>, bool, A)>,
    colors: &Colors,
) -> Node<A> {
    let buttons = items
        .into_iter()
        .map(|(label, icon, active, act)| {
            let fg = if active { colors.primary } else { colors.on_surface_variant };
            let mut inner = Vec::with_capacity(2);
            if let Some(icon) = icon {
                inner.push(Node::icon(icon, 18.0, fg));
            }
            inner.push(Node::text(TextSpec::new(label.clone(), text::TITLE_SMALL, fg)));
            let content = Node::row(inner)
                .gap(8.0)
                .align_y(Align::Center)
                .arrange(Arrange::Center)
                .padding_xy(16.0, 0.0)
                .height(Length::Fixed(41.0));
            let indicator = Node::stack(vec![])
                .fill_width()
                .height(Length::Fixed(3.0))
                .background(if active { colors.primary } else { Color::default() })
                .radius(ROUND);
            Node::column(vec![content, indicator])
                .align_x(Align::Center)
                .hover(colors.on_surface.with_alpha(0.06))
                .radius(8.0)
                .named(label)
                .role(Role::Tab)
                .selected(active)
                .on_click(act)
                .press_scale(1.0)
        })
        .collect();
    Node::column(vec![
        Node::row(buttons).gap(4.0).fill_width().role(Role::TabList),
        Node::stack(vec![]).fill_width().height(Length::Fixed(1.0)).background(colors.outline_variant),
    ])
    .fill_width()
}

/// A Material3 slider (`0.0..=1.0`).
pub fn slider<A>(value: f32, enabled: bool, name: impl Into<Rc<str>>, colors: &Colors) -> Node<A> {
    Node::slider(SliderSpec::new(value, colors).enabled(enabled)).named(name).fill_width()
}

/// Material's thick slider, as in the settings.
pub fn thick_slider<A>(value: f32, enabled: bool, name: impl Into<Rc<str>>, colors: &Colors) -> Node<A> {
    Node::slider(SliderSpec::new(value, colors).thick().enabled(enabled)).named(name).fill_width()
}

/// A compact slider for the now-playing bar (`CompactSlider`).
pub fn compact_slider<A>(value: f32, enabled: bool, name: impl Into<Rc<str>>, colors: &Colors) -> Node<A> {
    Node::slider(SliderSpec::new(value, colors).compact().enabled(enabled)).named(name).fill_width()
}

/// `SettingsSection` of `SettingsRows.kt`.
pub fn settings_section<A>(title: impl Into<Rc<str>>, colors: &Colors) -> Node<A> {
    let title: Rc<str> = title.into();
    Node::stack(vec![Node::text(TextSpec::new(title.clone(), text::TITLE_MEDIUM, colors.primary))])
        .edges(0.0, 16.0, 0.0, 4.0)
        .named(title)
        .role(Role::Heading)
}

/// `SettingTexts` of `SettingsRows.kt`: title (`bodyLarge`) and optional description (`bodySmall`).
pub fn setting_texts<A>(title: impl Into<Rc<str>>, description: Option<Rc<str>>, colors: &Colors) -> Node<A> {
    let mut parts =
        vec![Node::text(TextSpec::new(title, text::BODY_LARGE, colors.text_primary).lines(0)).fill_width()];
    if let Some(description) = description {
        parts.push(
            Node::text(TextSpec::new(description, text::BODY_SMALL, colors.text_secondary).lines(0))
                .fill_width(),
        );
    }
    Node::column(parts).gap(2.0).fill_width()
}

/// `ToggleRow` of `SettingsRows.kt`: clicking anywhere on the row flips the switch.
pub fn toggle_row<A>(
    checked: bool,
    title: impl Into<Rc<str>>,
    description: Option<Rc<str>>,
    enabled: bool,
    on_click: Option<A>,
    colors: &Colors,
) -> Node<A> {
    let title: Rc<str> = title.into();
    let mut row = Node::row(vec![
        setting_texts(title.clone(), description, colors).width(Length::Fill(1.0)),
        switch(checked, enabled, None, None, colors),
    ])
    .gap(16.0)
    .align_y(Align::Center)
    .fill_width()
    .padding_xy(0.0, 10.0)
    .radius(8.0)
    .named(title)
    .role(Role::Switch)
    .checked(checked)
    .disabled(!enabled);
    if enabled {
        row = row.hover(colors.on_surface.with_alpha(0.05));
        if let Some(act) = on_click {
            row = row.on_click(act).press_scale(0.99);
        }
    }
    row
}

/// `ChipRow` of `SettingsRows.kt`: title, description, and a wrapping row of outlined chips.
pub fn chip_row<A>(
    title: impl Into<Rc<str>>,
    description: Option<Rc<str>>,
    chips: Vec<Node<A>>,
    colors: &Colors,
) -> Node<A> {
    Node::column(vec![
        setting_texts(title, description, colors),
        // Material gives a chip 48 dp to be pressed in: 8 above and below what is seen.
        Node::wrap(chips).wrap_gap(8.0, 16.0).edges(0.0, 12.0, 0.0, 8.0).fill_width(),
    ])
    .fill_width()
    .padding_xy(0.0, 10.0)
}

/// `PickerSetting` row of `SettingsRows.kt`: texts on the start side, outlined button on the end.
pub fn picker_row<A>(
    title: impl Into<Rc<str>>,
    description: Option<Rc<str>>,
    selected_label: impl Into<Rc<str>>,
    enabled: bool,
    on_open: Option<A>,
    colors: &Colors,
) -> Node<A> {
    let title: Rc<str> = title.into();
    Node::row(vec![
        setting_texts(title.clone(), description, colors).width(Length::Fill(1.0)),
        button(ButtonKind::Outlined, selected_label, None, enabled, on_open, colors),
    ])
    .gap(16.0)
    .align_y(Align::Center)
    .fill_width()
    .padding_xy(0.0, 10.0)
}

/// `Hint` of `SettingsRows.kt`.
pub fn hint<A>(words: impl Into<Rc<str>>, colors: &Colors) -> Node<A> {
    Node::text(TextSpec::new(words, text::BODY_SMALL, colors.text_secondary).lines(0))
}

/// `SettingsGroup` of `SettingsGroup.kt`: titled rounded card holding related settings rows.
pub fn settings_group<A>(title: Option<Rc<str>>, children: Vec<Node<A>>, colors: &Colors) -> Node<A> {
    let mut parts = Vec::with_capacity(2);
    if let Some(title) = title {
        parts.push(
            Node::stack(vec![Node::text(
                TextSpec::new(title.clone(), text::LABEL_LARGE, colors.primary).weight(500),
            )])
            .edges(16.0, 16.0, 0.0, 8.0)
            .named(title)
            .role(Role::Heading),
        );
    }
    let card = Node::column(children)
        .fill_width()
        .padding_xy(0.0, 4.0)
        .background(colors.surface_variant.with_alpha(0.3))
        .radius(dimens::SETTINGS_GROUP_CORNER_RADIUS)
        .clip();
    parts.push(card);
    Node::column(parts).fill_width()
}

/// `SettingsGroupRow` of `SettingsGroup.kt`: optional icon badge, title, description, trailing.
pub fn settings_group_row<A>(
    title: impl Into<Rc<str>>,
    icon: Option<IconId>,
    description: Option<Rc<str>>,
    trailing: Option<Node<A>>,
    on_click: Option<A>,
    colors: &Colors,
) -> Node<A> {
    let title: Rc<str> = title.into();
    let mut parts = Vec::with_capacity(3);
    if let Some(icon) = icon {
        parts.push(
            Node::stack(vec![Node::icon(icon, 22.0, colors.primary)])
                .centre()
                .size(40.0, 40.0)
                .background(colors.primary.with_alpha(0.12))
                .radius(12.0),
        );
    }
    parts.push(setting_texts(title.clone(), description, colors).width(Length::Fill(1.0)));
    if let Some(trailing) = trailing {
        parts.push(trailing);
    }
    let mut row =
        Node::row(parts).gap(16.0).align_y(Align::Center).fill_width().padding_xy(16.0, 12.0).named(title);
    if let Some(act) = on_click {
        row = row
            .hover(colors.ripple_color.with_alpha(colors.ripple_color.a / 2.0))
            .role(Role::Button)
            .on_click(act)
            .press_scale(0.99);
    }
    row
}

/// Linear progress bar (`LinearProgressIndicator`). `None` animates as indeterminate.
pub fn linear_progress<A>(value: Option<f32>, colors: &Colors) -> Node<A> {
    Node::progress(ProgressSpec {
        circular: false,
        value,
        color: colors.primary,
        track: colors.surface_container_highest,
        stroke: 4.0,
    })
    .fill_width()
}

/// Circular progress ring (`CircularProgressIndicator`). `None` spins while animations are on.
pub fn circular_progress<A>(value: Option<f32>, size: f32, stroke: f32, colors: &Colors) -> Node<A> {
    Node::progress(ProgressSpec {
        circular: true,
        value,
        color: colors.primary,
        track: if value.is_some() { colors.surface_container_highest } else { Color::default() },
        stroke,
    })
    .size(size, size)
}

/// Small rounded text badge (e.g. `ImportantBadge` in News).
pub fn badge_pill<A>(label: impl Into<Rc<str>>, bg: Color, fg: Color) -> Node<A> {
    Node::stack(vec![Node::text(TextSpec::new(label, text::LABEL_SMALL, fg).weight(700))])
        .padding_xy(8.0, 2.0)
        .background(bg)
        .radius(6.0)
}

/// Small circular dot badge (e.g. unread news indicator in the sidebar).
pub fn badge_dot<A>(color: Color) -> Node<A> {
    Node::stack(vec![]).size(8.0, 8.0).background(color).radius(ROUND)
}

/// Explicit content icon badge (`16 dp`).
pub fn explicit_badge<A>(colors: &Colors) -> Node<A> {
    Node::icon(IconId::Explicit, 16.0, colors.text_secondary).named(spoken::explicit())
}

/// One line of text that scrolls sideways when it overflows (`MarqueeText.kt`).
pub fn marquee_text<A>(
    words: impl Into<Rc<str>>,
    style: TextStyle,
    color: Color,
    scrolling: Marquee,
) -> Node<A> {
    Node::text(TextSpec::new(words, style, color).marquee(scrolling))
}

/// A wavy line (`SineWaveLine.kt`).
pub fn sine_wave_line<A>(color: Color, animate: bool) -> Node<A> {
    Node::wave(WaveSpec { color, stroke_width: 2.0, amplitude: 4.0, waves: 6.0, animate, duration_ms: 2000 })
        .height(Length::Fixed(16.0))
        .fill_width()
}

/// `ShimmerHost` of `Shimmer.kt`: fades lower rows out and sweeps a band of light across them.
pub fn shimmer_host<A>(children: Vec<Node<A>>) -> Node<A> {
    Node::column(children).fill_width().shimmer()
}

/// `TextPlaceholder` of `Shimmer.kt`. `width_part` is the fraction of the parent's width (0.25..0.75).
pub fn text_placeholder<A>(height: f32, width_part: f32, colors: &Colors) -> Node<A> {
    Node::stack(vec![
        Node::stack(vec![])
            .width(Length::Fill(width_part.clamp(0.1, 1.0)))
            .height(Length::Fixed(height))
            .background(colors.on_surface)
            .radius(4.0),
    ])
    .padding_xy(0.0, 4.0)
    .fill_width()
}

/// `ListItemPlaceholder` of `Shimmer.kt`.
pub fn list_item_placeholder<A>(colors: &Colors) -> Node<A> {
    let thumb = Node::stack(vec![])
        .size(dimens::LIST_THUMBNAIL_SIZE, dimens::LIST_THUMBNAIL_SIZE)
        .background(colors.on_surface)
        .radius(dimens::THUMBNAIL_CORNER_RADIUS);
    let lines =
        Node::column(vec![text_placeholder(12.0, 0.62, colors), text_placeholder(12.0, 0.42, colors)])
            .padding_xy(6.0, 0.0)
            .width(Length::Fill(1.0));
    Node::row(vec![Node::stack(vec![thumb]).padding(8.0), lines])
        .align_y(Align::Center)
        .height(Length::Fixed(dimens::LIST_ITEM_HEIGHT))
        .padding_xy(8.0, 0.0)
}

/// `GridItemPlaceholder` of `Shimmer.kt`.
pub fn grid_item_placeholder<A>(colors: &Colors) -> Node<A> {
    let thumb = Node::stack(vec![])
        .size(dimens::GRID_THUMBNAIL_HEIGHT, dimens::GRID_THUMBNAIL_HEIGHT)
        .background(colors.on_surface)
        .radius(dimens::GRID_THUMBNAIL_CORNER_RADIUS);
    Node::column(vec![
        thumb,
        Node::gap_box(0.0, 6.0),
        text_placeholder(12.0, 0.68, colors),
        text_placeholder(12.0, 0.46, colors),
    ])
    .padding(8.0)
    .width(Length::Fixed(dimens::GRID_THUMBNAIL_HEIGHT + 16.0))
}

/// `ButtonPlaceholder` of `Shimmer.kt`.
pub fn button_placeholder<A>(width: f32, colors: &Colors) -> Node<A> {
    Node::stack(vec![]).size(width, 40.0).background(colors.on_surface).radius(ROUND)
}

/// A cover box (`Cover.kt`): placeholder with note icon, optional picture URL, round corners.
pub fn cover_box<A>(url: Option<Rc<str>>, size: f32, radius: f32, colors: &Colors) -> Node<A> {
    cover_box_with_icon(url, size, radius, IconId::MusicNote, colors)
}

/// A cover box with a specific placeholder icon (`MusicNote`, `Album`, `Artist`, `QueueMusic`).
pub fn cover_box_with_icon<A>(
    url: Option<Rc<str>>,
    size: f32,
    radius: f32,
    placeholder: IconId,
    colors: &Colors,
) -> Node<A> {
    Node::new(Kind::Cover(CoverSpec {
        url,
        background: colors.surface_container_highest,
        icon: colors.text_secondary,
    }))
    .cover_icon(placeholder)
    .size(size, size)
    .radius(radius)
}

/// `NavigationTitle` of `Headers.kt`: section heading with optional label, subtitle, thumbnail
/// and click arrow.
pub fn navigation_title<A>(
    title: impl Into<Rc<str>>,
    label: Option<Rc<str>>,
    subtitle: Option<Rc<str>>,
    thumbnail: Option<Node<A>>,
    on_click: Option<A>,
    colors: &Colors,
) -> Node<A> {
    let title: Rc<str> = title.into();
    let mut texts = Vec::with_capacity(3);
    if let Some(label) = label {
        texts.push(Node::text(TextSpec::new(label, text::LABEL_LARGE, colors.on_surface)));
    }
    texts.push(Node::text(TextSpec::new(title.clone(), text::TITLE_LARGE, colors.on_surface).weight(700)));
    if let Some(subtitle) = subtitle {
        texts.push(Node::text(TextSpec::new(subtitle, text::BODY_MEDIUM, colors.secondary)));
    }
    let mut parts = Vec::with_capacity(3);
    if let Some(thumbnail) = thumbnail {
        parts.push(thumbnail);
    }
    parts.push(Node::column(texts).width(Length::Fill(1.0)));
    let clickable = on_click.is_some();
    if clickable {
        parts.push(Node::icon(IconId::ArrowForward, 24.0, colors.primary));
    }
    let mut row = Node::row(parts)
        .gap(12.0)
        .align_y(Align::Center)
        .fill_width()
        .padding_xy(16.0, 10.0)
        .radius(ITEM_CORNER)
        .named(title);
    if let Some(act) = on_click {
        row = row
            .hover(colors.ripple_color.with_alpha(colors.ripple_color.a / 2.0))
            .role(Role::Button)
            .on_click(act)
            .press_scale(0.99);
    } else {
        row = row.role(Role::Heading);
    }
    row
}

/// `YdsListItem` of `Items.kt`: thumbnail, title + subtitle (marquee on hover), trailing.
pub struct ListItem<A> {
    pub title: Rc<str>,
    pub subtitle: Option<Rc<str>>,
    pub badges: Vec<Node<A>>,
    pub active: bool,
    pub thumbnail: Node<A>,
    pub trailing: Vec<Node<A>>,
    pub on_click: Option<A>,
}

impl<A> ListItem<A> {
    pub fn new(title: impl Into<Rc<str>>, thumbnail: Node<A>) -> Self {
        Self {
            title: title.into(),
            subtitle: None,
            badges: Vec::new(),
            active: false,
            thumbnail,
            trailing: Vec::new(),
            on_click: None,
        }
    }

    pub fn subtitle(mut self, subtitle: impl Into<Rc<str>>) -> Self {
        self.subtitle = Some(subtitle.into());
        self
    }

    pub fn badges(mut self, badges: Vec<Node<A>>) -> Self {
        self.badges = badges;
        self
    }

    pub fn active(mut self, active: bool) -> Self {
        self.active = active;
        self
    }

    pub fn trailing(mut self, trailing: Vec<Node<A>>) -> Self {
        self.trailing = trailing;
        self
    }

    pub fn on_click(mut self, action: A) -> Self {
        self.on_click = Some(action);
        self
    }

    pub fn build(self, colors: &Colors) -> Node<A> {
        let title_color = if self.active { colors.primary } else { colors.text_primary };
        let mut col = vec![
            marquee_text(
                self.title.clone(),
                text::BODY_LARGE.with_weight(600),
                title_color,
                Marquee::OnHover,
            )
            .fill_width(),
        ];
        if self.subtitle.is_some() || !self.badges.is_empty() {
            let mut sub_row = self.badges;
            if let Some(subtitle) = self.subtitle {
                sub_row.push(
                    marquee_text(subtitle, text::BODY_SMALL, colors.text_secondary, Marquee::OnHover)
                        .width(Length::Fill(1.0)),
                );
            }
            col.push(Node::row(sub_row).gap(4.0).align_y(Align::Center).fill_width());
        }
        let mut parts =
            vec![self.thumbnail, Node::column(col).gap(2.0).padding_xy(12.0, 0.0).width(Length::Fill(1.0))];
        parts.extend(self.trailing);
        let mut inner = Node::row(parts)
            .align_y(Align::Center)
            .fill_width()
            .height(Length::Fixed(dimens::LIST_ITEM_HEIGHT))
            .padding_xy(8.0, 0.0)
            .radius(ITEM_CORNER)
            .clip()
            .hover(colors.ripple_color.with_alpha(colors.ripple_color.a / 2.0))
            .named(self.title)
            .role(Role::ListItem)
            .selected(self.active);
        if self.active {
            inner = inner.background(colors.glass_border.with_alpha(ACTIVE_ALPHA));
        }
        if let Some(act) = self.on_click {
            inner = inner.on_click(act).press_scale(0.99);
        }
        Node::stack(vec![inner]).padding_xy(8.0, 0.0).fill_width()
    }
}

/// `YdsGridItem` builder with optional subtitle, badges, hover play button, and right-click menu.
pub struct GridItem<A> {
    pub title: Rc<str>,
    pub subtitle: Option<Rc<str>>,
    pub badges: Vec<Node<A>>,
    pub thumbnail_width: f32,
    pub thumbnail: Node<A>,
    pub on_click: Option<A>,
    pub on_play: Option<A>,
    pub on_menu: Option<A>,
    pub play_label: Rc<str>,
}

impl<A> GridItem<A> {
    pub fn new(title: impl Into<Rc<str>>, thumbnail: Node<A>) -> Self {
        Self {
            title: title.into(),
            subtitle: None,
            badges: Vec::new(),
            thumbnail_width: dimens::GRID_THUMBNAIL_HEIGHT,
            thumbnail,
            on_click: None,
            on_play: None,
            on_menu: None,
            play_label: "Play".into(),
        }
    }

    pub fn subtitle(mut self, subtitle: impl Into<Rc<str>>) -> Self {
        let s: Rc<str> = subtitle.into();
        if !s.is_empty() {
            self.subtitle = Some(s);
        }
        self
    }

    pub fn badges(mut self, badges: Vec<Node<A>>) -> Self {
        self.badges = badges;
        self
    }

    pub fn width(mut self, thumbnail_width: f32) -> Self {
        self.thumbnail_width = thumbnail_width;
        self
    }

    pub fn on_click(mut self, action: A) -> Self {
        self.on_click = Some(action);
        self
    }

    pub fn on_play(mut self, action: A, label: impl Into<Rc<str>>) -> Self {
        self.on_play = Some(action);
        self.play_label = label.into();
        self
    }

    pub fn on_menu(mut self, action: A) -> Self {
        self.on_menu = Some(action);
        self
    }

    pub fn build(self, colors: &Colors) -> Node<A> {
        let mut thumb_layers = vec![self.thumbnail];
        if let Some(play_act) = self.on_play {
            let play_btn = Node::stack(vec![Node::icon(IconId::Play, 20.0, colors.on_primary)])
                .centre()
                .size(40.0, 40.0)
                .radius(ROUND)
                .background(colors.primary)
                .named(self.play_label)
                .role(Role::Button)
                .on_click(play_act)
                .show_on_hover();
            thumb_layers.push(Node::stack(vec![play_btn]).self_align(Align::End, Align::End).padding(8.0));
        }
        let mut col = vec![
            Node::stack(thumb_layers).centre(),
            Node::gap_box(0.0, 8.0),
            marquee_text(
                self.title.clone(),
                text::BODY_MEDIUM.with_weight(700),
                colors.text_primary,
                Marquee::OnHover,
            )
            .fill_width(),
        ];
        if self.subtitle.is_some() || !self.badges.is_empty() {
            let mut sub_row = self.badges;
            if let Some(subtitle) = self.subtitle {
                sub_row.push(
                    marquee_text(subtitle, text::BODY_SMALL, colors.text_secondary, Marquee::OnHover)
                        .width(Length::Fill(1.0)),
                );
            }
            col.push(Node::row(sub_row).gap(4.0).align_y(Align::Center).fill_width());
        }
        let mut card = Node::column(col)
            .width(Length::Fixed(self.thumbnail_width + 16.0))
            .padding(8.0)
            .radius(ITEM_CORNER)
            .clip()
            .hover(colors.ripple_color.with_alpha(colors.ripple_color.a / 2.0))
            .named(self.title)
            .role(Role::Button);
        if let Some(act) = self.on_click {
            card = card.on_click(act).press_scale(0.98);
        }
        if let Some(menu) = self.on_menu {
            card = card.on_menu(menu);
        }
        card
    }
}

/// `YdsGridItem` of `Items.kt`: picture card with title and subtitle underneath.
pub fn yds_grid_item<A>(
    title: impl Into<Rc<str>>,
    subtitle: Option<Rc<str>>,
    thumbnail_width: f32,
    thumbnail: Node<A>,
    on_click: Option<A>,
    colors: &Colors,
) -> Node<A> {
    let mut item = GridItem::new(title, thumbnail).width(thumbnail_width);
    if let Some(subtitle) = subtitle {
        item = item.subtitle(subtitle);
    }
    if let Some(act) = on_click {
        item = item.on_click(act);
    }
    item.build(colors)
}

/// A round shadow behind an icon drawn on top of artwork (`transparentIconShadow`).
pub fn transparent_icon_shadow<A>(icon: Node<A>, size: f32, alpha: f32) -> Node<A> {
    let black = Color::argb(0xFF00_0000);
    let stops: Rc<[(f32, Color)]> = Rc::from([(0.0, black.with_alpha(alpha)), (1.0, black.with_alpha(0.0))]);
    Node::stack(vec![icon]).centre().size(size, size).background(Fill::Radial(stops))
}

/// The five mascot expressions (`YumaMood` in `Mascot.kt`).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum YumaMood {
    Chill,
    Alert,
    Stress,
    Panic,
    Shrug,
}

impl YumaMood {
    pub const ALL: [Self; 5] = [Self::Chill, Self::Alert, Self::Stress, Self::Panic, Self::Shrug];

    pub fn name(self) -> &'static str {
        match self {
            Self::Chill => "Chill",
            Self::Alert => "Alert",
            Self::Stress => "Stress",
            Self::Panic => "Panic",
            Self::Shrug => "Shrug",
        }
    }

    fn key(self) -> &'static str {
        match self {
            Self::Chill => "mascot:chill",
            Self::Alert => "mascot:alert",
            Self::Stress => "mascot:stress",
            Self::Panic => "mascot:panic",
            Self::Shrug => "mascot:shrug",
        }
    }

    fn bytes(self) -> &'static [u8] {
        match self {
            Self::Chill => {
                include_bytes!("../../../../app/src/main/composeResources/drawable/yuma_chill.webp")
            }
            Self::Alert => {
                include_bytes!("../../../../app/src/main/composeResources/drawable/yuma_alert.webp")
            }
            Self::Stress => {
                include_bytes!("../../../../app/src/main/composeResources/drawable/yuma_stress.webp")
            }
            Self::Panic => {
                include_bytes!("../../../../app/src/main/composeResources/drawable/yuma_panic.webp")
            }
            Self::Shrug => {
                include_bytes!("../../../../app/src/main/composeResources/drawable/yuma_shrug.webp")
            }
        }
    }
}

/// `YumaMascot` of `Mascot.kt`.
pub fn yuma_mascot<A>(mood: YumaMood, size: f32) -> Node<A> {
    Node::image(ImageSpec { key: mood.key(), bytes: mood.bytes(), fit: Fit::Inside }).size(size, size)
}

/// `YumaEmptyState` of `Mascot.kt`.
pub fn yuma_empty_state<A>(
    title: impl Into<Rc<str>>,
    mood: YumaMood,
    subtitle: Option<Rc<str>>,
    action: Option<Node<A>>,
    colors: &Colors,
) -> Node<A> {
    let mut parts = vec![
        yuma_mascot(mood, 150.0),
        Node::gap_box(0.0, 16.0),
        Node::text(
            TextSpec::new(title, text::TITLE_MEDIUM, colors.on_surface).weight(600).centred().lines(0),
        ),
    ];
    if let Some(subtitle) = subtitle
        && !subtitle.trim().is_empty()
    {
        parts.push(Node::gap_box(0.0, 8.0));
        parts.push(Node::text(
            TextSpec::new(subtitle, text::BODY_MEDIUM, colors.on_surface_variant.with_alpha(0.75))
                .centred()
                .lines(0),
        ));
    }
    if let Some(action) = action {
        parts.push(Node::gap_box(0.0, 16.0));
        parts.push(action);
    }
    Node::stack(vec![Node::column(parts).align_x(Align::Center)]).centre().fill_width().padding_xy(24.0, 32.0)
}

trait StyleExt {
    fn with_weight(self, weight: u16) -> Self;
}

impl StyleExt for TextStyle {
    fn with_weight(mut self, weight: u16) -> Self {
        self.weight = weight;
        self
    }
}

/// The few names the controls say themselves to a screen reader, in the program's language. Set
/// once by the program; English until then. For the window's thread only.
pub mod spoken {
    use std::cell::RefCell;
    use std::rc::Rc;

    thread_local! {
        static NAMES: RefCell<(Rc<str>, Rc<str>)> = RefCell::new(("Close".into(), "Explicit".into()));
    }

    /// Sets the name of the dark area behind a dialog and that of the "explicit" badge.
    pub fn set(close: &str, explicit: &str) {
        NAMES.with(|names| *names.borrow_mut() = (close.into(), explicit.into()));
    }

    pub fn close() -> Rc<str> {
        NAMES.with(|names| names.borrow().0.clone())
    }

    pub fn explicit() -> Rc<str> {
        NAMES.with(|names| names.borrow().1.clone())
    }
}
