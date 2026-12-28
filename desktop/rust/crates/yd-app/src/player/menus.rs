// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/shell/PlayerMenus.kt.

//! Dropdown menus of the now-playing bar and full player: playback speed and sleep timer.

use yd_bridge::messages::SleepValue;
use yd_ui::popup::MenuEntry;

use crate::player::bar::speed_label;
use crate::shell::{Act, clock};
use crate::texts::{Text, Texts};

/// Speed presets (`PlayerMenus.kt::SpeedChoices`).
pub const SPEED_CHOICES: [f32; 7] = [0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0];
/// Sleep timer presets in minutes (`PlayerMenus.kt::SleepMinutes`).
pub const SLEEP_MINUTES: [u32; 4] = [15, 30, 45, 60];

/// Which player-bar dropdown menu is currently open (used to refresh the live sleep countdown).
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum PlayerMenuKind {
    Speed,
    Sleep,
}

/// Builds the playback speed dropdown entries (`PlayerMenus.kt::SpeedButton`).
pub fn speed_menu_entries(current_speed: f32, texts: &Texts) -> Vec<MenuEntry<Act>> {
    let mut entries = Vec::with_capacity(1 + SPEED_CHOICES.len());
    entries.push(MenuEntry::title(texts.get(Text::PlaybackSpeedLabel)));
    for choice in SPEED_CHOICES {
        entries.push(
            MenuEntry::item(speed_label(choice), Act::SetSpeed(choice))
                .checked((choice - current_speed).abs() < 0.001),
        );
    }
    entries
}

/// Builds the sleep timer title (`PlayerMenus.kt::SleepButton`).
pub fn sleep_menu_title(sleep: Option<&SleepValue>, texts: &Texts) -> String {
    match sleep.map(|s| s.mode.as_str()) {
        Some("song_end") => texts.get(Text::DesktopSleepAtSongEnd).to_owned(),
        Some("counting") => {
            let remaining_ms = sleep.and_then(|s| s.remaining_ms).unwrap_or(0).max(0);
            // Rounded up, so it starts at the full time and ends at 0:01 (`PlayerMenus.kt`).
            let seconds = (remaining_ms + 999) / 1000;
            let formatted = clock(seconds * 1000);
            texts.format(Text::DesktopSleepIn, &[&formatted])
        }
        _ => texts.get(Text::SleepTimer).to_owned(),
    }
}

/// Builds the sleep timer dropdown entries (`PlayerMenus.kt::SleepButton`).
pub fn sleep_menu_entries(sleep: Option<&SleepValue>, texts: &Texts) -> Vec<MenuEntry<Act>> {
    let mode = sleep.map_or("off", |s| s.mode.as_str());
    let mut entries = Vec::with_capacity(3 + SLEEP_MINUTES.len());
    entries.push(MenuEntry::title(sleep_menu_title(sleep, texts)));
    for minutes in SLEEP_MINUTES {
        entries.push(MenuEntry::item(texts.format(Text::DesktopMinutes, &[&minutes]), Act::SleepIn(minutes)));
    }
    entries
        .push(MenuEntry::item(texts.get(Text::EndOfSong), Act::SleepAtSongEnd).checked(mode == "song_end"));
    if mode != "off" {
        entries.push(MenuEntry::item(texts.get(Text::DesktopTurnOff), Act::SleepOff));
    }
    entries
}
