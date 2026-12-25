// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// The bezier solver is TaskIsland's (rust/crates/ti-ui/src/anim.rs); the spring is the one of
// Compose's `spring`.

//! Values that move. Each is worked out from the time that has passed, so nothing runs while
//! nothing moves and no test has to wait.

use std::collections::HashMap;
use std::hash::Hash;
use std::time::{Duration, Instant};

#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Motion {
    /// Over `time`, along the cubic bezier (x1, y1, x2, y2).
    Curve { time: Duration, bezier: [f32; 4] },
    /// A spring, with Compose's damping ratio and stiffness.
    Spring { damping: f32, stiffness: f32 },
    /// The way left shrinks by the same share in the same time: smooth scrolling.
    Approach { tau: Duration },
}

#[derive(Clone, Copy, Debug)]
struct Track {
    from: f32,
    to: f32,
    /// Per second, at the start.
    speed: f32,
    start: Instant,
    motion: Motion,
    /// Nearer than this is there.
    rest: f32,
}

impl Track {
    /// The value, its speed per second, and whether it has arrived.
    fn at(&self, now: Instant) -> (f32, f32, bool) {
        let t = now.saturating_duration_since(self.start).as_secs_f32();
        let way = self.from - self.to;
        let there = (self.to, 0.0, true);
        match self.motion {
            Motion::Curve { time, bezier } => {
                let part = t / time.as_secs_f32().max(f32::EPSILON);
                if part >= 1.0 {
                    return there;
                }
                (self.to + way * (1.0 - curve(part, bezier)), 0.0, false)
            }
            Motion::Approach { tau } => {
                let tau = tau.as_secs_f32().max(f32::EPSILON);
                let left = way * (-t / tau).exp();
                if left.abs() <= self.rest {
                    return there;
                }
                (self.to + left, -left / tau, false)
            }
            Motion::Spring { damping, stiffness } => {
                let natural = stiffness.max(f32::EPSILON).sqrt();
                let (left, speed, bound) = if damping < 1.0 {
                    let turning = natural * (1.0 - damping * damping).sqrt();
                    let decay = damping * natural;
                    let (a, b) = (way, (self.speed + decay * way) / turning);
                    let shrunk = (-decay * t).exp();
                    let (sin, cos) = (turning * t).sin_cos();
                    let left = shrunk * (a * cos + b * sin);
                    let speed = shrunk * ((b * turning - decay * a) * cos - (a * turning + decay * b) * sin);
                    (left, speed, shrunk * a.hypot(b))
                } else {
                    let b = self.speed + natural * way;
                    let shrunk = (-natural * t).exp();
                    let left = (way + b * t) * shrunk;
                    (left, (b - natural * (way + b * t)) * shrunk, left.abs())
                };
                if bound <= self.rest {
                    return there;
                }
                (self.to + left, speed, false)
            }
        }
    }
}

/// How far along the curve is when `x` of the time has passed: Newton's method, then bisection
/// where the curve is too flat for it.
pub fn curve(x: f32, [x1, y1, x2, y2]: [f32; 4]) -> f32 {
    if x <= 0.0 || x >= 1.0 {
        return x.clamp(0.0, 1.0);
    }
    let bezier = |t: f32, a: f32, b: f32| {
        let u = 1.0 - t;
        3.0 * u * u * t * a + 3.0 * u * t * t * b + t * t * t
    };
    let slope = |t: f32| {
        let u = 1.0 - t;
        3.0 * u * u * x1 + 6.0 * u * t * (x2 - x1) + 3.0 * t * t * (1.0 - x2)
    };
    let mut t = x;
    for _ in 0..8 {
        let error = bezier(t, x1, x2) - x;
        if error.abs() < 1e-5 {
            return bezier(t, y1, y2);
        }
        let d = slope(t);
        if d.abs() < 1e-5 {
            break;
        }
        t -= error / d;
    }
    let (mut low, mut high) = (0.0, 1.0);
    t = x;
    for _ in 0..24 {
        let v = bezier(t, x1, x2);
        if (v - x).abs() < 1e-5 {
            break;
        }
        if v < x {
            low = t;
        } else {
            high = t;
        }
        t = (low + high) / 2.0;
    }
    bezier(t, y1, y2)
}

