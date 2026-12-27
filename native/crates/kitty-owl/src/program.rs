//! Ein geladenes Widget zur Laufzeit: State, Quellen, Lets, Trigger, Handler und der Knotenbaum.
//!
//! Der Host (Kotlin) holt sich mit [`Runtime::sources`] die Quellen samt fertigen Befehlen/URLs,
//! führt sie aus und gibt die Ergebnisse mit [`Runtime::set_source`] zurück. [`Runtime::render`]
//! baut den Baum, den Compose zeichnet; Taps gehen über [`Runtime::fire`] zurück und liefern
//! Aktionen (run, url, notify …), die der Host ausführt. Nichts hier startet selbst Prozesse
//! oder geht ins Netz.

use std::cell::{Cell, RefCell};
use std::collections::{HashMap, HashSet};
use std::rc::Rc;

use crate::ast::{Body, Call, Decl, Expr, Handler, Item, Stmt, Widget};
use crate::builtins::{ACTIONS, color_of, iterable};
use crate::eval::{intern, Ev, Globals, R, Scope, WidgetError, err};
use crate::value::{Map, Value};

/** Höchstens so viele Knoten pro Baum, wie upstream. */
pub const MAX_NODES: usize = 500;

/** Eingebaute Namen, die der Host pro Kachel liefert (upstream Schema.kt TILE). */
const TILE: &[&str] = &[
    "cols",
    "rows",
    "tileWidth",
    "tileHeight",
    "screenWidth",
    "screenHeight",
    "screenInset",
    "screenTop",
    "screenLeft",
    "screenRight",
    "screenRadius",
    "corners",
    "gapsIn",
    "gapsOut",
    "borderWidth",
    "tileOpacity",
    "tileFrost",
    "pixelIcons",
    "linux",
];

/** Eigenschaften mit festem Wortschatz: `align: center` ist der Text "center" (upstream Schema.kt ENUMS). */
fn enum_word(prop: &str, word: &str) -> bool {
    let words: &[&str] = match prop {
        "style" => &["huge", "title", "body", "small", "muted", "label"],
        "align" => &[
            "start",
            "center",
            "end",
            "top",
            "bottom",
            "topStart",
            "topEnd",
            "bottomStart",
            "bottomEnd",
        ],
        "justify" => &["start", "center", "end", "spaceBetween", "spaceAround", "spaceEvenly"],
        "fit" => &["contain", "cover", "fill"],
        "font" => &["mono", "sans", "serif", "icon"],
        "fill" => &["width", "height"],
        "cap" => &["round", "butt", "square"],
        "position" => &["above", "below"],
        "drag" => &["horizontal", "vertical"],
        "radius" => &["screen"],
        _ => return false,
    };
    words.contains(&word)
}

fn prop_value(ev: &Ev, name: &str, e: &Expr, scope: &Scope) -> R<Value> {
    if let Expr::Name(w, _) = e
        && enum_word(name, w)
    {
        return Ok(Value::str(w.as_str()));
    }
    ev.eval(e, scope)
}

/** Canvas-Zeichenbefehle; die mit Gruppe nehmen `{ … }` (upstream Schema.kt DRAW). */
pub const DRAW: &[(&str, bool)] = &[
    ("rect", false),
    ("circle", false),
    ("arc", false),
    ("line", false),
    ("path", false),
    ("text", false),
    ("image", false),
    ("translate", true),
    ("rotate", true),
    ("scale", true),
    ("clip", true),
    ("layer", true),
    ("sprite", false),
    ("scene", true),
    ("model", false),
];

/** Ein Zeichenbefehl mit ausgewerteten Argumenten, wie Compose ihn malt. */
#[derive(Debug, Clone, PartialEq)]
pub struct DrawOp {
    pub op: String,
    pub args: Vec<Value>,
    pub named: Vec<(String, Value)>,
    pub children: Vec<DrawOp>,
}

#[derive(Debug, Clone, PartialEq)]
pub enum SourceKind {
    Cmd,
    Stream,
    Http,
    Ws,
    File,
    Clock,
    Android(String),
}

impl SourceKind {
    pub fn name(&self) -> String {
        match self {
            SourceKind::Cmd => "cmd".into(),
            SourceKind::Stream => "stream".into(),
            SourceKind::Http => "http".into(),
            SourceKind::Ws => "ws".into(),
            SourceKind::File => "file".into(),
            SourceKind::Clock => "clock".into(),
            SourceKind::Android(n) => format!("android.{n}"),
        }
    }
}

struct SourceDecl {
    name: String,
    kind: SourceKind,
    /** Befehl, URL oder Pfad; bei http/ws optional die Header als zweites. */
    args: Vec<Expr>,
    every: Option<Expr>,
    json: bool,
    timeout: Option<Expr>,
    status: bool,
    optional: bool,
}

/** Was der Host für eine Quelle tun soll, mit fertig ausgewerteten Werten. */
#[derive(Debug, Clone, PartialEq)]
pub struct SourceReq {
    pub name: String,
    pub kind: SourceKind,
    /** Befehl/URL/Pfad; null = pausiert (z. B. `http(tab == "x" ? url : null)`). */
    pub arg: Value,
    pub headers: Value,
    /** Sekunden zwischen zwei Läufen. */
    pub every: f64,
    pub timeout: f64,
    pub optional: bool,
    /** Mit `status` wertet das Widget Fehler selbst aus; sonst zeigt die Kachel sie. */
    pub status: bool,
}

/** Was der Host von einem Lauf zurückmeldet. */
#[derive(Debug, Clone, Default)]
pub struct SourceResult {
    pub out: String,
    pub err: String,
    pub code: i32,
}

enum LetKind {
    Expr(Expr),
    History { of: Expr, len: usize },
    Prev { of: Expr },
}

struct LetDecl {
    name: String,
    kind: LetKind,
    persist: bool,
}

struct StateDecl {
    name: String,
    init: Expr,
    persist: bool,
    secret: bool,
}

#[derive(Debug, Clone, PartialEq)]
pub enum TriggerKind {
    Every,
    At,
    When,
    On { first: bool, each: bool },
    Frame,
}

struct Trigger {
    kind: TriggerKind,
    expr: Expr,
    stmts: Vec<Stmt>,
}

struct Component {
    params: Vec<(String, Option<Expr>)>,
    body: Body,
}

/** Eine Aktion für den Host: `run("…")`, `url("…")`, `notify(…)`; `into` = State, der das Ergebnis bekommt. */
#[derive(Debug, Clone, PartialEq)]
pub struct Action {
    pub name: String,
    pub args: Vec<Value>,
    pub into: Option<String>,
}

/** Ein Knoten des Baums, wie Compose ihn zeichnet. */
#[derive(Debug, Clone, PartialEq)]
pub struct Node {
    pub ty: String,
    pub props: Vec<(String, Value)>,
    /** Handlername → Nummer für [`Runtime::fire`]. */
    pub handlers: Vec<(String, u32)>,
    pub animations: Vec<(String, Value)>,
    pub children: Vec<Node>,
    /** `for … key …`, damit Zeilen beim Umsortieren stabil bleiben. */
    pub key: Option<String>,
}

pub struct Program {
    pub widget: Widget,
    states: Vec<StateDecl>,
    lets: Vec<LetDecl>,
    sources: Vec<SourceDecl>,
    triggers: Vec<Trigger>,
    components: HashMap<String, Component>,
    strings: HashMap<String, Vec<(String, Expr)>>,
    assets: HashMap<String, String>,
    /** Die Nodes des `screen { }`, falls es einen gibt. */
    screen: Option<Body>,
    /** Canvas-Inhalte, nach der Adresse ihres Body (nur als Schlüssel, nie dereferenziert). */
    canvases: HashMap<usize, Rc<Vec<Item>>>,
}

fn is_lit_str(e: &Expr) -> Option<&str> {
    match e {
        Expr::Lit(Value::Str(s), _) => Some(s),
        _ => None,
    }
}

impl Program {
    pub fn load(src: &str) -> Result<Program, crate::CompileError> {
        let widget = crate::parse(src)?;
        Self::from_ast(widget).map_err(|(message, pos)| crate::CompileError { message, pos })
    }

