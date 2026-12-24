# Plan: rebuild Yuma Desktop's window in Rust, keep the logic in Kotlin

Status: **planned, not started.** Written 2026-12-25 against `main` at `0f026b14` (version 1.5.0).

Built step by step by **Claude Sonnet 5.6** in Claude Code, reviewed by **Claude Opus 5.6** at three points (Gate A, Midway check, Gate B).

| File | What it is for |
|---|---|
| this plan | what is built, the rules, the contract |
| [`RUST-BUILD.md`](RUST-BUILD.md) | how: every step with files, decided names, traps and checks |
| [`rust/PROGRESS.md`](rust/PROGRESS.md) | which step is next, handover, results |
| [`rust/bridge-example/`](rust/bridge-example/) | a small working program that proves the connection |

**Who wins when things disagree.** Behaviour and looks: the Kotlin source of 1.5.0. Process (branch, folders, what may be touched): this plan. The hard rules of `CLAUDE.md` always apply.

---

## 1. Goal

The same Yuma Desktop, with the same data and look, using much less memory, processor time and disk space.

- **Rust** makes the window, draws, animates, and handles mouse, keyboard, pictures and screen readers. It replaces Compose, Skia, AWT and Coil.
- **Kotlin** ("the brain") keeps everything that decides: YouTube, stream addresses, player, queue, database, downloads, lyrics, sync, Spotify, scrobbling, settings, update check. These are **the same source files as today**, run by a small Java without its window parts, inside the Rust program.
- **WebView2**, which is part of Windows 11, replaces the 415 MB Chromium download.

| Measure (release build, same PC) | 1.5.0 today | Target | Shown by the example |
|---|---|---|---|
| Memory, start page | 252 MB | ≤ 130 MB | 73 MB (test page) |
| Memory, playing, window visible | 364 MB | ≤ 170 MB | 98 MB (test page) |
| Memory after 15 skips | 397 MB | ≤ 190 MB | |
| Growth in 1 hour of playing | 13 MB | ≤ 15 MB | |
| Processor, playing, visible | 3 to 7 % of one core | ≤ 2.5 % of one core | |
| Processor, playing, minimised | 2.6 % of one core | ≤ 1.5 % of one core | |
| Processor, paused | 0.06 % of the PC | about 0 | window alone: 0 ms in 5 s |
| Window visible with last content | 1.71 s | ≤ 0.7 s | |
| Home, first scroll, time over 17.5 ms | 10 to 12 % | ≤ 2 % | 1.6 ms of work per frame |
| Installed size | 367 MB | ≤ 210 MB; ≤ 120 MB with the small libmpv | |
| Sign-in browser in the data folder | 415 MB | 0 | |
| Installer | 156 MB | ≤ 90 MB | |

"Memory" is always the **private working set**, as in `PERFORMANCE.md`. A second number, "private bytes", is higher (the graphics driver reserves about 50 MB that it does not use); write it down too, but the target is the first one.

**Already proven** on this PC, 2026-12-25, with the example:

| Question | Result |
|---|---|
| Does the existing logic compile without the window code? | Yes: about 22,700 lines plus all upstream modules, **no file changed**, with 9 small stand-in files. The database layout is identical. |
| Does it run on a Java without window parts? | Yes: database, Windows encryption (DPAPI), YouTube search, stream address, libmpv. Java is 37 MB instead of 78. |
| Rust and Kotlin in one process | Works. There and back: 0.08 ms. Emoji, Arabic and Japanese survive. |
| Memory of the whole real logic (all services, Home read from YouTube) with a window and a real song | 127 MB |
| Window 1800 × 1170 pixels with 60 covers, 150 texts in six scripts and a blurred glass bar | 22 MB, 1.6 ms per frame |
| Start of the logic | 0.5 s when warm; 8 s once, the very first time the files were read. |
| Quick-start file (77 MB, `yuma.jsa`) | Not needed any more. |

**Not proven yet:** Google's sign-in inside WebView2 (step R2.9 tests it early), the memory of the finished pages, the small libmpv.

