// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from platform/WindowsWindowFrame.kt and ui/shell/{WindowFrame,WindowCosts}.kt.

//! The window: an ordinary Windows window without its title bar (shadow, round corners, resize
//! edges, snapping and minimise animation stay Windows' own), drawn with Direct2D into a
//! flip-model swap chain.
//!
//! Frames are drawn only when something asked for one. All of this is for one thread, the UI
//! thread; the one thing other threads may do is [`Waker::wake`].
//!
//! Borrowing: the handler is borrowed while it handles an event or draws. Windows may call the
//! window procedure again during that time (`SetWindowPos`, clipboard, screen readers); an event
//! that arrives then waits in a queue and is delivered afterwards. No window state is borrowed
//! across a call that sends messages.

use std::cell::{Cell, RefCell};
use std::collections::VecDeque;
use std::ffi::c_void;
use std::rc::Rc;
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::{Duration, Instant};

use windows::Win32::Foundation::*;
use windows::Win32::Graphics::Direct2D::Common::*;
use windows::Win32::Graphics::Direct2D::*;
use windows::Win32::Graphics::Dxgi::Common::*;
use windows::Win32::Graphics::Dxgi::*;
use windows::Win32::Graphics::Gdi::{ScreenToClient, ValidateRect};
use windows::Win32::System::LibraryLoader::GetModuleHandleW;
use windows::Win32::UI::HiDpi::{GetDpiForWindow, GetSystemMetricsForDpi};
use windows::Win32::UI::Input::KeyboardAndMouse::{
    GetKeyState, ReleaseCapture, SetCapture, TME_LEAVE, TRACKMOUSEEVENT, TrackMouseEvent, VIRTUAL_KEY,
    VK_CONTROL, VK_LWIN, VK_MENU, VK_RWIN, VK_SHIFT,
};
use windows::Win32::UI::WindowsAndMessaging::*;
use windows::core::{Error, HSTRING, Interface, PCWSTR, Result};

use crate::access::{self, Access, AccessAction, Tree};
use crate::canvas::Canvas;
use crate::geometry::{Point, Rect, Size};
use crate::gpu::{Gpu, Picture, properties};
use crate::input::{Button, Input, Mods};
use crate::toolkit::Toolkit;

/// The class name of the main window, for the second start to find it.
pub const MAIN_CLASS: &str = "Yuma.Main";

/// Another thread has something for the window (the bridge: plan 4.5, rule 2).
const WM_APP_WAKE: u32 = WM_APP + 1;
/// Minimise, maximise or close, asked for by one of the window's own buttons.
const WM_APP_COMMAND: u32 = WM_APP + 2;

/// Two messages the `windows` crate keeps with things not used here (`WM_MOUSELEAVE`,
/// `MK_SHIFT`).
const WM_MOUSELEAVE: u32 = 0x02A3;
const MK_SHIFT: usize = 0x0004;

/// Draws while Windows runs its own loop (moving, resizing, the window menu).
const TIMER_MODAL: usize = 1;
/// Looks whether a covered window can be seen again.
const TIMER_COVERED: usize = 2;
/// Timers of the handler start here.
const TIMER_HANDLER: usize = 100;

/// The strip at the top of the window that resizes it, in DIP, as in the old app.
const TOP_EDGE: f32 = 5.0;
/// Frames a second while something moves; a faster screen gets every second or third picture.
const MOST_FRAMES: u32 = 120;

#[derive(Clone, Debug)]
pub struct WindowOptions {
    pub title: String,
    pub class: &'static str,
    /// Size of the whole window in DIP, at the start and at the smallest.
    pub size: Size,
    pub smallest: Size,
    /// Drawn by the processor (WARP), for `--software` and tests.
    pub software: bool,
    /// Closing this window ends [`Window::run`] of the thread.
    pub ends_the_program: bool,
    /// Keep drawing when Windows says nobody can see the window. Only for tests: on a desktop
    /// that is never shown, Windows says so about every frame.
    pub even_unseen: bool,
}

impl WindowOptions {
    /// The main window: 1200 x 780, at least 900 x 600.
    pub fn main(title: &str) -> Self {
        Self {
            title: title.to_owned(),
            class: MAIN_CLASS,
            size: Size { width: 1200.0, height: 780.0 },
            smallest: Size { width: 900.0, height: 600.0 },
            software: false,
            ends_the_program: true,
            even_unseen: false,
        }
    }
}

/// What a window tells its handler.
#[derive(Clone, Copy, Debug, PartialEq)]
pub enum WindowEvent {
    /// The space to draw in, in DIP.
    Resized(Size),
    /// Pixels per DIP: another screen, or another setting of Windows.
    ScaleChanged(f32),
    /// False while minimised: nothing is drawn then.
    Visible(bool),
    /// Another thread called [`Waker::wake`]: take what it left.
    Wake,
    Timer(u32),
    /// The mouse or the keyboard did something.
    Input(Input),
    /// A setting of Windows changed: animations or the wheel may be different.
    SettingsChanged,
    /// The PC woke from sleep.
    Resumed,
    /// The graphics device is gone. Drop everything made with it; a redraw follows.
    DeviceLost,
    /// The window is about to be destroyed.
    Closing,
}

#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum Cursor {
    #[default]
    Arrow,
    Hand,
    Text,
    /// A drag that cannot be dropped here.
    No,
}

pub trait WindowHandler {
    fn event(&mut self, cx: &mut WindowCx, event: WindowEvent);
    /// Draws the window's content. Call [`Canvas::keep_moving`] to be asked again.
    fn draw(&mut self, canvas: &mut Canvas, now: Instant);
    /// What screen readers see; called only while a screen reader is active.
    fn accessibility(&mut self) -> Option<Tree> {
        None
    }
    /// Runs an action requested by a screen reader on the UI thread.
    fn access_action(&mut self, _cx: &mut WindowCx, _action: AccessAction) {}
}

/// Wakes the window's thread from any thread. One message is on its way at a time.
#[derive(Clone)]
pub struct Waker {
    window: isize,
    pending: Arc<AtomicBool>,
}

impl Waker {
    pub fn wake(&self) {
        // The window clears the flag before the queue is read, so nothing is left behind.
        if self.pending.swap(true, Ordering::SeqCst) {
            return;
        }
        let window = HWND(self.window as *mut c_void);
        // SAFETY: posting to a window that is gone only fails.
        if unsafe { PostMessageW(Some(window), WM_APP_WAKE, WPARAM(0), LPARAM(0)) }.is_err() {
            self.pending.store(false, Ordering::SeqCst);
        }
    }
}

/// What a handler may ask of its window. Nothing here calls back into the handler at once.
pub struct WindowCx<'a> {
    shared: &'a Shared,
}

