# Rust rebuild: review notes

Started at commit `38a52182`.

### R3.3 Buttons and friends (commit af8f0ba4)
- Done when:
  - Gallery looked at next to `YdsGallery`: ran `compare.ps1 -Only yds-gallery-dark,yds-gallery-light,yds-gallery-lightweight` and opened all three side-by-side PNGs plus `--shot gallery=shots\gallery-controls.png`. Layout, typography, colours, pill chips, active/inactive list items, grid items, glass cards (~6 px tighter vertically than Compose), settings group & switch, marquee (faded clip when animated, ellipsis in lightweight), sine wave, blurred vs flat glass, 7 cover swatches + 6-stop gradient bar with play icon shadow, shimmer vertical fade + placeholders, 5 WebP mascots, and empty state + filled button all match `YdsGallery` closely. All extra controls (4 button kinds, 4 icon button kinds, tabs, checkboxes, radio rows, outlined chips, picker row, standard/compact/disabled sliders, determinate/indeterminate linear & circular progress, pill/dot/explicit badges) render cleanly on `gallery`.
  - Each control works with mouse, keyboard and screen reader: added `yd-ui/tests/controls.rs` (4 tests) verifying mouse click on every control, disabled controls ignoring clicks, slider drag/release/arrows/Home/End/RTL, Tab+Enter activation, animation on/off frame requests, and asserting every clickable/slider node carries a non-empty `Access::name` and non-default `Access::role`. Live UI Automation / AccessKit tree comes in R3.5.
  - Full `check.ps1`: `ALL GREEN (Rust tests: 231, Kotlin tests: 450)`.
- Decisions:
  - Extended `Access` (`node.rs`) with `Role`, `checked`, `selected`, `disabled`, `value`, `value_text`, `description` now so every control emits full semantic metadata ready for R3.5.
  - Made `Kind::Slider`, `Kind::Wave`, `Kind::Progress`, `Kind::Image`, `TextSpec::marquee`, and `Paint::shimmer` first-class primitives in `yd-ui` so pages in phases 4–6 do not need custom draw callbacks.
  - Embedded the 5 mascot WebP assets via `include_bytes!` in `yd-ui/src/controls.rs` and cached their decoded device bitmaps inside `Pictures::statics` (cleared on `DeviceLost`).
  - Ported `ArtworkColors.gradient` into `yd-ui/src/palette.rs` so `YdsGallery` and later the full player (R5.6) share one implementation.
- Unsure:
  - `yd-ui/src/paint.rs` (`paint_node` shimmer layer): the sweeping horizontal light band uses a 5-stop gradient mask inside the vertical fade layer; visually matches `yds-gallery-dark` at t=0 and `yds-gallery-lightweight` with animations off, but real-time motion smoothness in a live window has not been watched by eye yet.
  - `yd-ui/src/canvas.rs` (`text_marquee`): uses `push_layer` with a horizontal fade mask and draws two shifted copies; not yet watched live in a window on RTL overflowing text.
  - `yd-ui/src/controls.rs` (`tabs`): each tab column hugs a `fill_width` indicator so tabs share width equally like M3 `PrimaryTabRow`; check whether scrollable tabs are needed later in Search/Explore.
- Not done or not tested:
  - Live mouse/keyboard feel on screen; live UI Automation read-out (done in R3.5).
- Existing tests changed: none.

