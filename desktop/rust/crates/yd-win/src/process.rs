// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Is another program still running? And Windows' efficiency mode for this one.

use windows::Win32::Foundation::CloseHandle;
use windows::Win32::System::Threading::{
    GetCurrentProcess, GetExitCodeProcess, OpenProcess, PROCESS_POWER_THROTTLING_CURRENT_VERSION,
    PROCESS_POWER_THROTTLING_EXECUTION_SPEED, PROCESS_POWER_THROTTLING_STATE,
    PROCESS_QUERY_LIMITED_INFORMATION, ProcessPowerThrottling, SetProcessInformation,
};

/// Asks Windows to run this program on the thrifty side of the processor (the "efficiency" of
/// Task Manager), for while it is minimised; `false` hands the choice back to Windows. Sound is
/// played by threads that Windows ranks for sound, and the priority is left as it is. A Windows
/// too old to know this answers `false` and nothing changes.
pub fn quiet(on: bool) -> bool {
    let speed = PROCESS_POWER_THROTTLING_EXECUTION_SPEED;
    let state = PROCESS_POWER_THROTTLING_STATE {
        Version: PROCESS_POWER_THROTTLING_CURRENT_VERSION,
        ControlMask: if on { speed } else { 0 },
        StateMask: if on { speed } else { 0 },
    };
    // SAFETY: the pointer and the size are of the structure this kind of information takes.
    unsafe {
        SetProcessInformation(
            GetCurrentProcess(),
            ProcessPowerThrottling,
            (&raw const state).cast(),
            size_of::<PROCESS_POWER_THROTTLING_STATE>() as u32,
        )
    }
    .is_ok()
}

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
    use windows::Win32::System::Threading::{
        GetCurrentProcess, GetProcessInformation, PROCESS_POWER_THROTTLING_STATE, ProcessPowerThrottling,
    };

    fn throttling() -> (u32, u32) {
        let mut state = PROCESS_POWER_THROTTLING_STATE { Version: 1, ..Default::default() };
        // SAFETY: reads into a structure of the size given.
        unsafe {
            GetProcessInformation(
                GetCurrentProcess(),
                ProcessPowerThrottling,
                (&raw mut state).cast(),
                size_of::<PROCESS_POWER_THROTTLING_STATE>() as u32,
            )
        }
        .unwrap();
        (state.ControlMask, state.StateMask)
    }

    #[test]
    fn efficiency_mode_is_on_while_asked_for_and_handed_back_after() {
        assert!(super::quiet(true));
        assert_eq!(throttling(), (1, 1));
        assert!(super::quiet(false));
        assert_eq!(throttling(), (0, 0));
    }

    #[test]
    fn this_program_runs_and_a_made_up_one_does_not() {
        assert!(super::is_running(std::process::id()));
        // Windows' process numbers are multiples of four.
        assert!(!super::is_running(u32::MAX - 2));
    }
}