    fn from_ast(mut widget: Widget) -> Result<Program, (String, usize)> {
        let mut p = Program {
            widget: Widget {
                kind: widget.kind,
                name: widget.name.clone(),
                body: Body::default(),
            },
            states: Vec::new(),
            lets: Vec::new(),
            sources: Vec::new(),
            triggers: Vec::new(),
            components: HashMap::new(),
            strings: HashMap::new(),
            assets: HashMap::new(),
            screen: None,
            canvases: HashMap::new(),
        };
        let mut names: HashSet<String> = HashSet::new();
        for d in &widget.body.decls {
            let (name, pos) = match d {
                Decl::Source { name, pos, .. }
                | Decl::State { name, pos, .. }
                | Decl::Let { name, pos, .. }
                | Decl::Asset { name, pos, .. } => (name.clone(), *pos),
                _ => continue,
            };
            if crate::eval::THEME.contains(&name.as_str()) || name == "time" || name == "pi" || name == "str" {
                return Err((format!("'{name}' is a built-in name"), pos));
            }
            if !names.insert(name.clone()) {
                return Err((format!("'{name}' is declared twice"), pos));
            }
        }
        let (meta, decls): (Vec<Decl>, Vec<Decl>) = std::mem::take(&mut widget.body.decls)
            .into_iter()
            .partition(|d| matches!(d, Decl::Meta { .. } | Decl::Requires { .. }));
        for d in decls {
            match d {
                Decl::Source {
                    name,
                    expr,
                    every,
                    json,
                    timeout,
                    status,
                    optional,
                    pos,
                } => {
                    let (kind, args) = match expr {
                        Expr::Call(Call { name: f, args, .. })
                            if matches!(f.as_str(), "cmd" | "stream" | "http" | "ws" | "file") =>
                        {
                            let kind = match f.as_str() {
                                "cmd" => SourceKind::Cmd,
                                "stream" => SourceKind::Stream,
                                "http" => SourceKind::Http,
                                "ws" => SourceKind::Ws,
                                _ => SourceKind::File,
                            };
                            let max = if matches!(kind, SourceKind::Http | SourceKind::Ws) {
                                2
                            } else {
                                1
                            };
                            if args.is_empty() || args.len() > max {
                                return Err((
                                    format!(
                                        "{f}(…) takes {}",
                                        if max == 1 {
                                            "one value"
                                        } else {
                                            "a URL and maybe headers"
                                        }
                                    ),
                                    pos,
                                ));
                            }
                            if let SourceKind::Http | SourceKind::Ws = kind
                                && let Some(url) = is_lit_str(&args[0])
                            {
                                let want = if kind == SourceKind::Http { "https://" } else { "wss://" };
                                if !url.starts_with(want) {
                                    return Err((format!("{f}(…) takes a {want} address"), pos));
                                }
                            }
                            (kind, args)
                        }
                        Expr::Name(n, _) if n == "clock" => (SourceKind::Clock, Vec::new()),
                        Expr::Member(base, field, _) if matches!(&*base, Expr::Name(n, _) if n == "android") => {
                            (SourceKind::Android(field), Vec::new())
                        }
                        other => {
                            return Err((
                                "a source is cmd(\"...\"), stream(\"...\"), http(\"...\"), ws(\"...\"), file(\"...\"), clock, or android.…".into(),
                                other.pos(),
                            ));
                        }
                    };
                    p.sources.push(SourceDecl {
                        name,
                        kind,
                        args,
                        every,
                        json,
                        timeout,
                        status,
                        optional,
                    });
                }
                Decl::State {
                    name,
                    init,
                    persist,
                    secret,
                    ..
                } => {
                    p.states.push(StateDecl {
                        name,
                        init,
                        persist,
                        secret,
                    });
                }
                Decl::Let {
                    name,
                    value,
                    persist,
                    pos,
                } => {
                    let kind = match value {
                        Expr::Call(Call { name: f, mut args, .. }) if f == "history" => {
                            if args.len() != 2 {
                                return Err(("history(x, n) takes a value and how many to keep".into(), pos));
                            }
                            let len = match &args[1] {
                                Expr::Lit(Value::Num(n), _) if *n >= 1.0 => {
                                    (*n as usize).min(crate::builtins::MAX_LIST)
                                }
                                _ => {
                                    return Err((
                                        "history(x, n) keeps a fixed number, like history(cpu, 60)".into(),
                                        pos,
                                    ));
                                }
                            };
                            LetKind::History {
                                of: args.swap_remove(0),
                                len,
                            }
                        }
                        Expr::Call(Call { name: f, mut args, .. }) if f == "prev" => {
                            if args.len() != 1 {
                                return Err(("prev(x) takes one value".into(), pos));
                            }
                            LetKind::Prev {
                                of: args.swap_remove(0),
                            }
                        }
                        other => LetKind::Expr(other),
                    };
                    p.lets.push(LetDecl { name, kind, persist });
                }
                Decl::Asset { name, base64, .. } => {
                    p.assets.insert(name, base64);
                }
                Decl::Component {
                    name,
                    params,
                    body,
                    pos,
                } => {
                    if !body.handlers.is_empty() && body.items.is_empty() {
                        return Err(("a component needs nodes".into(), pos));
                    }
                    p.components.insert(name, Component { params, body });
                }
                Decl::Strings { sets, .. } => {
                    for (lang, props) in sets {
                        p.strings
                            .insert(lang, props.into_iter().map(|pr| (pr.name, pr.value)).collect());
                    }
                }
                Decl::Trigger {
                    kind,
                    expr,
                    stmts,
                    first,
                    each,
                    pos,
                } => {
                    let kind = match kind.as_str() {
                        "every" => TriggerKind::Every,
                        "at" => TriggerKind::At,
                        "when" => TriggerKind::When,
                        "on" => TriggerKind::On { first, each },
                        "frame" | "every frame" => TriggerKind::Frame,
                        other => return Err((format!("unknown trigger '{other}'"), pos)),
                    };
                    p.triggers.push(Trigger { kind, expr, stmts });
                }
                Decl::Meta { .. } | Decl::Requires { .. } => unreachable!("vorher abgetrennt"),
            }
        }
        let mut items = Vec::new();
        for it in std::mem::take(&mut widget.body.items) {
            match it {
                Item::Node { ty, body, .. } if ty == "screen" => p.screen = Some(body),
                other => items.push(other),
            }
        }
        widget.body.items = items;
        // Meta/Requires bleiben am Widget, damit level() und die Store-Infos sie finden
        widget.body.decls = meta;
        p.widget = widget;
        // Ab hier ändert sich der AST nicht mehr, die Adressen der Bodies bleiben gleich
        let mut canvases = HashMap::new();
        collect_canvases(&p.widget.body.items, &mut canvases);
        if let Some(b) = &p.screen {
            collect_canvases(&b.items, &mut canvases);
        }
        for c in p.components.values() {
            collect_canvases(&c.body.items, &mut canvases);
        }
        p.canvases = canvases;
        p.check_nodes()?;
        Ok(p)
    }

    /** Was schon beim Laden feststehen muss: Shader nicht zu schwer, Browser nur auf fest genannte Seiten. */
    fn check_nodes(&self) -> Result<(), (String, usize)> {
        let mut browsers = 0;
        let mut problem = None;
        self.walk_nodes(&mut |ty, body, pos, repeated| {
            let found = match ty {
                "Shader" => match body.prop("code") {
                    Some(Expr::Lit(Value::Str(code), _)) => crate::shader::problem(code).map(|p| format!("shader: {p}")),
                    _ => Some("a Shader needs its code: \"\"\"…\"\"\" written out in the file".into()),
                },
                "Browser" => {
                    browsers += 1;
                    let mut urls = Vec::new();
                    let clear = body.prop("url").is_some_and(|u| links(u, &mut urls));
                    if repeated {
                        Some("a Browser can't go inside a for or a component; write it out, two at most".into())
                    } else if browsers > 2 {
                        Some("a widget has room for two Browsers; show another page by changing the url".into())
                    } else if !clear || urls.is_empty() || urls.iter().any(|u| !u.starts_with("https://") || host_of(u).is_none()) {
                        Some("a Browser needs url: \"https://host/page\" with the host written out".into())
                    } else {
                        None
                    }
                }
                _ => None,
            };
            if problem.is_none() {
                problem = found.map(|f| (f, pos));
            }
        });
        problem.map_or(Ok(()), Err)
    }

