// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/shell/AppShell.kt and Navigator.kt, and the start work of Main.kt.

//! The program's window: keeps what the brain says, draws the frame and turns clicks and keys
//! into messages.

use std::cell::RefCell;
use std::collections::HashMap;
use std::fs;
use std::io::Write as _;
use std::path::{Path, PathBuf};
use std::rc::Rc;
use std::sync::mpsc::{Receiver, channel};
use std::sync::{Arc, OnceLock};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use serde_json::{Value, json};
use yd_bridge::messages::{
    self, Ask, CardKind, Command, FromBrain, NoticeValue, PageCommand, PlayerCommand, SongsValue, ToBrain,
    Track,
};
use yd_bridge::{BrainFiles, Bridge, FakeBridge, StartError, StartOptions, covers, library, services};
use yd_ui::access::{AccessAction, Action as AkAction, Tree as AccessTree, build_tree};
use yd_ui::area::{BuildCx, Host};
use yd_ui::backdrop::{BACKDROP_PX, Backdrop};
use yd_ui::canvas::Canvas;
use yd_ui::geometry::{Point, Rect, Size};
use yd_ui::input::{Button, Input, key};
use yd_ui::interact::{Interaction, TOOLTIP_DELAY};
use yd_ui::layout::Placed;
use yd_ui::node::{Key, Node};
use yd_ui::paint::{covers_ahead, covers_on_screen};
use yd_ui::pictures::{Out, Pictures, TRIM_AFTER, Want};
use yd_ui::popup::{MenuKey, NOTICE_ACTION_DURATION, NOTICE_DURATION, Side, textbox_menu};
use yd_ui::text::Measurer;
use yd_ui::theme::{Color, Colors};
use yd_ui::toolkit::Toolkit;
use yd_ui::window::{Waker, Window, WindowCx, WindowEvent, WindowHandler, WindowOptions};

use crate::browser::{Browsers, Look};
use crate::pages::explore::ReleaseTab;
use crate::pages::home::{QuickPicksMode, RollState, quick_picks_shelf_key};
use crate::pages::library::{
    AutoPlaylistKind, DEFAULT_TAG_COLORS, LibraryTab, PlaylistSource, SpotifyListsState, sort_menu_entries,
};
use crate::pages::menus::{
    self, AllSongsOp, DIALOG_COOKIE_INPUT, DIALOG_NAME_INPUT, DIALOG_TAG_INPUT, DialogState,
};
use crate::pages::news::NEWS_SEARCH_BOX;
use crate::pages::online::artist_items_key;
use crate::pages::playlists::{PLAYLIST_LIST_KEY, apply_playlist_move};
use crate::pages::search::SEARCH_BOX;
use crate::pages::stats::StatsListKind;
use crate::player::bar::SeekGuard;
use crate::player::full::{FULL_HEADER, PlayerPane, side_by_side};
use crate::player::lyrics::{
    FOLLOW_AGAIN_AFTER, LYRICS_LIST_KEY, active_lyrics_mark, current_line, has_word_timings,
};
use crate::player::menus::{PlayerMenuKind, sleep_menu_entries, speed_menu_entries};
use crate::player::queue::{QUEUE_LIST_KEY, apply_queue_move};
use crate::seed::Seed;
use crate::settings::SettingsPage;
use crate::settings::about::UpdateCheckResult;
use crate::settings::account::signin_problem_text;
use crate::settings::appearance::{BLUR_RADIUS_SLIDER, blur_from_fraction};
use crate::settings::integrations::{
    LASTFM_KEY_BOX, LASTFM_SECRET_BOX, LISTENBRAINZ_TOKEN_BOX, LastFmNote, ListenBrainzNote,
};
use crate::settings::lyrics::move_provider_order;
use crate::settings::network::{
    DNS_CUSTOM_URL_BOX, PROXY_HOST_BOX, PROXY_PASS_BOX, PROXY_PORT_BOX, PROXY_USER_BOX,
};
use crate::settings::player::{DEFAULT_SPONSORBLOCK_URL, SPONSORBLOCK_URL_BOX, normalize_sponsorblock_url};
use crate::settings::rows::picker_menu_entries;
use crate::settings::setup::SETUP_STEPS;
use crate::shell::{self, Act, Page, State};
use crate::shortcuts::{self, Shortcuts};
use crate::start::{self, Problem};
use crate::texts::{Text, Texts};

/// The topics watched, by their number (long-lived global topics).
const SETTINGS: u32 = 1;
const THEME: u32 = 2;
const NOTICES: u32 = 3;
const PLAYER: u32 = 4;
const POSITION: u32 = 5;
const QUEUE: u32 = 6;
const PINS: u32 = 8;
const SEARCH: u32 = 9;
const SONG_MARKS: u32 = 10;
const EDITABLE_PLAYLISTS: u32 = 11;
const TAGS: u32 = 12;
const ACCOUNTS: u32 = 13;
const SYNC: u32 = 14;
const SPOTIFY: u32 = 15;
const NEWS: u32 = 16;
const SIGNIN: u32 = 17;
const UPDATE: u32 = 18;
/// Dynamic per-page subscriptions start here and never reuse a number (Gate A #1).
const FIRST_PAGE_SUB: u32 = 100;

/// As deep as going back goes (`Navigator.kt`).
const MOST_PAGES: usize = 50;

const TICK: u32 = 1;
const NOTICE_END: u32 = 2;
const TRIM: u32 = 3;
const STEP: u32 = 4;
const CARET: u32 = 5;
const TIP: u32 = 6;
const ROLL: u32 = 7;
const LYRICS_FOLLOW: u32 = 8;
const BROWSER_END: u32 = 9;
/// Questions about covers are numbered from here on.
const COVER_REQS: u32 = 1_000_000;

/// The window's options on the command line.
#[derive(Default)]
pub struct Args {
    pub data: Option<PathBuf>,
    pub brain: Option<PathBuf>,
    pub libmpv: Option<PathBuf>,
    pub fixtures: Option<PathBuf>,
    pub silent: bool,
    /// For checks: Windows' media controls also in a silent run.
    pub media: bool,
    pub software: bool,
    /// For checks on a desktop nobody sees: draw all the same.
    pub even_unseen: bool,
    /// Opens the controls gallery in a window (for `tools/names.ps1`).
    pub gallery: bool,
    pub play: Option<String>,
    pub steps: Vec<String>,
    /// For checks: the sign-in window shows the made-up pages of this folder, and nothing is asked
    /// of the internet.
    pub pretend_web: Option<PathBuf>,
}

impl Args {
    pub fn read(arguments: impl IntoIterator<Item = String>) -> Result<Self, String> {
        let mut args = Self::default();
        let mut arguments = arguments.into_iter();
        while let Some(name) = arguments.next() {
            let mut value = || arguments.next().ok_or_else(|| format!("{name} needs a value"));
            let full = |path: String| std::path::absolute(&path).map_err(|e| format!("{path}: {e}"));
            // Only the data folder can be chosen in a build without the test options.
            if !cfg!(any(debug_assertions, feature = "dev-tools")) && name != "--data" {
                return Err(format!("unknown option {name}"));
            }
            match name.as_str() {
                // Full paths: the brain changes the working folder.
                "--data" => args.data = Some(full(value()?)?),
                "--brain" => args.brain = Some(full(value()?)?),
                "--libmpv" => args.libmpv = Some(full(value()?)?),
                "--fixtures" => args.fixtures = Some(full(value()?)?),
                "--pretend-web" => args.pretend_web = Some(full(value()?)?),
                "--silent" => args.silent = true,
                "--media" => args.media = true,
                "--software" => args.software = true,
                "--even-unseen" => args.even_unseen = true,
                "--gallery" => args.gallery = true,
                "--play" => args.play = Some(value()?),
                "--steps" => {
                    args.steps =
                        value()?.split(';').map(|s| s.trim().to_owned()).filter(|s| !s.is_empty()).collect();
                }
                _ => return Err(format!("unknown option {name}")),
            }
        }
        Ok(args)
    }
}

enum Link {
    None,
    Real(Bridge),
    Fake(FakeBridge),
    #[cfg(test)]
    Test(Rc<flow::Brain>),
}

struct App {
    toolkit: Rc<Toolkit>,
    state: State,
    hosts: [Host<Act>; shell::AREAS],
    ui: Interaction,
    /// Where the caret of a text box stood last.
    caret: Option<Rect>,
    keys: Shortcuts,
    pictures: Pictures,
    backdrop: Backdrop,
    seed: Seed,
    /// The sign-in window and the hidden token page.
    browsers: Browsers,
    link: Link,
    launched: Receiver<Result<Bridge, StartError>>,
    /// Why the program cannot go on: [`run`] tells the person after the window has closed.
    problem: Rc<RefCell<Option<Problem>>>,
    /// Said before the brain was there.
    waiting: Vec<ToBrain>,
    /// Song-list subscriptions requested before Java finished launching.
    pending_songs_subs: Vec<u32>,
    data: PathBuf,
    log: Option<fs::File>,
    /// The pages under this one, with where each was scrolled to.
    back: Vec<(Page, f32)>,
    scroll_back: Option<f32>,
    next_sub: u32,
    /// Active page subscription: `(sub, page, normalized_watch_with_sub_0)`.
    page_sub: Option<(u32, Page, messages::Watch)>,
    /// What the state of the page is of; stays while the window is minimised and nothing is watched.
    page_known: Option<(Page, messages::Watch)>,
    /// Secondary subscription for the live downloads queue while viewing Downloads.
    downloads_sub: Option<u32>,
    /// Live lyrics subscription `(sub, track_id)`, active only while full player is open & visible.
    lyrics_sub: Option<(u32, String)>,
    /// Live playlist-copy subscription, active only while `DialogState::PlaylistCopy` is open.
    playlist_copy_sub: Option<u32>,
    page_more_asked: bool,
    focus_search_box: bool,
    /// The dialog just opened asks for a name: the keyboard goes there once it is laid out.
    focus_name_box: bool,
    /// The keyboard is kept in an open menu, or in an open dialog under it.
    menu_trap: bool,
    dialog_trap: bool,
    next_req: u32,
    pending_all_songs: HashMap<u32, AllSongsOp>,
    pending_edit_playlist: Option<u32>,
    pending_spotify_lists: Option<u32>,
    pending_translator_languages: Option<u32>,
    pending_lastfm_start: Option<u32>,
    pending_lastfm_finish: Option<u32>,
    pending_listenbrainz: Option<u32>,
    pending_update_check: Option<u32>,
    /// True in automated runs (`--steps`, `--play`, `--fixtures`, `--gallery`): skip first-run setup.
    unattended: bool,
    /// True once `Ready` has decided whether first-run setup is needed.
    setup_checked: bool,
    /// The areas that look different since the last event: only these are drawn again.
    changed: [bool; shell::AREAS],
    ready: bool,
    shown_sent: bool,
    animations: bool,
    blur: bool,
    visible: bool,
    software: bool,
    pointer: Point,
    last_input_keyboard: bool,
    over_buttons: bool,
    /// The seek bar or the volume bar is held.
    held: Option<yd_ui::node::CustomId>,
    position: Option<messages::PositionValue>,
    seek_guard: SeekGuard,
    /// Someone is signing in: a failure is told.
    signin_asked: bool,
    open_player_menu: Option<(yd_ui::popup::PopupId, PlayerMenuKind)>,
    scroll_queue_to_current: bool,
    scroll_lyrics_to_current: bool,
    /// The lines of this song have been scrolled to once: from then on they glide.
    lyrics_placed: bool,
    window: Size,
    scale: f32,
    frames: u64,
    last_access: Option<AccessTree>,
    play: Option<String>,
    steps: std::collections::VecDeque<String>,
    started: Instant,
}

impl App {
    /// Before the window and the brain are there.
    #[allow(clippy::too_many_arguments)] // called once, and by the tests
    fn new(
        toolkit: Rc<Toolkit>,
        state: State,
        ui: Interaction,
        launched: Receiver<Result<Bridge, StartError>>,
        wake: impl Fn() + Clone + Send + 'static,
        data: PathBuf,
        log: Option<fs::File>,
        args: &Args,
        started: Instant,
    ) -> Self {
        Self {
            toolkit,
            state,
            hosts: Default::default(),
            ui,
            caret: None,
            keys: Shortcuts::default(),
            browsers: Browsers::new(&data, wake.clone(), args.pretend_web.clone()),
            pictures: Pictures::new(wake).first_req(COVER_REQS),
            backdrop: Backdrop::default(),
            seed: Seed::default(),
            link: Link::None,
            launched,
            problem: Rc::default(),
            waiting: Vec::new(),
            pending_songs_subs: Vec::new(),
            data,
            log,
            back: Vec::new(),
            scroll_back: None,
            next_sub: FIRST_PAGE_SUB,
            page_sub: None,
            page_known: None,
            downloads_sub: None,
            lyrics_sub: None,
            playlist_copy_sub: None,
            page_more_asked: false,
            focus_search_box: false,
            focus_name_box: false,
            menu_trap: false,
            dialog_trap: false,
            next_req: 1,
            pending_all_songs: HashMap::new(),
            pending_edit_playlist: None,
            pending_spotify_lists: None,
            pending_translator_languages: None,
            pending_lastfm_start: None,
            pending_lastfm_finish: None,
            pending_listenbrainz: None,
            pending_update_check: None,
            unattended: !args.steps.is_empty()
                || args.play.is_some()
                || args.fixtures.is_some()
                || args.gallery,
            setup_checked: false,
            changed: [false; shell::AREAS],
            ready: false,
            shown_sent: false,
            animations: true,
            blur: true,
            visible: true,
            software: args.software,
            pointer: Point { x: -1.0, y: -1.0 },
            last_input_keyboard: false,
            over_buttons: false,
            held: None,
            position: None,
            seek_guard: SeekGuard::default(),
            signin_asked: false,
            open_player_menu: None,
            scroll_queue_to_current: false,
            scroll_lyrics_to_current: false,
            lyrics_placed: false,
            window: Size { width: 1200.0, height: 780.0 },
            scale: 1.0,
            frames: 0,
            last_access: None,
            play: args.play.clone(),
            steps: args.steps.clone().into(),
            started,
        }
    }

    fn note(&mut self, line: &str) {
        let ms = self.started.elapsed().as_millis();
        if let Some(log) = &mut self.log {
            let _ = writeln!(log, "{ms} {line}");
        }
    }

    fn send(&mut self, message: ToBrain) {
        match &self.link {
            Link::Real(bridge) => bridge.send(&message),
            Link::Fake(fake) => fake.send(&message),
            #[cfg(test)]
            Link::Test(brain) => brain.send(&message),
            Link::None => self.waiting.push(message),
        }
    }

    fn decode_songs(&mut self, sub: u32) {
        match &self.link {
            Link::Real(bridge) => bridge.decode_songs(sub),
            Link::Fake(fake) => fake.decode_songs(sub),
            #[cfg(test)]
            Link::Test(brain) => brain.decode_songs(sub),
            Link::None => self.pending_songs_subs.push(sub),
        }
    }

    fn forget_sub(&mut self, sub: u32) {
        match &self.link {
            Link::Real(bridge) => bridge.forget_sub(sub),
            Link::Fake(fake) => fake.forget_sub(sub),
            #[cfg(test)]
            Link::Test(brain) => brain.forget_sub(sub),
            Link::None => self.pending_songs_subs.retain(|&s| s != sub),
        }
    }

    fn command(&mut self, command: Command) {
        self.send(ToBrain::Do(command));
    }

    fn player(&mut self, command: PlayerCommand) {
        self.command(Command::Player(command));
    }

    fn watch(&mut self, watch: messages::Watch) {
        self.send(ToBrain::Watch(watch));
    }

    fn watch_position(&mut self) {
        self.watch(messages::Watch::Player(messages::PlayerWatch::Position { sub: POSITION }));
    }

    fn fresh_sub(&mut self) -> u32 {
        let sub = self.next_sub;
        self.next_sub = self.next_sub.wrapping_add(1).max(FIRST_PAGE_SUB);
        sub
    }

    fn fresh_req(&mut self) -> u32 {
        let req = self.next_req;
        self.next_req = self.next_req.wrapping_add(1).max(1);
        req
    }

    fn show_local_notice(&mut self, cx: &WindowCx, code: &str) {
        self.state.notice = Some(NoticeValue { n: 0, code: code.into(), args: Vec::new(), action: None });
        self.state.notice_id = Some(self.state.overlays.show_notice());
        self.dirty(&[shell::POPUPS]);
        cx.set_timer(NOTICE_END, NOTICE_DURATION);
    }

    fn open_dialog(&mut self, dialog: DialogState) {
        // It closes an open menu and takes the place of another dialog.
        let id = self.state.overlays.open_dialog(());
        self.free_menu();
        if std::mem::take(&mut self.dialog_trap) {
            self.ui.pop_focus_trap(&mut areas(&mut self.hosts));
        }
        self.focus_name_box =
            matches!(dialog, DialogState::CreatePlaylist { .. } | DialogState::RenamePlaylist { .. });
        self.state.dialog = Some((id, dialog));
        self.ui.push_focus_trap(&mut areas(&mut self.hosts), shell::POPUPS);
        self.dialog_trap = true;
        self.watch_playlist_copy();
        self.dirty(&[shell::POPUPS]);
    }

    /// Keeps the keyboard in the menu just opened.
    fn trap_menu(&mut self) {
        self.free_menu();
        self.ui.push_focus_trap(&mut areas(&mut self.hosts), shell::POPUPS);
        self.menu_trap = true;
        self.dirty(&[shell::POPUPS]);
    }

    /// After a menu has closed, or was replaced: the keyboard goes back to where it was.
    fn free_menu(&mut self) {
        if std::mem::take(&mut self.menu_trap) {
            self.ui.pop_focus_trap(&mut areas(&mut self.hosts));
        }
    }

    /// Escape on a dialog: like its button that changes nothing.
    fn dismiss_dialog(&mut self, cx: &mut WindowCx) {
        match self.state.dialog {
            Some((_, DialogState::PlaylistCopy { .. })) => self.run(cx, Act::CopyDismissAndClose),
            _ => self.run(cx, Act::DismissDialog),
        }
    }

    fn close_dialog(&mut self) {
        if let Some((id, _)) = self.state.dialog.take() {
            self.state.overlays.close_dialog(id);
            self.focus_name_box = false;
            if std::mem::take(&mut self.dialog_trap) {
                self.ui.pop_focus_trap(&mut areas(&mut self.hosts));
            }
            self.watch_playlist_copy();
            self.dirty(&[shell::POPUPS]);
        }
    }

    fn finish_all_songs(&mut self, cx: &mut WindowCx, op: AllSongsOp, tracks: Vec<Track>) {
        match op {
            AllSongsOp::PlayNext => self.run(cx, Act::PlayNext(tracks)),
            AllSongsOp::AddToQueue => self.run(cx, Act::AddToQueue(tracks)),
            AllSongsOp::AddToPlaylist => self.run(cx, Act::OpenAddToPlaylist(tracks)),
            AllSongsOp::Download => self.run(cx, Act::DownloadTracks(tracks)),
            AllSongsOp::RemoveDownloads => {
                self.run(cx, Act::DownloadRemove(tracks.into_iter().map(|t| t.id).collect()));
            }
            AllSongsOp::Like => {
                for song in tracks {
                    if !self.state.marks.is_liked(&song.id) {
                        self.run(cx, Act::ToggleLike(Box::new(song)));
                    }
                }
            }
            AllSongsOp::RemoveDownloadsConfirm => {
                let ids: Vec<String> = tracks
                    .into_iter()
                    .filter(|t| self.state.marks.download_mark(&t.id).is_some())
                    .map(|t| t.id)
                    .collect();
                self.run(cx, Act::ConfirmRemoveDownloads(ids));
            }
        }
    }

    fn on_slid(&mut self, cx: &mut WindowCx, slid: yd_ui::interact::Slid) {
        if slid.key == Some(Key::from(BLUR_RADIUS_SLIDER)) {
            let value = blur_from_fraction(slid.value);
            if slid.finished {
                self.state.settings_ui.blur_drag = None;
                self.run(cx, Act::SetSettingFloat { key: "blurRadius".into(), value });
            } else {
                self.state.settings_ui.blur_drag = Some(value);
                self.dirty(&[shell::PAGE]);
            }
        }
    }