### R3.4 Menus, dialogs, tips, notices (commit dfe63e81)
- Done when:
  - Tests for every trap: added 6 tests in `yd-ui/tests/popup.rs` covering edge flipping for menus/submenus/tooltips in LTR and RTL, stale `PopupId` late closes ignored across menus/dialogs/notices/tooltips (plan 7.4 no. 3), Escape closing only the top layer one by one (submenu -> menu -> dialog -> tooltip), dialog scrim blocking clicks underneath + Tab strictly trapped inside the dialog + focus restored and keys working after closing (plan 7.4 no. 5 + session 7 handover), menu keyboard navigation + submenus + type-ahead letter jump, and text-box right-click `Response::box_menu` + `textbox_menu` + tooltip 500 ms delay. Added `glass_drops_strips_of_panels_that_are_gone` in `yd-ui/tests/pictures.rs` (GATE-A #3).
  - Pictures checked: rendered `--shot overlays` in dark, light and Arabic RTL (`shots/overlays-{dark,light,ar}.png`) and opened all three; compared notice pill proportions and spacing against `shots/old/dislike.png` (caught and fixed a `.padding_xy` / `.edges` overwrite on the Undo button, re-rendered and confirmed).
  - Full `check.ps1`: `ALL GREEN (Rust tests: 238, Kotlin tests: 450)`.
- Decisions:
  - Added `Style::offset: Option<Point>` (`.at(Point)`) so `Stack` can place menus, submenus and tooltips at exact window DIP coordinates computed by `popup::place` in both LTR and RTL without nested modal message loops (plan 7.4 no. 1).
  - Added `POPUPS` as area 5 (`shell::AREAS = 6`) in `yd-app`, moving notices into `PopupArea` with 3 s / 6 s durations matching `NoticePopup.kt` and `PopupId` checks on `NOTICE_END`.
  - Wired `textbox_menu` to `EditCommand::{Cut, Copy, Paste, SelectAll}` (the four commands defined in `yd-ui/src/textbox.rs`; Undo/Redo remain keyboard shortcuts Ctrl+Z/Ctrl+Y).
- Unsure:
  - `yd-app/src/app.rs` (`App::input`): clicking a submenu row currently opens it via `Act::OpenSubmenu`; hover-to-open-submenu is not wired yet (only click or Right/Enter arrow opens a submenu). Check in Phase 4 if any menu needs hover-open submenus.
  - `yd-ui/src/popup.rs` (`OpenMenu::estimated_size`): estimates menu width from character count (~7.8 DIP/char) for edge placement rather than measuring through DirectWrite; very wide CJK or bold labels near the right edge could shift by a few pixels.
  - `yd-ui/src/interact.rs` (`Interaction::pop_focus_trap`): if a dialog closes and the previously focused node was removed while the dialog was open, focus clears to `None` cleanly; verify with real keyboard usage once dialogs are added in Phase 4.
- Not done or not tested:
  - Opening menus/dialogs with a real mouse and keyboard on screen (no page in `yd-app` opens a dialog or song menu yet; Phase 4 wires them).
- Existing tests changed: none.

### R3.5 Screen readers (commit 8f5ba9d5)
- Done when:
  - `accesskit` tree from nodes: `yd-ui/src/access.rs` maps name, role, state (toggled, selected, disabled), value (text, masked secrets, slider/progress numeric range), focus, actions (`Focus`, `Click`, `SetValue`), and list/grid `position_in_set` (1-based) + `size_of_set`. Verified by `yd-ui/tests/access.rs` (2 tests), including lazy activation (tree never built before `WM_GETOBJECT(OBJID_CLIENT)` and not built for non-client `WM_GETOBJECT`).
  - `tools/names.ps1`: ran on a hidden desktop through real Windows UI Automation (`AutomationElement`):
    - gallery: 0 unnamed clickable controls (41 UIA nodes), all 25 expected control names found;
    - shell: 0 unnamed clickable controls (30 UIA nodes), all 19 expected control names found;
    - shell-library: UIA `InvokePattern.Invoke()` on `Library` crossed threads via `WM_ACCESS_ACTION` and switched to the Library page, exposing `Back` and the `Songs` list (35 UIA nodes).
  - Full `check.ps1`: `ALL GREEN (Rust tests: 240, Kotlin tests: 450)`.
- Decisions:
  - Added `accesskit = "0.25"` and `accesskit_windows = "0.35"` to `yd-ui/Cargo.toml` (plan 4.3), passing `HWND`/`WPARAM`/`LPARAM`/`LRESULT` across as raw values.
  - Kept `Access` in a separate `RefCell<Option<Access>>` on `Shared` in `yd-ui/src/window.rs`, releasing every borrow before `access::result(...)` and `QueuedEvents::raise()` (plan 7.4 no. 2). Added `access_queue` so actions arriving while the handler is busy are never dropped.
  - Added `--gallery` (debug / `dev-tools` only) in `yd-app/src/app.rs` so `tools/names.ps1` can inspect the live controls gallery through Windows UI Automation without touching user data.
  - Fixed a pre-existing bug in `yd-app/src/shell.rs` where the Repeat button was named `Text::Shuffle` instead of `RepeatModeOff`/`RepeatModeAll`/`RepeatModeOne`, and named `seek` (`DesktopSeek`) and `volume` (`Volume`) sliders plus `Songs` and `Queue` lists.
- Unsure:
  - `yd-app/src/app.rs` (`Handler::access_action`): handles `Action::Focus` and `Action::Click`, not `Action::SetValue` yet (no text box or `Kind::Slider` is in the shell yet; Search in R4.3 and Settings in Phase 6 will wire `SetValue`).
  - `yd-ui/src/access.rs` (`Builder::walk`): atomic leaf controls (`Button`, `Switch`, `CheckBox`, `RadioButton`, `Tab`, `MenuItem`) suppress inner text children so screen readers do not double-read labels; verify with Narrator on screen once pages are populated in Phase 4.
  - `yd-ui/src/window.rs` (`Shared::sync_access`): called after every `deliver()` and `render()`; deduplicated by `PartialEq` against `sent`, which is cheap for the current tree sizes, though worth profiling with a huge list if a screen reader is active.
- Not done or not tested:
  - Live testing with Windows Narrator on the real screen.
  - `Action::SetValue` on text boxes and sliders via UI Automation (wired when Search/Settings pages exist).
- Existing tests changed: none.


### R4.1 Song row, cards, shelves, menus, headers and action buttons (commit 5cb10ae7)
- Done when:
  - Pictures compared and noted: ran `compare.ps1 -Only dislike` and opened `shots/dislike.png`, plus rendered and opened `shots/new/search-songs.png` and `shots/new/items-showcase.png`. In `dislike.png`: sidebar, Home header, centered empty-state note + `desktop_home_empty` text, bottom "Track disliked / Undo" pill notice, and player bar with Paper Boats + Like + Dislike buttons match closely; remaining diffs are Queue panel (R5.3: only shows from `current_index`, no drag handles/close X/durations yet) and PlayerBar right extras (R5.1). In `search-songs.png` and `items-showcase.png`: verified liked heart, downloaded icon, 45% running download ring, `[E]` explicit badge, reserved hover-like spacing, album/artist/song placeholder icons, circular artist cover, 2-column song shelf, Filled/Outlined header buttons, CopyLink button, and Yuma Stress `PageFailed`.
  - Action tests pass: added 7 tests in `yd-app/src/pages/tests.rs` covering `MarksStore` reset + incremental diffs, `format_duration` & `format_line`, `MPRE`/`LA` link routing, song right-click menu labels & marks, collection menu `AllSongs` actions & `download_all_buttons`, `TrackRow`/`ResultRow`/`ItemCard`/hover-like/`AddToPlaylist` dialog, and `Interaction::scroll_by` moving a horizontal shelf.
  - Real program with `--steps` (hidden desktop): ran `YumaRust.exe --fixtures ... --steps "page:library;wait:1;state;close"` -> exited cleanly (`wait=0`), loaded library songs, rendered `TrackRow` with live `SongMarks`, 3 frames total.
  - `tools/names.ps1`: `ALL UIA NAMES OK` (0 unnamed clickable controls in gallery & shell; Library UIA Invoke opens Back + Songs list).
  - Full `check.ps1`: `ALL GREEN (Rust tests: 247, Kotlin tests: 450)`.
- Decisions:
  - Added `Paint::show_on_hover` and `Paint::cover_icon` in `yd-ui/src/node.rs` + `paint.rs` so unliked heart buttons and grid card play overlays stay invisible without rebuilding the tree on mouse hover (zero-rebuild hover, keeping layout space reserved so rows never jump), and covers show kind-appropriate placeholder icons (`MusicNote`, `Album`, `Artist`, `QueueMusic`) with zero breaking changes to `CoverSpec` or existing tests.
  - Added `Interaction::scroll_by` in `yd-ui/src/interact.rs` so shelf left/right scroll buttons smoothly animate horizontal scroll containers (or snap when animations are off).
  - Switched `App` library subscription from fixed `SONGS = 7` to monotonic `fresh_sub()` starting at `100` (Gate A rule #1), and subscribed to `SongMarks` and `EditablePlaylists` at startup.
  - Copy link writes directly via `yd_win::clipboard::set_text` and shows a local `"link_copied"` notice (`NOTICE_DURATION`).
- Unsure:
  - `yd-app/src/pages/items.rs` (`song_shelf`): uses `Node::scroll_row` of column chunks sized from `viewport_width` passed by the page; verify on narrow windows (<700 DIP) once Home (R4.2) puts `SongShelf` inside a real split pane.
  - `yd-app/src/app.rs` (`App::input` / `Act::OpenMenu`): opens the right-click menu at `self.pointer`; if triggered via keyboard (`Apps` / `Shift+F10`), `self.pointer` may be outside the focused row — consider anchoring keyboard-triggered menus to the focused node's rect in a later polish pass.
  - `yd-app/src/shell.rs` (`PageArea::build` for `Page::Library`): clones `MarksStore` into a snapshot `State` for the lazy `Node::list` closure; cheap today (small sets), worth switching to `Rc<MarksStore>` when Library (R4.7) handles 5,000+ songs.
- Not done or not tested:
  - `search-songs` is not in `tools/shots.csv` or `shots/old/`, so it was inspected directly as `shots/new/search-songs.png` rather than side-by-side against a Compose PNG.
  - Real mouse right-click and clipboard paste on the owner's screen.
- Existing tests changed: `desktop/rust/tools/names.ps1` updated `$expectedShell` from `'Like'` to `'Remove like', 'Dislike'` because `topic.player.json` has `liked: true` and `like_button` now reports the proper accessible name `Text::ActionRemoveLike` (matching `SongControls.kt`) alongside the new `DislikeButton`.


### R4.2 Home: chips, quick picks (list, cards, carousel), shelves, similar (commit 259c850b)
- Done when:
  - Pictures compared and noted: ran `compare.ps1 -Only home-fake,quick-picks-list,quick-picks-cards,quick-picks-carousel` and opened all 4 side-by-side PNGs. All four match the old Compose screenshots closely in layout, spacing, typography, 280/190 dp rounded-20 dp Quick Pick cards with dark gradient scrim, Roll tonal button / Play all text button, 2-column 4-row Quick Picks list with 3:20 durations, Keep Listening, Your YouTube Playlists, and `Similar to` circular artist header + card shelf. Noted differences: `fixtures/home.json` names differ slightly from the old Compose test fixture; vertical scrollbar thumb is visible on the right; shelf `<-` arrow does not dim to 40% at scroll offset 0 yet; idle player-bar play button and R5.1 extra buttons remain for Phase 5.
  - Action tests pass: added `home_builds_all_modes_chips_shelves_and_actions` in `yd-app/src/pages/tests.rs` verifying `Hero`/`Card`/`List` modes, `HomeChip`, `HomeRefresh`, `QuickPicksRoll`, `RollState` progression/landing, chip-filtered hiding of personal shelves, and failed state with Retry + Downloaded shortcut.
  - Scrolling measured with real covers: added `home_first_scroll_with_real_covers` mapping `fixtures/covers/c01.png`..`c20.png` onto Home's cards and scrolling 20 frames across Home in Direct2D WARP: verified `covers_ahead` prefetches next-screen covers before scrolling, median frame time 2.66 ms, max 73.72 ms (frame 0 initial bitmap upload).
  - Real program with `--steps` (hidden desktop): ran `YumaRust.exe --fixtures ... --steps "wait:1;press:Relax;press:Roll;state;close"` -> `wait=0`, 3 frames, clean exit.
  - Full `check.ps1`: `ALL GREEN (Rust tests: 249, Kotlin tests: 450)`.
- Decisions:
  - Added `yd_ui::paint::covers_ahead` so next-screen cover prefetching looks past the bottom of vertical scroll views without lifting horizontal scroll clipping (caught by our own scroll test: `covers_on_screen` clipped strictly to `placed.rect` and saw 0 next-screen covers!). In `App::draw`, when `!moving`, up to 4 next-screen covers are appended after visible wants.
  - Switched `SongShelf` rows to wrap `track_row` in a 60 dp centered box (`HomeScreen.kt::ShelfSong`) so `quick-picks-list` displays durations and live marks identically to Compose.
  - Computed shelf `show_scroll` from item count * card width vs viewport width so short shelves (e.g. 1-item Keep Listening) omit unused `<- ->` buttons.
- Unsure:
  - `yd-app/src/pages/items.rs` (`shelf_header_row`): both `<-` and `->` scroll buttons stay enabled because scroll state lives in `Host` while `Area::build` runs from `State`; dimming the `<-` button at offset 0 would require reading `Host` scroll state or passing a small map of shelf offsets.
  - `yd-app/src/app.rs` (`App::scroll_quick_picks_to`): uses a fixed 292 dp card stride (`HERO_COVER + 12`); verify centering on narrow windows when Roll lands on a middle card.
- Not done or not tested:
  - Live Home infinite scroll against real YouTube Music continuations (tested with fixture + scroll-threshold logic).
  - Live visual feel of the 90 ms 14-step Roll animation on screen.
- Existing tests changed: `yd-app/src/shot.rs::a_page_that_cannot_be_drawn_yet_writes_nothing` changed its sample unimplemented page name from `"home-fake"` (now implemented) to `"year-top"`.


### R4.3 Search: box, suggestions, history, tabs (commit 486c18c5)
- Done when:
  - Pictures rendered and inspected: rendered `shots/new/search-songs.png`, `shots/new/search-suggestions.png`, and `shots/new/search-history.png` and opened all three. Verified search input box with placeholder and trailing Clear (`X`) button, Search history header + Clear search history button + clock rows with remove buttons, live suggestion rows with top-left fill arrows, 4 filter chips (`Songs`, `Albums`, `Artists`, `Playlists`), and `ResultRow` list with live heart/downloaded/45%-running/`[E]` marks. (Note: `tools/shots.csv` and `shots/old/` contain no `search-*` reference PNGs.)
  - Action tests pass: added `search_page_builds_history_suggestions_tabs_results_and_errors` in `yd-app/src/pages/tests.rs` verifying history actions (`SearchForget`, `SearchForgetAll`, `SearchSubmit`), suggestions (`SearchClear`, `SearchFill`, `SearchSubmit`, deduplication), all 4 tabs (`SearchTab`), and failed state (`SearchRetry` + `DownloadedSongs` shortcut).
  - Real program with `--steps` (hidden desktop): ran `YumaRust.exe --fixtures ... --steps "page:search;wait:1;press:Albums;press:Songs;press:Clear;state;close"` -> `wait=0`, 4 frames, clean exit.
  - Full `check.ps1`: `ALL GREEN (Rust tests: 250, Kotlin tests: 450)`.
- Decisions:
  - Added `Interaction::clear_focus` in `yd-ui/src/interact.rs` so pressing Enter or clicking a suggestion releases keyboard focus back to player shortcuts (matching `SearchScreen.kt`).
  - Kept the brain's `input_revision` rule cleanly separated from local typing (`search_brain_revision` vs `search_box_revision`) so fast typing is never overwritten while `SearchFill` and `SearchClear` update the box immediately.
  - Placed the leading Search icon beside `Kind::Input` inside a 640 dp max-width row rather than changing `textbox.rs` geometry, preserving selection, caret and IME behaviour from R3.1.
- Unsure:
  - `yd-app/src/pages/search.rs` (`search_box`): uses outlined `Kind::Input` (8 dp radius) rather than Compose's filled `CircleShape` `TextField`; visually clean and consistent with `textbox.rs`, though slightly different shape from Compose's pill search box.
  - `yd-app/src/app.rs` (`App::on_typed`): typing in Search sends `SearchInput` on every change; real IME composition (Chinese/Japanese) still needs the owner's live check noted in R3.1.
- Not done or not tested:
  - Side-by-side comparison against Compose `search-*` PNGs (none exist in `shots/old/` or `shots.csv`).
  - Live Chinese/Japanese IME typing in Search on screen (remains on R3.1 owner check).
- Existing tests changed: none.


### R4.4 Album, artist, artist items (commit 73da849b)
- Done when:
  - Pictures compared and noted: ran `compare.ps1 -Only album-fake,artist-fake` and opened both side-by-side PNGs, plus rendered and inspected `shots/new/artist-items-fake.png`. Both `album-fake` and `artist-fake` match the old Compose screenshots closely in header layout, 220 dp album / 180 dp round artist covers, clickable pink artist link, metadata line, 3-line ellipsized description + `more` button, Play/Shuffle/Radio/Save/Subscribe/Copy link buttons, numbered tracks without artwork, `Top songs` + `See all`, `Albums` with `->` arrow, and `Other versions` shelf. Noted differences: `fixtures/album.json` contains 7 tracks (including `[E]` Rude track) and shows `Download all` (Compose's old screenshot had `LocalDownloads = null` and 6 tracks); vertical scrollbar thumb is visible; player bar idle play button / R5.1 extras remain for Phase 5.
  - Action tests pass: added `album_artist_and_artist_items_emit_expected_actions` in `yd-app/src/pages/tests.rs` verifying `PlaySource`, `PageSave`, artist/album link navigation, `ToggleArtistDescription`, `See all` -> `ArtistItems` (with and without `params`), song list vs card grid modes, and `PageRetry`.
  - Real program with `--steps` (hidden desktop): ran `page:album;wait:1;press:Artist;wait:1;press:more;press:See all;wait:1;press:Back;state;close` -> navigated Album -> Artist -> expanded description -> ArtistItems -> Back cleanly (`wait=0`, 5 frames).
  - Full `check.ps1`: `ALL GREEN (Rust tests: 251, Kotlin tests: 450)`.
- Decisions:
  - Consolidated per-page topic watching in `App` into a single `page_sub: Option<(u32, Page)>` managed by `watch_page()` and `page_topic()`, allocating a monotonic `fresh_sub()` on every page open and unwatching whenever navigating away or minimising (Gate A rule #1).
  - Heuristic for showing the Artist `"more"` description toggle (`desc.chars().count() > 210 || desc.lines().count() > 3`) since `Area::build` runs before text layout (`onTextLayout` does not exist in a declarative tree); matches `artist-fake` cleanly.
  - Added direct page names (`album`, `artist`, `items`, `explore`, `charts`, `releases`, `playlist`, `online_playlist`, `spotify_playlist`) to `--steps page:<name>` for deterministic hidden-desktop walkthroughs.
- Unsure:
  - `yd-app/src/pages/online.rs` (`artist_header`): the 210-char threshold for showing the `"more"` button could slightly misclassify a ~190-char description on a narrow 700 px window or a 220-char single-line description on a very wide monitor.
  - `yd-app/src/pages/online.rs` (`build_items_page` grid branch): uses `Node::wrap` inside `Node::scroll` rather than lazy `Node::grid`, which is crisp for typical artist discographies (tens of albums) but would not virtualize if an artist had thousands of items.
- Not done or not tested:
  - Live pagination (`PageMore`) on an ArtistItems list with real YouTube Music continuations.
- Existing tests changed: none.


### R4.5 Playlists: YouTube, Spotify, own (edit, reorder) (commit 1e8a4c87)
- Done when:
  - Pictures compared and noted: ran `compare.ps1 -Only playlist-online-fake,playlist-spotify-fake` and opened both side-by-side PNGs, plus rendered and inspected `shots/new/playlist-own-fake.png`. Both `playlist-online-fake` and `playlist-spotify-fake` match the old Compose screenshots closely in cover size/icon, title/about/note typography, button bar, and row heights/durations. Noted differences: `fixtures/online_playlist.json` has page 1's 5 tracks (Compose screenshot auto-loaded all 3 pages) and Rust shows `Download all`; `fixtures/spotify_playlist.json` uses `Invented Tune` / `Second Invention [E]` vs Compose's `Morning Light` / `Unfindable`. `playlist-own-fake.png` shows Play all / Shuffle / Download all / Pin / Rename / Delete and the drag handle on `Amber River`.
  - Action & reorder tests pass: added `playlist_move_keys_match_brain_before_semantics` (verifying forward, to-end, backward and no-op moves match `LibraryTopics.kt::move` `from`/`before` entry-key semantics) and `online_spotify_and_own_playlists_emit_expected_actions` in `yd-app/src/pages/tests.rs` (tested offline with fixtures only; never against real YouTube).
  - Real program with `--steps` (hidden desktop): ran `page:online_playlist;wait:1;page:spotify_playlist;wait:1;page:playlist;wait:1;press:Rename;...;close` -> all 3 playlist pages loaded cleanly (`wait=0`, 5 frames).
  - Full `check.ps1`: `ALL GREEN (Rust tests: 253, Kotlin tests: 450)`.
- Decisions:
  - Applied drag moves locally to `state.local_playlist.entries` inside `App::input` immediately upon `Response::moved` (before next layout, so the list never jumps by a row) and sent `library::Command::PlaylistMove { id, from, before }` using `entries.get(to + 1).map(|e| e.key)`.
  - Left playlist tag chips/manage-tags dialog for R4.8 ("Playlists tab, tags, speed dial, pins, dialogs").
  - Online playlist `editable` button calls `PageSave("playlist:{id}")` (the wire protocol does not return the saved local playlist id synchronously from `PageSave`; navigating to the saved copy happens from Library or after reload).
- Unsure:
  - `yd-app/src/pages/playlists.rs` (`build_online_playlist` editable branch): in Compose `OnlinePlaylistScreen.kt`, clicking "Edit playlist" saved the online playlist and immediately navigated to `Screen.Playlist(localId, title)`; because `PageCommand::PageSave` is fire-and-forget on the wire, Rust currently sends `PageSave` without auto-navigating to the newly created local playlist.
  - `yd-app/src/app.rs` (`Response::moved` handler): tested `apply_playlist_move` unit-wise and `Node::list().movable()` in `yd-ui/tests/list.rs`, not yet dragged with a real mouse on screen.
- Not done or not tested:
  - Playlist tags chips & ManageTagsDialog (scheduled in R4.8).
  - Live drag-to-reorder on screen with a real mouse.
- Existing tests changed: none.


### R4.6 Explore, charts, new releases, moods and genres (commit 0bc3bfe3)
- Done when:
  - Pictures compared and noted: ran `compare.ps1 -Only explore-fake,charts-fake,new-releases-fake` and opened all three side-by-side PNGs, plus rendered and inspected `shots/new/browse-fake.png`. `explore-fake` and `new-releases-fake` match the old Compose screenshots closely in layout, Filled quick-link buttons, 56 dp coloured-stripe mood tiles, adaptive release tabs (`All`, `Albums`, `Singles` with `EP` hidden), and release cards. `charts-fake` matches the `Trending` 2-column song shelf + `Play all` and `Top music videos` card shelf closely (`fixtures/charts.json` has 2 sections whereas Compose's older screenshot also included a `Top artists` row). `browse-fake.png` cleanly renders `Chill playlists` + `Chill songs`.
  - Action tests pass: added `explore_new_releases_charts_and_browse_emit_expected_actions` in `yd-app/src/pages/tests.rs` verifying Explore quick links + Mood tile -> Browse navigation, New Releases tab filtering & empty-tab hiding, Charts rendering, Browse multi-row / single-row songs / failed `PageRetry`.
  - Real program with `--steps` (hidden desktop): ran `page:explore;wait:1;press:New releases;wait:1;press:Singles;press:Back;wait:1;press:Charts;wait:1;press:Back;wait:1;press:Chill;wait:1;state;close` -> every navigation and filter click succeeded cleanly (`wait=0`, 8 frames).
  - Full `check.ps1`: `ALL GREEN (Rust tests: 254, Kotlin tests: 450)`.
- Decisions:
  - Kept Explore's `New releases` and `Charts` buttons outside the `PageWatch::Explore` loading/error view so they remain clickable even while moods load or fail (matching `ExploreScreens.kt`).
  - Computed Mood tile width responsively from `viewport_width` (`(inner_w + 8) / 208` columns) inside `Node::wrap` to match Compose's `GridCells.Adaptive(200.dp)` without needing a separate `Node::grid` per mood group.
- Unsure:
  - `yd-app/src/pages/explore.rs` (`build_browse` single-row grid & `build_new_releases` grid): uses `Node::wrap` inside `Node::scroll`; fine for typical New Releases/Browse counts (tens of items), though not virtualized like `Node::grid`.
  - `yd-app/src/app.rs` (`App::maybe_load_more` for `Charts`): triggers `PageMore { page: "charts" }` near bottom; not yet tested against live YouTube Music charts continuations.
- Not done or not tested:
  - Live YouTube Music Explore/Charts/New Releases/Browse fetch over the network.
- Existing tests changed: none.


### R4.7 Library: every tab, sort, filter, grid and list (commit 8d919fca)
- Done when:
  - Gate A #2 (5,000 songs JSON parsing off UI thread / single-pass): moved JSON parsing into `yd-bridge/src/inbox.rs::Inbox::push` (Java's background threads), added single-pass typed `parse_songs_topic` (`FromBrain::Songs`) for registered song-list `sub`s with `peek_sub`, and eliminated the second `Value` walk in `FromBrain::from_json`. Verified by `inbox::tests::five_thousand_songs_parsed_off_thread_in_single_pass` (UI thread `take()` < 5 ms, 5,000 tracks parsed off-thread).
  - Pictures compared and noted: ran `compare.ps1 -Only library-albums-grid,library-top,disliked-list` and opened all three side-by-side PNGs plus `library-songs-fake.png` and `library-artists-fake.png`. `disliked-list` matches Compose closely across hint, rows, `Unknown song / old-one`, thumb-down icons and 3:20 duration. `library-albums-grid` and `library-top` match layout, chips, sort/view controls, grid cover radius and song rows closely (noted: fixture titles `Quiet Harbour`/`Amber River` differ from Compose test fixtures; `library-top` includes `Download all` because downloads are enabled; outlined filter chip borders are slightly brighter than Compose's `outlineVariant`).
  - Action tests pass: added `library_tabs_collections_auto_playlists_and_disliked_emit_expected_actions` in `yd-app/src/pages/tests.rs`.
  - Scrolling measured with real covers: added `library_scroll_with_real_covers` (20 frames WARP, `fixtures/covers/c01..c20.png`): 5,000-song list median 4.78 ms (max 12.40 ms), 500-album grid median 4.67 ms (max 9.90 ms).
  - Real program with `--steps` (hidden desktop, real brain + 5,000 seeded songs) & `names.ps1`: `names.ps1` `ALL UIA NAMES OK` (46 UIA nodes on Library); walkthrough opened Library (`556` liked songs), Albums, Artists, `library_album`, `auto_top`, `Past week`, `disliked`, `stopped`.
  - Full `check.ps1`: `ALL GREEN (Rust tests: 258, Kotlin tests: 450)`.
- Decisions:
  - Normalized the active page `Watch` (with `sub: 0`) inside `App::page_sub` so any change to Library tab, filter, sort, descending, or `TopPeriod` unwatches the previous `sub`, forgets it from `songs_subs`, and subscribes with a monotonic fresh `sub` (Gate A #1).
  - Applied Library setting clicks optimistically to `state.library_prefs` while sending `Command::Set` so UI updates immediately and works cleanly under `FakeBridge`.
  - Left `LibraryTab::Playlists` content for R4.8 and full `DownloadsScreen` active queue UI for R4.9.
- Unsure:
  - `yd-app/src/pages/menus.rs` (`CardPage::LibraryAlbum` / `CardPage::LibraryArtist`): currently always labels the save toggle `Add to library` / `Subscribe` because `CardsValue` does not carry `bookmarkedAt`; fine for toggling, though label doesn't switch to `Remove from library` / `Unsubscribe` until bookmarked state is exposed or queried.
  - `yd-app/src/app.rs` (`Act::OpenSortMenu`): opens the dropdown menu at `self.pointer`, which works for mouse clicks; keyboard activation (Enter/Space on the sort button) would anchor at the last pointer position rather than the button's rect.
- Not done or not tested:
  - Live mouse/keyboard interaction with sort dropdowns and grid scrolling on screen.
- Existing tests changed: none.


### R4.8 Playlists tab, tags, speed dial, pins, dialogs (commit ac654807)
- Done when:
  - Pictures compared and noted: ran `compare.ps1 -Only library-playlists,library-playlists-grid` and opened both side-by-side PNGs plus `shots/new/manage-tags-dialog.png`. Both `library-playlists` and `library-playlists-grid` match Compose closely in tabs, source chips, `+ Create playlist`, sort/view controls, coloured-dot tag chip + `Manage Tags`, auto-playlist rows/cards, local playlist rows/cards, `Spotify` section header, and Spotify rows/cards (noted: fixture uses `Evening` tag and `Glass Meadow Mix` vs Compose's `Chill`, `Cloud mix`, `Road`; outlined chip borders are slightly brighter). `manage-tags-dialog.png` renders the modal card, checkbox + dot + tag row + Edit/Delete icons, `Tag Name` input, 14 colour swatches with selection ring, `Add Tag` and `Close`.
  - Action tests pass: added `playlists_tab_tags_pins_and_manage_tags_dialog_emit_expected_actions` in `yd-app/src/pages/tests.rs`.
  - Real program with `--steps` (hidden desktop, real brain + 5,000 seeded songs): opened Library -> Playlists -> switched `On this PC`, `YouTube Music`, `Spotify`, `All`, `stopped` cleanly.
  - Full `check.ps1`: `ALL GREEN (Rust tests: 259, Kotlin tests: 450)`.
- Decisions:
  - Subscribed globally to lightweight `Tags`, `Accounts`, `Sync`, and `Spotify` topics so Playlists tab, own playlist pages, and future Settings pages share live state without re-watching.
  - Used `editable_playlists` membership to distinguish device-created vs saved YouTube playlists in `PlaylistSource::Device` / `YouTube` because `LibraryWire.kt::PlaylistCard` does not carry `browseId`.
  - Added right-click `MenuTarget::Card { page: CardPage::Playlist, ... }` on pinned playlists in `Sidebar` for quick unpinning (`PinMenu.kt`).
- Unsure:
  - `yd-app/src/pages/library.rs` (`build_playlists_tab`): a synced editable YouTube playlist has both `isEditable = true` and `browseId != null`; because `PlaylistCard` on the wire doesn't include `browseId`, our `editable_ids` check classifies it under `Device` rather than `YouTube` (a small `browseId` field on `PlaylistCard` could make that exact if needed later).
  - `yd-app/src/pages/library.rs` (`auto-top` row): `top_count` is `Option<usize>` so we avoid watching a separate `AutoPlaylist(TOP)` query just for the subtitle count on the Playlists tab; live app leaves the subtitle blank on `My top` until opened.
- Not done or not tested:
  - Live Spotify sign-in + playlist fetch over the network.
- Existing tests changed: none.


### R4.9 Downloads (commit c61c8cc5)
- Done when:
  - Pictures checked and noted: no download screenshots exist in `tools/shots.csv` or `shots/old/` (`DownloadsPageUiTest` wrote to `build/reports/screens/downloads-page.png`); rendered and visually inspected `shots/new/downloads-page.png` (1200x900 dark): `Download queue (3)` + `Pause all`, running rows with `Downloading, 50%` + circular arc + Pause/Remove, failed row with red `Not available on YouTube Music` + error badge + Retry/Remove, `Downloaded songs` + `Date added` + Play/Shuffle/Remove downloads + `Songs: 2` + downloaded song rows with offline badges and durations.
  - Action tests pass: added `downloads_page_emits_queue_and_downloaded_actions` in `yd-app/src/pages/tests.rs`.
  - Scrolling while downloading measured (R4.9 trap): added `downloads_scroll_while_downloading_with_real_covers` (30 frames, 1,000 downloaded tracks with real covers, live percent ticks every frame, software WARP): median 1.96 ms, p95 3.20 ms, max 9.33 ms, 0/30 frames over 17.5 ms.
  - Real program with `--steps` (hidden desktop, real brain + 5,000 seeded songs): opened Library -> Downloaded tab -> `page:downloaded` -> `state` -> `close` cleanly.
  - Full `check.ps1`: `ALL GREEN (Rust tests: 261, Kotlin tests: 450)`.
- Decisions:
  - Combined queue header, queue rows, gap, downloaded header and downloaded song rows into a single variable-height virtualized `Node::list` (`.lengths(...)`) so progress updates never force layout of off-screen downloaded songs.
  - Added a dedicated `App::downloads_sub` watched only when visible on the Downloaded tab or `AutoPlaylist(Downloaded)` / `DownloadedSongs` page and unwatched on leave/minimise.
  - Matched `DownloadsScreen.kt`'s 3-option download sort menu (`CREATE_DATE`, `NAME`, `ARTIST`).
- Unsure:
  - `yd-app/src/pages/library.rs` (`build_downloads_list`): `QueueHeader` height is estimated as `68.0` when `stopped` is set and `44.0` otherwise; if a translated queue-stop message wraps onto 2+ lines at narrow window widths, it could clip slightly.
- Not done or not tested:
  - Live downloading audio bytes over the network from YouTube Music.
- Existing tests changed: none.


### R4.10 History (commit 6752a3ae)
- Done when:
  - Pictures checked and noted: no `show-history-*` entries exist in `tools/shots.csv` or `shots/old/`; rendered and visually inspected `shots/new/history-fake.png` (1200x800 dark): right-aligned `Clear listen history`, primary-tinted `Today` and localized `Sunday, December 20, 2026` day headers, and track rows with durations.
  - Action & date tests pass: added `yd_win::locale::tests::formats_local_and_long_dates` and `history_page_groups_days_deduplicates_play_queue_and_emits_remove_and_clear` in `yd-app/src/pages/tests.rs`.
  - Real program with `--steps` (hidden desktop, real brain + 5,000 seeded songs / 2 years of plays): `page:history` -> `Clear listen history` -> `Cancel` -> `state` -> `close` ran cleanly.
  - Full `check.ps1`: `ALL GREEN (Rust tests: 263, Kotlin tests: 450)`.
- Decisions:
  - Added `local_today()` (`GetLocalTime`) and `format_long_date()` (`GetDateFormatEx` with `DATE_LONGDATE`) to `yd-win/src/locale.rs` so day headers respect the user's local timezone and active UI language.
  - Built History as one virtualized variable-height `Node::list` (`.lengths(...)`) so multi-year history lists stay fast without building off-screen rows.
- Unsure:
  - `yd-app/src/pages/history.rs`: Compose's `HistoryRow` also displays a short time-of-day stamp (`TimeOfDay.format(play.event.timestamp)`) on each row, whereas `LibraryWire.kt::PlayRow` (R1.6) only transmits `event`, `day` (`YYYY-MM-DD`), and `song`; omitted the time-of-day label rather than changing the frozen R1.6 wire shape.
- Not done or not tested:
  - Live click-to-play and right-click remove with a real mouse on screen.
- Existing tests changed: none.


### R4.11 Stats and Year in Music (commit 3fd4b06f)
- Done when:
  - Pictures compared and noted: ran `compare.ps1 -Only stats-top,stats-lists,year-top,year-songs` and opened all 4 side-by-side PNGs. Caught and fixed a layout bug on the first render where the span chips stacked vertically inside `Node::scroll(...).sideways()`; after wrapping in `Node::row(...)`, regenerated and verified all 4 shots match Compose closely across chips, summary cards, Favourite Artist/Song highlights, 24-hour/7-day bar charts, ranked Top Songs, Top Artists proportional bars, and all Year in Music gradient recap cards (noted: `Intro` and `Top track` use horizontal gradients rather than Compose's 45-degree diagonal `Brush.linearGradient`; outlined chip borders slightly brighter).
  - Action & helper tests pass: added `stats_and_year_in_music_emit_expected_actions_and_format_helpers` in `yd-app/src/pages/tests.rs`.
  - Real program with `--steps` (hidden desktop, real brain + 5,000 seeded songs / 2 years of plays): `page:stats` -> `Weeks` -> `Continuous` -> `Year in Music` -> `2025` -> `Back` -> `state` -> `close` clean.
  - Full `check.ps1`: `ALL GREEN (Rust tests: 264, Kotlin tests: 450)`.
- Decisions:
  - Saved `Ready::clock24` onto `State::clock24` so Stats hour axis and peak-hour text match Windows' 12h/24h setting.
  - Parsed `listenedTime` text back to seconds for proportional Top Artists bars and Year in Music total minutes since `StatsValue` carries formatted durations rather than raw ms for per-artist totals.
  - Highlighted `Stats` in `Sidebar` while on `Page::YearInMusic`, matching Compose's screenshots.
- Unsure:
  - `yd-app/src/pages/stats.rs` (`span_name` for `Weeks`/`Months`): uses English short month names (`Jan`..`Dec`) rather than localized month names from `GetDateFormatEx`; fine for English and numeric years, though non-English locales will show English 3-letter month abbreviations on Weeks/Months span chips.
- Not done or not tested:
  - Hovering over hour/day chart bars with a real mouse to inspect live tooltips on screen.
- Existing tests changed: `yd-app/src/shot.rs::tests::a_page_that_cannot_be_drawn_yet_writes_nothing` switched from `"year-top"` (now implemented) to `"settings-player"` (Phase 6, still unimplemented).


### R4.12 News, with its small Markdown reader (commit f467bdb0)
- Done when:
  - Pictures compared and noted: ran `compare.ps1 -Only news-list-fake,news-article-fake,news-badge` and opened all 3 side-by-side PNGs. Caught and fixed a layout bug on the first render of `news-article-fake` where an inline link's underline `fill_width()` forced the link onto a new line with a 760 px underline; replaced it with native DirectWrite `TextSpec::underline()` (`IDWriteTextLayout::SetUnderline`), regenerated `news-article-fake.png`, and verified `• A link` now sits on one line matching Compose pixel-for-pixel. `news-list-fake` and `news-badge` (including the 8x8 unread dot on the Sidebar `News` icon) match Compose closely (noted: `Older note`'s timestamp `1700000000` formats as `14 Nov 2023` in UTC vs `15 Nov 2023` in Compose's local UTC+8 timezone).
  - Security / Markdown tests pass: added `yd_win::shell::tests::only_https_urls_are_accepted` and `pages::tests::news_markdown_parser_links_search_and_pages_behave_safely` verifying headings, lists, code fences, rules, HTTPS-only pictures & links (rejecting `http://`, `file://`, `javascript:`), HTML kept as literal text, client-side search, and `Act::OpenLink`.
  - `names.ps1`: `ALL UIA NAMES OK` (100 shell UIA nodes, 0 unnamed clickable controls).
  - Real program with `--steps` (hidden desktop, real brain): `page:news` -> `page:news_article` -> `press:Back` -> `state` -> `close` clean.
  - Full `check.ps1`: `ALL GREEN (Rust tests: 266, Kotlin tests: 450)`.
- Decisions:
  - Added `TextSpec::underline()` in `yd-ui/src/{node,text}.rs` via `IDWriteTextLayout::SetUnderline` so inline Markdown links wrap cleanly inside `Node::wrap` with native crisp underlines.
  - Subscribed globally to `PageWatch::News` (`NEWS = 16`) on `Ready` so the Sidebar unread dot appears on startup before the user opens News, and sent `Command::NewsRead` whenever navigating to `Page::News`.
  - Restricted `open_https` (`yd-win/src/shell.rs`) and `news.rs` strictly to `https://` URLs with no ASCII control characters or whitespace.
- Unsure:
  - `yd-app/src/pages/news.rs` (`format_news_date`): converts Unix seconds in UTC rather than local timezone (`ZoneId.systemDefault()`), so announcements posted near midnight UTC can show a date off by 1 day from local time (visible as `14 Nov 2023` vs `15 Nov 2023` on `news-list-fake.png`).
  - `yd-app/src/pages/news.rs` (`inline_text` when a line has links): uses `Node::wrap` over per-span text nodes; long plain-text runs before a link will wrap as whole blocks rather than flowing inline across the line break with the link.
- Not done or not tested:
  - Clicking a real `https://` link in the running app to launch the user's default browser (`ShellExecuteW`).
- Existing tests changed: none.


### Midway check (after session 16)
- Done when:
  - Release build (`cargo build --release --features dev-tools -p yd-app`) succeeded cleanly.
  - Full hidden-desktop release walkthrough with `seed.py`'s 5,000 songs visited all 20 Phase 4 pages/tabs cleanly (`295 ms` shown, `1.43 s` ready, `91` frames, `stopped` in `21 ms`, exit code 0).
  - Standard hidden-desktop `tools/measure.ps1` ran on release build: window shown `0.34 s` (median of 5), live Home `127 MB` working set (`194 MB` private, `0.22 %` core, `0.0 fps`), Library `128 MB` (`195 MB` private, `0.14 %` core, `0.0 fps`). YouTube returned `problem bot_check` on the single search playback attempt (not retried; playback/skip numbers not reported as valid playback).
  - Wrote `docs/desktop/rust/MIDWAY.md` with 6 representative side-by-side screenshots in `docs/desktop/rust/midway/`.
  - Left `Midway check | Opus review` as `todo` in `PROGRESS.md` and stopped before session 17.
- Decisions:
  - Copied 6 representative side-by-side comparison PNGs from `desktop/rust/shots/` to `docs/desktop/rust/midway/` (matching `docs/desktop/rust/gate-a/`).
- Unsure:
  - `desktop/rust/tools/measure.ps1`: now that `Home` is populated with a Quick Picks `Play` button, `press:Play` on Home clicks Quick Picks rather than the player bar `Play` button (worth adjusting `measure.ps1` or using a distinct UIA name if needed during Phase 5 / R8.6).
- Not done or not tested:
  - Live streamed playback numbers (blocked by YouTube `bot_check`), visible `-Visible` measurement, and human on-screen interaction.
- Existing tests changed: none.


### F1 PlaylistCard browseId and YouTube Music source label (commit 3bab68a2)
- Done when:
  - Compared against `ui/library/PlaylistsTab.kt`: `PlaylistSource.DEVICE` filters `browseId == null`, `PlaylistSource.YOUTUBE` filters `browseId != null`, and `playlistLine` appends ` • YouTube Music` whenever `browseId != null`.
  - Added `browseId: String?` to `LibraryWire.kt::PlaylistCard` (populated from `it.playlist.browseId` in `LibraryTopics.kt`), `PartFixturesTest.kt`, `fixtures/library_playlists.json`, and `yd-bridge/src/library.rs::PlaylistCard`.
  - Updated `yd-app/src/pages/library.rs::build_playlists_tab` to classify and label playlists strictly by `item.browse_id.is_some()` instead of `editable_playlists`.
  - Failing-before-fix tests verified RED before fix and GREEN after: `LibraryTopicsTest.playlistCardCarriesBrowseId` (Kotlin) and `pages::tests::synced_editable_youtube_playlist_belongs_to_youtube_and_shows_source_label` (Rust).
  - Full `check.ps1`: `ALL GREEN (Rust tests: 267, Kotlin tests: 451)`.
- Decisions: none.
- Unsure: none.
- Not done or not tested: live YouTube playlist sync on screen.
- Existing tests changed: none.


### F2 History row localized time of day (commit b6804a30)
- Done when:
  - Compared against `ui/history/HistoryScreen.kt`: `TimeOfDay = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)`, rendered as `labelSmall`, `textSecondary`, `padding(start = 12.dp)` in `TrackRow`'s trailing slot.
  - Added `time: String` to `LibraryWire.kt::PlayRow`, `PartFixturesTest.kt`, `fixtures/history.json`, and `yd-bridge/src/library.rs::PlayRow`.
  - Updated `LibraryTopics.kt::WatchHistory` to combine `library.history.events` with `appLocale()` (from `AppLanguageKey`) and format `it.event.timestamp` with `DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale)`.
  - Updated `yd-app/src/pages/history.rs::build_history` to pass `play.time` in `TrackRowOptions::trailing`.
  - Failing-before-fix tests verified RED before fix and GREEN after: `LibraryTopicsTest.historyRowCarriesLocalizedTime` (verifying `"de"` -> `"14:30"` and `"en"` -> `"2:30 PM"`) and `pages::tests::history_page_groups_days_deduplicates_play_queue_and_emits_remove_and_clear`.
  - Full `check.ps1`: `ALL GREEN (Rust tests: 267, Kotlin tests: 452)`.
- Decisions: none.
- Unsure: none.
- Not done or not tested: viewing History in the live window on screen.
- Existing tests changed: `pages::tests::history_page_groups_days_deduplicates_play_queue_and_emits_remove_and_clear` extended to populate `PlayRow.time` and assert it is rendered.


### F3 Saved state on album and artist card menus (commit 3a598b7f)
- Done when:
  - Compared against `ui/items/Menus.kt` (`LibraryAlbumMenu`, `AlbumMenu`, `LocalItemMenu`, `OnlineAlbumMenu`, `OnlineArtistMenu`): saved albums show `Remove from library` instead of `Add to library`, and subscribed artists show `Unsubscribe` instead of `Subscribe`.
  - Added `saved: Boolean` to `Wire.kt::Card`, `yd-bridge/src/messages.rs::Card`, and regenerated all fixtures via `PartFixturesTest`, `PageScenarioTest`, and `WireFixturesTest`.
  - Populated `saved` on album and artist cards in `LibraryTopics.kt` (`WatchLibraryAlbums`, `WatchLibraryArtists`, `WatchSpeedDial`, `WatchStats`) and `Cards.kt` + `Pages.kt` (`Marks` now carries `savedAlbums` and `subscribedArtists`).
  - Wired `MenuTarget::Card::saved` in `pages/items.rs` and `pages/menus.rs::card_menu` to toggle labels between `Add to library`/`Remove from library` and `Subscribe`/`Unsubscribe`.
  - Failing-before-fix tests verified RED before fix and GREEN after: `LibraryTopicsTest.libraryAlbumAndArtistCardsCarrySavedState` (Kotlin) and `pages::tests::saved_album_and_artist_menus_show_remove_and_unsubscribe` (Rust).
  - Full `check.ps1`: `ALL GREEN (Rust tests: 268, Kotlin tests: 453)`.
- Decisions: added a dedicated `saved: bool` field on `Card` rather than overloading `liked` (which is for songs).
- Unsure: none.
- Not done or not tested: right-clicking saved albums/artists in the live window on screen.
- Existing tests changed: updated `Card` / `MenuTarget::Card` literals in `shot.rs` and `pages/tests.rs` for the new `saved` field.


### F4 Localized month names in Stats for all 30 languages (commit c21a8605)
- Done when:
  - Compared against `ui/stats/StatsScreen.kt::datesName`: uses localized abbreviated month names (`"MMM"` / `"d MMM"`).
  - Added `format_date_pattern` and `short_month` to `yd-win/src/locale.rs` using Windows `GetDateFormatEx` (mapping `"arz"` -> `"ar-EG"` and `"jv"` -> `"jv-Latn-ID"` so Windows resolves all 30 app languages).
  - Updated `yd-app/src/pages/stats.rs::span_name` to format `Months` and `Weeks` span chips using `yd_win::locale::short_month` in the app's language.
  - Failing-before-fix test verified RED before fix (`month stayed English for de: Dec`) and GREEN after: `pages::tests::stats_span_names_localize_months_for_all_30_languages` checks all 30 `CHOICES`.
  - Full `check.ps1`: `ALL GREEN (Rust tests: 269, Kotlin tests: 453)`.
- Decisions: localized via Windows `GetDateFormatEx` rather than adding a new brain wire field, avoiding extra IPC while matching all 30 app locales.
- Unsure: none.
- Not done or not tested: viewing Stats in non-English languages in the live window on screen.
- Existing tests changed: none.


### F5 Local timezone and localized News dates (commit 00c32003)
- Done when:
  - Compared against `ui/news/NewsScreens.kt::newsDate`: converts Unix seconds using the machine's local timezone (`ZoneId.systemDefault()`) and formats as a localized medium date in the app's language.
  - Added `"Win32_System_Time"` to `yd-win/Cargo.toml` and `unix_to_local_ymd` (`SystemTimeToTzSpecificLocalTime`) + `format_medium_date` (`GetDateFormatEx`) to `yd-win/src/locale.rs`.
  - Updated `yd-app/src/pages/news.rs::format_news_date` to use local timezone and app language.
  - Regenerated and inspected `compare.ps1 -Only news-list-fake`: `Older note` now shows `Someone · 15 Nov 2023` matching Compose on UTC+8.
  - Failing-before-fix test verified RED before fix (`German news date stayed English: Maker · 27 Dec 2026`) and GREEN after: `pages::tests::news_dates_use_local_timezone_and_app_language` (verifying German localization, local timezone day for `1_700_000_000`, and all 30 app languages).
  - Full `check.ps1`: `ALL GREEN (Rust tests: 270, Kotlin tests: 453)`.
- Decisions: used `DATE_LONGDATE` for CJK (`ja`, `zh`, `ko`) and `"d MMM yyyy"` for other locales in `format_medium_date`.
- Unsure: none.
- Not done or not tested: viewing News dates across DST transitions or non-English locales on screen.
- Existing tests changed: updated `format_news_date` call in `pages::tests::news_markdown_parser_links_search_and_pages_behave_safely` to pass `&Texts`.


### F6 "Edit playlist" on an online playlist saves and opens the saved copy (commit 9321fc4c)
- Done when:
  - Compared against `ui/online/OnlinePlaylistScreen.kt`: clicking `Edit playlist` reads all songs (`api.allSongs(data)`), saves the playlist via `library.playlists.saveOnline(playlist, all)` (never toggling/removing it), and navigates to `Screen.Playlist(id, playlist.title)`.
  - Added `EditOnlinePlaylist` ask + `SavedPlaylistValue` answer to `WirePages.kt`, `Pages.kt::editOnlinePlaylist`, `Topics.kt::ask`, `WireFixturesTest.kt`, `yd-bridge/src/{messages,messages_pages}.rs`, and `yd-bridge/tests/wire.rs`.
  - Added `Act::EditOnlinePlaylist(String)` in `shell.rs`, emitted it from `pages/playlists.rs::build_online_playlist` when `playlist.editable`, and handled the `SavedPlaylistValue` answer in `app.rs` by opening `Page::Playlist { id, title }`.
  - Failing-before-fix tests verified RED before fix and GREEN after: `PageScenarioTest.editOnlinePlaylistSavesAllSongsAndReturnsLocalCopy` (Kotlin) and `pages::tests::edit_online_playlist_button_emits_edit_action_not_plain_save` (Rust).
  - Full `check.ps1`: `ALL GREEN (Rust tests: 271, Kotlin tests: 454)`.
- Decisions: added a dedicated `edit_online_playlist` ask rather than changing `page_save` from a command to an ask, keeping `page_save` simple for album/artist/read-only playlist toggles.
- Unsure: none.
- Not done or not tested: clicking `Edit playlist` on a real signed-in YouTube playlist on screen.
- Existing tests changed: `yd-bridge/tests/wire.rs` updated for the new `ask.edit_online_playlist.json` and `answer.edit_online_playlist.json` examples.


### F7 Anchor keyboard-opened menus and sort dropdowns to the focused control (commit c7e6c90a)
- Done when:
  - Compared against 1.5.0 (`SortControl` Material3 `DropdownMenu` anchored to button, keyboard context menus anchored to the focused item rather than a stale mouse cursor).
  - Added `Interaction::focused_rect` in `yd-ui/src/interact.rs` returning the focused node's window-space `Rect`.
  - Tracked `last_input_keyboard` in `yd-app/src/app.rs` and added `menu_anchor(focused, pointer, from_keyboard, dropdown)` used by both `Act::OpenMenu` and `Act::OpenSortMenu`: keyboard-opened context menus (`Apps` / `Shift+F10`) and sort dropdowns anchor to the focused node with `Side::Below { gap: 4.0 }`, while mouse right-clicks continue to anchor at `self.pointer` with `Side::Point`.
  - Failing-before-fix test verified RED before fix (`left: Rect { x: 12.0, y: 15.0, ... } right: Rect { x: 300.0, y: 220.0, ... }`) and GREEN after: `app::tests::keyboard_opened_menus_anchor_to_focused_node_not_pointer`.
  - Full `check.ps1`: `ALL GREEN (Rust tests: 272, Kotlin tests: 454)`.
- Decisions: anchored `OpenSortMenu` below the sort button even on mouse clicks (matching Compose `DropdownMenu`).
- Unsure: none.
- Not done or not tested: testing `Apps` / `Shift+F10` with a real keyboard on screen.
- Existing tests changed: none.


### F8 Dim shelf left/right scroll arrows at ends (and hide when shelf fits) (commit f06b6f90)
- Done when:
  - Compared against `ui/items/Shelves.kt`: `ShelfHeader` shows arrows only when `canScrollBackward || canScrollForward`, and disables/dims each arrow (`alpha = 0.4f` / `IconButton::enabled(false)` at `0.38`) when scrolled to that end.
  - Added `State::shelf_scroll: HashMap<String, (bool, bool)>` in `shell.rs` and `sync_shelf_scroll` in `pages/items.rs`, called after layout in `app.rs` and `shot.rs`.
  - Updated `pages/items.rs::shelf_header_row` to disable left/right arrows at the start/end and hide both arrows when neither direction can scroll.
  - Regenerated and inspected `compare.ps1 -Only home-fake`: overflowing shelves now show a dimmed grey left arrow and bright right arrow, and short shelves hide both arrows, matching Compose on the left.
  - Failing-before-fix test verified RED before fix (`left arrow should be disabled at start`) and GREEN after: `pages::tests::shelf_left_arrow_is_disabled_at_start_and_enables_after_scroll` (checks start, mid-scroll, and far end).
  - Full `check.ps1`: `ALL GREEN (Rust tests: 273, Kotlin tests: 454)`.
- Decisions: defaulted unseen shelf keys to `(false, true)` on first build before `sync_shelf_scroll` runs, then reconciled with actual laid-out `Scrolled` geometry.
- Unsure: none.
- Not done or not tested: clicking shelf arrows in the live window on screen.
- Existing tests changed: none.


### F9 Library chip spacing, outline borders, and CollectionRow cover edge (commit 150d97d4)
- Done when:
  - Compared against `ui/library/{LibraryScreen,PlaylistsTab,CollectionRow,Tags}.kt` and Material3 `FilterChip`:
    1. Material3 `FilterChip` has a 48 dp touch-target height (32 dp visual chip centered with 8 dp top/bottom spacing); set both the Library tabs row (`build_library`) and Playlists source chip row (`build_playlists_tab`) to `Length::Fixed(48.0)` (matching `Controls`, which was already 48 dp).
    2. Material3 unselected outlined `FilterChip` uses `outlineVariant` rather than bright `outline`; updated `yd-ui/src/controls.rs::filter_chip` and `pages/library.rs::tag_chip` to use `colors.outline_variant`.
    3. `CollectionRow.kt` draws a 48×48 `Box` without `.coverBorder(shape)` (unlike `TrackRow`/`SongArtwork` and grid cards); added `Paint::cover_border: bool` (default `true`) in `yd-ui/src/node.rs`, checked it in `yd-ui/src/paint.rs::cover`, and set `.cover_border(false)` on `pages/library.rs::collection_row`.
  - Regenerated and inspected `compare.ps1 -Only library-playlists`: chip row vertical positions align pixel-for-pixel with 1.5.0, chip borders match Compose's dim `outlineVariant`, and 48×48 collection covers no longer have a light border edge.
  - Failing-before-fix test verified RED before fix (`left: Border { fill: outline } right: Border { fill: outline_variant }`) and GREEN after: `pages::tests::library_chips_spacing_borders_and_collection_covers_match_150`.
  - Full `check.ps1`: `ALL GREEN (Rust tests: 274, Kotlin tests: 454)`.
- Decisions: kept `cover_border` defaulting to `true` so `Cover` / `SongArtwork` / grid cards retain the YDS border, and opted out only in `CollectionRow`.
- Unsure: none.
- Not done or not tested: clicking/hovering Library chips in the live window on screen.
- Existing tests changed: none.


### F10 Submenu hover opening/closing and comparison against 1.5.0 menus (commit a1455a65)
- Done when:
  - Checked all 1.5.0 Kotlin menus (`ui/items/Menus.kt`, `ui/library/{SongControls,PinMenu,SortControl}.kt`, `ui/shell/PlayerMenus.kt`, `ui/settings/SettingsRows.kt`): every menu in 1.5.0 is a flat `ContextMenuArea` or `DropdownMenu` with no submenus (our `pages/menus.rs` already matches this).
  - For `yd-ui`'s reusable `MenuStack` / `Overlays` submenu primitive (`yd-ui/src/popup.rs`) and `yd-app/src/app.rs`, added `MenuStack::hover_point` and `Overlays::hover_menu`, wired on `Input::Move` while a menu is open: hovering a submenu row opens its submenu without a click, moving into the opened submenu keeps it open, hovering a sibling submenu switches to it, and hovering a sibling regular item closes any open submenu. Also prevented double hover tinting when a row is both highlighted and hovered.
  - Failing-before-fix test verified RED before fix (`assertion failed: overlays.hover_menu(row1, WIN, false)`) and GREEN after: `yd-ui/tests/popup.rs::menu_hover_opens_switches_and_closes_submenus`.
  - Full `check.ps1`: `ALL GREEN (Rust tests: 275, Kotlin tests: 454)`.
- Decisions: kept click and Right/Left/Enter/Escape keyboard navigation working alongside hover-open submenus; pointer moving outside all menu panels clears highlight on the leaf level only so crossing the gap into a submenu does not prematurely close it.
- Unsure: none.
- Not done or not tested: live mouse hover over menus on screen.
- Existing tests changed: none.


### F11 `measure.ps1 -Files`, bar Play targeting, and Midway playback numbers (commit a54f2c34)
- Done when:
  - Added area-prefix targeting (`bar:Play`, `page:Play`, `sidebar:...`, etc.) to `centre_of_in` in `yd-app/src/app.rs` so `press:bar:Play` (and `bar:Pause`, `bar:Next`, `bar:Like`) always hits the player bar even when Home is filled with a Quick Picks `Play` button.
  - Failing-before-fix test verified RED before fix (`bar:Play should find player bar button`) and GREEN after: `app::tests::press_target_selects_player_bar_play_not_home_quick_picks_play`.
  - Added `--files` to `desktop/rust/tools/seed.py` (generates a valid 4-minute 48 kHz stereo silent Ogg Opus file in pure Python with RFC 7845 `OpusHead`/`OpusTags` and Ogg CRC-32, links 30 `<id>.audio` files in `<data>/downloads/`, sets `dateDownload` & `duration=240`, inserts `format` and `lyrics` rows).
  - Added `-Files` to `desktop/rust/tools/measure.ps1` and switched player bar steps to `press:bar:{Pause,Play,Like,Next}` (and `page:downloaded;wait:5;press:page:Play;wait:3;page:home` under `-Files`).
  - Built release `YumaRust.exe --features dev-tools` and ran standard 60-second `tools/measure.ps1 -Files` on a hidden desktop: verified `window.log` (`status playing`, `press:bar:Pause` -> `status paused`, `press:bar:Play` -> `status playing`, `seekto:0.5` -> `122242/240006 ms`, `press:bar:Like` -> `liked true`, 15 × `press:bar:Next` each `loading` -> `playing`, `minimised`, `stopped` in `29 ms`, `exit code: 0`):
    - Window shown: **0.28 s** (median of 5)
    - Live Home filled: **127 MB** WS (`197 MB` priv, `0.27 %` core, `0.0 fps`)
    - Library: **130 MB** WS (`199 MB` priv, `0.27 %` core, `0.0 fps`)
    - Playing (Home filled): **145 MB** WS (`225 MB` priv, `1.70 %` core, `1.0 fps`)
    - Paused (Home filled): **144 MB** WS (`225 MB` priv, `0.30 %` core / `0.019 %` PC, `0.0 fps`)
    - After 15 skips: **149 MB** WS (`230 MB` priv, `1.15 %` core, `1.0 fps`)
    - Minimised: **149 MB** WS (`231 MB` priv, `0.96 %` core, `0.0 fps`)
  - Recorded numbers in `docs/desktop/rust/MIDWAY.md` and `docs/desktop/rust/PROGRESS.md`.
  - Full `check.ps1`: `ALL GREEN (Rust tests: 276, Kotlin tests: 454)`.
- Decisions: generated a valid pure-Python Ogg Opus file (`.audio`, accepted by `DownloadStore.kt::FINISHED` and libmpv's Opus decoder) so `-Files` requires zero external tools (`ffmpeg` not needed) and no binary fixture checked into git; started downloads at `seed0000001` (`liked = 0`) so `press:bar:Like` cleanly toggles from unliked to liked.
- Unsure: silent Ogg Opus files take less libmpv decode CPU than complex real music (noted explicitly in `MIDWAY.md` and `PROGRESS.md`).
- Not done or not tested: visible `-Visible` measurement on the owner's screen; streamed playback while YouTube is not returning `bot_check`.
- Existing tests changed: none.


### F12 Re-measure 20,000-row virtualized list in `MIDWAY.md` (commit 48728090)
- Done when:
  - Re-ran `cargo test --manifest-path desktop\rust\Cargo.toml --release -p yd-ui --test list frames -- --ignored --nocapture` on the current build:
    - `scrolling: 8989 frames, middle 0.41 ms, 99 of 100 under 0.65 ms, worst 1.98 ms`
    - `jumping: 9000 frames, middle 1.11 ms, 99 of 100 under 2.77 ms, worst 4.97 ms`
    - `private memory after each of 6 rounds, MB: [92.6, 91.4, 92.5, 92.0, 92.6, 92.1]`
  - Updated `docs/desktop/rust/MIDWAY.md` with the freshly measured 2026-12-27 numbers (retaining session 9's numbers in parentheses for comparison) and updated `PROGRESS.md` handover for session 16b (leaving `Midway check | Opus review` as `todo`).
  - Full `check.ps1`: verified green on the final commit (`ALL GREEN (Rust tests: 276, Kotlin tests: 454)`).
- Decisions: re-measured directly rather than merely marking the numbers stale.
- Unsure: none.
- Not done or not tested: no code change in F12 (doc/measurement update only).
- Existing tests changed: none.


### R5.1 The whole now-playing bar (commit a2a7ae7b)
- Done when:
  - Compared line-by-line against `ui/shell/NowPlayingBar.kt` and `ui/library/DownloadControls.kt`: built `yd-app/src/player/bar.rs` (`build_player_bar`, `transport_row`, `seek_row`, `speed_button`, `sleep_button`, `speed_label`, `SeekGuard`) and `pages/items.rs::download_button`.
  - Pictures compared and noted: ran `compare.ps1 -Only player-bar-900,dislike,shell-900,shell-1400` and opened all 4 PNGs. Transport spacing (4 dp), quiet `text_secondary` off-state shuffle/repeat, disabled grey Play/Prev/Next/Seek when idle, right-side `1.5×` / active Sleep timer / Queue / Open full player / Mute / compact Volume slider match 1.5.0 closely at both 900 px and 1200–1400 px. Noted: on `player-bar-900`, Rust always renders Like/Dislike/Download buttons (which real 1.5.0 does too, whereas Compose's `PlayerMenusUiTest` passed null library/downloads), leaving ~58 dp for the title so `Song a` elides to `Song...`.
  - Action & layout tests pass: `player::tests::now_playing_bar_disabled_states_loading_ring_marks_and_900px_layout` (checks disabled idle buttons, loading ring, download states, labels, and `vol_rect.width >= 60.0 && vol_rect.right() <= 900.0`) and `player::tests::seek_guard_prevents_flick_back_until_brain_confirms_seek` (Gate A #7).
  - `tools/names.ps1`: `ALL UIA NAMES OK` (105 shell UIA nodes, 0 unnamed clickable controls).
  - Full `check.ps1`: `ALL GREEN (Rust tests: 278, Kotlin tests: 454)`.
- Decisions:
  - Kept right-side icon buttons at 34 dp width below 1000 px (36 dp otherwise) so all 5 buttons plus a `>= 60 dp` volume slider always fit inside 900 px (`PlayerMenusUiTest`).
  - Closed Gate A #7 with `SeekGuard`: optimistic `PositionValue` update on seek + 1.5 s stale-report drop for pre-seek `POSITION` packets > 1.5 s from the target, reset on track change.
- Unsure:
  - `yd-app/src/player/bar.rs` (`build_player_bar`): at 900 px with Like, Dislike, and Download all present, a short title like `Song a` elides to `Song...`; matches 1.5.0's real runtime when all three buttons are active, though worth checking visually on screen at 900 px.
- Not done or not tested: dragging seek/volume sliders with a real mouse on screen; watching the 48 dp circular loading indicator animate live during slow network load.
- Existing tests changed: updated `shot.rs`'s `player-bar-900` fixture to match `PlayerMenusUiTest.kt` (`speed: 1.5`, `sleep: song_end`, 2-song queue).


### R5.2 Player menus and shortcuts (commit 30073efc)
- Done when:
  - Compared against `ui/shell/PlayerMenus.kt` and `ui/shell/AppShell.kt` (note: 1.5.0's player bar has Speed and Sleep Timer menus only; audio quality lives in Settings R6.2): built `yd-app/src/player/menus.rs` (`speed_menu_entries`, `sleep_menu_title`, `sleep_menu_entries`, `PlayerMenuKind`).
  - Wired `OpenSpeedMenu`, `OpenSleepMenu`, `SetSpeed`, `SleepIn`, `SleepAtSongEnd`, `SleepOff` in `app.rs` anchored above the `"speed"` / `"sleep"` buttons (`Side::Above { gap: 4.0 }`), refreshing the open menu entries whenever `PLAYER` updates so the sleep countdown ticks live while open.
  - Verified all window shortcuts in `shortcuts.rs` + `app.rs` against `AppShell.kt::handleShortcut` (`Space`, `Alt+Left`, `Ctrl+F`, `Ctrl+Q`, `Ctrl+L`, `Ctrl+Left/Right`, `Left/Right`, `Up/Down`); blocked global shortcuts while a modal dialog/menu is open and applied optimistic volume stepping on Up/Down arrows.
  - Rendered and inspected `shots/new/player-speed-menu.png` and `shots/new/player-sleep-menu.png` at 900×600: both open cleanly above the bar within window bounds with title, primary checked item, and `"Turn off"`.
  - Ran hidden `--steps` (`press:Playback Speed;press:1.5×;press:Sleep timer;press:End of song;state;close`): every button and menu item matched and clicked cleanly.
  - Action test passes: `player::tests::speed_and_sleep_menus_match_player_menus_kt`.
  - Full `check.ps1`: `ALL GREEN (Rust tests: 279, Kotlin tests: 454)`.
- Decisions: added `MenuStack::root_mut` in `yd-ui/src/popup.rs` so the open sleep menu's countdown title updates live in place without re-opening or losing highlight.
- Unsure: `Ctrl+L` (toggle lyrics) and `Esc` (close full player) are parsed in `shortcuts.rs` and become active in session 18 when the lyrics panel (R5.4) and full player (R5.6) are built.
- Not done or not tested: real mouse/keyboard use of Speed and Sleep menus on screen.
- Existing tests changed: none.


### R5.3 Queue panel (commit 03d91b38)
- Done when:
  - Compared against `ui/queue/QueuePanel.kt` and `QueuePanelTest.kt`: built `yd-app/src/player/queue.rs` (`build_queue_panel`, `build_queue_list`, `apply_queue_move`, `QUEUE_LIST_KEY`) and removed temporary R2.7 queue/song helpers from `shell.rs`.
  - Pictures compared and noted: ran `compare.ps1 -Only queue-900,window-frame-queue,dislike` and opened all 3 PNGs. On first look caught missing 12 dp right list padding and left-aligned empty-queue text; fixed both and added `"m"` to `dislike`'s disliked set, re-ran and confirmed all 3 now match 1.5.0 closely (window buttons + 32 dp top drag spacer, `Queue` + `X` header, centered empty-queue message, 56 dp rows with drag handles, 40 dp covers, `DownloadBadge`, current row primary highlight + Play icon, 0.45 opacity on disliked non-current rows, durations).
  - Action, reorder, menu & auto-scroll test passes: `player::tests::queue_panel_reorder_menu_disliked_dimming_and_auto_scroll` (verifies empty state, `apply_queue_move` matching `QueueManager.move`, `MenuTarget::QueueSong` omitting `Add to queue` and showing `Play next` only on non-current rows + `Remove from queue`, 0.45 disliked opacity, and `Host::show_item` scrolling track 30 of 40 into view).
  - Hidden `--steps` (`press:bar:Queue;press:queue:Close;state;close`) & `tools/names.ps1` (`ALL UIA NAMES OK`, 105 shell UIA nodes) pass.
  - Full `check.ps1`: `ALL GREEN (Rust tests: 280, Kotlin tests: 454)`.
- Decisions: split `build_queue_list` out of `build_queue_panel` so R5.6 (`FullPlayer`) can reuse the exact same list without the 32 dp window-button spacer or close header; added queue top 32 dp strip to `App::drag_areas` when open.
- Unsure:
  - `yd-app/src/app.rs` (`App::draw` `scroll_queue_to_current`): uses `Host::show_item(id, index)` when opened or when current/shuffled changes; verify on screen with a long queue whether opening the queue panel should scroll current to the top (`QueuePanel.kt::initialFirstVisibleItemIndex`) vs minimal scroll-into-view.
- Not done or not tested: dragging queue rows with a real mouse on screen; right-clicking queue rows on screen.
- Existing tests changed: added `queue-900` and `window-frame-queue` fixtures in `shot.rs` and marked `"m"` disliked in `dislike` to match `DislikeUiTest`.


### R5.4 Lyrics panel (commit 2e37ac3d)
- Done when:
  - Compared against `ui/lyrics/LyricsPanel.kt` and `lyrics/LrcParser.kt`: built `yd-app/src/player/lyrics.rs` (`current_line`, `build_lyrics_panel`, `LYRICS_LIST_KEY`) covering empty/loading/not-found/found states, synced bold `HEADLINE_SMALL` vs plain `BODY_LARGE`, 300 ms lead, word-by-word lighting on timed lines, instrumental `• • •`, romanization (75%/35% alpha), translation in primary (100%/50% alpha), click-to-seek, floating `"Follow the song"` tonal pill, and bottom toolbar (translation status, Translate toggle, Refetch).
  - Populated `State::player_colors` from `ThemeValue.player` and `State::karaoke_strip` from `karaokeStrip` in `app.rs`.
  - Rendered and inspected `shots/new/lyrics-panel-fake.png` (invented lines only): layout, active/inactive alphas, Japanese + romanization + translation, instrumental dots, `"Follow the song"` pill, and toolbar icons match `shots/old/lyrics-{japanese,translated,scrolled}.png` closely. Full side-by-side `lyrics-*` comparisons inside `FullPlayer` run in R5.6.
  - Action & timing test passes: `player::tests::lyrics_panel_timing_words_translation_romanization_and_follow_pause`.
  - Full `check.ps1`: `ALL GREEN (Rust tests: 281, Kotlin tests: 454)`.
- Decisions: rendered lyrics lines inside `Node::scroll` rather than fixed-height `Node::list` because wrapped lyrics + optional romanization + optional translation vary widely per line and songs typically have <100 lines.
- Unsure: live lyrics topic watching, manual-scroll detection, and 5-second follow-pause timer connect once `FullPlayer` hosts `LyricsPanel` in R5.6.
- Not done or not tested: side-by-side `lyrics-1400`, `lyrics-900`, `lyrics-japanese`, `lyrics-scrolled`, `lyrics-translated` (wired in R5.6).
- Existing tests changed: none.


### R5.5 Karaoke strip (commit f5f41909)
- Done when:
  - Compared against both `lyrics/KaraokeStrip.kt` and `ui/lyrics/KaraokeStrip.kt`: built `yd-app/src/player/karaoke.rs` (`KaraokeWord`, `KaraokeView`, `karaoke_view`, `build_karaoke_strip`).
  - Rendered and inspected `shots/new/karaoke-strip-fake.png` (invented lines only): `"Second line"` lit bright white bold, `"follows"` dimmed at 40% bold, `"And a third one"` dimmed centered below. Side-by-side `karaoke-strip-900` inside `FullPlayer` runs in R5.6.
  - Unit test passes: `player::tests::karaoke_strip_lights_words_and_shows_next_line_like_150` (before-first-line preview, background word filtering, word lighting at timestamp, line-synced fallback, `karaokeStrip` setting and `synced` gating).
  - Full `check.ps1`: `ALL GREEN (Rust tests: 282, Kotlin tests: 454)`.
- Decisions: none.
- Unsure: none.
- Not done or not tested: side-by-side `karaoke-strip-900` (wired in R5.6); live word-by-word animation watched on screen.
- Existing tests changed: none.


### R5.6 Full player (commit e08f5a58)
- Done when:
  - Compared against `ui/player/FullPlayer.kt`, `ui/player/PlayerBackdrop.kt`, `ui/shell/AppShell.kt`, `ui/lyrics/LyricsPanel.kt`:
    - Built `yd-ui/src/backdrop.rs` (`Backdrop`) and extended `yd-ui/src/pictures.rs` to compute and cache `palette::gradient` off-thread alongside `theme_color`. With blur enabled, blurs a 128 px cover once per `(url, blur_radius)` onto a cached `ID2D1Bitmap1` (dropped on `DeviceLost`) and draws aspect-filled + 60 % black scrim; with blur disabled or on software rendering, draws the 3-stop vertical gradient (`Night` = `#0B0B0F`, 45 % / 70 % / 100 %).
    - Built `yd-app/src/player/full.rs` (`build_full_player`, `PlayerPane`, `SIDE_BY_SIDE_FROM = 1200.0`, `FULL_HEADER = 64.0`), added `shell::FULL_PLAYER` area (`shell::AREAS = 7`), and updated `shell.rs` + `app.rs` so hidden pages are never laid out, painted, hit-tested, or exposed to UIA while the full player is open, preserving underlying page scroll state.
    - Wired live `services::Watch::Lyrics` (fresh `sub`, watched only while full player is open and visible; unwatched on close or minimise), manual-scroll detection on `"lyrics-list"` arming the 5 s `LYRICS_FOLLOW` timer, auto-scroll to active line at 1/3 viewport height, word-by-word dirty rect damage (`lyrics-line-{idx}` / `karaoke-strip`) with 100 ms tick only on word-synced playing lines, and shortcuts `Ctrl+L`, `Ctrl+Q`, `Ctrl+F`, `Alt+Left`, `Esc` (`shortcuts::escape`).
  - Pictures compared & inspected via `compare.ps1`: opened all 9 PNGs (`full-player-1400`, `full-player-900`, `full-player-no-blur`, `lyrics-1400`, `lyrics-900`, `lyrics-japanese`, `lyrics-scrolled`, `lyrics-translated`, `karaoke-strip-900`). On first look noticed narrow `Lyrics`/`Queue` chips sat inside the translucent card, wide column headings used `TITLE_MEDIUM`, and active Translate button lacked its circular highlight; moved chips above the card, switched headings to `TITLE_LARGE`, added active circle tint, re-rendered and confirmed close visual match on all 9.
  - Unit tests pass: `yd_ui::backdrop::tests::backdrop_blurs_once_per_cover_across_multiple_frames` and `player::tests::full_player_adapts_layout_at_1200_dp_and_controls_karaoke_strip_visibility`.
  - Phase 5 hidden-desktop measurement (`measure.ps1 -Files -Songs 50 -Hold 30`, release `--features dev-tools`):
    - `bar`: `0.401 %` PC CPU (`6.42 %` core, `1.0 fps`, `134 MB` WS)
    - `lyrics`: `0.163 %` PC CPU (`2.60 %` core, `1.3 fps`, `134 MB` WS)
    - `fullplayer`: `0.203 %` PC CPU (`3.24 %` core, `1.1 fps`, `134 MB` WS)
    - `minimised`: `0.145 %` PC CPU (`2.31 %` core, `0.0 fps`)
    - Clean exit (`closed by itself: True`, `exit code: 0`). All well below the 1 % PC CPU target.
  - Full `check.ps1`: `ALL GREEN (Rust tests: 284, Kotlin tests: 454)`.
- Decisions:
  - Passed `&empty` `Host` for indices `0..shell::FULL_PLAYER` inside `App::accessibility` when `full_player_open` is true, keeping UIA `target.area` indices stable without exposing hidden sidebar/page nodes.
  - Made `FullPlayer`'s root container solid to hit-testing via `.background(Color::argb(0x0000_0000))` and pushed a focus trap on `shell::FULL_PLAYER` so neither mouse nor Tab leaks underneath.
- Unsure:
  - `yd-app/src/app.rs` (`App::input` manual lyrics scroll detection): detects manual scroll by checking `Input::Wheel | Input::Move` delta `> 1.0` DIP against `last_lyrics_scroll`; worth verifying with a real mouse wheel & smooth-scroll glide on screen that glide inertia does not immediately re-trigger after clicking `"Follow the song"`.
  - `yd-app/src/app.rs` (`App::tick` word-by-word partial rect damage): `hosts[shell::FULL_PLAYER].invalidate()` rebuilds the node tree when a word lights up, then calls `cx.invalidate_rect` on only the active line & karaoke strip rects; because `FULL_PLAYER`'s node tree is small, rebuilding takes < 1 ms, though real live word-synced songs should be observed on screen.
- Not done or not tested: measuring live CPU with active word-by-word synced lyrics (seeded offline Opus tracks have `lyrics: not_found`); live visual/mouse/keyboard verification on screen.
- Existing tests changed: none.


### R6.1 Settings frame, Appearance and Content (commit 57140653)
- Done when:
  - Compared against `ui/settings/{SettingsScreen,SettingsRows,AppearanceSettings,ContentSettings}.kt` and `youtube/ContentLocaleData.kt`:
    - Built `yd-app/src/settings/{mod,rows,appearance,content,tests}.rs`: 180 dp left page rail listing all 9 `SettingsPage` tabs + per-page keyed max-640 dp scrollable right panel; Appearance (`appLanguage`, `darkMode`, `pureBlack`, `dynamicTheme`, `disableBlur`, `blurRadius` slider `4..=40 dp` disabled when blur off and saved on release via `Response::slid`, `quickPicksDisplayMode`, `disableAnimations`) and Content (`contentLanguage` 41 languages, `contentCountry` 35 countries, `hideExplicit`, `hideVideo`, live `library::Watch::BlockedArtists` + Unblock button).
    - Made `yd-ui/src/popup.rs::MenuStack::build_nodes` wrap overflowing menus (> window height - 16 dp) in `Node::scroll` so 30–41 item language/country pickers scroll cleanly inside the window.
    - Fixed `yd-ui/src/controls.rs::setting_texts` text width so CJK descriptions do not wrap prematurely.
  - Pictures compared & inspected via `compare.ps1`: opened `settings-appearance`, `settings-content`, `language-arabic`, and `language-chinese`. All 4 match 1.5.0 closely in layout, spacing, Arabic RTL mirroring, and Chinese CJK typography (minor expected diffs: Rust lists all 9 settings pages including Account/Storage/Integration and News in the sidebar, and shows the full player bar).
  - Unit & brain round-trip tests pass: `settings::tests::settings_frame_appearance_and_content_rows_emit_expected_actions` and `SettingsTopicTest.appearanceAndContentSettingsRoundTripThroughBrain` (writes all 12 Appearance & Content keys to the brain and verifies every value comes back on the `settings` topic).
  - Full `check.ps1`: `ALL GREEN (Rust tests: 285, Kotlin tests: 455)`.
- Decisions: kept `language_setting` and `theme_choices` as standalone reusable functions in `settings/appearance.rs` so R6.6 first-run setup reuses them directly.
- Unsure:
  - `yd-ui/src/popup.rs` (`MenuStack::build_nodes` scrollable menus): scrolling a 40-item dropdown with mouse wheel and arrow keys has not been tried live on screen.
  - `yd-app/src/player/full.rs` (spotted during shot debug): in Arabic RTL, the `ExpandMore` close button at top-right of `FullPlayer` sits near the fixed top-right window dots; worth revisiting before Gate B.
- Not done or not tested: dragging the blur slider or picking from the 41-language dropdown with a real mouse on screen.
- Existing tests changed: none.


### R6.2 Player and Lyrics settings (commit 64a7b85a)
- Done when:
  - Compared against `ui/settings/{PlayerSettings,LyricsSettings}.kt`, `sponsorblock/SponsorBlockModels.kt`, `lyrics/LyricsProviders.kt`, `player/AudioOptions.kt`, and `settings/PreferenceKeys.kt`:
    - Built `yd-app/src/settings/player.rs` (`build_player`, `normalize_sponsorblock_url`, `SPONSORBLOCK_CATEGORIES`): audio quality (disabled under `networkMetered`), low data mode, audio normalization, skip silence, crossfade (`0/3/5/8/12 s` on `desktopCrossfadeSeconds`), endless play (`autoLoadMore`), auto-skip on error, persistent queue, SponsorBlock toggle + 9 category chips (`sponsorBlockCategories` string set) + validated HTTPS API URL field (`sponsorBlockApiUrl`, saving `null` when equal to default), pause listen history + history duration (`5..60 s`), pause search history + Clear search history confirm dialog.
    - Built `yd-app/src/settings/lyrics.rs` (`build_lyrics`, `deserialize_provider_order`, `move_provider_order`): karaoke strip toggle, 6 lyrics providers with enable toggles & Up/Down priority buttons (`lyricsProviderOrder` with legacy migration), 5 romanization toggles, translate toggle + `services::Ask::TranslatorLanguages` target picker (`translatorTargetLang`), queue lyrics preloading toggle & `1..=10` count chips (`preload_queue_lyrics_enabled`, `queue_lyrics_preload_count`).
    - Added reusable `setting_field` helper in `settings/rows.rs`.
  - Pictures compared & inspected via `compare.ps1`: opened `settings-player` and `lyrics-settings`. Both match 1.5.0 closely in row order, chip states, SponsorBlock URL field, provider switch & arrow alignment, and spacing.
  - Unit & real-brain round-trip tests pass: `settings::tests::player_and_lyrics_settings_rows_emit_expected_actions_and_validate_rules` and `SettingsTopicTest.playerAndLyricsSettingsRoundTripThroughBrain` (caught and fixed 5 exact `PreferenceKeys.kt` wire names: `networkMetered`, `desktopCrossfadeSeconds`, `enableLrclib`, `preload_queue_lyrics_enabled`, `queue_lyrics_preload_count`; writes all 31 Player & Lyrics keys and reads every one back from the brain).
  - Full `check.ps1`: `ALL GREEN (Rust tests: 286, Kotlin tests: 456)`.
- Decisions: kept SponsorBlock API URL live-saved while typing valid HTTPS URLs (and saving `null` for the default URL) matching `PlayerSettings.kt::SponsorBlockServer`.
- Unsure: `yd-app/src/settings/player.rs::normalize_sponsorblock_url` validates HTTPS syntax in Rust without a full RFC 3986 URI parser; handles host/port/IPv6/userinfo/query/fragment/whitespace rejection cleanly.
- Not done or not tested: typing a custom SponsorBlock URL and reordering lyrics providers live on screen.
- Existing tests changed: updated `shot::tests::a_page_that_cannot_be_drawn_yet_writes_nothing` to use `"no-such-page-yet"` now that `"settings-player"` is implemented.


### R6.3 Network and Storage settings (commit 69541fe3)
- Done when:
  - Compared against `ui/settings/{NetworkSettings,NetworkForm,StorageSettings,AppStorage}.kt`, `network/NetworkConfig.kt`, and `ui/images/Images.kt`:
    - Built `yd-app/src/settings/network.rs` (`NetworkForm`, `NetworkValues`, `build_network`): buffered until Apply; Proxy toggle, HTTP/SOCKS5 type chips, host + 5-digit port, username + secret password field, DoH toggle (warning when proxy is also on), Cloudflare/Google/AdGuard/Quad9/Custom provider chips + Custom HTTPS URL field, incomplete validation & `"Saved"` status. Typed `proxyPassword` goes to the brain once on Apply (`take_password`) and is wiped immediately from Rust memory (and also wiped on leaving Network settings via `wipe_password`); `Debug` omits password.
    - Built `yd-app/src/settings/storage.rs` (`size_text`, `build_storage`) and `yd-win/src/shell.rs::open_folder`: watches `services::Watch::Storage` while on Storage; Downloaded songs space/quality/`downloadLikedSongs`/Remove all confirm; Image cache usage/`maxImageCacheSize` (`128..1024 MB` + restart note when saved != active limit)/Clear image cache confirm (`covers::Command::ClearPictures` + `pictures.trim`); Data folder path + `Open folder` (`ShellExecuteW` `"explore"` on verified directory only).
  - Pictures compared & inspected via `compare.ps1`: opened `settings-900` (Network) and `settings-storage` (Storage). Both match 1.5.0 closely (on `settings-900`, the saved password box intentionally stays empty rather than holding literal dots in Rust because `proxyPassword` never leaves the brain).
  - Unit & real-brain round-trip tests pass: `settings::tests::network_form_wipes_password_and_storage_settings_emit_expected_actions` and `SettingsTopicTest.networkAndStorageSettingsRoundTripThroughBrainAndKeepPasswordSecret` (verifies all 11 non-secret Network & Storage keys round-trip, `secretsSet.proxyPassword == true`, and `"top-secret-pw"` never appears in topic output or `yuma.log`).
  - Full `check.ps1`: `ALL GREEN (Rust tests: 287, Kotlin tests: 457)`. (First Gradle run hit an unrelated intermittent race in existing `ServiceTopicsTest.everyServiceTopicAnswers` line 176; immediate re-run passed all 457 Kotlin tests.)
- Decisions: kept `NetworkApply` sending individual `Command::Set` messages using existing brain wire commands without altering brain wire schema.
- Unsure: `yd-app/src/app.rs` (`Act::NetworkApply`): sending 8–9 sequential `Command::Set` messages triggers `NetworkConfig` rebuild per changed key in the brain (noted in session 2 handover); fast and safe offline, worth checking on a real proxy connection in Phase 7.
- Not done or not tested: clicking `Open folder` in File Explorer on screen; applying a live proxy or DoH server against real network traffic.
- Existing tests changed: none.


### R6.4 Accounts, sync and tokens (commit b66b0194)
- Done when:
  - Compared against `ui/settings/{AccountSettings,SyncSettings,TokenSettings}.kt` and `brain/topics/ServiceTopics.kt`:
    - Built `yd-app/src/settings/account.rs` (`avatar`, `build_accounts_page`, `build_token_section`, `signin_busy`, `signin_progress`, `signin_problem_text`) and `DialogState::{Alert, PasteCookie, ChooseSyncPlaylists}` in `pages/menus.rs`.
    - Removed the JCEF browser download question completely (Rust uses Windows WebView2; `Act::BrowserSignIn` is a placeholder notice until R7.1).
    - Wired global `SIGNIN = 17` watch, YouTube account rows (active + saved accounts), Switch/Sign out/Remove account confirms, Paste cookie dialog (wipes typed cookie immediately on submit and redacts `Debug`), library sync toggle/Sync now/Choose playlists dialog/running progress/done summary (reading uppercase `LIKED_SONGS`/`LIBRARY_SONGS`/`ALBUMS`/`ARTISTS`/`PLAYLISTS` brain keys), and PO Token switches (`webClientPoTokenEnabled`, `useVisitorData`).
  - Pictures compared & inspected via `compare.ps1`: opened all 6 (`account-signed-out`, `account-signed-in`, `account-two`, `account-synced`, `account-choose-playlists`, `settings-po-token`) — all 6 match 1.5.0 closely.
  - Unit & real-brain round-trip tests pass: `settings::tests::accounts_sync_tokens_and_secret_cookie_dialog_work_without_browser_download_prompt` and `SettingsTopicTest.tokenSettingsRoundTripThroughBrain`.
  - Full `check.ps1`: `ALL GREEN (Rust tests: 288, Kotlin tests: 458)`. (Note: an earlier Gradle run hit the same pre-existing intermittent race in `ServiceTopicsTest.everyServiceTopicAnswers` line 176; fixed uppercase `LIKED_SONGS` key matching before the final green run.)
- Decisions: kept `Act::BrowserSignIn` showing a concise notice until R7.1 replaces `SignInBrowser.open` with WebView2 (calling the brain stand-in now would hit `TODO()`).
- Unsure: `yd-app/src/settings/account.rs` (`signed_in_row`): `AccountRow` on the wire does not carry a `signedInWithCookie` vs browser flag, so it currently displays `"Signed in with a pasted cookie"`; revisit in R7.1 when browser sign-in is wired.
- Not done or not tested: real YouTube sign-in, account switching, or live library sync (deferred to R7.1 / owner check).
- Existing tests changed: none.


### R6.5 Spotify, playlist copy, Last.fm and ListenBrainz (commit c92b7a78)
- Done when:
  - Compared against `ui/settings/{SpotifySettings,PlaylistCopyDialog,ScrobbleSettings}.kt` and `brain/topics/ServiceTopics.kt`:
    - Built `yd-app/src/settings/integrations.rs` (`ScrobbleForm`, `build_integrations`, `LastFmNote`, `ListenBrainzNote`) and `DialogState::{SpotifyPlaylists, PlaylistCopy}` in `pages/menus.rs`.
    - Wired `services::Watch::Scrobble` while on `SettingsPage::Integrations`, `services::Watch::PlaylistCopy` while `DialogState::PlaylistCopy` is open, `Ask::{SpotifyPlaylists, LastFmStart, LastFmFinish, ListenBrainzConnect}` (opening Last.fm auth URL via `yd_win::shell::open_https`), and `Command::{SpotifySignOut, LastFmKeys, LastFmSignOut, ListenBrainzSignOut, CopyStart, CopyRetry, CopyDismiss}`.
    - Secret handling: Last.fm API key, API secret, and ListenBrainz token use secret input boxes, are omitted from `ScrobbleForm`'s `Debug`, and are wiped immediately from Rust memory on send or on leaving `SettingsPage::Integrations`.
  - Pictures compared & inspected via `compare.ps1`: opened all 6 (`spotify-signed-out`, `spotify-signed-in`, `spotify-playlists`, `spotify-playlists-failed`, `playlist-copy-choose`, `playlist-copy-report`). All 6 match 1.5.0 closely (noted: `spotify-playlists` shows `"Copy to a playlist"` buttons as real 1.5.0 does when `copy != null`, and `playlist-copy-report` replaces rather than stacks over `Spotify playlists`).
  - Unit & real-brain round-trip tests pass: `settings::tests::spotify_playlist_copy_and_scrobbling_wipe_secrets_and_emit_expected_actions` and `SettingsTopicTest.scrobbleSettingsRoundTripThroughBrain` (all 6 scrobble keys round-trip through the brain).
  - Full `check.ps1`: `ALL GREEN (Rust tests: 289, Kotlin tests: 459)`. (First Gradle run hit the same pre-existing intermittent race in `ServiceTopicsTest.everyServiceTopicAnswers` line 176; immediate re-run passed all 459 Kotlin tests.)
- Decisions: replaced `DialogState::SpotifyPlaylists` with `DialogState::PlaylistCopy` on clicking `"Copy to a playlist"` (sending `CopyDismiss` on open and close) rather than supporting stacked nested dialogs, matching `Overlays`'s single-dialog model cleanly.
- Unsure: `yd-app/src/settings/integrations.rs` (`build_lastfm_section`): because `ScrobbleValue` sends `lastFmKeys: bool` (never the raw key/secret), `Connect to Last.fm` is enabled whenever `last_fm_keys == true` and both input drafts are empty; if the user starts typing new keys, they click `Save keys` first (which wipes the drafts and re-enables Connect). Worth trying with real Last.fm & ListenBrainz accounts on screen.
- Not done or not tested: live Spotify sign-in, live playlist copy, live Last.fm browser auth, and live ListenBrainz scrobbling.
- Existing tests changed: none.


### R6.6 Updates, About, first-run setup, update banner & Phase 6 key coverage
- Done when:
  - Compared against `ui/settings/{AboutSettings,AboutCredits,UpdateSettings}.kt`, `ui/setup/SetupScreen.kt`, `ui/update/UpdateBanner.kt`, and `Main.kt`:
    - Built `yd-app/src/settings/about.rs`: Updates (`desktopUpdateCheck`, `Ask::UpdateCheck`), About (bundled `yuma_app_icon.png` at 80×80, version, `"Unofficial, not affiliated with YouTube, Google or Spotify."`, bundled GPL-3.0 licence dialog via virtualized `Node::list`, source link `https://github.com/Riekie3/Yuma-Desktop`, all 8 credits including YumaPlayer, ArchiveTune, Metrolist and SimpMusic, team chips, bundled `contributors.json` filtered without bots, and all Kotlin/Java + new Rust crates (`windows-rs`, `windows-core`, `serde`, `serde_json`, `jni-sys`, `image-webp`, `roxmltree`, `accesskit`, `accesskit_windows`, `webview2-com`, `embed-resource`) + WebView2 with licences), and slim top-of-page `UpdateBanner` (`UPDATE = 18` global watch, Download via `open_https`, Dismiss via `UpdateDismiss`).
    - Built `yd-app/src/settings/setup.rs`: 3-step `SetupScreen` (Welcome + `appearance::language_setting` + disclaimer, Looks + `appearance::theme_choices`, Sign-in + `account::build_account_section`), shown on interactive first run when `onboarding_completed != true` and skipped for unattended runs (`--steps`, `--play`, `--fixtures`, `--gallery`).
    - Extended `yd-ui/src/decode.rs::decode_bytes` to decode in-memory PNG/JPEG via WIC in addition to WebP, and gave `yd-ui/src/popup.rs::dialog_node`'s scrim `.named("Close")`.
    - Fixed `SIGNIN` topic handler in `app.rs` so an initial `"failed"` fixture on attach does not pop up an unsolicited Alert dialog at startup.
  - Pictures compared & inspected via `compare.ps1`: opened all 6 (`about-credits`, `about-licence`, `settings-about-900`, `setup-welcome`, `setup-theme`, `setup-sign-in`). First look caught blank PNG app icon and right-aligned `Next` button sitting next to dots; fixed both and verified all 6 now match 1.5.0 closely (minor expected diffs: wrapped setup subtitles align left inside their centered text box; Rust's 3 window dots appear at top-right).
  - Phase 6 key coverage script & test: `desktop/rust/tools/settings_keys.ps1` and `settings::tests::every_kotlin_settings_key_has_a_rust_settings_row` verify **64/64** Kotlin settings keys (`ui/settings/*.kt`, `ui/setup/*.kt`, `LyricsProviders.kt`) have a row in Rust (0 missing).
  - Unit & real-brain round-trip tests pass: `settings::tests::updates_about_banner_and_first_run_setup_emit_expected_actions`, `every_kotlin_settings_key_has_a_rust_settings_row`, and `SettingsTopicTest.updatesAndOnboardingSettingsRoundTripThroughBrain`.
  - `tools/names.ps1`: `ALL UIA NAMES OK` (108 shell UIA nodes including live `UpdateBanner`, 0 unnamed clickable controls).
  - Full `check.ps1`: `ALL GREEN (Rust tests: 291, Kotlin tests: 460)`.
- Decisions:
  - Embedded `LICENSE`, `.github/contributors.json`, and `yuma_app_icon.png` into `yd-app` at compile time (`include_str!`/`include_bytes!`) so About works offline and in standalone builds with zero runtime file lookups.
  - Reused `shell::FULL_PLAYER` area slot for `SetupScreen` via `State::full_screen_covered()`, keeping `shell::AREAS = 7` and hiding underlying shell pages from layout, paint, input and UIA while setup is open.
- Unsure:
  - `yd-app/src/app.rs` (`Ready` -> `open_setup`): `SetupScreen` skips unattended runs (`--steps`, `--play`, `--fixtures`, `--gallery`); verify interactively on a fresh `--data` folder on a real screen that all 3 steps, language dropdown, theme live preview, and Finish/Skip behave smoothly.
  - `yd-app/src/settings/about.rs` (`OPEN_SOURCE_PARTS`): check licences of every transitive/direct Rust crate again before final release in Phase 8.
- Not done or not tested: clicking `Source code`, credit links, contributor chips, or `UpdateBanner` Download in a real browser; walking through first-run setup on a real screen.
- Existing tests changed: none.
