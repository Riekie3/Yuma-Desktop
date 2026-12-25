// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from ui/yds/ArtworkColors.kt (themeColor). The counting is that of Android's Palette
// (Apache-2.0), which the old app uses through kmpalette.

//! The colour the app's theme is built from: the cover's liveliest one.

use crate::gpu::Picture;
use crate::theme::Color;

/// The colour of a cover with none to read (all black or white): `DefaultThemeColor`.
pub const DEFAULT: u32 = 0x00ED_5564;

/// Side of the small copy of a cover that colours are read from.
pub const SAMPLE_SIZE: u32 = 128;

/// The picture is made this much smaller first: the library's 112 x 112 pixels.
const AREA: u64 = 112 * 112;
const MOST_COLORS: usize = 16;

/// A colour and how many pixels have it.
#[derive(Clone, Copy, Debug, PartialEq)]
struct Swatch {
    rgb: u32,
    population: u32,
}

/// The theme colour of a cover as `0x00RRGGBB`.
pub fn theme_color(picture: &Picture) -> u32 {
    let pixels = scaled_down(picture);
    let swatches = swatches(&pixels, MOST_COLORS);
    let Some(dominant) = swatches.iter().fold(None::<Swatch>, |best, swatch| match best {
        Some(best) if best.population >= swatch.population => Some(best),
        _ => Some(*swatch),
    }) else {
        return DEFAULT;
    };
    // The light vibrant colour takes its swatch first; the vibrant one gets one of the others.
    let light = scored(&swatches, dominant.population, (0.55, 0.74, 1.0), (0.35, 1.0, 1.0), None);
    let vibrant =
        scored(&swatches, dominant.population, (0.3, 0.5, 0.7), (0.35, 1.0, 1.0), light.map(|s| s.rgb));
    vibrant.unwrap_or(dominant).rgb
}

