# Yuma Desktop with Rust and Kotlin: build guide

For Claude Sonnet 5.6. [PLAN-RUST-REBUILD.md](PLAN-RUST-REBUILD.md) ("the plan") holds the goal, the rules, the architecture and the contract. This file says **how**, step by step. Checked against version 1.5.0 (`0f026b14`) and the working [`rust/bridge-example/`](rust/bridge-example/) on 2026-12-25.

## How to use this file

1. Read the plan's sections 1 to 5 and 7, then [`rust/PROGRESS.md`](rust/PROGRESS.md), then **only your session's steps** here.
2. One session of the table per chat, steps in order, one commit per step, pushed to the branch.
3. **Open** lists what to read before writing code. Without a folder, paths are under `desktop/app/src/main/kotlin/app/yumadesktop/`. Search for names, because line numbers drift.
4. Names in code blocks are **decided**; use them as written. Other names are yours.
5. The Kotlin file is the specification. Rebuild what it does, including odd cases that a comment explains. Add nothing it does not do.
6. A step is finished when **Done when** really passed, `check.ps1` says `ALL GREEN`, `PROGRESS.md` is updated and the step is pushed.
7. ★ marks steps where a small mistake loses data or breaks everything after it. Before committing one, read the whole diff again against its **Traps** and write "★ re-read" in the Notes column.

### Stop and ask the owner when

- the Kotlin code differs from what this guide says and the difference matters;
- you would need another library, a change in `desktop/app/`, or a decided name does not work;
- a check needs the screen, sound, the mouse, a sign-in or an installer.

Do not stop for anything else. Choose the option closest to the Kotlin and note it in `PROGRESS.md`.

### Sessions

| Session | Steps | Effort | Result |
|---|---|---|---|
| 1 | R0.1 to R0.3 | medium | Both halves build together, the old logic tests run in the brain, reference pictures exist |
| 2 | R1.1 to R1.3 | high | The real brain starts, watches and answers |
| 3 | R1.4 to R1.5 | medium | Player, queue, settings, Home, search, online pages |
| 4 | R1.6 to R1.8 | medium | Library, downloads, lyrics, accounts, pictures |
| 5 | R2.1 to R2.2 | high | Colours, texts in 30 languages, the window |
| 6 | R2.3 to R2.4 | high | Nodes, layout, painting |
| 7 | R2.5 to R2.6 | high | Pictures, glass, mouse, keyboard, animation |
| 8 | R2.7 to R2.9, **Gate A** | medium | The shell plays a song; WebView2 tried. **Opus review** |
| 9 | R3.1 to R3.2 | high | Text boxes, long lists |
| 10 | R3.3 to R3.5 | medium | Buttons, menus, dialogs, screen readers |
| 11 | R4.1 to R4.2 | medium | Song rows and their menus, Home |
| 12 | R4.3 to R4.4 | medium | Search, album, artist |
| 13 | R4.5 to R4.6 | medium | Playlists, Explore and the rest online |
| 14 | R4.7 to R4.8 | medium | Library |
| 15 | R4.9 to R4.10 | medium | Downloads, history |
| 16 | R4.11 to R4.12, **Midway check** | medium | Stats, Year in Music, news. **Opus review** |
| 17 | R5.1 to R5.3 | medium | Whole now-playing bar, queue |
| 18 | R5.4 to R5.6 | medium | Lyrics, karaoke strip, full player |
| 19 | R6.1 to R6.3 | medium | Settings, first half |
| 20 | R6.4 to R6.6 | medium | Settings, second half, first run |
| 21 | R7.1 to R7.2 | high | Sign-in and tokens with WebView2 |
| 22 | R7.3 to R7.5 | high | Media keys, start and end, when Windows gets in the way |
| 23 | R8.1 to R8.3 | medium | Small jar, small Java, tuning |
| 24 | R8.4 | high | Small libmpv |
| 25 | R8.5 to R8.7, **Gate B** | medium | Installer, measurements, report. **Opus review** |

If a session gets too long, stop after a finished step and write the handover. The next chat goes on from there.

### Showing that something looks right

1. `desktop/rust/tools/compare.ps1 -Only <names>` puts the old picture (left) and the new one (right) in one file.
2. **Open it with the Read tool** and compare: position, size, colour, font weight, spacing, corners, missing parts.
3. Write in the Notes column what you saw, for example "album: same, except cover 2 px lower".

"The picture was created" is not a check.

---

## Phase 0. Setup

### R0.1 Both halves build together

**Open:** `docs/desktop/rust/bridge-example/` completely (about 700 lines, the base of this rebuild), `desktop/settings.gradle.kts`, `desktop/app/build.gradle.kts`.

**Do**
- Run `docs/desktop/rust/bridge-example/run.ps1` first. It must end with `RESULT failed=0`. If it does not, stop: the PC is not ready.
- Create the branch `rust-rebuild` from `main`.
- `desktop/brain/`: from the example. The stand-ins go to `src/main/kotlin/standin/`. Take the version of every library from the two catalogues, as `desktop/app` does. In `desktop/settings.gradle.kts` add `include(":brain")` after `include(":app")`, with a comment.
- The Gradle task `:brain:runtime` makes the small Java with `jlink` in `desktop/brain/build/java` (modules as in `run.ps1`). `:brain:stage` puts all jars and Java into `desktop/rust/target/brain/`.
- `desktop/rust/`: layout, profiles and features of the plan's section 4.4. `yd-app` with icon (`desktop/app/icons/yuma.ico`), version information (company Rie, product Yuma Desktop) and manifest (PerMonitorV2, `asInvoker`, Common Controls 6, UTF-8 code page, `supportedOS` for Windows 10 and 11).