    /** Alle Knoten der Datei: Art, Inhalt, Stelle, und ob sie in einer Schleife oder Komponente stehen. */
    fn walk_nodes(&self, f: &mut dyn FnMut(&str, &Body, usize, bool)) {
        fn items(list: &[Item], repeated: bool, f: &mut dyn FnMut(&str, &Body, usize, bool)) {
            for it in list {
                match it {
                    Item::Node { ty, body, pos } => {
                        f(ty, body, *pos, repeated);
                        items(&body.items, repeated, f);
                    }
                    Item::Call { call, body, pos } => {
                        // Zeichenbefehle: ihr Bild als `src` sehen lassen
                        let src = if call.name == "image" { call.args.first() } else { call.named.iter().find(|n| n.0 == "image").map(|n| &n.1) };
                        if let Some(e) = src.filter(|_| call.name == "image" || call.name == "model") {
                            let b = Body { props: vec![crate::ast::Prop { name: "src".into(), value: e.clone(), pos: *pos }], ..Default::default() };
                            f("Image", &b, *pos, repeated);
                        }
                        if let Some(b) = body {
                            items(&b.items, repeated, f);
                        }
                    }
                    Item::If { then, or_else, .. } => {
                        items(&then.items, repeated, f);
                        if let Some(b) = or_else {
                            items(&b.items, repeated, f);
                        }
                    }
                    Item::For { body, .. } => items(&body.items, true, f),
                    Item::Let { .. } => {}
                }
            }
        }
        items(&self.widget.body.items, false, f);
        if let Some(b) = &self.screen {
            items(&b.items, false, f);
        }
        for c in self.components.values() {
            items(&c.body.items, true, f);
        }
    }

    pub fn has_screen(&self) -> bool {
        self.screen.is_some()
    }

    pub fn asset(&self, name: &str) -> Option<&str> {
        self.assets.get(name).map(String::as_str)
    }
}

fn collect_canvases(items: &[Item], out: &mut HashMap<usize, Rc<Vec<Item>>>) {
    for it in items {
        match it {
            Item::Node { ty, body, .. } => {
                if ty == "Canvas" {
                    out.insert(body as *const Body as usize, Rc::new(body.items.clone()));
                } else {
                    collect_canvases(&body.items, out);
                }
            }
            Item::If { then, or_else, .. } => {
                collect_canvases(&then.items, out);
                if let Some(b) = or_else {
                    collect_canvases(&b.items, out);
                }
            }
            Item::For { body, .. } => collect_canvases(&body.items, out),
            Item::Call { body: Some(b), .. } => collect_canvases(&b.items, out),
            _ => {}
        }
    }
}

struct CanvasRef {
    items: Rc<Vec<Item>>,
    scope: Scope,
}

struct HandlerRef {
    stmts: Rc<Vec<Stmt>>,
    scope: Scope,
}

/** Was der Host über Kachel, Theme und Handy weiß. */
#[derive(Default, Clone)]
pub struct HostInfo {
    pub theme: HashMap<String, u32>,
    pub lang: String,
    pub tile: HashMap<String, Value>,
    /** Unix-Sekunden. */
    pub now: f64,
    /** Sekunden seit Start der Animation (`time`). */
    pub time: f64,
}

pub struct Runtime {
    pub prog: Rc<Program>,
    pub host: HostInfo,
    state: HashMap<String, Value>,
    sources: HashMap<String, Value>,
    /** Fertig gerechnete `let`s; true: es hat `time` gelesen und gilt nur für dieses Bild. */
    lets: RefCell<HashMap<String, (Value, bool)>>,
    /** Wurde `time` gelesen? Sagt nach [Runtime::draw], ob die Zeichnung mitläuft. */
    saw_time: Cell<bool>,
    computing: RefCell<HashSet<String>>,
    history: HashMap<String, Vec<Value>>,
    prev: HashMap<String, (Value, Value)>,
    handlers: RefCell<Vec<HandlerRef>>,
    canvases: RefCell<Vec<CanvasRef>>,
    trigger_last: Vec<Value>,
    trigger_due: Vec<f64>,
    started: bool,
    nodes: Cell<usize>,
    random: Cell<u64>,
    /** Fehler aus Triggern/Quellen, die die Kachel zeigen soll. */
    pub errors: Vec<String>,
}

/** Die Umgebung, die der Auswerter sieht. */
struct Env<'r> {
    rt: &'r Runtime,
}

impl Globals for Env<'_> {
    fn name(&self, name: &str) -> Option<Value> {
        let rt = self.rt;
        if let Some(v) = rt.state.get(name) {
            return Some(v.clone());
        }
        if let Some(v) = rt.sources.get(name) {
            return Some(v.clone());
        }
        if let Some((v, timed)) = rt.lets.borrow().get(name) {
            if *timed {
                rt.saw_time.set(true);
            }
            return Some(v.clone());
        }
        if let Some(l) = rt.prog.lets.iter().find(|l| l.name == name) {
            return Some(rt.let_value(l));
        }
        if name == "time" {
            rt.saw_time.set(true);
            return Some(Value::Num(rt.host.time));
        }
        if name == "str" {
            // Texte ohne Parameter als Map; Texte mit Parametern ruft eval über string_fn
            let mut m = Map::new();
            for (k, e) in rt.strings() {
                if !matches!(e, Expr::Lambda(..)) {
                    let v = Ev::new(self).eval(e, &Scope::default()).unwrap_or_default();
                    m.insert(k.as_str(), v);
                }
            }
            return Some(Value::map(m));
        }
        if let Some(b64) = rt.prog.asset(name) {
            let _ = b64;
            return Some(Value::str(format!("asset:{name}")));
        }
        if TILE.contains(&name) {
            return Some(rt.host.tile.get(name).cloned().unwrap_or_default());
        }
        None
    }

    fn theme(&self, name: &str) -> Option<u32> {
        self.rt.host.theme.get(name).copied()
    }

    fn lang(&self) -> String {
        if self.rt.host.lang.is_empty() {
            "en".into()
        } else {
            self.rt.host.lang.clone()
        }
    }

    fn now(&self) -> f64 {
        self.rt.host.now
    }

    fn random(&self) -> f64 {
        // xorshift64*, Seed vom Host über die Uhrzeit
        let mut x = self.rt.random.get();
        x ^= x >> 12;
        x ^= x << 25;
        x ^= x >> 27;
        self.rt.random.set(x);
        (x.wrapping_mul(0x2545F4914F6CDD1D) >> 11) as f64 / (1u64 << 53) as f64
    }

    fn string_fn(&self, name: &str) -> Option<(&[String], &Expr)> {
        match self.rt.strings().iter().find(|(k, _)| k == name) {
            Some((_, Expr::Lambda(params, body, _))) => Some((params, body)),
            _ => None,
        }
    }

    fn zone_offset(&self, zone: Option<&str>, at: f64) -> Option<i32> {
        match zone {
            None => self
                .rt
                .host
                .tile
                .get("$utcOffset")
                .and_then(Value::num)
                .map(|o| o as i32)
                .or(Some(0)),
            Some(z) => crate::time::fixed_offset(z).or_else(|| {
                self.rt
                    .host
                    .tile
                    .get(&format!("$zone:{z}"))
                    .and_then(Value::num)
                    .map(|o| o as i32)
            }),
        }
        .filter(|_| at.is_finite())
    }
}

impl Runtime {
    pub fn new(prog: Rc<Program>, host: HostInfo) -> Runtime {
        let n = prog.triggers.len();
        let seed = (host.now.to_bits() ^ 0x9E3779B97F4A7C15) | 1;
        let mut rt = Runtime {
            prog,
            host,
            state: HashMap::new(),
            sources: HashMap::new(),
            lets: RefCell::new(HashMap::new()),
            saw_time: Cell::new(false),
            computing: RefCell::new(HashSet::new()),
            history: HashMap::new(),
            prev: HashMap::new(),
            handlers: RefCell::new(Vec::new()),
            canvases: RefCell::new(Vec::new()),
            trigger_last: vec![Value::Null; n],
            trigger_due: vec![0.0; n],
            started: false,
            nodes: Cell::new(0),
            random: Cell::new(seed),
            errors: Vec::new(),
        };
        let prog = rt.prog.clone();
        for s in &prog.sources {
            rt.sources.insert(s.name.clone(), Value::Null);
        }
        for s in &prog.states {
            let v = {
                let env = Env { rt: &rt };
                let mut ev = Ev::new(&env);
                ev.impure = true;
                ev.eval(&s.init, &Scope::default())
            };
            match v {
                Ok(v) => {
                    rt.state.insert(s.name.clone(), v);
                }
                Err(e) => {
                    rt.errors.push(format!("state {}: {e}", s.name));
                    rt.state.insert(s.name.clone(), Value::Null);
                }
            }
        }
        rt
    }

