# Performance measurements

Targets (DESKTOP-PLAN.md §7): installer ≤ 90 MB · RAM while playing ≤ 300 MB · window ready ≤ 2 s · 60 fps scrolling · ~0% CPU when paused.

| Date | Task | Build | Installer | RAM playing | Startup | Idle CPU | Scrolling | Notes |
|---|---|---|---|---|---|---|---|---|
| 2026-11-29 | 1.4 | dev run (`:app:run`, not packaged) | – | – | 2.8 s (2.8–3.1 s, 3 runs) ⚠️ | – | – | Over the 2 s target; was about 2.2 s at 1.1 with an empty window. Packaged-build speed-ups (AppCDS, shrinking) come in Phase 8; re-measure there |
| 2026-11-29 | 1.6 | dev run (`:app:run`, not packaged) | – | – | 3.2 s (3.1–3.3 s, 3 runs) ⚠️ | – | Off-screen CPU rendering of search results: median 2.6 ms, p95 5.8 ms, max 11.9 ms per frame, 0 of 360 over 16.7 ms | Startup keeps growing (2.2 → 2.8 → 3.2 s) and is over the 2 s target. The real window was not scrolled by hand |
| 2026-11-30 | 2.14 | packaged app folder (`createDistributable`, same as the v0.1.0 zip) | zip 121 MB (no installer yet) ⚠️ | 321–349 MB ⚠️ | 3.2 s (2.9–3.5 s, 12 runs) ⚠️ | 0.01% of the PC paused (0.1–0.2% of one core) ✅ | – | Details below. Startup and RAM over target; idle CPU on target |
| 2026-12-01 | 4.2 | packaged app folder, PoToken check run | – | 481 MB highest, + 63 MB browser helpers ⚠️ | – | – | – | Only when tokens are made: the browser (Chromium) starts inside the app and stays until it closes. Songs that visionOS serves (normally all of them) do not start it. See DECISIONS.md "4.2" |
| 2026-12-01 | 5.16 | packaged app folder, 0.3.0 + Java options | zip 151 MB (no installer yet) ⚠️ | 338–346 MB, short walk ⚠️ | 3.5 s (3.3–3.9 s, 7 runs) ⚠️ | 0.02–0.03% of the PC paused (before the options) ✅ | playlist smooth; first scroll of Home stutters (9% of the time under 60 fps) ⚠️ | Details in "Check #2" |
| 2026-12-02 | 8.2 | release app folder (`createReleaseDistributable`: ProGuard, one jar), with the quick-start file | app folder 290 MB + 75 MB quick-start file (installer: 8.3) ⚠️ | – | **1.62 s (1.48–1.74 s, 7 runs)** ✅; first start before the file exists 2.77 s | – | – | Details in "Task 8.2". Full libmpv kept (owner) |
| 2026-12-02 | 8.3 | installers of the release build (`packageReleaseMsi`, `packageReleaseExe`) | **MSI 154.8 MB, EXE 155.4 MB** ⚠️ (target 90 MB); installed 289 MB, 365 MB once the quick-start file exists | – | installed app: 1.37 s with the quick-start file (one run) | – | – | Full libmpv kept (owner, 8.2): libmpv 117 MB, runtime 79 MB, app 94 MB. See DECISIONS.md "8.3" |
| 2026-12-02 | 8.6 | **final check**: the installed release build (MSI of 8.3, per user) | MSI 154.8 / EXE 155.4 MB ⚠️ | 364–398 MB (walk), 395–415 MB (1-hour soak) ⚠️ | **1.48 s (1.37–1.69 s, 7 runs)** ✅ | 0.06% of the PC paused and visible, 0.04–0.31% minimised ✅ | playlist smooth ✅; first scroll of Home stutters (10% of the time over 17.5 ms) ⚠️ | Details in "Final check (task 8.6)". Soak growth +13 MB ✅ |

## 2.14 — Performance check #1 (2026-11-30)

