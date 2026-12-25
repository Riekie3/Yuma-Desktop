// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! The gallery: everything that can be painted on one page, to look at (`--shot gallery=…`).
//! It is for the developer's eyes only, so its sample words are typed here; the words of the
//! app come from the tables, in all 30 languages.

use std::rc::Rc;

use yd_ui::area::{Area, BuildCx};
use yd_ui::canvas::Canvas;
use yd_ui::geometry::{Point, Rect};
use yd_ui::icons::IconId;
use yd_ui::node::{
    Align, CoverSpec, CustomId, Fill, InputSpec, Kind, Length, Node, ROUND, Shadow, Span, TextSpec,
};
use yd_ui::paint::{Segment, glass_card, glass_panel};
use yd_ui::theme::dimens;
use yd_ui::theme::{Color, TextStyle, text};

use crate::texts::{CHOICES, Text, Texts};

/// A cover called `gallery:N` shows the made-up picture number N.
pub const PICTURE: &str = "gallery:";
/// The wavy line.
const WAVE: CustomId = CustomId(1);
const LONG: &str = "A very long song title that cannot possibly fit into one narrow row of the list, \
                    not even with the window as wide as it goes, and that goes on and on until even \
                    two lines of it are far too little to show the whole of what it has to say";

pub struct Gallery {
    /// The language of the window.
    pub texts: Texts,
}

/// Draws the gallery's own shapes.
pub fn draw_custom(canvas: &mut Canvas, id: CustomId, rect: Rect, color: Color) {
    if id != WAVE {
        return;
    }
    // Six waves, as `SineWaveLine` draws them, standing still.
    let samples = (rect.width / 3.0).ceil().max(2.0) as usize;
    let points: Vec<Point> = (0..samples)
        .map(|i| {
            let part = i as f32 / (samples - 1) as f32;
            Point {
                x: rect.x + part * rect.width,
                y: rect.y + rect.height / 2.0 + 4.0 * (part * std::f32::consts::TAU * 6.0).sin(),
            }
        })
        .collect();
    canvas.polyline(&points, 2.0, color);
}

fn stops(list: &[(f32, Color)]) -> Rc<[(f32, Color)]> {
    Rc::from(list)
}

type N = Node<()>;

/// The box of [`Inputs`] that the picture shows with the keyboard and a selection.
pub const FOCUSED_BOX: &str = "focused";

/// The text boxes in all their looks (`--shot inputs=…`).
pub struct Inputs;

impl Area for Inputs {
    type Action = ();

    fn build(&self, cx: &BuildCx) -> N {
        let field = |key: &'static str, value: &str, change: &dyn Fn(&mut InputSpec)| {
            let mut spec = InputSpec::new(value, &cx.colors);
            change(&mut spec);
            Node::new(Kind::Input(spec)).key(key).width(Length::Fixed(360.0))
        };
        let mut with_button = field("button", "A tag name", &|spec| spec.label = Some("Tag name".into()));
        with_button.children.push(
            Node::stack(vec![Node::icon(IconId::Close, 20.0, cx.colors.on_surface_variant)])
                .centre()
                .size(32.0, 32.0)
                .on_click(()),
        );
        Node::column(vec![
            field("empty", "", &|spec| spec.placeholder = "Search news…".into()),
            field("labelled", "", &|spec| spec.label = Some("Playlist name".into())),
            field("filled", "Road trip 2026", &|spec| spec.label = Some("Playlist name".into())),
            field(FOCUSED_BOX, "Songs for a rainy day", &|spec| spec.label = Some("Playlist name".into())),
            field("secret", "not a real cookie", &|spec| {
                spec.label = Some("Cookie".into());
                spec.secret = true;
            }),
            field("error", "abc", &|spec| {
                spec.label = Some("Key".into());
                spec.error = Some("That key was refused".into());
            }),
            field("lines", "One line\nAnother line, the second\nAnd a third one that is too long for the box and goes on", &|spec| {
                spec.lines = 3;
            }),
            with_button,
            field("mixed", "أغاني مفضلة 2026", &|spec| spec.label = Some("قائمة".into())),
        ])
        .padding(24.0)
        .gap(16.0)
        .background(cx.colors.background)
    }
}

impl Area for Gallery {
    type Action = ();

