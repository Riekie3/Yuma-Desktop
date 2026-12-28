// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Reading a picture file into pixels of the wanted size: WIC for JPEG, PNG and what else Windows
//! knows, `image-webp` for WebP. Never the whole picture when a small one is wanted: WIC's scaler
//! lets the JPEG decoder work at a fraction of the size.

use std::fs::File;
use std::io::{BufRead, BufReader, Cursor, Read, Seek};
use std::path::Path;

use windows::Win32::Foundation::{GENERIC_READ, RPC_E_CHANGED_MODE};
use windows::Win32::Graphics::Imaging::*;
use windows::Win32::System::Com::{
    CLSCTX_INPROC_SERVER, COINIT_MULTITHREADED, CoCreateInstance, CoInitializeEx,
};
use windows::core::{HSTRING, Interface, Result};

use crate::gpu::Picture;

/// How the picture is made to fit a square of `px` x `px` pixels.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Fit {
    /// Fills the square; what sticks out on two sides is cut off (`ContentScale.Crop`).
    Cover,
    /// The whole picture, inside the square.
    Inside,
}

/// A larger WebP picture is not read: `image-webp` has no scaled reading, and no cover is this big.
const MOST_WEBP_PIXELS: u64 = 4096 * 4096;

/// One for each thread that decodes.
pub struct Decoder {
    factory: IWICImagingFactory,
}

impl Decoder {
    pub fn new() -> Result<Self> {
        // SAFETY: the thread joins the multi-threaded apartment and stays in it until it ends. A
        // thread that is in the other kind already can use WIC too.
        let joined = unsafe { CoInitializeEx(None, COINIT_MULTITHREADED) };
        if joined.is_err() && joined != RPC_E_CHANGED_MODE {
            joined.ok()?;
        }
        // SAFETY: a plain class of Windows.
        let factory = unsafe { CoCreateInstance(&CLSID_WICImagingFactory, None, CLSCTX_INPROC_SERVER) }?;
        Ok(Self { factory })
    }

    /// The picture in `path`, at most `px` pixels on each side (`Inside`) or at most `px` x `px`
    /// cut from the middle (`Cover`). A smaller picture is not blown up.
    pub fn decode(&self, path: &Path, px: u32, fit: Fit) -> Option<Picture> {
        let mut file = BufReader::new(File::open(path).ok()?);
        let mut start = [0u8; 12];
        let webp = file.read_exact(&mut start).is_ok() && &start[..4] == b"RIFF" && &start[8..] == b"WEBP";
        let source: IWICBitmapSource = if webp {
            file.rewind().ok()?;
            self.webp(file)?
        } else {
            drop(file);
            let name = HSTRING::from(path.as_os_str());
            // SAFETY: the name lives through the call; the frame keeps its decoder alive.
            unsafe {
                let decoder = self
                    .factory
                    .CreateDecoderFromFilename(&name, None, GENERIC_READ, WICDecodeMetadataCacheOnDemand)
                    .ok()?;
                decoder.GetFrame(0).ok()?.cast().ok()?
            }
        };
        self.shrink(&source, px.max(1), fit).ok()
    }

    /// Decodes a WebP or WIC-supported picture (PNG, JPEG, …) from bytes already in memory.
    pub fn decode_bytes(&self, bytes: &[u8], px: u32, fit: Fit) -> Option<Picture> {
        let webp = bytes.len() >= 12 && &bytes[..4] == b"RIFF" && &bytes[8..12] == b"WEBP";
        let source: IWICBitmapSource = if webp {
            self.webp(Cursor::new(bytes))?
        } else {
            // SAFETY: `bytes` stays valid for the duration of `InitializeFromMemory` and
            // `shrink`, which finishes reading all pixels before `stream` and `bytes` are dropped.
            unsafe {
                let stream = self.factory.CreateStream().ok()?;
                stream.InitializeFromMemory(bytes).ok()?;
                let decoder = self
                    .factory
                    .CreateDecoderFromStream(&stream, std::ptr::null(), WICDecodeMetadataCacheOnDemand)
                    .ok()?;
                decoder.GetFrame(0).ok()?.cast().ok()?
            }
        };
        self.shrink(&source, px.max(1), fit).ok()
    }

    fn webp<R: BufRead + Seek>(&self, reader: R) -> Option<IWICBitmapSource> {
        let mut decoder = image_webp::WebPDecoder::new(reader).ok()?;
        let (width, height) = decoder.dimensions();
        if u64::from(width) * u64::from(height) > MOST_WEBP_PIXELS {
            return None;
        }
        let mut pixels = vec![0u8; decoder.output_buffer_size()?];
        decoder.read_image(&mut pixels).ok()?;
        let (format, bytes) = if decoder.has_alpha() {
            (GUID_WICPixelFormat32bppRGBA, 4)
        } else {
            (GUID_WICPixelFormat24bppRGB, 3)
        };
        // SAFETY: WIC copies the pixels, which are `height` rows of `width * bytes`.
        unsafe {
            self.factory
                .CreateBitmapFromMemory(width, height, &format, width * bytes, &pixels)
                .ok()?
                .cast()
                .ok()
        }
    }

    fn shrink(&self, source: &IWICBitmapSource, px: u32, fit: Fit) -> Result<Picture> {
        let (mut width, mut height) = (0, 0);
        // SAFETY: the two out values are ours.
        unsafe { source.GetSize(&mut width, &mut height) }?;
        let (width, height) = (width.max(1), height.max(1));
        let side = match fit {
            Fit::Cover => width.min(height),
            Fit::Inside => width.max(height),
        };
        let ratio = (f64::from(px) / f64::from(side)).min(1.0);
        let scaled = |length: u32| ((f64::from(length) * ratio).round() as u32).max(1);
        let (to_width, to_height) = (scaled(width), scaled(height));
        // SAFETY: each step reads from the one before, which it keeps alive; the buffer is
        // `out_height` rows of `out_width` four-byte pixels.
        unsafe {
            let mut shown = source.clone();
            if (to_width, to_height) != (width, height) {
                let scaler = self.factory.CreateBitmapScaler()?;
                scaler.Initialize(source, to_width, to_height, WICBitmapInterpolationModeFant)?;
                shown = scaler.cast()?;
            }
            let (mut out_width, mut out_height) = (to_width, to_height);
            if fit == Fit::Cover && to_width != to_height {
                let square = to_width.min(to_height);
                let middle = WICRect {
                    X: ((to_width - square) / 2) as i32,
                    Y: ((to_height - square) / 2) as i32,
                    Width: square as i32,
                    Height: square as i32,
                };
                let clipper = self.factory.CreateBitmapClipper()?;
                clipper.Initialize(&shown, &middle)?;
                shown = clipper.cast()?;
                (out_width, out_height) = (square, square);
            }
            let converter = self.factory.CreateFormatConverter()?;
            converter.Initialize(
                &shown,
                &GUID_WICPixelFormat32bppPBGRA,
                WICBitmapDitherTypeNone,
                None,
                0.0,
                WICBitmapPaletteTypeCustom,
            )?;
            let mut pixels = vec![0u8; out_width as usize * out_height as usize * 4];
            converter.CopyPixels(std::ptr::null(), out_width * 4, &mut pixels)?;
            Ok(Picture { width: out_width, height: out_height, pixels })
        }
    }
}
