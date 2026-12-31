// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/language/AppLanguage.kt and the text rules of Compose Multiplatform's resources.

//! The app's texts in 30 languages, from the `strings.xml` files of the old window.

mod plural;

pub use plural::{Category, category};
use yd_ui::popup::TextboxMenuLabels;

include!(concat!(env!("OUT_DIR"), "/texts.rs"));

struct Table {
    language: &'static str,
    region: &'static str,
    /// All texts of the language, one after the other.
    text: &'static str,
    /// Where each text ends; the top bit says that the language does not have it.
    ends: &'static [u32],
    plurals: &'static [Option<[Option<&'static str>; 6]>],
}

const MISSING: u32 = 0x8000_0000;

impl Table {
    fn get(&self, text: Text) -> Option<&'static str> {
        let index = text as usize;
        let end = *self.ends.get(index)?;
        if end & MISSING != 0 {
            return None;
        }
        let start = index.checked_sub(1).map_or(0, |before| self.ends[before] & !MISSING);
        self.text.get(start as usize..end as usize)
    }
}

/// The languages of the settings: the saved value to the language's own name (`AppLanguages`).
pub const CHOICES: [(&str, &str); 30] = [
    ("en", "English"),
    ("id", "Bahasa Indonesia"),
    ("ms", "Bahasa Melayu"),
    ("jv", "Basa Jawa"),
    ("de", "Deutsch"),
    ("et", "Eesti"),
    ("es", "Español"),
    ("fr", "Français"),
    ("it", "Italiano"),
    ("nl", "Nederlands"),
    ("pl", "Polski"),
    ("pt-BR", "Português (Brasil)"),
    ("ro", "Română"),
    ("sk", "Slovenčina"),
    ("vi", "Tiếng Việt"),
    ("tr", "Türkçe"),
    ("ru", "Русский"),
    ("uk", "Українська"),
    ("he", "עברית"),
    ("ur", "اردو"),
    ("ar", "العربية"),
    ("arz", "مصرى"),
    ("hi", "हिन्दी"),
    ("ta", "தமிழ்"),
    ("ml", "മലയാളം"),
    ("th", "ไทย"),
    ("ko", "한국어"),
    ("ja", "日本語"),
    ("zh-CN", "简体中文"),
    ("zh-TW", "繁體中文"),
];

/// Cut, copy, paste, select all. `strings.xml` has no such texts: in the old window they come with
/// Compose (foundation 1.12.2, Apache-2.0), and these are the same words. A language that is not
/// here has English there too.
const EDIT_MENU: &[(&str, &str, &str, &str, &str)] = &[
    ("id", "Potong", "Salin", "Tempel", "Pilih semua"),
    ("ms", "Potong", "Salin", "Tampal", "Pilih semua"),
    ("de", "Ausschneiden", "Kopieren", "Einfügen", "Alles auswählen"),
    ("et", "Lõika", "Kopeeri", "Kleebi", "Vali kõik"),
    ("es", "Cortar", "Copiar", "Pegar", "Seleccionar todo"),
    ("fr", "Couper", "Copier", "Coller", "Tout sélectionner"),
    ("it", "Taglia", "Copia", "Incolla", "Seleziona tutto"),
    ("nl", "Knippen", "Kopiëren", "Plakken", "Alles selecteren"),
    ("pl", "Wytnij", "Kopiuj", "Wklej", "Zaznacz wszystko"),
    ("pt", "Recortar", "Copiar", "Colar", "Selecionar tudo"),
    ("ro", "Decupează", "Copiază", "Inserează", "Selectează tot"),
    ("sk", "Vystrihnúť", "Skopírovať", "Prilepiť", "Vybrať všetko"),
    ("vi", "Cắt", "Sao chép", "Dán", "Chọn tất cả"),
    ("tr", "Kes", "Kopyala", "Yapıştır", "Tümünü seç"),
    ("ru", "Вырезать", "Копировать", "Вставить", "Выбрать все"),
    ("uk", "Вирізати", "Копіювати", "Вставити", "Вибрати все"),
    ("he", "חיתוך", "העתקה", "הדבקה", "בחירת הכול"),
    ("ur", "کاٹیں", "کاپی کریں", "پیسٹ کریں", "سبھی کو منتخب کریں"),
    ("ar", "قص", "نسخ", "لصق", "تحديد الكل"),
    ("hi", "काटें", "कॉपी करें", "चिपकाएं", "पूरा टेक्स्ट चुनें"),
    ("ta", "வெட்டு", "நகலெடு", "ஒட்டு", "அனைத்தையும் தேர்ந்தெடு"),
    ("ml", "മുറിക്കുക", "പകര്‍ത്തുക", "ഒട്ടിക്കുക", "എല്ലാം തിരഞ്ഞെടുക്കുക"),
    ("th", "ตัด", "คัดลอก", "วาง", "เลือกทั้งหมด"),
    ("ko", "잘라내기", "복사", "붙여넣기", "모두 선택"),
    ("ja", "切り取り", "コピー", "貼り付け", "すべて選択"),
    ("zh-CN", "剪切", "复制", "粘贴", "全选"),
    ("zh-TW", "剪下", "複製", "貼上", "全部選取"),
];