/// Six colours for a backdrop behind the player (`ArtworkColors.gradient`), as `0x00RRGGBB`.
pub fn gradient(picture: &Picture, fallback: u32) -> Vec<u32> {
    const GRADIENT_COLORS: usize = 6;
    const HUE_TARGETS: [f32; 9] = [25.0, -25.0, 55.0, -55.0, 120.0, -120.0, 180.0, 150.0, -150.0];
    const VALUE_TARGETS: [f32; 6] = [0.82, 0.74, 0.68, 0.60, 0.86, 0.70];

    let pixels = scaled_down(picture);
    let all = swatches(&pixels, 32);
    let dominant = all.iter().fold(None::<Swatch>, |best, swatch| match best {
        Some(best) if best.population >= swatch.population => Some(best),
        _ => Some(*swatch),
    });
    let largest = dominant.map_or(1, |s| s.population.max(1));
    // Palette's 6 target order: light vibrant, vibrant, dark vibrant, light muted, muted, dark muted.
    let mut used = Vec::new();
    let mut take_target = |lightness: (f32, f32, f32), saturation: (f32, f32, f32)| {
        let s = scored_many(&all, largest, lightness, saturation, &used);
        if let Some(sw) = s {
            used.push(sw.rgb);
        }
        s
    };
    let light_vibrant = take_target((0.55, 0.74, 1.0), (0.35, 1.0, 1.0));
    let vibrant = take_target((0.30, 0.50, 0.70), (0.35, 1.0, 1.0));
    let dark_vibrant = take_target((0.0, 0.26, 0.45), (0.35, 1.0, 1.0));
    let light_muted = take_target((0.55, 0.74, 1.0), (0.0, 0.30, 0.40));
    let muted = take_target((0.30, 0.50, 0.70), (0.0, 0.30, 0.40));
    let dark_muted = take_target((0.0, 0.26, 0.45), (0.0, 0.30, 0.40));

    let mut picked: Vec<Swatch> = Vec::new();
    for swatch in
        [vibrant, light_vibrant, dark_vibrant, dominant, muted, dark_muted, light_muted].into_iter().flatten()
    {
        if !picked.iter().any(|s| s.rgb == swatch.rgb) {
            picked.push(swatch);
        }
    }
    picked.sort_by(|a, b| {
        color_weight(rgb_to_hsv(b.rgb), b.population)
            .partial_cmp(&color_weight(rgb_to_hsv(a.rgb), a.population))
            .unwrap_or(std::cmp::Ordering::Equal)
    });

    let mut colors: Vec<u32> = Vec::new();
    for swatch in &picked {
        if !similar_to_any(swatch.rgb, &colors) {
            let mut hsv = rgb_to_hsv(swatch.rgb);
            let factor = if hsv[1] > 0.3 { 1.25 } else { 1.05 };
            hsv[1] = (hsv[1] * factor).min(1.0);
            hsv[2] = (hsv[2] * 1.02).clamp(0.32, 0.88);
            colors.push(hsv_to_rgb(hsv));
        }
        if colors.len() >= GRADIENT_COLORS {
            break;
        }
    }

    let population: u64 = picked.iter().map(|s| u64::from(s.population)).sum::<u64>().max(1);
    let weighted_sat: f32 =
        picked.iter().map(|s| f64::from(rgb_to_hsv(s.rgb)[1]) * f64::from(s.population)).sum::<f64>() as f32
            / population as f32;
    let dom = colors.first().copied().unwrap_or(fallback);
    let dom_hsv = rgb_to_hsv(dom);
    if weighted_sat < 0.22 || dom_hsv[1] < 0.15 || dom_hsv[2] < 0.08 {
        let brightness = picked.iter().max_by_key(|s| s.population).map_or(0.10, |s| rgb_to_hsv(s.rgb)[2]);
        let stops = [
            (brightness * 1.2).clamp(0.06, 0.40),
            (brightness * 0.9).clamp(0.04, 0.28),
            (brightness * 0.6).clamp(0.02, 0.16),
            (brightness * 1.4).clamp(0.08, 0.44),
            (brightness * 0.7).clamp(0.03, 0.20),
            (brightness * 0.5).clamp(0.01, 0.12),
        ];
        return stops.into_iter().map(|v| hsv_to_rgb([0.0, 0.0, v])).collect();
    }

    let mut bases = colors.clone();
    if !bases.contains(&dom) {
        bases.push(dom);
    }
    let mut attempt = 0usize;
    while colors.len() < GRADIENT_COLORS && attempt <= 40 {
        let mut hsv = rgb_to_hsv(bases[attempt % bases.len()]);
        hsv[0] = (hsv[0] + HUE_TARGETS[attempt % HUE_TARGETS.len()]).rem_euclid(360.0);
        hsv[1] = (hsv[1].max(0.62) * 1.08).clamp(0.0, 1.0);
        let target_v = VALUE_TARGETS[colors.len() % VALUE_TARGETS.len()];
        hsv[2] = (hsv[2] * 0.85 + target_v * 0.15).clamp(0.38, 0.90);
        let derived = hsv_to_rgb(hsv);
        if !similar_to_any(derived, &colors) {
            colors.push(derived);
        }
        attempt += 1;
    }
    if colors.is_empty() { vec![fallback] } else { colors }
}

fn color_weight(hsv: [f32; 3], population: u32) -> f32 {
    let bonus = if hsv[1] > 0.3 && (0.2..=0.9).contains(&hsv[2]) { 1.3 } else { 1.0 };
    population as f32 * bonus
}

fn similar_to_any(rgb: u32, others: &[u32]) -> bool {
    let hsv1 = rgb_to_hsv(rgb);
    let (r1, g1, b1) = (((rgb >> 16) & 0xFF) as i32, ((rgb >> 8) & 0xFF) as i32, (rgb & 0xFF) as i32);
    others.iter().any(|&other| {
        let hsv2 = rgb_to_hsv(other);
        let hue_raw = (hsv1[0] - hsv2[0]).abs();
        let hue_diff = hue_raw.min(360.0 - hue_raw);
        if hue_diff < 12.0 && (hsv1[1] - hsv2[1]).abs() < 0.12 && (hsv1[2] - hsv2[2]).abs() < 0.12 {
            return true;
        }
        let (r2, g2, b2) =
            (((other >> 16) & 0xFF) as i32, ((other >> 8) & 0xFF) as i32, (other & 0xFF) as i32);
        (r1 - r2).abs() < 28 && (g1 - g2).abs() < 28 && (b1 - b2).abs() < 28
    })
}

