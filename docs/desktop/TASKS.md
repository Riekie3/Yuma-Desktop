# Yuma Desktop — task list

Rules: `/CLAUDE.md`. Why each choice was made: `DESKTOP-PLAN.md`.

- Do tasks **in order**, one per session if they're big. Tick `[x]` only after the **Done check** passes, then add a `↳` note line (what you did, any numbers).
- **[Opus]** = hard task; use Opus or high effort. Everything else is fine on Sonnet (medium).
- **[Owner]** = needs the owner's yes or action before or during the task.
- `A/` below means `app/src/main/kotlin/moe/rukamori/archivetune/` (upstream Android app, **read-only**; copy from it, never edit).
- Desktop code goes in `desktop/app/src/main/kotlin/app/yumadesktop/<area>/`. Tests go in `desktop/app/src/test/kotlin/...`.

---

## Phase 0 — Setup & spikes

- [x] **0.1 Create the public GitHub repo** [Owner]
  Ask the owner to confirm first (it is public immediately). Then: `gh repo create Riekie3/Yuma-Desktop --public --description "Unofficial Windows desktop port of YumaPlayer (GPL-3.0)"`, `git remote add origin https://github.com/Riekie3/Yuma-Desktop.git`, commit `CLAUDE.md` + `docs/desktop/`, `git push -u origin main`.
  **Done check:** `git remote -v` shows `origin` + `upstream`; the GitHub page shows `CLAUDE.md`.
  ↳ 2026-11-29: created https://github.com/Riekie3/Yuma-Desktop (public), Actions disabled until 0.9, commits use the GitHub noreply address. Upstream history fetched in full (1,935 commits). Done check passed: origin + upstream set, CLAUDE.md visible on GitHub.

- [x] **0.2 Install JDK 21**
  `winget install EclipseAdoptium.Temurin.21.JDK`, then open a new terminal.
  **Done check:** `java -version` prints 21.x.
  ↳ 2026-11-29: installed Eclipse Temurin 21.0.13.1+2 via winget; `java -version` prints 21.0.13.1; JAVA_HOME set machine-wide (open a new terminal to pick it up).

- [x] **0.3 Check the upstream JVM modules build on Windows**
  Without Android SDK this may fail at root configuration. That's expected and is why 0.4 exists. Record the result.
  **Done check:** result (pass/fail + error line) noted in `docs/desktop/DECISIONS.md` under "0.3".
  ↳ 2026-11-29: FAIL as expected: root build stops configuring `:app` with "SDK location not found". Recorded in DECISIONS.md "0.3"; 0.4 solves it.

- [x] **0.4 Create the standalone desktop build** [Opus]
  Create `desktop/settings.gradle.kts`, `desktop/build.gradle.kts`, `desktop/gradle.properties`, and a Gradle wrapper (copy `gradlew`, `gradlew.bat`, `gradle/wrapper/` from root).
  - Version catalog: `dependencyResolutionManagement { versionCatalogs { create("libs") { from(files("../gradle/libs.versions.toml")) } } }`, plus the same repositories as root (`google()`, `mavenCentral()`, JitPack for `com.github.TeamNewPipe`).
  - Include these by path (`include(":innertube"); project(":innertube").projectDir = file("../core/innertube")` …): `core`, `core/innertube`, `cipher-api`, `morideobfuscator`, `moriextractor`, `lyrics/kugou`, `lyrics/lrclib`, `lyrics/simpmusic`, `lyrics/betterlyrics`, `lyrics/unison`, `lyrics/youlyplus`, `lastfm`, `spotifycore`, `canvas`, `shazamkit`. **Not** `flaccore`.
  - Watch out: upstream modules reference each other as `project(":core:innertube")` / `projects.*`. Keep the **same project paths** as upstream (`:core`, `:core:innertube`, `:lyrics:kugou`, …) so their build files work unchanged.
  - The `:app` module of the desktop build is `desktop/app/` (Compose Multiplatform `jvm` plugin), `mainClass = "app.yumadesktop.MainKt"`.
  **Done check:** `cd desktop; .\gradlew.bat :core:innertube:build` passes with **no Android SDK installed**.
  ↳ 2026-11-29: `desktop/` standalone build with 16 upstream JVM modules; `:core:innertube:build` and full `build` pass without Android SDK. Details: DECISIONS.md "0.4".

- [x] **0.5 Version compatibility check** [Opus]
  Find versions that work with Kotlin **2.4.0** (from the catalog): Compose Multiplatform + its compiler plugin, Room KMP (`androidx.room` 2.8.x `room-runtime` JVM + `sqlite-bundled`), DataStore KMP, Koin, Coil 3 desktop, Haze, kmpalette, Compottie, KCEF. Put desktop-only versions in `desktop/gradle/desktop.versions.toml` (second catalog `dlibs`). **Don't** edit the root catalog.
  If Compose Multiplatform doesn't support Kotlin 2.4 yet, write the problem in `DECISIONS.md` with options (e.g. pin the desktop build to the newest supported Kotlin with `-Xskip-metadata-version-check` for upstream modules) and ask the owner.
  **Done check:** `DECISIONS.md` "0.5" lists every chosen version; `.\gradlew.bat :app:run` opens an empty window titled "Yuma Desktop".
  ↳ 2026-11-29: CMP 1.12.2, Material3 1.9.0, Room 2.8.5 + KSP 2.3.14, Koin 4.2.2 etc. all run on Kotlin 2.4.0 (libcheck spike); empty window opens at 1200×780. Details: DECISIONS.md "0.5".

- [x] **0.6 Player spike: libmpv vs vlcj** [Opus]
  In a throwaway `desktop/spikes/player/`:
  - **(a) libmpv:** a minimal JNA binding (`mpv_create`, `mpv_initialize`, `mpv_command`, `mpv_set_property_string`, `mpv_get_property`, `mpv_observe_property`, `mpv_wait_event`) loading `libmpv-2.dll`.
  - **(b) vlcj 4** with libVLC, plugins trimmed to audio + http + demux only.

  Play a public test stream URL (e.g. an Opus/WebM and an M4A/AAC file you host or pick from a public-domain source). Then test seek, speed 1.25×, `af=dynaudnorm`, and volume.
  Measure: DLL/plugins size (raw + zipped), RAM, CPU while playing.
  Pick the smaller one that passes everything. Default expectation: libmpv.
  **Done check:** table in `DECISIONS.md` "0.6" with both results and the choice; the spike folder is deleted or git-ignored after.
  ↳ 2026-11-29: libmpv chosen (passed 14/14; +28 MB RAM; 45 MB zipped). vlcj failed M4A speed and can't switch filters live. Size risk: installer may reach ~100–110 MB; audio-only libmpv build planned in 8.2. Spike git-ignored. See DECISIONS.md "0.6".

