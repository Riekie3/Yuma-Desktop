// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

use std::path::{Path, PathBuf};

use super::*;

const OLD: &str = concat!(env!("CARGO_MANIFEST_DIR"), "/../../../app/src/main/kotlin/app/yumadesktop");

fn kotlin_files(folder: &Path, out: &mut Vec<PathBuf>) {
    for entry in std::fs::read_dir(folder).expect("the old window's code") {
        let path = entry.expect("an entry").path();
        if path.is_dir() {
            kotlin_files(&path, out);
        } else if path.extension().is_some_and(|extension| extension == "kt") {
            out.push(path);
        }
    }
}

/// Every name written after `prefix` in the old code.
fn used(prefix: &str) -> Vec<String> {
    let mut files = Vec::new();
    kotlin_files(Path::new(OLD), &mut files);
    let mut names = Vec::new();
    for file in files {
        let code = std::fs::read_to_string(&file).expect("readable");
        for after in code.split(prefix).skip(1) {
            let name: String = after.chars().take_while(|c| c.is_ascii_alphanumeric() || *c == '_').collect();
            names.push(name);
        }
    }
    names.sort();
    names.dedup();
    names
}

#[test]
fn every_text_the_old_window_uses_is_in_the_table() {
    let strings = used("Res.string.");
    assert!(strings.len() > 300, "only {} texts found in the old code", strings.len());
    for name in strings {
        assert!(Text::ALL.iter().any(|text| text.name() == name), "no text {name}");
    }
    let plurals = used("Res.plurals.");
    assert!(!plurals.is_empty());
    for name in plurals {
        assert!(Plural::ALL.iter().any(|plural| plural.name() == name), "no plural {name}");
    }
}

#[test]
fn every_icon_the_old_window_uses_is_drawn() {
    for name in used("Res.drawable.") {
        // The mascot pictures and the app's icon are not vector icons (step R2.5).
        let picture = name.starts_with("yuma_");
        let icon = yd_ui::icons::IconId::ALL.iter().any(|icon| icon.data().name == name);
        assert!(icon || picture, "no icon {name}");
    }
}

#[test]
fn there_are_thirty_languages_and_each_choice_finds_its_own() {
    assert_eq!(TABLES.len(), 30);
    let english = Texts::of("en");
    assert_eq!(english.get(Text::Home), "Home");
    for (choice, own_name) in CHOICES {
        let texts = Texts::chosen(choice, "en-US");
        // Its own, and English; Traditional Chinese also looks at "values-zh" between the two.
        let places = match choice {
            "en" => 1,
            "zh-TW" => 3,
            _ => 2,
        };
        assert_eq!(texts.tables().count(), places, "{own_name}");
        if choice != "en" {
            assert!(Text::ALL.iter().any(|&text| texts.get(text) != english.get(text)), "{own_name}");
        }
        for text in Text::ALL {
            assert!(!texts.get(text).is_empty() || english.get(text).is_empty(), "{choice}: {}", text.name());
        }
    }
}

#[test]
fn the_choices_and_mirrored_languages_are_those_of_the_old_app() {
    let code = std::fs::read_to_string(format!("{OLD}/ui/language/AppLanguage.kt")).expect("AppLanguage.kt");
    let pairs: Vec<(&str, &str)> = code
        .split("\" to \"")
        .collect::<Vec<_>>()
        .windows(2)
        .filter_map(|pair| Some((pair[0].rsplit('"').next()?, pair[1].split('"').next()?)))
        .collect();
    assert_eq!(pairs, CHOICES);
    let line = code.lines().find(|line| line.contains("rightToLeft = setOf(")).expect("rightToLeft");
    let mirrored: Vec<&str> = line.split('"').skip(1).step_by(2).collect();
    assert_eq!(mirrored, ["ar", "arz", "he", "iw", "ur", "fa"]);
    for language in mirrored {
        assert!(Texts::of(language).right_to_left(), "{language}");
    }
    assert!(!Texts::of("en-GB").right_to_left());
}

#[test]
fn a_language_tag_gives_language_and_region() {
    let parts = |tag: &str| {
        let texts = Texts::of(tag);
        (texts.language().to_owned(), texts.region().to_owned())
    };
    assert_eq!(parts("zh-Hant-TW"), ("zh".into(), "TW".into()));
    assert_eq!(parts("zh-Hans-CN"), ("zh".into(), "CN".into()));
    assert_eq!(parts("pt-BR"), ("pt".into(), "BR".into()));
    assert_eq!(parts("es-419"), ("es".into(), "419".into()));
    assert_eq!(parts("sr-Latn"), ("sr".into(), String::new()));
    assert_eq!(Texts::chosen("system", "ms-MY"), Texts::of("ms-MY"));
    assert_eq!(Texts::chosen("xx", "ja-JP"), Texts::of("ja-JP"));
    assert_eq!(Texts::chosen("de", "ja-JP"), Texts::of("de"));
}

