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

**Done 2026-12-30 (Claude Sonnet 5.6, one commit each or in groups):** N1 to N6, and of N7 the chip rows (Stats, Explore, Settings) and the thick slider. Left as they are: the few pixels on the Stats cards and on the language row, and "24 dp" in Arabic (not checked against a 1.5.0 picture).

### Go or no-go

**Go for session 17 when F1 to F12 are done and the owner has run the program once by hand.** Nobody has yet clicked anything in it, and no online page has been loaded from the real YouTube. The rest of this review follows; phase 5 need not wait for it, phase 7 must.

## Opus review, part 2 (2026-12-30, on `b3795e50`)

Everything built in sessions 10 to 20 and "16b" (`38a52182..b3795e50`), against the plan, `RUST-BUILD.md` and the Kotlin files of 1.5.0. Hidden windows only, no sound, no sign-in, no search and no song asked of YouTube (each measuring run did load Home, as the program does when it opens).

### Processor use

**The rise to 6.42 % of a core was not real.** That run held each state for 30 s, starting right after the program had opened, while Java was still warming up. The same, unchanged program (`b3795e50`) measured with longer holds gave 2.8 to 3.0 %.

Method, the same before and after: release build with `dev-tools`, `measure.ps1 -Files -Hold 60`, 5,000 made-up songs, 30 silent Opus files of 4 minutes, hidden window; play, go to Home, wait 20 s, then hold each state 60 s and count the processor time of the whole process.

| Share of one core (memory: working set) | Target | 28 Dec (30 s holds) | Before (`b3795e50`) | After |
|---|---|---|---|---|
| Playing, only the bar (3 holds) | 2.5 % | 6.42 % | 2.88 / 3.01 / 2.77 % | 2.58 / 2.58 / 2.11 % |
| Playing, full player with line lyrics | 2.5 % | 3.24 % | 2.38 % | 2.33 % |
| Playing, full player with word-timed lyrics | 2.5 % | never measured | | 2.11 % (2.3 pictures a second) |
| Playing, minimised | 1.5 % | 2.31 % | 1.43 % | 1.53 / 2.14 % (two runs) |
| Memory while playing | 170 MB | 134 MB | 145 to 148 MB | 146 to 151 MB |

**Read this with care:** the same state differs by about half a percent from one hold to the next, so "before" and "after" are the same within the noise, and no fix here aimed at the processor. Playing is at the target, not safely under it; minimised is at or a little over it. "After" was measured on `d22de71e`; the commit after it changes no behaviour. **Not measured again:** memory at the start, memory after 15 skips, paused, and the time until the window shows.

Word-timed lyrics: 60 made-up lines of 8 words, two words a second. Word times are read from TTML lyrics only; `measure.ps1 -Files -Words` (new) makes them. `state` in the log now says how many lines have timed words.