**Why not everything in Rust.** The logic is about 50,000 lines with upstream. YouTube changes often, and upstream's fixes arrive with `git merge upstream/main`. In Rust each fix would have to be rewritten by hand. It would save perhaps another 50 to 60 MB.

**Not part of this work**
- New features or a new look. Write ideas in `PROGRESS.md` under "Ideas for later".
- Turning the Kotlin half into a native library (GraalVM). It might save 30 to 50 MB more, but is fragile with these libraries. The bridge is made so that this stays possible later.
- Releasing. The owner and Opus decide after Gate B (section 11).

---

## 2. Hard rules

`CLAUDE.md`'s hard rules stay (no lossless sources, no secrets in git, no IP rotation, GPL-3.0 with credits, nothing heavy on the UI thread, no fake success). For this rebuild **only**, the owner replaces three of its habits: the work is on the branch below and not on `main`; steps are ticked in `rust/PROGRESS.md` and not in `TASKS.md`; the window is Rust and not Compose. The model-guide page is not updated.

1. **Branch `rust-rebuild`.** Commit after every step and push it to `origin` (a backup; nothing is built or released from it). Never touch `main`, never merge into it, no tags, no releases, no history rewriting. Never push to `upstream`.
2. **Where you may write:** `desktop/rust/`, `desktop/brain/`, `docs/desktop/rust/`, and two lines in `desktop/settings.gradle.kts` (step R0.1). Two later steps name one file each under `.github/workflows/`. Everything else is read-only, including `desktop/app/`, this plan and the build guide.
3. **The Kotlin files of `desktop/app` are linked, never copied and never changed.** Does one not compile in the brain? Add a stand-in in `desktop/brain/src/main/kotlin/standin/`. If that is impossible, write it under "Blocked". So 1.5.x can still be built and fixed at any time.
4. **`D:\Rie\Claude\TaskIsland` is read-only.** You copy code out of it (section 4.6). Never change, build or commit there.
5. **The owner uses Yuma Desktop every day.** Never read, copy or change `%APPDATA%\YumaDesktop` or the installed program in `%LOCALAPPDATA%\Yuma Desktop`. Never stop a process by name: stop only a process you started, by its Id.
6. **Every run uses its own data folder** (`--data <folder>`, for the old app `-PdataDir=`). A development build refuses to start with the real one.
7. **Signing in is the owner's job.** Never type an account, password or cookie. Never print a cookie, a stream address or an account name.
8. **Ask YouTube for little.** Tests use saved made-up answers. A live check is one search and one or two songs, silent.
9. **No windows on the owner's screen without asking.** Automatic checks draw hidden. Ask for a free moment before a script that shows windows, plays sound or moves the mouse.
10. **Only the libraries of section 4.3.** Need another one? Write the reason under "Blocked" and go on with something else.
11. **Honest status.** A step is `done` only when its *Done when* check really ran and passed. If a person must look or do something, use `needs-owner-check`. Never change an expected value to make a test pass.
12. **Stuck after three attempts?** Write what you tried under "Blocked", mark the step `blocked`, and continue with a step that does not depend on it.
13. **Stop at Gate A, the Midway check and Gate B** and wait for the owner.
14. Do not install anything, run installers, restart Explorer, change Windows settings or put the PC to sleep. Write these as `needs-owner-check`.

---

## 3. The loop for every step

1. `git branch --show-current` must say `rust-rebuild`. `git status` must be clean.
2. Read the files the step names. Read the comments too: many explain a bug that was fixed.
3. Write the smallest change that does the whole step. No extra options, no tidying of other code, no second way of doing something.
4. Run `desktop/rust/tools/check.ps1` (made in R0.2). It must end with `ALL GREEN`.
5. Do the step's *Done when* check. For anything visible: make the picture, **open it and look at it**, next to the old one.
6. Update `docs/desktop/rust/PROGRESS.md`: status, results, deviations.
7. Commit `rust: Rx.y short description`, then `git push origin rust-rebuild`.

