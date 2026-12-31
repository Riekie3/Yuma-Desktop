// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/settings/{AboutSettings,AboutCredits,UpdateSettings}.kt and ui/update/UpdateBanner.kt.

//! About page (version, unofficial disclaimer, licence, source code, credits, team, contributors,
//! open-source parts including Rust dependencies), Updates section, and top-of-page UpdateBanner.

use std::rc::Rc;
use std::sync::OnceLock;

use serde::Deserialize;
use yd_ui::controls::{
    ButtonKind, assist_chip, button, hint, settings_group, settings_group_row, settings_section,
};
use yd_ui::decode::Fit;
use yd_ui::node::{Align, ImageSpec, Length, Node, TextSpec};
use yd_ui::theme::text;

use crate::settings::rows::switch_setting;
use crate::shell::{Act, State};
use crate::texts::Text;

pub const APP_NAME: &str = "Yuma Desktop";
pub const SOURCE_URL: &str = "https://github.com/Riekie3/Yuma-Desktop";
pub const CONTRIBUTORS_URL: &str = "https://github.com/MuwMx/YumaPlayer/graphs/contributors";
pub const TRANSLATORS_URL: &str = "https://hosted.weblate.org/engage/yumaplayer/";

static YUMA_APP_ICON: &[u8] =
    include_bytes!("../../../../../app/src/main/composeResources/drawable/yuma_app_icon.png");
static LICENSE_TEXT: &str = include_str!("../../../../../../LICENSE");
static CONTRIBUTORS_JSON: &str = include_str!("../../../../../../.github/contributors.json");

/// The app's icon, `side` wide and high.
pub fn app_icon(side: f32) -> Node<Act> {
    Node::image(ImageSpec { key: "yuma-app-icon", bytes: YUMA_APP_ICON, fit: Fit::Inside }).size(side, side)
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub enum UpdateCheckResult {
    Newer(String),
    UpToDate,
    Failed,
}

pub struct Credit {
    pub name: &'static str,
    pub by: &'static str,
    pub what: Text,
    pub url: &'static str,
}

pub const CREDITS: &[Credit] = &[
    Credit {
        name: "YumaPlayer",
        by: "MuwMix",
        what: Text::DesktopCreditYumaplayer,
        url: "https://github.com/MuwMx/YumaPlayer",
    },
    Credit {
        name: "ArchiveTune",
        by: "Rukamori",
        what: Text::DesktopCreditArchivetune,
        url: "https://github.com/rukamori/ArchiveTune",
    },
    Credit {
        name: "Metrolist",
        by: "MO AGAMY",
        what: Text::DesktopCreditMetrolist,
        url: "https://github.com/MetrolistGroup/Metrolist",
    },
    Credit {
        name: "SimpMusic",
        by: "maxrave-dev",
        what: Text::DesktopCreditSimpmusic,
        url: "https://github.com/maxrave-dev/SimpMusic",
    },
    Credit {
        name: "InnerTune",
        by: "Zion Huang",
        what: Text::DesktopCreditInnertune,
        url: "https://github.com/z-huang/InnerTune",
    },
    Credit {
        name: "Meld",
        by: "Francesco Grazioso",
        what: Text::DesktopCreditMeld,
        url: "https://github.com/FrancescoGrazioso/Meld",
    },
    Credit {
        name: "Mochy Music",
        by: "realidkroo",
        what: Text::DesktopCreditMochy,
        url: "https://github.com/realidkroo/Mochy-Music",
    },
    Credit {
        name: "PixelPlayer",
        by: "theovilardo",
        what: Text::DesktopCreditPixelplayer,
        url: "https://github.com/PixelPlayerHQ/PixelPlayer",
    },
];

pub struct Person {
    pub name: String,
    pub url: String,
}

const YUMA_TEAM: &[(&str, &str)] = &[
    ("MuwMix", "https://github.com/MuwMx"),
    ("Miko", "https://github.com/mikooochi"),
    ("Shino", "https://github.com/shinonatsukii"),
    ("WTTexe", "https://github.com/Windowstechtips"),
    ("Yuki/Reze", "https://github.com/4nx3b"),
];

/// Every shipped third-party library and its licence, including all Rust crates added in the
/// rebuild (`RUST-BUILD.md` Phase 6 trap).
pub const OPEN_SOURCE_PARTS: &[(&str, &str)] = &[
    // The sound-only libmpv of `.github/workflows/libmpv-audio.yml`: its exact sources must be named
    // here (GPL). A new build there means new versions here; `docs/desktop/rust/LIBMPV.md` has all.
    ("libmpv-2.dll, the audio player: mpv 0.42.0 (bcde6b93c) with FFmpeg 9.1", "GPL-2.0-or-later"),
    (
        "Inside libmpv-2.dll: libplacebo 7.387.0, libass 0.17.5, HarfBuzz 15.2.0, FriBidi 1.0.18, FreeType 2.15.0, zlib 1.3.2",
        "LGPL, ISC, MIT, FreeType and zlib licences",
    ),
    ("Eclipse Temurin Java runtime", "GPL-2.0 with Classpath Exception"),
    ("NewPipe Extractor", "GPL-3.0"),
    ("Rhino", "MPL-2.0"),
    (
        "Rust window libraries (windows-rs, windows-core, serde, serde_json, jni-sys, image-webp, roxmltree)",
        "MIT or Apache-2.0",
    ),
    ("AccessKit (accesskit, accesskit_windows)", "Apache-2.0 or MIT"),
    ("webview2-com, embed-resource", "MIT"),
    ("Kotlin, Ktor, OkHttp, Room, DataStore, Koin, Apache Commons", "Apache-2.0"),
    ("JNA", "Apache-2.0 or LGPL-2.1"),
    ("MaterialKolor, jsoup, SLF4J", "MIT"),
    ("Protocol Buffers, RE2/J", "BSD-3-Clause"),
    ("SQLite", "Public domain"),
    ("Kuromoji with the IPADIC dictionary (Japanese lyrics)", "Apache-2.0 and the IPADIC licence"),
    ("nanojson, Brotli decoder", "MIT or Apache-2.0"),
    ("Poppins font", "SIL Open Font License 1.1"),
    ("Material Icons", "Apache-2.0"),
    ("Microsoft Edge WebView2 (Windows component for sign-in and tokens)", "Microsoft WebView2 license"),
    ("Microsoft Visual C++ runtime (vcruntime140.dll)", "Microsoft Visual C++ Redistributable terms"),
];

#[derive(Deserialize)]
struct ContributorEntry {
    login: String,
    #[serde(rename = "html_url")]
    url: String,
}

/// Lines of the bundled GPL-3.0 licence (`AboutCredits.kt::AboutFiles::licence`).
pub fn licence_lines() -> &'static [String] {
    static LINES: OnceLock<Vec<String>> = OnceLock::new();
    LINES.get_or_init(|| LICENSE_TEXT.lines().map(str::to_owned).collect())
}

