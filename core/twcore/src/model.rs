//! Startbildschirm-Modell: Seiten mit Zellraster, Dock (Hotseat), Ordner und Persistenz.
//!
//! Das Verhalten folgt TouchWiz (SecLauncher2): bis zu 7 Seiten, Startseite in der Mitte,
//! Dock mit 4 frei belegbaren Plätzen + fester „Menü“-Taste, Tauschen im Dock,
//! Ordner auf Startseiten und im Dock, Verdrängen belegter Zellen beim Ablegen.

use serde::{Deserialize, Serialize};
use std::fs;
use std::io::Write;
use std::path::{Path, PathBuf};

pub const MODEL_VERSION: u32 = 1;
pub const DEFAULT_FOLDER_TITLE: &str = "Ordner";

#[derive(Debug, Clone, Copy, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "snake_case")]
pub enum Container {
    Desktop,
    Hotseat,
    /// Inhalt eines Ordners; `Item::folder` = Ordner-ID, `Item::x` = Rang im Ordner
    Folder,
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct Item {
    pub id: u64,
    /// "app", "widget" oder "folder"
    pub kind: String,
    pub container: Container,
    #[serde(default)]
    pub page: u32,
    pub x: u32,
    pub y: u32,
    #[serde(default = "one")]
    pub span_x: u32,
    #[serde(default = "one")]
    pub span_y: u32,
    /// Apps: "paket/klasse"; eingebaute Widgets: Widget-Typ (z. B. "tw_clock");
    /// System-Widgets: "appwidget:<id>"
    #[serde(default)]
    pub component: String,
    /// Seriennummer des Android-Nutzerprofils (0 = Hauptprofil)
    #[serde(default)]
    pub user: u64,
    /// Ordner-ID, wenn das Element in einem Ordner liegt (sonst 0)
    #[serde(default)]
    pub folder: u64,
    /// Ordnername
    #[serde(default, skip_serializing_if = "String::is_empty")]
    pub title: String,
}

fn one() -> u32 {
    1
}

impl Item {
    fn new(id: u64, kind: &str, container: Container, page: u32, x: u32, y: u32) -> Item {
        Item {
            id,
            kind: kind.into(),
            container,
            page,
            x,
            y,
            span_x: 1,
            span_y: 1,
            component: String::new(),
            user: 0,
            folder: 0,
            title: String::new(),
        }
    }

    fn app(id: u64, component: String, user: u64, container: Container, page: u32, x: u32, y: u32) -> Item {
        let mut it = Item::new(id, "app", container, page, x, y);
        it.component = component;
        it.user = user;
        it
    }

    fn overlaps(&self, page: u32, x: u32, y: u32, sx: u32, sy: u32) -> bool {
        self.container == Container::Desktop
            && self.page == page
            && x < self.x + self.span_x
            && self.x < x + sx
            && y < self.y + self.span_y
            && self.y < y + sy
    }
}

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq)]
pub struct Workspace {
    pub version: u32,
    pub cols: u32,
    pub rows: u32,
    pub pages: u32,
    pub home_page: u32,
    pub hotseat_slots: u32,
    pub next_id: u64,
    pub items: Vec<Item>,
    /// Pro Seite dauerhaft wahr, sobald ein Desktop-Element darauf lag.
    /// Alte Dateien enthalten keine rekonstruierbare Belegungshistorie.
    #[serde(default)]
    pub ever_occupied_pages: Vec<bool>,
}

#[derive(Debug, Clone, Deserialize)]
pub struct AppRef {
    pub component: String,
    #[serde(default)]
    pub user: u64,
}

/// Erstbelegung, ermittelt von der Kotlin-Seite anhand installierter Standard-Apps.
#[derive(Debug, Clone, Deserialize, Default)]
pub struct Defaults {
    #[serde(default)]
    pub hotseat: Vec<Option<AppRef>>,
    /// Apps der untersten Zeile der Startseite (wie im S3-Standardlayout)
    #[serde(default)]
    pub home_row: Vec<AppRef>,
    /// Apps der untersten Zeile der Seite links neben der Startseite
    #[serde(default)]
    pub left_row: Vec<AppRef>,
    /// eingebaute Widgets auf der Startseite: (typ, spanX, spanY)
    #[serde(default)]
    pub home_widgets: Vec<(String, u32, u32)>,
}

#[derive(Debug, Clone, Deserialize)]
#[serde(tag = "op", rename_all = "snake_case")]
pub enum Op {
    AddApp {
        component: String,
        #[serde(default)]
        user: u64,
        #[serde(default)]
        page: Option<u32>,
        #[serde(default)]
        x: Option<u32>,
        #[serde(default)]
        y: Option<u32>,
        /// belegte Zellen freiräumen statt auszuweichen
        #[serde(default)]
        push: bool,
    },
    AddWidget {
        component: String,
        page: u32,
        span_x: u32,
        span_y: u32,
        #[serde(default)]
        x: Option<u32>,
        #[serde(default)]
        y: Option<u32>,
        #[serde(default)]
        push: bool,
    },
    Move {
        id: u64,
        container: Container,
        #[serde(default)]
        page: u32,
        x: u32,
        y: u32,
        #[serde(default)]
        push: bool,
    },
    /// App direkt in einen freien Dockplatz legen (z. B. aus dem Anwendungsmenü gezogen)
    AddToHotseat {
        component: String,
        #[serde(default)]
        user: u64,
        slot: u32,
    },
    /// Neuer Ordner auf einer Seite; optional mit vorhandenem Element oder neuer App.
    CreateFolder {
        page: u32,
        #[serde(default)]
        x: Option<u32>,
        #[serde(default)]
        y: Option<u32>,
        #[serde(default)]
        title: String,
        #[serde(default)]
        item: Option<u64>,
        #[serde(default)]
        component: Option<String>,
        #[serde(default)]
        user: u64,
    },
    /// Element (`id`) oder neue App (`component`) auf ein Ziel fallen lassen:
    /// Ziel-Ordner -> hinzufügen, Ziel-App -> neuer Ordner an deren Platz.
    Merge {
        #[serde(default)]
        id: Option<u64>,
        #[serde(default)]
        component: Option<String>,
        #[serde(default)]
        user: u64,
        target: u64,
        #[serde(default)]
        title: String,
    },
    RenameFolder {
        id: u64,
        title: String,
    },
    /// Element innerhalb seines Ordners an einen anderen Rang verschieben
    ReorderInFolder {
        id: u64,
        rank: u32,
    },
    Remove {
        id: u64,
    },
    /// entfernt alle Verknüpfungen, deren App nicht mehr installiert ist
    Prune {
        installed: Vec<AppRef>,
    },
    AddPage {
        #[serde(default)]
        at: Option<u32>,
    },
    RemovePage {
        page: u32,
    },
    MovePage {
        from: u32,
        to: u32,
    },
    SetHomePage {
        page: u32,
    },
    SetGrid {
        cols: u32,
        rows: u32,
    },
}

#[derive(Debug, Clone, PartialEq, Serialize)]
pub enum ModelError {
    NoSpace,
    NotFound,
    MaxPages,
    MinPages,
    Occupied,
    Invalid(String),
    Io(String),
}

impl ModelError {
    pub fn code(&self) -> String {
        match self {
            ModelError::NoSpace => "no_space".into(),
            ModelError::NotFound => "not_found".into(),
            ModelError::MaxPages => "max_pages".into(),
            ModelError::MinPages => "min_pages".into(),
            ModelError::Occupied => "occupied".into(),
            ModelError::Invalid(s) => format!("invalid: {s}"),
            ModelError::Io(s) => format!("io: {s}"),
        }
    }
}

pub const MAX_PAGES: u32 = crate::profile::s3::MAX_PAGES;