fn rgb_to_hsv(rgb: u32) -> [f32; 3] {
    let [r, g, b] = [rgb >> 16, rgb >> 8, rgb].map(|c| (c & 0xFF) as f32 / 255.0);
    let max = r.max(g).max(b);
    let min = r.min(g).min(b);
    let delta = max - min;
    let h = if delta == 0.0 {
        0.0
    } else if max == r {
        60.0 * (((g - b) / delta).rem_euclid(6.0))
    } else if max == g {
        60.0 * ((b - r) / delta + 2.0)
    } else {
        60.0 * ((r - g) / delta + 4.0)
    };
    let s = if max == 0.0 { 0.0 } else { delta / max };
    [h, s, max]
}

fn hsv_to_rgb([h, s, v]: [f32; 3]) -> u32 {
    let h = h.rem_euclid(360.0);
    let c = v * s;
    let x = c * (1.0 - ((h / 60.0) % 2.0 - 1.0).abs());
    let m = v - c;
    let (r, g, b) = match (h / 60.0) as u32 {
        0 => (c, x, 0.0),
        1 => (x, c, 0.0),
        2 => (0.0, c, x),
        3 => (0.0, x, c),
        4 => (x, 0.0, c),
        _ => (c, 0.0, x),
    };
    let byte = |f: f32| ((f + m).clamp(0.0, 1.0) * 255.0).round() as u32;
    byte(r) << 16 | byte(g) << 8 | byte(b)
}

/// `#AARRGGBB`, as the brain's `seed` wants it.
pub fn seed_text(rgb: u32) -> String {
    format!("#FF{rgb:06X}")
}

impl Color {
    /// From `0x00RRGGBB`, solid.
    pub fn opaque(rgb: u32) -> Self {
        Self::argb(rgb | 0xFF00_0000)
    }
}

/// The pixels as `0x00RRGGBB`, of the picture made smaller as the library does it (bilinear).
fn scaled_down(picture: &Picture) -> Vec<u32> {
    let (width, height) = (picture.width as usize, picture.height as usize);
    if width == 0 || height == 0 {
        return Vec::new();
    }
    let at = |x: usize, y: usize| {
        let i = (y * width + x) * 4;
        [picture.pixels[i + 2], picture.pixels[i + 1], picture.pixels[i]].map(i32::from)
    };
    let area = width as u64 * height as u64;
    let ratio = if area > AREA { (AREA as f64 / area as f64).sqrt() } else { 1.0 };
    let small = |side: usize| (side as f64 * ratio).ceil() as usize;
    let (to_width, to_height) = (small(width), small(height));
    // Where a pixel of the small picture comes from: two places and how much of the second, in
    // 256ths. Java's drawing counts its places a hair short and cuts off, so an exact half
    // gives 127, not 128; in whole numbers that is the one taken away here.
    let from = |to: usize, size: usize, to_size: usize| {
        let parts = 2 * to_size as i64;
        let place = ((2 * to as i64 + 1) * size as i64 - to_size as i64).max(0);
        let first = (place / parts) as usize;
        if first >= size - 1 {
            return (size - 1, size - 1, 0);
        }
        let second = (((place % parts) * 256 - 1).max(0) / parts) as i32;
        (first, first + 1, second)
    };
    let mut pixels = Vec::with_capacity(to_width * to_height);
    for y in 0..to_height {
        let (top, bottom, down) = from(y, height, to_height);
        for x in 0..to_width {
            let (left, right, across) = from(x, width, to_width);
            let corners = [at(left, top), at(right, top), at(left, bottom), at(right, bottom)];
            let channel = |c: usize| {
                let upper = (corners[0][c] << 8) + (corners[1][c] - corners[0][c]) * across;
                let lower = (corners[2][c] << 8) + (corners[3][c] - corners[2][c]) * across;
                (((upper << 8) + (lower - upper) * down + (1 << 15)) >> 16) as u32
            };
            pixels.push(channel(0) << 16 | channel(1) << 8 | channel(2));
        }
    }
    pixels
}

/// Five bits of red, green and blue.
fn quantized(rgb: u32) -> u16 {
    (((rgb >> 19) & 0x1F) << 10 | ((rgb >> 11) & 0x1F) << 5 | ((rgb >> 3) & 0x1F)) as u16
}

fn parts(color: u16) -> [u32; 3] {
    [u32::from(color >> 10) & 0x1F, u32::from(color >> 5) & 0x1F, u32::from(color) & 0x1F]
}

