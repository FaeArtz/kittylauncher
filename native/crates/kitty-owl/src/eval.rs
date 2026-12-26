//! Wertet Ausdrücke aus. Fehlendes ist null, nie ein Fehler; echte Fehler (unbekannter Name, Budget) sind
//! `WidgetError` und landen beim Widget, nie beim Launcher.

use std::cell::Cell;
use std::rc::Rc;

use crate::ast::{Call, Expr};
use crate::builtins;
use crate::value::{Color, Map, Value};

#[derive(Debug, Clone, PartialEq)]
pub struct WidgetError(pub String);

impl std::fmt::Display for WidgetError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(&self.0)
    }
}

pub type R<T> = Result<T, WidgetError>;

pub fn err<T>(msg: impl Into<String>) -> R<T> {
    Err(WidgetError(msg.into()))
}

/** Was ein Widget von außen liest: State, Lets, Quellen, `android.*`, das Theme, Sprache und Zeitzone. */
pub trait Globals {
    /** Ein Name aus dem Programm (state, let, source, str, android, …); None = unbekannt. */
    fn name(&self, name: &str) -> Option<Value>;
    /** Theme-Farbe als ARGB. */
    fn theme(&self, name: &str) -> Option<u32>;
    /** Sprache des Handys, `de`, `en`. */
    fn lang(&self) -> String {
        "en".into()
    }
    /** Versatz zu UTC in Sekunden für eine Zone (None = die des Handys) zum Zeitpunkt `at`; None = unbekannt. */
    fn zone_offset(&self, zone: Option<&str>, _at: f64) -> Option<i32> {
        match zone {
            None => Some(0),
            Some(z) => crate::time::fixed_offset(z),
        }
    }
    /** Jetzt, Unix-Sekunden. Nur für parseTime ohne Datum. */
    fn now(&self) -> f64 {
        0.0
    }
    /** `str.name(…)`: ein Text mit Parametern aus `strings { }`. */
    fn string_fn(&self, _name: &str) -> Option<(&[String], &Expr)> {
        None
    }
    /** Zufall 0..1; nur in Handlern erlaubt (siehe Ev::impure). */
    fn random(&self) -> f64 {
        0.5
    }
}

pub const THEME: &[&str] = &[
    "accent",
    "background",
    "foreground",
    "muted",
    "surface",
    "border",
    "red",
    "green",
    "yellow",
    "blue",
    "magenta",
    "cyan",
    "orange",
    "purple",
    "brown",
    "white",
    "black",
    "bright_red",
    "bright_green",
    "bright_yellow",
    "bright_blue",
    "bright_magenta",
    "bright_cyan",
    "bright_foreground",
    "dark_foreground",
    "lighter_background",
    "dark_background",
    "selection",
    "cursor",
    "color0",
    "color1",
    "color2",
    "color3",
    "color4",
    "color5",
    "color6",
    "color7",
    "color8",
    "color9",
    "color10",
    "color11",
    "color12",
    "color13",
    "color14",
    "color15",
];

/// Lokale Namen: Lambda-Parameter, `let` in Knoten und Handlern, for-Variablen.
///
/// Eine Kette statt einer Liste: ein neuer Name kostet so immer gleich viel, egal wie viele es schon gibt. Eine
/// Zeichnung legt pro Bild schnell tausend an.
#[derive(Clone, Default)]
pub struct Scope {
    last: Option<Rc<Var>>,
}

/// FNV-1a: die Namen sind kurz und kommen aus dem Widget selbst, der übliche Schutz gegen gebaute Kollisionen lohnt nicht.
#[derive(Default)]
struct Quick(u64);

impl std::hash::Hasher for Quick {
    fn finish(&self) -> u64 {
        self.0
    }
    fn write(&mut self, bytes: &[u8]) {
        for b in bytes {
            self.0 = (self.0 ^ *b as u64).wrapping_mul(0x100_0000_01b3).rotate_left(5);
        }
    }
}

