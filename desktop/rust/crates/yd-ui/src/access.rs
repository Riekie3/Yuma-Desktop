// Yuma Desktop: unofficial desktop port of YumaPlayer.
// GPL-3.0 License | Contributors: see git history
// Rebuilt from TaskIsland ti-ui/src/access.rs.

//! Screen-reader support (Windows UI Automation through AccessKit).
//!
//! Nothing is built while no screen reader has asked (`WM_GETOBJECT`), and nothing is sent when
//! the tree has not changed. Actions from a screen reader arrive on another thread; they are
//! queued and posted via `PostMessageW`, so handlers only run on the UI thread.

use std::collections::{HashMap, HashSet, VecDeque};
use std::hash::{DefaultHasher, Hash, Hasher};
use std::sync::{Arc, Mutex};

pub use accesskit::{Action, Role as AccessRole};
use accesskit::{
    ActionData, ActionHandler, ActionRequest, ActivationHandler, Node as AkNode, NodeId, Toggled, TreeId,
    TreeInfo, TreeUpdate,
};
use windows::Win32::Foundation::{HWND, LPARAM, LRESULT, WPARAM};
use windows::Win32::UI::WindowsAndMessaging::{PostMessageW, WM_APP};

use crate::area::Host;
use crate::geometry::Rect;
use crate::interact::{Interaction, Target};
use crate::layout::{Id, Placed};
use crate::node::{Kind, Node, Role};

/// Posted to a window when a screen reader has asked for an action from another thread.
pub const WM_ACCESS_ACTION: u32 = WM_APP + 0x200;

const ROOT: NodeId = NodeId(0);

/// An action requested by a screen reader on the node identified by `node_id`.
#[derive(Clone, Debug, PartialEq)]
pub struct AccessAction {
    pub node_id: u64,
    pub action: Action,
    pub value: Option<String>,
}

/// One accessible node in the window's tree. `bounds` are in window DIP; [`Tree::update`] converts
/// them into physical pixels.
#[derive(Clone, Debug, PartialEq)]
pub struct AccessNode {
    pub id: u64,
    pub role: AccessRole,
    pub name: String,
    pub description: String,
    pub value: Option<String>,
    pub toggled: Option<bool>,
    pub selected: Option<bool>,
    /// Slider / progress: `[value, min, max, step]`.
    pub range: Option<[f64; 4]>,
    /// 1-based position in a list or grid.
    pub position_in_set: Option<usize>,
    /// Total number of items in the list or grid.
    pub size_of_set: Option<usize>,
    pub bounds: Rect,
    pub enabled: bool,
    pub focused: bool,
    pub clickable: bool,
    pub children: Vec<u64>,
}

/// What a window exposes to screen readers.
#[derive(Clone, Debug, PartialEq)]
pub struct Tree {
    pub name: String,
    pub root_children: Vec<u64>,
    pub nodes: Vec<AccessNode>,
    pub scale: f32,
    pub targets: HashMap<u64, Target>,
}

