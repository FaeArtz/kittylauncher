//! JSON ↔ Werte, Feldreihenfolge bleibt.

use crate::value::{Map, Value};

pub fn from_json(j: &serde_json::Value) -> Value {
    match j {
        serde_json::Value::Null => Value::Null,
        serde_json::Value::Bool(b) => Value::Bool(*b),
        serde_json::Value::Number(n) => Value::Num(n.as_f64().unwrap_or(0.0)),
        serde_json::Value::String(s) => Value::str(s.as_str()),
        serde_json::Value::Array(a) => Value::list(a.iter().take(crate::builtins::MAX_LIST).map(from_json).collect()),
        serde_json::Value::Object(o) => {
            let mut m = Map::new();
            for (k, v) in o {
                m.insert(k.as_str(), from_json(v));
            }
            Value::map(m)
        }
    }
}

/** JSON oder, wenn es keins ist, der Text selbst (wie upstream Json.parseOrText). */
pub fn parse_or_text(s: &str) -> Value {
    match serde_json::from_str::<serde_json::Value>(s.trim()) {
        Ok(j) => from_json(&j),
        Err(_) => Value::str(s),
    }
}

/** Nur JSON-Fähiges; None bei Farben und Verläufen. */
pub fn to_json(v: &Value) -> Option<serde_json::Value> {
    Some(match v {
        Value::Null => serde_json::Value::Null,
        Value::Bool(b) => serde_json::Value::Bool(*b),
        Value::Num(n) => {
            if *n == n.trunc() && n.abs() < 9.0e15 {
                serde_json::Value::from(*n as i64)
            } else {
                serde_json::Number::from_f64(*n).map_or(serde_json::Value::Null, serde_json::Value::Number)
            }
        }
        Value::Str(s) => serde_json::Value::String(s.to_string()),
        Value::List(l) => serde_json::Value::Array(l.iter().map(to_json).collect::<Option<_>>()?),
        Value::Map(m) => {
            let mut o = serde_json::Map::new();
            for (k, x) in m.iter() {
                o.insert(k.to_string(), to_json(x)?);
            }
            serde_json::Value::Object(o)
        }
        Value::Color(_) | Value::Gradient(_) | Value::Mesh(_) => return None,
    })
}

pub fn write(v: &Value) -> Option<String> {
    to_json(v).map(|j| j.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hin_und_zurueck() {
        let v = parse_or_text(r#"{"b": 1, "a": [true, null, 2.5, "x"]}"#);
        assert_eq!(write(&v).unwrap(), r#"{"b":1,"a":[true,null,2.5,"x"]}"#);
        assert_eq!(parse_or_text("kein json"), Value::str("kein json"));
    }
}
