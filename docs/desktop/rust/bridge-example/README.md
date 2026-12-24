# Proof: Rust window, Kotlin logic, one process

A small program that shows the plan of the [Rust rebuild](../../PLAN-RUST-REBUILD.md) works. It draws a page on the graphics chip in a hidden window, starts Java inside itself, runs the existing logic of Yuma Desktop without the Compose window, and plays one song silently.

```powershell
powershell -ExecutionPolicy Bypass -File docs/desktop/rust/bridge-example/run.ps1
```

Needs JDK 21, Rust, 7-Zip and the internet. The first run takes several minutes, because everything is compiled. It writes only into `desktop/spikes/`, which is not in git, and uses its own data folder.

Result on the owner's PC, 2026-12-25 (memory that only this program uses):

```
  window, 60 covers, glass            22.3 MB
ok   ready
     there and back: 84.8 us (middle), 779.1 us (slowest 1 %)
ok   echo ... (emoji, Arabic, Japanese)
ok   failed IllegalStateException: Unknown command
ok   secret ok (Windows encryption)
ok   database MusicDatabase
  + Kotlin logic                      72.7 MB
ok   play started
ok   where PLAYING 7717 ms
  + a song playing                    97.7 MB
RESULT failed=0
```

Version 1.5.0 uses 364 MB while playing. With all services of the app started and Home read from YouTube, the same set-up used 127 MB.

| File | What it shows |
|---|---|
| `brain/build.gradle.kts` | which existing files are linked, which are left out, which libraries are enough |
| `brain/src/main/kotlin/Brain.kt` | the entry points of the bridge |
| the other files there | stand-ins for the few names that live in window files. The browser ones do nothing yet |
| `host/src/jvm.rs` | starting Java inside the program, bytes both ways |
| `host/src/gpu.rs` | Direct3D 11 and Direct2D with a blurred bar |
