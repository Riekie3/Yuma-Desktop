// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! The messages of pictures. The other half is `desktop/brain/src/main/kotlin/CoverWire.kt`;
//! `tests/wire_parts.rs` keeps the two in step.

use serde::{Deserialize, Serialize};

/// `{"ask":"cover","req":12,"url":"…","px":120}`; the answer is an [`Answer`], or the error
/// "NO_PICTURE" or "CANCELLED".
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "ask", rename_all = "snake_case", deny_unknown_fields)]
pub enum Ask {
    Cover { req: u32, url: String, px: u32 },
}

impl Ask {
    pub fn req(&self) -> u32 {
        match self {
            Self::Cover { req, .. } => *req,
        }
    }
}

/// `{"do":"…"}`
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(tag = "do", rename_all = "snake_case", deny_unknown_fields)]
pub enum Command {
    /// The picture of `req` is not needed any more: its place among the downloads is given up.
    CoverCancel {
        req: u32,
    },
    ClearPictures,
}

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(deny_unknown_fields)]
pub struct Answer {
    pub path: String,
}
