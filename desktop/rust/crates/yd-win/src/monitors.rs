// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! The screen a window is on.

use windows::Win32::Foundation::{HWND, LPARAM, RECT};
use windows::Win32::Graphics::Gdi::*;
use windows::Win32::UI::Shell::*;
use windows::core::PCWSTR;

fn monitor_of(window: HWND) -> Option<MONITORINFOEXW> {
    let mut info = MONITORINFOEXW::default();
    info.monitorInfo.cbSize = size_of::<MONITORINFOEXW>() as u32;
    // SAFETY: `info` says its own size, so Windows also writes the device name.
    let found = unsafe {
        let monitor = MonitorFromWindow(window, MONITOR_DEFAULTTONEAREST);
        GetMonitorInfoW(monitor, (&raw mut info).cast()).as_bool()
    };
    found.then_some(info)
}

/// How many pictures a second the window's screen shows; 60 when Windows does not say.
pub fn refresh_rate(window: HWND) -> u32 {
    let mut mode = DEVMODEW { dmSize: size_of::<DEVMODEW>() as u16, ..Default::default() };
    let found = monitor_of(window).is_some_and(|info| {
        // SAFETY: the device name ends with a zero and `mode` says its own size.
        unsafe {
            EnumDisplaySettingsW(PCWSTR(info.szDevice.as_ptr()), ENUM_CURRENT_SETTINGS, &mut mode).as_bool()
        }
    });
    // 0 and 1 mean "the hardware's default".
    if found && mode.dmDisplayFrequency > 1 { mode.dmDisplayFrequency } else { 60 }
}

/// The sides of the window's screen where a hidden taskbar waits: left, top, right, bottom.
pub fn hidden_taskbar_sides(window: HWND) -> [bool; 4] {
    let Some(info) = monitor_of(window) else { return [false; 4] };
    let screen: RECT = info.monitorInfo.rcMonitor;
    [ABE_LEFT, ABE_TOP, ABE_RIGHT, ABE_BOTTOM].map(|side| {
        let mut bar = APPBARDATA {
            cbSize: size_of::<APPBARDATA>() as u32,
            uEdge: side,
            rc: screen,
            lParam: LPARAM(0),
            ..Default::default()
        };
        // SAFETY: `bar` says its own size and lives through the call.
        unsafe { SHAppBarMessage(ABM_GETAUTOHIDEBAREX, &mut bar) != 0 }
    })
}

#[cfg(test)]
mod tests {
    #[test]
    fn a_screen_shows_some_tens_of_pictures_a_second() {
        // No window: the nearest screen.
        let rate = super::refresh_rate(Default::default());
        assert!((23..=1000).contains(&rate), "{rate}");
        let _ = super::hidden_taskbar_sides(Default::default());
    }
}
