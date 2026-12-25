// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/yds/Glass.kt (glassPanel).

//! Real glass: what was drawn behind a panel, blurred, tinted and grained. Only the strip behind
//! the glass is blurred, at half size, and the result is kept while nothing behind it changes.
//!
//! The pixels behind are copied out of the picture being drawn, so they are right only where
//! this frame has drawn them: a new blur is made only when the whole strip was redrawn.

use std::collections::{HashMap, HashSet};

use windows::Win32::Graphics::Direct2D::Common::*;
use windows::Win32::Graphics::Direct2D::*;
use windows::Win32::Graphics::Dxgi::Common::DXGI_FORMAT_B8G8R8A8_UNORM;
use windows::core::{Interface, Result};

use crate::canvas::Canvas;
use crate::geometry::Rect;
use crate::gpu::{Picture, properties};
use crate::layout::Id;
use crate::node::Fill;
use crate::theme::{Color, dimens};

const NOISE_SIDE: u32 = 128;

struct Kept {
    rect: Rect,
    behind: u64,
    blur: f32,
    /// Where the blurred strip lies, in DIP.
    place: Rect,
    strip: ID2D1Bitmap1,
}

/// The blurred strips and what is needed to make them. All of it belongs to the graphics device.
#[derive(Default)]
pub struct Glass {
    kept: HashMap<Id, Kept>,
    /// Draws the blur beside the frame, which has its clips open.
    second: Option<ID2D1DeviceContext>,
    noise: Option<ID2D1Bitmap1>,
    /// How many blurs have been made, for tests.
    pub blurred: u64,
}

/// One panel of glass.
#[derive(Clone, Copy, Debug)]
pub struct Panel {
    pub id: Id,
    pub rect: Rect,
    pub radius: f32,
    /// The panel's colour; the tint is this, see-through.
    pub color: Color,
    /// The strength of the blur setting, in DIP.
    pub blur: f32,
    /// A number that changes whenever something behind the glass does.
    pub behind: u64,
}

impl Glass {
    /// The graphics device is gone.
    pub fn lose_device(&mut self) {
        self.kept.clear();
        self.second = None;
        self.noise = None;
    }

    /// Drops cached blur strips for panels that are no longer on screen (GATE-A #3).
    pub fn retain(&mut self, live: &HashSet<Id>) {
        self.kept.retain(|id, _| live.contains(id));
    }

    /// How many panels currently hold a cached blur strip.
    pub fn len(&self) -> usize {
        self.kept.len()
    }

    pub fn is_empty(&self) -> bool {
        self.kept.is_empty()
    }

    /// Draws the glass without its edges. False: no blur could be had, draw it flat.
    pub(crate) fn draw(&mut self, canvas: &mut Canvas, panel: Panel) -> bool {
        // As Android and Skia turn a radius into the spread of a blur.
        let sigma = panel.blur * 0.57735 + 0.5;
        let place = strip(canvas, panel.rect, sigma * 3.0);
        if place.width <= 0.0 || place.height <= 0.0 {
            return false;
        }
        let same = |kept: &Kept| kept.rect == panel.rect && kept.blur == panel.blur;
        let current = self.kept.get(&panel.id).is_some_and(|kept| same(kept) && kept.behind == panel.behind);
        if !current && canvas.redrawn(place) {
            match self.blur(canvas, place, sigma) {
                Ok(bitmap) => {
                    self.blurred += 1;
                    let kept = Kept {
                        rect: panel.rect,
                        behind: panel.behind,
                        blur: panel.blur,
                        place,
                        strip: bitmap,
                    };
                    self.kept.insert(panel.id, kept);
                }
                Err(_) => return false,
            }
        }
        // Behind it was not redrawn: the strip of before is the best there is.
        let Some(kept) = self.kept.get(&panel.id).filter(|kept| same(kept)) else { return false };
        canvas.bitmap_in(&kept.strip, kept.place, panel.rect, panel.radius, 1.0);
        let tint = panel.color.with_alpha(panel.color.a * dimens::HAZE_TINT_ALPHA);
        canvas.fill(panel.rect, panel.radius, &Fill::Solid(tint));
        if self.noise.is_none() {
            self.noise = canvas.bitmap_from(&noise());
        }
        if let Some(noise) = &self.noise {
            canvas.tiled(noise, panel.rect, panel.radius, dimens::HAZE_NOISE_FACTOR);
        }
        true
    }

