//! Werte: reine Daten mit struktureller Gleichheit, damit gleiche Ausgabe nichts neu zeichnet.

use std::rc::Rc;

/** Farbe als ARGB; `theme` ist der Name aus dem Theme (accent, red …), damit Widgets Themewechsel folgen. */
#[derive(Debug, Clone, PartialEq)]
pub struct Color {
    pub theme: Option<Rc<str>>,
    pub argb: u32,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Gradient {
    pub radial: bool,
    pub coords: Vec<f64>,
    pub colors: Vec<Color>,
}

#[derive(Debug, Clone, Default)]
pub enum Value {
    #[default]
    Null,
    Num(f64),
    Str(Rc<str>),
    Bool(bool),
    Color(Color),
    List(Rc<Vec<Value>>),
    /** Felder in Einfügereihenfolge, wie upstream (LinkedHashMap). */
    Map(Rc<Map>),
    Gradient(Rc<Gradient>),
    /** 3D-Form für `model(…)`. */
    Mesh(Rc<crate::space3d::Mesh>),
}

/** Kleine geordnete Map; Widgets haben selten mehr als ein paar Dutzend Felder. */
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Map {
    entries: Vec<(Rc<str>, Value)>,
}

impl Map {
    pub fn new() -> Self {
        Self::default()
    }
    pub fn get(&self, k: &str) -> Option<&Value> {
        self.entries.iter().find(|(key, _)| &**key == k).map(|(_, v)| v)
    }
    pub fn insert(&mut self, k: impl Into<Rc<str>>, v: Value) {
        let k = k.into();
        match self.entries.iter_mut().find(|(key, _)| *key == k) {
            Some(e) => e.1 = v,
            None => self.entries.push((k, v)),
        }
    }
    pub fn remove(&mut self, k: &str) {
        self.entries.retain(|(key, _)| &**key != k);
    }
    pub fn iter(&self) -> impl Iterator<Item = (&str, &Value)> {
        self.entries.iter().map(|(k, v)| (&**k, v))
    }
    pub fn len(&self) -> usize {
        self.entries.len()
    }
    pub fn is_empty(&self) -> bool {
        self.entries.is_empty()
    }
}

impl FromIterator<(Rc<str>, Value)> for Map {
    fn from_iter<I: IntoIterator<Item = (Rc<str>, Value)>>(iter: I) -> Self {
        let mut m = Map::new();
        for (k, v) in iter {
            m.insert(k, v);
        }
        m
    }
}

impl PartialEq for Value {
    fn eq(&self, other: &Self) -> bool {
        use Value::*;
        match (self, other) {
            (Null, Null) => true,
            (Num(a), Num(b)) => a == b || (a.is_nan() && b.is_nan()),
            (Str(a), Str(b)) => a == b,
            (Bool(a), Bool(b)) => a == b,
            (Color(a), Color(b)) => a == b,
            (List(a), List(b)) => a == b,
            (Map(a), Map(b)) => a == b,
            (Gradient(a), Gradient(b)) => a == b,
            (Mesh(a), Mesh(b)) => Rc::ptr_eq(a, b),
            _ => false,
        }
    }
}

pub const MAX_TEXT: usize = 4 << 20;

impl Value {
    pub fn str(s: impl Into<Rc<str>>) -> Self {
        Value::Str(s.into())
    }
    pub fn list(v: Vec<Value>) -> Self {
        Value::List(Rc::new(v))
    }
    pub fn map(m: Map) -> Self {
        Value::Map(Rc::new(m))
    }

    pub fn truthy(&self) -> bool {
        match self {
            Value::Null => false,
            Value::Num(v) => *v != 0.0 && !v.is_nan(),
            Value::Str(s) => !s.is_empty(),
            Value::Bool(b) => *b,
            Value::List(l) => !l.is_empty(),
            Value::Map(m) => !m.is_empty(),
            Value::Color(_) | Value::Gradient(_) | Value::Mesh(_) => true,
        }
    }

    pub fn is_null(&self) -> bool {
        matches!(self, Value::Null)
    }

    /** Als Zahl: Zahlen, Text mit Zahl (auch "81%"), true/false. */
    pub fn num(&self) -> Option<f64> {
        match self {
            Value::Num(v) => Some(*v),
            Value::Str(s) => s
                .trim()
                .trim_end_matches('%')
                .trim()
                .parse::<f64>()
                .ok()
                .filter(|_| !s.trim().is_empty()),
            Value::Bool(b) => Some(if *b { 1.0 } else { 0.0 }),
            _ => None,
        }
    }