    fn on_typed(&mut self, cx: &mut WindowCx, typed: yd_ui::interact::Typed) {
        if typed.key == Some(Key::from(PROXY_HOST_BOX)) {
            self.state.settings_ui.network.typed.host = typed.text.to_string();
            self.state.settings_ui.network.just_saved = false;
            self.dirty(&[shell::PAGE]);
            return;
        }
        if typed.key == Some(Key::from(PROXY_PORT_BOX)) {
            let digits: String = typed.text.chars().filter(char::is_ascii_digit).take(5).collect();
            let changed = digits != typed.text.as_ref();
            self.state.settings_ui.network.typed.port = digits;
            self.state.settings_ui.network.just_saved = false;
            if changed {
                self.state.settings_ui.network.revision += 1;
            }
            self.dirty(&[shell::PAGE]);
            return;
        }
        if typed.key == Some(Key::from(PROXY_USER_BOX)) {
            self.state.settings_ui.network.typed.username = typed.text.to_string();
            self.state.settings_ui.network.just_saved = false;
            self.dirty(&[shell::PAGE]);
            return;
        }
        if typed.key == Some(Key::from(PROXY_PASS_BOX)) {
            self.state.settings_ui.network.password_input = typed.text.to_string();
            self.state.settings_ui.network.password_edited = true;
            self.state.settings_ui.network.just_saved = false;
            self.dirty(&[shell::PAGE]);
            return;
        }
        if typed.key == Some(Key::from(DNS_CUSTOM_URL_BOX)) {
            self.state.settings_ui.network.typed.custom_url = typed.text.to_string();
            self.state.settings_ui.network.just_saved = false;
            self.dirty(&[shell::PAGE]);
            return;
        }
        if typed.key == Some(Key::from(LASTFM_KEY_BOX)) {
            self.state.settings_ui.scrobble.lastfm_key = typed.text.to_string();
            self.state.settings_ui.scrobble.lastfm_waiting = false;
            self.state.settings_ui.scrobble.lastfm_note = None;
            self.dirty(&[shell::PAGE]);
            return;
        }
        if typed.key == Some(Key::from(LASTFM_SECRET_BOX)) {
            self.state.settings_ui.scrobble.lastfm_secret = typed.text.to_string();
            self.state.settings_ui.scrobble.lastfm_waiting = false;
            self.state.settings_ui.scrobble.lastfm_note = None;
            self.dirty(&[shell::PAGE]);
            return;
        }
        if typed.key == Some(Key::from(LISTENBRAINZ_TOKEN_BOX)) {
            self.state.settings_ui.scrobble.listenbrainz_token = typed.text.to_string();
            self.state.settings_ui.scrobble.listenbrainz_note = None;
            self.dirty(&[shell::PAGE]);
            return;
        }
        if typed.key == Some(Key::from(SPONSORBLOCK_URL_BOX)) {
            let text = typed.text.to_string();
            self.state.settings_ui.sponsorblock_url = Some(text.clone());
            if let Some(usable) = normalize_sponsorblock_url(&text) {
                let value = if usable == DEFAULT_SPONSORBLOCK_URL {
                    Value::Null
                } else {
                    Value::String(usable.clone())
                };
                self.state.settings_values.insert("sponsorBlockApiUrl".into(), Value::String(usable));
                self.command(Command::Set { key: "sponsorBlockApiUrl".into(), value });
            }
            self.dirty(&[shell::PAGE]);
            return;
        }
        if typed.key == Some(Key::from(NEWS_SEARCH_BOX)) {
            let text = typed.text.to_string();
            if text != self.state.news_query {
                self.state.news_query = text;
                self.dirty(&[shell::PAGE]);
            }
            return;
        }
        if typed.key == Some(Key::from(SEARCH_BOX)) {
            let text = typed.text.to_string();
            let changed = text != self.state.search_input;
            self.state.search_input = text.clone();
            if changed {
                self.command(Command::Page(PageCommand::SearchInput { text: text.clone() }));
                self.dirty(&[shell::PAGE]);
            }
            if typed.submitted {
                self.ui.clear_focus();
                self.command(Command::Page(PageCommand::SearchSubmit { text: Some(text) }));
                self.dirty(&[shell::PAGE]);
            }
            return;
        }
        if typed.key == Some(Key::from(DIALOG_COOKIE_INPUT)) {
            if let Some((_, DialogState::PasteCookie { cookie, .. })) = &mut self.state.dialog {
                *cookie = typed.text.to_string();
                self.dirty(&[shell::POPUPS]);
            }
            if typed.submitted {
                self.run(cx, Act::SubmitPasteCookie);
            }
            return;
        }
        if typed.key == Some(Key::from(DIALOG_TAG_INPUT)) {
            if let Some((_, DialogState::ManageTags { name, .. })) = &mut self.state.dialog {
                *name = typed.text.to_string();
                self.dirty(&[shell::POPUPS]);
            }
            if typed.submitted {
                self.run(cx, Act::TagSave);
            }
            return;
        }
        if typed.key == Some(Key::from(DIALOG_NAME_INPUT)) {
            if let Some(
                (_, DialogState::CreatePlaylist { name, .. }) | (_, DialogState::RenamePlaylist { name, .. }),
            ) = &mut self.state.dialog
            {
                *name = typed.text.to_string();
                self.dirty(&[shell::POPUPS]);
            }
            if typed.submitted {
                self.run(cx, Act::ConfirmNameDialog);
            }
        }
    }

    fn start_watching(&mut self) {
        use messages::{PlayerWatch, Watch};
        self.watch(Watch::Settings { sub: SETTINGS });
        self.watch(Watch::Theme { sub: THEME });
        self.watch(Watch::Notices { sub: NOTICES });
        self.watch(Watch::Player(PlayerWatch::Player { sub: PLAYER }));
        self.watch_position();
        self.watch(Watch::Player(PlayerWatch::Queue { sub: QUEUE }));
        self.watch(Watch::Library(library::Watch::SpeedDial { sub: PINS }));
        self.watch(Watch::Library(library::Watch::SongMarks { sub: SONG_MARKS }));
        self.watch(Watch::Library(library::Watch::EditablePlaylists { sub: EDITABLE_PLAYLISTS }));
        self.watch(Watch::Library(library::Watch::Tags { sub: TAGS }));
        self.watch(Watch::Services(services::Watch::Accounts { sub: ACCOUNTS }));
        self.watch(Watch::Services(services::Watch::SignIn { sub: SIGNIN }));
        self.watch(Watch::Services(services::Watch::Sync { sub: SYNC }));
        self.watch(Watch::Services(services::Watch::Spotify { sub: SPOTIFY }));
        self.watch(Watch::Services(services::Watch::Update { sub: UPDATE }));
        self.watch(Watch::Page(messages::PageWatch::News { sub: NEWS }));
    }

    fn maybe_load_translator_languages(&mut self) {
        if self.state.page == Page::Settings
            && self.state.settings_page == SettingsPage::Lyrics
            && !self.state.settings_ui.translator_languages_asked
        {
            self.state.settings_ui.translator_languages_asked = true;
            let req = self.fresh_req();
            self.pending_translator_languages = Some(req);
            self.send(ToBrain::Ask(Ask::Services(services::Ask::TranslatorLanguages { req })));
        }
    }

    fn maybe_load_spotify_playlists(&mut self) {
        let on_playlists =
            self.state.page == Page::Library && self.state.library_prefs.tab == LibraryTab::Playlists;
        let in_dialog = matches!(self.state.dialog, Some((_, DialogState::SpotifyPlaylists)));
        let signed_in = self.state.spotify.as_ref().is_some_and(|s| s.state == "signed_in");
        if (on_playlists || in_dialog)
            && signed_in
            && matches!(self.state.spotify_lists, SpotifyListsState::Idle)
        {
            let req = self.fresh_req();
            self.pending_spotify_lists = Some(req);
            self.state.spotify_lists = SpotifyListsState::Loading;
            self.send(ToBrain::Ask(Ask::Services(services::Ask::SpotifyPlaylists { req })));
            self.dirty(&[shell::PAGE, shell::POPUPS]);
        }
    }

    /// For checks: searches, and plays the songs found (`SEARCH` above).
    fn search_and_play(&mut self, query: String) {
        self.play = Some(query.clone());
        self.watch(messages::Watch::Page(messages::PageWatch::Search { sub: SEARCH }));
        self.command(Command::Page(PageCommand::SearchSubmit { text: Some(query) }));
    }

    /// For checks: the middle of the button or row called `name`, as a screen reader knows it.
    fn centre_of(&self, name: &str) -> Option<Point> {
        centre_of_in(&self.hosts, name)
    }

    fn click(&mut self, cx: &mut WindowCx, at: Point) {
        self.input(cx, Input::Down { button: Button::Left, at, double: false });
        self.input(cx, Input::Up { button: Button::Left, at });
    }

    fn dirty(&mut self, areas: &[usize]) {
        for &area in areas {
            self.hosts[area].invalidate();
            self.changed[area] = true;
        }
    }

    /// Asks for the changed areas to be drawn again.
    fn redraw_changed(&mut self, cx: &WindowCx) {
        let changed = std::mem::take(&mut self.changed);
        if changed == [true; shell::AREAS] {
            return cx.invalidate(); // new colours: the ground behind the areas is new too
        }
        if self.state.full_screen_covered() {
            if changed[shell::FULL_PLAYER] {
                return cx.invalidate();
            }
            let rects = shell::rects(self.window, self.state.queue_open, self.ui.right_to_left);
            for area in [shell::BUTTONS, shell::POPUPS] {
                if changed[area] && rects[area].width > 0.0 {
                    cx.invalidate_rect(rects[area]);
                }
            }
            return;
        }
        let rects = shell::rects(self.window, self.state.queue_open, self.ui.right_to_left);
        for (area, (rect, is_changed)) in rects.into_iter().zip(changed).enumerate() {
            if area != shell::FULL_PLAYER && is_changed && rect.width > 0.0 {
                cx.invalidate_rect(rect);
            }
        }
    }

    /// Desired watch message for the active page, with `sub` set to `sub`.
    fn page_watch_for(&self, page: &Page, sub: u32) -> Option<messages::Watch> {
        let prefs = &self.state.library_prefs;
        match page {
            Page::Library => match prefs.tab {
                LibraryTab::Songs => Some(messages::Watch::Library(library::Watch::LibrarySongs {
                    sub,
                    filter: prefs.song_filter.as_str().into(),
                    sort: prefs.song_sort.clone(),
                    descending: prefs.song_desc,
                })),
                LibraryTab::Albums => Some(messages::Watch::Library(library::Watch::LibraryAlbums {
                    sub,
                    filter: prefs.album_filter.as_str().into(),
                    sort: prefs.album_sort.clone(),
                    descending: prefs.album_desc,
                })),
                LibraryTab::Artists => Some(messages::Watch::Library(library::Watch::LibraryArtists {
                    sub,
                    filter: prefs.artist_filter.as_str().into(),
                    sort: prefs.artist_sort.clone(),
                    descending: prefs.artist_desc,
                })),
                LibraryTab::Downloaded => Some(messages::Watch::Library(library::Watch::AutoPlaylist {
                    sub,
                    kind: AutoPlaylistKind::Downloaded.as_str().into(),
                    period: prefs.top_period.as_str().into(),
                    sort: prefs.download_sort.clone(),
                    descending: prefs.download_desc,
                })),
                LibraryTab::Playlists => {
                    let tags = if prefs.playlist_source == PlaylistSource::Spotify {
                        Vec::new()
                    } else {
                        self.state
                            .chosen_tags
                            .iter()
                            .filter(|id| self.state.tags.tags.iter().any(|t| &t.id == *id))
                            .cloned()
                            .collect()
                    };
                    Some(messages::Watch::Library(library::Watch::LibraryPlaylists {
                        sub,
                        sort: prefs.playlist_sort.clone(),
                        descending: prefs.playlist_desc,
                        tags,
                    }))
                }
            },
            Page::LibraryAlbum { id, .. } => {
                Some(messages::Watch::Library(library::Watch::LibraryAlbum { sub, id: id.clone() }))
            }
            Page::LibraryArtist { id, .. } => {
                Some(messages::Watch::Library(library::Watch::LibraryArtist { sub, id: id.clone() }))
            }
            Page::AutoPlaylist(kind) => Some(messages::Watch::Library(library::Watch::AutoPlaylist {
                sub,
                kind: kind.as_str().into(),
                period: prefs.top_period.as_str().into(),
                sort: prefs.download_sort.clone(),
                descending: prefs.download_desc,
            })),
            Page::DownloadedSongs => Some(messages::Watch::Library(library::Watch::AutoPlaylist {
                sub,
                kind: AutoPlaylistKind::Downloaded.as_str().into(),
                period: prefs.top_period.as_str().into(),
                sort: prefs.download_sort.clone(),
                descending: prefs.download_desc,
            })),
            Page::History => Some(messages::Watch::Library(library::Watch::History { sub })),
            Page::Stats => Some(messages::Watch::Library(library::Watch::Stats {
                sub,
                option: self.state.stats_ui.option.as_str().into(),
                index: self.state.stats_ui.index,
            })),
            Page::YearInMusic => {
                let (now_y, _, _) = yd_win::locale::local_today();
                let index = (i32::from(now_y) - self.state.stats_ui.selected_year).max(0) as u32;
                Some(messages::Watch::Library(library::Watch::Stats { sub, option: "YEARS".into(), index }))
            }
            Page::NewsArticle { id, .. } => {
                Some(messages::Watch::Page(messages::PageWatch::NewsArticle { sub, id: id.clone() }))
            }
            Page::Home => Some(messages::Watch::Page(messages::PageWatch::Home { sub })),
            Page::Search => Some(messages::Watch::Page(messages::PageWatch::Search { sub })),
            Page::Album { id, .. } => {
                Some(messages::Watch::Page(messages::PageWatch::Album { sub, id: id.clone() }))
            }
            Page::Artist { id, .. } => {
                Some(messages::Watch::Page(messages::PageWatch::Artist { sub, id: id.clone() }))
            }
            Page::ArtistItems { id, params, .. } => {
                Some(messages::Watch::Page(messages::PageWatch::ArtistItems {
                    sub,
                    id: id.clone(),
                    params: params.clone(),
                }))
            }
            Page::OnlinePlaylist { id, .. } => {
                Some(messages::Watch::Page(messages::PageWatch::OnlinePlaylist { sub, id: id.clone() }))
            }
            Page::SpotifyPlaylist { id, .. } => {
                Some(messages::Watch::Page(messages::PageWatch::SpotifyPlaylist { sub, id: id.clone() }))
            }
            Page::Playlist { id, .. } => {
                Some(messages::Watch::Library(library::Watch::Playlist { sub, id: id.clone() }))
            }
            Page::Explore => Some(messages::Watch::Page(messages::PageWatch::Explore { sub })),
            Page::NewReleases => Some(messages::Watch::Page(messages::PageWatch::NewReleases { sub })),
            Page::Charts => Some(messages::Watch::Page(messages::PageWatch::Charts { sub })),
            Page::Browse { id, params, title } => Some(messages::Watch::Page(messages::PageWatch::Browse {
                sub,
                id: id.clone(),
                params: params.clone(),
                title: title.clone(),
            })),
            Page::Settings if self.state.settings_page == SettingsPage::Content => {
                Some(messages::Watch::Library(library::Watch::BlockedArtists { sub }))
            }
            Page::Settings if self.state.settings_page == SettingsPage::Storage => {
                Some(messages::Watch::Services(services::Watch::Storage { sub }))
            }
            Page::Settings if self.state.settings_page == SettingsPage::Integrations => {
                Some(messages::Watch::Services(services::Watch::Scrobble { sub }))
            }
            _ => None,
        }
    }

    /// Pages are watched only while visible; every new open or filter/sort change gets a fresh `sub`
    /// (Gate A #1). Song-list watches register for single-pass off-thread decoding (Gate A #2).
    fn watch_page(&mut self) {
        let wanted = self
            .visible
            .then(|| self.page_watch_for(&self.state.page, 0).map(|w| (self.state.page.clone(), w)))
            .flatten();
        let same = |a: Option<&(Page, messages::Watch)>, b: Option<&(Page, messages::Watch)>| match (a, b) {
            (Some((page, watch)), Some((other, wanted))) => page.is_same(other) && watch == wanted,
            (None, None) => true,
            _ => false,
        };
        let watched = self.page_sub.as_ref().map(|(_, page, watch)| (page.clone(), watch.clone()));
        if same(watched.as_ref(), wanted.as_ref()) {
            return;
        }
        // Back from minimised to the page that was there: it stays until the brain has said it again.
        let known = wanted.is_some() && same(self.page_known.as_ref(), wanted.as_ref());
        if let Some((old_sub, _, _)) = self.page_sub.take() {
            self.forget_sub(old_sub);
            self.send(ToBrain::Unwatch(messages::Unwatch { unwatch: old_sub }));
        }
        let Some((page, norm)) = wanted else {
            self.watch_downloads();
            return;
        };
        match &page {
            _ if known => {}
            Page::Library => match self.state.library_prefs.tab {
                LibraryTab::Songs => self.state.library_songs_loaded = false,
                LibraryTab::Albums => self.state.library_albums = None,
                LibraryTab::Artists => self.state.library_artists = None,
                LibraryTab::Downloaded => self.state.auto_songs = None,
                LibraryTab::Playlists => self.state.library_playlists = None,
            },
            Page::LibraryAlbum { .. } | Page::LibraryArtist { .. } => self.state.collection_songs = None,
            Page::AutoPlaylist(_) | Page::DownloadedSongs => self.state.auto_songs = None,
            Page::History => self.state.history = None,
            Page::Stats | Page::YearInMusic => self.state.stats = None,
            Page::NewsArticle { .. } => self.state.news_article = None,
            Page::Album { .. } => self.state.album = None,
            Page::Artist { .. } => {
                self.state.artist = None;
                self.state.artist_desc_expanded = false;
            }
            Page::ArtistItems { .. } => self.state.artist_items = None,
            Page::OnlinePlaylist { .. } => self.state.online_playlist = None,
            Page::SpotifyPlaylist { .. } => self.state.spotify_playlist = None,
            Page::Playlist { .. } => self.state.local_playlist = None,
            Page::NewReleases => self.state.release_tab = ReleaseTab::All,
            Page::Browse { .. } => self.state.browse = None,
            Page::Settings if self.state.settings_page == SettingsPage::Content => {
                self.state.blocked_artists = None;
            }
            Page::Settings if self.state.settings_page == SettingsPage::Storage => {
                self.state.storage = None;
            }
            Page::Settings if self.state.settings_page == SettingsPage::Integrations => {
                self.state.scrobble = None;
            }
            _ => {}
        }
        let sub = self.fresh_sub();
        let Some(watch) = self.page_watch_for(&page, sub) else { return };
        if matches!(
            watch,
            messages::Watch::Library(
                library::Watch::LibrarySongs { .. }
                    | library::Watch::AutoPlaylist { .. }
                    | library::Watch::LibraryAlbum { .. }
                    | library::Watch::LibraryArtist { .. }
            )
        ) {
            self.decode_songs(sub);
        }
        self.page_known = Some((page.clone(), norm.clone()));
        self.page_sub = Some((sub, page, norm));
        self.page_more_asked = false;
        self.watch(watch);
        self.watch_downloads();
        self.watch_playlist_copy();
        self.maybe_load_spotify_playlists();
    }

    fn watch_playlist_copy(&mut self) {
        let need = self.visible && matches!(self.state.dialog, Some((_, DialogState::PlaylistCopy { .. })));
        if need && self.playlist_copy_sub.is_none() {
            let sub = self.fresh_sub();
            self.playlist_copy_sub = Some(sub);
            self.watch(messages::Watch::Services(services::Watch::PlaylistCopy { sub }));
        } else if !need && let Some(old_sub) = self.playlist_copy_sub.take() {
            self.send(ToBrain::Unwatch(messages::Unwatch { unwatch: old_sub }));
        }
    }

    fn watch_downloads(&mut self) {
        let need = self.visible
            && (matches!(
                self.state.page,
                Page::AutoPlaylist(AutoPlaylistKind::Downloaded) | Page::DownloadedSongs
            ) || (self.state.page == Page::Library
                && self.state.library_prefs.tab == LibraryTab::Downloaded));
        if need && self.downloads_sub.is_none() {
            let sub = self.fresh_sub();
            self.downloads_sub = Some(sub);
            self.watch(messages::Watch::Library(library::Watch::Downloads { sub }));
        } else if !need && let Some(old_sub) = self.downloads_sub.take() {
            self.send(ToBrain::Unwatch(messages::Unwatch { unwatch: old_sub }));
        }
    }

    fn watch_lyrics(&mut self) {
        let wanted =
            (self.visible && self.state.full_player_open).then(|| self.state.track().cloned()).flatten();
        if self.lyrics_sub.as_ref().map(|(_, id)| id.as_str())
            == wanted.as_ref().map(|track| track.id.as_str())
        {
            return;
        }
        if let Some((old_sub, _)) = self.lyrics_sub.take() {
            self.send(ToBrain::Unwatch(messages::Unwatch { unwatch: old_sub }));
        }
        let Some(song) = wanted else {
            return;
        };
        if self.state.lyrics.as_ref().map(|l| l.id.as_str()) != Some(song.id.as_str()) {
            self.state.lyrics = None;
            self.state.lyrics_following = true;
            self.lyrics_placed = false;
        }
        let sub = self.fresh_sub();
        self.lyrics_sub = Some((sub, song.id.clone()));
        self.watch(messages::Watch::Services(services::Watch::Lyrics { sub, song: Box::new(song) }));
    }

    fn open_setup(&mut self) {
        if self.state.setup_open {
            return;
        }
        self.state.setup_open = true;
        self.state.setup_step = 0;
        self.ui.push_focus_trap(&mut areas(&mut self.hosts), shell::FULL_PLAYER);
        self.dirty(&[shell::FULL_PLAYER, shell::BUTTONS, shell::POPUPS]);
    }

    fn close_setup(&mut self) {
        if !self.state.setup_open {
            return;
        }
        self.state.setup_open = false;
        self.ui.pop_focus_trap(&mut areas(&mut self.hosts));
        self.dirty_all();
    }

    fn open_full_player(&mut self) {
        if self.state.full_player_open {
            return;
        }
        self.state.full_player_open = true;
        self.state.lyrics_following = true;
        self.scroll_queue_to_current = true;
        self.scroll_lyrics_to_current = true;
        self.lyrics_placed = false;
        self.ui.push_focus_trap(&mut areas(&mut self.hosts), shell::FULL_PLAYER);
        self.watch_lyrics();
        self.dirty(&[shell::FULL_PLAYER, shell::BUTTONS, shell::POPUPS]);
    }

    fn close_full_player(&mut self, cx: &WindowCx) {
        if !self.state.full_player_open {
            return;
        }
        cx.kill_timer(LYRICS_FOLLOW);
        self.state.full_player_open = false;
        self.ui.pop_focus_trap(&mut areas(&mut self.hosts));
        self.watch_lyrics();
        self.dirty_all();
    }

    fn dirty_all(&mut self) {
        self.dirty(&[
            shell::SIDEBAR,
            shell::PAGE,
            shell::QUEUE,
            shell::PLAYER_BAR,
            shell::FULL_PLAYER,
            shell::BUTTONS,
            shell::POPUPS,
        ]);
    }

    /// Scroll offset of the page's list.
    fn scrolled(&self) -> f32 {
        let host = &self.hosts[shell::PAGE];
        host.find(shell::list_key(&self.state.page))
            .and_then(|id| host.placed()?.find(id)?.scroll)
            .map_or(0.0, |scroll| scroll.offset)
    }

    fn open(&mut self, page: Page) {
        if page.is_same(&self.state.page) {
            return;
        }
        let offset = self.scrolled();
        let old = std::mem::replace(&mut self.state.page, page);
        self.back.push((old, offset));
        if self.back.len() >= MOST_PAGES {
            self.back.remove(0);
        }
        self.scroll_back = Some(0.0);
        self.page_changed();
    }

    fn go_back(&mut self) {
        let Some((page, offset)) = self.back.pop() else { return };
        self.state.page = page;
        self.scroll_back = Some(offset);
        self.page_changed();
    }

