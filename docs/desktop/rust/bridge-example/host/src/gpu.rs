// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! A hidden 1800 x 1170 window (1200 x 780 at 150 %) with a page of covers, text in six
//! scripts and a blurred bar, drawn with Direct2D on the graphics chip.
use windows::Foundation::Numerics::Vector2;
use windows::Win32::Foundation::{HMODULE, HWND, LPARAM, LRESULT, WPARAM};
use windows::Win32::Graphics::Direct2D::Common::*;
use windows::Win32::Graphics::Direct2D::*;
use windows::Win32::Graphics::Direct3D::D3D_DRIVER_TYPE_UNKNOWN;
use windows::Win32::Graphics::Direct3D11::*;
use windows::Win32::Graphics::DirectWrite::*;
use windows::Win32::Graphics::Dxgi::Common::*;
use windows::Win32::Graphics::Dxgi::*;
use windows::Win32::System::LibraryLoader::GetModuleHandleW;
use windows::Win32::UI::WindowsAndMessaging::*;
use windows::core::{Interface, Result, w};

const WIDTH: u32 = 1800;
const HEIGHT: u32 = 1170;
const PIXELS: D2D1_PIXEL_FORMAT =
    D2D1_PIXEL_FORMAT { format: DXGI_FORMAT_B8G8R8A8_UNORM, alphaMode: D2D1_ALPHA_MODE_PREMULTIPLIED };

pub struct Page {
    chain: IDXGISwapChain1,
    context: ID2D1DeviceContext,
    /// The page is drawn here first, so that the glass bar can blur it.
    page: ID2D1Bitmap1,
    blur: ID2D1Effect,
    covers: Vec<ID2D1Bitmap1>,
    texts: Vec<IDWriteTextLayout>,
    ink: ID2D1SolidColorBrush,
}

extern "system" fn procedure(window: HWND, message: u32, w: WPARAM, l: LPARAM) -> LRESULT {
    // SAFETY: passes on what Windows gave.
    unsafe { DefWindowProcW(window, message, w, l) }
}

fn bitmap(options: D2D1_BITMAP_OPTIONS) -> D2D1_BITMAP_PROPERTIES1 {
    D2D1_BITMAP_PROPERTIES1 {
        pixelFormat: PIXELS,
        dpiX: 96.0,
        dpiY: 96.0,
        bitmapOptions: options,
        ..Default::default()
    }
}

impl Page {
    pub fn new() -> Result<Self> {
        // SAFETY: plain Windows calls; every pointer lives through its call.
        unsafe {
            let program = GetModuleHandleW(None)?;
            let class = WNDCLASSW {
                lpfnWndProc: Some(procedure),
                hInstance: program.into(),
                lpszClassName: w!("YumaBridgeExample"),
                ..Default::default()
            };
            RegisterClassW(&class);
            let window = CreateWindowExW(
                WINDOW_EX_STYLE(0),
                w!("YumaBridgeExample"),
                w!("example"),
                WS_OVERLAPPEDWINDOW,
                0,
                0,
                WIDTH as i32,
                HEIGHT as i32,
                None,
                None,
                Some(program.into()),
                None,
            )?;
            let factory: IDXGIFactory6 = CreateDXGIFactory1()?;
            // The power-saving chip where a laptop has two that Windows can choose from.
            let adapter: IDXGIAdapter1 =
                factory.EnumAdapterByGpuPreference(0, DXGI_GPU_PREFERENCE_MINIMUM_POWER)?;
            let mut device = None;
            D3D11CreateDevice(
                &adapter,
                D3D_DRIVER_TYPE_UNKNOWN,
                HMODULE::default(),
                D3D11_CREATE_DEVICE_BGRA_SUPPORT
                    | D3D11_CREATE_DEVICE_PREVENT_INTERNAL_THREADING_OPTIMIZATIONS,
                None,
                D3D11_SDK_VERSION,
                Some(&mut device),
                None,
                None,
            )?;
            let device: ID3D11Device = device.expect("a device without an error");
            let drawing: ID2D1Factory1 = D2D1CreateFactory(D2D1_FACTORY_TYPE_SINGLE_THREADED, None)?;
            let context = drawing
                .CreateDevice(&device.cast::<IDXGIDevice>()?)?
                .CreateDeviceContext(D2D1_DEVICE_CONTEXT_OPTIONS_NONE)?;
            let description = DXGI_SWAP_CHAIN_DESC1 {
                Width: WIDTH,
                Height: HEIGHT,
                Format: DXGI_FORMAT_B8G8R8A8_UNORM,
                SampleDesc: DXGI_SAMPLE_DESC { Count: 1, Quality: 0 },
                BufferUsage: DXGI_USAGE_RENDER_TARGET_OUTPUT,
                BufferCount: 2,
                Scaling: DXGI_SCALING_NONE,
                SwapEffect: DXGI_SWAP_EFFECT_FLIP_SEQUENTIAL,
                ..Default::default()
            };
            let chain = factory.CreateSwapChainForHwnd(&device, window, &description, None, None)?;

            let mut covers = Vec::new();
            for number in 0..60u32 {
                let pixels: Vec<u32> =
                    (0..200 * 200u32).map(|p| 0xFF00_0000 | ((p * (number + 7) * 131) & 0xFF_FFFF)).collect();
                let size = D2D_SIZE_U { width: 200, height: 200 };
                let look = bitmap(D2D1_BITMAP_OPTIONS_NONE);
                covers.push(context.CreateBitmap(size, Some(pixels.as_ptr().cast()), 800, &look)?);
            }
            let writing: IDWriteFactory = DWriteCreateFactory(DWRITE_FACTORY_TYPE_SHARED)?;
            let format = writing.CreateTextFormat(
                w!("Segoe UI Variable Text"),
                None,
                DWRITE_FONT_WEIGHT_NORMAL,
                DWRITE_FONT_STYLE_NORMAL,
                DWRITE_FONT_STRETCH_NORMAL,
                14.0,
                w!("en"),
            )?;
            let samples = ["A song title", "أغنية جديدة", "新しい曲", "새로운 노래", "नया गीत", "เพลงใหม่"];
            let mut texts = Vec::new();
            for number in 0..150 {
                let text: Vec<u16> = format!("{} {number}", samples[number % 6]).encode_utf16().collect();
                texts.push(writing.CreateTextLayout(&text, &format, 180.0, 20.0)?);
            }
            let ink =
                context.CreateSolidColorBrush(&D2D1_COLOR_F { r: 1.0, g: 1.0, b: 1.0, a: 1.0 }, None)?;
            let size = D2D_SIZE_U { width: WIDTH, height: HEIGHT };
            let page = context.CreateBitmap(size, None, 0, &bitmap(D2D1_BITMAP_OPTIONS_TARGET))?;
            let blur = context.CreateEffect(&CLSID_D2D1GaussianBlur)?;
            blur.SetInput(0, &page, true);
            let radius = 24f32.to_ne_bytes();
            let property = D2D1_GAUSSIANBLUR_PROP_STANDARD_DEVIATION.0 as u32;
            blur.SetValue(property, D2D1_PROPERTY_TYPE_FLOAT, &radius)?;
            Ok(Self { chain, context, page, blur, covers, texts, ink })
        }
    }

