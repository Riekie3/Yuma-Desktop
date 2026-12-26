# Midway check: all controls and every main page

Written 2026-12-27 after session 16 (Phase 3: R3.1–R3.5 and Phase 4: R4.1–R4.12). Branch `rust-rebuild`. Nothing is released, `main` is untouched.

## What works

Every reusable control and every main page of the app now runs in the Rust window (`YumaRust.exe`) backed by the Kotlin brain:

- **Phase 3 controls and accessibility (R3.1–R3.5):** single- and multi-line text boxes (cursor, selection, clipboard, undo/redo, RTL, password masking, IME only when focused, `input_revision` ownership), virtualized lists and grids (variable row heights, sticky headers, horizontal lists, drag-to-reorder), full Yuma control set (buttons, icon buttons, filter chips, switches, checkboxes, radios, tabs, sliders, progress, marquee, shimmer, embedded mascots), in-window overlays (context menus with submenus and edge flipping, modal dialogs with focus traps, tooltips, notices with undo), and lazy Windows UI Automation via AccessKit (`names.ps1`: `ALL UIA NAMES OK`, 100 shell UIA nodes, 0 unnamed clickable controls).
- **Phase 4 pages (R4.1–R4.12):**
  - **Home** (mood chips + refresh, Quick Picks in Hero/Roll, Card, and List modes, Speed Dial, Keep Listening, Account Playlists, Forgotten Favorites, `Similar to` and feed shelves, infinite scroll, next-screen cover prefetch).
  - **Search** (`Ctrl+K`, history, deduplicated live suggestions, 4 filter tabs, paginated results, clear/Escape).
  - **Online detail & discovery:** Album, Artist (expandable bio, library + discography shelves), Artist items, YouTube Online Playlist, Spotify Playlist, Own/Library Playlist (pin, rename, delete/unsave, tag chips, drag-to-reorder), Explore, New Releases, Charts, Browse.
  - **Library & local pages:** Library tabs (`Songs`, `Albums`, `Artists`, `Playlists`, `Downloaded`) with saved sort/filter/list-grid preferences, Local Album & Artist, Auto Playlists (`Liked`, `My top` with 5 period chips, `Downloaded`), Disliked songs, Playlists source filter + tag filter chips + `Manage Tags` dialog + Sidebar pin menu, Downloads (live queue + progress + retry/pause/resume/remove + downloaded list in one virtualized list), Listening History (grouped by localized day + remove/clear), Listening Stats (charts, 12h/24h clock, ranked lists) & Year in Music (5 gradient recap cards), and Developer News (list, client-side search, unread Sidebar dot, safe plain-text Markdown reader with `https://`-only links and pictures).
- **Full release walkthrough:** ran the release build with `seed.py`'s 5,000 songs (40 playlists, 2 years of plays) on a hidden desktop through all 20 pages/tabs (`Home`, `Search`, `Explore`, `Library` Songs/Albums/Artists/Playlists/Downloaded, `LibraryAlbum`, `LibraryArtist`, `Playlist`, `AutoPlaylist` Liked/Top/Disliked, `DownloadedSongs`, `History`, `Stats`, `YearInMusic`, `News`, `Back`, `close`): window shown in **295 ms**, brain ready in **1.43 s**, 556 liked songs shown in **24 ms**, 91 total frames across 22 s of navigation, `stopped` in **21 ms**, exit code `0`.

**All checks ran on a hidden desktop, silent.** Nobody has yet clicked, typed, dragged, listened to audio, or seen the window on a real screen.

## Numbers next to the plan's section 1

Release build with `dev-tools`, 5,000 made-up songs (`seed.py`), one search (`"Kevin MacLeod"`), `tools/measure.ps1`, 60 s per state, hidden desktop. "1.5.0" is the baseline in `PERFORMANCE.md`.

