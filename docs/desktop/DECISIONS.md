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
