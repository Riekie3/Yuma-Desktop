// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! The colour read from a cover, against what the old app picks from the same files (step R2.5).
//!
//! The values were written once on 2026-12-25 by a temporary test that ran the old app's
//! `ArtworkColors.load` and `themeColor` on `fixtures/covers/` (made by `tools/covers.py`).

use std::path::Path;

use yd_ui::decode::{Decoder, Fit};
use yd_ui::palette::{SAMPLE_SIZE, theme_color};

const OLD: [u32; 20] = [
    0x1060C0, 0x902048, 0x30C040, 0xA8A8A8, 0xB01018, 0x28A040, 0x008080, 0x18E0A0, 0x70D0C0, 0x586868,
    0x30B8B8, 0x306888, 0x28E050, 0x406010, 0xB05870, 0x507048, 0x38E858, 0x387830, 0x189058, 0x282828,
];

/// The most one channel may differ: two steps of the library's five bits.
const NEAR: u32 = 16;

#[test]
fn the_colour_of_20_made_up_covers_is_near_the_old_apps() {
    let folder = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../fixtures/covers");
    let decoder = Decoder::new().expect("a decoder");
    let (mut same, mut worst, mut far) = (0, 0, Vec::new());
    for (index, &old) in OLD.iter().enumerate() {
        let name = format!("c{:02}.png", index + 1);
        let picture = decoder.decode(&folder.join(&name), SAMPLE_SIZE, Fit::Inside).expect("decoded");
        let new = theme_color(&picture);
        let apart = [16, 8, 0].map(|at| ((old >> at) & 0xFF).abs_diff((new >> at) & 0xFF));
        let most = apart.into_iter().max().unwrap_or(0);
        println!("{name}: old {old:06X}, new {new:06X}, apart {most}");
        same += u32::from(most == 0);
        worst = worst.max(most);
        if most > NEAR {
            far.push(name);
        }
    }
    println!("{same} of 20 exactly the same, the largest difference {worst}");
    assert!(far.is_empty(), "too far from the old app's colour: {far:?}");
}
