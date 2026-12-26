use std::rc::Rc;

use kitty_owl::program::{HostInfo, Node, Program, Runtime, SourceKind, SourceResult};
use kitty_owl::value::Value;

const W: &str = r#"
widget "katzen" {
  size: 4x2
  padding: 12
  meta { owl: 16 }
  source cpu = cmd("top -bn1 | grep Cpu") every 5s
  source w = http("https://wttr.in/${enc(city)}?format=j1") every 30m json status
  source now = clock
  state n = 0 persist
  state city = "Berlin"
  state log = []
  state out = ""
  let doubled = n * 2
  let h = history(cpu, 3)
  let p = prev(cpu)
  strings {
    en { title: "cats"; count: k => k == 1 ? "1 cat" : "${k} cats" }
    de { title: "Katzen"; count: k => k == 1 ? "1 Katze" : "${k} Katzen" }
  }
  component Chip(label, tint = accent) {
    Text { text: label; color: tint }
  }
  every 10s { n = n + 1 }
  on n { log = log + [n] }
  when n >= 3 { notify("drei!") }
  Column {
    Text { text: str.title }
    Text { text: str.count(n) }
    Button { text: "+"; onTap: n = n + 1 }
    Button { text: "hh"; onTap: city = "Hamburg" }
    for c, i in ["Lillith", "Lucifer", "Mia"] key c {
      Chip { label: "${i}: ${c}"; weight: 1 }
    }
    if n > 100 { Text { text: "viele" } } else { Text { text: "doubled ${doubled}" } }
    Button { text: "neu"; onTap: { let msg = "hallo ${n}"; run("echo ${sh(msg)}"); out = run("date") } }
  }
}
"#;

fn rt(lang: &str) -> Runtime {
    let prog = Rc::new(Program::load(W).unwrap_or_else(|e| panic!("{}", e.format(W))));
    Runtime::new(
        prog,
        HostInfo {
            lang: lang.into(),
            now: 1000.0,
            ..Default::default()
        },
    )
}

fn texts(n: &Node, out: &mut Vec<String>) {
    if n.ty == "Text" {
        out.push(
            n.props
                .iter()
                .find(|p| p.0 == "text")
                .map(|p| p.1.text())
                .unwrap_or_default(),
        );
    }
    for c in &n.children {
        texts(c, out);
    }
}

fn all_texts(rt: &Runtime) -> Vec<String> {
    let mut v = Vec::new();
    texts(&rt.render(false).unwrap(), &mut v);
    v
}

fn find<'a>(n: &'a Node, ty: &str, text: &str) -> Option<&'a Node> {
    if n.ty == ty && n.props.iter().any(|p| p.0 == "text" && p.1.text() == text) {
        return Some(n);
    }
    n.children.iter().find_map(|c| find(c, ty, text))
}

#[test]
fn baum_mit_strings_komponenten_und_for() {
    let r = rt("de");
    assert_eq!(
        all_texts(&r),
        ["Katzen", "0 Katzen", "0: Lillith", "1: Lucifer", "2: Mia", "doubled 0"]
    );
    let root = r.render(false).unwrap();
    assert_eq!(
        root.props.iter().find(|p| p.0 == "size").unwrap().1.to_string(),
        "[4, 2]"
    );
    // weight am Aufruf legt eine Box um die Komponente, mit dem Schlüssel aus dem for
    let col = &root.children[0];
    let chip = &col.children[4];
    assert_eq!(chip.ty, "Box");
    assert_eq!(chip.key.as_deref(), Some("Lillith"));
    assert_eq!(chip.props[0].0, "weight");
    let Value::Color(c) = &chip.children[0].props[1].1 else {
        panic!()
    };
    assert_eq!(c.theme.as_deref(), Some("accent"));
    // ohne Übersetzung englisch
    assert_eq!(all_texts(&rt("fr"))[..2], ["cats", "0 cats"]);
}

#[test]
fn tap_aendert_state_und_handler_bekommen_aktionen() {
    let mut r = rt("en");
    let root = r.render(false).unwrap();
    let plus = find(&root, "Button", "+").unwrap().handlers[0].1;
    assert!(r.fire(plus, &[("x", Value::Num(3.0))]).unwrap().is_empty());
    assert_eq!(all_texts(&r)[1], "1 cat");
    assert_eq!(all_texts(&r)[5], "doubled 2");
    let root = r.render(false).unwrap();
    let neu = find(&root, "Button", "neu").unwrap().handlers[0].1;
    let acts = r.fire(neu, &[]).unwrap();
    assert_eq!(acts.len(), 2);
    assert_eq!(acts[0].name, "run");
    assert_eq!(acts[0].args[0].to_string(), "echo 'hallo 1'");
    assert_eq!(acts[1].name, "run");
    assert_eq!(acts[1].into.as_deref(), Some("out"));
}

