# Changes to upstream files

We avoid editing upstream (MuwMx/YumaPlayer) files so merges stay easy. If one is ever truly needed, log it here. Mark the edit in code with `// YUMA-DESKTOP:`.

| Date | File | Why | Task |
|---|---|---|---|
| 2026-11-30 | `core/innertube/.../innertube/pages/NewPipe.kt` | Its downloader read the proxy only once, at start; after a change it would have kept connecting the old way (past a newly set proxy). It now asks at each connection. | 2.12 |
| 2026-12-01 | `core/innertube/.../innertube/models/MusicResponsiveHeaderRenderer.kt` | An empty playlist (such as "Liked music" of an account with no likes) answers without header buttons, and reading it failed. `buttons` now defaults to none. | 4.4 |
| 2026-12-01 (dropped 2026-12-10, upstream removed its random name) | `spotifycore/.../spotify/net/SpotifyGqlExecutor.kt` | Every Spotify request went out under a new, randomly made-up browser name. That is a way around rate limits, which the desktop rules forbid; one fixed browser name is used instead. | 4.6 |
| 2026-12-02, reworded 2026-12-25 | `README.md` | One note at the very top: this is the Android app's read-me, kept for reference. The repository's front page is our own `.github/README.md`, which GitHub shows ahead of the root one. On an upstream merge, keep the note and take upstream's text below it. | 8.5 |
| 2026-12-24 | `core/innertube/.../innertube/models/Thumbnails.kt` | A live search answer held an item whose picture had no list of sizes, and the whole search failed to read. The list now defaults to none, so that item just has no picture or is left out. | upstream merge |
