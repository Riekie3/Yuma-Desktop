// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! Long lists and grids (step R3.2). Only the rows near the part that is seen are built; where
//! each row stands is worked out from the lengths alone, so 20,000 rows cost no more than 20.
//!
//! A row says its length **before** it is built (one for all, or one each), and is then laid out
//! at exactly that: a text that would need more must be cut by its number of lines. This keeps the
//! scroll bar true and lets the program jump to any row.

use std::hash::{DefaultHasher, Hash, Hasher};
use std::rc::Rc;

use crate::node::{Key, Kind, Node, RowFn};

/// The rows that are built beyond each end of what is seen: the keyboard's next step is there.
pub const OVER: usize = 2;

/// What a list is called, row by row. It must be cheap and must not need the row: a row is found
/// again by it after others were added or removed above. A song can be in a list twice, so this is
/// the entry's key, never the song's.
pub type KeyFn = Rc<dyn Fn(usize) -> Key>;
/// The length of one row, for lists whose rows differ.
pub type LengthFn = Rc<dyn Fn(usize) -> f32>;
/// Whether a row is a header, which stays at the top while its rows pass under it.
pub type HeaderFn = Rc<dyn Fn(usize) -> bool>;

/// A long list, going down or sideways.
pub struct ListSpec<A> {
    pub count: usize,
    /// The height of a row, or the width of one in a sideways list.
    pub extent: f32,
    pub row: RowFn<A>,
    pub key: KeyFn,
    pub lengths: Option<LengthFn>,
    pub header: Option<HeaderFn>,
    /// Rows whose height is not known beforehand: each is built and measured. Only for a few,
    /// such as the head of a page.
    pub measured: Option<HeaderFn>,
    pub horizontal: bool,
    /// Its rows can be picked up and put elsewhere with the mouse (the queue).
    pub movable: bool,
}

/// A grid of cells, as many in a line as fit.
pub struct GridSpec<A> {
    pub count: usize,
    /// The narrowest a cell may be; the cells of a line share its width.
    pub cell_width: f32,
    pub cell_height: f32,
    pub cell: RowFn<A>,
    pub key: KeyFn,
}

fn same<T: ?Sized>(a: &Option<Rc<T>>, b: &Option<Rc<T>>) -> bool {
    match (a, b) {
        (Some(a), Some(b)) => Rc::ptr_eq(a, b),
        (None, None) => true,
        _ => false,
    }
}

impl<A> Clone for ListSpec<A> {
    fn clone(&self) -> Self {
        Self {
            count: self.count,
            extent: self.extent,
            row: self.row.clone(),
            key: self.key.clone(),
            lengths: self.lengths.clone(),
            header: self.header.clone(),
            measured: self.measured.clone(),
            horizontal: self.horizontal,
            movable: self.movable,
        }
    }
}

impl<A> PartialEq for ListSpec<A> {
    fn eq(&self, other: &Self) -> bool {
        (self.count, self.extent, self.horizontal, self.movable)
            == (other.count, other.extent, other.horizontal, other.movable)
            && Rc::ptr_eq(&self.row, &other.row)
            && Rc::ptr_eq(&self.key, &other.key)
            && same(&self.lengths, &other.lengths)
            && same(&self.header, &other.header)
            && same(&self.measured, &other.measured)
    }
}

impl<A> Clone for GridSpec<A> {
    fn clone(&self) -> Self {
        Self {
            count: self.count,
            cell_width: self.cell_width,
            cell_height: self.cell_height,
            cell: self.cell.clone(),
            key: self.key.clone(),
        }
    }
}

impl<A> PartialEq for GridSpec<A> {
    fn eq(&self, other: &Self) -> bool {
        self.count == other.count
            && (self.cell_width, self.cell_height) == (other.cell_width, other.cell_height)
            && Rc::ptr_eq(&self.cell, &other.cell)
            && Rc::ptr_eq(&self.key, &other.key)
    }
}

/// Where the lines of a list or grid stand along the way it scrolls. A list has one item a line.
#[derive(Debug)]
pub struct Lines {
    pub items: usize,
    pub per_line: usize,
    pub gap: f32,
    lengths: Lengths,
}

#[derive(Debug)]
enum Lengths {
    Same(f32),
    /// Where each line starts, and one more for the end.
    Tops(Vec<f32>),
}

impl Lines {
    pub fn even(items: usize, per_line: usize, length: f32, gap: f32) -> Self {
        Self { items, per_line: per_line.max(1), gap, lengths: Lengths::Same(length.max(1.0)) }
    }

    pub fn uneven(items: usize, gap: f32, length: impl Fn(usize) -> f32) -> Self {
        let mut tops = Vec::with_capacity(items + 1);
        let mut top = 0.0_f64;
        tops.push(0.0);
        for item in 0..items {
            // Added up in double width: 20,000 rows must not drift.
            top += f64::from(length(item).max(1.0)) + f64::from(gap);
            tops.push(top as f32);
        }
        Self { items, per_line: 1, gap, lengths: Lengths::Tops(tops) }
    }

