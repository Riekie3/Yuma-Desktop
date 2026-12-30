// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! The program: state, pages, panels, settings and texts.
#![forbid(unsafe_code)]
#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

mod app;
mod browser;
// The test options: in Debug builds and with `dev-tools` only.
#[cfg(any(debug_assertions, feature = "dev-tools"))]
mod gallery;
mod pages;
mod player;
mod seed;
mod settings;
mod shell;
mod shortcuts;
#[cfg(any(debug_assertions, feature = "dev-tools"))]
mod shot;
mod start;
// Not every text is used yet.
#[allow(dead_code)]
mod texts;

#[cfg(all(feature = "final-identity", feature = "dev-tools"))]
compile_error!("final-identity and dev-tools must not be on together");

fn main() -> std::process::ExitCode {
    use std::process::ExitCode;

    let arguments: Vec<String> = std::env::args().skip(1).collect();
    // Pictures drawn into files, without a window.
    #[cfg(any(debug_assertions, feature = "dev-tools"))]
    if arguments.iter().any(|argument| argument == "--shot") {
        let options = match shot::Options::read(arguments) {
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
        return ended;
    }
    match app::Args::read(arguments).and_then(app::run) {
        // The program ends here, with Java: it cannot be ended on its own.
        Ok(()) => std::process::exit(0),
        Err(error) => {
            eprintln!("{error}");
            ExitCode::FAILURE
        }
    }
}
