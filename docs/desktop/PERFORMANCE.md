# Performance measurements

Targets (DESKTOP-PLAN.md §7): installer ≤ 90 MB · RAM while playing ≤ 300 MB · window ready ≤ 2 s · 60 fps scrolling · ~0% CPU when paused.

| Date | Task | Build | Installer | RAM playing | Startup | Idle CPU | Scrolling | Notes |
|---|---|---|---|---|---|---|---|---|
| 2026-11-29 | 1.4 | dev run (`:app:run`, not packaged) | – | – | 2.8 s (2.8–3.1 s, 3 runs) ⚠️ | – | – | Over the 2 s target; was about 2.2 s at 1.1 with an empty window. Packaged-build speed-ups (AppCDS, shrinking) come in Phase 8; re-measure there |
