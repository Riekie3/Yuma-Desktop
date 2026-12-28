// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/yds/Cover.kt, ui/images/Images.kt and the loading of ui/yds/ArtworkColors.kt.

//! The pictures on screen. The brain fetches them and says where they are on disk; a worker
//! thread reads them at the size shown; here they become bitmaps of the graphics device. What has
//! not been drawn for the longest goes first when there are more than [`BUDGET`] bytes.
//!
//! The order of things: drawing (or [`Pictures::on_screen`]) asks for a picture that is not
//! there, the program takes the question with [`Pictures::take_out`] and sends it, gives the
//! answer to [`Pictures::answered`], and on the wake that follows calls [`Pictures::collect`].

use std::collections::{HashMap, HashSet};
use std::path::{Path, PathBuf};
use std::rc::Rc;
use std::sync::{Arc, Condvar, Mutex, MutexGuard, PoisonError};
use std::thread::JoinHandle;
use std::time::{Duration, Instant};

use windows::Win32::Graphics::Direct2D::ID2D1Bitmap1;

use crate::canvas::Canvas;
use crate::decode::{Decoder, Fit};
use crate::gpu::Picture;
use crate::palette;

/// The most bytes of pictures kept.
pub const BUDGET: usize = 48 << 20;
/// How long a picture that has just arrived takes to show.
pub const FADE: Duration = Duration::from_millis(150);
/// How long after minimising everything but the current cover is let go.
pub const TRIM_AFTER: Duration = Duration::from_secs(30);

/// One picture at one size.
#[derive(Clone, Debug, PartialEq, Eq, Hash)]
pub struct Want {
    pub url: Rc<str>,
    /// The side of the square it is shown in, in pixels.
    pub px: u32,
}

impl Want {
    /// The picture for a square of `side` DIP at `scale` pixels per DIP.
    pub fn new(url: Rc<str>, side: f32, scale: f32) -> Self {
        Self { url, px: (side * scale).round().max(1.0) as u32 }
    }
}

/// What the brain has to be told: `cover` and `cover_cancel`.
#[derive(Clone, Debug, PartialEq)]
pub enum Out {
    Ask { req: u32, url: Rc<str>, px: u32 },
    Cancel { req: u32 },
}

enum State {
    /// The brain has been asked.
    Asked(u32),
    /// The worker reads the file.
    Decoding,
    /// Read; becomes a bitmap when it is next drawn.
    Decoded(Picture),
    Ready {
        bitmap: ID2D1Bitmap1,
        since: Option<Instant>,
    },
    /// No such picture. Asked for again only after it has left the screen.
    Failed,
}

struct Entry {
    state: State,
    path: Option<Arc<Path>>,
    bytes: usize,
    /// When it was last on screen: the oldest is thrown out first.
    used: u64,
}

enum Job {
    Picture { url: String, px: u32, path: Arc<Path> },
    Colour { url: String, path: PathBuf },
}

enum Done {
    Picture { url: String, px: u32, picture: Option<Picture> },
    Colour { url: String, rgb: Option<u32>, gradient: Option<[u32; 2]> },
}

#[derive(Default)]
struct Queue {
    /// Taken from the end: the newest is the most wanted.
    jobs: Vec<Job>,
    done: Vec<Done>,
    working: bool,
    stop: bool,
}

#[derive(Default)]
struct Shared {
    queue: Mutex<Queue>,
    /// A job came, or the end.
    more: Condvar,
    /// A result is there.
    finished: Condvar,
}

impl Shared {
    fn lock(&self) -> MutexGuard<'_, Queue> {
        self.queue.lock().unwrap_or_else(PoisonError::into_inner)
    }
}

