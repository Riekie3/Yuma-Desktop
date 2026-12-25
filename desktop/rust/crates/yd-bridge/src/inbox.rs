// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! The queue of what the brain said, filled from Java's threads and emptied by the window.

use crate::messages::FromBrain;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Condvar, Mutex, MutexGuard};
use std::time::Duration;

const STOPPED: &[u8] = br#"{"stopped":true}"#;

pub(crate) struct Inbox {
    queue: Mutex<Vec<Vec<u8>>>,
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
            posted: AtomicBool::new(false),
            wake,
            stopped: Mutex::new(false),
            changed: Condvar::new(),
        }
    }

    /// Any thread. Only queues the bytes and wakes the window once.
    pub fn push(&self, bytes: Vec<u8>) {
        let stopped = bytes == STOPPED;
        lock(&self.queue).push(bytes);
        if stopped {
            *lock(&self.stopped) = true;
            self.changed.notify_all();
        }
        if !self.posted.swap(true, Ordering::SeqCst) {
            (self.wake)();
        }
    }

    pub fn take(&self) -> Vec<FromBrain> {
        // Cleared before the queue is read: whatever arrives from now on wakes again.
        self.posted.store(false, Ordering::SeqCst);
        let waiting = std::mem::take(&mut *lock(&self.queue));
        waiting
            .iter()
            .filter_map(|bytes| match FromBrain::from_json(bytes) {
                Ok(message) => Some(message),
                Err(error) => {
                    eprintln!("A message from the brain could not be read: {error}");
                    None
                }
            })
            .collect()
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