/// The values on their way. One that has arrived is forgotten.
#[derive(Debug)]
pub struct Animator<K> {
    tracks: HashMap<K, Track>,
}

impl<K> Default for Animator<K> {
    fn default() -> Self {
        Self { tracks: HashMap::new() }
    }
}

impl<K: Copy + Eq + Hash> Animator<K> {
    /// Moves `key` to `to`, from where it is on its way to, keeping its speed; `from` when it
    /// was at rest.
    pub fn to(&mut self, key: K, from: f32, to: f32, motion: Motion, rest: f32, now: Instant) {
        let (from, speed) = match self.tracks.get(&key) {
            Some(track) => {
                let (value, speed, _) = track.at(now);
                (value, speed)
            }
            None => (from, 0.0),
        };
        self.tracks.insert(key, Track { from, to, speed, start: now, motion, rest });
    }

    pub fn stop(&mut self, key: K) {
        self.tracks.remove(&key);
    }

    /// Everything arrives now: the values on their way, with where they were going.
    pub fn finish(&mut self) -> Vec<(K, f32)> {
        self.tracks.drain().map(|(key, track)| (key, track.to)).collect()
    }

    /// Where `key` is going, while it is on its way.
    pub fn goal(&self, key: K) -> Option<f32> {
        self.tracks.get(&key).map(|track| track.to)
    }

    /// Every value at `now`. Those that have arrived are reported once, with where they went.
    pub fn step(&mut self, now: Instant) -> Vec<(K, f32)> {
        let mut values = Vec::with_capacity(self.tracks.len());
        self.tracks.retain(|key, track| {
            let (value, _, arrived) = track.at(now);
            values.push((*key, value));
            !arrived
        });
        values
    }

    pub fn is_active(&self) -> bool {
        !self.tracks.is_empty()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn value(animator: &mut Animator<u8>, at: Instant) -> f32 {
        animator.step(at).first().map(|&(_, v)| v).expect("on its way")
    }

    #[test]
    fn the_curve_of_the_old_app() {
        // `CubicBezier(0.25, 0.1, 0.25, 1)`: the ends, and the middle worked out by hand.
        let ease = [0.25, 0.1, 0.25, 1.0];
        assert_eq!((curve(0.0, ease), curve(1.0, ease)), (0.0, 1.0));
        assert!((curve(0.5, ease) - 0.8024).abs() < 0.001, "{}", curve(0.5, ease));
    }

    #[test]
    fn a_spring_overshoots_a_little_and_comes_to_rest() {
        let start = Instant::now();
        let spring = Motion::Spring { damping: 0.6, stiffness: 1500.0 };
        let mut animator = Animator::default();
        animator.to(1, 0.96, 1.0, spring, 0.001, start);
        let samples: Vec<f32> = (0..30)
            .map_while(|i| animator.step(start + Duration::from_millis(i * 10)).first().map(|&(_, v)| v))
            .collect();
        let highest = samples.iter().copied().fold(0.0, f32::max);
        // Damping 0.6 overshoots by 9.5 % of the way.
        assert!((highest - 1.0038).abs() < 0.0005, "{highest}");
        assert_eq!(samples.last(), Some(&1.0));
        assert!(!animator.is_active());
        assert!(samples.len() < 25, "at rest within a quarter of a second: {}", samples.len());
    }

    #[test]
    fn a_new_goal_takes_over_from_where_it_is() {
        let start = Instant::now();
        let approach = Motion::Approach { tau: Duration::from_millis(50) };
        let mut animator = Animator::default();
        animator.to(1, 0.0, 100.0, approach, 0.5, start);
        let later = start + Duration::from_millis(50);
        let half_way = value(&mut animator, later);
        assert!((half_way - 63.2).abs() < 0.1, "{half_way}");
        animator.to(1, 0.0, 0.0, approach, 0.5, later);
        assert!((value(&mut animator, later) - half_way).abs() < 0.001, "no jump");
        assert_eq!(value(&mut animator, later + Duration::from_secs(1)), 0.0);
        assert!(!animator.is_active());
    }
}
