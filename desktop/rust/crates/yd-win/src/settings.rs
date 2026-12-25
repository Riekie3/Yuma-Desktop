// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! The settings of Windows that change how the window moves.

use std::ffi::c_void;

use windows::Win32::UI::WindowsAndMessaging::{
    GetCaretBlinkTime, SPI_GETCLIENTAREAANIMATION, SPI_GETWHEELSCROLLLINES, SYSTEM_PARAMETERS_INFO_ACTION,
    SYSTEM_PARAMETERS_INFO_UPDATE_FLAGS, SystemParametersInfoW,
};

/// A number Windows keeps: its on/off settings and counts are 32 bits.
fn number(which: SYSTEM_PARAMETERS_INFO_ACTION) -> Option<u32> {
    let mut value = 0u32;
    let out = Some((&raw mut value).cast::<c_void>());
    // SAFETY: the settings asked for here write one 32-bit value into the pointer.
    unsafe { SystemParametersInfoW(which, 0, out, SYSTEM_PARAMETERS_INFO_UPDATE_FLAGS(0)) }
        .ok()
        .map(|()| value)
}

/// False with "Animation effects" switched off in Windows.
pub fn animations() -> bool {
    number(SPI_GETCLIENTAREAANIMATION) != Some(0)
}

/// Lines a notch of the mouse wheel scrolls; `u32::MAX`: a page at a time.
pub fn wheel_lines() -> u32 {
    number(SPI_GETWHEELSCROLLLINES).unwrap_or(3)
}

/// How long the caret of a text box shows, and then hides. None: it does not blink.
pub fn caret_blink() -> Option<std::time::Duration> {
    // SAFETY: a plain question.
    let ms = unsafe { GetCaretBlinkTime() };
    (ms != 0 && ms != u32::MAX).then(|| std::time::Duration::from_millis(u64::from(ms)))
}
