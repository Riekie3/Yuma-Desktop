// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! A window with WebView2, the browser that is part of Windows, with a data folder of its own.
//! For signing in (rebuilt from account/BrowserRuntime.kt and SignInBrowser.kt).
//!
//! Everything answers through callbacks that arrive with the message loop of the thread that
//! called [`Browser::open`]. Nothing here waits.
//!
//! Cookie values are secrets: they are never printed and never logged.

// webview2-com takes HWND and RECT of an older `windows` crate, which is not a dependency of ours, so
// the target of those two transmutes cannot be written out. Each is the same plain layout.
#![allow(clippy::missing_transmute_annotations)]

use std::cell::{Cell, RefCell};
use std::ffi::c_void;
use std::mem::transmute;
use std::path::Path;
use std::rc::{Rc, Weak};

use webview2_com::Microsoft::Web::WebView2::Win32::*;
use webview2_com::*;
use windows::Win32::Foundation::{ERROR_CLASS_ALREADY_EXISTS, HWND, LPARAM, LRESULT, RECT, WPARAM};
use windows::Win32::System::Com::{COINIT_APARTMENTTHREADED, CoInitializeEx};
use windows::Win32::System::LibraryLoader::GetModuleHandleW;
use windows::Win32::UI::HiDpi::GetDpiForSystem;
use windows::Win32::UI::WindowsAndMessaging::*;
use windows::core::{Error, HSTRING, PCWSTR, Result, w};
use windows_core_webview::{BOOL, HSTRING as WebString, Interface, PWSTR};

const CLASS: PCWSTR = w!("Yuma.Browser");

/// What the window reports.
pub enum Event {
    /// A page finished loading. Only the host: addresses on the way can hold one-time codes.
    Loaded { host: String, status: i32, success: bool },
    /// The person closed the window. It stays until [`Browser::close`].
    CloseAsked,
    /// The browser's process has ended: its data folder can be removed.
    Gone,
    /// The browser could not start.
    Failed(String),
}

/// One cookie. No `Debug`, so that the value cannot slip into a log.
pub struct Cookie {
    pub name: String,
    pub value: String,
}

pub struct BrowserOptions<'a> {
    pub title: &'a str,
    pub url: &'a str,
    /// A folder that only this browser uses. The caller empties it after [`Event::Gone`].
    pub data_folder: &'a Path,
    /// False keeps the window out of sight (checks, and later the hidden token page).
    pub visible: bool,
}

struct Shared {
    window: Cell<HWND>,
    visible: bool,
    url: String,
    closed: Cell<bool>,
    environment: RefCell<Option<ICoreWebView2Environment>>,
    controller: RefCell<Option<ICoreWebView2Controller>>,
    handler: RefCell<Box<dyn FnMut(Event)>>,
}

impl Shared {
    fn emit(&self, event: Event) {
        // An event raised while the handler runs would be a second borrow: it is dropped.
        if let Ok(mut handler) = self.handler.try_borrow_mut() {
            handler(event);
        }
    }

    /// A copy, so that no borrow is held while the browser is called (it may call back).
    fn controller(&self) -> Option<ICoreWebView2Controller> {
        self.controller.borrow().clone()
    }

    fn fit(&self) {
        let Some(controller) = self.controller() else { return };
        let mut area = RECT::default();
        // SAFETY: the window is alive while there is a controller; `area` is writable. Both RECT
        // types are the same four numbers.
        unsafe {
            if GetClientRect(self.window.get(), &mut area).is_ok() {
                let _ = controller.SetBounds(transmute::<RECT, _>(area));
            }
        }
    }
}

/// The browser window. Dropping it closes it.
pub struct Browser {
    shared: Rc<Shared>,
}

