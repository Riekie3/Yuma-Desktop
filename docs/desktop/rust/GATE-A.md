# Gate A: the shell plays a song

Written 2026-12-25 after session 8. Branch `rust-rebuild`. Nothing is released, `main` is untouched.

## What works

The real program (`YumaRust.exe`) opens its window, starts the Kotlin logic, shows the sidebar, a page area with back, the queue panel and the now-playing bar, lists the library's songs, and plays. Checked in the real program with a real search: play, pause (the place holds), resume, seek, next (15 skips), like, back, queue, minimise, close (`stopped` in the log, no process left).

**These checks ran on a hidden desktop, silent.** Nothing was shown, heard or clicked by a person.

## Numbers next to the plan's section 1

Release build with `dev-tools`, 5,000 made-up songs, one search, `tools/measure.ps1`, 60 s per state, hidden desktop. "1.5.0" is the baseline in `PERFORMANCE.md`.

| Measure | 1.5.0 | Target | Now | |
|---|---|---|---|---|
| Memory, start page | 252 MB | ≤ 130 MB | 90 MB | met (the Home page is still empty) |
| Memory, library list | | | 105 MB | |
| Memory, playing, visible | 364 MB | ≤ 170 MB | 184 MB | **missed by 14 MB** |
| Memory, paused | | | 182 MB | |
| Memory after 15 skips | 397 MB | ≤ 190 MB | 239 MB | **missed by 49 MB** |
| Processor, playing, visible (one core) | 3 to 7 % | ≤ 2.5 % | 5.2 % | **missed** |
| Processor, playing, minimised (one core) | 2.6 % | ≤ 1.5 % | 2.6 % | **missed, no gain** |
| Processor, paused (whole PC) | 0.06 % | about 0 | 0.03 % (0.5 % of a core) | nearly |
| Window visible | 1.71 s | ≤ 0.7 s | 0.30 s (middle of 5) | met |
| Frames a second: idle / playing / paused / minimised | | | 0 / 3.5 / 0 / 0 | as meant |
| Private bytes: start / playing / after skips | | | 151 / 258 / 313 MB | |

Not measured: growth in an hour, first scroll of Home (no Home yet), installed size, installer. Numbers for a window **on the screen** are not measured either.

Not tuned yet: the small libmpv (R8.4), one small jar (R8.1), Java's options (R8.2; `-Xmx160m` is already set), quiet (R8.3).

## Pictures (old left, new right)

![shell 900](gate-a/shell-900.png)
![shell 1400](gate-a/shell-1400.png)
![player bar](gate-a/player-bar-900.png)

The song list and the queue (no old picture): ![list](gate-a/list-and-queue.png)

Differences: the pages are empty (phase 4); the bar has no speed, sleep, full player, dislike or download buttons (R5.1); the app icon is a red square with a "Y"; the three window buttons are not in the old pictures; with nothing playing the new bar still shows its buttons.

## What was hard

Nothing blocked. Page topics arrive wrapped (`PageValue<T>`); the first try read them bare, so the search never started a song.

## What is risky

1. **Memory after skips** grows from 184 to 239 MB and it is not known whether Java's heap, libmpv or pictures. Look before Midway (`jcmd` reports, as `desktop/tools/measure.ps1 -Diag`).
2. **Processor while minimised is as high as in 1.5.0.** Nothing is drawn then, so it is the Java and libmpv half, which is the same code as before. The target may not be reachable without R8.2 and R8.4, or at all.
3. While playing, the window adds about 2.6 % of a core for 3.5 frames a second: every frame draws the whole window and clips to the bar. Keeping the parts behind as a picture would cut it.
4. Numbers from a hidden desktop may differ on the screen.
5. The library list builds its own visible rows until R3.2 makes real lists.
6. Sign-in with WebView2 (R2.9) still waits for the owner's try.

## What the owner must try

1. Run it (with sound, quiet at first; it searches "Kevin MacLeod" and plays):

```powershell
cargo run --release --manifest-path "D:\Rie\Claude\Yuma Desktop\desktop\rust\Cargo.toml" -p yd-app --features dev-tools -- --play "Kevin MacLeod"
```

2. Move, snap, maximise, minimise and close the window. Try the round buttons.
3. Click play, next, the seek bar (drag it), the volume bar (drag it), the heart, the queue button.
4. Space, the arrows, Ctrl+Q, Alt+Left, the mouse's back button. The keyboard's media keys.
5. Does smooth movement and text look right on your screen?
6. The sign-in check (command in `PROGRESS.md`, "Handover from R2.9").
7. Say yes to a measuring run on the screen (about 10 minutes, silent, don't use the PC meanwhile):

```powershell
powershell -ExecutionPolicy Bypass -File "D:\Rie\Claude\Yuma Desktop\desktop\rust\tools\measure.ps1" -Out "$env:TEMP\yuma-measure" -Visible
```

## Then

Opus review, then the owner decides whether to go on with phase 3.
