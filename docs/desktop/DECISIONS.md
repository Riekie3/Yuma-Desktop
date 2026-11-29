# Decisions log

Results of spikes and any choice made during the work. Newest at the bottom. Format: `## <task id> — <title> (YYYY-MM-DD)`, then what was found, the options and what was chosen (and by whom, if it needed the owner).

## Plan-level decisions (2026-11-29, owner)
- Public release under GPL-3.0, repo Riekie3/Yuma-Desktop, app name "Yuma Desktop".
- Kotlin / Compose Desktop port (Rust/Tauri rejected for feature parity).
- v1 scope: see DESKTOP-PLAN.md §3 and §9.
- Lossless streaming sources (Qobuz token pool, Monochrome relays, own-account Qobuz) are permanently out.
- Player default: libmpv via JNA; vlcj as the fallback, decided by measurement in task 0.6.
- Login web view: KCEF downloaded on demand (not bundled), plus paste-cookie fallback.