#[test]
fn zuweisung_nur_an_states() {
    let src = r#"widget "x" { let a = 1
      Button { text: "t"; onTap: a = 2 } }"#;
    let mut r = Runtime::new(Rc::new(Program::load(src).unwrap()), HostInfo::default());
    let root = r.render(false).unwrap();
    let id = root.children[0].handlers[0].1;
    assert!(r.fire(id, &[]).unwrap_err().0.contains("'a' is a let"));
}

#[test]
fn quellen_mit_json_status_history_und_prev() {
    let mut r = rt("en");
    let reqs = r.sources();
    assert_eq!(reqs.len(), 3);
    assert_eq!(reqs[0].kind, SourceKind::Cmd);
    assert_eq!(reqs[0].every, 5.0);
    assert_eq!(reqs[1].arg.to_string(), "https://wttr.in/Berlin?format=j1");
    assert_eq!(reqs[1].every, 1800.0);
    assert_eq!(reqs[2].kind, SourceKind::Clock);
    assert_eq!(reqs[2].every, 1.0);

    r.set_source(
        "w",
        SourceResult {
            out: "{\"t\": 21}\n".into(),
            err: String::new(),
            code: 200,
        },
    );
    assert_eq!(r.eval_str("w.ok").unwrap(), Value::Bool(true));
    assert_eq!(r.eval_str("w.out.t").unwrap(), Value::Num(21.0));

    for v in ["10", "20", "30", "40"] {
        r.set_source(
            "cpu",
            SourceResult {
                out: format!("{v}\n"),
                ..Default::default()
            },
        );
    }
    assert_eq!(r.eval_str("h").unwrap().to_string(), "[20, 30, 40]");
    assert_eq!(r.eval_str("p").unwrap().to_string(), "30");

    // Stadt ändern → der Host bekommt die neue URL
    let root = r.render(false).unwrap();
    let hh = find(&root, "Button", "hh").unwrap().handlers[0].1;
    r.fire(hh, &[]).unwrap();
    assert_eq!(r.sources()[1].arg.to_string(), "https://wttr.in/Hamburg?format=j1");
}

#[test]
fn trigger_every_on_when() {
    let mut r = rt("en");
    assert!(r.tick(1000.0).is_empty());
    assert!(r.tick(1005.0).is_empty());
    let mut acts = Vec::new();
    for t in [1010.0, 1020.0, 1030.0] {
        acts.extend(r.tick(t));
    }
    assert_eq!(r.state("n").unwrap(), &Value::Num(3.0));
    // on n hat jede Änderung mitgeschrieben, when n >= 3 einmal gemeldet
    assert_eq!(r.state("log").unwrap().to_string(), "[1, 2, 3]");
    assert_eq!(acts.iter().filter(|a| a.name == "notify").count(), 1);
    acts.clear();
    acts.extend(r.tick(1040.0));
    assert!(
        acts.iter().all(|a| a.name != "notify"),
        "when feuert nur beim Wechsel auf wahr"
    );
}

#[test]
fn persist_und_restore() {
    let mut r = rt("en");
    let root = r.render(false).unwrap();
    let plus = find(&root, "Button", "+").unwrap().handlers[0].1;
    r.fire(plus, &[]).unwrap();
    r.fire(plus, &[]).unwrap();
    let (plain, secret) = r.persisted();
    assert_eq!(plain.get("n"), Some(&Value::Num(2.0)));
    assert!(plain.get("city").is_none(), "ohne persist nicht gespeichert");
    assert_eq!(secret.len(), 0);
    let mut r2 = rt("en");
    r2.restore(&plain);
    assert_eq!(all_texts(&r2)[1], "2 cats");
}