impl Browser {
    /// Makes the window and starts the browser in it. The page is asked for once the browser is up.
    pub fn open(options: BrowserOptions, handler: impl FnMut(Event) + 'static) -> Result<Browser> {
        // SAFETY: may be called again on a thread; a thread that chose another model keeps it,
        // and then WebView2 reports the failure itself.
        unsafe {
            let _ = CoInitializeEx(None, COINIT_APARTMENTTHREADED);
        }
        let shared = Rc::new(Shared {
            window: Cell::new(HWND::default()),
            visible: options.visible,
            url: options.url.to_owned(),
            closed: Cell::new(false),
            environment: RefCell::new(None),
            controller: RefCell::new(None),
            handler: RefCell::new(Box::new(handler)),
        });
        shared.window.set(create_window(options.title, &shared)?);
        let browser = Browser { shared };
        start(&browser.shared, options.data_folder)?;
        if options.visible {
            // SAFETY: the window was just made on this thread.
            unsafe {
                let _ = ShowWindow(browser.shared.window.get(), SW_SHOW);
            }
        }
        Ok(browser)
    }

    /// Every cookie `url` would get, HttpOnly ones too. `done` is called later, once.
    pub fn cookies(&self, url: &str, done: impl FnOnce(Vec<Cookie>) + 'static) -> Result<()> {
        let manager = self.cookie_manager().ok_or_else(not_ready)?;
        let handler = GetCookiesCompletedHandler::create(Box::new(move |result, list| {
            let mut cookies = Vec::new();
            if let (Ok(()), Some(list)) = (result, list) {
                let mut count = 0;
                // SAFETY: the list is alive here and the pointers are to locals.
                unsafe {
                    list.Count(&mut count)?;
                    for index in 0..count {
                        let cookie = list.GetValueAtIndex(index)?;
                        let (mut name, mut value) = (PWSTR::null(), PWSTR::null());
                        cookie.Name(&mut name)?;
                        let name = take_pwstr(name);
                        cookie.Value(&mut value)?;
                        cookies.push(Cookie { name, value: take_pwstr(value) });
                    }
                }
            }
            done(cookies);
            Ok(())
        }));
        // SAFETY: the manager belongs to this thread; the address is copied by the call.
        unsafe { manager.GetCookies(&WebString::from(url), &handler) }.map_err(convert)
    }

    /// The host of the page shown now.
    pub fn host(&self) -> Option<String> {
        let controller = self.shared.controller()?;
        // SAFETY: the controller belongs to this thread.
        let view = unsafe { controller.CoreWebView2() }.ok()?;
        Some(host_of(&source_of(&view)))
    }

    /// Deletes every cookie and ends the browser. [`Event::Gone`] follows when its process has
    /// ended; false when no browser was running, so nothing follows.
    pub fn close(&self) -> bool {
        self.shared.closed.set(true);
        if let Some(manager) = self.cookie_manager() {
            // SAFETY: the manager belongs to this thread.
            unsafe {
                let _ = manager.DeleteAllCookies();
            }
        }
        let controller = self.shared.controller.borrow_mut().take();
        let running = controller.is_some();
        if let Some(controller) = controller {
            // SAFETY: the controller belongs to this thread.
            unsafe {
                let _ = controller.Close();
            }
        }
        running
    }

    fn cookie_manager(&self) -> Option<ICoreWebView2CookieManager> {
        let controller = self.shared.controller()?;
        // SAFETY: the controller belongs to this thread.
        unsafe {
            let view: ICoreWebView2_2 = controller.CoreWebView2().ok()?.cast().ok()?;
            view.CookieManager().ok()
        }
    }
}

impl Drop for Browser {
    fn drop(&mut self) {
        self.close();
        let window = self.shared.window.get();
        // SAFETY: the window belongs to this thread; no borrow is held while Windows calls back.
        unsafe {
            let _ = DestroyWindow(window);
        }
    }
}

fn not_ready() -> Error {
    // E_PENDING: asked for before the browser is up.
    Error::new(windows::core::HRESULT(0x8000000A_u32 as i32), "the browser is not running")
}

fn convert(error: windows_core_webview::Error) -> Error {
    Error::new(windows::core::HRESULT(error.code().0), error.message())
}