    fn strings(&self) -> &[(String, Expr)] {
        let lang = if self.host.lang.is_empty() {
            "en"
        } else {
            &self.host.lang
        };
        self.prog
            .strings
            .get(lang)
            .or_else(|| self.prog.strings.get("en"))
            .map_or(&[], Vec::as_slice)
    }

    fn invalidate(&self) {
        self.lets.borrow_mut().clear();
    }

    fn let_value(&self, l: &LetDecl) -> Value {
        if !self.computing.borrow_mut().insert(l.name.clone()) {
            return Value::Null;
        }
        let before = self.saw_time.replace(false);
        let v = match &l.kind {
            LetKind::Expr(e) => {
                let env = Env { rt: self };
                Ev::new(&env).eval(e, &Scope::default()).unwrap_or_default()
            }
            LetKind::History { .. } => Value::list(self.history.get(&l.name).cloned().unwrap_or_default()),
            LetKind::Prev { .. } => self.prev.get(&l.name).map(|p| p.0.clone()).unwrap_or_default(),
        };
        self.computing.borrow_mut().remove(&l.name);
        let timed = self.saw_time.get();
        self.saw_time.set(before || timed);
        self.lets.borrow_mut().insert(l.name.clone(), (v.clone(), timed));
        v
    }

    /** Wertet einen Ausdruck im Widget aus (für Tests und den Host). */
    pub fn eval_str(&self, src: &str) -> R<Value> {
        let e = crate::parser::parse_expr(src).map_err(|e| WidgetError(e.message))?;
        let env = Env { rt: self };
        Ev::new(&env).eval(&e, &Scope::default())
    }

    pub fn state(&self, name: &str) -> Option<&Value> {
        self.state.get(name)
    }

    /** Ein State von außen setzen: das Ergebnis von `x = run("…")`, oder wiederhergestellte Werte. */
    pub fn set_state(&mut self, name: &str, v: Value) -> R<Vec<Action>> {
        if !self.state.contains_key(name) {
            return err(format!("'{name}' is not a state"));
        }
        self.state.insert(name.to_string(), v);
        self.invalidate();
        Ok(self.run_change_triggers(None))
    }

    /** Zeitzonen mit Namen, die im Widget als Text stehen ("Europe/Berlin"); der Host liefert ihre Versätze. */
    pub fn zone_names(src: &str) -> Vec<String> {
        let mut out: Vec<String> = Vec::new();
        for part in src.split('"').skip(1).step_by(2) {
            let ok = part.split_once('/').is_some_and(|(a, b)| {
                a.len() >= 3
                    && a.chars().next().is_some_and(char::is_uppercase)
                    && a.chars().all(char::is_alphabetic)
                    && !b.is_empty()
                    && b.chars().all(|c| c.is_alphanumeric() || matches!(c, '_' | '-' | '/'))
            });
            if ok && !out.iter().any(|x| x == part) {
                out.push(part.to_string());
            }
        }
        out
    }

    /** Werte mit `persist`, zum Speichern durch den Host; secret-States getrennt (verschlüsselt). */
    pub fn persisted(&self) -> (Map, Map) {
        let (mut plain, mut secret) = (Map::new(), Map::new());
        for s in &self.prog.states {
            if let Some(v) = self.state.get(&s.name) {
                if s.secret {
                    secret.insert(s.name.as_str(), v.clone());
                } else if s.persist && crate::json::to_json(v).is_some() {
                    plain.insert(s.name.as_str(), v.clone());
                }
            }
        }
        for l in &self.prog.lets {
            if l.persist
                && let Some(h) = self.history.get(&l.name)
            {
                plain.insert(format!("history:{}", l.name), Value::list(h.clone()));
            }
        }
        (plain, secret)
    }

    pub fn restore(&mut self, values: &Map) {
        for s in &self.prog.states {
            if (s.persist || s.secret)
                && let Some(v) = values.get(&s.name)
            {
                self.state.insert(s.name.clone(), v.clone());
            }
        }
        for l in &self.prog.lets {
            if l.persist
                && let Some(Value::List(h)) = values.get(&format!("history:{}", l.name))
            {
                self.history.insert(l.name.clone(), (**h).clone());
            }
        }
        self.invalidate();
    }

    /** Alle Quellen mit ihren jetzigen Befehlen/URLs; der Host vergleicht und startet neu, was sich änderte. */
    pub fn sources(&self) -> Vec<SourceReq> {
        let env = Env { rt: self };
        let ev = Ev::new(&env);
        let num = |e: &Option<Expr>, d: f64| {
            e.as_ref()
                .and_then(|e| ev.eval(e, &Scope::default()).ok())
                .and_then(|v| v.num())
                .unwrap_or(d)
        };
        self.prog
            .sources
            .iter()
            .map(|s| {
                let arg = s
                    .args
                    .first()
                    .map_or(Value::Null, |e| ev.eval(e, &Scope::default()).unwrap_or_default());
                let headers = s
                    .args
                    .get(1)
                    .map_or(Value::Null, |e| ev.eval(e, &Scope::default()).unwrap_or_default());
                let (every_default, min) = match s.kind {
                    SourceKind::Clock => (1.0, 0.1),
                    SourceKind::Http => (60.0, 5.0),
                    _ => (60.0, 1.0),
                };
                SourceReq {
                    name: s.name.clone(),
                    kind: s.kind.clone(),
                    arg,
                    headers,
                    every: num(&s.every, every_default).max(min),
                    timeout: num(&s.timeout, 10.0).clamp(1.0, 300.0),
                    optional: s.optional,
                    status: s.status,
                }
            })
            .collect()
    }

    /** Ergebnis einer Quelle eintragen; gibt die Aktionen der `on`-Trigger zurück, die das auslöst. */
    pub fn set_source(&mut self, name: &str, r: SourceResult) -> Vec<Action> {
        let Some(decl) = self.prog.sources.iter().find(|s| s.name == name) else {
            return Vec::new();
        };
        let text = r.out.trim_end_matches(['\n', '\r']).to_string();
        let out = if decl.json {
            if text.trim().is_empty() {
                Value::Null
            } else {
                match serde_json::from_str::<serde_json::Value>(&text) {
                    Ok(j) => crate::json::from_json(&j),
                    Err(e) => {
                        self.errors.push(format!("{name}: not JSON ({e})"));
                        Value::Null
                    }
                }
            }
        } else if decl.kind == SourceKind::Clock {
            text.parse::<f64>().map_or(Value::Null, Value::Num)
        } else {
            Value::str(text)
        };
        let v = if decl.status {
            let mut m = Map::new();
            m.insert("out", out);
            m.insert("err", Value::str(r.err.trim_end()));
            m.insert("code", Value::Num(r.code as f64));
            let ok = if decl.kind == SourceKind::Http {
                (200..300).contains(&r.code)
            } else {
                r.code == 0
            };
            m.insert("ok", Value::Bool(ok));
            Value::map(m)
        } else {
            out
        };
        self.set_source_value(name, v)
    }

    /** Einen fertigen Wert setzen (android.*-Quellen, clock). */
    pub fn set_source_value(&mut self, name: &str, v: Value) -> Vec<Action> {
        self.sources.insert(name.to_string(), v);
        self.invalidate();
        self.sample();
        self.run_change_triggers(Some(name))
    }