**Code rules**
- `unsafe` only in `yd-win`, `yd-ui` and `yd-bridge`, each block with a `// SAFETY:` comment.
- No `unwrap()`/`expect()` outside tests, unless a comment says why it cannot fail. In release a panic ends the app.
- Never guess a Windows function signature. Look in `%USERPROFILE%\.cargo\registry\src\*\windows-0.101*` or on docs.rs.
- **A rule is written once.** If Kotlin already decides something (is this artist blocked, what is next in the queue, which quality), ask the brain. Do not write it again in Rust.
- Every new file starts with the project's GPL header (see any file in the example). A file that rebuilds a Compose file names it: `// Rebuilt from ui/home/HomeScreen.kt`.
- Texts come from the existing `strings.xml` files, never typed into Rust.
- Read big files in parts, only what the step needs.

**Report at the end of a session**, in plain words for a non-developer: what works now, what you tested and how, what failed, what you assumed, what you did not test.

---

## 4. Architecture (decided, do not revisit)

### 4.1 Who does what

| Rust | Kotlin (the brain) |
|---|---|
| The window, its own title bar and buttons, snapping, scale changes | Search, Home, albums, artists, playlists, charts, news |
| Drawing, glass, colours on screen, animation, scrolling | Stream addresses, tokens, player (libmpv), crossfade, queue, never-ending play, sleep timer |
| Decoding pictures, picture memory | Fetching and saving pictures (so the proxy settings apply) |
| Mouse, keyboard, focus, text boxes, drag and drop, menus, dialogs | Database, likes, dislikes, history, stats, playlists, tags, downloads |
| Which page is open, back button, what is unfolded | Settings (all values), language choice, colour scheme from a colour |
| Reading the texts in 30 languages | Lyrics, translation, Latin letters |
| Main colour of a cover | Accounts, sync, Spotify, scrobbling, playlist copy, update check |
| WebView2 windows: sign-in and the hidden token page | Media keys and Windows' media overlay (existing JNA code; it gets the window from Rust) |
| Screen readers | Sentences of notices and errors as codes |

**All internet traffic goes through Kotlin**, except inside WebView2. Rust has no HTTP library.

### 4.2 Stack

| Concern | Decision |
|---|---|
| Windows API in Rust | `windows` crate 0.101 |
| Drawing | Direct3D 11 device + Direct2D device context + flip-model swap chain (`DXGI_SWAP_EFFECT_FLIP_SEQUENTIAL`, 2 buffers); DirectWrite for text. Power-saving graphics chip preferred. No graphics chip: WARP with the flat look (no blur), as today. |
| Glass | Direct2D Gaussian blur of what lies behind, only for the glass areas |
| User interface code | Each area of the window is a function from state to a tree of plain nodes. A changed state rebuilds the tree of that area only. See 4.7. |
| Animation | Values computed from the real clock. Frames are drawn **only** while something moves, at most about 120 a second. |
| Brain | Java 21 (Temurin, cut down with `jlink`), started inside the program through JNI. Classes in one jar, shrunk with ProGuard. |
| Bridge | UTF-8 JSON in byte arrays, both ways, never waiting. See 4.5. |
| Pictures | WIC for JPEG and PNG, `image-webp` for WebP, decoded on a worker thread to the size shown |
| Screen readers and UI tests | `accesskit` + `accesskit_windows` |
| Sign-in and tokens | WebView2 through `webview2-com` |
| Installer | Inno Setup 6 with LZMA2 (on this PC: `%LOCALAPPDATA%\Programs\Inno Setup 6`) |

### 4.3 Allowed libraries

Rust: `windows` and `windows-core` 0.101, `serde` (derive) + `serde_json` 1, `jni-sys` 0.4, `accesskit` 0.25, `accesskit_windows` 0.35, `webview2-com` 0.39, `image-webp` 0.2. Build: `embed-resource` 3, `roxmltree` (reads `strings.xml`). Tests: `tempfile` 3.
`accesskit_windows` and `webview2-com` use their own older copy of the `windows` crate: pass handles across as raw pointers, never as types.

Kotlin: only what `desktop/app/build.gradle.kts` already uses, **without** Compose, Coil, Haze, kmpalette, KCEF, commons-compress and the reorderable list. `material-color-utilities` stays (it is plain Java).

