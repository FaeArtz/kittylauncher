//! Syntaxbaum. Bewusst nah am Original, damit Fehlermeldungen und Verhalten vergleichbar bleiben.

use crate::value::Value;

#[derive(Debug, Clone, PartialEq)]
pub enum Expr {
    Lit(Value, usize),
    Name(String, usize),
    Interp(Vec<Expr>, usize),
    List(Vec<Expr>, usize),
    Map(Vec<(String, Expr)>, usize),
    Unary(String, Box<Expr>, usize),
    Binary(String, Box<Expr>, Box<Expr>, usize),
    Cond(Box<Expr>, Box<Expr>, Box<Expr>, usize),
    Member(Box<Expr>, String, usize),
    Index(Box<Expr>, Box<Expr>, usize),
    Call(Call),
    Lambda(Vec<String>, Box<Expr>, usize),
}

#[derive(Debug, Clone, PartialEq)]
pub struct Call {
    pub name: String,
    pub args: Vec<Expr>,
    pub named: Vec<(String, Expr)>,
    pub pos: usize,
}

impl Expr {
    pub fn pos(&self) -> usize {
        match self {
            Expr::Lit(_, p)
            | Expr::Name(_, p)
            | Expr::Interp(_, p)
            | Expr::List(_, p)
            | Expr::Map(_, p)
            | Expr::Unary(_, _, p)
            | Expr::Binary(_, _, _, p)
            | Expr::Cond(_, _, _, p)
            | Expr::Member(_, _, p)
            | Expr::Index(_, _, p)
            | Expr::Lambda(_, _, p) => *p,
            Expr::Call(c) => c.pos,
        }
    }
}

#[derive(Debug, Clone, PartialEq)]
pub enum Stmt {
    Assign {
        name: String,
        value: Expr,
        pos: usize,
    },
    Do {
        call: Call,
        pos: usize,
    },
    If {
        cond: Expr,
        then: Vec<Stmt>,
        or_else: Vec<Stmt>,
        pos: usize,
    },
    Let {
        name: String,
        value: Expr,
        pos: usize,
    },
}

#[derive(Debug, Clone, PartialEq, Default)]
pub struct Body {
    pub props: Vec<Prop>,
    pub handlers: Vec<Handler>,
    pub animations: Vec<Prop>,
    pub items: Vec<Item>,
    pub decls: Vec<Decl>,
}

impl Body {
    pub fn prop(&self, name: &str) -> Option<&Expr> {
        self.props.iter().find(|p| p.name == name).map(|p| &p.value)
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct Prop {
    pub name: String,
    pub value: Expr,
    pub pos: usize,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Handler {
    pub name: String,
    /** Rc, damit gerenderte Knoten ihre Handler ohne Kopie behalten. */
    pub stmts: std::rc::Rc<Vec<Stmt>>,
    pub pos: usize,
}

#[derive(Debug, Clone, PartialEq)]
pub enum Item {
    Node {
        ty: String,
        body: Body,
        pos: usize,
    },
    If {
        cond: Expr,
        then: Body,
        or_else: Option<Body>,
        pos: usize,
    },
    For {
        name: String,
        index: Option<String>,
        list: Expr,
        key: Option<Expr>,
        body: Body,
        pos: usize,
    },
    /** Ein Komponenten-Aufruf mit Argumenten, `Chip("a") { … }`. */
    Call {
        call: Call,
        body: Option<Body>,
        pos: usize,
    },
    Let {
        name: String,
        value: Expr,
        pos: usize,
    },
}

#[derive(Debug, Clone, PartialEq)]
pub enum Decl {
    Source {
        name: String,
        expr: Expr,
        every: Option<Expr>,
        json: bool,
        timeout: Option<Expr>,
        status: bool,
        optional: bool,
        pos: usize,
    },
    State {
        name: String,
        init: Expr,
        persist: bool,
        secret: bool,
        pos: usize,
    },
    Let {
        name: String,
        value: Expr,
        persist: bool,
        pos: usize,
    },
    Asset {
        name: String,
        base64: String,
        pos: usize,
    },
    Component {
        name: String,
        params: Vec<(String, Option<Expr>)>,
        body: Body,
        pos: usize,
    },
    Meta {
        fields: Vec<Prop>,
        pos: usize,
    },
    Requires {
        fields: Vec<Prop>,
        pos: usize,
    },
    Strings {
        sets: Vec<(String, Vec<Prop>)>,
        pos: usize,
    },
    /** `every 5s { }`, `at "07:00" { }`, `when x { }`, `on x [first|each] { }`, `every frame { }` */
    Trigger {
        kind: String,
        expr: Expr,
        stmts: Vec<Stmt>,
        first: bool,
        each: bool,
        pos: usize,
    },
}

impl Decl {
    pub fn name(&self) -> &str {
        match self {
            Decl::Source { name, .. }
            | Decl::State { name, .. }
            | Decl::Let { name, .. }
            | Decl::Asset { name, .. }
            | Decl::Component { name, .. } => name,
            Decl::Meta { .. } => "meta",
            Decl::Requires { .. } => "requires",
            Decl::Strings { .. } => "str",
            Decl::Trigger { kind, .. } => kind,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Kind {
    Widget,
    Face,
    App,
    Panel,
    Keybar,
    Strip,
    Wallpaper,
}

impl Kind {
    pub const ALL: [Kind; 7] = [
        Kind::Widget,
        Kind::Face,
        Kind::App,
        Kind::Panel,
        Kind::Keybar,
        Kind::Strip,
        Kind::Wallpaper,
    ];

    pub fn word(self) -> &'static str {
        match self {
            Kind::Widget => "widget",
            Kind::Face => "face",
            Kind::App => "app",
            Kind::Panel => "panel",
            Kind::Keybar => "keybar",
            Kind::Strip => "strip",
            Kind::Wallpaper => "wallpaper",
        }
    }
}

#[derive(Debug, Clone, PartialEq)]
pub struct Widget {
    pub kind: Kind,
    pub name: Option<String>,
    pub body: Body,
}

impl Widget {
    /** `meta { owl: N }`, ohne Angabe 1. */
    pub fn level(&self) -> u32 {
        self.meta("owl")
            .and_then(|e| if let Expr::Lit(v, _) = e { v.num() } else { None })
            .map_or(1, |n| n as u32)
    }

    pub fn meta(&self, field: &str) -> Option<&Expr> {
        self.body.decls.iter().find_map(|d| match d {
            Decl::Meta { fields, .. } => fields.iter().find(|f| f.name == field).map(|f| &f.value),
            _ => None,
        })
    }
}
