# YumaPlayer → Windows desktop (.exe) — review & plan

Source reviewed: https://github.com/MuwMx/YumaPlayer (commit `525b6cf`), 2026-11-29. This repo *is* that code (remote `upstream`) plus our `desktop/` build. Rules for working sessions: `/CLAUDE.md`. Ordered work list: `docs/desktop/TASKS.md`.

> **Where to look:** §3 is the build order (authoritative). §4–§9 record the decisions behind it. If anything disagrees with §3 or `CLAUDE.md`, those win.

## 1. What the app is

- An unofficial **YouTube Music + Spotify hybrid client** for Android (Kotlin, Jetpack Compose, Media3/ExoPlayer, Room, Hilt).
- Rebuilt from ArchiveTune / Metrolist / SimpMusic. Licence **GPL-3.0**.
- Big codebase: **~300,000 lines of Kotlin in 22 Gradle modules**, plus ~3,000 lines of C++.

| Module group | Lines (approx) | Android-bound? | Desktop reuse |
|---|---|---|---|
| `core`, `core:innertube` (YouTube Music API) | 17k | No (pure JVM) | Use as-is |
| `lyrics:*` (6 providers), `lastfm`, `canvas`, `spotifycore`, `flaccore`, `shazamkit` | 15k | No | Use as-is |
| `moriextractor`, `morideobfuscator`, `cipher-api` (stream URL deciphering) | 2k | No | Use as-is |
| `addons` | 2k | Android library, but 0 Android imports | Switch to JVM build |
| `morideobfuscator-quickjs` | 2k | Yes (QuickJS Android binding) | Swap to a JVM JS engine (quickjs-kt JVM or Rhino) |
| `database` (Room) | 5k | Yes | Room 2.8 supports desktop (bundled SQLite) – port |
| `designsystem` (YDS 2.1, Compose) | 16k | Yes | Mostly portable to Compose Multiplatform |
| `core:audio-dsp` (crossfade/automix) | – | Yes (Media3 AudioProcessor) | Rewrite later |
| `app` (screens, playback service, etc.) | **243k** | **1,007 of 1,188 files import Android** | Port screen by screen |

**Good news:** about 35k lines of the networking/data brain already runs on any JVM, and the UI is Compose, which has an official desktop version (Compose Multiplatform). This is a *port*, not a rewrite from zero.

**Hard parts (Android-only, need desktop replacements):**

| Android piece | Used for | Desktop replacement |
|---|---|---|
| Media3 ExoPlayer + MediaSession | Playback, queue, notification | **libmpv via JNA** (default; vlcj is the fallback, chosen by measurement in task 0.6); Windows media keys / SMTC via JNA |
| `core:audio-dsp` | Crossfade, automix, EQ | Phase 7; start with simple crossfade |
| Hilt (DI) | Wiring | Koin (works on desktop) |
| DataStore | Settings | DataStore KMP (works on desktop) |
| WebView | YouTube/Spotify login, PoToken (BotGuard) | KCEF (Chromium for Compose Desktop), **downloaded on demand at first login** so the installer stays small, plus a "paste cookie" fallback |
| WorkManager, DownloadService, SAF | Downloads, storage | Coroutines + plain files |
| Glance widgets, AOD tile, Cast, TV flavour | Android extras | **Drop** |
| `cpp/analyzer` (tempo/beat analysis) | Automix | Recompile for Windows (JNI) later |
| `cpp/pass` (USB DAC, exclusive audio, `store_guard`) | Android USB audio + anti-tamper signature check | **Drop**; maybe WASAPI exclusive later |

**Other findings**

- Several features need private keys that are *not* in the repo (`LASTFM_API_KEY`, `CANVAS_BEARER_TOKEN`, `EXTRACTOR_BEARER`, `TOGETHER_BEARER_TOKEN`, Discord ID). Without our own keys, Last.fm, Spotify Canvas, "Together" and the remote extractor won't work.
- Bleeding-edge toolchain: AGP 9.2, Kotlin 2.4, Compose 1.12-beta, compileSdk 37. Compose Multiplatform must be matched to Kotlin 2.4.
- Unofficial client of YouTube Music / Spotify → breaks when they change APIs, and is against their terms of service. Fine for personal use; risky to distribute widely.
- GPL-3.0 → if we share the .exe, we must publish our desktop source under GPL-3.0 too.
- Reference worth reading: **SimpMusic** (one of its parents) already ships a Compose Multiplatform desktop build — same problems, already solved.

