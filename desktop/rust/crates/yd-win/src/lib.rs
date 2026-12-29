// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! The Windows calls: clipboard, file dialogs, monitors, input method, WebView2.

pub mod clipboard;
#[doc(hidden)]
pub mod hidden;
pub mod ime;
pub mod locale;
pub mod monitors;
pub mod settings;
pub mod shell;
pub mod webview;