| Measure | 1.5.0 | Target | Gate A (Home empty) | Midway, streamed (Home live) | Midway, `-Files` (Home live, F11) | Status |
|---|---|---|---|---|---|---|
| Window visible (median of 5) | 1.71 s | ≤ 0.7 s | 0.30 s | **0.34 s** (0.31–0.42 s) | **0.28 s** (0.28–0.30 s) | **met** |
| Memory, start page | 252 MB | ≤ 130 MB | 90–91 MB | **127 MB** (194 MB private) | **127 MB** (197 MB private) | **met** (real Home feed + covers) |
| Memory, library list | — | — | 105–120 MB | **128 MB** (195 MB private) | **130 MB** (199 MB private) | +3 MB over Home |
| Processor, start page / library (idle, one core) | — | — | — | **0.22 % / 0.14 %** (0.0 fps) | **0.27 % / 0.27 %** (0.0 fps) | quiet when still |
| Memory, playing, visible | 364 MB | ≤ 170 MB | 184 MB (streamed) / 159 MB (files) | *`bot_check`* | **145 MB** (225 MB private) | **met** (files; Home filled) |
| Memory, paused | — | — | 182 MB (streamed) / 159 MB (files) | *`bot_check`* | **144 MB** (225 MB private) | 0.30 % core / 0.019 % PC (0.0 fps) |
| Memory after 15 skips | 397 MB | ≤ 190 MB | 239 MB (streamed) / 160 MB (files) | *`bot_check`* | **149 MB** (230 MB private) | **met** (+4 MB over playing) |
| Processor, playing / after skips / minimised (one core) | 3–7 % / — / 2.6 % | ≤ 2.5 % / — / ≤ 1.5 % | 3.2–3.4 % / — / 2.6–3.1 % | *`bot_check`* | **1.70 % / 1.15 % / 0.96 %** (1.0 / 1.0 / 0.0 fps) | **met** (silent Ogg Opus files; see note below) |

