// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! What a page is made of (plan 4.7): a tree of plain nodes. No callbacks and no Windows objects;
//! a click is a value (`A`) that one function of the program handles.
//!
//! The builder methods read like Compose: `Node::column(vec![..]).padding(8.0).gap(4.0)`.

use std::rc::Rc;

use crate::decode::Fit;
use crate::geometry::Point;
use crate::icons::IconId;
pub use crate::rows::{GridSpec, ListSpec};
use crate::theme::{Color, Colors, TextStyle, motion};

/// What keeps a node's state (scroll place, later hover and caret) from one build to the next.
/// In lists it is the id of the entry, never the row number.
#[derive(Clone, Debug, PartialEq, Eq, Hash)]
pub enum Key {
    Name(&'static str),
    Text(Rc<str>),
    Number(u64),
}

impl From<&'static str> for Key {
    fn from(name: &'static str) -> Self {
        Key::Name(name)
    }
}

impl From<u64> for Key {
    fn from(number: u64) -> Self {
        Key::Number(number)
    }
}

impl From<String> for Key {
    fn from(text: String) -> Self {
        Key::Text(text.into())
    }
}

/// How wide or high a node is, like `wrapContent`, `weight` and `size` in Compose.
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub enum Length {
    /// As large as the content.
    #[default]
    Hug,
    /// Along the parent's direction: a share of what is left, by weight. Across it: that part
    /// of the parent (1.0 is all of it). Where there is no end (inside a scroll) it is `Hug`.
    Fill(f32),
    /// Exactly this, in DIP. Never shrinks.
    Fixed(f32),
}

/// Where something sits in the room it has. `Start` is left, or right in Arabic and Hebrew.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq, Hash)]
pub enum Align {
    #[default]
    Start,
    Center,
    End,
}

/// Where children sit along a row or column when room is left over.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum Arrange {
    #[default]
    Start,
    Center,
    End,
    SpaceBetween,
}

/// Room left free inside a node. `start` and `end` change sides in right-to-left languages.
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct Edges {
    pub start: f32,
    pub top: f32,
    pub end: f32,
    pub bottom: f32,
}

impl Edges {
    pub const fn all(value: f32) -> Self {
        Self { start: value, top: value, end: value, bottom: value }
    }

    pub const fn symmetric(horizontal: f32, vertical: f32) -> Self {
        Self { start: horizontal, top: vertical, end: horizontal, bottom: vertical }
    }

    pub fn horizontal(self) -> f32 {
        self.start + self.end
    }

    pub fn vertical(self) -> f32 {
        self.top + self.bottom
    }
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Style {
    pub width: Length,
    pub height: Length,
    pub min_width: f32,
    pub max_width: f32,
    pub min_height: f32,
    pub max_height: f32,
    /// Width divided by height.
    pub aspect: Option<f32>,
    pub padding: Edges,
    /// Between children; in a `Wrap` between those of a line.
    pub gap: f32,
    /// Between the lines of a `Wrap`.
    pub run_gap: f32,
    pub arrange: Arrange,
    /// Where the children sit.
    pub align_x: Align,
    pub align_y: Align,
    /// Where this node sits, instead of what the parent says.
    pub self_x: Option<Align>,
    pub self_y: Option<Align>,
    /// Physical position inside a `Stack` (e.g. a placed menu or tooltip), in DIP from top-left.
    pub offset: Option<Point>,
}

impl Default for Style {
    fn default() -> Self {
        Self {
            width: Length::Hug,
            height: Length::Hug,
            min_width: 0.0,
            max_width: f32::INFINITY,
            min_height: 0.0,
            max_height: f32::INFINITY,
            aspect: None,
            padding: Edges::default(),
            gap: 0.0,
            run_gap: 0.0,
            arrange: Arrange::Start,
            align_x: Align::Start,
            align_y: Align::Start,
            self_x: None,
            self_y: None,
            offset: None,
        }
    }
}

/// What a shape is filled with.
#[derive(Clone, Debug, PartialEq)]
pub enum Fill {
    Solid(Color),
    /// From top to bottom; the places are from 0 to 1.
    Vertical(Rc<[(f32, Color)]>),
    /// From left to right, in Arabic and Hebrew too (as Compose's gradients).
    Horizontal(Rc<[(f32, Color)]>),
    /// From the middle outwards, to half the shorter side.
    Radial(Rc<[(f32, Color)]>),
}

impl From<Color> for Fill {
    fn from(color: Color) -> Self {
        Fill::Solid(color)
    }
}

#[derive(Clone, Debug, PartialEq)]
pub struct Border {
    pub width: f32,
    pub fill: Fill,
}

/// A soft dark shape behind a node or a text.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Shadow {
    pub dx: f32,
    pub dy: f32,
    pub blur: f32,
    pub color: Color,
}

