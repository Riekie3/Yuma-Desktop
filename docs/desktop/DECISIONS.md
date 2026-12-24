# Decisions log

Results of spikes and any choice made during the work. Newest at the bottom. Format: `## <task id> — <title> (YYYY-MM-DD)`, then what was found, the options and what was chosen (and by whom, if it needed the owner).

## Plan-level decisions (2026-11-29, owner)
- Public release under GPL-3.0, repo Riekie3/Yuma-Desktop, app name "Yuma Desktop".
- Kotlin / Compose Desktop port (Rust/Tauri rejected for feature parity).
- v1 scope: see DESKTOP-PLAN.md §3 and §9.
- Lossless streaming sources (Qobuz token pool, Monochrome relays, own-account Qobuz) are permanently out.
- Player default: libmpv via JNA; vlcj as the fallback, decided by measurement in task 0.6.
- Login web view: KCEF downloaded on demand (not bundled), plus paste-cookie fallback.

## 0.3 — Upstream JVM modules build on Windows (2026-11-29)
- **Command:** `./gradlew :core:innertube:build` from the repo root, JDK 21.0.13 (Temurin), Gradle 9.6.1 (upstream wrapper), no Android SDK installed.
- **Result: FAIL (expected).** `buildSrc` compiled, then configuration stopped at the Android app:
  `A problem occurred configuring project ':app'. > SDK location not found. Define a valid SDK location with an ANDROID_HOME environment variable or by setting the sdk.dir path in ... local.properties`
- **Meaning:** the root build configures every module, including `:app` (Android), so no module can be built from the root without the Android SDK. Nothing in `core/innertube` itself was compiled or tested.
- **Decision:** no change. This confirms the plan: task 0.4 creates the standalone `desktop/` build that includes only the pure-JVM modules, so the Android SDK is never needed.

## 0.4 — Standalone desktop build (2026-11-29)
- `desktop/` is its own Gradle build (Gradle 9.6.1 wrapper copied from upstream). `settings.gradle.kts` includes the 16 pure-JVM upstream modules **by path under their upstream project names** (`:core`, `:core:innertube`, `:lyrics:kugou`, …) so their build files work unchanged. It uses the upstream catalog read-only as `libs` and adds `gradle/desktop.versions.toml` as `dlibs`.
- Not included: `flaccore` (lossless is out) and every Android module.
- Root `desktop/build.gradle.kts` declares the plugins `apply false` and adds upstream's `-Xconsistent-data-class-copy-visibility` flag to every module.
- Build output of upstream modules lands in their own `build/` folders (already git-ignored upstream).
- **Done check passed:** `cd desktop; .\gradlew.bat :core:innertube:build` → BUILD SUCCESSFUL with no Android SDK (compile + unit tests of `:cipher-api`, `:morideobfuscator`, `:core:innertube`). A full `.\gradlew.bat build` of all 17 modules also passes (only upstream warnings).

## 0.5 — Versions that work with Kotlin 2.4.0 (2026-11-29)
Kotlin stays at upstream's **2.4.0**; the Compose compiler is the Kotlin plugin of the same version. Every library below was checked in a throwaway module (`desktop/spikes/libcheck`, git-ignored): all resolved, compiled, and ran.

| Library | Version | Checked how |
|---|---|---|
| Compose Multiplatform (plugin + runtime) | 1.12.2 (newest stable; 1.13 is RC) | App window opens; off-screen render |
| JetBrains Material3 | 1.9.0 (newest stable; set explicitly because `compose.material3` is deprecated) | Rendered |
| Lifecycle ViewModel Compose (JetBrains) | 2.11.0 | Compiled |
| Koin core / compose / compose-viewmodel | 4.2.2 | Started Koin, resolved a value |
| Room (KMP, JVM) + KSP | 2.8.5 + KSP 2.3.14 | Created DB, inserted and read a row |
| SQLite bundled driver | 2.7.1 | Used by the Room check |
| DataStore Preferences core | 1.3.0 | Wrote and read a value |
| Coil 3 (compose + okhttp) | 3.6.3 | Rendered `AsyncImage` |
| Haze | 2.1.0 | Rendered `hazeSource` |
| kmpalette | 3.1.0 (from 2024: recheck in task 5.1) | Classes load |
| Compottie | 2.3.3 | Rendered a composition call |
| JNA + jna-platform | 5.19.1 | Loaded native |
| vlcj | 4.12.1 (5.x is milestones only) | Classes load (playback in 0.6) |
| KCEF | 2025.03.23 | Classes load (web view in 0.8) |
| kotlinx-coroutines-swing | 1.11.0 | App runs |

- KCEF pulls JOGL from the **JogAmp Maven repo**; added to `desktop/settings.gradle.kts` as `exclusiveContent` for `org.jogamp` only.
- **Screenshots:** the app's `-PsmokeShot=<png>` renders the window content **off-screen** (`ImageComposeScene`). A first attempt used a screen capture and picked up other windows on the owner's screen; that file was deleted immediately and screen capture is not used.
- **Done check passed:** `.\gradlew.bat :app:run -PsmokeTest=1 -PsmokeShot=...` → window "Yuma Desktop" shown at 1200×780 and closed itself.