fn work(shared: &Shared, wake: &dyn Fn()) {
    // Without a decoder every job ends as "no picture".
    let decoder = Decoder::new().ok();
    let mut queue = shared.lock();
    loop {
        if queue.stop {
            return;
        }
        let Some(job) = queue.jobs.pop() else {
            queue = shared.more.wait(queue).unwrap_or_else(PoisonError::into_inner);
            continue;
        };
        queue.working = true;
        drop(queue);
        let done = match job {
            Job::Picture { url, px, path } => {
                let picture = decoder.as_ref().and_then(|d| d.decode(&path, px, Fit::Cover));
                Done::Picture { url, px, picture }
            }
            Job::Colour { url, path } => {
                let small = decoder.as_ref().and_then(|d| d.decode(&path, palette::SAMPLE_SIZE, Fit::Inside));
                let rgb = small.as_ref().map(palette::theme_color);
                let gradient = small.as_ref().map(|p| {
                    let g = palette::gradient(p, palette::DEFAULT);
                    let first = g.first().copied().unwrap_or(palette::DEFAULT);
                    let second = g.get(1).copied().unwrap_or(first);
                    [first, second]
                });
                Done::Colour { url, rgb, gradient }
            }
        };
        queue = shared.lock();
        queue.working = false;
        queue.done.push(done);
        shared.finished.notify_all();
        drop(queue);
        wake();
        queue = shared.lock();
    }
}

pub struct Pictures {
    entries: HashMap<Want, Entry>,
    /// Static embedded assets (e.g. mascots), keyed by `(name, px)` and dropped on DeviceLost.
    statics: HashMap<(&'static str, u32), Option<ID2D1Bitmap1>>,
    /// Questions for the colour of a cover, by their number.
    colour_asks: HashMap<u32, Rc<str>>,
    colours: Vec<(Rc<str>, u32)>,
    /// Top two backdrop gradient colours per cover (`palette::gradient`).
    gradients: HashMap<Rc<str>, [u32; 2]>,
    out: Vec<Out>,
    next_req: u32,
    /// What is on screen now: never thrown out for room.
    visible: HashSet<Want>,
    bytes: usize,
    budget: usize,
    tick: u64,
    shared: Arc<Shared>,
    worker: Option<JoinHandle<()>>,
}

impl Pictures {
    /// `wake` is called from the worker thread when something is ready for [`Self::collect`].
    pub fn new(wake: impl Fn() + Send + 'static) -> Self {
        let shared = Arc::new(Shared::default());
        let theirs = shared.clone();
        let worker =
            std::thread::Builder::new().name("pictures".into()).spawn(move || work(&theirs, &wake)).ok();
        Self {
            entries: HashMap::new(),
            statics: HashMap::new(),
            colour_asks: HashMap::new(),
            colours: Vec::new(),
            gradients: HashMap::new(),
            out: Vec::new(),
            next_req: 0,
            visible: HashSet::new(),
            bytes: 0,
            budget: BUDGET,
            tick: 0,
            shared,
            worker,
        }
    }

    /// Where the questions start counting, so that they do not meet the program's other ones.
    pub fn first_req(mut self, req: u32) -> Self {
        self.next_req = req;
        self
    }

    fn ask(&mut self, want: &Want) -> u32 {
        self.next_req = self.next_req.wrapping_add(1);
        let req = self.next_req;
        self.out.push(Out::Ask { req, url: want.url.clone(), px: want.px });
        req
    }

    fn request(&mut self, want: &Want) {
        if !self.entries.contains_key(want) {
            let req = self.ask(want);
            let entry = Entry { state: State::Asked(req), path: None, bytes: 0, used: self.tick };
            self.entries.insert(want.clone(), entry);
        }
    }

    /// These are on screen now, and nothing else: asks for those not there, and gives up the
    /// questions for those that have left.
    pub fn on_screen(&mut self, wants: &[Want]) {
        self.tick += 1;
        self.visible = wants.iter().cloned().collect();
        for want in wants {
            self.request(want);
            if let Some(entry) = self.entries.get_mut(want) {
                entry.used = self.tick;
            }
        }
        let gone: Vec<Want> = self
            .entries
            .iter()
            .filter(|(want, entry)| {
                !self.visible.contains(*want)
                    && matches!(entry.state, State::Asked(_) | State::Decoding | State::Failed)
            })
            .map(|(want, _)| want.clone())
            .collect();
        for want in gone {
            self.remove(&want);
        }
    }

    fn remove(&mut self, want: &Want) {
        let Some(entry) = self.entries.remove(want) else { return };
        self.bytes -= entry.bytes;
        match entry.state {
            State::Asked(req) => self.out.push(Out::Cancel { req }),
            State::Decoding => self.shared.lock().jobs.retain(
                |job| !matches!(job, Job::Picture { url, px, .. } if **url == *want.url && *px == want.px),
            ),
            _ => {}
        }
    }

    /// What to send to the brain, in order.
    pub fn take_out(&mut self) -> Vec<Out> {
        std::mem::take(&mut self.out)
    }

