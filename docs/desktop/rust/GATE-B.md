# Gate B: the whole rebuild

## The review (Claude Opus 5.6, 2026-12-31)

**Advice: go on to the owner's own checks. Not a release yet:** no person has used the program with
a real account, and the installer has never been run.

Checked: the changed files (only the allowed folders), the eight bridge rules, every stand-in
against the file it replaces (same steps and limits), the traps of plan section 7, all 67 pairs of
pictures, and the measurements again. What was found, all fixed on the branch:

| Found | Fix |
|---|---|
| A graphics reset (Win+Ctrl+Shift+B) or another helper of the browser ending closed a sign-in half-way | only the page's or the whole browser's end counts |
| The final build would have kept the preview's title and its **empty** data folder: every 1.5.0 user would have started without library and sign-in | the `final-identity` build uses `Yuma Desktop` and `%APPDATA%\YumaDesktop`, and stops with an error rather than use another folder |
| Cut, Copy, Paste, Select all were English in every language | 27 languages, the words 1.5.0 shows |
| Sliders: wrong colour for the unfilled part (settings, song position, volume); the settings one had round inner ends and no end dot | as 1.5.0 |
| Dialogs were 520 wide at most, 560 in 1.5.0; the empty queue's text was too small | as 1.5.0 |
| A blur value outside 4 to 40, edited by hand, was used as it was | kept within 4 to 40, as 1.5.0 |

**Final settings:** `Final` in `installer/YumaDesktop.iss` and the program's feature
`final-identity` were two switches, and `tools/package.ps1` never set the second one. The script now
reads `Final` and sets the feature with it, so it is one switch again (still off; a final package was
not built). A final program opens the real library: try it with `--data <new folder>`.

**Measured again** with the fixed program (`measure.ps1 -Files`, 60 s per state, hidden, silent,
local files):

| Measure | Working set (private bytes) | Processor, of a core | Target | Met? |
|---|---|---|---|---|
| Start page | 132 MB (201) | 0.22 % | ≤ 130 MB | **no, by 2 MB** (126 before) |
| Playing | 138 MB (209) | 1.53 % | ≤ 170 MB, ≤ 2.5 % | yes |
| Paused | 138 MB (209) | 0.25 % | about 0 | yes |
| After 15 skips, playing | 143 MB (213) | 2.03 % | ≤ 190 MB, ≤ 2.5 % | yes |
| Playing, minimised | 143 MB (213) | 1.12 % | ≤ 1.5 % | yes |
| Window shown (middle of 5) | 0.35 s | | ≤ 0.7 s | yes |

Both the memory on the start page and the processor move a little from run to run, around their
targets. There was no "Audio device underrun" in this run.

`check.ps1` after the fixes: `ALL GREEN (Rust tests: 320, Kotlin tests: 474)`. Packed again: unpacked
95.4 MB, installer 66.6 MB (targets 120 and 90).

**Not checked by the review:** the one-hour run was not repeated; Home's first scroll needs the
screen; nothing was streamed from YouTube; no real account; the installer was built, not run. The
parity lines marked only `test` rest on made-up data.

The rest of this file is session 25's report; where it differs, this section is right.

Written 2026-12-31 in session 25. Branch `rust-rebuild`. Nothing is released, `main` is untouched,
nothing was installed. All checks of this session ran hidden and silent.

## Results

- **The rebuild is complete up to the review.** `check.ps1`: `ALL GREEN (Rust tests: 316, Kotlin tests: 474)`.
- **Installer (R8.5):** built, not installed. Unpacked 95.4 MB (156 files), installer 66.6 MB. The
  unpacked folder started from another place (a folder name with accents and Japanese) with a new
  data folder, found its own Java and sound library, and added nothing to its own folder. A release
  build refuses `--silent`, so it was started on a hidden desktop with only `--data`; on a new
  data folder nothing plays.
- **Final settings:** one switch (`Final` in `installer/YumaDesktop.iss`), off. With it on, the
  script compiles; it was never run.
- **Data:** 1.5.0 wrote a library (likes, a playlist, speed dial, queue), the Rust build opened it,
  played, liked a song and closed, and 1.5.0 opened it again: the new like, the playlist, the
  speed dial and the queue place were all there, no errors. Made-up songs and local files, no
  account.
- **Speed and size (R8.6):** most targets met. Processor while playing is 2.52 % against 2.5
  (a miss by 0.02), and Home's first scroll was not measured. Table below.
- **Main:** `origin/main` holds nothing that the branch does not, so there was nothing to merge.

## Numbers next to the plan's section 1

Both apps built from this tree, measured 2026-12-31 on the same PC, hidden desktop, silent, the same
5,000 made-up songs and 30 local Opus files, 120 s per state. The steps were as alike as the two
apps allow, not identical: 1.5.0 was driven by its own test steps (`playdownloads`, songs jumped to
their end for the 15 skips), the new one by `tools/measure.ps1 -Files` (pressing Next). The songs
are local, so nothing was streamed. The PC was not guaranteed free.

