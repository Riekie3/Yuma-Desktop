// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/player/PlayerBackdrop.kt.

//! Cached full-player backdrop: blurs a small copy of the current cover once per cover (and
//! blur radius) and keeps the resulting device bitmap until the cover changes or the graphics
//! device is lost. When blur is disabled or running on software rendering, paints a calm vertical
//! gradient extracted from the cover instead.

use std::rc::Rc;
use std::time::Instant;

use windows::Win32::Graphics::Direct2D::Common::*;
use windows::Win32::Graphics::Direct2D::*;
use windows::Win32::Graphics::Dxgi::Common::DXGI_FORMAT_B8G8R8A8_UNORM;
use windows::core::Result;

use crate::canvas::Canvas;
use crate::geometry::Rect;
use crate::gpu::properties;
use crate::node::Fill;
use crate::pictures::{Pictures, Want};
use crate::theme::Color;

/// Base dark backdrop colour (`PlayerBackdrop.kt::Night`).
pub const NIGHT: Color = Color { r: 11.0 / 255.0, g: 11.0 / 255.0, b: 15.0 / 255.0, a: 1.0 };
/// Small square cover size blurred for the backdrop.
pub const BACKDROP_PX: u32 = 128;
/// Default blur radius in DIP (`PreferenceKeys.kt::blurRadius`).
pub const DEFAULT_BLUR_RADIUS: f32 = 42.0;

struct Kept {
    url: Rc<str>,
    blur_radius: f32,
    bitmap: ID2D1Bitmap1,
}

/// Device-owned cached full-player backdrop.
#[derive(Default)]
pub struct Backdrop {
    kept: Option<Kept>,
    second: Option<ID2D1DeviceContext>,
    /// How many cover blurs have been computed (for unit tests proving it runs once per cover).
    pub blurred: u64,
}

impl Backdrop {
    /// Drops all GPU resources on `DeviceLost`.
    pub fn lose_device(&mut self) {
        self.kept = None;
        self.second = None;
    }

    /// Draws the full-player backdrop across `window`.
    ///
    /// With `blur == true`, blurs the `BACKDROP_PX` cover once and caches it, then draws it
    /// aspect-filled with a 60% dark scrim. With `blur == false`, draws the 3-stop vertical
    /// gradient extracted from the cover.
    pub fn draw(
        &mut self,
        canvas: &mut Canvas,
        cover_url: Option<&str>,
        blur: bool,
        blur_radius: f32,
        pictures: &mut Pictures,
        now: Instant,
    ) {
        let window = canvas.size();
        let full = Rect::new(0.0, 0.0, window.width, window.height);
        canvas.clear(NIGHT);
        let Some(url) = cover_url.filter(|u| !u.trim().is_empty()) else {
            return;
        };

        if blur {
            let url_rc: Rc<str> = Rc::from(url);
            let want = Want { url: url_rc.clone(), px: BACKDROP_PX };
            let needs_blur = !self
                .kept
                .as_ref()
                .is_some_and(|k| k.url.as_ref() == url && (k.blur_radius - blur_radius).abs() < 0.05);
            if needs_blur && let Some((source, _)) = pictures.bitmap(canvas, &want, now, false) {
                let sigma = (blur_radius / 6.0).clamp(0.5, 24.0);
                if let Ok(bitmap) = self.blur_bitmap(canvas, &source, sigma) {
                    self.blurred += 1;
                    self.kept = Some(Kept { url: url_rc, blur_radius, bitmap });
                }
            }
            if let Some(kept) = self.kept.as_ref().filter(|k| k.url.as_ref() == url) {
                let side = window.width.max(window.height);
                let place = Rect::new((window.width - side) / 2.0, (window.height - side) / 2.0, side, side);
                canvas.bitmap_in(&kept.bitmap, place, full, 0.0, 1.0);
                canvas.fill_rect(full, Color::argb(0x9900_0000));
                return;
            }
        }

        // Gradient fallback (used when blur is disabled, software rendering, or while cover loads).
        let grad = pictures.gradient(url).or_else(|| {
            pictures.ensure_colour(Rc::from(url));
            None
        });
        if let Some([c0, c1]) = grad {
            let top = lerp_color(Color::opaque(c0), NIGHT, 0.45);
            let mid = lerp_color(Color::opaque(c1), NIGHT, 0.70);
            let stops: Rc<[(f32, Color)]> = Rc::from([(0.0, top), (0.5, mid), (1.0, NIGHT)]);
            canvas.fill(full, 0.0, &Fill::Vertical(stops));
        }
    }

