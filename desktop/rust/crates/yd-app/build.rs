// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Puts the icon, the version information and the manifest into the program file, and turns the
//! `strings.xml` files of the old window into one table per language.

use std::collections::BTreeMap;
use std::fmt::Write as _;
use std::path::{Path, PathBuf};

const RESOURCES: &str = "../../../app/src/main/composeResources";
/// The top bit of an end offset: this language has no such text.
const MISSING: u32 = 0x8000_0000;
/// The order of `Category` in texts.rs.
const CATEGORIES: [&str; 6] = ["zero", "one", "two", "few", "many", "other"];

fn main() {
    println!("cargo::rerun-if-changed=build.rs");
    println!("cargo::rerun-if-changed={RESOURCES}");
    resources();
    texts();
}

fn resources() {
    for file in ["app.rc", "app.manifest", "../../../app/icons/yuma.ico"] {
        println!("cargo::rerun-if-changed={file}");
    }
    let version = env!("CARGO_PKG_VERSION");
    let macros = [
        format!("YD_MAJOR={}", env!("CARGO_PKG_VERSION_MAJOR")),
        format!("YD_MINOR={}", env!("CARGO_PKG_VERSION_MINOR")),
        format!("YD_PATCH={}", env!("CARGO_PKG_VERSION_PATCH")),
        format!("YD_VERSION=\"{version}\""),
    ];
    // Without the resources the program would have the wrong scaling and no name: fail the build.
    embed_resource::compile("app.rc", &macros).manifest_required().expect("app.rc did not compile");
}

#[derive(Default)]
struct Language {
    language: String,
    region: String,
    strings: BTreeMap<String, String>,
    plurals: BTreeMap<String, [Option<String>; 6]>,
}

fn texts() {
    let mut folders: Vec<PathBuf> = std::fs::read_dir(RESOURCES)
        .unwrap_or_else(|error| panic!("{RESOURCES}: {error}"))
        .filter_map(|entry| entry.ok().map(|entry| entry.path()))
        .filter(|folder| folder.join("strings.xml").is_file())
        .collect();
    // "values" (English) sorts first and is what every other language falls back to.
    folders.sort();
    let languages: Vec<Language> = folders.iter().map(|folder| read(folder)).collect();
    let english = &languages[0];
    assert_eq!((english.language.as_str(), english.region.as_str()), ("", ""), "no default strings");

    let names: Vec<&String> = english.strings.keys().collect();
    let plurals: Vec<&String> = english.plurals.keys().collect();
    for language in &languages {
        // A text English does not have could never be asked for: a mistake in the file.
        for name in language.strings.keys() {
            assert!(english.strings.contains_key(name), "{}: {name} is not in English", language.language);
        }
        for name in language.plurals.keys() {
            assert!(english.plurals.contains_key(name), "{}: {name} is not in English", language.language);
        }
    }

    let mut code = String::new();
    enumeration(&mut code, "Text", "A text of the app, by its name in strings.xml.", &names);
    enumeration(&mut code, "Plural", "A text whose words depend on a number.", &plurals);

    writeln!(code, "static TABLES: [Table; {}] = [", languages.len()).unwrap();
    for language in &languages {
        let mut all = String::new();
        let mut ends = String::new();
        for name in &names {
            let missing = match language.strings.get(*name) {
                Some(text) => {
                    all.push_str(text);
                    0
                }
                None => MISSING,
            };
            write!(ends, "{},", all.len() as u32 | missing).unwrap();
        }
        let mut forms = String::new();
        for name in &plurals {
            match language.plurals.get(*name) {
                Some(items) => write!(forms, "Some({items:?}),").unwrap(),
                None => forms.push_str("None,"),
            }
        }
        writeln!(
            code,
            "    Table {{ language: {:?}, region: {:?}, text: {all:?}, ends: &[{ends}], plurals: &[{forms}] }},",
            language.language, language.region
        )
        .unwrap();
    }
    code.push_str("];\n");

    let out = PathBuf::from(std::env::var_os("OUT_DIR").expect("OUT_DIR is set by cargo"));
    std::fs::write(out.join("texts.rs"), code).expect("texts.rs can be written");
}

