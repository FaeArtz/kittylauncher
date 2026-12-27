//! Zeichenbefehle eines Widgets als JSON, zum Ansehen am PC: `cargo run --example draw -- <datei.owl> <breite> <hoehe> <zeit> <farben.json>`.
use kitty_owl::program::{HostInfo, Program, Runtime};
use kitty_owl::wire;
use std::rc::Rc;

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let num = |i: usize| a[i].parse::<f64>().expect("Zahl");
    let src = std::fs::read_to_string(&a[1]).expect("Datei");
    let theme = serde_json::from_str(&std::fs::read_to_string(&a[5]).expect("Farben")).expect("Farben");
    let host = HostInfo { theme, time: num(4), now: 1798394400.0 + num(4), ..HostInfo::default() };
    let mut rt = Runtime::new(Rc::new(Program::load(&src).map_err(|e| e.format(&src)).expect("Widget")), host);
    rt.render(false).map_err(|e| e.0).expect("Baum");
    println!("{}", wire::draw(&rt.draw_at(0, num(2), num(3), num(4)).map_err(|e| e.0).expect("Zeichnen").0));
}
