// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! What stops the program, told in words to the person: never silence (step R7.4). The old window
//! has no such window and no such texts, so the sentences here are English only.

use std::fs;
use std::io::{self, Write as _};
use std::path::{Path, PathBuf};

use yd_bridge::StartError;

use crate::texts::{Text, Texts};

/// The title of the program's windows. The real name only in the final build (plan 5.2).
pub const TITLE: &str = if cfg!(feature = "final-identity") { "Yuma Desktop" } else { "Yuma Desktop (Rust)" };

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Problem {
    /// The data folder, or something in it, cannot be written.
    CannotWrite(PathBuf),
    DiskFull(PathBuf),
    /// Java did not start.
    Java(StartError),
    /// Java ended on its own, at the start or later.
    JavaEnded(i32),
    /// The brain's own `failed` message: BAD_OPTIONS, REAL_DATA_FOLDER or START.
    Brain(String),
    /// The window could not be made.
    Window(String),
}

impl Problem {
    /// The word for the log file.
    pub fn code(&self) -> &'static str {
        match self {
            Self::CannotWrite(_) => "cannot-write",
            Self::DiskFull(_) => "disk-full",
            Self::Java(StartError::Missing(_)) => "java-missing",
            Self::Java(StartError::WrongFiles(_)) => "java-files",
            Self::Java(StartError::NoMemory) => "java-memory",
            Self::Java(_) => "java",
            Self::JavaEnded(_) => "java-ended",
            Self::Brain(_) => "brain",
            Self::Window(_) => "window",
        }
    }

    pub fn message(&self) -> String {
        match self {
            Self::CannotWrite(folder) => format!(
                "Yuma cannot save its files in this folder:\n{}\n\nCheck that the folder is not \
                 read-only and that you may save files there, then start Yuma again.",
                folder.display()
            ),
            Self::DiskFull(folder) => format!(
                "The disk is full, so Yuma cannot save its files in this folder:\n{}\n\nFree some \
                 space and start Yuma again.",
                folder.display()
            ),
            Self::Java(error) => error.to_string(),
            Self::JavaEnded(code) => format!(
                "Java, which runs Yuma's logic, stopped (code {code}). The log folder may have the \
                 details. If this happens at every start, install Yuma again."
            ),
            Self::Brain(code) => {
                format!("Yuma's logic could not start ({code}). The log folder has the details.")
            }
            Self::Window(what) => format!("Yuma could not open its window.\n\n{what}"),
        }
    }

    /// What an error from writing in `folder` means.
    pub fn of_write(error: &io::Error, folder: &Path) -> Self {
        // 112 is "the disk is full", 39 is "the disk is full" for an open file.
        if error.kind() == io::ErrorKind::StorageFull || matches!(error.raw_os_error(), Some(39 | 112)) {
            Self::DiskFull(folder.to_owned())
        } else {
            Self::CannotWrite(folder.to_owned())
        }
    }
}

/// Makes `folder` and writes a small file in it, to know now rather than later that it works.
pub fn probe(folder: &Path) -> Result<(), Problem> {
    let failed = |error: io::Error| Problem::of_write(&error, folder);
    fs::create_dir_all(folder).map_err(failed)?;
    let file = folder.join(format!("write-check-{}.tmp", std::process::id()));
    let written = fs::write(&file, [0u8; 4096]);
    // Also after a half-done write.
    let _ = fs::remove_file(&file);
    written.map_err(failed)
}

/// Says why the program cannot go on: a line in the log file and a window. Gives the sentence
/// back, for the program's own end.
pub fn stop(problem: &Problem, data: &Path, texts: &Texts) -> String {
    let log = data.join("logs").join("window.log");
    if let Ok(mut log) = fs::OpenOptions::new().create(true).append(true).open(log) {
        let _ = writeln!(log, "error window: {}", problem.code());
    }
    show(problem, data, texts);
    problem.message()
}

/// Shows the window with the problem and waits for the person. `data` is the data folder: its log
/// folder is what the button opens.
fn show(problem: &Problem, data: &Path, texts: &Texts) {
    let logs = data.join("logs");
    let folder = [logs.as_path(), data].into_iter().find(|folder| folder.is_dir());
    let open = yd_win::dialog::error_box(
        TITLE,
        &problem.message(),
        folder.map(|_| texts.get(Text::DesktopOpenFolder)),
        texts.get(Text::Close),
    );
    if let Some(folder) = folder.filter(|_| open) {
        yd_win::shell::open_folder(folder);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_full_disk_is_told_apart_from_a_locked_folder() {
        let folder = Path::new(r"C:\data");
        let full = io::Error::from_raw_os_error(112);
        assert_eq!(Problem::of_write(&full, folder), Problem::DiskFull(folder.to_owned()));
        let denied = io::Error::from(io::ErrorKind::PermissionDenied);
        assert_eq!(Problem::of_write(&denied, folder), Problem::CannotWrite(folder.to_owned()));
        assert!(Problem::of_write(&denied, folder).message().contains(r"C:\data"));
    }

    #[test]
    fn the_probe_leaves_nothing_behind_and_fails_on_a_file() {
        let folder = std::env::temp_dir().join(format!("yuma-probe-{}", std::process::id()));
        assert_eq!(probe(&folder), Ok(()));
        assert_eq!(fs::read_dir(&folder).map(Iterator::count).ok(), Some(0));
        let file = folder.join("a-file");
        fs::write(&file, b"x").unwrap_or_default();
        assert!(matches!(probe(&file), Err(Problem::CannotWrite(_))));
        let _ = fs::remove_dir_all(&folder);
    }
}