impl Tree {
    pub fn update(&self) -> TreeUpdate {
        let mut root = AkNode::new(AccessRole::Window);
        root.set_label(self.name.as_str());
        root.set_children(self.root_children.iter().map(|&id| NodeId(id)).collect::<Vec<_>>());
        let mut focus = ROOT;
        let mut nodes = Vec::with_capacity(self.nodes.len() + 1);
        nodes.push((ROOT, root));

        for n in &self.nodes {
            let mut node = AkNode::new(n.role);
            if !n.name.is_empty() {
                node.set_label(n.name.as_str());
            }
            if n.role == AccessRole::Label && !n.name.is_empty() {
                node.set_value(n.name.as_str());
            }
            if !n.description.is_empty() {
                node.set_description(n.description.as_str());
            }
            if let Some(value) = &n.value {
                node.set_value(value.as_str());
            }
            if let Some(on) = n.toggled {
                node.set_toggled(Toggled::from(on));
            }
            if let Some(on) = n.selected {
                node.set_selected(on);
            }
            if let Some([value, min, max, step]) = n.range {
                node.set_numeric_value(value);
                node.set_min_numeric_value(min);
                node.set_max_numeric_value(max);
                node.set_numeric_value_step(step);
            }
            if let Some(pos) = n.position_in_set {
                node.set_position_in_set(pos);
            }
            if let Some(size) = n.size_of_set {
                node.set_size_of_set(size);
            }
            if !n.children.is_empty() {
                node.set_children(n.children.iter().map(|&id| NodeId(id)).collect::<Vec<_>>());
            }
            let pixel = |v: f32| f64::from(v * self.scale);
            node.set_bounds(accesskit::Rect {
                x0: pixel(n.bounds.x),
                y0: pixel(n.bounds.y),
                x1: pixel(n.bounds.right()),
                y1: pixel(n.bounds.bottom()),
            });
            if !n.enabled {
                node.set_disabled();
            } else if matches!(n.role, AccessRole::TextInput | AccessRole::Slider) {
                // Typing and the arrow keys change the value; "set value" is not offered, as
                // nothing answers it.
                node.add_action(Action::Focus);
            } else if n.clickable {
                node.add_action(Action::Focus);
                node.add_action(Action::Click);
            }
            if n.focused {
                focus = NodeId(n.id);
            }
            nodes.push((NodeId(n.id), node));
        }

        TreeUpdate { nodes, tree: Some(TreeInfo::new(ROOT)), tree_id: TreeId::ROOT, focus }
    }

    /// Resolves an AccessKit node id back to the `(area, Id)` target in our UI.
    pub fn target_of(&self, node_id: u64) -> Option<Target> {
        self.targets.get(&node_id).copied()
    }
}

/// Encodes `(area, id)` into a stable non-zero AccessKit `NodeId`.
pub fn encode_id(area: usize, id: Id) -> u64 {
    let mut hasher = DefaultHasher::new();
    area.hash(&mut hasher);
    id.hash(&mut hasher);
    let mut out = hasher.finish();
    if out == 0 {
        out = 1;
    }
    out
}

/// Builds the full AccessKit [`Tree`] from the window's areas and interaction state.
pub fn build_tree<A: PartialEq>(
    window_title: &str,
    scale: f32,
    hosts: &[&Host<A>],
    ui: &Interaction,
) -> Tree {
    let mut builder = Builder { nodes: Vec::new(), targets: HashMap::new(), used_ids: HashSet::new(), ui };
    let mut root_children = Vec::new();
    let trapped = ui.focus_trapped();
    for (area, host) in hosts.iter().enumerate() {
        if trapped.is_some_and(|only| only != area) {
            continue;
        }
        if let (Some(tree), Some(placed)) = (host.tree(), host.placed()) {
            builder.walk(area, tree, placed, None, &mut root_children);
        }
    }
    Tree {
        name: window_title.to_owned(),
        root_children,
        nodes: builder.nodes,
        scale,
        targets: builder.targets,
    }
}

struct Builder<'a> {
    nodes: Vec<AccessNode>,
    targets: HashMap<u64, Target>,
    used_ids: HashSet<u64>,
    ui: &'a Interaction,
}

