// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Is another program still running?

use windows::Win32::Foundation::CloseHandle;
use windows::Win32::System::Threading::{GetExitCodeProcess, OpenProcess, PROCESS_QUERY_LIMITED_INFORMATION};

/// Whether the process with this number still runs. A number that cannot be asked about counts as
/// ended.
pub fn is_running(process: u32) -> bool {
    /// What Windows gives as the exit code of a process that has not ended.
    const STILL_ACTIVE: u32 = 259;
    // SAFETY: asks for no more than to read the exit code; a failure is an error value.
    let Ok(handle) = (unsafe { OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, process) }) else {
        return false;
    };
    let mut code = 0;
    // SAFETY: the handle was just opened.
    let asked = unsafe { GetExitCodeProcess(handle, &mut code) }.is_ok();
    // SAFETY: closes the handle opened above, once.
    let _ = unsafe { CloseHandle(handle) };
    asked && code == STILL_ACTIVE
}

#[cfg(test)]
mod tests {
    #[test]
    fn this_program_runs_and_a_made_up_one_does_not() {
        assert!(super::is_running(std::process::id()));
        // Windows' process numbers are multiples of four.
        assert!(!super::is_running(u32::MAX - 2));
    }
}
