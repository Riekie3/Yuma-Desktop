# Performance measurements

Targets (DESKTOP-PLAN.md §7): installer ≤ 90 MB · RAM while playing ≤ 300 MB · window ready ≤ 2 s · 60 fps scrolling · ~0% CPU when paused.

| Date | Task | Build | Installer | RAM playing | Startup | Idle CPU | Scrolling | Notes |
|---|---|---|---|---|---|---|---|---|
| 2026-11-29 | 1.4 | dev run (`:app:run`, not packaged) | – | – | 2.8 s (2.8–3.1 s, 3 runs) ⚠️ | – | – | Over the 2 s target; was about 2.2 s at 1.1 with an empty window. Packaged-build speed-ups (AppCDS, shrinking) come in Phase 8; re-measure there |
| 2026-11-29 | 1.6 | dev run (`:app:run`, not packaged) | – | – | 3.2 s (3.1–3.3 s, 3 runs) ⚠️ | – | Off-screen CPU rendering of search results: median 2.6 ms, p95 5.8 ms, max 11.9 ms per frame, 0 of 360 over 16.7 ms | Startup keeps growing (2.2 → 2.8 → 3.2 s) and is over the 2 s target. The real window was not scrolled by hand |