## 2. Options

| Option | Effort | Result |
|---|---|---|
| A. Run the APK in an emulator (BlueStacks etc.) | Hours | Not a real .exe; Windows Subsystem for Android is discontinued (2025) |
| **B. Compose Desktop port reusing the JVM modules → .exe/.msi** | Months (MVP in a few weeks) | Real native-feeling Windows app, same look | 
| C. Rewrite in Electron/web | Longest | Throws away all the Kotlin |

**Chosen: B.** A standalone `desktop/` Gradle build in a fork reuses the pure-JVM modules unchanged and ports UI and playback in phases. The Android app stays untouched so we can keep pulling upstream updates.

**Why a standalone build:** the root build includes `:app`, which needs the Android SDK just to configure. `desktop/settings.gradle.kts` includes only the pure-JVM modules by path (`project(":innertube").projectDir = file("../core/innertube")` etc.) and reads `../gradle/libs.versions.toml` as its version catalog. So the desktop build and CI need **no Android SDK**.

**Reused as-is (project dependencies):** `core`, `core/innertube`, `cipher-api`, `morideobfuscator`, `moriextractor`, `lyrics/*` (6), `lastfm`, `spotifycore`, `canvas`, `shazamkit`. **Not used:** `flaccore` (lossless sources are out, §9).
**Copied and adapted into `desktop/`:** `database` entities/DAOs (→ Room KMP), `designsystem` (→ Compose Multiplatform), SponsorBlock, playlistcopy, backup reader, lyrics helpers (romanizer/translator), screens from `app/ui`.

## 3. Build order (authoritative — rewritten 2026-11-29)

Each phase is broken into small tasks with done checks in `TASKS.md`. Ship a **v0.x preview** to GitHub Releases at the end of Phases 2, 3 and 5.

| Phase | Goal | Contains (v1) | Ends with |
|---|---|---|---|
| **0. Setup & spikes** | Tools ready; risky unknowns answered | Public repo, JDK 21, standalone `desktop/` build, version checks (Compose Multiplatform ↔ Kotlin 2.4, Room KMP, quickjs/Rhino, KCEF), **player spike: libmpv vs vlcj size + playback test** | `DECISIONS.md` filled; empty window opens |
| **1. Shell + search** | Real app skeleton | Window, theme (basic YDS colours), sidebar, Koin, settings store, search calling `innertube` | Search "Adele" → real results |
| **2. Playback core** | Music plays well | Stream resolving (cipher/deobfuscator), `PlayerEngine`, now-playing bar, queue (shuffle/repeat/reorder), media keys + SMTC, SponsorBlock skip, sleep timer, speed, normalization + skip silence, auto-skip on error, audio quality / low-data mode, proxy + DNS-over-HTTPS, keyboard shortcuts | **v0.1 preview**; first performance measurement |
| **3. Local data** | Things are remembered | Room KMP DB, likes, local playlists, history, persistent queue, artist blocking, hide explicit/videos, playlist tags, speed dial | **v0.2 preview** |
| **4. Accounts & sync** | Your library appears | YouTube Music login (KCEF on demand + paste-cookie), PoToken, multiple accounts, YTM library sync, Spotify login, Android backup import | Log in → your playlists show |
| **5. Full UI port** | Looks like YumaPlayer | YDS design system port; Home, Album, Artist, Playlist, full player (lyrics + queue side by side), Library, Charts, Mood & genres, New releases, Browse, News, Stats, Year in Music, Settings, Onboarding, About | **v0.3 preview**; second performance measurement |
| **6. Lyrics** | Lyrics as good as Android | Synced lyrics screen, 6 providers + order, preloading, romanization (JA/KO/ZH/HI), built-in translator | Synced lyrics scroll with the song |
| **7. Integrations** | Remaining v1 features | Last.fm (user key), ListenBrainz, playlist copy Spotify ↔ YTM, quick picks, in-app update check | All §9 "v1" rows ticked |
| **8. Package & release v1.0** | Public .exe | jlink runtime, ProGuard, AppCDS, `.exe` + `.msi`, icon, GitHub Actions build, README, credits, final performance check | **v1.0 on GitHub Releases** |

