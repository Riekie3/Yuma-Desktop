# Performance measurements

Targets (DESKTOP-PLAN.md §7): installer ≤ 90 MB · RAM while playing ≤ 300 MB · window ready ≤ 2 s · 60 fps scrolling · ~0% CPU when paused.

| Date | Task | Build | Installer | RAM playing | Startup | Idle CPU | Scrolling | Notes |
|---|---|---|---|---|---|---|---|---|
| 2026-11-29 | 1.4 | dev run (`:app:run`, not packaged) | – | – | 2.8 s (2.8–3.1 s, 3 runs) ⚠️ | – | – | Over the 2 s target; was about 2.2 s at 1.1 with an empty window. Packaged-build speed-ups (AppCDS, shrinking) come in Phase 8; re-measure there |
| 2026-11-29 | 1.6 | dev run (`:app:run`, not packaged) | – | – | 3.2 s (3.1–3.3 s, 3 runs) ⚠️ | – | Off-screen CPU rendering of search results: median 2.6 ms, p95 5.8 ms, max 11.9 ms per frame, 0 of 360 over 16.7 ms | Startup keeps growing (2.2 → 2.8 → 3.2 s) and is over the 2 s target. The real window was not scrolled by hand |
| 2026-11-30 | 2.14 | packaged app folder (`createDistributable`, same as the v0.1.0 zip) | zip 121 MB (no installer yet) ⚠️ | 321–349 MB ⚠️ | 3.2 s (2.9–3.5 s, 12 runs) ⚠️ | 0.01% of the PC paused (0.1–0.2% of one core) ✅ | – | Details below. Startup and RAM over target; idle CPU on target |
| 2026-12-01 | 4.2 | packaged app folder, PoToken check run | – | 481 MB highest, + 63 MB browser helpers ⚠️ | – | – | – | Only when tokens are made: the browser (Chromium) starts inside the app and stays until it closes. Songs that visionOS serves (normally all of them) do not start it. See DECISIONS.md "4.2" |
| 2026-12-01 | 5.16 (not finished) | packaged app folder, 0.3.0; "with archive" = the class archive added in this task | zip 151 MB (no installer yet) ⚠️ | 392–432 MB (0.3.0) ⚠️; 311–313 MB with settings tried but not yet switched on ⚠️ | 4.5 s without, 2.8 s with archive (same session) ⚠️ | 0.02–0.03% of the PC paused ✅ | not measured yet | Paused partway; details and what is left below |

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

## Check #2 (task 5.16) — started 2026-12-01, paused, not finished

**PC:** the same laptop as 2.14, power plan "Silent", on mains power. Other projects' programs were
running; processor load was between about 6% and 54% depending on the run, noted per table.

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
Java's own breakdown after the skips: about 305 MB committed (object memory 82 MB, of which 48 MB
used; class data about 80 MB; memory housekeeping 64 MB; compiled code 38 MB).

### Start-up (start of the program to the first picture)

| Run | 0.2.0 | 0.3.0 |
|---|---|---|
| 8 rounds in turn, load about 54% (median) | 6.3 s | 7.0 s |

| Setting (0.3.0, 7 rounds in turn, load about 16%) | Median | From the app's own start |
|---|---|---|
| As released | 4.5 s | 3.9 s |
| Class archive | 2.8 s | 2.4 s |
| Class archive + quick compiler only (`-XX:TieredStopAtLevel=1`) | 2.5 s | 2.0 s |
| Class archive + OpenGL drawing (`-Dskiko.renderApi=OPENGL`) | 2.6 s | 2.1 s |
| Class archive + memory settings (below) | 2.8 s | 2.3 s |

### Memory settings tried (short walk: search, play, 15 skips; held about 28 s; load 6–31%)

"Memory settings" = `-Xmx384m -XX:ParallelGCThreads=4 -XX:ConcGCThreads=1`.

| Setting | Skipping (average) | Playing after the skips (average) |
|---|---|---|
| As released | 371 MB | 391 MB |
| Class archive | 340 MB | 335 MB |
| Class archive + memory settings | 329 MB | 347 MB |
| … + quick compiler only | 298 MB | 313 MB |
| … + 64 MB graphics cache limit (`-Dskiko.gpu.resourceCacheLimit=64M`) | 292 MB | 311 MB |

One run each. The best two are close to the 300 MB target but still over it while playing.

### What changed in the code
- `./gradlew :app:createDistributable` now prepares the class archive (`classArchive` in
  `app/build.gradle.kts`): Java's own part is made during the build (12 MB), the app's part
  (`app/yuma.jsa`, 68 MB) is written by the app when it first closes, which makes that close about
  3 s longer. The preview zip leaves `yuma.jsa` out.
- Built app checked once: first start closed normally and wrote the archive; second start took
  2.1 s from the app's own start; after moving the folder it started normally in 3.4 s.
- Measuring tools: `-Dyuma.perfShort`, `-Dyuma.perfScroll=<folder>` (`PerfScroll.kt`), and
  `tools/measure.ps1` now gets past the first-run setup screen before timing.

### Open (to finish 5.16)
1. **Scrolling not measured.** `PerfScroll.kt` compiles but has never been run.
2. **Memory over target.** Decide on the memory and compiler settings; "quick compiler only" may make
   scrolling less smooth, so measure scrolling with it before switching it on.
3. **Start-up over target** (2 s). Next: time the steps before the window and create services later.
4. **Moved folder:** Java does not write a new archive after the folder is moved; it ignores the old
   one, so the speed gain is lost until `app/yuma.jsa` is deleted. Probably the same after copying a
   new version over an old folder (not tried). The app could delete an out-of-date file itself.
5. **Slow first start once:** the first start of a freshly copied build took 35 s to the first
   picture (another time 46 s, another time 3.6 s). Cause unknown; antivirus checking new files is a
   guess. Compare with a build without the archive.
6. Preview zip not rebuilt or checked with this change. In Phase 8 an installed app may not be able
   to write into its own folder, so the archive would need another place.
