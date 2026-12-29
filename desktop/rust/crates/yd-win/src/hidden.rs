// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! For tests: windows on a desktop that is never shown.

use std::sync::atomic::{AtomicU32, Ordering};

use windows::Win32::System::StationsAndDesktops::{
    CloseDesktop, CreateDesktopW, DESKTOP_CONTROL_FLAGS, SetThreadDesktop,
};
use windows::core::HSTRING;

/// Runs `test` on a thread and a desktop of its own, so windows come and go unseen. A panic in it
/// goes on in the caller.
pub fn on_hidden_desktop(name: &str, test: impl FnOnce() + Send + 'static) {
    // One of its own each time: Windows refuses a name that another test is just letting go of.
    static NEXT: AtomicU32 = AtomicU32::new(0);
    let number = NEXT.fetch_add(1, Ordering::Relaxed);
    let name = HSTRING::from(format!("{name}-{}-{number}", std::process::id()));
    let thread = std::thread::spawn(move || {
        // SAFETY: a new desktop object; the thread has no windows yet, so it may move there.
        let desktop =
            unsafe { CreateDesktopW(&name, None, None, DESKTOP_CONTROL_FLAGS(0), 0x1000_0000, None) }
                .expect("desktop");
        // SAFETY: `desktop` was just created.
        unsafe { SetThreadDesktop(desktop) }.expect("move the thread");
        test();
        // SAFETY: pairs with CreateDesktopW; the windows are gone with the test.
        let _ = unsafe { CloseDesktop(desktop) };
    });
    if let Err(panic) = thread.join() {
        std::panic::resume_unwind(panic);
    }
}