    /** history()/prev() werden bei jedem Quellen-Update fortgeschrieben. */
    fn sample(&mut self) {
        let prog = self.prog.clone();
        for l in &prog.lets {
            let of = match &l.kind {
                LetKind::History { of, .. } | LetKind::Prev { of } => of,
                LetKind::Expr(_) => continue,
            };
            let v = {
                let env = Env { rt: self };
                Ev::new(&env).eval(of, &Scope::default()).unwrap_or_default()
            };
            match &l.kind {
                LetKind::History { len, .. } => {
                    if v.is_null() {
                        continue;
                    }
                    let h = self.history.entry(l.name.clone()).or_default();
                    h.push(v);
                    if h.len() > *len {
                        h.drain(..h.len() - len);
                    }
                }
                LetKind::Prev { .. } => {
                    let e = self.prev.entry(l.name.clone()).or_insert((Value::Null, Value::Null));
                    if e.1 != v {
                        e.0 = std::mem::replace(&mut e.1, v);
                    }
                }
                LetKind::Expr(_) => {}
            }
        }
        self.invalidate();
    }

    /** Uhr weiterstellen: `every`- und `at`-Trigger, die fällig sind; `when`/`on` prüfen. */
    pub fn tick(&mut self, now: f64) -> Vec<Action> {
        self.host.now = now;
        self.invalidate();
        let mut out = Vec::new();
        let prog = self.prog.clone();
        for (i, t) in prog.triggers.iter().enumerate() {
            match t.kind {
                TriggerKind::Every => {
                    let every = self.eval_num(&t.expr).unwrap_or(60.0).max(0.1);
                    if self.trigger_due[i] == 0.0 {
                        self.trigger_due[i] = now + every;
                    } else if now >= self.trigger_due[i] {
                        self.trigger_due[i] = (self.trigger_due[i] + every).max(now);
                        out.extend(self.run(&t.stmts, &Scope::default()));
                    }
                }
                TriggerKind::At => {
                    // "07:00" in der Zeit des Handys; einmal am Tag beim Überschreiten
                    let Some(at) = self.eval_value(&t.expr).and_then(|v| clock_seconds(&v.to_string())) else {
                        continue;
                    };
                    let off = self.host.tile.get("$utcOffset").and_then(Value::num).unwrap_or(0.0);
                    let local = now + off;
                    let day = (local / 86400.0).floor();
                    let target = day * 86400.0 + at - off;
                    let last = self.trigger_due[i];
                    if last == 0.0 {
                        self.trigger_due[i] = if now >= target { target } else { target - 86400.0 };
                    } else if now >= target && last < target {
                        self.trigger_due[i] = target;
                        out.extend(self.run(&t.stmts, &Scope::default()));
                    }
                }
                _ => {}
            }
        }
        out.extend(self.run_change_triggers(None));
        self.started = true;
        out
    }

    /** Hat es einen `every`-Trigger unter zwei Sekunden? Dann muss der Host öfter als jede Sekunde nachsehen. */
    pub fn quick(&self) -> bool {
        self.prog
            .triggers
            .iter()
            .any(|t| t.kind == TriggerKind::Every && self.eval_num(&t.expr).is_some_and(|s| s < 2.0))
    }

    pub fn has_frames(&self) -> bool {
        self.prog.triggers.iter().any(|t| t.kind == TriggerKind::Frame)
    }

    /** Ein Bild: `every frame { … }` mit `dt`, den Sekunden seit dem letzten. */
    pub fn frame(&mut self, dt: f64) -> Vec<Action> {
        self.invalidate();
        let scope = Scope::default().with("dt", Value::Num(dt));
        let mut out = Vec::new();
        let prog = self.prog.clone();
        for t in prog.triggers.iter().filter(|t| t.kind == TriggerKind::Frame) {
            out.extend(self.run(&t.stmts, &scope));
        }
        out.extend(self.run_change_triggers(None));
        out
    }

    /** `when c` läuft, wenn c wahr wird; `on x`, wenn x sich ändert (`each`: bei jedem Update von Quelle x). */
    fn run_change_triggers(&mut self, updated: Option<&str>) -> Vec<Action> {
        let mut out = Vec::new();
        let prog = self.prog.clone();
        for (i, t) in prog.triggers.iter().enumerate() {
            let (first, each) = match t.kind {
                TriggerKind::When => (false, false),
                TriggerKind::On { first, each } => (first, each),
                _ => continue,
            };
            let v = self.eval_value(&t.expr).unwrap_or_default();
            let changed = v != self.trigger_last[i];
            let was = std::mem::replace(&mut self.trigger_last[i], v.clone());
            let fire = match t.kind {
                TriggerKind::When => v.truthy() && (!was.truthy() || !self.started && first),
                _ => {
                    let source_hit = each && matches!((&t.expr, updated), (Expr::Name(n, _), Some(u)) if n == u);
                    if !self.started && updated.is_none() {
                        first
                    } else {
                        changed || source_hit
                    }
                }
            };
            if fire {
                let scope = Scope::default().with("value", v);
                out.extend(self.run(&t.stmts, &scope));
            }
        }
        out
    }

    fn eval_value(&self, e: &Expr) -> Option<Value> {
        let env = Env { rt: self };
        Ev::new(&env).eval(e, &Scope::default()).ok()
    }

    fn eval_num(&self, e: &Expr) -> Option<f64> {
        self.eval_value(e).and_then(|v| v.num())
    }

    /** Ein Handler aus dem letzten Baum, mit seinen Parametern (`x`, `y`, `value` …). */
    pub fn fire(&mut self, id: u32, args: &[(&str, Value)]) -> R<Vec<Action>> {
        let (stmts, mut scope) = {
            let hs = self.handlers.borrow();
            let Some(h) = hs.get(id as usize) else {
                return err("that handler is gone; the widget changed");
            };
            (h.stmts.clone(), h.scope.clone())
        };
        for (k, v) in args {
            // Eigene Namen (for x in …) gehen vor die des Handlers
            if scope.get(k).is_none() {
                scope = scope.with(k, v.clone());
            }
        }
        self.run_checked(&stmts, &scope)
    }

    fn run(&mut self, stmts: &[Stmt], scope: &Scope) -> Vec<Action> {
        match self.run_checked(stmts, scope) {
            Ok(a) => a,
            Err(e) => {
                self.errors.push(e.0);
                Vec::new()
            }
        }
    }

    fn run_checked(&mut self, stmts: &[Stmt], scope: &Scope) -> R<Vec<Action>> {
        let mut out = Vec::new();
        let mut scope = scope.clone();
        self.exec(stmts, &mut scope, &mut out)?;
        self.invalidate();
        Ok(out)
    }

    fn exec(&mut self, stmts: &[Stmt], scope: &mut Scope, out: &mut Vec<Action>) -> R<()> {
        for s in stmts {
            match s {
                Stmt::Let { name, value, .. } => {
                    let v = self.eval_impure(value, scope)?;
                    *scope = scope.with(name, v);
                }
                Stmt::Assign { name, value, .. } => {
                    if !self.state.contains_key(name) {
                        let what = if self.sources.contains_key(name) {
                            "a source"
                        } else if self.prog.lets.iter().any(|l| &l.name == name) {
                            "a let"
                        } else {
                            "not a state"
                        };
                        return err(format!("'{name}' is {what}; only a state can be set: state {name} = …"));
                    }
                    if let Expr::Call(c) = value
                        && ACTIONS.contains(&c.name.as_str())
                    {
                        let args = self.eval_args(c, scope)?;
                        out.push(Action {
                            name: c.name.clone(),
                            args,
                            into: Some(name.clone()),
                        });
                        continue;
                    }
                    let v = self.eval_impure(value, scope)?;
                    self.state.insert(name.clone(), v);
                    self.invalidate();
                }
                Stmt::If {
                    cond, then, or_else, ..
                } => {
                    let c = self.eval_impure(cond, scope)?.truthy();
                    let mut inner = scope.clone();
                    self.exec(if c { then } else { or_else }, &mut inner, out)?;
                }
                Stmt::Do { call, .. } => {
                    if ACTIONS.contains(&call.name.as_str()) {
                        let args = self.eval_args(call, scope)?;
                        out.push(Action {
                            name: call.name.clone(),
                            args,
                            into: None,
                        });
                    } else {
                        self.eval_impure(&Expr::Call(call.clone()), scope)?;
                    }
                }
            }
        }
        Ok(())
    }

