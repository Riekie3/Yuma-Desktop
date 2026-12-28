// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Phase 5 player UI: now-playing bar, speed & sleep timer menus, queue panel,
//! lyrics panel, karaoke strip and full player.

pub mod bar;
pub mod full;
pub mod karaoke;
pub mod lyrics;
pub mod menus;
pub mod queue;

#[cfg(test)]
mod tests;