/// Upstream repository contributors without bots (`AboutCredits.kt::AboutFiles::contributors`).
pub fn contributors() -> &'static [Person] {
    static LIST: OnceLock<Vec<Person>> = OnceLock::new();
    LIST.get_or_init(|| {
        serde_json::from_str::<Vec<ContributorEntry>>(CONTRIBUTORS_JSON)
            .unwrap_or_default()
            .into_iter()
            .filter(|e| !e.login.ends_with("[bot]") && e.url.starts_with("https://github.com/"))
            .map(|e| Person { name: e.login, url: e.url })
            .collect()
    })
}

/// Builds Settings > About (`AboutSettings.kt` + `UpdateSettings.kt`).
pub fn build_about(state: &State) -> Vec<Node<Act>> {
    let texts = &state.texts;
    let colors = &state.colors;

    let mut header_info = vec![Node::text(TextSpec::new(APP_NAME, text::HEADLINE_SMALL, colors.on_surface))];
    if let Some(version) = state.about_version.as_deref() {
        header_info.push(Node::text(TextSpec::new(
            texts.format(Text::DesktopVersion, &[&version]),
            text::BODY_MEDIUM,
            colors.on_surface,
        )));
    }
    let icon = app_icon(80.0);

    let mut rows = vec![
        Node::row(vec![icon, Node::column(header_info).gap(2.0)])
            .gap(16.0)
            .align_y(Align::Center)
            .edges(0.0, 16.0, 0.0, 0.0)
            .fill_width(),
        Node::text(
            TextSpec::new(texts.get(Text::DesktopAuthor), text::BODY_MEDIUM, colors.on_surface).lines(0),
        )
        .edges(0.0, 12.0, 0.0, 0.0)
        .fill_width(),
        Node::text(
            TextSpec::new(texts.get(Text::DesktopUnofficial), text::BODY_MEDIUM, colors.on_surface).lines(0),
        )
        .edges(0.0, 4.0, 0.0, 0.0)
        .fill_width(),
    ];

    if state.show_update_settings {
        rows.extend(build_updates_section(state));
    }

    // Licence + Source code
    rows.push(settings_section(texts.get(Text::DesktopLicenceTitle), colors));
    rows.push(
        Node::text(
            TextSpec::new(texts.get(Text::DesktopLicence), text::BODY_MEDIUM, colors.on_surface).lines(0),
        )
        .fill_width(),
    );
    rows.push(
        Node::row(vec![
            button(
                ButtonKind::Outlined,
                texts.get(Text::DesktopReadLicence),
                None,
                true,
                Some(Act::OpenLicence),
                colors,
            ),
            button(
                ButtonKind::Outlined,
                texts.get(Text::DesktopSourceCode),
                None,
                true,
                Some(Act::OpenLink(SOURCE_URL.into())),
                colors,
            ),
        ])
        .gap(8.0)
        .edges(0.0, 8.0, 0.0, 0.0),
    );

    // Built on (Credits)
    rows.push(settings_section(texts.get(Text::DesktopCredits), colors));
    let credit_rows: Vec<Node<Act>> = CREDITS
        .iter()
        .map(|credit| {
            settings_group_row(
                format!("{} · {}", credit.name, credit.by),
                None,
                Some(Rc::from(texts.get(credit.what))),
                None,
                Some(Act::OpenLink(credit.url.into())),
                colors,
            )
        })
        .collect();
    rows.push(settings_group(None, credit_rows, colors));

    // YumaPlayer team
    rows.push(settings_section(texts.get(Text::DesktopTeam), colors));
    let team_chips: Vec<Node<Act>> =
        YUMA_TEAM.iter().map(|&(name, url)| assist_chip(name, Act::OpenLink(url.into()), colors)).collect();
    rows.push(Node::wrap(team_chips).gap(8.0).fill_width());

    // Contributors
    rows.push(settings_section(texts.get(Text::AboutContributors), colors));
    let contrib_chips: Vec<Node<Act>> = contributors()
        .iter()
        .map(|person| assist_chip(person.name.as_str(), Act::OpenLink(person.url.clone()), colors))
        .collect();
    rows.push(Node::wrap(contrib_chips).gap(8.0).fill_width());
    rows.push(
        Node::column(vec![
            button(
                ButtonKind::Text,
                texts.get(Text::DesktopAllContributors),
                None,
                true,
                Some(Act::OpenLink(CONTRIBUTORS_URL.into())),
                colors,
            ),
            button(
                ButtonKind::Text,
                texts.get(Text::DesktopTranslators),
                None,
                true,
                Some(Act::OpenLink(TRANSLATORS_URL.into())),
                colors,
            ),
        ])
        .edges(0.0, 4.0, 0.0, 0.0),
    );

    // Open-source parts
    rows.push(settings_section(texts.get(Text::DesktopOpenSourceParts), colors));
    for &(part, licence) in OPEN_SOURCE_PARTS {
        rows.push(
            Node::column(vec![
                Node::text(TextSpec::new(part, text::BODY_MEDIUM, colors.on_surface).lines(0)).fill_width(),
                hint(licence, colors),
            ])
            .padding_xy(0.0, 3.0)
            .fill_width(),
        );
    }

    rows
}

