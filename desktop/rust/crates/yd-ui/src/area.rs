// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history

//! One area of the window (plan 4.7): title strip, sidebar, page, player bar and so on. It is
//! built again only when something said so, and then compared with what was there, by key.

use std::collections::HashMap;

use crate::geometry::{Rect, Size};
use crate::layout::{self, Id, MeasureText, NodeState, Options, Placed, States, child_id, child_ids};
use crate::node::{Key, Kind, Node};
use crate::theme::Colors;

/// What a build may depend on besides the area's own state. Compose's `CompositionLocal`.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct BuildCx {
    /// The room of the whole window, in DIP.
    pub window: Size,
    /// Pixels per DIP.
    pub scale: f32,
    pub colors: Colors,
    pub right_to_left: bool,
    /// Drawn by the processor: the flat look, without blur.
    pub software: bool,
    /// False with "Disable animations".
    pub animations: bool,
}

pub trait Area {
    /// The one enum of the program's actions.
    type Action;
    fn build(&self, cx: &BuildCx) -> Node<Self::Action>;
}

/// What a new build changed, by node.
#[derive(Clone, Debug, Default, PartialEq)]
pub struct Changes {
    /// The area's `build` ran.
    pub built: bool,
    /// Places were worked out again.
    pub laid_out: bool,
    pub added: Vec<Id>,
    pub removed: Vec<Id>,
    /// Looks or words differ.
    pub changed: Vec<Id>,
    /// Stands elsewhere among its parent's children; keeps its state.
    pub moved: Vec<Id>,
    /// Two nodes had the same key: a bug.
    pub duplicates: Vec<Id>,
}

impl Changes {
    /// True when the area looks different and has to be drawn again.
    pub fn any(&self) -> bool {
        self.laid_out
            || !(self.added.is_empty() && self.removed.is_empty())
            || !(self.changed.is_empty() && self.moved.is_empty())
    }
}

/// An area in the window: its last tree, where each node is, and what nodes remember.
pub struct Host<A> {
    tree: Option<Node<A>>,
    placed: Option<Placed>,
    states: States,
    built_with: Option<BuildCx>,
    rect: Rect,
    stale: bool,
    moved: bool,
}

impl<A> Default for Host<A> {
    fn default() -> Self {
        Self {
            tree: None,
            placed: None,
            states: HashMap::new(),
            built_with: None,
            rect: Rect::default(),
            stale: true,
            moved: false,
        }
    }
}

impl<A: PartialEq> Host<A> {
    pub fn new() -> Self {
        Self::default()
    }

    /// The state the area is built from changed: build it again at the next [`Self::update`].
    pub fn invalidate(&mut self) {
        self.stale = true;
    }

    /// Builds if needed, places if needed. `rect` is the area's part of the window.
    pub fn update<T: Area<Action = A> + ?Sized>(
        &mut self,
        area: &T,
        cx: &BuildCx,
        rect: Rect,
        text: &mut dyn MeasureText,
    ) -> Changes {
        let mut changes = Changes::default();
        if self.stale || self.built_with != Some(*cx) || self.tree.is_none() {
            let tree = area.build(cx);
            match &self.tree {
                Some(old) => {
                    let (before, after) = (child_id(0, old, 0), child_id(0, &tree, 0));
                    if before == after {
                        compare(old, &tree, after, &mut changes);
                    } else {
                        collect(old, before, &mut changes.removed);
                        collect(&tree, after, &mut changes.added);
                    }
                }
                None => collect(&tree, child_id(0, &tree, 0), &mut changes.added),
            }
            for id in &changes.removed {
                self.states.remove(id);
            }
            self.tree = Some(tree);
            self.built_with = Some(*cx);
            self.stale = false;
            changes.built = true;
        }
        // Every build places again: it is quick, and a new direction or font moves things even
        // when the tree is the same.
        if (changes.built || self.moved || self.rect != rect)
            && let Some(tree) = &mut self.tree
        {
            let options = Options { scale: cx.scale, right_to_left: cx.right_to_left };
            let placed = layout::place(tree, rect, options, text, &mut self.states);
            changes.laid_out = self.placed.as_ref() != Some(&placed) || self.moved;
            self.placed = Some(placed);
            self.rect = rect;
            self.moved = false;
        }
        changes
    }

    pub fn tree(&self) -> Option<&Node<A>> {
        self.tree.as_ref()
    }

    pub fn placed(&self) -> Option<&Placed> {
        self.placed.as_ref()
    }

    pub fn state(&self, id: Id) -> NodeState {
        self.states.get(&id).copied().unwrap_or_default()
    }

    /// Asks a list or grid to show an item: the next [`Self::update`] moves it as little as
    /// needed.
    pub fn show_item(&mut self, id: Id, item: usize) {
        self.states.entry(id).or_default().want = Some(item as u32);
        self.moved = true;
    }

    /// Lets a list forget which row holds its place: the user moved rows themselves.
    pub fn release_anchor(&mut self, id: Id) {
        if let Some(state) = self.states.get_mut(&id) {
            state.anchor = None;
        }
    }

    /// Keeps an item of a list built wherever it is, while it is being carried.
    pub fn pin(&mut self, id: Id, item: Option<u32>) {
        let state = self.states.entry(id).or_default();
        if state.pin != item {
            state.pin = item;
            self.moved = true;
        }
    }

    /// Moves a scroll. The next [`Self::update`] places again, without building.
    pub fn scroll_to(&mut self, id: Id, offset: f32) {
        let state = self.states.entry(id).or_default();
        if state.scroll != offset {
            state.scroll = offset;
            self.moved = true;
        }
    }

    /// The id of the first node with this key.
    pub fn find(&self, key: impl Into<Key>) -> Option<Id> {
        let tree = self.tree.as_ref()?;
        search(tree, child_id(0, tree, 0), &key.into())
    }
}

fn search<A>(node: &Node<A>, id: Id, key: &Key) -> Option<Id> {
    if node.key.as_ref() == Some(key) {
        return Some(id);
    }
    let ids = child_ids(id, &node.children, &mut Vec::new());
    node.children.iter().zip(ids).find_map(|(child, id)| search(child, id, key))
}

fn collect<A>(node: &Node<A>, id: Id, into: &mut Vec<Id>) {
    into.push(id);
    let ids = child_ids(id, &node.children, &mut Vec::new());
    for (child, id) in node.children.iter().zip(ids) {
        collect(child, id, into);
    }
}

fn compare<A: PartialEq>(old: &Node<A>, new: &Node<A>, id: Id, changes: &mut Changes) {
    if !old.same_as(new) {
        changes.changed.push(id);
    }
    // A list's rows are built when it is placed: there are none to compare with yet.
    if matches!(new.kind, Kind::List(_) | Kind::Grid(_)) {
        return;
    }
    let old_ids = child_ids(id, &old.children, &mut Vec::new());
    let new_ids = child_ids(id, &new.children, &mut changes.duplicates);
    let mut before: HashMap<Id, (usize, &Node<A>)> =
        old_ids.iter().copied().zip(old.children.iter().enumerate()).collect();
    for (index, (child, child_id)) in new.children.iter().zip(new_ids).enumerate() {
        match before.remove(&child_id) {
            Some((was, old)) => {
                if was != index {
                    changes.moved.push(child_id);
                }
                compare(old, child, child_id, changes);
            }
            None => collect(child, child_id, &mut changes.added),
        }
    }
    // In the order they had, so that the answer does not depend on chance.
    for (child, child_id) in old.children.iter().zip(old_ids) {
        if before.contains_key(&child_id) {
            collect(child, child_id, &mut changes.removed);
        }
    }
}