**After v1.0** (one release per bullet, roughly):
- **v1.1:** downloads, local files (incl. FLAC), desktop backup & restore
- **v1.2:** Discord status, crossfade + gapless, mini-player + tray, deep links
- **v1.3:** appearance extras (fonts, home backgrounds, player styles), lyrics styles
- **Later:** automix + C++ analyzer, Audio Lab/EQ, Spotify Canvas, Music Together, song recognition, AI features

**Never:** lossless streaming sources, IP rotation, store_guard, Cast, widgets, AOD, TV, USB DAC pass-through.

## 4. Public release — decided 2026-11-29

The owner chose to **share the .exe publicly**. That adds these rules to every phase:

- **Public GPL-3.0 source.** The fork lives in a *public* GitHub repo under GPL-3.0. Every released .exe must match a tagged commit, and the release notes link to the source.
- **Keep credits.** Keep the `LICENSE` and the existing copyright headers, and credit YumaPlayer / ArchiveTune / Metrolist / SimpMusic in the README and the app's About screen.
- **Own name and icon.** Use our own app name and icon (e.g. "Yuma Desktop — unofficial") so we aren't mistaken for the upstream author. Say clearly that it's not affiliated with YouTube, Google or Spotify.
- **No secrets in releases.** Last.fm, Canvas, extractor and Discord keys are never committed or baked into a public build. Users enter their own keys in Settings, or that feature stays off.
- **Terms of service.** Being a public unofficial client means takedown risk (DMCA/ToS). Host only on GitHub, no ads or donations tied to YouTube/Spotify content, and no built-in download of copyrighted tracks advertised as a feature.
- **Windows trust.** Unsigned .exe files trigger SmartScreen "Windows protected your PC". Plan for a code-signing certificate later (or the free SignPath programme for open-source projects). Until then, document "More info → Run anyway".
- **Updates.** Build in CI (GitHub Actions on `windows-latest`) and publish to GitHub Releases. The app checks for updates against GitHub Releases.
- **Tell upstream.** Optionally open an issue on MuwMx/YumaPlayer to say a desktop port exists. They may want to work together, and it avoids hard feelings.

## 5. v1 scope — decided 2026-11-29

v1 (first public .exe) = search, play, queue, library, lyrics, login, SponsorBlock and the desktop layout, **plus** the extras added the same day: playback extras, YTM sync, Android backup import, multiple accounts, organising tools, discover screens, Stats / Year in Music, romanization and translator, Last.fm + ListenBrainz, proxy / DNS-over-HTTPS, and Spotify login.

Which phase builds each feature is in §3; the per-feature status is in §9.

v1 is about **1.5–2× the first v1 estimate**, so v0.x previews ship after Phases 2, 3 and 5.

**Not in v1:** downloads, local files, Discord status, FLAC/lossless, crossfade/automix, Audio Lab/EQ, Spotify Canvas, Music Together, song recognition, AI features. They come in later releases.

## 6. Name — decided 2026-11-29

- App name: **Yuma Desktop** (shown as "Yuma Desktop — unofficial desktop port of YumaPlayer").
- GitHub repo: **Riekie3/Yuma-Desktop** (public, GPL-3.0), with `upstream` remote = MuwMx/YumaPlayer.
- Windows app ID / data folder: `%APPDATA%\YumaDesktop`.

## 7. Tech route + performance goals — decided 2026-11-29

Rust/Tauri was considered (much lighter, but a full rewrite). The owner chose to **keep the Kotlin / Compose Desktop port** so we get close to the Android app's features and keep pulling YumaPlayer fixes. The owner still wants it **smooth and lightweight**, so these are standing rules:

| Goal | Target | How |
|---|---|---|
| Installer size | ≤ 90 MB | `jlink` a trimmed Java runtime (only the modules we use); ProGuard shrinking in release builds |
| RAM while playing | ≤ 300 MB | Cap heap (`-Xmx384m`), G1/ZGC tuned for low pauses, small image cache (Coil memory limit), unload off-screen artwork |
| Startup to usable window | ≤ 2 s | AppCDS (class data sharing archive) built at packaging time; lazy-load features (lyrics, Spotify, addons) |
| Smooth UI | 60+ fps scrolling, no stutter on track change | Compose on GPU (Skia/DirectX), heavy work off the UI thread, lazy lists everywhere, profile each phase |
| Idle CPU | ~0% when paused / minimised | Stop animations and polling when hidden |