**Traps**
- The database layout file: point `room.schemaLocation` to `desktop/brain/build/schemas` and compare it with `desktop/app/schemas` in a test. They must be equal.
- `.gitignore` before the first build. Commit `Cargo.lock`.
- The example's stand-ins for `BrowserRuntime`, `SignInBrowser` and `BotGuardEngine` do nothing yet. They stay like that until R7.1.

**Done when:** `./gradlew :brain:stage` and `cargo build --workspace` work from a clean checkout; `(Get-Item desktop\rust\target\debug\YumaRust.exe).VersionInfo` shows name and version; `git status` shows only allowed files; the old app still builds (`./gradlew :app:compileKotlin`).

### R0.2 Checks

**Open:** `desktop/app/build.gradle.kts` (the test part), the test folder `desktop/app/src/test/kotlin/app/yumadesktop/`.

**Do**
- Link the old tests into `:brain:test`: all of `src/test` except `ui/**` and the ones that use the window. Those are: `account/SignInTest`, `player/PlaybackUiNetworkTest`, `search/{BlockingUiTest,SearchScreenTest,SearchFormattingTest,SearchUiNetworkTest}`, and any other that does not compile. `*NetworkTest` runs only with `:brain:networkTest`, as today.
- `desktop/rust/tools/check.ps1`: `cargo fmt --all --check`, `cargo clippy --workspace --all-targets -- -D warnings`, `cargo test --workspace`, `./gradlew :brain:test :brain:stage`, the bridge scenarios (from R1.2). Run the Rust part and the Gradle part at the same time. Stops at the first error, else prints `ALL GREEN` with the number of tests of both halves. `-Rust` runs only the Rust part, for use while you work.

**Traps**
- Write down the number of linked tests in `PROGRESS.md`, with every test you left out and why. There are about 425 offline tests outside `ui`; most must run.
- Gradle wants `JAVA_HOME` and must not wait for the keyboard (`< /dev/null` or `-NonInteractive`).
- PowerShell 5: save scripts as UTF-8 with BOM, or use only plain letters.

**Done when:** `check.ps1` prints `ALL GREEN`; a wrong format in a Rust file and a broken Kotlin test each make it fail.

### R0.3 Reference pictures and made-up answers

**Open:** `desktop/app/src/test/kotlin/app/yumadesktop/online/FakeOnlineApi.kt`, two or three tests that write pictures (search for `screenshots`), `SmokeData.kt`.

**Do**
- The old app's window tests draw about 100 pictures without a screen, from made-up songs, into `desktop/app/build/screenshots/` (names such as `album-fake`, `full-player-1400`, `queue-panel`, `language-arabic`). Run them once and copy the pictures that use made-up data to `desktop/rust/shots/old/`. List them in `PROGRESS.md` with size and theme.
- `desktop/rust/tools/compare.ps1 -Only <names>`: runs the new program with `--fixtures`, `--size`, `--theme` and `--shot` as the list says, and puts old and new side by side in `desktop/rust/shots/`. A name without a new picture is reported as "not yet".

**Traps**
- Never use pictures with real songs, names of accounts or lyrics. `shots/` is not in git.
- The old pictures are drawn at scale 1.0.

**Done when:** you opened `home-fake`, `album-fake`, `full-player-1400` and `language-arabic`; `compare.ps1` lists all names as "not yet".

---

## Phase 1. The brain

No window yet. Everything is checked by Kotlin tests and by **scenarios**: `yd-bridge/examples/scenarios.rs`, grown out of the example. It uses a new temporary data folder, prints `ok` or `FAIL` per check and ends with `RESULT failed=0`.

### R1.1 ★ Start and stop

**Open:** `di/AppModule.kt` completely, `Main.kt` from `fun main()` to the end, `platform/AppPaths.kt`, `platform/Log.kt`.

**Do**
- `Services.kt`: the modules of `AppModule.kt` without `ImageLoader`, `AppStorage` and what only the window needs. Same order, same `onClose`.
- `Brain.kt`: `start(options)`, `call(message)`, `event(message)`. Options:
```json
{ "data": "…", "libmpv": "…", "version": "2.0.0", "window": 0, "silent": false, "dev": true }
```
- After `start`: the same work in the same order as `Main.kt` (settings, language, what is switched on "from now on", restoring the queue, first run or not, update check after the window shows). Then the event `{"ready":{…}}` with everything the first picture needs: settings, theme, language, saved queue.
- `stop`: closes Koin (which saves the queue), then the event `{"stopped":true}`.

**Traps**
- With `dev: true` and the real data folder it must refuse. Compare the full paths.
- `Main.kt` collects several things inside Compose (`LaunchedEffect`). Search for each and put it into the brain: they are easy to miss. List them in `PROGRESS.md`.
- `silent` gives the player `ao=null`. `MpvPlayerEngine.create` has the parameter already.
- Closing twice, closing before "ready", and a second `start` must do no harm.

**Done when:** Kotlin tests: start with an empty folder, stop, start again: the queue is back, paused; a damaged settings file starts with defaults as today; no thread of ours lives on after `stop` (list them).

### R1.2 ★ The bridge

**Open:** the example's `host/src/jvm.rs`; plan sections 4.5 and 7.1.