    fn eval_impure(&self, e: &Expr, scope: &Scope) -> R<Value> {
        let env = Env { rt: self };
        let mut ev = Ev::new(&env);
        ev.impure = true;
        ev.eval(e, scope)
    }

    fn eval_args(&self, c: &Call, scope: &Scope) -> R<Vec<Value>> {
        let env = Env { rt: self };
        let mut ev = Ev::new(&env);
        ev.impure = true;
        let mut out = Vec::new();
        for a in &c.args {
            out.push(ev.eval(a, scope)?);
        }
        if !c.named.is_empty() {
            let mut m = Map::new();
            for (k, v) in &c.named {
                m.insert(k.as_str(), ev.eval(v, scope)?);
            }
            out.push(Value::map(m));
        }
        Ok(out)
    }

    /** Die Eigenschaften des Widgets selbst (size, padding, background …) und sein onTap. */
    pub fn widget_node(&self) -> R<Node> {
        let env = Env { rt: self };
        let ev = Ev::new(&env);
        let mut props = Vec::new();
        for p in &self.prog.widget.body.props {
            props.push((p.name.clone(), prop_value(&ev, &p.name, &p.value, &Scope::default())?));
        }
        let handlers = self
            .prog
            .widget
            .body
            .handlers
            .iter()
            .map(|h| (h.name.clone(), self.register(h, &Scope::default())))
            .collect();
        Ok(Node {
            ty: "widget".into(),
            props,
            handlers,
            animations: Vec::new(),
            children: Vec::new(),
            key: None,
        })
    }

    fn register(&self, h: &Handler, scope: &Scope) -> u32 {
        let mut hs = self.handlers.borrow_mut();
        hs.push(HandlerRef {
            stmts: h.stmts.clone(),
            scope: scope.clone(),
        });
        (hs.len() - 1) as u32
    }

    /** Den Baum der Kachel (oder des `screen { }`) bauen. Alte Handler-Nummern gelten danach nicht mehr. */
    pub fn render(&self, screen: bool) -> R<Node> {
        self.handlers.borrow_mut().clear();
        self.canvases.borrow_mut().clear();
        self.nodes.set(0);
        let mut root = self.widget_node()?;
        let body = if screen {
            match &self.prog.screen {
                Some(b) => b,
                None => return err("this widget has no screen { }"),
            }
        } else {
            &self.prog.widget.body
        };
        let env = Env { rt: self };
        let ev = Ev::new(&env);
        root.children = self.items(&ev, &body.items, &Scope::default(), 0)?;
        Ok(root)
    }

    fn items(&self, ev: &Ev, items: &[Item], scope: &Scope, depth: usize) -> R<Vec<Node>> {
        self.items_from(ev, items, scope, depth, true)
    }

    fn items_from(&self, ev: &Ev, items: &[Item], scope: &Scope, depth: usize, lets: bool) -> R<Vec<Node>> {
        if depth > 64 {
            return err("nodes nest too deep");
        }
        let mut out = Vec::new();
        let mut scope = scope.clone();
        for it in items {
            match it {
                Item::Let { name, value, .. } => {
                    if lets {
                        let v = ev.eval(value, &scope)?;
                        scope = scope.with(name, v);
                    }
                }
                Item::Node { ty, body, .. } => {
                    if let Some(c) = self.prog.components.get(ty) {
                        out.push(self.component(ev, ty, c, &[], body, &scope, depth)?);
                    } else {
                        out.push(self.node(ev, ty, body, &scope, depth)?);
                    }
                }
                Item::Call { call, body, pos } => {
                    let Some(c) = self.prog.components.get(&call.name) else {
                        let _ = pos;
                        return err(format!("unknown node '{}'", call.name));
                    };
                    let empty = Body::default();
                    out.push(self.component(
                        ev,
                        &call.name,
                        c,
                        &call.args,
                        body.as_ref().unwrap_or(&empty),
                        &scope,
                        depth,
                    )?);
                }
                Item::If {
                    cond, then, or_else, ..
                } => {
                    if ev.eval(cond, &scope)?.truthy() {
                        out.extend(self.items(ev, &then.items, &scope, depth + 1)?);
                    } else if let Some(b) = or_else {
                        out.extend(self.items(ev, &b.items, &scope, depth + 1)?);
                    }
                }
                Item::For {
                    name,
                    index,
                    list,
                    key,
                    body,
                    ..
                } => {
                    let l = iterable(&ev.eval(list, &scope)?);
                    let mut seen = HashSet::new();
                    for (i, v) in l.into_iter().enumerate() {
                        let mut s = scope.with(name, v);
                        if let Some(ix) = index {
                            s = s.with(ix, Value::Num(i as f64));
                        }
                        let k = match key {
                            Some(k) => {
                                let k = ev.eval(k, &s)?.to_string();
                                if !seen.insert(k.clone()) {
                                    return err(format!(
                                        "two rows have the key '{k}'; a key must be different for each"
                                    ));
                                }
                                Some(k)
                            }
                            None => None,
                        };
                        let mut nodes = self.items(ev, &body.items, &s, depth + 1)?;
                        if let Some(k) = k {
                            for (j, n) in nodes.iter_mut().enumerate() {
                                n.key = Some(if j == 0 { k.clone() } else { format!("{k}#{j}") });
                            }
                        }
                        out.extend(nodes);
                    }
                }
            }
        }
        Ok(out)
    }

    fn count(&self) -> R<()> {
        let n = self.nodes.get() + 1;
        if n > MAX_NODES {
            return err(format!("over {MAX_NODES} nodes; show fewer, like take(list, 50)"));
        }
        self.nodes.set(n);
        Ok(())
    }

    fn node(&self, ev: &Ev, ty: &str, body: &Body, scope: &Scope, depth: usize) -> R<Node> {
        self.count()?;
        if ty == "Canvas" {
            return self.canvas_node(ev, body, scope);
        }
        let mut props = Vec::with_capacity(body.props.len());
        let mut scope = scope.clone();
        // let in Knoten gilt für alles danach im Knoten, auch für Eigenschaften
        for it in &body.items {
            if let Item::Let { name, value, .. } = it {
                let v = ev.eval(value, &scope)?;
                scope = scope.with(name, v);
            }
        }
        for p in &body.props {
            props.push((p.name.clone(), prop_value(ev, &p.name, &p.value, &scope)?));
        }
        let mut animations = Vec::new();
        for a in &body.animations {
            animations.push((a.name.clone(), ev.eval(&a.value, &scope)?));
        }
        let handlers = body
            .handlers
            .iter()
            .map(|h| (h.name.clone(), self.register(h, &scope)))
            .collect();
        // die lets stehen schon in scope
        let children = self.items_from(ev, &body.items, &scope, depth + 1, false)?;
        Ok(Node {
            ty: ty.to_string(),
            props,
            handlers,
            animations,
            children,
            key: None,
        })
    }

    #[allow(clippy::too_many_arguments)]
    fn component(
        &self,
        ev: &Ev,
        name: &str,
        c: &Component,
        args: &[Expr],
        use_site: &Body,
        scope: &Scope,
        depth: usize,
    ) -> R<Node> {
        if !use_site.handlers.is_empty() {
            return err(format!(
                "handlers go inside the component, not where {name} is used; wrap it: Box {{ onTap: …  {name} {{ … }} }}"
            ));
        }
        if args.len() > c.params.len() {
            return err(format!("{name} takes {} values", c.params.len()));
        }
        // Parameter: erst Positionen, dann Eigenschaften am Aufruf, dann Standardwerte
        let mut inner = Scope::default();
        let mut used = HashSet::new();
        for (i, (p, default)) in c.params.iter().enumerate() {
            let v = if let Some(a) = args.get(i) {
                ev.eval(a, scope)?
            } else if let Some(pr) = use_site.props.iter().find(|pr| &pr.name == p) {
                used.insert(p.clone());
                ev.eval(&pr.value, scope)?
            } else if let Some(d) = default {
                ev.eval(d, &inner)?
            } else {
                Value::Null
            };
            inner = inner.with(p, v);
        }
        let mut nodes = self.items(ev, &c.body.items, &inner, depth + 1)?;
        let layout: Vec<_> = use_site.props.iter().filter(|p| !used.contains(&p.name)).collect();
        if layout.is_empty() && nodes.len() == 1 {
            return Ok(nodes.pop().unwrap_or_else(|| unreachable!()));
        }
        // Layout-Eigenschaften am Aufruf (weight, padding …) legen sich als Box um die Komponente
        self.count()?;
        let mut props = Vec::new();
        for p in layout {
            props.push((p.name.clone(), prop_value(ev, &p.name, &p.value, scope)?));
        }
        Ok(Node {
            ty: "Box".into(),
            props,
            handlers: Vec::new(),
            animations: Vec::new(),
            children: nodes,
            key: None,
        })
    }
}

