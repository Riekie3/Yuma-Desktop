# Decisions log

Results of spikes and any choice made during the work. Newest at the bottom. Format: `## <task id> — <title> (YYYY-MM-DD)`, then what was found, the options and what was chosen (and by whom, if it needed the owner).

## Plan-level decisions (2026-11-29, owner)
- Public release under GPL-3.0, repo Riekie3/Yuma-Desktop, app name "Yuma Desktop".
- Kotlin / Compose Desktop port (Rust/Tauri rejected for feature parity).
- v1 scope: see DESKTOP-PLAN.md §3 and §9.
- Lossless streaming sources (Qobuz token pool, Monochrome relays, own-account Qobuz) are permanently out.
- Player default: libmpv via JNA; vlcj as the fallback, decided by measurement in task 0.6.
- Login web view: KCEF downloaded on demand (not bundled), plus paste-cookie fallback.

## 0.3 — Upstream JVM modules build on Windows (2026-11-29)
- **Command:** `./gradlew :core:innertube:build` from the repo root, JDK 21.0.13 (Temurin), Gradle 9.6.1 (upstream wrapper), no Android SDK installed.
- **Result: FAIL (expected).** `buildSrc` compiled, then configuration stopped at the Android app:
  `A problem occurred configuring project ':app'. > SDK location not found. Define a valid SDK location with an ANDROID_HOME environment variable or by setting the sdk.dir path in ... local.properties`
- **Meaning:** the root build configures every module, including `:app` (Android), so no module can be built from the root without the Android SDK. Nothing in `core/innertube` itself was compiled or tested.
- **Decision:** no change. This confirms the plan: task 0.4 creates the standalone `desktop/` build that includes only the pure-JVM modules, so the Android SDK is never needed.

## 0.4 — Standalone desktop build (2026-11-29)
- `desktop/` is its own Gradle build (Gradle 9.6.1 wrapper copied from upstream). `settings.gradle.kts` includes the 16 pure-JVM upstream modules **by path under their upstream project names** (`:core`, `:core:innertube`, `:lyrics:kugou`, …) so their build files work unchanged. It uses the upstream catalog read-only as `libs` and adds `gradle/desktop.versions.toml` as `dlibs`.
- Not included: `flaccore` (lossless is out) and every Android module.
- Root `desktop/build.gradle.kts` declares the plugins `apply false` and adds upstream's `-Xconsistent-data-class-copy-visibility` flag to every module.
- Build output of upstream modules lands in their own `build/` folders (already git-ignored upstream).
- **Done check passed:** `cd desktop; .\gradlew.bat :core:innertube:build` → BUILD SUCCESSFUL with no Android SDK (compile + unit tests of `:cipher-api`, `:morideobfuscator`, `:core:innertube`). A full `.\gradlew.bat build` of all 17 modules also passes (only upstream warnings).

## 0.5 — Versions that work with Kotlin 2.4.0 (2026-11-29)
Kotlin stays at upstream's **2.4.0**; the Compose compiler is the Kotlin plugin of the same version. Every library below was checked in a throwaway module (`desktop/spikes/libcheck`, git-ignored): all resolved, compiled, and ran.

| Library | Version | Checked how |
|---|---|---|
| Compose Multiplatform (plugin + runtime) | 1.12.2 (newest stable; 1.13 is RC) | App window opens; off-screen render |
| JetBrains Material3 | 1.9.0 (newest stable; set explicitly because `compose.material3` is deprecated) | Rendered |
| Lifecycle ViewModel Compose (JetBrains) | 2.11.0 | Compiled |
| Koin core / compose / compose-viewmodel | 4.2.2 | Started Koin, resolved a value |
| Room (KMP, JVM) + KSP | 2.8.5 + KSP 2.3.14 | Created DB, inserted and read a row |
| SQLite bundled driver | 2.7.1 | Used by the Room check |
| DataStore Preferences core | 1.3.0 | Wrote and read a value |
| Coil 3 (compose + okhttp) | 3.6.3 | Rendered `AsyncImage` |
| Haze | 2.1.0 | Rendered `hazeSource` |
| kmpalette | 3.1.0 (from 2024: recheck in task 5.1) | Classes load |
| Compottie | 2.3.3 | Rendered a composition call |
| JNA + jna-platform | 5.19.1 | Loaded native |
| vlcj | 4.12.1 (5.x is milestones only) | Classes load (playback in 0.6) |
| KCEF | 2025.03.23 | Classes load (web view in 0.8) |
| kotlinx-coroutines-swing | 1.11.0 | App runs |

- KCEF pulls JOGL from the **JogAmp Maven repo**; added to `desktop/settings.gradle.kts` as `exclusiveContent` for `org.jogamp` only.
- **Screenshots:** the app's `-PsmokeShot=<png>` renders the window content **off-screen** (`ImageComposeScene`). A first attempt used a screen capture and picked up other windows on the owner's screen; that file was deleted immediately and screen capture is not used.
- **Done check passed:** `.\gradlew.bat :app:run -PsmokeTest=1 -PsmokeShot=...` → window "Yuma Desktop" shown at 1200×780 and closed itself.