/// Corners as round as the shorter side allows: a circle or a pill.
pub const ROUND: f32 = f32::MAX;

#[derive(Clone, Debug, PartialEq)]
pub struct Paint {
    pub background: Option<Fill>,
    /// Over the background, under the content.
    pub overlay: Option<Fill>,
    /// Glass of this colour, under everything else of the node: what is behind it is blurred and
    /// tinted. Without blur it is a flat panel of the colour.
    pub glass: Option<Color>,
    /// How round the corners are; [`ROUND`] for a circle or pill.
    pub radius: f32,
    /// Inside the edge, over the content.
    pub border: Option<Border>,
    pub shadow: Option<Shadow>,
    /// Cut the children off at the (round) edge. A `Scroll` always does.
    pub clip: bool,
    pub opacity: f32,
    /// Fades the left and right ends of the node over this many DIP (0: not).
    pub fade: (f32, f32),
    /// Over the background while the mouse is on the node or on anything in it.
    pub hover: Option<Color>,
    /// The size it shrinks to while pressed (1: not).
    pub press: f32,
    /// The colour of the scroll bar's thumb; none: no bar.
    pub bar: Option<Color>,
    /// Shimmer loading effect: vertical fade-out and sweeping light band.
    pub shimmer: bool,
    /// Only painted while this node or an ancestor is hovered (or keyboard-focused); still keeps its space.
    pub show_on_hover: bool,
    /// Placeholder icon drawn inside a `Cover` while its picture is absent or loading.
    pub cover_icon: Option<IconId>,
    /// Draws the thin YDS edge around a `Cover` (`Cover.kt::coverBorder`); false for `CollectionRow`.
    pub cover_border: bool,
}

impl Default for Paint {
    fn default() -> Self {
        Self {
            background: None,
            overlay: None,
            glass: None,
            radius: 0.0,
            border: None,
            shadow: None,
            clip: false,
            opacity: 1.0,
            fade: (0.0, 0.0),
            hover: None,
            press: 1.0,
            bar: None,
            shimmer: false,
            show_on_hover: false,
            cover_icon: None,
            cover_border: true,
        }
    }
}

/// A part of a text in another colour or weight, as byte places in the text.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Span {
    pub start: usize,
    pub end: usize,
    pub color: Option<Color>,
    pub weight: Option<u16>,
}

/// When one line of text that does not fit scrolls sideways (`MarqueeText`).
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum Marquee {
    #[default]
    Off,
    Always,
    OnHover,
}

#[derive(Clone, Debug, PartialEq)]
pub struct TextSpec {
    pub text: Rc<str>,
    pub style: TextStyle,
    pub color: Color,
    /// 1: one line that ends in "…". 0: as many lines as it needs. More: that many, then "…".
    pub max_lines: u32,
    pub align: Align,
    pub spans: Vec<Span>,
    pub shadow: Option<Shadow>,
    /// Written in this language instead of the app's: language and region, as `("zh", "TW")`.
    pub locale: Option<(&'static str, &'static str)>,
    pub marquee: Marquee,
    pub underline: bool,
}