    fn page_changed(&mut self) {
        // Asked for by buttons of the page before: their answers must not open anything over this one.
        self.pending_all_songs.retain(|_, op| *op != AllSongsOp::RemoveDownloadsConfirm);
        self.pending_edit_playlist = None;
        if self.state.page != Page::Settings {
            self.state.settings_ui.network.wipe_password();
            self.state.settings_ui.scrobble.wipe_secrets();
        }
        self.state.deep = self.back.len();
        if self.state.page == Page::Search
            && !self.state.search.as_ref().is_some_and(|p| p.value.as_ref().is_some_and(|v| v.show_results))
        {
            self.focus_search_box = true;
        }
        if self.state.page == Page::News
            && let Some(feed) = &self.state.news
        {
            if feed.failed {
                self.command(Command::Page(PageCommand::PageRetry { page: "news".into() }));
            } else if feed.value.as_ref().is_some_and(|v| v.unread) {
                self.command(Command::Page(PageCommand::NewsRead));
            }
        }
        self.maybe_load_translator_languages();
        self.watch_page();
        self.dirty(&[shell::SIDEBAR, shell::PAGE]);
    }

    fn run(&mut self, cx: &mut WindowCx, act: Act) {
        match act {
            Act::Go(page) => self.open(page),
            Act::Back => self.go_back(),
            Act::Minimise => cx.minimise(),
            Act::Maximise => cx.toggle_maximise(),
            Act::Close => cx.close(),
            Act::PlayPause => self.player(PlayerCommand::PlayPause),
            Act::Next => self.player(PlayerCommand::Next),
            Act::Previous => self.player(PlayerCommand::Previous),
            Act::Shuffle => self.player(PlayerCommand::Shuffle),
            Act::Repeat => self.player(PlayerCommand::Repeat),
            Act::Mute => self.player(PlayerCommand::Mute),
            Act::Like => {
                if let Some(song) = self.state.track().cloned() {
                    self.command(Command::Library(library::Command::Like { song: Box::new(song) }));
                }
            }
            Act::Queue => {
                self.state.queue_open = !self.state.queue_open;
                if self.state.queue_open {
                    self.scroll_queue_to_current = true;
                }
                self.dirty(&[shell::PAGE, shell::QUEUE, shell::PLAYER_BAR]);
            }
            Act::QueueClose => {
                if self.state.queue_open {
                    self.state.queue_open = false;
                    self.dirty(&[shell::PAGE, shell::QUEUE, shell::PLAYER_BAR]);
                }
            }
            Act::OpenSpeedMenu => {
                let speed = self.state.player.as_ref().map_or(1.0, |p| p.speed);
                let entries = speed_menu_entries(speed, &self.state.texts);
                let anchor = self
                    .bar_rect("speed")
                    .unwrap_or_else(|| Rect::new(self.pointer.x, self.pointer.y, 0.0, 0.0));
                let id = self.state.overlays.open_menu(anchor, Side::Above { gap: 4.0 }, entries);
                self.open_player_menu = Some((id, PlayerMenuKind::Speed));
                self.trap_menu();
            }
            Act::OpenSleepMenu => {
                let sleep = self.state.player.as_ref().map(|p| &p.sleep);
                let entries = sleep_menu_entries(sleep, &self.state.texts);
                let anchor = self
                    .bar_rect("sleep")
                    .unwrap_or_else(|| Rect::new(self.pointer.x, self.pointer.y, 0.0, 0.0));
                let id = self.state.overlays.open_menu(anchor, Side::Above { gap: 4.0 }, entries);
                self.open_player_menu = Some((id, PlayerMenuKind::Sleep));
                self.trap_menu();
            }
            Act::SetSpeed(speed) => self.player(PlayerCommand::Speed { speed }),
            Act::SleepIn(minutes) => self.player(PlayerCommand::SleepIn { minutes }),
            Act::SleepAtSongEnd => self.player(PlayerCommand::SleepAtSongEnd),
            Act::SleepOff => self.player(PlayerCommand::SleepOff),
            Act::LyricsSeek(ms) => {
                cx.kill_timer(LYRICS_FOLLOW);
                self.state.lyrics_following = true;
                self.scroll_lyrics_to_current = true;
                self.seek_to(ms);
                self.dirty(&[shell::FULL_PLAYER]);
            }
            Act::LyricsFollow => {
                cx.kill_timer(LYRICS_FOLLOW);
                self.state.lyrics_following = true;
                self.scroll_lyrics_to_current = true;
                self.dirty(&[shell::FULL_PLAYER]);
            }
            Act::LyricsToggleTranslate(on) => {
                self.command(Command::Services(services::Command::Translate { on }));
            }
            Act::LyricsSearchAgain => {
                if let Some(song) = self.state.track().cloned() {
                    self.command(Command::Services(services::Command::LyricsSearchAgain {
                        song: Box::new(song),
                    }));
                }
            }
            Act::OpenFullPlayer => self.open_full_player(),
            Act::CloseFullPlayer => self.close_full_player(cx),
            Act::SelectPlayerPane(pane) => {
                if self.state.player_pane != pane {
                    self.state.player_pane = pane;
                    match pane {
                        PlayerPane::Lyrics => self.scroll_lyrics_to_current = self.state.lyrics_following,
                        PlayerPane::Queue => self.scroll_queue_to_current = true,
                    }
                    self.dirty(&[shell::FULL_PLAYER]);
                }
            }
            Act::OpenFullPage(page) => {
                self.close_full_player(cx);
                self.open(page);
            }
            Act::PlayRow(index) => {
                let tracks = self.state.songs.to_vec();
                let index = i32::try_from(index).unwrap_or(0);
                self.player(PlayerCommand::Play { tracks, index });
            }
            Act::PlayTracks { tracks, index } => {
                if !tracks.is_empty() {
                    let tracks = Rc::unwrap_or_clone(tracks.0);
                    let index = i32::try_from(index).unwrap_or(0);
                    self.player(PlayerCommand::Play { tracks, index });
                }
            }
            Act::ShufflePlayTracks(tracks) => {
                let mut tracks = Rc::unwrap_or_clone(tracks.0);
                if !tracks.is_empty() {
                    let mut seed =
                        SystemTime::now().duration_since(UNIX_EPOCH).map_or(1u64, |d| d.as_nanos() as u64);
                    for i in (1..tracks.len()).rev() {
                        seed = seed.wrapping_mul(6364136223846793005).wrapping_add(1);
                        let j = (seed as usize) % (i + 1);
                        tracks.swap(i, j);
                    }
                    self.player(PlayerCommand::Play { tracks, index: -1 });
                }
            }
            Act::PlayNext(tracks) => {
                if !tracks.is_empty() {
                    self.player(PlayerCommand::PlayNext { tracks });
                    self.show_local_notice(cx, "desktop_playing_next");
                }
            }
            Act::AddToQueue(tracks) => {
                if !tracks.is_empty() {
                    self.player(PlayerCommand::AddToQueue { tracks });
                    self.show_local_notice(cx, "desktop_added_to_queue");
                }
            }
            Act::ToggleLike(song) => {
                self.command(Command::Library(library::Command::Like { song }));
            }
            Act::ToggleDislike(song) => {
                self.command(Command::Library(library::Command::Dislike { song }));
            }
            Act::DownloadTracks(songs) => {
                if !songs.is_empty() {
                    self.command(Command::Library(library::Command::Download { songs }));
                }
            }
            Act::DownloadPause(ids) => {
                if !ids.is_empty() {
                    self.command(Command::Library(library::Command::DownloadPause { ids }));
                }
            }
            Act::DownloadResume(ids) => {
                if !ids.is_empty() {
                    self.command(Command::Library(library::Command::DownloadResume { ids }));
                }
            }
            Act::DownloadRemove(ids) => {
                self.close_dialog();
                if !ids.is_empty() {
                    self.command(Command::Library(library::Command::DownloadRemove { ids }));
                }
            }
            Act::DownloadPauseAll => {
                self.command(Command::Library(library::Command::DownloadPauseAll));
            }
            Act::DownloadResumeAll => {
                self.command(Command::Library(library::Command::DownloadResumeAll));
            }
            Act::ConfirmClearHistory => {
                let text = self.state.texts.get(Text::ClearListenHistoryConfirm).to_owned();
                let confirm = self.state.texts.get(Text::ClearListenHistory).to_owned();
                self.open_dialog(DialogState::Confirm {
                    text,
                    confirm,
                    on_confirm: Box::new(Act::HistoryClear),
                });
            }
            Act::HistoryClear => {
                self.close_dialog();
                self.command(Command::Library(library::Command::HistoryClear));
            }
            Act::HistoryRemove(event) => {
                self.command(Command::Library(library::Command::HistoryRemove { event }));
            }
            Act::StatsOption(option) => {
                self.state.stats_ui.option = option;
                self.state.stats_ui.index = 0;
                self.watch_page();
                self.dirty(&[shell::PAGE]);
            }
            Act::StatsIndex(index) => {
                self.state.stats_ui.index = index;
                self.watch_page();
                self.dirty(&[shell::PAGE]);
            }
            Act::StatsToggleAll(kind) => {
                match kind {
                    StatsListKind::Songs => {
                        self.state.stats_ui.all_songs = !self.state.stats_ui.all_songs;
                    }
                    StatsListKind::Artists => {
                        self.state.stats_ui.all_artists = !self.state.stats_ui.all_artists;
                    }
                    StatsListKind::Albums => {
                        self.state.stats_ui.all_albums = !self.state.stats_ui.all_albums;
                    }
                }
                self.dirty(&[shell::PAGE]);
            }
            Act::YearSelect(year) => {
                self.state.stats_ui.selected_year = year;
                self.watch_page();
                self.dirty(&[shell::PAGE]);
            }
            Act::OpenLink(url) => {
                let _ = yd_win::shell::open_https(&url);
            }
            Act::ConfirmRemoveDownloads(ids) => {
                if !ids.is_empty() {
                    let count = ids.len();
                    let text = self.state.texts.format(Text::DesktopRemoveDownloadsConfirm, &[&count]);
                    let confirm = self.state.texts.get(Text::Delete).to_owned();
                    self.open_dialog(DialogState::Confirm {
                        text,
                        confirm,
                        on_confirm: Box::new(Act::DownloadRemove(ids)),
                    });
                }
            }
            Act::Pin { kind, id, song } => {
                self.command(Command::Library(library::Command::Pin { kind, id, song }));
            }
            Act::BlockArtist { id, name, blocked } => {
                self.command(Command::Library(library::Command::BlockArtist { id, name, blocked }));
            }
            Act::CopyLink(link) => {
                yd_win::clipboard::set_text(cx.handle(), &link);
                self.show_local_notice(cx, "link_copied");
            }
            Act::OpenMenu(target) => {
                let entries = menus::build_menu(&target, &self.state);
                if !entries.is_empty() {
                    let focused = self.ui.focused_rect(&mut areas(&mut self.hosts));
                    let (anchor, side) = menu_anchor(focused, self.pointer, self.last_input_keyboard, false);
                    self.state.overlays.open_menu(anchor, side, entries);
                    self.trap_menu();
                }
            }
            Act::OpenAddToPlaylist(tracks) => {
                if !tracks.is_empty() {
                    self.open_dialog(DialogState::AddToPlaylist { tracks });
                }
            }
            Act::SwitchToCreatePlaylist => {
                let tracks = match &self.state.dialog {
                    Some((_, DialogState::AddToPlaylist { tracks })) => tracks.clone(),
                    _ => Vec::new(),
                };
                self.close_dialog();
                self.open_dialog(DialogState::CreatePlaylist { tracks, name: String::new(), revision: 1 });
            }
            Act::AddToPlaylist { playlist_id, tracks } => {
                self.close_dialog();
                if !tracks.is_empty() {
                    self.command(Command::Library(library::Command::PlaylistAdd {
                        id: playlist_id,
                        songs: tracks,
                    }));
                }
            }
            Act::PlaylistRemove { id, key } => {
                self.command(Command::Library(library::Command::PlaylistRemove { id, key }));
            }
            Act::OpenRenamePlaylist { id, name } => {
                self.open_dialog(DialogState::RenamePlaylist { id, name, revision: 1 });
            }
            Act::ConfirmDeletePlaylist { id, name, editable } => {
                let text = self.state.texts.format(Text::DeletePlaylistConfirm, &[&name]);
                let confirm = self.state.texts.get(Text::Delete).to_owned();
                self.open_dialog(DialogState::Confirm {
                    text,
                    confirm,
                    on_confirm: Box::new(Act::PlaylistDeleteOrUnsave { id, editable }),
                });
            }
            Act::PlaylistDeleteOrUnsave { id, editable } => {
                self.close_dialog();
                if self.state.pinned.contains(&("playlist".into(), id.clone())) {
                    self.command(Command::Library(library::Command::Pin {
                        kind: "playlist".into(),
                        id: id.clone(),
                        song: None,
                    }));
                }
                let cmd = if editable {
                    library::Command::PlaylistDelete { id }
                } else {
                    library::Command::PlaylistUnsave { id }
                };
                self.command(Command::Library(cmd));
                self.go_back();
            }
            Act::ConfirmNameDialog => {
                let confirmed = match &self.state.dialog {
                    Some((_, DialogState::CreatePlaylist { tracks, name, .. }))
                        if !name.trim().is_empty() =>
                    {
                        Some(library::Command::PlaylistCreate {
                            name: name.trim().to_owned(),
                            songs: tracks.clone(),
                        })
                    }
                    Some((_, DialogState::RenamePlaylist { id, name, .. })) if !name.trim().is_empty() => {
                        Some(library::Command::PlaylistRename {
                            id: id.clone(),
                            name: name.trim().to_owned(),
                        })
                    }
                    _ => None,
                };
                if let Some(cmd) = confirmed {
                    self.close_dialog();
                    self.command(Command::Library(cmd));
                }
            }
            Act::DismissDialog => {
                // The only alert is a sign-in that failed; the brain keeps the failure until it is read.
                if matches!(self.state.dialog, Some((_, DialogState::Alert { .. }))) {
                    self.command(Command::Services(services::Command::SignInCancel));
                }
                self.close_dialog();
            }
            Act::AllSongs { page, op } => {
                let req = self.fresh_req();
                self.pending_all_songs.insert(req, op);
                self.send(ToBrain::Ask(Ask::AllSongs { req, page }));
            }
            Act::ScrollShelf { key, fraction } => {
                if self.ui.scroll_by(&mut areas(&mut self.hosts), Key::from(key), fraction, Instant::now()) {
                    self.dirty(&[shell::PAGE]);
                }
            }
            Act::PageRetry(page) => {
                self.page_more_asked = false;
                self.command(Command::Page(PageCommand::PageRetry { page }));
            }
            Act::PageSave(page) => {
                self.command(Command::Page(PageCommand::PageSave { page }));
            }
            Act::EditOnlinePlaylist(id) => {
                let req = self.fresh_req();
                self.pending_edit_playlist = Some(req);
                self.send(ToBrain::Ask(Ask::EditOnlinePlaylist { req, id }));
            }
            Act::PlaySource { source, index, shuffle } => {
                self.command(Command::Page(PageCommand::PlaySource { source, index, shuffle }));
            }
            Act::ToggleArtistDescription => {
                self.state.artist_desc_expanded = !self.state.artist_desc_expanded;
                self.dirty(&[shell::PAGE]);
            }
            Act::SelectReleaseTab(tab) => {
                self.state.release_tab = tab;
                self.dirty(&[shell::PAGE]);
            }
            Act::SelectSettingsPage(page) => {
                if self.state.settings_page != page {
                    if self.state.settings_page == SettingsPage::Network {
                        self.state.settings_ui.network.wipe_password();
                    }
                    if self.state.settings_page == SettingsPage::Integrations {
                        self.state.settings_ui.scrobble.wipe_secrets();
                    }
                    self.state.settings_page = page;
                    self.maybe_load_translator_languages();
                    self.watch_page();
                    self.dirty(&[shell::PAGE]);
                }
            }
            Act::SetSettingString { key, value } => {
                let mut one = std::collections::BTreeMap::new();
                one.insert(key.clone(), Value::String(value.clone()));
                self.state.library_prefs.apply_settings(&one);
                self.state.settings_values.insert(key.clone(), Value::String(value.clone()));
                self.command(Command::Set { key, value: Value::String(value) });
                self.watch_page();
                self.dirty(&[shell::PAGE, shell::FULL_PLAYER]);
            }
            Act::SetSettingBool { key, value } => {
                let mut one = std::collections::BTreeMap::new();
                one.insert(key.clone(), Value::Bool(value));
                self.state.library_prefs.apply_settings(&one);
                self.state.settings_values.insert(key.clone(), Value::Bool(value));
                self.command(Command::Set { key, value: Value::Bool(value) });
                self.watch_page();
                self.dirty(&[shell::PAGE, shell::FULL_PLAYER]);
            }
            Act::SetSettingFloat { key, value } => {
                self.state.settings_values.insert(key.clone(), json!(value));
                if key == "blurRadius" {
                    self.state.blur_radius = value;
                }
                self.command(Command::Set { key, value: json!(value) });
                self.dirty(&[shell::PAGE, shell::FULL_PLAYER]);
            }
            Act::SetSettingInt { key, value } => {
                self.state.settings_values.insert(key.clone(), json!(value));
                self.command(Command::Set { key, value: json!(value) });
                self.dirty(&[shell::PAGE]);
            }
            Act::SetSettingStrings { key, values } => {
                self.state.settings_values.insert(key.clone(), json!(values));
                self.command(Command::Set { key, value: json!(values) });
                self.dirty(&[shell::PAGE]);
            }
            Act::MoveLyricsProvider { id, delta } => {
                let raw = self.state.settings_values.get("lyricsProviderOrder").and_then(Value::as_str);
                let next = move_provider_order(raw, &id, delta);
                self.state.settings_values.insert("lyricsProviderOrder".into(), Value::String(next.clone()));
                self.command(Command::Set { key: "lyricsProviderOrder".into(), value: Value::String(next) });
                self.dirty(&[shell::PAGE]);
            }
            Act::ConfirmClearSearchHistory => {
                let text = self.state.texts.get(Text::ClearSearchHistoryConfirm).to_owned();
                let confirm = self.state.texts.get(Text::ClearSearchHistory).to_owned();
                self.open_dialog(DialogState::Confirm {
                    text,
                    confirm,
                    on_confirm: Box::new(Act::SearchForgetAll),
                });
            }
            Act::NetworkToggleProxy(on) => {
                self.state.settings_ui.network.typed.proxy_on = on;
                self.state.settings_ui.network.just_saved = false;
                self.dirty(&[shell::PAGE]);
            }
            Act::NetworkProxyType(kind) => {
                self.state.settings_ui.network.typed.proxy_type = kind;
                self.state.settings_ui.network.just_saved = false;
                self.dirty(&[shell::PAGE]);
            }
            Act::NetworkToggleDns(on) => {
                self.state.settings_ui.network.typed.dns_on = on;
                self.state.settings_ui.network.just_saved = false;
                self.dirty(&[shell::PAGE]);
            }
            Act::NetworkDnsProvider(provider) => {
                self.state.settings_ui.network.typed.provider = provider;
                self.state.settings_ui.network.just_saved = false;
                self.dirty(&[shell::PAGE]);
            }
            Act::NetworkApply => {
                let form = &mut self.state.settings_ui.network;
                let vals = form.typed.clone();
                let pw = form.take_password();
                form.saved = vals.clone();
                form.just_saved = true;

                let port_val = vals.port.parse::<i32>().ok().map(|p| json!(p)).unwrap_or(Value::Null);
                let host = vals.host.trim().to_owned();
                let username = vals.username.trim().to_owned();
                let custom_url = vals.custom_url.trim().to_owned();

                // All at once: the brain rebuilds its connection at every change of these.
                let mut values = std::collections::BTreeMap::from([
                    ("proxyEnabled".to_owned(), json!(vals.proxy_on)),
                    ("proxyType".to_owned(), json!(vals.proxy_type)),
                    ("proxyHost".to_owned(), json!(host)),
                    ("proxyPort".to_owned(), port_val),
                    ("proxyUsername".to_owned(), json!(username)),
                    ("enableDnsOverHttps".to_owned(), json!(vals.dns_on)),
                    ("dnsOverHttpsProvider".to_owned(), json!(vals.provider)),
                    ("customDnsUrl".to_owned(), json!(custom_url)),
                ]);
                if let Some(password) = pw {
                    values.insert("proxyPassword".into(), Value::String(password));
                }
                self.command(Command::SetAll { values });
                self.dirty(&[shell::PAGE]);
            }
            Act::ConfirmClearImageCache => {
                let text = self.state.texts.get(Text::ClearImageCacheDialog).to_owned();
                let confirm = self.state.texts.get(Text::ClearImageCache).to_owned();
                self.open_dialog(DialogState::Confirm {
                    text,
                    confirm,
                    on_confirm: Box::new(Act::ClearImageCache),
                });
            }
            Act::ClearImageCache => {
                self.close_dialog();
                let keep = self.state.track().and_then(|t| t.thumbnail_url.clone());
                self.pictures.trim(keep.as_deref());
                self.command(Command::Covers(covers::Command::ClearPictures));
                self.dirty(&[shell::PAGE]);
            }
            Act::ConfirmDownloadRemoveAll => {
                let text = self.state.texts.get(Text::DesktopRemoveAllDownloadsConfirm).to_owned();
                let confirm = self.state.texts.get(Text::DesktopRemoveAllDownloads).to_owned();
                self.open_dialog(DialogState::Confirm {
                    text,
                    confirm,
                    on_confirm: Box::new(Act::DownloadRemoveAll),
                });
            }
            Act::DownloadRemoveAll => {
                self.close_dialog();
                self.command(Command::Library(library::Command::DownloadRemoveAll));
            }
            Act::OpenDataFolder => {
                if let Some(folder) = self.state.storage.as_ref().map(|s| s.data_folder.as_str()) {
                    let _ = yd_win::shell::open_folder(Path::new(folder));
                }
            }
            Act::OpenSettingPicker { key, button_key, current, choices } => {
                let entries = picker_menu_entries(&key, &choices, &current);
                if !entries.is_empty() {
                    let host_idx = if self.state.setup_open { shell::FULL_PLAYER } else { shell::PAGE };
                    let page_host = &self.hosts[host_idx];
                    let btn_rect = page_host
                        .find(Key::from(button_key))
                        .and_then(|id| page_host.placed()?.find(id))
                        .map(|p| p.rect);
                    let focused = self.ui.focused_rect(&mut areas(&mut self.hosts));
                    let anchor = btn_rect
                        .or(focused)
                        .unwrap_or_else(|| Rect::new(self.pointer.x, self.pointer.y, 0.0, 0.0));
                    self.state.overlays.open_menu(anchor, Side::Below { gap: 4.0 }, entries);
                    self.trap_menu();
                }
            }
            Act::OpenSortMenu(target) => {
                let (current, _) = self.state.library_prefs.current_sort(target);
                let entries = sort_menu_entries(target, current, &self.state.texts);
                if !entries.is_empty() {
                    let focused = self.ui.focused_rect(&mut areas(&mut self.hosts));
                    let (anchor, side) = menu_anchor(focused, self.pointer, self.last_input_keyboard, true);
                    self.state.overlays.open_menu(anchor, side, entries);
                    self.trap_menu();
                }
            }
            Act::SaveAlbum(id) => {
                self.command(Command::Library(library::Command::SaveAlbum { id }));
            }
            Act::SaveArtist(id) => {
                self.command(Command::Library(library::Command::SaveArtist { id }));
            }
            Act::OpenCreatePlaylist => {
                self.open_dialog(DialogState::CreatePlaylist {
                    tracks: Vec::new(),
                    name: String::new(),
                    revision: 1,
                });
            }
            Act::ToggleTagFilter(id) => {
                if let Some(pos) = self.state.chosen_tags.iter().position(|t| t == &id) {
                    self.state.chosen_tags.remove(pos);
                } else {
                    self.state.chosen_tags.push(id);
                }
                self.watch_page();
                self.dirty(&[shell::PAGE]);
            }
            Act::OpenManageTags(playlist_id) => {
                self.open_dialog(DialogState::ManageTags {
                    playlist_id,
                    editing_id: None,
                    name: String::new(),
                    color: DEFAULT_TAG_COLORS[0].into(),
                    revision: 1,
                });
            }
            Act::TagSet { playlist, tag, tagged } => {
                self.command(Command::Library(library::Command::TagSet { playlist, tag, tagged }));
            }
            Act::TagEditStart { id, name, color } => {
                if let Some((_, DialogState::ManageTags { editing_id, name: n, color: c, revision, .. })) =
                    &mut self.state.dialog
                {
                    *editing_id = Some(id);
                    *n = name;
                    *c = color;
                    *revision += 1;
                    self.dirty(&[shell::POPUPS]);
                }
            }
            Act::TagEditClear => {
                if let Some((_, DialogState::ManageTags { editing_id, name, revision, .. })) =
                    &mut self.state.dialog
                {
                    *editing_id = None;
                    name.clear();
                    *revision += 1;
                    self.dirty(&[shell::POPUPS]);
                }
            }
            Act::TagSelectColor(hex) => {
                if let Some((_, DialogState::ManageTags { color, .. })) = &mut self.state.dialog {
                    *color = hex;
                    self.dirty(&[shell::POPUPS]);
                }
            }
            Act::TagSave => {
                let save_cmd = if let Some((
                    _,
                    DialogState::ManageTags { playlist_id, editing_id, name, color, revision },
                )) = &mut self.state.dialog
                {
                    let trimmed = name.trim().to_owned();
                    if trimmed.is_empty() {
                        None
                    } else {
                        let cmd = library::Command::TagSave {
                            id: editing_id.take(),
                            name: trimmed,
                            color: color.clone(),
                            playlist: playlist_id.clone(),
                        };
                        name.clear();
                        *revision += 1;
                        Some(cmd)
                    }
                } else {
                    None
                };
                if let Some(cmd) = save_cmd {
                    self.command(Command::Library(cmd));
                    self.dirty(&[shell::POPUPS]);
                }
            }
            Act::TagDelete(id) => {
                if let Some((_, DialogState::ManageTags { editing_id, name, revision, .. })) =
                    &mut self.state.dialog
                    && editing_id.as_deref() == Some(id.as_str())
                {
                    *editing_id = None;
                    name.clear();
                    *revision += 1;
                }
                self.command(Command::Library(library::Command::TagDelete { id }));
                self.dirty(&[shell::POPUPS]);
            }
            Act::SyncNow => {
                self.command(Command::Services(services::Command::SyncNow));
            }
            Act::SyncEnabled { id, enabled } => {
                self.command(Command::Services(services::Command::SyncEnabled { id, enabled }));
            }
            Act::OpenChooseSyncPlaylists { account_id, chosen } => {
                self.open_dialog(DialogState::ChooseSyncPlaylists { account_id, ticked: chosen });
            }
            Act::ToggleSyncPlaylist(browse_id) => {
                if let Some((_, DialogState::ChooseSyncPlaylists { ticked, .. })) = &mut self.state.dialog {
                    if let Some(pos) = ticked.iter().position(|id| id == &browse_id) {
                        ticked.remove(pos);
                    } else {
                        ticked.push(browse_id);
                    }
                    self.dirty(&[shell::POPUPS]);
                }
            }
            Act::SaveSyncPlaylists(account_id) => {
                let ids =
                    if let Some((_, DialogState::ChooseSyncPlaylists { ticked, .. })) = &self.state.dialog {
                        let valid: Vec<String> = self
                            .state
                            .sync
                            .as_ref()
                            .map(|s| s.playlists.iter().map(|p| p.browse_id.clone()).collect())
                            .unwrap_or_default();
                        ticked.iter().filter(|id| valid.contains(id)).cloned().collect()
                    } else {
                        Vec::new()
                    };
                self.close_dialog();
                self.command(Command::Services(services::Command::SyncPlaylists { id: account_id, ids }));
            }
            Act::BrowserSignIn(service) => self.sign_in_with_browser(service),
            Act::OpenPasteCookie { service } => {
                let is_spotify = service == "spotify";
                let title = self
                    .state
                    .texts
                    .get(if is_spotify {
                        Text::DesktopSpotifyPasteTitle
                    } else {
                        Text::DesktopPasteCookieTitle
                    })
                    .to_owned();
                let help = self
                    .state
                    .texts
                    .get(if is_spotify {
                        Text::DesktopSpotifyPasteHelp
                    } else {
                        Text::DesktopPasteCookieHelp
                    })
                    .to_owned();
                self.open_dialog(DialogState::PasteCookie {
                    service,
                    title,
                    help,
                    cookie: String::new(),
                    revision: 1,
                });
            }
            Act::SubmitPasteCookie => {
                let submitted = match &mut self.state.dialog {
                    Some((_, DialogState::PasteCookie { service, cookie, .. }))
                        if !cookie.trim().is_empty() =>
                    {
                        Some((service.clone(), std::mem::take(cookie)))
                    }
                    _ => None,
                };
                if let Some((service, cookie)) = submitted {
                    self.close_dialog();
                    self.signin_asked = true;
                    self.command(Command::Services(services::Command::SignInCookie { service, cookie }));
                }
            }
            Act::SignInCancel => {
                self.close_dialog();
                self.command(Command::Services(services::Command::SignInCancel));
            }
            Act::ConfirmSignOut => {
                let text = self.state.texts.get(Text::DesktopSignOutConfirm).to_owned();
                let confirm = self.state.texts.get(Text::DesktopSignOut).to_owned();
                self.open_dialog(DialogState::Confirm { text, confirm, on_confirm: Box::new(Act::SignOut) });
            }
            Act::SignOut => {
                self.close_dialog();
                self.command(Command::Services(services::Command::SignOut));
            }
            Act::SwitchAccount(id) => {
                self.command(Command::Services(services::Command::SwitchAccount { id }));
            }
            Act::ConfirmRemoveAccount { id, name } => {
                let text = self.state.texts.format(Text::DesktopRemoveAccountConfirm, &[&name]);
                let confirm = self.state.texts.get(Text::RemoveAccount).to_owned();
                self.open_dialog(DialogState::Confirm {
                    text,
                    confirm,
                    on_confirm: Box::new(Act::RemoveAccount(id)),
                });
            }
            Act::RemoveAccount(id) => {
                self.close_dialog();
                self.command(Command::Services(services::Command::RemoveAccount { id }));
            }
            Act::ConfirmSpotifySignOut => {
                let text = self.state.texts.get(Text::DesktopSpotifySignOutConfirm).to_owned();
                let confirm = self.state.texts.get(Text::DesktopSignOut).to_owned();
                self.open_dialog(DialogState::Confirm {
                    text,
                    confirm,
                    on_confirm: Box::new(Act::SpotifySignOut),
                });
            }
            Act::SpotifySignOut => {
                self.close_dialog();
                self.command(Command::Services(services::Command::SpotifySignOut));
            }
            Act::OpenSpotifyPlaylists => {
                self.state.spotify_lists = SpotifyListsState::Idle;
                self.open_dialog(DialogState::SpotifyPlaylists);
                self.maybe_load_spotify_playlists();
            }
            Act::OpenPlaylistCopy { playlist_id, name, picture } => {
                self.close_dialog();
                self.state.playlist_copy = None;
                self.command(Command::Services(services::Command::CopyDismiss));
                self.open_dialog(DialogState::PlaylistCopy { playlist_id, name, picture });
            }
            Act::CopyStart { destination } => {
                let source = match &self.state.dialog {
                    Some((_, DialogState::PlaylistCopy { playlist_id, name, picture })) => {
                        Some((playlist_id.clone(), name.clone(), picture.clone()))
                    }
                    _ => None,
                };
                if let Some((playlist_id, name, picture)) = source {
                    self.command(Command::Services(services::Command::CopyStart {
                        playlist_id,
                        target: name.clone(),
                        name,
                        picture,
                        destination,
                    }));
                }
            }
            Act::CopyRetry => {
                self.command(Command::Services(services::Command::CopyRetry));
            }
            Act::CopyDismissAndClose => {
                self.command(Command::Services(services::Command::CopyDismiss));
                self.state.playlist_copy = None;
                self.close_dialog();
            }
            Act::LastFmSaveKeys => {
                if let Some((key, secret)) = self.state.settings_ui.scrobble.take_lastfm_keys() {
                    self.state.settings_ui.scrobble.lastfm_waiting = false;
                    self.state.settings_ui.scrobble.lastfm_note = Some(LastFmNote::KeysSaved);
                    self.command(Command::Services(services::Command::LastFmKeys { key, secret }));
                    self.dirty(&[shell::PAGE]);
                }
            }
            Act::LastFmConnect => {
                let req = self.fresh_req();
                self.pending_lastfm_start = Some(req);
                self.state.settings_ui.scrobble.lastfm_busy = true;
                self.state.settings_ui.scrobble.lastfm_note = None;
                self.send(ToBrain::Ask(Ask::Services(services::Ask::LastFmStart { req })));
                self.dirty(&[shell::PAGE]);
            }
            Act::LastFmFinish => {
                let req = self.fresh_req();
                self.pending_lastfm_finish = Some(req);
                self.state.settings_ui.scrobble.lastfm_busy = true;
                self.state.settings_ui.scrobble.lastfm_note = None;
                self.send(ToBrain::Ask(Ask::Services(services::Ask::LastFmFinish { req })));
                self.dirty(&[shell::PAGE]);
            }
            Act::LastFmSignOut => {
                self.state.settings_ui.scrobble.lastfm_waiting = false;
                self.state.settings_ui.scrobble.lastfm_note = None;
                self.command(Command::Services(services::Command::LastFmSignOut));
                self.dirty(&[shell::PAGE]);
            }
            Act::ListenBrainzConnect => {
                if let Some(token) = self.state.settings_ui.scrobble.take_listenbrainz_token() {
                    let req = self.fresh_req();
                    self.pending_listenbrainz = Some(req);
                    self.state.settings_ui.scrobble.listenbrainz_busy = true;
                    self.state.settings_ui.scrobble.listenbrainz_note = None;
                    self.send(ToBrain::Ask(Ask::Services(services::Ask::ListenBrainzConnect { req, token })));
                    self.dirty(&[shell::PAGE]);
                }
            }
            Act::ListenBrainzSignOut => {
                self.state.settings_ui.scrobble.listenbrainz_note = None;
                self.command(Command::Services(services::Command::ListenBrainzSignOut));
                self.dirty(&[shell::PAGE]);
            }
            Act::OpenLicence => {
                self.open_dialog(DialogState::Licence);
            }
            Act::UpdateCheckNow => {
                let req = self.fresh_req();
                self.pending_update_check = Some(req);
                self.state.settings_ui.update_checking = true;
                self.state.settings_ui.update_check_result = None;
                self.send(ToBrain::Ask(Ask::Services(services::Ask::UpdateCheck { req })));
                self.dirty(&[shell::PAGE]);
            }
            Act::UpdateDismiss => {
                self.state.update_available = None;
                self.command(Command::Services(services::Command::UpdateDismiss));
                self.dirty(&[shell::PAGE]);
            }
            Act::SetupNext => {
                if self.state.setup_step + 1 < SETUP_STEPS {
                    self.state.setup_step += 1;
                    self.dirty(&[shell::FULL_PLAYER]);
                }
            }
            Act::SetupBack => {
                if self.state.setup_step > 0 {
                    self.state.setup_step -= 1;
                    self.dirty(&[shell::FULL_PLAYER]);
                }
            }
            Act::SetupFinish => {
                self.state.settings_values.insert("onboarding_completed".into(), Value::Bool(true));
                self.command(Command::Set { key: "onboarding_completed".into(), value: Value::Bool(true) });
                self.close_setup();
            }
            Act::RetrySpotifyPlaylists => {
                self.state.spotify_lists = SpotifyListsState::Idle;
                self.maybe_load_spotify_playlists();
            }
            Act::HomeChip(title) => {
                self.command(Command::Page(PageCommand::HomeChip { title }));
            }
            Act::HomeRefresh => {
                self.command(Command::Page(PageCommand::HomeRefresh));
            }
            Act::QuickPicksRoll => self.start_roll(cx),
            Act::SearchClear => {
                self.state.search_input.clear();
                self.state.search_box_revision += 1;
                self.focus_search_box = true;
                self.command(Command::Page(PageCommand::SearchInput { text: String::new() }));
                self.dirty(&[shell::PAGE]);
            }
            Act::SearchFill(text) => {
                self.state.search_input = text.clone();
                self.state.search_box_revision += 1;
                self.focus_search_box = true;
                self.command(Command::Page(PageCommand::SearchFill { text }));
                self.dirty(&[shell::PAGE]);
            }
            Act::SearchSubmit(text) => {
                if let Some(q) = &text {
                    self.state.search_input = q.clone();
                    self.state.search_box_revision += 1;
                }
                self.ui.clear_focus();
                self.command(Command::Page(PageCommand::SearchSubmit { text }));
                self.dirty(&[shell::PAGE]);
            }
            Act::SearchTab(tab) => {
                self.page_more_asked = false;
                self.command(Command::Page(PageCommand::SearchTab { tab }));
            }
            Act::SearchRetry => {
                self.page_more_asked = false;
                self.command(Command::Page(PageCommand::SearchRetry));
            }
            Act::SearchForget(query) => {
                self.command(Command::Page(PageCommand::SearchForget { query }));
            }
            Act::SearchForgetAll => {
                self.close_dialog();
                self.command(Command::Page(PageCommand::SearchForgetAll));
            }
            Act::QueueSelect(key) => self.player(PlayerCommand::QueueSelect { key }),
            Act::QueueRemove(key) => self.player(PlayerCommand::QueueRemove { key }),
            Act::QueueMoveNext(key) => self.player(PlayerCommand::QueueMoveNext { key }),
            Act::Notice(n) => {
                self.command(Command::NoticeAction { n });
                if let Some(id) = self.state.notice_id.take() {
                    self.state.overlays.close_notice(id);
                }
                self.state.notice = None;
                self.dirty(&[shell::POPUPS]);
            }
            Act::DismissMenu(id) => {
                if self.state.overlays.close_menu(id) {
                    self.free_menu();
                    self.dirty(&[shell::POPUPS]);
                }
            }
            Act::OpenSubmenu(level, row) => {
                let bounds = Rect::new(0.0, 0.0, self.window.width, self.window.height);
                if self.state.overlays.open_submenu(level, row, bounds, self.ui.right_to_left).is_some() {
                    self.dirty(&[shell::POPUPS]);
                }
            }
            Act::EditBox(cmd) => {
                if let Some(root_id) = self.state.overlays.menu.root_id() {
                    self.state.overlays.close_menu(root_id);
                    self.free_menu();
                }
                let answer = self.ui.command(&mut areas(&mut self.hosts), cmd);
                if let Some(typed) = answer.typed {
                    self.on_typed(cx, typed);
                }
                self.dirty(&[shell::PAGE, shell::POPUPS]);
            }
        }
    }

