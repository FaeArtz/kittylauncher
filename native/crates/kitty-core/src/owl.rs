//! OWL-Widgets für Kotlin: ein Einstieg `call(op, id, json) -> json`. Die Laufzeiten sind nicht
//! threadsicher (Rc), deshalb liegen sie thread-lokal: Kotlin ruft alles vom selben "owl"-Thread auf,
//! ein anderer Thread findet schlicht keine Widgets.

use std::cell::RefCell;
use std::collections::HashMap;
use std::rc::Rc;

use kitty_owl::program::{HostInfo, Program, Runtime, SourceResult};
use kitty_owl::value::Value;
use kitty_owl::wire;
use serde_json::{Value as J, json};

thread_local! {
    static WIDGETS: RefCell<HashMap<i64, Runtime>> = RefCell::new(HashMap::new());
    static NEXT: std::cell::Cell<i64> = const { std::cell::Cell::new(1) };
}

fn error(msg: impl Into<String>) -> J {
    json!({ "error": msg.into() })
}

fn host_info(j: &J, into: &mut HostInfo) {
    if let Some(t) = j.get("theme").and_then(J::as_object) {
        into.theme = t.iter().filter_map(|(k, v)| Some((k.clone(), v.as_u64()? as u32))).collect();
    }
    if let Some(l) = j.get("lang").and_then(J::as_str) {
        into.lang = l.to_string();
    }
    if let Some(n) = j.get("now").and_then(J::as_f64) {
        into.now = n;
    }
    if let Some(t) = j.get("time").and_then(J::as_f64) {
        into.time = t;
    }
    if let Some(t) = j.get("tile").and_then(J::as_object) {
        for (k, v) in t {
            into.tile.insert(k.clone(), wire::from(v));
        }
    }
    if let Some(o) = j.get("utcOffset").and_then(J::as_f64) {
        into.tile.insert("$utcOffset".into(), Value::Num(o));
    }
    if let Some(z) = j.get("zones").and_then(J::as_object) {
        for (k, v) in z {
            if let Some(o) = v.as_f64() {
                into.tile.insert(format!("$zone:{k}"), Value::Num(o));
            }
        }
    }
}

fn with<F: FnOnce(&mut Runtime) -> J>(id: i64, f: F) -> J {
    WIDGETS.with(|w| match w.borrow_mut().get_mut(&id) {
        Some(rt) => f(rt),
        None => error("no such widget"),
    })
}

fn actions(a: Vec<kitty_owl::program::Action>) -> J {
    json!({ "actions": wire::actions(&a) })
}

fn s<'a>(j: &'a J, k: &str) -> &'a str {
    j.get(k).and_then(J::as_str).unwrap_or("")
}

pub fn call(op: &str, id: i64, arg: &str) -> String {
    let j: J = if arg.is_empty() { J::Null } else { serde_json::from_str(arg).unwrap_or(J::Null) };
    let out = match op {
        "load" => {
            let src = s(&j, "src");
            match Program::load(src) {
                Ok(p) => {
                    let mut host = HostInfo::default();
                    host_info(&j["host"], &mut host);
                    let mut rt = Runtime::new(Rc::new(p), host);
                    if let Some(v) = j.get("restore").filter(|v| v.is_object())
                        && let Value::Map(m) = wire::from(v)
                    {
                        rt.restore(&m);
                    }
                    let id = NEXT.with(|n| {
                        let id = n.get();
                        n.set(id + 1);
                        id
                    });
                    let frames = rt.has_frames();
                    WIDGETS.with(|w| w.borrow_mut().insert(id, rt));
                    json!({ "id": id, "frames": frames, "zones": Runtime::zone_names(src) })
                }
                Err(e) => {
                    let (line, col) = line_col(src, e.pos);
                    json!({ "error": e.message, "line": line, "col": col, "text": e.format(src) })
                }
            }
        }
        "rights" => match Program::load(s(&j, "src")) {
            Ok(p) => {
                let r = p.rights();
                let level = p.widget.level();
                let meta = |k: &str| match p.widget.meta(k) {
                    Some(kitty_owl::ast::Expr::Lit(v, _)) => v.to_string(),
                    _ => String::new(),
                };
                let size = |k: &str| match p.widget.body.prop(k) {
                    Some(kitty_owl::ast::Expr::Lit(Value::List(l), _)) if l.len() == 2 => {
                        json!([l[0].num().unwrap_or(2.0), l[1].num().unwrap_or(2.0)])
                    }
                    _ => J::Null,
                };
                json!({
                    "name": p.widget.name,
                    "size": size("size"),
                    "minSize": size("minSize"),
                    "kind": format!("{:?}", p.widget.kind),
                    "owl": level,
                    "description": meta("description"),
                    "version": meta("version"),
                    "license": meta("license"),
                    "commands": r.commands,
                    "hosts": r.hosts,
                    "pages": r.pages,
                    "files": r.files,
                    "android": r.android,
                    "actions": r.actions,
                })
            }
            Err(e) => {
                let src = s(&j, "src");
                let (line, col) = line_col(src, e.pos);
                json!({ "error": e.message, "line": line, "col": col })
            }
        },
        "host" => with(id, |rt| {
            host_info(&j, &mut rt.host);
            json!({})
        }),
        "render" => with(id, |rt| match rt.render(j.get("screen").and_then(J::as_bool).unwrap_or(false)) {
            Ok(n) => json!({ "tree": wire::node(&n), "errors": std::mem::take(&mut rt.errors) }),
            Err(e) => error(e.0),
        }),
        "draw" => with(id, |rt| {
            let f = |k: &str| j.get(k).and_then(J::as_f64).unwrap_or(0.0);
            match rt.draw(f("canvas") as u32, f("w"), f("h")) {
                Ok(ops) => json!({ "ops": wire::draw(&ops) }),
                Err(e) => error(e.0),
            }
        }),
        "asset" => with(id, |rt| json!({ "base64": rt.prog.asset(s(&j, "name")) })),
        "fire" => with(id, |rt| {
            let args: Vec<(String, Value)> = j
                .get("args")
                .and_then(J::as_object)
                .map(|o| o.iter().map(|(k, v)| (k.clone(), wire::from(v))).collect())
                .unwrap_or_default();
            let refs: Vec<(&str, Value)> = args.iter().map(|(k, v)| (k.as_str(), v.clone())).collect();
            let h = j.get("handler").and_then(J::as_u64).unwrap_or(u64::MAX) as u32;
            match rt.fire(h, &refs) {
                Ok(a) => actions(a),
                Err(e) => error(e.0),
            }
        }),
        "sources" => with(id, |rt| json!({ "sources": wire::sources(&rt.sources()) })),
        "setSource" => with(id, |rt| {
            let r = SourceResult {
                out: s(&j, "out").to_string(),
                err: s(&j, "err").to_string(),
                code: j.get("code").and_then(J::as_i64).unwrap_or(0) as i32,
            };
            actions(rt.set_source(s(&j, "name"), r))
        }),
        "setValue" => with(id, |rt| actions(rt.set_source_value(s(&j, "name"), wire::from(&j["value"])))),
        "setState" => with(id, |rt| match rt.set_state(s(&j, "name"), wire::from(&j["value"])) {
            Ok(a) => actions(a),
            Err(e) => error(e.0),
        }),
        "tick" => with(id, |rt| actions(rt.tick(j.get("now").and_then(J::as_f64).unwrap_or(0.0)))),
        "frame" => with(id, |rt| {
            host_info(&j, &mut rt.host);
            actions(rt.frame(j.get("dt").and_then(J::as_f64).unwrap_or(0.0)))
        }),
        "persisted" => with(id, |rt| {
            let (plain, secret) = rt.persisted();
            json!({ "plain": wire::map(&plain), "secret": wire::map(&secret) })
        }),
        "errors" => with(id, |rt| json!({ "errors": std::mem::take(&mut rt.errors) })),
        "close" => {
            WIDGETS.with(|w| w.borrow_mut().remove(&id));
            json!({})
        }
        other => error(format!("unknown op {other}")),
    };
    out.to_string()
}

