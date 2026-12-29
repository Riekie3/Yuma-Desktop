// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/setup/SetupScreen.kt.

//! First-run setup wizard (`onboarding_completed == false`):
//! 0. Welcome & App language (+ unofficial disclaimer)
//! 1. Theme choices (dark mode, pure black, dynamic theme)
//! 2. Optional YouTube Music sign-in

use yd_ui::controls::{ButtonKind, YumaMood, button, yuma_mascot};
use yd_ui::node::{Align, Length, Node, ROUND, TextSpec};
use yd_ui::theme::{Colors, text};

use crate::settings::{account, appearance};
use crate::shell::{Act, State};
use crate::texts::Text;

pub const SETUP_STEPS: usize = 3;

/// Builds the full-window first-run setup screen (`SetupScreen.kt::SetupScreen`).
pub fn build_setup(state: &State) -> Node<Act> {
    let texts = &state.texts;
    let colors = &state.colors;
    let step = state.setup_step.min(SETUP_STEPS - 1);

    let step_rows = match step {
        0 => build_welcome(state),
        1 => build_looks(state),
        _ => build_sign_in(state),
    };

    let body_inner = Node::column(step_rows).max_width(560.0).fill_width();
    let body_wrap = Node::column(vec![body_inner]).align_x(Align::Center).padding(24.0).fill_width();
    let body_scroll = Node::scroll(vec![body_wrap])
        .key(format!("setup-step-{step}"))
        .scroll_bar(colors.on_surface.with_alpha(0.25))
        .fill_width()
        .height(Length::Fill(1.0));

    let left_btn = if step == 0 {
        button(
            ButtonKind::Text,
            texts.get(Text::DesktopSetupSkip),
            None,
            true,
            Some(Act::SetupFinish),
            colors,
        )
    } else {
        button(ButtonKind::Text, texts.get(Text::BackButtonDesc), None, true, Some(Act::SetupBack), colors)
    };
    let last = step == SETUP_STEPS - 1;
    let right_btn = button(
        ButtonKind::Filled,
        texts.get(if last { Text::OnboardingFinish } else { Text::Next }),
        None,
        true,
        Some(if last { Act::SetupFinish } else { Act::SetupNext }),
        colors,
    );

    let footer_row = Node::row(vec![
        Node::row(vec![left_btn, Node::gap_box(0.0, 0.0).width(Length::Fill(1.0))]).width(Length::Fill(1.0)),
        dots(step, colors),
        Node::row(vec![Node::gap_box(0.0, 0.0).width(Length::Fill(1.0)), right_btn]).width(Length::Fill(1.0)),
    ])
    .align_y(Align::Center)
    .padding(24.0)
    .max_width(560.0)
    .fill_width();

    Node::column(vec![body_scroll, footer_row])
        .align_x(Align::Center)
        .background(colors.surface)
        .fill_width()
        .fill_height()
}

fn dots(step: usize, colors: &Colors) -> Node<Act> {
    let items: Vec<Node<Act>> = (0..SETUP_STEPS)
        .map(|i| {
            let fill = if i == step { colors.primary } else { colors.surface_variant };
            Node::stack(vec![]).size(8.0, 8.0).radius(ROUND).background(fill)
        })
        .collect();
    Node::row(items).gap(8.0).align_y(Align::Center)
}

fn header(title: &str, subtitle: &str, colors: &Colors) -> Node<Act> {
    Node::column(vec![
        Node::text(TextSpec::new(title, text::HEADLINE_MEDIUM, colors.on_surface).weight(700).lines(0))
            .align_x(Align::Center),
        Node::text(TextSpec::new(subtitle, text::BODY_MEDIUM, colors.text_secondary).lines(0).centred())
            .align_x(Align::Center),
    ])
    .align_x(Align::Center)
    .gap(8.0)
    .edges(0.0, 0.0, 0.0, 16.0)
    .fill_width()
}

fn build_welcome(state: &State) -> Vec<Node<Act>> {
    let texts = &state.texts;
    let colors = &state.colors;
    vec![
        Node::column(vec![yuma_mascot(YumaMood::Chill, 160.0)]).align_x(Align::Center).fill_width(),
        header(texts.get(Text::OnboardingWelcomeTitle), texts.get(Text::DesktopSetupWelcomeSubtitle), colors),
        appearance::language_setting(state),
        Node::column(vec![Node::text(
            TextSpec::new(texts.get(Text::DesktopUnofficial), text::BODY_SMALL, colors.text_secondary)
                .lines(0)
                .centred(),
        )])
        .align_x(Align::Center)
        .edges(0.0, 16.0, 0.0, 0.0)
        .fill_width(),
    ]
}

fn build_looks(state: &State) -> Vec<Node<Act>> {
    let texts = &state.texts;
    let colors = &state.colors;
    let mut rows = vec![header(
        texts.get(Text::OnboardingCustomizationTitle),
        texts.get(Text::DesktopSetupThemeSubtitle),
        colors,
    )];
    rows.extend(appearance::theme_choices(state));
    rows
}

fn build_sign_in(state: &State) -> Vec<Node<Act>> {
    let texts = &state.texts;
    let colors = &state.colors;
    let mut rows = vec![header(
        texts.get(Text::DesktopSetupSignInTitle),
        texts.get(Text::DesktopSetupSignInSubtitle),
        colors,
    )];
    rows.extend(account::build_account_section(state));
    rows
}
