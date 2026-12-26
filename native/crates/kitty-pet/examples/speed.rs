//! Mikrosekunden je Bild, je Lage: `cargo run --release --example speed`.
use kitty_pet::pet::{Env, HOUR, Pet};
use std::time::Instant;

fn main() {
    for (w, h) in [(68, 68), (140, 68)] {
        for (name, hour) in [("wach", 12.0), ("schlaeft", 2.0)] {
            let mut p = Pet::new(r#"{"species":"dragon","seen":1,"born":1,"bond":70}"#, 5);
            p.resize(w, h);
            p.env(Env { now: HOUR / 2, day: 1, hour, ..Env::default() }, true);
            let (mut changed, mut waited) = (0, 0u64);
            let t = Instant::now();
            for _ in 0..4000 {
                let (f, pause) = p.frame(0.06);
                changed += f & 1;
                waited += pause as u64;
            }
            println!("{w}x{h} {name}: {:.1} us je Bild, {}% neu, im Mittel {} ms Pause", t.elapsed().as_micros() as f32 / 4000.0, changed / 40, waited / 4000);
        }
    }
}
