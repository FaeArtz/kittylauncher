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

fn mark(v: &impl std::hash::Hash) -> String {
    use std::hash::Hasher;
    let mut h = std::collections::hash_map::DefaultHasher::new();
    v.hash(&mut h);
    format!("{:016x}", h.finish())
}

/// Dasselbe wie [unless_seen] für eine Zeichnung, die schon als Text vorliegt.
fn drawing(j: &J, ops: &str, moving: bool) -> String {
    let mark = mark(&ops);
    if s(j, "seen") == mark {
        return format!(r#"{{"moving":{moving}}}"#);
    }
    format!(r#"{{"moving":{moving},"mark":"{mark}","ops":{ops}}}"#)
}

/// Baum oder gespeicherte Werte nur mitschicken, wenn sie anders ist als die mit dem Kennzeichen `seen`. Das Einlesen und
/// Neuzeichnen in Kotlin kostet mehr als das Ausrechnen, und meistens hat sich nichts geändert.
fn unless_seen(j: &J, key: &str, v: J, mut rest: J) -> J {
    let mark = mark(&v);
    if s(j, "seen") != mark {
        rest[key] = v;
        rest["mark"] = J::String(mark);
    }
    rest
}

fn draw(rt: &mut Runtime, j: &J) -> String {
    let f = |k: &str| j.get(k).and_then(J::as_f64).unwrap_or(0.0);
    let time = j.get("time").and_then(J::as_f64).unwrap_or(rt.host.time);
    match rt.draw_at(f("canvas") as u32, f("w"), f("h"), time) {
        Ok((ops, moving)) => drawing(j, &wire::draw(&ops), moving),
        Err(e) => error(e.0).to_string(),
    }
}

/// Ein Bild für einen Canvas als Bytes (kitty_owl::paint), ohne Umweg über JSON: das läuft dutzende Male je Sekunde.
/// Aufbau: Art u8 (0 Fehler, 1 unverändert, 2 neu), bewegt sich u8, Kennzeichen u64, dann Fehlertext oder Zeichnung.
pub fn paint(id: i64, canvas: u32, w: f64, h: f64, time: f64, seen: u64) -> Vec<u8> {
    use std::hash::Hasher;
    let frame = |kind: u8, moving: bool, mark: u64, rest: &[u8]| {
        let mut out = Vec::with_capacity(10 + rest.len());
        out.extend_from_slice(&[kind, moving as u8]);
        out.extend_from_slice(&mark.to_le_bytes());
        out.extend_from_slice(rest);
        out
    };
    WIDGETS.with(|all| match all.borrow_mut().get_mut(&id).map(|rt| rt.draw_at(canvas, w, h, time)) {
        None => frame(0, false, 0, b"no such widget"),
        Some(Err(e)) => frame(0, false, 0, e.0.as_bytes()),
        Some(Ok((ops, moving))) => {
            let bytes = kitty_owl::paint::encode(&ops);
            let mut hash = std::collections::hash_map::DefaultHasher::new();
            hash.write(&bytes);
            // 0 heißt in Kotlin "noch nichts gesehen"
            let mark = hash.finish().max(1);
            if mark == seen { frame(1, moving, mark, &[]) } else { frame(2, moving, mark, &bytes) }
        }
    })
}

pub fn call(op: &str, id: i64, arg: &str) -> String {
    let j: J = if arg.is_empty() { J::Null } else { serde_json::from_str(arg).unwrap_or(J::Null) };
    if op == "draw" {
        return WIDGETS.with(|w| match w.borrow_mut().get_mut(&id) {
            Some(rt) => draw(rt, &j),
            None => error("no such widget").to_string(),
        });
    }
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
            Ok(n) => {
                let errors = std::mem::take(&mut rt.errors);
                unless_seen(&j, "tree", wire::node(&n), json!({ "errors": errors }))
            }
            Err(e) => error(e.0),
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
            // Ohne das stünde `time` beim Tippen noch beim letzten Zeichnen, bei reinen Shadern also beim Start
            if let Some(t) = j.get("time").and_then(J::as_f64) {
                rt.set_time(t);
            }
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
        "tick" => with(id, |rt| {
            let mut out = actions(rt.tick(j.get("now").and_then(J::as_f64).unwrap_or(0.0)));
            out["quick"] = J::Bool(rt.quick());
            out
        }),
        "frame" => with(id, |rt| {
            host_info(&j, &mut rt.host);
            actions(rt.frame(j.get("dt").and_then(J::as_f64).unwrap_or(0.0)))
        }),
        "persisted" => with(id, |rt| {
            let (plain, secret) = rt.persisted();
            unless_seen(&j, "values", json!({ "plain": wire::map(&plain), "secret": wire::map(&secret) }), json!({}))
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
    fn unveraendertes_kommt_nicht_noch_einmal() {
        let src = r#"widget "z" { state n = 0
          let wave = sin(time)
          Column { onTap: n = n + 1
            Canvas { circle(1, 1, 5 + n) }
            Canvas { circle(1, 1, 5 + wave) }
            Canvas { if n > 0 { circle(1, 1, time) } } } }"#;
        let id = j(call("load", 0, &json!({ "src": src }).to_string()))["id"].as_i64().unwrap();
        let render = |seen: &str| j(call("render", id, &json!({ "seen": seen }).to_string()));
        let draw = |c: u32, t: f64, seen: &J| j(call("draw", id, &json!({ "canvas": c, "w": 10, "h": 10, "time": t, "seen": seen }).to_string()));
        let t = render("");
        let again = render(t["mark"].as_str().unwrap());
        assert!(t["tree"].is_object() && again.get("tree").is_none() && again["errors"].is_array());

        let still = draw(0, 1.0, &J::Null);
        assert_eq!((&still["moving"], still["ops"].is_array()), (&json!(false), true));
        assert!(draw(0, 2.0, &still["mark"]).get("ops").is_none());

        // time steckt in einem let außerhalb: gilt trotzdem als bewegt und wird jedes Bild neu gerechnet
        let a = draw(1, 1.0, &J::Null);
        let b = draw(1, 2.0, &a["mark"]);
        assert_eq!(b["moving"], true);
        assert_ne!(a["ops"], b["ops"]);
        assert_eq!(draw(1, 2.0, &b["mark"])["moving"], true, "auch aus dem Zwischenspeicher");

        assert_eq!(draw(2, 1.0, &J::Null)["moving"], false);
        // Dasselbe über den schnellen Weg
        let (f, again) = (paint(id, 0, 10.0, 10.0, 0.0, 0), paint(id, 0, 10.0, 10.0, 0.0, 1));
        assert_eq!((f[0], &f), (2, &again));
        let mark = u64::from_le_bytes(f[2..10].try_into().unwrap());
        assert_eq!(paint(id, 0, 10.0, 10.0, 0.0, mark)[..], [&[1, f[1]][..], &f[2..10]].concat()[..]);
        assert_eq!(paint(id, 99, 10.0, 10.0, 0.0, 0)[0], 0);
        assert_eq!(paint(-5, 0, 10.0, 10.0, 0.0, 0)[0], 0);
        call("fire", id, &json!({ "handler": 0 }).to_string());
        render("");
        assert_eq!(draw(2, 1.0, &J::Null)["moving"], true);
        assert!(draw(0, 2.0, &still["mark"])["ops"].is_array(), "n ist anders, also neu");
    }

    #[test]
    fn tippen_kennt_zeit_und_groesse() {
        let src = "widget \"z\" { state s = \"\" let late = time * 2 Canvas { onTap: s = \"${x / width} ${time} ${late}\" } Text { text: s } }";
        let id = j(call("load", 0, &json!({ "src": src }).to_string()))["id"].as_i64().unwrap();
        call("render", id, "{}");
        call("fire", id, &json!({ "handler": 0, "time": 7, "args": { "x": 5, "y": 1, "width": 10, "height": 4 } }).to_string());
        assert_eq!(j(call("render", id, "{}"))["tree"]["c"][1]["p"]["text"], "0.5 7 14");
    }

    #[test]
    fn schnelle_trigger_melden_sich() {
        for (every, quick) in [("500ms", true), ("1s", true), ("5s", false), ("frame", false)] {
            let src = format!("widget \"z\" {{ state n = 0 every {every} {{ n = n + 1 }} Text {{ text: n }} }}");
            let id = j(call("load", 0, &json!({ "src": src }).to_string()))["id"].as_i64().unwrap();
            assert_eq!(j(call("tick", id, r#"{"now":100}"#))["quick"], quick, "{every}");
        }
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