    /** So, wie Text es anzeigt: null ist "…", Text ohne Zeilenumbrüche am Anfang und Leerraum am Ende. */
    pub fn text(&self) -> String {
        match self {
            Value::Null => "…".into(),
            Value::Str(s) => s.trim_end().trim_start_matches(['\n', '\r']).to_string(),
            _ => self.to_string(),
        }
    }
}

/** Zahlen wie JavaScript: ganze ohne ".0", sonst kürzeste Darstellung, Exponent erst ab 1e21. */
pub fn fmt_num(v: f64) -> String {
    if v.is_nan() {
        return "NaN".into();
    }
    if v.is_infinite() {
        return if v > 0.0 { "Infinity".into() } else { "-Infinity".into() };
    }
    let a = v.abs();
    if v == v.trunc() && a < 1e15 {
        return format!("{}", v as i64);
    }
    if (1e-6..1e21).contains(&a) {
        // Rusts Display ist kürzeste Rundung ohne Exponent
        return format!("{v}");
    }
    let s = format!("{v:e}");
    // 1.5e-7 → 1.5e-7, 1e21 → 1e+21
    match s.split_once('e') {
        Some((m, e)) if !e.starts_with('-') => format!("{m}e+{e}"),
        _ => s,
    }
}

impl std::fmt::Display for Value {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Value::Null => f.write_str("null"),
            Value::Num(v) => f.write_str(&fmt_num(*v)),
            Value::Str(s) => f.write_str(s),
            Value::Bool(b) => write!(f, "{b}"),
            Value::Color(c) => match &c.theme {
                Some(t) => f.write_str(t),
                None => write!(f, "#{:08x}", c.argb),
            },
            Value::List(l) => {
                f.write_str("[")?;
                for (i, x) in l.iter().enumerate() {
                    if i > 0 {
                        f.write_str(", ")?;
                    }
                    write!(f, "{x}")?;
                }
                f.write_str("]")
            }
            Value::Map(m) => {
                f.write_str("{")?;
                for (i, (k, x)) in m.iter().enumerate() {
                    if i > 0 {
                        f.write_str(", ")?;
                    }
                    write!(f, "{k}: {x}")?;
                }
                f.write_str("}")
            }
            Value::Gradient(_) => f.write_str("<gradient>"),
            Value::Mesh(m) => write!(f, "{m:?}"),
        }
    }
}

/** #rgb, #rrggbb, #rrggbbaa (CSS-Reihenfolge) → ARGB. */
pub fn parse_hex(hex: &str) -> Option<u32> {
    let h = hex.strip_prefix('#').unwrap_or(hex);
    if !h.chars().all(|c| c.is_ascii_hexdigit()) {
        return None;
    }
    let full = match h.len() {
        3 => h.chars().flat_map(|c| [c, c]).collect::<String>() + "ff",
        6 => format!("{h}ff"),
        8 => h.to_string(),
        _ => return None,
    };
    let rgba = u32::from_str_radix(&full, 16).ok()?;
    Some(((rgba & 0xff) << 24) | (rgba >> 8))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn zahlen_wie_javascript() {
        assert_eq!(fmt_num(3.0), "3");
        assert_eq!(fmt_num(-0.5), "-0.5");
        assert_eq!(fmt_num(1792231445.5), "1792231445.5");
        assert_eq!(fmt_num(0.1 + 0.2), "0.30000000000000004");
        assert_eq!(fmt_num(1.5e-7), "1.5e-7");
        assert_eq!(fmt_num(1e21), "1e+21");
    }

    #[test]
    fn hex_farben() {
        assert_eq!(parse_hex("#7aa2f7"), Some(0xff7aa2f7));
        assert_eq!(parse_hex("#f00"), Some(0xffff0000));
        assert_eq!(parse_hex("#11223380"), Some(0x80112233));
        assert_eq!(parse_hex("#12345"), None);
        assert_eq!(parse_hex("#zzzzzz"), None);
    }

    #[test]
    fn wahrheit_und_zahlen() {
        assert!(!Value::str("").truthy());
        assert!(Value::str("0").truthy());
        assert_eq!(Value::str(" 81% ").num(), Some(81.0));
        assert_eq!(Value::str("").num(), None);
        assert_eq!(Value::Null.text(), "…");
        assert_eq!(Value::str("\nhi \n").text(), "hi");
    }
}