**How the two Midway runs differ:**
- **Streamed run (session 16):** the single search returned 20 results (`139632 playing 20 results`), began loading (`139685 status loading`), and YouTube refused playback (`148843 problem bot_check`). Per project rules, YouTube was not retried and post-`bot_check` idle readings were not reported as playback.
- **`-Files` run (session 16b, F11):** `tools/measure.ps1 -Files` (`seed.py --files`) created 30 local 4-minute 48 kHz stereo silent Ogg Opus files in `<data>\downloads\` with `dateDownload`, `format`, and `lyrics` rows, kept live YouTube Home loaded with real covers, played from `page:downloaded` -> `press:page:Play`, returned to filled `Home`, and verified every step in `window.log` (`status playing`, `press:bar:Pause` -> `status paused` holding `70177/240006 ms`, `press:bar:Play` -> `status playing`, `seekto:0.5` -> `122242/240006 ms`, `press:bar:Like` -> `liked true`, 15 × `press:bar:Next` each `loading` -> `playing` ending on track 16, `minimised` at `0.0 fps`, `stopped` in `29 ms`). Note that silent Ogg Opus files are cheaper for libmpv to decode than complex music and perform no streaming or online lyrics look-ups, so streamed CPU will be higher than 0.96–1.70 %.

### Scroll and parsing speed (Phase 3 & Phase 4)

| Benchmark | Conditions | Result | Target / comparison |
|---|---|---|---|
| 20,000-row virtualized list (re-measured 2026-12-27, F12) | release, hardware draw, 8,989 scroll + 9,000 jump frames | scroll median **0.41 ms**, p99 **0.65 ms** (worst 1.98 ms); far jump median **1.11 ms**, p99 **2.77 ms**; private memory flat **91.4–92.6 MB** over 6 rounds (session 9 was 0.51 / 0.77 / 2.90 ms) | target ≤ 3 ms (met) |
| Home first scroll (R4.2) | 20 frames, WARP software, real covers | median **2.66 ms**, max 73.72 ms (frame 0 upload) | next-screen prefetch verified |
| Library 5,000 songs / 500-album grid (R4.7) | 20 frames, WARP software, real covers | median **4.78 ms** / **4.67 ms** (max 12.40 / 9.90 ms) | 5,000 songs JSON parsed off-thread in single pass |
| Downloads scroll while downloading (R4.9) | 30 frames, 1,000 tracks, real covers, WARP, live `%` tick every frame | median **1.96 ms**, p95 **3.20 ms**, max **9.33 ms**, **0/30 frames > 17.5 ms** | Compose stuttered on 20 % of frames |

### Automated checks

- `desktop\rust\tools\check.ps1`: **`ALL GREEN (Rust tests: 276, Kotlin tests: 454)`** (after session 16b F1–F12; was 266 / 450 at session 16)
- `desktop\rust\tools\names.ps1`: **`ALL UIA NAMES OK`** (gallery: 41 UIA nodes / 25 expected; shell: 100 UIA nodes / 20 expected; Library UIA Invoke: 47 UIA nodes; 0 unnamed clickable controls)

## Gate A open findings: status at Midway

| # | Finding | Status |
|---|---|---|
| 1 | Fresh monotonic `sub` per page open (never reuse for another topic/args) | **Closed** (`App::fresh_sub` + normalized `page_sub`, R4.4 & R4.7) |
| 2 | 5,000 songs parsed as JSON twice on the window's thread | **Closed** (`Inbox::push` parses off-thread; single-pass typed `parse_songs_topic`, R4.7) |
| 3 | `glass.rs` never dropped blur strips of panels that left the tree | **Closed** (`Glass::retain` + `glass_on_screen`, R3.4) |
| 4 | `webview.rs` can lose a nested event raised during handling | Open (planned for R7.1) |
| 5 | Java startup failure / Windows sign-out queue save | Open (planned for R7.4, R7.5) |
| 6 | Dropped `PostMessageW` wake-up if Windows message queue is full | Open (`inbox.rs`, small future hardening) |
| 7 | Seek bar can flick back briefly after a click | Open (planned for R5.1) |
| 8 | Next songs' lyrics fetched from up to 8 services on song start | Open (planned for R8.3) |

## Pictures (old left, new right)

All 27 Phase 3 & Phase 4 side-by-side comparison pictures in `desktop/rust/shots/` were generated via `compare.ps1`, opened, and visually inspected (plus standalone renders for pages without Compose reference shots: Search, Downloads, History, Manage Tags, Artist items, Own playlist, Browse). Six representative side-by-side shots:

![Home](midway/home-fake.png)
![Album](midway/album-fake.png)
![Library albums grid](midway/library-albums-grid.png)
![Library playlists](midway/library-playlists.png)
![Stats](midway/stats-top.png)
![News article](midway/news-article-fake.png)

### Visual differences noted across Phase 4 comparisons

- **Minor intentional / structural differences:** Rust shows the 3 window control dots at top-right and always shows the player bar buttons; outlined filter-chip borders are slightly brighter than Compose's `outlineVariant`; thin scrollbars are shown on scrollable pages; Year in Music `Intro` and `Top track` cards use horizontal gradients rather than 45-degree diagonal gradients; Search uses outlined `Kind::Input` rather than Compose's filled pill.
- **Fixture differences:** several `fixtures/*.json` files use different sample titles or song counts than Compose's UI test fixtures (e.g. `Quiet Harbour` / `Evening` / `charts.json` 2 rows vs 3), and `Download all` appears on album/playlist/top pages when downloads are enabled.
- **Known small gaps (also in `REVIEW-NOTES.md`):** `news-list-fake` formats `1700000000` in UTC (`14 Nov 2023`) rather than local timezone (`15 Nov 2023` on UTC+8); `HistoryRow` omits time-of-day because `LibraryWire.kt::PlayRow` only sends `event`, `day`, and `song`; Stats `Weeks`/`Months` span chips use English 3-letter month names; `PlaylistCard` lacks `browseId`, so synced editable YouTube playlists group under `On this PC`.

## What was hard

- **Sideways scroll layout quirk:** direct children of `Node::scroll(...).sideways()` stack vertically unless wrapped in an inner `Node::row(...)` (caught visually on `stats-top.png` and fixed immediately).
- **Inline Markdown link underlines:** a column underline with `fill_width()` forced inline links inside `Node::wrap` to wrap onto a full-width new line (caught visually on `news-article-fake.png` and fixed properly by adding native DirectWrite `TextSpec::underline()` in `yd-ui`).
- **Exact Kotlin preference & wire names:** matching `PreferenceKeys.kt` (`chipSortType`, `desktopPlaylistSource`, `desktopTopPeriod`) and `SpotifyWeb.kt` (`spotify:liked`) carefully against the Kotlin source prevented silent state mismatches.

## What is risky

1. **Start-page memory is close to the ceiling:** live Home with real covers is **127 MB** working set against the **≤ 130 MB** target (only 3 MB headroom before Phase 5–6). Phase 8 (`R8.1`–`R8.4`: small jar, Java flags, quiet, small libmpv) will matter for comfortable margin.
2. **Streamed playback was not re-measured at Midway** because YouTube returned `bot_check`. A clean `-Files` switch for `measure.ps1` (noted in `PROGRESS.md` Ideas) or a run from a signed-in / non-blocked session is needed to re-verify playback memory and CPU.
3. **`measure.ps1` step targeting changed now that Home is populated:** in the automated script, `press:Play` on Home clicked Home's Quick Picks `Play` button instead of the player bar's `Play` button.
4. **Still untried by a human on a real screen:** mouse wheel/touchpad feel, drag-to-reorder on own playlists, right-click menus and dialogs, Chinese IME typing in Search/News/dialogs, live browser link opening from News, and sound playback.

## What the owner must try

1. Launch the real program on screen (with sound, quiet at first) and browse every page built so far:

```powershell
cargo run --release --manifest-path "D:\Rie\Claude\Yuma Desktop\desktop\rust\Cargo.toml" -p yd-app --features dev-tools
```

2. **Home, Search & discovery:** scroll Home, try mood chips and Quick Picks `Roll`, press `Ctrl+K` to focus Search, type English and Chinese (IME) into the search box, open an Album, Artist, Online Playlist, Explore, New Releases, and Charts.
3. **Library, Playlists & Downloads:** switch across all 5 Library tabs, change sort/filter/list-grid views, create a playlist, drag rows to reorder an own playlist, open `Manage Tags`, right-click songs/cards/sidebar pins, check Downloads.
4. **History, Stats & News:** open History, Stats (hover over hour/day bars for tooltips), Year in Music, and News (search announcements, open an article, click an `https://` link).
5. **Screen reader / keyboard (optional):** try Tab/Escape across dialogs and menus, and Narrator if desired.
6. **Playback measurement (optional, when ready):** say yes to a visible `-Visible` measurement run or try with signed-in playback after Gate B / R7.1.

## Then

Stop here for the **Opus Midway review** and **owner check**. Do not start session 17 (Phase 5: player bar, menus, queue, lyrics, karaoke strip, full player) until the review is done or the owner asks to continue.

## Opus review, part 1 (2026-12-27, on `3e8e5491`)

**A first look, not the whole review.** The reviewer's usage limit was nearly used up. Done: full check again (`ALL GREEN`, 266 Rust, 450 Kotlin), changed and removed tests, allowed folders, `main`, a search for skipped tests, placeholders and logging, page watching in `app.rs`, two of the six pictures (`home-fake`, `library-playlists`), `REVIEW-NOTES.md`. **Not done:** reading the 18,000 new lines, comparing pages with their Kotlin files, the other pictures, measuring again.

**So far: good.** No test removed or weakened, only allowed folders, `main` untouched, no text of messages logged, a new `sub` for every page. Honest notes.

**But:** differences from 1.5.0 stand under "Unsure" while their steps are `done`. The rule is: what 1.5.0 does, the new program does. The wire messages are not frozen: `desktop/brain` may be changed (add the field to `Wire*.kt`, the example, the Rust type, the fixture).

### Fix list ("session 16b"), before session 17

One commit each, with a test that fails before the fix.

| # | What | Where |
|---|---|---|
| F1 | A synced YouTube playlist that can be edited stands under "On this PC". Send `browseId` with the playlist card, sort by it, show "YouTube Music" under its name | `LibraryWire.kt`, `pages/library.rs` |
| F2 | History rows have no time of day. Send it as text from the brain, in the app's language | `LibraryWire.kt::PlayRow`, `pages/history.rs` |
| F3 | Album and artist menus always say "Add to library" / "Subscribe", also when already saved. Send the saved state | wire of the cards, `pages/menus.rs` |
| F4 | Month names in Stats are always English. Take them from the brain or Windows, in the app's language, for all 30 languages | `pages/stats.rs::span_name` |
| F5 | News dates are in UTC, so a day off for the owner (UTC+8). Local time zone, date in the app's language | `pages/news.rs::format_news_date` |
| F6 | "Edit playlist" on an online playlist saves it but does not open the saved copy | `pages/playlists.rs`, a reply to `page_save` |
| F7 | Menus opened with the keyboard appear at the last mouse position. Anchor them to the focused row or button | `app.rs`, `Act::OpenMenu`, `Act::OpenSortMenu` |
| F8 | The left arrow of a shelf stays bright at the start (grey in 1.5.0) | `pages/items.rs::shelf_header_row` |
| F9 | Library: rows of chips stand about 20 px closer together than in 1.5.0, chip edges are much brighter, small covers have an edge 1.5.0 does not have | `pages/library.rs`, `controls.rs` |
| F10 | Submenus open only with a click; look at `Menus.kt` and do the same as 1.5.0 | `app.rs`, `popup.rs` |
| F11 | Playing was not measured. YouTube is not needed: add `-Files` to `measure.ps1` (see "Ideas for later" in `PROGRESS.md`), press the **bar's** play button, measure playing, 15 skips, minimised, paused with Home filled | `tools/measure.ps1` |
| F12 | The 20,000-row numbers in this report are those of session 9, not measured again. Measure or mark them so | this file |

### Go or no-go

**Go for session 17 when F1 to F12 are done and the owner has run the program once by hand.** Nobody has yet clicked anything in it, and no online page has been loaded from the real YouTube. The rest of this review follows; phase 5 need not wait for it, phase 7 must.
