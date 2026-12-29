//! Die Agentenstube (assets/widgets/agent-room.owl) mit echten Quellen: Claude auf dem Handy, dazu der offene
//! Feed für Agenten von anderswo.

use kitty_owl::program::{HostInfo, Program, Runtime, SourceKind, SourceResult};
use kitty_owl::value::Value;
use kitty_owl::wire;
use serde_json::{Value as J, json};
use std::rc::Rc;

const SRC: &str = include_str!("../../../../app/src/main/assets/widgets/agent-room.owl");
const NOW: f64 = 1_800_000_000.0;

struct Room {
    uniforms: J,
    /** Alle Texte: erst die Knoten, dann was auf die Leinwand gemalt wird. */
    texts: Vec<String>,
}

fn walk(n: &J, uniforms: &mut J, texts: &mut Vec<String>, canvas: &mut Option<u32>) {
    if n["t"] == "Shader" {
        *uniforms = n["p"]["uniforms"].clone();
    }
    texts.extend(n["p"]["text"].as_str().map(str::to_string));
    if let Some(c) = n["p"]["$canvas"].as_f64() {
        *canvas = Some(c as u32);
    }
    for c in n["c"].as_array().into_iter().flatten() {
        walk(c, uniforms, texts, canvas);
    }
}

fn room(link: &str, claude: &str, feed: &str, tile: (f64, f64)) -> Room {
    render(SRC, link, claude, feed, tile)
}

fn render(src: &str, link: &str, claude: &str, feed: &str, tile: (f64, f64)) -> Room {
    let mut host = HostInfo {
        now: NOW,
        ..HostInfo::default()
    };
    for (k, v) in [("tileWidth", tile.0), ("tileHeight", tile.1)] {
        host.tile.insert(k.into(), Value::Num(v));
    }
    let mut rt = Runtime::new(Rc::new(Program::load(src).map_err(|e| e.format(src)).unwrap()), host);
    for s in rt.sources() {
        if s.kind == SourceKind::Clock {
            rt.set_source_value(&s.name, Value::Num(NOW));
            continue;
        }
        let out = match s.name.as_str() {
            "link" => link,
            "raw" => claude,
            "extra" => feed,
            other => panic!("a source the test does not know: {other}"),
        };
        let code = if s.kind == SourceKind::Http { 200 } else { 0 };
        rt.set_source(
            &s.name,
            SourceResult {
                out: out.into(),
                err: String::new(),
                code,
            },
        );
    }
    let tree = wire::node(&rt.render(false).map_err(|e| e.0).unwrap());
    let (mut uniforms, mut texts, mut canvas) = (J::Null, Vec::new(), None);
    walk(&tree, &mut uniforms, &mut texts, &mut canvas);
    if let Some(c) = canvas {
        let (ops, _) = rt.draw_at(c, tile.0, tile.1, 0.0).map_err(|e| e.0).unwrap();
        let ops: J = serde_json::from_str(&wire::draw(&ops)).unwrap();
        for op in ops.as_array().unwrap().iter().filter(|o| o["op"] == "text") {
            texts.push(op["a"][0].as_str().unwrap().to_string());
        }
    }
    assert!(rt.errors.is_empty(), "{:?}", rt.errors);
    Room { uniforms, texts }
}

const TILE: (f64, f64) = (344.0, 172.0);

fn agent(name: &str, state: &str, age: f64) -> J {
    json!({ "name": name, "state": state, "since": NOW - 1000.0 + age, "at": NOW - age })
}

fn feed(agents: Vec<J>) -> String {
    json!({ "v": 1, "at": NOW, "agents": agents }).to_string()
}

fn kinds(r: &Room) -> Vec<f64> {
    ["kind", "kind2", "kind3"]
        .iter()
        .flat_map(|k| r.uniforms[*k].as_array().unwrap().iter().filter_map(J::as_f64))
        .collect()
}

#[test]
fn claude_alone_looks_as_before() {
    let claude = json!([agent("website", "wait", 1.0), agent("moonroll", "done", 2.0)]).to_string();
    let r = room("on", &claude, "", TILE);
    assert_eq!(r.texts, ["website", "moonroll"], "no numbers on top without a feed");
    assert_eq!(r.uniforms["count"], 2.0);
    assert_eq!(r.uniforms["rows"], 1.0);
    assert_eq!(r.uniforms["band"], 0.0);
    assert_eq!(r.uniforms["pixels"], J::Null);
    assert_eq!(&kinds(&r)[..3], [2.0, 0.0, 0.0]);
}

#[test]
fn nothing_connected_shows_the_connect_button() {
    let r = room("", "", "", TILE);
    assert!(r.texts.contains(&"connect".to_string()), "{:?}", r.texts);
    assert_eq!(r.uniforms, J::Null);
}