/// The texts of one language.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Texts {
    language: String,
    region: String,
}

impl Texts {
    /// For a tag such as "ms", "pt-BR" or "zh-Hans-CN".
    pub fn of(tag: &str) -> Self {
        let mut parts = tag.split(['-', '_']);
        let language = parts.next().unwrap_or_default().to_ascii_lowercase();
        // A region is two letters or three digits; a script such as "Hans" is passed over.
        let region = parts
            .find(|part| part.len() == 2 || (part.len() == 3 && part.bytes().all(|b| b.is_ascii_digit())))
            .unwrap_or_default()
            .to_ascii_uppercase();
        Self { language, region }
    }

    /// For the saved choice of the settings; "follow the system" and unknown values give
    /// `system`, the language of Windows.
    pub fn chosen(choice: &str, system: &str) -> Self {
        let listed = CHOICES.iter().any(|(value, _)| *value == choice);
        Self::of(if listed { choice } else { system })
    }

    pub fn language(&self) -> &str {
        &self.language
    }

    pub fn region(&self) -> &str {
        &self.region
    }

    /// The window is mirrored.
    pub fn right_to_left(&self) -> bool {
        matches!(self.language.as_str(), "ar" | "arz" | "he" | "iw" | "ur" | "fa")
    }

    /// Where to look, best first: this language and region, this language, English.
    fn tables(&self) -> impl Iterator<Item = &'static Table> + '_ {
        let regional = TABLES.iter().filter(move |table| {
            !self.region.is_empty() && table.language == self.language && table.region == self.region
        });
        let plain =
            TABLES.iter().filter(move |table| table.language == self.language && table.region.is_empty());
        regional.chain(plain).chain(TABLES.first())
    }

    pub fn get(&self, text: Text) -> &'static str {
        // English has every text: the enum is made from it.
        self.tables().find_map(|table| table.get(text)).unwrap_or_default()
    }

    /// The words of a text box's right-click menu.
    pub fn edit_menu(&self) -> TextboxMenuLabels<'static> {
        let regional = format!("{}-{}", self.language, self.region);
        EDIT_MENU
            .iter()
            .find(|row| row.0 == regional || row.0 == self.language)
            .map(|&(_, cut, copy, paste, select_all)| TextboxMenuLabels { cut, copy, paste, select_all })
            .unwrap_or_default()
    }

    /// The text with `%1$s`, `%2$d` and so on replaced by the values.
    pub fn format(&self, text: Text, values: &[&dyn std::fmt::Display]) -> String {
        replace(self.get(text), values)
    }

    /// The form of the text for `count`, by the rules of this language, with the values put in.
    pub fn plural(&self, plural: Plural, count: u64, values: &[&dyn std::fmt::Display]) -> String {
        let category = category(&self.language, &self.region, count);
        let forms = self.tables().find_map(|table| table.plurals.get(plural as usize)?.as_ref());
        // A form the file does not have is "other", which every file has.
        let text = forms.and_then(|forms| forms[category as usize].or(forms[Category::Other as usize]));
        replace(text.unwrap_or_default(), values)
    }
}

/// Puts `values` where `%N$s` and `%N$d` stand. Everything else, "%" signs included, stays, and so
/// does a place with no value for it.
fn replace(text: &str, values: &[&dyn std::fmt::Display]) -> String {
    let mut out = String::with_capacity(text.len());
    let mut rest = text;
    while let Some(at) = rest.find('%') {
        out.push_str(&rest[..at]);
        rest = &rest[at..];
        let digits = rest[1..].bytes().take_while(u8::is_ascii_digit).count();
        let after = &rest[1 + digits..];
        let value = (digits > 0 && (after.starts_with("$s") || after.starts_with("$d")))
            .then(|| rest[1..1 + digits].parse::<usize>().ok())
            .flatten()
            .and_then(|number| values.get(number.checked_sub(1)?));
        match value {
            Some(value) => {
                out.push_str(&value.to_string());
                rest = &after[2..];
            }
            None => {
                out.push('%');
                rest = &rest[1..];
            }
        }
    }
    out.push_str(rest);
    out
}

#[cfg(test)]
mod tests;
