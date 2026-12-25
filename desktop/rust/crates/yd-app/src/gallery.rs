// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! The gallery: everything that can be painted on one page, to look at (`--shot gallery=…`).
//! It is for the developer's eyes only, so its sample words are typed here; the words of the
//! app come from the tables, in all 30 languages.

use std::rc::Rc;

use yd_ui::area::{Area, BuildCx};
use yd_ui::canvas::Canvas;
use yd_ui::controls::{
    ButtonKind, IconButton, IconButtonKind, ListItem, YumaMood, badge_dot, badge_pill, button,
    button_placeholder, checkbox_row, chip_row, chips_row, circular_progress, compact_slider, cover_box,
    explicit_badge, filter_chip, grid_item_placeholder, hint, linear_progress, list_item_placeholder,
    marquee_text, navigation_title, picker_row, radio_row, settings_group, settings_group_row,
    settings_section, shimmer_host, sine_wave_line, slider, switch, tabs, text_placeholder, toggle_row,
    transparent_icon_shadow, yds_grid_item, yuma_empty_state, yuma_mascot,
};
use yd_ui::geometry::{Point, Rect};
use yd_ui::gpu::Picture;
use yd_ui::icons::IconId;
use yd_ui::node::{
    Align, CoverSpec, CustomId, Fill, InputSpec, Kind, Length, Marquee, Node, ROUND, Shadow, Span, TextSpec,
};
use yd_ui::paint::{Segment, glass_card, glass_panel};
use yd_ui::palette;
use yd_ui::popup::{MenuEntry, Overlays, Side, confirm_dialog, notice_node, tooltip_node};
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
                .named("Clear")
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

/// Every YDS component on one page, rebuilt from `YdsGallery.kt` for side-by-side comparison
/// (`--shot yds-gallery-dark`, `yds-gallery-light`, `yds-gallery-lightweight`).
pub struct YdsGallery {
    pub blur: bool,
}

impl Area for YdsGallery {
    type Action = ();