- Measure these at the end of Phases 2, 5 and 8 and record the results in `docs/desktop/PERFORMANCE.md` (task 2.14, 5.16, 8.6).
- Optional later: try GraalVM native-image for an even smaller, faster build. It's experimental with Compose, so not for v1.

## 8. Interface + SponsorBlock — decided 2026-11-29

### Interface: YumaPlayer look, desktop layout
Keep YDS 2.1 (colours, shapes, blur, cover styles) but arrange screens for mouse, keyboard and a wide window.

**Library swaps for desktop:** Material3, Haze, Coil 3, shimmer and reorderable all have desktop versions. Palette → kmpalette; Lottie → Compottie; Android `R.string`/`R.drawable` → Compose Multiplatform resources.

**Layout:**
- Left sidebar: Home, Search, Library, pinned playlists (replaces bottom tabs).
- Bottom now-playing bar (cover, title, controls, seek, volume) that opens a full player with **lyrics and queue side by side**.
- Right-click context menus (replace long-press); hover states on rows and buttons.
- Resizable window from ~900×600 up to full screen; the sidebar collapses to icons when narrow.
- Clicks and scroll wheel replace swipe gestures.

**Keyboard shortcuts (v1):**

| Key | Action |
|---|---|
| Space | Play / pause |
| ← / → | Seek −5 s / +5 s |
| Ctrl+← / Ctrl+→ | Previous / next track |
| ↑ / ↓ | Volume |
| Ctrl+F | Search |
| Ctrl+L | Lyrics |
| Ctrl+Q | Queue |

**After v1:** mini-player window, system-tray icon, always-on-top option.

### SponsorBlock (v1)
- **Reuse:** `SponsorBlockRepository` (calls the SponsorBlock web API), `SponsorBlockModels`, `SponsorBlockUseCases` and the settings view model. Only swap `Context`/`ViewModel` for desktop equivalents; DataStore already works on desktop.
- **Rewrite:** `SponsorBlockPlaybackController` is written against the Android Media3 `Player`. Rewrite it against our desktop player interface: fetch segments when a track starts, watch the position, and seek past chosen segments.
- **Defaults:** "non-music section" (`music_offtopic`) on, the other categories off but selectable in Settings, plus a small "Skipped intro" toast.
- **Effort:** about 1 day, inside Phase 2; the full settings screen comes with Phase 5.

## 9. Full feature checklist (audit of the Android app, 2026-11-29)

Every feature folder, screen and setting key in `app/` was checked. Status: **v1** = first release, **v1.x** = next releases, **Later** = big work, **Drop** = not for desktop.

### Playback
| Feature | Status | Note |
|---|---|---|
| Play, seek, volume, queue, shuffle, repeat | v1 | |
| SponsorBlock | v1 | §8 |
| Persistent queue (restore on restart) | v1 | Saves queue to DB |
| Sleep timer | v1 | Small |
| Playback speed | v1 | mpv `speed` property (vlcj also supports it) |
| Audio normalization / skip silence | v1 | mpv `af` filters (`loudnorm`/`dynaudnorm`, `silenceremove`) |
| Auto-skip to next on error | v1 | |
| Audio quality choice (low/high), low-data mode | v1 | |
| Crossfade, gapless | v1.x | |
| Automix / crossmix (tempo, style, stunts) + C++ analyzer | Later | Needs DSP rewrite |
| Audio Lab: 10-band EQ, bass boost, virtualizer, profiles, spatial/reverb | Later | Android audio-effect APIs → own DSP |
| Hi-Res output, USB DAC pass-through, exclusive mode | Later / Drop | Maybe WASAPI exclusive |
| Pause on device mute, start on Bluetooth, wakelock | Drop | Phone-only |