impl WindowCx<'_> {
    /// The space to draw in, in DIP.
    pub fn size(&self) -> Size {
        self.shared.size()
    }

    pub fn scale(&self) -> f32 {
        self.shared.scale.get()
    }

    /// Drawn by the processor: the flat look, without blur.
    pub fn software(&self) -> bool {
        self.shared.software.get()
    }

    pub fn visible(&self) -> bool {
        !self.shared.minimised.get()
    }

    pub fn maximised(&self) -> bool {
        // SAFETY: asks about our own window.
        unsafe { IsZoomed(self.shared.window.get()).as_bool() }
    }

    /// Draw everything again.
    pub fn invalidate(&self) {
        self.shared.dirty.set(Dirty::All);
    }

    /// Draw this part again.
    pub fn invalidate_rect(&self, rect: Rect) {
        self.shared.dirty.set(self.shared.dirty.get().with(Dirty::Part(rect)));
    }

    /// Where the window can be picked up (double-click maximises): `drag`, without the `holes`
    /// where buttons and text boxes are. In DIP.
    pub fn set_drag_areas(&self, drag: &[Rect], holes: &[Rect]) {
        *self.shared.drag.borrow_mut() = drag.to_vec();
        *self.shared.holes.borrow_mut() = holes.to_vec();
    }

    pub fn set_cursor(&self, cursor: Cursor) {
        if self.shared.cursor.replace(cursor) != cursor {
            set_cursor(cursor);
        }
    }

    /// [`WindowEvent::Timer`] again and again until [`Self::kill_timer`].
    pub fn set_timer(&self, id: u32, every: Duration) {
        let every = u32::try_from(every.as_millis()).unwrap_or(u32::MAX).max(1);
        // SAFETY: our own window; no callback.
        unsafe { SetTimer(Some(self.shared.window.get()), TIMER_HANDLER + id as usize, every, None) };
    }

    pub fn kill_timer(&self, id: u32) {
        // SAFETY: fine when there is no such timer.
        let _ = unsafe { KillTimer(Some(self.shared.window.get()), TIMER_HANDLER + id as usize) };
    }

    pub fn minimise(&self) {
        self.command(SC_MINIMIZE);
    }

    pub fn toggle_maximise(&self) {
        self.command(if self.maximised() { SC_RESTORE } else { SC_MAXIMIZE });
    }

    pub fn close(&self) {
        self.command(SC_CLOSE);
    }

    fn command(&self, command: u32) {
        // Posted, so that nothing happens while the handler is still at work.
        // SAFETY: our own window.
        let _ = unsafe {
            PostMessageW(Some(self.shared.window.get()), WM_APP_COMMAND, WPARAM(command as usize), LPARAM(0))
        };
    }

    pub fn waker(&self) -> Waker {
        self.shared.waker()
    }

    /// True once a screen reader has requested the window's accessibility tree.
    pub fn access_listening(&self) -> bool {
        self.shared.access_listening()
    }

    /// The window's handle, for the clipboard.
    pub fn handle(&self) -> isize {
        self.shared.window.get().0 as isize
    }

    /// Where the caret of the text box stands, in DIP from the top left: the input method shows
    /// its unfinished letters there. None: no text box has the keyboard, and it is off.
    pub fn set_caret(&self, at: Option<Point>) {
        let scale = self.shared.scale.get();
        let at = at.map(|at| ((at.x * scale).round() as i32, (at.y * scale).round() as i32));
        let before = self.shared.caret.replace(Some(at));
        if before == Some(at) {
            return;
        }
        let window = self.handle();
        // A window starts with its input method.
        let had = before.is_none_or(|before| before.is_some());
        if had && at.is_none() {
            yd_win::ime::take_away(window);
        } else if !had && at.is_some() {
            yd_win::ime::give_back(window);
        }
        if let Some((x, y)) = at {
            yd_win::ime::set_composition_pos(window, x, y);
        }
    }
}

/// What has to be drawn again.
#[derive(Clone, Copy, Debug, PartialEq)]
enum Dirty {
    Nothing,
    Part(Rect),
    All,
}

impl Dirty {
    fn with(self, other: Dirty) -> Dirty {
        match (self, other) {
            (Dirty::Nothing, other) => other,
            (this, Dirty::Nothing) => this,
            (Dirty::Part(a), Dirty::Part(b)) => {
                let (x, y) = (a.x.min(b.x), a.y.min(b.y));
                let (right, bottom) = (a.right().max(b.right()), a.bottom().max(b.bottom()));
                Dirty::Part(Rect::new(x, y, right - x, bottom - y))
            }
            _ => Dirty::All,
        }
    }
}

/// The swap chain and the device it belongs to. Dropped as a whole when the device is lost.
struct Screen {
    gpu: Gpu,
    chain: IDXGISwapChain1,
    pixels: (u32, u32),
    /// Nothing has been shown yet: the next frame must be a whole one.
    fresh: bool,
}

impl Screen {
    fn new(toolkit: &Toolkit, window: HWND, pixels: (u32, u32), software: bool) -> Result<Self> {
        let gpu = Gpu::new(toolkit, software)?;
        let description = DXGI_SWAP_CHAIN_DESC1 {
            Width: pixels.0,
            Height: pixels.1,
            Format: DXGI_FORMAT_B8G8R8A8_UNORM,
            SampleDesc: DXGI_SAMPLE_DESC { Count: 1, Quality: 0 },
            BufferUsage: DXGI_USAGE_RENDER_TARGET_OUTPUT,
            BufferCount: 2,
            Scaling: DXGI_SCALING_NONE,
            SwapEffect: DXGI_SWAP_EFFECT_FLIP_SEQUENTIAL,
            AlphaMode: DXGI_ALPHA_MODE_IGNORE,
            ..Default::default()
        };
        // SAFETY: the device and the window are live; the description lives through the call.
        let chain = unsafe {
            let device: IDXGIDevice1 = gpu.device.cast()?;
            // One frame on its way: a waiting queue of frames would make the window lag.
            device.SetMaximumFrameLatency(1)?;
            let factory: IDXGIFactory2 = device.GetAdapter()?.GetParent()?;
            let chain = factory.CreateSwapChainForHwnd(&gpu.device, window, &description, None, None)?;
            factory.MakeWindowAssociation(window, DXGI_MWA_NO_ALT_ENTER)?;
            chain
        };
        Ok(Self { gpu, chain, pixels, fresh: true })
    }

    fn resize(&mut self, pixels: (u32, u32)) -> Result<()> {
        // SAFETY: nothing holds a buffer: `target` is made for one frame at a time and the
        // context lets it go after drawing.
        unsafe {
            self.gpu.context.SetTarget(None);
            self.chain.ResizeBuffers(0, pixels.0, pixels.1, DXGI_FORMAT_UNKNOWN, DXGI_SWAP_CHAIN_FLAG(0))?;
        }
        self.pixels = pixels;
        self.fresh = true;
        Ok(())
    }

