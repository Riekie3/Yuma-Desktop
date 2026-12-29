// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/settings/{SpotifySettings,ScrobbleSettings}.kt.

//! Spotify sign-in and playlist copy entry point, Last.fm, ListenBrainz, and scrobble timing rules.
//! Typed API keys, secrets and tokens travel to the brain once and are wiped immediately from Rust.

use yd_ui::controls::{ButtonKind, button, chip_row, filter_chip, hint, settings_section, toggle_row};
use yd_ui::node::{Align, Length, Node, TextSpec};
use yd_ui::theme::text;

use crate::settings::account::{avatar, signin_busy, signin_progress};
use crate::settings::rows::{setting_field, switch_setting};
use crate::settings::{setting_bool, setting_f32, setting_i32};
use crate::shell::{Act, State};
use crate::texts::Text;

pub const LASTFM_KEY_BOX: &str = "scrobble-lastfm-key";
pub const LASTFM_SECRET_BOX: &str = "scrobble-lastfm-secret";
pub const LISTENBRAINZ_TOKEN_BOX: &str = "scrobble-listenbrainz-token";

/// Ranges of upstream's scrobble sliders (`ScrobbleSettings.kt`).
const PERCENTS: &[i32] = &[30, 40, 50, 60, 70, 80, 90];
const MIN_SECONDS: &[i32] = &[10, 20, 30, 40, 50, 60];
const DELAY_SECONDS: &[i32] = &[30, 60, 120, 180, 240, 300, 360];

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum LastFmNote {
    KeysSaved,
    BadKey,
    NotAllowed,
    NoConnection,
    Failed,
}

impl LastFmNote {
    pub fn from_code(code: &str) -> Self {
        match code {
            "BAD_KEY" => Self::BadKey,
            "NOT_ALLOWED" => Self::NotAllowed,
            "NO_CONNECTION" => Self::NoConnection,
            _ => Self::Failed,
        }
    }