    fn build(&self, cx: &BuildCx) -> N {
        let colors = &cx.colors;
        let white = Color::argb(0xFFFF_FFFF);
        let glass_cards: Vec<N> = ["First", "Middle", "Last"]
            .iter()
            .enumerate()
            .map(|(index, &name)| {
                glass_card(
                    Node::stack(vec![label(name, text::BODY_LARGE, colors.on_surface)])
                        .width(Length::Fixed(180.0))
                        .padding(12.0),
                    colors,
                    Segment::of(index, 3),
                )
            })
            .collect();
        let mut glass_col = vec![label("Glass cards", text::LABEL_LARGE, colors.on_surface)];
        glass_col.extend(glass_cards);

        let left = Node::column(vec![
            navigation_title(
                "Section title",
                Some("Label".into()),
                Some("Subtitle".into()),
                None,
                Some(()),
                colors,
            ),
            chips_row(vec![
                filter_chip("Chill", false, None, true, true, Some(()), colors),
                filter_chip("Focus", true, None, true, true, Some(()), colors),
                filter_chip("Workout", false, None, true, true, Some(()), colors),
                filter_chip("Party", false, Some(IconId::Favorite), true, true, Some(()), colors),
            ]),
            ListItem::new("A song in a list", cover_box(None, dimens::LIST_THUMBNAIL_SIZE, 10.0, colors))
                .subtitle("Artist · 3:45")
                .trailing(vec![Node::icon(IconId::Favorite, 24.0, colors.text_secondary)])
                .build(colors),
            ListItem::new(
                "The song that is playing, with a very long title that does not fit on one line at all",
                cover_box(None, dimens::LIST_THUMBNAIL_SIZE, 10.0, colors),
            )
            .subtitle("Artist")
            .active(true)
            .build(colors),
            Node::row(vec![
                yds_grid_item(
                    "Album card",
                    Some("2026".into()),
                    dimens::GRID_THUMBNAIL_HEIGHT,
                    cover_box(
                        None,
                        dimens::GRID_THUMBNAIL_HEIGHT,
                        dimens::GRID_THUMBNAIL_CORNER_RADIUS,
                        colors,
                    ),
                    Some(()),
                    colors,
                ),
                yds_grid_item(
                    "Artist card",
                    Some("Artist".into()),
                    dimens::GRID_THUMBNAIL_HEIGHT,
                    cover_box(None, dimens::GRID_THUMBNAIL_HEIGHT, ROUND, colors),
                    Some(()),
                    colors,
                ),
                Node::column(glass_col).gap(8.0).edges(16.0, 0.0, 0.0, 0.0),
            ]),
            settings_group(
                Some("Settings group".into()),
                vec![
                    settings_group_row(
                        "Speed",
                        Some(IconId::Speed),
                        Some("A description".into()),
                        None,
                        Some(()),
                        colors,
                    ),
                    settings_group_row(
                        "Library",
                        Some(IconId::LibraryMusic),
                        None,
                        Some(switch(true, true, None, None, colors)),
                        None,
                        colors,
                    ),
                ],
                colors,
            ),
            marquee_text(
                "Marquee text that scrolls sideways while the mouse is over its row, because it is too long",
                text::BODY_LARGE,
                colors.on_surface,
                Marquee::Always,
            )
            .fill_width(),
            label("Sine wave line", text::LABEL_LARGE, colors.on_surface),
            sine_wave_line(colors.primary, true),
        ])
        .width(Length::Fixed(600.0))
        .gap(12.0);

        let cover = stripes(&[0x1565C0, 0x1565C0, 0xFFA000], 120);
        let theme = palette::theme_color(&cover);
        let grad = palette::gradient(&cover, palette::DEFAULT);
        let mut swatches = Vec::with_capacity(1 + grad.len());
        swatches.push(theme);
        swatches.extend_from_slice(&grad);
        let edge = white.with_alpha(dimens::COVER_BORDER_ALPHA);
        let swatch_row = Node::row(
            swatches
                .iter()
                .map(|&rgb| {
                    Node::stack(vec![])
                        .size(40.0, 40.0)
                        .background(Color::opaque(rgb))
                        .border(dimens::COVER_BORDER_THICKNESS, edge)
                        .radius(8.0)
                })
                .collect(),
        )
        .gap(6.0);
        let grad_stops: Vec<(f32, Color)> = grad
            .iter()
            .enumerate()
            .map(|(i, &rgb)| {
                let pos = if grad.len() <= 1 { 0.0 } else { i as f32 / (grad.len() - 1) as f32 };
                (pos, Color::opaque(rgb))
            })
            .collect();
        let grad_bar =
            Node::stack(vec![transparent_icon_shadow(Node::icon(IconId::Play, 56.0, white), 80.0, 0.35)])
                .centre()
                .fill_width()
                .height(Length::Fixed(70.0))
                .background(Fill::Horizontal(Rc::from(grad_stops)))
                .radius(16.0);

        let shimmer = shimmer_host(vec![
            Node::row(vec![
                list_item_placeholder(colors).width(Length::Fixed(300.0)),
                Node::stack(vec![button_placeholder(120.0, colors)]).padding(16.0),
            ]),
            Node::row(vec![
                grid_item_placeholder(colors),
                grid_item_placeholder(colors),
                Node::column(vec![
                    text_placeholder(12.0, 0.56, colors),
                    text_placeholder(12.0, 0.36, colors),
                    text_placeholder(12.0, 0.68, colors),
                    text_placeholder(12.0, 0.44, colors),
                ])
                .width(Length::Fixed(160.0)),
            ]),
        ]);

        let mascots = Node::row(
            YumaMood::ALL
                .into_iter()
                .map(|mood| {
                    Node::column(vec![
                        yuma_mascot(mood, 90.0),
                        label(mood.name(), text::LABEL_SMALL, colors.text_secondary),
                    ])
                    .align_x(Align::Center)
                })
                .collect(),
        )
        .gap(4.0);

        let right = Node::column(vec![
            label(
                "Blurred glass over a picture (left) and with blur off (right)",
                text::LABEL_LARGE,
                colors.on_surface,
            ),
            behind_glass(cx, self.blur),
            label("Colours read from a cover", text::LABEL_LARGE, colors.on_surface),
            swatch_row,
            grad_bar,
            label("Loading shimmer", text::LABEL_LARGE, colors.on_surface),
            shimmer,
            Node::gap_box(0.0, 4.0),
            mascots,
            yuma_empty_state(
                "Nothing here yet",
                YumaMood::Shrug,
                Some("An empty page".into()),
                Some(button(ButtonKind::Filled, "Action", None, true, Some(()), colors)),
                colors,
            ),
        ])
        .width(Length::Fixed(520.0))
        .gap(12.0);

        Node::row(vec![left, right]).padding(16.0).gap(24.0).background(colors.surface)
    }
}

