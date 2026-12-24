# Yuma Desktop, Rust window

The rebuild described in [PLAN-RUST-REBUILD.md](../../docs/desktop/PLAN-RUST-REBUILD.md). Rust draws the
window; the logic stays the Kotlin of `desktop/app`, compiled by `desktop/brain`.

Needs JDK 21 (`JAVA_HOME`), Rust, the Windows SDK and 7-Zip.

| Do | Command |
|---|---|
| Build the brain and its small Java into `target/brain/` | in `desktop/`: `.\gradlew.bat :brain:stage` |
| Build the program (`target/debug/YumaRust.exe`) | in `desktop/rust/`: `cargo build --workspace` |
| All checks | `desktop\rust\tools\check.ps1` (`-Rust` for the Rust part only) |

The program does nothing yet: its window comes in step R2.2.
