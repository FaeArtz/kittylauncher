//! Ausdrucks-Testfälle aus upstream LangTest.kt (MIT, © Simon Schubert, SimonSchubert/omalauncher),
//! mit scripts/extract-owl-cases.py nach tests/fixtures/upstream-cases.json gezogen.

use std::cell::RefCell;
use std::collections::HashMap;

use kitty_owl::eval::{Ev, Globals, Scope};
use kitty_owl::parser::parse_expr;
use kitty_owl::value::Value;

struct G {
    vars: RefCell<HashMap<String, Value>>,
    lang: String,
}

impl Globals for G {
    fn name(&self, name: &str) -> Option<Value> {
        self.vars.borrow().get(name).cloned()
    }
    fn theme(&self, name: &str) -> Option<u32> {
        (name == "accent").then_some(0xff7aa2f7)
    }
    fn lang(&self) -> String {
        self.lang.clone()
    }
    /** Upstreams TestHost läuft in UTC; die zwei benannten Zonen der Tests gibt hier der "Host". */
    fn zone_offset(&self, zone: Option<&str>, _at: f64) -> Option<i32> {
        match zone {
            None => Some(0),
            Some("Europe/Berlin") => Some(7200),
            Some("Asia/Kolkata") => Some(19800),
            Some(z) => kitty_owl::time::fixed_offset(z),
        }
    }
}

#[test]
fn upstream_ausdruecke() {
    let cases: serde_json::Value = serde_json::from_str(include_str!("fixtures/upstream-cases.json")).unwrap();
    let (mut ok, mut skip, mut bad) = (0, 0, Vec::new());
    'case: for c in cases.as_array().unwrap() {
        let g = G {
            vars: RefCell::new(HashMap::new()),
            lang: c["lang"].as_str().unwrap_or("en").to_string(),
        };
        // TestHost.time() = 1.5
        g.vars.borrow_mut().insert("time".into(), Value::Num(1.5));
        for line in c["decls"].as_str().unwrap().lines() {
            let line = line.trim();
            if line.is_empty() || line.starts_with("meta") {
                continue;
            }
            let Some(rest) = line.strip_prefix("state ").or_else(|| line.strip_prefix("let ")) else {
                skip += 1;
                continue 'case;
            };
            let Some((name, expr)) = rest.split_once('=') else {
                skip += 1;
                continue 'case;
            };
            let name = name.trim().trim_start_matches("persist ").trim().to_string();
            let v = match parse_expr(expr.trim()) {
                Ok(e) => {
                    let mut ev = Ev::new(&g);
                    ev.impure = true;
                    ev.eval(&e, &Scope::default())
                }
                Err(e) => {
                    bad.push(format!("Z.{} decl {line}: parse {e:?}", c["line"]));
                    continue 'case;
                }
            };
            match v {
                Ok(v) => {
                    g.vars.borrow_mut().insert(name, v);
                }
                Err(e) => {
                    bad.push(format!("Z.{} decl {line}: {}", c["line"], e.0));
                    continue 'case;
                }
            }
        }
        let src = c["expr"].as_str().unwrap();
        let want = c["want"].as_str().unwrap();
        let got = match parse_expr(src) {
            Ok(e) => match Ev::new(&g).eval(&e, &Scope::default()) {
                Ok(v) => v.to_string(),
                Err(e) => format!("FEHLER {}", e.0),
            },
            Err(e) => format!("PARSE {e:?}"),
        };
        if got == want {
            ok += 1;
        } else {
            bad.push(format!("Z.{}: {src}\n    will {want:?}\n    hab  {got:?}", c["line"]));
        }
    }
    for b in &bad {
        eprintln!("{b}");
    }
    eprintln!("{ok} gleich, {} anders, {skip} übersprungen", bad.len());
    assert!(bad.is_empty());
    // Übersprungen sind nur Fälle mit `source`; die kommen mit der Programmschicht dazu
    assert!(ok >= 202 && skip <= 3, "{ok} gleich, {skip} übersprungen");
}
