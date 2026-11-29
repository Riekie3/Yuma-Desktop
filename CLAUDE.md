# Yuma Desktop — rules for every session

This folder is a fork of **MuwMx/YumaPlayer** (Android, Kotlin, GPL-3.0). We are adding a **Windows desktop app ("Yuma Desktop")** next to it. Read these two files before doing anything:

1. `docs/desktop/DESKTOP-PLAN.md`: what we build and why (all decisions are final unless the owner changes them).
2. `docs/desktop/TASKS.md`: the ordered task list. **Work on the first unchecked task only**, unless the owner names another.

## Working style
- Report progress in plain words, without jargon.
- Give a short status update after each task, and push to GitHub after each task (not one big batch at the end).

## Layout
| Path | What | May I edit? |
|---|---|---|
| `desktop/` | **All new desktop code**: its own standalone Gradle build (`desktop/settings.gradle.kts`); the app module is `desktop/app/` (code in `desktop/app/src/main/kotlin/app/yumadesktop/`) | Yes |
| `docs/desktop/` | Plan, tasks, measurements, decisions log | Yes |
| `CLAUDE.md` (this file) | Rules | Only when the owner changes a rule |
| `core/`, `core/innertube/`, `lyrics/*`, `lastfm/`, `canvas/`, `spotifycore/`, `shazamkit/`, `flaccore/` (not used: lossless is out), `moriextractor/`, `morideobfuscator/`, `cipher-api/` | Upstream **pure-JVM** modules, used by the desktop build as-is | **No.** If a change is truly needed, keep it minimal, mark it `// YUMA-DESKTOP:` and log it in `docs/desktop/UPSTREAM-CHANGES.md` |
| `app/`, `designsystem/`, `database/`, `addons/`, `core/audio-dsp/`, `morideobfuscator-quickjs/` | Upstream **Android** code | **Never edit.** To reuse code, **copy** it into `desktop/` and put a header comment: `// Ported from <upstream path> @ <commit>` |
| Root `settings.gradle.kts`, `build.gradle.kts`, `gradle/` | Upstream Android build | Never edit; the desktop build reads `gradle/libs.versions.toml` read-only |

Git remotes: `upstream` = MuwMx/YumaPlayer (pull only, never push), `origin` = Riekie3/Yuma-Desktop (public). Work on `main`. To take upstream updates: `git fetch upstream && git merge upstream/main`, then run the desktop build and tests.

## Hard rules (never break)
1. **No lossless streaming sources.** Do not port or wire up `flaccore`'s Qobuz ("qbdlx") token pool, Monochrome relays, or any Qobuz/Tidal source. Local FLAC files are OK.
2. **No secrets in git.** No API keys, tokens, cookies or passwords in code, config, tests or commit messages. Keys (Last.fm etc.) are entered by the user in Settings and stored in `%APPDATA%\YumaDesktop`. Never port upstream's `BuildConfig` token fields, and never port `store_guard`.
3. **No IP rotation** or other rate-limit evasion features.
4. **Keep GPL-3.0.** Keep upstream copyright headers in copied files; the About screen and README credit YumaPlayer, ArchiveTune, Metrolist and SimpMusic. Show "unofficial, not affiliated with YouTube, Google or Spotify".
5. **Lightweight targets** (plan §7): installer ≤ 90 MB, RAM while playing ≤ 300 MB, window ready ≤ 2 s, smooth 60 fps scrolling, ~0% CPU when paused. Don't add a dependency over ~5 MB without logging why in `docs/desktop/DECISIONS.md`.
6. **Nothing heavy on the UI thread.** Network, database and decoding work uses coroutines on `Dispatchers.IO`/`Default`.
7. **Don't fake success.** If a build, test or "done check" fails, say so and show the error. Never mark a task done without running its done check.

## Tech stack (desktop)
- Kotlin JVM 21, **Compose Multiplatform (desktop)**, Material3
- DI: **Koin**. Settings: **DataStore Preferences** (KMP). Database: **Room KMP** + bundled SQLite. Images: **Coil 3**
- Network: Ktor + OkHttp (same as upstream modules)
- Playback: the `PlayerEngine` interface in `app.yumadesktop.player`. The implementation is chosen in task 0.6 (default **libmpv via JNA**)
- Login / PoToken: Chromium (KCEF) **downloaded on demand at first login**, not bundled, plus a manual "paste cookie" fallback
- Package: `app.yumadesktop`. Data folder: `%APPDATA%\YumaDesktop`

## How to work a task
1. Read the task in `TASKS.md` and the plan sections it links.
2. Make the change inside `desktop/` (or `docs/desktop/`).
3. Build and test: `cd desktop` then `./gradlew build` (PowerShell: `.\gradlew.bat build`). Run the app with `./gradlew :app:run` when the task has a visual check.
4. Run the task's **Done check**. For UI tasks, launch the app and take a screenshot.
5. Tick the box in `TASKS.md`, adding one line of notes (and any measurement) under it.
6. Commit with a clear message (`desktop: <what>`) and `git push origin main`.
7. Tell the owner in 2–4 plain sentences what now works and what's next.

Tasks marked **[Opus]** are hard (stream deciphering, login, player engine, packaging). If you are not running at Opus / high effort, stop and tell the owner to switch model before starting that task.

If a task is blocked (library doesn't support Windows, version conflict, etc.), don't invent a workaround that breaks a hard rule. Write the problem and 1–2 options in `docs/desktop/DECISIONS.md` and ask the owner.