/// Sentinel-Seite für vorübergehend „angehobene“ Elemente beim Verdrängen
const LIFTED: u32 = u32::MAX;

impl Workspace {
    pub fn new(cols: u32, rows: u32) -> Self {
        Workspace {
            version: MODEL_VERSION,
            cols: cols.max(1),
            rows: rows.max(1),
            pages: crate::profile::s3::DEFAULT_PAGES,
            home_page: crate::profile::s3::DEFAULT_HOME_PAGE,
            hotseat_slots: 4,
            next_id: 1,
            items: Vec::new(),
            ever_occupied_pages: vec![false; crate::profile::s3::DEFAULT_PAGES as usize],
        }
    }

    fn record_occupied_pages(&mut self) {
        self.ever_occupied_pages.resize(self.pages as usize, false);
        for it in &self.items {
            if it.container == Container::Desktop {
                if let Some(used) = self.ever_occupied_pages.get_mut(it.page as usize) {
                    *used = true;
                }
            }
        }
    }

    fn alloc_id(&mut self) -> u64 {
        let id = self.next_id;
        self.next_id += 1;
        id
    }

    fn idx(&self, id: u64) -> Result<usize, ModelError> {
        self.items.iter().position(|it| it.id == id).ok_or(ModelError::NotFound)
    }

    fn rect_free(&self, page: u32, x: u32, y: u32, sx: u32, sy: u32, ignore: Option<u64>) -> bool {
        if x + sx > self.cols || y + sy > self.rows {
            return false;
        }
        !self
            .items
            .iter()
            .any(|it| Some(it.id) != ignore && it.overlaps(page, x, y, sx, sy))
    }

    /// erste freie Position einer Seite, zeilenweise von oben links (wie TouchWiz)
    pub fn find_vacant(&self, page: u32, sx: u32, sy: u32, ignore: Option<u64>) -> Option<(u32, u32)> {
        if sx > self.cols || sy > self.rows {
            return None;
        }
        for y in 0..=(self.rows - sy) {
            for x in 0..=(self.cols - sx) {
                if self.rect_free(page, x, y, sx, sy, ignore) {
                    return Some((x, y));
                }
            }
        }
        None
    }

    /// freie Position möglichst nahe an (tx, ty)
    pub fn find_nearest(&self, page: u32, tx: u32, ty: u32, sx: u32, sy: u32, ignore: Option<u64>) -> Option<(u32, u32)> {
        if sx > self.cols || sy > self.rows {
            return None;
        }
        let mut best: Option<((u32, u32), i64)> = None;
        for y in 0..=(self.rows - sy) {
            for x in 0..=(self.cols - sx) {
                if self.rect_free(page, x, y, sx, sy, ignore) {
                    let dx = x as i64 - tx as i64;
                    let dy = y as i64 - ty as i64;
                    let d = dx * dx + dy * dy;
                    if best.map_or(true, |(_, bd)| d < bd) {
                        best = Some(((x, y), d));
                    }
                }
            }
        }
        best.map(|(p, _)| p)
    }

    fn hotseat_at(&self, slot: u32) -> Option<usize> {
        self.items
            .iter()
            .position(|it| it.container == Container::Hotseat && it.x == slot)
    }

    fn page_order_from_home(&self) -> Vec<u32> {
        // Startseite zuerst, dann abwechselnd rechts/links (wie TouchWiz beim Hinzufügen)
        let mut order = vec![self.home_page.min(self.pages.saturating_sub(1))];
        for d in 1..self.pages {
            let r = self.home_page + d;
            if r < self.pages {
                order.push(r);
            }
            if let Some(l) = self.home_page.checked_sub(d) {
                order.push(l);
            }
        }
        order
    }

    pub fn contains_app(&self, component: &str, user: u64) -> bool {
        self.items
            .iter()
            .any(|it| it.kind == "app" && it.component == component && it.user == user)
    }

    /// Elemente eines Ordners, nach Rang sortiert
    pub fn folder_items(&self, folder: u64) -> Vec<&Item> {
        let mut v: Vec<&Item> = self
            .items
            .iter()
            .filter(|it| it.container == Container::Folder && it.folder == folder)
            .collect();
        v.sort_by_key(|it| (it.x, it.id));
        v
    }

    fn reindex_folder(&mut self, folder: u64) {
        let ids: Vec<u64> = self.folder_items(folder).iter().map(|it| it.id).collect();
        for (rank, id) in ids.into_iter().enumerate() {
            if let Some(it) = self.items.iter_mut().find(|it| it.id == id) {
                it.x = rank as u32;
                it.y = 0;
            }
        }
    }

    /// Ein vorhandenes Element an das Ende eines Ordners hängen.
    fn put_into_folder(&mut self, id: u64, folder: u64) -> Result<(), ModelError> {
        let fidx = self.idx(folder)?;
        if self.items[fidx].kind != "folder" {
            return Err(ModelError::Invalid("not a folder".into()));
        }
        let idx = self.idx(id)?;
        if self.items[idx].kind != "app" {
            return Err(ModelError::Invalid("only apps in folders".into()));
        }
        let old = self.items[idx].clone();
        let rank = self.folder_items(folder).iter().filter(|it| it.id != id).count() as u32;
        let it = &mut self.items[idx];
        it.container = Container::Folder;
        it.folder = folder;
        it.page = 0;
        it.x = rank;
        it.y = 0;
        if old.container == Container::Folder && old.folder != folder {
            self.reindex_folder(old.folder);
        }
        self.reindex_folder(folder);
        Ok(())
    }

    /// Element `id` auf (page, x, y) setzen und überlappende Elemente auf die nächsten
    /// freien Zellen verdrängen. Alles oder nichts: bei Platzmangel bleibt der Zustand unverändert.
    fn place_with_push(&mut self, id: u64, page: u32, x: u32, y: u32) -> Result<(), ModelError> {
        let mut ws = self.clone();
        let idx = ws.idx(id)?;
        let old = ws.items[idx].clone();
        let (sx, sy) = (old.span_x, old.span_y);
        if x + sx > ws.cols || y + sy > ws.rows {
            return Err(ModelError::Invalid("out of grid".into()));
        }
        {
            let it = &mut ws.items[idx];
            it.container = Container::Desktop;
            it.folder = 0;
            it.page = page;
            it.x = x;
            it.y = y;
        }
        if old.container == Container::Folder {
            ws.reindex_folder(old.folder);
        }
        let mut displaced: Vec<Item> = ws
            .items
            .iter()
            .filter(|o| o.id != id && o.overlaps(page, x, y, sx, sy))
            .cloned()
            .collect();
        // in Lesereihenfolge neu platzieren (wie TouchWiz: nachrücken)
        displaced.sort_by_key(|o| (o.y, o.x));
        for o in &displaced {
            let i = ws.idx(o.id)?;
            ws.items[i].page = LIFTED;
        }
        for o in &displaced {
            let (nx, ny) = ws
                .find_nearest(page, o.x, o.y, o.span_x, o.span_y, Some(o.id))
                .ok_or(ModelError::NoSpace)?;
            let i = ws.idx(o.id)?;
            ws.items[i].page = page;
            ws.items[i].x = nx;
            ws.items[i].y = ny;
        }
        *self = ws;
        Ok(())
    }

