// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/news/{NewsScreens,Markdown}.kt.

//! Developer announcements list with client-side search, article reader, and a small safe
//! Markdown renderer (text only, never HTML; only `https://` links open in the user's browser).

use std::rc::Rc;

use yd_bridge::messages::NewsItemValue;
use yd_ui::controls::{
    ButtonKind, YumaMood, button, circular_progress, cover_box_with_icon, yuma_empty_state,
};
use yd_ui::icons::IconId;
use yd_ui::node::{Align, InputSpec, Kind, Length, Node, Role, Span, TextSpec};
use yd_ui::theme::{Color, Colors, TextStyle, text};
use yd_win::shell::is_https_url;

use crate::shell::{Act, Page, State};
use crate::texts::{Text, Texts};

/// Key of the News search text box (`NewsScreens.kt`).
pub const NEWS_SEARCH_BOX: &str = "news-search";
const READING_WIDTH: f32 = 760.0;

/// One block of Markdown text (`Markdown.kt::MarkdownBlock`).
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum MarkdownBlock {
    Heading { level: u8, text: String },
    ListItem { mark: String, text: String },
    Paragraph(String),
    Picture { url: String, description: String },
    Code(String),
    Rule,
}

/// One inline span inside a Markdown block (`Markdown.kt::inlineMarkdown`).
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum InlineSpan {
    Plain(String),
    Bold(String),
    Italic(String),
    Code(String),
    Link { label: String, url: String },
}

/// Filters announcements whose title or author contains `query` (case-insensitive).
pub fn search_news<'a>(items: &'a [NewsItemValue], query: &str) -> Vec<&'a NewsItemValue> {
    let wanted = query.trim().to_lowercase();
    if wanted.is_empty() {
        return items.iter().collect();
    }
    items
        .iter()
        .filter(|item| {
            item.title.to_lowercase().contains(&wanted) || item.author.to_lowercase().contains(&wanted)
        })
        .collect()
}

/// Formats a Unix timestamp (seconds) as a medium date (`"21 Sept 2026"` style).
pub fn format_news_date(seconds: i64) -> String {
    const MONTHS: [&str; 12] =
        ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sept", "Oct", "Nov", "Dec"];
    let days = seconds.div_euclid(86_400);
    // Civil date from days since 1970-01-01 (Howard Hinnant's algorithm).
    let z = days + 719_468;
    let era = if z >= 0 { z } else { z - 146_096 } / 146_097;
    let doe = (z - era * 146_097) as u64;
    let yoe = (doe - doe / 1460 + doe / 36_524 - doe / 146_096) / 365;
    let y = yoe as i64 + era * 400;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = doy - (153 * mp + 2) / 5 + 1;
    let m = if mp < 10 { mp + 3 } else { mp - 9 };
    let y = if m <= 2 { y + 1 } else { y };
    let month = MONTHS.get((m as usize).saturating_sub(1)).copied().unwrap_or("Jan");
    format!("{d} {month} {y}")
}

/// Splits Markdown text into blocks (`Markdown.kt::markdownBlocks`). HTML is kept as literal text.
pub fn markdown_blocks(markdown: &str) -> Vec<MarkdownBlock> {
    let mut blocks = Vec::new();
    let mut paragraph = String::new();
    let mut code: Option<String> = None;

    let flush_para = |paragraph: &mut String, blocks: &mut Vec<MarkdownBlock>| {
        if !paragraph.is_empty() {
            blocks.push(MarkdownBlock::Paragraph(std::mem::take(paragraph)));
        }
    };

    for raw in markdown.lines() {
        let line = raw.trim_end_matches(['\r', ' ', '\t']);
        if line.trim_start().starts_with("```") {
            if let Some(open) = code.take() {
                blocks.push(MarkdownBlock::Code(open.trim_end_matches('\n').to_owned()));
            } else {
                flush_para(&mut paragraph, &mut blocks);
                code = Some(String::new());
            }
            continue;
        }
        if let Some(open) = &mut code {
            open.push_str(line);
            open.push('\n');
            continue;
        }
        if line.trim().is_empty() {
            flush_para(&mut paragraph, &mut blocks);
            continue;
        }
        if let Some(special) = parse_special_line(line) {
            flush_para(&mut paragraph, &mut blocks);
            blocks.push(special);
        } else {
            if !paragraph.is_empty() {
                paragraph.push(' ');
            }
            paragraph.push_str(line.trim());
        }
    }
    if let Some(open) = code {
        blocks.push(MarkdownBlock::Code(open.trim_end_matches('\n').to_owned()));
    }
    flush_para(&mut paragraph, &mut blocks);
    blocks
}