    /// The buffer the next frame is drawn into.
    fn target(&self) -> Result<ID2D1Bitmap1> {
        let mut look = properties(D2D1_BITMAP_OPTIONS_TARGET | D2D1_BITMAP_OPTIONS_CANNOT_DRAW);
        look.pixelFormat.alphaMode = D2D1_ALPHA_MODE_IGNORE;
        // SAFETY: buffer 0 of our chain, for this device.
        unsafe {
            let surface: IDXGISurface = self.chain.GetBuffer(0)?;
            self.gpu.context.CreateBitmapFromDxgiSurface(&surface, Some(&look))
        }
    }

    /// The frame shown last, read back.
    fn last_shown(&self) -> Result<Picture> {
        let mut look = properties(D2D1_BITMAP_OPTIONS_CANNOT_DRAW);
        look.pixelFormat.alphaMode = D2D1_ALPHA_MODE_IGNORE;
        // SAFETY: with two buffers, buffer 1 is the one presented last; it may only be read.
        unsafe {
            let surface: IDXGISurface = self.chain.GetBuffer(1)?;
            let bitmap = self.gpu.context.CreateBitmapFromDxgiSurface(&surface, Some(&look))?;
            self.gpu.read(&bitmap, self.pixels.0, self.pixels.1)
        }
    }

    /// Shows the frame. `changed` are the pixels that differ from the frame before.
    fn present(&self, interval: u32, changed: Option<RECT>) -> windows::core::HRESULT {
        let mut changed = changed;
        let parameters = DXGI_PRESENT_PARAMETERS {
            DirtyRectsCount: u32::from(changed.is_some()),
            pDirtyRects: changed.as_mut().map_or(std::ptr::null_mut(), std::ptr::from_mut),
            ..Default::default()
        };
        // SAFETY: `parameters` and the rectangle live through the call.
        unsafe { self.chain.Present1(interval, DXGI_PRESENT(0), &parameters) }
    }
}

struct Shared {
    toolkit: Rc<Toolkit>,
    handler: RefCell<Box<dyn WindowHandler>>,
    /// Separate from `handler` so UI Automation queries never conflict with handler borrows.
    access: RefCell<Option<Access>>,
    /// Events that wait for the handler.
    queue: RefCell<VecDeque<WindowEvent>>,
    /// Screen-reader actions waiting for the handler.
    access_queue: RefCell<VecDeque<AccessAction>>,
    screen: RefCell<Option<Screen>>,
    window: Cell<HWND>,
    /// Pixels per DIP.
    scale: Cell<f32>,
    /// The client area.
    pixels: Cell<(u32, u32)>,
    minimised: Cell<bool>,
    covered: Cell<bool>,
    software_asked: bool,
    software: Cell<bool>,
    smallest: Size,
    ends_the_program: bool,
    even_unseen: bool,
    dirty: Cell<Dirty>,
    /// What the frame before changed: the other buffer still lacks it.
    changed_before: Cell<Dirty>,
    /// The last frame asked for another one.
    moving: Cell<bool>,
    last_frame: Cell<Option<Instant>>,
    /// Not before this: making the device failed.
    wait_until: Cell<Option<Instant>>,
    refresh: Cell<u32>,
    frames: Cell<u64>,
    drag: RefCell<Vec<Rect>>,
    holes: RefCell<Vec<Rect>>,
    cursor: Cell<Cursor>,
    /// What [`WindowCx::set_caret`] was last told, in pixels. None: never told.
    caret: Cell<Option<Option<(i32, i32)>>>,
    /// The first half of a letter that comes in two (an emoji).
    half: Cell<u16>,
    /// The mouse buttons held down, as bits, and whether Windows will say when the mouse leaves.
    held: Cell<u8>,
    tracking: Cell<bool>,
    woken: Arc<AtomicBool>,
}

impl Shared {
    fn size(&self) -> Size {
        let (width, height) = self.pixels.get();
        let scale = self.scale.get();
        Size { width: width as f32 / scale, height: height as f32 / scale }
    }

    fn waker(&self) -> Waker {
        Waker { window: self.window.get().0 as isize, pending: self.woken.clone() }
    }

    fn emit(&self, event: WindowEvent) {
        self.queue.borrow_mut().push_back(event);
        self.deliver();
    }

    fn access_listening(&self) -> bool {
        self.access.try_borrow().ok().is_some_and(|slot| slot.as_ref().is_some_and(|access| access.listening))
    }

    /// Updates AccessKit with the latest tree if a screen reader is listening. All borrows end
    /// before raising UI Automation events (plan 7.4 no. 2).
    fn sync_access(&self) {
        if !self.access_listening() {
            return;
        }
        let tree = match self.handler.try_borrow_mut() {
            Ok(mut handler) => handler.accessibility(),
            Err(_) => return,
        };
        let Some(tree) = tree else { return };
        let events = self
            .access
            .try_borrow_mut()
            .ok()
            .and_then(|mut slot| slot.as_mut().and_then(|access| access.changed(tree)));
        if let Some(events) = events {
            events.raise();
        }
    }

    /// Hands the waiting events to the handler, unless it is busy: then whoever keeps it busy
    /// calls this afterwards.
    fn deliver(&self) {
        let mut ran = false;
        loop {
            let Ok(mut handler) = self.handler.try_borrow_mut() else { return };
            // Taken out first: in an `if let` the list would stay borrowed while the handler runs,
            // and a handler that makes another window receives new events right then.
            let event = self.queue.borrow_mut().pop_front();
            if let Some(event) = event {
                handler.event(&mut WindowCx { shared: self }, event);
                ran = true;
                continue;
            }
            let action = self.access_queue.borrow_mut().pop_front();
            if let Some(action) = action {
                handler.access_action(&mut WindowCx { shared: self }, action);
                ran = true;
                continue;
            }
            break;
        }
        if ran {
            self.sync_access();
        }
    }

    /// Frames are wanted and can be seen.
    fn wants_frame(&self) -> bool {
        let (width, height) = self.pixels.get();
        width > 0
            && height > 0
            && !self.minimised.get()
            && !self.covered.get()
            && (self.moving.get() || self.dirty.get() != Dirty::Nothing)
    }

    /// Every how many pictures of the screen one is ours.
    fn interval(&self) -> u32 {
        self.refresh.get().div_ceil(MOST_FRAMES).clamp(1, 4)
    }

    /// When the next frame may be drawn; `None`: none is wanted.
    fn next_frame(&self) -> Option<Instant> {
        if !self.wants_frame() {
            return None;
        }
        // A little less than a frame: waiting for the screen (in `present`) sets the pace. This
        // holds it back where presenting does not wait.
        let apart = Duration::from_secs_f64(f64::from(self.interval()) / f64::from(self.refresh.get()) * 0.8);
        let paced = self.last_frame.get().map(|last| last + apart);
        let due = paced.into_iter().chain(self.wait_until.get()).max();
        Some(due.unwrap_or_else(Instant::now))
    }