impl Builder<'_> {
    fn unique_id(&mut self, area: usize, id: Id) -> u64 {
        let mut ak_id = encode_id(area, id);
        while !self.used_ids.insert(ak_id) {
            ak_id = ak_id.wrapping_add(1).max(1);
        }
        ak_id
    }

    /// Walks `node`/`placed`, appending emitted child ids to `out_children`.
    /// `list_info` carries `(item_pos_1based, total_count)` when descending into a list/grid item.
    fn walk<A>(
        &mut self,
        area: usize,
        node: &Node<A>,
        placed: &Placed,
        list_info: Option<(usize, usize)>,
        out_children: &mut Vec<u64>,
    ) {
        if node.paint.opacity <= 0.0 || placed.rect.width <= 0.0 || placed.rect.height <= 0.0 {
            return;
        }

        // Lists and grids emit a container with `size_of_set` and attach 1-based position/count
        // to each built item row.
        if let Some((role, count)) = match &node.kind {
            Kind::List(spec) => Some((AccessRole::List, spec.count)),
            Kind::Grid(spec) => Some((AccessRole::Grid, spec.count)),
            _ => None,
        } {
            let ak_id = self.unique_id(area, placed.id);
            let mut item_children = Vec::new();
            for (child, child_placed) in node.children.iter().zip(&placed.children) {
                let item = child_placed.item.map(|i| (i as usize + 1, count));
                self.walk(area, child, child_placed, item, &mut item_children);
            }
            let name = node.access.name.as_deref().unwrap_or("").to_owned();
            let target = Target { area, id: placed.id };
            self.targets.insert(ak_id, target);
            self.nodes.push(AccessNode {
                id: ak_id,
                role,
                name,
                description: node.access.description.as_deref().unwrap_or("").to_owned(),
                value: None,
                toggled: None,
                selected: None,
                range: None,
                position_in_set: None,
                size_of_set: Some(count),
                bounds: placed.rect,
                enabled: !node.access.disabled,
                focused: self.ui.focused() == Some(target),
                clickable: false,
                children: item_children,
            });
            out_children.push(ak_id);
            return;
        }

        let Some(ak_role) = semantic_role(node) else {
            // Transparent layout container: flatten its children upward while propagating list_info.
            let mut item_info = list_info;
            for (child, child_placed) in node.children.iter().zip(&placed.children) {
                let before = out_children.len();
                self.walk(area, child, child_placed, item_info, out_children);
                if out_children.len() > before {
                    item_info = None;
                }
            }
            return;
        };

        let ak_id = self.unique_id(area, placed.id);
        let target = Target { area, id: placed.id };
        let focused = self.ui.focused() == Some(target);
        let marks = self.ui.marks(area);

        let mut name = node.access.name.as_deref().unwrap_or("").to_owned();
        let mut value = node.access.value_text.as_deref().map(str::to_owned);
        let mut range = None;
        let mut enabled = !node.access.disabled;

        match &node.kind {
            Kind::Text(spec) => {
                if name.is_empty() {
                    name = spec.text.to_string();
                }
            }
            Kind::Input(spec) => {
                if name.is_empty() {
                    name = spec
                        .label
                        .as_deref()
                        .filter(|s| !s.is_empty())
                        .or_else(|| (!spec.placeholder.is_empty()).then_some(spec.placeholder.as_ref()))
                        .unwrap_or("")
                        .to_owned();
                }
                let shown = marks
                    .and_then(|m| m.boxes.get(&placed.id))
                    .map(|look| look.text.to_string())
                    .unwrap_or_else(|| {
                        if spec.secret {
                            "•".repeat(spec.value.chars().count())
                        } else {
                            spec.value.to_string()
                        }
                    });
                value = Some(shown);
            }
            Kind::Slider(spec) => {
                enabled = spec.enabled;
                let live_val = marks
                    .and_then(|m| m.sliders.get(&placed.id).copied())
                    .unwrap_or(spec.value)
                    .clamp(0.0, 1.0);
                range = Some([f64::from(live_val), 0.0, 1.0, f64::from(spec.step)]);
            }
            Kind::Progress(spec) => {
                if let Some(v) = spec.value {
                    range = Some([f64::from(v.clamp(0.0, 1.0)), 0.0, 1.0, 0.01]);
                }
            }
            _ => {}
        }

        // If a clickable/interactive control didn't set an explicit name, fall back to its
        // descendant text so screen readers still hear it, though tests verify explicit names.
        let interactive = node.on.click.is_some()
            || matches!(node.kind, Kind::Input(_) | Kind::Slider(_))
            || matches!(
                node.access.role,
                Role::Button | Role::Switch | Role::CheckBox | Role::RadioButton | Role::Tab | Role::MenuItem
            );
        if name.is_empty() && interactive {
            name = collect_text(node);
        }

        // Containers (Dialog, Menu, TabList, ListItem) keep their semantic descendants as children;
        // leaf controls (Button, Switch, CheckBox, RadioButton, Tab, MenuItem) are atomic so a
        // screen reader doesn't duplicate their inner label text as a separate sibling.
        let mut child_ids = Vec::new();
        let keep_children = matches!(
            ak_role,
            AccessRole::Dialog | AccessRole::Menu | AccessRole::TabList | AccessRole::ListItem
        ) || matches!(node.kind, Kind::Input(_));
        if keep_children {
            for (child, child_placed) in node.children.iter().zip(&placed.children) {
                if ak_role == AccessRole::ListItem && matches!(child.kind, Kind::Text(_)) {
                    continue;
                }
                self.walk(area, child, child_placed, None, &mut child_ids);
            }
        }

        let (position_in_set, size_of_set) = match list_info {
            Some((pos, count)) => (Some(pos), Some(count)),
            None => (None, None),
        };
        let clickable = node.on.click.is_some();

        self.targets.insert(ak_id, target);
        self.nodes.push(AccessNode {
            id: ak_id,
            role: ak_role,
            name,
            description: node.access.description.as_deref().unwrap_or("").to_owned(),
            value,
            toggled: node.access.checked,
            selected: node.access.selected,
            range,
            position_in_set,
            size_of_set,
            bounds: placed.rect,
            enabled,
            focused,
            clickable,
            children: child_ids,
        });
        out_children.push(ak_id);
    }
}

