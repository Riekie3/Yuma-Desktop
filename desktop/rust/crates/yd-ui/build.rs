// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Turns the icons of the old window (Android vector XML files) into tables inside the program.
//! Anything in a file that would not be drawn stops the build, so nothing is lost quietly.

use std::fmt::Write as _;
use std::path::PathBuf;

#[allow(dead_code)]
#[path = "src/path.rs"]
mod path;

const ICONS: &str = "../../../app/src/main/composeResources/drawable";
const ANDROID: &str = "http://schemas.android.com/apk/res/android";

fn main() {
    println!("cargo::rerun-if-changed=build.rs");
    println!("cargo::rerun-if-changed=src/path.rs");
    println!("cargo::rerun-if-changed={ICONS}");

    let mut files: Vec<PathBuf> = std::fs::read_dir(ICONS)
        .unwrap_or_else(|error| panic!("{ICONS}: {error}"))
        .filter_map(|entry| entry.ok().map(|entry| entry.path()))
        .filter(|file| file.extension().is_some_and(|extension| extension == "xml"))
        .collect();
    files.sort();

    let mut names = Vec::new();
    let mut table = String::new();
    for file in &files {
        let name = file.file_stem().and_then(|name| name.to_str()).expect("an icon file name").to_owned();
        let text = std::fs::read_to_string(file).unwrap_or_else(|error| panic!("{name}: {error}"));
        table.push_str(&icon(&name, &text));
        names.push(name);
    }

    let mut code = String::from("/// The icons, named after their files.\n");
    code.push_str("#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]\npub enum IconId {\n");
    for name in &names {
        writeln!(code, "    {},", variant(name)).unwrap();
    }
    code.push_str("}\n\nimpl IconId {\n");
    writeln!(code, "    pub const ALL: [IconId; {}] = [", names.len()).unwrap();
    for name in &names {
        writeln!(code, "        IconId::{},", variant(name)).unwrap();
    }
    code.push_str("    ];\n}\n\n");
    code.push_str(
        "// Coordinates of a drawing, not approximations of pi.\n#[allow(clippy::approx_constant)]\n",
    );
    writeln!(code, "static ICONS: [IconData; {}] = [\n{table}];", names.len()).unwrap();

    let out = PathBuf::from(std::env::var_os("OUT_DIR").expect("OUT_DIR is set by cargo"));
    std::fs::write(out.join("icons.rs"), code).expect("icons.rs can be written");
}

/// `ic_home_outline` to `IcHomeOutline`.
fn variant(name: &str) -> String {
    name.split('_')
        .map(|word| {
            let mut letters = word.chars();
            letters
                .next()
                .map(|first| first.to_ascii_uppercase())
                .into_iter()
                .chain(letters)
                .collect::<String>()
        })
        .collect()
}

fn icon(name: &str, xml: &str) -> String {
    let document = roxmltree::Document::parse(xml).unwrap_or_else(|error| panic!("{name}: {error}"));
    let vector = document.root_element();
    assert_eq!(vector.tag_name().name(), "vector", "{name}");
    check_attributes(name, vector, &["width", "height", "viewportWidth", "viewportHeight", "autoMirrored"]);
    let number = |key: &str| -> f32 {
        let text = vector.attribute((ANDROID, key)).unwrap_or_else(|| panic!("{name}: no {key}"));
        text.trim_end_matches("dp").parse().unwrap_or_else(|_| panic!("{name}: {key} is {text}"))
    };
    let mirrored = vector.attribute((ANDROID, "autoMirrored")) == Some("true");

    let mut parts = String::new();
    add_parts(name, vector, (0.0, 0.0), &mut parts);
    assert!(!parts.is_empty(), "{name}: nothing to draw");
    format!(
        "    IconData {{ name: {name:?}, width: {:?}, height: {:?}, view_width: {:?}, view_height: {:?}, \
         mirrored: {mirrored}, parts: &[\n{parts}    ] }},\n",
        number("width"),
        number("height"),
        number("viewportWidth"),
        number("viewportHeight"),
    )
}

fn add_parts(name: &str, parent: roxmltree::Node, shift: (f32, f32), parts: &mut String) {
    for node in parent.children().filter(roxmltree::Node::is_element) {
        match node.tag_name().name() {
            "group" => {
                check_attributes(name, node, &["translateX", "translateY"]);
                let by = |key| float(name, node, key, 0.0);
                add_parts(name, node, (shift.0 + by("translateX"), shift.1 + by("translateY")), parts);
            }
            "path" => parts.push_str(&part(name, node, shift)),
            other => panic!("{name}: <{other}> is not drawn"),
        }
    }
}