### 4.4 Layout

```
desktop/
  app/                 the app of today. Read-only.
  brain/               build.gradle.kts, proguard-rules.pro
    src/main/kotlin/   Brain.kt, Services.kt, Wire.kt, topics/, standin/
    src/test/kotlin/   bridge tests (the old logic tests are linked)
  rust/
    Cargo.toml         workspace
    README.md          how to build, run and test
    .gitignore         target/  shots/  *.log
    crates/
      yd-win/          Windows calls: clipboard, file dialogs, monitors, input method, WebView2
      yd-ui/           drawing, window, nodes, layout, controls, animation, colours, accessibility
      yd-bridge/       starts Java; the messages as Rust types; example "scenarios"
      yd-app/          the program: state, pages, panels, settings, texts
    fixtures/          made-up answers of the brain for tests and pictures
    tools/             check.ps1, compare.ps1, seed.py, measure.ps1
    installer/         YumaDesktop.iss (Phase 8)
```

`yd-app` uses all; `yd-ui` uses `yd-win`; `yd-bridge` uses neither.

```toml
[workspace.package]
version = "2.0.0"
edition = "2024"
license = "GPL-3.0-only"
publish = false

[profile.dev]
opt-level = 1
[profile.dev.package."*"]
opt-level = 2

[profile.release]
opt-level = 3
lto = "fat"
codegen-units = 1
panic = "abort"
strip = true
```

The program file is **`YumaRust.exe`** during the rebuild. Features of `yd-app`:
- `final-identity` (off): real names and data folder. Only the owner and Opus turn it on, after Gate B.
- `dev-tools` (off): keeps the test options of 5.3 in a release build, for measuring. Both together must not compile (`compile_error!`).

### 4.5 The bridge

Working code is in `docs/desktop/rust/bridge-example/`. Start from it.

Rust calls `Brain.start(options)` and `Brain.call(message)`. Kotlin calls `Brain.event(message)`. Nothing returns an answer directly.

| Direction | Message | Meaning |
|---|---|---|
| to Kotlin | `{"do":"next"}`, `{"do":"like","song":{…}}` | do something; the result shows up as a changed topic |
| to Kotlin | `{"watch":"album","sub":7,"id":"MPRE…"}` / `{"unwatch":7}` | tell me now and whenever this changes |
| to Kotlin | `{"ask":"cover","req":12,"url":"…","px":180}` | one question, one answer |
| to Rust | `{"sub":7,"v":{…}}` | the whole new value of a watched topic |
| to Rust | `{"re":12,"v":{…}}` or `{"re":12,"error":"NETWORK"}` | the answer |
| to Rust | `{"need":"signin","req":3,…}` | Kotlin needs something only Rust can do (WebView2). Rust answers with `{"do":"reply","req":3,…}` |

**The eight bridge rules**
1. **The UI thread never touches Java.** One Rust thread, "bridge", owns the JNI environment and takes messages from a queue. A Java clean-up can stop a JNI call for 50 ms or more; the window must not feel that.
2. **`event` only puts the bytes in a queue** and posts one Windows message (`WM_APP + 1`). One post at a time: an atomic flag, cleared **before** the queue is read.
3. **State goes one way.** A topic always sends its complete new value. Rust keeps the last one and never changes it itself. (Exceptions, listed in the guide: the volume while dragging, the seek bar while dragging, text being typed.)
4. **Topics are flows.** The brain collects the existing `StateFlow`, maps it to a `Wire` class, drops repeats and joins changes within 50 ms. No topic polls.
5. **The position is not sent all the time.** The brain sends place, time stamp, speed and playing or not, when one of them jumps and at most once a second. Rust works out the rest from its clock.
6. **No exception and no panic crosses the border.** Kotlin wraps every entry in `guarded`. Rust handlers look things up with `get`, not `[]`.
7. **Late answers are normal.** An answer for a closed page (unknown `sub` or `req`) is dropped silently.
8. **Nothing secret in a message or a log.** Cookies go only in the two WebView2 replies; those messages are never logged.

### 4.6 Code to copy from TaskIsland

