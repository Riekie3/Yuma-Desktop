// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/settings/NetworkSettings.kt and ui/settings/NetworkForm.kt.

//! Proxy and DNS-over-HTTPS settings. Nothing is sent to the brain until the user presses Apply.
//! Password security rule (Phase 6 trap): a typed password goes to the brain once on Apply and is
//! immediately wiped from Rust memory (and also wiped on leaving the Network page).

use std::collections::BTreeMap;
use std::rc::Rc;

use serde_json::Value;
use yd_ui::controls::{ButtonKind, button, chip_row, filter_chip, hint, settings_section, toggle_row};
use yd_ui::node::{Align, InputSpec, Kind, Length, Node, TextSpec};
use yd_ui::theme::{Colors, text};

use crate::settings::{setting_bool, setting_str};
use crate::shell::{Act, State};
use crate::texts::Text;

pub const DEFAULT_DNS_PROVIDER: &str = "Cloudflare";
pub const CUSTOM_DNS_PROVIDER: &str = "Custom";
pub const DNS_PROVIDERS: [&str; 4] = ["Cloudflare", "Google", "AdGuard", "Quad9"];

pub const PROXY_HOST_BOX: &str = "proxy-host";
pub const PROXY_PORT_BOX: &str = "proxy-port";
pub const PROXY_USER_BOX: &str = "proxy-username";
pub const PROXY_PASS_BOX: &str = "proxy-password";
pub const DNS_CUSTOM_URL_BOX: &str = "dns-url";

/// Non-secret portion of the network form used to detect unsaved edits.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct NetworkValues {
    pub proxy_on: bool,
    pub proxy_type: String,
    pub host: String,
    pub port: String,
    pub username: String,
    pub dns_on: bool,
    pub provider: String,
    pub custom_url: String,
}

impl Default for NetworkValues {
    fn default() -> Self {
        Self {
            proxy_on: false,
            proxy_type: "HTTP".into(),
            host: String::new(),
            port: String::new(),
            username: String::new(),
            dns_on: false,
            provider: DEFAULT_DNS_PROVIDER.into(),
            custom_url: String::new(),
        }
    }
}

impl NetworkValues {
    pub fn from_settings(values: &BTreeMap<String, Value>) -> Self {
        let raw_type = setting_str(values, "proxyType", "HTTP");
        let proxy_type = if raw_type == "SOCKS" { "SOCKS" } else { "HTTP" }.to_owned();
        let port = values.get("proxyPort").and_then(Value::as_i64).map(|p| p.to_string()).unwrap_or_default();
        Self {
            proxy_on: setting_bool(values, "proxyEnabled", false),
            proxy_type,
            host: setting_str(values, "proxyHost", "").to_owned(),
            port,
            username: setting_str(values, "proxyUsername", "").to_owned(),
            dns_on: setting_bool(values, "enableDnsOverHttps", false),
            provider: setting_str(values, "dnsOverHttpsProvider", DEFAULT_DNS_PROVIDER).to_owned(),
            custom_url: setting_str(values, "customDnsUrl", "").to_owned(),
        }
    }
}

/// Network form state; password is kept only while typing and wiped immediately on Apply or leave.
#[derive(Clone, Default)]
pub struct NetworkForm {
    pub loaded: bool,
    pub saved: NetworkValues,
    pub typed: NetworkValues,
    pub revision: u64,
    /// Ephemeral password draft; cleared immediately after sending once to the brain.
    pub password_input: String,
    pub password_edited: bool,
    pub password_rev: u64,
    pub just_saved: bool,
}

/// Never prints the typed password (`NetworkForm.kt::toString`).
impl std::fmt::Debug for NetworkForm {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.debug_struct("NetworkForm")
            .field("proxy_on", &self.typed.proxy_on)
            .field("dns_on", &self.typed.dns_on)
            .field("password_edited", &self.password_edited)
            .finish()
    }
}

impl NetworkForm {
    pub fn sync_from_settings(&mut self, values: &BTreeMap<String, Value>) {
        let fresh = NetworkValues::from_settings(values);
        let dirty = self.is_dirty();
        self.saved = fresh.clone();
        if !self.loaded || !dirty {
            self.typed = fresh;
            self.loaded = true;
            self.revision += 1;
        }
    }

    pub fn is_dirty(&self) -> bool {
        self.loaded && (self.typed != self.saved || self.password_edited)
    }

    pub fn proxy_incomplete(&self) -> bool {
        if !self.typed.proxy_on {
            return false;
        }
        let host_ok = !self.typed.host.trim().is_empty();
        let port_ok = self.typed.port.parse::<u16>().is_ok_and(|p| p >= 1);
        !(host_ok && port_ok)
    }

    pub fn dns_incomplete(&self) -> bool {
        self.typed.dns_on
            && self.typed.provider == CUSTOM_DNS_PROVIDER
            && !yd_win::shell::is_https_url(self.typed.custom_url.trim())
    }

    /// Takes the typed password once (for sending to the brain) and wipes it from Rust memory.
    pub fn take_password(&mut self) -> Option<String> {
        if !self.password_edited {
            return None;
        }
        let pw = std::mem::take(&mut self.password_input);
        self.password_edited = false;
        self.password_rev += 1;
        Some(pw)
    }

    /// Discards any half-typed password when leaving the Network page.
    pub fn wipe_password(&mut self) {
        if !self.password_input.is_empty() || self.password_edited {
            self.password_input.clear();
            self.password_edited = false;
            self.password_rev += 1;
        }
    }
}

