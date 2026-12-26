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
