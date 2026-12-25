// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Which form of a plural a number takes, for the 30 languages of the app. These are the CLDR
//! rules for whole numbers as the old window's library (Compose Multiplatform 1.12.2) has them;
//! `compose_plurals.txt` holds its answers and a test compares.

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Category {
    Zero,
    One,
    Two,
    Few,
    Many,
    Other,
}

pub fn category(language: &str, region: &str, n: u64) -> Category {
    use Category::*;
    let (ten, hundred) = (n % 10, n % 100);
    let millions = n != 0 && n.is_multiple_of(1_000_000);
    let two_to_four = (2..=4).contains(&ten) && !(12..=14).contains(&hundred);
    match language {
        "de" | "en" | "et" | "ml" | "nl" | "ta" | "tr" | "ur" if n == 1 => One,
        "es" | "it" if n == 1 => One,
        "es" | "it" if millions => Many,
        "fr" if n <= 1 => One,
        "fr" if millions => Many,
        // Portuguese of Portugal counts 0 with the plural; Brazil's with the singular.
        "pt" if n == 1 || (n == 0 && region != "PT") => One,
        "pt" if millions => Many,
        "hi" if n <= 1 => One,
        "he" | "iw" if n == 1 => One,
        "he" | "iw" if n == 2 => Two,
        "ro" if n == 1 => One,
        "ro" if n == 0 || (1..=19).contains(&hundred) => Few,
        "sk" if n == 1 => One,
        "sk" if (2..=4).contains(&n) => Few,
        "pl" if n == 1 => One,
        "pl" if two_to_four => Few,
        "pl" => Many,
        "ru" | "uk" if ten == 1 && hundred != 11 => One,
        "ru" | "uk" if two_to_four => Few,
        "ru" | "uk" => Many,
        "ar" => match (n, hundred) {
            (0, _) => Zero,
            (1, _) => One,
            (2, _) => Two,
            (_, 3..=10) => Few,
            (_, 11..=99) => Many,
            _ => Other,
        },
        // id, ms, jv, vi, th, ko, ja, zh; and Egyptian Arabic, for which the old library has
        // no rules.
        _ => Other,
    }
}