fn line_col(src: &str, pos: usize) -> (usize, usize) {
    let before = &src[..pos.min(src.len())];
    let line = before.matches('\n').count() + 1;
    let col = before.rsplit('\n').next().map_or(0, |l| l.chars().count()) + 1;
    (line, col)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn j(s: String) -> J {
        serde_json::from_str(&s).unwrap()
    }

    #[test]
    fn laden_rendern_tippen() {
        let src = r#"widget "z" { state n = 0
          Button { text: "n ${n}"; onTap: n = n + 1 } }"#;
        let r = j(call("load", 0, &json!({ "src": src, "host": { "lang": "de" } }).to_string()));
        let id = r["id"].as_i64().unwrap();
        let t = j(call("render", id, "{}"));
        assert_eq!(t["tree"]["c"][0]["p"]["text"], "n 0");
        let h = t["tree"]["c"][0]["h"]["onTap"].as_u64().unwrap();
        let a = j(call("fire", id, &json!({ "handler": h, "args": { "x": 1 } }).to_string()));
        assert_eq!(a["actions"], json!([]));
        assert_eq!(j(call("render", id, "{}"))["tree"]["c"][0]["p"]["text"], "n 1");
        call("close", id, "");
        assert_eq!(j(call("render", id, "{}"))["error"], "no such widget");
    }

    #[test]
    fn fehler_mit_zeile_und_spalte() {
        let r = j(call("load", 0, &json!({ "src": "widget \"z\" {\n  Text { text: }\n}" }).to_string()));
        assert_eq!(r["line"], 2);
        assert!(r["error"].as_str().unwrap().len() > 3);
    }

    #[test]
    fn anderer_thread_sieht_nichts() {
        let r = j(call("load", 0, &json!({ "src": "widget \"z\" { Text { text: \"x\" } }" }).to_string()));
        let id = r["id"].as_i64().unwrap();
        let other = std::thread::spawn(move || call("render", id, "{}")).join().unwrap();
        assert_eq!(j(other)["error"], "no such widget");
    }

    #[test]
    fn rechte_mit_groesse() {
        let src = r#"widget "w" { size: 4x2
          source a = http("https://api.example.org/x") json
          Text { text: "hi" } }"#;
        let r = j(call("rights", 0, &json!({ "src": src }).to_string()));
        assert_eq!(r["name"], "w");
        assert_eq!(r["size"], json!([4.0, 2.0]));
        assert_eq!(r["hosts"], json!(["api.example.org"]));
    }

    #[test]
    fn zonen_und_quellen() {
        let src = r#"widget "z" { source c = cmd("uptime") every 5s
          Text { text: fmtTime(0, "HH:mm", "Asia/Kolkata") } }"#;
        let r = j(call("load", 0, &json!({ "src": src }).to_string()));
        assert_eq!(r["zones"], json!(["Asia/Kolkata"]));
        let id = r["id"].as_i64().unwrap();
        call("host", id, &json!({ "zones": { "Asia/Kolkata": 19800 } }).to_string());
        assert_eq!(j(call("render", id, "{}"))["tree"]["c"][0]["p"]["text"], "05:30");
        let srcs = j(call("sources", id, ""));
        assert_eq!(srcs["sources"][0]["arg"], "uptime");
        assert_eq!(srcs["sources"][0]["every"], 5.0);
        call("setSource", id, &json!({ "name": "c", "out": "up 3 days\n" }).to_string());
    }
}