    /// Draws a frame if one is wanted; with `keep`, draws a whole one anyway and gives its
    /// pixels back.
    fn render(&self, keep: bool) -> Option<Picture> {
        let pixels = self.pixels.get();
        let wanted = keep || self.wants_frame();
        if !wanted || pixels.0 == 0 || pixels.1 == 0 {
            return None;
        }
        let picture = match self.draw_frame(pixels, keep) {
            Ok(picture) => picture,
            Err(_) => {
                // Whatever went wrong, the device is made again; not in a tight loop.
                self.wait_until.set(Some(Instant::now() + Duration::from_millis(250)));
                self.lose_device();
                None
            }
        };
        self.deliver();
        self.sync_access();
        picture
    }

    fn draw_frame(&self, pixels: (u32, u32), keep: bool) -> Result<Option<Picture>> {
        // Busy: the frame stays wanted.
        let Ok(mut handler) = self.handler.try_borrow_mut() else { return Ok(None) };
        let Ok(mut slot) = self.screen.try_borrow_mut() else { return Ok(None) };
        self.last_frame.set(Some(Instant::now()));
        let screen = match slot.as_mut() {
            Some(screen) => screen,
            None => {
                let screen = Screen::new(&self.toolkit, self.window.get(), pixels, self.software_asked)?;
                self.software.set(screen.gpu.software);
                slot.insert(screen)
            }
        };
        if screen.pixels != pixels {
            screen.resize(pixels)?;
        }

        let dirty = self.dirty.replace(Dirty::Nothing);
        let changed = if screen.fresh || keep || self.moving.get() || dirty == Dirty::Nothing {
            Dirty::All
        } else {
            dirty
        };
        // This buffer was last drawn two frames ago.
        let region = changed.with(self.changed_before.get());
        let scale = self.scale.get();
        // Whole pixels, or the edge of a part would be drawn half.
        let snap = |rect: Rect| {
            let (x, y) = ((rect.x * scale).floor().max(0.0), (rect.y * scale).floor().max(0.0));
            let right = (rect.right() * scale).ceil().min(pixels.0 as f32);
            let bottom = (rect.bottom() * scale).ceil().min(pixels.1 as f32);
            RECT { left: x as i32, top: y as i32, right: right.max(x) as i32, bottom: bottom.max(y) as i32 }
        };

        let target = screen.target()?;
        let mut again = false;
        let mut cursor = None;
        screen.gpu.draw(&self.toolkit, &target, scale, |canvas| {
            let clip = match region {
                Dirty::Part(rect) => Some(snap(rect)),
                _ => None,
            };
            if let Some(clip) = clip {
                canvas.push_clip(Rect::new(
                    clip.left as f32 / scale,
                    clip.top as f32 / scale,
                    (clip.right - clip.left) as f32 / scale,
                    (clip.bottom - clip.top) as f32 / scale,
                ));
                canvas.only_redraws(canvas.visible());
            }
            handler.draw(canvas, Instant::now());
            if clip.is_some() {
                canvas.pop_clip();
            }
            again = canvas.wants_another_frame();
            cursor = canvas.wanted_cursor();
        })?;
        let picture = keep.then(|| screen.gpu.read(&target, pixels.0, pixels.1)).transpose()?;
        drop(target);

        let part = match (screen.fresh, region) {
            (false, Dirty::Part(rect)) => Some(snap(rect)).filter(|r| r.right > r.left && r.bottom > r.top),
            _ => None,
        };
        let shown = screen.present(self.interval(), part);
        shown.ok()?;
        screen.fresh = false;
        if shown == DXGI_STATUS_OCCLUDED && !self.even_unseen {
            // Nothing was shown: the next frame that can be seen is a whole one.
            screen.fresh = true;
            self.dirty.set(Dirty::All);
            self.covered.set(true);
            // SAFETY: our own window; no callback.
            unsafe { SetTimer(Some(self.window.get()), TIMER_COVERED, 1000, None) };
        }
        self.changed_before.set(changed);
        // Making the device or presenting can bring a new size with it.
        if self.pixels.get() != pixels {
            self.dirty.set(Dirty::All);
        }
        self.moving.set(again);
        // Only while the mouse is over the window.
        if let Some(cursor) = cursor
            && self.cursor.replace(cursor) != cursor
            && self.tracking.get()
        {
            set_cursor(cursor);
        }
        self.wait_until.set(None);
        self.frames.set(self.frames.get() + 1);
        Ok(picture)
    }

    /// Throws away the device and all that was made with it; the next frame makes it again.
    fn lose_device(&self) {
        // Busy only while drawing, and then the failed present ends up here again.
        if let Ok(mut screen) = self.screen.try_borrow_mut() {
            *screen = None;
        }
        self.dirty.set(Dirty::All);
        self.emit(WindowEvent::DeviceLost);
    }

    /// Once a second while covered: can the window be seen again?
    fn look_again(&self) {
        let still = self.screen.try_borrow().ok().is_some_and(|screen| {
            screen.as_ref().is_some_and(|screen| {
                // SAFETY: a test present shows nothing.
                unsafe { screen.chain.Present(0, DXGI_PRESENT_TEST) == DXGI_STATUS_OCCLUDED }
            })
        });
        if !still {
            self.uncover();
        }
    }

    fn uncover(&self) {
        if self.covered.replace(false) {
            // SAFETY: fine when there is no such timer.
            let _ = unsafe { KillTimer(Some(self.window.get()), TIMER_COVERED) };
            self.dirty.set(Dirty::All);
        }
    }

    fn read_refresh_rate(&self) {
        self.refresh.set(yd_win::monitors::refresh_rate(self.window.get()));
    }

    /// A place in the client area, as in a mouse message's `lparam`, in DIP.
    fn dip(&self, x: i32, y: i32) -> Point {
        let scale = self.scale.get();
        Point { x: x as f32 / scale, y: y as f32 / scale }
    }