    /// Asks for the theme colour of the cover at `url`; it comes out of [`Self::take_colours`].
    pub fn ask_colour(&mut self, url: Rc<str>) {
        // Only the newest matters.
        let old: Vec<u32> = self.colour_asks.drain().map(|(req, _)| req).collect();
        self.out.extend(old.into_iter().map(|req| Out::Cancel { req }));
        let req = self.ask(&Want { url: url.clone(), px: palette::SAMPLE_SIZE });
        self.colour_asks.insert(req, url);
    }

    /// The colours worked out since the last call: the cover's address and `0x00RRGGBB`. A cover
    /// that cannot be read gives nothing.
    pub fn take_colours(&mut self) -> Vec<(Rc<str>, u32)> {
        std::mem::take(&mut self.colours)
    }

    /// Cached top two backdrop gradient colours for `url`, if computed.
    pub fn gradient(&self, url: &str) -> Option<[u32; 2]> {
        self.gradients.get(url).copied()
    }

    /// Asks for colour/gradient extraction of `url` if not already cached or in flight.
    pub fn ensure_colour(&mut self, url: Rc<str>) {
        if self.gradients.contains_key(&url) || self.colour_asks.values().any(|u| *u == url) {
            return;
        }
        self.ask_colour(url);
    }

    /// The brain's answer to a question: the file, or nothing. An answer nobody waits for any
    /// more is dropped. Returns true when the number was one of ours.
    pub fn answered(&mut self, req: u32, path: Option<&str>) -> bool {
        if let Some(url) = self.colour_asks.remove(&req) {
            if let Some(path) = path {
                self.add(Job::Colour { url: url.to_string(), path: PathBuf::from(path) });
            }
            return true;
        }
        let Some((want, entry)) =
            self.entries.iter_mut().find(|(_, entry)| matches!(entry.state, State::Asked(n) if n == req))
        else {
            return false;
        };
        match path {
            Some(path) => {
                let path: Arc<Path> = Arc::from(Path::new(path));
                entry.state = State::Decoding;
                entry.path = Some(path.clone());
                let job = Job::Picture { url: want.url.to_string(), px: want.px, path };
                self.add(job);
            }
            None => entry.state = State::Failed,
        }
        true
    }

    fn add(&self, job: Job) {
        self.shared.lock().jobs.push(job);
        self.shared.more.notify_one();
    }

    /// Takes what the worker has finished. True when a picture is new and has to be drawn.
    pub fn collect(&mut self) -> bool {
        let done = std::mem::take(&mut self.shared.lock().done);
        let mut new = false;
        for done in done {
            match done {
                Done::Picture { url, px, picture } => {
                    let want = Want { url: url.into(), px };
                    let Some(entry) = self.entries.get_mut(&want) else { continue };
                    if !matches!(entry.state, State::Decoding) {
                        continue;
                    }
                    new = true;
                    match picture {
                        Some(picture) => {
                            entry.bytes = picture.pixels.len();
                            self.bytes += entry.bytes;
                            entry.state = State::Decoded(picture);
                        }
                        None => entry.state = State::Failed,
                    }
                }
                Done::Colour { url, rgb, gradient } => {
                    let url: Rc<str> = url.into();
                    if let Some(rgb) = rgb {
                        self.colours.push((url.clone(), rgb));
                    }
                    if let Some(grad) = gradient {
                        self.gradients.insert(url, grad);
                        new = true;
                    }
                }
            }
        }
        self.make_room();
        new
    }

    /// Waits until the worker has nothing left to do, at most `time`. For tests and `--shot`.
    pub fn wait(&self, time: Duration) -> bool {
        let end = Instant::now() + time;
        let mut queue = self.shared.lock();
        while !queue.jobs.is_empty() || queue.working {
            let Some(left) = end.checked_duration_since(Instant::now()) else { return false };
            queue = self.shared.finished.wait_timeout(queue, left).unwrap_or_else(PoisonError::into_inner).0;
        }
        true
    }

    fn make_room(&mut self) {
        if self.bytes <= self.budget {
            return;
        }
        let mut old: Vec<(u64, Want)> = self
            .entries
            .iter()
            .filter(|(want, entry)| entry.bytes > 0 && !self.visible.contains(*want))
            .map(|(want, entry)| (entry.used, want.clone()))
            .collect();
        old.sort_by_key(|(used, _)| *used);
        for (_, want) in old {
            if self.bytes <= self.budget {
                break;
            }
            self.remove(&want);
        }
    }

