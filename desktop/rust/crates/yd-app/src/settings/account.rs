// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/settings/{AccountSettings,SyncSettings,TokenSettings}.kt.

//! YouTube Music accounts, library sync, paste-cookie sign-in and PO Token settings.
//! The JCEF browser download question of 1.5.0 is gone because Rust uses Windows WebView2
//! (browser sign-in itself is wired in R7.1).

use std::rc::Rc;

use yd_bridge::services::{AccountRow, SignInValue, SyncValue};
use yd_ui::controls::{ButtonKind, button, hint, linear_progress, settings_section, toggle_row};
use yd_ui::node::{Align, CoverSpec, Kind, Length, Node, ROUND, TextSpec};
use yd_ui::theme::{Colors, text};

use crate::settings::rows::switch_setting;
use crate::shell::{Act, State};
use crate::texts::{Text, Texts};

/// Circular account avatar (`AccountSettings.kt::Avatar`, reused by Spotify in R6.5).
pub fn avatar(url: Option<&str>, size: f32, colors: &Colors) -> Node<Act> {
    match url.filter(|u| !u.trim().is_empty()) {
        Some(url) => Node::new(Kind::Cover(CoverSpec {
            url: Some(Rc::from(url)),
            background: colors.surface_variant,
            icon: colors.text_secondary,
        }))
        .cover_border(false)
        .size(size, size)
        .radius(ROUND)
        .clip(),
        None => Node::stack(vec![]).size(size, size).radius(ROUND).background(colors.surface_variant),
    }
}

/// Builds the Account + Sync + PO Token settings page (`AccountSettings.kt` + `SyncSettings.kt` +
/// `TokenSettings.kt`).
pub fn build_accounts_page(state: &State) -> Vec<Node<Act>> {
    let mut rows = build_account_section(state);
    rows.extend(build_token_section(state));
    rows
}

pub fn build_account_section(state: &State) -> Vec<Node<Act>> {
    let texts = &state.texts;
    let colors = &state.colors;
    let busy = signin_busy(state.signin.as_ref());

    let mut rows = vec![settings_section(texts.get(Text::Account), colors)];
    let accounts_state = state.accounts.as_ref().map(|a| a.state.as_str()).unwrap_or("unknown");
    let all_accounts: &[AccountRow] = state.accounts.as_ref().map(|a| a.accounts.as_slice()).unwrap_or(&[]);
    let active_id = state.accounts.as_ref().and_then(|a| a.id.as_deref());
    let active = all_accounts.iter().find(|a| a.active || Some(a.id.as_str()) == active_id);

    match accounts_state {
        "signed_out" => rows.push(hint(texts.get(Text::DesktopAccountDescription), colors)),
        "signed_in" => {
            if let Some(current) = active {
                rows.push(signed_in_row(current, texts, colors));
                rows.extend(sync_section(current, state.sync.as_ref(), texts, colors));
            }
        }
        _ => rows.push(hint(texts.get(Text::DesktopAccountReading), colors)),
    }

    let others: Vec<&AccountRow> = all_accounts.iter().filter(|a| !a.active).collect();
    if !others.is_empty() {
        rows.push(
            Node::text(TextSpec::new(texts.get(Text::SavedAccounts), text::TITLE_SMALL, colors.on_surface))
                .edges(0.0, 8.0, 0.0, 4.0),
        );
        for other in others {
            rows.push(saved_account_row(other, !busy, texts, colors));
        }
    }

    if accounts_state != "unknown" {
        let signed_in = accounts_state == "signed_in";
        let primary_btn = if signed_in {
            button(
                ButtonKind::Outlined,
                texts.get(Text::AddAnotherAccount),
                None,
                !busy,
                Some(Act::BrowserSignIn("youtube".into())),
                colors,
            )
        } else {
            button(
                ButtonKind::Filled,
                texts.get(Text::DesktopSignIn),
                None,
                !busy,
                Some(Act::BrowserSignIn("youtube".into())),
                colors,
            )
        };
        let paste_btn = button(
            ButtonKind::Text,
            texts.get(Text::DesktopPasteCookie),
            None,
            !busy,
            Some(Act::OpenPasteCookie { service: "youtube".into() }),
            colors,
        );
        rows.push(Node::row(vec![primary_btn, paste_btn]).gap(8.0).edges(0.0, 8.0, 0.0, 8.0));
    }

    if let Some(signin) = state.signin.as_ref().filter(|s| s.service == "youtube")
        && let Some(progress) = signin_progress(signin, false, texts, colors)
    {
        rows.push(progress);
    }

    rows
}

/// The line under an account's name: how it was signed in.
pub(super) fn signed_in_how(browser: bool) -> Text {
    if browser { Text::DesktopSignedInBrowser } else { Text::DesktopSignedInCookie }
}