    fn shortcut(&mut self, cx: &mut WindowCx, command: shortcuts::Command) {
        use shortcuts::Command as Key;
        match command {
            Key::PlayPause => self.run(cx, Act::PlayPause),
            Key::Back => self.go_back(),
            Key::Search => {
                self.close_full_player(cx);
                self.open(Page::Search);
                self.focus_search_box = true;
                self.dirty(&[shell::PAGE]);
            }
            Key::Queue => {
                if !self.state.full_player_open {
                    self.run(cx, Act::Queue);
                } else if !side_by_side(self.window) {
                    let next = if self.state.player_pane == PlayerPane::Queue {
                        PlayerPane::Lyrics
                    } else {
                        PlayerPane::Queue
                    };
                    self.run(cx, Act::SelectPlayerPane(next));
                }
            }
            Key::Lyrics => {
                let wide = side_by_side(self.window);
                if self.state.full_player_open && (wide || self.state.player_pane == PlayerPane::Lyrics) {
                    self.close_full_player(cx);
                } else {
                    self.state.player_pane = PlayerPane::Lyrics;
                    self.open_full_player();
                    self.dirty(&[shell::FULL_PLAYER]);
                }
            }
            Key::ClosePlayer => self.close_full_player(cx),
            Key::Previous => self.run(cx, Act::Previous),
            Key::Next => self.run(cx, Act::Next),
            Key::SeekBy(by) => {
                if self.state.seek_enabled() {
                    let ms = (self.state.elapsed_ms + by).clamp(0, self.state.duration_ms.max(0));
                    self.seek_to(ms);
                }
            }
            Key::VolumeBy(by) => {
                let volume = (self.state.volume() + by).clamp(0.0, 1.0);
                if let Some(player) = &mut self.state.player {
                    player.volume = volume;
                }
                self.player(PlayerCommand::Volume { volume });
                self.dirty(&[shell::PLAYER_BAR, shell::FULL_PLAYER]);
            }
        }
    }

    // What the brain says.

    fn theme(&mut self, theme: &messages::ThemeValue) {
        for (name, value) in &theme.colors {
            if let Some(color) = Color::parse(value) {
                self.state.colors.set(name, color);
            }
        }
        for (name, value) in &theme.player {
            if let Some(color) = Color::parse(value) {
                self.state.player_colors.set(name, color);
            }
        }
        self.dirty_all();
    }

    fn settings(&mut self, settings: &messages::SettingsValue) {
        self.state.settings_values = settings.values.clone();
        self.state.settings_secrets_set = settings.secrets_set.clone();
        self.state.settings_loaded = true;
        self.state.settings_ui.network.sync_from_settings(&settings.values);
        let off = |key: &str| settings.values.get(key).and_then(Value::as_bool).unwrap_or(false);
        self.animations = !off("disableAnimations");
        self.ui.set_animations(self.animations && yd_win::settings::animations());
        self.blur = !off("disableBlur");
        self.state.blur_radius = settings.values.get("blurRadius").and_then(Value::as_f64).map_or(
            yd_ui::theme::dimens::BLUR_RADIUS_DEFAULT,
            |v| {
                (v as f32).clamp(yd_ui::theme::dimens::BLUR_RADIUS_MIN, yd_ui::theme::dimens::BLUR_RADIUS_MAX)
            },
        );
        self.state.karaoke_strip =
            settings.values.get("karaokeStrip").and_then(Value::as_bool).unwrap_or(true);
        let mode = settings.values.get("quickPicksDisplayMode").and_then(Value::as_str).unwrap_or("HERO");
        self.state.quick_picks_mode = QuickPicksMode::from_setting(mode);
        self.state.library_prefs.apply_settings(&settings.values);
        let texts = Texts::of(&settings.language.tag);
        self.toolkit.set_language(texts.language(), texts.region());
        self.ui.right_to_left = texts.right_to_left();
        yd_ui::controls::spoken::set(texts.get(Text::Close), texts.get(Text::DesktopExplicit));
        self.state.texts = texts;
        self.watch_page();
        self.dirty_all();
    }

    fn song_changed(&mut self) {
        let url = self.state.track().and_then(|track| track.thumbnail_url.clone());
        if let Some(color) = self.seed.cover(url.as_deref(), &mut self.pictures) {
            self.command(Command::Seed { color });
        }
    }