| Measure | 1.5.0 today | New | Target | Met? |
|---|---|---|---|---|
| Memory, start page | 253 MB (private bytes 385) | 126 MB (197) | ≤ 130 | yes |
| Memory, playing | 279 MB (420) | 141 MB (215) | ≤ 170 | yes |
| Memory, paused | 276 MB (418) | 141 MB (214) | | |
| Memory after 15 skips | 282 MB (424) | 145 MB (217) | ≤ 190 | yes |
| Memory, minimised | 281 MB (423) | 145 MB (219) | | |
| Growth in 1 hour of playing (private bytes, minute 5 → 60) | 5 MB (422 → 427) | 4 MB (214 → 218) | ≤ 15 MB | yes |
| Processor, playing, visible | 3.75 % of a core | 2.52 % (1.64 after the skips) | ≤ 2.5 % | **no, by 0.02** |
| Processor, playing, minimised | 2.28 % | 1.22 % | ≤ 1.5 % | yes, today |
| Processor, paused | 0.016 % of the PC | 0.018 % of the PC | about 0 | about the same as 1.5.0 |
| Window shown (middle of 5 starts) | 2.08 s | 0.54 s | ≤ 0.7 s | yes |
| Home, first scroll, time over 17.5 ms | 10 to 12 % (plan) | **not measured** | ≤ 2 % | **needs the screen** |
| Installed size | 303.9 MB (≈ 367 with the quick-start file) | 95.4 MB | ≤ 120 | yes |
| Sign-in browser in the data folder | 415 MB (plan) | 0 | 0 | yes (made-up sign-in) |
| Installer | 156 MB (documented, not rebuilt) | 66.6 MB | ≤ 90 | yes |

On the growth line: the plan's measure is the private working set, but Windows took pages back from
both apps during the hour (1.5.0 281 → 131 MB, new 143 → 75 MB), so it cannot show growth. The line
uses private bytes instead. From minute 1 it is 10 MB for the new one (208 → 218). Both were still
playing at the end.

The logs of both apps have the same warnings about related songs and similar artists (made-up song
ids). The new one also logged one "Audio device underrun" in the first minute of the hour, silent
and on a hidden desktop; it is worth listening for.

Read the processor lines with care: they move from day to day. Session 23 measured 3.8 % playing and
2.6 to 3.0 % minimised with the old sound library, later runs were under both targets with old and
new alike. Today's 2.52 % is not a clear pass, and the minimised pass is not proven for every day.

## Parity (plan section 9)

`script` = a script of this session showed it. `test` = an automatic test that ran today
(`check.ps1`, made-up data). `picture` = old and new pictures compared by eye today (67 pairs).
`needs-owner-check` = only a person at the PC with real accounts, sound or screen can show it.

### Playing