/// Namen stehen im Quelltext und wiederholen sich in jedem Bild: einmal anlegen, danach nur noch zeigen.
pub fn intern(name: &str) -> Rc<str> {
    thread_local! {
        static NAMES: std::cell::RefCell<std::collections::HashSet<Rc<str>, std::hash::BuildHasherDefault<Quick>>> = Default::default();
    }
    NAMES.with(|n| {
        let mut n = n.borrow_mut();
        if let Some(r) = n.get(name) {
            return r.clone();
        }
        // Mehr verschiedene hat kein Widget; so wächst die Liste nicht über Jahre
        if n.len() > 10_000 {
            n.clear();
        }
        let r: Rc<str> = name.into();
        n.insert(r.clone());
        r
    })
}

struct Var {
    name: Rc<str>,
    value: Value,
    before: Option<Rc<Var>>,
}

impl Scope {
    pub fn with(&self, name: &str, v: Value) -> Scope {
        self.with_name(intern(name), v)
    }
    /// Für Schleifen: der Name ist schon nachgeschlagen.
    pub fn with_name(&self, name: Rc<str>, value: Value) -> Scope {
        Scope { last: Some(Rc::new(Var { name, value, before: self.last.clone() })) }
    }
    pub fn get(&self, name: &str) -> Option<&Value> {
        let mut at = self.last.as_deref();
        while let Some(v) = at {
            if &*v.name == name {
                return Some(&v.value);
            }
            at = v.before.as_deref();
        }
        None
    }
}

/// Von Hand, sonst räumt sich eine sehr lange Kette rekursiv ab und sprengt den Stapel.
impl Drop for Var {
    fn drop(&mut self) {
        let mut next = self.before.take();
        while let Some(v) = next {
            next = Rc::try_unwrap(v).ok().and_then(|mut v| v.before.take());
        }
    }
}

pub struct Ev<'a> {
    pub globals: &'a dyn Globals,
    /** Schritte, bis das Update abbricht; schützt vor Endlosarbeit. */
    pub budget: Cell<u64>,
    /** random()/shuffle() ohne Seed: nur in Handlern, Triggern und Startwerten. */
    pub impure: bool,
}

pub const STEPS: u64 = 2_000_000;

/** Ein Funktionsargument: ausgewerteter Wert oder Lambda samt Umgebung. */
pub enum Arg<'e> {
    V(Value),
    F(&'e [String], &'e Expr, Scope),
}

impl<'a> Ev<'a> {
    pub fn new(globals: &'a dyn Globals) -> Self {
        Self {
            globals,
            budget: Cell::new(STEPS),
            impure: false,
        }
    }

    pub fn tick(&self, n: u64) -> R<()> {
        let left = self.budget.get();
        if left < n {
            return err("too much work in one update: work out less per update");
        }
        self.budget.set(left - n);
        Ok(())
    }

    pub fn eval(&self, e: &Expr, scope: &Scope) -> R<Value> {
        self.tick(1)?;
        Ok(match e {
            Expr::Lit(v, _) => v.clone(),
            Expr::Name(n, _) => self.name(n, scope)?,
            Expr::Interp(parts, _) => {
                let mut s = String::new();
                for p in parts {
                    let v = self.eval(p, scope)?;
                    // Befehlsausgaben enden mit Zeilenumbrüchen: eingesetzte Werte werden getrimmt, der Text drumherum nicht
                    match (p, &v) {
                        (Expr::Lit(Value::Str(_), _), Value::Str(x)) => s.push_str(x),
                        _ => s.push_str(&v.text()),
                    }
                    if s.len() > crate::value::MAX_TEXT {
                        return err("text over 4M characters");
                    }
                }
                Value::str(s)
            }
            Expr::List(items, _) => {
                let mut out = Vec::with_capacity(items.len());
                for it in items {
                    out.push(self.eval(it, scope)?);
                }
                Value::list(out)
            }
            Expr::Map(entries, _) => {
                let mut m = Map::new();
                for (k, v) in entries {
                    let v = self.eval(v, scope)?;
                    m.insert(k.as_str(), v);
                }
                Value::map(m)
            }
            Expr::Unary(op, x, _) => {
                let v = self.eval(x, scope)?;
                match op.as_str() {
                    "!" => Value::Bool(!v.truthy()),
                    _ => match v.num() {
                        Some(n) => Value::Num(-n),
                        None => Value::Null,
                    },
                }
            }
            Expr::Binary(op, a, b, _) => match op.as_str() {
                "&&" => {
                    let x = self.eval(a, scope)?;
                    if x.truthy() { self.eval(b, scope)? } else { x }
                }
                "||" => {
                    let x = self.eval(a, scope)?;
                    if x.truthy() { x } else { self.eval(b, scope)? }
                }
                "??" => {
                    let x = self.eval(a, scope)?;
                    if x.is_null() { self.eval(b, scope)? } else { x }
                }
                _ => {
                    let x = self.eval(a, scope)?;
                    let y = self.eval(b, scope)?;
                    operator(op, &x, &y)?
                }
            },
            Expr::Cond(c, a, b, _) => {
                if self.eval(c, scope)?.truthy() {
                    self.eval(a, scope)?
                } else {
                    self.eval(b, scope)?
                }
            }
            Expr::Member(x, name, _) => member(&self.eval(x, scope)?, name),
            Expr::Index(x, i, _) => index(&self.eval(x, scope)?, &self.eval(i, scope)?),
            Expr::Call(c) => self.call(c, scope)?,
            Expr::Lambda(..) => return err("a function like x => … only goes into map, filter and the like"),
        })
    }