    fn message(&mut self, cx: &mut WindowCx, message: FromBrain) {
        match message {
            FromBrain::Ready(event) => {
                let ready = event.ready;
                self.note("ready");
                self.ready = true;
                self.state.clock24 = ready.clock24;
                self.settings(&ready.settings);
                self.theme(&ready.theme);
                if !self.unattended && !self.setup_checked {
                    self.setup_checked = true;
                    let done = ready.settings.values.get("onboarding_completed").and_then(Value::as_bool)
                        == Some(true);
                    if !done {
                        self.open_setup();
                    }
                }
                let at = usize::try_from(ready.queue.current_index).ok();
                self.state.last = at.and_then(|at| ready.queue.tracks.get(at)).cloned();
                self.song_changed();
                if let Some(query) = self.play.clone() {
                    self.search_and_play(query);
                }
            }
            FromBrain::Topic(topic) => self.topic(cx, topic.sub, topic.v),
            FromBrain::Songs { sub, value } => {
                if self.page_sub.as_ref().is_some_and(|(s, _, _)| *s == sub) {
                    self.apply_page_songs(*value);
                }
            }
            FromBrain::Answer(answer) => {
                if self.pending_translator_languages == Some(answer.re) {
                    self.pending_translator_languages = None;
                    if let Ok(list) = serde_json::from_value::<services::LanguagesAnswer>(answer.v) {
                        self.state.settings_ui.translator_languages =
                            list.languages.into_iter().map(|l| (l.code, l.name)).collect();
                        self.dirty(&[shell::PAGE]);
                    }
                } else if self.pending_spotify_lists == Some(answer.re) {
                    self.pending_spotify_lists = None;
                    if let Ok(lists) = serde_json::from_value::<services::SpotifyListsAnswer>(answer.v) {
                        self.state.spotify_lists = SpotifyListsState::Ready(lists.playlists);
                    } else {
                        self.state.spotify_lists = SpotifyListsState::Failed;
                    }
                    self.dirty(&[shell::PAGE, shell::POPUPS]);
                } else if self.pending_lastfm_start == Some(answer.re) {
                    self.pending_lastfm_start = None;
                    self.state.settings_ui.scrobble.lastfm_busy = false;
                    if let Ok(addr) = serde_json::from_value::<services::AddressAnswer>(answer.v) {
                        self.state.settings_ui.scrobble.lastfm_waiting = true;
                        let _ = yd_win::shell::open_https(&addr.url);
                    } else {
                        self.state.settings_ui.scrobble.lastfm_note = Some(LastFmNote::Failed);
                    }
                    self.dirty(&[shell::PAGE]);
                } else if self.pending_lastfm_finish == Some(answer.re) {
                    self.pending_lastfm_finish = None;
                    self.state.settings_ui.scrobble.lastfm_busy = false;
                    self.state.settings_ui.scrobble.lastfm_waiting = false;
                    self.state.settings_ui.scrobble.lastfm_note = None;
                    self.dirty(&[shell::PAGE]);
                } else if self.pending_listenbrainz == Some(answer.re) {
                    self.pending_listenbrainz = None;
                    self.state.settings_ui.scrobble.listenbrainz_busy = false;
                    self.state.settings_ui.scrobble.listenbrainz_note = None;
                    self.dirty(&[shell::PAGE]);
                } else if self.pending_update_check == Some(answer.re) {
                    self.pending_update_check = None;
                    self.state.settings_ui.update_checking = false;
                    let result = match serde_json::from_value::<services::UpdateAnswer>(answer.v) {
                        Ok(ans) if ans.result == "newer" => {
                            if let Some(rel) = ans.release {
                                let version = rel.version.clone();
                                self.state.update_available = Some(rel);
                                UpdateCheckResult::Newer(version)
                            } else {
                                UpdateCheckResult::Failed
                            }
                        }
                        Ok(ans) if ans.result == "up_to_date" => UpdateCheckResult::UpToDate,
                        _ => UpdateCheckResult::Failed,
                    };
                    self.state.settings_ui.update_check_result = Some(result);
                    self.dirty(&[shell::PAGE]);
                } else if self.pending_edit_playlist == Some(answer.re) {
                    self.pending_edit_playlist = None;
                    if let Ok(saved) = serde_json::from_value::<messages::SavedPlaylistValue>(answer.v) {
                        self.open(Page::Playlist { id: saved.id, title: saved.title });
                    } else {
                        self.show_local_notice(cx, "desktop_songs_not_read");
                    }
                } else if let Some(op) = self.pending_all_songs.remove(&answer.re) {
                    let tracks =
                        serde_json::from_value::<SongsValue>(answer.v).map(|s| s.songs).unwrap_or_default();
                    if tracks.is_empty() {
                        self.show_local_notice(cx, "desktop_songs_not_read");
                    } else {
                        self.finish_all_songs(cx, op, tracks);
                    }
                } else {
                    let path = answer.v.get("path").and_then(Value::as_str);
                    self.pictures.answered(answer.re, path);
                }
            }
            FromBrain::AnswerError(answer) => {
                if self.pending_translator_languages == Some(answer.re) {
                    self.pending_translator_languages = None;
                } else if self.pending_spotify_lists == Some(answer.re) {
                    self.pending_spotify_lists = None;
                    self.state.spotify_lists = SpotifyListsState::Failed;
                    self.dirty(&[shell::PAGE, shell::POPUPS]);
                } else if self.pending_lastfm_start == Some(answer.re) {
                    self.pending_lastfm_start = None;
                    self.state.settings_ui.scrobble.lastfm_busy = false;
                    self.state.settings_ui.scrobble.lastfm_note = Some(LastFmNote::from_code(&answer.error));
                    self.dirty(&[shell::PAGE]);
                } else if self.pending_lastfm_finish == Some(answer.re) {
                    self.pending_lastfm_finish = None;
                    self.state.settings_ui.scrobble.lastfm_busy = false;
                    self.state.settings_ui.scrobble.lastfm_note = Some(LastFmNote::from_code(&answer.error));
                    self.dirty(&[shell::PAGE]);
                } else if self.pending_listenbrainz == Some(answer.re) {
                    self.pending_listenbrainz = None;
                    self.state.settings_ui.scrobble.listenbrainz_busy = false;
                    self.state.settings_ui.scrobble.listenbrainz_note =
                        Some(ListenBrainzNote::from_code(&answer.error));
                    self.dirty(&[shell::PAGE]);
                } else if self.pending_update_check == Some(answer.re) {
                    self.pending_update_check = None;
                    self.state.settings_ui.update_checking = false;
                    self.state.settings_ui.update_check_result = Some(UpdateCheckResult::Failed);
                    self.dirty(&[shell::PAGE]);
                } else if self.pending_edit_playlist == Some(answer.re) {
                    self.pending_edit_playlist = None;
                    self.show_local_notice(cx, "desktop_songs_not_read");
                } else if self.pending_all_songs.remove(&answer.re).is_some() {
                    self.show_local_notice(cx, "desktop_songs_not_read");
                } else {
                    self.pictures.answered(answer.re, None);
                }
            }
            // The sign-in window and the token page. The answers go out from `browsers_said`.
            FromBrain::Need(need) => {
                let spotify = need.v.get("spotify").and_then(Value::as_bool) == Some(true);
                let look = self.sign_in_look(spotify);
                self.browsers.need(&need.need, need.req, &need.v, &look);
            }
            FromBrain::Failed(failed) => {
                self.note(&format!("failed {}", failed.failed.code));
                self.stop_with(cx, Problem::Brain(failed.failed.code));
            }
            FromBrain::Stopped(_) | FromBrain::Storm(_) => {}
        }
    }

    fn apply_page_songs(&mut self, value: library::SongsValue) {
        let Some((_, page, _)) = self.page_sub.clone() else { return };
        self.page_more_asked = false;
        match page {
            Page::Library => match self.state.library_prefs.tab {
                LibraryTab::Songs => {
                    self.note(&format!("songs {}", value.songs.len()));
                    self.state.songs = Rc::new(value.songs);
                    self.state.library_songs_loaded = true;
                    self.dirty(&[shell::PAGE]);
                }
                LibraryTab::Downloaded => {
                    self.state.auto_songs = Some(Rc::new(value.songs));
                    self.dirty(&[shell::PAGE]);
                }
                _ => {}
            },
            Page::LibraryAlbum { .. } | Page::LibraryArtist { .. } => {
                if let Some(name) = value.title {
                    match &mut self.state.page {
                        Page::LibraryAlbum { title, .. } | Page::LibraryArtist { title, .. } => {
                            *title = name;
                        }
                        _ => {}
                    }
                }
                self.state.collection_songs = Some(Rc::new(value.songs));
                self.dirty(&[shell::PAGE]);
            }
            Page::AutoPlaylist(_) | Page::DownloadedSongs => {
                self.state.auto_songs = Some(Rc::new(value.songs));
                self.dirty(&[shell::PAGE]);
            }
            _ => {}
        }
    }

    fn page_topic(&mut self, value: Value) {
        fn read<T: serde::de::DeserializeOwned>(value: Value) -> Option<T> {
            serde_json::from_value(value).ok()
        }
        let Some((_, page, _)) = self.page_sub.clone() else { return };
        self.page_more_asked = false;
        match page {
            Page::Library => match self.state.library_prefs.tab {
                LibraryTab::Songs | LibraryTab::Downloaded => {
                    if let Some(value) = read::<library::SongsValue>(value) {
                        self.apply_page_songs(value);
                    }
                }
                LibraryTab::Albums => {
                    if let Some(value) = read::<library::CardsValue>(value) {
                        self.state.library_albums = Some(value.cards);
                        self.dirty(&[shell::PAGE]);
                    }
                }
                LibraryTab::Artists => {
                    if let Some(value) = read::<library::CardsValue>(value) {
                        self.state.library_artists = Some(value.cards);
                        self.dirty(&[shell::PAGE]);
                    }
                }
                LibraryTab::Playlists => {
                    if let Some(value) = read::<library::PlaylistsValue>(value) {
                        self.state.library_playlists = Some(value.cards);
                        self.dirty(&[shell::PAGE]);
                    }
                }
            },
            Page::LibraryAlbum { .. }
            | Page::LibraryArtist { .. }
            | Page::AutoPlaylist(_)
            | Page::DownloadedSongs => {
                if let Some(value) = read::<library::SongsValue>(value) {
                    self.apply_page_songs(value);
                }
            }
            Page::History => {
                if let Some(value) = read::<library::HistoryValue>(value) {
                    self.state.history = Some(value);
                    self.dirty(&[shell::PAGE]);
                }
            }
            Page::Stats | Page::YearInMusic => {
                if let Some(value) = read::<library::StatsValue>(value) {
                    self.state.stats = Some(value);
                    self.dirty(&[shell::PAGE]);
                }
            }
            Page::NewsArticle { .. } => {
                if let Some(value) = read::<messages::PageValue<messages::ArticleValue>>(value) {
                    self.state.news_article = Some(value);
                    self.dirty(&[shell::PAGE]);
                }
            }
            Page::Home => {
                if let Some(value) = read::<messages::PageValue<messages::HomeValue>>(value) {
                    self.state.home = Some(value);
                    self.dirty(&[shell::PAGE]);
                }
            }
            Page::Search => {
                if let Some(page) = read::<messages::PageValue<messages::SearchValue>>(value) {
                    if let Some(val) = &page.value
                        && val.input_revision > self.state.search_brain_revision
                    {
                        self.state.search_brain_revision = val.input_revision;
                        if val.input != self.state.search_input {
                            self.state.search_input = val.input.clone();
                            self.state.search_box_revision += 1;
                        }
                    }
                    self.state.search = Some(page);
                    self.dirty(&[shell::PAGE]);
                }
            }
            Page::Album { .. } => {
                if let Some(page) = read::<messages::PageValue<messages::AlbumValue>>(value) {
                    if let (Some(val), Page::Album { title, .. }) = (&page.value, &mut self.state.page) {
                        *title = val.title.clone();
                    }
                    self.state.album = Some(page);
                    self.dirty(&[shell::PAGE]);
                }
            }
            Page::Artist { .. } => {
                if let Some(page) = read::<messages::PageValue<messages::ArtistValue>>(value) {
                    if let (Some(val), Page::Artist { title, .. }) = (&page.value, &mut self.state.page) {
                        *title = val.title.clone();
                    }
                    self.state.artist = Some(page);
                    self.dirty(&[shell::PAGE]);
                }
            }
            Page::ArtistItems { .. } => {
                if let Some(page) = read::<messages::PageValue<messages::ItemsValue>>(value) {
                    self.state.artist_items = Some(page);
                    self.dirty(&[shell::PAGE]);
                }
            }
            Page::OnlinePlaylist { .. } => {
                if let Some(page) = read::<messages::PageValue<messages::PlaylistValue>>(value) {
                    if let (Some(val), Page::OnlinePlaylist { title, .. }) =
                        (&page.value, &mut self.state.page)
                    {
                        *title = val.title.clone();
                    }
                    self.state.online_playlist = Some(page);
                    self.dirty(&[shell::PAGE]);
                }
            }
            Page::SpotifyPlaylist { .. } => {
                if let Some(page) = read::<messages::PageValue<messages::SpotifyValue>>(value) {
                    self.state.spotify_playlist = Some(page);
                    self.dirty(&[shell::PAGE]);
                }
            }
            Page::Playlist { .. } => {
                if let Some(playlist) = read::<library::PlaylistValue>(value) {
                    if playlist.found
                        && let Page::Playlist { title, .. } = &mut self.state.page
                    {
                        *title = playlist.name.clone();
                    }
                    self.state.local_playlist = Some(playlist);
                    self.dirty(&[shell::PAGE]);
                }
            }
            Page::Explore => {
                if let Some(page) = read::<messages::PageValue<messages::ExploreValue>>(value) {
                    self.state.explore = Some(page);
                    self.dirty(&[shell::PAGE]);
                }
            }
            Page::NewReleases => {
                if let Some(page) = read::<messages::PageValue<messages::ReleasesValue>>(value) {
                    self.state.new_releases = Some(page);
                    self.dirty(&[shell::PAGE]);
                }
            }
            Page::Charts => {
                if let Some(page) = read::<messages::PageValue<messages::RowsValue>>(value) {
                    self.state.charts = Some(page);
                    self.dirty(&[shell::PAGE]);
                }
            }
            Page::Browse { .. } => {
                if let Some(page) = read::<messages::PageValue<messages::RowsValue>>(value) {
                    self.state.browse = Some(page);
                    self.dirty(&[shell::PAGE]);
                }
            }
            Page::Settings if self.state.settings_page == SettingsPage::Content => {
                if let Some(value) = read::<library::CardsValue>(value) {
                    self.state.blocked_artists = Some(value.cards);
                    self.dirty(&[shell::PAGE]);
                }
            }
            Page::Settings if self.state.settings_page == SettingsPage::Storage => {
                if let Some(value) = read::<services::StorageValue>(value) {
                    self.state.storage = Some(value);
                    self.dirty(&[shell::PAGE]);
                }
            }
            Page::Settings if self.state.settings_page == SettingsPage::Integrations => {
                if let Some(value) = read::<services::ScrobbleValue>(value) {
                    self.state.scrobble = Some(value);
                    self.dirty(&[shell::PAGE]);
                }
            }
            _ => {}
        }
    }

    fn topic(&mut self, cx: &mut WindowCx, sub: u32, value: Value) {
        fn read<T: serde::de::DeserializeOwned>(value: Value) -> Option<T> {
            serde_json::from_value(value).ok()
        }
        match sub {
            SETTINGS => {
                if let Some(value) = read(value) {
                    self.settings(&value);
                }
            }
            THEME => {
                if let Some(value) = read(value) {
                    self.theme(&value);
                    self.save();
                }
            }
            NOTICES => {
                let notice: Option<messages::NoticeValue> = read(value);
                let has_action = notice.as_ref().is_some_and(|n| n.action.is_some());
                self.state.notice = notice;
                self.state.notice_id = self.state.notice.as_ref().map(|_| self.state.overlays.show_notice());
                self.dirty(&[shell::POPUPS]);
                let duration = if has_action { NOTICE_ACTION_DURATION } else { NOTICE_DURATION };
                cx.set_timer(NOTICE_END, duration);
            }
            PLAYER => {
                let Some(mut player) = read::<messages::PlayerValue>(value) else { return };
                // While the volume bar is held, the hand decides; the brain's answers are older.
                if let (Some(shell::VOLUME), Some(now)) = (self.held, &self.state.player) {
                    player.volume = now.volume;
                }
                let before = self.state.track().map(|track| track.id.clone());
                if self.state.player.as_ref().map(|p| &p.status) != Some(&player.status) {
                    self.note(&format!("status {}", player.status));
                }
                if let Some(problem) = &player.problem {
                    self.note(&format!("problem {problem}"));
                }
                self.state.player = Some(player);
                let changed = before != self.state.track().map(|track| track.id.clone());
                self.song_changed();
                if changed {
                    self.seek_guard.reset();
                    self.watch_lyrics();
                    self.save();
                    self.dirty(&[shell::PAGE]);
                }
                if let Some((menu_id, kind)) = self.open_player_menu {
                    if self.state.overlays.menu.root_id() == Some(menu_id) {
                        let entries = match kind {
                            PlayerMenuKind::Speed => {
                                let speed = self.state.player.as_ref().map_or(1.0, |p| p.speed);
                                speed_menu_entries(speed, &self.state.texts)
                            }
                            PlayerMenuKind::Sleep => {
                                let sleep = self.state.player.as_ref().map(|p| &p.sleep);
                                sleep_menu_entries(sleep, &self.state.texts)
                            }
                        };
                        if let Some(root) = self.state.overlays.menu.root_mut() {
                            root.entries = entries;
                            self.dirty(&[shell::POPUPS]);
                        }
                    } else {
                        self.open_player_menu = None;
                    }
                }
                self.dirty(&[shell::PLAYER_BAR, shell::FULL_PLAYER]);
            }
            POSITION => {
                if let Some(pos) = read::<messages::PositionValue>(value)
                    && self.seek_guard.accept(&pos, Instant::now())
                {
                    self.position = Some(pos);
                    self.tick(cx);
                }
            }
            QUEUE => {
                let prev = self.state.queue.as_ref().map(|q| {
                    let cur =
                        usize::try_from(q.current_index).ok().and_then(|i| q.entries.get(i)).map(|e| e.key);
                    (cur, q.shuffled)
                });
                let next = read::<messages::QueueValue>(value).map(Rc::new);
                let after = next.as_ref().map(|q| {
                    let cur =
                        usize::try_from(q.current_index).ok().and_then(|i| q.entries.get(i)).map(|e| e.key);
                    (cur, q.shuffled)
                });
                self.state.queue = next;
                if (self.state.queue_open || self.state.full_player_open) && prev != after {
                    self.scroll_queue_to_current = true;
                }
                self.dirty(&[shell::QUEUE, shell::PLAYER_BAR, shell::FULL_PLAYER]);
            }
            sub if self.lyrics_sub.as_ref().is_some_and(|(s, _)| *s == sub) => {
                if let Some(value) = read::<services::LyricsValue>(value) {
                    self.state.lyrics = Some(value);
                    if self.state.lyrics_following {
                        self.scroll_lyrics_to_current = true;
                    }
                    self.dirty(&[shell::FULL_PLAYER]);
                    self.tick(cx);
                }
            }
            sub if self.page_sub.as_ref().is_some_and(|(s, _, _)| *s == sub) => {
                self.page_topic(value);
            }
            sub if self.downloads_sub == Some(sub) => {
                if let Some(value) = read::<library::DownloadsValue>(value) {
                    self.state.downloads = Some(value);
                    self.dirty(&[shell::PAGE]);
                }
            }
            sub if self.playlist_copy_sub == Some(sub) => {
                if let Some(value) = read::<services::CopyValue>(value) {
                    self.state.playlist_copy = Some(value);
                    self.dirty(&[shell::POPUPS]);
                }
            }
            PINS => {
                if let Some(value) = read::<library::PinsValue>(value) {
                    self.state.pinned = value
                        .cards
                        .iter()
                        .map(|pin| {
                            let kind = match pin.card.kind {
                                CardKind::Song => "song",
                                CardKind::Album => "album",
                                CardKind::Artist => "artist",
                                CardKind::Playlist => "playlist",
                            };
                            (kind.to_owned(), pin.card.id.clone())
                        })
                        .collect();
                    self.state.speed_dial = value.cards.iter().map(|pin| pin.card.clone()).collect();
                    self.state.pins = value
                        .cards
                        .into_iter()
                        .filter(|pin| pin.card.kind == CardKind::Playlist)
                        .map(|pin| (pin.card.id, pin.card.title))
                        .collect();
                    self.dirty(&[shell::SIDEBAR]);
                    if self.state.page == Page::Home {
                        self.dirty(&[shell::PAGE]);
                    }
                }
            }
            SONG_MARKS => {
                if let Some(value) = read::<library::SongMarksValue>(value) {
                    std::rc::Rc::make_mut(&mut self.state.marks).apply(&value);
                    self.dirty(&[shell::PAGE, shell::PLAYER_BAR, shell::FULL_PLAYER]);
                }
            }
            EDITABLE_PLAYLISTS => {
                if let Some(value) = read::<library::CardsValue>(value) {
                    self.state.editable_playlists = value.cards;
                    if matches!(self.state.dialog, Some((_, DialogState::AddToPlaylist { .. }))) {
                        self.dirty(&[shell::POPUPS]);
                    }
                    if self.state.page == Page::Library
                        && self.state.library_prefs.tab == LibraryTab::Playlists
                    {
                        self.dirty(&[shell::PAGE]);
                    }
                }
            }
            TAGS => {
                if let Some(value) = read::<library::TagsValue>(value) {
                    self.state.tags = value;
                    self.watch_page();
                    self.dirty(&[shell::PAGE, shell::POPUPS]);
                }
            }
            ACCOUNTS => {
                if let Some(value) = read::<services::AccountsValue>(value) {
                    self.state.accounts = Some(value);
                    self.dirty(&[shell::PAGE, shell::FULL_PLAYER]);
                }
            }
            UPDATE => {
                if let Some(value) = read::<services::UpdateValue>(value) {
                    self.state.update_available = value.available;
                    self.dirty(&[shell::PAGE]);
                }
            }
            SIGNIN => {
                if let Some(value) = read::<services::SignInValue>(value) {
                    let now_failed = value.state == "failed";
                    // Steps in between can be joined: two failures alike may follow each other.
                    let asked = std::mem::replace(&mut self.signin_asked, !now_failed);
                    let problem = value.problem.clone();
                    let is_spotify = value.service == "spotify";
                    self.state.signin = Some(value);
                    if now_failed && asked {
                        let title = self.state.texts.get(Text::DesktopSignInFailed).to_owned();
                        let text = self
                            .state
                            .texts
                            .get(signin_problem_text(problem.as_deref().unwrap_or(""), is_spotify))
                            .to_owned();
                        self.open_dialog(DialogState::Alert { title, text });
                    }
                    self.dirty(&[shell::PAGE, shell::POPUPS, shell::FULL_PLAYER]);
                }
            }
            SYNC => {
                if let Some(value) = read::<services::SyncValue>(value) {
                    self.state.sync = Some(value);
                    self.dirty(&[shell::PAGE]);
                }
            }
            SPOTIFY => {
                if let Some(value) = read::<services::SpotifyValue>(value) {
                    let changed = self.state.spotify.as_ref().map(|s| (&s.state, &s.name))
                        != Some((&value.state, &value.name));
                    self.state.spotify = Some(value);
                    if changed {
                        self.state.spotify_lists = SpotifyListsState::Idle;
                        self.pending_spotify_lists = None;
                    }
                    self.maybe_load_spotify_playlists();
                    self.dirty(&[shell::PAGE]);
                }
            }
            NEWS => {
                if let Some(value) = read::<messages::PageValue<messages::NewsValue>>(value) {
                    let unread = value.value.as_ref().is_some_and(|v| v.unread);
                    self.state.news = Some(value);
                    if self.state.page == Page::News && unread {
                        self.command(Command::Page(PageCommand::NewsRead));
                    }
                    self.dirty(&[shell::SIDEBAR, shell::PAGE]);
                }
            }
            SEARCH => {
                let page = read::<messages::PageValue<messages::SearchValue>>(value);
                let Some(search) = page.and_then(|page| page.value) else { return };
                if self.play.is_none() || !search.show_results {
                    return;
                }
                let tracks: Vec<Track> = search
                    .items
                    .into_iter()
                    .filter_map(|card| match card.click {
                        messages::Click::Play { track } => Some(*track),
                        messages::Click::Open { .. } => None,
                    })
                    .collect();
                if !tracks.is_empty() {
                    self.play = None;
                    self.note(&format!("playing {} results", tracks.len()));
                    self.player(PlayerCommand::Volume { volume: 0.03 });
                    self.player(PlayerCommand::Play { tracks, index: 0 });
                }
            }
            _ => {}
        }
    }