    /// The mouse and keyboard messages. `None`: not one of them, or Windows has to see it too.
    fn input(&self, window: HWND, message: u32, wparam: WPARAM, lparam: LPARAM) -> Option<LRESULT> {
        let at = || self.dip(signed_low(lparam.0), signed_high(lparam.0));
        match message {
            WM_MOUSEMOVE => {
                if !self.tracking.replace(true) {
                    let mut track = TRACKMOUSEEVENT {
                        cbSize: size_of::<TRACKMOUSEEVENT>() as u32,
                        dwFlags: TME_LEAVE,
                        hwndTrack: window,
                        dwHoverTime: 0,
                    };
                    // SAFETY: asks for one WM_MOUSELEAVE for our own window.
                    let _ = unsafe { TrackMouseEvent(&mut track) };
                }
                self.emit(WindowEvent::Input(Input::Move(at())));
            }
            WM_MOUSELEAVE => {
                self.tracking.set(false);
                self.emit(WindowEvent::Input(Input::Leave));
            }
            WM_LBUTTONDOWN | WM_LBUTTONDBLCLK | WM_RBUTTONDOWN | WM_RBUTTONDBLCLK | WM_MBUTTONDOWN
            | WM_MBUTTONDBLCLK => {
                let (button, bit) = button(message);
                self.held.set(self.held.get() | bit);
                // The moves and the release come here even from outside the window.
                // SAFETY: our own window.
                unsafe { SetCapture(window) };
                let double = matches!(message, WM_LBUTTONDBLCLK | WM_RBUTTONDBLCLK | WM_MBUTTONDBLCLK);
                self.emit(WindowEvent::Input(Input::Down { button, at: at(), double }));
            }
            WM_LBUTTONUP | WM_RBUTTONUP | WM_MBUTTONUP => {
                let (button, bit) = button(message);
                let at = at();
                self.held.set(self.held.get() & !bit);
                if self.held.get() == 0 {
                    // Before the click runs, which may open a dialog.
                    // SAFETY: fine when the mouse is not ours.
                    let _ = unsafe { ReleaseCapture() };
                }
                self.emit(WindowEvent::Input(Input::Up { button, at }));
            }
            // The first side button goes back; it is a whole click when pressed.
            WM_XBUTTONDOWN if (wparam.0 >> 16) & 0xFFFF == 1 => {
                self.emit(WindowEvent::Input(Input::Down { button: Button::Back, at: at(), double: false }));
            }
            WM_CHAR => {
                let unit = (wparam.0 & 0xFFFF) as u16;
                let letter = match unit {
                    0xD800..=0xDBFF => {
                        self.half.set(unit);
                        None
                    }
                    0xDC00..=0xDFFF => {
                        let first = self.half.replace(0);
                        char::decode_utf16([first, unit]).next().and_then(|pair| pair.ok())
                    }
                    _ => {
                        self.half.set(0);
                        char::from_u32(u32::from(unit))
                    }
                };
                // Control characters are keys, which come as keys too.
                if let Some(letter) = letter.filter(|letter| !letter.is_control()) {
                    self.emit(WindowEvent::Input(Input::Char(letter)));
                }
            }
            WM_SETFOCUS => {
                let events = self
                    .access
                    .try_borrow_mut()
                    .ok()
                    .and_then(|mut slot| slot.as_mut().and_then(|access| access.focus(true)));
                if let Some(events) = events {
                    events.raise();
                }
                self.emit(WindowEvent::Input(Input::Active(true)));
                return None;
            }
            WM_CAPTURECHANGED | WM_KILLFOCUS => {
                let held = self.held.replace(0) != 0;
                if message == WM_KILLFOCUS {
                    if held {
                        // SAFETY: fine when the mouse is not ours.
                        let _ = unsafe { ReleaseCapture() };
                    }
                    self.half.set(0);
                    let events = self
                        .access
                        .try_borrow_mut()
                        .ok()
                        .and_then(|mut slot| slot.as_mut().and_then(|access| access.focus(false)));
                    if let Some(events) = events {
                        events.raise();
                    }
                    self.emit(WindowEvent::Input(Input::Cancel));
                    self.emit(WindowEvent::Input(Input::Active(false)));
                    return None;
                }
                if held {
                    self.emit(WindowEvent::Input(Input::Cancel));
                }
            }
            WM_MOUSEWHEEL | WM_MOUSEHWHEEL => {
                // These two carry the place on the screen.
                let mut point = POINT { x: signed_low(lparam.0), y: signed_high(lparam.0) };
                // SAFETY: a plain point.
                let _ = unsafe { ScreenToClient(window, &mut point) };
                // A notch is 120; a touchpad sends much smaller steps.
                let turned = signed_high(wparam.0 as isize) as f32 / 120.0;
                // Forward and left are towards the start; Shift turns the wheel sideways.
                let (x, y) = if message == WM_MOUSEHWHEEL {
                    (turned, 0.0)
                } else if wparam.0 & MK_SHIFT != 0 {
                    (-turned, 0.0)
                } else {
                    (0.0, -turned)
                };
                let at = self.dip(point.x, point.y);
                self.emit(WindowEvent::Input(Input::Wheel { at, x, y }));
            }
            WM_KEYDOWN | WM_KEYUP | WM_SYSKEYDOWN | WM_SYSKEYUP => {
                let down = matches!(message, WM_KEYDOWN | WM_SYSKEYDOWN);
                let held = |key: VIRTUAL_KEY| {
                    // SAFETY: the state of the keyboard as of this message.
                    unsafe { GetKeyState(i32::from(key.0)) < 0 }
                };
                let mods = Mods {
                    ctrl: held(VK_CONTROL),
                    shift: held(VK_SHIFT),
                    alt: held(VK_MENU),
                    win: held(VK_LWIN) || held(VK_RWIN),
                };
                let repeat = down && lparam.0 & (1 << 30) != 0;
                self.emit(WindowEvent::Input(Input::Key { key: wparam.0 as u16, down, repeat, mods }));
                // Alt+F4 and Alt+Space are Windows' to handle.
                if matches!(message, WM_SYSKEYDOWN | WM_SYSKEYUP) {
                    return None;
                }
            }
            // Alt on its own would open the window menu and eat the next key.
            WM_SYSCOMMAND if wparam.0 & 0xFFF0 == SC_KEYMENU as usize && lparam.0 == 0 => {}
            _ => return None,
        }
        Some(LRESULT(0))
    }

    /// Which part of the window is under a point, given what Windows would say.
    fn hit_test(&self, windows_says: u32, at: Point, maximised: bool) -> u32 {
        let width = self.size().width;
        let own = windows_says == HTCLIENT || windows_says == HTLEFT || windows_says == HTRIGHT;
        if !maximised && own && at.y < TOP_EDGE {
            return match windows_says {
                HTLEFT => HTTOPLEFT,
                HTRIGHT => HTTOPRIGHT,
                _ if at.x < TOP_EDGE => HTTOPLEFT,
                _ if at.x >= width - TOP_EDGE => HTTOPRIGHT,
                _ => HTTOP,
            };
        }
        let inside = |areas: &RefCell<Vec<Rect>>| areas.borrow().iter().any(|area| area.contains(at));
        if windows_says == HTCLIENT && inside(&self.drag) && !inside(&self.holes) {
            return HTCAPTION;
        }
        windows_says
    }

