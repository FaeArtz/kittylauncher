//! Die Beispiele in der Widget-Anleitung für Agents müssen laden, sonst lernt der Agent Falsches.
use kitty_core::owl::call;
use serde_json::{Value, json};

#[test]
fn beispiele_der_anleitung_laden() {
    let text = include_str!("../../../../app/src/main/assets/guest/WIDGETS.md");
    let examples: Vec<&str> = text.split("```owl\n").skip(1).map(|p| p.split("```").next().unwrap()).collect();
    assert!(examples.len() >= 2);
    for src in examples {
        let r: Value = serde_json::from_str(&call("load", 0, &json!({ "src": src, "host": { "lang": "en" } }).to_string())).unwrap();
        let id = r["id"].as_i64().unwrap_or_else(|| panic!("{r}\n{src}"));
        let r: Value = serde_json::from_str(&call("render", id, "{}")).unwrap();
        assert!(r.get("error").is_none() && r["errors"].as_array().is_none_or(|e| e.is_empty()), "{r}\n{src}");
        call("close", id, "");
    }
}