impl TextSpec {
    pub fn new(text: impl Into<Rc<str>>, style: TextStyle, color: Color) -> Self {
        Self {
            text: text.into(),
            style,
            color,
            max_lines: 1,
            align: Align::Start,
            spans: Vec::new(),
            shadow: None,
            locale: None,
            marquee: Marquee::Off,
            underline: false,
        }
    }

    pub fn lines(mut self, max_lines: u32) -> Self {
        self.max_lines = max_lines;
        self
    }

    pub fn centred(mut self) -> Self {
        self.align = Align::Center;
        self
    }

    pub fn weight(mut self, weight: u16) -> Self {
        self.style.weight = weight;
        self
    }

    pub fn marquee(mut self, marquee: Marquee) -> Self {
        self.marquee = marquee;
        self
    }

    pub fn underline(mut self) -> Self {
        self.underline = true;
        self
    }
}

/// A cover: its picture comes in step R2.5; until then and without a picture, the note icon.
#[derive(Clone, Debug, PartialEq)]
pub struct CoverSpec {
    pub url: Option<Rc<str>>,
    pub background: Color,
    pub icon: Color,
}

/// A part that moves under the mouse wheel. Its children are laid out like a column, or like a
/// row when `horizontal`.
#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct ScrollSpec {
    pub horizontal: bool,
}

/// One row of a list or cell of a grid, made only when it is near the visible part.
pub type RowFn<A> = Rc<dyn Fn(usize) -> Node<A>>;

/// The colours of a text box.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct InputColors {
    pub text: Color,
    /// The label and the words shown while the box is empty.
    pub hint: Color,
    pub outline: Color,
    pub focus: Color,
    pub error: Color,
}

impl InputColors {
    pub fn of(colors: &Colors) -> Self {
        Self {
            text: colors.on_surface,
            hint: colors.on_surface_variant,
            outline: colors.outline,
            focus: colors.primary,
            error: colors.error,
        }
    }
}

/// A text box, as Material's outlined one. The window keeps what is typed
/// (`textbox.rs`); `value` is what the box starts with, and replaces what is in it only when
/// `revision` went up. Children of the node stand at the end of the box (a button).
#[derive(Clone, PartialEq)]
pub struct InputSpec {
    pub value: Rc<str>,
    pub revision: u64,
    pub placeholder: Rc<str>,
    /// Stands in the box, and on its edge while there is something in it.
    pub label: Option<Rc<str>>,
    /// Under the box, and the edge turns red.
    pub error: Option<Rc<str>>,
    /// A password or a cookie: dots, no copying, no undo.
    pub secret: bool,
    /// Lines the box shows. With 1, Enter sends the text off.
    pub lines: u32,
    pub colors: InputColors,
}

/// The height of a line in a text box, and of the box around one.
pub const INPUT_LINE: f32 = 24.0;
pub const INPUT_AROUND: f32 = 16.0;
/// Room over a box for the label that sits on its edge, and under it for the error.
pub const INPUT_LABEL: f32 = 8.0;
pub const INPUT_ERROR: f32 = 20.0;

impl InputSpec {
    pub fn new(value: impl Into<Rc<str>>, colors: &Colors) -> Self {
        Self {
            value: value.into(),
            revision: 0,
            placeholder: "".into(),
            label: None,
            error: None,
            secret: false,
            lines: 1,
            colors: InputColors::of(colors),
        }
    }

    /// The box itself, without what stands over and under it.
    pub fn box_height(&self) -> f32 {
        self.lines.max(1) as f32 * INPUT_LINE + 2.0 * INPUT_AROUND
    }

    pub fn top(&self) -> f32 {
        if self.label.is_some() { INPUT_LABEL } else { 0.0 }
    }

    pub fn height(&self) -> f32 {
        self.top() + self.box_height() + if self.error.is_some() { INPUT_ERROR } else { 0.0 }
    }
}