    fn build(&self, cx: &BuildCx) -> N {
        let parts = vec![
            heading(cx, self.texts.get(Text::Appearance)),
            shapes(cx),
            Node::row(vec![behind_glass(cx), pictures(cx)]).gap(24.0).fill_width(),
            icons(cx),
            Node::row(vec![styles(cx).width(Length::Fill(1.0)), long_texts(cx).width(Length::Fill(1.0))])
                .gap(24.0)
                .fill_width(),
            heading(cx, self.texts.get(Text::Settings)),
            languages(cx),
        ];
        Node::column(parts).padding(24.0).gap(16.0).background(cx.colors.background)
    }
}

fn label(words: impl Into<Rc<str>>, style: TextStyle, color: Color) -> N {
    Node::text(TextSpec::new(words, style, color))
}

fn heading(cx: &BuildCx, words: &'static str) -> N {
    label(words, text::TITLE_LARGE, cx.colors.primary)
}

/// A shape with its name under it.
fn named(cx: &BuildCx, name: &'static str, shape: N) -> N {
    Node::column(vec![shape, label(name, text::LABEL_SMALL, cx.colors.on_surface_variant)])
        .gap(6.0)
        .align_x(Align::Center)
}

fn square() -> N {
    Node::stack(vec![]).size(72.0, 72.0)
}

fn shapes(cx: &BuildCx) -> N {
    let colors = cx.colors;
    let (primary, tertiary) = (colors.primary, colors.tertiary);
    let white = Color::argb(0xFFFF_FFFF);
    let black = Color::argb(0xFF00_0000);
    let cover = |size: f32, radius: f32| {
        Node::new(Kind::Cover(CoverSpec {
            url: None,
            background: colors.surface_container_highest,
            icon: colors.text_secondary,
        }))
        .size(size, size)
        .radius(radius)
    };
    let spill = Node::stack(vec![Node::stack(vec![]).size(120.0, 36.0).background(tertiary)])
        .centre()
        .size(72.0, 72.0)
        .background(colors.surface_container_high)
        .radius(24.0)
        .clip();
    let glass = (0..4).map(|index| {
        let segment = Segment::of(index, 4);
        let name = ["first", "middle", "middle", "last"][index];
        glass_card(
            Node::stack(vec![label(name, text::LABEL_MEDIUM, colors.text_primary)]).centre().size(72.0, 72.0),
            &colors,
            segment,
        )
    });
    let mut all = vec![
        named(cx, "rect", square().background(primary)),
        named(cx, "radius 10", square().background(primary).radius(10.0)),
        named(cx, "circle", square().background(primary).radius(ROUND)),
        named(cx, "pill", Node::stack(vec![]).size(144.0, 40.0).background(primary).radius(ROUND)),
        named(cx, "edge", square().border(1.0, colors.outline).radius(16.0)),
        named(cx, "thick edge", square().border(4.0, primary).radius(ROUND)),
        named(
            cx,
            "edge in colours",
            square().border(3.0, Fill::Vertical(stops(&[(0.0, primary), (1.0, tertiary)]))).radius(16.0),
        ),
        named(
            cx,
            "down",
            square()
                .background(Fill::Vertical(stops(&[(0.0, primary), (1.0, colors.background)])))
                .radius(10.0),
        ),
        named(
            cx,
            "across",
            square().background(Fill::Horizontal(stops(&[(0.0, primary), (1.0, tertiary)]))).radius(10.0),
        ),
        named(
            cx,
            "from the middle",
            square().background(Fill::Radial(stops(&[(0.0, black), (1.0, black.with_alpha(0.0))]))),
        ),
        named(
            cx,
            "shadow",
            square().background(colors.surface_container_high).radius(12.0).shadow(Shadow {
                dx: 0.0,
                dy: 4.0,
                blur: 8.0,
                color: black.with_alpha(0.5),
            }),
        ),
        named(cx, "40 %", square().background(primary).radius(10.0).opacity(0.4)),
        named(cx, "cut to round", spill),
        named(
            cx,
            "faded ends",
            Node::stack(vec![Node::stack(vec![]).size(160.0, 32.0).background(primary)])
                .size(160.0, 32.0)
                .fade(24.0, 48.0),
        ),
        named(cx, "wave", Node::new(Kind::Custom(WAVE)).size(200.0, 24.0)),
        named(
            cx,
            "on a picture",
            Node::stack(vec![Node::icon(IconId::Play, 28.0, white)]).centre().size(72.0, 72.0).background(
                Fill::Radial(stops(&[(0.0, black.with_alpha(0.35)), (1.0, black.with_alpha(0.0))])),
            ),
        ),
        named(cx, "cover 48", cover(48.0, 10.0)),
        named(cx, "cover 160", cover(160.0, 14.0)),
        named(cx, "artist", cover(72.0, ROUND)),
    ];
    all.extend(glass.map(|card| named(cx, "glass card", card)));
    Node::wrap(all).wrap_gap(20.0, 16.0).fill_width()
}