/// Upright stripes of these `0x00RRGGBB` colours, matching `YdsGallery.kt`'s `stripes`.
fn stripes(colors: &[u32], side: u32) -> Picture {
    let pixels = (0..side * side)
        .flat_map(|i| {
            let rgb = colors[((i % side) as usize * colors.len()) / side as usize];
            [rgb as u8, (rgb >> 8) as u8, (rgb >> 16) as u8, 255]
        })
        .collect();
    Picture { width: side, height: side, pixels }
}

/// Every control built in R3.3, all interactive and named (used on `Gallery` and by R3.5).
pub fn controls_showcase(cx: &BuildCx) -> N {
    let colors = &cx.colors;
    let buttons = Node::wrap(vec![
        button(ButtonKind::Filled, "Filled", Some(IconId::Play), true, Some(()), colors),
        button(ButtonKind::Tonal, "Tonal", Some(IconId::Shuffle), true, Some(()), colors),
        button(ButtonKind::Outlined, "Outlined", Some(IconId::Add), true, Some(()), colors),
        button(ButtonKind::Text, "Text", None, true, Some(()), colors),
        button(ButtonKind::Filled, "Disabled", None, false, Some(()), colors),
        IconButton::new(IconId::Favorite, "Like").kind(IconButtonKind::Standard).on_click(()).build(colors),
        IconButton::new(IconId::Play, "Play").kind(IconButtonKind::Filled).on_click(()).build(colors),
        IconButton::new(IconId::QueueMusic, "Queue").kind(IconButtonKind::Tonal).on_click(()).build(colors),
        IconButton::new(IconId::Link, "Copy link").kind(IconButtonKind::Outlined).on_click(()).build(colors),
    ])
    .wrap_gap(10.0, 10.0)
    .fill_width();

    let tab_bar = tabs(
        [
            ("Songs".into(), Some(IconId::MusicNote), true, ()),
            ("Albums".into(), Some(IconId::Album), false, ()),
            ("Artists".into(), Some(IconId::Person), false, ()),
        ],
        colors,
    );

    let toggles = Node::column(vec![
        settings_section("Settings controls", colors),
        toggle_row(true, "Dynamic theme", Some("Match colours to the cover".into()), true, Some(()), colors),
        toggle_row(false, "Disable animations", None, true, Some(()), colors),
        checkbox_row(true, "Tagged playlist", Some("Include in sync".into()), true, Some(()), colors),
        checkbox_row(false, "Auto download", None, true, Some(()), colors),
        radio_row(true, "High quality", Some("Best audio available".into()), true, Some(()), colors),
        radio_row(false, "Low quality", Some("Uses less bandwidth".into()), true, Some(()), colors),
        chip_row(
            "Theme",
            Some("Choose appearance".into()),
            vec![
                filter_chip("Dark", true, None, false, true, Some(()), colors),
                filter_chip("Light", false, None, false, true, Some(()), colors),
                filter_chip("System", false, None, false, true, Some(()), colors),
            ],
            colors,
        ),
        picker_row("Language", Some("Restart not needed".into()), "English", true, Some(()), colors),
        hint("All controls work with mouse, keyboard and screen readers.", colors),
    ])
    .gap(4.0)
    .width(Length::Fixed(480.0));

    let sliders_and_progress = Node::column(vec![
        label("Sliders", text::LABEL_LARGE, colors.primary),
        slider(0.65, true, "Blur strength", colors).key("gallery-slider"),
        compact_slider(0.4, true, "Volume", colors).key("gallery-compact-slider"),
        slider(0.5, false, "Disabled slider", colors).key("gallery-disabled-slider"),
        label("Progress and badges", text::LABEL_LARGE, colors.primary),
        linear_progress(Some(0.6), colors),
        linear_progress(None, colors),
        Node::row(vec![
            circular_progress(Some(0.75), 28.0, 3.0, colors),
            circular_progress(None, 28.0, 3.0, colors),
            badge_pill("IMPORTANT", colors.primary, colors.on_primary),
            badge_dot(colors.primary),
            explicit_badge(colors),
        ])
        .gap(12.0)
        .align_y(Align::Center),
        marquee_text(
            "A moving title that scrolls smoothly when it is wider than its row",
            text::BODY_MEDIUM,
            colors.on_surface,
            Marquee::Always,
        )
        .width(Length::Fixed(260.0)),
        sine_wave_line(colors.primary, false),
    ])
    .gap(10.0)
    .width(Length::Fixed(480.0));

    Node::column(vec![
        heading(cx, "Controls"),
        buttons,
        tab_bar,
        Node::row(vec![toggles, sliders_and_progress]).gap(24.0).fill_width(),
    ])
    .gap(12.0)
    .fill_width()
}