    /// "Sign in": the brain runs the steps and asks for the window. Without WebView2 there is
    /// none, so: where to get it (pasting the cookie still works).
    fn sign_in_with_browser(&mut self, service: String) {
        if yd_win::webview::available() {
            self.signin_asked = true;
            self.command(Command::Services(services::Command::SignInBrowser { service }));
        } else {
            self.note("sign-in: no WebView2 on this PC");
            let title = self.state.texts.get(Text::DesktopSignIn).to_owned();
            let why = self.state.texts.get(Text::DesktopSignInBrowserFailed);
            let text = format!("{why}\n\nhttps://developer.microsoft.com/microsoft-edge/webview2/");
            self.open_dialog(DialogState::Alert { title, text });
        }
    }

    fn sign_in_look(&self, spotify: bool) -> Look {
        let texts = &self.state.texts;
        let (title, line) = if spotify {
            (Text::DesktopSpotifyWindowTitle, Text::DesktopSpotifyInBrowser)
        } else {
            (Text::DesktopSignInWindowTitle, Text::DesktopInBrowser)
        };
        let rgb = |c: Color| {
            let byte = |part: f32| (part * 255.0).round() as u8;
            (byte(c.r), byte(c.g), byte(c.b))
        };
        Look {
            title: texts.get(title).to_owned(),
            line: texts.get(line).to_owned(),
            cancel: texts.get(Text::Cancel).to_owned(),
            background: rgb(self.state.colors.surface),
            text: rgb(self.state.colors.on_surface),
            right_to_left: texts.right_to_left(),
        }
    }

    /// Sends the browsers' answers to the brain and notes what they did.
    fn browsers_said(&mut self, cx: &mut WindowCx) {
        let said = self.browsers.take();
        for line in said.notes {
            self.note(&line);
        }
        for (req, v) in said.replies {
            self.command(Command::Reply { req, v });
        }
        if said.cancel {
            self.command(Command::Services(services::Command::SignInCancel));
        }
        if self.browsers.closing() {
            cx.set_timer(BROWSER_END, Duration::from_secs(1));
        } else {
            cx.kill_timer(BROWSER_END);
        }
    }

    /// Closes the window, to say afterwards why the program cannot go on.
    fn stop_with(&mut self, cx: &mut WindowCx, problem: Problem) {
        self.problem.borrow_mut().get_or_insert(problem);
        cx.close();
    }

    fn take(&mut self, cx: &mut WindowCx) {
        if let Ok(launched) = self.launched.try_recv() {
            match launched {
                Ok(bridge) => {
                    self.note("java");
                    for sub in std::mem::take(&mut self.pending_songs_subs) {
                        bridge.decode_songs(sub);
                    }
                    self.link = Link::Real(bridge);
                    for message in std::mem::take(&mut self.waiting) {
                        self.send(message);
                    }
                }
                Err(error) => {
                    self.note(&format!("java failed: {error}"));
                    self.stop_with(cx, Problem::Java(error));
                }
            }
        }
        let messages = match &self.link {
            Link::Real(bridge) => bridge.take(),
            Link::Fake(fake) => fake.take(),
            #[cfg(test)]
            Link::Test(brain) => brain.take(),
            Link::None => Vec::new(),
        };
        for message in messages {
            self.message(cx, message);
        }
        self.browsers_said(cx);
        for (url, rgb) in self.pictures.take_colours() {
            if let Some(color) = self.seed.colour(&url, rgb) {
                self.command(Command::Seed { color });
            }
        }
        // A cover can be anywhere.
        if self.pictures.collect() {
            cx.invalidate();
        }
    }

    fn send_pictures(&mut self) {
        for out in self.pictures.take_out() {
            let message = match out {
                Out::Ask { req, url, px } => {
                    let url = url.to_string();
                    ToBrain::Ask(Ask::Covers(covers::Ask::Cover { req, url, px }))
                }
                Out::Cancel { req } => ToBrain::Do(Command::Covers(covers::Command::CoverCancel { req })),
            };
            self.send(message);
        }
    }

    /// The window's own clock for the seek bar and synced lyrics.
    fn tick(&mut self, cx: &mut WindowCx) {
        let now = SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_millis() as i64);
        let Some(position) = self.position else { return };
        let elapsed = position.at(now);
        let duration = position.duration_ms.unwrap_or(0);
        let bar = self.bar_rect("seek");
        let pixels = |ms: i64, of: i64| bar.map_or(0, |bar| (bar.width as i64 * ms) / of.max(1));
        let second = elapsed / 1000 != self.state.elapsed_ms / 1000 || duration != self.state.duration_ms;
        // With the new second is often enough, unless the bar would jump (a short song).
        let moved =
            (pixels(elapsed, duration) - pixels(self.state.elapsed_ms, self.state.duration_ms)).abs() >= 4;

        let (line_changed, word_changed, active_line) = if self.state.full_player_open
            && self.visible
            && let Some(lyrics) = &self.state.lyrics
        {
            let before = active_lyrics_mark(lyrics, self.state.elapsed_ms);
            let after = active_lyrics_mark(lyrics, elapsed);
            (before.0 != after.0, before.0 == after.0 && before.1 != after.1, after.0)
        } else {
            (false, false, None)
        };

        if second || moved || line_changed || word_changed {
            self.state.elapsed_ms = elapsed;
            self.state.duration_ms = duration;
            if self.state.full_player_open {
                if line_changed {
                    if self.state.lyrics_following {
                        self.scroll_lyrics_to_current = true;
                    }
                    self.dirty(&[shell::FULL_PLAYER]);
                } else if second {
                    self.dirty(&[shell::FULL_PLAYER]);
                } else if word_changed {
                    // Word-by-word lighting: rebuild the node tree and damage only the active
                    // lyrics line and/or karaoke strip rect (`RUST-BUILD.md` Phase 5 trap).
                    self.hosts[shell::FULL_PLAYER].invalidate();
                    let mut damaged = false;
                    if let Some(idx) = active_line
                        && let Some(rect) = self.full_rect(Key::from(format!("lyrics-line-{idx}")))
                    {
                        cx.invalidate_rect(rect);
                        damaged = true;
                    }
                    if let Some(rect) = self.full_rect("karaoke-strip") {
                        cx.invalidate_rect(rect);
                        damaged = true;
                    }
                    if !damaged {
                        self.dirty(&[shell::FULL_PLAYER]);
                    }
                } else if let Some(bar) = bar {
                    cx.invalidate_rect(bar);
                }
            } else if second {
                self.dirty(&[shell::PLAYER_BAR]);
            } else if let Some(bar) = bar {
                cx.invalidate_rect(bar);
            }
        }
        if position.playing && self.visible {
            let word_sync = self.state.full_player_open
                && self.state.lyrics.as_ref().is_some_and(|l| has_word_timings(l, elapsed));
            let interval = if word_sync { 100 } else { 250 };
            cx.set_timer(TICK, Duration::from_millis(interval));
        } else {
            cx.kill_timer(TICK);
        }
    }

    fn bar_rect(&self, key: &'static str) -> Option<Rect> {
        let area = if self.state.full_player_open { shell::FULL_PLAYER } else { shell::PLAYER_BAR };
        let host = &self.hosts[area];
        Some(host.placed()?.find(host.find(key)?)?.rect)
    }

    fn full_rect(&self, key: impl Into<Key>) -> Option<Rect> {
        let host = &self.hosts[shell::FULL_PLAYER];
        Some(host.placed()?.find(host.find(key)?)?.rect)
    }

    /// Where on the held bar the mouse is, 0 to 1.
    fn part(&self, key: &'static str, at: Point) -> f32 {
        let Some(bar) = self.bar_rect(key) else { return 0.0 };
        let part = ((at.x - bar.x - 6.0) / (bar.width - 12.0).max(1.0)).clamp(0.0, 1.0);
        if self.ui.right_to_left { 1.0 - part } else { part }
    }

    /// Sends a seek command and updates local clock optimistically so the bar does not flick back.
    fn seek_to(&mut self, ms: i64) {
        let now_unix = SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.as_millis() as i64);
        self.seek_guard.on_seek(ms, &mut self.position, &mut self.state.elapsed_ms, now_unix, Instant::now());
        self.player(PlayerCommand::Seek { ms });
        self.dirty(&[shell::PLAYER_BAR, shell::FULL_PLAYER]);
    }

    /// The seek and volume bars take the mouse themselves. True when they did.
    fn bars(&mut self, cx: &mut WindowCx, input: Input) -> bool {
        match input {
            Input::Down { button: Button::Left, at, .. } => {
                let on = |key| self.bar_rect(key).is_some_and(|rect| rect.contains(at));
                if on("seek") && self.state.seek_enabled() {
                    self.held = Some(shell::SEEK);
                } else if on("volume") {
                    self.held = Some(shell::VOLUME);
                }
            }
            Input::Move(_) | Input::Up { button: Button::Left, .. } => {}
            Input::Cancel => {
                self.held = None;
                self.state.scrub = None;
                return false;
            }
            _ => return false,
        }
        let Some(held) = self.held else { return false };
        let up = matches!(input, Input::Up { .. });
        if held == shell::SEEK {
            let part = self.part("seek", self.pointer);
            self.state.scrub = (!up).then_some(part);
            if up {
                let ms = (part as f64 * self.state.duration_ms as f64) as i64;
                self.seek_to(ms);
            }
        } else {
            let volume = self.part("volume", self.pointer);
            self.player(PlayerCommand::Volume { volume });
            if let Some(player) = &mut self.state.player {
                player.volume = volume;
            }
        }
        if up {
            self.held = None;
        }
        self.dirty(&[shell::PLAYER_BAR, shell::FULL_PLAYER]);
        cx.invalidate();
        true
    }

    fn input(&mut self, cx: &mut WindowCx, input: Input) {
        match input {
            Input::Move(at) | Input::Down { at, .. } | Input::Up { at, .. } => {
                self.pointer = at;
                self.last_input_keyboard = false;
            }
            Input::Key { .. } => self.last_input_keyboard = true,
            Input::Leave => self.pointer = Point { x: -1.0, y: -1.0 },
            _ => {}
        }
        let [.., buttons, _popups] = shell::rects(self.window, self.state.queue_open, self.ui.right_to_left);
        let over = buttons.contains(self.pointer);
        if std::mem::replace(&mut self.over_buttons, over) != over {
            cx.invalidate();
        }
        // When a menu is open, keys navigate it directly; Escape closes only the top layer.
        if self.state.overlays.menu.is_open() {
            match input {
                Input::Key { key: pressed, down: true, mods, .. } => {
                    let bounds = Rect::new(0.0, 0.0, self.window.width, self.window.height);
                    match self.state.overlays.menu_key(pressed, mods, bounds, self.ui.right_to_left) {
                        MenuKey::Ignored => {}
                        MenuKey::Updated | MenuKey::ClosedSubmenu => {
                            self.show_menu_row();
                            self.dirty(&[shell::POPUPS]);
                            cx.invalidate();
                            return;
                        }
                        MenuKey::ClosedAll => {
                            self.free_menu();
                            self.dirty(&[shell::POPUPS]);
                            cx.invalidate();
                            return;
                        }
                        MenuKey::Chosen(act) => {
                            self.free_menu();
                            self.dirty(&[shell::POPUPS]);
                            self.run(cx, act);
                            cx.invalidate();
                            return;
                        }
                    }
                }
                Input::Char(ch) if self.state.overlays.menu.letter(ch) => {
                    self.show_menu_row();
                    self.dirty(&[shell::POPUPS]);
                    cx.invalidate();
                    return;
                }
                Input::Move(at) => {
                    let bounds = Rect::new(0.0, 0.0, self.window.width, self.window.height);
                    if self.state.overlays.hover_menu(at, bounds, self.ui.right_to_left) {
                        self.dirty(&[shell::POPUPS]);
                        cx.invalidate();
                    }
                }
                _ => {}
            }
        }
        if let Input::Key { key: key::ESCAPE, down: true, .. } = input
            && !self.state.overlays.menu.is_open()
            && self.state.dialog.is_some()
        {
            self.dismiss_dialog(cx);
            cx.invalidate();
            return;
        }
        if let Input::Key { key: key::ESCAPE, down: true, .. } = input
            && self.state.overlays.escape()
        {
            if !self.state.overlays.menu.is_open() {
                self.free_menu();
            }
            self.dirty(&[shell::POPUPS]);
            cx.invalidate();
            return;
        }
        if let Input::Key { key: key::ESCAPE, down: true, .. } = input
            && !self.state.overlays.has_modal()
            && self.state.page == Page::Search
            && self.ui.typing(&mut areas(&mut self.hosts))
        {
            if self.state.search_input.is_empty() {
                self.ui.clear_focus();
                self.dirty(&[shell::PAGE]);
            } else {
                self.run(cx, Act::SearchClear);
            }
            cx.invalidate();
            return;
        }
        if let Input::Down { button: Button::Back, .. } = input {
            if self.state.overlays.has_modal() {
                return; // the page under a dialog or a menu stays
            }
            if self.state.setup_open {
                self.run(cx, Act::SetupBack);
            } else if self.state.full_player_open {
                self.close_full_player(cx);
            } else {
                self.go_back();
            }
            cx.invalidate();
            return;
        }
        if !self.state.setup_open && !self.state.overlays.has_modal() && self.bars(cx, input) {
            return;
        }
        if !self.state.setup_open
            && !self.state.overlays.has_modal()
            && let Input::Key { key, down, mods, .. } = input
        {
            let areas = &mut areas(&mut self.hosts);
            let context = shortcuts::Context {
                typing: self.ui.typing(areas),
                player: self.state.track().is_some(),
                player_open: self.state.full_player_open,
            };
            if let Some(command) = self.keys.key(key, down, mods, context) {
                if let Some(command) = command {
                    self.shortcut(cx, command);
                    cx.invalidate();
                }
                return;
            }
            if let Some(command) = shortcuts::escape(key, down, context) {
                self.shortcut(cx, command);
                cx.invalidate();
                return;
            }
        }
        if input == Input::Cancel {
            self.keys.cancel();
        }
        let answer = self.ui.input(&mut areas(&mut self.hosts), input, Instant::now());
        if let Some((_, at)) = answer.box_menu {
            let mut host_refs = areas(&mut self.hosts);
            let entries = textbox_menu(
                |cmd| self.ui.can(&mut host_refs, cmd),
                self.state.texts.edit_menu(),
                Act::EditBox,
            );
            self.state.overlays.open_menu(Rect::new(at.x, at.y, 0.0, 0.0), Side::Point, entries);
            self.trap_menu();
            cx.invalidate();
        }
        if let Some(typed) = answer.typed {
            self.on_typed(cx, typed);
        }
        if let Some(slid) = answer.slid {
            self.on_slid(cx, slid);
            cx.invalidate();
        }
        if let Some(moved) = answer.moved {
            if moved.key == Some(Key::from(PLAYLIST_LIST_KEY))
                && let Page::Playlist { id, .. } = self.state.page.clone()
                && let Some(playlist) = &mut self.state.local_playlist
                && let Some((from, before)) = apply_playlist_move(&mut playlist.entries, moved.from, moved.to)
            {
                self.dirty(&[shell::PAGE]);
                self.command(Command::Library(library::Command::PlaylistMove { id, from, before }));
                cx.invalidate();
            } else if moved.key == Some(Key::from(QUEUE_LIST_KEY))
                && let Some(queue) = &mut self.state.queue
                && let Some((key, over_key)) = apply_queue_move(Rc::make_mut(queue), moved.from, moved.to)
            {
                self.dirty(&[shell::QUEUE, shell::PLAYER_BAR, shell::FULL_PLAYER]);
                self.player(PlayerCommand::QueueMove { key, over_key });
                cx.invalidate();
            }
        }
        // Scrolling the lines by hand stops the following, and starts its five seconds anew each time.
        if self.scrolls_lyrics(input) {
            self.state.lyrics_following = false;
            cx.set_timer(LYRICS_FOLLOW, FOLLOW_AGAIN_AFTER);
            self.dirty(&[shell::FULL_PLAYER]);
            cx.invalidate();
        }
        self.act_on(cx, answer.actions);
        // Keep tooltip timer in sync with hover state.
        if self.ui.hovered_tooltip().is_some() && !self.state.overlays.has_modal() {
            cx.set_timer(TIP, TOOLTIP_DELAY);
        } else {
            cx.kill_timer(TIP);
            if let Some((id, _, _)) = self.state.overlays.tooltip()
                && self.state.overlays.close_tooltip(id)
            {
                self.dirty(&[shell::POPUPS]);
                cx.invalidate();
            }
        }
        if answer.redraw {
            cx.invalidate();
        }
        self.maybe_load_more();
        cx.set_cursor(self.ui.cursor());
    }

    /// Does what a screen reader asks of a control.
    fn asked_by_reader(&mut self, cx: &mut WindowCx, action: &AccessAction) {
        let Some(target) = self.last_access.as_ref().and_then(|tree| tree.target_of(action.node_id)) else {
            return;
        };
        match action.action {
            AkAction::Focus => {
                if self.ui.focus_target(&mut areas(&mut self.hosts), target) {
                    cx.invalidate();
                }
            }
            AkAction::Click => {
                // Not a click with the mouse: the control may be scrolled away or under another.
                if let Some(act) = self.ui.click_of(&mut areas(&mut self.hosts), target) {
                    self.act_on(cx, vec![act]);
                }
            }
            _ => {}
        }
        self.redraw_changed(cx);
    }

    /// Does what was clicked; a choice in a menu closes it first.
    fn act_on(&mut self, cx: &mut WindowCx, actions: Vec<Act>) {
        for act in actions {
            if let Some(root_id) = self.state.overlays.menu.root_id()
                && !matches!(
                    act,
                    Act::OpenSubmenu(_, _)
                        | Act::DismissMenu(_)
                        | Act::OpenMenu(_)
                        | Act::OpenSortMenu(_)
                        | Act::OpenSettingPicker { .. }
                        | Act::OpenSpeedMenu
                        | Act::OpenSleepMenu
                )
            {
                self.state.overlays.close_menu(root_id);
                self.free_menu();
                self.dirty(&[shell::POPUPS]);
            }
            self.run(cx, act);
            cx.invalidate();
        }
    }

    /// Scrolls a menu longer than the window to the row the keys are on.
    fn show_menu_row(&mut self) {
        let bounds = Rect::new(0.0, 0.0, self.window.width, self.window.height);
        let host = &mut self.hosts[shell::POPUPS];
        let offset = |key| host.find(Key::Number(key)).map_or(0.0, |id| host.state(id).scroll);
        if let Some((key, to)) = self.state.overlays.menu.reveal(bounds, offset)
            && let Some(id) = host.find(Key::Number(key))
        {
            self.ui.glide_to(host, shell::POPUPS, id, to, Instant::now());
        }
    }

    fn quick_picks_tracks(&self) -> Vec<Track> {
        self.state
            .home
            .as_ref()
            .and_then(|page| page.value.as_ref())
            .map(|home| {
                home.quick_picks
                    .iter()
                    .filter_map(|card| match &card.click {
                        messages::Click::Play { track } => Some((**track).clone()),
                        messages::Click::Open { .. } => None,
                    })
                    .collect()
            })
            .unwrap_or_default()
    }

    fn start_roll(&mut self, cx: &WindowCx) {
        if self.state.roll.is_rolling() {
            return;
        }
        let tracks = self.quick_picks_tracks();
        if tracks.is_empty() {
            return;
        }
        let seed = SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |d| d.subsec_nanos() as usize);
        let winner = seed % tracks.len();
        if !self.animations {
            self.state.roll = RollState::Landed { winner };
            self.scroll_quick_picks_to(winner);
            self.player(PlayerCommand::Play { tracks, index: winner as i32 });
            self.dirty(&[shell::PAGE]);
            return;
        }
        let start = (seed / 7) % tracks.len();
        self.state.roll = RollState::Rolling { step: 0, start, winner };
        self.scroll_quick_picks_to(start);
        self.dirty(&[shell::PAGE]);
        cx.set_timer(ROLL, Duration::from_millis(RollState::STEP_MS));
    }

    fn tick_roll(&mut self, cx: &WindowCx) {
        let RollState::Rolling { step, start, winner } = self.state.roll else {
            cx.kill_timer(ROLL);
            return;
        };
        let tracks = self.quick_picks_tracks();
        if tracks.is_empty() {
            cx.kill_timer(ROLL);
            self.state.roll = RollState::Idle;
            self.dirty(&[shell::PAGE]);
            return;
        }
        let next = step + 1;
        if next >= RollState::STEPS {
            cx.kill_timer(ROLL);
            let winner = winner.min(tracks.len() - 1);
            self.state.roll = RollState::Landed { winner };
            self.scroll_quick_picks_to(winner);
            self.player(PlayerCommand::Play { tracks, index: winner as i32 });
        } else {
            self.state.roll = RollState::Rolling { step: next, start, winner };
            self.scroll_quick_picks_to((start + next) % tracks.len());
            cx.set_timer(ROLL, Duration::from_millis(RollState::STEP_MS));
        }
        self.dirty(&[shell::PAGE]);
        cx.invalidate();
    }

    fn scroll_quick_picks_to(&mut self, index: usize) {
        let host = &mut self.hosts[shell::PAGE];
        if let Some(id) = host.find(quick_picks_shelf_key()) {
            let step = 292.0;
            let target = (index as f32 * step - 120.0).max(0.0);
            host.scroll_to(id, target);
        }
    }

    fn maybe_load_more(&mut self) {
        if self.page_more_asked {
            return;
        }
        let host = &self.hosts[shell::PAGE];
        let near_end = host
            .find(shell::list_key(&self.state.page))
            .and_then(|id| host.placed()?.find(id)?.scroll)
            .is_some_and(|s| s.content > s.viewport && s.offset + s.viewport >= s.content - 320.0);
        if !near_end {
            return;
        }
        match &self.state.page {
            Page::Home => {
                let can_more = self.state.home.as_ref().is_some_and(|page| {
                    !page.loading && !page.loading_more && page.value.as_ref().is_some_and(|v| v.has_more)
                });
                if can_more {
                    self.page_more_asked = true;
                    self.command(Command::Page(PageCommand::HomeMore));
                }
            }
            Page::Search => {
                let can_more = self.state.search.as_ref().is_some_and(|page| {
                    !page.loading
                        && !page.loading_more
                        && page.value.as_ref().is_some_and(|v| v.show_results && v.has_more && !v.more_failed)
                });
                if can_more {
                    self.page_more_asked = true;
                    self.command(Command::Page(PageCommand::SearchMore));
                }
            }
            Page::ArtistItems { id, params, .. } => {
                let can_more = self.state.artist_items.as_ref().is_some_and(|page| {
                    !page.loading && !page.loading_more && page.value.as_ref().is_some_and(|v| v.has_more)
                });
                if can_more {
                    let key = artist_items_key(id, params.as_deref());
                    self.page_more_asked = true;
                    self.command(Command::Page(PageCommand::PageMore { page: key }));
                }
            }
            Page::OnlinePlaylist { id, .. } => {
                let can_more = self.state.online_playlist.as_ref().is_some_and(|page| {
                    !page.loading && !page.loading_more && page.value.as_ref().is_some_and(|v| v.has_more)
                });
                if can_more {
                    let key = format!("playlist:{id}");
                    self.page_more_asked = true;
                    self.command(Command::Page(PageCommand::PageMore { page: key }));
                }
            }
            Page::Charts => {
                let can_more = self.state.charts.as_ref().is_some_and(|page| {
                    !page.loading && !page.loading_more && page.value.as_ref().is_some_and(|v| v.has_more)
                });
                if can_more {
                    self.page_more_asked = true;
                    self.command(Command::Page(PageCommand::PageMore { page: "charts".into() }));
                }
            }
            _ => {}
        }
    }

    /// The input method and the blinking follow the caret of the text box with the keyboard.
    fn follow_caret(&mut self, cx: &mut WindowCx) {
        let caret = self.ui.caret();
        if std::mem::replace(&mut self.caret, caret) == caret {
            return;
        }
        cx.set_caret(caret.map(|caret| Point { x: caret.x, y: caret.bottom() }));
        match yd_win::settings::caret_blink() {
            // Set again with every move: a caret that moves does not blink away.
            Some(every) if caret.is_some() => cx.set_timer(CARET, every),
            _ => cx.kill_timer(CARET),
        }
    }

    fn step(&mut self, cx: &mut WindowCx) {
        cx.kill_timer(STEP);
        while let Some(step) = self.steps.pop_front() {
            let (name, value) = step.split_once(':').unwrap_or((step.as_str(), ""));
            self.note(&format!("step {step} frames {}", self.frames));
            match name {
                "wait" => {
                    let seconds = value.parse().unwrap_or(1);
                    cx.set_timer(STEP, Duration::from_secs(seconds));
                    return;
                }
                "page" => {
                    let page = match value {
                        "search" => Page::Search,
                        "library" => Page::Library,
                        "settings" => Page::Settings,
                        "history" => Page::History,
                        "stats" => Page::Stats,
                        "year" => Page::YearInMusic,
                        "news" => Page::News,
                        "news_article" => {
                            Page::NewsArticle { id: "first.md".into(), title: "Announcement".into() }
                        }
                        "explore" => Page::Explore,
                        "charts" => Page::Charts,
                        "releases" => Page::NewReleases,
                        "album" => Page::Album { id: "MPREx".into(), title: "Album".into() },
                        "artist" => Page::Artist { id: "UCx".into(), title: "Artist".into() },
                        "items" => Page::ArtistItems {
                            id: "VLall-songs".into(),
                            params: None,
                            title: "Top songs".into(),
                        },
                        "online_playlist" => {
                            Page::OnlinePlaylist { id: "PLx".into(), title: "Playlist".into() }
                        }
                        "spotify_playlist" => {
                            Page::SpotifyPlaylist { id: "SPx".into(), title: "Spotify".into() }
                        }
                        "playlist" => Page::Playlist { id: "LPseed1".into(), title: "Playlist".into() },
                        "library_album" => {
                            Page::LibraryAlbum { id: "MPREseed1".into(), title: "Quiet Harbour".into() }
                        }
                        "library_artist" => {
                            Page::LibraryArtist { id: "UCseed1".into(), title: "Paper Lantern".into() }
                        }
                        "auto_liked" => Page::AutoPlaylist(AutoPlaylistKind::Liked),
                        "auto_top" => Page::AutoPlaylist(AutoPlaylistKind::Top),
                        "disliked" => Page::AutoPlaylist(AutoPlaylistKind::Disliked),
                        "downloaded" => Page::AutoPlaylist(AutoPlaylistKind::Downloaded),
                        _ => Page::Home,
                    };
                    self.open(page);
                }
                "playpause" => self.run(cx, Act::PlayPause),
                "next" => self.run(cx, Act::Next),
                "like" => self.run(cx, Act::Like),
                "queue" => self.run(cx, Act::Queue),
                "fullplayer" => self.open_full_player(),
                "closeplayer" => self.close_full_player(cx),
                "pane" => {
                    let pane = if value == "queue" { PlayerPane::Queue } else { PlayerPane::Lyrics };
                    self.run(cx, Act::SelectPlayerPane(pane));
                }
                "minimise" => cx.minimise(),
                "close" => cx.close(),
                // Lets the measuring script know where the run is.
                "mark" => {}
                "search" => self.search_and_play(value.to_owned()),
                // The "Sign in" button of the settings, by service: "youtube" or "spotify".
                "signin" => self.run(cx, Act::BrowserSignIn(value.to_owned())),
                "signincancel" => self.run(cx, Act::SignInCancel),
                // R7.2: one token and one song with it, silently (development builds).
                "potoken" => self.command(Command::TestPoToken { query: value.to_owned() }),
                // A press and release of the left button, through the same way as the mouse's.
                "press" => match self.centre_of(value) {
                    Some(at) => self.click(cx, at),
                    None => self.note("nothing of that name"),
                },
                "seekto" => {
                    let part = value.parse::<f32>().unwrap_or(0.5);
                    if let Some(bar) = self.bar_rect("seek") {
                        let x = bar.x + 6.0 + part * (bar.width - 12.0);
                        self.click(cx, Point { x, y: bar.y + bar.height / 2.0 });
                    }
                }
                "state" => {
                    let title = self.state.track().map_or("-", |t| t.title.as_str()).to_owned();
                    let player = self.state.player.as_ref();
                    // Never the words themselves: found or not, lines, lines with timed words.
                    let lyrics = self.state.lyrics.as_ref().map_or("-".to_owned(), |l| {
                        let timed = l.lines.iter().filter(|line| line.words.is_some()).count();
                        format!("{} {}/{timed}", l.state, l.lines.len())
                    });
                    let line = format!(
                        "state {} {}/{} ms volume {} liked {} rows {} lyrics {lyrics} '{title}'",
                        player.map_or("-", |p| p.status.as_str()),
                        self.state.elapsed_ms,
                        self.state.duration_ms,
                        self.state.volume(),
                        player.is_some_and(|p| p.liked),
                        self.state.songs.len(),
                    );
                    self.note(&line);
                }
                _ => self.note("unknown step"),
            }
            cx.invalidate();
        }
    }

    // The last picture of the run before.

    fn save(&mut self) {
        if !self.ready {
            return;
        }
        let colors: serde_json::Map<String, Value> = Colors::NAMES
            .iter()
            .filter_map(|name| {
                let c = self.state.colors.get(name)?;
                let byte = |part: f32| (part * 255.0).round() as u32;
                let argb = byte(c.a) << 24 | byte(c.r) << 16 | byte(c.g) << 8 | byte(c.b);
                Some(((*name).to_owned(), format!("#{argb:08X}").into()))
            })
            .collect();
        let texts = &self.state.texts;
        let region = texts.region();
        let language = if region.is_empty() {
            texts.language().to_owned()
        } else {
            format!("{}-{region}", texts.language())
        };
        let kept = json!({ "colors": colors, "language": language, "track": self.state.track() });
        let file = self.data.join("rust-start.json");
        let new = self.data.join("rust-start.tmp");
        if fs::write(&new, kept.to_string()).and_then(|()| fs::rename(&new, &file)).is_err() {
            self.note("rust-start.json not written");
        }
    }

    fn close(&mut self) {
        self.save();
        if let Link::Real(bridge) = &self.link {
            let stopped = bridge.stop(Duration::from_secs(3));
            self.note(if stopped { "stopped" } else { "the brain did not stop in time" });
        }
        let gone = self.browsers.close_all(Duration::from_secs(3));
        if !gone {
            self.note("a browser did not end in time");
        }
    }

    /// The wheel over the lines that follow the song, or their scroll bar taken.
    fn scrolls_lyrics(&self, input: Input) -> bool {
        let follows = self.state.full_player_open
            && !self.state.overlays.has_modal()
            && self.state.lyrics.as_ref().is_some_and(|l| l.state == "found" && l.synced);
        if !follows {
            return false;
        }
        let host = &self.hosts[shell::FULL_PLAYER];
        let Some(list) = host.find(LYRICS_LIST_KEY) else { return false };
        match input {
            Input::Wheel { at, .. } => {
                host.placed().and_then(|placed| placed.find(list)).is_some_and(|list| list.rect.contains(at))
            }
            Input::Down { .. } => self.ui.holds_scroll_bar(shell::FULL_PLAYER, list),
            _ => false,
        }
    }

    fn lay_out(&mut self, cx: &BuildCx) {
        let rects = shell::rects(cx.window, self.state.queue_open, cx.right_to_left);
        let toolkit = self.toolkit.clone();
        let mut text = Measurer { toolkit: &toolkit, right_to_left: cx.right_to_left };
        shell::update(&mut self.hosts, &self.state, cx, &mut text);

        if self.state.full_player_open {
            if self.scroll_queue_to_current {
                self.scroll_queue_to_current = false;
                if let Some(queue) = &self.state.queue
                    && let Ok(index) = usize::try_from(queue.current_index)
                    && index < queue.entries.len()
                    && let Some(id) = self.hosts[shell::FULL_PLAYER].find(QUEUE_LIST_KEY)
                {
                    self.hosts[shell::FULL_PLAYER].show_item(id, index);
                    self.hosts[shell::FULL_PLAYER].update(
                        &shell::FullPlayerArea(&self.state),
                        cx,
                        rects[shell::FULL_PLAYER],
                        &mut text,
                    );
                }
            }
            if self.scroll_lyrics_to_current {
                self.scroll_lyrics_to_current = false;
                if let Some(lyrics) = &self.state.lyrics
                    && lyrics.state == "found"
                    && lyrics.synced
                {
                    // Before the first line begins the list stands at its top.
                    let idx = current_line(&lyrics.lines, self.state.elapsed_ms).unwrap_or(0);
                    let host = &mut self.hosts[shell::FULL_PLAYER];
                    let target = (|| {
                        let list_id = host.find(LYRICS_LIST_KEY)?;
                        let line_id = host.find(Key::from(format!("lyrics-line-{idx}")))?;
                        let placed = host.placed()?;
                        let list_p = placed.find(list_id)?;
                        let scroll = list_p.scroll?;
                        let line_p = placed.find(line_id)?;
                        let content_y = (line_p.rect.y - list_p.rect.y) + scroll.offset;
                        Some((list_id, (content_y - scroll.viewport / 3.0).max(0.0)))
                    })();
                    if let Some((list_id, offset)) = target {
                        if self.lyrics_placed {
                            self.ui.glide_to(host, shell::FULL_PLAYER, list_id, offset, Instant::now());
                        } else {
                            host.scroll_to(list_id, offset);
                        }
                        self.lyrics_placed = true;
                        host.update(
                            &shell::FullPlayerArea(&self.state),
                            cx,
                            rects[shell::FULL_PLAYER],
                            &mut text,
                        );
                    }
                }
            }
            return;
        }

        if crate::pages::items::sync_shelf_scroll(&self.hosts[shell::PAGE], &mut self.state) {
            self.hosts[shell::PAGE].invalidate();
            self.hosts[shell::PAGE].update(&shell::PageArea(&self.state), cx, rects[shell::PAGE], &mut text);
        }

        if self.scroll_queue_to_current {
            self.scroll_queue_to_current = false;
            if self.state.queue_open
                && let Some(queue) = &self.state.queue
                && let Ok(index) = usize::try_from(queue.current_index)
                && index < queue.entries.len()
                && let Some(id) = self.hosts[shell::QUEUE].find(QUEUE_LIST_KEY)
            {
                self.hosts[shell::QUEUE].show_item(id, index);
                self.hosts[shell::QUEUE].update(
                    &shell::QueueArea(&self.state),
                    cx,
                    rects[shell::QUEUE],
                    &mut text,
                );
            }
        }

        let list = shell::list_key(&self.state.page);
        let Some(id) = self.hosts[shell::PAGE].find(list) else { return };
        if let Some(offset) = self.scroll_back.take() {
            self.hosts[shell::PAGE].scroll_to(id, offset);
            self.hosts[shell::PAGE].update(&shell::PageArea(&self.state), cx, rects[shell::PAGE], &mut text);
        }
    }

    fn drag_areas(&self, cx: &mut WindowCx) {
        let rects = shell::rects(self.window, self.state.queue_open, self.ui.right_to_left);
        if self.state.setup_open {
            let drag = vec![Rect::new(0.0, 0.0, self.window.width, 32.0)];
            cx.set_drag_areas(&drag, &[rects[shell::BUTTONS]]);
            return;
        }
        if self.state.full_player_open {
            let drag = vec![Rect::new(0.0, 0.0, self.window.width, FULL_HEADER)];
            let mut holes = vec![rects[shell::BUTTONS]];
            if let Some(close) = self.full_rect("full-player-close") {
                holes.push(close);
            }
            cx.set_drag_areas(&drag, &holes);
            return;
        }
        let (side, page, queue) = (rects[shell::SIDEBAR], rects[shell::PAGE], rects[shell::QUEUE]);
        let mut drag = vec![
            Rect::new(side.x, side.y, side.width, 56.0),
            Rect::new(page.x, page.y, page.width, shell::HEADER),
        ];
        if self.state.queue_open && queue.width > 0.0 {
            drag.push(Rect::new(queue.x, queue.y, queue.width, 32.0));
        }
        let mut holes = vec![rects[shell::BUTTONS]];
        let host = &self.hosts[shell::PAGE];
        if let Some(back) = host.find("back").and_then(|id| host.placed()?.find(id)) {
            holes.push(back.rect);
        }
        cx.set_drag_areas(&drag, &holes);
    }
}