#[test]
fn fehler_beim_laden() {
    for (src, msg) in [
        (r#"widget "x" { state accent = 1 }"#, "built-in name"),
        (r#"widget "x" { state a = 1  let a = 2 }"#, "declared twice"),
        (r#"widget "x" { source s = http("http://example.com") }"#, "https://"),
        (r#"widget "x" { source s = curl("x") }"#, "a source is"),
    ] {
        let e = Program::load(src).err().unwrap_or_else(|| panic!("{src} lädt"));
        assert!(e.message.contains(msg), "{src}: {}", e.message);
    }
}

#[test]
fn zu_viele_knoten() {
    let src = r#"widget "x" { Column { for i in range(1000) { Text { text: i } } } }"#;
    let r = Runtime::new(Rc::new(Program::load(src).unwrap()), HostInfo::default());
    assert!(r.render(false).unwrap_err().0.contains("over 500 nodes"));
}

#[test]
fn rechte_vor_dem_hinzufuegen() {
    let prog = Program::load(W).unwrap();
    let r = prog.rights();
    assert_eq!(r.commands, ["top -bn1 | grep Cpu", "echo …", "date"]);
    assert_eq!(r.hosts, ["wttr.in"]);
    assert_eq!(r.actions, ["notify", "run"]);
    let src = r#"widget "x" { source b = android.battery  source f = file("~/.cache/a.json") json
      Button { text: "x"; onTap: url("https://example.org/a?b=${1}") } }"#;
    let r = Program::load(src).unwrap().rights();
    assert_eq!(r.android, ["battery"]);
    assert_eq!(r.files, ["~/.cache/a.json"]);
    assert_eq!(r.hosts, ["example.org"]);
}

fn canvases(n: &Node, out: &mut Vec<u32>) {
    if let Some((_, v)) = n.props.iter().find(|p| p.0 == "$canvas") {
        out.push(v.num().unwrap() as u32);
    }
    for c in &n.children {
        canvases(c, out);
    }
}

/** Die Widgets, die mit der App kommen: laden, rendern, zeichnen, ohne und mit Quellwerten. */
#[test]
fn mitgelieferte_widgets_laufen() {
    let dir = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../../app/src/main/assets/widgets");
    let mut n = 0;
    for f in std::fs::read_dir(&dir).unwrap().flatten() {
        let path = f.path();
        if path.extension().is_none_or(|e| e != "owl") {
            continue;
        }
        n += 1;
        let src = std::fs::read_to_string(&path).unwrap();
        let name = path.file_name().unwrap().to_string_lossy().to_string();
        let prog = Rc::new(Program::load(&src).unwrap_or_else(|e| panic!("{name}: {}", e.format(&src))));
        let mut rt = Runtime::new(prog, HostInfo { lang: "de".into(), now: 1.8e9, ..Default::default() });
        let check = |rt: &Runtime, when: &str| {
            let root = rt.render(false).unwrap_or_else(|e| panic!("{name} ({when}): {}", e.0));
            assert!(rt.errors.is_empty(), "{name} ({when}): {:?}", rt.errors);
            let mut ids = Vec::new();
            canvases(&root, &mut ids);
            for id in ids {
                rt.draw(id, 160.0, 160.0).unwrap_or_else(|e| panic!("{name} draw ({when}): {}", e.0));
            }
        };
        check(&rt, "leer");
        // Typische Antworten einsetzen
        for s in rt.sources() {
            let out = match (s.kind.clone(), s.name.as_str()) {
                (SourceKind::Clock, _) => {
                    rt.set_source_value(&s.name, Value::Num(1.8e9));
                    continue;
                }
                (SourceKind::Android(_), _) => {
                    let v = kitty_owl::json::parse_or_text(r#"{"level": 64, "charging": false}"#);
                    rt.set_source_value(&s.name, v);
                    continue;
                }
                (SourceKind::Http, _) => r#"{"current_condition":[{"temp_C":"7","weatherDesc":[{"value":"Mist"}],"lang_de":[{"value":"Nebel"}]}],"weather":[{"date":"2027-01-14","mintempC":"0","maxtempC":"2"},{"date":"2027-01-15","mintempC":"1","maxtempC":"6"}]}"#.to_string(),
                (_, "mem") => "2100 7800".into(),
                (_, "disk") => "41%".into(),
                (_, "load") => "0.42".into(),
                _ => "3".into(),
            };
            rt.set_source(&s.name, SourceResult { out, err: String::new(), code: if s.kind == SourceKind::Http { 200 } else { 0 } });
        }
        assert!(rt.errors.is_empty(), "{name}: {:?}", rt.errors);
        check(&rt, "mit werten");
        let mut shown = Vec::new();
        texts(&rt.render(false).unwrap(), &mut shown);
        let want: &[&str] = match name.as_str() {
            // now = 1.8e9 ist der 15.01.2027: der 14. fällt raus
            "wetter.owl" => &["7°", "Nebel", "1° / 6°", "Berlin"],
            "system.owl" => &["disk 41%", "load 0.42", "ram 2.1G / 7.6G"],
            "akku.owl" => &["64%", "battery"],
            "updates.owl" => &["3 updates"],
            _ => &[],
        };
        for w in want {
            assert!(shown.iter().any(|t| t == w), "{name}: '{w}' fehlt in {shown:?}");
        }
        if name == "wetter.owl" {
            assert!(!shown.iter().any(|t| t == "0° / 2°"), "{name}: der Vortag wird gezeigt: {shown:?}");
        }
    }
    assert!(n >= 5, "nur {n} widgets gefunden in {}", dir.display());
}

fn runtime(src: &str) -> Runtime {
    Runtime::new(Rc::new(Program::load(src).unwrap_or_else(|e| panic!("{}", e.format(src)))), HostInfo::default())
}

fn load_error(src: &str) -> String {
    Program::load(src).err().map(|e| e.message).unwrap_or_default()
}

#[test]
fn szene_wird_zu_dreiecken() {
    let r = runtime(
        r##"widget "w" { let c = cube()
          Canvas { circle(1, 1, 1)
            scene({eye: [0, 0, 5]}, ambient: 1) { for x in [-1, 1] { model(c, at: [x, 0, 0], color: "#ff0000") } model(null) model(c, image: "https://a.example/x.png", color: "#ffffff") } } }"##,
    );
    r.render(false).unwrap();
    let ops = r.draw(0, 100.0, 100.0).unwrap();
    assert_eq!(ops.iter().map(|o| o.op.as_str()).collect::<Vec<_>>(), ["circle", "tris"]);
    let images: Vec<bool> = ops[1].args.iter().map(|b| matches!(b, Value::Map(m) if m.get("image").is_some())).collect();
    assert!(images.contains(&true) && images.contains(&false), "{images:?}");
    let bad = runtime(r#"widget "w" { Canvas { scene({}) { rect(1, 1, 1, 1) } } }"#);
    bad.render(false).unwrap();
    assert!(bad.draw(0, 9.0, 9.0).is_err());
}

#[test]
fn shader_und_browser_werden_beim_laden_geprueft() {
    let shader = |l: &str| format!("widget \"w\" {{ Shader {{ code: \"\"\"half4 main(float2 p) {{ {l} return half4(1); }}\"\"\" }} }}");
    assert_eq!(load_error(&shader("")), "");
    assert!(load_error(&shader("for (int i = 0; i < 5000; i++) {}")).contains("shader"));
    assert!(load_error("widget \"w\" { state c = \"x\" Shader { code: c } }").contains("written out"));
    let page = |u: &str| format!("widget \"w\" {{ state u = \"https://x.example\" Browser {{ url: {u} }} }}");
    assert_eq!(load_error(&page("u == 1 ? \"https://a.example/${enc(u)}\" : \"https://b.example\"")), "");
    for bad in ["u", "\"http://a.example\"", "\"https://${u}/x\"", "\"javascript:alert(1)\"", "u ?? \"https://a.example\""] {
        assert!(load_error(&page(bad)).contains("Browser"), "{bad}");
    }
    assert!(load_error("widget \"w\" { for x in [1] { Browser { url: \"https://a.example\" } } }").contains("for"));
}

#[test]
fn rechte_nennen_bilder_und_seiten() {
    let r = Program::load(
        r#"widget "w" { state x = 1
          Image { src: x == 1 ? "https://img.example/a.png" : "~/pics/a.png" }
          Canvas { image("https://two.example/b.png", 0, 0, 9, 9) }
          Browser { url: "https://news.example/"; js: true } }"#,
    )
    .unwrap()
    .rights();
    assert_eq!(r.hosts, ["img.example", "two.example"]);
    assert_eq!(r.files, ["~/pics/a.png"]);
    assert_eq!(r.pages, ["news.example (with scripts)"]);
}

#[test]
fn jedes_bild_bewegt_nach_zeit() {
    let mut r = runtime("widget \"w\" { state x = 0 every frame { x = x + 10 * dt } Text { text: x } }");
    assert!(r.has_frames());
    r.tick(1000.0);
    r.frame(0.5);
    r.frame(0.1);
    assert_eq!(r.state("x").and_then(Value::num), Some(6.0));
}

#[test]
fn rechte_nennen_server_hinter_einer_bedingung() {
    let hosts = |s: &str| Program::load(&format!("widget \"w\" {{ state u = \"\" source a = http({s}) Text {{ text: u }} }}")).unwrap().rights().hosts;
    assert_eq!(hosts("u == \"\" ? null : \"https://a.example/${enc(u)}\""), ["a.example"]);
    for bad in ["u", "u == 1 ? u : \"https://a.example\"", "\"https://${u}/x\""] {
        assert_eq!(hosts(bad), ["(an address built from widget values)"], "{bad}");
    }
}