    fn blur(&mut self, canvas: &Canvas, place: Rect, sigma: f32) -> Result<ID2D1Bitmap1> {
        let context = canvas.context();
        let scale = canvas.scale();
        let pixel = |dips: f32| (dips * scale).round().max(0.0) as u32;
        let (left, top) = (pixel(place.x), pixel(place.y));
        let (width, height) = (pixel(place.width).max(1), pixel(place.height).max(1));
        if self.second.is_none() {
            // SAFETY: another context of the device of this one.
            self.second =
                Some(unsafe { context.GetDevice()?.CreateDeviceContext(D2D1_DEVICE_CONTEXT_OPTIONS_NONE)? });
        }
        let Some(second) = &self.second else { return Err(windows::core::Error::from_thread()) };
        // SAFETY: what has been drawn so far is put into the target, then the strip is copied
        // out of it into a bitmap of the same format. The second context draws into its own
        // bitmap and lets go of it before the first one reads it.
        unsafe {
            context.Flush(None, None)?;
            let target: ID2D1Bitmap1 = context.GetTarget()?.cast()?;
            let mut look = properties(D2D1_BITMAP_OPTIONS_NONE);
            look.pixelFormat = target.GetPixelFormat();
            let behind = context.CreateBitmap(D2D_SIZE_U { width, height }, None, 0, &look)?;
            let area = D2D_RECT_U { left, top, right: left + width, bottom: top + height };
            behind.CopyFromBitmap(None, &target, Some(&area))?;

            // Half the pixels for the same place, and the blur is worked out at that size. All
            // of it in pixels (every bitmap at 96 DPI), so that nothing rescales on the way.
            let mut small = properties(D2D1_BITMAP_OPTIONS_TARGET);
            small.pixelFormat.format = DXGI_FORMAT_B8G8R8A8_UNORM;
            let size = D2D_SIZE_U { width: width.div_ceil(2), height: height.div_ceil(2) };
            let strip = second.CreateBitmap(size, None, 0, &small)?;
            let half = second.CreateEffect(&CLSID_D2D1Scale)?;
            half.SetInput(0, &behind, true);
            let both = [0.5f32.to_le_bytes(), 0.5f32.to_le_bytes()].concat();
            half.SetValue(D2D1_SCALE_PROP_SCALE.0 as u32, D2D1_PROPERTY_TYPE_VECTOR2, &both)?;
            half.SetValue(
                D2D1_SCALE_PROP_BORDER_MODE.0 as u32,
                D2D1_PROPERTY_TYPE_ENUM,
                &D2D1_BORDER_MODE_HARD.0.to_le_bytes(),
            )?;
            let blur = second.CreateEffect(&CLSID_D2D1GaussianBlur)?;
            blur.SetInput(0, &half.GetOutput()?, true);
            blur.SetValue(
                D2D1_GAUSSIANBLUR_PROP_STANDARD_DEVIATION.0 as u32,
                D2D1_PROPERTY_TYPE_FLOAT,
                &(sigma * scale / 2.0).to_le_bytes(),
            )?;
            blur.SetValue(
                D2D1_GAUSSIANBLUR_PROP_BORDER_MODE.0 as u32,
                D2D1_PROPERTY_TYPE_ENUM,
                &D2D1_BORDER_MODE_HARD.0.to_le_bytes(),
            )?;
            second.SetTarget(&strip);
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
            Ok(strip)
        }
    }
}

/// The part of the window that shows through, with room for the blur to reach, on whole pixels.
fn strip(canvas: &Canvas, rect: Rect, reach: f32) -> Rect {
    let scale = canvas.scale();
    let size = canvas.size();
    let down = |v: f32| (v * scale).floor() / scale;
    let up = |v: f32| (v * scale).ceil() / scale;
    let left = down((rect.x - reach).max(0.0));
    let top = down((rect.y - reach).max(0.0));
    let right = up((rect.right() + reach).min(size.width));
    let bottom = up((rect.bottom() + reach).min(size.height));
    Rect::new(left, top, (right - left).max(0.0), (bottom - top).max(0.0))
}

/// A tile of grey grain, the same every time.
fn noise() -> Picture {
    let mut seed = 0x2545_F491u32;
    let pixels = (0..NOISE_SIDE * NOISE_SIDE)
        .flat_map(|_| {
            seed ^= seed << 13;
            seed ^= seed >> 17;
            seed ^= seed << 5;
            let grey = (seed >> 24) as u8;
            [grey, grey, grey, 255]
        })
        .collect();
    Picture { width: NOISE_SIDE, height: NOISE_SIDE, pixels }
}
