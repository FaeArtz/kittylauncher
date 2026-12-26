//! Was über JNI nach Kotlin geht: Bäume, Zeichenbefehle, Aktionen und Quellen als JSON.
//! Farben werden `{"$c": argb}`, Verläufe `{"$g": {...}}`, damit nichts verloren geht.

use serde_json::{Value as J, json};

use crate::program::{Action, DrawOp, Node, SourceReq};
use crate::value::{Map, Value};

pub fn value(v: &Value) -> J {
    match v {
        Value::Null | Value::Mesh(_) => J::Null,
        Value::Bool(b) => J::Bool(*b),
        Value::Num(n) => {
            if n.is_finite() {
                json!(*n)
            } else {
                J::Null
            }
        }
        Value::Str(s) => J::String(s.to_string()),
        Value::List(l) => J::Array(l.iter().map(value).collect()),
        Value::Map(m) => {
            let mut o = serde_json::Map::new();
            for (k, x) in m.iter() {
                o.insert(k.to_string(), value(x));
            }
            J::Object(o)
        }
        Value::Color(c) => json!({ "$c": c.argb }),
        Value::Gradient(g) => json!({ "$g": {
            "radial": g.radial,
            "coords": g.coords,
            "colors": g.colors.iter().map(|c| c.argb).collect::<Vec<_>>(),
        }}),
    }
}

/** JSON von Kotlin (Handler-Parameter, android.*-Quellen, gespeicherte Werte) zurück in Werte. */
pub fn from(j: &J) -> Value {
    crate::json::from_json(j)
}

pub fn map(m: &Map) -> J {
    value(&Value::map(m.clone()))
}

pub fn node(n: &Node) -> J {
    let mut o = serde_json::Map::new();
    o.insert("t".into(), J::String(n.ty.clone()));
    if !n.props.is_empty() {
        o.insert("p".into(), J::Object(n.props.iter().map(|(k, v)| (k.clone(), value(v))).collect()));
    }
    if !n.handlers.is_empty() {
        o.insert("h".into(), J::Object(n.handlers.iter().map(|(k, v)| (k.clone(), json!(v))).collect()));
    }
    if !n.animations.is_empty() {
        o.insert("a".into(), J::Object(n.animations.iter().map(|(k, v)| (k.clone(), value(v))).collect()));
    }
    if !n.children.is_empty() {
        o.insert("c".into(), J::Array(n.children.iter().map(node).collect()));
    }
    if let Some(k) = &n.key {
        o.insert("k".into(), J::String(k.clone()));
    }
    J::Object(o)
}

/// Zeichenbefehle direkt als JSON-Text: das passiert für jedes Bild, ein Baum aus serde-Werten dazwischen kostete mehr
/// als das Zeichnen selbst.
///
/// Zahlen auf ein Zehntausendstel dp: "93.7213" statt "93.72134567891234". Sieht keiner, liest sich aber schneller ein,
/// und Bewegungen darunter gelten als Stillstand.
pub fn draw(ops: &[DrawOp]) -> String {
    let mut out = Vec::with_capacity(ops.len() * 96 + 2);
    draw_list(ops, &mut out);
    String::from_utf8(out).unwrap_or_else(|_| "[]".into())
}

fn put<T: serde::Serialize + ?Sized>(v: &T, out: &mut Vec<u8>) {
    // In einen Vec schreiben kann nicht scheitern
    let _ = serde_json::to_writer(out, v);
}

fn draw_list(ops: &[DrawOp], out: &mut Vec<u8>) {
    out.push(b'[');
    for (i, d) in ops.iter().enumerate() {
        out.extend_from_slice(if i == 0 { b"{\"op\":" } else { b",{\"op\":" });
        put(d.op.as_str(), out);
        out.extend_from_slice(b",\"a\":");
        drawn_list(&d.args, out);
        if !d.named.is_empty() {
            out.extend_from_slice(b",\"n\":");
            drawn_map(d.named.iter().map(|(k, v)| (k.as_str(), v)), out);
        }
        if !d.children.is_empty() {
            out.extend_from_slice(b",\"c\":");
            draw_list(&d.children, out);
        }
        out.push(b'}');
    }
    out.push(b']');
}

