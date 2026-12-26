// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! The queue of what the brain said, filled and parsed on Java's threads and emptied by the window.
//!
//! Parsing happens in [`Inbox::push`] (off the window's thread) before taking the queue lock.
//! Large song-list topics registered via [`Inbox::decode_songs`] are deserialized in a single pass
//! directly into [`crate::library::SongsValue`] without allocating an intermediate JSON value tree
//! (Gate A #2).

use crate::messages::{FromBrain, parse_songs_topic, peek_sub};
use std::collections::HashSet;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Condvar, Mutex, MutexGuard};
use std::time::Duration;

const STOPPED: &[u8] = br#"{"stopped":true}"#;

pub(crate) struct Inbox {
    queue: Mutex<Vec<FromBrain>>,
    /// Subscriptions whose payloads are `SongsValue` and decoded in one typed pass.
    songs_subs: Mutex<HashSet<u32>>,
    /// A wake is on its way and the window has not looked yet.
    posted: AtomicBool,
    wake: Box<dyn Fn() + Send + Sync>,
    stopped: Mutex<bool>,
    changed: Condvar,
}

/// A panic elsewhere must not take the queue with it.
fn lock<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(std::sync::PoisonError::into_inner)
}

impl Inbox {
    pub fn new(wake: Box<dyn Fn() + Send + Sync>) -> Self {
        Self {
            queue: Mutex::new(Vec::new()),
            songs_subs: Mutex::new(HashSet::new()),
            posted: AtomicBool::new(false),
            wake,
            stopped: Mutex::new(false),
            changed: Condvar::new(),
        }
    }

    /// Marks `sub` for single-pass typed `SongsValue` decoding off the window's thread.
    pub fn decode_songs(&self, sub: u32) {
        lock(&self.songs_subs).insert(sub);
    }

    /// Stops remembering `sub` after it has been unwatched.
    pub fn forget_sub(&self, sub: u32) {
        lock(&self.songs_subs).remove(&sub);
    }

    /// Any thread (off the window's thread). Parses the bytes, queues the message, and wakes once.
    pub fn push(&self, bytes: Vec<u8>) {
        let stopped = bytes == STOPPED;
        let typed_songs = peek_sub(&bytes).is_some_and(|sub| lock(&self.songs_subs).contains(&sub));
        let parsed = if typed_songs {
            parse_songs_topic(&bytes)
                .map(|(sub, value)| FromBrain::Songs { sub, value: Box::new(value) })
                .or_else(|_| FromBrain::from_json(&bytes))
        } else {
            FromBrain::from_json(&bytes)
        };
        let message = match parsed {
            Ok(message) => Some(message),
            Err(error) => {
                eprintln!("A message from the brain could not be read: {error}");
                None
            }
        };
        if let Some(message) = message {
            lock(&self.queue).push(message);
        }
        if stopped {
            *lock(&self.stopped) = true;
            self.changed.notify_all();
        }
        if !self.posted.swap(true, Ordering::SeqCst) {
            (self.wake)();
        }
    }

    /// Window's thread: takes already-parsed messages without doing any JSON work.
    pub fn take(&self) -> Vec<FromBrain> {
        // Cleared before the queue is read: whatever arrives from now on wakes again.
        self.posted.store(false, Ordering::SeqCst);
        std::mem::take(&mut *lock(&self.queue))
    }

    pub fn wait_stopped(&self, wait: Duration) -> bool {
        let stopped = lock(&self.stopped);
        let (stopped, _) = self
            .changed
            .wait_timeout_while(stopped, wait, |stopped| !*stopped)
            .unwrap_or_else(std::sync::PoisonError::into_inner);
        *stopped
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::library::SongsValue;
    use crate::messages::{Track, TrackArtist};
    use std::sync::Arc;
    use std::time::Instant;

    #[test]
    fn five_thousand_songs_parsed_off_thread_in_single_pass() {
        let inbox = Arc::new(Inbox::new(Box::new(|| {})));
        inbox.decode_songs(105);

        let songs: Vec<Track> = (0..5_000)
            .map(|i| Track {
                id: format!("id-{i:05}"),
                title: format!("Song Title {i}"),
                artists: format!("Artist {}", i % 80),
                thumbnail_url: Some(format!("https://example.invalid/{i}.jpg")),
                duration_seconds: Some(180 + (i % 120)),
                explicit: i % 10 == 0,
                artist_list: vec![TrackArtist {
                    id: Some(format!("UC{:04}", i % 80)),
                    name: format!("Artist {}", i % 80),
                }],
                album_id: Some(format!("MPRE{:04}", i % 200)),
                album_name: Some(format!("Album {}", i % 200)),
                is_video: false,
            })
            .collect();
        let payload = serde_json::json!({
            "sub": 105,
            "v": SongsValue { title: None, songs }
        })
        .to_string()
        .into_bytes();

        let worker = inbox.clone();
        let bg_ms = std::thread::spawn(move || {
            let start = Instant::now();
            worker.push(payload);
            start.elapsed()
        })
        .join()
        .expect("worker thread");

        let ui_start = Instant::now();
        let messages = inbox.take();
        let ui_elapsed = ui_start.elapsed();
        assert_eq!(messages.len(), 1);
        match &messages[0] {
            FromBrain::Songs { sub, value } => {
                assert_eq!(*sub, 105);
                assert_eq!(value.songs.len(), 5_000);
                assert_eq!(value.songs[4_999].id, "id-04999");
            }
            other => panic!("expected FromBrain::Songs, got {other:?}"),
        }
        assert!(
            ui_elapsed < Duration::from_millis(5),
            "UI thread take() should be O(1), took {ui_elapsed:?} (bg parse {bg_ms:?})"
        );
        inbox.forget_sub(105);
    }

    #[test]
    fn unregistered_sub_still_arrives_as_topic_event() {
        let inbox = Inbox::new(Box::new(|| {}));
        inbox.push(br#"{"sub":7,"v":{"title":null,"songs":[]}}"#.to_vec());
        let messages = inbox.take();
        assert_eq!(messages.len(), 1);
        assert!(matches!(&messages[0], FromBrain::Topic(t) if t.sub == 7));
    }
}