#[test]
fn a_missing_text_or_language_falls_back() {
    let english = Texts::of("en");
    // Traditional Chinese is only used for Taiwan, as in the old app; Hong Kong gets "values-zh".
    assert_ne!(Texts::of("zh-TW").get(Text::Settings), Texts::of("zh-CN").get(Text::Settings));
    assert_eq!(Texts::of("zh-HK").get(Text::Settings), Texts::of("zh-CN").get(Text::Settings));
    // No Swahili: everything in English.
    assert!(Text::ALL.iter().all(|&text| Texts::of("sw").get(text) == english.get(text)));
    // A text that a language does not have comes from English.
    let lacking = TABLES[1..].iter().find_map(|table| {
        let text = Text::ALL.into_iter().find(|&text| table.get(text).is_none())?;
        Some((table, text))
    });
    let (table, text) = lacking.expect("some language lacks some text");
    let tag = format!("{}-{}", table.language, table.region);
    assert_eq!(Texts::of(&tag).get(text), english.get(text), "{tag}: {}", text.name());
}

#[test]
fn places_in_a_text_are_filled() {
    let fill = |text: &str| replace(text, &[&"one", &2]);
    assert_eq!(fill("%1$s and %2$d"), "one and 2");
    assert_eq!(fill("%2$d, %1$s, %2$d"), "2, one, 2");
    // As Compose does it: only %N$s and %N$d are places.
    assert_eq!(fill("100% %% %s %1$f %3$s %0$s %$s %1"), "100% %% %s %1$f %3$s %0$s %$s %1");
    assert_eq!(fill("Downloading, %2$d%"), "Downloading, 2%");
    assert_eq!(replace("é%", &[]), "é%");
    let texts = Texts::of("en");
    assert_eq!(texts.format(Text::CopyFailureItem, &[&"A", &"B", &"C"]), "A - B: C");
}

#[test]
fn plurals_take_the_form_of_the_number() {
    let times = |tag: &str, n: u64| Texts::of(tag).plural(Plural::NTime, n, &[&n]);
    assert_eq!(times("en", 0), "0 times");
    assert_eq!(times("en", 1), "1 time");
    assert_eq!(times("en", 2), "2 times");
    let numbers = [0, 1, 2, 5, 11, 21, 100];
    let arabic = numbers.map(|n| times("ar", n));
    assert_eq!(arabic, ["0 مرة", "مرة واحدة", "مرتان", "5 مرات", "11 مرة", "21 مرة", "100 مرة"]);
    let categories = |language: &str| numbers.map(|n| category(language, "", n));
    use Category::*;
    assert_eq!(categories("ar"), [Zero, One, Two, Few, Many, Many, Other]);
    assert_eq!(categories("ru"), [Many, One, Few, Many, Many, One, Many]);
    assert_eq!(categories("ms"), [Other; 7]);
    for n in numbers {
        assert_eq!(times("ru", n), times("ru-RU", n));
        assert!(times("ru", n).starts_with(&n.to_string()), "{}", times("ru", n));
        assert_eq!(times("ms", n), times("ms", 2).replace('2', &n.to_string()));
    }
    // A file without a form for the number gives "other".
    assert_eq!(
        Texts::of("he").plural(Plural::NYear, 7, &[&7]),
        Texts::of("he").plural(Plural::NYear, 100, &[&7])
    );
}

/// The answers of the old window's own library, written by a small Java program that called it
/// (see PROGRESS.md, step R2.1).
#[test]
fn plural_rules_match_those_of_the_old_library() {
    let numbers: Vec<u64> = (0..=205)
        .chain([1000, 1001, 1002, 1011, 100_000, 1_000_000, 1_000_001, 2_000_000, 1_000_002, 1_000_011])
        .collect();
    let mut languages = 0;
    for line in include_str!("compose_plurals.txt").lines() {
        let mut parts = line.split(' ');
        let (Some(tag), Some(_), Some(expected)) = (parts.next(), parts.next(), parts.next()) else {
            panic!("{line}");
        };
        let texts = Texts::of(tag);
        assert_eq!(expected.len(), numbers.len(), "{tag}");
        for (&n, letter) in numbers.iter().zip(expected.chars()) {
            let wanted = match letter {
                'z' => Category::Zero,
                '1' => Category::One,
                '2' => Category::Two,
                'f' => Category::Few,
                'm' => Category::Many,
                _ => Category::Other,
            };
            assert_eq!(category(texts.language(), texts.region(), n), wanted, "{tag} {n}");
        }
        languages += 1;
    }
    assert_eq!(languages, 32);
    for (choice, _) in CHOICES {
        let language = choice.split('-').next().unwrap_or_default();
        let listed = include_str!("compose_plurals.txt").lines().any(|line| line.starts_with(language));
        assert!(listed, "{choice} is not compared");
    }
}

#[test]
fn the_edit_menu_speaks_the_programs_language() {
    let copy = |tag: &str| Texts::of(tag).edit_menu().copy;
    assert_eq!(copy("ms"), "Salin");
    assert_eq!(copy("pt-BR"), "Copiar");
    assert_eq!((copy("zh-CN"), copy("zh-Hans-CN"), copy("zh-TW")), ("复制", "复制", "複製"));
    // As in the old window: Compose has no words for these.
    assert_eq!((copy("en"), copy("jv"), copy("arz")), ("Copy", "Copy", "Copy"));
    let missing: Vec<_> =
        CHOICES.iter().filter(|(tag, _)| copy(tag) == "Copy").map(|(tag, _)| *tag).collect();
    assert_eq!(missing, ["en", "jv", "arz"]);
}
