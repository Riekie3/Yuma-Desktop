// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! A pretend brain for building pages without Java: answers from the files in `fixtures/`.
//!
//! - At once: `wire/from-brain/ready.json`.
//! - `watch` of "x": `x.json` (just the value) if there is one, else
//!   `wire/from-brain/topic.x.json`.
//! - `ask` of "x": `wire/from-brain/answer.x.json`.
//! - `stop`: `stopped`. Everything else is ignored.

use crate::inbox::Inbox;
use crate::messages::{Command, FromBrain, ToBrain};
use serde_json::{Value, json};
use std::path::PathBuf;

pub struct FakeBridge {
    fixtures: PathBuf,
    inbox: Inbox,
}

impl FakeBridge {
    /// `fixtures`: the folder `desktop/rust/fixtures`.
    pub fn new(fixtures: impl Into<PathBuf>, wake: Box<dyn Fn() + Send + Sync>) -> Self {
        let fake = Self { fixtures: fixtures.into(), inbox: Inbox::new(wake) };
        if let Some(ready) = fake.read("wire/from-brain/ready.json") {
            fake.say(&ready);
        }
        fake
    }

    pub fn send(&self, message: &ToBrain) {
        let Ok(written) = serde_json::to_value(message) else { return };
        match message {
            ToBrain::Do(Command::Stop) => self.say(&json!({ "stopped": true })),
            ToBrain::Watch(watch) => {
                let name = written["watch"].as_str().unwrap_or_default();
                let value = self
                    .read(&format!("{name}.json"))
                    .or_else(|| Some(self.read(&format!("wire/from-brain/topic.{name}.json"))?["v"].take()));
                if let Some(value) = value {
                    self.say(&json!({ "sub": watch.sub(), "v": value }));
                }
            }
            ToBrain::Ask(ask) => {
                let name = written["ask"].as_str().unwrap_or_default();
                match self.read(&format!("wire/from-brain/answer.{name}.json")) {
                    Some(mut answer) => {
                        answer["re"] = ask.req().into();
                        self.say(&answer);
                    }
                    None => self.say(&json!({ "re": ask.req(), "error": "UNKNOWN" })),
                }
            }
            ToBrain::Do(_) | ToBrain::Unwatch(_) => {}
        }
    }

    pub fn decode_songs(&self, sub: u32) {
        self.inbox.decode_songs(sub);
    }

    pub fn forget_sub(&self, sub: u32) {
        self.inbox.forget_sub(sub);
    }

    pub fn take(&self) -> Vec<FromBrain> {
        self.inbox.take()
    }

    fn read(&self, name: &str) -> Option<Value> {
        serde_json::from_slice(&std::fs::read(self.fixtures.join(name)).ok()?).ok()
    }

    fn say(&self, message: &Value) {
        // Without spaces, as Kotlin writes it.
        self.inbox.push(message.to_string().into_bytes());
    }
}