    fn message(&self, window: HWND, message: u32, wparam: WPARAM, lparam: LPARAM) -> LRESULT {
        // SAFETY: passes on what Windows gave.
        let pass_on = || unsafe { DefWindowProcW(window, message, wparam, lparam) };
        if message == WM_GETOBJECT {
            let answer = self.access.try_borrow_mut().ok().and_then(|mut slot| {
                slot.as_mut()?.get_object(wparam, lparam, || {
                    self.handler.try_borrow_mut().ok().and_then(|mut h| h.accessibility())
                })
            });
            if let Some(answer) = answer {
                // Outside every borrow: converting the answer can send another WM_GETOBJECT.
                return access::result(answer);
            }
        }
        if message == access::WM_ACCESS_ACTION {
            let asked = self
                .access
                .try_borrow()
                .ok()
                .and_then(|slot| slot.as_ref().map(Access::take_actions))
                .unwrap_or_default();
            if !asked.is_empty() {
                self.access_queue.borrow_mut().extend(asked);
                self.deliver();
            }
            return LRESULT(0);
        }
        if let Some(answer) = self.input(window, message, wparam, lparam) {
            return answer;
        }
        match message {
            WM_SETTINGCHANGE => {
                self.emit(WindowEvent::SettingsChanged);
                pass_on()
            }
            // The window is all ours, except for the resize edges at the left, right and bottom.
            WM_NCCALCSIZE if wparam.0 != 0 => {
                let sizes = lparam.0 as *mut NCCALCSIZE_PARAMS;
                // SAFETY: for this message with wParam set, lParam is NCCALCSIZE_PARAMS. The
                // first rectangle is the whole window going in and the client area coming out.
                let top = unsafe { (*sizes).rgrc[0].top };
                pass_on();
                // SAFETY: as above; Windows is done writing to it.
                let area = unsafe { &mut (&mut (*sizes).rgrc)[0] };
                // SAFETY: asks about our own window.
                let maximised = unsafe { IsZoomed(window).as_bool() };
                // A maximised window reaches past the screen by the width of its frame.
                area.top = if maximised { top + frame_thickness(window) } else { top };
                if maximised {
                    // One free line of pixels, or a hidden taskbar would never come back.
                    let [left, above, right, below] = yd_win::monitors::hidden_taskbar_sides(window);
                    area.left += i32::from(left);
                    area.top += i32::from(above);
                    area.right -= i32::from(right);
                    area.bottom -= i32::from(below);
                }
                LRESULT(0)
            }
            WM_NCHITTEST => {
                let windows_says = pass_on().0 as u32;
                let mut at = POINT { x: signed_low(lparam.0), y: signed_high(lparam.0) };
                // SAFETY: a plain point.
                let (inside, maximised) =
                    unsafe { (ScreenToClient(window, &mut at).as_bool(), IsZoomed(window).as_bool()) };
                if !inside {
                    return LRESULT(windows_says as isize);
                }
                let scale = self.scale.get();
                let at = Point { x: at.x as f32 / scale, y: at.y as f32 / scale };
                LRESULT(self.hit_test(windows_says, at, maximised) as isize)
            }
            WM_GETMINMAXINFO => {
                // SAFETY: for this message lParam is MINMAXINFO.
                let limits = unsafe { &mut *(lparam.0 as *mut MINMAXINFO) };
                let scale = self.scale.get();
                limits.ptMinTrackSize = POINT {
                    x: (self.smallest.width * scale).round() as i32,
                    y: (self.smallest.height * scale).round() as i32,
                };
                LRESULT(0)
            }
            WM_SIZE => {
                if wparam.0 == SIZE_MINIMIZED as usize {
                    if !self.minimised.replace(true) {
                        self.emit(WindowEvent::Visible(false));
                    }
                } else {
                    let was_minimised = self.minimised.replace(false);
                    let pixels = (low(lparam.0), high(lparam.0));
                    let changed = self.pixels.replace(pixels) != pixels;
                    if was_minimised {
                        self.emit(WindowEvent::Visible(true));
                    }
                    if changed {
                        self.emit(WindowEvent::Resized(self.size()));
                    }
                    self.uncover();
                    self.dirty.set(Dirty::All);
                    // Drawn at once, or the edges flicker black while the window is resized.
                    // SAFETY: asks about our own window.
                    if unsafe { IsWindowVisible(window).as_bool() } {
                        self.render(false);
                    }
                }
                LRESULT(0)
            }
            WM_DPICHANGED => {
                self.scale.set(low(wparam.0 as isize) as f32 / 96.0);
                // SAFETY: for this message lParam is the RECT Windows suggests. No borrow is held:
                // this sends WM_SIZE.
                unsafe {
                    let to = *(lparam.0 as *const RECT);
                    let (width, height) = (to.right - to.left, to.bottom - to.top);
                    let _ = SetWindowPos(
                        window,
                        None,
                        to.left,
                        to.top,
                        width,
                        height,
                        SWP_NOZORDER | SWP_NOACTIVATE,
                    );
                }
                self.read_refresh_rate();
                self.dirty.set(Dirty::All);
                self.emit(WindowEvent::ScaleChanged(self.scale.get()));
                self.emit(WindowEvent::Resized(self.size()));
                LRESULT(0)
            }
            WM_PAINT => {
                // SAFETY: marks the window as painted; we draw it ourselves.
                let _ = unsafe { ValidateRect(Some(window), None) };
                self.uncover();
                self.dirty.set(Dirty::All);
                self.render(false);
                LRESULT(0)
            }
            WM_ERASEBKGND => LRESULT(1),
            WM_ENTERSIZEMOVE | WM_ENTERMENULOOP => {
                // SAFETY: our own window; no callback.
                unsafe { SetTimer(Some(window), TIMER_MODAL, 8, None) };
                pass_on()
            }
            WM_EXITSIZEMOVE | WM_EXITMENULOOP => {
                // SAFETY: fine when there is no such timer.
                let _ = unsafe { KillTimer(Some(window), TIMER_MODAL) };
                // It may have been moved to another screen.
                self.read_refresh_rate();
                pass_on()
            }
            // Also what a reset of the graphics driver (Win+Ctrl+Shift+B) brings. Nothing else would
            // tell a window that stands still that its device, and with it its picture, is gone:
            // drawing finds out.
            WM_DISPLAYCHANGE | WM_DWMCOMPOSITIONCHANGED => {
                self.read_refresh_rate();
                self.dirty.set(Dirty::All);
                // Drawing without the graphics chip although nobody asked for that: it may be back.
                if message == WM_DISPLAYCHANGE && self.software.get() && !self.software_asked {
                    self.lose_device();
                }
                pass_on()
            }
            // Sent once after every sleep, whatever woke the PC.
            WM_POWERBROADCAST if wparam.0 == PBT_APMRESUMEAUTOMATIC as usize => {
                self.emit(WindowEvent::Resumed);
                LRESULT(1)
            }
            WM_TIMER => {
                match wparam.0 {
                    TIMER_MODAL => {
                        if self.next_frame().is_some_and(|due| due <= Instant::now()) {
                            self.render(false);
                        }
                    }
                    TIMER_COVERED => self.look_again(),
                    id if id >= TIMER_HANDLER => self.emit(WindowEvent::Timer((id - TIMER_HANDLER) as u32)),
                    _ => return pass_on(),
                }
                LRESULT(0)
            }
            WM_APP_WAKE => {
                self.woken.store(false, Ordering::SeqCst);
                self.emit(WindowEvent::Wake);
                LRESULT(0)
            }
            WM_APP_COMMAND => {
                // Windows ignores these commands while something still holds the mouse.
                // SAFETY: our own window.
                unsafe {
                    let _ = ReleaseCapture();
                    DefWindowProcW(window, WM_SYSCOMMAND, wparam, LPARAM(0))
                }
            }
            WM_SETCURSOR if low(lparam.0) == HTCLIENT => {
                set_cursor(self.cursor.get());
                LRESULT(1)
            }
            WM_CLOSE => {
                self.emit(WindowEvent::Closing);
                // SAFETY: our own window; no borrow is held.
                let _ = unsafe { DestroyWindow(window) };
                LRESULT(0)
            }
            // Signing out of Windows or shutting it down: yes, and then close as on a close.
            WM_QUERYENDSESSION => LRESULT(1),
            WM_ENDSESSION => {
                if wparam.0 != 0 {
                    self.emit(WindowEvent::Closing);
                    // SAFETY: our own window; no borrow is held. Its end ends the program.
                    let _ = unsafe { DestroyWindow(window) };
                }
                LRESULT(0)
            }
            WM_DESTROY => {
                if self.ends_the_program {
                    // SAFETY: ends the message loop of this thread.
                    unsafe { PostQuitMessage(0) };
                }
                LRESULT(0)
            }
            _ => pass_on(),
        }
    }
}

