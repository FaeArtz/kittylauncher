//! Zeichenbefehle als kompakte Bytes für jedes Bild (Gegenstück: owl/Drawing.kt). Häufiges liegt als feste Felder darin,
//! alles Seltene (Bilder, Verläufe, Text aus Teilen …) reist als JSON mit und nimmt in Kotlin den alten Weg.
//!
//! Aufbau, little endian: Anzahl Texte u32, je Text Länge u32 + UTF-8, dann die Befehle. Ein Befehl beginnt mit seiner
//! Nummer (siehe `op`), Zahlen sind f32, auf ein Zehntausendstel gerundet: Bewegungen darunter gelten als Stillstand.

use crate::program::DrawOp;
use crate::value::Value;
use crate::wire;
use std::collections::HashMap;

pub mod op {
    pub const END: u8 = 0;
    pub const TEXT: u8 = 1;
    pub const RECT: u8 = 2;
    pub const CIRCLE: u8 = 3;
    pub const ARC: u8 = 4;
    pub const LINE: u8 = 5;
    pub const PATH: u8 = 6;
    pub const TRANSLATE: u8 = 7;
    pub const ROTATE: u8 = 8;
    pub const SCALE: u8 = 9;
    pub const CLIP: u8 = 10;
    pub const LAYER: u8 = 11;
    pub const JSON: u8 = 12;
}

/// Merker der Farbe: gefüllt, umrandet, oder keine genannt (dann nimmt Kotlin den Vordergrund).
const FILL: u8 = 1;
const STROKE: u8 = 2;
const PLAIN: u8 = 4;

#[derive(Default)]
struct Out {
    ops: Vec<u8>,
    texts: Vec<u8>,
    known: HashMap<Box<str>, u32>,
}

impl Out {
    fn f(&mut self, n: f64) {
        self.ops.extend_from_slice(&(((n * 1e4).round() / 1e4) as f32).to_le_bytes());
    }
    fn u(&mut self, n: u32) {
        self.ops.extend_from_slice(&n.to_le_bytes());
    }
    fn text(&mut self, s: &str) {
        let next = self.known.len() as u32;
        let i = match self.known.get(s) {
            Some(i) => *i,
            None => {
                self.known.insert(s.into(), next);
                self.texts.extend_from_slice(&(s.len() as u32).to_le_bytes());
                self.texts.extend_from_slice(s.as_bytes());
                next
            }
        };
        self.u(i);
    }
}

pub fn encode(ops: &[DrawOp]) -> Vec<u8> {
    let mut o = Out { ops: Vec::with_capacity(ops.len() * 24 + 1), ..Out::default() };
    list(ops, &mut o);
    let mut all = Vec::with_capacity(4 + o.texts.len() + o.ops.len());
    all.extend_from_slice(&(o.known.len() as u32).to_le_bytes());
    all.append(&mut o.texts);
    all.append(&mut o.ops);
    all
}

fn list(ops: &[DrawOp], o: &mut Out) {
    for d in ops {
        let start = o.ops.len();
        if typed(d, o).is_none() {
            o.ops.truncate(start);
            o.ops.push(op::JSON);
            o.text(&wire::draw(std::slice::from_ref(d)));
        }
    }
    o.ops.push(op::END);
}

fn num(v: &Value) -> Option<f64> {
    match v {
        Value::Num(n) if n.is_finite() && n.abs() < 1e9 => Some(*n),
        _ => None,
    }
}

/// Genau `N` Zahlen; fehlt eine oder ist es etwas anderes, entscheidet Kotlin.
fn nums<const N: usize>(a: &[Value]) -> Option<[f64; N]> {
    if a.len() != N {
        return None;
    }
    let mut out = [0.0; N];
    for (o, v) in out.iter_mut().zip(a) {
        *o = num(v)?;
    }
    Some(out)
}

#[derive(Default)]
struct Style {
    fill: Option<u32>,
    stroke: Option<u32>,
    color: Option<u32>,
    width: Option<f64>,
    cap: u8,
    radius: f64,
    size: Option<f64>,
    bold: bool,
    align: u8,
    closed: bool,
}

fn style(d: &DrawOp) -> Option<Style> {
    fn color(v: &Value) -> Option<Option<u32>> {
        match v {
            Value::Null => Some(None),
            Value::Color(c) => Some(Some(c.argb)),
            _ => None,
        }
    }
    let flag = |v: &Value| if let Value::Bool(b) = v { Some(*b) } else { None };
    let mut s = Style::default();
    for (k, v) in &d.named {
        match k.as_str() {
            "fill" => s.fill = color(v)?,
            "stroke" => s.stroke = color(v)?,
            "color" => s.color = color(v)?,
            "width" => s.width = Some(num(v)?),
            "radius" => s.radius = num(v)?,
            "size" => s.size = Some(num(v)?),
            "bold" => s.bold = flag(v)?,
            "closed" => s.closed = flag(v)?,
            "cap" | "align" => {
                let Value::Str(w) = v else { return None };
                match (k.as_str(), &**w) {
                    ("cap", w) => s.cap = ["round", "square"].iter().position(|c| *c == w).map_or(0, |i| i as u8 + 1),
                    (_, w) => s.align = ["center", "end"].iter().position(|c| *c == w).map_or(0, |i| i as u8 + 1),
                }
            }
            _ => return None,
        }
    }
    Some(s)
}