/// Starts the environment, then the controller, then asks for the page.
fn start(shared: &Rc<Shared>, data_folder: &Path) -> Result<()> {
    let weak = Rc::downgrade(shared);
    let handler =
        CreateCoreWebView2EnvironmentCompletedHandler::create(Box::new(move |result, environment| {
            let Some(shared) = weak.upgrade().filter(|shared| !shared.closed.get()) else { return Ok(()) };
            if let Err(error) = result.and_then(|()| with_environment(&shared, environment)) {
                shared.emit(Event::Failed(error.message()));
            }
            Ok(())
        }));
    // SAFETY: the folder name is copied by the call; the runtime of Windows is used (null).
    unsafe {
        CreateCoreWebView2EnvironmentWithOptions(
            windows_core_webview::PCWSTR::null(),
            &WebString::from(data_folder.as_os_str()),
            None::<&ICoreWebView2EnvironmentOptions>,
            &handler,
        )
    }
    .map_err(convert)
}

fn with_environment(
    shared: &Rc<Shared>,
    environment: Option<ICoreWebView2Environment>,
) -> windows_core_webview::Result<()> {
    let Some(environment) = environment else { return Ok(()) };
    let weak: Weak<Shared> = Rc::downgrade(shared);
    let exited = BrowserProcessExitedEventHandler::create(Box::new({
        let weak = weak.clone();
        move |_, _| {
            if let Some(shared) = weak.upgrade() {
                shared.emit(Event::Gone);
            }
            Ok(())
        }
    }));
    let created =
        CreateCoreWebView2ControllerCompletedHandler::create(Box::new(move |result, controller| {
            let Some(shared) = weak.upgrade() else { return Ok(()) };
            if shared.closed.get() {
                if let Some(controller) = controller {
                    // SAFETY: the new controller belongs to this thread.
                    unsafe { controller.Close()? };
                }
            } else if let Err(error) = result.and_then(|()| with_controller(&shared, controller)) {
                shared.emit(Event::Failed(error.message()));
            }
            Ok(())
        }));
    let mut token = 0;
    // SAFETY: called on the environment's own thread. The window handle is the same pointer in
    // both versions of the windows crate.
    unsafe {
        environment.cast::<ICoreWebView2Environment5>()?.add_BrowserProcessExited(&exited, &mut token)?;
        *shared.environment.borrow_mut() = Some(environment.clone());
        environment.CreateCoreWebView2Controller(transmute::<*mut c_void, _>(shared.window.get().0), &created)
    }
}

fn with_controller(
    shared: &Rc<Shared>,
    controller: Option<ICoreWebView2Controller>,
) -> windows_core_webview::Result<()> {
    let Some(controller) = controller else { return Ok(()) };
    let weak = Rc::downgrade(shared);
    let loaded = NavigationCompletedEventHandler::create(Box::new(move |view, arguments| {
        let (Some(shared), Some(view), Some(arguments)) = (weak.upgrade(), view, arguments) else {
            return Ok(());
        };
        let mut success = BOOL::default();
        let mut status = 0;
        // SAFETY: the arguments are alive during the call; the pointers are to locals.
        unsafe {
            arguments.IsSuccess(&mut success)?;
            arguments.cast::<ICoreWebView2NavigationCompletedEventArgs2>()?.HttpStatusCode(&mut status)?;
        }
        shared.emit(Event::Loaded { host: host_of(&source_of(&view)), status, success: success.as_bool() });
        Ok(())
    }));
    *shared.controller.borrow_mut() = Some(controller.clone());
    shared.fit();
    let mut token = 0;
    // SAFETY: called on the controller's own thread; the address is copied by the call.
    unsafe {
        controller.SetIsVisible(shared.visible)?;
        let view = controller.CoreWebView2()?;
        view.add_NavigationCompleted(&loaded, &mut token)?;
        view.Navigate(&WebString::from(shared.url.as_str()))
    }
}

fn source_of(view: &ICoreWebView2) -> String {
    let mut source = PWSTR::null();
    // SAFETY: the pointer is to a local; `take_pwstr` frees what the call gave.
    match unsafe { view.Source(&mut source) } {
        Ok(()) => take_pwstr(source),
        Err(_) => String::new(),
    }
}