    fn place_desktop(&mut self, id: u64, page: u32, x: u32, y: u32, push: bool) -> Result<(), ModelError> {
        if page >= self.pages {
            return Err(ModelError::Invalid("page".into()));
        }
        let idx = self.idx(id)?;
        let src = self.items[idx].clone();
        let (sx, sy) = (src.span_x.min(self.cols), src.span_y.min(self.rows));
        let tx = x.min(self.cols.saturating_sub(sx));
        let ty = y.min(self.rows.saturating_sub(sy));
        if !self.rect_free(page, tx, ty, sx, sy, Some(id)) && push && self.place_with_push(id, page, tx, ty).is_ok() {
            return Ok(());
        }
        let (nx, ny) = if self.rect_free(page, tx, ty, sx, sy, Some(id)) {
            (tx, ty)
        } else {
            self.find_nearest(page, tx, ty, sx, sy, Some(id)).ok_or(ModelError::NoSpace)?
        };
        let it = &mut self.items[idx];
        it.container = Container::Desktop;
        it.folder = 0;
        it.page = page;
        it.x = nx;
        it.y = ny;
        it.span_x = sx;
        it.span_y = sy;
        if src.container == Container::Folder {
            self.reindex_folder(src.folder);
        }
        Ok(())
    }

    pub fn apply(&mut self, op: Op) -> Result<(), ModelError> {
        self.record_occupied_pages();
        let result = self.apply_inner(op);
        if result.is_ok() {
            self.record_occupied_pages();
        }
        result
    }

    fn apply_inner(&mut self, op: Op) -> Result<(), ModelError> {
        match op {
            Op::AddApp { component, user, page, x, y, push } => {
                if component.is_empty() {
                    return Err(ModelError::Invalid("component".into()));
                }
                if let (Some(p), Some(x), Some(y)) = (page, x, y) {
                    if p >= self.pages {
                        return Err(ModelError::Invalid("page".into()));
                    }
                    let id = self.alloc_id();
                    // vorläufig angehoben anlegen, dann regulär platzieren
                    self.items.push(Item::app(id, component, user, Container::Desktop, LIFTED, 0, 0));
                    let r = self.place_desktop(id, p, x, y, push);
                    if r.is_err() {
                        self.items.retain(|it| it.id != id);
                    }
                    return r;
                }
                let pos = match page {
                    Some(p) if p < self.pages => self.find_vacant(p, 1, 1, None).map(|(x, y)| (p, x, y)),
                    _ => self
                        .page_order_from_home()
                        .into_iter()
                        .find_map(|p| self.find_vacant(p, 1, 1, None).map(|(x, y)| (p, x, y))),
                };
                let (p, x, y) = pos.ok_or(ModelError::NoSpace)?;
                let id = self.alloc_id();
                self.items.push(Item::app(id, component, user, Container::Desktop, p, x, y));
                Ok(())
            }
            Op::AddWidget { component, page, span_x, span_y, x, y, push } => {
                if page >= self.pages || span_x == 0 || span_y == 0 {
                    return Err(ModelError::Invalid("widget".into()));
                }
                let id = self.alloc_id();
                let mut it = Item::new(id, "widget", Container::Desktop, LIFTED, 0, 0);
                it.span_x = span_x.min(self.cols);
                it.span_y = span_y.min(self.rows);
                it.component = component;
                let (sx, sy) = (it.span_x, it.span_y);
                self.items.push(it);
                let r = match (x, y) {
                    (Some(x), Some(y)) => self.place_desktop(id, page, x, y, push),
                    _ => match self.find_vacant(page, sx, sy, Some(id)) {
                        Some((x, y)) => self.place_desktop(id, page, x, y, false),
                        None => Err(ModelError::NoSpace),
                    },
                };
                if r.is_err() {
                    self.items.retain(|it| it.id != id);
                }
                r
            }
            Op::Move { id, container, page, x, y, push } => {
                let idx = self.idx(id)?;
                let src = self.items[idx].clone();
                match container {
                    Container::Desktop => self.place_desktop(id, page, x, y, push),
                    Container::Hotseat => {
                        if src.kind != "app" && src.kind != "folder" {
                            return Err(ModelError::Invalid("only apps and folders in hotseat".into()));
                        }
                        if x >= self.hotseat_slots {
                            return Err(ModelError::Invalid("slot".into()));
                        }
                        if let Some(oidx) = self.hotseat_at(x) {
                            if oidx != idx {
                                if src.container == Container::Folder {
                                    // aus einem Ordner heraus wird nicht getauscht
                                    return Err(ModelError::Occupied);
                                }
                                // Tauschen: der bisherige Dockeintrag übernimmt den Ursprungsplatz
                                let other = &mut self.items[oidx];
                                other.container = src.container;
                                other.page = src.page;
                                other.x = src.x;
                                other.y = src.y;
                            }
                        }
                        let it = &mut self.items[idx];
                        it.container = Container::Hotseat;
                        it.folder = 0;
                        it.page = 0;
                        it.x = x;
                        it.y = 0;
                        it.span_x = 1;
                        it.span_y = 1;
                        if src.container == Container::Folder {
                            self.reindex_folder(src.folder);
                        }
                        Ok(())
                    }
                    Container::Folder => Err(ModelError::Invalid("use merge".into())),
                }
            }
            Op::AddToHotseat { component, user, slot } => {
                if component.is_empty() {
                    return Err(ModelError::Invalid("component".into()));
                }
                if slot >= self.hotseat_slots {
                    return Err(ModelError::Invalid("slot".into()));
                }
                if self.hotseat_at(slot).is_some() {
                    return Err(ModelError::Occupied);
                }
                let id = self.alloc_id();
                self.items.push(Item::app(id, component, user, Container::Hotseat, 0, slot, 0));
                Ok(())
            }
            Op::CreateFolder { page, x, y, title, item, component, user } => {
                if page >= self.pages {
                    return Err(ModelError::Invalid("page".into()));
                }
                if let Some(id) = item {
                    let i = self.idx(id)?;
                    if self.items[i].kind != "app" {
                        return Err(ModelError::Invalid("only apps in folders".into()));
                    }
                }
                let pos = match (x, y) {
                    (Some(x), Some(y)) if self.rect_free(page, x, y, 1, 1, item) => Some((x, y)),
                    (Some(x), Some(y)) => self.find_nearest(page, x, y, 1, 1, item),
                    _ => self.find_vacant(page, 1, 1, item),
                };
                let (fx, fy) = pos.ok_or(ModelError::NoSpace)?;
                let fid = self.alloc_id();
                let mut f = Item::new(fid, "folder", Container::Desktop, page, fx, fy);
                f.title = if title.trim().is_empty() { DEFAULT_FOLDER_TITLE.into() } else { title.trim().into() };
                self.items.push(f);
                if let Some(id) = item {
                    self.put_into_folder(id, fid)?;
                }
                if let Some(c) = component.filter(|c| !c.is_empty()) {
                    let id = self.alloc_id();
                    self.items.push(Item::app(id, c, user, Container::Folder, 0, 0, 0));
                    self.put_into_folder(id, fid)?;
                }
                Ok(())
            }
            Op::Merge { id, component, user, target, title } => {
                let tidx = self.idx(target)?;
                let t = self.items[tidx].clone();
                let moving = match (id, component) {
                    (Some(id), _) => {
                        if id == target {
                            return Err(ModelError::Invalid("self".into()));
                        }
                        let i = self.idx(id)?;
                        if self.items[i].kind != "app" {
                            return Err(ModelError::Invalid("only apps in folders".into()));
                        }
                        id
                    }
                    (None, Some(c)) if !c.is_empty() => {
                        let nid = self.alloc_id();
                        self.items.push(Item::app(nid, c, user, Container::Folder, 0, u32::MAX, 0));
                        nid
                    }
                    _ => return Err(ModelError::Invalid("nothing to merge".into())),
                };
                match t.kind.as_str() {
                    "folder" => self.put_into_folder(moving, target),
                    "app" if t.container != Container::Folder => {
                        let fid = self.alloc_id();
                        let mut f = Item::new(fid, "folder", t.container, t.page, t.x, t.y);
                        f.title = if title.trim().is_empty() { DEFAULT_FOLDER_TITLE.into() } else { title.trim().into() };
                        self.items.push(f);
                        self.put_into_folder(target, fid)?;
                        self.put_into_folder(moving, fid)
                    }
                    _ => Err(ModelError::Invalid("target".into())),
                }
            }
            Op::RenameFolder { id, title } => {
                let i = self.idx(id)?;
                if self.items[i].kind != "folder" {
                    return Err(ModelError::Invalid("not a folder".into()));
                }
                self.items[i].title = if title.trim().is_empty() { DEFAULT_FOLDER_TITLE.into() } else { title.trim().into() };
                Ok(())
            }
            Op::ReorderInFolder { id, rank } => {
                let i = self.idx(id)?;
                if self.items[i].container != Container::Folder {
                    return Err(ModelError::Invalid("not in folder".into()));
                }
                let folder = self.items[i].folder;
                let mut ids: Vec<u64> = self.folder_items(folder).iter().map(|it| it.id).collect();
                ids.retain(|x| *x != id);
                let r = (rank as usize).min(ids.len());
                ids.insert(r, id);
                for (n, fid) in ids.into_iter().enumerate() {
                    if let Some(it) = self.items.iter_mut().find(|it| it.id == fid) {
                        it.x = n as u32;
                    }
                }
                Ok(())
            }
            Op::Remove { id } => {
                let i = self.idx(id)?;
                let it = self.items[i].clone();
                self.items.retain(|x| x.id != id && !(it.kind == "folder" && x.folder == id));
                if it.container == Container::Folder {
                    self.reindex_folder(it.folder);
                }
                Ok(())
            }
            Op::Prune { installed } => {
                let folders: Vec<u64> = self.items.iter().filter(|i| i.kind == "folder").map(|i| i.id).collect();
                self.items.retain(|it| {
                    it.kind != "app"
                        || installed
                            .iter()
                            .any(|a| a.component == it.component && a.user == it.user)
                });
                for f in folders {
                    self.reindex_folder(f);
                }
                Ok(())
            }
            Op::AddPage { at } => {
                if self.pages >= MAX_PAGES {
                    return Err(ModelError::MaxPages);
                }
                let at = at.unwrap_or(self.pages).min(self.pages);
                self.ever_occupied_pages.insert(at as usize, false);
                for it in self.items.iter_mut() {
                    if it.container == Container::Desktop && it.page >= at {
                        it.page += 1;
                    }
                }
                if at <= self.home_page {
                    self.home_page += 1;
                }
                self.pages += 1;
                Ok(())
            }
            Op::RemovePage { page } => {
                if self.pages <= 1 {
                    return Err(ModelError::MinPages);
                }
                if page >= self.pages {
                    return Err(ModelError::Invalid("page".into()));
                }
                let removed_folders: Vec<u64> = self
                    .items
                    .iter()
                    .filter(|it| it.kind == "folder" && it.container == Container::Desktop && it.page == page)
                    .map(|it| it.id)
                    .collect();
                self.items.retain(|it| {
                    !(it.container == Container::Desktop && it.page == page)
                        && !(it.container == Container::Folder && removed_folders.contains(&it.folder))
                });
                for it in self.items.iter_mut() {
                    if it.container == Container::Desktop && it.page > page {
                        it.page -= 1;
                    }
                }
                self.pages -= 1;
                self.ever_occupied_pages.remove(page as usize);
                if self.home_page > page || self.home_page >= self.pages {
                    self.home_page = self.home_page.saturating_sub(1);
                }
                Ok(())
            }
            Op::MovePage { from, to } => {
                if from >= self.pages || to >= self.pages {
                    return Err(ModelError::Invalid("page".into()));
                }
                let map = |p: u32| -> u32 {
                    if p == from {
                        to
                    } else if from < to && p > from && p <= to {
                        p - 1
                    } else if to < from && p >= to && p < from {
                        p + 1
                    } else {
                        p
                    }
                };
                for it in self.items.iter_mut() {
                    if it.container == Container::Desktop {
                        it.page = map(it.page);
                    }
                }
                self.home_page = map(self.home_page);
                let used = self.ever_occupied_pages.remove(from as usize);
                self.ever_occupied_pages.insert(to as usize, used);
                Ok(())
            }
            Op::SetHomePage { page } => {
                if page >= self.pages {
                    return Err(ModelError::Invalid("page".into()));
                }
                self.home_page = page;
                Ok(())
            }
            Op::SetGrid { cols, rows } => {
                self.reflow(cols.max(1), rows.max(1));
                Ok(())
            }
        }
    }

