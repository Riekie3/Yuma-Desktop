// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Draws all icons with their names into `desktop/rust/shots/icons.png`, to be looked at.

use std::path::Path;

use yd_ui::geometry::Rect;
use yd_ui::gpu::draw_picture;
use yd_ui::icons::IconId;
use yd_ui::theme::{Colors, text};
use yd_ui::toolkit::Toolkit;

#[test]
fn all_icons_on_one_picture() {
    const COLUMNS: usize = 8;
    const CELL: (f32, f32) = (150.0, 92.0);
    let rows = IconId::ALL.len().div_ceil(COLUMNS);
    let colors = Colors::DARK;
    let toolkit = Toolkit::new().expect("a toolkit");
    let (width, height) = (COLUMNS as f32 * CELL.0, rows as f32 * CELL.1);
    let picture = draw_picture(&toolkit, width, height, 1.0, true, |canvas| {
        canvas.clear(colors.background);
        for (index, icon) in IconId::ALL.iter().enumerate() {
            let x = (index % COLUMNS) as f32 * CELL.0;
            let y = (index / COLUMNS) as f32 * CELL.1;
            let data = icon.data();
            // Twice the size, so that the shapes can be judged; the small one as in the app.
            canvas.icon(*icon, Rect::new(x + 30.0, y + 8.0, 48.0, 48.0), colors.on_surface);
            canvas.icon(*icon, Rect::new(x + 98.0, y + 20.0, 24.0, 24.0), colors.primary);
            canvas.text(
                data.name,
                Rect::new(x + 8.0, y + 64.0, CELL.0 - 12.0, 20.0),
                &text::BODY_SMALL,
                colors.on_surface_variant,
            );
        }
    })
    .expect("a picture");

    // Every cell has something drawn where its large icon is.
    let background = picture.pixel(0, 0);
    for (index, icon) in IconId::ALL.iter().enumerate() {
        let left = (index % COLUMNS) as u32 * CELL.0 as u32 + 30;
        let top = (index / COLUMNS) as u32 * CELL.1 as u32 + 8;
        let drawn = (0..48)
            .flat_map(|y| (0..48).map(move |x| (left + x, top + y)))
            .filter(|&(x, y)| picture.pixel(x, y) != background)
            .count();
        assert!(drawn > 60, "{}: only {drawn} pixels", icon.data().name);
    }

    let file = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../shots/icons.png");
    yd_ui::png::save(&picture, &file).expect("the picture is written");
}