fn parse_special_line(line: &str) -> Option<MarkdownBlock> {
    let trimmed = line.trim();
    if is_rule(trimmed) {
        return Some(MarkdownBlock::Rule);
    }
    // Heading: 1..=6 '#' followed by whitespace.
    let hashes = line.bytes().take_while(|&b| b == b'#').count();
    if (1..=6).contains(&hashes) && line.as_bytes().get(hashes).is_some_and(u8::is_ascii_whitespace) {
        let text = line[hashes..].trim_start().to_owned();
        return Some(MarkdownBlock::Heading { level: hashes as u8, text });
    }
    // Picture: ![alt](url)
    if let Some(rest) = trimmed.strip_prefix("![")
        && let Some((alt, after)) = rest.split_once("](")
        && let Some(url) = after.strip_suffix(')')
    {
        let url = url.trim();
        if is_https_url(url) {
            return Some(MarkdownBlock::Picture { url: url.to_owned(), description: alt.to_owned() });
        }
    }
    // Bullet: - / * / + followed by space.
    let lead = line.trim_start();
    if let Some(first) = lead.as_bytes().first().copied()
        && matches!(first, b'-' | b'*' | b'+')
        && lead.as_bytes().get(1).is_some_and(u8::is_ascii_whitespace)
    {
        return Some(MarkdownBlock::ListItem { mark: "•".into(), text: lead[1..].trim_start().to_owned() });
    }
    // Numbered: 1..=3 digits followed by '.' or ')' and space.
    let digits = lead.bytes().take_while(u8::is_ascii_digit).count();
    if (1..=3).contains(&digits)
        && matches!(lead.as_bytes().get(digits), Some(b'.' | b')'))
        && lead.as_bytes().get(digits + 1).is_some_and(u8::is_ascii_whitespace)
    {
        let num = &lead[..digits];
        let text = lead[digits + 1..].trim_start().to_owned();
        return Some(MarkdownBlock::ListItem { mark: format!("{num}."), text });
    }
    None
}

fn is_rule(trimmed: &str) -> bool {
    let Some(first) = trimmed.bytes().next().filter(|b| matches!(b, b'-' | b'*' | b'_')) else {
        return false;
    };
    let mut count = 0usize;
    for b in trimmed.bytes() {
        if b == first {
            count += 1;
        } else if !b.is_ascii_whitespace() {
            return false;
        }
    }
    count >= 3
}