    fn blur_bitmap(&mut self, canvas: &Canvas, source: &ID2D1Bitmap1, sigma: f32) -> Result<ID2D1Bitmap1> {
        let context = canvas.context();
        if self.second.is_none() {
            // SAFETY: another device context of the same D2D device.
            self.second =
                Some(unsafe { context.GetDevice()?.CreateDeviceContext(D2D1_DEVICE_CONTEXT_OPTIONS_NONE)? });
        }
        let Some(second) = &self.second else { return Err(windows::core::Error::from_thread()) };
        // SAFETY: renders a small Gaussian-blurred copy of `source` into a fresh target bitmap on
        // the secondary context, then clears its target before the main context reads it.
        unsafe {
            let size = source.GetPixelSize();
            let mut look = properties(D2D1_BITMAP_OPTIONS_TARGET);
            look.pixelFormat.format = DXGI_FORMAT_B8G8R8A8_UNORM;
            let target = second.CreateBitmap(size, None, 0, &look)?;
            let blur = second.CreateEffect(&CLSID_D2D1GaussianBlur)?;
            blur.SetInput(0, source, true);
            blur.SetValue(
                D2D1_GAUSSIANBLUR_PROP_STANDARD_DEVIATION.0 as u32,
                D2D1_PROPERTY_TYPE_FLOAT,
                &sigma.to_le_bytes(),
            )?;
            blur.SetValue(
                D2D1_GAUSSIANBLUR_PROP_BORDER_MODE.0 as u32,
                D2D1_PROPERTY_TYPE_ENUM,
                &D2D1_BORDER_MODE_HARD.0.to_le_bytes(),
            )?;
            second.SetTarget(&target);
            second.BeginDraw();
            second.DrawImage(
                &blur.GetOutput()?,
                None,
                None,
                D2D1_INTERPOLATION_MODE_LINEAR,
                D2D1_COMPOSITE_MODE_SOURCE_COPY,
            );
            let ended = second.EndDraw(None, None);
            second.SetTarget(None);
            ended?;
            Ok(target)
        }
    }
}

fn lerp_color(a: Color, b: Color, t: f32) -> Color {
    let mix = |x: f32, y: f32| x + (y - x) * t;
    Color { r: mix(a.r, b.r), g: mix(a.g, b.g), b: mix(a.b, b.b), a: 1.0 }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::geometry::Size;
    use crate::gpu::{Picture, draw_picture};
    use crate::pictures::Out;
    use crate::png;
    use crate::toolkit::Toolkit;

    #[test]
    fn backdrop_blurs_once_per_cover_across_multiple_frames() {
        let dir = std::env::temp_dir().join(format!("yd-backdrop-test-{}", std::process::id()));
        let _ = std::fs::create_dir_all(&dir);
        let cover_path = dir.join("cover.png");
        let mut pixels = Vec::with_capacity(64 * 64 * 4);
        for y in 0..64u32 {
            for x in 0..64u32 {
                pixels.extend_from_slice(&[(x * 4) as u8, (y * 3) as u8, 180, 255]);
            }
        }
        png::save(&Picture { width: 64, height: 64, pixels }, &cover_path).expect("save cover");

        let toolkit = Toolkit::new().expect("toolkit");
        let mut pictures = Pictures::new(|| {});
        let mut backdrop = Backdrop::default();
        let size = Size { width: 400.0, height: 300.0 };
        let url = "https://example.invalid/cover.png";

        // Frame 1 asks for the cover; answer it and wait for decode.
        let _ = draw_picture(&toolkit, size.width, size.height, 1.0, true, |canvas| {
            backdrop.draw(canvas, Some(url), true, DEFAULT_BLUR_RADIUS, &mut pictures, Instant::now());
        })
        .expect("frame 1");
        for out in pictures.take_out() {
            if let Out::Ask { req, .. } = out {
                pictures.answered(req, Some(&cover_path.to_string_lossy()));
            }
        }
        assert!(pictures.wait(std::time::Duration::from_secs(5)));
        pictures.collect();

        // Draw 3 frames with the same cover: blur must run ONCE, not 3 times.
        let _ = draw_picture(&toolkit, size.width, size.height, 1.0, true, |canvas| {
            for _ in 0..3 {
                backdrop.draw(canvas, Some(url), true, DEFAULT_BLUR_RADIUS, &mut pictures, Instant::now());
            }
        })
        .expect("frames 2..4");
        assert_eq!(backdrop.blurred, 1, "backdrop blur must run once per cover");

        let _ = std::fs::remove_dir_all(&dir);
    }
}
