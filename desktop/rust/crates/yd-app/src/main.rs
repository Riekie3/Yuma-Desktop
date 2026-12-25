// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! The program: state, pages, panels, settings and texts. It does nothing yet; the window
//! comes in step R2.2.
#![forbid(unsafe_code)]
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

// Used by the window from step R2.7 on.
#[allow(dead_code)]
mod texts;

#[cfg(all(feature = "final-identity", feature = "dev-tools"))]
compile_error!("final-identity and dev-tools must not be on together");

fn main() {}