**How:** `desktop/tools/measure.ps1` runs the packaged app (`./gradlew :app:createDistributable`, the same files as the v0.1.0 preview zip) with its own data folder. `-Mode startup` opens and closes it 7 times. `-Mode states` uses the app's `-Dyuma.perfRun` walk-through (`PerfRun.kt`, silent): start page, search results, playing (window shown, then minimised), 15 skips 8 s apart, playing again, paused (shown, then minimised). Each state settles for 20 s and is then measured for 60 s, sampling every 2 s. Memory is the app process's **private working set** (RAM only it uses, what Task Manager shows as "Memory"); the small launcher process (about 2 MB) is included. CPU is the process's CPU time over the state.

**PC:** Intel i7-10875H (8 cores, 16 threads), 32 GB RAM, RTX 2080 Super Max-Q, SSD, Windows 11. Other programs were running, so startup varied from run to run (two sets of runs gave medians of 3.2 s and 3.5 s).

### Results

| State | RAM average | RAM highest | CPU (one core) | CPU (whole PC) |
|---|---|---|---|---|
| Start page, nothing played yet | 258 MB | 269 MB | 2.2% | 0.14% |
| Search results shown | 282 MB | 282 MB | 0.3% | 0.02% |
| Playing, window shown | 321 MB | 326 MB | 11.3% | 0.70% |
| Playing, minimised | 325 MB | 327 MB | 10.1% | 0.63% |
| Skipping a song every 8 s | 333 MB | 348 MB | 16.3% | 1.02% |
| Playing after 15 skips | 349 MB | 349 MB | 5.5% | 0.35% |
| Paused, window shown | 349 MB | 349 MB | 0.19% | 0.01% |
| Paused, minimised | 348 MB | 348 MB | 0.08% | 0.01% |

**Startup** (start of the program to the first frame of the window, 7 runs): median 3.2 s, 2.9–3.4 s. About 0.4 s passes before the app's own code runs, and 2.8 s from there to the first frame.