impl std::fmt::Debug for InputSpec {
    /// A secret is never written out, not even into a failed test's message.
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        let value: &str = if self.secret { "(secret)" } else { &self.value };
        f.debug_struct("InputSpec")
            .field("value", &value)
            .field("revision", &self.revision)
            .field("label", &self.label)
            .field("lines", &self.lines)
            .finish_non_exhaustive()
    }
}

/// A slider (step R3.3): `value` from 0 to 1.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct SliderSpec {
    pub value: f32,
    /// Keyboard step size (0..=1).
    pub step: f32,
    pub enabled: bool,
    /// Thin track with a small round thumb (`CompactSlider`).
    pub compact: bool,
    /// Material's slider of the settings: a thick track and an upright bar as its handle.
    pub thick: bool,
    pub active: Color,
    pub track: Color,
    pub thumb: Color,
    pub disabled_color: Color,
}

impl SliderSpec {
    pub fn new(value: f32, colors: &Colors) -> Self {
        Self {
            value: value.clamp(0.0, 1.0),
            step: 0.05,
            enabled: true,
            compact: false,
            thick: false,
            active: colors.primary,
            track: colors.surface_container_highest,
            thumb: colors.primary,
            disabled_color: colors.on_surface.with_alpha(0.38),
        }
    }

    pub fn thick(mut self) -> Self {
        self.thick = true;
        self
    }

    pub fn compact(mut self) -> Self {
        self.compact = true;
        self
    }

    pub fn enabled(mut self, enabled: bool) -> Self {
        self.enabled = enabled;
        self
    }

    pub fn step(mut self, step: f32) -> Self {
        self.step = step.max(0.001);
        self
    }

    pub fn height(self) -> f32 {
        if self.thick {
            44.0
        } else if self.compact {
            20.0
        } else {
            36.0
        }
    }

    pub fn thumb_diameter(self) -> f32 {
        if self.thick {
            4.0
        } else if self.compact {
            12.0
        } else {
            20.0
        }
    }
}

/// A wavy line (`SineWaveLine`).
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct WaveSpec {
    pub color: Color,
    pub stroke_width: f32,
    pub amplitude: f32,
    pub waves: f32,
    pub animate: bool,
    pub duration_ms: u32,
}

/// A progress indicator: linear bar or circular ring, determinate (`Some(0..=1)`) or spinning.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct ProgressSpec {
    pub circular: bool,
    pub value: Option<f32>,
    pub color: Color,
    pub track: Color,
    pub stroke: f32,
}

/// A static embedded picture (such as the mascot), decoded on first draw and kept on the device.
#[derive(Clone, Copy, Debug)]
pub struct ImageSpec {
    pub key: &'static str,
    pub bytes: &'static [u8],
    pub fit: Fit,
}

impl PartialEq for ImageSpec {
    fn eq(&self, other: &Self) -> bool {
        self.key == other.key && self.fit == other.fit
    }
}

/// Something the program draws itself; the number says what.
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]
pub struct CustomId(pub u32);

pub enum Kind<A> {
    Row,
    Column,
    Stack,
    Wrap,
    Text(TextSpec),
    Icon(IconId, Color),
    Cover(CoverSpec),
    Image(ImageSpec),
    Scroll(ScrollSpec),
    List(ListSpec<A>),
    Grid(GridSpec<A>),
    Input(InputSpec),
    Slider(SliderSpec),
    Wave(WaveSpec),
    Progress(ProgressSpec),
    Custom(CustomId),
}

impl<A> Clone for Kind<A> {
    fn clone(&self) -> Self {
        match self {
            Kind::Row => Kind::Row,
            Kind::Column => Kind::Column,
            Kind::Stack => Kind::Stack,
            Kind::Wrap => Kind::Wrap,
            Kind::Text(spec) => Kind::Text(spec.clone()),
            Kind::Icon(icon, color) => Kind::Icon(*icon, *color),
            Kind::Cover(spec) => Kind::Cover(spec.clone()),
            Kind::Image(spec) => Kind::Image(*spec),
            Kind::Scroll(spec) => Kind::Scroll(*spec),
            Kind::List(spec) => Kind::List(spec.clone()),
            Kind::Grid(spec) => Kind::Grid(spec.clone()),
            Kind::Input(spec) => Kind::Input(spec.clone()),
            Kind::Slider(spec) => Kind::Slider(*spec),
            Kind::Wave(spec) => Kind::Wave(*spec),
            Kind::Progress(spec) => Kind::Progress(*spec),
            Kind::Custom(id) => Kind::Custom(*id),
        }
    }
}