fn low(value: isize) -> u32 {
    value as u32 & 0xFFFF
}

fn high(value: isize) -> u32 {
    (value as u32 >> 16) & 0xFFFF
}

/// The button of a button message, and its bit.
fn button(message: u32) -> (Button, u8) {
    match message {
        WM_LBUTTONDOWN | WM_LBUTTONDBLCLK | WM_LBUTTONUP => (Button::Left, 1),
        WM_RBUTTONDOWN | WM_RBUTTONDBLCLK | WM_RBUTTONUP => (Button::Right, 2),
        _ => (Button::Middle, 4),
    }
}

fn signed_low(value: isize) -> i32 {
    i32::from(value as u16 as i16)
}

fn signed_high(value: isize) -> i32 {
    i32::from((value >> 16) as u16 as i16)
}

/// The width of a window's resize frame.
fn frame_thickness(window: HWND) -> i32 {
    // SAFETY: plain questions about our own window and Windows.
    unsafe {
        let dpi = GetDpiForWindow(window);
        GetSystemMetricsForDpi(SM_CYSIZEFRAME, dpi) + GetSystemMetricsForDpi(SM_CXPADDEDBORDER, dpi)
    }
}

fn set_cursor(cursor: Cursor) {
    let id = match cursor {
        Cursor::Arrow => IDC_ARROW,
        Cursor::Hand => IDC_HAND,
        Cursor::Text => IDC_IBEAM,
        Cursor::No => IDC_NO,
    };
    // SAFETY: one of Windows' own cursors, which are never freed.
    unsafe {
        if let Ok(cursor) = LoadCursorW(None, id) {
            SetCursor(Some(cursor));
        }
    }
}

unsafe extern "system" fn procedure(window: HWND, message: u32, wparam: WPARAM, lparam: LPARAM) -> LRESULT {
    // SAFETY: GWLP_USERDATA holds the `Rc<Shared>` given to CreateWindowExW from WM_NCCREATE to
    // WM_NCDESTROY, and all of this happens on the window's thread.
    unsafe {
        if message == WM_NCCREATE {
            let create = &*(lparam.0 as *const CREATESTRUCTW);
            SetWindowLongPtrW(window, GWLP_USERDATA, create.lpCreateParams as isize);
        }
        let state = GetWindowLongPtrW(window, GWLP_USERDATA) as *const Shared;
        if state.is_null() {
            return DefWindowProcW(window, message, wparam, lparam);
        }
        if message == WM_NCCREATE {
            (*state).window.set(window);
            (*state).scale.set(GetDpiForWindow(window) as f32 / 96.0);
        }
        if message == WM_NCDESTROY {
            SetWindowLongPtrW(window, GWLP_USERDATA, 0);
            drop(Rc::from_raw(state));
            return DefWindowProcW(window, message, wparam, lparam);
        }
        // Held for this message, so that a window destroyed during it keeps its state till the end.
        Rc::increment_strong_count(state);
        let state = Rc::from_raw(state);
        state.message(window, message, wparam, lparam)
    }
}

pub struct Window {
    shared: Rc<Shared>,
}

