// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from handleShortcut and handleEscape in ui/shell/AppShell.kt.

//! The keys that work in the whole window.
//!
//! The program gives a key to [`Shortcuts::key`] **before** the nodes see it, so that Space plays
//! and pauses and never also presses the button with the focus. Esc is the other way round: the
//! nodes (an open menu, a drag) take it first, and only then [`escape`] closes the full player.

use yd_ui::input::{Mods, key};

/// The step of the arrow keys, in milliseconds, and of the volume.
pub const SEEK_STEP_MS: i64 = 5_000;
pub const VOLUME_STEP: f32 = 0.05;

#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Command {
    PlayPause,
    /// Back a page.
    Back,
    ClosePlayer,
    /// Close the full player, go to Search and put the cursor in its box.
    Search,
    Queue,
    Lyrics,
    Previous,
    Next,
    SeekBy(i64),
    VolumeBy(f32),
}

/// What the keys depend on.
#[derive(Clone, Copy, Debug, Default)]
pub struct Context {
    /// A text box has the keyboard: Space and the arrows type.
    pub typing: bool,
    /// There is a player to control.
    pub player: bool,
    /// The full player is open.
    pub player_open: bool,
}

#[derive(Default)]
pub struct Shortcuts {
    /// Space is down and was used: held down it must not toggle again and again.
    space_held: bool,
}

impl Shortcuts {
    /// The window lost the keyboard: the release of a key may never come.
    pub fn cancel(&mut self) {
        self.space_held = false;
    }

    /// `None`: not a shortcut, the nodes get it. `Some(None)`: taken, nothing to do.
    pub fn key(&mut self, pressed: u16, down: bool, mods: Mods, cx: Context) -> Option<Option<Command>> {
        if pressed == key::SPACE {
            if !down {
                return std::mem::take(&mut self.space_held).then_some(None);
            }
            if !mods.plain() || cx.typing || !cx.player {
                return None;
            }
            let first = !std::mem::replace(&mut self.space_held, true);
            return Some(first.then_some(Command::PlayPause));
        }
        if !down {
            return None;
        }
        let ctrl = mods == Mods::CTRL;
        let controls = cx.player && !cx.typing;
        let command = match pressed {
            key::LEFT if mods.alt => {
                if cx.player_open {
                    Command::ClosePlayer
                } else {
                    Command::Back
                }
            }
            // These three mean nothing in a text box, so they always work.
            key::F if ctrl => Command::Search,
            key::Q if ctrl => Command::Queue,
            key::L if ctrl => Command::Lyrics,
            key::LEFT if controls && ctrl => Command::Previous,
            key::RIGHT if controls && ctrl => Command::Next,
            key::LEFT if controls && mods.plain() => Command::SeekBy(-SEEK_STEP_MS),
            key::RIGHT if controls && mods.plain() => Command::SeekBy(SEEK_STEP_MS),
            key::UP if controls && mods.plain() => Command::VolumeBy(VOLUME_STEP),
            key::DOWN if controls && mods.plain() => Command::VolumeBy(-VOLUME_STEP),
            _ => return None,
        };
        Some(Some(command))
    }
}

/// Esc that nothing on the page used.
#[allow(dead_code)] // For the full player (step R5.6).
pub fn escape(pressed: u16, down: bool, cx: Context) -> Option<Command> {
    (down && pressed == key::ESCAPE && cx.player_open).then_some(Command::ClosePlayer)
}

#[cfg(test)]
mod tests {
    use super::*;

    const PLAYING: Context = Context { typing: false, player: true, player_open: false };
    const TYPING: Context = Context { typing: true, ..PLAYING };
    const IDLE: Context = Context { player: false, ..PLAYING };

    fn press(pressed: u16, mods: Mods, cx: Context) -> Option<Option<Command>> {
        Shortcuts::default().key(pressed, true, mods, cx)
    }

    #[test]
    fn space_toggles_once_and_its_release_is_taken_too() {
        let mut keys = Shortcuts::default();
        assert_eq!(keys.key(key::SPACE, true, Mods::NONE, PLAYING), Some(Some(Command::PlayPause)));
        assert_eq!(keys.key(key::SPACE, true, Mods::NONE, PLAYING), Some(None), "held down");
        assert_eq!(keys.key(key::SPACE, false, Mods::NONE, PLAYING), Some(None), "the release");
        assert_eq!(keys.key(key::SPACE, false, Mods::NONE, PLAYING), None);
        assert_eq!(press(key::SPACE, Mods::NONE, TYPING), None, "a text box types it");
        assert_eq!(press(key::SPACE, Mods::NONE, IDLE), None);
        assert_eq!(press(key::SPACE, Mods::SHIFT, PLAYING), None);
        // The window loses the keyboard with Space down: the next press counts again.
        keys.key(key::SPACE, true, Mods::NONE, PLAYING);
        keys.cancel();
        assert_eq!(keys.key(key::SPACE, true, Mods::NONE, PLAYING), Some(Some(Command::PlayPause)));
    }

    #[test]
    fn every_key_of_the_old_app() {
        let is = |pressed, mods, cx, command| assert_eq!(press(pressed, mods, cx), Some(Some(command)));
        is(key::LEFT, Mods::ALT, PLAYING, Command::Back);
        is(key::LEFT, Mods::ALT, Context { player_open: true, ..TYPING }, Command::ClosePlayer);
        for cx in [PLAYING, TYPING, IDLE] {
            is(key::F, Mods::CTRL, cx, Command::Search);
            is(key::Q, Mods::CTRL, cx, Command::Queue);
            is(key::L, Mods::CTRL, cx, Command::Lyrics);
        }
        is(key::LEFT, Mods::CTRL, PLAYING, Command::Previous);
        is(key::RIGHT, Mods::CTRL, PLAYING, Command::Next);
        is(key::LEFT, Mods::NONE, PLAYING, Command::SeekBy(-5000));
        is(key::RIGHT, Mods::NONE, PLAYING, Command::SeekBy(5000));
        is(key::UP, Mods::NONE, PLAYING, Command::VolumeBy(0.05));
        is(key::DOWN, Mods::NONE, PLAYING, Command::VolumeBy(-0.05));
        for pressed in [key::LEFT, key::RIGHT, key::UP, key::DOWN] {
            assert_eq!(press(pressed, Mods::NONE, TYPING), None);
            assert_eq!(press(pressed, Mods::NONE, IDLE), None);
        }
        // AltGr arrives as Ctrl and Alt: it types.
        let alt_gr = Mods { ctrl: true, alt: true, ..Mods::NONE };
        assert_eq!(press(key::Q, alt_gr, PLAYING), None);
        assert_eq!(press(key::F, Mods::NONE, PLAYING), None);
        assert_eq!(press(key::TAB, Mods::NONE, PLAYING), None);
    }

    #[test]
    fn esc_closes_the_full_player_only() {
        let open = Context { player_open: true, ..PLAYING };
        assert_eq!(escape(key::ESCAPE, true, open), Some(Command::ClosePlayer));
        assert_eq!(escape(key::ESCAPE, false, open), None);
        assert_eq!(escape(key::ESCAPE, true, PLAYING), None);
        assert_eq!(press(key::ESCAPE, Mods::NONE, open), None, "not before the nodes");
    }
}
