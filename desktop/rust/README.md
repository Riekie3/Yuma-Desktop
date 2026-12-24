# Yuma Desktop, Rust window

The rebuild described in [PLAN-RUST-REBUILD.md](../../docs/desktop/PLAN-RUST-REBUILD.md). Rust draws the
window; the logic stays the Kotlin of `desktop/app`, compiled by `desktop/brain`.

Needs JDK 21 (`JAVA_HOME`), Rust, the Windows SDK and 7-Zip.

| Do | Command |
|---|---|
| Build the brain and its small Java into `target/brain/` | in `desktop/`: `.\gradlew.bat :brain:stage` |
| Build the program (`target/debug/YumaRust.exe`) | in `desktop/rust/`: `cargo build --workspace` |
| All checks | `desktop\rust\tools\check.ps1` (`-Rust` for the Rust part only) |
| Old picture beside new one (`shots/<name>.png`) | `desktop\rust\tools\compare.ps1 -Only home-fake` |

The old pictures are not in git. To draw them again (no window is shown), in `desktop/`:
`.\gradlew.bat :app:test --tests "app.yumadesktop.ui.*" --rerun`, then copy the pictures named in
`tools/shots.csv` from `app/build/screenshots/` to `rust/shots/old/`.

The program does nothing yet: its window comes in step R2.2.