From `D:\Rie\Claude\TaskIsland`, tag `v2.0.0`, with `git -C "D:\Rie\Claude\TaskIsland" show v2.0.0:rust/crates/...`. It is the owner's own code; put our header on it. Rename `ti_` to `yd_`, remove what is not used, copy the tests that still apply.

| TaskIsland file | Use for |
|---|---|
| `ti-ui/src/geometry.rs`, `anim.rs` | shapes and path strings, animation clock |
| `ti-ui/src/graphics.rs`, `text.rs` | canvas and text. Written for `ID2D1DCRenderTarget`; the same calls exist on `ID2D1DeviceContext` |
| `ti-ui/src/controls/{edit,textbox}.rs` | text editing, undo, input method |
| `ti-ui/src/popup/{place,menu,tip}.rs` | where a menu goes, menu keys, tooltips |
| `ti-ui/src/access.rs`, and the window parts that go with it | screen readers |
| `ti-ui/src/window.rs` | borrowing rules, message handling, scale changes. **Not** the see-through picture part (`UpdateLayeredWindow`) |
| `ti-win/src/{clipboard,ime,monitors,com}.rs`, file dialogs | the matching Windows parts |

Not to copy: its widget tree (`widget/*`). Yuma has about 60 screens and panels; keeping them in step with the brain by hand would be slow and full of faults. Section 4.7 replaces it.

### 4.7 User interface code

```rust
/// What a page returns. Plain data; no callbacks, no Windows objects.
pub struct Node { pub key: Option<Key>, pub kind: Kind, pub style: Style, pub on: Actions, pub access: Access, pub children: Vec<Node> }

pub enum Kind { Row, Column, Stack, Wrap, Text(TextSpec), Icon(IconId), Cover(CoverSpec), Scroll(ScrollSpec),
                List(ListSpec), Grid(GridSpec), Input(InputSpec), Slider(SliderSpec), Custom(CustomId) }

pub enum Length { Hug, Fill(f32), Fixed(f32) }        // like wrapContent, weight and size in Compose
pub struct Actions { pub click: Option<Action>, pub menu: Option<Action>, pub double: Option<Action>, pub drag: Option<DragSpec> }

/// One area of the window. `build` is called again only after `invalidate(area)`.
pub trait Area { fn build(&self, cx: &BuildCx) -> Node; }
```

- **Areas:** title strip, sidebar, page, now-playing bar, side panel (queue or lyrics), full player, pop-ups, notices. A change in one does not rebuild the others.
- **State that belongs to a node** (scroll place, hover, animation, caret) is kept by `key` between builds. In lists the key is the id of the song, not its row number.
- **`List` and `Grid` are given a count and a function for one row.** Only visible rows and one screen more are built.
- **Actions are values** of one enum in `yd-app`; one function handles them. That makes every click testable without a window.
- **Compose words:** `Modifier.weight` is `Fill`, `padding` and `spacedBy` are in `Style`, `LazyColumn` is `List`, `CompositionLocal` is a field of `BuildCx`, `remember` is state of the area.
- **Right to left** (Arabic, Egyptian Arabic, Hebrew, Urdu): start and end instead of left and right everywhere, mirrored once in layout.

---

## 5. Compatibility contract

### 5.1 Data

The same Kotlin code reads and writes the data, so nothing can drift. The database version stays **39** and no migration is added; settings keep their names; the owner can go back to 1.5.0 at any time. New files: only `cache/covers2/` (pictures) and `webview2/` (browser data, emptied after each sign-in). The old `cache/images/` and `kcef/` folders are left alone until the release (section 11).

### 5.2 Names

