// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! A window with WebView2, the browser that is part of Windows, with a data folder of its own.
//! For signing in (rebuilt from account/BrowserRuntime.kt and SignInBrowser.kt) and for the hidden
//! page that makes tokens (rebuilt from the browser parts of potoken/BotGuardEngine.kt).
//!
//! Everything answers through callbacks that arrive with the message loop of the thread that
//! called [`Browser::open`]. Nothing here waits.
//!
//! Cookie values, the words of a page and proxy passwords are secrets: they are never printed and
//! never logged.

// webview2-com takes HWND and RECT of an older `windows` crate, which is not a dependency of ours, so
// the target of those two transmutes cannot be written out. Each is the same plain layout.
#![allow(clippy::missing_transmute_annotations)]

use std::cell::{Cell, RefCell};
use std::ffi::c_void;
use std::mem::transmute;
use std::path::PathBuf;
use std::rc::{Rc, Weak};

use webview2_com::Microsoft::Web::WebView2::Win32::*;
use webview2_com::*;
use windows::Win32::Foundation::{COLORREF, ERROR_CLASS_ALREADY_EXISTS, HWND, LPARAM, LRESULT, RECT, WPARAM};
use windows::Win32::Graphics::Gdi::*;
use windows::Win32::System::Com::{COINIT_APARTMENTTHREADED, CoInitializeEx};
use windows::Win32::System::LibraryLoader::GetModuleHandleW;
use windows::Win32::UI::HiDpi::{GetDpiForSystem, GetDpiForWindow};
use windows::Win32::UI::Input::KeyboardAndMouse::SetFocus;
use windows::Win32::UI::WindowsAndMessaging::*;
use windows::core::{Error, HSTRING, PCWSTR, Result, w};
use windows_core_webview::{BOOL, HSTRING as WebString, Interface, PWSTR};

const CLASS: PCWSTR = w!("Yuma.Browser");
const CANCEL_ID: usize = 1;
const BN_CLICKED: u32 = 0;

/// Call first on the thread that will own the windows: WebView2 needs the single-threaded kind of
/// COM, and whoever asks first decides it for the thread (the picture decoder asks for the other).
pub fn prepare_thread() {
    // SAFETY: may be called again; a thread that chose another kind keeps it, and then WebView2
    // reports the failure itself.
    unsafe {
        let _ = CoInitializeEx(None, COINIT_APARTMENTTHREADED);
    }
}

/// True when this PC has WebView2 (part of Windows 11; rare to be missing on Windows 10).
pub fn available() -> bool {
    let mut version = PWSTR::null();
    // SAFETY: the pointer is to a local; `take_pwstr` frees what the call gave.
    let found = unsafe {
        GetAvailableCoreWebView2BrowserVersionString(windows_core_webview::PCWSTR::null(), &mut version)
    };
    found.is_ok() && !take_pwstr(version).is_empty()
}

/// Keeps this thread's messages moving until `done`, at most `limit`: only for the end of the
/// program, when the browsers still have to say that they have gone. True when `done` was.
pub fn pump_until(limit: std::time::Duration, done: impl Fn() -> bool) -> bool {
    let started = std::time::Instant::now();
    let mut message = MSG::default();
    loop {
        // SAFETY: the usual message loop of this thread; `message` is filled before it is used.
        while unsafe { PeekMessageW(&mut message, None, 0, 0, PM_REMOVE) }.as_bool() {
            // SAFETY: as above.
            unsafe {
                let _ = TranslateMessage(&message);
                DispatchMessageW(&message);
            }
        }
        if done() {
            return true;
        }
        if started.elapsed() >= limit {
            return false;
        }
        std::thread::sleep(std::time::Duration::from_millis(10));
    }
}

/// What the window reports.
pub enum Event {
    /// A page finished loading. Only the host: addresses on the way can hold one-time codes.
    Loaded { host: String, status: i32, success: bool },
    /// The person closed the window, or pressed Cancel. It stays until [`Browser::close`].
    CloseAsked,
    /// The browser's process has ended: its data folder can be removed.
    Gone,
    /// The browser could not start.
    Failed(String),
    /// A page made by the program sent `window.chrome.webview.postMessage(text)`.
    Message(String),
    /// The process of the page, or the whole browser, stopped.
    Crashed,
}

/// One cookie. No `Debug`, so that the value cannot slip into a log.
pub struct Cookie {
    pub name: String,
    pub value: String,
}