/// The host of an address, in small letters; empty when it has none.
pub fn host_of(url: &str) -> String {
    let Some((_, rest)) = url.split_once("://") else { return String::new() };
    let authority = rest.split(['/', '?', '#']).next().unwrap_or_default();
    let host = authority.rsplit('@').next().unwrap_or_default();
    host.split(':').next().unwrap_or_default().to_ascii_lowercase()
}

/// 520 x 760, as the old sign-in window, in the middle of the main screen.
fn create_window(title: &str, shared: &Rc<Shared>) -> Result<HWND> {
    // SAFETY: the class is described fully and `procedure` matches its type. The window keeps a
    // weak pointer to `shared`, taken back in WM_NCDESTROY.
    unsafe {
        let instance = GetModuleHandleW(None)?;
        let class = WNDCLASSEXW {
            cbSize: size_of::<WNDCLASSEXW>() as u32,
            lpfnWndProc: Some(procedure),
            hInstance: instance.into(),
            hCursor: LoadCursorW(None, IDC_ARROW)?,
            lpszClassName: CLASS,
            ..Default::default()
        };
        if RegisterClassExW(&class) == 0 {
            let error = Error::from_thread();
            if error.code() != ERROR_CLASS_ALREADY_EXISTS.to_hresult() {
                return Err(error);
            }
        }
        let dpi = GetDpiForSystem() as i32;
        let (width, height) = (520 * dpi / 96, 760 * dpi / 96);
        let left = (GetSystemMetrics(SM_CXSCREEN) - width).max(0) / 2;
        let top = (GetSystemMetrics(SM_CYSCREEN) - height).max(0) / 2;
        let window = CreateWindowExW(
            WINDOW_EX_STYLE(0),
            CLASS,
            &HSTRING::from(title),
            WS_OVERLAPPEDWINDOW | WS_CLIPCHILDREN,
            left,
            top,
            width,
            height,
            None,
            None,
            Some(instance.into()),
            None,
        )?;
        SetWindowLongPtrW(window, GWLP_USERDATA, Weak::into_raw(Rc::downgrade(shared)) as isize);
        Ok(window)
    }
}

unsafe extern "system" fn procedure(window: HWND, message: u32, wparam: WPARAM, lparam: LPARAM) -> LRESULT {
    // SAFETY: GWLP_USERDATA is zero or the weak pointer of `create_window`, freed only in
    // WM_NCDESTROY, all on the window's thread.
    unsafe {
        let pointer = GetWindowLongPtrW(window, GWLP_USERDATA) as *const Shared;
        if pointer.is_null() {
            return DefWindowProcW(window, message, wparam, lparam);
        }
        if message == WM_NCDESTROY {
            SetWindowLongPtrW(window, GWLP_USERDATA, 0);
            drop(Weak::from_raw(pointer));
            return DefWindowProcW(window, message, wparam, lparam);
        }
        let weak = std::mem::ManuallyDrop::new(Weak::from_raw(pointer));
        let Some(shared) = weak.upgrade() else {
            return DefWindowProcW(window, message, wparam, lparam);
        };
        match message {
            WM_SIZE => shared.fit(),
            WM_CLOSE => {
                shared.emit(Event::CloseAsked);
                return LRESULT(0);
            }
            WM_DPICHANGED => {
                let suggested = &*(lparam.0 as *const RECT);
                let _ = SetWindowPos(
                    window,
                    None,
                    suggested.left,
                    suggested.top,
                    suggested.right - suggested.left,
                    suggested.bottom - suggested.top,
                    SWP_NOZORDER | SWP_NOACTIVATE,
                );
                return LRESULT(0);
            }
            _ => {}
        }
        DefWindowProcW(window, message, wparam, lparam)
    }
}

#[cfg(test)]
mod tests {
    use super::host_of;

    #[test]
    fn host_only() {
        assert_eq!(host_of("https://Accounts.Google.com/ServiceLogin?continue=x"), "accounts.google.com");
        assert_eq!(host_of("https://user@music.youtube.com:443#a"), "music.youtube.com");
        assert_eq!(host_of("about:blank"), "");
    }
}
