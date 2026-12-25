# Rust rebuild: review notes

Started at commit `38a52182`.

### R3.3 Buttons and friends
- Done when:
  - Gallery looked at next to `YdsGallery`: ran `compare.ps1 -Only yds-gallery-dark,yds-gallery-light,yds-gallery-lightweight` and opened all three side-by-side PNGs plus `--shot gallery=shots\gallery-controls.png`. Layout, typography, colours, pill chips, active/inactive list items, grid items, glass cards (~6 px tighter vertically than Compose), settings group & switch, marquee (faded clip when animated, ellipsis in lightweight), sine wave, blurred vs flat glass, 7 cover swatches + 6-stop gradient bar with play icon shadow, shimmer vertical fade + placeholders, 5 WebP mascots, and empty state + filled button all match `YdsGallery` closely. All extra controls (4 button kinds, 4 icon button kinds, tabs, checkboxes, radio rows, outlined chips, picker row, standard/compact/disabled sliders, determinate/indeterminate linear & circular progress, pill/dot/explicit badges) render cleanly on `gallery`.
  - Each control works with mouse, keyboard and screen reader: added `yd-ui/tests/controls.rs` (4 tests) verifying mouse click on every control, disabled controls ignoring clicks, slider drag/release/arrows/Home/End/RTL, Tab+Enter activation, animation on/off frame requests, and asserting every clickable/slider node carries a non-empty `Access::name` and non-default `Access::role`. Live UI Automation / AccessKit tree comes in R3.5.
  - Full `check.ps1`: `ALL GREEN (Rust tests: 231, Kotlin tests: 450)`.
- Decisions:
  - Extended `Access` (`node.rs`) with `Role`, `checked`, `selected`, `disabled`, `value`, `value_text`, `description` now so every control emits full semantic metadata ready for R3.5.
  - Made `Kind::Slider`, `Kind::Wave`, `Kind::Progress`, `Kind::Image`, `TextSpec::marquee`, and `Paint::shimmer` first-class primitives in `yd-ui` so pages in phases 4–6 do not need custom draw callbacks.
  - Embedded the 5 mascot WebP assets via `include_bytes!` in `yd-ui/src/controls.rs` and cached their decoded device bitmaps inside `Pictures::statics` (cleared on `DeviceLost`).
  - Ported `ArtworkColors.gradient` into `yd-ui/src/palette.rs` so `YdsGallery` and later the full player (R5.6) share one implementation.
- Unsure:
  - `yd-ui/src/paint.rs` (`paint_node` shimmer layer): the sweeping horizontal light band uses a 5-stop gradient mask inside the vertical fade layer; visually matches `yds-gallery-dark` at t=0 and `yds-gallery-lightweight` with animations off, but real-time motion smoothness in a live window has not been watched by eye yet.
  - `yd-ui/src/canvas.rs` (`text_marquee`): uses `push_layer` with a horizontal fade mask and draws two shifted copies; not yet watched live in a window on RTL overflowing text.
  - `yd-ui/src/controls.rs` (`tabs`): each tab column hugs a `fill_width` indicator so tabs share width equally like M3 `PrimaryTabRow`; check whether scrollable tabs are needed later in Search/Explore.
- Not done or not tested:
  - Live mouse/keyboard feel on screen; live UI Automation read-out (done in R3.5).
- Existing tests changed: none.