| Name | 1.5.0 and the final build | During the rebuild |
|---|---|---|
| Program file | `Yuma Desktop.exe` | `YumaRust.exe` |
| Data folder | `%APPDATA%\YumaDesktop` | `%LOCALAPPDATA%\YumaDesktop-RustDev`, or `--data` |
| Window title | `Yuma Desktop` | `Yuma Desktop (Rust)` |
| Window class | (Java's) | `Yuma.Main`, `Yuma.Popup`, `Yuma.Browser` |
| Release files | `YumaDesktop-<version>-windows-x64.exe` | none |

### 5.3 Test options (Debug build or `dev-tools`)

`--data <folder>`, `--fixtures <folder>` (made-up brain, no Java), `--shot <page>=<file.png>` (draws the page hidden with the real drawing code, then closes; may be repeated), `--size 1200x780`, `--scale 1.5`, `--theme dark|light|black`, `--language <code>`, `--play "<search>"` (silent), `--steps "wait:5;page:library;…"` (the steps of `SmokeData.kt`, same spelling), `--silent`, `--software` (WARP).

### 5.4 Allowed differences

Only these: exact letter smoothing; the shape of a spring animation in detail; the texts about the browser download in the sign-in section (nothing is downloaded any more); About lists the new libraries; the names in 5.2. Anything else goes under "Deviations" in `PROGRESS.md` with a reason.

---

## 6. What happens to each part of today's app

**Stays, linked into the brain without a change** (about 22,700 lines): `player`, `stream`, `youtube`, `data`, `library`, `online`, `download`, `lyrics`, `sync`, `spotify`, `playlistcopy`, `scrobble`, `sponsorblock`, `history`, `stats`, `news`, `notice`, `update`, `network`, `settings`, `media`, `account`, `potoken`, `platform`, `search/SearchController`, and all upstream modules.

**Rebuilt** (about 18,600 lines of Compose):

| Kotlin | Becomes | Phase |
|---|---|---|
| `di/AppModule.kt`, start and stop parts of `Main.kt` | `brain/Services.kt`, `Brain.kt` | 1 |
| `account/BrowserRuntime`, `SignInBrowser`, `potoken/BotGuardEngine` | stand-ins that ask Rust for WebView2 | 1, 7 |
| `download/SavedCovers`, `ui/images` | `brain/Covers.kt`, `yd-ui::pictures` | 1, 2 |
| `ui/theme`, `ui/yds`, `ui/language` | `yd-ui::{theme,glass,controls}`, `yd-app::texts` | 2, 3 |
| `ui/shell`, `platform/WindowsWindowFrame` | `yd-app::shell`, `yd-ui::window` | 2 |
| `ui/items`, `search/ResultRow`, `ui/home`, `search/SearchScreen`, `ui/online`, `ui/library`, `ui/history`, `ui/stats`, `ui/news` | `yd-app::pages` | 4 |
| `ui/queue`, `ui/lyrics`, `ui/player`, `lyrics/KaraokeStrip` | `yd-app::player` | 5 |
| `ui/settings`, `ui/setup`, `ui/update` | `yd-app::settings` | 6 |
| `platform/QuickStart` and the quick-start file | gone | |

---

## 7. Traps

### 7.1 Java inside a Rust program

1. **Java's own strings are not UTF-8.** `NewStringUTF` breaks emoji. Only byte arrays cross the border.
2. **`-Xrs` is needed**, or Java handles Ctrl+C, sign-out and shutdown of Windows itself.
3. **Java can only be started once** in a process and not ended cleanly. Ending the program: send `stop`, wait for `stopped` (at most 3 s), then `ExitProcess`.
4. **A crash in Rust writes Java's report** (`hs_err_pid*.log`) into the current folder. Set `-XX:ErrorFile=<logs folder>/crash-%p.log`.
5. **`jvm.dll` needs files one folder up.** `SetDllDirectoryW` before loading, as in the example. Paths with Chinese or accented letters must work: test one.
6. **The class path is an option text in the PC's own code page.** A folder name outside it fails. Ship one jar, use a relative path with the working folder set before Java starts, and test an install folder called `Ünï 日本`.
7. **ProGuard removes what is only found by name.** The keep rules of `desktop/app/proguard-rules.pro` list what broke before. `Brain` and its three methods must be kept.
8. **Java's default language.** `InAppLanguage` in `ui/language/AppLanguage.kt` sets `Locale.setDefault`. Sorting and number texts depend on it, so the brain must do it when the language changes. `AppLanguages.system` must be read before.
9. **Two builds of the same files.** A stand-in must behave like the original, or the logic changes quietly.

### 7.2 Drawing with the graphics chip

1. **The device can disappear** (driver update, sleep, Win+Ctrl+Shift+B, which this owner uses). `DXGI_ERROR_DEVICE_REMOVED` or `D2DERR_RECREATE_TARGET`: throw away device, pictures, brushes and effects, make all again, draw. Direct3D 11 has no call to cause this, so the test calls our own "device lost" function.
2. **The owner's screen runs at 300 Hz.** `Present(1)` would draw 300 frames a second and cost half a core. Use the present interval `ceil(refresh / 120)`.
3. **A seek bar that moves is a frame.** Redraw it only when it would move by a whole pixel, and draw only the bar's area (`Present1` with a dirty rectangle, or `PushAxisAlignedClip`; the other buffer needs the same area too).
4. **Blur is the expensive part.** Blur only the strip behind the glass, at half size, and keep the result while nothing behind it changes.
5. **Nothing is drawn while minimised or fully covered** (`DXGI_STATUS_OCCLUDED`). Wake up with `Present(DXGI_PRESENT_TEST)` once a second at most.
6. **`DXGI_SCALING_NONE` and resizing:** resize the buffers inside `WM_SIZE` and draw at once, or the edges flicker black.
7. **`ResizeBuffers` fails while a bitmap of the old buffer is alive.** `SetTarget(None)` and drop it first.
8. **Pictures belong to the device,** decoded bytes do not. Do not keep both.
9. **Text layouts are expensive to make, cheap to draw.** Keep them per node, limited in number.

### 7.3 A window without a title bar

1. `WM_NCCALCSIZE` returns 0, but a **maximised** window is larger than the screen: take the frame thickness off, or the edges are cut. `platform/WindowsWindowFrame.kt` has the working numbers and the reasons.
2. `WM_NCHITTEST` decides moving, resizing and snapping. The buttons are ours (three round ones, right side).
3. A hidden taskbar needs one free pixel at its edge.
4. Smallest size 900 × 600, start size 1200 × 780, both in DIP.

### 7.4 Mistakes that happened in the two earlier rebuilds

1. **Lost messages while a menu or dialog was open.** Our menus and dialogs are drawn inside the window and do **not** run their own message loop.
2. **Borrow while Windows calls back.** End every borrow of window state before a call that can send messages (`SetWindowPos`, `ShowWindow`, `DestroyWindow`, focus, clipboard, accessibility).
3. **A late "close" of an old pop-up closed the new one.** Give each pop-up a number and check it.
4. **An animation that froze** until something else moved, because a new movement did not wake the clock.
5. **After a menu closed, all keys were swallowed.** Focus must go back.
6. **Animation too slow**, because it counted frames. Use the clock.
7. **Screen readers were not told** about changes made by a key press.
8. **Test pictures differed from the app** because they used other code. `--shot` uses the real drawing code.
9. **A feature was built but never connected** in the real window (it happened in 1.1.0 with downloads). Every phase ends with a check in the real program, not only in tests.
10. **Memory was measured too late.** It is measured at Gate A, at Midway and at Gate B.

---

## 8. Main numbers

They are in the Kotlin files; read them there: `ui/yds/Tokens.kt` (sizes, blur 24, corners), `ui/yds/Glass.kt` (tints and edges), `ui/theme/{ColorScheme,YumaColors,Type}.kt`, `ui/shell/{AppShell,WindowCosts}.kt` (collapse below 1000 px). Animation: press 0.96 with a spring (damping 0.6), size changes damping 0.8, both off with "Disable animations".

Picture memory: at most 48 MB, covers decoded to the pixels shown. 30 s after minimising: keep only the current cover.

---

## 9. Parity list (fill in at R8.7)

Status per line: `script`, `test`, `picture`, `needs-owner-check` or `missing`.

**Playing:** search and play · pause, next, previous, seek, volume · shuffle, repeat · queue (reorder, remove, play next) · never-ending play · crossfade · speed · sleep timer · volume levelling, skip silence · SponsorBlock · auto-skip on error · disliked songs skipped · media keys and overlay · queue restored at start
**Pages:** Home with chips, quick picks (all modes), shelves · search (suggestions, tabs, history) · album, artist, artist items, playlist (YouTube, own, Spotify) · Explore, charts, new releases, moods · library (every tab, sort, filter, tags, speed dial, pins) · liked, disliked, blocked artists · downloads · history · stats · Year in Music · news
**Lyrics:** synced, plain, word by word · click to seek · translation · Latin letters · karaoke strip · full player
**Accounts:** sign in, several accounts, sign out, paste cookie · Spotify · sync and write back · Last.fm, ListenBrainz · playlist copy · tokens
**Settings:** every row on every page, live · first run · proxy, DNS · storage · update check · About with credits and licence
**Window:** move, snap, maximise, resize, minimise · 100, 125, 150, 200 % scale · second screen · light, dark, black, colour from cover · glass and flat · no graphics chip · display reset · sleep and wake · sign-out of Windows saves the queue
**Quality:** all shortcuts · keyboard only · Narrator reads names · Chinese typing · right-to-left languages · targets of section 1 · data of 1.5.0 opens, and 1.5.0 opens it again

---

## 10. If it does not work out

| Finding | Then |
|---|---|
| Gate A: playing with Home on screen needs more than **220 MB**, or scrolling is not smooth | Stop. Opus looks for the cause. The owner decides whether to go on. |
| Google refuses WebView2 (R2.9) | Keep the "paste cookie" way in the app, and keep Chromium as a download only for sign-in. Everything else goes on. |
| The small libmpv does not build in three attempts (R8.4) | Keep today's libmpv. Installed size about 200 MB instead of 110. |
| The whole rebuild is stopped | 1.5.x is untouched. The leaner Java options, the small libmpv and WebView2 can still be moved into it. |

While the rebuild runs, **new features on `main` that change the window must be made twice**. Fixes in the logic arrive by themselves: `git merge main` into the branch at the start of each phase.

---

## 11. After Gate B (not for Sonnet)

The owner and Opus review the branch and do the owner checks. If approved: turn on `final-identity`; the installer removes the old version (Windows Installer upgrade code `faad6dc3-11c0-4ab1-a281-48638413d240`) and never touches the data folder; try the update from 1.5.0 on a copy of the data; move the release workflow to the new build; the old `kcef` and `cache/images` folders are deleted after the owner agrees (about 430 MB); merge into `main`; release as 2.0.0. Until then 1.5.x is the product.

---

## 12. Texts to paste

In Claude Code, open a new session in `D:\Rie\Claude\Yuma Desktop`, choose **Sonnet 5.6** and the **effort shown in the session table** of `RUST-BUILD.md`. Use a new session for each row. The same text works every time:

> Continue the Rust rebuild of Yuma Desktop on the branch `rust-rebuild`. Read `CLAUDE.md`, `docs/desktop/rust/PROGRESS.md` and `docs/desktop/PLAN-RUST-REBUILD.md` sections 1 to 5 and 7. For this work the plan's section 2 replaces "work on main", the ticking in TASKS.md and the Compose tech stack of CLAUDE.md. Then do the next unfinished session from the table in `docs/desktop/RUST-BUILD.md`, step by step, reading only the steps of that session. Commit and push the branch after every step. Never touch `main`. Stop at the end of the session. Then tell me in plain words what works, what you tested, what failed or was assumed, and what you did not test.

**Review with Claude Opus 5.6 (at Gate A, the Midway check and Gate B):**

> Review the branch `rust-rebuild` of `D:\Rie\Claude\Yuma Desktop` against `docs/desktop/PLAN-RUST-REBUILD.md` and `docs/desktop/RUST-BUILD.md`. Read `docs/desktop/rust/PROGRESS.md` and the newest report in `docs/desktop/rust/`. Check: nothing outside the allowed folders changed; the eight bridge rules (section 4.5); every stand-in against the file it replaces; rules written twice; each trap in section 7; the pictures side by side; the measurements, measured again. Look for bugs the checks miss. Fix what you find on the branch, then list what I must check myself.
