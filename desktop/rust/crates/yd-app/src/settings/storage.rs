// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/settings/StorageSettings.kt and ui/settings/AppStorage.kt.

//! Storage settings: downloads space/quality/auto-download-liked/remove-all, image cache usage/
//! max size/clear, and data folder path + Open folder button.

use yd_ui::controls::{ButtonKind, button, chip_row, filter_chip, hint, settings_section};
use yd_ui::node::{Node, TextSpec};
use yd_ui::theme::text;

use crate::settings::rows::{choice_setting, switch_setting};
use crate::settings::{setting_bool, setting_i32};
use crate::shell::{Act, State};
use crate::texts::Text;

pub const IMAGE_CACHE_SIZES_MB: [i32; 4] = [128, 256, 512, 1024];
const DEFAULT_IMAGE_CACHE_MB: i32 = 256;

/// Formats a byte count identically to `AccountSettings.kt::sizeText`.
pub fn size_text(bytes: i64) -> String {
    let mb = bytes.max(0) as f64 / (1024.0 * 1024.0);
    if mb >= 10.0 * 1024.0 {
        format!("{} GB", (mb / 1024.0) as i64)
    } else if mb >= 10.0 {
        format!("{} MB", mb as i64)
    } else {
        format!("{mb:.1} MB")
    }
}

/// Builds the Storage settings page (`StorageSettings.kt::StorageSettings`).
pub fn build_storage(state: &State) -> Vec<Node<Act>> {
    let texts = &state.texts;
    let colors = &state.colors;
    let ready = state.settings_loaded;
    let storage = state.storage.as_ref();

    let mut rows = Vec::with_capacity(14);

    // 1. Downloaded songs section (shown when downloads exist / storage loaded).
    if state.show_storage_downloads {
        let low_data = setting_bool(&state.settings_values, "networkMetered", false);
        rows.push(settings_section(texts.get(Text::DownloadedSongs), colors));
        if let Some(st) = storage {
            let used = size_text(st.download_bytes);
            let free = size_text(st.free_bytes);
            let line = texts.format(Text::DesktopDownloadsSpace, &[&used, &free]);
            rows.push(
                Node::text(TextSpec::new(line, text::BODY_MEDIUM, colors.on_surface))
                    .edges(0.0, 4.0, 0.0, 4.0),
            );
        }
        rows.push(choice_setting(
            state,
            "downloadAudioQuality",
            "SAME",
            &[
                ("SAME", texts.get(Text::DesktopDownloadQualitySame)),
                ("HIGH", texts.get(Text::DesktopQualityHigh)),
                ("LOW", texts.get(Text::DesktopQualityLow)),
            ],
            texts.get(Text::DesktopDownloadQuality),
            low_data.then(|| texts.get(Text::DesktopQualityLowData)),
            !low_data,
        ));
        rows.push(switch_setting(
            state,
            "downloadLikedSongs",
            false,
            texts.get(Text::DesktopDownloadLiked),
            Some(texts.get(Text::DesktopDownloadLikedDescription)),
        ));
        let has_downloads = storage.is_some_and(|st| st.download_bytes > 0)
            || !state.marks.downloaded.is_empty()
            || !state.marks.waiting.is_empty();
        rows.push(
            Node::row(vec![button(
                ButtonKind::Outlined,
                texts.get(Text::DesktopRemoveAllDownloads),
                None,
                ready && has_downloads,
                Some(Act::ConfirmDownloadRemoveAll),
                colors,
            )])
            .edges(0.0, 4.0, 0.0, 8.0),
        );
    }

    // 2. Image cache section.
    rows.push(settings_section(texts.get(Text::ImageCache), colors));
    if let Some(st) = storage {
        let used = size_text(st.picture_bytes);
        let limit = size_text(st.picture_limit);
        let line = texts.format(Text::DesktopCacheUsed, &[&used, &limit]);
        rows.push(
            Node::text(TextSpec::new(line, text::BODY_MEDIUM, colors.on_surface)).edges(0.0, 4.0, 0.0, 4.0),
        );
    }
    let saved_mb = setting_i32(&state.settings_values, "maxImageCacheSize", DEFAULT_IMAGE_CACHE_MB);
    let saved_bytes = i64::from(saved_mb) * 1024 * 1024;
    let restart_note = storage
        .filter(|st| st.picture_limit > 0 && saved_bytes != st.picture_limit)
        .map(|_| std::rc::Rc::from(texts.get(Text::DesktopCacheAfterRestart)));
    let cache_chips: Vec<Node<Act>> = IMAGE_CACHE_SIZES_MB
        .iter()
        .map(|&mb| {
            filter_chip(
                size_text(i64::from(mb) * 1024 * 1024),
                saved_mb == mb,
                None,
                false,
                ready,
                Some(Act::SetSettingInt { key: "maxImageCacheSize".into(), value: mb }),
                colors,
            )
        })
        .collect();
    rows.push(chip_row(texts.get(Text::MaxImageCacheSize), restart_note, cache_chips, colors));
    rows.push(
        Node::row(vec![button(
            ButtonKind::Outlined,
            texts.get(Text::ClearImageCache),
            None,
            ready,
            Some(Act::ConfirmClearImageCache),
            colors,
        )])
        .edges(0.0, 4.0, 0.0, 8.0),
    );

    // 3. Data folder section.
    rows.push(settings_section(texts.get(Text::DesktopDataFolder), colors));
    rows.push(hint(texts.get(Text::DesktopDataFolderDescription), colors));
    rows.push(
        Node::row(vec![button(
            ButtonKind::Outlined,
            texts.get(Text::DesktopOpenFolder),
            None,
            storage.is_some(),
            Some(Act::OpenDataFolder),
            colors,
        )])
        .edges(0.0, 8.0, 0.0, 8.0),
    );
    if let Some(st) = storage {
        rows.push(Node::text(
            TextSpec::new(st.data_folder.as_str(), text::BODY_MEDIUM, colors.on_surface).lines(0),
        ));
    }

    rows
}