## 0.7 — JS engine for stream deciphering (2026-11-29)
Test: `desktop/app/src/test/kotlin/app/yumadesktop/stream/CipherNetworkTest.kt`, run with `.\gradlew.bat :app:networkTest` (needs internet; downloads YouTube's public player script only, no media). Upstream `morideobfuscator` has no tests or saved fixture, so the check is live.

| Check | Result |
|---|---|
| Rhino engine on desktop (`rhinoEngineRunsFast`, a cipher-style fixture) | ✅ compile 141 ms, 100 calls in 58 ms total, max 37 ms |
| Mori runtime refresh (`MoriCipherRuntime`, current player **b485e332**) | ✅ READY in 2.2–3.7 s (download + compile) |
| Mori n-parameter transform | ✅ 0–1 ms per call; leaves `n` unchanged because the compiler judged it **not required** for this player |
| Mori signature decipher | ❌ "Signature transform is unavailable": the compiler's patterns don't find the routine in this player |
| NewPipe 0.26.3 fallback: signature timestamp | ✅ 20779 (0.7 s incl. download) |
| NewPipe 0.26.3 fallback: signature decipher | ❌ "Could not parse deobfuscation function" |

**Decision: keep Rhino; quickjs-kt is not needed.** The engine works and is fast. The two ❌ rows are **pattern-matching gaps in the upstream modules against YouTube's current player**, not a desktop or engine problem. The same code fails the same way on Android.

**Risk carried into task 2.2:** ciphered formats can't be deciphered right now. Upstream's default path (`ANDROID_VR` client, direct URLs, no signature) avoids this, so 2.2 must:
1. use direct-URL clients first, like upstream (`YTPlayerUtils`, `preferredStreamClient = ANDROID_VR`);
2. treat signature deciphering as a fallback that may be unavailable;
3. before 2.2, `git fetch upstream` and merge: upstream (or a newer NewPipe Extractor) may have fixed the patterns by then.

## 0.6 — Player engine: libmpv vs vlcj (2026-11-29)
Spike: `desktop/spikes/player` (git-ignored). Both engines played the same two 20-second test files over a local HTTP server with Range support: a generated tone, made into **Opus/WebM** and **AAC/M4A** (YouTube's two audio formats) with VLC. The tone file has a loud first half and a quiet second half. The audio device was opened at volume 0, so nothing played aloud. Downloads (checksums verified): `mpv-dev-x86_64-20261111-git-bcde6b93cc.7z` (shinchiro, 30 MB) and `vlc-3.0.24-win64.zip` (VideoLAN, 79 MB), both kept only in `.local/downloads/`.

| Check (×2 formats) | libmpv 2026-11-11 via JNA (own ~40-line binding) | vlcj 4.12.1 + VLC 3.0.24 (full) | vlcj + trimmed VLC |
|---|---|---|---|
| Play over HTTP | ✅ ✅ | ✅ ✅ | ✅ ❌ M4A |
| Duration 19.9–20.0 s | ✅ ✅ | ✅ ✅ | ✅ ✅ |
| Seek to 12 s | ✅ ✅ | ✅ ✅ | ✅ ✅ |
| Speed 1.25× (expect 2.5 s per 2 s) | ✅ 2.49 / ✅ 2.50 | ⚠️ 2.24 / ❌ 0.25 | ⚠️ 2.24 / ❌ |
| Volume levelling (`dynaudnorm`) **switched live** | ✅ ✅ | ⚠️ only at startup (`normvol`) | ⚠️ |
| Volume set/read | ✅ ✅ | ✅ ✅ | ✅ ✅ |
| Detects end of track | ✅ ✅ (`idle-active`) | ✅ ✅ | ✅ ❌ |
| **Extra memory while playing** | **+28 MB** | +59 MB | +19 MB |
| CPU while playing | 0.3–1.6 % | 1.6 % | 1.9 % |
| Native size raw | 116 MB (one `libmpv-2.dll`) | 142 MB (dlls + 362 plugins) | 11 MB (27 dlls) |
| Native size zipped | **45 MB** (30 MB as .7z) | 79 MB | 6 MB |

(The memory baseline was a 620 MB JVM with no heap cap, so only the **delta** is meaningful. The app's own heap is capped later, per plan §7.)

**Decision: libmpv via JNA.** It is the only engine that passed every check. It also switches volume levelling and speed live, which tasks 2.9/2.10 need. VLC got the speed wrong on M4A, can't switch filters while playing, and the trimmed build broke M4A.

**Size risk (owner to know):** libmpv adds ~45 MB to the installer (zip-level compression). With a trimmed Java runtime (~40 MB) and Compose/Skia (~20 MB), the installer is likely **~100–110 MB, over the 90 MB target**. Mitigation in task 8.2: build an **audio-only libmpv** (FFmpeg with only the Opus/AAC/WebM/MP4/HTTPS parts, no video), expected ~15–25 MB. If that isn't feasible, the owner decides between a ~105 MB installer and going back to trimmed VLC. Logged here under the CLAUDE.md rule for dependencies over 5 MB.

Gotchas found for task 2.1:
- Use `idle=yes` plus `idle-active` to detect the end of a track. With `keep-open` the player stays paused, and the next `loadfile` starts paused; set `pause=no` after each load.
- `jna.library.path` must point at the folder holding `libmpv-2.dll`; ship it under the app's resources.
- Paths with spaces ("Yuma Desktop") must never be split on spaces when passed through Gradle.

## 0.8 — Login web view: KCEF (2026-11-29)
Spike: `desktop/spikes/kcef` (git-ignored). KCEF 2025.03.23 was initialised with an install folder; the browser window was placed off-screen.

| Check | Result |
|---|---|
| On-demand download + install | ✅ about **22 s** on this connection. It installs a full **JetBrains Runtime with JCEF** (Chromium **147.0.7727.118**, CEF 147.0.10): **562 MB on disk** (libcef.dll alone is 253 MB) |
| Second start (already installed) | ✅ starts in under 1 s, no download |
| Local test page loads | ✅ HTTP 200 |
| Read a normal cookie from Java | ✅ `yuma_plain` |
| Read an **HttpOnly** cookie from Java (`CefCookieManager.visitAllCookies`) | ✅ `yuma_secret`, `httponly=true` |
| Google sign-in page (`accounts.google.com/ServiceLogin?continue=music.youtube.com`) loads | ✅ HTTP 200. **No sign-in was attempted**; cookie values were never printed |

**Decision: KCEF works for login; keep it, downloaded on demand at first sign-in.** Reading HttpOnly cookies works, and those are the ones YouTube Music needs. Keep the "paste cookie" fallback for people who don't want the extra download.

Gotchas for tasks 4.1/4.2:
- **Set the helper paths explicitly.** Otherwise KCEF looks next to the running JDK and Chromium's GPU and network processes crash ("GPU process isn't usable. Goodbye."): `settings { browserSubProcessPath = <install>/jcef_helper.exe; resourcesDirPath = <install>; localesDirPath = <install>/locales }`.
- JVM flags needed: `--add-opens java.desktop/sun.awt=ALL-UNNAMED --add-opens java.desktop/java.awt.peer=ALL-UNNAMED --add-opens java.desktop/sun.awt.windows=ALL-UNNAMED`.
- JOGL comes from the JogAmp Maven repo (added in 0.5).
- **Size to tell users before downloading:** ~560 MB on disk (the download itself was quick here; show progress and size first, as task 4.1 says).
- Privacy: the spike's browser cache (which held one Google pre-login cookie) was deleted right after the run. Nothing from it is in git.

## 0.9 — CI build (2026-11-29)
- `.github/workflows/desktop.yml`: `windows-latest`, JDK 21 (Temurin), `desktop\gradlew.bat build`. Triggers on pushes to `main` and pull requests touching `desktop/**`, `docs/desktop/**`, the workflow itself, **and the upstream modules the desktop build compiles** (so upstream merges are checked too), plus manual runs. Read-only token, no secrets.
- **Repo settings:** GitHub Actions is **enabled**. The six upstream workflows (`build`, `build_pull_request`, `header`, `notify_user`, `release`, `update-contributors`) were **disabled** before Actions was switched on, so none has ever run on this fork.
- ⚠️ After `git merge upstream/main`, upstream may have **added** a workflow file. Check `gh workflow list --all` and disable anything that isn't `Desktop build`.
- The Gradle and Kotlin daemons are turned off in CI: left running, they locked cache files and the cache save failed on the first run.
- Dependency caching uses `actions/setup-java`'s built-in Gradle cache (no third-party actions).
- **Done check passed:** [run 46272115764](https://github.com/Riekie3/Yuma-Desktop/actions/runs/46272115764) green (build 2 m 50 s, no warnings); first run 46271735574 also green.

## 1.3 — Theme (2026-11-29)
- Colours: upstream builds them with Google's Material colour utilities inside an Android library. The desktop uses `com.materialkolor:material-color-utilities` **5.0.0** (pure JVM copy, 265 KB), with the 2021 colour rules, from the same default seed `#ED5564`. 5.0.1 and newer would pull a newer Kotlin than the project's 2.4.0, so stay on 5.0.0 until upstream moves.
- Strings, icons and fonts use **Compose Multiplatform resources** (`desktop/app/src/main/composeResources`, plan §8).
- Font: `poppins.ttf` copied from upstream (Poppins, SIL Open Font License 1.1; the licence and copyright are inside the font file).
- ⚠️ **Not shipped: upstream's lyrics font `sfprodisplaybold.ttf`.** It is Apple's SF Pro, which Apple does not allow to be redistributed or used on Windows. Lyrics will use another font (task 6.1). The file still sits in the upstream Android folder of this fork, which we don't edit.
- Not ported: Android's "expressive" motion and per-album colours (later tasks), custom fonts (v1.x).

## 1.4 to 1.6 — Layout, YouTube Music, search (2026-11-29)
- Network tests are plain JUnit4 classes named `*NetworkTest` (JUnit4 has no `@Tag`). `gradlew build` and CI skip them; run them with `gradlew :app:networkTest`.
- The Playlists tab shows YouTube Music's featured playlists first, then community ones, as one list.
- Search results are not filtered for explicit content yet; the "hide explicit" setting comes with Settings (task 5.12).
- Clicking a result does nothing yet: playing is Phase 2, artist and album pages come later.
- Image cache: 64 MB in memory, 256 MB on disk in `%APPDATA%\YumaDesktop\cache\images`.
- Coil 3.6.3 raises `kotlin-stdlib` to 2.4.10 (a patch release; build and tests pass). So the 1.3 reason to stay on material-color-utilities 5.0.0 no longer holds on its own; revisit at the next upstream merge.

## 2.1 — Player engine (2026-11-29)
- `player/PlayerEngine.kt` is the interface; `MpvPlayerEngine` implements it on libmpv through a small JNA binding (`MpvLibrary.kt`). One thread waits for mpv's events (no polling, so ~0% CPU when paused), and a second thread sends commands in order, so calls from the UI never wait.
- **libmpv is not in git.** `libmpv-2.dll` is 116 MB, over GitHub's 100 MB file limit. The `fetchLibmpv` Gradle task downloads the build checked in 0.6 (shinchiro, 2026-11-11, 31 MB `.7z`), checks its SHA-256, keeps it in `~/.gradle/caches/yuma-desktop/` and unpacks the DLL to `desktop/app/resources/windows-x64/` (git-ignored), which the installer bundles. Tests and `:app:run` depend on it. Unpacking needs **7-Zip** (the archive uses a filter Java libraries can't read); GitHub's Windows runners have it.
- ⚠️ If shinchiro removes that release, fresh clones can't build. Options when that happens (or in task 8.2, which replaces it with an audio-only libmpv anyway): host our own copy as a release file on this repo, or switch to a newer pinned build.
- The shinchiro build is GPL-3.0 (it includes GPL FFmpeg parts), which matches this project. Its licence and credits go in the About screen and installer (Phase 8).
- Stream memory: mpv's read-ahead is capped at 24 MB (default 150 MB) for the RAM target.
- Headers are added one by one with `change-list http-header-fields append`, so values with commas (cookies) are safe; they are never logged. Query strings (signatures, IP) are cut from mpv's log lines.
- Audio filters use mpv's `af` **command**, not the property: with the property, a broken filter ended the song; the command refuses it and keeps the old filters.
- With the silent test output (`ao=null`) a 3.0 s tone reports its end after ~2.6 s (mpv drops the last buffer). Real speaker output was checked in 0.6, not again here.

## 2.2 — Stream resolver (2026-11-29)
- **Upstream merge:** `git fetch upstream` found no new commits (still `525b6cf`, 2026-11-28), so the 0.7 deciphering gap is unchanged and nothing was merged.
- Code in `desktop/app/src/main/kotlin/app/yumadesktop/stream/`, ported from `YTPlayerUtils`, the `utils/resolver` package, `PlaybackErrorMapper` and `YtPlaybackResolver`. Every lossless/FLAC/Qobuz path was left out. No IP rotation: a refused client is skipped for that song for 10 minutes, nothing more.
- **Order of clients:** `VISIONOS` first (direct URLs, no player script needed: 0.1–0.3 s), then the last client that worked, then upstream's preferred one (`ANDROID_VR_NO_AUTH` signed out), then upstream's full fallback list. The player script (signature timestamp) is only fetched once a later client is needed.
- **Format choice:** audio-only formats; direct URLs before ciphered ones. Highest/Auto = highest bitrate; High = best at or below 160 kbps; Low = best at or below 70 kbps. On today's YouTube: Auto gives Opus itag 251 (~150 kbps), Low gives itag 249 (~59 kbps). 30-second previews are skipped.
- **Probe:** before returning a URL, the resolver asks googlevideo for the first 2 bytes with the same headers the player will send (User-Agent, Origin/Referer matched to the client in the URL). A 403/404/410/416 marks that client failed and the next one is tried.
- **Cache:** in memory, per song + quality + account, until 1 minute before the URL expires (the earlier of the API's `expiresInSeconds` and the URL's `expire`). Today that is ~6 hours. Two requests for the same song at once share one lookup.
- URLs and headers are never logged (`ResolvedStream.toString()` hides them).
- **Done check passed** (`gradlew :app:networkTest`, signed out): "Someone Like You", "Bohemian Rhapsody" and "Get Lucky" each resolved in 106–183 ms via `VISIONOS@0.1` (itag 251, 146–151 kbps, expires in 358 min) and played 3 s in `MpvPlayerEngine` with the right length; a second request came from the cache.
- ⚠️ **Signed out, only `VISIONOS` works today.** With it blocked on purpose (`fallsBackWhenTheFirstClientFails`), every other client failed: `ANDROID_VR` (3 versions) "Sign in to confirm you're not a bot"; `IOS`, `IPADOS`, `ANDROID_CREATOR` HTTP 400 `FAILED_PRECONDITION`; `MOBILE`, `WEB` no audio formats; `ANDROID_MUSIC`, `IOS_MUSIC`, `ANDROID_UNPLUGGED` "Please sign in"; `ANDROID_TESTSUITE` "not available"; `WEB_REMIX` ciphered only, and deciphering fails (0.7). The resolver then gives up in ~7.5 s with a clear "bot check" error, which the test accepts. If YouTube closes the `VISIONOS` path, signed-out playback stops until either sign-in (task 4.1: most fallbacks accept a signed-in user) or an upstream/NewPipe decipher fix lands. Re-run the network tests after each upstream merge.
- `NewPipeUtils` (upstream, not edited) prints stack traces to stderr when deciphering fails. Harmless; only visible on the fallback path.

## 2.4 — Now-playing bar (2026-11-29)
- `player/PlayerController.kt` joins the queue, the stream resolver and the engine. The engine (libmpv) is created on the first song, off the UI thread, so it adds nothing to start-up.
- Clicking a song in search results queues **all the song results loaded so far** and starts at the clicked one. Android instead starts a "radio" of related songs (`YouTubeQueue.radio`); radio is not ported yet, so say if you want it that way.
- Only songs are clickable. Album, artist and playlist pages come later (Phase 5).
- Previous restarts the song if it has played more than 3 s, otherwise goes back one. Pressing Next with repeat-one moves on (as on Android).
- The volume is saved (`playerVolume`, same key as Android). Shuffle, repeat and the queue itself are not saved yet (task 3.4).
- A song that fails shows the reason in the bar; Play tries again. Automatic retry and skip come in task 2.11.
- Fixed in `MpvPlayerEngine`: `load()` straight after `stop()` could leave the engine in the wrong state, and the replaced song's "stopped" notice could cancel the new song's loading state.
- **Done check passed** (`PlaybackUiNetworkTest`, real YouTube Music + libmpv on the real audio device with the volume at 0, so nothing was heard): search "Adele" → click the first song → it played, the bar showed cover, title, times; seeking, Next, pause and resume worked. Screenshot `desktop/app/build/screenshots/now-playing.png` (rendered off-screen).

## 2.5 — Queue panel (2026-11-29)
- `ui/queue/QueuePanel.kt`: a 340 px panel to the right of the page, opened with **Ctrl+Q** or the new queue button in the bar. The playing song is highlighted.
- Drag to reorder uses `sh.calvin.reorderable` **3.1.0** (the version upstream already uses, 300 KB). The whole row can be dragged; a click without moving plays that song.
- Right-click menu: "Play next" (not shown on the playing song) and "Remove from queue". Removing the playing song starts the following one. The menu uses Compose's desktop context menu, coloured from the theme; task 5.7 will do the fuller right-click menus.
- Dragging while shuffled changes the shuffled order only; turning shuffle off restores the normal order.
- **Done check passed:** offline (`QueuePanelTest`, 7 tests, real mouse drag) and with real YouTube (`PlaybackUiNetworkTest`): the second upcoming song was dragged above the first and Next played it. Screenshots `build/screenshots/queue-panel.png` and `queue-900.png` (smallest window).

## 2.6 — Media keys + Windows media overlay (2026-11-30)
- **Windows' System Media Transport Controls (SMTC)**, reached directly through JNA (`media/WinRt.kt`, `media/WindowsMediaControls.kt`): no new library. Interface ids and method positions were read from the Windows SDK 10.0.26100 headers on this PC (`windows.media.h`, `SystemMediaTransportControlsInterop.h`). All Windows calls run on one thread of their own.
- Windows shows title, artist and cover in the volume overlay and on the lock screen. The cover is a 300 px link to Google's image server; Windows downloads it itself.
- Gotcha: the display type must be set to "music" **before** asking for the music details, otherwise Windows answers `0x80070032` (not supported).
- **Fallback:** if SMTC fails, the app claims the four media keys directly (`RegisterHotKey`, `media/MediaHotkeys.kt`). That takes the keys from every other app and shows nothing in the overlay, so it is only a fallback. `-Dyuma.mediaKeys=hotkeys` forces it. It was tested by accident on the first run (before the fix above): Play/Pause and Next reached the minimised app.
- The overlay's seek bar (timeline) and shuffle/repeat buttons are not sent yet; the overlay shows play/pause, previous and next.
- Running from Gradle, Windows names the app "java.exe". The installer (Phase 8) gives it its own name and icon.
- New check hooks: `-PsmokePlay="<search>"` plays the first song found at volume 0 and minimises the window; `-PdataDir=<folder>` keeps a check run's settings and logs separate. `desktop/checks/media-keys.ps1` presses the real media keys and reads back what Windows shows; it stops first if another app is playing.
- **Done check passed** (real app, minimised, real YouTube Music, volume 0): Windows showed "Hello" by Adele as playing with its cover (19,774 bytes); the Play/Pause key paused and resumed, Next moved to "When We Were Young", Previous went back. Run twice; the app closed cleanly and its Windows session went away.

## 2.7 — Keyboard shortcuts (2026-11-30)
- Space, Left/Right (5 s), Up/Down (volume, 5% steps), Ctrl+Left/Right (previous/next), Ctrl+F, Ctrl+L, Ctrl+Q. Alt+Left (back) still works.
- While a text box has the focus, Space, the arrows and Ctrl+arrows are left to the box. **Ctrl+F, Ctrl+L and Ctrl+Q still work there** (they mean nothing in a text box, and the search page focuses its box itself). Say if every shortcut should be off while typing.
- The search box gives up the focus after Enter, after clicking a result, on Escape in an empty box, and on a click on empty space, so the keys control the player again. New text boxes must use `Modifier.reportsTextFocus()`.
- Holding Space toggles once. Ctrl+L opens an empty Lyrics page (again: back); the lyrics come in Phase 6.
- **Done check passed:** every row pressed in the real app window (`-PsmokeKeys=true` with `smokePlay`; events go only to the app window) and logged the expected change, including the ignored keys while typing; `ShortcutTest` covers each row.
- Note: `SearchUiNetworkTest` failed once with "performMeasureAndLayout called during measure layout" in its off-screen scroll timing; it passed 3 more runs with this change and 3 without, so it looks like an occasional test-harness fault. Watch it.

## 2.8 — SponsorBlock (2026-11-30)
- Models, lookup and segment filtering are copied from Android into `desktop/.../sponsorblock/`. The lookup uses plain OkHttp, so the proxy settings (2.12) can apply to it. Only the first 4 characters of a hash of the video id are sent. User-Agent: `YumaDesktop`.
- The playback controller is new: it reacts to the player's position reports (nothing runs while paused) and jumps with `PlayerController.skipPart`, which checks under the player's lock that the right song is playing, so a jump cannot land in another song. After the user seeks, it waits 1.5 s (as Android does).
- **On by default, with only "non-music" parts** (plan §8; Android ships it off with every category). The other categories can be chosen on the full settings page (task 5.12).
- A small pop-up above the player bar says "Skipped non-music section". A first **Settings** page (sidebar) holds the on/off switch; later tasks add to it.
- **Done check passed** (`SponsorBlockNetworkTest`, real SponsorBlock and YouTube, silent output): Michael Jackson "Thriller" (`sOnqjkJTMaA`), marked 0–253.2 s, 481.8–508.2 s and 650.3–726.5 s. The player jumped from 0 to 253.2 s 1.6 s after pressing play and played on.

## 2.9 — Sleep timer + playback speed (2026-11-30)
- Two new buttons in the player bar. Sleep: 15 / 30 / 45 / 60 min or "End of song", with the time left shown at the top of its menu. Speed: 0.5, 0.75, 1, 1.25, 1.5, 1.75, 2× (the button shows the number when it is not 1×). In a narrow window the volume slider gets shorter so everything fits at 900 px.
- The sound fades out over the last 10 s (a separate multiplier, so the saved volume is not changed) and is back at full for the next play.
- "End of song" fades the end of the playing song, then loads the next song **paused** (Android pauses at the change too). If you skip by hand while it is on, it applies to the new song.
- Speed keeps the pitch (mpv does that) and lasts until the app is closed; it is not saved.
- **Done check passed** (`SleepAndSpeedNetworkTest`, real song, silent output): the song position moved 1.00 / 1.99 / 0.50 / 1.01 s per second at 1× / 2× / 0.5× / 1×; a 1-minute timer faded the player volume from 100 to 19 over the last 10 s and paused after 60.2 s, with the volume back at 100. (Speed was measured, not listened to.)

## 2.10 — Normalization + skip silence (2026-11-30)
- Two switches in Settings: **Audio normalization** (on by default, as on Android) and **Skip silence** (off by default). Both are FFmpeg filters set on the playing player, so they apply at once.
- Skip silence: `silenceremove` (gaps over 0.5 s below -50 dB) with `timestamp=copy`, so the shown time stays true to the song (SponsorBlock and later lyrics depend on that). With a made 12 s test file holding two 3 s gaps, playing took 6.7 s instead of 11.7 s and ended at 12.0 s.
- Normalization: a `volume` filter from YouTube's loudness figure, limited to -12 dB … +3 dB as on Android, plus a limiter when turning a song up. Not `loudnorm`/`dynaudnorm` (plan §9 named them): those hold back seconds of audio and change the level while the song plays.
- **Found:** the visionOS client leaves `audioConfig.loudnessDb` empty and sends the loudness on each format (and an absolute `perceptualLoudnessDb`, relative = absolute + 14). Android's code prefers the absolute value, which looks like it would turn every song up by the +3 dB limit; the desktop uses the relative one (checked on 4 songs: +9.3, +4.1, +2.1, -3.6 dB).
- **Done check passed** (`SoundToggleNetworkTest`, real song on the real sound device at volume 0): 7 switches of both settings; the longest pause between position reports was 68–74 ms (71 ms without switching), and the song was loaded once.

## 2.11 — Auto-skip on error + audio quality / low-data mode (2026-11-30)
- A song that fails (no stream, network, or the player reports an error) is tried **once** more with a fresh address, from where it stopped. Then it is skipped, with a pop-up naming it. Removed or sign-in-only songs are skipped without the second try.
- It does **not** skip on a bot check (every song would fail), when the user has paused, or after 3 skips in a row; then the reason is shown under the title. A song that plays 5 s counts as working again.
- Setting "Auto skip to next song when error occurs" is **on** by default (Android: off), because the task asks for this behaviour.
- Audio quality: Auto (best) / High (up to 160 kbps) / Low (up to 70 kbps). **Low Data Mode** (off by default) forces Low and greys out the choice. A change applies from the next song loaded.
- **Done check passed** (`SkipAndQualityNetworkTest`): a forced refusing address was asked twice by the real player, then the next real song played after 2.7 s; on Debussy "Clair de lune" Auto chose itag 251 (163 kbps), High 140 (131 kbps), Low and Low Data Mode 249 (64 kbps), all in the log.

## 2.12 — Proxy + DNS-over-HTTPS (2026-11-30)
- Settings > Network: HTTP or SOCKS5 proxy (host, port, optional user and password) and DNS-over-HTTPS (Cloudflare, Google, AdGuard, Quad9 or a custom https address). Nothing changes until **Apply**. The playing song then reopens where it was. No IP rotation.
- `network/AppNetwork` holds the one OkHttp client (stream checks, pictures, SponsorBlock, player relay) and sets the same on the shared YouTube client. A proxy that cannot be reached makes requests fail; they never go direct. A switched-on proxy without host and port is not used, and the page says so.
- **Player:** mpv cannot use SOCKS or DNS-over-HTTPS, and does not proxy https. With either setting on, it plays from a small relay inside the app (`network/StreamRelay`, `127.0.0.1` only, random 128-bit names), which fetches through the app's client. With both off nothing changes. Needs the JDK module `jdk.httpserver` (added to the packaged runtime; no new library).
- With a proxy on, the proxy looks up names, so DNS-over-HTTPS is not used then.
- The password is stored in the settings file in `%APPDATA%\YumaDesktop` without encryption (as on Android); it is never logged. With SOCKS and no user name, `anonymous` is sent, so Java does not send the Windows user name.
- One upstream change (`NewPipe.kt`, see UPSTREAM-CHANGES.md) so the backup decoder follows a changed proxy.
- **Limits:** the two rarely used backup decoders (NewPipe, player-script download) follow the proxy but cannot send a proxy password and do not use DNS-over-HTTPS. The lyrics modules are not connected yet: Phase 6 must give them this network.
- **Done check passed** (`LiveProxyNetworkTest`, real services, local test proxies): through an HTTP proxy with a password, `music.youtube.com`, `googlevideo.com` (the player), `i.ytimg.com` and `sponsor.ajay.app` were all requested from the proxy; switching to SOCKS mid-song reopened it and it played on; with a dead proxy, search failed and the song showed the network message; Cloudflare DNS-over-HTTPS played, and a dead custom DNS address made search fail. `ProxyTest` covers the same offline.

## After 2.8–2.12 — steadier tests and saving (2026-11-30)
- The GitHub build failed on the 2.8 and 2.10 commits, one test each: `MediaSessionTest` (since 2.6, ended a song that was still loading) and `SponsorBlockSkipperTest` (moved before the skipper was watching). The skipper now also waits after a move made while it is still looking up the video.
- Repeating the tests on a busy computer showed that Windows can refuse to replace the settings file for a moment. Saving now retries and, if it still fails, logs it instead of raising an error in the app.

## 2.13 — v0.1 preview build (2026-11-30)
- The preview is a plain zip of the app folder (`./gradlew :app:previewZip` → `desktop/app/build/preview/`), not an installer: unzip and run. It holds the app, its Java runtime, libmpv, the preview notes (`desktop/packaging/README.txt`) and the GPL licence. About 121 MB zipped, 260 MB unpacked (libmpv 116 MB), over the 90 MB installer target in plan §7.
- Package version 0.1.0; the runtime now includes the modules Gradle suggests, plus `jdk.httpserver` and `jdk.crypto.ec`.
- The first runs failed because the network in use then blocked `music.youtube.com`; nothing was released until it could be checked.
- **Done check passed** on a connection that allows YouTube Music: the zip built here played for 8 s with the window minimised; then `v0.1.0` was published as a pre-release (tag on 43aabe05), downloaded from GitHub (SHA-256 matched `891a8242…98fec`), unzipped into an empty folder and played again. Runs are at volume 0, so the log shows playback but nobody listened.

## 2.14 — Performance check #1 (2026-11-30)
- Measured the packaged app (same as the v0.1.0 zip) with a new script, `desktop/tools/measure.ps1`, and a silent walk-through built into the app (`-Dyuma.perfRun=<search>`, `PerfRun.kt`). Results and causes are in PERFORMANCE.md.
- Over target: startup 3.2 s (target 2 s) and RAM while playing 321–349 MB (target 300 MB). Idle CPU is on target.
- Nothing was changed to fix these yet: the planned fixes (class-sharing archive, memory limit, opening the window before the services) belong to packaging (Phase 8), and two were tried on a copy to measure them (class sharing: 2.4 s; `-Xmx384m`: −18 MB). The owner is told; this can be moved earlier if wanted.

## 3.1 — Room database (2026-11-30)
- Copied upstream's database code into `desktop/app/src/main/kotlin/app/yumadesktop/data/` (packages `app.yumadesktop.data.*`): all 21 tables, 3 views, the relation classes, 10 DAOs, `Converters`, the sort and like-source enums (one file from `designsystem/`), the list and string helpers, `MediaMetadata` and the thumbnail helpers. Each file says where it came from (`@ 525b6cf`). No upstream file was changed.
- **Same layout as Android:** version 39, and Room's identity hash `f95d9720…f634ea` equals upstream's `database/schemas/.../39.json`; every table, index, view and setup query in the exported `desktop/app/schemas/app.yumadesktop.data.db.InternalDatabase/39.json` is identical to upstream's. File: `%APPDATA%\YumaDesktop\db\song.db` (upstream's name).
- **Change in the DAOs:** Room on the desktop only allows `suspend` DAO functions (or ones returning `Flow`). So 123 blocking functions became `suspend` (marked `// YUMA-DESKTOP:` at the top of each DAO); the SQL and the `Flow` functions are unchanged. Later tasks call them from coroutines.
- **`MusicDatabase` rewritten for the desktop:** Room with the bundled SQLite driver, opened from a file path, write-ahead log, queries on `Dispatchers.IO`, upstream's PRAGMA settings and on-open clean-up (duplicate playlists, browseId index). Kept: DAO delegation, blocked-artist caches, `withTransaction` (all or nothing; tested) and `checkpoint`. Dropped (Android-only): executors, `SupportSQLite` raw queries, `awaitIdle`. Not ported yet: the helpers that save a whole song or album page (`insert(MediaMetadata)` and others); task 3.2 ports them when likes need them.
- **No migrations yet, and the file is never wiped.** A new desktop database starts at version 39. Upstream wipes the database when a migration fails; the desktop does not, so a file of another version fails to open with an error instead. Android backups from older app versions need upstream's migrations (its schema files 1–38 are in the repo): decided in task 4.7.
- **Opened on first use** (Koin single), so it costs nothing at start.
- **New libraries (about 4.7 MB):** Room runtime 0.4 MB, `sqlite-bundled` 3.6 MB (its own SQLite for four systems; the Windows part is 1.8 MB, the others can be left out when packaging), `commons-lang3` 0.7 MB (upstream makes artist, playlist and tag ids with it; kept so ids look the same). `ktor-client-core` was already in the app through innertube. Build: KSP 2.3.14 with the Room compiler.
- **Phase 8 note:** on the desktop Room finds the generated `InternalDatabase_Impl` by its name, so code shrinking must keep it.
- **Done check passed** (`MusicDatabaseTest`, 4 tests): creates the database, inserts a song with an artist and reads it back (also after reopening); the file has version 39, upstream's identity hash and WAL; a file built from upstream's own layout (as if copied from Android) opens and its song reads back; a transaction that fails saves nothing.


## 3.2 — Likes and history (2026-11-30)
- A like or a play saves the song first if it is not in the database yet, with upstream's `insert(MediaMetadata)` (now ported): song row, artists in order, no album row.
- Liking follows upstream: it also puts the song in the library; removing the like keeps it there. Likes stay on this computer until sign-in and sync (4.5).
- History follows upstream's rules: saved after the song has really played for 30 s (`historyDuration`, 5–60), the saved time and the song's total are updated when the play ends (also when the app closes). A retry or reconnect is the same play; repeat starts a new one. "Pause listen history" is in Settings. Nothing is sent to YouTube.
- Desktop-only: a History page in the sidebar (newest 500 plays, grouped by day), a heart on song rows and in the player bar, and a right-click menu on songs (like; remove from history). `PlayerState` now carries the song and a play number, so the recorder sees both at once.
- **Done check passed** in the packaged app: played a song 44 s and liked it, restarted, it was still liked and the History page listed the play (`-Dyuma.smokeData`, a new check hook). Startup was compared with the 0.1.0 preview on the same PC: no slower (medians 4.1 s and 4.9 s that afternoon; the PC was slower than during 2.14).

## 3.3 — Local playlists (2026-11-30)
- Same data rules as upstream: a new playlist is editable and in the library (`bookmarkedAt`), positions are kept without gaps, removing and reordering use upstream's queries. Playlists are local only until sync (4.5).
- Adding a song that is already in the playlist does nothing and says so (upstream asks "add anyway?"; the question can come with the full menus, 5.7).
- Desktop UI: "Create playlist" in the Library; right-click a song → "Add to playlist" (pick one or make a new one); the playlist page has Play, Shuffle, rename, delete, drag to reorder and right-click → "Remove from playlist". Deleting asks first and leaves the songs in the library.
- **Done check passed** in the packaged app: made a playlist of three songs, restarted, the playlist and its order were there. Create, add, drag, remove, rename and delete are covered by `PlaylistTest` and `PlaylistUiTest`.

## 3.4 — Persistent queue (2026-11-30)
- Saved as JSON in `%APPDATA%\YumaDesktop\queue.json` (desktop's own format; Android keeps Java-serialised files that are not part of its backup): songs in play order, current song, place in it, shuffle (with the normal order) and repeat.
- Written 1 s after the queue changes or playback pauses, every 5 s while playing (so a crash loses at most about 5 s), and on close. The file is replaced in one step; a damaged one is ignored.
- Restored paused: nothing is fetched until "play", which starts where it stopped. Moving the seek bar before that does not start it. A song chosen before the old queue was read wins.
- "Persistent queue" in Settings (upstream's key `persistentQueue`, on by default); off removes the file.
- **Done check passed** in the packaged app: closed 33 s into "Everglow", reopened: same song of 20, 0:33, paused; "play" carried on from there (`QueuePersistenceTest` covers shuffle, repeat, off and damaged files).

## 3.5 — Library screen (2026-11-30)
- Four tabs (Songs, Albums, Artists, Playlists). The tab, the song filter (Liked / Library) and
  each list's sort are saved under Android's keys (`chipSortType`, `songFilter`, `songSortType`, …).
- **Albums come from the saved songs.** Android lists an album once its album page was saved;
  the desktop has no album pages yet, so the Albums tab groups the library's songs by album.
  Sorts offered: date added, name, number of songs, play time. An album or artist opens a page
  with the library's songs of it.
- Sorting by "date updated" is offered for playlists only. Search inside the library and grid
  layouts are not part of this basic screen.
- Fixed on the way: a place report from the player that arrived just after a jump could move the
  position back to the old place (one test failed on it now and then).
- The smoke screenshots now draw on the UI thread; drawing on another thread raised errors
  once pages updated from the database.

## 3.6 — Blocking artists, hiding explicit songs and videos (2026-11-30)
- Block from the right-click menu of a song ("Block <artist>", only artists that have an id) or of
  an artist result. Settings > Content lists blocked artists with "Unblock artist", and has
  "Hide explicit content" and "Hide music videos" (Android's setting names).
- Rules ported from upstream: results are matched by artist id or by name (artist results and
  playlist authors by id only). Blocked artists' songs are taken out of the queue at once, also
  when added later; the restored queue is filtered by all three choices.
- Search, the library's song lists and History leave hidden songs out. Playlists show what the
  user put in them. Saved songs do not record whether they are videos, so "Hide music videos"
  covers search results and the queue only.
- The task also names home and radio results: the desktop has neither yet. They must run through
  `ContentFilter` when built.
- When every result of a page is hidden, the next page is fetched; after 4 such pages in a row
  the app stops asking and says "No results found".

## 3.7 — Playlist tags and speed dial (2026-11-30)
- Tags: "Manage Tags" on a playlist page ticks, makes, renames, recolours (upstream's colour
  list) and deletes tags. The Library's Playlists tab shows the tags as filters; with several
  chosen, playlists having any of them show (as upstream's query).
- Speed dial: saved under `speedDialSongIds` in Android's "type:id" form, at most 25. Songs are
  pinned from their right-click menu; playlists, library albums and library artists from theirs
  (playlists also from their page). Home shows the tiles in pin order, without blocked artists
  and deleted things. Pinned playlists are listed in the sidebar too.
- Search results cannot be pinned (except songs): there are no online album or artist pages yet.
- Two icons (label, push pin) are Google's Material Icons (Apache-2.0).

## 3.8 — v0.2 preview (2026-11-30)
- Version 0.2.0, preview notes updated; same plain zip as 0.1.0 (about 133 MB; 0.1.0 was 127 MB),
  still over the 90 MB installer target (Phase 8).
- Before publishing: 201 tests passed; the zip, unzipped into an empty folder, played for 8 s
  with an empty data folder, and opened the data saved during tasks 3.2–3.7.
- The owner asked for the slower start to be fixed first: the database now waits for the first
  picture (PERFORMANCE.md). The zip was rebuilt; 201 tests passed, and the new zip played, kept
  the queue, a like and the history over restarts, and started 0.1 s behind 0.1.0.
- **Done check passed** after the owner approved: `v0.2.0` was published as a pre-release (tag on
  40d30eef), downloaded from GitHub (SHA-256 matched `39d1b6ba…a8c03`), unzipped into an empty folder
  and played for 8 s with the window minimised. Runs are at volume 0, so nobody listened.

## 4.1 — YouTube Music sign-in (2026-11-30)
- **How it works:** Settings → Account → "Sign in". If the sign-in browser isn't there yet, a
  question shows its size first (268 MB download, about 420 MB on disk), then a progress bar.
  A window opens at Google's sign-in page and closes by itself once the YouTube sign-in cookie
  appears. YouTube is then asked which account it is; name, email, handle and picture show in
  Settings. "Paste cookie…" (advanced) takes a Cookie header instead (hidden while typed).
  "Sign out" asks first, deletes the saved account and goes back to signed-out use.
- **Browser package:** pinned to JetBrains Runtime 25.0.5.1 b508.47, the runtime-only
  `jbr_jcef` package (281,437,790 bytes), not "latest" and not the 605 MB developer kit KCEF picks
  by itself. Its SHA-512 is checked before anything is unpacked. The app unpacks it into the
  layout KCEF expects (`bin` and `lib` side by side, plus KCEF's `install.lock`) and leaves out
  the Java runtime parts it doesn't use (`lib/modules`, `bin/server`): **415 MB on disk**
  (563 MB in the 0.8 spike). Download and install took 15–16 s here. Paths: unsafe entries are
  refused.
- **Files:** browser in `%APPDATA%\YumaDesktop\kcef`; its own data in `kcef-profile`, emptied at
  every start of the browser and at app exit (Chromium keeps some files open until the app ends,
  so what's left goes at the next start); the account in `accounts\youtube.dat`.
- **Account file:** a short header, then the account encrypted with Windows DPAPI for the
  current Windows user (no prompts, app-specific extra bytes). It holds the cookie, visitor data,
  account id (dataSyncId), name, email, handle, picture address and how it was signed in. A file
  that can't be opened (other user or PC, damaged) is renamed `youtube.dat.unreadable` and the
  app counts as signed out. One account for now; task 4.3 extends it.
- **Cookies stay only in the encrypted file:** after a sign-in, and also when it fails or is
  cancelled, every cookie in the browser is deleted. Never logged: cookie values, account name,
  email. Logged: steps, the hosts of loaded pages (no paths), cookie *names*, whether the page
  values were found, error kinds.
- **Ported:** cookie addresses and merging (`LoginScreen.kt`), `completeLogin` with the account id
  from YouTube first and the page's second (`YouTubeLoginRepository.kt`), the page-settings
  pattern (Android's last fallback).
- ⚠️ **KCEF's `evaluateJavaScript` never answered** and its suspending call can't be cancelled, so
  the owner's first try hung after Google. The page's HTML is read instead (`getSource`, 3 s
  limit) for `VISITOR_DATA` and `DATASYNC_ID`. Don't use KCEF's script calls without a callback
  and a time limit (matters for 4.2 PoToken).
- ⚠️ **YouTube's account lookup failed for the owner's account** (`accountDataSyncId`,
  `account/accounts_list`: "Failed to get YouTube DataSyncId"), which stopped the second try.
  The account id from the page is used then, as Android does. Task 4.3 (account switcher) uses
  the same lookup: check it there.
- Google allowed signing in inside the built-in Chromium (no "this browser may not be secure"
  block) on 2026-11-30. If that changes, "Paste cookie…" still works.
- **Size (rule 5):** KCEF 0.24 MB + JCEF 5.14 MB + commons-compress 1.04 MB + commons-io 0.49 MB =
  6.9 MB of jars; the zip grows from 133 to 140 MB. JCEF's Java side is needed to drive Chromium
  (KCEF was chosen in 0.8). JOGL and gluegen (4.1 MB, only for off-screen browsers) are left out;
  the windowed browser works without them.
- **Playback when signed in:** unchanged order (visionOS first, which sends no cookie; the clients
  that support sign-in get it). A song played signed in (silent check, 9 s).
- Packaging: the three `--add-opens` flags from 0.8 are in the app's settings; the Java modules
  list is unchanged (`suggestRuntimeModules`).
- Check hook: `gradlew :app:run -PdataDir=<temp> -PsmokeSignIn=20` (or `-Dyuma.smokeSignIn=20`)
  opens the sign-in window off-screen, downloading first if needed, and logs the page hosts.
  Nobody signs in.
- Tests (216 in all): DPAPI round trip, account file (nothing readable in it, damaged file),
  cookie merging, pasted cookies, page settings, sign-in / restart / sign-out / failures with a
  fake YouTube, browser install from a local server (checksum, layout, unsafe paths), the
  controller, and the Settings section (pictures in `build/screenshots/account-*.png`).
- **Done check passed** (packaged app, owner's own data folder): the owner signed in with Google;
  name and picture showed; after closing and reopening the app, still signed in (owner
  confirmed). The first two tries failed (the hang, then the missing account id); both fixed
  above.
- The preview notes (`desktop/packaging/README.txt`) still say signing in isn't built; they are
  rewritten with the next preview.

## 4.2 — PoToken (2026-12-01)
- **What it does:** before asking YouTube's player as a client that YouTube checks with tokens
  (its web and TV players), the app runs YouTube's BotGuard check in a hidden page of the sign-in
  browser and gets two tokens: a session token (bound to the visitor data, as on Android) and a
  player token per song. The player token goes in the request; the session token goes on the
  stream address (`pot=`). Each request gets its own copy of the sign-in state with the tokens,
  so the shared state and the stream cache are not changed.
- **When (upstream's rules):** signed in, the clients marked `useWebPoTokens` (YouTube Music's
  web client) always get tokens, as Android's metadata fetch does. Settings → "PO Token
  Generation" has upstream's two switches, same saved names, both off by default:
  "Web Client PO Token" adds every web/TV client, signed in or out; "Use Visitor Data" sends the
  requests that carry tokens without the sign-in cookie (Android asks to remove the cookie
  altogether; the desktop leaves it off those requests only). Android's preference for its web
  client when tokens exist is **not** ported: that client can't be deciphered here (0.7), so it
  would only slow the fallback.
- **No keys in the code (rule 2):** upstream has the BotGuard request key and API key written in.
  The desktop reads them from YouTube's own player script at run time (the small `iframe_api`
  gives the player id; `base.js` is only downloaded when that id changes) and keeps them in
  `cache\potoken-keys.json`, checked again every 6 hours. Both are public values that every
  browser on youtube.com gets. Tests use made-up values built at run time.
- **Light on memory (rule 5):** nothing starts with the app. The browser starts only when a client
  that needs tokens is about to be asked, which normally never happens: visionOS goes first and
  plays everything (2.2). Only when the sign-in browser is downloaded (4.1); otherwise requests go
  without tokens, logged once. The hidden page closes after 5 quiet minutes (Android: when the
  app goes to the background); Chromium itself stays until the app closes (it can't start twice).
  Measured (private working set, like PERFORMANCE.md) in the check run that made tokens and then
  played: the app went from about 280 MB to **481 MB** at its highest, plus **63 MB** in the
  browser's helper processes. Over the 300 MB target, but only in runs that needed tokens.
- ⚠️ **This browser build doesn't pass page bodies or Chromium's message router to Java.** A page
  served by the app arrived empty (39 characters) and the router's `window.yumaBotGuard` never
  reached the app; console messages don't either. This is likely also why KCEF's own script calls
  hung in 4.1. What works: running a script in the page (`executeJavaScript`), request handlers and
  load events. So the app serves an empty page at `https://www.youtube.com/` (the origin BotGuard
  expects, as Android's `loadDataWithBaseURL`), runs the ported page's scripts into it in order,
  and the page sends its messages as `fetch` requests to `https://www.youtube.com/yuma-desktop-bridge`,
  which the app answers itself (they never leave the computer). Every other load is stopped.
  Bridge messages are never logged (they hold tokens); `-Dyuma.debugPoToken=true` logs the steps.
- **Ported:** `ChallengeParser.kt`, `PoTokenException.kt`, `PoTokenResult.kt` (Base64 from Java
  instead of okio), `BotGuardTokenGenerator.kt` (200-song player-token cache, session token reused
  per BotGuard, 45 s first / 5 s later time limits, a fresh BotGuard when a mint fails on an older
  one, "broken" for the run on a script syntax error) and `assets/po_token.html` (the bridge added
  at the top, the "page loaded" call at the end). No pre-warm at start (rule 5).
- **Done check (packaged app, temporary copy of the owner's account, deleted after; volume 0):**
  tokens were made for 5 songs: the first in 1.2–1.4 s (browser start, BotGuard challenge,
  integrity token), the next ones in 2–9 ms. YouTube Music's web client answered **OK** to every
  request carrying them. It then still gave no stream, because its addresses must be deciphered
  and that is still broken (0.7: "Could not parse deobfuscation function"). So the session token
  on stream addresses could **not** be tested against YouTube's servers yet. The 5 songs then
  played one after another, signed in, through the normal player (visionOS, as always): **5 of 5
  played 8 s each, no 403 errors**. When deciphering works again, re-run
  `-Dyuma.smokePoToken=<search>` (it asks the web client with tokens first).
- The sign-in window still opens Google's page with off-screen pages now enabled in the browser
  settings (`windowlessRenderingEnabled`).
- Check hooks: `-Dyuma.smokePoToken=<search>` (or `-PsmokePoToken=`), and `-Dyuma.browserDir=<folder>`
  so a check run in a temporary data folder can use an already downloaded browser.
- Tests (238 in all): challenge and token parsing, key finding and caching (fake player script
  and a fake connection), the generator's caching, time limits, retries, "broken" rule and idle
  release (fake BotGuard), which requests get tokens, the per-request sign-in copy, the page's
  scripts and bridge addresses, and the two switches in Settings (picture in
  `build/screenshots/settings-po-token.png`).
- 4.1's CI run was green (run 46450033941).

## 4.3 — Multiple accounts (2026-12-01)

- **What:** Settings → Account lists the account in use and the other saved ones, with
  "Add another account" (browser or pasted cookie), "Switch" and "Remove account".
- **Storage:** all accounts are in the same DPAPI-encrypted `accounts\youtube.dat` (new header
  `YUMA-ACCOUNT-2`). The one-account file of 4.1 is read as it is, so nobody has to sign in
  again. Each account keeps its own cookie, visitor data, account id and sync settings.
  Switching needs no network.
- **Sign out** removes the account in use from this PC (as in 4.1); the other saved accounts
  stay and none is chosen until you switch to one. Signing in to a saved account again replaces
  its cookie. The browser's cookies are cleared before every sign-in, so adding an account
  starts on a blank Google page.
- **Not ported:** upstream's switching between the channels (brand accounts) of one Google
  login. Its account-list request does not answer usefully for the owner's account (see 4.1).
  A brand channel can still be added by signing in and choosing it on Google's page.
- Saved accounts are in the order they were added; upstream keeps them in its settings file,
  unencrypted, which the desktop does not do.

## 4.4 — YouTube Music library sync (2026-12-01)

- **What syncs:** liked songs, library songs, saved albums (with their songs), subscribed
  artists, and playlists. It runs after a sign-in, after switching accounts, and with
  "Sync now" in Settings. It does not run by itself at app start. Each account has an
  "Auto sync with account" switch and "Choose playlists to sync" (all playlists are listed;
  songs are copied for the ticked ones, or for all when none is ticked).
- **Changed from upstream (safety):** upstream un-marks every local like, library song, album,
  artist or playlist that the account does not list. Here a sync keeps a record
  (`db\ytm-sync.json`: ids only) of what syncs put into the library, and only those can be
  un-marked. Likes and library songs made on this PC are never removed. Nothing is deleted
  from the database; items are only un-marked.
- **Switching accounts** takes the earlier account's synced items out and brings the new one's
  in. Switching back restores them.
- **Careful with bad answers:** every list is read to its end or counts as failed (upstream
  silently stops at a failed page, which would look like removals). A failed part changes
  nothing. An empty list from the same account as last time removes nothing. An empty
  playlist answer leaves that playlist's songs (as upstream). Answers that arrive after the
  account changed are thrown away.
- **Not ported:** upstream's deleting of duplicate playlists, per-playlist auto-sync and
  periodic background sync. Playlists made by YouTube that have no entry ids are copied as
  they are (upstream shows them empty).
- **Library screen:** saved albums show all their songs, and subscribed artists are listed
  even without songs here (their page is empty until artist pages arrive, 5.x).
- **Upstream fix:** an account with no likes could not be read at all ("Field 'buttons' is
  required"); see UPSTREAM-CHANGES.md.
- **Done check so far (packaged app, temporary copy of the owner's account, deleted after;
  read only):** signed in and syncing with all five parts and no failures, but the account is
  empty: 0 liked songs, 0 library songs, 0 albums, 0 artists, 0 playlists. YouTube's own
  reply confirms it is signed in and that its playlist page holds only the "New playlist"
  button. **So "your real YTM playlists show in Library" is still to be checked** with an
  account that has playlists.
- Tests: the sync against a made-up account and a real database (first sync, what may be
  removed, account switching, empty and failed answers, chosen playlists, an account change
  in the middle, paging), the controller, and Settings (pictures in
  `build/screenshots/account-synced.png`, `account-choose-playlists.png`).

## 4.5 — Likes and playlist changes sent to YouTube Music (2026-12-01)

- **What is sent**, only while signed in with the account's "Auto sync with account" on: a like
  or its removal; adding a song to, or removing it from, a synced playlist you can edit.
- **Likes** are saved here at once and sent in the background, one at a time, each sending what
  is saved by then (the last click wins). If YouTube Music doesn't get it, the like stays here
  and a message says so; a sync more than two minutes later shows what the account really has.
- **Playlists** change on YouTube Music first; only then here. If it refuses (offline, no
  permission), nothing changes and a message names the playlist. A missing entry id is looked
  up before removing.
- **Fresh likes are protected:** for 2 minutes a sync leaves the likes changed here as they are
  (upstream's cool-down), because YouTube lists changes late. A playlist changed here while a
  sync was reading it is not overwritten by that older answer.
- A like sent to the account counts as the account's from then on: if it is removed on the
  website, the next sync removes it here too.
- **Stays on this computer:** making, renaming, reordering and deleting playlists, and pinning,
  blocking and tags. So a synced playlist deleted or reordered here comes back as it is on
  YouTube at the next sync. Upstream sends these too; they can be added later if wanted.
- **Done check not run yet** ("like on desktop → appears liked on the YTM website"): it changes
  the owner's real account, so the owner does it. Tests with a made-up account cover sending,
  noting, failures, signed-out and sync-off, the cool-down, and playlist add and remove.

## 4.4 and 4.5 — the owner's checks (2026-12-01)

- The owner ran the packaged app and reported all three checks passed (4.3 too). The database
  showed a synced playlist with its songs, and a like noted two seconds after it was made.
- **Correction:** 4.3 was first left open because the account file looked unchanged. That was a
  stale copy: the Claude desktop app keeps a private `%APPDATA%` for everything it starts
  (under `%LOCALAPPDATA%\Packages\Claude_*\LocalCache\Roaming`), and files there hide the real
  ones from its tools. The owner's own runs write to the real folder. So: the app started from
  Claude and the app started from Windows have **separate sign-ins and libraries**, and a file
  read by Claude's tools may not be the owner's. Check dates against the log before trusting one.
- **Bug found and fixed:** YouTube's list of saved playlists no longer offers "Edit" in the
  menu of your own playlist, so upstream's reader (and the sync) took it for someone else's:
  it was missing from "Add to playlist", and removals stayed on this PC. The playlist's own
  page does say it can be edited; the sync now takes that, keeps it for playlists it doesn't
  read that time, and drops it when the page stops saying so. The upstream reader is unchanged.
  A playlist whose songs are not synced (not ticked) stays read-only until it is synced once.
- Run "Sync now" once with the new build to unlock playlists synced before the fix.
- Fix checked with the rebuilt app on a temporary copy of a saved account (read only, deleted
  after): its own playlist synced as editable.
- The owner then added a song to their own playlist on the real account: it worked. Removing a
  song has only been tested with the made-up account.
- 2026-12-01 (later): the owner removed a song from their own playlist on desktop (right-click →
  "Remove from playlist") and confirmed it was gone on YouTube Music too.

## 4.6 — Spotify sign-in (2026-12-01)

- **How it works (as on Android):** Settings → Spotify → "Sign in to Spotify" opens Spotify's
  sign-in page in the same downloaded browser as the YouTube sign-in. When Spotify sets its
  `sp_dc` cookie (and `sp_key` if there), the window closes, the browser's cookies are wiped,
  and the app asks Spotify for an access token with it. Spotify gives a token for a cookie
  that is not signed in too, but marks it "anonymous": that counts as refused. Then the name
  and picture are read. "Paste sp_dc…" takes the value alone or a Cookie header.
- **What is kept:** the cookies, name and picture in `accounts\spotify.dat`, encrypted for the
  Windows user like the YouTube accounts. The access token (about an hour) is kept in memory
  only and renewed from the cookie a minute before it ends, or once when Spotify refuses it.
  The log shows cookie names and counts only. One Spotify account, as on Android.
- **"Spotify playlists"** lists the account's library playlists (name, owner, song count),
  read page by page (at most 2,000). Playing or importing them is later work.
- **Third-party part, kept as upstream:** the token request needs a one-time code made from a
  secret that Spotify's web player changes now and then. Upstream's `spotifycore` downloads the
  current one from a public GitHub gist (`sonic-liberation/.../nuances.json`, cached 5 minutes).
  Nothing of ours is sent there. If that gist stops being updated, Spotify sign-in and token
  renewal stop working until upstream changes the source. Checked working on 2026-12-01.
- **Upstream change:** `spotifycore` used a new random browser name for every request; now one
  fixed name (hard rule 3, see UPSTREAM-CHANGES.md).
- **Proxy:** `spotifycore` makes its own connections. Java's default proxy chooser now follows
  the app's proxy setting, so they go through the chosen proxy too (this computer's own
  addresses never do). Two limits: DNS over HTTPS does not apply to them, and an HTTP proxy
  that needs a password is not supported for Spotify (SOCKS with a password is).
- **Checks:** 9 new tests (encrypted file, refused cookie, no internet, token renewal, one retry
  after a refused token, sign-out, unreadable file, pasted cookies, Settings screen with
  screenshots, proxy). `SpotifyNetworkTest` (internet, not in the normal build): a made-up
  cookie reaches Spotify and is refused.

## 5.1 — Design system (2026-12-01)

- **Where:** `desktop/.../ui/yds/`: tokens, glass and blur, covers, list and grid items, section
  titles, chips, settings groups, scrolling text, fading edges, wavy line, loading shimmer,
  mascot and empty states, colours from album art. The gallery of all of them is test code
  (`YdsGallery`), so it does not ship; its pictures are `app/build/screenshots/yds-gallery-*.png`.
- **Blur:** Haze 2.1.0 (+ haze-blur). **Album art colours:** kmpalette 3.1.0, with upstream's
  colour maths from `core`. Both together are well under 1 MB.
- **Shimmer:** upstream's library (compose-shimmer 1.4.0) crashes with Compose 1.12
  (`NoSuchMethodError`), so the moving light is a few lines of our own. No new dependency.
- **Compottie not added:** the Android app lists a Lottie library but no code uses it.
- **Mascot pictures:** upstream's five, scaled to 480 px lossy WebP (3.0 MB → 0.3 MB).
- **Left out (phone only):** bottom sheets, floating navigation bar and its gestures, haptics,
  pull to refresh, hide-on-scroll button, the phone search bar. Lyrics components come with
  Phase 6.
- **Desktop differences:** long titles scroll only while the mouse is over them (so an idle
  window uses no CPU); grid cards show a play button on hover.
- **New settings (Android names):** Dark theme, Pure black, Enable dynamic theme (colours from
  the playing song's cover, on by default), Disable blur effects, Disable animations.
  The blur strength (`blurRadius`) is read but gets its slider with the Settings page (5.12).

## 5.2 — Resources and app language (2026-12-01)

- **Translations:** `desktop/tools/translations.py` rebuilds `composeResources/values-*/` from the
  Android translations (names shared with Android only). Run it after adding English strings and
  after each upstream merge. 29 languages have text; Georgian and Sanskrit have none the desktop
  uses, so they are not offered.
- **How much gets translated:** 125 of 266 desktop strings are shared with Android. The rest
  (names starting `desktop_`, mostly desktop-only wording) stay English in every language, and so
  does anything upstream has not translated (Malay has only about 10 of these strings upstream).
  18 desktop strings were renamed to Android's names to pick up their translations.
- **App language:** Settings → Appearance → App language (Android's `appLanguage` key; "System
  default" follows Windows). The change applies at once: Java's default locale is set and the
  screen rebuilt. Arabic, Egyptian Arabic, Hebrew and Urdu mirror the layout. The language chosen
  here does not change the YouTube Music content language.
- **Fonts:** Chinese, Japanese and Korean use the Windows UI font of that language; picking letter
  by letter mixed fonts of different weights within one word.
- **Icons:** copied from upstream as screens need them.

## Home screen (task 5.3)

- **What shows:** filter chips and a refresh button; quick picks, speed dial, keep listening, your YouTube playlists (signed in), forgotten favourites and "Similar to" rows from this computer's history; then YouTube Music's own rows, which load more near the end. With a chip picked only YouTube Music's rows show, as on Android.
- **Layout for a mouse:** rows have scroll arrows (the wheel scrolls the page), song-only rows show four songs per column, hovering a card shows play, right-click opens the menu.
- **Not ported:** the community-playlist cards (they show as a normal row of playlists), the Android feed cache and AI filtering, pull to refresh. Quick-picks display styles come with task 7.4.
- **Fetching:** nothing is fetched until the Home page is first shown; pages are kept in memory only, and another account fetches everything again.
- **Shared parts for later screens:** `online/` (calls to YouTube Music, page loading) and `ui/items/` (cards and rows).

## Album and artist pages (task 5.4)

- **Album:** cover beside the title, artists open their page, play all, shuffle, save to library, copy link, numbered songs, other versions. Explicit and blocked songs are left out as the settings say.
- **Artist:** play, shuffle, radio, subscribe, copy link, the description, songs saved on this PC, then YouTube Music's rows. "See all" opens the full list (songs play from it; albums show as a grid) and loads more at the end.
- **Search:** albums, artists and playlists now open their pages (playlist pages come with 5.5).
- **Save and subscribe** are saved here and sent to the signed-in account, like likes. Tested with a made-up account only; nothing was written to a real account.
- **Not ported:** downloads, Spotify album pages (5.8), the artist page's online/library switch (the saved songs show on the same page).
- Pages looked at are kept in memory (30 at most) and forgotten when another account is used.

## Playlist pages (task 5.5)

- **YouTube Music playlists:** play all (reads further pages while playing), shuffle (reads the whole list first), radio, save to library, copy link. The account's own playlist has "Edit playlist", which opens its copy in the library.
- **Editing reaches YouTube Music:** besides add and remove (4.5), **renaming and reordering** a synced own playlist are now sent too, as on Android; if YouTube Music refuses, the change is undone here. Without this the next sync would put the old name and order back. Making and deleting playlists still stay on this PC. Checked with a made-up account only, not on a real one.
- **Spotify playlists:** songs are found on YouTube Music one at a time while the list plays (the matching code of `spotifycore`); songs without a match are left out; matches are remembered. Tested with a made-up Spotify account only. The way in from the Library comes with 5.8.
- **Paging:** YouTube Music sometimes offers one more page after the last song, holding suggestions; it is no longer followed once the playlist's song count is reached, and repeated entries are dropped. Seen once: 203 songs queued for a 104-song list.
- Long lists that play as they load use `player/QueueFiller.kt`; it stops adding when something else is played.

## Full player (task 5.6)

- Covers the whole window. Opens from the bar (cover, title or the arrow button) and with **Ctrl+L**; closes with **Esc**, the arrow at the top or Alt+Left. Ctrl+F closes it and opens search.
- From 1200 wide: cover and controls, lyrics, queue side by side. Narrower: lyrics and queue share one column with two tabs (Ctrl+Q switches).
- The empty "Lyrics" page is gone: lyrics live in the full player. The words themselves come in Phase 6.
- Backdrop: the cover, blurred **once per song on a small copy** (so drawing it costs almost nothing), darkened; follows "Blur radius" and, with "Disable blur", becomes a colour gradient. Always dark, whatever the app theme.
- Artist and album names lead to their pages.
- Own layout, not a copy of Android's sheet player (swipes, mini-player morph, canvas videos are not part of it).
- Esc is handled after the window's content, so menus and dialogs take it first. Checked in the real window with `-PsmokeKeys=true -PsmokeQuiet=true` (silent, off-screen).

## Right-click menus (task 5.7)

- One set of choices everywhere (`ui/items/Menus.kt`): play next, add to queue, add to playlist, like, view artist / album, copy link, pin to speed dial, block artist — each only where it means something.
- "Like" is **Like** for songs, **Add to library** for albums and others' playlists, **Subscribe** for artists. Your own playlists and local playlists have no "like": they are in the library already.
- Queuing a playlist reads all its pages first; queuing an online artist takes the songs the artist's page lists first. "Hide explicit/videos" and blocked artists apply.
- Adding many songs to a synced playlist sends them to YouTube Music one by one and stops at the first refusal. Checked with a made-up account only.
- Spotify songs are looked up on YouTube Music when a choice is made.
- The queue's own menu keeps its "play next" (moves the entry) and has no "add to queue".

## Full library (task 5.8)

- The Playlists tab has four sources: All, On this PC, YouTube Music, Spotify. Tag filter, sort, list/grid and (signed in) "Sync now" work on the playlists the library holds; Spotify's are read live.
- "Liked songs" and "My top" are lists the app makes itself ("My top" by all time, day, week, month or year, from the local history).
- Albums and artists have "Library" and "Liked" filters. "Liked" = saved albums / subscribed artists.
- Spotify's liked songs are read from the same web API as its playlists. Spotify and the Sync button have only been checked with made-up accounts.
- Closing the database under a running query crashed Java once in the tests. `QueryDispatcher.guard` now makes each connection close only between queries. A first attempt that waited around the whole `RoomDatabase.close()` hung, because Room waits there for work of its own.
- `HomeScreenTest` failed once in a full run (lazy list "Index 3, size 3") and passed in the 7 runs after it. Cause not proven; the account playlists row now takes one copy of its list.

## Explore, new releases, charts, browse (task 5.9)

- A new "Explore" entry in the sidebar holds the moods and genres, with buttons to New releases and Charts. (Android reaches these from its top bar and search page.)
- Moods are plain buttons with YouTube Music's colour. Android also puts a cover on each, which reads one more page per button; left out.
- New releases list the artists you follow first, then the ones you play most. Tabs: All, Albums, Singles, EP.
- Charts, moods and releases follow the country YouTube Music sees (Malaysia in the check).
- "More" links of Home rows and moods open the generic browse page, which no longer is a placeholder.

## News (task 5.10)

- The same public feed the Android app reads (files of `MuwMx/yuma_news` on GitHub). These are upstream's announcements, so they talk about the Android app.
- The sidebar asks for the list once per start, for the unread dot; nothing is sent along.
- Opening the list marks everything read.
- A small Markdown reader of our own instead of a library: headings, lists, bold, italic, code, links and pictures. Tables and HTML show as written. Only `http(s)` addresses become links or pictures.
- Animated pictures show their first frame.

## Stats and Year in Music (task 5.11)

- A new "Stats" entry in the sidebar; Year in Music opens from it. Both read only the local history.
- Android labels an artist's number "songs", but the query counts plays. Desktop says "times".
- Android's hour and weekday queries ask SQLite for local time although times are already saved as local time, which moves plays by the time zone. Fixed in the desktop copy (`HistoryDao`).
- The first year offered comes from the earliest play (`earliestPlay`), not the first one written.
- Pictures of the artists shown are read from their pages once, as on Android.
- Year in Music is one scrolling page of cards instead of Android's swipe-through story; sharing as a picture is left out.
- Top artists are rows with a bar instead of Android's segmented ring chart.
- The translation script now carries plurals too.

## Settings (task 5.12)

- Parts on the left, the chosen part on the right (Android opens a screen per part): Appearance, Content, Player and audio, Network, Account, Storage, Integration, About.
- Only settings that change something are listed. Not there yet: **Lyrics** (arrives with Phase 6: providers, preloading, romanisation, translation), **Last.fm and ListenBrainz** (Phase 7; Integration holds Spotify for now). About is short; the credits come with 5.14.
- Phone-only and dropped features of Android's settings have no row at all (plan §10).
- New here: blur strength, content language and country, SponsorBlock categories and server, history duration, pause and clear search history, picture cache size and clearing, data folder, version.
- Changing content language or country forgets the pages already read and reloads Home.
- The picture cache limit is read when the app starts; the page says so after a change.
- The Library's "Open Settings" buttons now land on the part with the sign-in.
- **Done check:** `SettingsEffectTest` shows the effect of each new setting (what the app asks, keeps, draws or deletes). The older ones were already covered (audio, quality, low data, skip, persistent queue, SponsorBlock on/off, content filters, proxy and DNS, theme, language, sign-in and sync); the hide-videos and token switches got a check here.

## First-run setup (task 5.13)

- Three steps: welcome and app language, theme, optional YouTube Music sign-in. Android's permission and community pages are left out.
- It shows until it is finished or skipped (`onboarding_completed`, Android's name). Closing the app half way shows it again; choices already made stay.
- An install from before this task has no such mark, so it sees setup once too. "Skip setup" ends it.
- Unattended check runs (play, sign-in, PoToken, performance) go straight to the app, so their results stay comparable.
- **Done check:** in a fresh data folder the real app showed setup, `finishsetup` ended it, and the next start went straight to the app. `SetupTest` clicks through the steps and restarts.

## About and credits (task 5.14)

- Settings > About: version, the "unofficial, not affiliated" line, the GPL-3.0 notice with the whole licence readable in the app, the source link, the projects it is built on, YumaPlayer's team and contributors, and the third-party parts with their licences.
- The licence and the contributor list are packed from the repository's `LICENSE` and upstream's `.github/contributors.json` at build time, so an upstream merge updates the names. No network is used to show the page; names open GitHub in the browser. Android loads contributors and their pictures from GitHub; pictures are left out.
- Credits follow upstream's README and About screen. Left out: Stash and QBDLX (lossless streaming, not in this app). LRCLIB and BetterLyrics are to be added with the lyrics (Phase 6).
- Upstream's donation, Telegram and Discord links are not repeated.
- The list of open-source parts is written by hand: check it when a library is added. Phase 8 should also see that their licence texts travel with the installer.
- **Done check:** screenshots (`about-credits.png`, `about-licence.png` from the tests, and one from the real app showing version 0.2.0).

## Failed GitHub build after 5.14: shaky tests and three real bugs

Repeating the tests in many fresh processes on a busy PC showed the causes.

- **Real bug, fixed: crash when the database closes.** Room closes a connection's saved statements before the connection. Only the connection waited for running queries, so a statement could be freed under a running query. A crash report from a repeat run here shows exactly that (access violation in `HistoryDao.recentSongs`). The two "damaged memory heap" stops (0xC0000374, one here, one on the build server) left no trace; this is their likely cause, not a proven one. Statements now wait too. The same path runs when the app is closed.
- **Real bug, fixed: an older save could replace a newer one** when it had to be tried a second time. `SettingsStore` saves one change at a time, in order, away from the caller's thread (so a caller waiting for a save cannot freeze the line).
- **Real bug, fixed: reading settings could fail** for a moment while Windows replaced the file ("being used by another process"). Reads are tried again.
- Each of the three has a test that fails on the old code.
- **UI tests** use Compose's `ui.test.v2` runner (the old one delivered saved data on a background thread while the screen was drawing, which can crash a list), wait up to 10 s, and wait for a new language to show before the next click. One test now waits for the Home feed's second request.
- **The build log** names each test as it starts and prints failures in full. If Java crashes in native code, the build keeps a Windows dump on the build machine and prints where it happened.
- **Not proven:** the one `LibraryTabsUiTest` list crash on the build server was never reproduced; the old test runner's threading is the probable cause.

## 5.15 — v0.3 preview (2026-12-01)

- Version 0.3.0, preview notes rewritten for Phases 4 and 5. Same plain zip as before, now about 151 MB (0.2.0: 140 MB), still over the 90 MB installer target (Phase 8).
- Before publishing: 348 tests passed; the zip, unzipped into an empty folder, played at volume 0 with an empty data folder. Data made by the published 0.2.0 (a like and the queue) was still there in 0.3.0, which showed the first-run setup once, as expected.
- **Done check passed** after the owner approved: `v0.3.0` was published as a pre-release (tag on 41bf5985), downloaded from GitHub (SHA-256 matched `e2cf13f6…eecf`), unzipped into an empty folder and played with an empty data folder (log PLAYING at 7 s, window minimised, volume 0, so nobody listened). On that first start from the fresh folder the window took 7.7 s to be ready, against about 3 to 4 s in the local runs; the cause was not looked at (task 5.16).

## 5.16 — Performance check #2 (2026-12-01)

Numbers are in PERFORMANCE.md, "Check #2".

- **Java options** in the packaged app and `:app:run`: `-Xmx384m -XX:ParallelGCThreads=4 -XX:ConcGCThreads=1 -XX:TieredStopAtLevel=1`. The app starts about 0.2 to 0.4 s sooner and may use a little less memory (the gain is within the spread between runs); scrolling was not worse. The price: Java's slower, stronger compiler is off, so heavy calculation written in Java would run slower. Audio, drawing and the sign-in browser are not Java. Remove the last option if something turns sluggish, and raise `-Xmx` if the app ever runs out of memory.
- **Quick-start file (Java class archive): tried and taken out again.** Letting the app write it itself (`-XX:+AutoCreateSharedArchive`) cut later starts from about 3.0 s to 2.0 s (app start to first picture), but the first start of every new copy took 31 to 35 s (4 of 4 runs; 2.9 and 3.1 s without it), because Java builds the file while the app starts. A file made during our build is refused once the folder is somewhere else (Java 21 expects the same full paths). Java's own part alone gave no gain.
- **For Phase 8:** an installer can build that file once on the user's PC, in its final folder, before the first start. A newer Java may accept moved folders; not checked.
- **Left over target, deferred by the owner** ("further tuning we can do that later"): start-up, memory while playing, and stutters the first time Home is scrolled.
- **YouTube bot check during testing.** After a day of automated runs (about 150 songs asked for, plus searches) YouTube asked the signed-out test copy to confirm it is not a bot. The run was stopped and nothing was done to get around it (rule 3). Later checks should ask for less.

## 6.1 — Lyrics engine (2026-12-01)

- Copied into `desktop/.../lyrics/`: the line and word parser, the provider interface with all nine providers, the helper that picks the best answer, and the candidates manager. The six `lyrics/*` modules are used unchanged.
- Settings > Lyrics switches each provider on or off and puts them in order (arrows instead of Android's dragging). The setting names are Android's.
- Differences from Android: no "is there a network" check (a request just fails); a failed provider is logged by the kind of error only, as messages can hold the address with the song's name; BetterLyrics gets a connection that follows the app's proxy and DNS settings. The other lyrics modules make their own connections: the OkHttp ones follow the proxy, LrcLib and SimpMusic do not (as on Android), and none of them uses DNS-over-HTTPS.
- The candidates manager (what each provider has for a song) has no screen yet; choosing a provider by hand was not part of this task.
- **Done check:** live test for Adele "Hello": word-synced from YouLyPlus and BetterLyrics, line-synced from LrcLib, Kugou and SimpMusic; nothing from Portato and Unison. YouTube's two providers were not asked in the test.

## 6.2 — Lyrics screen (2026-12-01)

- The lyrics pane of the full player now shows the words. Timed lines light up one at a time and sit a third of the way down; a click on a line jumps there. Plain (untimed) words can only be read.
- Scrolling by hand (wheel, scrollbar or finger) stops the following. It starts again after 5 seconds, or at once with "Follow the song" or a click on a line.
- Lyrics come from the database, or from the providers and are then saved there. The last 30 songs stay ready in memory.
- Differences from Android: "nothing found" is not written to the database, so a provider that was down or a computer that was offline does not leave a song without lyrics for good (it is asked again after a restart, or with Retry). Before the first line starts, no line is lit. Lines light up whole; word-by-word highlighting is not part of this task. There is no per-song time offset or manual provider choice yet.
- **Done check:** screen tests with a stand-in player and made-up lyrics (not a real song): the lit line changes with the position, the list follows, a click seeks to the line's time, scrolling pauses the following for 5 seconds, Ctrl+L opens and closes. Pictures at 1400 and 900 wide were checked. All 376 tests pass.

## 6.3 — Lyrics preloading (2026-12-01)

- While music plays, the lyrics of the next songs in the queue (3 unless changed) are fetched one after the other and saved. Settings > Lyrics switches this off or sets the number (1 to 10). The setting names are Android's.
- Differences from Android: nothing is fetched before music has played once (a queue brought back at the start asks nothing); the queue must stay unchanged for 1.5 seconds, so skipping through songs does not start searches; "nothing found" ahead of time is forgotten, so the song is asked about again when it plays. Low data mode stops preloading. No "is there a network" check.
- **Done check:** screen test with a stand-in player and made-up lyrics: the next song's lyrics were fetched while the first played, and after Next they showed at once, with no loading circle and no further question to the providers.

## 6.4 — Romanization (2026-12-01)

- Lyrics in Japanese, Korean, Chinese, Hindi and other scripts show a Latin-letter reading under each line. Settings > Lyrics switches each language off. A reading sent by the provider is used first. The setting names are Android's.
- New dependency: Kuromoji with the IPADIC dictionary (`kuromoji-ipadic` 0.9.0, as upstream; about 12 MB, over the 5 MB limit of rule 5). It is needed to read Japanese kanji, and Windows has nothing that does this. It loads only when the first Japanese line is romanized. Measured on 2026-12-02 in a test run: the jar is 12.7 MB, loading takes 0.3 s and holds about 36 MB more memory (8 to 44 MB of Java heap). That counts against the 300 MB memory target, which playing already misses (338 to 346 MB, task 5.16); not measured inside the running app.
- Chinese, Hindi and other scripts use Windows' own `icu.dll` through JNA instead of adding ICU4J (about 14 MB). Windows 10 of 2019 or later; where it is missing, those lines get no reading.
- Differences from Android: a kanji-only line in a song that has kana is read as Japanese, not Chinese; whole lines only (no word-by-word readings).
- **Done check:** screen test with made-up Japanese lines: romaji under each line, gone when Japanese is switched off. Not tried with a real song.

## 6.5 — Built-in translator (2026-12-02)

- A button under the lyrics (and a switch in Settings > Lyrics) shows a translation under each line, in Windows' language unless another is chosen from upstream's list. Off until switched on, because the words are sent to Unison (betterlyrics.org) or Google Translate. No AI service is ported.
- Order as on Android: Unison first, Google Translate for what it leaves, a second Google address if the first fails. Finished translations are kept in `cache/lyrics_translations`. The setting names are Android's.
- Differences from Android: the translation is shown beside the lyrics and the saved lyrics are not overwritten; a translation sent by the provider in the chosen language is used first; "too many requests" from Google ends the attempt (the second address and the line-by-line retries are not used for it), to keep to hard rule 3; kotlinx.serialization instead of org.json; the app's own connection (proxy and DNS settings apply).
- Provider translations without a language label (a second line with the same time in an LRC file) are not shown, here or with translation off.
- **Done check:** the real services translated two made-up Spanish lines into English (network test); a screen test with a stand-in translator shows the translated line under each line, switching off, and "Translation failed". Not tried with a real song.

## 7.1 and 7.2 — Last.fm and ListenBrainz (2026-12-02)

- Settings > Integrations now has Last.fm and ListenBrainz. A song is sent once it has really played for the shorter of "a share of its length" (50 % unless changed) and "a number of seconds" (180 s); pauses do not count; songs of 30 s or less are never sent. "Now playing" goes out half a second after a song starts. The rules and the setting names are Android's; chips replace its sliders.
- **Last.fm:** the user enters their own API key and shared secret (nothing is bundled; hard rule 2). The app asks Last.fm for a token, opens Last.fm's own page in the browser, and the user presses "I have allowed it" once they have approved. The app never sees the Last.fm password (Android asks for it). Connecting switches scrobbling on. The `lastfm` module is used unchanged.
- **ListenBrainz:** the user pastes their user token; it is checked with ListenBrainz before it is saved. A listen is sent at the moment the song counts (same as Last.fm), dated when the song started. Android sends it when the play ends, so a listen here arrives sooner and is not lost if the app is closed in the middle of a song.
- The key, secret, session and token are saved encrypted for the Windows user in `accounts\scrobbling.dat` (as the YouTube and Spotify accounts), not in the plain settings file. Only the options (on/off, percent, seconds) are in the settings file.
- Not ported: Libre.fm and a custom scrobbling address (the task asks for Last.fm). A send that fails (offline, refused) is logged without song names and is not tried again or queued, as on Android.
- Known limit: the `lastfm` module makes its own connection, so the app's proxy and DNS-over-HTTPS settings do not apply to Last.fm (ListenBrainz uses the app's connection). The module is not edited (CLAUDE.md).
- **Done check:** tests with a made-up Last.fm and ListenBrainz on this computer (no real account): the sign-in steps and their errors, how every request is signed, the saved (encrypted) accounts, the exact scrobble and listen contents, and the timing rules with made-up time. Not tried with a real Last.fm or ListenBrainz account: that needs the owner's own key and token.

## 7.3 — Copy a Spotify playlist to YouTube Music (2026-12-02)

- Settings > Integrations > Spotify > Playlists: each playlist has "Copy to a playlist". The choices are a new playlist in the signed-in YouTube Music account (also saved here) or a new playlist on this computer only. Each song is found on YouTube Music (a song found before is not searched again, as in the Spotify playlist play of task 4.6), the playlist is written, and a match report says how many were copied, which were not and why (no match, or the search failed). "Retry missing" adds only what was missing to the playlist already made.
- Differences from Android: only Spotify playlists are copied (not YouTube or own playlists, and no choice of an existing playlist); there are no Spotify placeholder songs and no "editable copy" that follows the Spotify playlist, so every song is matched at once; two searches at a time instead of four, to be kind to YouTube; at most 5 failed songs are listed by name, the rest counted. Copying into Spotify is not part of upstream's copier either (the writing calls in `spotifycore` are unused there), so "Spotify to YouTube Music" is the direction that exists.
- A playlist made in the account is deleted again from it when filling it fails.
- **Done check:** tests with a made-up Spotify playlist, a made-up YouTube Music and a real database: the playlist is written in order with the account's playlist id and entry ids, the match report lists the unmatched and failed songs with reasons, a failed fill is deleted again, retry adds only the missing song, and the Settings window shows the choice, the progress and the report. Not tried against the real YouTube Music account: that writes a playlist into the owner's account, so it is theirs to run.

## 7.4 — Quick picks display (2026-12-02)

- Home already chose quick picks from the listening history (task 5.3, as Android: songs related to what was played, otherwise what was played last, up to 20). This task adds Android's three ways to show them, chosen in Settings > Appearance > "Quick Picks display mode" (setting `quickPicksDisplayMode`, Android's name): **Carousel** (the default, as on Android), **Card** and **List**.
- Carousel: big covers in a row that scrolls sideways, with a "Roll" button that lights the covers one after another, lands on a random one and plays it ("Your pick: ..."; "Roll again"). Card: smaller covers with "Play all". List: the songs in rows, as before (this was the only way until now). A click on a cover or row plays the picks from there.
- Differences from Android: the roll lights the covers in turn instead of its spinning 3D effect; no haptic feedback; with "Disable animations" the roll lands at once; a pick plays the quick picks as a queue from that song (Android starts that song's radio).
- Picks are read again when Home is refreshed or opened anew, not live while listening, so after more listening they change at the next Refresh.
- **Done check:** a test with a real database: after 3 songs are heard the picks are those 3; after 3 more are heard and Home is refreshed, all 6 are among the picks. Screen tests with made-up pages: Carousel by default (big covers, Roll plays one of the heard songs), Card (Play all), List (rows), and the mode chosen in Settings is saved and used by Home. Pictures checked.

## 7.5 — Update check (2026-12-02)

- When the app starts (after the first frame, off the UI thread) it asks GitHub for the list of releases of `Riekie3/Yuma-Desktop` (`api.github.com/repos/.../releases`), **at most once every 24 hours**. If a release is newer than the running version, a slim bar shows above the pages: "Update available: Yuma Desktop X", with **Download** (opens that release's page in the browser) and **Dismiss**. The app never downloads or installs anything itself (as the task says: no silent install in v1).
- The list of releases is used, not "latest", because v0.3.0 and the others so far are pre-releases and GitHub's "latest release" address ignores pre-releases. Drafts are left out. Tags are compared as version numbers (`v0.10.0` is newer than `v0.9.9`; `1.0.0-rc.1` comes before `1.0.0`); tags that are not version numbers are ignored.
- The page that Download opens is built from the tag (`github.com/Riekie3/Yuma-Desktop/releases/tag/<tag>`), never from an address in GitHub's answer, so the answer cannot send the user elsewhere. The request carries nothing about the user or this PC (no account, no key; user agent just "YumaDesktop"); the answer is capped at 2 MB. It goes through the app's own network settings (proxy/DNS-over-HTTPS).
- A failed check (offline, GitHub says no) is not counted as a check, so the next start tries again; it logs only the kind of error. A successful check stores the time and the newest tag found, so starting the app again the same day still shows the bar without asking again. Dismiss is remembered for that tag only; a newer release shows again.
- Settings > About > Updates: a switch "Check for updates" (on by default; off means nothing is asked at start) and a "Check now" button that asks at once and says "You have the newest version.", "Update available: Yuma Desktop X" or "Could not check. Try again later.".
- Not done in this task: a build run from the IDE or tests has no version number, so nothing is checked then (the app packaged by Gradle knows its version).
- **Done check:** with a made-up release list containing a higher tag (`v9.9.9`), the banner shows with that version; Download opens exactly that tag's page; Dismiss hides it. Unit tests (made-up release list and clock, plus a local server standing in for GitHub): version order, once a day, cached find shown without asking, failure not counted, switched off asks nothing, dismiss only for that tag, drafts left out, page address built from the tag.

## 8.1 — App icon + branding (2026-12-02)

- **Owner approved design C** (out of three shown: A play button, B sound bars, C bold Y): a bold white **Y** on the app's own coral (the default theme colour `#ED5564`, a soft top-to-bottom gradient), rounded square. Chosen because it reads clearly at 16 px and cannot be mistaken for YouTube (a play button, or a red record with a play button, looks like YouTube's or YouTube Music's own logos). It is not the YumaPlayer mascot or logo.
- Files: `desktop/app/icons/yuma.ico` (16, 24, 32, 48, 64, 128, 256 px, for the exe, the installer and the Start-menu shortcut), `desktop/app/icons/yuma.png` (1024 px original), `desktop/app/src/main/composeResources/drawable/yuma_app_icon.png` (256 px, for the windows). `desktop/tools/make_icon.py` (Pillow) draws all of them again, and the two other designs (`python tools/make_icon.py <folder>` writes the three candidates; with a letter, that design as `icon.png` + `icon.ico`).
- Used in: the main window and the sign-in window (taskbar and title bar), the packaged `Yuma Desktop.exe` (jpackage `iconFile`), the Windows installer, and About (replaces the YumaPlayer mascot there). Gradle also sets `shortcut = true` and `menu = true`, so the installer adds a desktop shortcut and a Start-menu entry; the rest of the installer settings (per-user install, fixed upgrade UUID) are task 8.3.
- The YumaPlayer mascot pictures stay where they are used as illustrations (first-run setup, empty screens): they are artwork inside the app, not its identity, and GPL-3.0 and the credits cover them.
- **Done check:** with the app folder built by `createDistributable`: the exe's own icon is the Y (extracted and looked at, 32 px), and the running window reports an icon of its own in the log ("icon 192x192"), which is what the taskbar button shows. Tests: the `.ico` holds all seven sizes, the original is square and at least 512 px, the window icon resource is 256x256, About shows the icon. **Not checked:** the Start-menu entry itself (it exists only after an install; task 8.3 installs and uninstalls on this PC), and a screenshot of the real taskbar (the tools here cannot see the desktop).

## 8.2 — Slim runtime (2026-12-02)

Numbers are in PERFORMANCE.md, "Task 8.2".

- **Audio-only libmpv: not done, owner's choice.** No compiler tools are on this PC; the only ready-made audio-only build found (media-kit's `libmpv-win32-audio-build`, a 5.4 MB download) is from September 2023 and that project is archived, so it gets no FFmpeg security fixes. Offered: try it, build our own later on GitHub's servers, or keep the full one. **The owner chose to keep the full libmpv** (117 MB, about 45 MB of the installer), accepting an installer over the 90 MB target. Can be revisited in 8.4 (build our own on GitHub Actions).
- **Java runtime:** `suggestRuntimeModules` asked again: the same six modules as before, plus `jdk.crypto.ec` and `jdk.httpserver` kept as before. Nothing more to remove (79 MB, mostly `java.base` and `java.desktop`).
- **ProGuard for the release build** (`createReleaseDistributable`, `packageRelease*`; rules in `desktop/app/proguard-rules.pro`): shrinking only, **no renaming and no optimisation**, all jars joined into one `app.jar`. Kept whole: our code, upstream's modules, and every library that finds code by name or is called from native code (JNA, the sign-in browser, Skia, SQLite, Room, DataStore/protobuf, Ktor, OkHttp, Coil, Koin, Rhino/NewPipe, kuromoji, serialization, coroutines and others). So the gain is modest: the app's own files go from 107 to 94 MB. The preview zip and `tools/measure.ps1` now use the release build.
  - Checked on the release build: first-run setup, a search, a song played (silent) for 53 s, like, history, a new playlist, the queue brought back, lyrics fetched, Home, Settings, Library and History drawn. The lyrics messages "No lyrics from Better Lyrics Portato / Unison (IllegalStateException)" are the same in the normal build. **Not checked on the release build:** signing in (the sign-in browser), Spotify, Last.fm/ListenBrainz, playlist copy. Their code and libraries are kept whole, but a missing piece would show only there; check before the first release (8.3/8.4).
- **Quick-start file (Java class archive, "AppCDS"):** Java 21 only accepts an archive made for the exact folder the app runs from, so it cannot ship ready-made, and letting Java write it during a normal start made the first start take 30 s (5.16). Now:
  - The build ships a **list of the classes the app loads at start** (`desktop/app/resources/common/yuma-classes.lst`, about 12,000 class names, 1.4 MB, no paths). `./gradlew :app:cdsClassList` records it from the release app (window shown 8 s with its own data folder); run it again before a release.
  - **30 s after the first start's window shows**, the app runs its own launcher once more, in Java's "dump" mode, at below-normal priority: Java reads the listed classes and writes `yuma.jsa` next to the app's jars (9 s and 75 MB for the release build; 52 s with the 151 separate jars of the normal build). Nothing of the app runs in that process. The launcher's options name the file, so **every later start uses it**; the log says "start-up archive used / not used".
  - Done once per version (a marker file `yuma.jsa.tried` holds the version), so a failure is not repeated at every start. An update brings new jars, Java refuses the old archive, and the new version builds a new one.
  - Nothing happens in dev runs and tests, or when the app folder cannot be written (an install for all users under Program Files). **For 8.3:** install per user (writable folder), and the uninstaller should also remove `yuma.jsa` and `yuma.jsa.tried`, which it did not install.
  - Cost: 75 MB more on disk after the first start, and about 10 s of background work once.
- **Graphics warm-up:** the app now starts Java's window system and loads the drawing library on a second thread at the very start, while the main thread reads the settings and builds the services. About 0.3 s of the start now happens side by side. Tried and dropped: OpenGL instead of Direct3D (1.9 s against 2.3 s, but OpenGL is the less reliable choice on Windows), Direct3D on the built-in graphics chip (no real gain), switching off Java's own Direct3D (slower).
- **Done check:** release build, 7 starts each, start of the program to first picture: **1.62 s median (1.48–1.74 s) with the quick-start file**, 2.77 s (2.65–3.11 s) on a first start before the file exists. Before this task: 3.5 s. Installed size: 290 MB for the release app folder (libmpv 117, Java runtime 79, app 94), plus the 75 MB quick-start file after the first start; the installer size is measured in 8.3.

## 8.3 — Installer (2026-12-02)

- **Two installers** come from `./gradlew :app:packageReleaseMsi :app:packageReleaseExe` (about 4 minutes; the packaging tool WiX is fetched by the build tool on the first run): `Yuma Desktop-0.3.0.msi` (154.8 MB) and `Yuma Desktop-0.3.0.exe` (155.4 MB, the same package in a setup program). Output: `desktop/app/build/compose/binaries/main-release/{msi,exe}/`. They are built from the release build (8.2: ProGuard, quick-start list).
- **Settings:** per-user install (no administrator; default folder `%LOCALAPPDATA%\Yuma Desktop`, can be changed in the setup), Start-menu entry "Yuma Desktop" and a desktop shortcut, the GPL text shown first, the app's own icon, and a **fixed upgrade id** (`faad6dc3-11c0-4ab1-a281-48638413d240`, set in `build.gradle.kts`, **never change it**): a higher version number installed over this one replaces it. "Apps & features" lists it (Windows registers the entry machine-wide although the files are per user).
- **Quick-start file and uninstall:** Windows only removes what the installer put there. So the installer ships `yuma.jsa` and `yuma.jsa.tried` **as empty files** in `app\resources`; Java ignores an empty archive, the app overwrites them on its first start (8.2) and Windows removes them again at uninstall. (They were in the app folder at first; moved into `resources`.) Checked: after uninstall nothing is left in the folder, though the 80 MB archive had been built.
- **Data on uninstall:** the settings, library, history and sign-ins in `%APPDATA%\YumaDesktop` are **always kept**; the installer never touches that folder. A plain Windows Installer package cannot ask "delete my data too?" at uninstall. To remove it, delete that folder (or use Settings > Storage to clear caches and downloads). Checked with a test file placed in the real data folder before an uninstall: still there afterwards (removed again).
- **Done check, on this PC (per user, silent):**
  1. Install the MSI: folder (289 MB), Start-menu entry, desktop shortcut, entry in Apps & features, the two empty placeholders. ✅
  2. Run the installed app (own data folder, silent): setup, playing a song 40 s, quick-start file built in 10 s, the next start used it and was ready in 1.37 s. ✅
  3. Uninstall (`msiexec /x`): folder, shortcuts and Apps & features entry gone; data folder kept. ✅
  4. Reinstall, run again: same result. ✅
  5. The EXE installer (`/quiet`): installs the same way; removed again by its product code (`msiexec /x {F0B28305-BA2D-34F6-8154-49AF84E92077}`, which is what Apps & features runs). Removing it by pointing `msiexec /x` at the MSI file gives error 1638 ("another version"): the two files are different packages with the same product. ✅
  6. **Installer size ≤ 90 MB: not met. 155 MB.** At 0.6 the estimate was 100 to 110 MB. Content: libmpv 117 MB (about 45 MB packed), the Java runtime 79 MB, the app 94 MB. The owner kept the full libmpv in 8.2 knowing the size would be over target; the real figure is higher than the estimate given then.
  - After the checks the PC was left as it was: nothing installed, no process running.
- **Not tested:** an update over an older installed version (needs a second, higher version to build), installing for all users, the setup screens by hand (only silent installs were run), and an install on a PC without the app's other requirements (Windows 11 here).
- **Ways to a smaller download (not done):** (a) audio-only libmpv, about 40 MB less (8.2 offered it); (b) the Windows Installer packs with the standard CAB compression; LZMA (7-Zip, as the libmpv download uses: 30 MB instead of 45) would save roughly another 15 to 30 MB but needs a different kind of installer; (c) both together might reach about 90 MB. Decision for the owner.

## 8.4 — Release workflow (2026-12-02)

- New workflow `.github/workflows/desktop-release.yml` ("Desktop release"). **How to make a release:** raise `yumaVersion` in `desktop/app/build.gradle.kts` and merge it, then `git tag v0.4.0` and `git push origin v0.4.0`. About 11 minutes later a **draft** release `Yuma Desktop v0.4.0` (marked pre-release while the version starts with 0) holds the `.msi`, the `.exe` and `SHA256SUMS.txt`. The owner reads it, writes what is new where the draft says so, and presses "Publish release". Nothing is ever published by the workflow itself. The workflow can also be re-run on an existing tag (Run workflow menu, pick the tag): it then adds the files to the draft again, and refuses to touch a release that is already published.
- **Guard:** the tag must be `v` + `yumaVersion`, checked first, before anything is built. This fork also carries upstream's Android tags (for example `v1.2.0-RC.3`); none of them can make a release. A tag containing `-test` is a trial run (the check is skipped, the draft is titled "TEST … (delete me)" and marked pre-release).
- **What runs:** the `build` job on a Windows machine: the whole test suite, then both installers (`build packageReleaseMsi packageReleaseExe`, the same commands as on the owner's PC), then the files are renamed without spaces (`YumaDesktop-<version>-windows-x64.msi/.exe`), a SHA-256 list is written, and all is passed on as a build artifact. It has read-only rights. The `draft` job (Linux, the only one that can write to the repository, runs no project code) makes the draft with the notes from `desktop/packaging/release-notes.md` (unofficial notice, install steps with the SmartScreen "More info, Run anyway" step, where the data is kept, licence and credits, source tag) and the checksums.
- A clean machine has no libmpv: packaging now depends on `fetchLibmpv` (download checked against its SHA-256; 7-Zip is on the build machine).
- **Left to do by hand for each release:** write "what is new" in the draft; run `./gradlew :app:cdsClassList` on the owner's PC before a release when the start-up code changed a lot (the class list in `desktop/app/resources/common/` is committed, not made on the server); check sign-in and the other online features on the installed release build (8.2 note).
- **Done check, on GitHub:** tag `v0.3.0-test1` (a trial tag) ran green in 11 minutes (build 10 min 47 s, draft 36 s) and made a **draft pre-release** with `YumaDesktop-0.3.0-windows-x64.msi` (147 MiB, about 155 MB), `.exe` (148 MiB, about 155 MB) and `SHA256SUMS.txt`; the draft's text and checksums were as intended. A second tag `v9.9.9` (wrong version) stopped in the first step with "does not match the app's version 0.3.0 … Nothing was built" and made no release. **Both test tags and the test draft were deleted again**; the three real preview releases are untouched. The installers built on the server are the same size as the local ones: 147/148 was MiB, 155 MB is the same number in MB (checked in 8.7 prep, the 1.0.0 files are 154,780,176 and 155,379,712 bytes).
- Not tested: a real (non-trial) tag, re-running on a tag whose draft exists, and installing the installer that came from the server.

## 8.5 — README and docs (2026-12-02)

- New `desktop/README.md`: what Yuma Desktop is (and the "unofficial, not affiliated with YouTube, Google or Spotify" notice), what it does, download and install steps (per-user, the SmartScreen "More info, Run anyway" step, where the data is kept and that uninstalling keeps it), known limits, building from source (JDK 21, 7-Zip, the Gradle commands, how a release is made), credits and the GPL-3.0 licence.
- The root `README.md` is upstream's Android page. One note was added at its very top pointing to the desktop README and the Releases, so visitors of this fork find it; logged in UPSTREAM-CHANGES.md. Nothing else in it was changed.
- Credit links were checked: ArchiveTune now lives at `rukamori/ArchiveTune` (the About screen already used that address); the other four repositories exist.
- The feature list and known limits were written from the finished tasks and the 0.3.0 release notes; Last.fm, ListenBrainz, Spotify and playlist copy are described as tried only against stand-in services, as they still are. The preview zip's `packaging/README.txt` was left as it is (it belongs to the old zip downloads).
- **Done check:** none is stated in the task. Links to files and the commands were read against the repository; the build commands are those used for 8.3 and 8.4.

## 8.6 — Final checks (2026-12-02)

Numbers are in PERFORMANCE.md, "Final check (task 8.6)".

- Measured on the **installed** release app (per-user MSI of 8.3): start-up, a walk through the states, scrolling, a fresh-install run, the sign-in window and a one-hour playback soak. The PC was left clean afterwards (app uninstalled).
- **A real bug was found and fixed.** The sign-in window check failed on the installed app: "JCEF is not initialed yet" (BROWSER_FAILED). Bisected: not ProGuard (the normal build failed too), not the Java options (each switched off in turn), not the graphics warm-up, not my copied browser folder (a fresh download failed too). A stack trace showed the failing call: the cookie clean-up right after the browser "started". Cause: `BrowserRuntime.start` returned when Chromium's init call returned, but Chromium finishes starting a little later; the quicker start-up of 8.2 made the gap visible. **Fix:** `start()` now also waits for Chromium's own "initialised" callback (up to 30 s, `INIT_WAIT_MS`). 5 of 5 runs then reached the sign-in page on both the normal and the release build. A user clicking "sign in" at once after the app started could have hit this. No automatic test (it needs the real browser); the check is the sign-in window run (`-Dyuma.smokeSignIn`).
- **Results against §7:** window ready 1.48 s met; idle CPU met; soak growth +13 MB met (limit 50); playlist scrolling smooth. **Over target:** installer 155 MB (90), memory while playing 364–398 MB (300), first scroll of Home stutters. The quick-start file does not cost memory (a copy without it used 10 to 18 MB more); the rise since 5.16 (338–346 MB) is the features added since.
- **The task's done check needs the owner:** "all targets met or the owner accepts exceptions". Three targets are not met, so the task is **not ticked** until the owner decides: accept the three as v1.0 exceptions, or tune first (options: audio-only libmpv and LZMA packing for size; a lower heap cap or less loaded at start for memory; building Home's rows earlier or lighter for the first-scroll stutter).
- Not covered: signing in with a real account (the owner's), Last.fm/ListenBrainz/Spotify/playlist copy on the release build, an update over an older install, and the installer built on GitHub (the final installers come from the release workflow at v1.0). The installed copy tested here was built before the sign-in fix; the fix touches only the sign-in browser's start, not the figures.

## 8.6 — Owner's decision on the exceptions (2026-12-02)

The owner **accepted the three missed targets as exceptions for v1.0**: installer 155 MB (target 90 MB), memory while playing 364–398 MB (target 300 MB), and the stutter on the first scroll through Home. Task 8.6 is ticked. They stay listed as open in PERFORMANCE.md for later tuning (audio-only libmpv and LZMA packing for size; a lower heap cap or less loaded at start for memory; lighter first rows on Home).

## 8.7 preparation: v1.0.0 draft (2026-12-02)

- Version raised to **1.0.0**; the start-up class list was regenerated; `desktop/README.md` says "Version 1.0".
- The first `v1.0.0` tag failed on the server because one UI test (`LibraryTabsUiTest.signedOutPlacesSayWhereToSignIn`) is timing-sensitive on a slow machine. Waits were added to three tests, the unreleased tag was deleted and set again at the fixed commit; the second run was green (tests, both installers, draft).
- The **draft** release "Yuma Desktop v1.0.0" (not a preview) holds `YumaDesktop-1.0.0-windows-x64.exe`, `.msi` and `SHA256SUMS.txt`, with a what's-new text, known limits (including the three accepted exceptions), install steps, licence and credits.
- The installer that came from the server was tested on this PC: checksum matches, per-user install, Apps & features shows 1.0.0, shortcuts, first-run setup, playback, quick-start archive built, clean uninstall (data folder kept).
- `SHA256SUMS.txt` was written with Windows line endings, which `sha256sum -c` rejects. The workflow now writes plain line endings, and the draft's file was replaced by the corrected one (same hashes).
- **Not done, by design:** publishing. The owner reads the draft and presses Publish; task 8.7 stays unticked until the public page is checked.


## 9.1 — Download spike (2026-12-08)

Test: `desktop/app/src/test/kotlin/app/yumadesktop/download/DownloadSpikeNetworkTest.kt` (`gradlew :app:networkTest --tests "*DownloadSpikeNetworkTest*"`). One song, signed out, office network without WARP (music.youtube.com was reachable that day).

| What | Result |
|---|---|
| Song | "Someone Like You" (`XqoanTj5pNY`), resolved by the app's resolver in 0.4 s through the **VISIONOS** client |
| Format | itag **251**, `audio/webm; codecs="opus"`, 151 kbps; file starts with the WebM/Matroska signature |
| Length | the stream address carries `clen` = **5,112,831 bytes**; the saved file is exactly that long |
| Address lifetime | about **6 hours** (358 minutes left when resolved) |
| Headers needed | only the client's `User-Agent` (what playback already sends) |
| **1 MB ranged parts** (Android's way) | **5 parts, all `206`, whole song in 0.24–0.45 s** (11–21 MB/s); slowest part 78–143 ms; no refusal |
| **One request** for the whole file | **held to about 34 KB/s** (about playing speed) and the connection was **reset after 136 s** at 4.87 of 5.11 MB: unusable for downloads |
| Offline playback | the app's network and YouTube search were made to fail (a dead proxy for the app and for Java: `ConnectException`); the app's player (libmpv, silent output) then played the saved file **all 285 s to the end** (4x speed, 71 s), only the "ended" event, no errors |

**What this means for 9.2–9.3**

- Download in **1 MB ranged parts**, as Android does; never one long request. The parts are also the natural resume points (a part file plus how many bytes are in it).
- Keep the file **as YouTube sends it** (`.webm` with Opus here; other itags can be MP4/AAC): libmpv plays it as is, no conversion needed.
- `clen` gives the size up front, for progress and the free-space check; if an address lacks it, take the total from the first part's `Content-Range`.
- An address lasts hours, so expiry mid-download is rare, but a `403` on a part should still fetch a new address and continue from the same byte (9.3).
- The player reads a local path with its own file reader; no network is involved.
- The single-request comparison is kept in the test but only runs with `YUMA_SPIKE_WHOLE=1`, so a normal run stays gentle (one song, five small requests).
- Not covered by this spike: signed-in downloads, other clients than VISIONOS, MP4 formats, many songs in a row (9.9 checks that).

## 9.2 — Download store (2026-12-08)

- `download/DownloadStore.kt`. Folder `%APPDATA%\YumaDesktop\downloads\`, made on the first download: `<id>.part` while fetching, `<id>.webm` / `<id>.m4a` when complete, `queue.json` with the songs still to fetch (so a half file can be told apart from rubbish after a restart).
- A song counts as downloaded only when the complete file is there **and** `dateDownload` is set; a part with the wrong length is not accepted. The format row is written under Android's id (`<id>_YT_MUSIC`). No database layout change (two queries added).
- Start-up tidy-up (after the first picture): half files nobody is waiting for and finished files that were never recorded are deleted; a finished but unrecorded file that is still queued goes back to being a part, to be checked again; songs whose file is gone lose their download mark. Other files in the folder are left alone.
- Removing a download keeps the song in the library. A file the player still holds open cannot be deleted on Windows; the next tidy-up deletes it.
- Ids become file names and can come from an imported database, so only plain letters, digits, `-` and `_` are accepted.
- Nothing downloads yet: the engine is 9.3.

## 9.3 — Download engine (2026-12-09)

- `download/DownloadEngine.kt`: at most **2 songs at once**, **1 MB ranged parts** (9.1), appended to the part file, so a download continues where it stopped, also after a restart (the queue is `queue.json` from 9.2; the engine starts after the start-up tidy-up). Uses the app's network (`AppNetwork.calls`), so the proxy and DNS settings apply. Streams come from the app's resolver at the playing quality (a separate download quality is 9.8).
- **Song-level problems** (the others carry on; retry possible): removed/unavailable, no stream, age-restricted/members-only (`SIGN_IN_REQUIRED`), the media server refusing or failing (after 2 new addresses or 2 server errors), a damaged file.
- **Queue-level stops** (everything waits until "resume"; never worked around, hard rule 3): YouTube's bot check, `429` "slow down", a lost connection or no internet, a nearly full disk (each song needs its size **plus 200 MB** left free), the user's "pause all".
- **Change from the plan:** a sign-in refusal for one song does not stop the queue, because signed out that usually means one age-restricted song; **3 in a row** do stop it (then it is the account, not the song).
- An expired or refused address (`403`/`410`) on a part: a new address is asked for and the download goes on from the same byte. `416` (half file longer than the song): start the song again once.
- Pausing one song is not remembered after a restart (it then just continues); everything else is.
- **Done check:** 12 tests against a pretend media server on this computer (parts and records, resume after restart, expired address, bot check, 429, lost connection, full disk, one song gone + retry, 3 sign-in refusals, pause/resume/cancel, at most 2 at once, queue back after restart): passed 8 runs in a row and 2 runs with all 16 cores busy. Live (`DownloadEngineNetworkTest`, signed out): "Someone Like You" (itag 251 Opus/WebM, 5,112,831 bytes) downloaded and recorded in **0.5 s**. 503 tests pass.
- Nothing in the app starts a download yet: buttons are 9.5.

## 9.4 — Offline playback (2026-12-09)

- `download/OfflineStreamSource.kt` sits in front of the streaming source: a downloaded song is handed to the player as its file, and **nothing is asked of the internet** for it. Volume levelling uses the loudness recorded with the download.
- **A file is forgotten** (mark removed, file deleted, song streamed) when it is gone, has the wrong length, or no longer starts like a WebM/MP4 file. A file that another program holds for a moment is left alone.
- **A file that looks sound but the player cannot play** is streamed instead, and **kept**: the same error can come from the sound device, and deleting a good download would be worse. If there is no internet either, the file is tried once more. The user can remove such a download by hand (9.5).
- **Fix found by the tests:** paths were sent to libmpv in the Windows code page, so a file under a folder or user name with accented or Chinese letters could not be opened. libmpv now gets UTF-8 (`MpvLibrary.load`).
- SponsorBlock without internet only writes a log line; nothing shows on screen. Scrobbling and history already handled failures this way.
- **Done check:** `OfflinePlaybackTest` (7 tests, real player into a silent output, test sound files): two downloaded songs play one after the other with no internet and SponsorBlock unreachable; cut, overwritten and deleted files are forgotten and streamed; an unreadable file is streamed. 509 tests pass.
- **Live check** (`OfflinePlaybackNetworkTest`, signed out, over WARP because the office network blocks YouTube Music): two real songs (itag WebM, 285 s and 289 s) downloaded, then with the app cut off both played one after the other; the first file was then damaged and that song streamed instead. Passed.

## 9.5 — Download buttons and marks (2026-12-09)

- Screens get one `download/Downloads.kt` (marks and actions) through `LocalDownloads`.
- **Where:** song right-click menus (Download / Retry / Remove download); a button in the player bar and full player; "Download all" / "Remove downloads" on album, online playlist, own playlist, library album/artist and Liked/Top lists; "Download all" in album and playlist right-click menus (plus "Remove downloads" for saved ones). Spotify lists have none (their songs would have to be matched first).
- **Marks** on song rows, search results and the queue: done, running (a ring that fills), waiting, paused, failed. A row with no download takes no extra room.
- Removing many downloads from a page asks first. A stopped queue is said in a pop-up message; resuming comes with the Downloads place (9.6).
- A song removed while the player holds its file (it cannot be deleted yet) is simply marked as downloaded again if downloaded once more.
- **Done check:** `DownloadButtonsUiTest` (4 tests, real download parts against a pretend server) and a picture of an album with done, running and waiting songs (`build/reports/screens/downloads-album.png`). 513 tests pass.

## 9.6 — Downloads place (2026-12-09)

- Library has a fifth tab, **Downloaded** (also a page of its own, `Screen.AutoPlaylist(DOWNLOADED)`, for 9.7 to point to). Top: the download queue with each song's state or reason, pause / resume / retry / remove, and "Pause all" / "Resume all" (with why it stopped). Below: the downloaded songs, sorted by date, name or artist, with Play, Shuffle and Remove downloads.
- Pausing, one song or all, is not remembered after a restart: the queue simply carries on (as noted in 9.3).
- **Done check:** `DownloadsPageUiTest` (5 tests). The restart test downloads 5 songs with 3 held half way, closes and reopens the database, store and engine from the same files: 2 downloaded and 3 unfinished are back, then finish. It is a restart of those parts, not of the whole app window. 518 tests pass.

## 9.7 — Works without internet (2026-12-09)

- Covers of downloaded songs are saved in `downloads\covers` (one 544 px picture each, apart from the picture cache, which may throw things away). The image loader hands out that file whenever the same cover is asked for, in any size.
- Lyrics are fetched after the song and saved in the database as usual. Both happen one song at a time, outside the download queue. What was missed (app closed, no internet) is fetched at the next start, and covers no download needs any more are removed then.
- When Home, Search or an online page cannot be read, it says the downloaded songs still play and has a button to them (only when there are any). Home shows this at the top.
- Fixed in passing: the off-screen screenshot helper ran screen effects in the middle of drawing, which crashed the lyrics screen in a check run. The app window itself was not affected.
- **Done check:** real app, 3 real songs downloaded, then restarted with the internet unreachable (a proxy nothing listens on, not the network cable) and the picture cache deleted: the Downloaded list and queue show covers, a song plays, 47 lines of lyrics show, Home offers the downloaded songs. 525 tests pass.

## 9.8 — Download settings (2026-12-09)

- In Settings → Storage: space used and free, download quality (Same as playing / High / Low; low-data mode wins), "Download songs I like" and "Remove all downloads" (asks first).
- "Download songs I like" is off at first and acts on likes made in this app from then on. Likes brought over by account sync do not download, songs liked earlier are not fetched, and removing a like keeps the download.
- "Remove all downloads" empties the downloads folder (songs, half songs, queue, covers); the songs stay in the library. A song the player has open is deleted at the next start.
- **Done check:** `DownloadSettingsUiTest` (4 tests: quality, switch saved, liked songs only when on, remove all). 529 tests pass; the real app starts with the new wiring.

## 9.9 The real window did not have the downloads feature (2026-12-09)

**Found:** `AppContent` was never handed `downloads` by the real window in `Main.kt`. In the app as run by a user there was no "Downloaded" tab, no download buttons, marks or menu lines, no download settings and no "download songs I like". Tasks 9.5 to 9.8 had been reported as done. Their screen tests build `AppContent` themselves and pass it in, and the pictures used as the real-app check (9.7) were drawn by a second call that passes it too, so neither could notice.

**Fixed:** the window creates `Downloads` after its first picture (as it does the sync and sign-in parts, so start-up is not held up) and passes it. All of `AppContent`'s parts are now named at that call, and `MainWindowWiringTest` reads `Main.kt` and fails if one is missing (tried: it fails without the downloads line). The 9.9 check saves pictures of the real window (`window-*.png`), which are looked at.

**Rule for later checks:** a "real app" picture must come from the window itself (`SkiaLayer.screenshot()`), not from a page drawn off-screen with its own set of parts.

**Signed-in runs:** the smoke download now logs `signed in:`, so the log shows whether a run was signed in.

## Upstream merge of 2026-12-10 (Android v1.2.0-RC.4, 139 commits since 525b6cf5)

**Taken:** everything in `core/`, `core/innertube/` (YouTube Music song-search filter and client version, top-result card, `isComplete` flag on paged answers), `lyrics/*` (word-synced first, Portato folded into Better Lyrics) and the Android-only folders (not built by the desktop).

**Not taken: `spotifycore/` and `canvas/` stay as they were before the merge.** Upstream replaced the cookie-based Spotify token (`SpotifyAuth.fetchAccessToken`) with its own "Login5" sign-in, and every read the desktop uses (`me`, playlists, liked songs, playlist songs) now goes through Spotify's private phone-app backend with the Android app's identity. Our sign-in (browser, `sp_dc` cookie) cannot feed that, so taking it would have broken Spotify in the desktop. Taking Login5 means the desktop posing as Spotify's Android app, with a Spotify account sign-in of its own, which was not asked for. **Owner decision pending.** On the next `git merge upstream/main`, run `git checkout HEAD -- spotifycore canvas` and remove files the merge added there (`git diff --cached --name-only --diff-filter=A HEAD -- spotifycore canvas | xargs git rm -f --`), until that decision is made.

**Our own upstream edit dropped:** the fixed browser name in `SpotifyGqlExecutor.kt` (task 4.6) conflicted. Upstream has removed its random browser name by itself, so its version was taken (rule 3 stays met). This file is moot while `spotifycore/` is held back.

**Desktop code changed:** the "Better Lyrics Portato" source is gone (upstream removed `getPortatoLyrics`; Better Lyrics now asks the same place). A saved order that still lists it is read fine, as unknown names are skipped.

**Done check:** `gradlew build` passes with 530 tests; live run: a search for "Adele Hello" lists Hello / Adele first, and its lyrics load (49 lines). Workflows: no new upstream workflow appeared (all six upstream ones are still disabled).

## Download ideas from the Android 1.2.0-RC.4 (2026-12-10)

Checked against our own engine (`download/DownloadEngine.kt`) one by one:
- **Ask again when the stream lookup finds nothing: added.** "No stream" is asked up to 3 times (0.75 s, then 1.5 s apart) before the song is marked failed; a gone song, a sign-in need, a bot check and no network are final at once, as before. Test: `aPassingNoStreamAnswerIsAskedAgainButAGoneSongIsNot` (531 tests pass).
- **Show why a download failed: already there.** The Downloads page names the problem per song (gone, needs sign-in, no stream, server refused, file damaged). Android's "timed out" is covered by "server refused" here.
- **Cancel queued playlist downloads: already there.** `cancel()` takes songs out of the queue, stops running ones and deletes half files; `pause()` holds them. Tests `pauseResumeAndCancel`.
- **Smaller chunks for two YouTube clients: not done.** Our parts are 1 MB with Range and resume, and the 50-song runs of 9.9 (incl. a crash in the middle) had no refusals. Android needed it for streams that refuse big ranges; nothing here shows that. Revisit only if real downloads start failing with refusals.

## 10.2 Crossfade (2026-12-10)

**How:** `PlayerController` keeps a second engine (made at the first fade, then reused: the two take turns). When the playing song is the fade length (+0.4 s to open the next one) from its end, the queue moves on and the next song loads on the other engine at volume 0; every 50 ms the old one goes down and the new one up, timed by the clock, **down first** so the two never add up to more than the chosen volume. The fade ends early (new song at full) when the user skips, pauses, or the old song runs out. Each engine only reports (position, length, end, errors) while it plays the current song, so the fading one's end does not skip a song. The next song's address is fetched 20 s before the fade, so it starts at once.

**Not faded:** setting off (default), repeat one, the last song, songs shorter than two fades + 10 s, and when the sleep timer waits for the song to end.

**Setting:** Settings > Player > Crossfade: Off, 3, 5, 8, 12 s (`desktopCrossfadeSeconds`).

**Not done: gapless.** With crossfade off, the next song still opens after the last one ends (as before); mpv's own gapless playlist would mean another way of loading songs. Left for later.

**Checks:** `CrossfadeTest` (5, pretend engines: every volume step recorded, the sum never above the chosen volume, no third engine, skip during a fade, off/repeat-one/last song) and `CrossfadeMpvTest` (real libmpv, silent output, two 30 s tones, 3 s fade sampled every 50 ms): both played together 2.4 s, loudest sum 1.0, the first stopped at the end of the fade with the second at full. A first version ran the fade ~0.7 s long (steps counted, not timed), so the old tone ran out early and the volume dipped; fixed by timing by the clock, starting 0.4 s early and ending the fade when the old song ends.

## Installer: same version again (2026-12-11)

**Problem:** running the 1.1.0 installer on a PC that already had a 1.1.0 (a local test build) failed with Windows' error 1638; its message box opened behind other windows, so it looked like nothing happened, and the installer stayed running.

**Fix:** jpackage's own recipe (`main.wxs`, read from the JDK at build time) with two changes: a new product code for every build, and the upgrade rule includes the same version. Another build of the same version now replaces the installed one; the very same file run twice shows "Repair or Remove". Compose empties its jpackage resource folder and puts it last, so the release installers are made by our own `yumaInstallerExe`/`Msi` tasks from the release app folder; `packageReleaseExe`/`Msi` run them (CI unchanged). **The vendor, description, shortcut and upgrade-id settings are repeated there: change both places.** If a JDK update changes the recipe, the build stops and says so.

**Checked on the build PC:** installed over the 1.1.0 that was there (exit 0, one entry, app opens, data folder untouched); same file again exit 0 and shows Repair/Remove. Published v1.1.0 installers still have the old behaviour; the fix ships with the next release.

## 10.4 Modern look (2026-12-11)

Asked for as "make the UI/UX more modern". **Colours:** buttons and highlights still follow the cover (SchemeFidelity), but backgrounds and writing now come from the near-neutral scheme (SchemeNeutral) of the same colour, so a strong cover no longer washes the whole window. **Layout:** sidebar, page, queue and player bar are rounded panels with 8 dp gaps (`ui/shell/Panel.kt`) instead of flat bars with divider lines. No new dependency. This is a desktop-only departure from the Android look.

**Glass (same day, "how about gradient or liquid glass?"):** soft light in the cover's colours behind see-through panels with a bright top edge. No real blur: the light is already soft, and it is painted once at 1/8 size and stretched. Off on pure black and with Settings > Appearance > "Disable blur effects", which gives the flat panels. Cost: nothing redraws by itself; without a graphics chip (tests) a redraw is clearly slower (one test 4.3 s flat, 8.1 s glass), so its wait was raised from 10 to 30 s.

## 10.5 Own title bar (2026-12-24)

The owner showed a player with no title bar and three round buttons at the top left, and asked for the same.
- The window stays an ordinary Windows window; only the title bar is taken off (`platform/WindowsWindowFrame.kt`, a few user32 calls through JNA, already a dependency). So shadow, rounded corners, snapping, side resizing and animations are Windows' own. A window without any decoration (`undecorated`) would have lost most of these.
- If Windows refuses, the normal title bar stays and the app's buttons do not show.
- Not offered: the Windows 11 layout picker that pops up over a title bar's maximise button (Win+Z still works).
- Buttons: first at the top of the sidebar, as in the owner's picture; the owner then asked for the right side, so they sit at the top right in Windows' order.

## Speed fixes after the audit (2026-12-24)

- **Minimised window:** Compose keeps drawing a minimised window when its state changes, so the parts that follow the song's position read it only while the window can be seen (`ui/shell/WindowCosts.kt`).
- **No graphics chip:** when Skiko draws in software, the app behaves as if "Disable blur effects" were on. The saved setting is not changed, and on such a PC the switch cannot bring the glass back.
- **Japanese word list:** let go after 5 minutes without use, then `System.gc()` once so Java returns the memory to Windows (one short pause; playback is native and not affected).
- **Home rows made ahead of time:** tried, no clear gain, not kept (figures in PERFORMANCE.md).

## Upstream merge of 2026-12-24 (Android v1.3.0, 357 commits since 8d68d4b2)

**Taken:** `core/`, `core/innertube/`, `lyrics/*`, `lastfm/`, `shazamkit/`, `moriextractor/`, `morideobfuscator/`, `cipher-api/` and the Android-only folders (not built by the desktop). For the desktop that means upstream's search and browse fixes (guest visitor data, search results without login) and the removal of dead YouLyPlus lyrics mirrors.

**Package rename:** upstream moved its code from `moe.rukamori.archivetune` to `re.muwmix.yuma`. The desktop's imports, ProGuard rules and start-up class list were renamed to match. "Ported from" header notes still name the old paths, which is where the files were at the commit they name.

**Not taken: `spotifycore/` and `canvas/` stay as they were** (same reason and same commands as on 2026-12-10, owner decision still pending). Their classes keep the old package names, so the desktop uses both names, and ProGuard keeps both.

**Not ported (rules):** upstream's Qobuz login and FLAC download work (no lossless sources).

**Android features that could be ported:** dislike a song and 24-hour time in stats (both done the same day, below), and an AI-music filter from open blocklists (not done). YouTube video mode, the new particle backgrounds and Spotify mixes are larger or need the held-back Spotify sign-in.

**One small upstream edit:** a live signed-out search once returned an item whose picture had no list of sizes, and the whole search failed to read. The list now defaults to none (UPSTREAM-CHANGES.md). The code from before the merge reads it the same way, so this was not caused by the merge.

**Done check:** `gradlew build packageReleaseExe` passes with 557 desktop tests; live without a window: signed-out search, three songs resolved and played silently, synced lyrics from two providers; the shrunk `app.jar` still holds the Spotify classes. Not checked: the new build opened as a window, and anything signed in. Run `:app:cdsClassList` before the next release, as the class list was renamed by hand.

## Dislike and the 24-hour clock (2026-12-24, tasks 11.1 and 11.2)

**Dislike** follows Android (`DislikeStore`, `dislikeSong`): ids are saved under the same settings key, a dislike removes the like, a like removes the dislike, and the account gets the rating when signed in with sync on. Choices for the desktop: a song the user clicks still plays even if disliked (only Next, Previous, the end of a song, "Play all" and Shuffle pass over it); with nothing else left, playback pauses; Undo also puts a removed like back.

**Clock:** Windows' short-time pattern is read once at start (`GetLocaleInfoEx`, through JNA already in the app).

**Not needed, the desktop had them already:** auto-translated lyrics (the "Translate Lyrics" switch stays on for every song) and keeping artist pages (the last 30 online pages are kept for the whole session, longer than Android's 5 minutes).

**Disliked songs list (task 11.3, asked for by the owner):** a third automatic playlist beside "Liked songs" and "My top". A dislike now saves the song's details (not into the library) so the list can name it. A click plays that song alone. No "Play all": every song there is one to be skipped.

## Release v1.4.0 (2026-12-25)

Asked for by the owner. Version raised, quick-start class list recorded again after the package rename, README pictures replaced with captures of the owner's running app (their wish): the app window only, checked for personal details before pushing. 573 desktop tests passed; the local build was installed over 1.3.0 on the owner's PC with matching files. GitHub built the installers from tag `v1.4.0` and the release was published as Latest.

Not ticked: 11.2 (24-hour stats, never seen on a 24-hour clock) and 11.3 (disliked list, not yet tried by the owner).

## Keep playing similar songs (task 11.4, 2026-12-25)

Asked for by the owner ("like Spotify, never ending"). Android has this as "auto load more"; it is ported as `player/EndlessQueue.kt` with the same setting key and default (on).

- Songs are asked for when two or fewer follow the playing one, from YouTube Music's radio of the **last** song queued; the playing song is tried if that brings nothing new.
- Songs already queued, disliked songs, blocked artists and (if set) explicit songs and videos are left out.
- Nothing is asked while paused, with repeat on, or while a long playlist is still being read into the queue.
- A sleep timer waiting for the end of the last song is not woken by songs that arrive late.

## Release v1.5.0 (2026-12-25)

Asked for by the owner, for task 11.4. The quick-start class list was not recorded again (that needs app windows on screen, and only a couple of classes are new). Not ticked: 11.2, 11.3 and 11.4 (switching it off not yet tried in the app).