impl<A> PartialEq for Kind<A> {
    fn eq(&self, other: &Self) -> bool {
        match (self, other) {
            (Kind::Row, Kind::Row)
            | (Kind::Column, Kind::Column)
            | (Kind::Stack, Kind::Stack)
            | (Kind::Wrap, Kind::Wrap) => true,
            (Kind::Text(a), Kind::Text(b)) => a == b,
            (Kind::Icon(a, x), Kind::Icon(b, y)) => a == b && x == y,
            (Kind::Cover(a), Kind::Cover(b)) => a == b,
            (Kind::Image(a), Kind::Image(b)) => a == b,
            (Kind::Scroll(a), Kind::Scroll(b)) => a == b,
            (Kind::List(a), Kind::List(b)) => a == b,
            (Kind::Grid(a), Kind::Grid(b)) => a == b,
            (Kind::Input(a), Kind::Input(b)) => a == b,
            (Kind::Slider(a), Kind::Slider(b)) => a == b,
            (Kind::Wave(a), Kind::Wave(b)) => a == b,
            (Kind::Progress(a), Kind::Progress(b)) => a == b,
            (Kind::Custom(a), Kind::Custom(b)) => a == b,
            _ => false,
        }
    }
}

/// What a drag carries (step R2.6).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct DragSpec {
    pub group: &'static str,
}

#[derive(Clone, Debug, PartialEq)]
pub struct Actions<A> {
    pub click: Option<A>,
    /// Right click.
    pub menu: Option<A>,
    pub double: Option<A>,
    pub drag: Option<DragSpec>,
}

impl<A> Default for Actions<A> {
    fn default() -> Self {
        Self { click: None, menu: None, double: None, drag: None }
    }
}

/// Semantic role for screen readers (step R3.5).
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum Role {
    #[default]
    Default,
    Button,
    Switch,
    CheckBox,
    RadioButton,
    Tab,
    TabList,
    Slider,
    TextInput,
    Menu,
    MenuItem,
    Dialog,
    Tooltip,
    Status,
    ProgressIndicator,
    Heading,
    List,
    ListItem,
    Grid,
    Image,
}

/// What a screen reader says (step R3.5).
#[derive(Clone, Debug, Default, PartialEq)]
pub struct Access {
    pub name: Option<Rc<str>>,
    pub description: Option<Rc<str>>,
    pub role: Role,
    pub checked: Option<bool>,
    pub selected: Option<bool>,
    pub disabled: bool,
    pub value: Option<f32>,
    pub value_text: Option<Rc<str>>,
}

pub struct Node<A> {
    pub key: Option<Key>,
    pub kind: Kind<A>,
    pub style: Style,
    pub paint: Paint,
    pub on: Actions<A>,
    pub access: Access,
    pub tooltip: Option<Rc<str>>,
    pub children: Vec<Node<A>>,
}

impl<A: Clone> Clone for Node<A> {
    fn clone(&self) -> Self {
        Self {
            key: self.key.clone(),
            kind: self.kind.clone(),
            style: self.style,
            paint: self.paint.clone(),
            on: self.on.clone(),
            access: self.access.clone(),
            tooltip: self.tooltip.clone(),
            children: self.children.clone(),
        }
    }
}

impl<A: PartialEq> Node<A> {
    /// Everything but the children is the same.
    pub fn same_as(&self, other: &Self) -> bool {
        self.key == other.key
            && self.kind == other.kind
            && self.style == other.style
            && self.paint == other.paint
            && self.on == other.on
            && self.access == other.access
            && self.tooltip == other.tooltip
    }
}

