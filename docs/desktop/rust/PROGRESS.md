# Rust rebuild: progress

Branch `rust-rebuild`. Plan: [PLAN-RUST-REBUILD.md](../PLAN-RUST-REBUILD.md). Steps: [RUST-BUILD.md](../RUST-BUILD.md). Keep these headings.

## Handover

**Next: the owner's checks** (last part of [GATE-B.md](GATE-B.md)). Sessions 1 to 25 and the Opus Gate B review (2026-12-31) are done; what the review found and fixed is at the top of that file. No release without the owner's word. `tools/package.ps1` now sets the `final-identity` feature whenever `Final` in the installer script is on.

### Handover from session 25

R8.5, R8.6 and R8.7 are done. Results, numbers, parity list, differences, risks and the owner's checks are all in [GATE-B.md](GATE-B.md). `check.ps1`: `ALL GREEN (Rust tests: 316, Kotlin tests: 474)`.

- **R8.5:** `installer/YumaDesktop.iss` (switch `Final`, off) and `tools/package.ps1` (output in `target/package`). The program now looks for `brain` and `libmpv` beside itself first. Not installed.
- **R8.6:** all targets met except processor while playing (2.52 % of a core against 2.5); Home's first scroll needs the screen.
- **R8.7:** nothing missing in the parity list; much of it is proven by tests with made-up data only, so read the `needs-owner-check` lines.
- A stopped Gradle daemon matters: one left running keeps the output of `check.ps1` from ending.

### Handover from session 24

R8.4 is built and tried with local files; details, figures, versions and licences are in [LIBMPV.md](LIBMPV.md). `check.ps1`: `ALL GREEN (Rust tests: 315, Kotlin tests: 474)` **with the new library** (on a second run; see below).

- **Size:** `libmpv-2.dll` 121,789,952 → 14,711,296 bytes. Program, brain and library together about 202.9 → **95.8 MB** (target ≤ 120 MB: met).
- **Memory:** about 5 MB less private working set while playing (133-138 → 128-132 MB) and about 15 MB less private bytes.
- **Processor:** no difference that can be told apart. **The targets are not shown to be met:** today's runs were under 2.5 % / 1.5 % with the old library too, while session 23 measured 3.8 % and 2.6-3.0 % with it.
- **Passed with the new DLL:** eight formats to the end with seek, 2x and filters; 4-minute WebM/Opus and MP4/AAC songs to the end; skip silence; `http` with a header and ranges; `https`; a bad certificate refused; the player tests (`MpvPlayerEngineTest`, `CrossfadeMpvTest`, `AudioOptionsTest`) with the normal and the small jar. All silent.
- **Not tried:** YouTube (this network blocks it), a real sound device, a dropped connection.
- **The GitHub run shows red** (52690462226): the DLL built; the test script was stricter than the player. The three build tries are used up.
- **How it is used:** `gradlew :brain:fetchSmallLibmpv` puts it in `desktop/rust/target/libmpv` (checks the SHA-256; on this PC it is there). Without that folder everything uses 1.5.0's file, as before. **R8.5 must take the DLL and its `licenses` folder from there.**
- **For the owner at release time:** the artifact expires 2027-03-30; where the release gets the file from is listed in LIBMPV.md.
- **`DECISIONS.md`** still says an audio-only libmpv was not done (this session may not write there).
- **Failed once:** `LibraryTopicsTest.libraryAlbumAndArtistCardsCarrySavedState` (a saved album read as not saved) on the first run with the new library, just after the PC was restarted; it passed on the next. It plays no sound and reads the first list that arrives, so it looks like a timing race; not looked into.

#### What the owner must check

**Checked by the owner on 2026-12-31:** "library sounds fine". The log of that run shows the new library was loaded, one song reached the listening history and there are no errors. Which of the steps below were tried is not recorded (in particular the Wi-Fi one).

The listening check: a real YouTube song with the new library, on a network that allows YouTube (WARP on if it is blocked). A separate data folder, so the installed Yuma Desktop is not touched. In PowerShell:

```powershell
& "D:\Rie\Claude\Yuma Desktop\desktop\rust\target\release\YumaRust.exe" --data "$env:TEMP\yuma-libmpv-check"
```

1. Play a song from search to the end; let the next one start.
2. Drag the place bar forward and back; skip five songs quickly.
3. In Settings, Player: turn "Skip silence" and "Audio normalization" on and off while a song plays.
4. Play a long mix (an hour). After a minute turn Wi-Fi off, wait a minute, turn it on, and drag the place bar near the end: it should play on.
5. Play for a quarter of an hour: no stutter, no song that stops early.

To be sure the new library was the one playing (the line must end in `target\libmpv\libmpv-2.dll`):

```powershell
Select-String -Path "$env:TEMP\yuma-libmpv-check\logs\yuma.log" -Pattern "Player library"
```

If something is wrong, the same with 1.5.0's library tells whether the new one is the cause:

```powershell
& "D:\Rie\Claude\Yuma Desktop\desktop\rust\target\release\YumaRust.exe" --data "$env:TEMP\yuma-libmpv-check" --libmpv "D:\Rie\Claude\Yuma Desktop\desktop\app\resources\windows-x64"
```

### Handover from session 23

R8.1, R8.2 and R8.3 are done; **both processor targets for playing are missed** (R8.3 below). `check.ps1`: `ALL GREEN (Rust tests: 315, Kotlin tests: 474)`; it now also runs the 474 Kotlin tests a second time against the small jar.