**Do:** `yd-bridge`:
```rust
pub struct Bridge { /* sender to the bridge thread */ }
impl Bridge {
    pub fn launch(files: &BrainFiles, options: &StartOptions, wake: Box<dyn Fn() + Send + Sync>) -> Result<Self, StartError>;
    pub fn send(&self, message: &ToBrain);                  // never waits
    pub fn take(&self) -> Vec<FromBrain>;                   // on the UI thread, after the wake message
}
pub struct FakeBridge { /* same two calls, answers from fixtures/ */ }
```
- `StartError` has a sentence for each way Java can fail to start (file missing, wrong files, no memory).
- `Wire.kt` and `messages.rs`: the messages as `@Serializable` classes and as serde types. A Kotlin test writes one full example of **every** message to `desktop/rust/fixtures/wire/`; a Rust test reads them all with `deny_unknown_fields` and fails when a file has no type or a type has no file.
- `watch`, `unwatch`, `ask`, `do`, `reply` work with three simple topics for now: `echo`, `settings`, `clock`.

**Traps**
- Plan 4.5 rules 1, 2 and 6, and all of 7.1.
- Joining changes: `conflate()`, then at most one value per 50 ms, and **the last value always arrives**.
- `unwatch` cancels the flow. Count running collectors in a test: 100 times watch and unwatch leaves none.
- An unknown message is a log line and nothing else.

**Done when:** scenarios: 1,000 messages from 8 Kotlin threads arrive complete and in order per thread; a 2 MB message works; bad JSON, an unknown command and an exception each leave a log line and a working program; sending takes under 0.05 ms on the UI side while Java cleans up (call `System.gc()` in a loop); a data folder and an install folder named `Ünï 日本` work.

### R1.3 Settings, theme, notices

**Open:** `settings/*.kt`, `ui/theme/*.kt`, `notice/*.kt`, `ui/shell/NoticePopup.kt`, `ui/language/AppLanguage.kt`, `platform/ClockFormat.kt`.

**Do**
- Topic `settings`: every key of `PreferenceKeys.kt` that the desktop uses, with its default. Command `set {key, value}`; the brain knows the type of each key and refuses others.
- Topic `theme`: input is the settings plus the last `seed` (colour) from Rust, output all colours by name, dark or light. Move `yumaColorScheme` and `YumaColors` over by calling the same library (`material-color-utilities`), values as `#AARRGGBB`.
- Topic `notices`: code plus values (a song title, a number), not sentences.
- `language`: sets Java's default and is part of `settings`.

**Traps**
- The defaults are spread over the code (`observe(key, default)`). Collect them in one table and test it against the places that use them.
- Secrets (Last.fm session, tokens) never leave the brain: send only "is set".