| Item | Status |
|---|---|
| Search and play | test; needs-owner-check with real YouTube |
| Pause, next, previous, seek, volume | script (pause, next, seek), test (previous, volume) |
| Shuffle, repeat | test |
| Queue: reorder, remove, play next | test |
| Never-ending play | test |
| Crossfade | test |
| Speed, sleep timer | test |
| Volume levelling, skip silence | test |
| SponsorBlock | test |
| Auto-skip on error | test |
| Disliked songs skipped | test |
| Media keys and overlay | script (Windows' entry read back); needs-owner-check (real keys, the overlay) |
| Queue restored at start | script, test |

### Pages

| Item | Status |
|---|---|
| Home: chips, quick picks (all modes), shelves | picture, test |
| Search: suggestions, tabs, history | test |
| Album, artist, playlist (YouTube, own, Spotify) | picture, test |
| Artist items | test |
| Explore, charts, new releases | picture, test |
| Moods | test |
| Library: every tab, sort, filter, tags, speed dial, pins | picture, test |
| Liked, disliked, blocked artists | picture (disliked), test |
| Downloads | test, script (playing what is downloaded) |
| History | test |
| Stats, Year in Music | picture, test |
| News | picture |

### Lyrics

| Item | Status |
|---|---|
| Synced, plain, word by word | picture, test |
| Click to seek | test |
| Translation, Latin letters | test (made-up services); needs-owner-check with real ones |
| Karaoke strip, full player | picture, test |

### Accounts

| Item | Status |
|---|---|
| Sign in | script (made-up sign-in pages); **needs-owner-check** (never tried for real) |
| Several accounts, sign out | test; needs-owner-check |
| Paste cookie | picture (the row), test (a bad cookie is refused); needs-owner-check with a real one |
| Spotify | test, picture; needs-owner-check |
| Sync and write back | test (made-up service); needs-owner-check |
| Last.fm, ListenBrainz | test (made-up services); needs-owner-check |
| Playlist copy | test, picture; needs-owner-check |
| Tokens | test; made once for real in session 21, but no song was played with them: needs-owner-check |

### Settings

| Item | Status |
|---|---|
| Every row on every page, live | script (all 64 settings have a place), test, picture; needs-owner-check for "live" by hand |
| First run | picture, test |
| Proxy, DNS | test (proxy; DNS settings are saved and passed on); DNS over HTTPS itself not tried |
| Storage | picture, test |
| Update check | test |
| About with credits and licence | picture |

### Window

| Item | Status |
|---|---|
| Move, snap, maximise, resize, minimise | test; script (minimise); needs-owner-check |
| 100, 125, 150, 200 % scale | test; needs-owner-check |
| Second screen | needs-owner-check |
| Light, dark, black, colour from cover | picture (light, dark), test |
| Glass and flat | picture, test |
| No graphics chip | script (`trouble.ps1 -Software`), test |
| Display reset | test (a lost device draws the same picture); needs-owner-check |
| Sleep and wake | script (the wake message), test; needs-owner-check (a real sleep) |
| Sign-out of Windows saves the queue | test (the messages); needs-owner-check |

### Quality

| Item | Status |
|---|---|
| All shortcuts | test |
| Keyboard only | test; needs-owner-check |
| Narrator reads names | script (no control without a name); needs-owner-check with Narrator |
| Chinese typing | test; needs-owner-check with a real input method |
| Right-to-left languages | test, picture (Arabic) |
| Targets of section 1 | script: the table above, with its miss |
| Data of 1.5.0 opens, and 1.5.0 opens it again | script |

Nothing in the list is `missing`.

## Differences from 1.5.0

- The Spotify copy also looks among YouTube Music's videos for a song it does not find among the
  songs (added after the review, at the owner's request; tested with made-up results only).
- The lyrics panel lights word by word when the song has word times; 1.5.0 lights whole lines.
- At the smallest window (900 px) the player bar cuts the song title very short ("Song...").
- A new error window, with English sentences only.
- The sign-in window uses the app's proxy. A SOCKS proxy with a password cannot work in it, a wrong
  HTTP proxy password leaves the browser's own box, cookies are read every second, and there is no
  sentence of its own when WebView2 is missing. No browser is downloaded and no question asked.
- After a sleep the song is asked for again instead of waiting for it to fail.
- Windows gets the song's cover from this PC instead of fetching it itself.
- The sound library fetches with its own connection code and Windows' encryption, and logs three
  harmless "option not found" warnings at start.
- Shadows and letter smoothing look slightly different; the three window dots and all player bar
  buttons are always shown; chip borders are a little brighter; scrollable pages show a thin bar;
  two Year in Music cards have flat left-to-right colours; the search box is outlined, not a filled
  pill.
- About lists the libraries the new program ships.
- While it is a preview: its own name and data folder (`%LOCALAPPDATA%\YumaDesktop-RustDev`).

## Risks

- No script has streamed a YouTube song with the final program and the small sound library. The
  owner listened once ("library sounds fine").
- No real sign-in, Spotify or Last.fm was ever tried.
- Apart from that listening check, no person has used the window with a mouse and keyboard.
- The installer has never been run. The final switch's removal of 1.5.0 is untested: try it on a
  PC or a virtual machine where losing the install does not matter, before any release.
- Where a release gets `libmpv-2.dll` is not decided. The choices are in
  [LIBMPV.md](LIBMPV.md): the release workflow builds it again, it is attached to the 2.0.0 release,
  or the owner keeps a copy. The built file on GitHub expires on 2027-03-30.
- 1.5.0's update check only opens the release page, so people update by installing.
- Two tests have failed once and passed on the next run (`libraryAlbumAndArtistCardsCarrySavedState`,
  `everyServiceTopicAnswers`).
- `DECISIONS.md` still says the small libmpv was not done.

## What the owner checks

Use a separate data folder, so the installed Yuma Desktop is not touched. In PowerShell:

```powershell
& "D:\Rie\Claude\Yuma Desktop\desktop\rust\target\release\YumaRust.exe" --data "$env:TEMP\yuma-gateb-check"
```

1. Play songs from Search (WARP on if the network blocks YouTube Music); let one run into the next.
2. Scroll Home the first time after starting: it should be smooth.
3. Drag, snap, maximise and resize the window; try it on a second screen and at another scale.
4. Type Chinese into Search with the input method.
5. Press the keyboard's media keys with the window minimised, then sleep the PC and wake it.
6. Press Win+Ctrl+Shift+B while it plays: the window should draw again.
7. Turn Narrator on and tab through the player bar.
8. Sign in, add a second account, sign out, and sign in to Spotify (steps in the hand-over from
   session 21 in [PROGRESS.md](PROGRESS.md)).
9. Minimise while playing and use the PC as usual: the music must not stutter.
10. Sign out of Windows while it plays, sign in again and start it: the queue should be there.
11. Install the preview, start it, then uninstall it (Windows may warn: it is not signed). The file:

```powershell
explorer "D:\Rie\Claude\Yuma Desktop\desktop\rust\target\package"
```

12. Decide where a release gets `libmpv-2.dll` (see Risks).