fn part(name: &str, node: roxmltree::Node, shift: (f32, f32)) -> String {
    check_attributes(
        name,
        node,
        &[
            "pathData",
            "fillColor",
            "fillAlpha",
            "fillType",
            "strokeColor",
            "strokeAlpha",
            "strokeWidth",
            "strokeLineCap",
            "strokeLineJoin",
        ],
    );
    let text = |key| node.attribute((ANDROID, key));
    // Icons are drawn in one colour; of the colours in the file only how solid they are is kept.
    let solid = |colour_key, alpha_key| -> Option<f32> {
        let colour = text(colour_key)?;
        let digits = colour.strip_prefix('#').unwrap_or_else(|| panic!("{name}: colour {colour}"));
        let alpha = match digits.len() {
            6 => 255,
            8 => u8::from_str_radix(&digits[..2], 16).unwrap_or_else(|_| panic!("{name}: colour {colour}")),
            _ => panic!("{name}: colour {colour}"),
        };
        let solid = f32::from(alpha) / 255.0 * float(name, node, alpha_key, 1.0);
        (solid > 0.0).then_some(solid)
    };

    let fill = solid("fillColor", "fillAlpha");
    let even_odd = match text("fillType") {
        None | Some("nonZero") => false,
        Some("evenOdd") => true,
        Some(other) => panic!("{name}: fillType {other}"),
    };
    let width = float(name, node, "strokeWidth", 0.0);
    let stroke = match solid("strokeColor", "strokeAlpha") {
        Some(alpha) if width > 0.0 => {
            let cap = match text("strokeLineCap") {
                None | Some("butt") => "Cap::Butt",
                Some("round") => "Cap::Round",
                Some("square") => "Cap::Square",
                Some(other) => panic!("{name}: strokeLineCap {other}"),
            };
            let join = match text("strokeLineJoin") {
                None | Some("miter") => "Join::Miter",
                Some("round") => "Join::Round",
                Some("bevel") => "Join::Bevel",
                Some(other) => panic!("{name}: strokeLineJoin {other}"),
            };
            format!("Some(Stroke {{ width: {width:?}, alpha: {alpha:?}, cap: {cap}, join: {join} }})")
        }
        _ => "None".to_owned(),
    };

    let data = text("pathData").unwrap_or_else(|| panic!("{name}: a path without pathData"));
    let steps = path::parse(data).unwrap_or_else(|error| panic!("{name}: {error}"));
    let mut ops = String::new();
    for step in steps {
        let (dx, dy) = shift;
        let code = match step {
            path::Op::Move(x, y) => format!("Op::Move({:?}, {:?})", x + dx, y + dy),
            path::Op::Line(x, y) => format!("Op::Line({:?}, {:?})", x + dx, y + dy),
            path::Op::Cubic([a, b, c, d, x, y]) => {
                format!("Op::Cubic({:?})", [a + dx, b + dy, c + dx, d + dy, x + dx, y + dy])
            }
            path::Op::Quad([a, b, x, y]) => format!("Op::Quad({:?})", [a + dx, b + dy, x + dx, y + dy]),
            path::Op::Arc { rx, ry, rotation, large, sweep, x, y } => format!(
                "Op::Arc {{ rx: {rx:?}, ry: {ry:?}, rotation: {rotation:?}, large: {large}, sweep: {sweep}, \
                 x: {:?}, y: {:?} }}",
                x + dx,
                y + dy
            ),
            path::Op::Close => "Op::Close".to_owned(),
        };
        write!(ops, "{code}, ").unwrap();
    }
    let fill = fill.map_or("None".to_owned(), |alpha| format!("Some({alpha:?})"));
    format!("        Part {{ ops: &[{ops}], even_odd: {even_odd}, fill: {fill}, stroke: {stroke} }},\n")
}

fn float(name: &str, node: roxmltree::Node, key: &str, otherwise: f32) -> f32 {
    node.attribute((ANDROID, key))
        .map_or(otherwise, |text| text.parse().unwrap_or_else(|_| panic!("{name}: {key} is {text}")))
}

fn check_attributes(name: &str, node: roxmltree::Node, known: &[&str]) {
    for attribute in node.attributes() {
        assert!(
            attribute.namespace() == Some(ANDROID) && known.contains(&attribute.name()),
            "{name}: the attribute {} of <{}> is not drawn",
            attribute.name(),
            node.tag_name().name()
        );
    }
}