/// Parses inline Markdown spans (links, bold, italic, code, bare `https://` URLs).
/// Only `https://` links become [`InlineSpan::Link`] (R4.12 trap); non-HTTPS links degrade to
/// plain label text.
pub fn inline_spans(input: &str) -> Vec<InlineSpan> {
    let mut out = Vec::new();
    let mut plain = String::new();
    let bytes = input.as_bytes();
    let mut i = 0;

    let flush = |plain: &mut String, out: &mut Vec<InlineSpan>| {
        if !plain.is_empty() {
            out.push(InlineSpan::Plain(std::mem::take(plain)));
        }
    };

    while i < bytes.len() {
        let rest = &input[i..];
        // [label](url)
        if rest.starts_with('[')
            && let Some((label, url, consumed)) = parse_md_link(rest)
        {
            flush(&mut plain, &mut out);
            if is_https_url(url) {
                out.push(InlineSpan::Link { label: label.to_owned(), url: url.to_owned() });
            } else {
                out.push(InlineSpan::Plain(label.to_owned()));
            }
            i += consumed;
            continue;
        }
        // **bold** or __bold__
        if (rest.starts_with("**") || rest.starts_with("__"))
            && let delim = &rest[..2]
            && let Some(end) = rest[2..].find(delim)
            && end > 0
        {
            flush(&mut plain, &mut out);
            out.push(InlineSpan::Bold(rest[2..2 + end].to_owned()));
            i += 2 + end + 2;
            continue;
        }
        // `code`
        if rest.starts_with('`')
            && let Some(end) = rest[1..].find('`')
            && end > 0
        {
            flush(&mut plain, &mut out);
            out.push(InlineSpan::Code(rest[1..1 + end].to_owned()));
            i += 1 + end + 1;
            continue;
        }
        // *italic* or _italic_ (not surrounded by word chars)
        if let Some(delim) = rest.as_bytes().first().copied().filter(|&b| b == b'*' || b == b'_') {
            let prev_word = i > 0 && (bytes[i - 1].is_ascii_alphanumeric() || bytes[i - 1] == b'_');
            if !prev_word
                && let Some(end) = rest[1..].find(delim as char)
                && end > 0
            {
                let inner = &rest[1..1 + end];
                let after = 1 + end + 1;
                let next_word =
                    rest.as_bytes().get(after).is_some_and(|&b| b.is_ascii_alphanumeric() || b == b'_');
                if !next_word
                    && !inner.starts_with(char::is_whitespace)
                    && !inner.ends_with(char::is_whitespace)
                {
                    flush(&mut plain, &mut out);
                    out.push(InlineSpan::Italic(inner.to_owned()));
                    i += after;
                    continue;
                }
            }
        }
        // Bare https://... URL
        if rest.len() > 8 && rest.get(..8).is_some_and(|p| p.eq_ignore_ascii_case("https://")) {
            let mut end = rest
                .find(|c: char| c.is_whitespace() || matches!(c, '<' | '>' | '(' | ')'))
                .unwrap_or(rest.len());
            while end > 8 && matches!(rest.as_bytes()[end - 1], b'.' | b',' | b';' | b':' | b'!' | b'?') {
                end -= 1;
            }
            let url = &rest[..end];
            if is_https_url(url) {
                flush(&mut plain, &mut out);
                out.push(InlineSpan::Link { label: url.to_owned(), url: url.to_owned() });
                i += end;
                continue;
            }
        }
        let ch = rest.chars().next().unwrap_or(' ');
        plain.push(ch);
        i += ch.len_utf8();
    }
    flush(&mut plain, &mut out);
    out
}

fn parse_md_link(rest: &str) -> Option<(&str, &str, usize)> {
    let close_bracket = rest.find(']')?;
    let label = &rest[1..close_bracket];
    if label.is_empty() || !rest[close_bracket + 1..].starts_with('(') {
        return None;
    }
    let after_open = close_bracket + 2;
    let close_paren = rest[after_open..].find(')')?;
    let url = rest[after_open..after_open + close_paren].trim();
    if url.is_empty() || url.contains(char::is_whitespace) {
        return None;
    }
    Some((label, url, after_open + close_paren + 1))
}