    pub fn text(self) -> Text {
        match self {
            Self::KeysSaved => Text::DesktopLastfmKeysSaved,
            Self::BadKey => Text::DesktopLastfmBadKey,
            Self::NotAllowed => Text::DesktopLastfmNotAllowed,
            Self::NoConnection => Text::DesktopLastfmNoConnection,
            Self::Failed => Text::DesktopLastfmFailed,
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ListenBrainzNote {
    BadToken,
    NoConnection,
}

impl ListenBrainzNote {
    pub fn from_code(code: &str) -> Self {
        if code == "BAD_TOKEN" { Self::BadToken } else { Self::NoConnection }
    }

    pub fn text(self) -> Text {
        match self {
            Self::BadToken => Text::DesktopListenbrainzInvalid,
            Self::NoConnection => Text::DesktopListenbrainzNoConnection,
        }
    }
}

/// Ephemeral scrobbling credentials & sign-in state; secrets never survive leaving this page
/// or sending to the brain, and are omitted from `Debug`.
#[derive(Clone, Default)]
pub struct ScrobbleForm {
    pub lastfm_key: String,
    pub lastfm_secret: String,
    pub lastfm_rev: u64,
    pub lastfm_busy: bool,
    pub lastfm_waiting: bool,
    pub lastfm_note: Option<LastFmNote>,
    pub listenbrainz_token: String,
    pub listenbrainz_rev: u64,
    pub listenbrainz_busy: bool,
    pub listenbrainz_note: Option<ListenBrainzNote>,
}

impl std::fmt::Debug for ScrobbleForm {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("ScrobbleForm")
            .field("lastfm_has_draft", &(!self.lastfm_key.is_empty() || !self.lastfm_secret.is_empty()))
            .field("lastfm_busy", &self.lastfm_busy)
            .field("lastfm_waiting", &self.lastfm_waiting)
            .field("lastfm_note", &self.lastfm_note)
            .field("listenbrainz_has_draft", &(!self.listenbrainz_token.is_empty()))
            .field("listenbrainz_busy", &self.listenbrainz_busy)
            .field("listenbrainz_note", &self.listenbrainz_note)
            .finish()
    }
}

impl ScrobbleForm {
    /// Returns the trimmed Last.fm API key & secret once and wipes both drafts from Rust memory.
    pub fn take_lastfm_keys(&mut self) -> Option<(String, String)> {
        let key = self.lastfm_key.trim().to_owned();
        let secret = self.lastfm_secret.trim().to_owned();
        if key.is_empty() || secret.is_empty() {
            return None;
        }
        self.lastfm_key.clear();
        self.lastfm_secret.clear();
        self.lastfm_rev += 1;
        Some((key, secret))
    }

    /// Returns the trimmed ListenBrainz token once and wipes the draft from Rust memory.
    pub fn take_listenbrainz_token(&mut self) -> Option<String> {
        let token = self.listenbrainz_token.trim().to_owned();
        if token.is_empty() {
            return None;
        }
        self.listenbrainz_token.clear();
        self.listenbrainz_rev += 1;
        Some(token)
    }

    /// Wipes every typed key, secret and token from Rust memory (called when leaving Integrations).
    pub fn wipe_secrets(&mut self) {
        if !self.lastfm_key.is_empty() || !self.lastfm_secret.is_empty() {
            self.lastfm_key.clear();
            self.lastfm_secret.clear();
            self.lastfm_rev += 1;
        }
        if !self.listenbrainz_token.is_empty() {
            self.listenbrainz_token.clear();
            self.listenbrainz_rev += 1;
        }
    }
}

/// Builds Settings > Integration (`SpotifySettings.kt` + `ScrobbleSettings.kt`).
pub fn build_integrations(state: &State) -> Vec<Node<Act>> {
    let mut rows = build_spotify_section(state);
    if state.show_scrobbling {
        rows.extend(build_lastfm_section(state));
        rows.extend(build_listenbrainz_section(state));
        rows.extend(build_scrobble_rules(state));
    }
    rows
}

fn build_spotify_section(state: &State) -> Vec<Node<Act>> {
    let texts = &state.texts;
    let colors = &state.colors;
    let busy = signin_busy(state.signin.as_ref());
    let sp_state = state.spotify.as_ref().map(|s| s.state.as_str()).unwrap_or("unknown");

    let mut rows = vec![settings_section(texts.get(Text::DesktopSpotify), colors)];
    match sp_state {
        "signed_out" => {
            rows.push(hint(texts.get(Text::DesktopSpotifyDescription), colors));
            rows.push(
                Node::row(vec![
                    button(
                        ButtonKind::Filled,
                        texts.get(Text::DesktopSpotifySignIn),
                        None,
                        !busy,
                        Some(Act::BrowserSignIn("spotify".into())),
                        colors,
                    ),
                    button(
                        ButtonKind::Text,
                        texts.get(Text::DesktopSpotifyPaste),
                        None,
                        !busy,
                        Some(Act::OpenPasteCookie { service: "spotify".into() }),
                        colors,
                    ),
                ])
                .gap(8.0)
                .edges(0.0, 8.0, 0.0, 8.0),
            );
        }
        "signed_in" => {
            if let Some(sp) = state.spotify.as_ref() {
                let name = sp
                    .name
                    .as_deref()
                    .filter(|s| !s.trim().is_empty())
                    .unwrap_or_else(|| texts.get(Text::SpotifyAccount));
                rows.push(
                    Node::row(vec![
                        avatar(sp.picture.as_deref(), 48.0, colors),
                        Node::column(vec![
                            Node::text(TextSpec::new(name, text::BODY_LARGE, colors.on_surface)),
                            Node::text(TextSpec::new(
                                texts.get(super::account::signed_in_how(sp.browser)),
                                text::BODY_SMALL,
                                colors.text_secondary,
                            )),
                        ])
                        .gap(2.0)
                        .width(Length::Fill(1.0)),
                        button(
                            ButtonKind::Outlined,
                            texts.get(Text::DesktopSignOut),
                            None,
                            !busy,
                            Some(Act::ConfirmSpotifySignOut),
                            colors,
                        ),
                    ])
                    .gap(12.0)
                    .align_y(Align::Center)
                    .padding_xy(0.0, 8.0)
                    .fill_width(),
                );
                rows.push(
                    Node::row(vec![button(
                        ButtonKind::Outlined,
                        texts.get(Text::DesktopSpotifyPlaylists),
                        None,
                        true,
                        Some(Act::OpenSpotifyPlaylists),
                        colors,
                    )])
                    .edges(0.0, 0.0, 0.0, 8.0),
                );
            }
        }
        _ => rows.push(hint(texts.get(Text::DesktopAccountReading), colors)),
    }

    if let Some(signin) = state.signin.as_ref().filter(|s| s.service == "spotify")
        && let Some(progress) = signin_progress(signin, true, texts, colors)
    {
        rows.push(progress);
    }

    rows
}

fn build_lastfm_section(state: &State) -> Vec<Node<Act>> {
    let texts = &state.texts;
    let colors = &state.colors;
    let form = &state.settings_ui.scrobble;
    let scrobble = state.scrobble.as_ref();

    let mut rows = vec![
        settings_section(texts.get(Text::DesktopLastfm), colors),
        hint(texts.get(Text::DesktopLastfmDescription), colors),
    ];

    if let Some(user) = scrobble.and_then(|s| s.last_fm_user.as_deref()).filter(|u| !u.is_empty()) {
        rows.push(
            Node::row(vec![
                Node::text(TextSpec::new(
                    texts.format(Text::DesktopLastfmConnected, &[&user]),
                    text::BODY_MEDIUM,
                    colors.on_surface,
                ))
                .width(Length::Fill(1.0)),
                button(
                    ButtonKind::Outlined,
                    texts.get(Text::DesktopLastfmDisconnect),
                    None,
                    true,
                    Some(Act::LastFmSignOut),
                    colors,
                ),
            ])
            .gap(12.0)
            .align_y(Align::Center)
            .padding_xy(0.0, 8.0)
            .fill_width(),
        );
        rows.push(switch_setting(
            state,
            "lastfmScrobblingEnable",
            false,
            texts.get(Text::EnableScrobbling),
            None,
        ));
        let scrobbling_on = setting_bool(&state.settings_values, "lastfmScrobblingEnable", false);
        let now_playing = setting_bool(&state.settings_values, "lastfmUseNowPlaying", false);
        rows.push(toggle_row(
            now_playing,
            texts.get(Text::LastfmNowPlaying),
            None,
            state.settings_loaded && scrobbling_on,
            Some(Act::SetSettingBool { key: "lastfmUseNowPlaying".into(), value: !now_playing }),
            colors,
        ));
    } else {
        let configured = scrobble.is_some_and(|s| s.last_fm_keys);
        let has_draft = !form.lastfm_key.trim().is_empty() || !form.lastfm_secret.trim().is_empty();
        let can_save = !form.lastfm_key.trim().is_empty() && !form.lastfm_secret.trim().is_empty();
        let can_connect = configured && !has_draft && !form.lastfm_busy;

        let mut parts = vec![
            setting_field(
                LASTFM_KEY_BOX,
                &form.lastfm_key,
                form.lastfm_rev,
                texts.get(Text::LastfmApiKeyOverride),
                true,
                false,
                colors,
            ),
            setting_field(
                LASTFM_SECRET_BOX,
                &form.lastfm_secret,
                form.lastfm_rev,
                texts.get(Text::LastfmSecretOverride),
                true,
                false,
                colors,
            ),
            Node::row(vec![
                button(
                    ButtonKind::Outlined,
                    texts.get(Text::DesktopLastfmSaveKeys),
                    None,
                    can_save,
                    Some(Act::LastFmSaveKeys),
                    colors,
                ),
                button(
                    ButtonKind::Filled,
                    texts.get(Text::DesktopLastfmConnect),
                    None,
                    can_connect,
                    Some(Act::LastFmConnect),
                    colors,
                ),
            ])
            .gap(8.0),
        ];

        if form.lastfm_waiting {
            parts.push(hint(texts.get(Text::DesktopLastfmConnectHelp), colors));
            parts.push(Node::row(vec![button(
                ButtonKind::Filled,
                texts.get(Text::DesktopLastfmFinish),
                None,
                !form.lastfm_busy,
                Some(Act::LastFmFinish),
                colors,
            )]));
        }

        if let Some(note) = form.lastfm_note {
            parts.push(Node::text(
                TextSpec::new(texts.get(note.text()), text::BODY_SMALL, colors.on_surface).lines(0),
            ));
        }

        rows.push(Node::column(parts).gap(8.0).padding_xy(0.0, 8.0).fill_width());
    }

    rows
}

fn build_listenbrainz_section(state: &State) -> Vec<Node<Act>> {
    let texts = &state.texts;
    let colors = &state.colors;
    let form = &state.settings_ui.scrobble;
    let scrobble = state.scrobble.as_ref();

    let mut rows = vec![
        settings_section(texts.get(Text::DesktopListenbrainz), colors),
        hint(texts.get(Text::DesktopListenbrainzDescription), colors),
    ];

    if let Some(user) = scrobble.and_then(|s| s.listen_brainz_user.as_deref()).filter(|u| !u.is_empty()) {
        rows.push(
            Node::row(vec![
                Node::text(TextSpec::new(
                    texts.format(Text::DesktopListenbrainzConnected, &[&user]),
                    text::BODY_MEDIUM,
                    colors.on_surface,
                ))
                .width(Length::Fill(1.0)),
                button(
                    ButtonKind::Outlined,
                    texts.get(Text::DesktopLastfmDisconnect),
                    None,
                    true,
                    Some(Act::ListenBrainzSignOut),
                    colors,
                ),
            ])
            .gap(12.0)
            .align_y(Align::Center)
            .padding_xy(0.0, 8.0)
            .fill_width(),
        );
        rows.push(switch_setting(
            state,
            "listenbrainz_enabled",
            false,
            texts.get(Text::ListenbrainzScrobbling),
            Some(texts.get(Text::ListenbrainzScrobblingDescription)),
        ));
    } else {
        let can_connect = !form.listenbrainz_token.trim().is_empty() && !form.listenbrainz_busy;
        let mut parts = vec![
            setting_field(
                LISTENBRAINZ_TOKEN_BOX,
                &form.listenbrainz_token,
                form.listenbrainz_rev,
                texts.get(Text::DesktopListenbrainzToken),
                true,
                false,
                colors,
            ),
            Node::row(vec![button(
                ButtonKind::Filled,
                texts.get(Text::DesktopListenbrainzConnect),
                None,
                can_connect,
                Some(Act::ListenBrainzConnect),
                colors,
            )]),
        ];
        if let Some(note) = form.listenbrainz_note {
            parts.push(Node::text(
                TextSpec::new(texts.get(note.text()), text::BODY_SMALL, colors.on_surface).lines(0),
            ));
        }
        rows.push(Node::column(parts).gap(8.0).padding_xy(0.0, 8.0).fill_width());
    }

    rows
}

fn build_scrobble_rules(state: &State) -> Vec<Node<Act>> {
    let texts = &state.texts;
    let colors = &state.colors;
    let ready = state.settings_loaded;

    let saved_pct = setting_f32(&state.settings_values, "scrobbleDelayPercent", 0.50);
    let nearest_pct = PERCENTS
        .iter()
        .copied()
        .min_by(|&a, &b| {
            ((a as f32 / 100.0) - saved_pct).abs().total_cmp(&((b as f32 / 100.0) - saved_pct).abs())
        })
        .unwrap_or(50);
    let pct_chips: Vec<Node<Act>> = PERCENTS
        .iter()
        .map(|&p| {
            let label = format!("{p}%");
            filter_chip(
                label,
                ready && p == nearest_pct,
                None,
                false,
                ready,
                Some(Act::SetSettingFloat { key: "scrobbleDelayPercent".into(), value: p as f32 / 100.0 }),
                colors,
            )
        })
        .collect();

    let saved_min = setting_i32(&state.settings_values, "scrobbleMinSongDuration", 30);
    let min_chips: Vec<Node<Act>> = MIN_SECONDS
        .iter()
        .map(|&s| {
            let label = texts.format(Text::DesktopNSeconds, &[&s]);
            filter_chip(
                label,
                ready && s == saved_min,
                None,
                false,
                ready,
                Some(Act::SetSettingInt { key: "scrobbleMinSongDuration".into(), value: s }),
                colors,
            )
        })
        .collect();

    let saved_delay = setting_i32(&state.settings_values, "scrobbleDelaySeconds", 180);
    let delay_chips: Vec<Node<Act>> = DELAY_SECONDS
        .iter()
        .map(|&s| {
            let label = texts.format(Text::DesktopNSeconds, &[&s]);
            filter_chip(
                label,
                ready && s == saved_delay,
                None,
                false,
                ready,
                Some(Act::SetSettingInt { key: "scrobbleDelaySeconds".into(), value: s }),
                colors,
            )
        })
        .collect();

    vec![
        settings_section(texts.get(Text::Scrobbling), colors),
        chip_row(texts.get(Text::ScrobbleDelayPercent), None, pct_chips, colors),
        chip_row(texts.get(Text::ScrobbleMinTrackDuration), None, min_chips, colors),
        chip_row(texts.get(Text::ScrobbleDelayMinutes), None, delay_chips, colors),
    ]
}