/// Four bands of colour with words on them, and two panels over them: glass and flat. As the
/// old app's "Blurred glass over a picture".
fn behind_glass(cx: &BuildCx) -> N {
    let black = Color::argb(0xFF00_0000);
    let bands = [0xFFE9_1E63, 0xFFFF_C107, 0xFF4C_AF50, 0xFF21_96F3].map(|color| {
        let words = (0..5)
            .map(|_| Node::text(TextSpec::new("TEXT BEHIND", text::BODY_LARGE, black).weight(700)))
            .collect();
        Node::column(words)
            .centre()
            .align_x(Align::Start)
            .width(Length::Fill(1.0))
            .fill_height()
            .background(Color::argb(color))
    });
    let words = |words: &'static str| {
        Node::stack(vec![label(words, text::LABEL_LARGE, cx.colors.on_surface)])
            .centre()
            .width(Length::Fill(1.0))
            .fill_height()
    };
    let glass = glass_panel(words("Blur"), cx.colors.surface_container);
    let flat = words("No blur")
        .background(cx.colors.surface_container)
        .border(dimens::GLASS_BORDER_THICKNESS, cx.colors.outline_variant)
        .radius(dimens::GLASS_CORNER_RADIUS);
    Node::stack(vec![
        Node::row(bands.to_vec()).fill_width().fill_height(),
        Node::row(vec![glass, flat]).padding(16.0).gap(16.0).fill_width().fill_height(),
    ])
    .size(520.0, 130.0)
    .radius(16.0)
    .clip()
}

/// Covers with pictures.
fn pictures(cx: &BuildCx) -> N {
    let cover = |number: u32, size: f32, radius: f32| {
        Node::new(Kind::Cover(CoverSpec {
            url: Some(format!("{PICTURE}{number}").into()),
            background: cx.colors.surface_container_highest,
            icon: cx.colors.text_secondary,
        }))
        .size(size, size)
        .radius(radius)
    };
    Node::row(vec![
        cover(17, 130.0, 14.0),
        cover(18, 96.0, 12.0),
        cover(3, 48.0, 10.0),
        cover(20, 72.0, ROUND),
        // A wide picture: its middle is shown.
        cover(19, 130.0, 14.0),
    ])
    .gap(12.0)
}

fn icons(cx: &BuildCx) -> N {
    let color = cx.colors.on_surface;
    Node::wrap(IconId::ALL.iter().map(|&icon| Node::icon(icon, 24.0, color)).collect())
        .wrap_gap(12.0, 12.0)
        .fill_width()
}

fn styles(cx: &BuildCx) -> N {
    let color = cx.colors.on_surface;
    let row = |name: &'static str, style| label(name, style, color);
    Node::column(vec![
        row("Display small — Yuma", text::DISPLAY_SMALL),
        row("Headline large — Yuma", text::HEADLINE_LARGE),
        row("Headline medium — Yuma", text::HEADLINE_MEDIUM),
        row("Headline small — Yuma", text::HEADLINE_SMALL),
        row("Title large — Yuma 1234567890", text::TITLE_LARGE),
        row("Title medium — Yuma 1234567890", text::TITLE_MEDIUM),
        row("Title small — Yuma 1234567890", text::TITLE_SMALL),
        row("Body large — the quick brown fox jumps over the lazy dog", text::BODY_LARGE),
        row("Body medium — the quick brown fox jumps over the lazy dog", text::BODY_MEDIUM),
        row("Body small — the quick brown fox jumps over the lazy dog", text::BODY_SMALL),
        row("Label large — Yuma", text::LABEL_LARGE),
        row("Label medium — Yuma", text::LABEL_MEDIUM),
        row("Label small — Yuma", text::LABEL_SMALL),
        Node::text(TextSpec::new("Bold — Ag Ñ é ü ß ł ő ș đ ơ", text::BODY_LARGE, color).weight(700)),
    ])
    .gap(2.0)
}