    fn name(&self, n: &str, scope: &Scope) -> R<Value> {
        if let Some(v) = scope.get(n) {
            return Ok(v.clone());
        }
        if let Some(v) = self.globals.name(n) {
            return Ok(v);
        }
        if THEME.contains(&n) {
            let argb = self.globals.theme(n).unwrap_or(0xff888888);
            return Ok(Value::Color(Color {
                theme: Some(intern(n)),
                argb,
            }));
        }
        match n {
            "pi" => Ok(Value::Num(std::f64::consts::PI)),
            "transparent" => Ok(Value::Color(Color { theme: None, argb: 0 })),
            _ => err(format!("unknown name '{n}'")),
        }
    }

    pub fn call(&self, c: &Call, scope: &Scope) -> R<Value> {
        if let Some(Expr::Name(n, _)) = c.args.first()
            && n == "str"
            && scope.get("str").is_none()
            && let Some((params, body)) = self.globals.string_fn(&c.name)
        {
            let mut s = Scope::default();
            for (i, p) in params.iter().enumerate() {
                let v = match c.args.get(i + 1) {
                    Some(a) => self.eval(a, scope)?,
                    None => Value::Null,
                };
                s = s.with(p, v);
            }
            return self.eval(body, &s);
        }
        let mut args = Vec::with_capacity(c.args.len() + 1);
        for a in &c.args {
            args.push(match a {
                Expr::Lambda(params, body, _) => Arg::F(params, body, scope.clone()),
                other => Arg::V(self.eval(other, scope)?),
            });
        }
        if let Some((k, _)) = c.named.first() {
            return err(format!(
                "{}() has no option '{k}': options like {k}: … only go in canvas drawing",
                c.name
            ));
        }
        builtins::call(self, &c.name, args)
    }

    /** Ein Lambda aufrufen; überzählige Parameter sind null, fehlende Argumente auch. */
    pub fn apply(&self, f: &Arg, args: &[Value]) -> R<Value> {
        match f {
            Arg::F(params, body, scope) => {
                let mut s = scope.clone();
                for (i, p) in params.iter().enumerate() {
                    s = s.with(p, args.get(i).cloned().unwrap_or_default());
                }
                self.eval(body, &s)
            }
            Arg::V(_) => err("expected a function like x => x.name"),
        }
    }
}

pub fn member(v: &Value, name: &str) -> Value {
    match v {
        Value::Map(m) => m.get(name).cloned().unwrap_or_default(),
        Value::List(l) => match name.parse::<i64>() {
            Ok(i) => at(l, i).cloned().unwrap_or_default(),
            Err(_) if name == "length" => Value::Num(l.len() as f64),
            Err(_) => Value::Null,
        },
        Value::Str(s) if name == "length" => Value::Num(s.encode_utf16().count() as f64),
        _ => Value::Null,
    }
}