/// Builds the News announcements list page (`NewsScreens.kt::NewsScreen`).
pub fn build_news(state: &State, page_width: f32) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let inner_w = (page_width - 32.0).clamp(320.0, READING_WIDTH);

    let Some(feed) = &state.news else {
        return centered_loading(colors);
    };
    if feed.loading && feed.value.is_none() {
        return centered_loading(colors);
    }
    if feed.failed && feed.value.is_none() {
        return news_failed("news", texts, colors);
    }
    let Some(val) = &feed.value else {
        return centered_loading(colors);
    };
    if val.items.is_empty() {
        return yuma_empty_state(
            texts.get(Text::NewsEmptyTitle),
            YumaMood::Chill,
            Some(Rc::from(texts.get(Text::NewsEmptyDesc))),
            None,
            colors,
        )
        .fill_width()
        .fill_height();
    }

    let mut spec = InputSpec::new(state.news_query.as_str(), colors);
    spec.placeholder = Rc::from(texts.get(Text::NewsSearchPlaceholder));
    let search_box = Node::new(Kind::Input(spec))
        .key(NEWS_SEARCH_BOX)
        .width(Length::Fixed(inner_w))
        .named(texts.get(Text::NewsSearchPlaceholder));

    let shown = search_news(&val.items, &state.news_query);
    if shown.is_empty() {
        return Node::column(vec![
            Node::stack(vec![search_box]).align_x(Align::Center).fill_width().padding_xy(16.0, 0.0),
            yuma_empty_state(
                texts.get(Text::NewsNoResultsTitle),
                YumaMood::Chill,
                Some(Rc::from(texts.get(Text::NewsNoResultsDesc))),
                None,
                colors,
            )
            .fill_width()
            .height(Length::Fill(1.0)),
        ])
        .fill_width()
        .fill_height();
    }

    let mut cards: Vec<Node<Act>> = Vec::with_capacity(shown.len() + 1);
    for item in shown {
        cards.push(news_card(item, inner_w, texts, colors));
    }
    cards.push(Node::gap_box(0.0, 16.0));

    let list = Node::scroll(cards)
        .key("page-list")
        .gap(12.0)
        .align_x(Align::Center)
        .padding(16.0)
        .scroll_bar(colors.on_surface.with_alpha(0.25))
        .fill_width()
        .height(Length::Fill(1.0));

    Node::column(vec![
        Node::stack(vec![search_box]).align_x(Align::Center).fill_width().padding_xy(16.0, 0.0),
        list,
    ])
    .fill_width()
    .fill_height()
}

fn news_card(item: &NewsItemValue, width: f32, texts: &Texts, colors: &Colors) -> Node<Act> {
    let mut parts = Vec::new();
    if let Some(url) = item.pictures.iter().find(|u| is_https_url(u)) {
        parts.push(cover_box_with_icon(Some(Rc::from(url.as_str())), 104.0, 10.0, IconId::Newspaper, colors));
    }

    let mut col = Vec::new();
    if item.important {
        let badge = Node::stack(vec![Node::text(
            TextSpec::new(texts.get(Text::NewsImportantBadge), text::LABEL_SMALL, colors.on_primary)
                .weight(700),
        )])
        .padding_xy(8.0, 2.0)
        .radius(6.0)
        .background(colors.primary);
        col.push(Node::row(vec![badge]));
    }
    col.push(
        Node::text(TextSpec::new(item.title.as_str(), text::TITLE_MEDIUM, colors.on_surface).lines(2))
            .fill_width(),
    );
    if !item.description.trim().is_empty() {
        col.push(
            Node::text(
                TextSpec::new(item.description.as_str(), text::BODY_MEDIUM, colors.on_surface_variant)
                    .lines(3),
            )
            .fill_width(),
        );
    }
    col.push(byline_node(item, texts, colors));

    parts.push(Node::column(col).gap(4.0).width(Length::Fill(1.0)));

    Node::row(parts)
        .gap(12.0)
        .padding(12.0)
        .width(Length::Fixed(width))
        .radius(16.0)
        .background(colors.surface_container_high)
        .hover(colors.on_surface.with_alpha(0.06))
        .clip()
        .named(item.title.as_str())
        .role(Role::ListItem)
        .on_click(Act::Go(Page::NewsArticle { id: item.id.clone(), title: item.title.clone() }))
        .press_scale(1.0)
}