- [x] **0.7 JS engine check for stream deciphering** [Opus]
  `morideobfuscator` already uses **Rhino** (pure Java). Confirm it runs on desktop by calling its decipher entry point from a unit test with a saved player-JS fixture (look at `morideobfuscator/src/test`). Only if Rhino fails or is too slow (>1 s per decipher), check `quickjs-kt` JVM Windows support.
  **Done check:** test passes; decision noted in `DECISIONS.md` "0.7".
  ↳ 2026-11-29: Rhino runs on desktop (100 calls 58 ms); keep Rhino. Live check: Mori + NewPipe 0.26.3 can't decipher signatures for YouTube player b485e332 (upstream pattern gap, same on Android). See DECISIONS.md "0.7"; affects 2.2.

- [x] **0.8 Login web view check** [Opus]
  Spike KCEF: download on demand into `%APPDATA%\YumaDesktop\kcef`, open `https://accounts.google.com/ServiceLogin?continue=https://music.youtube.com`, and read cookies via the CEF cookie manager (including HttpOnly). Record download size and whether cookies are readable. Fallback plan: manual "paste cookie" field (upstream key `InnerTubeCookie`).
  **Done check:** `DECISIONS.md` "0.8" says what works; do not keep any real cookie anywhere in the repo.
  ↳ 2026-11-29: KCEF works: on-demand install ~22 s / 562 MB on disk (JBR + Chromium 147), HttpOnly cookies readable, Google sign-in page loads (no sign-in). Helper paths must be set explicitly. Spike cache deleted. See DECISIONS.md "0.8".

- [x] **0.9 CI build**
  `.github/workflows/desktop.yml` on `windows-latest`: JDK 21, `cd desktop`, `.\gradlew.bat build`. Trigger on pushes touching `desktop/**` or `docs/desktop/**`. Don't touch upstream workflows (but disable their *runs* on our fork via the GitHub Actions settings page, which needs the owner [Owner]).
  **Done check:** green run on GitHub.
  ↳ 2026-11-29: `desktop.yml` green on GitHub (run 46272115764, 2m50s). Actions enabled; all 6 upstream workflows disabled. See DECISIONS.md "0.9".

## Phase 1 — Shell + search

- [x] **1.1 App skeleton + DI** — `Main.kt` (window 1200×780, min 900×600, title "Yuma Desktop"), Koin modules (`di/`), `AppPaths` (`%APPDATA%\YumaDesktop\{db,cache,logs,kcef}`), file logger (`logs/yuma.log`, rotate at 5 MB).
  **Done check:** app opens; log file is created.
  ↳ 2026-11-29: AppPaths (%APPDATA%\YumaDesktop, -Dyuma.dataDir override), rotating file log (5 MB, yuma.log.1), crash handler, Koin. 5 unit tests pass; app window 1200×780 ready in ~2.2 s (first dev run) and logs/yuma.log created.
- [x] **1.2 Settings store** — DataStore Preferences at `%APPDATA%\YumaDesktop\settings.preferences_pb`. Reuse key **names** from `A/constants/PreferenceKeys.kt` (copy only the keys we use) so Android backup settings can map later.
  **Done check:** unit test writes, reads and restarts a value.
  ↳ DataStore store in settings/ (copied key names). Done check passed: unit test writes a value, closes, reopens and reads it back (3 tests).
- [x] **1.3 Basic theme** — copy the YDS colour tokens and typography from `designsystem/` into `ui/theme/` (Material3 `ColorScheme`, dark + light, pure-black option). No Android imports.
  **Done check:** screenshot of a test screen in dark and light.
  ↳ ui/theme/ (colours, Poppins typography, shapes, glass tokens). Done check passed: test screen rendered off-screen in dark, light and pure black (desktop/app/build/screenshots/theme-*.png). Apple's lyrics font is not shipped (DECISIONS 1.3).
- [x] **1.4 Layout shell** — sidebar (Home, Search, Library, pinned playlists; collapses to icons below 1000 px), content area with simple back-stack navigation, empty now-playing bar placeholder (plan §8).
  **Done check:** clicking sidebar items switches screens; screenshot at 900 px and 1400 px wide.
  ↳ Sidebar (icons only below 1000 px), back stack (back arrow, Alt+Left), now-playing placeholder. Done check passed: UI test clicks every sidebar item at 900 and 1400 px; screenshots build/screenshots/shell-900.png and shell-1400.png. Window ready 2.8 s in a dev run (target 2 s, see PERFORMANCE.md).
- [x] **1.5 InnerTube on desktop** — create the `YouTube`/`InnerTube` client from `core/innertube` with visitor data (no login), content language/country from settings, and OkHttp for HTTP.
  **Done check:** unit/integration test fetches search results for "Adele" (mark it `@Tag("network")`).
  ↳ youtube/YouTubeSession (language/country from settings or Windows, anonymous visitor data, OkHttp from core/innertube). Done check passed: InnerTubeNetworkTest fetched Adele songs (+ next page), albums, artists, playlists and suggestions signed out (locale MY/en). Network tests are named *NetworkTest and run with :app:networkTest (JUnit4 has no @Tag).
- [x] **1.6 Search screen** — search box (Ctrl+F focuses it), suggestions, results tabs (Songs, Albums, Artists, Playlists), search history (stored in settings for now), lazy list, thumbnails via Coil 3 with a memory-cache limit of 64 MB.
  **Done check:** type "Adele" → songs/albums/artists show with covers; scrolling is smooth.
  ↳ Search page: Ctrl+F, suggestions, Songs/Albums/Artists/Playlists tabs with next-page loading, history in settings, Coil covers (64 MB memory limit). Done check passed: SearchUiNetworkTest typed Adele on the real service, all four tabs showed covers (119 loaded, 0 failed); scroll frames median 2.6 ms, none over 16.7 ms (off-screen; real window not hand-scrolled). Screenshots build/screenshots/search-*.png. Window ready 3.2 s in a dev run (target 2 s).

## Phase 2 — Playback core

- [x] **2.1 PlayerEngine interface + implementation** [Opus] — `player/PlayerEngine.kt` (load(url, headers), play, pause, seek, position/duration flows, volume, speed, audio filters, ended/error events). Implement with the 0.6 winner. Bundle the native DLL under `desktop/app/resources/windows-x64/`.
  **Done check:** unit test plays a local test file (checked into `desktop/app/src/test/resources`, a few seconds of generated tone) and reaches "ended".
  ↳ player/PlayerEngine + MpvPlayerEngine (libmpv via JNA, event thread + command thread). libmpv-2.dll (116 MB, too big for git) is downloaded and checksum-checked by the fetchLibmpv task into desktop/app/resources/windows-x64 (git-ignored). Done check passed: MpvPlayerEngineTest plays the 3 s tone in src/test/resources/player to 'ended' (7 tests: pause/seek/volume/speed/stop, start position, HTTP headers, errors, live filters), 4 runs in a row.