**Against the targets:**
- RAM while playing ≤ 300 MB: **over**, 321–349 MB (it grows over the session, mostly code and native memory; Java's own object memory stayed at 48 MB).
- Window ready ≤ 2 s: **over**, 3.2 s.
- ~0% CPU when paused: **met**, 0.01% of the PC. Playing uses about 10% of one core whether the window is shown or not.
- Installer ≤ 90 MB: not measured yet (no installer until Phase 8). The preview zip is 121 MB, mostly libmpv (116 MB unpacked).
- 60 fps scrolling: checked off-screen at 1.6; a real-window check is in task 5.16.

### Top 3 causes: startup

1. **No class-sharing archive (about 1 s).** The trimmed Java runtime has no archive, so all ~9,700 classes are read and checked from the jars on every start. Tried on a copy of the app: an app class-sharing archive (`-XX:+AutoCreateSharedArchive`, after a base archive made with `-Xshare:dump`) brought startup to **2.4 s (2.3–2.4 s, 5 runs)**, against 3.2–3.5 s without. The base archive alone did not help. Cost: a 56 MB archive file (before compression), and the first start builds it (29 s). Planned for Phase 8 packaging (plan §7).
2. **Window and graphics setup (about 1.4 s).** From a class-load trace: the window code starts at 0.9 s, Direct3D at 1.3 s, but the first screen code (Material3, `AppShell`) only at 2.7 s; the first frame follows at about 3.3 s. Not broken down further yet; to check: OpenGL instead of Direct3D, and opening the window before anything else.
3. **Services built before the window (about 0.7 s).** Between `main` (0.15 s) and the window (0.9 s), the app reads settings, applies network settings, and creates the YouTube client, HTTP clients, image loader, player controller, SponsorBlock and sleep timer on the main thread. The YouTube connection and secure-connection code (about 750 classes) load at the same time in the background, competing for the CPU. Fix: open the window first and create these when first needed.

### Top 3 causes: RAM (Java's own breakdown when playing after the skips: 253 MB)

1. **Code and class data, about 130 MB:** class metadata 62 MB, names 28 MB, class space 9 MB, compiled code 32 MB. It comes from about 9,700 loaded classes (Compose 2,250, secure connections 750, Ktor 480, colour-theme library 390 and so on). It grew by about 20 MB during the session as more code was compiled. Possible fixes: the class-sharing archive (shared pages are not private memory), fewer libraries loaded at start, and a smaller compiled-code cache.
2. **Java memory housekeeping, 63 MB, for only 48 MB of objects.** No memory limit is set, so Java plans for a quarter of this PC's RAM (8 GB) and 16 threads. Tried (one 75 s run each, playing): `-Xmx384m` used **285 MB instead of 303 MB**. The simpler Serial collector used more (355 MB), so it is not the answer. Planned: set a limit (plan §7 says `-Xmx384m`) and tune the collector in Phase 8.
3. **Memory outside Java, about 100 MB:** graphics (Skia, Direct3D), the window, and libmpv with its FFmpeg decoders. Not broken down yet.

Java's objects stay small (48 MB heap; 64 MB image cache limit, not reached). These measurements did not show a leak, but memory grew from 258 to 349 MB over 11 minutes. Watch this in a longer run in task 5.16.

Raw data (CSV and jcmd reports) was kept locally, not in git.


## Check of the 0.2.0 preview (2026-11-30, task 3.8)
Same PC and script (`tools/measure.ps1`); playing states held 30 s, all silent.

| What | Result | Target |
|---|---|---|
| Start to first picture, 0.2.0 (two runs of 7, median) | 4.2 s and 3.8 s | 2 s |
| Start to first picture, 0.1.0, measured the same hour | 3.4 s | 2 s |
| Memory while playing (private working set) | 337–350 MB | 300 MB |
| Memory on the start page | 253 MB | – |
| Processor while paused (share of the PC) | 0.01–0.04 % | about 0 % |

0.2.0 started about 0.4–0.8 s slower than 0.1.0 in that check, so the owner asked for it to be
fixed before publishing.

### Fix: the database waits for the window
The history recorder, the saved queue and the blocked-artist watcher now start once the first
picture is up, and the database no longer reads anything just by being created. Builds were then
started in turn, 12 rounds each time, so that the PC's ups and downs hit all of them alike
(medians, start to first picture):

| Round | 0.1.0 | 0.2.0 before the fix | 0.2.0 with the fix |
|---|---|---|---|
| 1 (with temporary timing lines in both 0.2.0 builds) | 3.54 s | 3.87 s | 3.61 s |
| 2 (the final zip) | 3.14 s | – | 3.24 s |

What is left over 0.1.0 is about 0.1 s. The 2 s target is still missed by both (causes above).
Where the time goes in 0.2.0 (one timed run of 7, medians): Java and the services before the
window about 0.85 s, creating the window about 1.6 s, the first page and picture about 0.9 s.

## Check #2 (task 5.16, 2026-12-01)

**PC:** the same laptop as 2.14 (screen at 300 Hz), power plan "Silent", on mains power. Other
projects' programs were running; processor load is noted per table where it was high.

**How:** as in 2.14 (`tools/measure.ps1`, silent playback), plus a scrolling check: with
`-Dyuma.perfScroll=<folder>` the app turns the mouse wheel over its own window, on Home and on a
500-song playlist, and logs every frame's time (`PerfScroll.kt`).

### Against the targets (final build)

| Target | Result | |
|---|---|---|
| Window ready ≤ 2 s | 3.5 s (3.3–3.9 s, 7 runs) | **over** |
| Memory while playing ≤ 300 MB | 338–346 MB (short walk: search, play, 15 skips) | **over** |
| About 0% processor when paused | 0.02–0.03% of the PC (measured on 0.3.0, not repeated) | met |
| Smooth 60 fps scrolling | playlist smooth; Home smooth after the first pass; the first pass stutters | **partly** |
| Installer ≤ 90 MB | no installer yet (Phase 8); the 0.3.0 zip is 151 MB | **over** |

The final build is 0.3.0 plus the Java options `-Xmx384m -XX:ParallelGCThreads=4
-XX:ConcGCThreads=1 -XX:TieredStopAtLevel=1`.

### Scrolling (one run each; one wheel notch every 50 ms or so)

| Part | Frames over 17.5 ms, share of the time: without the options / with | Longest frame: without / with |
|---|---|---|
| Home, first time | 12.4% / 9.0% | 119 / 94 ms |
| Home, again | 2.7% / 3.0% | 41 / 32 ms |
| 500-song playlist, first time | 0.6% / 0.1% | 57 / 32 ms |
| 500-song playlist, again | 0.0% / 0.1% | 10 / 25 ms |

Half of all frames took 3.4–4.8 ms or less. The stutters on Home come while its rows are built for
the first time.

### Start-up (settings tried on the 5.16 build, 7 rounds in turn, load 1–7%)

| Setting | Start of the program to first picture (median) | From the app's own start |
|---|---|---|
| As 0.3.0 | 3.7 s | 2.9 s |
| Java's own ready-made class file | 3.7 s | 3.0 s |
| … + quick compiler only | 3.3 s | 2.6 s |
| … + memory settings | 3.6 s | 3.1 s |
| … + both | 3.5 s | 2.7 s |
| Final build: both, without the file (7 runs) | 3.5 s | 2.8 s |

### Quick-start file written by the app: rejected

| Build | First start of a new copy (from the app's own start) | Later starts |
|---|---|---|
| The app writes the class archive itself | 30.5, 30.9, 33.3 and 34.8 s | 1.9–2.1 s |
| Without it | 2.9 and 3.1 s | 3.3 and 3.6 s |

### Memory (short walk, one run each, held about 28 s, load 4–15%)

| Setting | Skipping (average) | Playing after the skips (average) |
|---|---|---|
| As 0.3.0 | 342 MB | 358 MB |
| Memory settings | 360 MB | 369 MB |
| Memory settings + quick compiler (final) | 338 MB | 346 MB |

The gain is small: the same 0.3.0 settings gave 391 MB in an earlier run, so runs differ by about
30 MB. With the class archive (since rejected) the walk gave 335 MB, or 313 MB with both settings.

### 0.3.0 as released, all states (60 s each, load not steady)

| State | RAM average | In 2.14 | CPU (whole PC) |
|---|---|---|---|
| Start page | 329 MB | 258 MB | 0.02% |
| Search results shown | 352 MB | 282 MB | 0.04% |
| Playing, window shown | 416 MB | 321 MB | 0.45% |
| Playing, minimised | 432 MB | 325 MB | 0.34% |
| Skipping a song every 8 s | 399 MB (474 highest) | 333 MB | 1.38% |
| Playing after 15 skips | 392 MB | 349 MB | 0.29% |
| Paused, window shown | 395 MB | 349 MB | 0.03% |
| Paused, minimised | 395 MB | 348 MB | 0.02% |

Memory is worse than in 2.14. Part of it is that the start page now loads Home from the internet.
Java's own breakdown after the skips: about 305 MB set aside (object memory 82 MB, of which 48 MB
used; class data about 80 MB; memory housekeeping 64 MB; compiled code 38 MB).

### Not measured: the final build in all states
The last full run was stopped. During its skips YouTube began answering "confirm you're not a bot"
and the test copy (signed out) could no longer play. The test runs had asked for about 150 songs
that day, plus many searches, which is the likely cause. Nothing was done to get around it. The
final memory figures above are from the short walk run before that. Later checks should ask
YouTube for less.

### Open (deferred by the owner: "further tuning we can do that later")
1. **Start-up, 3.5 s against 2 s.** Next: time the steps before the window and create services
   later. In Phase 8 an installer could build the class archive once on the user's PC.
2. **Memory, about 340 MB or more against 300 MB.** Run the full walk on the final build, and a
   longer session to see whether it keeps growing.
3. **First scroll through Home stutters.**
4. **Installer size:** 155 MB against 90 MB (8.3, re-measured in 8.6). Smaller only with an audio-only libmpv and/or LZMA packing; see DECISIONS.md "8.3".

## Task 8.2 (2026-12-02)

**How:** `tools/measure.ps1 -Mode startup -Runs 7` on a copy of the app folder in a folder with a space in its name (as when installed), same laptop as before. "Startup" is the start of the program to the first picture of the window.

| Build | Startup, median (range) | Before the app's own code | App code to first picture |
|---|---|---|---|
| Normal build, no quick-start file (same session) | 3.52 s (3.34–3.88) | 0.68 s | 2.78 s |
| Normal build + quick-start file | 2.27 s (2.16–2.52), 5 runs | 0.56 s | 1.69 s |
| … + graphics warm-up thread | 1.88 s (1.64–2.12) | 0.57 s | 1.35 s |
| **Release build (ProGuard, one jar) + file + warm-up** | **1.62 s (1.48–1.74)** | 0.30 s | 1.25 s |
| Release build, first start (no file yet) | 2.77 s (2.65–3.11) | 0.48 s | 2.39 s |

Tried on the normal build with the quick-start file, not kept: OpenGL drawing 1.91 s (5 runs), Direct3D on the built-in graphics chip 2.20 s, Java's own Direct3D switched off 2.41 s.

**Sizes (app folder, before an installer):**

| Part | Normal build | Release build |
|---|---|---|
| libmpv (player) | 117 MB | 117 MB |
| Java runtime | 79 MB | 79 MB |
| App code and libraries | 107 MB (151 jars) | 94 MB (one 73 MB jar, plus the Skia and ICU files) |
| Total | 303 MB | 290 MB |
| Quick-start file, written after the first start | 79 MB (52 s to build) | 75 MB (9 s to build) |

## Final check (task 8.6, 2026-12-02)

**What was measured:** the **installed** app (the per-user MSI of task 8.3, release build with ProGuard and the quick-start file), same laptop as before (i7-10875H, 32 GB, SSD, Windows 11, other programs running, so figures vary a little). Memory is the private working set of the app's processes, as in 2.14. Each run used its own data folder.

### Against the targets (plan §7)

| Target | Result | |
|---|---|---|
| Installer ≤ 90 MB | MSI 154.8 MB, EXE 155.4 MB (the GitHub-built 1.0.0 files are the same size: the earlier "147/148 MB" was the same bytes counted in MiB) | **over** (owner kept the full libmpv in 8.2; the real figure is higher than the 100–110 MB estimated at 0.6) |
| Memory while playing ≤ 300 MB | 364–398 MB in the walk (playing, minimised, after 15 skips); 395–415 MB over the 1-hour soak | **over** (was 338–346 MB at 5.16; start page 248 MB) |
| Window ready ≤ 2 s | **1.48 s** median (1.37–1.69 s, 7 runs). The first start of a fresh install, before the quick-start file exists (built 30 s after it), takes about 2.8 s | met (the first start of each version: not) |
| About 0% processor when paused | 0.06% of the PC paused and visible; paused and minimised 0.31% in the first walk and 0.04% in a repeat | met |
| Smooth 60 fps scrolling | playlist of 509 songs: 0.6% of the time over 17.5 ms the first time, 0.1% again (worst frame 32 ms). Home: 10.1% of the time over 17.5 ms the first time (p99 21 ms, 11 frames over 33 ms, worst 95 ms), 2.8% the second time (worst 29 ms) | **partly**: Home's first pass stutters, as at 5.16 |
| 1-hour playback soak, memory growth ≤ 50 MB | **+13 MB**: 395 MB (minutes 5–10) to 408 MB (last 5 minutes); highest sample 415 MB. 13 songs played, no errors or warnings in the log | met |

### Walk through the states (60 s each, silent playback)

| State | Installed app: memory avg / max (MB) | Processor, % of the PC | Copy without the quick-start file: memory avg / max |
|---|---|---|---|
| Start page | 248 / 248 | 0.06 | 263 / 263 |
| Search results | 255 / 255 | 0.05 | 268 / 268 |
| Playing, visible | 364 / 367 | 0.59 | 382 / 384 |
| Playing, minimised | 365 / 366 | 0.45 | 383 / 384 |
| 15 skips | 370 / 391 | 1.45 | 385 / 401 |
| Playing after the skips | 397 / 398 | 0.49 | 410 / 411 |
| Paused, visible | 396 / 397 | 0.06 | 409 / 410 |
| Paused, minimised | 399 / 403 | 0.31 | 407 / 407 (0.04%) |

The quick-start file does not cost memory (the copy without it used 10 to 18 MB more). Most of the step from 255 to 364 MB comes when the player (libmpv) and the song's picture and lyrics load. The rise since 5.16 comes from the features added after it (lyrics, scrobbling, update check, more screens).

### Soak (60 minutes, one song after another at volume 0, a sample every 30 s)

| Minutes | Memory avg (min–max, MB) |
|---|---|
| 0–5 (start) | 369 (132–399) |
| 5–10 | 395 (394–398) |
| 15–30 | 396 (389–401) |
| 30–45 | 404 (392–414) |
| 45–50 | 413 (408–415) |
| 55–60 | 408 (406–412) |

Average processor over the hour: 7% of one core, playing with the window visible.

### Fresh install and sign-in

- **Fresh install:** the MSI installed; the first start with a new data folder showed the first-run setup; after "finish setup" a song played; the quick-start file was built in 10 s (76 MB) and the next start used it; the app was uninstalled again afterwards.
- **Sign-in window: first found broken, then fixed.** On the installed release build the sign-in window check failed with "JCEF is not initialed yet". A fresh 268 MB download of the browser failed the same way, and so did the normal, unshrunk build: not ProGuard, not the Java options, not the graphics warm-up. Cause: the browser runtime reported itself started before Chromium had finished starting, and the first cookie clean-up came too soon; the faster start-up of 8.2 made the gap show. **Fixed:** it now waits for Chromium's own "initialised" signal (up to 30 s). Afterwards, on both the normal and the release build, 5 of 5 runs reached the sign-in page (Google's page loaded, status 200). Nobody signed in; signing in with a real account is the owner's to try.