#[test]
fn a_feed_works_without_claude_on_the_phone() {
    let text = json!({ "at": NOW, "agents": [{ "name": "build", "state": "work", "since": 5 }],
                       "stats": [{ "name": "queued", "value": 7 }, { "name": "week", "value": 40, "max": 100 }] });
    let r = room("", "", &text.to_string(), TILE);
    assert!(r.texts.contains(&"build".to_string()), "{:?}", r.texts);
    assert!(
        r.texts.contains(&"1 working · 0 waiting · 0 asleep".to_string()),
        "{:?}",
        r.texts
    );
    assert!(r.texts.contains(&"queued 7 · week 40/100".to_string()), "{:?}", r.texts);
}

#[test]
fn phone_and_feed_share_the_room() {
    let claude = json!([agent("phone", "work", 1.0)]).to_string();
    let r = room("on", &claude, &feed(vec![agent("laptop", "wait", 2.0)]), TILE);
    assert!(
        r.texts.contains(&"phone".to_string()) && r.texts.contains(&"laptop".to_string()),
        "{:?}",
        r.texts
    );
    assert_eq!(r.uniforms["count"], 2.0);
}

#[test]
fn a_silent_agent_sleeps_and_leaves_after_half_a_day() {
    let r = room(
        "on",
        "[]",
        &feed(vec![agent("quiet", "work", 3600.0), agent("gone", "work", 50_000.0)]),
        TILE,
    );
    assert!(
        r.texts.contains(&"quiet".to_string()) && !r.texts.contains(&"gone".to_string()),
        "{:?}",
        r.texts
    );
    assert_eq!(&kinds(&r)[..1], [0.0]);
}

#[test]
fn twelve_desks_and_whoever_waits_gets_one() {
    let mut agents: Vec<J> = (0..20).map(|i| agent(&format!("w{i}"), "work", i as f64)).collect();
    agents.push(agent("asks", "wait", 500.0));
    for tile in [TILE, (360.0, 650.0)] {
        let r = room("on", "[]", &feed(agents.clone()), tile);
        assert_eq!(r.uniforms["count"], 12.0);
        assert!(r.texts.contains(&"asks".to_string()), "{:?}", r.texts);
        assert!(r.texts.iter().any(|t| t.contains("+9")), "{:?}", r.texts);
        assert_eq!(kinds(&r).len(), 12);
        assert_eq!(kinds(&r).iter().filter(|k| **k == 2.0).count(), 1);
        let (cols, rows) = (
            r.uniforms["cols"].as_f64().unwrap(),
            r.uniforms["rows"].as_f64().unwrap(),
        );
        assert_eq!(cols * rows, 12.0);
        assert_eq!(cols, if tile == TILE { 6.0 } else { 3.0 });
    }
}

#[test]
fn a_broken_feed_leaves_the_phone_agents_alone() {
    let claude = json!([agent("phone", "work", 1.0)]).to_string();
    for bad in [
        "{half",
        "[1, 2]",
        "7",
        "\"x\"",
        "{\"agents\": 5}",
        "{\"agents\": [null, 3]}",
    ] {
        let r = room("on", &claude, bad, TILE);
        assert!(r.texts.contains(&"phone".to_string()), "{bad}: {:?}", r.texts);
    }
}

#[test]
fn the_shader_stays_within_the_launchers_limit() {
    let code = SRC
        .split("code: \"\"\"")
        .nth(1)
        .unwrap()
        .split("\"\"\"")
        .next()
        .unwrap();
    assert_eq!(kitty_owl::shader::problem(code), None);
}

/// Der Tausch aus guest/WIDGETS.md: dieselbe Stube liest den Feed über https.
#[test]
fn the_documented_https_swap_works() {
    let docs = include_str!("../../../../app/src/main/assets/guest/WIDGETS.md");
    let swap = docs
        .lines()
        .find(|l| l.starts_with("source extra = http("))
        .expect("the line in the docs");
    let old = SRC
        .lines()
        .find(|l| l.trim().starts_with("source extra = file("))
        .expect("the line in the widget");
    let r = render(
        &SRC.replace(old, swap),
        "",
        "",
        &feed(vec![agent("web", "work", 1.0)]),
        TILE,
    );
    assert!(r.texts.contains(&"web".to_string()), "{:?}", r.texts);
    let rights = Program::load(&SRC.replace(old, swap)).unwrap().rights();
    assert_eq!(rights.hosts, ["example.org"]);
    assert!(
        Program::load(SRC).unwrap().rights().hosts.is_empty(),
        "the built-in room never goes online"
    );
}

#[test]
fn long_names_stay_inside_their_desk() {
    let names = ["kittylauncher", "website-redesign", "moonroll", "chess-clock"];
    let r = room("", "", &feed(names.map(|n| agent(n, "work", 0.0)).to_vec()), TILE);
    // the numbers of the feed take a strip, the letters shrink with the room below it
    let room_height = TILE.1 * (1.0 - r.uniforms["band"].as_f64().unwrap());
    let longest = (TILE.0 / 4.0 / (room_height * 0.072 * 0.62)).floor() as usize;
    let shown: Vec<_> = r
        .texts
        .iter()
        .filter(|t| names.iter().any(|n| n.starts_with(t.trim_end_matches('…'))))
        .collect();
    assert_eq!(shown.len(), 4, "{:?}", r.texts);
    assert!(shown.iter().all(|t| t.chars().count() <= longest), "{shown:?}");
}