impl<A> Node<A> {
    pub fn new(kind: Kind<A>) -> Self {
        Self {
            key: None,
            kind,
            style: Style::default(),
            paint: Paint::default(),
            on: Actions::default(),
            access: Access::default(),
            tooltip: None,
            children: Vec::new(),
        }
    }

    fn with_children(kind: Kind<A>, children: Vec<Node<A>>) -> Self {
        let mut node = Self::new(kind);
        node.children = children;
        node
    }

    pub fn row(children: Vec<Node<A>>) -> Self {
        Self::with_children(Kind::Row, children)
    }

    pub fn column(children: Vec<Node<A>>) -> Self {
        Self::with_children(Kind::Column, children)
    }

    pub fn stack(children: Vec<Node<A>>) -> Self {
        Self::with_children(Kind::Stack, children)
    }

    pub fn wrap(children: Vec<Node<A>>) -> Self {
        Self::with_children(Kind::Wrap, children)
    }

    pub fn scroll(children: Vec<Node<A>>) -> Self {
        Self::with_children(Kind::Scroll(ScrollSpec::default()), children)
    }

    pub fn scroll_row(children: Vec<Node<A>>) -> Self {
        Self::with_children(Kind::Scroll(ScrollSpec { horizontal: true }), children)
    }

    /// A long list: `count` rows, each `extent` high, built by `row` when they come near.
    pub fn list(
        count: usize,
        extent: f32,
        key: impl Fn(usize) -> Key + 'static,
        row: impl Fn(usize) -> Node<A> + 'static,
    ) -> Self {
        Self::new(Kind::List(ListSpec {
            count,
            extent,
            row: Rc::new(row),
            key: Rc::new(key),
            lengths: None,
            header: None,
            measured: None,
            horizontal: false,
            movable: false,
        }))
    }

    /// A grid: cells at least `cell_width` wide, as many in a line as fit.
    pub fn grid(
        count: usize,
        cell_width: f32,
        cell_height: f32,
        key: impl Fn(usize) -> Key + 'static,
        cell: impl Fn(usize) -> Node<A> + 'static,
    ) -> Self {
        Self::new(Kind::Grid(GridSpec {
            count,
            cell_width,
            cell_height,
            cell: Rc::new(cell),
            key: Rc::new(key),
        }))
    }

    fn list_spec(mut self, change: impl FnOnce(&mut ListSpec<A>)) -> Self {
        if let Kind::List(spec) = &mut self.kind {
            change(spec);
        }
        self
    }

    /// A list whose rows differ in length.
    pub fn lengths(self, length: impl Fn(usize) -> f32 + 'static) -> Self {
        self.list_spec(|spec| spec.lengths = Some(Rc::new(length)))
    }

    /// These rows are as high as what is in them (up and down lists only). Each is built at
    /// every layout: for a head or an end, never for all rows.
    pub fn measured(self, which: impl Fn(usize) -> bool + 'static) -> Self {
        self.list_spec(|spec| spec.measured = Some(Rc::new(which)))
    }

    /// Some rows of the list are headers that stay at the top.
    pub fn headers(self, header: impl Fn(usize) -> bool + 'static) -> Self {
        self.list_spec(|spec| spec.header = Some(Rc::new(header)))
    }

    /// The list goes sideways.
    pub fn sideways(self) -> Self {
        self.list_spec(|spec| spec.horizontal = true)
    }

    /// The list's rows can be moved with the mouse.
    pub fn movable(self) -> Self {
        self.list_spec(|spec| spec.movable = true)
    }

    /// A thumb at the end side of a scroll, list or grid, to drag.
    pub fn scroll_bar(mut self, color: Color) -> Self {
        self.paint.bar = Some(color);
        self
    }

    pub fn text(spec: TextSpec) -> Self {
        Self::new(Kind::Text(spec))
    }

    /// An icon of `size` x `size`.
    pub fn icon(icon: IconId, size: f32, color: Color) -> Self {
        Self::new(Kind::Icon(icon, color)).size(size, size)
    }

