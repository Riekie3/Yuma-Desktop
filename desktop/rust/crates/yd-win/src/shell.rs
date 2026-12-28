// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Opening external HTTPS links and local data folders through Windows Shell.

use std::path::Path;

use windows::Win32::UI::Shell::ShellExecuteW;
use windows::Win32::UI::WindowsAndMessaging::SW_SHOWNORMAL;
use windows::core::{HSTRING, PCWSTR, w};

/// Returns true only for safe `https://` URLs with a non-empty host and no whitespace/control
/// characters (R4.12 trap: only `https`, never `http`, `file`, `javascript`, or local paths).
pub fn is_https_url(url: &str) -> bool {
    if url.len() <= 8 {
        return false;
    }
    let Some(rest) =
        url.get(..8).filter(|prefix| prefix.eq_ignore_ascii_case("https://")).and_then(|_| url.get(8..))
    else {
        return false;
    };
    !rest.is_empty() && !url.bytes().any(|b| b <= 0x20 || b == 0x7F)
}

/// Opens `url` in the user's default browser if and only if [`is_https_url`] accepts it.
pub fn open_https(url: &str) -> bool {
    if !is_https_url(url) {
        return false;
    }
    let target = HSTRING::from(url);
    // SAFETY: `"open"` and `target` are valid NUL-terminated UTF-16 strings; `ShellExecuteW`
    // returns an `HINSTANCE` whose integer value > 32 indicates success.
    let result =
        unsafe { ShellExecuteW(None, w!("open"), &target, PCWSTR::null(), PCWSTR::null(), SW_SHOWNORMAL) };
    (result.0 as usize) > 32
}

/// Opens an existing local directory in File Explorer (`AppStorage.kt::openDataFolder`).
/// Refuses non-directories so it can never execute a file.
pub fn open_folder(path: &Path) -> bool {
    if !path.is_dir() {
        return false;
    }
    let target = HSTRING::from(path.as_os_str());
    // SAFETY: `"explore"` and `target` are valid NUL-terminated UTF-16 strings for an existing
    // directory verified above.
    let result =
        unsafe { ShellExecuteW(None, w!("explore"), &target, PCWSTR::null(), PCWSTR::null(), SW_SHOWNORMAL) };
    (result.0 as usize) > 32
}

#[cfg(test)]
mod tests {
    use super::is_https_url;

    #[test]
    fn only_https_urls_are_accepted() {
        assert!(is_https_url("https://example.com"));
        assert!(is_https_url("HTTPS://github.com/Riekie3/Yuma-Desktop"));
        assert!(!is_https_url("http://example.com"));
        assert!(!is_https_url("file:///C:/Windows/win.ini"));
        assert!(!is_https_url("javascript:alert(1)"));
        assert!(!is_https_url("https://"));
        assert!(!is_https_url("https://example.com/has space"));
        assert!(!is_https_url("cmd.exe"));
    }
}
