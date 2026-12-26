//! Mikrosekunden je Bild einer Widget-Datei: `cargo run --release --example speed -- <datei.owl> [breite] [hoehe]`.
use kitty_owl::program::{HostInfo, Program, Runtime};
use kitty_owl::{paint, wire};
use std::rc::Rc;
use std::time::Instant;

fn main() {
    let a: Vec<String> = std::env::args().collect();
    let size = |i: usize, or: f64| a.get(i).and_then(|s| s.parse().ok()).unwrap_or(or);
    let (w, h) = (size(2, 330.0), size(3, 150.0));
    let src = std::fs::read_to_string(&a[1]).expect("Datei");
    let mut rt = Runtime::new(Rc::new(Program::load(&src).map_err(|e| e.format(&src)).expect("Widget")), HostInfo::default());
    let frames = a.get(4).and_then(|s| s.parse().ok()).unwrap_or(600usize);
    rt.render(false).ok();
    let (mut packed, mut small) = (0u128, 0);
    let (mut draw, mut text, mut n, mut bytes) = (0u128, 0u128, 0, 0);
    for i in 0..frames {
        let t = Instant::now();
        let (ops, _) = rt.draw_at(0, w, h, i as f64 / 30.0).map_err(|e| e.0).expect("Zeichnen");
        draw += t.elapsed().as_micros();
        n += ops.len();
        let t = Instant::now();
        bytes += wire::draw(&ops).len();
        text += t.elapsed().as_micros();
        let t = Instant::now();
        small += paint::encode(&ops).len();
        packed += t.elapsed().as_micros();
    }
    println!("{} Befehle je Bild: rechnen {} us, als Text {} us ({} Bytes), kompakt {} us ({} Bytes)", n / frames, draw / frames as u128, text / frames as u128, bytes / frames, packed / frames as u128, small / frames);
}