    pub fn slider(spec: SliderSpec) -> Self {
        let mut node = Self::new(Kind::Slider(spec));
        node.access.role = Role::Slider;
        node.access.value = Some(spec.value);
        node.access.disabled = !spec.enabled;
        node
    }

    pub fn wave(spec: WaveSpec) -> Self {
        Self::new(Kind::Wave(spec))
    }

    pub fn progress(spec: ProgressSpec) -> Self {
        let mut node = Self::new(Kind::Progress(spec));
        node.access.role = Role::ProgressIndicator;
        node.access.value = spec.value;
        node
    }

    pub fn image(spec: ImageSpec) -> Self {
        let mut node = Self::new(Kind::Image(spec));
        node.access.role = Role::Image;
        node
    }

    /// Takes the width that is left in a row.
    pub fn hspacer() -> Self {
        Self::new(Kind::Stack).width(Length::Fill(1.0))
    }

    /// Takes the height that is left in a column.
    pub fn vspacer() -> Self {
        Self::new(Kind::Stack).height(Length::Fill(1.0))
    }

    /// An empty box of a fixed size.
    pub fn gap_box(width: f32, height: f32) -> Self {
        Self::new(Kind::Stack).size(width, height)
    }

    pub fn key(mut self, key: impl Into<Key>) -> Self {
        self.key = Some(key.into());
        self
    }

    pub fn width(mut self, width: Length) -> Self {
        self.style.width = width;
        self
    }

    pub fn height(mut self, height: Length) -> Self {
        self.style.height = height;
        self
    }

    /// Fixed width and height.
    pub fn size(self, width: f32, height: f32) -> Self {
        self.width(Length::Fixed(width)).height(Length::Fixed(height))
    }

    pub fn fill_width(self) -> Self {
        self.width(Length::Fill(1.0))
    }

    pub fn fill_height(self) -> Self {
        self.height(Length::Fill(1.0))
    }

    pub fn max_width(mut self, width: f32) -> Self {
        self.style.max_width = width;
        self
    }

    pub fn min_width(mut self, width: f32) -> Self {
        self.style.min_width = width;
        self
    }

    pub fn max_height(mut self, height: f32) -> Self {
        self.style.max_height = height;
        self
    }

    pub fn min_height(mut self, height: f32) -> Self {
        self.style.min_height = height;
        self
    }

    pub fn aspect(mut self, aspect: f32) -> Self {
        self.style.aspect = Some(aspect);
        self
    }

    pub fn padding(mut self, padding: f32) -> Self {
        self.style.padding = Edges::all(padding);
        self
    }

    pub fn padding_xy(mut self, horizontal: f32, vertical: f32) -> Self {
        self.style.padding = Edges::symmetric(horizontal, vertical);
        self
    }

    pub fn edges(mut self, start: f32, top: f32, end: f32, bottom: f32) -> Self {
        self.style.padding = Edges { start, top, end, bottom };
        self
    }

    pub fn gap(mut self, gap: f32) -> Self {
        self.style.gap = gap;
        self
    }

    /// The same gap between the children of a `Wrap` and between its lines.
    pub fn wrap_gap(mut self, gap: f32, run_gap: f32) -> Self {
        self.style.gap = gap;
        self.style.run_gap = run_gap;
        self
    }

    pub fn arrange(mut self, arrange: Arrange) -> Self {
        self.style.arrange = arrange;
        self
    }

    pub fn align_x(mut self, align: Align) -> Self {
        self.style.align_x = align;
        self
    }

    pub fn align_y(mut self, align: Align) -> Self {
        self.style.align_y = align;
        self
    }

    /// Children in the middle both ways.
    pub fn centre(mut self) -> Self {
        self.style.align_x = Align::Center;
        self.style.align_y = Align::Center;
        self.style.arrange = Arrange::Center;
        self
    }

    pub fn self_align(mut self, x: Align, y: Align) -> Self {
        self.style.self_x = Some(x);
        self.style.self_y = Some(y);
        self
    }