    pub fn draw(&self, frames: u32) -> Result<()> {
        let context = &self.context;
        for frame in 0..frames {
            let scrolled = (frame % 200) as f32;
            // SAFETY: drawing calls between BeginDraw and EndDraw on objects of one device.
            unsafe {
                context.SetTarget(&self.page);
                context.BeginDraw();
                context.Clear(Some(&D2D1_COLOR_F { r: 0.07, g: 0.06, b: 0.1, a: 1.0 }));
                for (index, cover) in self.covers.iter().enumerate() {
                    let left = 220.0 + (index % 8) as f32 * 196.0;
                    let top = (index / 8) as f32 * 260.0 - scrolled;
                    let place = D2D_RECT_F { left, top, right: left + 180.0, bottom: top + 180.0 };
                    let mode = D2D1_INTERPOLATION_MODE_LINEAR;
                    context.DrawBitmap(cover, Some(&place), 1.0, mode, None, None);
                }
                for (index, text) in self.texts.iter().enumerate() {
                    let x = 220.0 + (index % 8) as f32 * 196.0;
                    let y = (index / 8) as f32 * 65.0 + 185.0 - scrolled;
                    context.DrawTextLayout(Vector2 { x, y }, text, &self.ink, D2D1_DRAW_TEXT_OPTIONS_CLIP);
                }
                context.EndDraw(None, None)?;

                let surface: IDXGISurface = self.chain.GetBuffer(0)?;
                let mut look = bitmap(D2D1_BITMAP_OPTIONS_TARGET | D2D1_BITMAP_OPTIONS_CANNOT_DRAW);
                look.pixelFormat.alphaMode = D2D1_ALPHA_MODE_IGNORE;
                let screen = context.CreateBitmapFromDxgiSurface(&surface, Some(&look))?;
                context.SetTarget(&screen);
                context.BeginDraw();
                let copy = D2D1_INTERPOLATION_MODE_NEAREST_NEIGHBOR;
                context.DrawBitmap(&self.page, None, 1.0, copy, None, None);
                let bar = D2D_RECT_F { left: 0.0, top: 1070.0, right: 1800.0, bottom: 1170.0 };
                context.PushAxisAlignedClip(&bar, D2D1_ANTIALIAS_MODE_ALIASED);
                let glass = self.blur.GetOutput()?;
                let over = D2D1_COMPOSITE_MODE_SOURCE_OVER;
                context.DrawImage(&glass, None, None, D2D1_INTERPOLATION_MODE_LINEAR, over);
                context.PopAxisAlignedClip();
                context.EndDraw(None, None)?;
                context.SetTarget(None);
                self.chain.Present(0, DXGI_PRESENT(0)).ok()?;
            }
        }
        Ok(())
    }
}
