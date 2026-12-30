// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! The Windows calls: clipboard, dialogs, monitors, input method, WebView2.

pub mod clipboard;
pub mod dialog;
#[doc(hidden)]
pub mod hidden;
pub mod ime;
pub mod locale;
pub mod monitors;
pub mod process;
pub mod settings;
pub mod shell;
pub mod webview;