    /// Places this node at an exact DIP point inside a `Stack` (used by menus and tooltips).
    pub fn at(mut self, point: Point) -> Self {
        self.style.offset = Some(point);
        self
    }

    pub fn background(mut self, fill: impl Into<Fill>) -> Self {
        self.paint.background = Some(fill.into());
        self
    }

    pub fn overlay(mut self, fill: impl Into<Fill>) -> Self {
        self.paint.overlay = Some(fill.into());
        self
    }

    pub fn glass(mut self, color: Color) -> Self {
        self.paint.glass = Some(color);
        self
    }

    pub fn radius(mut self, radius: f32) -> Self {
        self.paint.radius = radius;
        self
    }

    pub fn border(mut self, width: f32, fill: impl Into<Fill>) -> Self {
        self.paint.border = Some(Border { width, fill: fill.into() });
        self
    }

    pub fn shadow(mut self, shadow: Shadow) -> Self {
        self.paint.shadow = Some(shadow);
        self
    }

    pub fn clip(mut self) -> Self {
        self.paint.clip = true;
        self
    }

    pub fn opacity(mut self, opacity: f32) -> Self {
        self.paint.opacity = opacity;
        self
    }

    pub fn fade(mut self, left: f32, right: f32) -> Self {
        self.paint.fade = (left, right);
        self
    }

    pub fn shimmer(mut self) -> Self {
        self.paint.shimmer = true;
        self
    }

    /// Only painted while this node, an ancestor, or the keyboard ring is on it (reserves space).
    pub fn show_on_hover(mut self) -> Self {
        self.paint.show_on_hover = true;
        self
    }

    /// Sets the placeholder icon of a `Cover` node (defaults to `IconId::MusicNote`).
    pub fn cover_icon(mut self, icon: IconId) -> Self {
        self.paint.cover_icon = Some(icon);
        self
    }

    pub fn cover_border(mut self, show: bool) -> Self {
        self.paint.cover_border = show;
        self
    }

    /// A click: the hand pointer, and the node shrinks a little while held. For one that
    /// does not shrink, call [`Self::press_scale`] with 1 afterwards.
    pub fn on_click(mut self, action: A) -> Self {
        self.on.click = Some(action);
        self.paint.press = motion::PRESS_SCALE;
        self
    }

    pub fn press_scale(mut self, scale: f32) -> Self {
        self.paint.press = scale;
        self
    }

    /// A double click; a single one still does its own action first.
    pub fn on_double(mut self, action: A) -> Self {
        self.on.double = Some(action);
        self
    }

    /// Can be picked up and dropped on another node of the same group.
    pub fn draggable(mut self, group: &'static str) -> Self {
        self.on.drag = Some(DragSpec { group });
        self
    }

    pub fn hover(mut self, color: Color) -> Self {
        self.paint.hover = Some(color);
        self
    }

    pub fn on_menu(mut self, action: A) -> Self {
        self.on.menu = Some(action);
        self
    }

    pub fn named(mut self, name: impl Into<Rc<str>>) -> Self {
        self.access.name = Some(name.into());
        self
    }

    pub fn description(mut self, description: impl Into<Rc<str>>) -> Self {
        self.access.description = Some(description.into());
        self
    }

    pub fn role(mut self, role: Role) -> Self {
        self.access.role = role;
        self
    }

    pub fn checked(mut self, checked: bool) -> Self {
        self.access.checked = Some(checked);
        self
    }

    pub fn selected(mut self, selected: bool) -> Self {
        self.access.selected = Some(selected);
        self
    }

    pub fn disabled(mut self, disabled: bool) -> Self {
        self.access.disabled = disabled;
        self
    }

    pub fn value_text(mut self, value: impl Into<Rc<str>>) -> Self {
        self.access.value_text = Some(value.into());
        self
    }

    pub fn tooltip(mut self, text: impl Into<Rc<str>>) -> Self {
        self.tooltip = Some(text.into());
        self
    }
}