/// An enum with `ALL` and `name`.
fn enumeration(code: &mut String, kind: &str, about: &str, names: &[&String]) {
    let mut variants: Vec<String> = names.iter().map(|name| variant(name)).collect();
    // The variants are the names of the file, whatever they end with.
    code.push_str("#[allow(clippy::enum_variant_names)]\n");
    writeln!(code, "/// {about}\n#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash)]\npub enum {kind} {{")
        .unwrap();
    for variant in &variants {
        writeln!(code, "    {variant},").unwrap();
    }
    writeln!(code, "}}\n\nimpl {kind} {{\n    pub const ALL: [{kind}; {}] = [", names.len()).unwrap();
    for variant in &variants {
        writeln!(code, "        {kind}::{variant},").unwrap();
    }
    code.push_str("    ];\n\n    /// The name in strings.xml.\n    pub fn name(self) -> &'static str {\n");
    writeln!(code, "        {names:?}[self as usize]\n    }}\n}}\n").unwrap();
    variants.sort();
    let count = variants.len();
    variants.dedup();
    assert_eq!(count, variants.len(), "two names of {kind} give the same variant");
}

/// `song_count` to `SongCount`.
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

fn read(folder: &Path) -> Language {
    let name = folder.file_name().and_then(|name| name.to_str()).expect("a folder name");
    // values, values-ms, values-zh-rTW
    let mut parts = name.split('-');
    assert_eq!(parts.next(), Some("values"), "{name}");
    let language = parts.next().unwrap_or_default().to_owned();
    let region = parts.next().map_or(String::new(), |region| {
        region.strip_prefix('r').unwrap_or_else(|| panic!("{name}: not a region")).to_owned()
    });
    assert_eq!(parts.next(), None, "{name}");

    let xml = std::fs::read_to_string(folder.join("strings.xml")).unwrap_or_else(|e| panic!("{name}: {e}"));
    let document = roxmltree::Document::parse(&xml).unwrap_or_else(|error| panic!("{name}: {error}"));
    let mut found = Language { language, region, ..Default::default() };
    for node in document.root_element().children().filter(roxmltree::Node::is_element) {
        let key =
            node.attribute("name").unwrap_or_else(|| panic!("{name}: a text without a name")).to_owned();
        match node.tag_name().name() {
            "string" => {
                let old = found.strings.insert(key.clone(), value(name, &key, node));
                assert!(old.is_none(), "{name}: {key} twice");
            }
            "plurals" => {
                let mut items: [Option<String>; 6] = Default::default();
                for item in node.children().filter(roxmltree::Node::is_element) {
                    let quantity = item.attribute("quantity").unwrap_or_default();
                    let at = CATEGORIES.iter().position(|category| *category == quantity);
                    let at = at.unwrap_or_else(|| panic!("{name}: {key} has the quantity {quantity:?}"));
                    items[at] = Some(value(name, &key, item));
                }
                assert!(items[5].is_some(), "{name}: {key} has no 'other'");
                assert!(found.plurals.insert(key.clone(), items).is_none(), "{name}: {key} twice");
            }
            other => panic!("{name}: <{other}> is not read"),
        }
    }
    found
}

/// The text of an element as Compose's resource compiler makes it: `\n`, `\t`, `\uXXXX` and `\\`
/// are turned into the character; every other backslash stays.
fn value(folder: &str, key: &str, node: roxmltree::Node) -> String {
    assert!(node.children().all(|child| !child.is_element()), "{folder}: {key} has markup inside");
    let raw: String = node.children().filter_map(|child| child.text()).collect();
    let mut out = String::with_capacity(raw.len());
    let mut rest = raw.as_str();
    while let Some(at) = rest.find('\\') {
        out.push_str(&rest[..at]);
        let after = &rest[at + 1..];
        let code = after
            .strip_prefix('u')
            .and_then(|hex| hex.get(..4))
            .and_then(|hex| u32::from_str_radix(hex, 16).ok().and_then(char::from_u32));
        let (character, used) = match after.chars().next() {
            Some('n') => ('\n', 1),
            Some('t') => ('\t', 1),
            Some('\\') => ('\\', 1),
            Some('u') if code.is_some() => (code.unwrap_or_default(), 5),
            _ => ('\\', 0),
        };
        out.push(character);
        rest = &after[used..];
    }
    out.push_str(rest);
    out
}