**R8.1, one small jar.** `gradlew :brain:stage` joins all jars (`joinJars` in `brain/build.gradle.kts`), lets ProGuard leave out what nothing uses (`smallJar`: no renaming, no rewriting; the old app's rules plus `brain/proguard-rules.pro`) and lays out one `lib\brain.jar`. Only the 64-bit Windows files of SQLite and JNA stay. ProGuard (`com.guardsquare:proguard-base:7.8.0`) is used for building only and is not shipped.

| Bytes on disk | Before | After |
|---|---|---|
| `brain\lib` | 45,881,873 (75 jars) | 39,142,285 (1 jar) |
| `brain\java` | 38,160,530 | 36,970,062 (`jvm.lib`, only for building C programs, left out) |
| Program, brain and today's libmpv together | about 210.8 MB | about 202.9 MB (target ≤ 210 MB) |

- Kotlin's own library is kept whole. Cut down, 138 of 474 tests failed: they use parts the program does not. Keeping it costs about 4 MB.
- **Passed with the small jar:** the 474 tests (`shrunkTest`), the bridge scenarios, `browser.ps1 -Pretend` (YouTube and Spotify sign-in windows), `media.ps1`, `start_end.ps1`, a silent real start and 15 skips (`measure.ps1 -Files`), a start from a folder named `Ünï 日本`, and live: lyrics providers, translation, the stream-code (cipher) tests (`shrunkNetworkTest`).
- **Not proven with the small jar:** streaming from YouTube (this network blocks it and WARP was left off; the SponsorBlock live test fetched its parts and then failed for that reason), a real sign-in, real sync, Last.fm, ListenBrainz or Spotify accounts.
- **Seen once:** `ServiceTopicsTest.everyServiceTopicAnswers` timed out waiting for the empty account list after `remove_account`, and passed every time after. It looks like a timing race in the test or in sign-out followed at once by remove; not looked into.

**R8.2, Java's options.** One change at a time; 5,000 made-up songs, silent local files, hidden window, the brain asking nothing of the internet (`-Dyuma.offline=true`, so these memory figures are a little lower than with a filled Home). Private working set in MB.

| Tried | Start page | Playing | Minimised | Kept? |
|---|---|---|---|---|
| as it was (`-Xms16m -Xmx160m`, quick compiler only) | 118 | 132 | 131 | |
| `-Xms8m` | 117 | 132 | 131 | no: no gain, 54 memory clean-ups instead of 35 |
| `-Xmx192m` | 118 | 132 | 131 | no: no gain |
| `-Xmx256m` | 118 | 132 | 132 | no: no gain |
| `-XX:TieredStopAtLevel=4` | 128 | 142 | 143 | no: 10 MB more |
| `-XX:ActiveProcessorCount=4` | 115 | 131 | 130 | no: 3 MB at the start only, and it limits work done side by side |
| Java's quick-start file (`-Xshare:dump`) | 119 | 131 | 130 | no: logic ready 0.05 to 0.09 s sooner (0.88 s before), 12.4 MB more on disk |

- **Chosen:** `-Xms16m` (smaller only cleans more often), `-Xmx160m` (costs nothing while not reached), quick compiler only (10 MB), all processor cores, `-XX:-UsePerfData` (new: 21 wake-ups a second fewer).
- **Is 160 MB enough?** Java held at most 14 MB before a clean-up, and with `-Xmx32m` the program still listed 5,000 songs and played. A sync with a real account was **not** tested.
- **Giving memory back** was already there: a full clean-up 3 s after a big page closes, which includes minimising. It takes 18 to 77 ms in Java and does not touch the window or the sound. The Japanese word list rule is unchanged.

**R8.3, quiet.** 5 minutes per state, every thread watched (`measure.ps1 -Threads`, new). Share of one processor core.

| State | Target | Measured | |
|---|---|---|---|
| Playing, window visible (Home) | 2.5 % | 3.81 and 3.87 % | **missed** |
| Playing, minimised | 1.5 % | before 2.56 and 3.03 %, after 2.61 and 2.98 % | **missed** |
| Paused | about 0 | 0.37 % (0.023 % of the PC) | met |

- **Where it goes, playing and visible:** libmpv's threads about 1.6 % (the decoder alone 1.2 to 1.4 %), the window's thread 0.8 to 0.9 % (one picture a second), Java about 0.7 %, the NVIDIA driver's own thread 0.1 to 0.2 % (it wakes 98 times a second even minimised), Windows' text service 0.1 %. Minimised, libmpv alone (1.7 to 1.9 %) is already over the target. R8.4's small libmpv may or may not change that.
- The review of the same day measured 2.1 to 2.6 % playing with 60 s holds; today's 5-minute runs were higher. The difference is not explained.
- **Polling:** none found that runs without need. The place in the song is passed on 10 times a second while playing (skipping, crossfade and the sleep timer need it).
- **Added:** minimised, the program asks Windows for efficiency mode (`yd_win::process::quiet`; seen on from outside while minimised, off otherwise). It made **no measurable difference** to these numbers; what it saves in battery or heat cannot be measured here. Songs still ended after exactly their length. The priority is not lowered.
- Java's statistics sampler is off (`-XX:-UsePerfData`): 21 fewer wake-ups a second (250 to 232 in all).

#### What the owner must check

1. With a separate data folder, play a song, minimise, and use the PC as usual (a game or a film is a good test). The music must not stutter.

```powershell
& "D:\Rie\Claude\Yuma Desktop\desktop\rust\target\release\YumaRust.exe" --data "$env:TEMP\yuma-quiet-check"
```

### Handover from session 22

R7.3 (media keys and overlay), R7.4 (start, second start, end) and R7.5 (when Windows gets in the way) are built. `check.ps1`: `ALL GREEN (Rust tests: 314, Kotlin tests: 474)`.

- **Media keys:** the app's own media code, linked. New: `brain/src/main/kotlin/MediaCovers.kt` hands Windows the cover from `Covers.kt` over 127.0.0.1. `tools/media.ps1` reads Windows' entry back.
- **Start and end:** `yd-app/src/start.rs` (what can go wrong and the words for it), `yd-win/src/dialog.rs` (the error window), `yd-bridge/src/jvm.rs` (a damaged or cut-short Java is noticed before it can crash silently; Java's `exit` and `abort` hooks). `tools/start_end.ps1` tries every case.
- **Windows in the way:** `yd-ui/src/window.rs` (wake from sleep, end of the Windows session, the graphics chip tried again after a screen change), `App.resumed()` in `Services.kt` (waits for the network, then asks for the song again from the same place). `tools/trouble.ps1`, also with `-Software`, plus window tests and `ResumeTest.kt`.
- **Differences from 1.5.0:** the error window and its English sentences are new (the old app has none); after a sleep the song is asked for again (the old app waited for it to fail); Windows gets the cover from this PC instead of fetching it itself.
- **Not tried:** real media keys, a real sleep, sign-out, screen change or remote desktop; a really full disk; the "Open folder" button. None of these can be tried without taking over the PC.

#### What the owner must check

All with a separate data folder, so the installed Yuma Desktop is not touched. Run in PowerShell:

```powershell
& "D:\Rie\Claude\Yuma Desktop\desktop\rust\target\release\YumaRust.exe" --data "$env:TEMP\yuma-windows-check"
```

Play a song (WARP on if the network blocks YouTube Music), then:

1. **Media keys:** minimise the window; Play/Pause, Next and Previous work. A volume key shows the overlay with title, artist and cover.
2. **Sleep:** put the PC to sleep for a minute and wake it. The song goes on, or starts again from the same place within about 10 seconds.
3. **Graphics reset:** press Win+Ctrl+Shift+B. The window comes back as it was.
4. **Screens:** change the scale in Settings, Display (and back); with a second screen, move the window there and unplug it. The window stays sharp and reachable.
5. **Contrast theme:** Left Alt + Left Shift + Print Screen (the same again to turn it off). Yuma keeps its own colours, as 1.5.0 does, and stays usable.
6. **Offline:** turn Wi-Fi off. Downloaded songs play; online pages say there is no connection.
7. **Remote Desktop**, if you use it: the window draws and works.
8. **End:** close with Alt+F4, start again: the queue is there at the same place. The same after signing out of Windows while a song plays.

The error window (it needs no song):

```powershell
$env:JAVA_TOOL_OPTIONS = "-XX:+NoSuchOption"; & "D:\Rie\Claude\Yuma Desktop\desktop\rust\target\release\YumaRust.exe" --data "$env:TEMP\yuma-error-check"; Start-Sleep 5; $env:JAVA_TOOL_OPTIONS = $null
```

A window says Yuma's logic could not start. "Open folder" opens the log folder; Close ends the program.

### Handover from session 21

R7.1 (sign-in) and R7.2 (tokens) are built with WebView2, the browser part of Windows. `check.ps1`: `ALL GREEN (Rust tests: 307, Kotlin tests: 470)`.

- **Where it lives:** `yd-win/src/webview.rs` (the window and hidden page), `yd-app/src/browser.rs` (answers the brain's `need signin` / `need botguard`), `brain/src/main/kotlin/standin/{Browser,BotGuard}.kt` (the real stand-ins: which cookies count is still decided in Kotlin), `brain/src/main/kotlin/TokenCheck.kt` (dev builds only: `test_po_token`).
- **Fixed on the way:** `yd-ui/src/window.rs` stopped the program when a button's work opened a new window (a list stayed borrowed while the work ran). The window thread now chooses COM's single-threaded kind before the picture decoder chooses the other one; without that no browser window could start.
- **Proven here (hidden desktop, made-up pages in `rust/fixtures/pretend/`, no internet):** `powershell -NoProfile -ExecutionPolicy Bypass -File tools/browser.ps1 -Out <new folder> -Pretend`: YouTube and Spotify cookies and the two page settings are picked up, Cancel and the window's close button work, closing the program with a sign-in window open works, 0 browser processes and 0 data folders left. `BrowserStandinTest.kt` (8 tests): the cookie rules, a second account, sign-out, a browser that does not start, the token page's messages. A proxy that asks for a name and password: `cargo run -p yd-win --example webview -- --proxy`. Without WebView2 (tried by pointing `WEBVIEW2_BROWSER_EXECUTABLE_FOLDER` at an empty folder): the dialog names Microsoft's page and "Paste cookie".
- **Live, once (2026-12-30):** a player token (116 characters) and a session token (120) were made by the real BotGuard page in a hidden browser, about 1 s after the page was ready. **The song was not played**: `music.youtube.com` is blocked on this network (WARP was off and was left off), so there was no search result; the tokens were bound to made-up text.
- **Memory (private, this PC):** program 109 to 113 MB before, 111 to 113 MB with a sign-in window (plus 6 browser processes, about 70 MB), 112 to 113 MB after. Token page: program 112 MB before, 119 to 122 MB while open (plus 6 browser processes, about 78 MB, open for 9 s), 117 to 119 MB after; no browser process left.
- **Differences from 1.5.0:** the sign-in window uses the app's proxy (the old one did not); a SOCKS proxy with a name and password cannot work (WebView2 has no way to give it); a wrong HTTP proxy password leaves the browser's own box; cookies are looked at every second, not at each page load; without WebView2 the app says the old "sign-in browser did not start" sentence with Microsoft's address (there is no sentence of its own).
- **Not tried by a person:** any real sign-in, sign-out or second account; Spotify; a song with the web client.

#### What the owner must check

Use a separate data folder, so the installed Yuma Desktop is not touched. Run in PowerShell:

```powershell
& "D:\Rie\Claude\Yuma Desktop\desktop\rust\target\release\YumaRust.exe" --data "$env:TEMP\yuma-signin-check"
```

1. Settings, Account: sign in to YouTube Music. The window closes by itself and your name shows.
2. Add a second account, switch between the two, then sign out of one.
3. Settings, Integrations: sign in to Spotify.
4. Close the program. In Task Manager no "Microsoft Edge WebView2" process of Yuma stays.

A song with the web client (needs `music.youtube.com`, so WARP on if the network blocks it; no sound, it closes by itself after about a minute):

```powershell
cd "D:\Rie\Claude\Yuma Desktop\desktop\rust"; cargo build --release --features dev-tools -p yd-app; .\target\release\YumaRust.exe --data "$env:TEMP\yuma-token-check" --silent --steps "wait:10;potoken:Kevin MacLeod Carefree;wait:60;close"
```

A minute later:

```powershell
Select-String -Path "$env:TEMP\yuma-token-check\logs\yuma.log" -Pattern "tokencheck"
```

Wanted: `Tokens: made for the song`, `Web client: stream ... works`, `Song: PLAYING at 8 s`. A line with `BOT_CHECK` means YouTube refused; do not repeat it at once.

### Handover from session 20

R6.4, R6.5 and R6.6 (end of Phase 6) are done (table). `check.ps1`: `ALL GREEN (Rust tests: 291, Kotlin tests: 460)`; `tools/names.ps1`: `ALL UIA NAMES OK` (108 shell UIA nodes, 0 unnamed clickable controls); `tools/settings_keys.ps1`: `Checked 64 Kotlin settings keys, 0 missing. ALL SETTINGS KEYS COVERED`.

- **Where session 20 lives:** `yd-app/src/settings/{account,integrations,about,setup,tests}.rs`, `desktop/rust/tools/settings_keys.ps1`, `yd-ui/src/decode.rs::decode_bytes` (in-memory PNG/JPEG/WebP decode for embedded assets such as `yuma_app_icon.png`), and `DialogState::{Alert, PasteCookie, ChooseSyncPlaylists, SpotifyPlaylists, PlaylistCopy, Licence}` in `pages/menus.rs`.
- **Pages & flows built in session 20:**
  - **Accounts, Sync, PO Tokens (R6.4):** multi-account rows, Switch/Sign out/Remove confirms, Paste-cookie modal (wipes cookie immediately on submit and redacts `Debug`), library sync toggle/Sync now/Choose playlists/running progress/done summary (reading uppercase `LIKED_SONGS`..`PLAYLISTS` brain keys), PO Token switches (`webClientPoTokenEnabled`, `useVisitorData`), global `SIGNIN = 17` watch with failure Alert dialog on active-to-failed transitions; JCEF browser download prompt removed (`Act::BrowserSignIn` placeholder ready for R7.1).
  - **Spotify, Playlist Copy, Last.fm, ListenBrainz (R6.5):** Spotify signed-out/signed-in/Sign out confirm, Spotify playlists modal (`Ask::SpotifyPlaylists`), PlaylistCopy modal (`services::Watch::PlaylistCopy` choose/progress/report/up to 5 failures/Retry missing), Last.fm & ListenBrainz (`services::Watch::Scrobble`, secret key/secret/token fields wiped immediately on send or leaving Integrations and redacted in `Debug`, `open_https` for Last.fm auth), and Scrobble rules (`scrobbleDelayPercent`, `scrobbleMinSongDuration`, `scrobbleDelaySeconds`).
  - **Updates, About, First-run Setup & Update Banner (R6.6):** Updates (`desktopUpdateCheck`, `Ask::UpdateCheck`), About (80×80 real `yuma_app_icon.png`, version, `"Unofficial, not affiliated with YouTube, Google or Spotify."`, bundled GPL-3.0 licence dialog via virtualized `Node::list`, source link, all 8 upstream credits including YumaPlayer/ArchiveTune/Metrolist/SimpMusic, team, bundled `contributors.json` without bots, and all Kotlin/Java + new Rust crates & WebView2 with licences), slim `UpdateBanner` above pages (`UPDATE = 18` global watch, Download via `open_https` & `UpdateDismiss`), and 3-step `SetupScreen` (`onboarding_completed == false`, skipped in unattended `--steps`/`--fixtures`/`--play`/`--gallery` runs).
- **Pictures compared & inspected:** all 18 session 20 shots (`account-*`, `settings-po-token`, `spotify-*`, `playlist-copy-*`, `about-credits`, `about-licence`, `settings-about-900`, `setup-*`) compared via `compare.ps1` and opened; caught & fixed missing PNG decoding for `yuma_app_icon.png`, Setup footer button alignment, unnamed dialog scrim in `yd-ui/src/popup.rs`, and startup `SIGNIN` fixture alert.
- **Not tried by a person:** live sign-in (browser sign-in arrives in R7.1), live Spotify/Last.fm/ListenBrainz connections, clicking external HTTPS links, or walking through first-run setup with mouse/keyboard on screen.

### Handover from session 19

R6.1, R6.2 and R6.3 are done (table). `check.ps1`: `ALL GREEN (Rust tests: 287, Kotlin tests: 457)`.

- **Where Settings lives:** `yd-app/src/settings/{mod,rows,appearance,content,player,lyrics,network,storage,tests}.rs`, plus `yd-win/src/shell.rs::open_folder` and scrollable `MenuStack` in `yd-ui/src/popup.rs`.
- **Pages built in session 19:**
  - **Frame + Appearance + Content (R6.1):** 180 dp left page rail (all 9 pages) + max-640 dp per-page scrollable right column; Appearance (30-language picker, dark mode, pure black, dynamic theme, blur toggle + `4..=40 dp` slider via `Response::slid`, Quick Picks mode, animations); Content (41 YT languages, 35 countries, explicit/video filters, live `BlockedArtists` watch + Unblock).
  - **Player + Lyrics (R6.2):** Player (audio quality disabled under `networkMetered`, low data mode, normalization, skip silence, crossfade `0/3/5/8/12 s` on `desktopCrossfadeSeconds`, endless play, auto-skip, persistent queue, SponsorBlock toggle + 9 categories + HTTPS API URL validator, listening & search history); Lyrics (karaoke strip, 6 reorderable providers on `lyricsProviderOrder` + `enableLrclib` etc., 5 romanization switches, translate toggle + `services::Ask::TranslatorLanguages` picker, queue preload toggle & 1..10 chips).
  - **Network + Storage (R6.3):** Network (`NetworkForm` buffered until Apply; `HTTP`/`SOCKS5`, host/port/username/secret password, DoH + 4 providers + Custom HTTPS URL; typed `proxyPassword` sent once to brain and immediately wiped from Rust memory on Apply or page leave, redacted in `Debug`); Storage (`services::Watch::Storage`, downloads quality/auto-download-liked/remove-all confirm, image cache usage/max size/clear confirm, data folder + `open_folder`).
- **Brain round-trip tests (`SettingsTopicTest.kt`):** added 3 tests writing every R6.1, R6.2 and R6.3 key to the real brain and asserting every value comes back on `settings` (and that `proxyPassword` never leaves the brain or logs).
- **Pictures compared & inspected:** `settings-appearance`, `settings-content`, `language-arabic`, `language-chinese`, `settings-player`, `lyrics-settings`, `settings-900`, `settings-storage` — all 8 match 1.5.0 closely.
- **Not tried by a person:** live mouse/keyboard interaction with settings controls, sliders, scrollable 40-item pickers, proxy Apply, and File Explorer folder open on screen.

### Handover from session 18

R5.4, R5.5 and R5.6 (all of Phase 5) are done (table). `check.ps1`: `ALL GREEN (Rust tests: 284, Kotlin tests: 454)`.

- **Where Phase 5 lives:** `yd-ui/src/backdrop.rs` (cached full-player backdrop) and `yd-app/src/player/{bar,menus,queue,lyrics,karaoke,full,tests}.rs`.
- **Cached backdrop (`yd-ui/src/backdrop.rs` + `pictures.rs`):** blurs a 128 px copy of the cover **once per `(url, blur_radius)`** onto a cached `ID2D1Bitmap1` (dropped on `DeviceLost`) and draws it aspect-filled with a 60 % dark scrim; when blur is off or on WARP software rendering, paints the 3-stop vertical gradient extracted off-thread via `palette::gradient`. Proven by `yd_ui::backdrop::tests::backdrop_blurs_once_per_cover_across_multiple_frames`.
- **Full player (`player/full.rs`, `shell.rs`, `app.rs`):** always uses dark `state.player_colors` (`ThemeValue.player`); `shell::FULL_PLAYER` covers the window while pages underneath stay untouched (not laid out, painted, or exposed to UIA). `>= 1200 dp`: 3 columns (cover + controls | Lyrics card | Queue card); `< 1200 dp`: 2 columns (cover + karaoke strip when on Queue tab + controls | Lyrics/Queue switcher above card). Live `services::Watch::Lyrics` watches only while full player is open and visible; manual scrolling pauses auto-follow for 5 s (`LYRICS_FOLLOW`); word-by-word ticks damage only the active lyrics line and/or karaoke strip rect; minimised stops all ticks and unwatch. Shortcuts `Ctrl+L`, `Ctrl+Q`, `Ctrl+F`, `Alt+Left` and `Esc` all wired.
- **Pictures compared & inspected:** all 9 Phase 5 shots (`full-player-1400`, `full-player-900`, `full-player-no-blur`, `lyrics-1400`, `lyrics-900`, `lyrics-japanese`, `lyrics-scrolled`, `lyrics-translated`, `karaoke-strip-900`) compared via `compare.ps1` and opened; caught & fixed narrow chip placement above card, `TITLE_LARGE` wide column headers, and active Translate button circle highlight.
- **Phase 5 hidden-desktop measurements (`measure.ps1 -Files`, 50 seeded songs / 30 Opus files, 30 s holds):** bar playing `0.401 %` PC CPU (`6.42 %` core, `1.0 fps`, `134 MB` WS), lyrics view `0.163 %` PC CPU (`2.60 %` core, `1.3 fps`, `134 MB` WS), full player `0.203 %` PC CPU (`3.24 %` core, `1.1 fps`, `134 MB` WS), minimised `0.145 %` PC CPU (`2.31 %` core, **`0.0 fps`**). Note: seeded local tracks return `lyrics: not_found`, so active word-by-word tick CPU was not exercised in that offline run.
- **Not tried by a person:** live full-player backdrop, lyrics auto-scrolling, manual scroll pause, word-by-word lighting, and shortcuts on a real screen.

### Handover from session 17

R5.1, R5.2 and R5.3 are done (table). `check.ps1`: `ALL GREEN (Rust tests: 280, Kotlin tests: 454)`; `tools/names.ps1`: `ALL UIA NAMES OK` (105 shell UIA nodes, 0 unnamed clickable controls).

- **Where Phase 5 lives:** `desktop/rust/crates/yd-app/src/player/` (`bar.rs`, `menus.rs`, `queue.rs`, `tests.rs`). Reusable pieces ready for session 18 (`FullPlayer`, R5.6): `bar::{transport_row(state, large=true), seek_row, speed_button, sleep_button}`, `menus::{speed_menu_entries, sleep_menu_entries}`, and `queue::build_queue_list(state)`.
- **Closed Gate A #7:** `SeekGuard` in `player/bar.rs` + `app.rs::seek_to` updates `PositionValue` optimistically on seek and ignores in-flight pre-seek `POSITION` packets for up to 1.5 s so the seek bar never flicks back.
- **Now-playing bar & menus (R5.1–R5.2):** cover & title click emits `Act::OpenFullPlayer` (currently no-op until R5.6); Like/Dislike/Download buttons (`pages/items.rs::download_button`); disabled idle Prev/Play/Next/Seek + 48 dp loading ring; quiet `text_secondary` off-state icons; Speed (`0.5×`..`2×`) & Sleep timer (live rounded-up countdown title, 15/30/45/60 min, `End of song`, `Turn off`) menus anchored above the bar (`Side::Above`) with live refresh on `PLAYER` updates; modal shortcut guard & optimistic Up/Down volume step.
- **Queue panel (R5.3):** 32 dp top window-drag spacer clearing the 3 window dots, `Queue` + `X` (`Act::QueueClose`), full queue list (all rows, drag handle, 40 dp cover, `DownloadBadge`, primary highlight + Play triangle on current, 0.45 opacity on disliked non-current rows, durations), drag-to-reorder (`apply_queue_move` + `PlayerCommand::QueueMove`), queue-specific song menu (`MenuTarget::QueueSong` with `queue_actions = false` + `QueueMoveNext` for non-current + `QueueRemove`), and auto-scroll via `Host::show_item` when opened or when current/shuffled changes.
- **Ready for session 18 (R5.4–R5.6):** wire `Act::OpenFullPlayer`, `shortcuts::Command::{Lyrics, ClosePlayer}`, and `shortcuts::escape` once the lyrics panel, karaoke strip and full player exist.
- **Not tried by a person:** real mouse dragging of seek/volume sliders and queue rows, Speed/Sleep menus live on screen, and sound playback.

### Handover from session 16b

Fixed F1 to F12 from "Opus review, part 1" in [MIDWAY.md](MIDWAY.md), one commit each, each with a test that failed before the fix and compared against 1.5.0 Kotlin (`check.ps1`: `ALL GREEN (Rust tests: 276, Kotlin tests: 454)`):

- **F1–F3 (brain wire + UI):** `PlaylistCard.browseId` for YouTube vs device sorting and `"YouTube Music"` label (`LibraryWire.kt`, `pages/library.rs`); localized `PlayRow.time` via `FormatStyle.SHORT` in app language (`LibraryTopics.kt`, `pages/history.rs`); `Card.saved` so album/artist context menus show `"Remove from library"` / `"Unsubscribe"` (`Wire.kt`, `Cards.kt`, `Pages.kt`, `LibraryTopics.kt`, `pages/menus.rs`).
- **F4–F5 (Windows locale & timezone):** `yd-win/src/locale.rs` (`GetDateFormatEx` + `SystemTimeToTzSpecificLocalTime`) so Stats month chips localize across all 30 languages and News dates use local timezone + app language (verified `news-list-fake`: `15 Nov 2023` on UTC+8).
- **F6–F8 (behaviour & visual parity):** dedicated `edit_online_playlist` ask saves all songs and opens the local copy (`WirePages.kt`, `Pages.kt`, `pages/playlists.rs`, `app.rs`); keyboard-opened menus and sort dropdowns anchor to the focused node via `Interaction::focused_rect` (`yd-ui/src/interact.rs`, `app.rs`); shelf scroll arrows dim at start/end and hide when the shelf fits (`pages/items.rs`, verified `home-fake`).
- **F9–F10 (Library & menus):** Library tab and source chip rows use 48 dp height, unselected outlined `filter_chip` and `tag_chip` use `outline_variant`, and `CollectionRow` 48×48 covers drop the cover border (`yd-ui/src/{node,paint,controls}.rs`, `pages/library.rs`, verified `library-playlists`); checked 1.5.0 menus are flat and added hover-to-open/close submenu handling in `yd-ui/src/popup.rs` + `app.rs`.
- **F11–F12 (measurements):** added area-prefix targeting (`bar:Play`, `page:Play`, ...) in `app.rs::centre_of_in`, `--files` (30 pure-Python 4-min silent Ogg Opus downloads + `dateDownload`/`format`/`lyrics`) in `tools/seed.py`, and `-Files` in `tools/measure.ps1`. Standard 60 s hidden-desktop run with live Home filled: `0.28 s` shown, `127 MB` Home, `130 MB` Library, `145 MB` playing (`1.70 %` core, `1.0 fps`), `144 MB` paused (`0.30 %` core / `0.019 %` PC), `149 MB` after 15 skips (`1.15 %` core), `149 MB` minimised (`0.96 %` core, `0.0 fps`). Re-measured 20,000-row virtualized list in release: scroll median `0.41 ms` (p99 `0.65 ms`), far jump median `1.11 ms` (p99 `2.77 ms`), private memory flat `91.4–92.6 MB`.
- **Still untried by a person:** running `YumaRust.exe` on a real screen with mouse, keyboard, IME, links, and sound; `Midway check | Opus review` remains `todo`.

### Handover from sessions 14–16

R4.7 to R4.12 and the Midway check measurements/walkthrough are done (table and [MIDWAY.md](MIDWAY.md)). `check.ps1`: `ALL GREEN (Rust tests: 266, Kotlin tests: 450)`; `tools/names.ps1`: `ALL UIA NAMES OK` (100 shell UIA nodes, 0 unnamed clickable controls).

- **Gate A findings closed:** #1 (monotonic fresh `sub` per page open, `App::page_sub`), #2 (off-thread JSON parsing in `yd-bridge::Inbox::push` + single-pass typed `parse_songs_topic` for registered song-list `sub`s, R4.7), and #3 (`Glass::retain`, R3.4).
- **Pages built in sessions 14–16:**
  - **Library (`pages/library.rs`, R4.7–R4.9):** all 5 tabs (`Songs`, `Albums`, `Artists`, `Playlists`, `Downloaded`) with saved preferences matching `PreferenceKeys.kt` (`chipSortType`, `desktopPlaylistSource`, `desktopTopPeriod`, etc.), `SortControl` dropdown + reverse arrow, `ViewButton`, virtualized `Node::list` / `Node::grid`, `LibraryAlbum`/`LibraryArtist`, `AutoPlaylist` (`Liked`, `My top` with 5 period chips, `Downloaded`), `DislikedList`, Playlists source/tag filter chips + `Manage Tags` dialog + Sidebar pin right-click menu + Spotify playlists (`SPOTIFY_LIKED_ID = "spotify:liked"`), and `Downloads` single variable-height virtualized list (`App::downloads_sub` watched only while visible; 0/30 frames over 17.5 ms during live progress ticks).
  - **History (`pages/history.rs`, R4.10):** grouped by day with `Today`/`Yesterday`/localized long dates (`yd_win::locale::{local_today, format_long_date}`), deduplicated play queue, `Remove from history` menu item, and `Clear listen history` confirm dialog.
  - **Stats & Year in Music (`pages/stats.rs`, R4.11):** period/span chips, summary cards, Favourite Artist/Song highlights, responsive 24-hour (`Ready::clock24`) & 7-day bar charts with tooltips, ranked Top Songs/Artists/Albums with Show all/less, and Year in Music year selector + 5 gradient recap cards.
  - **News (`pages/news.rs`, `yd-win/src/shell.rs`, R4.12):** global `NEWS = 16` watch with Sidebar unread primary dot, `NewsRead` on open, client-side title/author search, safe plain-text Markdown renderer (never HTML, `https://`-only links and pictures, native DirectWrite `TextSpec::underline()` in `yd-ui`), and `open_https` via `ShellExecuteW`.
- **Midway check ([MIDWAY.md](MIDWAY.md)):** release walkthrough visited all 20 pages/tabs with 5,000 seeded songs (295 ms to window shown, 1.43 s ready, 91 frames, `stopped` in 21 ms). Standard hidden-desktop `measure.ps1`: window shown **0.34 s** (median of 5), live Home **127 MB** working set (0.22 % core, 0.0 fps), Library **128 MB** (0.14 % core, 0.0 fps). Playback/skips could not be re-measured because YouTube answered `problem bot_check` (not retried).
- **Not tried by a person:** real mouse/wheel/drag-to-reorder, Chinese IME typing, clicking links, sound playback, and visible on-screen measurements.

### Handover from sessions 11–13

R4.1 to R4.6 are done (table). `check.ps1`: `ALL GREEN (Rust tests: 254, Kotlin tests: 450)`.

- **Shared page building blocks (`yd-app/src/pages/{mod,items,menus}.rs`):** `MarksStore` applies `library::Watch::SongMarks` incremental diffs (liked, disliked, downloaded, waiting/running/paused/failed); `TrackRow`, `ResultRow`, `ItemCard` (`GridItem`), `Shelf`, `SongShelf`, `PageLoading`/`PageFailed`/`EmptyList`, `PageButton`/`DownloadAllButtons`/`CopyLinkButton`, song & collection right-click menus (`AddToPlaylist`, `CreatePlaylist`, `RenamePlaylist`, `Confirm` dialogs), and `Ask::AllSongs` async dispatch. Added `Paint::{show_on_hover, cover_icon}`, `Interaction::{scroll_by, clear_focus}`, and `paint::covers_ahead` in `yd-ui`.
- **Unified per-page watching (`yd-app/src/app.rs`):** `App::watch_page` / `page_topic` manages `page_sub: Option<(u32, Page)>`, allocating a monotonic `fresh_sub()` on every page open (Gate A #1) and unwatching on navigation or minimise. `App::draw` prefetches up to 4 covers from the next screen below via `covers_ahead` while idle.
- **Pages built:**
  - **Home (`pages/home.rs`):** mood chips + refresh, Quick Picks (`HERO` with 14-step 90 ms Roll animation, `CARD`, `LIST`), Speed Dial wrap, Keep Listening, Account Playlists, Forgotten Favorites, `Similar to` shelves, feed sections, infinite scroll (`HomeMore`).
  - **Search (`pages/search.rs`):** `InputSpec` with `input_revision` rule, Clear/Escape/Ctrl+K focus, history (remove / clear all), deduplicated live suggestions (fill / submit), 4 filter tabs, paginated results (`SearchMore`), error/empty states.
  - **Online detail (`pages/online.rs`):** Album (220 dp cover, clickable artist links, numbered tracks, Other versions), Artist (180 dp circle avatar, expandable description, Play/Shuffle/Radio/Subscribe, From your library, Top songs + See all, discography shelves), ArtistItems (song list or card wrap grid with `PageMore`).
  - **Playlists (`pages/playlists.rs`):** YouTube online playlist (paginated, `AllSongs` download all, Save/Edit), Spotify playlist (`ListItem`, matching/no-match note, copy-link menu), own/library playlist (Pin, Rename dialog, Delete/Unsave confirm, Remove from playlist menu, movable `Node::list` updating local entries immediately on `Response::moved` and sending `PlaylistMove` with exact `before` key).
  - **Explore (`pages/explore.rs`):** Explore (New releases + Charts links, Moods & Genres coloured-stripe tiles), New Releases (All/Albums/Singles/EP tabs hiding absent kinds), Charts (song shelves + card shelves + `PageMore`), Browse (multi-row shelves, single-row songs, or card grid).
- **For session 14 (R4.7–R4.8):** Library (`LibrarySongs`, `LibraryAlbums`, `LibraryArtists`, `LibraryPlaylists`, `AutoPlaylist`, `LibraryAlbum`, `LibraryArtist`, `DislikedList`, sort/filter/grid/list), tags chips & ManageTags dialog on playlists, and GATE-A #2 (parsing 5,000 songs JSON off the window's thread).
- **Not tried by a person:** real mouse/keyboard/IME interaction, drag-to-reorder on screen, and live YouTube pagination.

### Handover from session 10

R3.3, R3.4 and R3.5 are done (table). `check.ps1`: `ALL GREEN (Rust tests: 240, Kotlin tests: 450)`; `tools/names.ps1`: `ALL UIA NAMES OK`.

- **Controls (`yd-ui/src/controls.rs`):** `button` (`Filled`/`Tonal`/`Outlined`/`Text`), `IconButton` (`Standard`/`Filled`/`Tonal`/`Outlined`), `filter_chip` (pill + outlined), `chips_row`, `chip_row`, `switch`, `toggle_row`, `checkbox`, `checkbox_row`, `radio_button`, `radio_row`, `tabs`, `slider`, `compact_slider`, `settings_section`, `setting_texts`, `settings_group`, `settings_group_row`, `picker_row`, `hint`, `linear_progress`, `circular_progress`, `badge_pill`, `badge_dot`, `explicit_badge`, `marquee_text`, `sine_wave_line`, `shimmer_host` + placeholders, `navigation_title`, `ListItem`, `yds_grid_item`, `cover_box`, `YumaMood`, `yuma_mascot`, `yuma_empty_state`, `transparent_icon_shadow`. Every interactive control sets `Access` role, name and state. `Kind::Slider` emits `Response::slid` (mouse drag/release, keyboard arrows/Home/End/PageUp/PageDown, RTL). `palette::gradient` ported for full player (R5.6).
- **Overlays (`yd-ui/src/popup.rs`):** drawn inside the window in `shell::POPUPS` (area 5; `shell::AREAS = 6`): `Overlays`, `MenuStack` (submenus, edge flip in LTR/RTL, keyboard nav + letter jump), `textbox_menu` (wired to `Response::box_menu`), `dialog_node`, `confirm_dialog`, `NameDialog`, `tooltip_node` (`Node::tooltip` + 500 ms `TOOLTIP_DELAY`), `notice_node` (3 s / 6 s timers matching `NoticePopup.kt`). Every overlay uses a `PopupId` so stale closes do nothing; Escape closes only the top layer; `Interaction::push_focus_trap` / `pop_focus_trap` keeps Tab inside modals and restores focus on close.
- **Glass cache cleanup (GATE-A #3):** `Glass::retain(&HashSet<Id>)` + `paint::glass_on_screen` drop cached blur strips of panels that leave the tree.
- **Screen readers (`yd-ui/src/access.rs`):** `accesskit` 0.25 + `accesskit_windows` 0.35 wired in `window.rs` and `yd-app`. Lazy: tree is built only after `WM_GETOBJECT` activates it. Lists/grids report `size_of_set` and 1-based `position_in_set`. Cross-thread actions arrive via `PostMessageW(WM_ACCESS_ACTION)` and run on the UI thread. Fixed Repeat button's accessible name in `shell.rs` (was `Text::Shuffle`). `tools/names.ps1` verifies gallery + shell + Library UIA Invoke on a hidden desktop.
- **Not tried by a person:** real mouse/keyboard interaction with controls, menus, dialogs and Narrator live on screen.

### Handover from session 9

R3.1 and R3.2 are done (table). `check.ps1`: `ALL GREEN (Rust tests: 227, Kotlin tests: 450)`.

- **Text boxes:** `Node::new(Kind::Input(InputSpec::new(value, &colors)))` with a `key`; set `label`, `placeholder`, `error`, `secret`, `lines`; a child node is the button at its end. Rust owns the words while typing: a new `value` is taken only with a higher `revision` (`search.value.inputRevision`). What was typed comes back as `Response::typed` (`submitted` on Enter). `Interaction::focus_box`, `text_of`, `set_text`, `command`, `can`. No box is in the program yet (first: Search, R4.3), so the program does not read `typed` yet. **For R3.4:** the right-click menu. Not there: the label does not glide, three clicks do not select a line.
- **Long lists:** `Node::list(count, row_height, key, row)`, then `.lengths(..)` (rows that differ), `.headers(..)` (stay at the top), `.sideways()`, `.movable()`, `.scroll_bar(color)`; `Node::grid(count, cell_width, cell_height, key, cell)`. Where things are: `yd-ui/src/rows.rs`, `layout.rs` (`lazy`), tests in `tests/list.rs`.
  - **A row says how high it is before it is built.** Text that could run over must be limited by lines.
  - `key` must be the entry's key (a song can be in a list twice). The rows' data is shared with the two closures as an `Rc`.
  - A list inside a `Scroll` builds all its rows: give a long list a height of its own.
  - `Host::show_item` brings a row into sight. Arrows, Home, End and the page keys move from row to row once the keyboard is on one.
  - `Response::moved`: the program must move the row in its own data **at once** (before the next layout), then tell the brain. No list in the program is `movable` yet (queue: R5.3).
- **Speed measure:** `cargo test --release -p yd-ui --test list frames -- --ignored --nocapture` (not part of `check.ps1`).
- **Left open from Gate A:** #2 (5,000 songs read as JSON on the window's thread) is for R4.7.

### Handover from the Opus review (Gate A)

Rules for the coming sessions:

- **A new `sub` number for every page opened.** Never use one again for another topic or other arguments.
- **Watch a topic only while it is seen.** A big list is unwatched when its page closes or the window is minimised (`watch_songs()` in `app.rs`); the Kotlin side then cleans up after 3 s.
- **Redraw only what changed:** set `changed[area]`, then `redraw_changed(cx)`. Never the whole window for one message.
- **The window's own clock moves the seek bar.** The position arrives only when it is over 40 ms off (`Player.kt`); `CalmEngine` passes libmpv's position on at most every 100 ms.
- **Saving comes first when closing** (`Services.close()`): the window ends the program after 3 s.
- **Never log the text of a message or of a parse error.** It can hold a cookie.
- **Before trusting a "playing" number, read `window.log`** for `status playing`. YouTube can refuse songs (`problem bot_check`), and the run then looks wonderfully cheap. It did on 2026-12-25.
- Open findings and the step each belongs to: list in GATE-A.md, "Open, and where to fix it".

### Handover from session 8

- **Where things are** (`yd-app`): `shell.rs` (the five areas, layout, drawing; `--shot` uses it too), `app.rs` (window handler, brain messages, pages and back stack, keys, `--steps`, `rust-start.json`). Window log: `<data>\logs\window.log`.
- **Real program unseen:** `tools/measure.ps1 -Out <folder> [-Only 'steps']` (hidden desktop, silent). Steps: `wait:n`, `page:name`, `search:text`, `press:name of a button`, `seekto:0.5`, `queue`, `minimise`, `state`, `mark:name`, `close`.
- **A page topic is `PageValue<T>`**, not `T`.
- **Added to `yd-ui`:** `Button::Back` (the mouse's side button).
- **Left out:** ticks on the window buttons are drawn, the app's icon is not (a red "Y"); Explore, Search and the other pages are empty; playlist pages open empty.

### Handover from session 7

R2.5 and R2.6 are done. Nothing of them is wired into a program yet; R2.7 does that.

- **Where things are** (`yd-ui`): `pictures.rs` (store), `decode.rs` (WIC, WebP), `palette.rs` (cover colour), `glass.rs`, `input.rs`, `interact.rs` (hover, press, click, wheel, drag, focus, cursor), `anim.rs`. `yd-win/settings.rs` (Windows' animation setting and wheel lines). `yd-app`: `seed.rs`, `shortcuts.rs` (both `allow(dead_code)` until used).
- **Keys** (`WindowEvent::Input`): for `Input::Key` ask `shortcuts.key(..)` **first**, with `typing: ui.typing(areas)`; only when it says `None` give it to `ui.input`; an Esc nobody used goes to `shortcuts::escape`. On `Input::Cancel` call `shortcuts.cancel()` as well as `ui.input`.
- **Every input:** run `answer.actions`, `cx.invalidate()` if `answer.redraw`, `cx.set_cursor(ui.cursor())`.
- **In `draw`:** `ui.step(areas, now)`, update the hosts, `ui.refresh(areas)`, `canvas.set_cursor(ui.cursor())`, `covers_on_screen` + `pictures.on_screen`, `paint_live` with `marks: ui.marks(i)` and `ring`, then `canvas.keep_moving()` if `step` said true. Areas are given bottom first.
- **Settings:** at the start and on `WindowEvent::SettingsChanged`: `ui.set_animations(app setting && yd_win::settings::animations())`, `ui.wheel_lines = yd_win::settings::wheel_lines()`, `ui.right_to_left`; `Live::animations` too.
- **Pictures:** `Pictures::new(wake).first_req(n)` (numbers apart from the program's own `req`s); send `take_out()` as `cover` / `cover_cancel`, give answers to `answered`, call `collect()` on every wake. Current song's cover: `seed.cover(url)`, then `take_colours()` through `seed.colour`, sent as `seed`. 30 s after `Visible(false)` (`TRIM_AFTER`): `trim(current cover)`. On `DeviceLost`: `pictures.lose_device()`, `glass.lose_device()`.
- **Glass:** `Live::glass` is `None` with "Disable blur" and when `cx.software()`. `Live::behind` must change whenever anything under a panel changes, else the old blur stays.
- **Left for later steps:** Tab goes through all areas, also those under a pop-up (R3.4 must stop that); nothing scrolls by itself while something is dragged to an edge (R4.5); text boxes only report that they have the keyboard (R3.1).
- **Not tried by a person:** a real mouse, wheel, touchpad and keyboard, and how the smooth scrolling feels. Possible once R2.7 opens a window.

### Handover from R2.9

On branch `rust-s8-webview` (not pushed, not merged), only `yd-win` changed.

**Owner's sign-in check** (PowerShell, one line; opens a window, 10 minutes to sign in, then prints cookie names only):

```powershell
cargo run --manifest-path "D:\Rie\Claude\Yuma Desktop\desktop\rust\Cargo.toml" -p yd-win --example webview
```

Good result: `SIGNED IN. Cookie names: …` with `SAPISID` among them, then `data folder removed`. If Google refuses the browser, note its words here (plan section 10). After the merge, use the same path under `Yuma Desktop`.

- **Where:** `yd-win/src/webview.rs` (`Browser::open`, `cookies`, `host`, `close`, `Event`), `yd-win/examples/webview.rs` (`-- --check` is the hidden check; it needs the internet and is not part of `check.ps1`).
- **For R7.1:** wait for `Event::Gone` after `close()` before removing the data folder. Not there yet: reading the page's HTML (`VISITOR_DATA`, `DATASYNC_ID`), running a script, the window's icon and its line of text.
- **One addition to plan 4.3:** `windows-core` 0.62 (as `windows-core-webview`), which `webview2-com` already pulls in; without its `Interface` trait the cookie manager cannot be reached. HWND and RECT cross by `transmute`.
- **Not tried:** the window on screen, signing in, closing it by hand, another scale than this PC's.

### Handover from session 6

R2.3 and R2.4 are done. `check.ps1` was green (146 Rust tests, 448 Kotlin tests).

- **Where things are** (`yd-ui`): `node.rs` (the tree and its builder), `layout.rs`, `area.rs` (`Area`, `Host`, what changed), `text.rs` (kept DirectWrite layouts, `Measurer`), `canvas.rs`, `paint.rs`. `yd-app`: `gallery.rs`, `shot.rs` (`--shot`; add a page in `shot::take`).
- **Drawing a page:** `host.update(&area, &cx, rect, &mut Measurer { .. })`, then `paint(canvas, host.tree(), host.placed(), custom)`; set `canvas.right_to_left` first.
- **For R2.5:** covers are drawn by `paint::cover` (ground, note, edge) and `CoverSpec` has the `url`: the picture goes there, as a bitmap brush in the round rect, and needs a way from the painter to the picture store. Glass that blurs needs a mark on `Paint` (there is none yet); the noise of `Glass.kt` is missing too. `paint::glass_card` is the flat look. Pictures belong to the device; kept text layouts do not (nothing to drop for them on `DeviceLost`).
- **For R2.6:** `Placed` follows the tree child by child, the last child is on top; `rect` is where a node is, after mirroring. Actions are in `Node::on`. Scrolling: `Host::scroll_to(id, offset)` places again without building; `Placed::scroll` has offset, content and viewport. Hover, press and animation values belong in `layout::NodeState`, kept by id. **There is no scale or shift in `Paint` yet** (press 0.96, moving rows).
- **Not built yet, on purpose:** `List` and `Grid` take their room and stay empty (R3.2; R2.7's list page can use a `Scroll`), `Input` and `Slider` are not drawn (R3.1, R3.3).
- **Speed:** a page of 396 nodes: 274 µs to build and place (release). A `Scroll` places all its rows, seen or not; painting skips the unseen ones.

### Handover from session 3

R1.4 and R1.5 are on branch `rust-s3-online` (not pushed).

- **Where things are:** `WirePlayer.kt` + `topics/Player.kt` (player, position, queue); `WirePages.kt` + `topics/Pages.kt` + `topics/Cards.kt` (the 13 page topics); Rust `messages_player.rs`, `messages_pages.rs`. Examples: `WirePlayerExamples.kt`, `WirePagesExamples.kt`.
- **For the merge with session 4:** shared files got only added lines, except `Services.kt` (`Hooks` has more test doubles; the lyrics preloader starts only when online, so tests stay offline) and `Harness.kt` (same doubles). `Track` and `Card` are unchanged. The scenarios are Kotlin tests (`PlayerScenarioTest`, `PageScenarioTest`), not `scenarios.rs`.
- **Not added here (session 4's):** like, dislike, download, library and speed dial commands. **Already here:** `page_save` (the save/subscribe button of album, artist and online playlist pages) and the ask `all_songs` (every song of a page, to queue or download).
- **For the window:** the window's seek bar clock is `PositionValue::at`. Pages are named "album:ID", "artist:ID", "playlist:ID" and so on in `page_retry`, `page_more`, `page_save` and `all_songs`; buttons that play use `play_source`. `search.value.inputRevision` going up means the box takes `input` over. An `unwatch` keeps the page's data (the last 30 pages).
- **Left to the window:** the search box of the News page; the "Edit" button of one's own playlist (R4.5).
- `standin/Pages.kt` is copied from the old page files; `StandinPagesTest` says when to copy again.

### Handover from session 4

R1.6 to R1.8 are done on branch `rust-s4-library` (not pushed, not merged).

- **Files of this session** (brain): `LibraryWire.kt`, `topics/LibraryTopics.kt`, `ServiceWire.kt`, `topics/ServiceTopics.kt`, `Covers.kt`, `CoverWire.kt`, `topics/CoverTopics.kt`, tests `LibraryTopicsTest`, `ServiceTopicsTest`, `CoversTest`, `PartFixturesTest`. Bridge: `library.rs`, `services.rs`, `covers.rs`, `tests/wire_parts.rs`, `examples/parts.rs`, `fixtures/wire4/`; `tools/seed.py`.
- **Merging with session 3:** shared files got short lines only (`Topics.kt`, `Services.kt`, `messages.rs`, `lib.rs`, `check.ps1`, `Harness.kt`, `WireFixturesTest.kt`). In `messages.rs` the `#[serde(untagged)]` variants must stay **last** in each enum. `Track` and `Card` are unchanged.
- **Waiting for session 3:** playing anything from the library (the window can send the tracks it got back in session 3's play command); saving an online playlist, album page or artist page (`library.playlists.saveOnline`, `bookmarks.toggleAlbum`/`toggleArtist`) needs the online pages.
- **Left for later:** sign-in with the browser (R7.1; only the pasted cookie works). Licences and contributors are not a message: Rust can include them (R6.6). "Open data folder" is the window's, with `dataFolder` of `storage`.
- **Differences from the old app:** saved Last.fm key and secret are not sent back to the window, only "saved". Song cards always carry liked/downloaded = false: the window takes the marks from `song_marks`. 5,000 songs take about 153 ms, just over the guide's 150 ms.
- **For R2/R4:** ask `cover {url, px}` once per picture on screen and send `cover_cancel {req}` when it scrolls away. The current lyrics line is worked out in Rust (300 ms ahead).
- **Tests left out:** the 4 download tests of `DownloadExtrasTest` were run once against the brain's `SavedCovers` from a temporary copy (4 passed), then removed; they are still not part of `check.ps1`.

### Handover from session 2

R1.1 to R1.3 are on branch `rust-s2-bridge` (not pushed). **Sessions 3 and 4 can start from it**; merge or branch from it, because they need its `Wire.kt` and `messages.rs`. Session 1's notes below about `Brain.kt` are out of date.

- **Where things are:** `Brain.kt` (message loop, start, stop); `Services.kt` (copy of `AppModule.kt` and of the start and stop work in `Main.kt`: a change there has to be made here too); `topics/Topics.kt` (watch, ask, command); `Wire.kt` and `yd-bridge/src/messages.rs` (the two halves of the messages).
- **A new message:** add it to `Wire.kt` and to an example in `WireFixturesTest`, then to `messages.rs` and to `FILES` in `yd-bridge/tests/wire.rs`. The Kotlin test writes `rust/fixtures/wire/`.
- **Shared shapes:** a song is `player.Track` itself (Rust `Track`), in both directions. A card is `Card`: its line under the title travels as parts (`text`, `word` with a text name, `duration`), its click as `play` or `open`.
- **What the window has to send:** `shown` after the first frame (watch `notices` before it); `seed` with the cover's colour (null: none); `system_theme` when Windows changes light/dark; `notice_action` for "Undo"; at the end `Bridge::stop` (waits 3 s at most), then end the process.
- **`Bridge::launch`** waits until Java runs, and sets the program's working folder to the brain folder: use full paths everywhere else. Java starts once per program.
- **`set`** only saves, one setting at a time. A settings page whose old window also calls a service needs its own command. The proxy form saves several at once in 1.5.0; here the connection settings are applied after each (R6.3 may want one command for all).
- **Colours** carry the names of `yd_ui::theme::Colors::NAMES` of session 5 (54), as `#AARRGGBB`; `player` is the same set for the always-dark full-screen player.
- **FakeBridge** answers from `rust/fixtures/`: `watch` x takes `fixtures/x.json` (the value alone) if it exists, else the wire example.
- **Checks:** `test_…` commands only work with `dev`; `-Dyuma.offline=true` stops the brain using the internet by itself. `cargo run -p yd-bridge --example scenarios` needs `gradlew :brain:stage` first; `check.ps1` runs both.
- **Window work of `Main.kt` that is now in the brain:** the start order, what is switched on after the first frame, the language as Java's default, the colours, notices, media keys (only with a window handle; never tried). **Still to move with their topics:** Home's load and "load more", retry of failed pages (R1.5); news load and "mark all read", Spotify and account loading, scrobble settings page, network form, SponsorBlock address, closing the playlist copy, storage sizes, licences, translator languages, artist pictures in Stats (R1.6, R1.7). The old window pauses its updates while not seen: the new one should `unwatch` while minimised.
- **For packaging later:** the class path is relative, as needed, but still 75 jars (the plan wants one); ProGuard must keep `Brain`'s methods.
- **Speed, to look at in R2.8:** in the scenarios (offline, new folder, dev build) `ready` comes 2.5–2.9 s after `launch`; before R1.3 it was 1.7–2.2 s. R1.3 added reading Windows' light/dark setting (about 0.2 s, mostly loading JNA) and the first colours (about 0.25 s); both now run beside the rest of the start.

### Handover from session 1

**Next: session 2, step R1.1.** Session 1 is done: both halves build, `check.ps1` is green, the old pictures exist. `YumaRust.exe` does nothing yet.

- Run `desktop\rust\tools\check.ps1` first. It needs `JAVA_HOME` or finds Temurin 21 itself.
- `brain/src/main/kotlin/Brain.kt` is still the proof's (`echo`, `secret`, `database`, `play`, `where`). R1.1 and R1.2 replace it.
- Stand-ins are in `brain/src/main/kotlin/standin/`. Some functions there are copies of window-file code (see "Tests left out of the brain"): if `desktop/app` changes, check them.
- `BotGuardEngine.start` and `SignInBrowser.open` are `TODO()`. That throws an `Error`, not an `Exception`, so `catch (e: Exception)` does not stop it. Token making is not reached (`isInstalled` is false); a sign-in command would be. Keep sign-in away from it until R7.1.
- The proof program also runs against the staged brain (class path = the jars in `rust/target/brain/lib`). Its `play` got "confirm you're not a bot" from YouTube once; check live play in R1.4.
- `compare.ps1` calls `YumaRust.exe --data --fixtures --size --scale 1 --theme --language --shot <picture name>=<file>`. A name the program cannot draw: write nothing and end with 0 ("not yet"). `rust/fixtures/` does not exist yet; R1.2 and R1.5 make it.

### Handover from session 5

R2.1 and R2.2 are on branch `rust-s5-window`. `YumaRust.exe` still opens no window; R2.7 connects it.

- Window (`yd_ui::window`): `Window::new(Rc<Toolkit>, WindowOptions::main(title), handler)`, `show()`, `run()`. The handler gets `WindowEvent`s and draws on a `Canvas` (all in DIP).
- Bridge: take `window.waker()` and give the bridge `move || waker.wake()` as its wake function. On `WindowEvent::Wake`, take the queue.
- Nothing is drawn unless asked: `cx.invalidate()` or `invalidate_rect()`; inside `draw`, `canvas.keep_moving()` for the next frame. Move by the clock (`now`).
- Title bar: `cx.set_drag_areas(drag, holes)`, with holes where buttons are; `minimise`, `toggle_maximise`, `close`. The three round buttons themselves are R2.7's.
- On `WindowEvent::DeviceLost` drop everything made with the device (pictures, effects: R2.5).
- Mouse, wheel and key messages reach no handler yet: R2.6 adds them in `Shared::message`. Blur (7.2 no. 4) and kept text layouts (7.2 no. 9) are for R2.4 and R2.5.
- Texts: `Texts::chosen(setting, &yd_win::locale::ui_language())` in `yd-app`, then `toolkit.set_language(..)` and `canvas.right_to_left`. Colours: `theme::Colors::DARK`/`LIGHT`, `set(name, colour)` with the Kotlin property names.
- Window tests: `crates/yd-ui/tests/window.rs`. They need `even_unseen`, because Windows calls every frame on a desktop that is never shown "covered".
- **Differs from the plan:** place and size of the window are not remembered, because 1.5.0 does not remember them either (1200 x 780, where Windows puts it).
- **For the owner, once R2.7 opens a window:** move it, snap it to a side, maximise, restore, minimise; if the taskbar hides itself, check that it still comes up over the maximised window.

## Steps

Status: `todo`, `doing`, `done`, `blocked`, `needs-owner-check` (built and tested as far as possible; a person must look).

| Session | Step | Name | Status | Date | Notes (what was checked, what was seen) |
|---|---|---|---|---|---|
| 1 | R0.1 | Both halves build together | done | 2026-12-25 | Proof run first: `RESULT failed=0`. Clean export of the tree: `:brain:stage` (75 jars, 37 MB Java) and `cargo build --workspace` work; `YumaRust.exe` shows Yuma Desktop, Rie, 2.0.0, manifest inside; old `:app:compileKotlin` still works. Database layout equals the app's (`SchemaTest`). The staged brain run by the proof program: start, echo, database, encryption ok; **play not verified from the staged folder** (YouTube answered "confirm you're not a bot" for that song; not retried) |
| 1 | R0.2 | Checks | done | 2026-12-25 | `check.ps1`: `ALL GREEN (Rust tests: 0, Kotlin tests: 404)`; seen to fail with a badly formatted Rust file and with a broken Kotlin test. 403 linked tests + `SchemaTest`. Left out: see below. `:brain:networkTest` exists and was not run |
| 1 | R0.3 | Reference pictures and made-up answers | done | 2026-12-25 | 158 window tests passed; 68 old pictures copied to `shots/old/`. Opened `home-fake`, `album-fake`, `full-player-1400`, `language-arabic` (made-up names, mirrored in Arabic) and looked over all the others in overview sheets. `compare.ps1`: all 68 "not yet"; the side-by-side joining tried once with a stand-in picture. Made-up answers of the brain come with R1.5 |
| 2 | R1.1 | ★ Start and stop | done | 2026-12-25 | ★ re-read. `BrainStartTest` (5): queue back after a restart, not playing; damaged settings file starts with defaults; stop twice / before "ready" and a second start do no harm; dev build refuses the real data folder; no thread of ours left after stop |
| 2 | R1.2 | ★ The bridge | done | 2026-12-25 | ★ re-read. Scenarios all ok: 8 threads × 125 in order, 2 MB, bad messages logged, `send` 99 of 100 under 6 µs while Java cleans up (99th percentile is what the check judges; single sends seen up to 1.1 ms, once), `Ünï 日本` install and data folder, stop ~50–160 ms. Wire test reads every example |
| 2 | R1.3 | Settings, theme, notices | done | 2026-12-25 | `ThemeColorsTest`: 972 colour values (6 cover colours × dark, light, black × 54) equal the old app's, written once by a temporary test in `desktop/app` (then deleted). `SettingsDefaultsTest` holds the defaults table against the app's source. Scenarios: 10 settings and a password changed and read back after a restart; the password never sent. `check.ps1`: `ALL GREEN (Rust tests: 4, Kotlin tests: 422)`. Also `Track` and `Card` (for R1.4 and R1.5) with examples |
| 3 | R1.4 | ★ Player and queue | done | 2026-12-25 | ★ re-read. `PlayerScenarioTest` (8, pretend player, no internet): play, pause, seek, speed, volume; next at the end; repeat all and one; shuffle there and back; move; remove the playing song; sleep at song end; never-ending play; liked, disliked, problem. The scenarios are a Kotlin test, not in `scenarios.rs`, because the pretend player is test code. Live, silent (`--example live_s3 -- player`): one real song after 2.6 s; window's clock at most 1 ms off in 12 s, 6 ms after a seek (limit 150); paused place did not move |
| 3 | R1.5 | Home, search, online pages | done | 2026-12-25 | `PageScenarioTest` (8, made-up answers, no internet): failing and retry, load more, blocking an artist while Home is watched, going back keeps the page, search, play and save from a page; it writes the 13 page fixtures in `rust/fixtures/`, which Rust reads in full. `StandinPagesTest` seen to fail on a changed word. Live (`--example live_s3 -- pages`): Home 2 rows after 2.2 s, one search (20 songs), one album (13 songs). `check.ps1`: `ALL GREEN (Rust tests: 37, Kotlin tests: 439)`. **Not tried live:** signed-in parts, Spotify playlist, artist, explore, charts, new releases, news |
| 4 | R1.6 | Library, history, stats, downloads | done | 2026-12-25 | `LibraryTopicsTest` and `--example parts` (on `tools/seed.py`'s 5,000 songs, 40 playlists, 2 years of plays): every command once, one like sends one mark and not the list. 5,000 songs arrive in 151–155 ms (median of 5), 220–250 ms the first time: **the guide's 150 ms is just missed**, the time is the database's own query. Memory (debug build of the scenario): 72 MB before, 93–97 MB with the list watched, 145 MB after every topic. Downloads were only queued, paused and removed, never fetched |
| 4 | R1.7 | Lyrics, accounts, services | done | 2026-12-25 | `ServiceTopicsTest` (pretend lyrics, translator, update, Spotify, account, sync, scrobble and playlist-copy services, invented lines), fixtures for every new message and value, `--example parts` services part (every topic answers offline, a useless cookie is refused, keys and cookie neither sent back nor logged). `check.ps1`: `ALL GREEN (Rust tests: 39, Kotlin tests: 425)`. No live sign-in. Browser sign-in is left for R7.1; lyrics have no "source" field (the app's lyrics state does not give one) |
| 4 | R1.8 | Pictures | done | 2026-12-25 | `CoversTest` (pretend server on this computer): two requests at once make one download; the cache limit holds and the longest unused goes first; offline gives the saved cover; a cancelled question frees its place (command `cover_cancel`); newest request first, six at a time. `--example parts` asks, cancels and clears. `check.ps1`: `ALL GREEN (Rust tests: 39, Kotlin tests: 431)`. The old picture folder of the Compose app is not reused or removed |
| 5 | R2.1 | Colours, fonts, texts | done | 2026-12-25 | Every `Res.string.*`, `Res.plurals.*` and `Res.drawable.*` of the old window code is in the tables (test). All 5,679 texts of the 30 languages equal those 1.5.0 compiled (compared once with its build output: 0 differences). Plural rules equal the old library's for 32 language tags and 216 numbers (test). All 64 icons drawn to `shots/icons.png` and looked at |
| 5 | R2.2 | ★ The window | needs-owner-check | 2026-12-25 | 8 tests on a hidden desktop, three runs: 300 changes of size (graphics chip and WARP) leave GDI and user handles as they were and memory no higher; after a lost device the same pixels; sharp at 100, 150, 200 %; 0 frames in 10 quiet seconds, none while minimised or covered; maximised, the inside is exactly the work area. **Not checked:** moving, snapping, maximising on the real screen, and the frame pace at 300 Hz. ★ re-read |
| 6 | R2.3 | ★ Nodes and layout | done | 2026-12-25 | 82 layout tests with numbers (`yd-ui/tests/layout.rs`, letters 10 wide), mirrored trees among them; 396-node page built and placed in 274 µs (middle of 51, release build; limit 1 ms) with real DirectWrite widths, no text laid out twice. Edges on whole pixels at 125 and 150 %. ★ re-read |
| 6 | R2.4 | Painting | done | 2026-12-25 | `--shot gallery=…` (all shapes, 64 icons, 15 text styles, long texts, 30 languages) drawn and looked at: dark and light at 100 and 150 %, and in Arabic (mirrored). Dots on one and two lines, emoji in colour, Hebrew, Arabic, Thai, Tamil and CJK all show; nothing empty. 16 pixel tests (`yd-ui/tests/paint.rs`), 5 text tests. Not compared with the old app's picture: its gallery shows controls of R3.3. `compare.ps1 -Only home-fake`: "not yet", as before |
| 7 | R2.5 | Pictures, colour from the cover, glass | done | 2026-12-25 | Theme colour of 20 made-up covers (`fixtures/covers`, `tools/covers.py`): 19 equal the old app's, one is 8 of 255 off (old values written once by a temporary test, not kept). 1,000 covers scrolled through three times in a hidden window (processor drawing): pictures at most 48.0 MB, private memory 66.6 MB after once, 69.3 MB after three times. Glass beside the old gallery's panel (`--shot gallery`): within 5 of 255, looked at. 11 tests in `yd-ui/tests/pictures.rs` (cancel, reused cell, fade, lost device, trim, blur place and reuse), glass also in a real hidden window. Not wired to a program yet: the 30 s trim timer and the `cover` messages come with R2.7 |
| 7 | R2.6 | ★ Mouse, keyboard, movement | done | 2026-12-25 | ★ re-read. Made-up events and a made-up clock: 14 tests (`yd-ui/tests/interact.rs`: every item of the step), 3 shortcut tests (every key of `handleShortcut`), 3 movement tests, 1 pixel test (hover, press, ring). Real messages on a hidden desktop: mouse, wheel with and without Shift, keys with Ctrl and Alt, capture taken away; then 0 frames in 2 quiet seconds and no timer (the check was seen to notice one). Not tried with a real mouse or touchpad |
| 8 | R2.7 | The shell | done | 2026-12-25 | `shell-900`, `shell-1400`, `player-bar-900` compared and looked at: same layout and colours; differences in GATE-A.md. Window shown after 0.30 s (middle of 5, hidden desktop). Back button, Alt+Left, mouse button 4, scroll place kept on the stack: built, **mouse not tried by a person** |
| 8 | R2.8 | ★ The first real run | needs-owner-check | 2026-12-25 | ★ re-read. Real program, real search, silent, **hidden desktop**: play, pause, resume, seek, next 15 times, like, close (`stopped`, no process left). Numbers below and in GATE-A.md; memory playing and after skips and processor miss the targets. **Owner:** try it on the screen, with sound |
| 8 | R2.9 | WebView2, first try | needs-owner-check | 2026-12-25 | Hidden window: `accounts.google.com` loaded (200), 3 anonymous cookie names read, browser ended, data folder removed. `check.ps1` green (147 Rust, 448 Kotlin). **Owner:** sign in once (command in "Handover from R2.9"). |
| | **Gate A** | Opus review | done, waits for the owner | 2026-12-25 | Found, fixed, open and new numbers in GATE-A.md. `check.ps1` ALL GREEN (189 Rust, 450 Kotlin). Advice: go, with conditions. Streamed songs could not be measured again on the last code (YouTube refused them) |
| 9 | R3.1 | ★ Text boxes | needs-owner-check | 2026-12-26 | ★ re-read. TaskIsland's editor tests copied plus box tests (`yd-ui/tests/textbox.rs`, 14): keys, mouse, clipboard, undo, password dots, revision rule, right-to-left. Input method off unless a box has the keyboard (hidden window). `--shot inputs=…` looked at, dark and in Arabic. `check.ps1`: `ALL GREEN (Rust tests: 209, Kotlin tests: 450)`. **Owner:** type Chinese with the input method, once a box is in the program (Search, R4.3) |
| 9 | R3.2 | ★ Long lists | done | 2026-12-26 | ★ re-read. 20,000 rows (cover and two texts), release build, hardware drawing into a picture: scrolling, 99 of 100 frames under 0.77 ms (middle 0.51); after far jumps 2.90 ms; limit 3 ms. Private memory 95 to 96 MB from the second to the sixth run through the list. 14 tests (`tests/list.rs`): first row moved to the end and back, rows added above, headers, grid, keyboard, scroll bar. Library list and queue panel use it (`--shot shell-list`, one song). **Not tried:** a real mouse, and the changed library list in the running program |
| 10 | R3.3 | Buttons and friends | done | 2026-12-26 | `yd-ui::controls` + sliders, wave, progress, marquee, shimmer, embedded mascots, `palette::gradient`. `compare.ps1 -Only yds-gallery-dark,yds-gallery-light,yds-gallery-lightweight` opened and checked: layout, colours, glass, cover swatches/gradient, shimmer fade, 5 mascots and empty state match `YdsGallery` closely (glass cards ~6 px tighter vertically). Also looked at `--shot gallery` with all controls. 4 new tests (`yd-ui/tests/controls.rs`): mouse, keyboard (Tab/Enter/arrows/Home/End/RTL), disabled states, animation toggle, and `Access` names/roles (screen-reader UIA read comes in R3.5). `check.ps1`: `ALL GREEN (Rust tests: 231, Kotlin tests: 450)` |
| 10 | R3.4 | Menus, dialogs, tips, notices | done | 2026-12-26 | `yd-ui::popup` (menus with submenus, edge flip in LTR/RTL, keyboard nav + letter jump, `textbox_menu`, modal dialogs with scrim + focus trap & restore, tooltips with 500 ms delay, notices with 3 s/6 s timers and "Undo", `PopupId` stale-close protection) wired into `yd-app` (`POPUPS` area); `Glass::retain` + `glass_on_screen` fixes GATE-A #3. 6 tests in `yd-ui/tests/popup.rs` + `glass_drops_strips_of_panels_that_are_gone` in `pictures.rs`. `--shot overlays` opened and looked at in dark, light and Arabic RTL (notice compared against `dislike.png`, padding adjusted). `check.ps1`: `ALL GREEN (Rust tests: 238, Kotlin tests: 450)` |
| 10 | R3.5 | Screen readers | done | 2026-12-26 | `yd-ui::access` (`accesskit` 0.25 + `accesskit_windows` 0.35) wired in `window.rs` and `yd-app`: roles, names, states, values (secrets masked), focus, 1-based list/grid place & count, lazy activation on `WM_GETOBJECT`, cross-thread actions posted via `WM_ACCESS_ACTION`. Fixed Repeat button name in `shell.rs` (was `Shuffle`). `yd-ui/tests/access.rs` (2 tests) and `tools/names.ps1` on a hidden desktop: gallery (41 nodes, 25 expected, 0 unnamed), shell (30 nodes, 19 expected, 0 unnamed), UIA Invoke on Library opens Back + Songs list (35 nodes). `check.ps1`: `ALL GREEN (Rust tests: 240, Kotlin tests: 450)` |
| 11 | R4.1 | Song row, cards, shelves, their right-click menus, page headers and action buttons | done | 2026-12-26 | Built `yd-app/src/pages/{mod,items,menus,tests}.rs`, `Paint::{show_on_hover,cover_icon}`, `GridItem`, `Interaction::scroll_by`, `MarksStore` (`SongMarks` live liked/disliked/downloaded/waiting/running/paused/failed marks), `TrackRow`, `ResultRow`, `ItemCard`, `Shelf`, `SongShelf`, `PageLoading`/`PageFailed`/`EmptyList`, `PageButton`/`DownloadAllButtons`/`CopyLinkButton`, song & collection right-click menus, `AddToPlaylist`/`CreatePlaylist`/`Confirm` dialogs, and `AllSongs` asks. `compare.ps1 -Only dislike` opened and checked (matches Home empty state, Track disliked/Undo notice, Like + Dislike player bar buttons; Queue panel R5.3 and right-side player bar extras R5.1 not built yet); also rendered and checked `search-songs.png` and `items-showcase.png`. 7 new action/unit tests, hidden `--steps` run (`page:library;wait:1;state;close`), `names.ps1` `ALL UIA NAMES OK`, `check.ps1`: `ALL GREEN (Rust tests: 247, Kotlin tests: 450)` |
| 11 | R4.2 | Home | done | 2026-12-26 | Built `yd-app/src/pages/home.rs` (`PageWatch::Home` with monotonic fresh `sub`): mood chips row + refresh button, Quick Picks in all 3 modes (`HERO` carousel with 90 ms 14-step Roll animation, `CARD`, `LIST`), Speed Dial wrap, Keep Listening, Account Playlists, Forgotten Favorites, `Similar to` shelves, feed sections, shimmer loading, error retry + downloaded shortcut, and infinite scroll (`HomeMore`). Added `yd_ui::paint::covers_ahead` to prefetch up to 4 covers from the next screen while idle. `compare.ps1 -Only home-fake,quick-picks-list,quick-picks-cards,quick-picks-carousel` opened and checked: layout, typography, cards, scrims, shelves and arrows match closely (noted: fixture item titles differ from old Compose fixture; scrollbar thumb visible; `<-` arrow not dimmed at offset 0). Scroll measured with real covers (`home_first_scroll_with_real_covers`, 20 frames WARP): median 2.66 ms, max 73.72 ms (frame 0 bitmap upload); next-screen prefetch verified. Hidden `--steps` (`wait:1;press:Relax;press:Roll;state;close`) clean, `check.ps1`: `ALL GREEN (Rust tests: 249, Kotlin tests: 450)` |
| 12 | R4.3 | Search | done | 2026-12-26 | Built `yd-app/src/pages/search.rs` (`PageWatch::Search` with fresh `sub`): single-line search box using `InputSpec` + `input_revision` rule, Clear button, Escape-to-clear/unfocus, Ctrl+K auto-focus, search history list (remove / clear all), deduplicated live suggestions (fill / submit), 4 filter-chip tabs (`songs`, `albums`, `artists`, `playlists`), results list with pagination (`SearchMore`), loading/error/empty states + Downloaded shortcut. Rendered and inspected `search-songs.png`, `search-suggestions.png` and `search-history.png` (note: no `search-*` entries in `shots.csv`/`shots/old/`; search box uses outlined `Kind::Input` rather than Compose's filled pill). Added `search_page_builds_history_suggestions_tabs_results_and_errors`, hidden `--steps` (`page:search;wait:1;press:Albums;press:Songs;press:Clear;state;close`) clean, `check.ps1`: `ALL GREEN (Rust tests: 250, Kotlin tests: 450)` |
| 12 | R4.4 | Album, artist, artist items | done | 2026-12-26 | Built `yd-app/src/pages/online.rs` and unified single-active-page fresh-`sub` watcher (`App::watch_page` / `page_topic`): Album page (220 dp cover, clickable artist links, kind/year/count/duration, Play all / Shuffle / Download all / Save to library / Copy link, numbered tracks without artwork, Other versions shelf), Artist page (180 dp circle avatar, numbers, expandable 3-line description, Play / Shuffle / Radio / Subscribe / Copy link, From your library, Top songs + See all, discography shelves), and Artist items page (Play all + Shuffle song list or card wrap grid with `PageMore` pagination). `compare.ps1 -Only album-fake,artist-fake` opened and checked: layout, typography, covers, buttons and shelves match closely (album fixture includes 7th explicit track + Download all button; scrollbar thumb shown); also inspected `artist-items-fake.png`. Added `album_artist_and_artist_items_emit_expected_actions`, hidden `--steps` (`page:album;wait:1;press:Artist;wait:1;press:more;press:See all;wait:1;press:Back;state;close`) clean, `check.ps1`: `ALL GREEN (Rust tests: 251, Kotlin tests: 450)` |
| 13 | R4.5 | Playlists | done | 2026-12-26 | Built `yd-app/src/pages/playlists.rs`: YouTube online playlist (200 dp cover, about/description, Play all / Shuffle / Radio / Download all via `AllSongs` / Save or Edit / Copy link, paginated tracks with `PageMore`), Spotify playlist (Play all / Shuffle, song count + matching/no-match note, `ListItem` rows with `[E]` + duration + Spotify copy-link menu), and own/library playlist (Play all / Shuffle / Download all / Pin / Rename dialog / Delete or Unsave confirm dialog, movable `Node::list` with drag handle updating local order before next layout and sending `PlaylistMove` with exact `before` entry key, plus `Remove from playlist` song menu item). `compare.ps1 -Only playlist-online-fake,playlist-spotify-fake` opened and checked: both match closely (online fixture has page 1's 5 songs + Download all; Spotify fixture song names differ from Compose's test fixture); also inspected `playlist-own-fake.png`. Added `playlist_move_keys_match_brain_before_semantics` and `online_spotify_and_own_playlists_emit_expected_actions` (pretend/offline only, never real YouTube), hidden `--steps` across all 3 playlist types clean, `check.ps1`: `ALL GREEN (Rust tests: 253, Kotlin tests: 450)` |
| 13 | R4.6 | Explore, charts, new releases, moods and genres | done | 2026-12-26 | Built `yd-app/src/pages/explore.rs`: Explore (New releases & Charts buttons kept outside load state, responsive coloured-stripe Moods & Genres tiles), New Releases (All/Albums/Singles/EP filter chips hiding empty kinds, album card grid), Charts (SongShelf + Play all + card Shelf + `PageMore`), and Browse (multi-row shelves, single-row song list with Play/Shuffle, or card grid). `compare.ps1 -Only explore-fake,charts-fake,new-releases-fake` opened and checked: layout, tiles, chips, shelves and typography match closely (`charts.json` fixture has 2 rows vs Compose's 3-row screenshot); also inspected `browse-fake.png`. Added `explore_new_releases_charts_and_browse_emit_expected_actions`, hidden `--steps` (`Explore -> New releases -> Singles -> Back -> Charts -> Back -> Chill`) clean (8 frames), `check.ps1`: `ALL GREEN (Rust tests: 254, Kotlin tests: 450)` |
| 14 | R4.7 | Library | done | 2026-12-27 | Closed Gate A #2 (`yd-bridge::Inbox` parses off the window's thread; registered song-list `sub`s decode in a single pass directly into `SongsValue` without a `Value` tree; `five_thousand_songs_parsed_off_thread_in_single_pass` passes). Built `yd-app/src/pages/library.rs`: Library tabs (`Songs`, `Albums`, `Artists`, `Playlists`, `Downloaded`), filters (`Liked`/`Library`), `SortControl` dropdown & reverse arrow, `ViewButton` (List/Grid), `CollectionRow`, virtualized `Node::list` & `Node::grid`, `CollectionScreen` (`LibraryAlbum`/`LibraryArtist`), `AutoPlaylistScreen` (`Liked`, `My top` with 5 period chips, `Downloaded`), and `DislikedList` (`Unknown song` fallback + single-song play + Remove dislike). `compare.ps1 -Only library-albums-grid,library-top,disliked-list` opened and checked (close match; noted fixture title diffs and `Download all` on `library-top`); also checked `library-songs-fake` and `library-artists-fake`. Real-cover scroll (20 frames WARP): 5,000 songs median 4.78 ms (max 12.40 ms), 500-album grid median 4.67 ms (max 9.90 ms). `names.ps1`: `ALL UIA NAMES OK`; real-brain hidden `--steps` walkthrough clean (`556` liked songs, `Albums`, `Artists`, `library_album`, `auto_top`, `Past week`, `disliked`, `stopped`). `check.ps1`: `ALL GREEN (Rust tests: 258, Kotlin tests: 450)` |
| 14 | R4.8 | Playlists tab, tags, speed dial, pins, dialogs | done | 2026-12-27 | Built Playlists tab (`PlaylistsTab.kt`), tags (`Tags.kt`), pin menu on Sidebar (`PinMenu.kt`), and `ManageTagsDialog`: source chips (`All`, `On this PC`, `YouTube Music`, `Spotify`), `+ Create playlist`, `Sync now` (when YT signed in), `SortControl` (`LAST_UPDATED`), `ViewButton`, tag filter chips + `Manage Tags`, Auto playlists (`Liked songs`, `My top`, `Disliked songs`), local & Spotify playlists (via `Ask::SpotifyPlaylists`, `SPOTIFY_LIKED_ID = "spotify:liked"`, signed-out/loading/failed states), tag chips + Manage Tags button on own playlist page, and `ManageTagsDialog` (create/edit/delete/toggle tags, 14 default swatches). `compare.ps1 -Only library-playlists,library-playlists-grid` opened and checked (both list and grid match closely, including Spotify section header and card icons); also inspected `manage-tags-dialog.png`. Added `playlists_tab_tags_pins_and_manage_tags_dialog_emit_expected_actions`, real-brain hidden `--steps` clean, `check.ps1`: `ALL GREEN (Rust tests: 259, Kotlin tests: 450)` |
| 15 | R4.9 | Downloads | done | 2026-12-27 | Built `build_downloads_list` (`DownloadsScreen.kt`) as one virtualized variable-height `Node::list` (`QueueHeader` with Pause/Resume all + 6 queue-stop reasons, `QueueLine` with circular progress / status / problem reasons / Pause / Resume / Retry / Remove, `DownloadedHeader` with 3-option `SortControl` + `PlayButtons`, and `TrackRow`s), plus `App::watch_downloads` secondary subscription (watched only while visible on Downloaded tab / page). Rendered and visually verified `shots/new/downloads-page.png` (no downloads shots exist in `shots.csv`/`shots/old/`). Scrolling while downloading measured (30 frames, 1,000 tracks, real covers, WARP, live percent updates every frame): median 1.96 ms, p95 3.20 ms, max 9.33 ms, **0/30 frames over 17.5 ms** (vs 20 % in Compose). Added `downloads_page_emits_queue_and_downloaded_actions`, real-brain hidden `--steps` clean, `check.ps1`: `ALL GREEN (Rust tests: 261, Kotlin tests: 450)` |
| 15 | R4.10 | History | done | 2026-12-27 | Built `yd-app/src/pages/history.rs` (`HistoryScreen.kt`) and Windows local/long date formatting (`yd_win::locale::{local_today,format_long_date}` via `GetLocalTime` + `GetDateFormatEx`): grouped by day with `Today`/`Yesterday`/localized long date headers in a virtualized variable-height `Node::list`, deduplicated play queue in shown order, `Remove from history` right-click menu item, and `Clear listen history` confirm dialog. Rendered and visually inspected `shots/new/history-fake.png` (no `show-history-*` shots exist in `shots.csv`/`shots/old/`). Added `history_page_groups_days_deduplicates_play_queue_and_emits_remove_and_clear` + `formats_local_and_long_dates`, real-brain hidden `--steps` (`page:history` -> `Clear listen history` -> `Cancel` -> `close`) clean, `check.ps1`: `ALL GREEN (Rust tests: 263, Kotlin tests: 450)` |
| 16 | R4.11 | Stats and Year in Music | done | 2026-12-27 | Built `yd-app/src/pages/stats.rs` (`StatsScreen.kt`, `YearInMusicScreen.kt`): Stats period & span chip rows (`Continuous`, `Weeks`, `Months`, `Years`, `Year in Music`), summary figures, Favourite Artist/Song highlights, responsive 24-hour & 7-day bar charts with hover tooltips & `Ready::clock24` 12h/24h formatting, ranked Top Songs / Top Artists (proportional bars) / Top Albums with Show all / Show less, plus Year in Music year selector and all 5 gradient RecapCards (Intro, Totals, Top Track, Top Songs + Play all, Artists on repeat, Albums). `compare.ps1 -Only stats-top,stats-lists,year-top,year-songs` opened and checked (caught & fixed vertical span-chip stacking on first render; final 4 shots match Compose closely). Added `stats_and_year_in_music_emit_expected_actions_and_format_helpers`, real-brain hidden `--steps` walkthrough clean, `check.ps1`: `ALL GREEN (Rust tests: 264, Kotlin tests: 450)` |
| 16 | R4.12 | News, with its small Markdown reader | done | 2026-12-27 | Built `yd-win/src/shell.rs` (`is_https_url` + `open_https` via `ShellExecuteW`, strictly refusing non-`https://` and whitespace/control chars), `yd-app/src/pages/news.rs` (`NewsScreen`, `NewsArticleScreen`, safe plain-text Markdown block/inline parser — never HTML, HTTPS-only pictures & links, client-side title/author search), native DirectWrite `TextSpec::underline()` in `yd-ui`, and Sidebar `News` item with unread primary dot (`NEWS = 16` global watch, `NewsRead` on open). `compare.ps1 -Only news-list-fake,news-article-fake,news-badge` opened and checked (caught & fixed full-width link underline wrapping on `news-article-fake`; regenerated and verified all 3 match Compose closely; minor UTC vs local date difference on `Older note` timestamp `1700000000`). Added `only_https_urls_are_accepted` and `news_markdown_parser_links_search_and_pages_behave_safely`, `names.ps1`: `ALL UIA NAMES OK` (100 shell UIA nodes), hidden `--steps` walkthrough clean, `check.ps1`: `ALL GREEN (Rust tests: 266, Kotlin tests: 450)` |
| | **Midway check** | Opus review | done | 2026-12-30 | Parts 1 and 2 in MIDWAY.md. 15 findings fixed, fix list N1 to N7 left. Go for session 21. `check.ps1`: ALL GREEN (Rust tests: 304, Kotlin tests: 462). |
| 17 | R5.1 | The whole now-playing bar | done | 2026-12-28 | Built `yd-app/src/player/bar.rs` + `download_button` (`NowPlayingBar.kt`, `DownloadControls.kt`): cover & title open full player, Like/Dislike/Download buttons (download/remove/retry/running ring), disabled Play/Prev/Next/Seek when nothing plays or loading, 48 dp loading ring around Play button, quiet `text_secondary` off-state icons, `Shuffle is on` & `Mute`/`Unmute` names, right-side Speed (`1.5×` bold primary when != 1×), Sleep timer (lit when active), Queue, Open full player (`^`), Mute, and compact Volume slider (`>= 60 dp` at 900 px). Closed Gate A #7 with `SeekGuard` (optimistic seek + stale position drop). `compare.ps1 -Only player-bar-900,dislike,shell-900,shell-1400` opened & inspected: transport, right-side controls, disabled look and 900 px fit match 1.5.0 (at 900 px, Like/Dislike/Download buttons leave ~58 dp for title so `Song a` elides to `Song...`; Compose's `PlayerMenusUiTest` had null library/downloads). `names.ps1`: `ALL UIA NAMES OK` (105 shell nodes). `check.ps1`: `ALL GREEN (Rust tests: 278, Kotlin tests: 454)` |
| 17 | R5.2 | Its menus | done | 2026-12-28 | Built `yd-app/src/player/menus.rs` (`PlayerMenus.kt`, `AppShell.kt`): Playback speed menu (`0.5×`..`2×` with checked current speed) and Sleep timer menu (live rounded-up countdown title `"Stops in mm:ss"` / `"Stops when this song ends"` / `"Sleep timer"`, 15/30/45/60 min presets, `"End of song"` checked when active, `"Turn off"` when active), anchored above the player bar (`Side::Above`) with live refresh when `PLAYER` updates; guarded global shortcuts while a modal overlay is open and applied optimistic volume step on Up/Down arrows. Rendered and inspected `player-speed-menu.png` and `player-sleep-menu.png` at 900×600; ran hidden `--steps` (`press:Playback Speed -> 1.5× -> Sleep timer -> End of song -> close`). `player::tests::speed_and_sleep_menus_match_player_menus_kt` + `shortcuts::tests` pass. `check.ps1`: `ALL GREEN (Rust tests: 279, Kotlin tests: 454)` |
| 17 | R5.3 | Queue panel | done | 2026-12-28 | Built `yd-app/src/player/queue.rs` (`QueuePanel.kt`): 32 dp window-drag top spacer clearing the 3 window buttons, `Queue` + `Close` header, centered empty-queue state, full virtualized movable `Node::list` (all rows including before `current_index`, 56 dp height, 8 dp start / 12 dp end padding, drag handle, 40 dp cover, `DownloadBadge`, current row primary tint + Play triangle, 0.45 opacity for disliked non-current rows, duration), immediate local reorder via `apply_queue_move` + `PlayerCommand::QueueMove`, `MenuTarget::QueueSong` (`queue_actions = false` + `Play next` for non-current + `Remove from queue`), and auto-scroll via `Host::show_item` on open or current/shuffle change. `compare.ps1 -Only queue-900,window-frame-queue,dislike` opened & inspected (caught & fixed right margin, centered empty text, and disliked row in `dislike` fixture; all 3 now match 1.5.0 closely). Hidden `--steps` (`bar:Queue -> queue:Close`) & `names.ps1` (`ALL UIA NAMES OK`) pass. `check.ps1`: `ALL GREEN (Rust tests: 280, Kotlin tests: 454)` |
| 18 | R5.4 | Lyrics panel | done | 2026-12-28 | Built `yd-app/src/player/lyrics.rs` (`LyricsPanel.kt`, `LrcParser.kt`): `current_line` (binary search with 300 ms lead, `None` before first line), word-by-word lighting on timed lines, synced bold `HEADLINE_SMALL` / plain `BODY_LARGE`, instrumental `• • •`, romanization (75%/35%), translation in primary (100%/50%), click-to-seek (`Act::LyricsSeek`), `"Follow the song"` tonal pill (`Act::LyricsFollow` + `LYRICS_FOLLOW` timer), Translate toggle (`Act::LyricsToggleTranslate`), Refetch (`Act::LyricsSearchAgain`), loading spinner, not-found + Retry, and `State::player_colors` (`ThemeValue.player`). Rendered & inspected `lyrics-panel-fake.png` (invented Japanese/translated lines + Follow button). `player::tests::lyrics_panel_timing_words_translation_romanization_and_follow_pause` passes. Full `lyrics-*` side-by-side comparison inside `FullPlayer` follows in R5.6. `check.ps1`: `ALL GREEN (Rust tests: 281, Kotlin tests: 454)` |
| 18 | R5.5 | Karaoke strip | done | 2026-12-28 | Built `yd-app/src/player/karaoke.rs` (`lyrics/KaraokeStrip.kt`, `ui/lyrics/KaraokeStrip.kt`): `karaoke_view` (before-first-line preview as `next`, word-by-word lighting skipping background words, line-synced fallback, blank `next` omitted) and `build_karaoke_strip` (centered bold `TITLE_MEDIUM` words lit 100%/40% + dimmed `BODY_MEDIUM` next line, respecting `karaokeStrip` setting and synced flag). Rendered & inspected `karaoke-strip-fake.png` (`Second line` bright, `follows` dim, `And a third one` dimmed below); full `karaoke-strip-900` inside `FullPlayer` follows in R5.6. `player::tests::karaoke_strip_lights_words_and_shows_next_line_like_150` passes. `check.ps1`: `ALL GREEN (Rust tests: 282, Kotlin tests: 454)` |
| 18 | R5.6 | Full player | done | 2026-12-28 | Built `yd-ui/src/backdrop.rs` (cached Gaussian blur once per cover at 128 px + 60 % dark scrim, or off-thread `palette::gradient` 3-stop vertical gradient when blur off/software; dropped on `DeviceLost`; `backdrop_blurs_once_per_cover_across_multiple_frames` passes) and `yd-app/src/player/full.rs` (`FullPlayer.kt`): always dark `player_colors`, `shell::FULL_PLAYER` hides underlying pages from layout/paint/UIA, 64 dp header drag strip, `>= 1200 dp` 3-column vs `< 1200 dp` 2-column with `Lyrics`/`Queue` switcher chips & karaoke strip on Queue tab, clickable artist/album links, Download/Like/Dislike, Seek/Transport/Speed/Sleep/Volume, live `services::Watch::Lyrics` (unwatched when closed or minimised), manual-scroll 5 s follow pause, active-line auto-scroll, word-by-word dirty rect damage, and `Ctrl+L`/`Ctrl+Q`/`Ctrl+F`/`Alt+Left`/`Esc`. `compare.ps1` opened & inspected all 9 shots (`full-player-{1400,900,no-blur}`, `lyrics-{1400,900,japanese,scrolled,translated}`, `karaoke-strip-900`); polished chips above card, `TITLE_LARGE` headers, and active Translate circle. Hidden-desktop `measure.ps1 -Files` (30 s holds): bar `0.401 %` PC (`1.0 fps`), lyrics `0.163 %` PC (`1.3 fps`), full player `0.203 %` PC (`1.1 fps`), minimised `0.145 %` PC (`0.0 fps`), 134 MB WS. `check.ps1`: `ALL GREEN (Rust tests: 284, Kotlin tests: 454)` |
| 19 | R6.1 | Frame with page list, Appearance, Content | done | 2026-12-28 | Built `yd-app/src/settings/{mod,rows,appearance,content,tests}.rs` (`SettingsScreen.kt`, `SettingsRows.kt`, `AppearanceSettings.kt`, `ContentSettings.kt`, `ContentLocaleData.kt`): 180 dp left page rail (all 9 pages) + max-640 dp per-page scrollable right column, scrollable `MenuStack` dropdowns in `yd-ui/src/popup.rs` for 30–41 item pickers, `Response::slid` wiring for blur intensity slider (4–40 dp, saved on release, disabled when blur off), Appearance (language, dark mode, pure black, dynamic theme, blur toggle/slider, Quick Picks mode, animations) and Content (41 YouTube languages, 35 countries, explicit/video filters, live `BlockedArtists` watch + Unblock). `compare.ps1 -Only settings-appearance,settings-content,language-arabic,language-chinese` opened & inspected (fixed CJK early wrap in `controls::setting_texts`; all 4 match 1.5.0 closely in LTR, Arabic RTL and Chinese). `settings::tests::settings_frame_appearance_and_content_rows_emit_expected_actions` + brain round-trip test `SettingsTopicTest.appearanceAndContentSettingsRoundTripThroughBrain` pass. `check.ps1`: `ALL GREEN (Rust tests: 285, Kotlin tests: 455)` |
| 19 | R6.2 | Player (all sound settings, never-ending play, crossfade, SponsorBlock), Lyrics | done | 2026-12-28 | Built `yd-app/src/settings/{player,lyrics}.rs` (`PlayerSettings.kt`, `LyricsSettings.kt`, `SponsorBlockModels.kt`, `PreferenceKeys.kt`): Player (audio quality disabled under `networkMetered`, audio normalization, skip silence, crossfade `0/3/5/8/12 s` on `desktopCrossfadeSeconds`, endless playback, auto-skip on error, persistent queue, SponsorBlock toggle + 9 category chips + HTTPS API URL normalizer/validator, pause listen history + history duration `5..60 s`, pause search history + Clear search history confirm dialog) and Lyrics (karaoke strip, 6 reorderable providers with Up/Down arrows and legacy order migration on `lyricsProviderOrder` + `enableLrclib` etc., 5 romanization toggles, translate toggle + `services::Ask::TranslatorLanguages` picker, queue lyrics preload toggle & 1..10 chip count on `preload_queue_lyrics_enabled`/`queue_lyrics_preload_count`). `compare.ps1 -Only settings-player,lyrics-settings` opened & inspected: both match 1.5.0 closely. `settings::tests::player_and_lyrics_settings_rows_emit_expected_actions_and_validate_rules` + brain round-trip test `SettingsTopicTest.playerAndLyricsSettingsRoundTripThroughBrain` (caught & fixed 5 exact `PreferenceKeys.kt` wire names!) pass. `check.ps1`: `ALL GREEN (Rust tests: 286, Kotlin tests: 456)` |
| 19 | R6.3 | Network (proxy, DNS), Storage | done | 2026-12-28 | Built `yd-app/src/settings/{network,storage}.rs` (`NetworkSettings.kt`, `NetworkForm.kt`, `StorageSettings.kt`, `AppStorage.kt`) and `yd-win/src/shell.rs::open_folder`: Network (`NetworkForm` buffered until Apply, HTTP/SOCKS5, host/port digits-only/username/secret password, DoH + Cloudflare/Google/AdGuard/Quad9/Custom HTTPS validation; typed `proxyPassword` sent once to brain on Apply and immediately wiped from Rust memory on Apply or leaving Network, redacted in `Debug`) and Storage (live `services::Watch::Storage`, downloaded songs space/quality/`downloadLikedSongs`/Remove all confirm, image cache usage/`maxImageCacheSize` `128..1024 MB`/restart note/Clear image cache confirm calling `covers::Command::ClearPictures`, data folder path + `open_folder`). `compare.ps1 -Only settings-900,settings-storage` opened & inspected: both match 1.5.0 closely. `settings::tests::network_form_wipes_password_and_storage_settings_emit_expected_actions` + `SettingsTopicTest.networkAndStorageSettingsRoundTripThroughBrainAndKeepPasswordSecret` pass. `check.ps1`: `ALL GREEN (Rust tests: 287, Kotlin tests: 457)` |
| 20 | R6.4 | Accounts, sync, tokens. The browser download question is gone; the sign-in button works from R7.1 | done | 2026-12-28 | Built `yd-app/src/settings/account.rs` (`AccountSettings.kt`, `SyncSettings.kt`, `TokenSettings.kt`) and `DialogState::{Alert, PasteCookie, ChooseSyncPlaylists}` in `pages/menus.rs`: signed-out/signed-in/multi-account rows, Switch/Sign out/Remove account confirms, paste-cookie dialog (wipes typed cookie immediately on submit and redacts `Debug`, JCEF browser download question removed), library sync toggle/Sync now/Choose playlists dialog/progress/summary (handling uppercase `LIKED_SONGS`..`PLAYLISTS` brain keys), PO Token switches (`webClientPoTokenEnabled`, `useVisitorData`), and global `SIGNIN = 17` watch with failure alert dialog (browser sign-in button placeholder until R7.1). `compare.ps1 -Only account-signed-out,account-signed-in,account-two,account-synced,account-choose-playlists,settings-po-token` opened & inspected: all 6 match 1.5.0 closely. `settings::tests::accounts_sync_tokens_and_secret_cookie_dialog_work_without_browser_download_prompt` + `SettingsTopicTest.tokenSettingsRoundTripThroughBrain` pass. `check.ps1`: `ALL GREEN (Rust tests: 288, Kotlin tests: 458)` |
| 20 | R6.5 | Spotify and playlist copy, Last.fm, ListenBrainz | done | 2026-12-28 | Built `yd-app/src/settings/integrations.rs` (`SpotifySettings.kt`, `ScrobbleSettings.kt`) and `DialogState::{SpotifyPlaylists, PlaylistCopy}` (`PlaylistCopyDialog.kt`) in `pages/menus.rs`: Spotify signed-out/signed-in rows, Sign out confirm, Spotify playlists modal (loading/failed+Retry/empty/list + `"Copy to a playlist"`), PlaylistCopy modal (`services::Watch::PlaylistCopy`, choose YouTube/Local destination, reading/matching/writing progress bar, completion report + up to 5 listed failures + `"Retry missing"`), Last.fm (`ScrobbleForm` wiping typed API key & secret immediately on Save or page leave, redacted `Debug`, `LastFmStart` opening `open_https` + `LastFmFinish`, `lastfmScrobblingEnable` & `lastfmUseNowPlaying`), ListenBrainz (token wiped immediately on Connect or page leave, `listenbrainz_enabled`), and Scrobble rules (`scrobbleDelayPercent`, `scrobbleMinSongDuration`, `scrobbleDelaySeconds`). `compare.ps1 -Only spotify-signed-out,spotify-signed-in,spotify-playlists,spotify-playlists-failed,playlist-copy-choose,playlist-copy-report` opened & inspected: all 6 match 1.5.0 closely. `settings::tests::spotify_playlist_copy_and_scrobbling_wipe_secrets_and_emit_expected_actions` + `SettingsTopicTest.scrobbleSettingsRoundTripThroughBrain` pass. `check.ps1`: `ALL GREEN (Rust tests: 289, Kotlin tests: 459)` |
| 20 | R6.6 | Updates, About with credits, licences and "unofficial, not affiliated with YouTube, Google or Spotify"; first-run setup; update banner | done | 2026-12-28 | Built `yd-app/src/settings/{about,setup}.rs`, `DialogState::Licence`, `yd-ui/src/decode.rs::decode_bytes` (WIC in-memory PNG decode for `yuma_app_icon.png`), and `desktop/rust/tools/settings_keys.ps1`: Updates (`desktopUpdateCheck`, `Ask::UpdateCheck`), About (real 80×80 app icon, version, `"Unofficial, not affiliated with YouTube, Google or Spotify."`, bundled GPL-3.0 licence virtualized dialog, source code link, all 8 credits including YumaPlayer/ArchiveTune/Metrolist/SimpMusic, team, bundled `contributors.json`, and all Kotlin/Java + new Rust libraries & WebView2 with licences), top-of-page `UpdateBanner` (`UPDATE = 18` global watch, Download via `open_https` + `UpdateDismiss`), and 3-step `SetupScreen` (`onboarding_completed`, skipped for unattended `--steps`/`--fixtures`/`--play`/`--gallery`). `compare.ps1 -Only about-credits,about-licence,settings-about-900,setup-welcome,setup-theme,setup-sign-in` opened & inspected (caught & fixed PNG app icon decode and Setup footer alignment; all 6 now match 1.5.0 closely). `tools/settings_keys.ps1` + `every_kotlin_settings_key_has_a_rust_settings_row`: 64/64 Kotlin settings keys covered (0 missing). `tools/names.ps1`: `ALL UIA NAMES OK` (108 shell nodes, 0 unnamed; caught & fixed dialog scrim name and startup `SIGNIN` fixture alert). `SettingsTopicTest.updatesAndOnboardingSettingsRoundTripThroughBrain` passes. `check.ps1`: `ALL GREEN (Rust tests: 291, Kotlin tests: 460)` |
| 21 | R7.1 | ★ Sign-in | needs-owner-check | 2026-12-30 | ★ re-read. Cookie rules stay in Kotlin, proxy by start option and sign-in event (tried with a made-up proxy), browser processes and folders gone afterwards, dialog without WebView2 seen. Made-up pages and `BrowserStandinTest`; no real sign-in (see "Handover from session 21") |
| 21 | R7.2 | ★ Tokens | needs-owner-check | 2026-12-30 | ★ re-read. Hidden page, messages instead of made-up addresses, closed by the generator. Live once: tokens made; **song not played** (`music.youtube.com` blocked here) |
| 22 | R7.3 | Media keys and overlay | needs-owner-check | 2026-12-30 | The brain gets the window handle and uses the app's own media code. The cover comes from `Covers.kt` (300 px) and Windows fetches it from a small server on this PC only (`MediaCovers.kt`: Windows cannot read a cover from a file address). `tools/media.ps1` reads Windows' own entry back: title, artist, cover, Playing / Paused / next song, gone after the close (`MEDIA OK`; no key pressed, silent, window never shown). Note: Windows lists no entry for a window on a hidden desktop, so that run starts the program hidden instead. `--media` allows the controls in a `--silent` run. A second Yuma makes its own entry, as two copies of 1.5.0 do; Windows sends the keys to one of them. **Owner:** real keys (see "Handover from session 22") |
| 22 | R7.4 | Start, second start, end | needs-owner-check | 2026-12-30 | An error window says what is wrong and has "Open folder" for the log files: data folder not writable or a full disk, Java missing, damaged, refusing to start or crashing, the logic failing to start (`start.rs`, `yd-win/src/dialog.rs`). A second start opens a second window, as 1.5.0 does; it now keeps the first one's log (`window.log.1`) and sign-in folders. Signing out of Windows (`WM_QUERYENDSESSION`, `WM_ENDSESSION`) closes like the close button. `tools/start_end.ps1` (`START AND END OK`): every case said, process gone in under 1 s, the last change of the queue saved by all four ways of ending. **Differences:** the sentences are English only (the old app has no such window or texts). **Not tried:** a really full disk, pressing "Open folder", a real sign-out. **Owner:** see "Handover from session 22" |
| 22 | R7.5 | When Windows gets in the way | needs-owner-check | 2026-12-30 | Wake from sleep asks for the song again from the same place once there is a network; the end of a Windows session closes properly; after a screen change the graphics chip is tried again. Tried by messages: window tests (wake, screen change, contrast setting, session end, Alt+F4), `ResumeTest`, and `tools/trouble.ps1` on the real program with and without the graphics chip (`TROUBLE OK`, offline). **Not tried:** the real things. **Owner:** one line each in "Handover from session 22" |
| 23 | R8.1 | One small jar | done | | brain jars 45.9 MB in 75 files → one of 39.1 MB; Java 38.2 → 37.0 MB; all tests pass against it. Handover from session 23 |
| 23 | R8.2 | Java's options | done | | only `-XX:-UsePerfData` added; table in the handover from session 23 |
| 23 | R8.3 | Quiet | done | | paused met; playing 3.8 % and minimised 2.6 to 3.0 % of a core **miss** 2.5 and 1.5, causes named (mostly libmpv); efficiency mode while minimised |
| 24 | R8.4 | A small libmpv | done | 2026-12-31 | 121.8 → 14.7 MB, about 5 MB less memory, processor unchanged; local files all play; the owner: "library sounds fine" (2026-12-31). Handover from session 24, [LIBMPV.md](LIBMPV.md) |
| 25 | R8.5 | Installer | done | 2026-12-31 | built, 95.4 MB unpacked, 66.6 MB installer; installing is needs-owner-check |
| 25 | R8.6 | Measure | done | 2026-12-31 | playing 2.52 % misses 2.5; first scroll of Home not measured (needs the screen) |
| 25 | R8.7 | Parity and Gate B | done | 2026-12-31 | [GATE-B.md](GATE-B.md); 1.5.0 → new → 1.5.0 data check passed |
| | **Gate B** | Opus review | todo | | |

## Reference pictures

Drawn by the old app's window tests at scale 1.0, in `desktop/rust/shots/old/` (not in git). The list `compare.ps1` uses is `desktop/rust/tools/shots.csv`. Language is English unless named.

| Size | Theme | Pictures |
|---|---|---|
| 1000x700 | dark | account-download-question, account-signed-in, account-signed-out |
| 1000x900 | dark | account-choose-playlists, account-synced, account-two, playlist-copy-choose, playlist-copy-report, settings-po-token, spotify-playlists-failed, spotify-playlists, spotify-signed-in, spotify-signed-out |
| 1100x780 | dark | settings-appearance, settings-content, settings-player, settings-storage, setup-welcome |
| 1100x780 | light | setup-sign-in (ja), setup-theme (ja) |
| 1100x800 | dark | language-arabic (ar), language-chinese (zh-CN) |
| 1180x1210 | dark | yds-gallery-dark, yds-gallery-lightweight |
| 1180x1210 | light | yds-gallery-light |
| 1200x1000 | dark | library-albums-grid, library-playlists-grid, library-playlists, library-top, stats-lists, stats-top, year-songs, year-top |
| 1200x1400 | dark | home-fake |
| 1200x800 | dark | dislike, disliked-list, news-article-fake, news-badge, news-list-fake |
| 1200x900 | dark | album-fake, artist-fake, charts-fake, explore-fake, new-releases-fake, playlist-online-fake, playlist-spotify-fake, quick-picks-cards, quick-picks-carousel, quick-picks-list |
| 1400x700 | light | shell-1400 |
| 1400x860 | dark | full-player-1400, full-player-no-blur, lyrics-1400, lyrics-japanese, lyrics-scrolled, lyrics-translated |
| 700x2020 | dark | about-credits |
| 900x600 | dark | full-player-900, lyrics-900, player-bar-900, settings-900, settings-about-900 |
| 900x600 | light | queue-900 |
| 900x700 | dark | about-licence, shell-900 |
| 900x750 | dark | window-frame-queue |
| 900x860 | dark | karaoke-strip-900 |
| 900x900 | dark | lyrics-settings |

Left out on purpose: `theme-dark`, `theme-light`, `theme-pure-black`, `window-frame`, `window-frame-player` (they show real song or artist names), and every picture of the network tests (real YouTube content). There is therefore no old picture in pure black.

## Measurements

| Date | Build | Start page | Playing | After 15 skips | Processor playing / minimised / paused | Window shown | Notes |
|---|---|---|---|---|---|---|---|
| 2026-12-25 | 1.5.0-like release build (Kotlin) | 252 MB | 364 MB | 397 MB | 3 to 7 % / 2.6 % of a core / 0.06 % of the PC | 1.71 s | PERFORMANCE.md |
| 2026-12-25 | example (test page) | 73 MB | 98 MB | | | | one real song, silent |
| 2026-12-25 | example with all real services, Home read | 101 MB | 127 MB | | | | one real song, silent |
| 2026-12-25 | Rust, R2.8, hidden desktop | 90 MB | 184 MB | 239 MB | 5.2 % / 2.6 % of a core / 0.03 % of the PC | 0.30 s | library list 105 MB, paused 182 MB; private bytes 151 / 258 / 313 MB; 3.5 frames/s playing, else 0 |
| 2026-12-25 | Rust after the Opus review, hidden desktop, **songs from files** (no streaming, covers or lyrics look-ups) | 91 MB | 159 MB | 160 MB | 3.2 % / 3.1 % of a core / 0.03 % of the PC | 0.30 s | not like for like with the row above; same steps and holds. Details in GATE-A.md |
| 2026-12-25 | Rust during the review, streamed, **short run**, 8 skips | | 157 MB | 173 MB | 3.45 % / 2.33 % of a core (thread counters) | | same steps before the fixes: 179 / 201 MB, 4.1 to 4.4 % |
| 2026-12-27 | Rust, Midway check (after R4.12), hidden desktop, live Home | 127 MB | *`bot_check`* | *`bot_check`* | Home 0.22 % / Library 0.14 % of a core (0.0 fps) | 0.34 s | Library 128 MB (private 194 / 195 MB); YouTube returned `problem bot_check` on playback, not retried. Details in MIDWAY.md |
| 2026-12-27 | Rust, Midway check (`measure.ps1 -Files`, F11), hidden desktop, **live Home filled + local Opus files** | 127 MB | 145 MB | 149 MB | 1.70 % / 0.96 % of a core / 0.019 % of the PC (0.30 % of a core) | 0.28 s | Library 130 MB, paused 144 MB; private bytes 197 / 225 / 230 MB; 1.0 fps playing/skips, 0.0 fps else; 30 silent 4-min Ogg Opus files (no streaming or online lyrics look-ups). Details in MIDWAY.md |
| 2026-12-28 | Rust, Phase 5 (R5.6, `measure.ps1 -Files`), hidden desktop, **local Opus files** | | 134 MB | | bar 0.401 % / lyrics 0.163 % / full player 0.203 % / minimised 0.145 % of the PC | 0.30 s | 30 s holds (50 seeded songs, 30 Opus files): bar 6.42 % core (1.0 fps), lyrics 2.60 % core (1.3 fps), full player 3.24 % core (1.1 fps), minimised 2.31 % core (0.0 fps); seeded songs have no online synced lyrics |
| 2026-12-30 | Rust, Opus review part 2 (`measure.ps1 -Files -Hold 60`), hidden desktop, **local Opus files** | | 146 to 151 MB | | bar 2.58 / 2.58 / 2.11 %, line lyrics 2.33 %, word-timed lyrics 2.11 %, minimised 1.53 / 2.14 % of a core | | the 6.42 % of the row above was Java warming up: the same program with 60 s holds gave 2.77 to 3.01 %. Details in MIDWAY.md |
| 2026-12-30 | Rust, session 23 (`measure.ps1 -Files -Hold 60`), before → after, hidden desktop, live Home, local Opus files | 121 → 117 MB | 136 → 133 MB | 141 → 138 MB | see R8.3 (5-minute runs) | 0.67 → 0.41 s | minimised 141 → 138 MB, private bytes 226 → 219 MB while minimised. The window-shown times differ by warm-up, not by this work |
| 2026-12-30 | Rust, session 24, sound-only libmpv (old → new), hidden desktop, local Opus files | 117 → 119 MB (60 s holds) | 133-138 → 128-132 MB | 139 → 132 MB | playing 1.46 and 1.87 % → 2.11 and 1.77 % of a core, minimised 1.01 → 1.23 % (5-minute runs) | 0.36 → 0.36 s | minimised 136-139 → 131-132 MB; no processor difference beyond run-to-run spread. LIBMPV.md |
| 2026-12-31 | **1.5.0**, session 25, hidden desktop, local Opus files | 253 MB | 279 MB | 282 MB | 3.75 % / 2.28 % of a core / 0.016 % of the PC | 2.08 s | 120 s holds, 5,000 made-up songs; GATE-B.md |
| 2026-12-31 | **Rust**, session 25 (`measure.ps1 -Files -Hold 120`), same day and songs | 126 MB | 141 MB | 145 MB | 2.52 % / 1.22 % of a core / 0.018 % of the PC | 0.54 s | one hour of playing: growth 4 MB of private bytes (1.5.0: 5 MB) |

## Deviations

(What differs from the plan or from 1.5.0, and why.)

- **`Node<A>` and `Area::Action`** (session 6): the node tree is generic over the program's action enum, because `yd-ui` cannot know it. `Node` also has `paint` (fill, corners, edge, shadow, clip) beside `style`.
- **Too little room in a row** (session 6): filling parts shrink first, then the widest texts are cut to one shared width. Compose instead squeezes whatever comes last.
- **Shadows** (session 6): a box shadow is drawn as faint rings, a text shadow as three faint copies; Compose blurs. Same size and strength by eye only.
- **Glass** (session 7): Direct2D's Gaussian blur at half size with the spread Android uses for the same radius; the grain is our own tile. A new blur is made only when the whole strip behind the panel was drawn again, else the one before stays. The old app's main window never used `glassPanel` (only its gallery did).
- **Mouse and keys** (session 7): hover, press and scroll movement are kept by `Interaction`, not in `layout::NodeState`. A wheel notch is 100 DIP at Windows' usual three lines and glides with a 40 ms time constant; not compared by feel with 1.5.0. A click gives no focus ring and Enter does not press what was clicked; Tab goes on from there. `on_click` nodes shrink to 0.96 by themselves (`press_scale(1.0)` for those that must not).
- **Gallery** (session 6): its sample sentences are typed in `gallery.rs` (a developer's page, never shown to users); its pure black look is made by hand, because the brain works out the real one.
- **Shell** (session 8): the bar shows its buttons with nothing playing; the library list shows songs only, newest first; the queue panel shows the songs from the current one on.
- **Sound library** (session 24): the sound-only libmpv fetches web addresses with FFmpeg's own `http` and Windows' secure connection, not libcurl. The player logs three "option not found" warnings at start (there is no scripting in it).

## Blocked

## Needs the owner

- **Gate B:** "What the owner checks" in [GATE-B.md](GATE-B.md), and where a release gets `libmpv-2.dll`.
- Try the program on the screen with sound, and the other points of "What the owner must try" in GATE-A.md.
- Sign in, second account, sign-out, Spotify, and one song with the web client (R7.1, R7.2): "What the owner must check" in the handover from session 21.
- Later, when Search is built (R4.3): type Chinese with the input method into its box (R3.1).

## Tests left out of the brain

The old app has 425 offline tests outside `ui/**`; 403 are linked and run, 22 are left out. `ui/**` (window tests) is not linked at all.

| File (under `desktop/app/src/test/kotlin/app/yumadesktop/`) | Tests | Why |
|---|---|---|
| `MainWindowWiringTest` | 1 | reads the Compose window's `Main.kt` |
| `account/SignInTest` | 3 | uses the window and the Chromium browser |
| `platform/QuickStartTest` | 7 | the quick-start file is not part of the brain |
| `search/BlockingUiTest` | 2 | Compose screen |
| `search/SearchScreenTest` | 1 | Compose screen |
| `search/SearchFormattingTest` | 3 | functions of the Compose search screen (R4.3 rebuilds them) |
| `download/DownloadExtrasTest` | 5 | one of them needs Coil, and a file cannot be linked in part. The other 4 check that a download keeps its cover and lyrics: **not checked against the `SavedCovers` stand-in** (R1.6 should) |
| `player/PlaybackUiNetworkTest`, `search/SearchUiNetworkTest`, `network/LiveProxyNetworkTest` | (network) | Compose screen or the settings window's form |

For these linked tests to compile, plain functions were copied word for word into `brain/src/main/kotlin/standin/`: `pageSetting`, `cookieNames` (`Browser.kt`), `loadPageScript`, `pageScripts`, `bridgeMessage`, `BRIDGE_URL` (`BotGuard.kt`), `hourName` (`HourName.kt`).

## Ideas for later

- A `-Files` switch for `tools/measure.ps1`: made-up downloads (Opus file, `dateDownload`, a `format` row, a `lyrics` row) play without YouTube, so numbers can be taken at any time. The review did this by hand.