fn eight_bits([r, g, b]: [u32; 3]) -> u32 {
    r << 19 | g << 11 | b << 3
}

/// Hue 0..360, saturation and lightness 0..1.
fn hsl(rgb: u32) -> (f32, f32, f32) {
    let [r, g, b] = [rgb >> 16, rgb >> 8, rgb].map(|c| (c & 0xFF) as f32 / 255.0);
    let (most, least) = (r.max(g).max(b), r.min(g).min(b));
    let delta = most - least;
    let lightness = (most + least) / 2.0;
    let (hue, saturation) = if delta == 0.0 {
        (0.0, 0.0)
    } else {
        let hue = if most == r {
            ((g - b) / delta) % 6.0
        } else if most == g {
            (b - r) / delta + 2.0
        } else {
            (r - g) / delta + 4.0
        };
        (hue, delta / (1.0 - (2.0 * lightness - 1.0).abs()))
    };
    ((hue * 60.0).rem_euclid(360.0), saturation.clamp(0.0, 1.0), lightness.clamp(0.0, 1.0))
}

/// Black, white and the skin tones near the "red I line" are never picked.
fn ignored(rgb: u32) -> bool {
    let (hue, saturation, lightness) = hsl(rgb);
    lightness <= 0.05 || lightness >= 0.95 || ((10.0..=37.0).contains(&hue) && saturation <= 0.82)
}

/// At most `max_colors` colours that stand for the picture.
fn swatches(pixels: &[u32], max_colors: usize) -> Vec<Swatch> {
    let mut counts = vec![0u32; 1 << 15];
    for &pixel in pixels {
        counts[usize::from(quantized(pixel))] += 1;
    }
    let mut colors: Vec<u16> = (0..1 << 15)
        .filter(|&color| counts[usize::from(color)] > 0 && !ignored(eight_bits(parts(color))))
        .collect();
    if colors.len() <= max_colors {
        return colors
            .iter()
            .map(|&color| Swatch { rgb: eight_bits(parts(color)), population: counts[usize::from(color)] })
            .collect();
    }
    let mut boxes = Queue::default();
    boxes.offer(Cube::new(0, colors.len() - 1, &colors, &counts));
    while boxes.0.len() < max_colors {
        let Some(mut cube) = boxes.poll() else { break };
        if cube.upper == cube.lower {
            break;
        }
        let other = cube.split(&mut colors, &counts);
        boxes.offer(other);
        boxes.offer(cube);
    }
    boxes.0.iter().map(|cube| cube.average(&colors, &counts)).filter(|swatch| !ignored(swatch.rgb)).collect()
}

/// A block of the colour space: a run of `colors`.
#[derive(Clone, Copy)]
struct Cube {
    lower: usize,
    upper: usize,
    least: [u32; 3],
    most: [u32; 3],
    population: u32,
}

impl Cube {
    fn new(lower: usize, upper: usize, colors: &[u16], counts: &[u32]) -> Self {
        let mut cube = Self { lower, upper, least: [31; 3], most: [0; 3], population: 0 };
        for &color in &colors[lower..=upper] {
            cube.population += counts[usize::from(color)];
            for (channel, value) in parts(color).into_iter().enumerate() {
                cube.least[channel] = cube.least[channel].min(value);
                cube.most[channel] = cube.most[channel].max(value);
            }
        }
        cube
    }

    fn volume(&self) -> u32 {
        (0..3).map(|c| self.most[c].saturating_sub(self.least[c]) + 1).product()
    }

    /// Cuts off the upper half (by pixels) along the longest side and returns it.
    fn split(&mut self, colors: &mut [u16], counts: &[u32]) -> Cube {
        let [r, g, b] = [0, 1, 2].map(|c| self.most[c] - self.least[c]);
        // Sorted with the longest side as the most significant part.
        let order = |color: &u16| {
            let [red, green, blue] = parts(*color);
            if r >= g && r >= b {
                (red, green, blue)
            } else if g >= r && g >= b {
                (green, red, blue)
            } else {
                (blue, green, red)
            }
        };
        colors[self.lower..=self.upper].sort_unstable_by_key(order);
        let half = self.population / 2;
        let mut seen = 0;
        let mut point = self.lower;
        for (index, &color) in colors.iter().enumerate().take(self.upper + 1).skip(self.lower) {
            seen += counts[usize::from(color)];
            if seen >= half {
                point = index.min(self.upper - 1);
                break;
            }
        }
        let upper_half = Cube::new(point + 1, self.upper, colors, counts);
        *self = Cube::new(self.lower, point, colors, counts);
        upper_half
    }