/// Builds the Network settings page (`NetworkSettings.kt::NetworkSettings`).
pub fn build_network(state: &State) -> Vec<Node<Act>> {
    let texts = &state.texts;
    let colors = &state.colors;
    let form = &state.settings_ui.network;
    let vals = &form.typed;
    let rev = form.revision;
    let ready = state.settings_loaded;

    let mut rows = vec![
        settings_section(texts.get(Text::DesktopNetwork), colors),
        toggle_row(
            vals.proxy_on,
            texts.get(Text::EnableProxy),
            Some(Rc::from(texts.get(Text::InternetWarningProxy))),
            ready,
            Some(Act::NetworkToggleProxy(!vals.proxy_on)),
            colors,
        ),
    ];

    if vals.proxy_on {
        let type_chips = [("HTTP", "HTTP"), ("SOCKS", "SOCKS5")]
            .into_iter()
            .map(|(val, label)| {
                filter_chip(
                    label,
                    vals.proxy_type == val,
                    None,
                    false,
                    ready,
                    Some(Act::NetworkProxyType(val.to_owned())),
                    colors,
                )
            })
            .collect();
        rows.push(chip_row(texts.get(Text::ProxyType), None, type_chips, colors));

        let host_field =
            input_box(PROXY_HOST_BOX, &vals.host, rev, texts.get(Text::ProxyHost), None, false, colors)
                .width(Length::Fill(1.0));
        let port_field =
            input_box(PROXY_PORT_BOX, &vals.port, rev, texts.get(Text::ProxyPort), None, false, colors)
                .width(Length::Fixed(140.0));
        rows.push(Node::row(vec![host_field, port_field]).gap(12.0).fill_width());

        rows.push(hint(texts.get(Text::ProxyAuth), colors).edges(0.0, 4.0, 0.0, 2.0));

        let user_field = input_box(
            PROXY_USER_BOX,
            &vals.username,
            rev,
            texts.get(Text::ProxyUsername),
            None,
            false,
            colors,
        )
        .width(Length::Fill(1.0));
        let pw_saved = state.settings_secrets_set.get("proxyPassword").copied().unwrap_or(false);
        let pw_placeholder = (pw_saved && !form.password_edited).then_some("••••••");
        let pass_field = input_box(
            PROXY_PASS_BOX,
            &form.password_input,
            form.password_rev,
            texts.get(Text::ProxyPassword),
            pw_placeholder,
            true,
            colors,
        )
        .width(Length::Fill(1.0));
        rows.push(Node::row(vec![user_field, pass_field]).gap(12.0).fill_width());
        rows.push(hint(texts.get(Text::DesktopProxyNote), colors).edges(0.0, 4.0, 0.0, 6.0));
    }

    let dns_desc = if vals.dns_on && vals.proxy_on {
        texts.get(Text::DesktopDnsWithProxy)
    } else {
        texts.get(Text::DnsOverHttpsDesc)
    };
    rows.push(toggle_row(
        vals.dns_on,
        texts.get(Text::DnsOverHttps),
        Some(Rc::from(dns_desc)),
        ready,
        Some(Act::NetworkToggleDns(!vals.dns_on)),
        colors,
    ));

    if vals.dns_on {
        let mut dns_chips: Vec<Node<Act>> = DNS_PROVIDERS
            .iter()
            .map(|&name| {
                filter_chip(
                    name,
                    vals.provider == name,
                    None,
                    false,
                    ready,
                    Some(Act::NetworkDnsProvider(name.to_owned())),
                    colors,
                )
            })
            .collect();
        dns_chips.push(filter_chip(
            texts.get(Text::Custom),
            vals.provider == CUSTOM_DNS_PROVIDER,
            None,
            false,
            ready,
            Some(Act::NetworkDnsProvider(CUSTOM_DNS_PROVIDER.to_owned())),
            colors,
        ));
        rows.push(chip_row(texts.get(Text::DnsProvider), None, dns_chips, colors));

        if vals.provider == CUSTOM_DNS_PROVIDER {
            rows.push(
                input_box(
                    DNS_CUSTOM_URL_BOX,
                    &vals.custom_url,
                    rev,
                    texts.get(Text::DnsCustomUrl),
                    None,
                    false,
                    colors,
                )
                .fill_width(),
            );
        }
    }

    let apply_btn = button(
        ButtonKind::Filled,
        texts.get(Text::DesktopApply),
        None,
        ready && form.is_dirty(),
        Some(Act::NetworkApply),
        colors,
    );
    let problem = if form.proxy_incomplete() {
        Some(Text::DesktopProxyIncomplete)
    } else if form.dns_incomplete() {
        Some(Text::DesktopDnsIncomplete)
    } else {
        None
    };
    let mut apply_row = vec![apply_btn];
    if let Some(err) = problem {
        apply_row.push(Node::text(TextSpec::new(texts.get(err), text::BODY_SMALL, colors.error).lines(0)));
    } else if form.just_saved {
        apply_row.push(Node::text(
            TextSpec::new(texts.get(Text::DesktopNetworkSaved), text::BODY_SMALL, colors.text_secondary)
                .lines(0),
        ));
    }
    rows.push(Node::row(apply_row).gap(16.0).align_y(Align::Center).edges(0.0, 8.0, 0.0, 24.0));

    rows
}

fn input_box(
    key: &'static str,
    value: &str,
    revision: u64,
    label: &str,
    placeholder: Option<&str>,
    secret: bool,
    colors: &Colors,
) -> Node<Act> {
    let mut spec = InputSpec::new(value, colors);
    spec.label = Some(label.into());
    spec.placeholder = placeholder.unwrap_or_default().into();
    spec.revision = revision;
    spec.secret = secret;
    Node::new(Kind::Input(spec)).key(key).named(label).edges(0.0, 6.0, 0.0, 4.0)
}