### Open (needs the owner's decision)

1. Installer 155 MB against 90 MB (audio-only libmpv, about 40 MB less, and/or LZMA packing: see DECISIONS.md "8.3").
2. Memory while playing 364–398 MB against 300 MB.
3. The first scroll through Home stutters.

## Offline downloads (task 9.9, 2026-12-09)

**What was measured:** the release build (ProGuard, one jar) on the same laptop, its real window, silent, with its own data folder: `tools/measure.ps1 -Mode downloads`. One song plays (streamed) while 50 others are downloaded with covers and lyrics; the window is closed normally after 22, the program is stopped dead (as a crash would) after 36, and a third start finishes the queue. While songs arrive the "Downloaded" list is scrolled without a pause. Chrome was busy on the same PC (about two of 16 threads), and the connection was slow (a 10 MB test file came at 512 KB/s), so the 50 songs took about 6 minutes of downloading.

### Results

| Check | Result | |
|---|---|---|
| 50 songs, closed and crashed in the middle | 50 of 50 downloaded and whole, 50 with a cover, 50 with a lyrics answer, no half files, no queue left; the half-fetched songs went on from where they were (for example 2.9 MB in) | met |
| Playback while downloading | 375 s of sound in 378 s; the only gap was about 1 s while the next song was loaded | met |
| Memory (private working set) | playing before 330 MB; while downloading 332 to 367 MB on average, 375 MB at most; after 333 MB playing, 349 MB paused | downloading adds at most about 45 MB, none of it kept; **still over** the 300 MB target, as since 8.6 |
| Processor after the queue ended, paused | 0.53% of one core, 0.03% of the PC | met |
| Smooth scrolling of the list **while downloading** | frames over 17.5 ms: 10%, 20% and 29% of the time in the three runs (median 8 to 9 ms, p99 24 to 39 ms, worst 221 ms) | **missed** |
| Scrolling the same long list with downloading paused | 0.8% of the time over 17.5 ms (median 4.9 ms, p99 13 ms, worst 49 ms), 94 s | met |
| Scrolling the 50 downloaded songs afterwards | 0.9% (worst 19 ms), 6 s | met |
| Signed-in download | **not run**: the office network blocks music.youtube.com once WARP is off. The saved sign-in did open ("signed in: true"), then the search failed | open |