/// Farben und Strich einer Form; ohne Angabe wird gefüllt, außer bei `path`.
fn shape(s: &Style, plain: bool, o: &mut Out) {
    let fill = if s.fill.is_none() && s.stroke.is_none() && plain { s.color } else { s.fill };
    let none = fill.is_none() && s.stroke.is_none() && plain;
    o.ops.push(if fill.is_some() { FILL } else { 0 } | if s.stroke.is_some() { STROKE } else { 0 } | if none { PLAIN } else { 0 });
    if let Some(c) = fill {
        o.u(c);
    }
    if let Some(c) = s.stroke {
        o.u(c);
        o.f(s.width.unwrap_or(1.0));
        o.ops.push(s.cap);
    }
}

fn typed(d: &DrawOp, o: &mut Out) -> Option<()> {
    let group = |code: u8, n: &[f64], o: &mut Out| {
        o.ops.push(code);
        n.iter().for_each(|x| o.f(*x));
        list(&d.children, o);
        Some(())
    };
    match d.op.as_str() {
        "text" => {
            let s = style(d)?;
            let [Value::Str(t), x, y] = &d.args[..] else { return None };
            // Was Kotlin am Rand wegschnitte, soll es auch weiter selbst tun
            let edge = |c: char| c.is_whitespace() || c.is_control();
            if t.ends_with(edge) || t.starts_with(['\n', '\r']) {
                return None;
            }
            let (x, y) = (num(x)?, num(y)?);
            o.ops.push(op::TEXT);
            o.ops.push(s.bold as u8 | s.align << 1 | if s.color.is_none() { 8 } else { 0 });
            o.text(t);
            o.f(x);
            o.f(y);
            o.f(s.size.unwrap_or(13.0));
            o.u(s.color.unwrap_or(0));
        }
        "rect" => {
            let (s, a) = (style(d)?, nums::<4>(&d.args)?);
            o.ops.push(op::RECT);
            a.iter().for_each(|x| o.f(*x));
            o.f(s.radius);
            shape(&s, true, o);
        }
        "circle" => {
            let (s, a) = (style(d)?, nums::<3>(&d.args)?);
            o.ops.push(op::CIRCLE);
            a.iter().for_each(|x| o.f(*x));
            shape(&s, true, o);
        }
        "arc" => {
            let (s, a) = (style(d)?, nums::<5>(&d.args)?);
            o.ops.push(op::ARC);
            a.iter().for_each(|x| o.f(*x));
            shape(&s, true, o);
        }
        "line" => {
            let (s, a) = (style(d)?, nums::<4>(&d.args)?);
            let c = s.stroke.or(s.color);
            o.ops.push(op::LINE);
            a.iter().for_each(|x| o.f(*x));
            o.f(s.width.unwrap_or(1.0));
            o.ops.push(s.cap);
            o.ops.push(if c.is_none() { PLAIN } else { 0 });
            o.u(c.unwrap_or(0));
        }
        "path" => {
            let s = style(d)?;
            let [Value::List(points)] = &d.args[..] else { return None };
            o.ops.push(op::PATH);
            o.ops.push(s.closed as u8);
            o.u(points.len() as u32);
            for p in points.iter() {
                let Value::List(p) = p else { return None };
                for n in nums::<2>(p)? {
                    o.f(n);
                }
            }
            shape(&s, false, o);
        }
        _ if !d.named.is_empty() => return None,
        "translate" => return group(op::TRANSLATE, &nums::<2>(&d.args)?, o),
        "rotate" if d.args.len() == 1 => {
            let [a] = nums::<1>(&d.args)?;
            return group(op::ROTATE, &[a, 0.0, 0.0], o);
        }
        "rotate" => return group(op::ROTATE, &nums::<3>(&d.args)?, o),
        "scale" => {
            let n = d.args.iter().map(num).collect::<Option<Vec<_>>>()?;
            let x = *n.first()?;
            let at = |i: usize, or: f64| n.get(i).copied().unwrap_or(or);
            return group(op::SCALE, &[x, at(1, x), at(2, 0.0), at(3, 0.0)], o);
        }
        "clip" => return group(op::CLIP, &nums::<4>(&d.args)?, o),
        "layer" => return group(op::LAYER, &nums::<1>(&d.args)?, o),
        _ => return None,
    }
    Some(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::value::{Color, Gradient};
    use std::rc::Rc;

    fn n(x: f64) -> Value {
        Value::Num(x)
    }
    fn c(argb: u32) -> Value {
        Value::Color(Color { theme: None, argb })
    }
    fn d(op: &str, args: Vec<Value>, named: Vec<(&str, Value)>, children: Vec<DrawOp>) -> DrawOp {
        DrawOp { op: op.into(), args, named: named.into_iter().map(|(k, v)| (k.into(), v)).collect(), children }
    }
    /// Texte und Rest der Bytes.
    fn split(b: &[u8]) -> (Vec<String>, Vec<u8>) {
        let u = |i: usize| u32::from_le_bytes(b[i..i + 4].try_into().unwrap()) as usize;
        let (mut at, mut texts) = (4, Vec::new());
        for _ in 0..u(0) {
            let len = u(at);
            texts.push(String::from_utf8(b[at + 4..at + 4 + len].to_vec()).unwrap());
            at += 4 + len;
        }
        (texts, b[at..].to_vec())
    }

    #[test]
    fn texte_stehen_nur_einmal_darin() {
        let t = |s: &str| d("text", vec![Value::str(s), n(1.0), n(2.0)], vec![("size", n(11.0)), ("align", Value::str("center")), ("color", c(0xff112233))], vec![]);
        let (texts, ops) = split(&encode(&[t("ア"), t("9"), t("ア")]));
        assert_eq!(texts, ["ア", "9"]);
        assert_eq!(ops.len(), 3 * 22 + 1);
        assert_eq!(&ops[..6], [op::TEXT, 2, 0, 0, 0, 0]);
        assert_eq!(&ops[18..22], 0xff112233u32.to_le_bytes());
        assert_eq!(ops[2 * 22 + 2], 0);
    }

    #[test]
    fn seltenes_bleibt_json_und_hinterlaesst_keine_reste() {
        let g = Value::Gradient(Rc::new(Gradient { radial: false, coords: vec![0.0, 0.0, 1.0, 1.0], colors: vec![] }));
        let odd = [
            d("rect", vec![n(0.0), n(0.0), n(1.0), n(1.0)], vec![("fill", g)], vec![]),
            d("rect", vec![n(0.0), Value::str("5"), n(1.0), n(1.0)], vec![], vec![]),
            d("path", vec![Value::list(vec![Value::list(vec![n(0.0), n(0.0)]), Value::Null])], vec![], vec![]),
            d("image", vec![Value::str("x")], vec![], vec![]),
            d("text", vec![Value::str("a \n"), n(0.0), n(0.0)], vec![], vec![]),
            d("circle", vec![n(0.0), n(0.0), n(f64::NAN)], vec![], vec![]),
        ];
        for o in odd {
            let (texts, ops) = split(&encode(std::slice::from_ref(&o)));
            assert_eq!(ops, [op::JSON, 0, 0, 0, 0, op::END], "{}", o.op);
            assert_eq!(texts, [wire::draw(&[o])]);
        }
    }

    #[test]
    fn gruppen_tragen_ihren_inhalt() {
        let dot = d("circle", vec![n(1.0), n(2.0), n(3.0)], vec![], vec![]);
        let (_, ops) = split(&encode(&[d("scale", vec![n(2.0)], vec![], vec![dot.clone()]), dot]));
        // scale + 4 Zahlen, Kreis (1 + 12 + 1), Ende, Kreis, Ende
        assert_eq!(ops.len(), 17 + 14 + 1 + 14 + 1);
        assert_eq!((ops[0], ops[17], ops[31], ops[32], ops[46]), (op::SCALE, op::CIRCLE, op::END, op::CIRCLE, op::END));
        assert_eq!(&ops[1..9], [2f32.to_le_bytes(), 2f32.to_le_bytes()].concat());
        assert_eq!(ops[30], PLAIN);
    }

    #[test]
    fn farben_wie_in_kotlin() {
        let r = |named| split(&encode(&[d("rect", vec![n(0.0), n(0.0), n(1.0), n(1.0)], named, vec![])])).1[21..].to_vec();
        assert_eq!(r(vec![("color", c(7))]), [FILL, 7, 0, 0, 0, op::END]);
        assert_eq!(r(vec![("fill", Value::Null)]), [PLAIN, op::END]);
        // mit Rand zählt `color` nicht als Füllung
        let mut want = vec![STROKE, 9, 0, 0, 0];
        want.extend(2f32.to_le_bytes());
        want.extend([1, op::END]);
        assert_eq!(r(vec![("stroke", c(9)), ("color", c(7)), ("width", n(2.0)), ("cap", Value::str("round"))]), want);
    }
}