fn semantic_role<A>(node: &Node<A>) -> Option<AccessRole> {
    let explicit = match node.access.role {
        Role::Default => None,
        Role::Button => Some(AccessRole::Button),
        Role::Switch => Some(AccessRole::Switch),
        Role::CheckBox => Some(AccessRole::CheckBox),
        Role::RadioButton => Some(AccessRole::RadioButton),
        Role::Tab => Some(AccessRole::Tab),
        Role::TabList => Some(AccessRole::TabList),
        Role::Slider => Some(AccessRole::Slider),
        Role::TextInput => Some(AccessRole::TextInput),
        Role::Menu => Some(AccessRole::Menu),
        Role::MenuItem => Some(AccessRole::MenuItem),
        Role::Dialog => Some(AccessRole::Dialog),
        Role::Tooltip => Some(AccessRole::Tooltip),
        Role::Status => Some(AccessRole::Status),
        Role::ProgressIndicator => Some(AccessRole::ProgressIndicator),
        Role::Heading => Some(AccessRole::Heading),
        Role::List => Some(AccessRole::List),
        Role::ListItem => Some(AccessRole::ListItem),
        Role::Grid => Some(AccessRole::Grid),
        Role::Image => Some(AccessRole::Image),
    };
    if explicit.is_some() {
        return explicit;
    }
    match &node.kind {
        Kind::Input(_) => Some(AccessRole::TextInput),
        Kind::Slider(_) => Some(AccessRole::Slider),
        Kind::Progress(_) => Some(AccessRole::ProgressIndicator),
        Kind::Text(_) => Some(AccessRole::Label),
        _ if node.on.click.is_some() => Some(AccessRole::Button),
        _ => None,
    }
}

fn collect_text<A>(node: &Node<A>) -> String {
    if let Kind::Text(spec) = &node.kind {
        return spec.text.to_string();
    }
    let parts: Vec<String> = node.children.iter().map(collect_text).filter(|s| !s.is_empty()).collect();
    parts.join(" ")
}

#[derive(Clone, Default)]
struct Queue(Arc<Mutex<VecDeque<AccessAction>>>);