**Done when:** a test compares all colours for 6 seeds × dark, light, black with what `yumaColorScheme` gives in the old app (write the old values once with a test in `desktop/app`'s test set-up run by hand, keep them as a file); scenarios change ten settings and read them back after a restart.

### R1.4 ★ Player and queue

**Open:** `player/{PlayerController,QueueManager,QueuePersistence,SleepTimer,EndlessQueue,DislikeSkipper}.kt`, `ui/shell/{NowPlayingBar,PlayerMenus}.kt`, `ui/queue/QueuePanel.kt`.

**Do**
- Topics `player` (status, track, problem, volume, speed, liked, disliked, downloaded, sleep timer), `position` (plan 4.5 rule 5), `queue` (entries with key, current index, shuffle, repeat).
- Commands: one for each thing the three window files call. Songs travel as `Track` in one shape everywhere.
- `play` takes the whole list and the clicked index, or a source (`album:…`) that the brain already holds, so that 500 songs are not sent back and forth.

**Traps**
- `position` jumps at: song change, seek, pause, speed change, buffering, SponsorBlock skip, crossfade. Send at once for each.
- While Rust drags the seek bar nothing is sent; on release one `seek`.
- `QueueEntry.key` stays the same over a move; Rust animates with it.

**Done when:** scenarios with the pretend player of the tests: play, next at the end, shuffle there and back, move, remove the playing song, repeat one, sleep timer at the end of the song, never-ending play adds songs; live, silent: one song plays, seeks and pauses, and Rust's own clock is never more than 150 ms away from the player's.

### R1.5 Home, search, online pages

**Open:** `online/HomeController.kt`, `search/SearchController.kt`, `online/OnlineApi.kt` and the page loaders beside it, `library/ContentFilter.kt`, then `ui/home`, `ui/online` and `ui/news` only to see what they show.

**Do:** topics `home`, `search`, `album {id}`, `artist {id}`, `artist_items {…}`, `online_playlist {id}`, `spotify_playlist {id}`, `explore`, `new_releases`, `charts`, `browse {…}`, `news`, `news_article {id}`; each with `loading`, `failed`, `value` and "more is loading". Commands for more, retry, chip, tab, typing, history.
One wire shape for every song, album, artist and playlist card (`Card`): id, kind, title, line below, picture address, explicit, liked, downloaded, what a click does.

**Traps**
- Filters (blocked artists, explicit, videos) are applied by the brain, live, when they change.
- Pages keep what they loaded when you go back: that lives in the loaders, not in the topic. An `unwatch` must not throw it away.
- The line below a song ("Artist • Album • 3:45") uses translated words and number texts: send its parts.

**Done when:** a Kotlin test turns the answers of `FakeOnlineApi` into fixture files for all these topics in `desktop/rust/fixtures/`; scenarios cover failing, retry, more, and blocking an artist while Home is watched; live: Home, one search, one album.

### R1.6 Library, history, stats, downloads

**Open:** `library/*.kt`, `history/*.kt`, `stats/*.kt`, `download/*.kt`, and what `ui/library`, `ui/history`, `ui/stats` call.

**Do:** topics for every tab and page, with sort and filter as part of the `watch`; commands for like, dislike, bookmark, block, playlists (create, rename, delete, add, remove, move), tags, pins, speed dial, download, pause, resume, remove. `song_marks`: liked, disliked, downloaded, waiting with percent, for all songs on screen, as one topic with short lists of changes.

**Traps**
- 5,000 songs: the list must arrive within 150 ms and the brain must not hold it twice. Send the changes of marks, not the whole list, when one song is liked.
- Download progress at most 4 times a second.
- Moving a song in a playlist: send "from key to before key", not row numbers.

**Done when:** scenarios use every command once on a made-up database (`tools/seed.py` fills a database the brain has created: 5,000 songs, 40 playlists, 2 years of history, all names invented); fixture files written; time and memory with 5,000 songs in `PROGRESS.md`.

### R1.7 Lyrics, accounts, services

**Open:** `lyrics/LyricsController.kt`, `lyrics/language/*`, `ui/lyrics/LyricsPanel.kt`, `account/SignInController.kt`, `youtube/YouTubeSession.kt`, `sync`, `spotify`, `scrobble`, `playlistcopy`, `update`, and the matching pages in `ui/settings`.

**Do:** topics `lyrics` (lines, words with times, translation, Latin letters, source), `accounts`, `signin` (the steps of `SignInController.State`), `sync`, `spotify`, `scrobble`, `playlist_copy`, `update`, `storage`; their commands.

**Traps**
- Lyrics are copyrighted: fixtures use invented lines, logs never show a line.
- The current line is worked out in Rust from the position with the rule of `ui/lyrics` (300 ms ahead). It is needed many times a second.
- Cookies pasted by the user go in one message that is never logged, and are not kept in Rust.

**Done when:** fixtures and scenarios for each, with the pretend services of the old tests. No live sign-in.

### R1.8 Pictures

**Open:** `ui/images/Images.kt`, `download/SavedCovers.kt`, where `AsyncImage` is used.

**Do:** `Covers.kt`: `ask cover {url, px}` answers with a file path. Order: saved cover of a downloaded song, disk cache (`cache/covers2/`, limit from the settings, oldest out first), internet. At most 6 at a time; the newest request first; the same address only once.

**Traps:** `resizeThumbnail` decides the address; ask for the next size of 60, 120, 226, 544. Write to a `.tmp` file, then rename. Rust may be reading a file that is being thrown out: that is only a missing picture.

**Done when:** tests with a pretend server: two requests at once make one download; the limit holds; offline gives the saved cover; a cancelled `req` frees its place.

---

## Phase 2. The window

### R2.1 Colours, fonts, texts

**Open:** `ui/theme/Type.kt`, `ui/yds/Tokens.kt`, `desktop/app/src/main/composeResources/` (30 `values*` folders, 64 icons as XML, `poppins.ttf`, 5 WebP pictures).

**Do**
- `yd-ui::theme`: the colours by name from the topic `theme`, text styles, sizes.
- `yd-app/build.rs` reads all `strings.xml` files and makes one compact table per language in the program. `texts.get(Text::HomeTitle)`, `texts.format(Text::SongsCount, &[…])`, plurals with the rules of each language.
- Icons: the vector XML files become path data at build time.

**Traps**
- A text missing in a language falls back to English, as in Compose. Escapes: `\'`, `\n`, `%1$s`, `%%`, `&amp;`.
- Plural forms: Arabic has 6, Russian, Ukrainian and Polish 3 or 4, Hebrew its own. Write the rules of these 30 languages in one table with a test.
- Icon XML has groups, `fillType="evenOdd"`, stroke widths and mirrored icons (`autoMirrored`).

**Done when:** a test finds every `Res.string.*` and `Res.plurals.*` used in the old window code in the table; plural tests for 0, 1, 2, 5, 11, 21, 100 in Arabic, Russian and Malay; all 64 icons drawn on one picture, looked at.

### R2.2 ★ The window

**Open:** the example's `gpu.rs`; `platform/WindowsWindowFrame.kt` completely; `ui/shell/{WindowFrame,WindowCosts}.kt`; TaskIsland's `window.rs` for its borrowing rules; plan 7.2 and 7.3.

**Do:** `yd-ui::window`:
```rust
pub trait WindowHandler { fn event(&mut self, cx: &mut WindowCx, event: WindowEvent); fn draw(&mut self, canvas: &mut Canvas, now: Instant); }
```
Device, swap chain, resizing, scale change, minimised and covered, lost device, WARP, title-bar-free frame with moving, snapping, maximising, the message from the bridge, cursor, timers. Place and size are remembered as today.

**Traps:** all of 7.2, 7.3 and 7.4 no. 1 and 2.

**Done when:** tests on a hidden desktop (helper in TaskIsland's `window/tests.rs`): 300 changes of size without a leak (GDI handles, private memory level); "device lost" by calling the same clean-up gives the same picture again; at 100, 150 and 200 % the picture is sharp; no frame is drawn in 10 quiet seconds (count them). `needs-owner-check`: moving, snapping, maximising on the real screen.

### R2.3 ★ Nodes and layout

**Open:** plan 4.7.

**Do:** `yd-ui::{node,layout,area}`: build, compare with the last tree by key, measure and place. Row, Column, Stack, Wrap, padding, spacing, alignment, `Hug`/`Fill`/`Fixed`, smallest and largest size, aspect ratio, right to left.

**Traps**
- One rule for "too little room": `Fill` parts shrink first, then texts get "…"; `Fixed` never shrinks.
- Measure a text once per width: keep the result by text, style and width.
- State by key: a node that moves to another place in the list keeps its state; two equal keys are a bug, log it in Debug.
- Whole pixels for edges at 125 and 150 %, or lines blur.

**Done when:** at least 60 layout tests with numbers, among them the same tree left-to-right and mirrored; building and placing a page of 400 nodes takes under 1 ms in a release build.

### R2.4 Painting

**Open:** TaskIsland's `graphics.rs`, `text.rs`; `ui/yds/{Glass,Modifiers,MarqueeText,SineWaveLine,Shimmer}.kt`.

**Do:** `Canvas` on `ID2D1DeviceContext`: shapes, gradients, edges, icons, text (one line, several lines, "…", highlighted parts), clipping with round corners, opacity, shadows. Paint a tree; skip what is outside the clip.

**Traps**
- Grey letter smoothing on glass, ClearType is not used at all: text on moving pictures would show colour fringes.
- A round clip with a layer is slow. For covers use a bitmap brush in a round rectangle.
- Windows' own font fallback handles Tamil, Thai and Arabic. Do not cut a text by bytes or characters; let DirectWrite trim.

**Done when:** a gallery page (`--shot gallery=…`) with every shape, text in all 30 languages and long texts; looked at in dark and light, at 100 and 150 %.

### R2.5 Pictures, colour from the cover, glass

**Open:** `ui/yds/{Cover,ArtworkColors,Glass}.kt`, `ui/player/PlayerBackdrop.kt`.

**Do**
- `yd-ui::pictures`: ask, decode on a worker to the size in pixels, keep at most 48 MB (oldest out), fade in, placeholder with the note icon. 30 s after minimising: only the current cover stays.
- Main colour: rebuild what `artworkThemeColor` does and send it as `seed`.
- Glass: plan 7.2 no. 4; tint, noise and edges as in `Glass.kt`; the flat look when blur is off or WARP draws.

**Traps**
- A cell that is reused must not show the old cover for a moment.
- Decode with a scaling decoder (WIC scaler), never the full 544 picture for a 48 px row.
- `ArtworkColors.kt` uses its own colour counting. Compare the result, not the method.

**Done when:** main colour of 20 made-up pictures within a small distance of the old app's (write the old values once); 1,000 covers scrolled through: memory level afterwards; glass picture compared with the old one.

### R2.6 ★ Mouse, keyboard, movement

**Open:** `ui/shell/AppShell.kt` (`handleShortcut`, `handleEscape`), TaskIsland's `anim.rs`; `ui/yds/Modifiers.kt`.

**Do:** hit test, hover, press, click, double click, right click, wheel and touchpad with smooth scrolling, drag, focus order, focus ring only after keyboard use, shortcuts, cursor shapes; animation values by node key; the frame clock of plan 7.2 no. 2.

**Traps**
- Space plays or pauses except in a text box, and must not also press the focused button (see the comment in `handleShortcut`).
- Hover must be worked out again after scrolling or a new tree, without a mouse move.
- Precise touchpads send small wheel steps: collect them, do not round each to zero.
- "Disable animations" and Windows' own setting: end values at once.

**Done when:** tests with invented events for each item; quiet window: 0 frames, 0 timers.

### R2.7 The shell

**Open:** `ui/shell/{AppShell,Sidebar,Navigator,Panel,NowPlayingBar,NoticePopup}.kt`.

**Do:** title strip with the three round buttons, sidebar (icons only below 1000 px, pinned playlists), page area with back stack, side panel frame, now-playing bar with cover, title, play, next, previous, seek bar, volume, like. A simple list page for "Library, songs" so that something can be clicked.

**Traps:** back also by mouse button 4 and Alt+Left. Each page keeps its scroll place on the stack. The window appears with the last content **before** the brain is ready: colours, language and the last song are kept in a small file `rust-start.json` (no names of accounts).

**Done when:** pictures `shell-900`, `shell-1400`, `player-bar-900` compared; start until the window shows: 5 runs, middle value.

### R2.8 ★ The first real run

**Do:** the real brain in the real window, with a data folder filled by `seed.py` plus one live search. `--play "Kevin MacLeod" --silent --steps …`. `tools/measure.ps1` (from the idea of `desktop/tools/measure.ps1`): start, start page, playing visible, minimised, paused, 15 skips; private working set, private bytes, processor time, frames. About one minute per state; run states that do not disturb each other one after the other in one start.

**Done when:** a song plays, position and buttons are right, closing is clean (`stopped` in the log, no process left), a table with all numbers is in `PROGRESS.md`. The measuring run shows a window: ask the owner first.

### R2.9 WebView2, first try

**Open:** `account/{SignInBrowser,LoginCookies,BrowserRuntime}.kt`, `ui/settings/SignInWindow.kt`.

**Do:** `yd-win::webview`: a window with WebView2 and its own data folder. A test program (example of `yd-win`) opens `YOUTUBE_LOGIN_URL`, waits until the wanted cookies exist, prints only their **names**, empties the data folder.

**Traps**
- WebView2 answers through callbacks that need the message loop. Never wait in a loop of your own.
- `ICoreWebView2CookieManager::GetCookies` also gives HttpOnly cookies.
- Do not disguise the browser. If Google refuses it, write that down: plan, section 10.

**Done when:** the page loads (check without signing in). `needs-owner-check`: the owner signs in once with their own account and the names appear.

### Gate A

Write `docs/desktop/rust/GATE-A.md`: numbers next to the plan's section 1, pictures side by side, what was hard, what is risky, what the owner must try. **Stop.**

---

## Phase 3. Controls

### R3.1 ★ Text boxes

**Open:** TaskIsland's `controls/{edit,textbox}.rs`, `ime.rs`; the five places with `OutlinedTextField`.
**Do:** one line and several lines, selection, clipboard, undo, input method, password dots, placeholder, error text, clear button.
**Traps:** the text belongs to Rust while typing; the brain may only replace it with a higher `inputRevision` (as `SearchState` does). Positions in UTF-16 where Windows wants them. Right-to-left texts. Never put a pasted cookie into an undo list or a log.
**Done when:** the copied tests pass; typing Chinese with the input method is `needs-owner-check`.

### R3.2 ★ Long lists

**Do:** `List`, `Grid`, sideways rows, sticky headers, scroll bar, scroll to a row, moving rows with the mouse (edge scrolling, animated neighbours), keyboard movement.
**Traps:** rows of different height; rows added above must not move what is seen; the key is the entry's key, because a song can be in a list twice.
**Done when:** a list of 20,000 rows: frame work under 3 ms while scrolling, memory level; tests for moving first to last and back.

### R3.3 Buttons and friends

**Open:** `ui/settings/SettingsRows.kt`, `ui/yds/{Items,SettingsGroup,Headers,Modifiers}.kt`.
**Do:** buttons (all kinds used), icon buttons, chips, switch, check box, slider, radio rows, tabs, settings rows and groups, progress, badges, moving title, wave line, shimmer. All on the gallery page.
**Done when:** gallery looked at next to `YdsGallery` of the old tests; each control works with mouse, keyboard and screen reader.

### R3.4 Menus, dialogs, tips, notices

**Open:** `ui/items/Menus.kt`, `ui/library/{Dialogs,PlaylistDialogs}.kt`, `ui/shell/NoticePopup.kt`.
**Do:** drawn inside the window: menus with submenus, dialogs with dimmed page and focus kept inside, tooltips, notices with an action ("Undo").
**Traps:** 7.4 no. 1, 3 and 5. A menu near the edge opens the other way. Escape closes only the top one.
**Done when:** tests for each trap; pictures compared.

### R3.5 Screen readers

**Do:** `accesskit` tree from the nodes: name, role, state, value, actions; changes and focus are told; lists tell place and count.
**Traps:** build the tree only when a screen reader is active. The action handler runs on another thread: post a message.
**Done when:** `tools/names.ps1` reads the names of the gallery and the shell through UI Automation and compares them with a list; nothing clickable is without a name.

---

## Phase 4. Pages

Every step here: **Open** the Kotlin files named (all under `ui/` unless they say otherwise) and their tests; build the page from its topic; compare the pictures named; test each action (what is sent to the brain); try it once in the real program with `--steps`. The states *loading* (shimmer), *failed* (with "Try again"), *empty* and *more is loading* belong to every page.

| Step | Page | Open | Pictures |
|---|---|---|---|
| R4.1 | Song row, cards, shelves, their right-click menus, page headers and action buttons | `items/*`, `search/ResultRow.kt`, `library/{TrackRow,SongControls,DownloadControls}.kt`, `yds/Items.kt` | `search-songs`, `dislike` |
| R4.2 | Home: chips, quick picks (list, cards, carousel), shelves, similar | `home/*` | `home-fake`, `quick-picks-*` |
| R4.3 | Search: box, suggestions, history, tabs | `search/SearchScreen.kt` | `search-*` |
| R4.4 | Album, artist, artist items | `online/{AlbumScreen,ArtistScreen,ArtistItemsScreen}.kt` | `album-fake`, `artist-fake` |
| R4.5 | Playlists: YouTube, Spotify, own (edit, reorder) | `online/{OnlinePlaylistScreen,SpotifyPlaylistScreen}.kt`, `library/PlaylistScreen.kt` | `playlist-*-fake` |
| R4.6 | Explore, charts, new releases, moods and genres | `online/ExploreScreens.kt` | `explore-fake`, `charts-fake`, `new-releases-fake` |
| R4.7 | Library: every tab, sort, filter, grid and list | `library/{LibraryScreen,LibraryItems,SortControl,CollectionScreen,CollectionRow,AutoPlaylistScreen,DislikedList}.kt` | `library-*`, `disliked-list` |
| R4.8 | Playlists tab, tags, speed dial, pins, dialogs | `library/{PlaylistsTab,Tags,PinMenu,PlaylistDialogs}.kt` | `library-playlists*` |
| R4.9 | Downloads | `library/DownloadsScreen.kt` | the ones of `ui/download` tests |
| R4.10 | History | `history/HistoryScreen.kt` | `show-history-*` |
| R4.11 | Stats and Year in Music | `stats/*` | the ones of `StatsTest` |
| R4.12 | News, with its small Markdown reader | `news/*` | `news-list-fake`, `news-article-fake`, `news-badge` |

**Traps**
- R4.1 is used by all others: finish it completely, including liked, downloaded, waiting and playing marks.
- R4.2: Home's first scroll must be smooth. Pictures and texts of the next screen are prepared while nothing moves, a little per frame.
- R4.5: moving a song in a YouTube playlist is sent to YouTube. In checks only with the pretend service.
- R4.9: scrolling while downloading stuttered in the old app (20 % of the time). Measure it here.
- R4.12: links open in the user's browser; only `https`. Show text only, never HTML.
- Counts in sentences use plurals; numbers and dates come from the brain as text.

**Done when (each):** pictures compared and noted; action tests pass; for R4.2 and R4.7 also scrolling measured with real covers.

### Midway check

Measure again (R2.8). Walk through all pages in the real program with `seed.py`'s data. Write `docs/desktop/rust/MIDWAY.md` like Gate A. **Stop.**

---

## Phase 5. Playing

| Step | What | Open | Pictures |
|---|---|---|---|
| R5.1 | The whole now-playing bar: all buttons, menus, small widths, marks | `shell/NowPlayingBar.kt` | `now-playing`, `player-bar-900` |
| R5.2 | Its menus: speed, sleep timer, quality and the rest; all shortcuts | `shell/{PlayerMenus,AppShell}.kt` | those of `PlayerMenusUiTest` |
| R5.3 | Queue panel: move, remove, menu, scrolls to the current song | `queue/QueuePanel.kt` | `queue-panel`, `queue-900` |
| R5.4 | Lyrics panel: lines, words, click to seek, translation, Latin letters, own scrolling pauses the following | `lyrics/*` | `lyrics-*` |
| R5.5 | Karaoke strip | `lyrics/KaraokeStrip.kt` (both files of that name) | `karaoke-strip-900` |
| R5.6 | Full player: cover, backdrop, lyrics and queue beside it | `player/*` | `full-player-*` |

**Traps**
- Seek bar and lyrics: plan 7.2 no. 3. Word by word lighting is a real animation; draw only its lines.
- The backdrop blur is made once per cover, small, and kept.
- Minimised or covered: nothing of this runs.
- Lyrics pictures use invented lines only.

**Done when (each):** pictures and actions as in Phase 4. After R5.6 measure playing with the bar, with lyrics and with the full player: each within the processor target.

---

## Phase 6. Settings and first run

**Open:** `settings/SettingsScreen.kt` and `SettingsRows.kt` first, then the file of the page.

| Step | Pages |
|---|---|
| R6.1 | Frame with page list, Appearance, Content |
| R6.2 | Player (all sound settings, never-ending play, crossfade, SponsorBlock), Lyrics |
| R6.3 | Network (proxy, DNS), Storage |
| R6.4 | Accounts, sync, tokens. The browser download question is gone; the sign-in button works from R7.1 |
| R6.5 | Spotify and playlist copy, Last.fm, ListenBrainz |
| R6.6 | Updates, About with credits, licences and "unofficial, not affiliated with YouTube, Google or Spotify"; first-run setup; update banner |

**Traps**
- Every row works live, without a restart, as today.
- Password and key boxes: typed value goes to the brain once and is gone from Rust.
- About must credit YumaPlayer, ArchiveTune, Metrolist and SimpMusic, name all new libraries with their licences, and link the source of this build.

**Done when (each):** a test that changes every row and reads the value from the brain; pictures `settings-*`, `account-*`, `about-*`, `setup-*`. A script lists all keys used in `ui/settings/*.kt` and shows that each has a row.

---

## Phase 7. Windows

### R7.1 ★ Sign-in

**Open:** `account/*`, `spotify/SpotifyAccount.kt`, the stand-ins from R0.1, R2.9's result.

**Do:** the stand-ins become real: `BrowserRuntime.isInstalled` is true when WebView2 exists; `SignInBrowser.open` sends `need signin {url}` and `awaitSignIn` waits for the cookies and the two page settings (`VISITOR_DATA`, `DATASYNC_ID`), judged by the **same rules as `SignInBrowser.kt`**; `clearCookies` empties the folder. A window `Yuma.Browser` with address line (host only) and Cancel.

**Traps**
- Which cookies count as "signed in" is decided in Kotlin (`LoginCookies.kt`), not in Rust.
- Other proxies: WebView2 takes them from an option at start (`--proxy-server`). With a user name and password use its sign-in event.
- Close the browser completely afterwards: its processes need over 100 MB. Check that they are gone.
- Without WebView2 (rare on Windows 10): a sentence with Microsoft's page, and the paste-cookie way.

**Done when:** tests with a local pretend page; `needs-owner-check`: YouTube sign-in, a second account, sign-out, Spotify, with a separate data folder.

### R7.2 ★ Tokens

**Open:** `potoken/*.kt`, `desktop/app/src/main/resources/potoken/po_token.html`.

**Do:** a hidden WebView2 page replaces `BotGuardEngine`: same page, same steps, same interface `BotGuard`. Requests of the page are answered by the brain, as `processRequest` does today. Closed after 5 quiet minutes (that rule is in `PoTokenGenerator`).

**Traps:** `WebMessageReceived` replaces the made-up addresses. The controller needs a window, which may stay hidden. The old tests of the message format stay valid.

**Done when:** live, once: a token is made and one song plays with the web client (the steps of `SmokePoToken`); memory before, during and after.

### R7.3 Media keys and overlay

**Open:** `media/*.kt`.
**Do:** the brain gets the window handle and does what it does today. The cover comes from `Covers.kt`.
**Traps:** the calls need a thread with a message loop. See how `MediaSession` does it today. With a second Yuma running, both would answer the keys.
**Done when:** the overlay shows song, cover and state (read it back through Windows, as `MediaSessionTest` does); keys are `needs-owner-check`.

### R7.4 Start, second start, end

**Open:** `Main.kt` (start and end), `player/QueuePersistence.kt`.
**Do:** log file, start error with a window that says what is wrong and opens the log folder; the behaviour of a second start as in 1.5.0; end by the button, Alt+F4, sign-out of Windows (`WM_QUERYENDSESSION`, `WM_ENDSESSION`): the queue is always saved.
**Traps:** Java missing or damaged, data folder read-only, disk full. Silence is the worst answer.
**Done when:** a script tries each; the process is gone within 3 s.

### R7.5 When Windows gets in the way

**Do:** sleep and wake (song goes on or reconnects, as `NetworkWatcher` does), display reset, scale change while open, second screen taken away, remote desktop, no graphics chip, high contrast, offline.
**Done when:** what can be started by a test message has a test; the rest is `needs-owner-check` with one line each on how to try it.

---

## Phase 8. Small, and finished

### R8.1 One small jar

**Open:** `desktop/app/proguard-rules.pro`, `desktop/app/build.gradle.kts` (release part), `docs/desktop/DECISIONS.md` section 8.2.
**Do:** all jars joined and shrunk with ProGuard: no renaming, no optimising. Only the Windows file of SQLite and JNA. Look for libraries nobody uses (the `korlibs` family is 6 MB) and leave them out if the logic runs without them.
**Traps:** 7.1 no. 7. What is missing shows only when used: run the scenarios, `:brain:networkTest` parts that need no account, sign-in page, Spotify and scrobbling with pretend services **against the shrunk jar**.
**Done when:** size before and after; all of that passes with the shrunk jar.

### R8.2 Java's options

**Do:** measure, one change at a time, start page and playing: smallest start memory, `-Xmx` 160, 192 and 256 MB, giving memory back after a big page and 5 s after minimising, `-XX:TieredStopAtLevel=1` or not, number of threads. Keep the Japanese word list rule (released after 5 minutes).
**Traps:** `-Xmx` too small ends in errors with 5,000 songs and a sync running: test that. A limit costs nothing while it is not reached.
**Done when:** a table in `PROGRESS.md`; the chosen options with one reason each.

### R8.3 Quiet

**Do:** find everything that wakes the processor: playing visible, minimised, paused, over 5 minutes each. Remove polling. Windows' efficiency mode while minimised, as long as the music does not stutter.
**Done when:** the processor targets of the plan, or a named cause for each miss.

### R8.4 A small libmpv

**Open:** `docs/desktop/DECISIONS.md` sections 0.6 and 8.2, `player/{MpvLibrary,MpvPlayerEngine,AudioOptions}.kt` (everything the player needs).

**Do:** a workflow `.github/workflows/libmpv-audio.yml` that builds `libmpv-2.dll` on GitHub's Windows machine with MSYS2: FFmpeg from a fixed version with only sound (decoders Opus, AAC, Vorbis, MP3, FLAC, ALAC, WAV; containers WebM/Matroska, MP4, Ogg, MP3, FLAC, WAV; http, https through Windows' own TLS (schannel), files; the filters named in `AudioOptions.kt` and what mpv itself needs); mpv from the version we use today with video output, scripts and extra parts off. All parts inside one DLL. The result is an artifact with checksum and the exact source versions.

**Traps**
- `workflow_dispatch` works only for files on `main`. Start it with `on: push: branches: [rust-rebuild], paths: [its own file]`.
- mpv cannot be built without `libass` and `libplacebo`. Build them as small as possible.
- GPL: keep the source versions and the build file; About and the release text must name them.
- Fetch the DLL as today's `fetchLibmpv` does, with a fixed checksum. Not in git.
- At most three attempts. Then keep today's DLL (plan, section 10).

**Done when:** `MpvPlayerEngineTest`, `CrossfadeMpvTest`, `AudioOptionsTest` pass with the new DLL; a real WebM/Opus and an MP4/AAC song play to the end, silent; seeking, speed, both sound settings work; size and memory written down. `needs-owner-check`: listen to one song with each DLL.

### R8.5 Installer

**Open:** the Inno Setup scripts of `D:\Rie\Claude\TaskIsland\rust\installer` (read only), `desktop/app/build.gradle.kts` (installer part), `update/UpdateChecker.kt`.
**Do:** `YumaDesktop.iss`: for this user only, name "Yuma Desktop (Rust preview)", own AppId and folder, LZMA2 with one solid block, licence shown, Start menu entry, running program closed first. The final settings (real name, removing 1.5.0) are in the script behind one switch, not used. A build script `tools/package.ps1` makes the folder and the installer from a clean checkout.
**Traps:** the data folder is never touched. Uninstall removes only what it put there.
**Done when:** installer size and unpacked size; the unpacked folder starts from another place with a new data folder. Installing is `needs-owner-check`.

### R8.6 Measure

**Do:** all rows of the plan's section 1, old and new on the same day, same steps, `measure.ps1`; one hour of playing; first scroll of Home; 15 skips. Ask the owner for a free hour.
**Done when:** the table is complete, with the misses named.

### R8.7 Parity and Gate B

**Do:** go through the plan's section 9 line by line with proof. Merge `main` into the branch, run everything. Write `docs/desktop/rust/GATE-B.md`: results, differences, risks, and the list of what the owner must check, each as one short instruction.
**Stop.**