/// The R3.4 overlays on one page (`--shot overlays=…`): dialog over dimmed content, menu with
/// open submenu, tooltip, and notice with "Undo".
pub struct OverlaysShowcase;

impl Area for OverlaysShowcase {
    type Action = ();

    fn build(&self, cx: &BuildCx) -> N {
        let colors = &cx.colors;
        let bounds = Rect::new(0.0, 0.0, cx.window.width, cx.window.height);
        let backdrop = Node::column(vec![
            heading(cx, "Library"),
            ListItem::new("Paper Boats", cover_box(None, dimens::LIST_THUMBNAIL_SIZE, 10.0, colors))
                .subtitle("Linden · 3:20")
                .build(colors),
            ListItem::new("Morning Light", cover_box(None, dimens::LIST_THUMBNAIL_SIZE, 10.0, colors))
                .subtitle("Aster · 4:10")
                .build(colors),
        ])
        .gap(8.0)
        .padding(24.0)
        .fill_width()
        .fill_height()
        .background(colors.background);

        let dialog =
            confirm_dialog("Remove this song from your playlist?", "Remove", "Cancel", (), (), colors);

        let mut overlays: Overlays<(), ()> = Overlays::default();
        let _ = overlays.open_menu(
            Rect::new(40.0, 90.0, 0.0, 0.0),
            Side::Point,
            vec![
                MenuEntry::title("Track actions"),
                MenuEntry::item("Play next", ()).with_icon(IconId::PlaylistPlay),
                MenuEntry::item("Add to queue", ()).with_icon(IconId::QueueMusic),
                MenuEntry::Separator,
                MenuEntry::submenu(
                    "Add to playlist",
                    vec![
                        MenuEntry::item("New playlist…", ()).with_icon(IconId::Add),
                        MenuEntry::item("Road trip 2026", ()).checked(true),
                        MenuEntry::item("Late night", ()),
                    ],
                )
                .with_icon(IconId::PlaylistAdd),
                MenuEntry::item("Download", ()).with_icon(IconId::Download).enabled(false),
            ],
        );
        let _ = overlays.open_submenu(0, 4, bounds, cx.right_to_left);
        // Drop the transparent scrim for this composite picture so dialog + menu both show clearly.
        let mut menu_panels = overlays.menu.build_nodes(bounds, cx.right_to_left, colors, (), |_, _| ());
        if !menu_panels.is_empty() {
            menu_panels.remove(0);
        }

        let tip = tooltip_node(
            "Shuffle queue (Ctrl+S)",
            Rect::new(660.0, 80.0, 36.0, 36.0),
            bounds,
            cx.right_to_left,
            colors,
        );
        let notice = Node::stack(vec![notice_node("Track disliked", Some("Undo".into()), Some(()), colors)])
            .align_x(Align::Center)
            .align_y(Align::End)
            .fill_width()
            .fill_height()
            .padding(20.0);

        let mut layers = vec![backdrop, dialog];
        layers.extend(menu_panels);
        layers.push(tip);
        layers.push(notice);
        Node::stack(layers).fill_width().fill_height()
    }
}

impl Area for Gallery {
    type Action = ();

    fn build(&self, cx: &BuildCx) -> N {
        let parts = vec![
            heading(cx, self.texts.get(Text::Appearance)),
            shapes(cx),
            controls_showcase(cx),
            Node::row(vec![behind_glass(cx, true), pictures(cx)]).gap(24.0).fill_width(),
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
fn behind_glass(cx: &BuildCx, blur: bool) -> N {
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
    let flat_panel = |title: &'static str| {
        words(title)
            .background(cx.colors.surface_container)
            .border(dimens::GLASS_BORDER_THICKNESS, cx.colors.outline_variant)
            .radius(dimens::GLASS_CORNER_RADIUS)
    };
    let glass =
        if blur { glass_panel(words("Blur"), cx.colors.surface_container) } else { flat_panel("Blur") };
    let flat = flat_panel("No blur");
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