So the list itself is not the cost; fetching is. The slow spells are uneven (from 2% to 88% of a 10-second stretch), so other programs on the PC play a part too. Not tuned: which part of fetching costs (lyrics and cover work, the database writes, Java's memory clean-up) has not been found.

### The first run was not valid for the screen

The first 50-song run scrolled an empty page: the real window had never been given the downloads feature (see DECISIONS.md "9.9"). Its download results were the same (50 of 50, playback unaffected, memory 305 to 348 MB); its scrolling figures are not used.

### Start-up of 1.1.0

The installed 1.0.0 and a 1.1.0 build, started in turn 7 times each, both on the C: drive with their quick-start file: **1.64 s** median for 1.1.0 (1.50 to 3.19 s) and 1.72 s for 1.0.0 (1.48 to 3.60 s). Starts of 3 to 6 s seen earlier the same day were the same for both and came from the PC being busy.

## Crossfade, 10.2 (2026-12-10)

Measured in `CrossfadeMpvTest` (real libmpv, silent output): the test process had 238 MB with one player and 232 MB with two, i.e. the second player adds nothing measurable above the noise. **Not measured: the real app playing real songs with sound** (YouTube was blocked on this network without WARP); CPU of the 50 ms fade steps is one small task for the fade's few seconds.

## Audit after the glass look and the own title bar (2026-12-24)

**How:** the app's real window (normal build with the shipped Java options, 1200x780, same laptop, 300 Hz screen), a silent made-up tone, a made-up Home of 14 rows with local covers; no YouTube. States held 12 s, one run each, other programs busy on the PC, so small differences mean nothing. "Drawn by the processor" is Skia's software mode, which stands in for a PC without a working graphics chip. The glass runs always came first, so their first scroll also carries the warm-up.

| State | Graphics chip: glass / flat (% of one core) | Drawn by the processor: glass / flat |
|---|---|---|
| Playing, visible | 3.0 / 6.1 (noise) | 29.9 / 10.3 |
| Playing, **minimised** | 6.9 / 5.1, **still 4 frames a second** | 31.0 / 6.5, still 4 frames a second |
| Paused, visible | 0.7 / 1.2, 0 frames | 0.1 / 1.2, 0 frames |

- **The player itself** (libmpv, no window): 13 position updates a second, 1.1% of one core. The rest of the cost while playing is redrawing for the seek bar.
- **Scrolling Home, graphics chip:** first time 13.8% of the time over 17.5 ms (12 frames over 33 ms, worst 145 ms); afterwards 3 to 4%, none over 33 ms. The slow frames come one by one as new rows appear. Glass or flat makes no clear difference.
- **Scrolling Home, drawn by the processor:** about 25 to 33 frames a second with either look.
- **Colours of a new song:** 2 to 6 ms on the UI thread, twice while the full player is open.
- **Start-up and memory of this build were not measured.**

- **Japanese word list** (Latin letters for Japanese lyrics): 36 MB, kept until the app closes once one Japanese song has shown lyrics.

Possible improvements, by gain: stop the seek bar (and lyrics) while the window is minimised; prepare Home's next rows before they scroll in (Compose's cache window; its desktop scheduler exists in 1.12.2); use the flat look by itself when the processor has to draw; let go of the Japanese word list when it is not needed; work out a song's colours off the UI thread.