    /// Rastergröße ändern; Elemente außerhalb werden auf freie Plätze umgesetzt,
    /// notfalls auf neue Seiten (bis MAX_PAGES), sonst verworfen.
    pub fn reflow(&mut self, cols: u32, rows: u32) {
        self.record_occupied_pages();
        if cols == self.cols && rows == self.rows {
            return;
        }
        self.cols = cols;
        self.rows = rows;
        let mut displaced: Vec<Item> = Vec::new();
        let mut kept: Vec<Item> = Vec::new();
        for mut it in std::mem::take(&mut self.items) {
            if it.container == Container::Desktop {
                it.span_x = it.span_x.min(cols);
                it.span_y = it.span_y.min(rows);
                if it.x + it.span_x > cols || it.y + it.span_y > rows {
                    displaced.push(it);
                    continue;
                }
            }
            kept.push(it);
        }
        self.items = kept;
        let mut dropped_folders = Vec::new();
        for mut it in displaced {
            let page_pref = it.page;
            let mut placed = None;
            let mut order = vec![page_pref];
            order.extend((0..self.pages).filter(|p| *p != page_pref));
            for p in order {
                if let Some((x, y)) = self.find_vacant(p, it.span_x, it.span_y, None) {
                    placed = Some((p, x, y));
                    break;
                }
            }
            if placed.is_none() && self.pages < MAX_PAGES {
                self.pages += 1;
                let p = self.pages - 1;
                placed = self.find_vacant(p, it.span_x, it.span_y, None).map(|(x, y)| (p, x, y));
            }
            match placed {
                Some((p, x, y)) => {
                    it.page = p;
                    it.x = x;
                    it.y = y;
                    self.items.push(it);
                }
                None if it.kind == "folder" => dropped_folders.push(it.id),
                None => {}
            }
        }
        self.items
            .retain(|it| !(it.container == Container::Folder && dropped_folders.contains(&it.folder)));
        self.record_occupied_pages();
    }

    pub fn init_defaults(&mut self, d: &Defaults) {
        self.record_occupied_pages();
        self.items.clear();
        self.next_id = 1;
        for (slot, app) in d.hotseat.iter().enumerate().take(self.hotseat_slots as usize) {
            if let Some(app) = app {
                let id = self.alloc_id();
                self.items.push(Item::app(
                    id,
                    app.component.clone(),
                    app.user,
                    Container::Hotseat,
                    0,
                    slot as u32,
                    0,
                ));
            }
        }
        let home = self.home_page;
        for (kind, sx, sy) in &d.home_widgets {
            let _ = self.apply(Op::AddWidget {
                component: kind.clone(),
                page: home,
                span_x: *sx,
                span_y: *sy,
                x: None,
                y: None,
                push: false,
            });
        }
        let bottom = self.rows.saturating_sub(1);
        for (i, app) in d.home_row.iter().enumerate().take(self.cols as usize) {
            let _ = self.apply(Op::AddApp {
                component: app.component.clone(),
                user: app.user,
                page: Some(home),
                x: Some(i as u32),
                y: Some(bottom),
                push: false,
            });
        }
        if home > 0 {
            for (i, app) in d.left_row.iter().enumerate().take(self.cols as usize) {
                let _ = self.apply(Op::AddApp {
                    component: app.component.clone(),
                    user: app.user,
                    page: Some(home - 1),
                    x: Some(i as u32),
                    y: Some(bottom),
                    push: false,
                });
            }
        }
    }
}