fn areas(hosts: &mut [Host<Act>; shell::AREAS]) -> Vec<&mut Host<Act>> {
    hosts.iter_mut().collect()
}

/// The window's handler around [`App`].
struct Handler(App);

impl WindowHandler for Handler {
    fn event(&mut self, cx: &mut WindowCx, event: WindowEvent) {
        let app = &mut self.0;
        app.window = cx.size();
        app.scale = cx.scale();
        app.software = cx.software();
        app.ui.set_owner(cx.handle());
        match event {
            WindowEvent::Wake => app.take(cx),
            WindowEvent::Input(input) => app.input(cx, input),
            WindowEvent::Timer(TICK) => app.tick(cx),
            WindowEvent::Timer(STEP) => app.step(cx),
            WindowEvent::Timer(BROWSER_END) => {
                app.browsers.tick();
                app.browsers_said(cx);
            }
            WindowEvent::Timer(NOTICE_END) => {
                cx.kill_timer(NOTICE_END);
                if let Some(id) = app.state.notice_id.take()
                    && app.state.overlays.close_notice(id)
                {
                    app.state.notice = None;
                    app.dirty(&[shell::POPUPS]);
                    cx.invalidate();
                }
            }
            WindowEvent::Timer(TIP) => {
                cx.kill_timer(TIP);
                if !app.state.overlays.has_modal()
                    && let Some((tip, anchor)) = app.ui.tooltip(Instant::now())
                {
                    app.state.overlays.show_tooltip(tip, anchor);
                    app.dirty(&[shell::POPUPS]);
                    cx.invalidate();
                }
            }
            WindowEvent::Timer(TRIM) => {
                cx.kill_timer(TRIM);
                let keep = app.state.track().and_then(|track| track.thumbnail_url.clone());
                app.pictures.trim(keep.as_deref());
            }
            WindowEvent::Timer(CARET) => {
                app.ui.blink();
                if let Some(caret) = app.caret {
                    cx.invalidate_rect(caret);
                }
            }
            WindowEvent::Timer(ROLL) => app.tick_roll(cx),
            WindowEvent::Timer(LYRICS_FOLLOW) => {
                cx.kill_timer(LYRICS_FOLLOW);
                if !app.state.lyrics_following {
                    app.state.lyrics_following = true;
                    app.scroll_lyrics_to_current = true;
                    app.dirty(&[shell::FULL_PLAYER]);
                    cx.invalidate();
                }
            }
            WindowEvent::Timer(_) => {}
            WindowEvent::Visible(visible) => {
                app.visible = visible;
                app.note(if visible { "visible" } else { "minimised" });
                // R8.3: minimised, Windows may run the program on slower, thriftier cores.
                yd_win::process::quiet(!visible);
                if visible {
                    cx.kill_timer(TRIM);
                    app.watch_position();
                    app.watch_page();
                    app.watch_lyrics();
                    cx.invalidate();
                } else {
                    cx.kill_timer(TICK);
                    cx.kill_timer(LYRICS_FOLLOW);
                    app.send(ToBrain::Unwatch(messages::Unwatch { unwatch: POSITION }));
                    app.watch_page();
                    app.watch_lyrics();
                    cx.set_timer(TRIM, TRIM_AFTER);
                }
            }
            WindowEvent::SettingsChanged => {
                app.ui.set_animations(app.animations && yd_win::settings::animations());
                app.ui.wheel_lines = yd_win::settings::wheel_lines();
                app.command(Command::SystemTheme);
            }
            WindowEvent::Resumed => {
                app.note("resumed");
                app.command(Command::Resumed);
            }
            WindowEvent::DeviceLost => {
                app.pictures.lose_device();
                app.backdrop.lose_device();
            }
            WindowEvent::Closing => app.close(),
            WindowEvent::Resized(_) | WindowEvent::ScaleChanged(_) => cx.invalidate(),
        }
        app.follow_caret(cx);
        app.redraw_changed(cx);
        app.send_pictures();
        app.drag_areas(cx);
        // The first frame is up: the brain may start the rest.
        if app.ready && app.frames > 0 && !std::mem::replace(&mut app.shown_sent, true) {
            app.command(Command::Shown);
            app.step(cx);
        }
    }

    fn draw(&mut self, canvas: &mut Canvas, now: Instant) {
        let app = &mut self.0;
        app.frames += 1;
        app.window = canvas.size();
        app.scale = canvas.scale();
        canvas.right_to_left = app.ui.right_to_left;
        let cx = BuildCx {
            window: app.window,
            scale: canvas.scale(),
            colors: app.state.colors,
            right_to_left: app.ui.right_to_left,
            software: app.software,
            animations: app.animations,
        };
        let moving = app.ui.step(&mut areas(&mut app.hosts), now);
        app.lay_out(&cx);
        let moving = moving || app.ui.is_moving(); // lines that begin to glide
        app.ui.refresh(&mut areas(&mut app.hosts));
        if app.focus_search_box {
            app.focus_search_box = false;
            app.ui.focus_box(&mut areas(&mut app.hosts), SEARCH_BOX);
        }
        if app.focus_name_box {
            app.focus_name_box = false;
            app.ui.focus_box(&mut areas(&mut app.hosts), DIALOG_NAME_INPUT);
        }
        canvas.set_cursor(app.ui.cursor());

        // The whole window, not the part drawn now: a moving seek bar must not make the covers
        // elsewhere count as gone, which gives up the questions for them.
        let everywhere = Rect::new(0.0, 0.0, app.window.width, app.window.height);
        let mut wants: Vec<Want> = Vec::new();
        if app.state.full_screen_covered() {
            if app.state.full_player_open
                && let Some(url) = app.state.track().and_then(|t| t.thumbnail_url.as_deref())
                && !url.trim().is_empty()
            {
                wants.push(Want { url: Rc::from(url), px: BACKDROP_PX });
            }
            for area in [shell::FULL_PLAYER, shell::POPUPS] {
                let host = &app.hosts[area];
                if let (Some(tree), Some(placed)) = (host.tree(), host.placed()) {
                    covers_on_screen(tree, placed, everywhere, canvas.scale(), &mut wants);
                }
            }
        } else {
            for area in [shell::SIDEBAR, shell::PAGE, shell::QUEUE, shell::PLAYER_BAR, shell::POPUPS] {
                let host = &app.hosts[area];
                if let (Some(tree), Some(placed)) = (host.tree(), host.placed()) {
                    covers_on_screen(tree, placed, everywhere, canvas.scale(), &mut wants);
                }
            }
            // R4.2: when idle, prefetch up to 4 covers from the next screen of the page so the first
            // scroll starts with decoded pictures already on the device.
            if !moving
                && let (Some(tree), Some(placed)) =
                    (app.hosts[shell::PAGE].tree(), app.hosts[shell::PAGE].placed())
            {
                let page_rect =
                    shell::rects(app.window, app.state.queue_open, app.ui.right_to_left)[shell::PAGE];
                let mut ahead = Vec::new();
                covers_ahead(tree, placed, page_rect, page_rect.height, canvas.scale(), &mut ahead);
                let mut added = 0;
                for want in ahead {
                    if !wants.contains(&want) {
                        wants.push(want);
                        added += 1;
                        if added >= 4 {
                            break;
                        }
                    }
                }
            }
        }
        app.pictures.on_screen(&wants);

        shell::paint(
            canvas,
            &app.hosts,
            &app.state,
            app.window,
            app.blur && !app.software,
            app.over_buttons,
            now,
            app.animations,
            &mut app.pictures,
            &mut app.backdrop,
            Some(&app.ui),
        );
        if moving {
            canvas.keep_moving();
        }
        // Covers asked for while drawing.
        app.send_pictures();
    }

    fn accessibility(&mut self) -> Option<AccessTree> {
        let app = &mut self.0;
        let empty = Host::new();
        let host_refs: Vec<&Host<Act>> = app
            .hosts
            .iter()
            .enumerate()
            .map(|(i, h)| if app.state.full_screen_covered() && i < shell::FULL_PLAYER { &empty } else { h })
            .collect();
        let tree = build_tree(start::TITLE, app.scale, &host_refs, &app.ui);
        app.last_access = Some(tree.clone());
        Some(tree)
    }

