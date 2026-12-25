// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! The graphics device: Direct3D 11 with a Direct2D device context. Everything in here can be
//! lost (driver update, sleep, Win+Ctrl+Shift+B) and is then thrown away and made again.

use windows::Win32::Foundation::HMODULE;
use windows::Win32::Graphics::Direct2D::Common::*;
use windows::Win32::Graphics::Direct2D::*;
use windows::Win32::Graphics::Direct3D::*;
use windows::Win32::Graphics::Direct3D11::*;
use windows::Win32::Graphics::Dxgi::Common::*;
use windows::Win32::Graphics::Dxgi::*;
use windows::core::{Interface, Result};

use crate::canvas::Canvas;
use crate::theme::Color;
use crate::toolkit::Toolkit;

pub(crate) struct Gpu {
    /// The swap chain of a window belongs to this.
    pub device: ID3D11Device,
    pub context: ID2D1DeviceContext,
    brush: ID2D1SolidColorBrush,
    /// Drawn by the processor (WARP): no graphics chip, or it was asked for.
    pub software: bool,
}

impl Gpu {
    /// On the power-saving graphics chip where Windows can choose; WARP when `software` is
    /// asked for or no chip will do.
    pub fn new(toolkit: &Toolkit, software: bool) -> Result<Self> {
        if !software && let Ok(gpu) = Self::on_the_chip(toolkit) {
            return Ok(gpu);
        }
        Self::build(toolkit, None, D3D_DRIVER_TYPE_WARP)
    }

    fn on_the_chip(toolkit: &Toolkit) -> Result<Self> {
        // SAFETY: plain calls.
        let adapter: IDXGIAdapter1 = unsafe {
            let factory: IDXGIFactory6 = CreateDXGIFactory1()?;
            factory.EnumAdapterByGpuPreference(0, DXGI_GPU_PREFERENCE_MINIMUM_POWER)?
        };
        // SAFETY: the adapter is live.
        let software = unsafe { adapter.GetDesc1()? }.Flags & DXGI_ADAPTER_FLAG_SOFTWARE.0 as u32 != 0;
        let mut gpu = Self::build(toolkit, Some(&adapter.cast()?), D3D_DRIVER_TYPE_UNKNOWN)?;
        // A PC without a graphics driver offers Windows' software adapter here.
        gpu.software = software;
        Ok(gpu)
    }

    fn build(toolkit: &Toolkit, adapter: Option<&IDXGIAdapter>, kind: D3D_DRIVER_TYPE) -> Result<Self> {
        let mut device = None;
        // SAFETY: `device` is a valid out pointer; the rest are plain values.
        unsafe {
            D3D11CreateDevice(
                adapter,
                kind,
                HMODULE::default(),
                D3D11_CREATE_DEVICE_BGRA_SUPPORT
                    | D3D11_CREATE_DEVICE_PREVENT_INTERNAL_THREADING_OPTIMIZATIONS,
                None,
                D3D11_SDK_VERSION,
                Some(&mut device),
                None,
                None,
            )?;
        }
        let device: ID3D11Device = device.ok_or_else(windows::core::Error::from_thread)?;
        // SAFETY: the factory and the device are live.
        unsafe {
            let context = toolkit
                .drawing
                .CreateDevice(&device.cast::<IDXGIDevice>()?)?
                .CreateDeviceContext(D2D1_DEVICE_CONTEXT_OPTIONS_NONE)?;
            // Grey letter smoothing: coloured fringes would show on text over moving pictures.
            context.SetTextAntialiasMode(D2D1_TEXT_ANTIALIAS_MODE_GRAYSCALE);
            let brush = context.CreateSolidColorBrush(&D2D1_COLOR_F::default(), None)?;
            Ok(Self { device, context, brush, software: kind == D3D_DRIVER_TYPE_WARP })
        }
    }

    /// Draws into `target`, in DIP at `scale` pixels per DIP.
    pub fn draw(
        &self,
        toolkit: &Toolkit,
        target: &ID2D1Bitmap1,
        scale: f32,
        paint: impl FnOnce(&mut Canvas),
    ) -> Result<()> {
        let context = &self.context;
        // SAFETY: the target belongs to this device; drawing happens between BeginDraw and
        // EndDraw, and the target is let go afterwards.
        unsafe {
            context.SetTarget(target);
            context.SetDpi(96.0 * scale, 96.0 * scale);
            let pixels = target.GetPixelSize();
            context.BeginDraw();
            let mut canvas = Canvas::new(
                toolkit,
                context,
                &self.brush,
                pixels.width as f32 / scale,
                pixels.height as f32 / scale,
                scale,
            );
            paint(&mut canvas);
            let ended = context.EndDraw(None, None);
            context.SetTarget(None);
            ended
        }
    }