struct Actions {
    queue: Queue,
    hwnd: isize,
}

impl ActionHandler for Actions {
    fn do_action(&mut self, request: ActionRequest) {
        let value = match request.data {
            Some(ActionData::Value(text)) => Some(text.to_string()),
            Some(ActionData::NumericValue(n)) => Some(n.to_string()),
            _ => None,
        };
        let asked = AccessAction { node_id: request.target_node.0, action: request.action, value };
        if let Ok(mut queue) = self.queue.0.lock() {
            queue.push_back(asked);
        }
        let hwnd = HWND(self.hwnd as *mut core::ffi::c_void);
        // SAFETY: posting never blocks; a destroyed window only makes it fail.
        let _ = unsafe { PostMessageW(Some(hwnd), WM_ACCESS_ACTION, WPARAM(0), LPARAM(0)) };
    }
}

struct Ready<F> {
    build: Option<F>,
    built: Option<Tree>,
}

impl<F: FnOnce() -> Option<Tree>> ActivationHandler for Ready<F> {
    fn request_initial_tree(&mut self) -> Option<TreeUpdate> {
        let tree = self.build.take()?()?;
        let update = tree.update();
        self.built = Some(tree);
        Some(update)
    }
}

/// The AccessKit adapter of one window, created while the window is still hidden.
pub(crate) struct Access {
    adapter: accesskit_windows::Adapter,
    queue: Queue,
    sent: Option<Tree>,
    /// True once a screen reader has requested the tree via `WM_GETOBJECT`.
    pub(crate) listening: bool,
}

/// Queued UI Automation events to raise after all borrows of window state have ended.
pub(crate) type Events = Option<accesskit_windows::QueuedEvents>;

impl Access {
    pub(crate) fn new(hwnd: HWND) -> Self {
        let queue = Queue::default();
        let actions = Actions { queue: queue.clone(), hwnd: hwnd.0 as isize };
        // Pass raw pointer across crate boundary (plan 4.3).
        Self {
            adapter: accesskit_windows::Adapter::new(accesskit_windows::HWND(hwnd.0), false, actions),
            queue,
            sent: None,
            listening: false,
        }
    }

    pub(crate) fn take_actions(&self) -> Vec<AccessAction> {
        self.queue.0.lock().map(|mut q| q.drain(..).collect()).unwrap_or_default()
    }

    /// Sends `tree` only when it differs from the last sent tree and a screen reader is active.
    pub(crate) fn changed(&mut self, tree: Tree) -> Events {
        if self.sent.as_ref() == Some(&tree) {
            return None;
        }
        let update = tree.update();
        self.sent = Some(tree);
        self.adapter.update_if_active(|| update)
    }

    pub(crate) fn focus(&mut self, focused: bool) -> Events {
        self.adapter.update_window_focus_state(focused)
    }

    /// Handles `WM_GETOBJECT`. `make_tree` is called ONLY if AccessKit actually activates for a
    /// UI Automation / client query. The caller must convert the returned value via [`result`]
    /// AFTER ending every borrow of window state.
    pub(crate) fn get_object<F: FnOnce() -> Option<Tree>>(
        &mut self,
        wparam: WPARAM,
        lparam: LPARAM,
        make_tree: F,
    ) -> Option<impl Into<accesskit_windows::LRESULT> + use<F>> {
        let mut ready = Ready { build: Some(make_tree), built: None };
        let answer = self.adapter.handle_wm_getobject(
            accesskit_windows::WPARAM(wparam.0),
            accesskit_windows::LPARAM(lparam.0),
            &mut ready,
        );
        if answer.is_some() {
            self.listening = true;
            if let Some(tree) = ready.built {
                self.sent = Some(tree);
            }
        }
        answer
    }
}

pub(crate) fn result(answer: impl Into<accesskit_windows::LRESULT>) -> LRESULT {
    let result: accesskit_windows::LRESULT = answer.into();
    LRESULT(result.0)
}
