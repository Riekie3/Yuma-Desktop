// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! What the mouse and the keyboard did, as the window tells it. Plain values, so that tests can
//! make them up.

use crate::geometry::Point;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Button {
    Left,
    Right,
    Middle,
    /// The side button of a mouse that goes back.
    Back,
}

/// The keys held with another one.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub struct Mods {
    pub ctrl: bool,
    pub shift: bool,
    pub alt: bool,
    pub win: bool,
}

impl Mods {
    pub const NONE: Mods = Mods { ctrl: false, shift: false, alt: false, win: false };
    pub const CTRL: Mods = Mods { ctrl: true, ..Mods::NONE };
    pub const SHIFT: Mods = Mods { shift: true, ..Mods::NONE };
    pub const ALT: Mods = Mods { alt: true, ..Mods::NONE };

    pub fn plain(self) -> bool {
        self == Mods::NONE
    }
}

/// Windows' key numbers, those the program looks at. Letters are their capital's code.
pub mod key {
    pub const TAB: u16 = 0x09;
    pub const ENTER: u16 = 0x0D;
    pub const ESCAPE: u16 = 0x1B;
    pub const BACKSPACE: u16 = 0x08;
    pub const SHIFT: u16 = 0x10;
    pub const PAGE_UP: u16 = 0x21;
    pub const PAGE_DOWN: u16 = 0x22;
    pub const END: u16 = 0x23;
    pub const HOME: u16 = 0x24;
    pub const INSERT: u16 = 0x2D;
    pub const DELETE: u16 = 0x2E;
    pub const A: u16 = 0x41;
    pub const C: u16 = 0x43;
    pub const V: u16 = 0x56;
    pub const X: u16 = 0x58;
    pub const Y: u16 = 0x59;
    pub const Z: u16 = 0x5A;
    pub const SPACE: u16 = 0x20;
    pub const LEFT: u16 = 0x25;
    pub const UP: u16 = 0x26;
    pub const RIGHT: u16 = 0x27;
    pub const DOWN: u16 = 0x28;
    pub const F: u16 = 0x46;
    pub const L: u16 = 0x4C;
    pub const Q: u16 = 0x51;
    /// The menu key beside the right Ctrl.
    pub const APPS: u16 = 0x5D;
    pub const F10: u16 = 0x79;
}

/// Places are in DIP from the top left of the window.
#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Input {
    Move(Point),
    /// The mouse left the window.
    Leave,
    /// `double`: the second press of a double click.
    Down {
        button: Button,
        at: Point,
        double: bool,
    },
    Up {
        button: Button,
        at: Point,
    },
    /// In notches of the wheel, a touchpad's in parts of one. Positive: towards the end.
    Wheel {
        at: Point,
        x: f32,
        y: f32,
    },
    Key {
        key: u16,
        down: bool,
        /// Held down long enough to come again.
        repeat: bool,
        mods: Mods,
    },
    /// A letter typed, as the keyboard's layout or the input method makes it.
    Char(char),
    /// The window got the keyboard, or lost it: the caret of a text box shows only with it.
    Active(bool),
    /// The window lost the mouse or the keyboard: nothing is held any more.
    Cancel,
}