    pub fn bitmap(&self, width: u32, height: u32, options: D2D1_BITMAP_OPTIONS) -> Result<ID2D1Bitmap1> {
        // SAFETY: an empty bitmap of the given size.
        unsafe { self.context.CreateBitmap(D2D_SIZE_U { width, height }, None, 0, &properties(options)) }
    }

    /// A picture drawn into memory with the same code as the window.
    pub fn picture(
        &self,
        toolkit: &Toolkit,
        width: u32,
        height: u32,
        scale: f32,
        paint: impl FnOnce(&mut Canvas),
    ) -> Result<Picture> {
        let target = self.bitmap(width, height, D2D1_BITMAP_OPTIONS_TARGET)?;
        self.draw(toolkit, &target, scale, paint)?;
        self.read(&target, width, height)
    }

    /// The pixels of a bitmap of this device.
    pub fn read(&self, bitmap: &ID2D1Bitmap1, width: u32, height: u32) -> Result<Picture> {
        // A copy needs the same pixel format: a window's buffers ignore the fourth byte.
        // SAFETY: asks a live bitmap.
        let format = unsafe { bitmap.GetPixelFormat() };
        let mut look = properties(D2D1_BITMAP_OPTIONS_CPU_READ | D2D1_BITMAP_OPTIONS_CANNOT_DRAW);
        look.pixelFormat = format;
        // SAFETY: an empty bitmap of the given size.
        let copy = unsafe { self.context.CreateBitmap(D2D_SIZE_U { width, height }, None, 0, &look) }?;
        let mut pixels = vec![0u8; width as usize * height as usize * 4];
        // SAFETY: the map stays valid until Unmap, and each row read is inside it (pitch is at
        // least four bytes per pixel).
        unsafe {
            copy.CopyFromBitmap(None, bitmap, None)?;
            let map = copy.Map(D2D1_MAP_OPTIONS_READ)?;
            let row = width as usize * 4;
            for (line, out) in pixels.chunks_exact_mut(row).enumerate() {
                let from = map.bits.add(line * map.pitch as usize);
                out.copy_from_slice(std::slice::from_raw_parts(from, row));
            }
            copy.Unmap()?;
        }
        if format.alphaMode == D2D1_ALPHA_MODE_IGNORE {
            pixels.as_chunks_mut::<4>().0.iter_mut().for_each(|pixel| pixel[3] = 255);
        }
        Ok(Picture { width, height, pixels })
    }
}

pub(crate) fn properties(options: D2D1_BITMAP_OPTIONS) -> D2D1_BITMAP_PROPERTIES1 {
    D2D1_BITMAP_PROPERTIES1 {
        pixelFormat: D2D1_PIXEL_FORMAT {
            format: DXGI_FORMAT_B8G8R8A8_UNORM,
            alphaMode: D2D1_ALPHA_MODE_PREMULTIPLIED,
        },
        dpiX: 96.0,
        dpiY: 96.0,
        bitmapOptions: options,
        ..Default::default()
    }
}

/// Pixels in memory, four bytes each: blue, green, red, alpha (multiplied into the others).
#[derive(Clone, PartialEq)]
pub struct Picture {
    pub width: u32,
    pub height: u32,
    pub pixels: Vec<u8>,
}

impl Picture {
    pub fn pixel(&self, x: u32, y: u32) -> Color {
        let at = (y as usize * self.width as usize + x as usize) * 4;
        let [b, g, r, a] = [0, 1, 2, 3].map(|i| f32::from(self.pixels[at + i]) / 255.0);
        Color { r, g, b, a }
    }
}

/// Draws one picture into memory, without a window: for tests and for `--shot`.
pub fn draw_picture(
    toolkit: &Toolkit,
    width_dips: f32,
    height_dips: f32,
    scale: f32,
    software: bool,
    paint: impl FnOnce(&mut Canvas),
) -> Result<Picture> {
    let pixels = |dips: f32| (dips * scale).round().max(1.0) as u32;
    Gpu::new(toolkit, software)?.picture(toolkit, pixels(width_dips), pixels(height_dips), scale, paint)
}