fn at(l: &[Value], i: i64) -> Option<&Value> {
    let k = if i < 0 { l.len() as i64 + i } else { i };
    if k < 0 { None } else { l.get(k as usize) }
}

pub fn index(v: &Value, i: &Value) -> Value {
    match v {
        Value::List(l) => i.num().and_then(|k| at(l, k as i64).cloned()).unwrap_or_default(),
        Value::Map(m) => m.get(&i.to_string()).cloned().unwrap_or_default(),
        Value::Str(s) => {
            let Some(k) = i.num() else { return Value::Null };
            let chars: Vec<char> = s.chars().collect();
            let k = k as i64;
            let k = if k < 0 { chars.len() as i64 + k } else { k };
            if k < 0 {
                Value::Null
            } else {
                chars
                    .get(k as usize)
                    .map(|c| Value::str(c.to_string()))
                    .unwrap_or_default()
            }
        }
        _ => Value::Null,
    }
}

/** Vergleich wie upstream: Zahlen numerisch (auch Text mit Zahl), sonst als Text. */
pub fn compare(a: &Value, b: &Value) -> std::cmp::Ordering {
    match (a.num(), b.num()) {
        (Some(x), Some(y)) => (x + 0.0).partial_cmp(&(y + 0.0)).unwrap_or(std::cmp::Ordering::Equal),
        _ => a.to_string().cmp(&b.to_string()),
    }
}

fn equal(a: &Value, b: &Value) -> bool {
    if a == b {
        return true;
    }
    match (a, b) {
        (Value::Num(_), Value::Str(_)) | (Value::Str(_), Value::Num(_)) => a.num().is_some() && a.num() == b.num(),
        _ => false,
    }
}

fn arith(a: &Value, b: &Value, f: impl Fn(f64, f64) -> f64) -> Value {
    match (a.num(), b.num()) {
        (Some(x), Some(y)) => Value::Num(f(x, y)),
        _ => Value::Null,
    }
}

fn cmp_op(a: &Value, b: &Value, f: impl Fn(std::cmp::Ordering) -> bool) -> Value {
    if a.is_null() || b.is_null() {
        return Value::Bool(false);
    }
    if a.num().is_some_and(f64::is_nan) || b.num().is_some_and(f64::is_nan) {
        return Value::Bool(false);
    }
    Value::Bool(f(compare(a, b)))
}

pub fn operator(op: &str, a: &Value, b: &Value) -> R<Value> {
    use std::cmp::Ordering::*;
    Ok(match op {
        "+" => match (a, b) {
            (Value::Num(x), Value::Num(y)) => Value::Num(x + y),
            (Value::List(x), Value::List(y)) => {
                let mut v = (**x).clone();
                v.extend(y.iter().cloned());
                v.truncate(builtins::MAX_LIST);
                Value::list(v)
            }
            (Value::Str(_), _) | (_, Value::Str(_)) => {
                let x = if let Value::Str(s) = a { s.to_string() } else { a.text() };
                let y = if let Value::Str(s) = b { s.to_string() } else { b.text() };
                if x.len() + y.len() > crate::value::MAX_TEXT {
                    return err("text over 4M characters");
                }
                Value::str(x + &y)
            }
            _ => arith(a, b, |x, y| x + y),
        },
        "-" => arith(a, b, |x, y| x - y),
        "*" => arith(a, b, |x, y| x * y),
        "/" => arith(a, b, |x, y| if y == 0.0 { 0.0 } else { x / y }),
        "%" => arith(a, b, |x, y| if y == 0.0 { 0.0 } else { ((x % y) + y) % y }),
        "==" => Value::Bool(equal(a, b)),
        "!=" => Value::Bool(!equal(a, b)),
        "<" => cmp_op(a, b, |o| o == Less),
        "<=" => cmp_op(a, b, |o| o != Greater),
        ">" => cmp_op(a, b, |o| o == Greater),
        ">=" => cmp_op(a, b, |o| o != Less),
        _ => return err(format!("unknown operator {op}")),
    })
}