fn byline_node(item: &NewsItemValue, texts: &Texts, colors: &Colors) -> Node<Act> {
    let date = format_news_date(item.timestamp);
    let line = texts.format(Text::NewsAuthorOnDate, &[&item.author, &date]);
    Node::text(TextSpec::new(line, text::LABEL_MEDIUM, colors.on_surface_variant)).fill_width()
}

/// Builds a full News announcement article with Markdown rendering (`NewsScreens.kt::NewsArticleScreen`).
pub fn build_news_article(id: &str, state: &State, page_width: f32) -> Node<Act> {
    let colors = &state.colors;
    let texts = &state.texts;
    let inner_w = (page_width - 48.0).clamp(320.0, READING_WIDTH);

    let Some(article) = &state.news_article else {
        return centered_loading(colors);
    };
    if article.loading && article.value.is_none() {
        return centered_loading(colors);
    }
    if article.failed && article.value.is_none() {
        return news_failed(&format!("article:{id}"), texts, colors);
    }
    let Some(val) = &article.value else {
        return centered_loading(colors);
    };

    let item = state
        .news
        .as_ref()
        .and_then(|f| f.value.as_ref())
        .and_then(|v| v.items.iter().find(|it| it.id == id));

    let mut rows = Vec::new();
    if let Some(item) = item {
        rows.push(Node::stack(vec![byline_node(item, texts, colors)]).width(Length::Fixed(inner_w)));
        for url in item.pictures.iter().filter(|u| is_https_url(u)) {
            rows.push(
                cover_box_with_icon(Some(Rc::from(url.as_str())), 320.0, 16.0, IconId::Newspaper, colors)
                    .width(Length::Fixed(inner_w))
                    .height(Length::Fixed(320.0)),
            );
        }
    }
    rows.push(markdown_view(&val.text, inner_w, colors));
    rows.push(Node::gap_box(0.0, 32.0));

    Node::scroll(rows)
        .key("page-list")
        .gap(16.0)
        .align_x(Align::Center)
        .padding_xy(24.0, 0.0)
        .scroll_bar(colors.on_surface.with_alpha(0.25))
        .fill_width()
}

fn markdown_view(markdown: &str, width: f32, colors: &Colors) -> Node<Act> {
    let blocks = markdown_blocks(markdown);
    let mut children = Vec::with_capacity(blocks.len());
    for block in blocks {
        match block {
            MarkdownBlock::Heading { level, text: heading } => {
                let style = match level {
                    1 => text::HEADLINE_SMALL,
                    2 => text::TITLE_LARGE,
                    _ => text::TITLE_MEDIUM,
                };
                children.push(inline_block(&heading, style, colors.on_surface, colors));
            }
            MarkdownBlock::ListItem { mark, text: body } => {
                children.push(
                    Node::row(vec![
                        Node::text(TextSpec::new(mark, text::BODY_LARGE, colors.on_surface_variant))
                            .width(Length::Fixed(24.0)),
                        inline_block(&body, text::BODY_LARGE, colors.on_surface_variant, colors)
                            .width(Length::Fill(1.0)),
                    ])
                    .edges(8.0, 0.0, 0.0, 0.0)
                    .fill_width(),
                );
            }
            MarkdownBlock::Paragraph(body) => {
                children.push(inline_block(&body, text::BODY_LARGE, colors.on_surface_variant, colors));
            }
            MarkdownBlock::Picture { url, .. } => {
                if is_https_url(&url) {
                    children.push(
                        cover_box_with_icon(
                            Some(Rc::from(url.as_str())),
                            360.0,
                            12.0,
                            IconId::Newspaper,
                            colors,
                        )
                        .width(Length::Fixed(width))
                        .height(Length::Fixed(360.0)),
                    );
                }
            }
            MarkdownBlock::Code(code) => {
                children.push(
                    Node::stack(vec![
                        Node::text(TextSpec::new(code, text::BODY_MEDIUM, colors.on_surface).lines(0))
                            .fill_width(),
                    ])
                    .padding(12.0)
                    .radius(8.0)
                    .background(colors.surface_container_high)
                    .fill_width(),
                );
            }
            MarkdownBlock::Rule => {
                children.push(
                    Node::stack(vec![])
                        .fill_width()
                        .height(Length::Fixed(1.0))
                        .background(colors.outline_variant),
                );
            }
        }
    }
    Node::column(children).gap(10.0).width(Length::Fixed(width))
}