    fn average(&self, colors: &[u16], counts: &[u32]) -> Swatch {
        let mut sums = [0u64; 3];
        let mut total = 0u64;
        for &color in &colors[self.lower..=self.upper] {
            let count = u64::from(counts[usize::from(color)]);
            total += count;
            for (sum, value) in sums.iter_mut().zip(parts(color)) {
                *sum += count * u64::from(value);
            }
        }
        let mean = sums.map(|sum| (sum as f32 / total.max(1) as f32).round() as u32);
        Swatch { rgb: eight_bits(mean), population: total as u32 }
    }
}

/// The largest block first; blocks of one size come out in the library's order.
#[derive(Default)]
struct Queue(Vec<Cube>);

impl Queue {
    fn offer(&mut self, cube: Cube) {
        self.0.push(cube);
        let mut at = self.0.len() - 1;
        while at > 0 {
            let parent = (at - 1) / 2;
            if self.0[at].volume() <= self.0[parent].volume() {
                break;
            }
            self.0.swap(at, parent);
            at = parent;
        }
    }

    fn poll(&mut self) -> Option<Cube> {
        if self.0.is_empty() {
            return None;
        }
        let first = self.0.swap_remove(0);
        let mut at = 0;
        loop {
            let (left, right) = (2 * at + 1, 2 * at + 2);
            if left >= self.0.len() {
                return Some(first);
            }
            // Of two children of one size the right one, as the library has it.
            let child = if right >= self.0.len() || self.0[left].volume() > self.0[right].volume() {
                left
            } else {
                right
            };
            if self.0[child].volume() <= self.0[at].volume() {
                return Some(first);
            }
            self.0.swap(at, child);
            at = child;
        }
    }
}

/// The best swatch for a colour of this lightness and saturation (least, wanted, most), if any fits.
fn scored(
    swatches: &[Swatch],
    largest: u32,
    lightness: (f32, f32, f32),
    saturation: (f32, f32, f32),
    taken: Option<u32>,
) -> Option<Swatch> {
    let list: Vec<u32> = taken.into_iter().collect();
    scored_many(swatches, largest, lightness, saturation, &list)
}

fn scored_many(
    swatches: &[Swatch],
    largest: u32,
    lightness: (f32, f32, f32),
    saturation: (f32, f32, f32),
    taken: &[u32],
) -> Option<Swatch> {
    let mut best: Option<(f32, Swatch)> = None;
    for &swatch in swatches {
        let (_, sat, light) = hsl(swatch.rgb);
        if sat < saturation.0
            || sat > saturation.2
            || light < lightness.0
            || light > lightness.2
            || taken.contains(&swatch.rgb)
        {
            continue;
        }
        let score = 0.24 * (1.0 - (sat - saturation.1).abs())
            + 0.52 * (1.0 - (light - lightness.1).abs())
            + 0.24 * (swatch.population as f32 / largest.max(1) as f32);
        if best.is_none_or(|(top, _)| score > top) {
            best = Some((score, swatch));
        }
    }
    best.map(|(_, swatch)| swatch)
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Upright stripes of these colours, `side` x `side`.
    fn stripes(colors: &[u32], side: u32) -> Picture {
        let pixels = (0..side * side)
            .flat_map(|i| {
                let rgb = colors[((i % side) as usize * colors.len()) / side as usize];
                [rgb as u8, (rgb >> 8) as u8, (rgb >> 16) as u8, 255]
            })
            .collect();
        Picture { width: side, height: side, pixels }
    }

    #[test]
    fn black_and_white_give_the_default_colour() {
        for rgb in [0x000000, 0xFFFFFF, 0x080808] {
            assert_eq!(theme_color(&stripes(&[rgb], 64)), DEFAULT, "{rgb:06X}");
        }
    }

    #[test]
    fn a_lively_colour_beats_a_larger_dull_one() {
        let picked = theme_color(&stripes(&[0x505860, 0x505860, 0x505860, 0x1060C0], 120));
        assert_eq!(picked, 0x1060C0);
        assert_eq!(seed_text(picked), "#FF1060C0");
    }
}