fn signed_in_row(account: &AccountRow, texts: &Texts, colors: &Colors) -> Node<Act> {
    let mut info =
        vec![Node::text(TextSpec::new(account.name.as_str(), text::BODY_LARGE, colors.on_surface))];
    if let Some(detail) = account_detail(account) {
        info.push(Node::text(TextSpec::new(detail, text::BODY_SMALL, colors.text_secondary)));
    }
    info.push(Node::text(TextSpec::new(
        texts.get(signed_in_how(account.browser)),
        text::BODY_SMALL,
        colors.text_secondary,
    )));
    Node::row(vec![
        avatar(account.picture.as_deref(), 48.0, colors),
        Node::column(info).gap(2.0).width(Length::Fill(1.0)),
        button(
            ButtonKind::Outlined,
            texts.get(Text::DesktopSignOut),
            None,
            true,
            Some(Act::ConfirmSignOut),
            colors,
        ),
    ])
    .gap(12.0)
    .align_y(Align::Center)
    .padding_xy(0.0, 8.0)
    .fill_width()
}

fn saved_account_row(account: &AccountRow, enabled: bool, texts: &Texts, colors: &Colors) -> Node<Act> {
    let mut info =
        vec![Node::text(TextSpec::new(account.name.as_str(), text::BODY_MEDIUM, colors.on_surface))];
    if let Some(detail) = account_detail(account) {
        info.push(Node::text(TextSpec::new(detail, text::BODY_SMALL, colors.text_secondary)));
    }
    Node::row(vec![
        avatar(account.picture.as_deref(), 36.0, colors),
        Node::column(info).gap(2.0).width(Length::Fill(1.0)),
        button(
            ButtonKind::Outlined,
            texts.get(Text::DesktopSwitchAccount),
            None,
            enabled,
            Some(Act::SwitchAccount(account.id.clone())),
            colors,
        ),
        button(
            ButtonKind::Text,
            texts.get(Text::RemoveAccount),
            None,
            enabled,
            Some(Act::ConfirmRemoveAccount { id: account.id.clone(), name: account.name.clone() }),
            colors,
        ),
    ])
    .gap(12.0)
    .align_y(Align::Center)
    .padding_xy(0.0, 4.0)
    .fill_width()
}

fn account_detail(account: &AccountRow) -> Option<String> {
    let parts: Vec<&str> = [account.email.as_deref(), account.handle.as_deref()]
        .into_iter()
        .flatten()
        .filter(|s| !s.is_empty())
        .collect();
    (!parts.is_empty()).then(|| parts.join("  ·  "))
}

fn sync_section(
    account: &AccountRow,
    sync: Option<&SyncValue>,
    texts: &Texts,
    colors: &Colors,
) -> Vec<Node<Act>> {
    let running = sync.is_some_and(|s| s.state == "running");
    let mut rows = vec![
        toggle_row(
            account.sync,
            texts.get(Text::YtSync),
            Some(Rc::from(texts.get(Text::DesktopSyncDescription))),
            true,
            Some(Act::SyncEnabled { id: account.id.clone(), enabled: !account.sync }),
            colors,
        ),
        Node::row(vec![
            button(
                ButtonKind::Outlined,
                texts.get(Text::DesktopSyncNow),
                None,
                account.sync && !running,
                Some(Act::SyncNow),
                colors,
            ),
            button(
                ButtonKind::Text,
                texts.get(Text::DesktopChoosePlaylists),
                None,
                account.sync,
                Some(Act::OpenChooseSyncPlaylists {
                    account_id: account.id.clone(),
                    chosen: account.playlists.clone(),
                }),
                colors,
            ),
        ])
        .gap(8.0)
        .edges(0.0, 8.0, 0.0, 8.0),
    ];

    if account.sync
        && let Some(sync) = sync
    {
        match sync.state.as_str() {
            "running" => {
                let text = match sync.part.as_deref().and_then(sync_part_label) {
                    Some(part) => {
                        let name = texts.get(part);
                        texts.format(Text::DesktopSyncRunning, &[&name])
                    }
                    None => texts.get(Text::DesktopSyncStarting).to_owned(),
                };
                rows.push(
                    Node::column(vec![
                        Node::text(TextSpec::new(text, text::BODY_MEDIUM, colors.on_surface)),
                        linear_progress(None, colors),
                    ])
                    .gap(6.0)
                    .fill_width(),
                );
            }
            "done" => {
                let summary = format_sync_summary(sync, texts);
                rows.push(hint(summary, colors).edges(0.0, 2.0, 0.0, 4.0));
            }
            "failed" => {
                rows.push(hint(texts.get(Text::DesktopSyncFailed), colors).edges(0.0, 2.0, 0.0, 4.0));
            }
            _ => {}
        }
    }
    rows
}

