// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Drawing, the window, nodes, layout, controls, animation, colours and screen readers.

pub mod access;
pub mod anim;
pub mod area;
pub mod backdrop;
pub mod canvas;
pub mod controls;
pub mod decode;
pub mod edit;
pub mod geometry;
pub mod glass;
pub mod gpu;
pub mod icons;
pub mod input;
pub mod interact;
pub mod layout;
pub mod node;
pub mod paint;
pub mod palette;
pub mod path;
pub mod pictures;
pub mod png;
pub mod popup;
pub mod rows;
pub mod text;
pub mod textbox;
pub mod theme;
pub mod toolkit;
pub mod window;

/// What drawing reports when Windows refuses.
pub use windows::core::Error;
