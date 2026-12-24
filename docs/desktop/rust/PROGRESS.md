# Rust rebuild: progress

Branch `rust-rebuild`. Plan: [PLAN-RUST-REBUILD.md](../PLAN-RUST-REBUILD.md). Steps: [RUST-BUILD.md](../RUST-BUILD.md). Keep these headings.

## Handover

**Next: session 1, step R0.1.** Nothing is built yet. The proof in [`bridge-example/`](bridge-example/) works (2026-12-25).

## Steps

Status: `todo`, `doing`, `done`, `blocked`, `needs-owner-check` (built and tested as far as possible; a person must look).

| Session | Step | Name | Status | Date | Notes (what was checked, what was seen) |
|---|---|---|---|---|---|
| 1 | R0.1 | Both halves build together | done | 2026-12-25 | Proof run first: `RESULT failed=0`. Clean export of the tree: `:brain:stage` (75 jars, 37 MB Java) and `cargo build --workspace` work; `YumaRust.exe` shows Yuma Desktop, Rie, 2.0.0, manifest inside; old `:app:compileKotlin` still works. Database layout equals the app's (`SchemaTest`). The staged brain run by the proof program: start, echo, database, encryption ok; **play not verified from the staged folder** (YouTube answered "confirm you're not a bot" for that song; not retried) |
| 1 | R0.2 | Checks | done | 2026-12-25 | `check.ps1`: `ALL GREEN (Rust tests: 0, Kotlin tests: 404)`; seen to fail with a badly formatted Rust file and with a broken Kotlin test. 403 linked tests + `SchemaTest`. Left out: see below. `:brain:networkTest` exists and was not run |
| 1 | R0.3 | Reference pictures and made-up answers | todo | | |
| 2 | R1.1 | ★ Start and stop | todo | | |
| 2 | R1.2 | ★ The bridge | todo | | |
| 2 | R1.3 | Settings, theme, notices | todo | | |
| 3 | R1.4 | ★ Player and queue | todo | | |
| 3 | R1.5 | Home, search, online pages | todo | | |
| 4 | R1.6 | Library, history, stats, downloads | todo | | |
| 4 | R1.7 | Lyrics, accounts, services | todo | | |
| 4 | R1.8 | Pictures | todo | | |
| 5 | R2.1 | Colours, fonts, texts | todo | | |
| 5 | R2.2 | ★ The window | todo | | |
| 6 | R2.3 | ★ Nodes and layout | todo | | |
| 6 | R2.4 | Painting | todo | | |
| 7 | R2.5 | Pictures, colour from the cover, glass | todo | | |
| 7 | R2.6 | ★ Mouse, keyboard, movement | todo | | |
| 8 | R2.7 | The shell | todo | | |
| 8 | R2.8 | ★ The first real run | todo | | |
| 8 | R2.9 | WebView2, first try | todo | | |
| | **Gate A** | Opus review | todo | | |
| 9 | R3.1 | ★ Text boxes | todo | | |
| 9 | R3.2 | ★ Long lists | todo | | |
| 10 | R3.3 | Buttons and friends | todo | | |
| 10 | R3.4 | Menus, dialogs, tips, notices | todo | | |
| 10 | R3.5 | Screen readers | todo | | |
| 11 | R4.1 | Song row, cards, shelves, their right-click menus, page headers and action buttons | todo | | |
| 11 | R4.2 | Home | todo | | |
| 12 | R4.3 | Search | todo | | |
| 12 | R4.4 | Album, artist, artist items | todo | | |
| 13 | R4.5 | Playlists | todo | | |
| 13 | R4.6 | Explore, charts, new releases, moods and genres | todo | | |
| 14 | R4.7 | Library | todo | | |
| 14 | R4.8 | Playlists tab, tags, speed dial, pins, dialogs | todo | | |
| 15 | R4.9 | Downloads | todo | | |
| 15 | R4.10 | History | todo | | |
| 16 | R4.11 | Stats and Year in Music | todo | | |
| 16 | R4.12 | News, with its small Markdown reader | todo | | |
| | **Midway check** | Opus review | todo | | |
| 17 | R5.1 | The whole now-playing bar | todo | | |
| 17 | R5.2 | Its menus | todo | | |
| 17 | R5.3 | Queue panel | todo | | |
| 18 | R5.4 | Lyrics panel | todo | | |
| 18 | R5.5 | Karaoke strip | todo | | |
| 18 | R5.6 | Full player | todo | | |
| 19 | R6.1 | Frame with page list, Appearance, Content | todo | | |
| 19 | R6.2 | Player (all sound settings, never-ending play, crossfade, SponsorBlock), Lyrics | todo | | |
| 19 | R6.3 | Network (proxy, DNS), Storage | todo | | |
| 20 | R6.4 | Accounts, sync, tokens. The browser download question is gone; the sign-in button works from R7.1 | todo | | |
| 20 | R6.5 | Spotify and playlist copy, Last.fm, ListenBrainz | todo | | |
| 20 | R6.6 | Updates, About with credits, licences and "unofficial, not affiliated with YouTube, Google or Spotify"; first-run setup; update banner | todo | | |
| 21 | R7.1 | ★ Sign-in | todo | | |
| 21 | R7.2 | ★ Tokens | todo | | |
| 22 | R7.3 | Media keys and overlay | todo | | |
| 22 | R7.4 | Start, second start, end | todo | | |
| 22 | R7.5 | When Windows gets in the way | todo | | |
| 23 | R8.1 | One small jar | todo | | |
| 23 | R8.2 | Java's options | todo | | |
| 23 | R8.3 | Quiet | todo | | |
| 24 | R8.4 | A small libmpv | todo | | |
| 25 | R8.5 | Installer | todo | | |
| 25 | R8.6 | Measure | todo | | |
| 25 | R8.7 | Parity and Gate B | todo | | |
| | **Gate B** | Opus review | todo | | |

## Measurements

| Date | Build | Start page | Playing | After 15 skips | Processor playing / minimised / paused | Window shown | Notes |
|---|---|---|---|---|---|---|---|
| 2026-12-25 | 1.5.0-like release build (Kotlin) | 252 MB | 364 MB | 397 MB | 3 to 7 % / 2.6 % of a core / 0.06 % of the PC | 1.71 s | PERFORMANCE.md |
| 2026-12-25 | example (test page) | 73 MB | 98 MB | | | | one real song, silent |
| 2026-12-25 | example with all real services, Home read | 101 MB | 127 MB | | | | one real song, silent |

## Deviations

(What differs from the plan or from 1.5.0, and why.)

## Blocked

## Needs the owner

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