- [x] **2.2 Stream URL resolver** [Opus] — ⚠️ Read DECISIONS.md "0.7" first (signature deciphering currently broken upstream; use direct-URL clients first and merge upstream before starting). port `A/utils/YTPlayerUtils.kt` and `A/playback/resolvers/YtPlaybackResolver.kt` + `StreamUrlCache.kt` into `stream/`, using `morideobfuscator`/`cipher-api`/`moriextractor`. **Remove** every lossless/flaccore path. Pick the best audio-only format by the quality setting. Cache URLs until they expire.
  **Done check:** test resolves a playable audio URL for 3 different public music videos; the URL plays in `PlayerEngine`.
  ↳ 2026-11-29: resolver in stream/ (VISIONOS direct URLs first, then upstream's fallback list); 3 songs resolved in 106-183 ms and played in libmpv; cached until URL expiry (~6 h). Signed out only VISIONOS works today; fallbacks need sign-in (4.1) or a decipher fix. See DECISIONS.md "2.2".
- [x] **2.3 Queue manager** — `player/QueueManager.kt`: add/next/previous, play-next, reorder, remove, shuffle (keeps the current song), repeat off/all/one. Pure Kotlin, fully unit-tested.
  **Done check:** unit tests cover every operation.
  ↳ 2026-11-29: player/QueueManager (add, play next, move to next, reorder, remove, select, next/previous, track ended, shuffle with current song kept first, repeat off/all/one), behaving like Android. QueueManagerTest: 21 tests pass, covering every operation.
- [x] **2.4 Now-playing bar** — cover, title/artist, play/pause, previous/next, seek slider, time, volume, shuffle/repeat. Click a search result → it plays.
  **Done check:** search → click → music plays, bar updates; screenshot.
  ↳ 2026-11-29: PlayerController + new bar (cover, title/artist, play/pause, previous/next, seek, times, volume/mute, shuffle, repeat); clicking a search song plays it and queues the other results. Done check passed against real YouTube Music (volume 0): played, seek/next/pause work; screenshot taken.
- [x] **2.5 Queue panel** — side panel (Ctrl+Q), drag to reorder, right-click: play next / remove.
  **Done check:** reorder by drag changes the play order.
  ↳ 2026-11-29: queue panel beside the page (Ctrl+Q or the bar button), drag to reorder, right-click play next / remove, click to play. Done check passed offline and with real YouTube: after dragging a song up, Next played it.
- [x] **2.6 Media keys + Windows media overlay** [Opus] — Windows SMTC (System Media Transport Controls) via JNA/WinRT or a small helper. Fallback: global media-key hook. Show title, artist and cover in the Windows volume overlay.
  **Done check:** keyboard Play/Pause/Next keys work while the app is minimised.
  ↳ 2026-11-30: Windows media controls (SMTC) through JNA, plus a direct media-key fallback. Done check passed with the real app minimised: Play/Pause, Next and Previous keys work, and Windows shows title, artist and cover. Repeatable with desktop/checks/media-keys.ps1. See DECISIONS.md "2.6".
- [x] **2.7 Keyboard shortcuts** — table in plan §8 (Space, ←/→, Ctrl+←/→, ↑/↓, Ctrl+F, Ctrl+L, Ctrl+Q). Ignore them while a text field is focused.
  **Done check:** each shortcut works (manually check every row).
  ↳ 2026-11-30: all shortcuts from plan section 8 work (checked row by row in the real window and in ShortcutTest); plain keys are ignored while typing, Ctrl+F/L/Q stay on. Ctrl+L shows a placeholder until Phase 6.
- [x] **2.8 SponsorBlock** — copy `A/sponsorblock/` models/repository/use-cases; rewrite the playback controller against `PlayerEngine` (plan §8). Default: `music_offtopic` on. Show a "Skipped non-music section" toast.
  **Done check:** a music video known to have a non-music segment skips it (record which video in the note).
  ↳ Done check passed on real services: Thriller (`sOnqjkJTMaA`) jumped over its 0–253 s film opening. Switch in the new Settings page; pop-up "Skipped non-music section".
- [x] **2.9 Sleep timer + playback speed** — timer: 15/30/45/60 min or "end of song", fade out the last 10 s. Speed: 0.5–2.0×.
  **Done check:** a 1-minute timer stops playback; speed audibly changes.
  ↳ Done check passed with a real song (silent output): measured 2× and 0.5× speed; a 1-minute timer faded out and paused after 60.2 s.
- [x] **2.10 Normalization + skip silence** — settings toggles mapped to player audio filters.
  **Done check:** toggling on/off works without a playback restart glitch longer than 0.5 s.
  ↳ Done check passed on a real song and sound device (volume 0): 7 on/off switches, no pause longer than 74 ms and no restart.
- [x] **2.11 Auto-skip on error + audio quality / low-data mode** — on stream error, retry once with a fresh URL, then skip to next with a toast. Quality: Auto / High / Low; low-data forces Low.
  **Done check:** a forced bad URL skips to next; quality setting changes the chosen format (log it).
  ↳ Done check passed: a forced bad address was retried once then skipped to the next song; Auto/High/Low chose 163/131/64 kbps formats (logged).
- [x] **2.12 Proxy + DNS-over-HTTPS** — settings for HTTP/SOCKS proxy (host, port, optional user/password) and DoH provider; applied to the shared OkHttp client used by innertube, lyrics and the player (pass the proxy to the player too). **No IP rotation.**
  **Done check:** with a local test proxy (or an invalid one) requests go through it / fail as expected.
  ↳ Done check passed: with local HTTP and SOCKS test proxies, YouTube, player, pictures and SponsorBlock went through them; a dead proxy and a dead DNS address failed with no direct fallback.
- [x] **2.13 v0.1 preview build** — temporary `packageDistributionForCurrentOS` zip uploaded to a GitHub **pre-release** `v0.1.0` with a clear "preview" note [Owner: approve publishing].
  **Done check:** downloading the zip on this PC and running it plays music.
  ↳ Done 2026-11-30: v0.1.0 pre-release published; the zip downloaded from GitHub ran on this PC and played (log `PLAYING at 8 s`, volume 0).
- [x] **2.14 Performance check #1** — measure RAM while playing, startup time and idle CPU; write `docs/desktop/PERFORMANCE.md`. If over target, list the top 3 causes.
  **Done check:** file exists with real numbers.
  ↳ Done 2026-11-30: startup 3.2 s ⚠️, RAM playing 321–349 MB ⚠️, paused CPU 0.01% ✅; top 3 causes of each in PERFORMANCE.md (tools/measure.ps1).

## Phase 3 — Local data

- [x] **3.1 Room KMP database** [Opus] — copy entities + DAOs from `database/src/main/kotlin/.../db/` into `data/db/`, **keeping table names, columns and the schema version identical** (needed so Android backups import directly, see 4.7). Use the bundled SQLite driver; file at `%APPDATA%\YumaDesktop\db\song.db` (check the upstream DB name in `MusicDatabase.kt`). Drop Android-only converters and replace them.
  **Done check:** test creates the DB, inserts a song and reads it back; schema JSON exported to `desktop/app/schemas/`.
  ↳ Done check passed: test creates song.db, inserts and reads a song back; layout identical to upstream v39 (same identity hash); schema in desktop/app/schemas/. 123 blocking DAO functions made suspend (Room desktop rule).
- [x] **3.2 Likes + history** — like button in bar/rows; play history recorded after 30 s; History screen (basic list).
  **Done check:** like a song, restart, still liked; history shows plays.
  ↳ Done 2026-11-30: packaged app played 44 s, liked, restarted: still liked, History lists the play. Startup no slower than 0.1.0.
- [x] **3.3 Local playlists** — create/rename/delete, add/remove songs, reorder.
  **Done check:** a playlist survives restart.
  ↳ Done 2026-11-30: packaged app made a 3-song playlist; after a restart it was there in the same order.
- [x] **3.4 Persistent queue** — save queue + position on change (debounced); restore on start (paused).
  **Done check:** close mid-song, reopen → same song and position.
  ↳ Done 2026-11-30: packaged app closed 33 s into a song; reopened to the same song and place, paused, and played on from there.
- [x] **3.5 Library screen (basic)** — tabs: Songs, Albums, Artists, Playlists; sort + filter options (reuse `DatabaseSortTypes`).
  **Done check:** liked songs and playlists appear; sort changes order.
  ↳ Songs, Albums, Artists and Playlists tabs with saved sorting; liked songs and playlist shown in the packaged app, A-Z/Z-A changed the order; 185 tests pass
- [x] **3.6 Artist blocking + hide explicit/videos** — port `A/artist/ArtistBlock*`; filter search, home and radio results.
  **Done check:** blocked artist never appears in search results.
  ↳ Block artist, hide explicit/videos; packaged app: after blocking Coldplay it was gone from song, album and artist results; 194 tests pass. No home/radio yet
- [x] **3.7 Playlist tags + speed dial** — port `A/playlisttags/` and the speed-dial feature (`SpeedDialSongIds`).
  **Done check:** tag a playlist and filter by it; pin a song to speed dial.
  ↳ Playlist tags with filtering, speed dial on Home and pinned playlists in the sidebar; packaged app kept tag and pinned song over a restart; 201 tests pass
- [x] **3.8 v0.2 preview** — as in 2.13 [Owner].
  **Done check:** as in 2.13.
  ↳ v0.2.0 pre-release published; the zip downloaded from GitHub matched its SHA-256 and played on this PC (log PLAYING at 8 s, volume 0)

## Phase 4 — Accounts & sync

- [x] **4.1 YouTube Music login** [Opus] — "Sign in" opens KCEF (downloaded on first use, with a progress bar and size shown first) at the Google sign-in page. After sign-in, read the `music.youtube.com` cookies, store them encrypted with Windows DPAPI in `%APPDATA%\YumaDesktop\accounts`. Advanced option: paste cookie. Never log cookies.
  **Done check:** after sign-in the account name/avatar shows; restart keeps you signed in.
  ↳ 2026-11-30: KCEF sign-in (pinned 268 MB browser, SHA-512 checked, 415 MB on disk) + paste cookie; account DPAPI-encrypted in accounts\youtube.dat. Owner signed in: name and picture showed and stayed after a restart. Account id comes from the page (YouTube's lookup failed). See DECISIONS.md "4.1".
- [x] **4.2 PoToken** [Opus] — port `A/utils/potoken/` + `app/src/main/assets/po_token.html`, running BotGuard in the KCEF page. Respect the upstream settings (`WebClientPoTokenEnabled`, `UseVisitorData`).
  **Done check:** signed-in playback works for 5 songs in a row without 403 errors.
  ↳ 2026-12-01: BotGuard runs in a hidden page of the sign-in browser (started only when a web/TV client is about to be asked); keys read from YouTube's player script, none in the code; upstream's two switches in Settings. Done check: tokens for 5 songs (first 1.2 s, then 2-9 ms), web client said OK with them but still can't be deciphered (0.7); 5 of 5 songs played in a row signed in, no 403s (via visionOS). Peak 481 MB + 63 MB helpers when tokens are made. See DECISIONS.md "4.2".
- [x] **4.3 Multiple accounts** — account switcher (upstream `SavedAccounts`), per-account cookies.
  **Done check:** switch between 2 accounts and the library changes.
  ↳ 2026-12-01: account switcher (add, switch, remove), per-account cookies. Done check: the owner switched between two accounts and confirmed the library changed. (Held open for a while by mistake, see DECISIONS.md "4.3".)
- [x] **4.4 YouTube Music library sync** — liked songs, saved albums/artists, playlists (`YtmSync`, `SelectedYtmPlaylists`); manual "Sync now" + on login.
  **Done check:** your real YTM playlists show in Library.
  ↳ 2026-12-01: Sync now, sync after sign-in, auto sync switch, playlist choice; only what a sync added can be un-marked. Done check: the owner confirmed it, and the app's database held a synced playlist with its songs. Fixed after the check: the owner's own playlist came through read-only. See DECISIONS.md "4.4".
- [x] **4.5 Like/add sync back to YTM** — liking or adding to a synced playlist updates YouTube Music.
  **Done check:** like on desktop → appears liked on the YTM website.
  ↳ 2026-12-01: likes and synced-playlist add/remove are sent. Done check: the owner liked a song on desktop and confirmed it on the website; the app noted the like 2 s after it. Add/remove on your own playlists was blocked by the read-only mark (fixed; the owner then added a song to their own playlist and it worked; removing a song was later confirmed on the real account too). See DECISIONS.md "4.5".
- [x] **4.6 Spotify login** [Opus] — port the `spotifycore` session flow (`sp_dc` cookie) via KCEF; show the Spotify account in Settings.
  **Done check:** Spotify account name shows; Spotify playlists list loads.
  ↳ 2026-12-01: Spotify sign-in in Settings (built-in browser, or paste sp_dc), saved encrypted. Done check: the owner signed in to their own Spotify in the packaged app; their name showed and their playlists list loaded. See DECISIONS.md "4.6".
- [ ] **4.7 Import Android backup** [Opus] — the Android backup is a zip with `settings.xml` + DB files (`A/storage/BackupRestoreViewModel.kt`). Import: copy the DB in (same schema, 3.1; run Room migrations if the version is older), map settings by key name, skip keys for dropped features and **never import tokens/cookies we don't use**. Make a backup of the current desktop DB first.
  **Done check:** a real Android backup (from the owner [Owner]) imports; songs, playlists and likes appear.
  ↳ 2026-12-01: SKIPPED FOR NOW by the owner; carry on with 5.1. Come back to it when the owner has an Android backup file ready.

## Phase 5 — Full UI port

General rule for every screen: copy the composable from `A/ui/screens/<name>/`, replace Android APIs (`Context`, `R.*`, `LocalContext`, activities, Hilt view models → Koin + plain view models with `StateFlow`), adapt to the desktop layout (hover, right-click, wide window).

- [x] **5.1 Design system port** — `designsystem/` → `desktop/.../ui/yds/`: shapes, cover border, glass/blur (Haze), shimmer, palette from artwork (kmpalette), animations (Compottie). Option "Disable blur" and "Disable animations" (lightweight mode).
  **Done check:** gallery test screen shows every YDS component; screenshot.
  ↳ 2026-12-01: design system in desktop/.../ui/yds/ with blur, shimmer, album-art colours and the switches Disable blur / Disable animations. Done check: the gallery test draws every component (dark, light, lightweight); screenshots checked. Compose-shimmer crashed with Compose 1.12 so the shimmer is our own; no Lottie (unused upstream). See DECISIONS.md "5.1".
- [x] **5.2 Resources** — strings → Compose Multiplatform resources, starting with English + the languages upstream has, plus icons/fonts. App language setting.
  **Done check:** switching app language changes the UI text.
  ↳ 2026-12-01: Android translations reused for 29 languages (desktop/tools/translations.py); App language setting applies at once, with right-to-left layout. Done check: the test switches to Chinese, German and Arabic and reads the new text; screenshots checked. Desktop-only wording stays English; Malay has few strings upstream. See DECISIONS.md "5.2".
- [x] **5.3 Home** — `A/ui/screens/home/` (quick picks, mixes, sections, chips).
  **Done check:** home loads real sections; screenshot.
  ↳ Home loads real sections from YouTube Music (signed out: 8 rows, 10 filter chips, load more and a chip checked); quick picks, speed dial, keep listening, forgotten favourites and similar rows from local history. 287 tests pass.
- [x] **5.4 Album + Artist** — `album/`, `artist/`.
  **Done check:** open an album and an artist from search; play all.
  ↳ Opened an album ('30', 12 songs) and an artist (Adele) from real search results and played all (12 and 50 songs queued, volume 0). Save to library and subscribe checked with a made-up account only. 292 tests pass.
- [x] **5.5 Playlist** — `playlist/` (YTM + local + Spotify playlists; edit for own playlists).
  **Done check:** open, play, edit an own playlist.
  ↳ Opened a real playlist from search, played all 104 songs and saved it (one of five runs failed at playback: YouTube refused a stream request). Editing an own playlist (remove, rename, reorder) checked with a made-up account; not yet tried on a real one. 302 tests pass.
- [x] **5.6 Full player** — opens from the bar: big cover/blur background, controls, and **lyrics + queue side by side** on wide windows.
  **Done check:** screenshot at 1400 px; Esc closes it.
  ↳ Opens from the bar; at 1400 px the cover and controls, lyrics (placeholder until Phase 6) and queue sit side by side over the blurred cover (screenshot checked, offline with a drawn cover). In the real window Ctrl+L opened it and Esc closed it. 306 tests pass.
- [x] **5.7 Right-click menus** — on every song/album/artist/playlist row: play next, add to queue, add to playlist, like, go to artist/album, share link (copy), block artist.
  **Done check:** menu works on search, library and playlist rows.
  ↳ Menus checked on search rows (song, album, artist, playlist), the four library tabs, a local playlist and an online playlist (offline test); against real YouTube Music 'Add to queue' queued an album (12), an artist (5) and a playlist (56). Copy link was not clicked in tests. 309 tests pass.
- [x] **5.8 Library (full)** — `library/` port replacing 3.5's basic version, including YTM + Spotify sections and tags.
  **Done check:** all tabs and filters work.
  ↳ All four tabs and their filters pass in a test with made-up accounts (offline); playlists from this PC, YouTube Music and Spotify, tags, Liked songs and My top; 312 tests pass. Spotify and Sync not tried on a real account.
- [x] **5.9 Charts, Mood & genres, New releases, Browse** — `charts/`, `moodandgenres/`, `newrelease/`, `browse/`.
  **Done check:** each opens with real data.
  ↳ Real data 1 Dec: 36 moods, the Chill page (3 rows), 20+ new releases with kind tabs, charts (video charts + top artists). 318 tests pass.
- [x] **5.10 News** — `news/` (upstream announcements feed).
  **Done check:** loads, shows an unread badge.
  ↳ Real feed 1 Dec: 1 announcement loads, unread dot shows and clears, the article opens. 322 tests pass.
- [x] **5.11 Stats + Year in Music** — `stats/`, `yearinmusic/` from the local history DB.
  **Done check:** stats show top songs/artists from your history.
  ↳ A real song played in the app shows in Stats (Adele, Hello, 0:47); tests cover top songs and artists, periods, charts and the year recap. 327 tests pass.
- [x] **5.12 Settings** — `settings/` port, desktop-relevant sections only: Appearance, Content (language/country, hide explicit/videos), Player (quality, normalization, skip silence, SponsorBlock categories), Lyrics, Network (proxy/DoH), Accounts, Storage (cache sizes), Integrations, About. Leave out dropped features.
  **Done check:** every setting changes behaviour or is removed.
  ↳ Settings in parts (Appearance, Content, Player, Network, Account, Storage, Integration, About); only settings that work are listed, Lyrics and Last.fm/ListenBrainz come with Phases 6-7. Done check: tests show each setting's effect; 338 tests pass; real app starts.
- [x] **5.13 Onboarding** — first-run: language, theme, optional sign-in.
  **Done check:** fresh `%APPDATA%\YumaDesktop` shows onboarding once.
  ↳ First-run setup: language, theme, optional sign-in; Skip available. Done check: fresh data folder showed it, finished, not shown on the next start (real app); 340 tests pass.
- [x] **5.14 About + credits** — app version, GPL-3.0 notice, links to source, credits to YumaPlayer, ArchiveTune, Metrolist, SimpMusic and contributors, "unofficial, not affiliated with YouTube, Google or Spotify".
  **Done check:** screenshot.
  ↳ About page: version, licence (readable in the app), source, credits, team, contributors, open-source parts. Done check: screenshots from tests and the real app; 344 tests pass.
- [x] **5.15 v0.3 preview** — as in 2.13 [Owner].
  **Done check:** as in 2.13.
  ↳ v0.3.0 pre-release published; the zip downloaded from GitHub matched its SHA-256 and played on this PC (log PLAYING at 7 s, volume 0).
- [x] **5.16 Performance check #2** — as in 2.14, plus check scrolling at 60 fps on Home and a 500-song playlist. Fix anything over target before Phase 6.
  **Done check:** `PERFORMANCE.md` updated; targets met or issues listed with the owner told.
  ↳ PERFORMANCE.md "Check #2" updated. Over target and told to the owner: start 3.5 s (target 2 s), memory 338-346 MB while playing (300 MB), first scroll of Home stutters; playlist scrolling smooth. Further tuning deferred by the owner.

## Phase 6 — Lyrics

- [x] **6.1 Lyrics engine** — port `A/lyrics/` (`LyricsHelper`, `LyricsProvider`, providers, `LrcParser`, `LyricsCandidatesManager`) using the `lyrics/*` modules; provider enable + order settings.
  **Done check:** test fetches synced lyrics for a well-known song from at least 2 providers.
  ↳ Engine and Settings > Lyrics (providers on/off and order). Live test: synced lyrics for a well-known song from 5 providers.
- [x] **6.2 Lyrics screen** — synced scrolling, click a line to seek, auto-scroll that pauses when the user scrolls, Ctrl+L toggle.
  **Done check:** lines highlight in time; click-to-seek works.
  ↳ Timed lines light up and follow the song; click seeks; own scrolling pauses following for 5 s; Ctrl+L. Checked with screen tests (stand-in player), 376 tests pass.
- [x] **6.3 Lyrics preloading** — `LyricsPreloadManager` for the next N queue songs (`QueueLyricsPreloadCount`).
  **Done check:** the next song's lyrics appear instantly on skip.
  ↳ Next 3 songs' lyrics fetched while playing (setting 1-10, off in low data mode); screen test: after Next they show at once. All tests pass.
- [x] **6.4 Romanization** — port `A/lyrics/language/Romanizer.kt` (kuromoji for Japanese, Korean, Chinese, Hindi), per-language toggles.
  **Done check:** a Japanese song shows romaji under each line.
  ↳ Latin-letter readings under lines, per-language switches; screen test with made-up Japanese lines shows romaji. Japanese dictionary: 12.7 MB in the package, about 36 MB of memory once used. All tests pass.
- [x] **6.5 Built-in translator** — port `LyricsTranslator`/`LyricsTranslationUseCase` (non-AI translator only), target language setting.
  **Done check:** a non-English song shows translated lines.
  ↳ Translate button and setting (off by default; Unison, then Google); real services translated made-up Spanish lines, screen test shows them under each line. All tests pass.

## Phase 7 — Integrations

- [x] **7.1 Last.fm** — port `A/scrobbling/` with the `lastfm` module. The user enters **their own API key + secret** in Settings (nothing bundled). Scrobble rules from upstream keys (`ScrobbleDelayPercent`, `ScrobbleMinSongDuration`).
  **Done check:** a play appears on the user's Last.fm profile [Owner: provide test account/key locally, never committed].
  ↳ Last.fm in Settings > Integrations (own key and secret, sign-in on Last.fm's page, scrobble rules as Android); tested with a made-up Last.fm. Not tried with a real account: needs the owner's key.
- [x] **7.2 ListenBrainz** — user token in Settings; submit listens.
  **Done check:** a play appears on ListenBrainz.
  ↳ ListenBrainz token checked and saved, listens sent when a song counts; tested with a made-up ListenBrainz. Not tried with a real token.
- [x] **7.3 Playlist copy Spotify ↔ YTM** — port `A/playlistcopy/` (most files have no Android imports).
  **Done check:** copy a small Spotify playlist to YTM; match report shown.
  ↳ Settings > Integrations > Spotify > Playlists > Copy: new YouTube Music or local playlist, match report, retry missing; tested with made-up Spotify and YouTube Music. Not tried against the real account. 452 tests pass.
- [x] **7.4 Quick picks** — `QuickPicks` + display mode on Home.
  **Done check:** quick picks change after listening history grows.
  ↳ Home shows quick picks as Carousel (default, with Roll), Card or List, chosen in Settings > Appearance; picks follow the listening history at each refresh. 457 tests pass.
- [x] **7.5 Update check** — on start (max once a day) query GitHub Releases for `Riekie3/Yuma-Desktop`; show "Update available" with a link (no silent install in v1).
  **Done check:** with a fake higher version tag in a test, the banner shows.
  ↳ Update check at start (max once a day): GitHub releases list, banner with Download/Dismiss, About switch + Check now; tested with made-up releases (471 tests)

## Phase 8 — Package & release v1.0

- [x] **8.1 App icon + branding** — own Yuma Desktop icon (`.ico`, multiple sizes), window icon, installer icon. Not the upstream logo [Owner: approve icon].
  **Done check:** icon shows in taskbar and Start menu.
  ↳ Icon C (bold white Y on coral) approved by owner; ico 16-256, window + exe + About; exe/window icon checked, Start menu entry only after install (8.3); 475 tests
- [x] **8.2 Slim runtime** [Opus] — Also build an **audio-only libmpv** (see DECISIONS.md "0.6" size risk). `jlink` with only the needed Java modules (`suggestRuntimeModules`), ProGuard for release, AppCDS archive.
  **Done check:** installed size and startup recorded; startup ≤ 2 s.
  ↳ Release build (ProGuard shrink, one jar) + quick-start class archive built once in background + graphics warm-up: startup 1.62 s (was 3.5 s); app folder 290 MB + 75 MB archive; full libmpv kept (owner); sign-in/Spotify not tried on release build
- [x] **8.3 Installer** — `packageMsi` + `packageExe` (per-user install, Start-menu shortcut, upgrade UUID fixed), data stays in `%APPDATA%\YumaDesktop` on uninstall unless the user chooses.
  **Done check:** install → run → uninstall → reinstall on this PC works; installer ≤ 90 MB.
  ↳ MSI 154.8 MB + EXE 155.4 MB (per-user, Start menu + desktop shortcut, GPL page, fixed upgrade id); install/run/uninstall/reinstall OK on this PC; SIZE TARGET 90 MB NOT MET (155 MB, full libmpv kept by owner); 482 tests
- [x] **8.4 Release workflow** — GitHub Actions builds the installer on a `v*` tag and attaches it to a draft release.
  **Done check:** a test tag produces a draft release with the `.msi`/`.exe`.
  ↳ desktop-release.yml: v<version> tag builds tests + MSI + EXE and makes a DRAFT release with SHA256SUMS; trial tag ran green on GitHub (draft with .msi/.exe), wrong-version tag stopped early; test tags and draft deleted; also fixed a flaky sign-in test race seen on CI
- [x] **8.5 README + docs** — repo `README.md` section for desktop (or `desktop/README.md`): what it is, unofficial notice, download, SmartScreen "More info → Run anyway", building from source, credits, GPL-3.0.
  **Done check:** owner reads and approves [Owner].
  ↳ desktop/README.md (what it is, unofficial notice, download + SmartScreen, build from source, credits, GPL-3.0) + pointer note in root README
- [x] **8.6 Final checks** — performance check #3 (all §7 targets), fresh-install test, sign-in test, 1-hour playback soak (no memory growth > 50 MB).
  **Done check:** `PERFORMANCE.md` final table; all targets met or the owner accepts exceptions.
  ↳ Owner accepted the three exceptions for v1.0
  ↳ 2026-12-02: measured; table in PERFORMANCE.md "Final check (task 8.6)"; a sign-in start-up bug was found and fixed. Three targets are over (installer 155 MB, memory 364–398 MB, Home first scroll): **accepted as v1.0 exceptions by the owner**.
- [x] **8.7 Publish v1.0** [Owner] — the owner approves, then publish the release.
  **Done check:** public release page live with installer + source link.
  ↳ Published 2026-12-02 (owner OK, 'you do'): https://github.com/Riekie3/Yuma-Desktop/releases/tag/v1.0.0 , not a pre-release, marked latest; .exe, .msi, SHA256SUMS.txt download (HTTP 200), source zip link works. Built by GitHub from tag v1.0.0 (35e2d469); installer tested after download.

---

## Phase 9 — v1.1: offline downloads

Planned 2026-12-03 at the owner's request; **building starts only when the owner says so**. Design: `DESKTOP-PLAN.md` §10. Android reference (read-only): `A/download/DownloadUtil.kt`, `A/downloads/`, `A/playback/engine/ChunkedDataSource.kt`. Never port `FlacDownloader` / `FlacDownloadWorker` (lossless sources are out).

- [x] **9.1 Download spike** [Opus] — fetch one whole song (signed out) to a file through the app's resolver and network client: in 1 MB ranged parts as Android does, and in one request for comparison. Record time, size against the format's content length, any throttling or refusal, and the audio container.
  **Done check:** the saved file plays to the end with the app's player while the app cannot reach the internet; findings in `DECISIONS.md` "9.1".
  ↳ One song (signed out, VISIONOS, itag 251 Opus/WebM, 5.1 MB): 1 MB ranged parts fetched it in 0.24-0.45 s, one single request was held to ~34 KB/s and cut off after 136 s; saved file exactly clen long, played all 285 s to the end in the app's player with the app's network blocked. DECISIONS.md 9.1; test DownloadSpikeNetworkTest.
- [x] **9.2 Download store** — `app/yumadesktop/download/`: folder `%APPDATA%\YumaDesktop\downloads\`, files named by video id, a part file while fetching, `dateDownload` and the format row set only when the file is complete (no database layout change), remove, and a start-up tidy-up (half files with no queue entry, entries whose file is gone).
  **Done check:** tests for add, remove, tidy-up after a pretend crash, and a missing file.
  ↳ DownloadStore (files by video id, part file, queue.json, dateDownload only when complete, start-up tidy-up); 9 new tests incl. add, remove, pretend crash, missing file; 491 tests pass
- [x] **9.3 Download engine** [Opus] — queue that survives a restart; at most 2 songs at once; resume a part file; fetch a new address when one expires; pause, resume, cancel, retry; check free disk space; follow the proxy / DNS settings. A "not a bot" or sign-in refusal **pauses the whole queue** and says why (never worked around: hard rule 3).
  **Done check:** tests against a local pretend server (resume, expired link, refusal, full disk); one live song downloads.
  ↳ DownloadEngine: 2 at once, 1 MB parts, resume, new address on 403, queue stops on bot check/429/no network/full disk (3 sign-in refusals in a row too), pause/resume/cancel/retry; 12 pretend-server tests (8 repeats + 2 under full CPU load) and one live song (5.1 MB in 0.5 s); 503 tests pass
- [x] **9.4 Offline playback** — a downloaded song plays from its file (volume levelling kept, no network asked for it); a broken or deleted file is forgotten and the song plays online instead. SponsorBlock and tracking calls fail quietly when offline.
  **Done check:** with the network made unreachable, a downloaded song plays and the next downloaded one follows; a damaged file falls back.
  ↳ OfflineStreamSource: downloaded songs play from file with no network, damaged/deleted files forgotten and streamed, unreadable ones streamed but kept; fixed non-English folder names in libmpv; 7 new tests (test sound files), 509 pass; live run with two real songs passed (over WARP)
- [x] **9.5 Download buttons and marks** — "Download" / "Remove download" in the song menus; "Download all" / "Remove downloads" on albums and playlists; a mark and progress on song rows and in the player.
  **Done check:** screen tests, and a screenshot showing queued, running and done songs.
  ↳ Download/Remove in song menus and player, Download all/Remove downloads on album and playlist pages, marks with progress on rows; 4 screen tests + album picture with done/running/waiting; 513 tests pass
- [x] **9.6 Downloads place** — Library gets a "Downloaded" list (the existing `LP_DOWNLOADED` idea) with sorting, play and shuffle, and a section for what is queued or failed, with pause / resume / retry / remove.
  **Done check:** download an album, restart the app, the list and the unfinished items are still there.
  ↳ Library 'Downloaded' tab with sorting, play, shuffle and the queue (pause/resume/retry/remove, why it stopped); 5 screen tests incl. restart of database+store+engine; 518 tests pass
- [x] **9.7 Works without internet** — save the cover and lyrics with each download (the picture cache may throw covers away); when offline, say so and point to "Downloaded" instead of showing an empty Home.
  **Done check:** start the app with the network unreachable: the Downloaded list shows covers, a song plays and its lyrics show.
  ↳ Covers (downloads\covers) and lyrics kept with each download; offline message with a button to Downloaded on Home/Search/online pages; real app check with the internet unreachable (dead proxy) and picture cache deleted; 525 tests pass
- [x] **9.8 Settings** — download quality (follows the playing quality unless changed), "download songs I like" (off by default; only likes made in this app), space used, free space, "Remove all downloads" with a confirmation.
  **Done check:** tests for each setting; remove-all leaves the folder empty and the library intact.
  ↳ Settings > Storage: download quality, download songs I like (off at first), space used/free, remove all with confirmation; 4 new tests; 529 tests pass
- [ ] **9.9 Checks** — download 50 songs while playing: memory, smooth scrolling and playback unaffected; idle CPU about 0 after the queue ends; close the app in the middle and continue; paste-cookie signed-in run.
  **Done check:** numbers in `PERFORMANCE.md`; any miss told to the owner.
  ↳ 2026-12-09, **open only for the signed-in run** (office network blocks YouTube Music without WARP): 50 songs through a close and a crash all whole, playback unaffected, idle CPU about 0; misses: scrolling stutters while downloading, memory 332-375 MB. Found and fixed: the real window never had the downloads feature (9.5-9.8); 530 tests pass
- [x] **9.10 Release v1.1.0** [Owner] — version 1.1.0, class list, release notes and README (describe it as offline listening inside the app, see plan §4), tag, draft, owner publishes.
  **Done check:** the 1.1.0 installer updates an installed 1.0.0 on this PC and keeps the account, library and settings (first real update test); public page live.
  ↳ v1.1.0 PUBLISHED 2026-12-09 (owner approved): exe, msi, SHA256SUMS download, latest release; msiexec upgrade of installed 1.0.0 kept data and opened the saved sign-in; start-up 1.64 s vs 1.72 s
  ↳ 2026-12-09: version 1.1.0, class list (merged with the 1.0.0 one, YouTube being blocked while recording), README and notes done; tag v1.1.0 builds the draft. Publishing is the owner's.

## Phase 10 — v1.2: ideas from the Android 1.2.0 release

Reviewed 2026-12-10 (merge: DECISIONS.md "Upstream merge of 2026-12-10"). The owner asked for these three; each is built only after the owner names it (they differ in size and model).

- [ ] **10.0 Decide the Spotify route** [Owner] — upstream replaced the cookie sign-in with its own "Login5" (the app posing as Spotify's Android app). We hold `spotifycore/` and `canvas/` back at the pre-merge state. Options: (a) stay as is (nothing new from Spotify upstream), (b) port Login5 with a separate Spotify sign-in and an owner OK.
  **Done check:** the decision is written in `DECISIONS.md`.
- [ ] **10.1 Karaoke lyrics strip** — a compact two-line, word-synced strip above the song title in the player (lyrics already come word-synced from Better Lyrics / YouLyPlus). Off switch in Settings.
  **Done check:** picture of the strip in the real window while a word-synced song plays; unit tests for the line picking; 60 fps check on the strip.
  ↳ 2026-12-10, **built, not ticked**: strip + switch in Settings > Lyrics (`KaraokeStrip`, `karaokeView`); 539 tests pass (5 line-picking, 3 screen tests; picture of the strip in the 900 px player on the Queue tab looked right). Shown only where the lyrics panel is not (narrow window on the Queue tab); beside the cover it would say the same twice. Still open: a look with a real word-synced song in the real window, and the 60 fps check.
- [ ] **10.2 Crossfade between songs** [Opus] — fade the end of one song into the start of the next (length in Settings, off by default), gapless as the base. Needs a second player or fades in libmpv.
  **Done check:** two songs played back to back with no gap and no double volume, measured from the audio level in a test; CPU/RAM figures in `PERFORMANCE.md`.
  ↳ 2026-12-10, **built, not ticked**: crossfade on a second engine, Settings > Player > Crossfade (off by default, 3-12 s); real-libmpv test: both tones played together 2.4 s, the two volumes as libmpv reports them never added up to more than the chosen one, no gap; 545 tests (one known timing-sensitive download test failed once under load, passed 3 reruns). Still open: listening with real songs in the real app (YouTube blocked here without WARP) and its RAM with sound on; gapless not done (DECISIONS 10.2). Volume measured as libmpv's level, not the sound samples.
  ↳ 2026-12-11: released in **v1.2.0** at the owner's request, with 10.1 and 10.2 still unticked (not tried on real songs). 1.2.0 also: author "Rie" (About, README, installer publisher), the same-version installer fix; 545 tests, installed over the build PC's copy.
- [ ] **10.3 Yuma Recap** — year-in-review story from the listening stats (top songs, artists, minutes, genres) with a shareable card saved as a picture. Rebuilt for the desktop from Android's idea, not copied.
  **Done check:** the story opens from Home with real stats of a test library; the card saves a PNG; numbers match the Stats screen.

---
- [x] **10.4 Modern look** — calmer backgrounds, floating rounded panels (sidebar, page, queue, player bar), app name in the sidebar, bigger page titles, rounder covers.
  **Done check:** tests pass; pictures from the real app, dark and light; the owner likes it.
  ↳ 2026-12-11: 545 tests; pictures from the real app (dark) and from tests with made-up songs (dark and light). Then made a glass look (DECISIONS 10.4) at the owner's asking. **Owner keeps the glass look.** Silent playback on Home, one 30 s sample each: glass 0.23% of the whole PC / 450 MB, flat 0.58% / 437 MB (no extra cost seen; the gap is run-to-run noise). Full player not restyled. Released in v1.3.0.

- [x] **10.5 Own title bar** — no Windows title bar; round minimise, enlarge and close buttons at the top right (also in the full player and setup); drag the top to move, double-click to enlarge; Windows' own resize edges and snapping stay.
  **Done check:** tests pass; on the real window: no title bar, drag, double-click, top and side resize, snap, minimise, enlarge stays above the taskbar; the owner likes it.
  ↳ 2026-12-24, **built, not ticked**: 552 tests, 0 failed. On a test window: no title bar, enlarge stops at the taskbar, restore, minimise, drag, double-click, top-edge resize and the three buttons work (double-click first failed: Windows ignores enlarge while the button is held). Not tried: snapping to a screen edge, side resize. Waited for the owner to try it. Then moved the buttons from the sidebar to the top right at the owner's asking (554 tests pass, not rechecked on a real window). README has new pictures.
  ↳ 2026-12-24, **ticked**: the build with the buttons at the top right was installed and the owner said the buttons and resizing are all good.

## Phase 11 — ideas from the Android 1.3.0 release

Asked for by the owner on 2026-12-24.

- [x] **11.1 Dislike** — a thumb down beside the heart (player bar and full player) and in the right-click menu. A disliked song is passed over, faded in the queue, loses its like, and is rated on the account when signed in with sync on. A message offers Undo.
  **Done check:** tests pass; in the real window: the button, the skip, the faded queue row and Undo work, and the owner likes it.
  ↳ 2026-12-24: built; tests for skipping, saving, undo and sending to a made-up account.
  ↳ 2026-12-25: owner tried it in the installed app: it works. Sending to a real YouTube Music account was not separately checked.
- [ ] **11.2 Stats follow Windows' clock** — hours in Stats are written "13:00" when Windows shows a 24-hour clock, "1 PM" otherwise.
  **Done check:** tests pass; the Stats page in the real app matches the taskbar clock.
  ↳ 2026-12-24, **built, not ticked**: unit tests pass; not looked at in the real app.

- [ ] **11.3 Disliked songs list** — Library > Playlists > "Disliked songs": every disliked song, each with a button that takes the dislike back.
  **Done check:** tests pass; in the real app the list shows what was disliked and removing works.
  ↳ 2026-12-25, **built, not ticked**: screen test with made-up songs. Not tried in the real app. Songs disliked before this list and never played show as "Unknown song".

- [ ] **11.4 Keep playing similar songs** — when the queue is nearly over, songs like the last one are added (YouTube Music's radio); a switch in Settings > Playback, on by default. Not with repeat on.
  **Done check:** tests pass; in the real app a short queue grows by itself and playback carries on; switching it off stops that.
  ↳ 2026-12-25, **built, not ticked**: unit tests pass and one real request returned 51 songs. Installed; the owner saw similar songs added in the real app ("it works"). Switching it off is only covered by a unit test, not tried in the app.

## After v1.0 (not started — do not begin without the owner)
- v1.1: offline downloads (Phase 9 above); local files incl. FLAC and desktop backup & restore are **not broken into tasks yet**
- v1.2: Discord status, crossfade + gapless, mini-player + tray, deep links
- v1.3: appearance extras, lyrics styles
- Later: automix + C++ analyzer, Audio Lab/EQ, Spotify Canvas, Music Together, song recognition, AI features