/// Modell mit Speicherort; jede erfolgreiche Änderung wird atomar gespeichert.
pub struct Store {
    pub path: PathBuf,
    pub ws: Workspace,
    pub fresh: bool,
}

impl Store {
    pub fn open(path: &Path, cols: u32, rows: u32) -> Store {
        let loaded = fs::read_to_string(path)
            .ok()
            .and_then(|s| serde_json::from_str::<Workspace>(&s).ok())
            .filter(|w| w.version == MODEL_VERSION && w.pages > 0);
        match loaded {
            Some(mut ws) => {
                // Reflow erfasst zuerst die im Altformat noch sichtbare Belegung;
                // früher geleerte Seiten lassen sich daraus nicht rekonstruieren.
                ws.reflow(cols, rows);
                Store { path: path.to_path_buf(), ws, fresh: false }
            }
            None => Store {
                path: path.to_path_buf(),
                ws: Workspace::new(cols, rows),
                fresh: true,
            },
        }
    }

    pub fn save(&self) -> Result<(), ModelError> {
        let json = serde_json::to_vec_pretty(&self.ws).map_err(|e| ModelError::Io(e.to_string()))?;
        let tmp = self.path.with_extension("json.tmp");
        {
            let mut f = fs::File::create(&tmp).map_err(|e| ModelError::Io(e.to_string()))?;
            f.write_all(&json).map_err(|e| ModelError::Io(e.to_string()))?;
            f.sync_all().map_err(|e| ModelError::Io(e.to_string()))?;
        }
        fs::rename(&tmp, &self.path).map_err(|e| ModelError::Io(e.to_string()))
    }