### Library & accounts
| Feature | Status | Note |
|---|---|---|
| Liked songs, playlists, albums, artists, history | v1 | |
| YouTube Music login | v1 | |
| YouTube Music library sync (likes, playlists) | v1 | Library feels empty without it |
| Multiple saved accounts | v1 | |
| **Import Android backup** (move library from phone) | v1 | Reuse backup format; big win for Android users |
| Backup & restore on desktop | v1.x | |
| Sort/filter options, grid/list views | v1 | Comes with library screens |
| Playlist tags, speed dial, quick picks | v1 | |
| Playlist copy between services (Spotify ↔ YTM) | v1 | `playlistcopy` reusable; needs Spotify login, so Spotify login is v1 too |
| Artist blocking, hide explicit, hide videos | v1 | |
| AI content filter | Later | Needs user's AI key |
| Local music files + embedded lyrics | v1.1 | §3 "After v1.0" |
| Downloads (incl. auto-download on like) | v1.1 | Planned: §10, tasks Phase 9 |
| External downloader | Drop | Android-app hand-off |

### Discover screens
| Feature | Status |
|---|---|
| Home, Search (with history), Album, Artist, Playlist | v1 |
| Charts, Mood & genres, New releases, Browse | v1 |
| News (in-app announcements) | v1 |
| Stats + Year in Music (wrapped-style) | v1 |
| Spotify home / Spotify search / Spotify likes sync | v1.x |

### Lyrics
| Feature | Status | Note |
|---|---|---|
| Synced lyrics, 6 providers, provider order | v1 | |
| Romanization (Japanese, Korean, Chinese, Hindi) | v1 | Reused code (kuromoji) |
| Lyrics translation (built-in translator) | v1 | Reused code |
| AI lyrics translation | Later | User's own AI key |
| Lyrics styles (animation, size, spacing, blur) | v1.x | |
| Preload lyrics for upcoming queue | v1 | Smoothness |

### Appearance
| Feature | Status | Note |
|---|---|---|
| Dark/light, pure black, colours from album art | v1 | |
| Glass blur (adjustable), disable animations | v1 | Also a "lightweight mode" |
| App language (translations) | v1 | Reuse existing strings |
| Content language / country | v1 | |
| Custom fonts, home backgrounds (lava, grid, circles), player styles, custom player image | v1.x | |
| Spotify Canvas (looping video art) | Later | Needs own key |
| Custom app icon, AOD mode, splash shapes, haptics | Drop | Android-only |

### Integrations & network
| Feature | Status | Note |
|---|---|---|
| Proxy (HTTP/SOCKS), DNS-over-HTTPS | v1 | OkHttp supports both; helps blocked regions |
| PoToken / visitor data settings | v1 | Needed for reliable playback |
| Last.fm + **ListenBrainz** scrobbling | v1 | ListenBrainz: user token only. Last.fm: user enters own API key (§4) |
| Discord Rich Presence | v1.x | |
| Music Together (listening party, host/guest) | Later | Needs YumaPlayer's server token |
| Song recognition (Shazam, uses microphone) | Later | |
| Lossless sources: FLAC, Qobuz, Monochrome | Drop | Excluded for legal and terms-of-service reasons (decided 2026-11-29). No lossless streaming source of any kind. Local FLAC file playback stays in v1.x |
| IP rotation | Drop / review | Looks like abuse-avoidance; skip in public build |
| In-app updater | v1 | GitHub Releases |
| Onboarding, About/credits | v1 | Credits required (GPL) |
| Deep links (open music.youtube.com links) | v1.x | Paste link / `yuma://` handler |
| Cast, widgets, TV, quick-settings tiles | Drop | |
| Disable screenshots | Drop | |

## 10. v1.1 offline downloads — planned 2026-12-03

Tasks: `TASKS.md` Phase 9. These are the planned defaults; the owner can change any of them before building starts.

- **What it is:** save songs, albums and playlists so Yuma Desktop plays them without internet. It is offline listening **inside the app**, like the Android app's downloads.
- **Not a file exporter:** files are kept in the app's data folder, named by video id, in the format YouTube sends. No "save as MP3", no export button, and it is not advertised as a downloader (§4, "Terms of service"). A public unofficial client that saves music still adds takedown risk.
- **Same sources as playing:** the app's stream resolver and network settings. No lossless sources, no IP rotation or other way around limits; if YouTube refuses, the queue stops and says so.
- **Gentle:** at most 2 songs at once (Android uses 3), resumable 1 MB parts.
- **Kept on uninstall**, like the rest of the data folder; Settings has "Remove all downloads".
- **No database layout change:** the upstream layout already has `dateDownload` and the format table.
- **Later, not in this phase:** choosing another download folder, local music files, desktop backup & restore.