impl Runtime {
    /** Ein Canvas: Eigenschaften jetzt, Inhalt erst in [`Runtime::draw`], wenn seine Größe feststeht. */
    fn canvas_node(&self, ev: &Ev, body: &Body, scope: &Scope) -> R<Node> {
        let Some(items) = self.prog.canvases.get(&(body as *const Body as usize)) else {
            return err("canvas not found; this is a bug in kittylauncher");
        };
        let mut props = Vec::new();
        for p in &body.props {
            props.push((p.name.clone(), prop_value(ev, &p.name, &p.value, scope)?));
        }
        let id = {
            let mut cs = self.canvases.borrow_mut();
            cs.push(CanvasRef {
                items: items.clone(),
                scope: scope.clone(),
            });
            cs.len() - 1
        };
        props.push(("$canvas".into(), Value::Num(id as f64)));
        let handlers = body
            .handlers
            .iter()
            .map(|h| (h.name.clone(), self.register(h, scope)))
            .collect();
        Ok(Node {
            ty: "Canvas".into(),
            props,
            handlers,
            animations: Vec::new(),
            children: Vec::new(),
            key: None,
        })
    }

    /** Die Zeichenbefehle eines Canvas aus dem letzten Baum, für eine Größe in dp. */
    pub fn draw(&self, canvas: u32, width: f64, height: f64) -> R<Vec<DrawOp>> {
        let (items, scope) = {
            let cs = self.canvases.borrow();
            let Some(c) = cs.get(canvas as usize) else {
                return err("that canvas is gone; the widget changed");
            };
            (c.items.clone(), c.scope.clone())
        };
        let env = Env { rt: self };
        let ev = Ev::new(&env);
        let scope = scope
            .with("width", Value::Num(width))
            .with("height", Value::Num(height));
        let mut count = 0;
        let mut out = Vec::new();
        self.draw_items(&ev, &items, &scope, &mut count, 0, &mut out)?;
        Ok(out)
    }

    /** `time` von jetzt an; `let`s, die es gelesen haben, rechnen neu. */
    pub fn set_time(&mut self, time: f64) {
        if self.host.time != time {
            self.host.time = time;
            self.lets.borrow_mut().retain(|_, (_, timed)| !*timed);
        }
    }

    /** Wie [Runtime::draw] für den Zeitpunkt `time`; dazu, ob das nächste Bild anders aussehen kann. */
    pub fn draw_at(&mut self, canvas: u32, width: f64, height: f64, time: f64) -> R<(Vec<DrawOp>, bool)> {
        self.set_time(time);
        self.saw_time.set(false);
        let ops = self.draw(canvas, width, height)?;
        Ok((ops, self.saw_time.get()))
    }

    fn draw_items(&self, ev: &Ev, items: &[Item], scope: &Scope, count: &mut usize, depth: usize, out: &mut Vec<DrawOp>) -> R<()> {
        if depth > 32 {
            return err("drawing groups nest too deep");
        }
        let mut scope = scope.clone();
        for it in items {
            match it {
                Item::Let { name, value, .. } => {
                    let v = ev.eval(value, &scope)?;
                    scope = scope.with(name, v);
                }
                Item::If {
                    cond, then, or_else, ..
                } => {
                    if ev.eval(cond, &scope)?.truthy() {
                        self.draw_items(ev, &then.items, &scope, count, depth + 1, out)?;
                    } else if let Some(b) = or_else {
                        self.draw_items(ev, &b.items, &scope, count, depth + 1, out)?;
                    }
                }
                Item::For {
                    name,
                    index,
                    list,
                    body,
                    ..
                } => {
                    let (name, index) = (intern(name), index.as_deref().map(intern));
                    for (i, v) in iterable(&ev.eval(list, &scope)?).into_iter().enumerate() {
                        let mut s = scope.with_name(name.clone(), v);
                        if let Some(ix) = &index {
                            s = s.with_name(ix.clone(), Value::Num(i as f64));
                        }
                        self.draw_items(ev, &body.items, &s, count, depth + 1, out)?;
                    }
                }
                Item::Call { call, body, .. } => {
                    let Some(&(_, group)) = DRAW.iter().find(|(n, _)| *n == call.name) else {
                        return err(format!(
                            "'{}' is no drawing; a Canvas takes {}",
                            call.name,
                            DRAW.iter().map(|d| d.0).collect::<Vec<_>>().join(", ")
                        ));
                    };
                    *count += 1;
                    if *count > 20_000 {
                        return err("over 20000 drawings in one frame; draw fewer");
                    }
                    let mut args = Vec::with_capacity(call.args.len());
                    for a in &call.args {
                        args.push(ev.eval(a, &scope)?);
                    }
                    let mut named = Vec::with_capacity(call.named.len());
                    for (k, v) in &call.named {
                        named.push((k.clone(), prop_value(ev, k, v, &scope)?));
                    }
                    let children = match body {
                        Some(b) if group => {
                            let mut inner = Vec::new();
                            self.draw_items(ev, &b.items, &scope, count, depth + 1, &mut inner)?;
                            inner
                        }
                        Some(_) => return err(format!("{}(…) takes no {{ }}", call.name)),
                        None => Vec::new(),
                    };
                    if call.name == "scene" {
                        out.push(scene(ev, args, named, children, &scope)?);
                        continue;
                    }
                    out.push(DrawOp {
                        op: call.name.clone(),
                        args,
                        named,
                        children,
                    });
                }
                Item::Node { ty, .. } => {
                    return err(format!(
                        "{ty} goes outside the Canvas; inside it go drawings like rect(…)"
                    ));
                }
            }
        }
        Ok(())
    }
}

/**
 * `scene(camera) { model(…) }` wird hier fertig gerechnet: heraus kommt `tris` mit je einem Paket pro Bild,
 * Zahlen als Base64 (little endian), damit pro Bild nicht zehntausende JSON-Zahlen über JNI gehen.
 */
fn scene(ev: &Ev, args: Vec<Value>, named: Vec<(String, Value)>, models: Vec<DrawOp>, scope: &Scope) -> R<DrawOp> {
    use crate::space3d::{Camera, Model, Scene, vec3};
    use base64::Engine;
    let get = |n: &[(String, Value)], k: &str| n.iter().find(|(x, _)| x == k).map(|x| x.1.clone()).filter(|v| !v.is_null());
    let size = |k: &str| scope.get(k).and_then(Value::num).unwrap_or(1.0) as f32;
    let color = |v: Option<Value>| v.and_then(|v| color_of(&v, ev)).map(|c| c.argb);
    let mut s = Scene::new(
        Camera::of(args.first().unwrap_or(&Value::Null)),
        size("width"),
        size("height"),
        vec3(get(&named, "light").as_ref(), [0.4, 1.0, 0.6]),
        get(&named, "ambient").and_then(|v| v.num()).unwrap_or(0.35) as f32,
        color(get(&named, "fog")),
    );
    for m in models {
        if m.op != "model" {
            return err(format!("a scene holds only model(…), not {}(…); draw it before or after the scene", m.op));
        }
        let mesh = match m.args.first() {
            Some(Value::Mesh(x)) => x.clone(),
            // die Datei lädt noch
            Some(Value::Null) => continue,
            _ => return err("model() needs a mesh, like model(cube())"),
        };
        s.add(Model {
            mesh: &mesh,
            at: vec3(get(&m.named, "at").as_ref(), [0.0; 3]),
            turn: vec3(get(&m.named, "turn").as_ref(), [0.0; 3]),
            scale: vec3(get(&m.named, "scale").as_ref(), [1.0; 3]),
            color: color(get(&m.named, "color")).or_else(|| ev.globals.theme("foreground")).unwrap_or(0xffffffff),
            colors: mesh.colors.iter().map(|c| color(c.clone())).collect(),
            ambient: get(&m.named, "ambient").and_then(|v| v.num()).map(|x| x as f32),
            smooth: get(&m.named, "smooth").map_or(mesh.smooth, |v| v.truthy()),
            two_sided: get(&m.named, "twoSided").is_some_and(|v| v.truthy()),
            image: get(&m.named, "image").map(|v| v.to_string()),
        })?;
    }
    let b64 = |b: Vec<u8>| Value::str(base64::engine::general_purpose::STANDARD.encode(b));
    let floats = |v: &[f32]| b64(v.iter().flat_map(|x| x.to_le_bytes()).collect());
    let batches = s.finish().into_iter().map(|b| {
        let mut m = Map::new();
        m.insert("xy", floats(&b.xy));
        m.insert("argb", b64(b.argb.iter().flat_map(|x| x.to_le_bytes()).collect()));
        if let Some(i) = b.image {
            m.insert("uv", floats(&b.uv));
            m.insert("image", Value::str(i));
        }
        Value::map(m)
    });
    Ok(DrawOp {
        op: "tris".into(),
        args: batches.collect(),
        named: Vec::new(),
        children: Vec::new(),
    })
}