    pub fn apply(&mut self, op: Op) -> Result<(), ModelError> {
        let backup = self.ws.clone();
        match self.ws.apply(op) {
            Ok(()) => {
                if let Err(e) = self.save() {
                    self.ws = backup;
                    return Err(e);
                }
                self.fresh = false;
                Ok(())
            }
            Err(e) => {
                self.ws = backup;
                Err(e)
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn app(c: &str) -> AppRef {
        AppRef { component: c.into(), user: 0 }
    }

    fn add(w: &mut Workspace, c: &str, page: u32, x: u32, y: u32) -> u64 {
        w.apply(Op::AddApp { component: c.into(), user: 0, page: Some(page), x: Some(x), y: Some(y), push: false })
            .unwrap();
        w.items.iter().find(|i| i.component == c).unwrap().id
    }

    fn find<'a>(w: &'a Workspace, c: &str) -> &'a Item {
        w.items.iter().find(|i| i.component == c).unwrap()
    }

    fn merge(w: &mut Workspace, id: u64, target: u64) {
        w.apply(Op::Merge { id: Some(id), component: None, user: 0, target, title: String::new() }).unwrap();
    }

    fn first_folder(w: &Workspace) -> u64 {
        w.items.iter().find(|i| i.kind == "folder").unwrap().id
    }

    #[test]
    fn defaults_follow_s3_layout() {
        let mut w = Workspace::new(4, 5);
        w.init_defaults(&Defaults {
            hotseat: vec![Some(app("a/A")), Some(app("b/B")), None, Some(app("d/D"))],
            home_row: vec![app("cam/C"), app("st/S")],
            left_row: vec![app("x/X")],
            home_widgets: vec![("tw_clock".into(), 4, 2)],
        });
        assert_eq!(w.items.iter().filter(|i| i.container == Container::Hotseat).count(), 3);
        let clock = w.items.iter().find(|i| i.kind == "widget").unwrap();
        assert_eq!((clock.page, clock.x, clock.y, clock.span_x, clock.span_y), (3, 0, 0, 4, 2));
        let cam = find(&w, "cam/C");
        assert_eq!((cam.page, cam.x, cam.y), (3, 0, 4));
        assert_eq!(find(&w, "x/X").page, 2);
    }

    #[test]
    fn add_fills_home_first_then_neighbours() {
        let mut w = Workspace::new(2, 1);
        for i in 0..5 {
            w.apply(Op::AddApp { component: format!("p/{i}"), user: 0, page: None, x: None, y: None, push: false })
                .unwrap();
        }
        let pages: Vec<u32> = w.items.iter().map(|i| i.page).collect();
        assert_eq!(pages, vec![3, 3, 4, 4, 2]);
    }

    #[test]
    fn move_to_occupied_cell_uses_nearest_free_without_push() {
        let mut w = Workspace::new(4, 4);
        add(&mut w, "a/A", 0, 0, 0);
        let b = add(&mut w, "b/B", 0, 3, 3);
        w.apply(Op::Move { id: b, container: Container::Desktop, page: 0, x: 0, y: 0, push: false }).unwrap();
        let bi = find(&w, "b/B");
        assert!((bi.x, bi.y) == (1, 0) || (bi.x, bi.y) == (0, 1));
        assert_eq!((find(&w, "a/A").x, find(&w, "a/A").y), (0, 0));
    }

    #[test]
    fn push_displaces_occupant() {
        let mut w = Workspace::new(4, 4);
        add(&mut w, "a/A", 0, 0, 0);
        let b = add(&mut w, "b/B", 0, 3, 3);
        w.apply(Op::Move { id: b, container: Container::Desktop, page: 0, x: 0, y: 0, push: true }).unwrap();
        assert_eq!((find(&w, "b/B").x, find(&w, "b/B").y), (0, 0));
        let a = find(&w, "a/A");
        assert_eq!(a.page, 0);
        assert!((a.x, a.y) == (1, 0) || (a.x, a.y) == (0, 1));
    }

    #[test]
    fn push_widget_moves_several_items() {
        let mut w = Workspace::new(4, 4);
        for (i, c) in ["a/A", "b/B", "c/C", "d/D"].iter().enumerate() {
            add(&mut w, c, 0, i as u32, 0);
        }
        w.apply(Op::AddWidget { component: "tw_clock".into(), page: 0, span_x: 4, span_y: 2, x: Some(0), y: Some(0), push: true })
            .unwrap();
        let clock = w.items.iter().find(|i| i.kind == "widget").unwrap();
        assert_eq!((clock.x, clock.y), (0, 0));
        for c in ["a/A", "b/B", "c/C", "d/D"] {
            assert!(find(&w, c).y >= 2, "{c} not displaced");
        }
    }

    #[test]
    fn push_fails_atomically_when_page_full() {
        let mut w = Workspace::new(2, 1);
        add(&mut w, "a/A", 0, 0, 0);
        add(&mut w, "b/B", 0, 1, 0);
        let before = w.clone();
        let r = w.apply(Op::AddApp { component: "c/C".into(), user: 0, page: Some(0), x: Some(0), y: Some(0), push: true });
        assert_eq!(r, Err(ModelError::NoSpace));
        assert_eq!(w.items, before.items);
    }

    #[test]
    fn hotseat_swap() {
        let mut w = Workspace::new(4, 4);
        w.init_defaults(&Defaults { hotseat: vec![Some(app("a/A"))], ..Default::default() });
        let b = add(&mut w, "b/B", 1, 2, 2);
        w.apply(Op::Move { id: b, container: Container::Hotseat, page: 0, x: 0, y: 0, push: false }).unwrap();
        let a = find(&w, "a/A");
        assert_eq!((a.container, a.page, a.x, a.y), (Container::Desktop, 1, 2, 2));
        let b = find(&w, "b/B");
        assert_eq!((b.container, b.x), (Container::Hotseat, 0));
    }

    #[test]
    fn add_to_hotseat_only_into_free_slot() {
        let mut w = Workspace::new(4, 4);
        w.init_defaults(&Defaults { hotseat: vec![Some(app("a/A"))], ..Default::default() });
        assert_eq!(
            w.apply(Op::AddToHotseat { component: "b/B".into(), user: 0, slot: 0 }),
            Err(ModelError::Occupied)
        );
        w.apply(Op::AddToHotseat { component: "b/B".into(), user: 0, slot: 3 }).unwrap();
        let b = find(&w, "b/B");
        assert_eq!((b.container, b.x), (Container::Hotseat, 3));
        assert!(matches!(
            w.apply(Op::AddToHotseat { component: "c/C".into(), user: 0, slot: 4 }),
            Err(ModelError::Invalid(_))
        ));
    }

    #[test]
    fn merge_two_apps_creates_folder_in_place() {
        let mut w = Workspace::new(4, 4);
        let a = add(&mut w, "a/A", 2, 1, 1);
        let b = add(&mut w, "b/B", 2, 3, 3);
        merge(&mut w, b, a);
        let f = w.items.iter().find(|i| i.kind == "folder").unwrap().clone();
        assert_eq!((f.container, f.page, f.x, f.y, f.title.as_str()), (Container::Desktop, 2, 1, 1, "Ordner"));
        let inside: Vec<&str> = w.folder_items(f.id).iter().map(|i| i.component.as_str()).collect();
        assert_eq!(inside, vec!["a/A", "b/B"]);
        assert!(w.rect_free(2, 3, 3, 1, 1, None));
    }

    #[test]
    fn merge_in_hotseat_and_new_app_into_folder() {
        let mut w = Workspace::new(4, 4);
        w.init_defaults(&Defaults { hotseat: vec![Some(app("a/A"))], ..Default::default() });
        let a = find(&w, "a/A").id;
        w.apply(Op::Merge { id: None, component: Some("n/N".into()), user: 0, target: a, title: "Spiele".into() })
            .unwrap();
        let f = w.items.iter().find(|i| i.kind == "folder").unwrap().clone();
        assert_eq!((f.container, f.x, f.title.as_str()), (Container::Hotseat, 0, "Spiele"));
        assert_eq!(w.folder_items(f.id).len(), 2);
        let c = add(&mut w, "c/C", 0, 0, 0);
        merge(&mut w, c, f.id);
        let ranks: Vec<u32> = w.folder_items(f.id).iter().map(|i| i.x).collect();
        assert_eq!(ranks, vec![0, 1, 2]);
    }

    #[test]
    fn drag_out_of_folder_reindexes_and_remove_folder_removes_content() {
        let mut w = Workspace::new(4, 4);
        let a = add(&mut w, "a/A", 0, 0, 0);
        let b = add(&mut w, "b/B", 0, 1, 0);
        let c = add(&mut w, "c/C", 0, 2, 0);
        merge(&mut w, b, a);
        let f = first_folder(&w);
        merge(&mut w, c, f);
        w.apply(Op::Move { id: b, container: Container::Desktop, page: 1, x: 2, y: 2, push: false }).unwrap();
        let ranks: Vec<(String, u32)> = w.folder_items(f).iter().map(|i| (i.component.clone(), i.x)).collect();
        assert_eq!(ranks, vec![("a/A".into(), 0), ("c/C".into(), 1)]);
        assert_eq!(find(&w, "b/B").folder, 0);
        w.apply(Op::RenameFolder { id: f, title: "  Werkzeuge ".into() }).unwrap();
        assert_eq!(w.items.iter().find(|i| i.id == f).unwrap().title, "Werkzeuge");
        w.apply(Op::ReorderInFolder { id: c, rank: 0 }).unwrap();
        assert_eq!(w.folder_items(f)[0].component, "c/C");
        w.apply(Op::Remove { id: f }).unwrap();
        assert!(w.items.iter().all(|i| i.component != "a/A" && i.component != "c/C"));
        assert_eq!(w.items.len(), 1);
    }

    #[test]
    fn folders_cannot_be_nested_and_widgets_not_inside() {
        let mut w = Workspace::new(4, 4);
        let a = add(&mut w, "a/A", 0, 0, 0);
        let b = add(&mut w, "b/B", 0, 1, 0);
        merge(&mut w, b, a);
        let f = first_folder(&w);
        w.apply(Op::CreateFolder { page: 0, x: None, y: None, title: String::new(), item: None, component: None, user: 0 })
            .unwrap();
        let g = w.items.iter().filter(|i| i.kind == "folder").map(|i| i.id).max().unwrap();
        assert!(w.apply(Op::Merge { id: Some(f), component: None, user: 0, target: g, title: String::new() }).is_err());
        w.apply(Op::AddWidget { component: "tw_search".into(), page: 1, span_x: 4, span_y: 1, x: None, y: None, push: false })
            .unwrap();
        let wid = w.items.iter().find(|i| i.kind == "widget").unwrap().id;
        assert!(w.apply(Op::Merge { id: Some(wid), component: None, user: 0, target: g, title: String::new() }).is_err());
    }

    #[test]
    fn create_folder_with_item_and_with_app() {
        let mut w = Workspace::new(4, 4);
        let a = add(&mut w, "a/A", 3, 2, 2);
        w.apply(Op::CreateFolder { page: 3, x: Some(2), y: Some(2), title: "Neu".into(), item: Some(a), component: None, user: 0 })
            .unwrap();
        let f = w.items.iter().find(|i| i.kind == "folder").unwrap().clone();
        assert_eq!((f.page, f.x, f.y), (3, 2, 2));
        assert_eq!(w.folder_items(f.id)[0].component, "a/A");
        w.apply(Op::CreateFolder { page: 3, x: None, y: None, title: String::new(), item: None, component: Some("z/Z".into()), user: 0 })
            .unwrap();
        let g = w.items.iter().filter(|i| i.kind == "folder").max_by_key(|i| i.id).unwrap().clone();
        assert_eq!((g.x, g.y, g.title.as_str()), (0, 0, "Ordner"));
        assert_eq!(w.folder_items(g.id)[0].component, "z/Z");
    }

    #[test]
    fn pages_add_remove_move_and_limits() {
        let mut w = Workspace::new(4, 4);
        assert_eq!(w.apply(Op::AddPage { at: None }), Err(ModelError::MaxPages));
        w.apply(Op::AddApp { component: "a/A".into(), user: 0, page: Some(5), x: None, y: None, push: false }).unwrap();
        w.apply(Op::RemovePage { page: 1 }).unwrap();
        assert_eq!(w.pages, 6);
        assert_eq!(w.home_page, 2);
        assert_eq!(w.items[0].page, 4);
        w.apply(Op::AddPage { at: Some(0) }).unwrap();
        assert_eq!(w.home_page, 3);
        assert_eq!(w.items[0].page, 5);
        w.apply(Op::MovePage { from: 5, to: 0 }).unwrap();
        assert_eq!(w.items[0].page, 0);
        assert_eq!(w.home_page, 4);
        w.apply(Op::MovePage { from: 4, to: 6 }).unwrap();
        assert_eq!(w.home_page, 6);
        assert!(w.apply(Op::MovePage { from: 0, to: 7 }).is_err());
    }

    #[test]
    fn remove_page_removes_folder_content() {
        let mut w = Workspace::new(4, 4);
        let a = add(&mut w, "a/A", 1, 0, 0);
        let b = add(&mut w, "b/B", 1, 1, 0);
        merge(&mut w, b, a);
        add(&mut w, "c/C", 2, 0, 0);
        w.apply(Op::RemovePage { page: 1 }).unwrap();
        assert_eq!(w.items.len(), 1);
        assert_eq!(find(&w, "c/C").page, 1);
    }

    #[test]
    fn reflow_moves_out_of_range_items() {
        let mut w = Workspace::new(4, 5);
        add(&mut w, "a/A", 3, 0, 4);
        w.reflow(4, 4);
        let a = &w.items[0];
        assert!(a.y < 4);
        assert_eq!(a.page, 3);
    }

    #[test]
    fn prune_removes_uninstalled_also_inside_folders() {
        let mut w = Workspace::new(4, 4);
        let a = add(&mut w, "a/A", 0, 0, 0);
        let b = add(&mut w, "b/B", 0, 1, 0);
        let c = add(&mut w, "c/C", 0, 2, 0);
        merge(&mut w, b, a);
        let f = first_folder(&w);
        merge(&mut w, c, f);
        w.apply(Op::Prune { installed: vec![app("c/C")] }).unwrap();
        let inside: Vec<(String, u32)> = w.folder_items(f).iter().map(|i| (i.component.clone(), i.x)).collect();
        assert_eq!(inside, vec![("c/C".into(), 0)]);
    }

    #[test]
    fn store_roundtrip_and_failed_op_is_rolled_back() {
        let dir = std::env::temp_dir().join(format!("twcore-test-{}", std::process::id()));
        let _ = std::fs::create_dir_all(&dir);
        let path = dir.join("ws.json");
        let _ = std::fs::remove_file(&path);
        let mut s = Store::open(&path, 4, 4);
        assert!(s.fresh);
        s.apply(Op::AddApp { component: "a/A".into(), user: 0, page: None, x: None, y: None, push: false }).unwrap();
        assert!(s.apply(Op::Remove { id: 999 }).is_err());
        let s2 = Store::open(&path, 4, 4);
        assert!(!s2.fresh);
        assert_eq!(s2.ws.items.len(), 1);
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn empty_page_history_survives_store_reopen() {
        let dir = std::env::temp_dir().join(format!("twcore-empty-history-{}", std::process::id()));
        fs::create_dir_all(&dir).unwrap();
        let path = dir.join("ws.json");
        let _ = fs::remove_file(&path);
        let mut store = Store::open(&path, 4, 4);
        store
            .apply(Op::AddApp {
                component: "a/A".into(),
                user: 0,
                page: Some(1),
                x: Some(0),
                y: Some(0),
                push: false,
            })
            .unwrap();
        let id = store.ws.items[0].id;
        store.apply(Op::Remove { id }).unwrap();
        let reopened = Store::open(&path, 4, 4);
        assert!(!reopened.fresh);
        assert!(reopened.ws.items.is_empty());
        let snapshot = serde_json::to_value(&reopened.ws).unwrap();
        assert_eq!(snapshot["ever_occupied_pages"][1], serde_json::json!(true));
        assert_eq!(snapshot["ever_occupied_pages"][0], serde_json::json!(false));
        fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn page_history_follows_page_identity() {
        let mut w = Workspace::new(4, 4);
        let a = add(&mut w, "a/A", 1, 0, 0);
        w.apply(Op::Remove { id: a }).unwrap();
        let b = add(&mut w, "b/B", 5, 2, 3);
        w.apply(Op::RemovePage { page: 0 }).unwrap();
        assert_eq!(
            w.ever_occupied_pages,
            vec![true, false, false, false, true, false]
        );
        w.apply(Op::AddPage { at: Some(0) }).unwrap();
        assert_eq!(
            w.ever_occupied_pages,
            vec![false, true, false, false, false, true, false]
        );
        w.apply(Op::MovePage { from: 1, to: 6 }).unwrap();
        assert_eq!(
            w.ever_occupied_pages,
            vec![false, false, false, false, true, false, true]
        );
        assert_eq!(
            (find(&w, "b/B").id, find(&w, "b/B").page, w.home_page),
            (b, 4, 2)
        );
        w.apply(Op::MovePage { from: 6, to: 0 }).unwrap();
        assert_eq!(
            w.ever_occupied_pages,
            vec![true, false, false, false, false, true, false]
        );
        w.apply(Op::RemovePage { page: 0 }).unwrap();
        w.apply(Op::AddPage { at: None }).unwrap();
        assert_eq!(
            w.ever_occupied_pages,
            vec![false, false, false, false, true, false, false]
        );
        assert_eq!(
            (find(&w, "b/B").id, find(&w, "b/B").page, w.home_page),
            (b, 4, 2)
        );
        let before = w.clone();
        assert_eq!(w.apply(Op::AddPage { at: None }), Err(ModelError::MaxPages));
        assert!(w.apply(Op::MovePage { from: 0, to: 7 }).is_err());
        assert!(w.apply(Op::RemovePage { page: 7 }).is_err());
        assert_eq!(w, before);
    }

    #[test]
    fn legacy_store_infers_only_current_desktop_occupancy() {
        let dir =
            std::env::temp_dir().join(format!("twcore-history-legacy-{}", std::process::id()));
        fs::create_dir_all(&dir).unwrap();
        let path = dir.join("ws.json");
        let mut w = Workspace::new(4, 4);
        let a = add(&mut w, "removed/A", 1, 0, 0);
        w.apply(Op::Remove { id: a }).unwrap();
        w.apply(Op::AddToHotseat {
            component: "dock/A".into(),
            user: 0,
            slot: 0,
        })
        .unwrap();
        let dock = find(&w, "dock/A").id;
        w.apply(Op::Merge {
            id: None,
            component: Some("dock/B".into()),
            user: 0,
            target: dock,
            title: "Dock".into(),
        })
        .unwrap();
        add(&mut w, "desktop/A", 3, 1, 2);
        w.apply(Op::AddWidget {
            component: "appwidget:42".into(),
            page: 4,
            span_x: 2,
            span_y: 2,
            x: None,
            y: None,
            push: false,
        })
        .unwrap();
        let mut legacy = serde_json::to_value(&w).unwrap();
        legacy
            .as_object_mut()
            .unwrap()
            .remove("ever_occupied_pages");
        fs::write(&path, serde_json::to_vec(&legacy).unwrap()).unwrap();
        let mut store = Store::open(&path, 4, 4);
        assert!(!store.fresh);
        assert_eq!(store.ws.items, w.items);
        assert_eq!(store.ws.next_id, w.next_id);
        // Seite 1 war früher belegt; diese Information ist im Altformat verloren.
        assert_eq!(
            store.ws.ever_occupied_pages,
            vec![false, false, false, true, true, false, false]
        );
        store
            .apply(Op::Prune {
                installed: vec![app("dock/A"), app("dock/B")],
            })
            .unwrap();
        let reopened = Store::open(&path, 4, 4);
        assert_eq!(
            reopened.ws.ever_occupied_pages,
            store.ws.ever_occupied_pages
        );
        assert!(reopened
            .ws
            .items
            .iter()
            .any(|it| it.component == "appwidget:42"));
        fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn reflow_records_newly_occupied_pages() {
        let mut w = Workspace::new(2, 1);
        w.apply(Op::RemovePage { page: 6 }).unwrap();
        for page in 0..w.pages {
            add(&mut w, &format!("page/{page}"), page, 0, 0);
        }
        let moved = add(&mut w, "overflow/A", 0, 1, 0);
        let next_id = w.next_id;
        w.reflow(1, 1);
        assert_eq!(w.pages, 7);
        assert_eq!(w.ever_occupied_pages, vec![true; 7]);
        assert_eq!(w.next_id, next_id);
        assert_eq!(
            (find(&w, "overflow/A").id, find(&w, "overflow/A").page),
            (moved, 6)
        );
        w.apply(Op::Remove { id: moved }).unwrap();
        assert!(w.ever_occupied_pages[6]);
    }

    #[test]
    fn legacy_history_is_recorded_before_direct_workspace_changes() {
        let mut source = Workspace::new(4, 4);
        let id = add(&mut source, "a/A", 3, 0, 0);
        let mut legacy = serde_json::to_value(&source).unwrap();
        legacy
            .as_object_mut()
            .unwrap()
            .remove("ever_occupied_pages");
        for change in ["remove", "defaults", "same_grid", "move_page"] {
            let mut w: Workspace = serde_json::from_value(legacy.clone()).unwrap();
            let mut expected = vec![false; 7];
            match change {
                "remove" => w.apply(Op::Remove { id }).unwrap(),
                "defaults" => w.init_defaults(&Defaults {
                    hotseat: vec![Some(app("dock/A"))],
                    ..Default::default()
                }),
                "same_grid" => w.reflow(4, 4),
                "move_page" => w.apply(Op::MovePage { from: 3, to: 1 }).unwrap(),
                _ => unreachable!(),
            }
            expected[if change == "move_page" { 1 } else { 3 }] = true;
            assert_eq!(w.ever_occupied_pages, expected, "{change}");
        }
    }

    #[test]
    fn desktop_history_excludes_dock_and_folder_contents() {
        let mut w = Workspace::new(4, 4);
        w.apply(Op::AddToHotseat {
            component: "dock/A".into(),
            user: 0,
            slot: 0,
        })
        .unwrap();
        let dock = find(&w, "dock/A").id;
        w.apply(Op::Merge {
            id: None,
            component: Some("dock/B".into()),
            user: 0,
            target: dock,
            title: String::new(),
        })
        .unwrap();
        assert_eq!(w.ever_occupied_pages, vec![false; 7]);
        let child = find(&w, "dock/B").id;
        w.apply(Op::Move {
            id: child,
            container: Container::Desktop,
            page: 2,
            x: 1,
            y: 2,
            push: false,
        })
        .unwrap();
        w.apply(Op::Move {
            id: child,
            container: Container::Desktop,
            page: 3,
            x: 2,
            y: 1,
            push: true,
        })
        .unwrap();
        w.apply(Op::Move {
            id: child,
            container: Container::Hotseat,
            page: 0,
            x: 3,
            y: 0,
            push: false,
        })
        .unwrap();
        assert_eq!(find(&w, "dock/B").id, child);
        w.apply(Op::AddWidget {
            component: "appwidget:42".into(),
            page: 4,
            span_x: 2,
            span_y: 2,
            x: None,
            y: None,
            push: false,
        })
        .unwrap();
        let widget = find(&w, "appwidget:42").id;
        w.apply(Op::Remove { id: widget }).unwrap();
        w.apply(Op::CreateFolder {
            page: 5,
            x: None,
            y: None,
            title: String::new(),
            item: None,
            component: None,
            user: 0,
        })
        .unwrap();
        let folder = w
            .items
            .iter()
            .find(|it| it.kind == "folder" && it.container == Container::Desktop)
            .unwrap()
            .id;
        w.apply(Op::Remove { id: folder }).unwrap();
        add(&mut w, "pruned/A", 1, 0, 0);
        w.apply(Op::Prune {
            installed: vec![app("dock/A"), app("dock/B")],
        })
        .unwrap();
        assert!(w.items.iter().all(|it| it.container != Container::Desktop));
        assert_eq!(
            w.ever_occupied_pages,
            vec![false, true, true, true, true, true, false]
        );
    }

    #[test]
    fn defaults_preserve_history_without_counting_dock_only_or_failed_placements() {
        let mut w = Workspace::new(4, 4);
        w.init_defaults(&Defaults {
            hotseat: vec![Some(app("dock/A"))],
            home_widgets: vec![("invalid".into(), 0, 1)],
            ..Default::default()
        });
        assert_eq!(w.ever_occupied_pages, vec![false; 7]);
        w.init_defaults(&Defaults {
            hotseat: vec![Some(app("dock/A"))],
            home_row: vec![app("home/A")],
            left_row: vec![app("left/A")],
            home_widgets: vec![("tw_weather".into(), 4, 2)],
        });
        let expected = vec![false, false, true, true, false, false, false];
        assert_eq!(w.ever_occupied_pages, expected);
        w.init_defaults(&Defaults::default());
        assert!(w.items.is_empty());
        assert_eq!(w.ever_occupied_pages, expected);
    }

    #[test]
    fn store_failures_roll_back_history_items_ids_and_persisted_bytes() {
        let dir =
            std::env::temp_dir().join(format!("twcore-history-rollback-{}", std::process::id()));
        fs::create_dir_all(&dir).unwrap();
        let path = dir.join("ws.json");
        let _ = fs::remove_file(&path);
        let mut store = Store::open(&path, 1, 1);
        store
            .apply(Op::AddWidget {
                component: "appwidget:42".into(),
                page: 0,
                span_x: 1,
                span_y: 1,
                x: None,
                y: None,
                push: false,
            })
            .unwrap();
        let widget = store.ws.items[0].id;
        let before = store.ws.clone();
        let bytes = fs::read(&path).unwrap();
        for op in [
            Op::AddApp {
                component: "full/A".into(),
                user: 0,
                page: Some(0),
                x: Some(0),
                y: Some(0),
                push: true,
            },
            Op::Merge {
                id: None,
                component: Some("orphan/A".into()),
                user: 0,
                target: widget,
                title: String::new(),
            },
            Op::Move {
                id: widget,
                container: Container::Desktop,
                page: 7,
                x: 0,
                y: 0,
                push: false,
            },
        ] {
            assert!(store.apply(op).is_err());
            assert_eq!(store.ws, before);
            assert_eq!(fs::read(&path).unwrap(), bytes);
        }
        // Einen echten Speicherfehler erzwingen, ohne Rechte/Umask vorauszusetzen.
        let tmp = path.with_extension("json.tmp");
        fs::create_dir(&tmp).unwrap();
        let result = store.apply(Op::Move {
            id: widget,
            container: Container::Desktop,
            page: 1,
            x: 0,
            y: 0,
            push: false,
        });
        assert!(matches!(result, Err(ModelError::Io(_))));
        assert_eq!(store.ws, before);
        assert_eq!(fs::read(&path).unwrap(), bytes);
        fs::remove_dir(&tmp).unwrap();
        assert_eq!(Store::open(&path, 1, 1).ws, before);
        fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn partial_history_is_aligned_and_reconciled_without_changing_items() {
        let dir =
            std::env::temp_dir().join(format!("twcore-history-repair-{}", std::process::id()));
        fs::create_dir_all(&dir).unwrap();
        let path = dir.join("ws.json");
        let mut source = Workspace::new(4, 4);
        add(&mut source, "a/A", 3, 1, 2);
        for history in [vec![], vec![true], vec![true; 9]] {
            source.ever_occupied_pages = history.clone();
            fs::write(&path, serde_json::to_vec(&source).unwrap()).unwrap();
            let store = Store::open(&path, 4, 4);
            let mut expected = history;
            expected.resize(7, false);
            expected[3] = true;
            assert!(!store.fresh);
            assert_eq!(store.ws.ever_occupied_pages, expected);
            assert_eq!(store.ws.items, source.items);
            assert_eq!(store.ws.next_id, source.next_id);
            store.save().unwrap();
            assert_eq!(Store::open(&path, 4, 4).ws, store.ws);
        }
        fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn old_json_without_folder_fields_still_loads() {
        let json = r#"{"version":1,"cols":4,"rows":4,"pages":7,"home_page":3,"hotseat_slots":4,"next_id":2,
            "items":[{"id":1,"kind":"app","container":"desktop","page":3,"x":0,"y":0,"span_x":1,"span_y":1,"component":"a/A","user":0}]}"#;
        let w: Workspace = serde_json::from_str(json).unwrap();
        assert_eq!(w.items[0].folder, 0);
        assert!(w.items[0].title.is_empty());
    }
}