/// A proxy for the browser. No `Debug`: it can hold a password.
pub struct Proxy {
    /// `http://host:port` or `socks5://host:port`.
    pub server: String,
    pub user: String,
    pub password: String,
}

/// The line above the page of the sign-in window: a sentence, the address (host only) and Cancel.
pub struct Strip {
    pub line: String,
    pub cancel: String,
    /// Red, green, blue.
    pub background: (u8, u8, u8),
    pub text: (u8, u8, u8),
    pub right_to_left: bool,
}

/// A made-up page of a check run.
pub struct PretendPage {
    pub host: String,
    /// More lines of the answer's header, such as `Set-Cookie:`; can be empty.
    pub headers: String,
    /// Run once the empty page is there.
    pub script: String,
}

/// Where the pages come from.
pub enum Content {
    /// The internet.
    Web,
    /// The page at the address is empty and made here, everything else is refused. Then `script`
    /// runs in it.
    Own { script: String },
    /// Check runs only: made-up pages instead of the internet, nothing from outside.
    Pretend(Vec<PretendPage>),
}

pub struct BrowserOptions {
    pub title: String,
    pub url: String,
    /// A folder that only this browser uses. The caller removes it after [`Event::Gone`].
    pub data_folder: PathBuf,
    /// False keeps the window out of sight (checks, and the hidden token page).
    pub visible: bool,
    pub proxy: Option<Proxy>,
    pub strip: Option<Strip>,
    pub content: Content,
}

/// The child windows of a [`Strip`].
#[derive(Clone, Copy)]
struct Controls {
    line: HWND,
    host: HWND,
    cancel: HWND,
    brush: HBRUSH,
    text: COLORREF,
    background: COLORREF,
    right_to_left: bool,
    font: HFONT,
    dpi: u32,
}

struct Shared {
    window: Cell<HWND>,
    url: String,
    proxy: Option<Proxy>,
    content: Content,
    closed: Cell<bool>,
    loading: Cell<bool>,
    script_run: Cell<bool>,
    proxy_asked: Cell<bool>,
    controls: Cell<Option<Controls>>,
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

    fn view(&self) -> Option<ICoreWebView2> {
        // SAFETY: the controller belongs to this thread.
        unsafe { self.controller()?.CoreWebView2().ok() }
    }

    /// Puts the strip and the page where they belong.
    fn fit(&self) {
        let mut area = RECT::default();
        // SAFETY: our own window; `area` is writable.
        if unsafe { GetClientRect(self.window.get(), &mut area) }.is_err() {
            return;
        }
        if let Some(controls) = self.controls.get() {
            area.top = lay_strip(&controls, area.right);
        }
        let Some(controller) = self.controller() else { return };
        // SAFETY: the controller belongs to this thread. Both RECT types are the same four numbers.
        unsafe {
            let _ = controller.SetBounds(transmute::<RECT, _>(area));
        }
    }

    fn show_host(&self, url: &str) {
        if let Some(controls) = self.controls.get() {
            // SAFETY: the label is a child of our window.
            unsafe {
                let _ = SetWindowTextW(controls.host, &HSTRING::from(host_of(url)));
            }
        }
    }