Where the time goes while playing: about 1.6 % of a core is the sound itself (libmpv's threads), 0.3 to 0.8 % the window's thread (one frame a second, for the clock), the rest Java. No timer, watched topic or redraw was found that runs without need: minimised draws no frame at all.

### Found and fixed

New: tests of the whole program on a hidden window (`yd-app/src/flow_tests.rs`). The first nine were run on the old code: 0 of 9 passed. The tests for 11 and 12 were run with the old behaviour put back: both failed. The tests for 8, 9, 10, 13 and 14 were written with the fix and were **not** run against the old code. "Looks" was seen in the pictures and has no test.

1. **The keyboard stayed locked** after one dialog had replaced another, or a menu a menu: nothing outside could be reached by keyboard.
2. **Escape** closed the playlist copy and the Last.fm sign-in without ending them in the brain.
3. **Late answers**: a page that learned its title was loaded a second time; a list asked for on one page could open its question over the next.
4. **A failed sign-in** was only said the first time.
5. **Lyrics**: turning the wheel did not stop the following; following again jumped where 1.5.0 glides.
6. **Paste and copy from the menu of a text box** changed the box on screen but not what the program knew: a cookie or name pasted with the mouse was not saved.
7. **The proxy** was saved as 8 or 9 messages, and the brain built its connection anew for each; now it is one (`set_all`).
8. **"Signed in with a pasted cookie"** was shown for everyone. The brain now says how each account signed in (YouTube Music and Spotify).
9. **Menus of cards** (albums, artists, playlists, on Home, Search, Library and pinned) lacked most choices of `Menus.kt`: play, play next, add to queue, add to playlist, download, copy link, edit, and more. All there now, in the same order. Rows of a Spotify playlist and pinned playlists had no menu.
10. **Full player**: artist and album were not links to the library pages for songs that are only on this PC.
11. **A menu longer than the window** (languages, countries) lit the wrong row under the mouse, and the arrow keys moved to rows that could not be seen.
12. **A screen reader's "press"** clicked at a place on screen, so it could press whatever lay on top. It now presses the control itself. "Set value" was offered but did nothing; it is no longer offered.
13. **Every row of a song list carried its own copy of the whole list** (speed): a playlist of 1,000 songs was copied for every row that came into view. The rows now share it.
14. **Arabic**: the three window buttons lay on the app's name and, in the full player, by its close button. They now go to the other side, as in 1.5.0 (looks, and a test).
15. Outlined buttons were pink with a bright edge (grey in 1.5.0); the names under About were filled pills; the welcome text of the first run was not centred; the sidebar drew a letter instead of the app's icon (looks).

### Checked and found in order

- **Secrets**: cookie, proxy password, Last.fm keys and ListenBrainz token are dots in their boxes, keep no undo list, reach a screen reader only as dots, are emptied on sending, closing and leaving, and are in no log (a message that cannot be read is logged by kind of error only).
- **Links**: only `https`, checked in one place (`yd_win::shell::open_https`), also those in news.
- **Compared with their Kotlin files**: now-playing bar, speed and sleep menus, queue, lyrics, karaoke strip, every settings page, setup, About with all credits and the "unofficial" sentence, stats, history, news, home. No text of 1.5.0 is missing except those of the browser download (R7).
- **`backdrop.rs`**: one blur per cover, dropped with the graphics device; memory does not grow.
- **Pictures**: 67 of 68 pairs made again and looked at. `account-download-question` has no new picture: it shows the browser download, which 2.0 does not have.

Word-by-word lighting in the lyrics panel is kept: the build plan asks for it (R5.4), although 1.5.0 lights whole lines there.

### Fix list ("session 20b")

None of these stops session 21. One commit each, with a test where it can be tested.

| # | What | Where |
|---|---|---|
| N1 | Online playlists, albums and Spotify playlists build **every** row at once; with thousands of songs that is slow and takes memory. Make them a `Node::list` with the header as its first row, as the library lists are | `pages/playlists.rs`, `pages/online.rs`, `pages/explore.rs` |
| N2 | The queue list copies the queue and the marks at every rebuild; share them (`Rc`) like `Songs` in `shell.rs` | `player/queue.rs` |
| N3 | Cards of the Library's Albums tab: "View artist" and "Block" are missing (the list does not carry the artists), "Save" is offered also for albums without an entry of their own, and "Copy link" gives a `/browse/` address instead of the album's playlist | `LibraryTopics.kt`, `pages/menus.rs` |
| N4 | The width of a menu is guessed at 7.8 px a letter: too narrow for Chinese and Japanese. Measure the text | `yd-ui/src/popup.rs::estimated_size` |
| N5 | The dark area behind a dialog is called "Close" in English for screen readers, in every language | `yd-ui/src/popup.rs` |
| N6 | The explicit badge needs a name in the app's language for screen readers (`desktop_explicit`) | `pages/items.rs` |
| N7 | Looks: rows of chips and headings stand a few pixels closer together than in 1.5.0 (Stats, Explore, Settings); the slider in Settings is thin, in 1.5.0 it is Material's thick one; "24 dp" is written the other way round in Arabic | `settings/rows.rs`, `controls.rs`, pages |

### Still open from before

A nested event in the WebView (R7.1), a Java that does not start closes the program without a word (R7.5), the queue at a Windows sign-out (R7.4), `Need` answered with nothing, and "Sign in" with the browser does nothing yet (R7.1).

**Not checked:** a real sign-in, a real proxy, real Last.fm, ListenBrainz or Spotify, streaming from YouTube, sound, a real mouse, keyboard or screen reader on a visible window.

### Go or no-go

**Go for session 21.** `check.ps1`: ALL GREEN (Rust tests: 304, Kotlin tests: 462), 2026-12-30 on `3ce0eed5`. The faults that would have hurt a sign-in (failures said only once, a pasted cookie lost, the wrong "signed in with" text, the locked keyboard) are fixed, and the way of the secrets is clean. The fix list can be done before or after. The owner should first use the program by hand once: nobody has.
