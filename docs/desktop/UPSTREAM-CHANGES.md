# Changes to upstream files

We avoid editing upstream (MuwMx/YumaPlayer) files so merges stay easy. If one is ever truly needed, log it here. Mark the edit in code with `// YUMA-DESKTOP:`.

| Date | File | Why | Task |
|---|---|---|---|
| 2026-11-30 | `core/innertube/.../innertube/pages/NewPipe.kt` | Its downloader read the proxy only once, at start; after a change it would have kept connecting the old way (past a newly set proxy). It now asks at each connection. | 2.12 |
