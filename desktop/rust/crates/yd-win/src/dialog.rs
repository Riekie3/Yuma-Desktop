// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! The window that says why the program cannot go on.

use std::ffi::c_void;
use std::mem::{size_of, transmute};

use windows::Win32::Foundation::HINSTANCE;
use windows::Win32::System::LibraryLoader::{GetProcAddress, LoadLibraryW};
use windows::Win32::UI::Controls::{
    TASKDIALOG_BUTTON, TASKDIALOGCONFIG, TASKDIALOGCONFIG_0, TD_ERROR_ICON, TDF_ALLOW_DIALOG_CANCELLATION,
    TDF_CAN_BE_MINIMIZED, TDF_SIZE_TO_CONTENT,
};
use windows::Win32::UI::WindowsAndMessaging::{
    IDYES, MB_ICONERROR, MB_OK, MB_SETFOREGROUND, MB_YESNO, MessageBoxW,
};
use windows::core::{HRESULT, HSTRING, PCWSTR, s, w};

const OPEN: i32 = 100;
const CLOSE: i32 = 101;

/// Shows `message` with a button for `close` and, if given, one for `open`. Waits until the person
/// answers; true when they asked to open. Closing the window any other way is `close`.
pub fn error_box(title: &str, message: &str, open: Option<&str>, close: &str) -> bool {
    let title = HSTRING::from(title);
    let text = HSTRING::from(message);
    let open = open.map(HSTRING::from);
    let close = HSTRING::from(close);
    task_dialog(&title, &text, open.as_ref(), &close)
        .unwrap_or_else(|| plain(&title, message, open.is_some()))
}

/// The dialog with its own button texts. None when this process cannot show it: it needs
/// version 6 of the common controls, which the program's manifest asks for.
fn task_dialog(title: &HSTRING, message: &HSTRING, open: Option<&HSTRING>, close: &HSTRING) -> Option<bool> {
    type Show =
        unsafe extern "system" fn(*const TASKDIALOGCONFIG, *mut i32, *mut i32, *mut c_void) -> HRESULT;
    // SAFETY: a system library that stays loaded.
    let library = unsafe { LoadLibraryW(w!("comctl32.dll")) }.ok()?;
    // Looked up, not linked: a program without the manifest (a test) would not start otherwise.
    // SAFETY: the name is a NUL-terminated string.
    let address = unsafe { GetProcAddress(library, s!("TaskDialogIndirect")) }?;
    // SAFETY: this is the signature of TaskDialogIndirect.
    let show: Show = unsafe { transmute::<unsafe extern "system" fn() -> isize, Show>(address) };

    let mut buttons = Vec::new();
    if let Some(open) = open {
        buttons.push(TASKDIALOG_BUTTON { nButtonID: OPEN, pszButtonText: PCWSTR(open.as_ptr()) });
    }
    buttons.push(TASKDIALOG_BUTTON { nButtonID: CLOSE, pszButtonText: PCWSTR(close.as_ptr()) });
    let config = TASKDIALOGCONFIG {
        cbSize: size_of::<TASKDIALOGCONFIG>() as u32,
        hInstance: HINSTANCE::default(),
        dwFlags: TDF_ALLOW_DIALOG_CANCELLATION | TDF_CAN_BE_MINIMIZED | TDF_SIZE_TO_CONTENT,
        pszWindowTitle: PCWSTR(title.as_ptr()),
        Anonymous1: TASKDIALOGCONFIG_0 { pszMainIcon: TD_ERROR_ICON },
        pszContent: PCWSTR(message.as_ptr()),
        cButtons: buttons.len() as u32,
        pButtons: buttons.as_ptr(),
        nDefaultButton: CLOSE,
        ..TASKDIALOGCONFIG::default()
    };
    let mut chosen = 0;
    // SAFETY: the structure, its texts and its buttons live until the call returns.
    let result = unsafe { show(&config, &mut chosen, std::ptr::null_mut(), std::ptr::null_mut()) };
    result.is_ok().then_some(chosen == OPEN)
}

/// Windows' oldest box, whose buttons are Windows' own.
fn plain(title: &HSTRING, message: &str, can_open: bool) -> bool {
    let style = if can_open { MB_YESNO } else { MB_OK } | MB_ICONERROR | MB_SETFOREGROUND;
    let message = HSTRING::from(if can_open {
        format!("{message}\n\nOpen the folder with the log files?")
    } else {
        message.to_owned()
    });
    // SAFETY: two NUL-terminated strings and no owner.
    unsafe { MessageBoxW(None, &message, title, style) == IDYES }
}