fn drawn_list(l: &[Value], out: &mut Vec<u8>) {
    out.push(b'[');
    for (i, v) in l.iter().enumerate() {
        if i > 0 {
            out.push(b',');
        }
        drawn(v, out);
    }
    out.push(b']');
}

fn drawn_map<'a>(m: impl Iterator<Item = (&'a str, &'a Value)>, out: &mut Vec<u8>) {
    out.push(b'{');
    for (i, (k, v)) in m.enumerate() {
        if i > 0 {
            out.push(b',');
        }
        put(k, out);
        out.push(b':');
        drawn(v, out);
    }
    out.push(b'}');
}

fn drawn(v: &Value, out: &mut Vec<u8>) {
    match v {
        Value::Num(n) if n.is_finite() && n.abs() < 1e9 => put(&((n * 1e4).round() / 1e4), out),
        Value::Str(s) => put(&**s, out),
        Value::List(l) => drawn_list(l, out),
        Value::Map(m) => drawn_map(m.iter(), out),
        Value::Color(c) => {
            out.extend_from_slice(b"{\"$c\":");
            put(&c.argb, out);
            out.push(b'}');
        }
        v => put(&value(v), out),
    }
}

pub fn actions(a: &[Action]) -> J {
    J::Array(
        a.iter()
            .map(|a| {
                json!({
                    "name": a.name,
                    "args": a.args.iter().map(value).collect::<Vec<_>>(),
                    "into": a.into,
                })
            })
            .collect(),
    )
}

pub fn sources(s: &[SourceReq]) -> J {
    J::Array(
        s.iter()
            .map(|s| {
                json!({
                    "name": s.name,
                    "kind": s.kind.name(),
                    "arg": value(&s.arg),
                    "headers": value(&s.headers),
                    "every": s.every,
                    "timeout": s.timeout,
                    "optional": s.optional,
                    "status": s.status,
                })
            })
            .collect(),
    )
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::value::Color;

    #[test]
    fn zeichnungen_sind_gerundet() {
        let op = DrawOp {
            op: "path".into(),
            args: vec![Value::list(vec![Value::Num(1.0 / 3.0), Value::Num(2.0)]), Value::Num(-0.00001), Value::Num(1e12)],
            named: vec![
                ("width".into(), Value::Num(2.0 / 3.0)),
                ("fill".into(), Value::Color(Color { theme: None, argb: 0xffb48cff })),
                ("none".into(), Value::Num(f64::NAN)),
            ],
            children: vec![DrawOp { op: "text".into(), args: vec![Value::str("\"♥\n")], named: Vec::new(), children: Vec::new() }],
        };
        let d: J = serde_json::from_str(&draw(&[op.clone(), op])).unwrap();
        assert_eq!(d[0], d[1]);
        assert_eq!(d[0]["op"], "path");
        assert_eq!(d[0]["n"]["fill"], value(&Value::Color(Color { theme: None, argb: 0xffb48cff })));
        assert_eq!(d[0]["n"]["none"], J::Null);
        assert_eq!(d[0]["c"], json!([{ "op": "text", "a": ["\"♥\n"] }]));
        assert_eq!(d[0]["a"][0], json!([0.3333, 2.0]));
        assert_eq!(d[0]["a"][1].as_f64().unwrap().abs(), 0.0);
        assert_eq!(d[0]["a"][2], json!(1e12));
        assert_eq!(d[0]["n"]["width"], json!(0.6667));
    }

    #[test]
    fn farben_und_verlaeufe_bleiben_erhalten() {
        let c = Value::Color(Color { theme: Some("accent".into()), argb: 0xffb48cff });
        assert_eq!(value(&c).to_string(), r#"{"$c":4290022655}"#);
        let n = Node {
            ty: "Text".into(),
            props: vec![("text".into(), Value::str("miau")), ("color".into(), c)],
            handlers: vec![("onTap".into(), 3)],
            animations: Vec::new(),
            children: Vec::new(),
            key: Some("k".into()),
        };
        assert_eq!(node(&n).to_string(), r#"{"t":"Text","p":{"text":"miau","color":{"$c":4290022655}},"h":{"onTap":3},"k":"k"}"#);
        assert_eq!(value(&Value::Num(f64::NAN)), J::Null);
        assert_eq!(value(&Value::Num(2.0)).to_string(), "2.0");
    }
}