    /// The keyboard goes into the page.
    fn focus_page(&self) {
        if let Some(controller) = self.controller() {
            // SAFETY: the controller belongs to this thread.
            unsafe {
                let _ = controller.MoveFocus(COREWEBVIEW2_MOVE_FOCUS_REASON_PROGRAMMATIC);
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
        prepare_thread();
        let shared = Rc::new(Shared {
            window: Cell::new(HWND::default()),
            url: options.url,
            proxy: options.proxy,
            content: options.content,
            closed: Cell::new(false),
            loading: Cell::new(true),
            script_run: Cell::new(false),
            proxy_asked: Cell::new(false),
            controls: Cell::new(None),
            environment: RefCell::new(None),
            controller: RefCell::new(None),
            handler: RefCell::new(Box::new(handler)),
        });
        shared.window.set(create_window(&options.title, &shared)?);
        let browser = Browser { shared };
        if let Some(strip) = &options.strip {
            browser.shared.controls.set(Some(create_strip(browser.shared.window.get(), strip)?));
            browser.shared.fit();
        }
        start(&browser.shared, &options.data_folder)?;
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

    /// Forgets every cookie of this browser.
    pub fn delete_cookies(&self) {
        if let Some(manager) = self.cookie_manager() {
            // SAFETY: the manager belongs to this thread.
            unsafe {
                let _ = manager.DeleteAllCookies();
            }
        }
    }

    /// Runs `script` in the page. `done` gets its value as JSON text, later, once.
    pub fn run_script(&self, script: &str, done: impl FnOnce(Option<String>) + 'static) -> Result<()> {
        let view = self.shared.view().ok_or_else(not_ready)?;
        let handler = ExecuteScriptCompletedHandler::create(Box::new(move |result, json| {
            done(result.ok().map(|()| json));
            Ok(())
        }));
        // SAFETY: the view belongs to this thread; the script is copied by the call.
        unsafe { view.ExecuteScript(&WebString::from(script), &handler) }.map_err(convert)
    }

    /// The host of the page shown now.
    pub fn host(&self) -> Option<String> {
        Some(host_of(&source_of(&self.shared.view()?)))
    }

    /// `scheme://host` of the page shown now; empty when it has none. Never the rest of the
    /// address: it can hold one-time codes.
    pub fn origin(&self) -> String {
        self.shared.view().map(|view| origin_of(&source_of(&view))).unwrap_or_default()
    }

    /// A page is on its way (or the browser is still starting).
    pub fn loading(&self) -> bool {
        self.shared.loading.get()
    }

    /// Takes the window off the screen, deletes every cookie and ends the browser. [`Event::Gone`]
    /// follows when its process has ended; false when no browser was running, so nothing follows.
    pub fn close(&self) -> bool {
        self.shared.closed.set(true);
        // SAFETY: our own window, on its thread; no borrow is held.
        unsafe {
            let _ = ShowWindow(self.shared.window.get(), SW_HIDE);
        }
        self.delete_cookies();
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
        let view: ICoreWebView2_2 = self.shared.view()?.cast().ok()?;
        // SAFETY: the view belongs to this thread.
        unsafe { view.CookieManager().ok() }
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
fn start(shared: &Rc<Shared>, data_folder: &std::path::Path) -> Result<()> {
    let weak = Rc::downgrade(shared);
    let handler =
        CreateCoreWebView2EnvironmentCompletedHandler::create(Box::new(move |result, environment| {
            let Some(shared) = weak.upgrade().filter(|shared| !shared.closed.get()) else { return Ok(()) };
            if let Err(error) = result.and_then(|()| with_environment(&shared, environment)) {
                shared.emit(Event::Failed(error.message()));
            }
            Ok(())
        }));
    // The proxy is chosen when the browser starts. A host of the app's settings holds no blanks,
    // so it cannot add a second option.
    let options: Option<ICoreWebView2EnvironmentOptions> = shared.proxy.as_ref().map(|proxy| {
        let options = CoreWebView2EnvironmentOptions::default();
        // SAFETY: nobody else has the new object yet.
        unsafe { options.set_additional_browser_arguments(format!("--proxy-server={}", proxy.server)) };
        options.into()
    });
    // SAFETY: the folder name is copied by the call; the runtime of Windows is used (null).
    unsafe {
        CreateCoreWebView2EnvironmentWithOptions(
            windows_core_webview::PCWSTR::null(),
            &WebString::from(data_folder.as_os_str()),
            options.as_ref(),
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
    *shared.controller.borrow_mut() = Some(controller.clone());
    shared.fit();
    // SAFETY: called on the controller's own thread.
    let view = unsafe {
        // Visible to the page even in a hidden window: a hidden page's timers are slowed down.
        controller.SetIsVisible(true)?;
        controller.CoreWebView2()?
    };
    let mut token = 0;

    let weak = Rc::downgrade(shared);
    let starting = NavigationStartingEventHandler::create(Box::new(move |_, _| {
        if let Some(shared) = weak.upgrade() {
            shared.loading.set(true);
        }
        Ok(())
    }));
    let weak = Rc::downgrade(shared);
    let moved = SourceChangedEventHandler::create(Box::new(move |view, _| {
        if let (Some(shared), Some(view)) = (weak.upgrade(), view) {
            shared.show_host(&source_of(&view));
        }
        Ok(())
    }));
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
        shared.loading.set(false);
        let source = source_of(&view);
        shared.show_host(&source);
        let host = host_of(&source);
        run_made_script(&shared, &view, &host)?;
        shared.emit(Event::Loaded { host, status, success: success.as_bool() });
        Ok(())
    }));
    let weak = Rc::downgrade(shared);
    let failed = ProcessFailedEventHandler::create(Box::new(move |_, arguments| {
        let mut kind = COREWEBVIEW2_PROCESS_FAILED_KIND_UNKNOWN_PROCESS_EXITED;
        if let Some(arguments) = arguments {
            // SAFETY: the arguments are alive during the call; the pointer is to a local.
            unsafe { arguments.ProcessFailedKind(&mut kind)? };
        }
        if ends_the_page(kind)
            && let Some(shared) = weak.upgrade()
        {
            shared.emit(Event::Crashed);
        }
        Ok(())
    }));
    let weak = Rc::downgrade(shared);
    let said = WebMessageReceivedEventHandler::create(Box::new(move |_, arguments| {
        let (Some(shared), Some(arguments)) = (weak.upgrade(), arguments) else { return Ok(()) };
        // Only the program's own page is listened to.
        if !matches!(shared.content, Content::Own { .. }) {
            return Ok(());
        }
        let mut text = PWSTR::null();
        // SAFETY: the arguments are alive during the call; the pointer is to a local.
        unsafe { arguments.TryGetWebMessageAsString(&mut text)? };
        shared.emit(Event::Message(take_pwstr(text)));
        Ok(())
    }));
    let weak = Rc::downgrade(shared);
    let leaves = MoveFocusRequestedEventHandler::create(Box::new(move |_, arguments| {
        let (Some(shared), Some(arguments)) = (weak.upgrade(), arguments) else { return Ok(()) };
        if let Some(controls) = shared.controls.get() {
            // Tab past the last thing of the page: to Cancel.
            // SAFETY: the button is a child of our window; the arguments are alive.
            unsafe {
                let _ = SetFocus(Some(controls.cancel));
                arguments.SetHandled(true)?;
            }
        }
        Ok(())
    }));
    // SAFETY: called on the controller's own thread; each handler is kept by the browser.
    unsafe {
        let settings = view.Settings()?;
        settings.SetAreDevToolsEnabled(false)?;
        settings.SetIsStatusBarEnabled(false)?;
        view.add_NavigationStarting(&starting, &mut token)?;
        view.add_SourceChanged(&moved, &mut token)?;
        view.add_NavigationCompleted(&loaded, &mut token)?;
        view.add_ProcessFailed(&failed, &mut token)?;
        view.add_WebMessageReceived(&said, &mut token)?;
        controller.add_MoveFocusRequested(&leaves, &mut token)?;
    }
    answer_requests(shared, &view)?;
    answer_proxy(shared, &view)?;
    // SAFETY: called on the view's own thread; the address is copied by the call.
    unsafe { view.Navigate(&WebString::from(shared.url.as_str()))? };
    // SAFETY: our own window.
    if unsafe { GetForegroundWindow() } == shared.window.get() {
        shared.focus_page();
    }
    Ok(())
}

/// The script of an [`Content::Own`] or [`Content::Pretend`] page, once it is there.
fn run_made_script(shared: &Shared, view: &ICoreWebView2, host: &str) -> windows_core_webview::Result<()> {
    let script = match &shared.content {
        Content::Web => None,
        Content::Own { script } => (!shared.script_run.replace(true)).then_some(script),
        Content::Pretend(pages) => pages.iter().find(|page| page.host == host).map(|page| &page.script),
    };
    if let Some(script) = script {
        // SAFETY: the view belongs to this thread; the script is copied by the call.
        unsafe { view.ExecuteScript(&WebString::from(script.as_str()), None)? };
    }
    Ok(())
}

/// For made pages: every request is answered here and nothing goes to the internet.
fn answer_requests(shared: &Rc<Shared>, view: &ICoreWebView2) -> windows_core_webview::Result<()> {
    if matches!(shared.content, Content::Web) {
        return Ok(());
    }
    let weak = Rc::downgrade(shared);
    let asked = WebResourceRequestedEventHandler::create(Box::new(move |_, arguments| {
        let (Some(shared), Some(arguments)) = (weak.upgrade(), arguments) else { return Ok(()) };
        let Some(environment) = shared.environment.borrow().clone() else { return Ok(()) };
        let mut address = PWSTR::null();
        // SAFETY: the arguments are alive during the call; the pointer is to a local.
        unsafe { arguments.Request()?.Uri(&mut address)? };
        let address = take_pwstr(address);
        // The extra lines of the header, when the page is served.
        let served: Option<&str> = match &shared.content {
            Content::Web => return Ok(()),
            Content::Own { .. } => (address == shared.url).then_some(""),
            Content::Pretend(pages) => {
                let host = host_of(&address);
                let document = address.split(['?', '#']).next().unwrap_or_default();
                let page = !document.ends_with(".ico");
                pages.iter().find(|p| page && p.host == host).map(|p| p.headers.as_str())
            }
        };
        let (status, reason, headers) = match served {
            Some(more) => (
                200,
                "OK",
                format!("Content-Type: text/html; charset=utf-8\r\nCache-Control: no-store\r\n{more}"),
            ),
            None => (403, "Forbidden", String::new()),
        };
        // SAFETY: the environment belongs to this thread; the texts are copied by the call. No
        // body: the page stays empty.
        unsafe {
            let response = environment.CreateWebResourceResponse(
                None,
                status,
                &WebString::from(reason),
                &WebString::from(headers),
            )?;
            arguments.SetResponse(&response)
        }
    }));
    let mut token = 0;
    // SAFETY: called on the view's own thread; the handler is kept by the browser.
    unsafe {
        view.AddWebResourceRequestedFilter(&WebString::from("*"), COREWEBVIEW2_WEB_RESOURCE_CONTEXT_ALL)?;
        view.add_WebResourceRequested(&asked, &mut token)
    }
}

/// A proxy with a name and a password: answered once; a wrong one leaves the browser's own box.
fn answer_proxy(shared: &Rc<Shared>, view: &ICoreWebView2) -> windows_core_webview::Result<()> {
    if shared.proxy.as_ref().is_none_or(|proxy| proxy.user.is_empty()) {
        return Ok(());
    }
    let weak = Rc::downgrade(shared);
    let asked = BasicAuthenticationRequestedEventHandler::create(Box::new(move |_, arguments| {
        let (Some(shared), Some(arguments)) = (weak.upgrade(), arguments) else { return Ok(()) };
        let Some(proxy) = &shared.proxy else { return Ok(()) };
        let mut address = PWSTR::null();
        // SAFETY: the arguments are alive during the call; the pointer is to a local.
        unsafe { arguments.Uri(&mut address)? };
        // The password goes to the proxy only, never to a web site that asks for one.
        if host_of(&take_pwstr(address)) != host_of(&proxy.server) || shared.proxy_asked.replace(true) {
            return Ok(());
        }
        // SAFETY: as above; the texts are copied by the calls.
        unsafe {
            let response = arguments.Response()?;
            response.SetUserName(&WebString::from(proxy.user.as_str()))?;
            response.SetPassword(&WebString::from(proxy.password.as_str()))
        }
    }));
    let mut token = 0;
    // SAFETY: called on the view's own thread; the handler is kept by the browser.
    unsafe { view.cast::<ICoreWebView2_10>()?.add_BasicAuthenticationRequested(&asked, &mut token) }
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

/// `scheme://host` of an address; empty when it has no host.
pub fn origin_of(url: &str) -> String {
    let host = host_of(url);
    match url.split_once("://") {
        Some((scheme, _)) if !host.is_empty() => format!("{}://{host}", scheme.to_ascii_lowercase()),
        _ => String::new(),
    }
}

/// 520 x 760, as the old sign-in window, in the middle of the main screen.
fn create_window(title: &str, shared: &Rc<Shared>) -> Result<HWND> {
    // SAFETY: the class is described fully and `procedure` matches its type. The window keeps a
    // weak pointer to `shared`, taken back in WM_NCDESTROY.
    unsafe {
        let instance = GetModuleHandleW(None)?;
        // The program's own icon, resource number 1 (app.rc); none in a test program.
        let icon =
            LoadIconW(Some(instance.into()), PCWSTR(std::ptr::without_provenance(1))).unwrap_or_default();
        let class = WNDCLASSEXW {
            cbSize: size_of::<WNDCLASSEXW>() as u32,
            lpfnWndProc: Some(procedure),
            hInstance: instance.into(),
            hIcon: icon,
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

fn colour((red, green, blue): (u8, u8, u8)) -> COLORREF {
    COLORREF(u32::from(red) | u32::from(green) << 8 | u32::from(blue) << 16)
}

/// The sentence, the address and Cancel: plain Windows controls, so that screen readers and the
/// keyboard work with them as they are.
fn create_strip(window: HWND, strip: &Strip) -> Result<Controls> {
    let child = |class: PCWSTR, text: &str, style: u32, ex: WINDOW_EX_STYLE, id: usize| {
        // SAFETY: a child of our own window on its thread.
        unsafe {
            CreateWindowExW(
                ex,
                class,
                &HSTRING::from(text),
                WINDOW_STYLE(style) | WS_CHILD | WS_VISIBLE,
                0,
                0,
                0,
                0,
                Some(window),
                Some(HMENU(id as *mut c_void)),
                None,
                None,
            )
        }
    };
    // SS_LEFT 0, SS_RIGHT 2, SS_CENTERIMAGE 0x200, SS_NOPREFIX 0x80, SS_ENDELLIPSIS 0x4000.
    let (side, reading) = if strip.right_to_left { (2, WS_EX_RTLREADING) } else { (0, WINDOW_EX_STYLE(0)) };
    let line = child(w!("STATIC"), &strip.line, side | 0x80, reading, 0)?;
    let host = child(w!("STATIC"), "", side | 0x200 | 0x80 | 0x4000, WINDOW_EX_STYLE(0), 0)?;
    let cancel = child(w!("BUTTON"), &strip.cancel, WS_TABSTOP.0, reading, CANCEL_ID)?;
    // SAFETY: a plain brush of one colour.
    let brush = unsafe { CreateSolidBrush(colour(strip.background)) };
    // SAFETY: our own window.
    let dpi = unsafe { GetDpiForWindow(window) };
    let controls = Controls {
        line,
        host,
        cancel,
        brush,
        text: colour(strip.text),
        background: colour(strip.background),
        right_to_left: strip.right_to_left,
        font: font(dpi),
        dpi,
    };
    give_font(&controls);
    Ok(controls)
}

fn font(dpi: u32) -> HFONT {
    // SAFETY: the name is a constant.
    unsafe {
        CreateFontW(
            -(9 * dpi as i32 / 72),
            0,
            0,
            0,
            400,
            0,
            0,
            0,
            DEFAULT_CHARSET,
            OUT_DEFAULT_PRECIS,
            CLIP_DEFAULT_PRECIS,
            CLEARTYPE_QUALITY,
            0,
            w!("Segoe UI"),
        )
    }
}

fn give_font(controls: &Controls) {
    for control in [controls.line, controls.host, controls.cancel] {
        // SAFETY: the control is a child of our window; the font lives as long as the window.
        unsafe {
            SendMessageW(control, WM_SETFONT, Some(WPARAM(controls.font.0 as usize)), Some(LPARAM(1)));
        }
    }
}

/// Puts the strip's controls into a window `width` pixels wide; returns where the page begins.
fn lay_strip(controls: &Controls, width: i32) -> i32 {
    let size = |part: i32| part * controls.dpi as i32 / 96;
    let (pad, gap, row, button) = (size(12), size(6), size(30), size(110));
    let inner = (width - 2 * pad).max(1);
    let mut words = [0u16; 600];
    let mut measured = RECT { left: 0, top: 0, right: inner, bottom: 0 };
    // SAFETY: the control is ours; the device context is given back at once; `words` and
    // `measured` are locals.
    unsafe {
        let length = GetWindowTextW(controls.line, &mut words).max(0) as usize;
        let dc = GetDC(Some(controls.line));
        let before = SelectObject(dc, controls.font.into());
        DrawTextW(dc, &mut words[..length], &mut measured, DT_WORDBREAK | DT_CALCRECT | DT_NOPREFIX);
        SelectObject(dc, before);
        ReleaseDC(Some(controls.line), dc);
    }
    let line = measured.bottom.max(size(16)) + size(2);
    let second = pad + line + gap;
    let (button_x, host_x) =
        if controls.right_to_left { (pad, pad + button + gap) } else { (width - pad - button, pad) };
    let flags = SWP_NOZORDER | SWP_NOACTIVATE;
    // SAFETY: the controls are children of our window.
    unsafe {
        let _ = SetWindowPos(controls.line, None, pad, pad, inner, line, flags);
        let _ = SetWindowPos(controls.host, None, host_x, second, (inner - button - gap).max(1), row, flags);
        let _ = SetWindowPos(controls.cancel, None, button_x, second, button, row, flags);
    }
    second + row + pad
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
            let weak = Weak::from_raw(pointer);
            if let Some(controls) = weak.upgrade().and_then(|shared| shared.controls.take()) {
                let _ = DeleteObject(controls.brush.into());
                let _ = DeleteObject(controls.font.into());
            }
            drop(weak);
            return DefWindowProcW(window, message, wparam, lparam);
        }
        let weak = std::mem::ManuallyDrop::new(Weak::from_raw(pointer));
        let Some(shared) = weak.upgrade() else {
            return DefWindowProcW(window, message, wparam, lparam);
        };
        match message {
            WM_SIZE => shared.fit(),
            WM_SETFOCUS => {
                shared.focus_page();
                return LRESULT(0);
            }
            WM_CLOSE => {
                shared.emit(Event::CloseAsked);
                return LRESULT(0);
            }
            WM_COMMAND if wparam.0 & 0xFFFF == CANCEL_ID && (wparam.0 >> 16) as u32 == BN_CLICKED => {
                if lparam.0 != 0 {
                    shared.emit(Event::CloseAsked);
                    return LRESULT(0);
                }
            }
            WM_ERASEBKGND => {
                if let Some(controls) = shared.controls.get() {
                    let mut area = RECT::default();
                    if GetClientRect(window, &mut area).is_ok() {
                        FillRect(HDC(wparam.0 as *mut c_void), &area, controls.brush);
                        return LRESULT(1);
                    }
                }
            }
            WM_CTLCOLORSTATIC => {
                if let Some(controls) = shared.controls.get() {
                    let dc = HDC(wparam.0 as *mut c_void);
                    SetTextColor(dc, controls.text);
                    SetBkColor(dc, controls.background);
                    return LRESULT(controls.brush.0 as isize);
                }
            }
            WM_DPICHANGED => {
                if let Some(mut controls) = shared.controls.get() {
                    let old = controls.font;
                    controls.dpi = (wparam.0 & 0xFFFF) as u32;
                    controls.font = font(controls.dpi);
                    shared.controls.set(Some(controls));
                    give_font(&controls);
                    let _ = DeleteObject(old.into());
                }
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

/// The page is lost only with its own process or the whole browser. The helpers (graphics, network,
/// sound, a frame) WebView2 starts again by itself, and a page that is slow to answer may still do
/// so: a graphics driver that restarts must not end a sign-in.
fn ends_the_page(kind: COREWEBVIEW2_PROCESS_FAILED_KIND) -> bool {
    kind == COREWEBVIEW2_PROCESS_FAILED_KIND_BROWSER_PROCESS_EXITED
        || kind == COREWEBVIEW2_PROCESS_FAILED_KIND_RENDER_PROCESS_EXITED
}

#[cfg(test)]
mod tests {
    use super::{host_of, origin_of};

    #[test]
    fn only_the_page_or_the_browser_going_ends_the_page() {
        use super::*;
        assert!(ends_the_page(COREWEBVIEW2_PROCESS_FAILED_KIND_BROWSER_PROCESS_EXITED));
        assert!(ends_the_page(COREWEBVIEW2_PROCESS_FAILED_KIND_RENDER_PROCESS_EXITED));
        for kind in [
            COREWEBVIEW2_PROCESS_FAILED_KIND_GPU_PROCESS_EXITED,
            COREWEBVIEW2_PROCESS_FAILED_KIND_UTILITY_PROCESS_EXITED,
            COREWEBVIEW2_PROCESS_FAILED_KIND_FRAME_RENDER_PROCESS_EXITED,
            COREWEBVIEW2_PROCESS_FAILED_KIND_RENDER_PROCESS_UNRESPONSIVE,
            COREWEBVIEW2_PROCESS_FAILED_KIND_UNKNOWN_PROCESS_EXITED,
        ] {
            assert!(!ends_the_page(kind), "{kind:?}");
        }
    }

    #[test]
    fn host_only() {
        assert_eq!(host_of("https://Accounts.Google.com/ServiceLogin?continue=x"), "accounts.google.com");
        assert_eq!(host_of("https://user@music.youtube.com:443#a"), "music.youtube.com");
        assert_eq!(host_of("about:blank"), "");
    }

    #[test]
    fn origin_without_the_rest_of_the_address() {
        assert_eq!(origin_of("HTTPS://Music.YouTube.com/?code=secret"), "https://music.youtube.com");
        assert_eq!(origin_of("about:blank"), "");
    }
}
