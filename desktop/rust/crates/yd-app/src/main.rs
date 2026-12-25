// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! The program: state, pages, panels, settings and texts. It opens no window yet (step R2.7);
//! so far it draws the gallery into a file.
#![forbid(unsafe_code)]
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

// The test options: in Debug builds and with `dev-tools` only.
#[cfg(any(debug_assertions, feature = "dev-tools"))]
mod gallery;
// Used by the window from step R2.7 on.
#[allow(dead_code)]
mod seed;
#[allow(dead_code)]
mod shortcuts;
#[cfg(any(debug_assertions, feature = "dev-tools"))]
mod shot;
// Used in full by the window from step R2.7 on.
#[allow(dead_code)]
mod texts;

#[cfg(all(feature = "final-identity", feature = "dev-tools"))]
compile_error!("final-identity and dev-tools must not be on together");

#[cfg(any(debug_assertions, feature = "dev-tools"))]
fn main() -> std::process::ExitCode {
    use std::process::ExitCode;

    let options = match shot::Options::read(std::env::args().skip(1)) {
        Ok(options) => options,
        Err(error) => {
            eprintln!("{error}");
            return ExitCode::from(2);
        }
    };
    let mut ended = ExitCode::SUCCESS;
    for (page, file) in &options.shots {
        if let Err(error) = shot::take(&options, page, file) {
            eprintln!("{error}");
            ended = ExitCode::FAILURE;
        }
    }
    ended
}

// Until the window uses it (step R2.7).
#[cfg(not(any(debug_assertions, feature = "dev-tools")))]
use yd_ui as _;

#[cfg(not(any(debug_assertions, feature = "dev-tools")))]
fn main() {}