fn format_sync_summary(sync: &SyncValue, texts: &Texts) -> String {
    if sync.failed.len() >= 5 {
        return texts.get(Text::DesktopSyncFailed).to_owned();
    }
    let count = |upper: &str, lower: &str| {
        sync.counts.get(upper).or_else(|| sync.counts.get(lower)).copied().unwrap_or(0)
    };
    let (liked, library, albums, artists, playlists) = (
        count("LIKED_SONGS", "liked_songs"),
        count("LIBRARY_SONGS", "library_songs"),
        count("ALBUMS", "albums"),
        count("ARTISTS", "artists"),
        count("PLAYLISTS", "playlists"),
    );
    let mut lines =
        vec![texts.format(Text::DesktopSyncDone, &[&liked, &library, &albums, &artists, &playlists])];
    if !sync.failed.is_empty() {
        let names: Vec<&str> =
            sync.failed.iter().filter_map(|p| sync_part_label(p).map(|t| texts.get(t))).collect();
        if !names.is_empty() {
            let joined = names.join(", ");
            lines.push(texts.format(Text::DesktopSyncPartsFailed, &[&joined]));
        }
    }
    if sync.skipped > 0 {
        lines.push(texts.format(Text::DesktopSyncSkipped, &[&sync.skipped]));
    }
    lines.join("\n")
}

fn sync_part_label(part: &str) -> Option<Text> {
    match part {
        "liked_songs" | "LIKED_SONGS" => Some(Text::DesktopSyncPartLiked),
        "library_songs" | "LIBRARY_SONGS" => Some(Text::DesktopSyncPartLibrary),
        "albums" | "ALBUMS" => Some(Text::DesktopSyncPartAlbums),
        "artists" | "ARTISTS" => Some(Text::DesktopSyncPartArtists),
        "playlists" | "PLAYLISTS" => Some(Text::DesktopSyncPartPlaylists),
        _ => None,
    }
}

/// Builds the PO Token switches (`TokenSettings.kt::TokenSettings`).
pub fn build_token_section(state: &State) -> Vec<Node<Act>> {
    let texts = &state.texts;
    let colors = &state.colors;
    vec![
        settings_section(texts.get(Text::PoTokenGeneration), colors),
        hint(texts.get(Text::DesktopPoTokenNeedsBrowser), colors),
        switch_setting(
            state,
            "webClientPoTokenEnabled",
            false,
            texts.get(Text::WebClientPoToken),
            Some(texts.get(Text::DesktopWebClientPoTokenDescription)),
        ),
        switch_setting(
            state,
            "useVisitorData",
            false,
            texts.get(Text::UseVisitorData),
            Some(texts.get(Text::DesktopUseVisitorDataDescription)),
        ),
    ]
}

/// True while a sign-in flow is currently in progress.
pub fn signin_busy(signin: Option<&SignInValue>) -> bool {
    signin.is_some_and(|s| matches!(s.state.as_str(), "preparing" | "in_browser" | "checking"))
}

/// Sign-in progress bar and cancel button (`AccountSettings.kt::Progress`, reused by Spotify).
pub fn signin_progress(
    signin: &SignInValue,
    spotify: bool,
    texts: &Texts,
    colors: &Colors,
) -> Option<Node<Act>> {
    let label = match signin.state.as_str() {
        "preparing" => texts.get(Text::DesktopPreparingBrowser),
        "in_browser" => {
            texts.get(if spotify { Text::DesktopSpotifyInBrowser } else { Text::DesktopInBrowser })
        }
        "checking" => {
            texts.get(if spotify { Text::DesktopSpotifyChecking } else { Text::DesktopCheckingAccount })
        }
        _ => return None,
    };
    let mut parts = vec![Node::text(TextSpec::new(label, text::BODY_MEDIUM, colors.on_surface))];
    if signin.state != "in_browser" {
        parts.push(linear_progress(None, colors));
    }
    if signin.state != "checking" {
        parts.push(button(
            ButtonKind::Text,
            texts.get(Text::Cancel),
            None,
            true,
            Some(Act::SignInCancel),
            colors,
        ));
    }
    Some(Node::column(parts).gap(6.0).padding_xy(0.0, 8.0).fill_width())
}

/// Maps a brain sign-in problem code to its localized message (`AccountSettings.kt::problemText`).
pub fn signin_problem_text(problem: &str, spotify: bool) -> Text {
    if spotify {
        match problem {
            "no_login_cookie" | "NO_LOGIN_COOKIE" => return Text::DesktopSpotifyNoCookie,
            "refused" | "REFUSED" => return Text::DesktopSpotifyRefused,
            "network" | "NETWORK" => return Text::DesktopSpotifyNetwork,
            _ => {}
        }
    }
    match problem {
        "no_space" | "NO_SPACE" => Text::DesktopSignInNoSpace,
        "download_failed" | "DOWNLOAD_FAILED" => Text::DesktopSignInDownloadFailed,
        "bad_download" | "BAD_DOWNLOAD" => Text::DesktopSignInBadDownload,
        "browser_failed" | "BROWSER_FAILED" => Text::DesktopSignInBrowserFailed,
        "restart_needed" | "RESTART_NEEDED" => Text::DesktopSignInRestart,
        "no_login_cookie" | "NO_LOGIN_COOKIE" => Text::DesktopSignInNoCookie,
        "no_account_id" | "NO_ACCOUNT_ID" => Text::DesktopSignInNoAccount,
        "refused" | "REFUSED" => Text::DesktopSignInRefused,
        "network" | "NETWORK" => Text::DesktopSignInNetwork,
        "save_failed" | "SAVE_FAILED" => Text::DesktopSignInSaveFailed,
        _ => Text::DesktopSignInFailed,
    }
}