    /// The bitmap of `want` and how solid it is now (less than 1 while it arrives, with `fade`).
    /// None: it is not there, and only the placeholder is drawn. Asks for it when nobody has.
    pub(crate) fn bitmap(
        &mut self,
        canvas: &Canvas,
        want: &Want,
        now: Instant,
        fade: bool,
    ) -> Option<(ID2D1Bitmap1, f32)> {
        self.request(want);
        let entry = self.entries.get_mut(want)?;
        entry.used = self.tick;
        if let State::Decoded(picture) = &entry.state {
            // It fades in once: a picture that is still here when scrolled back to is drawn as
            // it is.
            let bitmap = canvas.bitmap_from(picture)?;
            entry.state = State::Ready { bitmap, since: fade.then_some(now) };
        }
        let State::Ready { bitmap, since } = &mut entry.state else { return None };
        let part = since
            .map_or(1.0, |since| now.saturating_duration_since(since).as_secs_f32() / FADE.as_secs_f32());
        if part >= 1.0 || !fade {
            *since = None;
            return Some((bitmap.clone(), 1.0));
        }
        Some((bitmap.clone(), part.max(0.0)))
    }

    /// Decodes an embedded WebP asset once at `px` and caches its device bitmap.
    pub(crate) fn static_bitmap(
        &mut self,
        canvas: &Canvas,
        key: &'static str,
        bytes: &'static [u8],
        px: u32,
        fit: Fit,
    ) -> Option<ID2D1Bitmap1> {
        let px = px.max(1);
        if let Some(cached) = self.statics.get(&(key, px)) {
            return cached.clone();
        }
        let bitmap = Decoder::new()
            .ok()
            .and_then(|decoder| decoder.decode_webp_bytes(bytes, px, fit))
            .and_then(|picture| canvas.bitmap_from(&picture));
        self.statics.insert((key, px), bitmap.clone());
        bitmap
    }

    /// The graphics device is gone, and with it every bitmap. What is on screen is read again.
    pub fn lose_device(&mut self) {
        self.statics.clear();
        let ready: Vec<Want> = self
            .entries
            .iter()
            .filter(|(_, entry)| matches!(entry.state, State::Ready { .. }))
            .map(|(want, _)| want.clone())
            .collect();
        for want in ready {
            let path = self.entries.get(&want).and_then(|entry| entry.path.clone());
            match path {
                Some(path) if self.visible.contains(&want) => {
                    self.add(Job::Picture { url: want.url.to_string(), px: want.px, path });
                    if let Some(entry) = self.entries.get_mut(&want) {
                        self.bytes -= entry.bytes;
                        entry.bytes = 0;
                        entry.state = State::Decoding;
                    }
                }
                _ => self.remove(&want),
            }
        }
    }

    /// Lets everything go but the pictures of `keep`: [`TRIM_AFTER`] a minimised window.
    pub fn trim(&mut self, keep: Option<&str>) {
        let gone: Vec<Want> = self.entries.keys().filter(|want| Some(&*want.url) != keep).cloned().collect();
        for want in gone {
            self.remove(&want);
        }
        self.visible.retain(|want| Some(&*want.url) == keep);
        self.gradients.retain(|url, _| Some(url.as_ref()) == keep);
    }

    /// How many pictures are known, whatever their state.
    pub fn len(&self) -> usize {
        self.entries.len()
    }

    pub fn is_empty(&self) -> bool {
        self.entries.is_empty()
    }

    /// The bytes of the pictures held, read or as bitmaps.
    pub fn bytes(&self) -> usize {
        self.bytes
    }

    /// True when `want` can be drawn without waiting.
    pub fn ready(&self, want: &Want) -> bool {
        matches!(
            self.entries.get(want).map(|entry| &entry.state),
            Some(State::Decoded(_) | State::Ready { .. })
        )
    }
}

impl Drop for Pictures {
    fn drop(&mut self) {
        {
            let mut queue = self.shared.lock();
            queue.stop = true;
            queue.jobs.clear();
        }
        self.shared.more.notify_all();
        if let Some(worker) = self.worker.take() {
            let _ = worker.join();
        }
    }
}