fn build_updates_section(state: &State) -> Vec<Node<Act>> {
    let texts = &state.texts;
    let colors = &state.colors;
    let checking = state.settings_ui.update_checking;

    let mut check_row = vec![button(
        ButtonKind::Outlined,
        texts.get(Text::DesktopUpdateCheckNow),
        None,
        !checking,
        Some(Act::UpdateCheckNow),
        colors,
    )];
    if let Some(result) = &state.settings_ui.update_check_result {
        let msg = match result {
            UpdateCheckResult::Newer(version) => texts.format(Text::DesktopUpdateAvailable, &[version]),
            UpdateCheckResult::UpToDate => texts.get(Text::DesktopUpdateUpToDate).to_owned(),
            UpdateCheckResult::Failed => texts.get(Text::DesktopUpdateFailed).to_owned(),
        };
        check_row.push(Node::text(TextSpec::new(msg, text::BODY_MEDIUM, colors.on_surface).lines(0)));
    }

    vec![
        settings_section(texts.get(Text::DesktopUpdateTitle), colors),
        switch_setting(
            state,
            "desktopUpdateCheck",
            true,
            texts.get(Text::DesktopUpdateCheck),
            Some(texts.get(Text::DesktopUpdateCheckDescription)),
        ),
        Node::row(check_row).gap(12.0).align_y(Align::Center).edges(0.0, 4.0, 0.0, 0.0).fill_width(),
    ]
}

/// Slim bar above the page body when a newer release exists (`ui/update/UpdateBanner.kt`).
pub fn build_update_banner(state: &State) -> Option<Node<Act>> {
    let release = state.update_available.as_ref()?;
    let texts = &state.texts;
    let colors = &state.colors;
    let label = texts.format(Text::DesktopUpdateAvailable, &[&release.version]);
    Some(
        Node::row(vec![
            Node::text(TextSpec::new(label, text::BODY_MEDIUM, colors.on_secondary_container))
                .width(Length::Fill(1.0)),
            button(
                ButtonKind::Text,
                texts.get(Text::DesktopUpdateDownload),
                None,
                true,
                Some(Act::OpenLink(release.url.clone())),
                colors,
            ),
            button(
                ButtonKind::Text,
                texts.get(Text::DesktopUpdateDismiss),
                None,
                true,
                Some(Act::UpdateDismiss),
                colors,
            ),
        ])
        .gap(8.0)
        .align_y(Align::Center)
        .padding_xy(16.0, 4.0)
        .background(colors.secondary_container)
        .fill_width(),
    )
}
