//! Tippt auf ein Widget und zeigt Fehler und den Baum: tap-probe datei.owl zeit x y breite hoehe
use kitty_core::owl::call;
use serde_json::{json, Value};
fn main() {
    let a: Vec<String> = std::env::args().collect();
    let n = |i: usize| a[i].parse::<f64>().unwrap();
    let j = |s: String| serde_json::from_str::<Value>(&s).unwrap();
    let r = j(call("load", 0, &json!({ "src": std::fs::read_to_string(&a[1]).unwrap() }).to_string()));
    let id = r["id"].as_i64().unwrap();
    let t = j(call("render", id, "{}"));
    let mut s = t["tree"].to_string(); s.truncate(200);
    println!("tree {s}");
    for h in 0..3 {
        let f = call("fire", id, &json!({ "handler": h, "time": n(2), "args": { "x": n(3), "y": n(4), "width": n(5), "height": n(6) } }).to_string());
        println!("fire {h}: {f}");
    }
    println!("errors {}", call("errors", id, "{}"));
    let t = j(call("render", id, "{}")).to_string();
    for k in ["foodA", "touch", "friend"] { if let Some(p) = t.find(k) { println!("{}", &t[p..(p + 90).min(t.len())]); } }
}