fn long_texts(cx: &BuildCx) -> N {
    let colors = cx.colors;
    let color = colors.on_surface;
    let body = |words: &'static str, lines: u32| {
        Node::text(TextSpec::new(words, text::BODY_MEDIUM, color).lines(lines)).fill_width()
    };
    let boxed = |node: N| node.background(colors.surface_container).padding_xy(8.0, 4.0).fill_width();

    let found = "Highlighted: the Yuma in Yuma Desktop, and 𝄞 Yuma again";
    let spans = found
        .match_indices("Yuma")
        .map(|(at, part)| Span {
            start: at,
            end: at + part.len(),
            color: Some(colors.primary),
            weight: Some(700),
        })
        .collect();
    let mut highlighted = TextSpec::new(found, text::BODY_MEDIUM, color);
    highlighted.spans = spans;

    let mut shadowed =
        TextSpec::new("White text with a soft shadow", text::TITLE_LARGE, Color::argb(0xFFFF_FFFF));
    shadowed.shadow = Some(Shadow { dx: 0.0, dy: 2.0, blur: 5.0, color: Color::argb(0x4D00_0000) });

    let mut centred = TextSpec::new("In the middle", text::BODY_MEDIUM, color).centred();
    centred.align = Align::Center;
    let mut at_end = TextSpec::new("At the end", text::BODY_MEDIUM, color);
    at_end.align = Align::End;

    Node::column(vec![
        boxed(body(LONG, 1)),
        boxed(body(LONG, 2)),
        boxed(body(LONG, 0)),
        boxed(body("Onewordwithoutanyspacesthatgoesonandonandonandonandonandonandonandonandonandon", 1)),
        boxed(Node::text(highlighted).fill_width()),
        boxed(Node::text(centred).fill_width()),
        boxed(Node::text(at_end).fill_width()),
        boxed(body("Emoji stay in colour 🎵🎧❤️ and are never cut in half 👩‍👩‍👧‍👦👩‍👩‍👧‍👦👩‍👩‍👧‍👦👩‍👩‍👧‍👦👩‍👩‍👧‍👦👩‍👩‍👧‍👦👩‍👩‍👧‍👦👩‍👩‍👧‍👦", 1)),
        boxed(body("שיר ארוך מאוד עם שם שלא נכנס בשורה אחת בשום אופן, גם לא בחלון רחב במיוחד ועוד מילים", 1)),
        boxed(body("أغنية طويلة جدا باسم لا يتسع في سطر واحد مهما كانت النافذة واسعة، وكلمات أخرى كثيرة تأتي بعدها حتى لا يكفي سطران أيضا لعرض كل ما تريد أن تقوله هذه الأغنية الطويلة جدا", 2)),
        boxed(body("เพลงที่มีชื่อยาวมากจนไม่สามารถใส่ลงในบรรทัดเดียวได้ไม่ว่าหน้าต่างจะกว้างแค่ไหนก็ตาม", 1)),
        boxed(body("ஒரு வரியில் பொருந்தாத மிக நீண்ட பெயரைக் கொண்ட பாடல், சாளரம் எவ்வளவு அகலமாக இருந்தாலும் சரி", 2)),
        Node::stack(vec![Node::text(shadowed)])
            .centre()
            .height(Length::Fixed(48.0))
            .fill_width()
            .background(Fill::Horizontal(stops(&[(0.0, colors.primary), (1.0, colors.tertiary)])))
            .radius(12.0),
    ])
    .gap(4.0)
}

fn languages(cx: &BuildCx) -> N {
    let cells = CHOICES
        .iter()
        .map(|&(value, own_name)| {
            let texts = Texts::of(value);
            let (language, region) = value.split_once('-').unwrap_or((value, ""));
            let written = |words: String, style, color| {
                let mut spec = TextSpec::new(words, style, color);
                spec.locale = Some((language, region));
                Node::text(spec).fill_width()
            };
            let words = [Text::Home, Text::Search, Text::Songs, Text::Play, Text::Retry, Text::Queue]
                .map(|word| texts.get(word))
                .join(" · ");
            Node::column(vec![
                written(format!("{value}  {own_name}"), text::LABEL_MEDIUM, cx.colors.primary),
                written(words, text::BODY_MEDIUM, cx.colors.on_surface),
            ])
            .width(Length::Fixed(360.0))
            .padding_xy(8.0, 4.0)
            .background(cx.colors.surface_container_low)
            .radius(8.0)
        })
        .collect();
    Node::wrap(cells).wrap_gap(12.0, 8.0).fill_width()
}