/** "07:30" → Sekunden nach Mitternacht. */
fn clock_seconds(s: &str) -> Option<f64> {
    let (h, m) = s.trim().split_once(':')?;
    let (h, m) = (h.parse::<u32>().ok()?, m.parse::<u32>().ok()?);
    (h < 24 && m < 60).then(|| (h * 3600 + m * 60) as f64)
}

/** Was ein Widget darf: steht vor dem Hinzufügen zur Bestätigung da. */
#[derive(Debug, Default, Clone, PartialEq)]
pub struct Rights {
    /** Befehle im Arch, als Text; "(aus Widget-Werten gebaut)" wo nicht fest. */
    pub commands: Vec<String>,
    /** Hosts für http/ws/post. */
    pub hosts: Vec<String>,
    /** Webseiten in einem Browser-Knoten; die laden selbst nach, von wo sie wollen. */
    pub pages: Vec<String>,
    /** Dateien im Arch, die es liest. */
    pub files: Vec<String>,
    /** android.*-Quellen (Akku, Benachrichtigungen …). */
    pub android: Vec<String>,
    /** Aktionen aus Handlern und Triggern (run, url, notify …). */
    pub actions: Vec<String>,
}

/** Ein fester Text, oder Teile davon mit ${…} als "…". */
fn shown(e: &Expr) -> String {
    match e {
        Expr::Lit(Value::Str(s), _) => s.to_string(),
        Expr::Interp(parts, _) => parts
            .iter()
            .map(|p| match p {
                Expr::Lit(Value::Str(s), _) => s.to_string(),
                _ => "…".into(),
            })
            .collect(),
        _ => "(built from widget values)".into(),
    }
}

/** Alle Texte, die ein Ausdruck werden kann; false, wenn auch etwas anderes herauskommen kann. */
fn links(e: &Expr, out: &mut Vec<String>) -> bool {
    match e {
        Expr::Lit(Value::Null, _) => true,
        Expr::Lit(Value::Str(_), _) | Expr::Interp(..) => {
            out.push(shown(e));
            true
        }
        Expr::Cond(_, a, b, _) => links(a, out) & links(b, out),
        Expr::Binary(op, a, b, _) if op == "??" => links(a, out) & links(b, out),
        _ => false,
    }
}

fn host_of(url: &str) -> Option<String> {
    let rest = url.split_once("://")?.1;
    let host = rest.split(['/', '?', '#']).next()?.rsplit('@').next()?;
    let host = host.split(':').next()?;
    (!host.is_empty() && !host.contains('…')).then(|| host.to_lowercase())
}

fn push(v: &mut Vec<String>, s: String) {
    if !v.contains(&s) {
        v.push(s);
    }
}

impl Program {
    pub fn rights(&self) -> Rights {
        let mut r = Rights::default();
        for s in &self.sources {
            let arg = s.args.first().map(shown).unwrap_or_default();
            match &s.kind {
                SourceKind::Cmd | SourceKind::Stream => push(&mut r.commands, arg),
                SourceKind::Http | SourceKind::Ws => {
                    // `http(user == "" ? null : "https://…")`: beide Möglichkeiten zählen
                    let mut urls = Vec::new();
                    let clear = s.args.first().is_some_and(|e| links(e, &mut urls));
                    let hosts: Option<Vec<String>> = urls.iter().map(|u| host_of(u)).collect();
                    match hosts.filter(|h| clear && !h.is_empty()) {
                        Some(h) => h.into_iter().for_each(|h| push(&mut r.hosts, h)),
                        None => push(&mut r.hosts, "(an address built from widget values)".into()),
                    }
                }
                SourceKind::File => push(&mut r.files, arg),
                SourceKind::Android(n) => push(&mut r.android, n.clone()),
                SourceKind::Clock => {}
            }
        }
        let mut calls = Vec::new();
        let mut visit = |stmts: &[Stmt]| collect_calls(stmts, &mut calls);
        for t in &self.triggers {
            visit(&t.stmts);
        }
        walk_handlers(&self.widget.body, &mut visit);
        if let Some(b) = &self.screen {
            walk_handlers(b, &mut visit);
        }
        for c in self.components.values() {
            walk_handlers(&c.body, &mut visit);
        }
        for c in calls {
            push(&mut r.actions, c.name.clone());
            match c.name.as_str() {
                "run" | "terminal" => {
                    if let Some(a) = c.args.first() {
                        push(&mut r.commands, shown(a));
                    }
                }
                "post" | "url" | "open" => {
                    if let Some(h) = c.args.first().and_then(|a| host_of(&shown(a))) {
                        push(&mut r.hosts, h);
                    }
                }
                _ => {}
            }
        }
        // Bilder und Seiten aus dem Netz, Bilder aus Linux
        self.walk_nodes(&mut |ty, body, _, _| {
            let mut urls = Vec::new();
            match ty {
                "Image" => {
                    if let Some(e) = body.prop("src") {
                        links(e, &mut urls);
                    }
                }
                "Shader" => {
                    if let Some(Expr::Map(m, _)) = body.prop("uniforms") {
                        for (_, e) in m {
                            links(e, &mut urls);
                        }
                    }
                }
                "Browser" => {
                    if let Some(e) = body.prop("url") {
                        links(e, &mut urls);
                    }
                    for h in urls.drain(..).filter_map(|u| host_of(&u)) {
                        let js = body.prop("js").is_some_and(|e| !matches!(e, Expr::Lit(Value::Bool(false), _)));
                        push(&mut r.pages, format!("{h}{}", if js { " (with scripts)" } else { "" }));
                    }
                }
                _ => {}
            }
            for u in urls {
                if u.starts_with("https://") {
                    if let Some(h) = host_of(&u) {
                        push(&mut r.hosts, h);
                    }
                } else if u.starts_with(['/', '~']) {
                    push(&mut r.files, u);
                }
            }
        });
        r.actions.sort();
        r
    }
}

fn walk_handlers(b: &Body, f: &mut dyn FnMut(&[Stmt])) {
    for h in &b.handlers {
        f(&h.stmts);
    }
    for it in &b.items {
        match it {
            Item::Node { body, .. } => walk_handlers(body, f),
            Item::If { then, or_else, .. } => {
                walk_handlers(then, f);
                if let Some(e) = or_else {
                    walk_handlers(e, f);
                }
            }
            Item::For { body, .. } => walk_handlers(body, f),
            Item::Call { body: Some(b), .. } => walk_handlers(b, f),
            _ => {}
        }
    }
}

fn collect_calls(stmts: &[Stmt], out: &mut Vec<Call>) {
    for s in stmts {
        match s {
            Stmt::Do { call, .. } if ACTIONS.contains(&call.name.as_str()) => out.push(call.clone()),
            Stmt::Assign { value: Expr::Call(c), .. } if ACTIONS.contains(&c.name.as_str()) => out.push(c.clone()),
            Stmt::If { then, or_else, .. } => {
                collect_calls(then, out);
                collect_calls(or_else, out);
            }
            _ => {}
        }
    }
}