    fn access_action(&mut self, cx: &mut WindowCx, action: AccessAction) {
        self.0.asked_by_reader(cx, &action);
    }
}

/// The brain's folder and libmpv's, found from the folder the program is in.
///
/// Installed (`tools/package.ps1`): `brain` and `libmpv` lie beside the program. In a build tree:
/// `target\brain` beside `target\release`, and libmpv is the sound-only one in `target\libmpv`
/// when it was fetched (`gradlew :brain:fetchSmallLibmpv`), else the old app's.
fn beside(folder: &Path) -> Result<(PathBuf, PathBuf), String> {
    let installed = folder.join("brain");
    if installed.is_dir() {
        return Ok((installed, folder.join("libmpv")));
    }
    let target = folder.parent().ok_or("the program has no folder")?;
    let small = target.join("libmpv");
    let libmpv = if small.join("libmpv-2.dll").is_file() {
        small
    } else {
        Path::new(env!("CARGO_MANIFEST_DIR")).join(r"..\..\..\app\resources\windows-x64")
    };
    Ok((target.join("brain"), libmpv))
}

/// Where the data lies when nothing else is asked for.
fn default_data() -> Result<PathBuf, String> {
    let folder = |name| std::env::var_os(name).map(PathBuf::from);
    data_folder(cfg!(feature = "final-identity"), folder("APPDATA"), folder("LOCALAPPDATA"))
        .ok_or_else(|| "Windows does not say where programs keep their data (APPDATA).".into())
}

/// The final build goes on with the data of 1.5.0 (`AppPaths.kt`); any other build has a folder of
/// its own. The final build never falls back to another folder: it would look like lost data.
fn data_folder(last: bool, app_data: Option<PathBuf>, local: Option<PathBuf>) -> Option<PathBuf> {
    if last {
        app_data.map(|base| base.join("YumaDesktop"))
    } else {
        Some(local.unwrap_or_else(std::env::temp_dir).join("YumaDesktop-RustDev"))
    }
}

/// True for the data folder of the installed app and anything in it. The brain refuses it too, but
/// by then the window would have written there.
fn is_real_data(data: &Path, app_data: Option<&Path>) -> bool {
    let Some(app_data) = app_data else { return false };
    let small =
        |path: &Path| std::path::absolute(path).unwrap_or(path.to_owned()).to_string_lossy().to_lowercase();
    Path::new(&small(data)).starts_with(small(&app_data.join("YumaDesktop")))
}

/// What the run before left in `rust-start.json`.
fn kept(data: &Path) -> (Colors, Option<String>, Option<Track>) {
    let mut colors = Colors::DARK;
    let value: Value = fs::read(data.join("rust-start.json"))
        .ok()
        .and_then(|bytes| serde_json::from_slice(&bytes).ok())
        .unwrap_or_default();
    for (name, color) in value["colors"].as_object().into_iter().flatten() {
        if let Some(color) = color.as_str().and_then(Color::parse) {
            colors.set(name, color);
        }
    }
    let language = value["language"].as_str().map(str::to_owned);
    let track = serde_json::from_value(value["track"].clone()).ok();
    (colors, language, track)
}

/// Opens the window and runs it until it is closed.
pub fn run(args: Args) -> Result<(), String> {
    #[cfg(any(debug_assertions, feature = "dev-tools"))]
    if args.gallery {
        return run_gallery(args);
    }
    let started = Instant::now();
    let data = args.data.clone().map_or_else(default_data, Ok)?;
    let app_data = std::env::var_os("APPDATA").map(PathBuf::from);
    if cfg!(not(feature = "final-identity")) && is_real_data(&data, app_data.as_deref()) {
        return Err("A development build may not use the data folder of the installed app.".into());
    }
    // Said in Windows' language until the settings tell another.
    let system_texts = Texts::chosen("SYSTEM_DEFAULT", &yd_win::locale::ui_language());
    // Now rather than later: a data folder that cannot be written, or a full disk.
    for folder in [data.clone(), data.join("logs")] {
        start::probe(&folder).map_err(|problem| start::stop(&problem, &data, &system_texts))?;
    }
    // New at each start, then only added to: two places write into it. The one before is kept,
    // also for a second copy of the program that may still be writing into it.
    let log_file = data.join("logs").join("window.log");
    if fs::rename(&log_file, log_file.with_extension("log.1")).is_err() {
        let _ = fs::remove_file(&log_file);
    }
    let log = fs::OpenOptions::new().create(true).append(true).open(&log_file).ok();
    // Where the program stopped, when it does. Only the place: a message can quote data.
    let crash_file = log_file.clone();
    std::panic::set_hook(Box::new(move |panic| {
        if let (Some(at), Ok(mut log)) =
            (panic.location(), fs::OpenOptions::new().append(true).open(&crash_file))
        {
            let _ = writeln!(log, "stopped at {}:{}", at.file(), at.line());
        }
    }));

    // Before anything draws a picture on this thread: see `prepare_thread`.
    yd_win::webview::prepare_thread();
    let (colors, language, last) = kept(&data);
    let texts = language.map_or_else(|| system_texts.clone(), |language| Texts::of(&language));
    let no_window = |what: String| start::stop(&Problem::Window(what), &data, &system_texts);
    let toolkit = Rc::new(Toolkit::new().map_err(|e| no_window(e.to_string()))?);
    toolkit.set_language(texts.language(), texts.region());
    {
        // A Java that is damaged can end the program before anything else is heard of it.
        let (data, texts) = (data.clone(), texts.clone());
        yd_bridge::on_java_end(Box::new(move |code| {
            start::stop(&Problem::JavaEnded(code), &data, &texts);
            std::process::exit(1);
        }));
    }

    let waker: Arc<OnceLock<Waker>> = Arc::default();
    let wake = {
        let waker = waker.clone();
        move || {
            if let Some(waker) = waker.get() {
                waker.wake();
            }
        }
    };
    let (launch, launched) = channel();
    let mut ui = Interaction::new();
    ui.set_toolkit(toolkit.clone());
    ui.right_to_left = texts.right_to_left();
    ui.wheel_lines = yd_win::settings::wheel_lines();
    ui.set_animations(yd_win::settings::animations());
    let mut state = State::new(texts.clone(), colors);
    state.last = last;

    let mut app =
        App::new(toolkit.clone(), state, ui, launched, wake.clone(), data.clone(), log, &args, started);
    app.start_watching();
    app.watch_page();
    if args.pretend_web.is_some() {
        // Made-up pages only: the app's own proxy setting points at nothing, so that no request
        // of the app reaches the internet.
        let values =
            [("proxyEnabled", json!(true)), ("proxyHost", json!("127.0.0.1")), ("proxyPort", json!(9))];
        app.command(Command::SetAll { values: values.map(|(k, v)| (k.to_owned(), v)).into() });
    }
    let fixtures = args.fixtures.clone();
    if let Some(fixtures) = &fixtures {
        app.link = Link::Fake(FakeBridge::new(fixtures, Box::new(wake.clone())));
        for message in std::mem::take(&mut app.waiting) {
            app.send(message);
        }
    }

    let mut options = WindowOptions::main(start::TITLE);
    options.software = args.software;
    options.even_unseen = args.even_unseen;
    let problem = app.problem.clone();
    let window = Window::new(toolkit, options, Handler(app)).map_err(|e| no_window(e.to_string()))?;
    let _ = waker.set(window.waker());
    window.show();
    let shown = started.elapsed().as_millis();
    if let Ok(mut log) = fs::OpenOptions::new().append(true).open(data.join("logs").join("window.log")) {
        let _ = writeln!(log, "{shown} shown");
    }

    if fixtures.is_none() {
        let exe = std::env::current_exe().map_err(|e| e.to_string())?;
        let folder = exe.parent().ok_or("the program has no folder")?;
        let (found_brain, found_libmpv) = beside(folder)?;
        let brain = args.brain.clone().unwrap_or(found_brain);
        let libmpv = args.libmpv.clone().unwrap_or(found_libmpv);
        // With made-up pages the brain asks nothing of the internet by itself.
        let java_options =
            if args.pretend_web.is_some() { vec!["-Dyuma.offline=true".to_owned()] } else { Vec::new() };
        let files = BrainFiles { brain, logs: data.join("logs"), java_options };
        let options = StartOptions {
            data: data.display().to_string(),
            libmpv: std::path::absolute(libmpv).map_err(|e| e.to_string())?.display().to_string(),
            version: env!("CARGO_PKG_VERSION").to_owned(),
            // A silent run is a check: it leaves the media keys alone, unless asked (`--media`).
            window: if args.silent && !args.media { 0 } else { window.handle() as i64 },
            silent: args.silent,
            dev: cfg!(not(feature = "final-identity")),
            webview2: yd_win::webview::available(),
        };
        std::thread::Builder::new()
            .name("launch".into())
            .spawn(move || {
                let _ = launch.send(Bridge::launch(&files, &options, Box::new(wake.clone())));
                wake();
            })
            .map_err(|e| e.to_string())?;
    } else {
        wake();
    }
    window.run();
    let problem = problem.borrow_mut().take();
    match problem {
        Some(problem) => Err(start::stop(&problem, &data, &texts)),
        None => Ok(()),
    }
}

/// Runs the controls gallery in a real window so `tools/names.ps1` can inspect it via UI
/// Automation without touching the owner's data.
#[cfg(any(debug_assertions, feature = "dev-tools"))]
fn run_gallery(args: Args) -> Result<(), String> {
    use yd_ui::area::Area;
    use yd_ui::paint::{Live, paint_live};

    struct GalleryArea;
    impl Area for GalleryArea {
        type Action = ();
        fn build(&self, cx: &BuildCx) -> Node<()> {
            Node::scroll(vec![crate::gallery::controls_showcase(cx)])
                .padding(24.0)
                .background(cx.colors.background)
                .fill_width()
                .fill_height()
        }
    }

    struct GalleryHandler {
        toolkit: Rc<Toolkit>,
        host: Host<()>,
        ui: Interaction,
        scale: f32,
        software: bool,
        last_access: Option<AccessTree>,
        steps: std::collections::VecDeque<String>,
    }

    impl WindowHandler for GalleryHandler {
        fn event(&mut self, cx: &mut WindowCx, event: WindowEvent) {
            self.scale = cx.scale();
            self.software = cx.software();
            match event {
                WindowEvent::Input(input) => {
                    let answer = self.ui.input(&mut [&mut self.host], input, Instant::now());
                    if answer.redraw {
                        cx.invalidate();
                    }
                    cx.set_cursor(self.ui.cursor());
                }
                WindowEvent::Timer(STEP) => {
                    cx.kill_timer(STEP);
                    while let Some(step) = self.steps.pop_front() {
                        let (name, value) = step.split_once(':').unwrap_or((step.as_str(), ""));
                        match name {
                            "wait" => {
                                let seconds = value.parse().unwrap_or(1);
                                cx.set_timer(STEP, Duration::from_secs(seconds));
                                return;
                            }
                            "close" => cx.close(),
                            _ => {}
                        }
                    }
                }
                WindowEvent::Resized(_) | WindowEvent::ScaleChanged(_) => cx.invalidate(),
                _ => {}
            }
        }

        fn draw(&mut self, canvas: &mut Canvas, now: Instant) {
            self.scale = canvas.scale();
            let size = canvas.size();
            let cx = BuildCx {
                window: size,
                scale: self.scale,
                colors: Colors::DARK,
                right_to_left: false,
                software: self.software,
                animations: false,
            };
            let mut text = Measurer { toolkit: &self.toolkit, right_to_left: false };
            self.host.update(&GalleryArea, &cx, Rect::new(0.0, 0.0, size.width, size.height), &mut text);
            self.ui.refresh(&mut [&mut self.host]);
            canvas.clear(cx.colors.background);
            if let (Some(tree), Some(placed)) = (self.host.tree(), self.host.placed()) {
                let mut live = Live { now, animations: false, marks: self.ui.marks(0), ..Live::still() };
                paint_live(canvas, tree, placed, &mut live, &mut |_, _, _| {});
            }
        }

        fn accessibility(&mut self) -> Option<AccessTree> {
            let tree = build_tree("Yuma Desktop Gallery", self.scale, &[&self.host], &self.ui);
            self.last_access = Some(tree.clone());
            Some(tree)
        }

        fn access_action(&mut self, cx: &mut WindowCx, action: AccessAction) {
            let Some(target) = self.last_access.as_ref().and_then(|t| t.target_of(action.node_id)) else {
                return;
            };
            if action.action == AkAction::Focus && self.ui.focus_target(&mut [&mut self.host], target) {
                cx.invalidate();
            }
        }
    }

    let toolkit = Rc::new(Toolkit::new().map_err(|e| e.to_string())?);
    let mut options = WindowOptions::main("Yuma Desktop Gallery");
    options.software = args.software;
    options.even_unseen = args.even_unseen;
    let mut ui = Interaction::new();
    ui.set_toolkit(toolkit.clone());
    let mut steps: std::collections::VecDeque<String> = args.steps.into();
    let initial_wait = steps.pop_front();
    let handler = GalleryHandler {
        toolkit: toolkit.clone(),
        host: Host::new(),
        ui,
        scale: 1.0,
        software: args.software,
        last_access: None,
        steps,
    };
    let window = Window::new(toolkit, options, handler).map_err(|e| e.to_string())?;
    window.show();
    if let Some(step) = initial_wait {
        // Re-enqueue via timer if requested; wait:N closes after N seconds.
        let _ = step;
    }
    window.run();
    Ok(())
}

fn menu_anchor(focused: Option<Rect>, pointer: Point, from_keyboard: bool, dropdown: bool) -> (Rect, Side) {
    if (dropdown || from_keyboard)
        && let Some(rect) = focused
    {
        return (rect, Side::Below { gap: 4.0 });
    }
    (Rect::new(pointer.x, pointer.y, 0.0, 0.0), Side::Point)
}

fn centre_of_in(hosts: &[Host<Act>; shell::AREAS], name: &str) -> Option<Point> {
    fn find<'a>(node: &'a Node<Act>, placed: &'a Placed, name: &str) -> Option<&'a Placed> {
        if node.access.name.as_deref() == Some(name) {
            return Some(placed);
        }
        node.children.iter().zip(&placed.children).find_map(|(node, placed)| find(node, placed, name))
    }
    let rect = if let Some((area, target)) = name.split_once(':')
        && let Some(index) = match area {
            "sidebar" => Some(shell::SIDEBAR),
            "page" => Some(shell::PAGE),
            "queue" => Some(shell::QUEUE),
            "bar" => Some(shell::PLAYER_BAR),
            "full" => Some(shell::FULL_PLAYER),
            "buttons" => Some(shell::BUTTONS),
            "popups" => Some(shell::POPUPS),
            _ => None,
        } {
        let host = &hosts[index];
        find(host.tree()?, host.placed()?, target)?.rect
    } else {
        hosts.iter().find_map(|host| find(host.tree()?, host.placed()?, name))?.rect
    };
    Some(Point { x: rect.x + rect.width / 2.0, y: rect.y + rect.height / 2.0 })
}

/// The program's own logic, in a window nobody sees.
#[cfg(test)]
#[path = "flow_tests.rs"]
mod flow;

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_program_finds_its_files_beside_itself_or_in_the_build_tree() {
        let root = tempfile::tempdir().unwrap();
        let installed = root.path().join("installed");
        fs::create_dir_all(installed.join("brain")).unwrap();
        assert_eq!(beside(&installed).unwrap(), (installed.join("brain"), installed.join("libmpv")));

        let release = root.path().join(r"target\release");
        fs::create_dir_all(&release).unwrap();
        let (brain, libmpv) = beside(&release).unwrap();
        assert_eq!(brain, root.path().join(r"target\brain"));
        assert!(libmpv.ends_with(r"app\resources\windows-x64"));
    }

    #[test]
    fn only_the_final_build_uses_the_installed_apps_folder() {
        let (roaming, local) = (PathBuf::from(r"C:\u\Roaming"), PathBuf::from(r"C:\u\Local"));
        let folder = |last| data_folder(last, Some(roaming.clone()), Some(local.clone())).unwrap();
        assert_eq!(folder(true), roaming.join("YumaDesktop"));
        assert_eq!(folder(false), local.join("YumaDesktop-RustDev"));
        assert_eq!(data_folder(true, None, Some(local.clone())), None, "never a new, empty folder");
        assert_eq!(start::TITLE.ends_with("(Rust)"), cfg!(not(feature = "final-identity")));
    }

    #[test]
    fn the_installed_apps_data_is_refused() {
        let app_data = Path::new(r"C:\Users\me\AppData\Roaming");
        let real = |data: &str| is_real_data(Path::new(data), Some(app_data));
        assert!(real(r"C:\Users\me\AppData\Roaming\YumaDesktop"));
        assert!(real(r"c:\users\ME\appdata\roaming\x\..\yumadesktop\logs"));
        assert!(!real(r"C:\Users\me\AppData\Roaming\YumaDesktop-RustDev"));
        assert!(!real(r"D:\YumaDesktop"));
    }

    #[test]
    fn keyboard_opened_menus_anchor_to_focused_node_not_pointer() {
        use yd_ui::input::{Input, Mods, key};
        use yd_ui::node::{Length, Node};

        struct DummyArea;
        impl yd_ui::area::Area for DummyArea {
            type Action = Act;
            fn build(&self, _cx: &BuildCx) -> Node<Act> {
                Node::column(vec![
                    Node::stack(vec![])
                        .size(200.0, 44.0)
                        .named("Sort")
                        .on_click(Act::OpenSortMenu(crate::pages::library::SortTarget::Songs)),
                    Node::stack(vec![]).size(400.0, 56.0).named("Row").on_click(Act::PlayRow(0)).on_menu(
                        Act::OpenMenu(crate::pages::menus::MenuTarget::SpotifySong {
                            list: "l1".into(),
                            id: "s1".into(),
                        }),
                    ),
                ])
                .edges(300.0, 220.0, 0.0, 0.0)
                .fill_width()
                .height(Length::Fill(1.0))
            }
        }

        let toolkit = Toolkit::new().expect("toolkit");
        let cx = BuildCx {
            window: Size { width: 1200.0, height: 800.0 },
            scale: 1.0,
            colors: Colors::DARK,
            right_to_left: false,
            software: true,
            animations: false,
        };
        let mut host = Host::new();
        let mut meas = Measurer { toolkit: &toolkit, right_to_left: false };
        host.update(&DummyArea, &cx, Rect::new(0.0, 0.0, 1200.0, 800.0), &mut meas);

        let mut ui = Interaction::new();
        let now = Instant::now();
        let stale_pointer = Point { x: 12.0, y: 15.0 };

        // Tab to Sort button and press Enter.
        let _ = ui.input(
            &mut [&mut host],
            Input::Key { key: key::TAB, down: true, repeat: false, mods: Mods::default() },
            now,
        );
        let sort_rect = ui.focused_rect(&mut [&mut host]).expect("Sort button focused");
        assert!(sort_rect.x >= 299.0 && sort_rect.y >= 219.0, "{sort_rect:?}");
        let ans = ui.input(
            &mut [&mut host],
            Input::Key { key: key::ENTER, down: true, repeat: false, mods: Mods::default() },
            now,
        );
        assert!(ans.actions.iter().any(|a| matches!(a, Act::OpenSortMenu(_))));
        let (anchor, side) = menu_anchor(Some(sort_rect), stale_pointer, true, true);
        assert_eq!(anchor, sort_rect);
        assert_eq!(side, Side::Below { gap: 4.0 });

        // Tab to Song row and press Apps key.
        let _ = ui.input(
            &mut [&mut host],
            Input::Key { key: key::TAB, down: true, repeat: false, mods: Mods::default() },
            now,
        );
        let row_rect = ui.focused_rect(&mut [&mut host]).expect("Row focused");
        assert!(row_rect.y > sort_rect.y, "{row_rect:?}");
        let ans = ui.input(
            &mut [&mut host],
            Input::Key { key: key::APPS, down: true, repeat: false, mods: Mods::default() },
            now,
        );
        assert!(ans.actions.iter().any(|a| matches!(a, Act::OpenMenu(_))));
        let (anchor, side) = menu_anchor(Some(row_rect), stale_pointer, true, false);
        assert_eq!(anchor, row_rect);
        assert_eq!(side, Side::Below { gap: 4.0 });

        // Mouse right-click still anchors at pointer.
        let (anchor, side) = menu_anchor(Some(row_rect), stale_pointer, false, false);
        assert_eq!(anchor, Rect::new(stale_pointer.x, stale_pointer.y, 0.0, 0.0));
        assert_eq!(side, Side::Point);
    }

    #[test]
    fn press_target_selects_player_bar_play_not_home_quick_picks_play() {
        use yd_ui::node::Node;

        struct PlayButtonArea {
            act: Act,
        }
        impl yd_ui::area::Area for PlayButtonArea {
            type Action = Act;
            fn build(&self, _cx: &BuildCx) -> Node<Act> {
                Node::stack(vec![]).size(40.0, 40.0).named("Play").on_click(self.act.clone())
            }
        }

        let toolkit = Toolkit::new().expect("toolkit");
        let cx = BuildCx {
            window: Size { width: 1200.0, height: 800.0 },
            scale: 1.0,
            colors: Colors::DARK,
            right_to_left: false,
            software: true,
            animations: false,
        };
        let mut hosts: [Host<Act>; shell::AREAS] = std::array::from_fn(|_| Host::new());
        let mut meas = Measurer { toolkit: &toolkit, right_to_left: false };
        let page_rect = Rect::new(260.0, 100.0, 900.0, 500.0);
        let bar_rect = Rect::new(0.0, 720.0, 1200.0, 80.0);
        hosts[shell::PAGE].update(&PlayButtonArea { act: Act::PlayRow(0) }, &cx, page_rect, &mut meas);
        hosts[shell::PLAYER_BAR].update(&PlayButtonArea { act: Act::PlayPause }, &cx, bar_rect, &mut meas);

        let bar_play = centre_of_in(&hosts, "bar:Play").expect("bar:Play should find player bar button");
        assert!(bar_play.y >= 720.0, "bar:Play must target player bar, got {bar_play:?}");
        let page_play = centre_of_in(&hosts, "page:Play").expect("page:Play should find page button");
        assert!(page_play.y < 720.0, "page:Play must target page area, got {page_play:?}");
    }
}
