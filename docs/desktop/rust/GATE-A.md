# Gate A: the shell plays a song

Written 2026-12-25 after session 8. Branch `rust-rebuild`. Nothing is released, `main` is untouched. The sections up to "What the owner must try" are as session 8 left them; newer numbers and fixes are in "Opus review".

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

## Opus review

Done 2026-12-25 on commits `29393e50` and `332bd805`. `check.ps1`: ALL GREEN (189 Rust, 450 Kotlin). Everything ran on a hidden desktop, silent.

### Advice: go on with phase 3

The build is sound where it is hard to change later: the bridge, the threads, starting and stopping, the window. The memory targets are met with songs from files and look within reach with streamed ones. The processor is still over, with a known cause and named steps. Conditions:

1. Repeat the standard measurement with streamed songs when YouTube answers again (see "How the numbers were taken").
2. Nobody has yet seen, heard or clicked the program. "What the owner must try" below still stands, best **before** session 9.
3. The processor targets are not met, and minimised will not be met without a smaller or calmer libmpv (R8.3, R8.4). If the owner sees 1.5 % as a must, try R8.4 early.

### Numbers

| Measure | Target | Session 8, streamed | Now, songs from files | |
|---|---|---|---|---|
| Memory, start page | ≤ 130 MB | 90 MB | 91 MB | met (Home is still empty) |
| Memory, library list | | 105 MB | 107 and 120 MB (two runs) | |
| Memory, playing | ≤ 170 MB | 184 MB | **159 MB** | met |
| Memory, paused | | 182 MB | 159 MB | |
| Memory after 15 skips | ≤ 190 MB | 239 MB | **160 MB** | met |
| Processor, playing (one core) | ≤ 2.5 % | 5.2 % | **3.2 to 3.4 %** | missed, better |
| Processor, minimised (one core) | ≤ 1.5 % | 2.6 % | **3.1 %** (2.6 % by thread counters) | **missed, no better** |
| Processor, paused | about 0 | 0.5 % of a core | 0.5 % of a core (0.03 % of the PC) | nearly |
| Window visible | ≤ 0.7 s | 0.30 s | 0.30 s (middle of 5) | met |
| Frames a second: playing / else | | 3.5 / 0 | 1.0 / 0 | |
| Private bytes: start / playing / after skips | | 151 / 258 / 313 MB | 154 / 231 / 233 MB | |

The same short run with **streamed** songs, library opened first, 8 skips, thread counters (more exact for short work than Windows' own):

| Streamed | Before the fixes | After most of them |
|---|---|---|
| Memory, playing | 179 MB | 157 MB |
| Memory, after 8 skips | 201 MB | 173 MB |
| Processor, playing (one core) | 4.1 to 4.4 % | 3.45 % |
| Processor, minimised | 2.55 % (another run, library not opened) | 2.33 % |

**How the numbers were taken.** The standard run was repeated on the final code, but YouTube refused every song (`bot_check` in the window log), so nothing played. That run was thrown away except for the start (0.30 s, 91 MB) and the library (107 MB). It was not tried again: probably too many requests from this PC today, but that is not proven. Instead `measure.ps1` ran the same steps and the same 60 s holds with made-up downloaded songs (a 4-minute Opus file, invented lyrics). So the "now" column has **no streaming, no covers and no lyrics look-ups**, and is not a like-for-like comparison with session 8. The second table is, but it is shorter and older than the last two small fixes (seek bar, position messages).

Where the processor goes, songs from files, thread counters: playing 3.1 % after settling: libmpv 1.6 %, Kotlin and Java 0.8 %, window 0.4 %, graphics driver 0.2 %, the rest small. Minimised 2.6 %: libmpv 1.8 %, Kotlin and Java 0.6 %, graphics driver 0.2 %, window 0. **So libmpv alone is over the 1.5 % target**, and nothing in our own code can bring it under.

### Found and fixed

| What | Effect |
|---|---|
| Every message from the Kotlin side redrew the whole window | Only the areas that changed are drawn |
| The 5,000-song list stayed watched for ever after one visit to the library | About 15 MB of Java memory; now let go when the page closes, and Java tidies up 3 s later |
| The position was passed on for each of libmpv's reports, and sent to the window though its own clock was right | At most every 100 ms inside (`CalmEngine.kt`), and sent only when the clock is over 40 ms off |
| The moving seek bar made covers elsewhere count as gone and stopped their loading | Covers are worked out for the whole window |
| **Closing waited up to 3 s before saving the queue, and the window ends the program after 3 s** | The queue and history are saved first |
| `stopped` was not sent when closing failed | Always sent |
| A message that could not be read was quoted in the log (it can hold a cookie or a proxy password) | Not quoted; test added (not seen to fail before the fix) |
| A development build wrote `window.log` into the installed app's folder before refusing it | Refused before anything is written; test added |
| A paused window stayed blank after a display reset (Win+Ctrl+Shift+B) | Everything is drawn again. **Not tried with a real reset** |
| The volume bar could jump back while held | Fixed |

The growth after skips was about 5 MB of compiled Java code and 12 to 13 MB in libmpv, network and graphics driver. It was the same after 8 and 15 skips, so it does not look like a leak; an hour-long run has not been made.

### Open, and where to fix it

1. **A `sub` number must never be used again** for another topic or other arguments: a late value of the old one can arrive after the new one. Phase 4: a new number for every page opened.
2. The 5,000 songs are read as JSON on the window's thread, twice over (first as a tree). Time not measured. Do it off that thread, or typed, in R3.2 or R4.7.
3. `glass.rs` never drops the strips of panels that are gone: graphics memory grows once pages use glass (R3.4).
4. `webview.rs` loses an event raised while another is being handled, such as "browser gone". Use a queue (R7.1).
5. If Java cannot start, the window closes without a word; signing out of Windows does not save the queue. Both planned (R7.4, R7.5).
6. If Windows refuses one wake-up message (its queue is full), the window is never woken again. Very rare; small fix in `inbox.rs`.
7. After a click on the seek bar it can flick back until the Kotlin side answers (R5.1).
8. The next songs' lyrics are fetched from up to 8 services when a song starts, as in 1.5.0. Look at the cost in R8.3.

### Looked at and found good

The bridge rules of plan 4.5; borrows, resizing, lost device, covered window and the `unsafe` blocks in the window code; the stand-ins against their originals; `Services.kt` against `AppModule.kt` and `Main.kt`; constants written twice; folders against `main` (only the allowed ones, plus the two lines in `desktop/settings.gradle.kts`); no secrets in logs or messages after the fix above.

Pictures: very close to 1.5.0. Small differences: the line under Settings and the texts below it sit about 8 px higher, shuffle and repeat are brighter when off, the seek track differs by 1 to 3 px and in colour, the "Y" icon, empty pages without their sentence.

### Not looked at in depth

Text, layout, canvas, picture decoding and paths in `yd-ui`; part of `interact.rs`; `texts.rs` and `messages_*`; the bridge examples; the "done when" lines of `RUST-BUILD.md` one by one.

## Then

The owner decides whether to go on with phase 3.
