// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Copied from the owner's TaskIsland 2.0.0 (rust/crates/ti-win/src/ime.rs).

//! Win32 IMM32 helpers for positioning the IME composition candidate window at
//! the active text caret (required for CJK/Chinese input on custom controls).

use windows::Win32::Foundation::{HWND, POINT, RECT};
use windows::Win32::UI::Input::Ime::{
    CFS_POINT, COMPOSITIONFORM, HIMC, ImmAssociateContext, ImmCreateContext, ImmDestroyContext,
    ImmGetContext, ImmReleaseContext, ImmSetCompositionWindow,
};

/// Moves the IME composition/candidate window for `hwnd` to client pixel
/// coordinates `(x_px, y_px)`.
pub fn set_composition_pos(window: isize, x_px: i32, y_px: i32) {
    let hwnd = HWND(window as *mut std::ffi::c_void);
    // SAFETY: `hwnd` is a live window handle on this thread; ImmReleaseContext
    // always pairs with a non-null HIMC.
    let himc = unsafe { ImmGetContext(hwnd) };
    if himc.is_invalid() {
        return;
    }
    let form = COMPOSITIONFORM {
        dwStyle: CFS_POINT,
        ptCurrentPos: POINT { x: x_px, y: y_px },
        rcArea: RECT::default(),
    };
    // SAFETY: `himc` is valid and `form` lives for the call.
    let _ = unsafe { ImmSetCompositionWindow(himc, &form) };
    // SAFETY: releases the context obtained from ImmGetContext.
    let _ = unsafe { ImmReleaseContext(hwnd, himc) };
}

/// Takes the input method away from the window: while no text box has the keyboard, letters are
/// shortcuts and must not start a composition.
pub fn take_away(window: isize) {
    let hwnd = HWND(window as *mut std::ffi::c_void);
    // SAFETY: a live window of this thread; a null context takes the input method away.
    unsafe { ImmAssociateContext(hwnd, HIMC::default()) };
}

/// Gives the window its own input method back.
///
/// The two obvious ways do nothing here: `ImmAssociateContextEx` with `IACE_DEFAULT` refuses,
/// and associating the context [`take_away`] removed is ignored (seen on Windows 11). What does
/// work: hang a new context on the window and destroy it, after which Windows puts the window's
/// own one back. `tests/window.rs` in yd-ui holds this to the very same context.
pub fn give_back(window: isize) {
    let hwnd = HWND(window as *mut std::ffi::c_void);
    // SAFETY: a live window of this thread; the new context is ours and destroyed at once.
    unsafe {
        let fresh = ImmCreateContext();
        if fresh.is_invalid() {
            return;
        }
        ImmAssociateContext(hwnd, fresh);
        let _ = ImmDestroyContext(fresh);
    }
}