### Fixes after the audit (2026-12-24)

| # | Change | Measured | Verdict |
|---|---|---|---|
| 1 | The seek bar, the lyrics and the karaoke strip stop following the song while the window is minimised | Minimised while playing, graphics chip: **0 frames a second** and 2.6% of one core (was 4 frames and 5 to 7%). Visible again: 4 frames as before. Tried with the app's own minimise button | kept |
| 2 | Home prepared 600 dp ahead of what shows (Compose's cache window) | Two runs each, old and new in turn. First scroll, time over 17.5 ms: old 16.7 and 20.3%, new 17.2 and 18.4%; frames over 33 ms: old 11 and 13, new 11 and 15; worst: old 128 and 124 ms, new 93 and 118 ms | **no clear gain, taken out** |
| 3 | Flat look (no glass, no blur) when the processor has to draw | The real app, forced to software drawing, logs that it takes the flat look; with the graphics chip it does not. The gain is the audit's 30% against 10% of a core; not measured again | kept |
| 4 | The Japanese word list is let go after 5 minutes without use, followed by one memory clean-up | Off-screen: 43 MB in use with the list, 8 MB after letting go; memory held by Java 77 MB to 30 MB. Reading it again takes about 0.4 s, off the UI thread | kept |
| 5 | A new song's colour schemes are worked out beside the cover's colour, off the UI thread, and then looked up | Tests only; the time is the audit's 2 to 6 ms | kept |

Why 2 did not help was not looked into. Start-up and total memory of this build were still not measured.

### Start-up, memory and the first scroll of Home, checked before 1.4.0 (2026-12-24)

**Installed app** (the release build of 9f09ff92, still labelled 1.3.0), same laptop, on mains, `tools/measure.ps1`.

| Check | Now | 1.0.0 (task 8.6) | Target |
|---|---|---|---|
| Window ready, 7 runs | **1.71 s** median (1.64 to 1.86) | 1.48 s (1.37 to 1.69) | ≤ 2 s: met |
| Memory: start page | 252 MB | 248 MB | |
| Memory: playing (visible / minimised / after 15 skips) | 365 / 364 / 395 MB | 364 / 365 / 397 MB | ≤ 300 MB: **over**, unchanged |
| Processor, playing (share of the PC) | 0.18% | 0.45 to 0.59% | |
| Processor, paused | 0.06% | 0.06% | about 0%: met |
| First scroll of the real Home, time over 17.5 ms (two runs) | 12.5 and 10.7% (14 and 17 frames over 33 ms, worst 127 and 162 ms) | 10.1% (11 frames, worst 95 ms) | 60 fps: **missed**, about as before |
| Second scroll | 3.0 and 3.3% | 2.8% | |

States were held 30 s (60 s at 8.6), one walk each.

**Why the first scroll stutters.** A test build (not shortened or packaged like the release) scrolled a made-up Home three times: first, again, then after loading rows and pictures never seen before, while a second thread noted what the app was doing during each late frame. Two runs with the graphics chip:

| Pass | Late frames (25 ms or more), together | Classes Java loaded during them | Java compiling during them |
|---|---|---|---|
| First scroll | 1078 and 950 ms | 196 and 154 | 627 and 550 ms |
| Same rows again | 156 and 237 ms | 0 | 32 and 96 ms |
| New rows, app already warm | 467 and 308 ms | 0 | 23 and 20 ms |

So most of it is **Java's warm-up**: code that runs for the first time has to be loaded and compiled. It happens once per start. While busy, the app was building rows, laying them out, painting and measuring text; loading pictures was a small share, and the graphics card did not show up. Without covers there were fewer frames over 33 ms (6 against 15 to 21), and Java's fuller compiler (without `TieredStopAtLevel=1`) did not help (one run each).

**Not done.** A warm-up that draws rows out of sight after start might take some of it away. It would add work at start-up and memory, which is already over target, and the gain is not proven, so it was not built.

**Drawn by the processor** (no working graphics chip, test build, glass on): about 30 frames a second on all three passes, three quarters of the time painting the window. The app now takes the flat look there; scrolling in that state was not measured.
