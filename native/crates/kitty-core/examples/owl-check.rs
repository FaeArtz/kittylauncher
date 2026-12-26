//! Prüft .owl-Dateien so, wie die App sie lädt: laden, rendern, jeden Canvas zeichnen.
//! Gibt pro Datei eine JSON-Zeile aus (Rechte, Größe, Meta oder Fehler); Exit 1, wenn eine nicht durchgeht.
//! Der Widget-Store baut damit seinen Katalog.
//!
//!     cargo run -q --example owl-check -p kitty-core -- widgets/*/widget.owl

use kitty_core::owl::call;
use serde_json::{Value as J, json};

fn canvases(n: &J, out: &mut Vec<f64>) {
    if let Some(id) = n["p"]["$canvas"].as_f64() {
        out.push(id);
    }
    for c in n["c"].as_array().into_iter().flatten() {
        canvases(c, out);
    }
}

fn check(src: &str) -> J {
    let rights: J = serde_json::from_str(&call("rights", 0, &json!({ "src": src }).to_string())).unwrap_or(J::Null);
    if rights.get("error").is_some() {
        return rights;
    }
    let load: J = serde_json::from_str(&call("load", 0, &json!({ "src": src, "host": { "lang": "de" } }).to_string())).unwrap_or(J::Null);
    let Some(id) = load["id"].as_i64() else { return load };
    let render: J = serde_json::from_str(&call("render", id, "{}")).unwrap_or(J::Null);
    let mut problems: Vec<String> = Vec::new();
    if let Some(e) = render["error"].as_str() {
        problems.push(e.to_string());
    }
    problems.extend(render["errors"].as_array().into_iter().flatten().filter_map(|e| e.as_str().map(str::to_string)));
    let mut ids = Vec::new();
    canvases(&render["tree"], &mut ids);
    for c in ids {
        let d: J = serde_json::from_str(&call("draw", id, &json!({ "canvas": c, "w": 160, "h": 160 }).to_string())).unwrap_or(J::Null);
        if let Some(e) = d["error"].as_str() {
            problems.push(format!("canvas: {e}"));
        }
    }
    call("close", id, "");
    let mut out = rights;
    if !problems.is_empty() {
        out["error"] = json!(problems.join("; "));
    }
    out
}

fn main() {
    let mut failed = false;
    for path in std::env::args().skip(1) {
        let mut r = match std::fs::read_to_string(&path) {
            Ok(src) => check(&src),
            Err(e) => json!({ "error": e.to_string() }),
        };
        failed |= r.get("error").is_some();
        r["file"] = json!(path);
        println!("{r}");
    }
    std::process::exit(failed as i32);
}
