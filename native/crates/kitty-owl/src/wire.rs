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

pub fn draw(ops: &[DrawOp]) -> J {
    J::Array(
        ops.iter()
            .map(|d| {
                let mut o = serde_json::Map::new();
                o.insert("op".into(), J::String(d.op.clone()));
                o.insert("a".into(), J::Array(d.args.iter().map(value).collect()));
                if !d.named.is_empty() {
                    o.insert("n".into(), J::Object(d.named.iter().map(|(k, v)| (k.clone(), value(v))).collect()));
                }
                if !d.children.is_empty() {
                    o.insert("c".into(), draw(&d.children));
                }
                J::Object(o)
            })
            .collect(),
    )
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