impl Window {
    /// Makes the window, still hidden.
    pub fn new(
        toolkit: Rc<Toolkit>,
        options: WindowOptions,
        handler: impl WindowHandler + 'static,
    ) -> Result<Self> {
        let shared = Rc::new(Shared {
            toolkit,
            handler: RefCell::new(Box::new(handler)),
            access: RefCell::new(None),
            queue: RefCell::default(),
            access_queue: RefCell::default(),
            screen: RefCell::default(),
            window: Cell::default(),
            scale: Cell::new(1.0),
            pixels: Cell::new((0, 0)),
            minimised: Cell::new(false),
            covered: Cell::new(false),
            software_asked: options.software,
            software: Cell::new(options.software),
            smallest: options.smallest,
            ends_the_program: options.ends_the_program,
            even_unseen: options.even_unseen,
            dirty: Cell::new(Dirty::All),
            changed_before: Cell::new(Dirty::Nothing),
            moving: Cell::new(false),
            last_frame: Cell::new(None),
            wait_until: Cell::new(None),
            refresh: Cell::new(60),
            frames: Cell::new(0),
            drag: RefCell::default(),
            holes: RefCell::default(),
            cursor: Cell::default(),
            caret: Cell::new(None),
            half: Cell::new(0),
            held: Cell::new(0),
            tracking: Cell::new(false),
            woken: Arc::default(),
        });
        let class = HSTRING::from(options.class);
        let title = HSTRING::from(options.title.as_str());
        // SAFETY: every pointer lives through its call. The window gets its own count of `shared`,
        // given back at WM_NCDESTROY.
        let window = unsafe {
            let program: HINSTANCE = GetModuleHandleW(None)?.into();
            let description = WNDCLASSEXW {
                cbSize: size_of::<WNDCLASSEXW>() as u32,
                style: CS_DBLCLKS,
                lpfnWndProc: Some(procedure),
                hInstance: program,
                // The icon of app.rc; test programs have none.
                hIcon: LoadIconW(Some(program), PCWSTR(std::ptr::without_provenance(1))).unwrap_or_default(),
                lpszClassName: PCWSTR(class.as_ptr()),
                ..Default::default()
            };
            if RegisterClassExW(&description) == 0 {
                let error = Error::from_thread();
                if error.code() != ERROR_CLASS_ALREADY_EXISTS.to_hresult() {
                    return Err(error);
                }
            }
            let state = Rc::into_raw(shared.clone());
            // A window that fails after WM_NCCREATE gets WM_NCDESTROY, which gives the count
            // back; one that fails before it never happens with a registered class.
            CreateWindowExW(
                WINDOW_EX_STYLE(0),
                PCWSTR(class.as_ptr()),
                &title,
                WS_OVERLAPPEDWINDOW,
                CW_USEDEFAULT,
                CW_USEDEFAULT,
                CW_USEDEFAULT,
                CW_USEDEFAULT,
                None,
                None,
                Some(program),
                Some(state.cast()),
            )?
        };
        let this = Self { shared };
        // Initialize AccessKit while the window is still hidden.
        *this.shared.access.borrow_mut() = Some(Access::new(window));
        // SAFETY: our own new window. Placed where Windows chose, at the size for its screen;
        // FRAMECHANGED takes the title bar away.
        unsafe {
            let scale = this.shared.scale.get();
            SetWindowPos(
                window,
                None,
                0,
                0,
                (options.size.width * scale).round() as i32,
                (options.size.height * scale).round() as i32,
                SWP_NOMOVE | SWP_NOZORDER | SWP_NOACTIVATE | SWP_FRAMECHANGED,
            )?;
            let mut client = RECT::default();
            GetClientRect(window, &mut client)?;
            this.shared.pixels.set((client.right as u32, client.bottom as u32));
        }
        this.shared.read_refresh_rate();
        this.shared.emit(WindowEvent::ScaleChanged(this.shared.scale.get()));
        this.shared.emit(WindowEvent::Resized(this.shared.size()));
        Ok(this)
    }

    /// True once a screen reader has requested the window's accessibility tree.
    pub fn access_listening(&self) -> bool {
        self.shared.access_listening()
    }

    /// The window handle, as a number (for the media keys).
    pub fn handle(&self) -> isize {
        self.shared.window.get().0 as isize
    }

    pub fn waker(&self) -> Waker {
        self.shared.waker()
    }

    /// The space to draw in, in DIP.
    pub fn size(&self) -> Size {
        self.shared.size()
    }

    /// Pixels per DIP.
    pub fn scale(&self) -> f32 {
        self.shared.scale.get()
    }

    /// Draws the first frame and shows the window.
    pub fn show(&self) {
        self.shared.render(false);
        // SAFETY: our own window; no borrow is held.
        unsafe {
            let _ = ShowWindow(self.shared.window.get(), SW_SHOWNORMAL);
        }
    }

    /// Handles messages and draws frames until the window is closed.
    pub fn run(&self) {
        self.run_until(None);
    }

    /// The same, for at most `time`.
    pub fn run_for(&self, time: Duration) {
        self.run_until(Some(Instant::now() + time));
    }

    fn run_until(&self, end: Option<Instant>) {
        let mut message = MSG::default();
        loop {
            // SAFETY: the message loop of this thread.
            unsafe {
                while PeekMessageW(&mut message, None, 0, 0, PM_REMOVE).as_bool() {
                    if message.message == WM_QUIT {
                        return;
                    }
                    let _ = TranslateMessage(&message);
                    DispatchMessageW(&message);
                }
            }
            let now = Instant::now();
            if end.is_some_and(|end| now >= end) {
                return;
            }
            let due = self.shared.next_frame();
            if due.is_some_and(|due| due <= now) {
                self.shared.render(false);
                continue;
            }
            let until = due.into_iter().chain(end).min();
            let wait = until.map_or(u32::MAX, |until| {
                u32::try_from(until.saturating_duration_since(now).as_micros().div_ceil(1000))
                    .unwrap_or(u32::MAX - 1)
            });
            // SAFETY: waits for a message or the time.
            unsafe { MsgWaitForMultipleObjectsEx(None, wait, QS_ALLINPUT, MWMO_INPUTAVAILABLE) };
        }
    }

    /// How many frames have been drawn.
    pub fn frames(&self) -> u64 {
        self.shared.frames.get()
    }

    /// Draws a whole frame as it goes to the screen and gives its pixels back. For tests.
    pub fn snapshot(&self) -> Option<Picture> {
        self.shared.render(true)
    }

    /// The pixels of the frame shown last, without drawing. For tests.
    pub fn shown(&self) -> Option<Picture> {
        self.shared.screen.try_borrow().ok()?.as_ref()?.last_shown().ok()
    }

    /// Does what a lost graphics device does. For tests: Direct3D 11 cannot be asked to lose one.
    pub fn lose_device(&self) {
        self.shared.lose_device();
    }

    /// What Windows is told is under a point of the window (in DIP): `HTCAPTION` and so on.
    pub fn part_at(&self, at: Point) -> u32 {
        let window = self.shared.window.get();
        let scale = self.shared.scale.get();
        let mut point = POINT { x: (at.x * scale).round() as i32, y: (at.y * scale).round() as i32 };
        // SAFETY: a plain point and our own window.
        unsafe {
            let _ = windows::Win32::Graphics::Gdi::ClientToScreen(window, &mut point);
            let packed = ((point.y as u32 & 0xFFFF) << 16) | (point.x as u32 & 0xFFFF);
            SendMessageW(window, WM_NCHITTEST, None, Some(LPARAM(packed as isize))).0 as u32
        }
    }
}

impl Drop for Window {
    fn drop(&mut self) {
        let window = self.shared.window.get();
        // SAFETY: our own window, on its thread; nothing is borrowed.
        unsafe {
            if IsWindow(Some(window)).as_bool() && GetWindowLongPtrW(window, GWLP_USERDATA) != 0 {
                let _ = DestroyWindow(window);
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn changed_parts_grow_into_one() {
        let a = Dirty::Part(Rect::new(10.0, 10.0, 5.0, 5.0));
        let b = Dirty::Part(Rect::new(0.0, 20.0, 5.0, 5.0));
        assert_eq!(a.with(b), Dirty::Part(Rect::new(0.0, 10.0, 15.0, 15.0)));
        assert_eq!(a.with(Dirty::Nothing), a);
        assert_eq!(Dirty::Nothing.with(b), b);
        assert_eq!(a.with(Dirty::All), Dirty::All);
        assert_eq!(Dirty::All.with(Dirty::Nothing), Dirty::All);
    }
}