fn inline_block(text_src: &str, style: TextStyle, color: Color, colors: &Colors) -> Node<Act> {
    let spans = inline_spans(text_src);
    let has_link = spans.iter().any(|s| matches!(s, InlineSpan::Link { .. }));
    if !has_link {
        let mut full = String::with_capacity(text_src.len());
        let mut rich = Vec::new();
        for span in spans {
            let start = full.len();
            match span {
                InlineSpan::Plain(s) => full.push_str(&s),
                InlineSpan::Bold(s) => {
                    full.push_str(&s);
                    rich.push(Span {
                        start,
                        end: full.len(),
                        color: Some(colors.on_surface),
                        weight: Some(700),
                    });
                }
                InlineSpan::Italic(s) => {
                    full.push_str(&s);
                    rich.push(Span { start, end: full.len(), color: None, weight: Some(500) });
                }
                InlineSpan::Code(s) => {
                    full.push_str(&s);
                    rich.push(Span {
                        start,
                        end: full.len(),
                        color: Some(colors.on_surface),
                        weight: Some(600),
                    });
                }
                InlineSpan::Link { .. } => {}
            }
        }
        let mut spec = TextSpec::new(full, style, color).lines(0);
        spec.spans = rich;
        return Node::text(spec).fill_width();
    }

    let mut pieces = Vec::with_capacity(spans.len());
    for span in spans {
        match span {
            InlineSpan::Plain(s) => {
                pieces.push(Node::text(TextSpec::new(s, style, color).lines(0)));
            }
            InlineSpan::Bold(s) => {
                pieces.push(Node::text(TextSpec::new(s, style, colors.on_surface).weight(700).lines(0)));
            }
            InlineSpan::Italic(s) => {
                pieces.push(Node::text(TextSpec::new(s, style, color).weight(500).lines(0)));
            }
            InlineSpan::Code(s) => {
                pieces.push(
                    Node::stack(vec![Node::text(TextSpec::new(s, style, colors.on_surface))])
                        .padding_xy(4.0, 0.0)
                        .radius(4.0)
                        .background(colors.surface_container_high),
                );
            }
            InlineSpan::Link { label, url } => {
                // Underlined primary link; opens only `https://` in user's browser.
                let link_node = Node::text(TextSpec::new(label.as_str(), style, colors.primary).underline())
                    .hover(colors.primary.with_alpha(0.10))
                    .radius(4.0)
                    .named(label)
                    .on_click(Act::OpenLink(url));
                pieces.push(link_node);
            }
        }
    }
    Node::wrap(pieces).align_y(Align::Center).fill_width()
}

fn centered_loading(colors: &Colors) -> Node<Act> {
    Node::stack(vec![circular_progress(None, 32.0, 3.0, colors)]).centre().fill_width().fill_height()
}

fn news_failed(page_key: &str, texts: &Texts, colors: &Colors) -> Node<Act> {
    let retry = button(
        ButtonKind::Text,
        texts.get(Text::NewsRetry),
        None,
        true,
        Some(Act::PageRetry(page_key.to_owned())),
        colors,
    );
    yuma_empty_state(
        texts.get(Text::NewsErrorTitle),
        YumaMood::Stress,
        Some(Rc::from(texts.get(Text::NewsErrorDesc))),
        Some(retry),
        colors,
    )
    .fill_width()
    .fill_height()
}
