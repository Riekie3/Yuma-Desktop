// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Starts Java inside the program and carries the messages to and from the brain.
//!
//! The window's thread never touches Java: [`Bridge::send`] only puts the message in a queue
//! for the "bridge" thread, and what the brain says lands in a second queue that
//! [`Bridge::take`] empties. `wake` is called, from any thread, when that queue stops being
//! empty; the window posts one message to itself there.

pub mod covers;
mod fake;
mod inbox;
mod jvm;
pub mod library;
pub mod messages;
mod messages_pages;
mod messages_player;
pub mod services;

use std::path::PathBuf;
use std::sync::Arc;
use std::sync::mpsc::{Sender, channel};
use std::time::Duration;

pub use fake::FakeBridge;
pub use messages::{FromBrain, StartOptions, ToBrain};

/// Where the Java half lies.
#[derive(Debug, Clone)]
pub struct BrainFiles {
    /// The folder with `java\` and `lib\`, as the Gradle task `:brain:stage` lays it out.
    pub brain: PathBuf,
    /// Where Java writes its report when the program crashes.
    pub logs: PathBuf,
    /// More options for Java. Only the checks use this.
    pub java_options: Vec<String>,
}

/// Why Java did not start. The text is for the person using the app.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum StartError {
    /// A file of the app is not there.
    Missing(PathBuf),
    /// A file is there but is not what this program expects.
    WrongFiles(String),
    NoMemory,
    /// Java can be started only once in a program.
    AlreadyStarted,
    /// Anything else, with Java's own number.
    Failed(i32),
}

impl std::fmt::Display for StartError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::Missing(path) => {
                write!(f, "A file Yuma needs is missing: {}. Install Yuma again.", path.display())
            }
            Self::WrongFiles(what) => {
                write!(f, "Yuma's files do not fit together ({what}). Install Yuma again.")
            }
            Self::NoMemory => {
                write!(
                    f,
                    "There is not enough free memory to start Yuma. Close other programs and try again."
                )
            }
            Self::AlreadyStarted => write!(f, "Yuma's logic was already started in this program."),
            Self::Failed(code) => write!(f, "Yuma's logic could not start (Java error {code})."),
        }
    }
}

impl std::error::Error for StartError {}

/// What to do when Java ends on its own, with its exit code (-1 for a crash). Without this the
/// program would just be gone. Set once, before [`Bridge::launch`]; called on one of Java's
/// threads, and the program ends when it returns.
pub fn on_java_end(handler: Box<dyn Fn(i32) + Send + Sync>) {
    jvm::set_ended(handler);
}

pub struct Bridge {
    sender: Sender<Vec<u8>>,
    inbox: Arc<inbox::Inbox>,
}

impl Bridge {
    /// Starts Java on its own thread and tells the brain to start. Returns once Java runs (a
    /// fraction of a second); the brain's `ready` message follows. Sets the program's working
    /// folder to `files.brain`, so nothing else may depend on that folder afterwards.
    pub fn launch(
        files: &BrainFiles,
        options: &StartOptions,
        wake: Box<dyn Fn() + Send + Sync>,
    ) -> Result<Self, StartError> {
        let checked = jvm::check(files)?;
        let start = serde_json::to_vec(options).map_err(|_| StartError::Failed(-1))?;
        let inbox = Arc::new(inbox::Inbox::new(wake));
        let (sender, messages) = channel::<Vec<u8>>();
        let (answer, started) = channel();
        let events = inbox.clone();
        std::thread::Builder::new()
            .name("bridge".into())
            .spawn(move || match jvm::Java::start(&checked, events) {
                Ok(java) => {
                    let _ = answer.send(Ok(()));
                    java.start_brain(&start);
                    for message in messages {
                        java.call(&message);
                    }
                    // The thread that made Java must not end; the program's exit ends it.
                    loop {
                        std::thread::park();
                    }
                }
                Err(error) => {
                    let _ = answer.send(Err(error));
                }
            })
            .map_err(|_| StartError::NoMemory)?;
        started.recv().unwrap_or(Err(StartError::Failed(-1)))?;
        Ok(Self { sender, inbox })
    }

    /// Puts the message in the queue for Java. Never waits.
    pub fn send(&self, message: &ToBrain) {
        if let Ok(bytes) = serde_json::to_vec(message) {
            self.send_raw(bytes);
        }
    }

    /// For checks: sends bytes as they are.
    #[doc(hidden)]
    pub fn send_raw(&self, bytes: Vec<u8>) {
        let _ = self.sender.send(bytes);
    }

    /// Registers `sub` so incoming `SongsValue` payloads decode off the window's thread in a
    /// single pass without an intermediate JSON tree (Gate A #2).
    pub fn decode_songs(&self, sub: u32) {
        self.inbox.decode_songs(sub);
    }

    /// Forgets a previously registered `sub` once unwatched.
    pub fn forget_sub(&self, sub: u32) {
        self.inbox.forget_sub(sub);
    }

    /// Everything that arrived since the last call, in order. On the window's thread, after the
    /// wake message.
    pub fn take(&self) -> Vec<FromBrain> {
        self.inbox.take()
    }

    /// Tells the brain to save and close, and waits for its `stopped`. Before the program ends:
    /// false means it did not answer in `wait`; end the program anyway.
    pub fn stop(&self, wait: Duration) -> bool {
        self.send(&ToBrain::Do(messages::Command::Stop));
        self.inbox.wait_stopped(wait)
    }
}