    /// The lines of this node, laid out at `width` inside. None: it is no list and no grid.
    pub fn of<A>(node: &Node<A>, width: f32) -> Option<Self> {
        let gap = node.style.gap;
        match &node.kind {
            Kind::List(spec) => Some(match &spec.lengths {
                Some(lengths) => Self::uneven(spec.count, gap, |item| lengths(item)),
                None => Self::even(spec.count, 1, spec.extent, gap),
            }),
            Kind::Grid(spec) => {
                let columns = ((width + gap) / (spec.cell_width + gap).max(1.0)).floor().max(1.0);
                Some(Self::even(spec.count, columns as usize, spec.cell_height, gap))
            }
            _ => None,
        }
    }

    pub fn count(&self) -> usize {
        self.items.div_ceil(self.per_line)
    }

    pub fn top(&self, line: usize) -> f32 {
        match &self.lengths {
            Lengths::Same(length) => (line as f64 * f64::from(*length + self.gap)) as f32,
            Lengths::Tops(tops) => tops[line.min(tops.len() - 1)],
        }
    }

    pub fn length(&self, line: usize) -> f32 {
        match &self.lengths {
            Lengths::Same(length) => *length,
            Lengths::Tops(tops) => {
                let line = line.min(tops.len().saturating_sub(2));
                tops.get(line + 1).map_or(0.0, |end| end - tops[line] - self.gap)
            }
        }
    }

    /// The length of everything.
    pub fn total(&self) -> f32 {
        if self.count() == 0 { 0.0 } else { self.top(self.count()) - self.gap }
    }

    /// The line at this place; the first or last one outside.
    pub fn line_at(&self, at: f32) -> usize {
        let last = self.count().saturating_sub(1);
        match &self.lengths {
            Lengths::Same(length) => ((at.max(0.0) / (length + self.gap)).floor() as usize).min(last),
            Lengths::Tops(tops) => tops.partition_point(|&top| top <= at).saturating_sub(1).min(last),
        }
    }

    pub fn line_of(&self, item: usize) -> usize {
        item / self.per_line
    }

    /// How far a list `viewport` long has to be moved from `offset` to show all of this item; as
    /// little as possible.
    pub fn show(&self, item: usize, offset: f32, viewport: f32) -> f32 {
        let line = self.line_of(item.min(self.items.saturating_sub(1)));
        let (start, length) = (self.top(line), self.length(line));
        if start < offset {
            start
        } else if start + length > offset + viewport {
            (start + length - viewport).min(start)
        } else {
            offset
        }
    }
}

/// A key as one number, to be kept from one layout to the next.
pub fn mark(key: &Key) -> u64 {
    let mut hasher = DefaultHasher::new();
    key.hash(&mut hasher);
    hasher.finish()
}

/// Where the row marked `wanted` is now: it was at `was`, and is looked for from there outwards.
pub fn find(key: &KeyFn, count: usize, was: usize, wanted: u64) -> Option<usize> {
    let was = was.min(count.checked_sub(1)?);
    (0..count).find_map(|away| {
        let before = was.checked_sub(away);
        let after = (away > 0).then(|| was + away).filter(|&at| at < count);
        [before, after].into_iter().flatten().find(|&at| mark(&key(at)) == wanted)
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn even_and_uneven_lines_agree() {
        let even = Lines::even(20_000, 1, 56.0, 2.0);
        let uneven = Lines::uneven(20_000, 2.0, |_| 56.0);
        for line in [0, 1, 7, 19_998, 19_999] {
            assert_eq!(even.top(line), uneven.top(line), "{line}");
            assert_eq!(even.line_at(even.top(line) + 1.0), line);
            assert_eq!(uneven.line_at(uneven.top(line) + 1.0), line);
        }
        assert_eq!(even.total(), uneven.total());
        assert_eq!(even.total(), 20_000.0 * 58.0 - 2.0);
        assert_eq!(even.line_at(-10.0), 0);
        assert_eq!(uneven.line_at(1.0e9), 19_999);
    }

    #[test]
    fn showing_moves_as_little_as_it_can() {
        let lines = Lines::even(100, 1, 50.0, 0.0);
        assert_eq!(lines.show(3, 0.0, 200.0), 0.0, "already seen");
        assert_eq!(lines.show(10, 0.0, 200.0), 350.0, "comes in at the bottom");
        assert_eq!(lines.show(1, 350.0, 200.0), 50.0, "comes in at the top");
    }

    #[test]
    fn a_grid_fills_its_lines() {
        let lines = Lines::even(10, 4, 100.0, 10.0);
        assert_eq!((lines.count(), lines.line_of(9)), (3, 2));
        assert_eq!(lines.total(), 320.0);
    }

    #[test]
    fn a_row_is_found_again_after_rows_were_added_above() {
        let key: KeyFn = Rc::new(|at| Key::Number(if at < 3 { 100 + at as u64 } else { at as u64 - 3 }));
        assert_eq!(find(&key, 10, 0, mark(&Key::Number(0))), Some(3));
        assert_eq!(find(&key, 10, 0, mark(&Key::Number(99))), None);
        assert_eq!(find(&key, 0, 0, mark(&Key::Number(0))), None);
    }
}
