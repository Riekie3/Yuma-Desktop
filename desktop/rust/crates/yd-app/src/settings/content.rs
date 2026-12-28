// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/settings/ContentSettings.kt and youtube/ContentLocaleData.kt.

//! Content settings: YouTube Music content language & country, explicit/video filters, and
//! blocked artists list with unblock action.

use yd_ui::controls::{ButtonKind, button, hint, settings_section};
use yd_ui::node::{Align, Length, Node, TextSpec};
use yd_ui::theme::text;

use crate::settings::appearance::SYSTEM_DEFAULT;
use crate::settings::rows::{picker_setting, switch_setting};
use crate::shell::{Act, State};
use crate::texts::Text;

pub const CONTENT_LANGUAGE_PICKER_KEY: &str = "setting-content-language";
pub const CONTENT_COUNTRY_PICKER_KEY: &str = "setting-content-country";

/// Languages YouTube Music accepts (`youtube/ContentLocaleData.kt::LanguageCodeToName`).
pub const LANGUAGE_CODE_TO_NAME: [(&str, &str); 41] = [
    ("en", "English (US)"),
    ("en-GB", "English (UK)"),
    ("en-NG", "English (Nigeria)"),
    ("ja", "日本語"),
    ("ko", "한국어"),
    ("vi", "Tiếng Việt"),
    ("zh", "中文"),
    ("zh-CN", "简体中文"),
    ("zh-TW", "繁體中文"),
    ("fr", "Français"),
    ("de", "Deutsch"),
    ("es", "Español"),
    ("pt", "Português"),
    ("pt-BR", "Português (Brasil)"),
    ("ru", "Русский"),
    ("it", "Italiano"),
    ("nl", "Nederlands"),
    ("pl", "Polski"),
    ("tr", "Türkçe"),
    ("ar", "العربية"),
    ("hi", "हिन्दी"),
    ("th", "ไทย"),
    ("id", "Bahasa Indonesia"),
    ("ms", "Bahasa Melayu"),
    ("uk", "Українська"),
    ("cs", "Čeština"),
    ("el", "Ελληνικά"),
    ("he", "עברית"),
    ("hu", "Magyar"),
    ("ro", "Română"),
    ("fi", "Suomi"),
    ("da", "Dansk"),
    ("no", "Norsk"),
    ("sv", "Svenska"),
    ("sk", "Slovenčina"),
    ("bg", "Български"),
    ("hr", "Hrvatski"),
    ("sr", "Српски"),
    ("lt", "Lietuvių"),
    ("lv", "Latviešu"),
    ("et", "Eesti"),
];

/// Countries YouTube Music accepts (`youtube/ContentLocaleData.kt::CountryCodeToName`).
pub const COUNTRY_CODE_TO_NAME: [(&str, &str); 35] = [
    ("JP", "Japan"),
    ("KR", "South Korea"),
    ("US", "United States"),
    ("GB", "United Kingdom"),
    ("CN", "China"),
    ("TW", "Taiwan"),
    ("HK", "Hong Kong"),
    ("FR", "France"),
    ("DE", "Germany"),
    ("ES", "Spain"),
    ("MX", "Mexico"),
    ("BR", "Brazil"),
    ("RU", "Russia"),
    ("IT", "Italy"),
    ("NL", "Netherlands"),
    ("PL", "Poland"),
    ("TR", "Turkey"),
    ("AU", "Australia"),
    ("CA", "Canada"),
    ("IN", "India"),
    ("ID", "Indonesia"),
    ("TH", "Thailand"),
    ("VN", "Vietnam"),
    ("NG", "Nigeria"),
    ("PH", "Philippines"),
    ("MY", "Malaysia"),
    ("SG", "Singapore"),
    ("AR", "Argentina"),
    ("CL", "Chile"),
    ("CO", "Colombia"),
    ("PE", "Peru"),
    ("ZA", "South Africa"),
    ("EG", "Egypt"),
    ("SA", "Saudi Arabia"),
    ("AE", "United Arab Emirates"),
];

/// Builds the Content settings page (`ContentSettings.kt::ContentSettings`).
pub fn build_content(state: &State) -> Vec<Node<Act>> {
    let texts = &state.texts;
    let colors = &state.colors;
    let system_name = texts.get(Text::SystemDefault).to_owned();

    let mut lang_choices = Vec::with_capacity(1 + LANGUAGE_CODE_TO_NAME.len());
    lang_choices.push((SYSTEM_DEFAULT.to_owned(), system_name.clone()));
    lang_choices.extend(LANGUAGE_CODE_TO_NAME.iter().map(|&(c, n)| (c.to_owned(), n.to_owned())));

    let mut country_choices = Vec::with_capacity(1 + COUNTRY_CODE_TO_NAME.len());
    country_choices.push((SYSTEM_DEFAULT.to_owned(), system_name));
    country_choices.extend(COUNTRY_CODE_TO_NAME.iter().map(|&(c, n)| (c.to_owned(), n.to_owned())));

    let mut rows = vec![
        settings_section(texts.get(Text::Content), colors),
        picker_setting(
            state,
            "contentLanguage",
            CONTENT_LANGUAGE_PICKER_KEY,
            SYSTEM_DEFAULT,
            lang_choices,
            texts.get(Text::ContentLanguage),
            Some(texts.get(Text::DesktopContentLanguageDescription)),
        ),
        picker_setting(
            state,
            "contentCountry",
            CONTENT_COUNTRY_PICKER_KEY,
            SYSTEM_DEFAULT,
            country_choices,
            texts.get(Text::ContentCountry),
            Some(texts.get(Text::DesktopContentCountryDescription)),
        ),
        switch_setting(
            state,
            "hideExplicit",
            false,
            texts.get(Text::HideExplicit),
            Some(texts.get(Text::DesktopHideExplicitDescription)),
        ),
        switch_setting(
            state,
            "hideVideo",
            false,
            texts.get(Text::HideVideo),
            Some(texts.get(Text::DesktopHideVideoDescription)),
        ),
    ];

    if let Some(blocked) = &state.blocked_artists {
        rows.push(
            Node::text(TextSpec::new(
                texts.get(Text::DesktopBlockedArtists),
                text::BODY_LARGE,
                colors.on_surface,
            ))
            .edges(0.0, 12.0, 0.0, 4.0),
        );
        if blocked.is_empty() {
            rows.push(hint(texts.get(Text::DesktopNoBlockedArtists), colors));
        } else {
            for artist in blocked {
                rows.push(
                    Node::row(vec![
                        Node::text(TextSpec::new(
                            artist.title.as_str(),
                            text::BODY_MEDIUM,
                            colors.on_surface,
                        ))
                        .width(Length::Fill(1.0)),
                        button(
                            ButtonKind::Text,
                            texts.get(Text::UnblockArtist),
                            None,
                            true,
                            Some(Act::BlockArtist {
                                id: artist.id.clone(),
                                name: artist.title.clone(),
                                blocked: false,
                            }),
                            colors,
                        ),
                    ])
                    .align_y(Align::Center)
                    .fill_width(),
                );
            }
        }
    }

    rows
}
