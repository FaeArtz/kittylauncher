//! Spielt Szenen durch und malt sie als PPM-Streifen: `cargo run --example story -- <ordner>`.
use kitty_pet::pet::{Env, HOUR, Pet};
use kitty_pet::px::Px;
use kitty_pet::species;

fn main() {
    let dir = std::env::args().nth(1).expect("Ordner");
    let hours = [2.0, 7.0, 13.0, 19.0];
    let mut out = Px::new(64 * 12 + 11, 64 * 6 + 5);
    for (i, s) in species::ALL.iter().enumerate() {
        for k in 0..6 {
            let mut p = Pet::new(&format!(r#"{{"species":"{}","seen":1,"born":1,"bond":70,"finds":["star","shell","acorn"],"placed":["star","shell"],"findDay":1}}"#, s.id), 77 + k as u64 * 13 + i as u64);
            let e = Env { now: HOUR * 2, day: 1, hour: hours[(i + k as usize) % 4], music: k == 3, charging: k == 4, ..Env::default() };
            p.env(e, true);
            let run = |p: &mut Pet, s: f32| for _ in 0..(s * 20.0) as i32 { p.frame(0.05); };
            match k {
                0 => run(&mut p, 7.0),
                1 => { run(&mut p, 1.0); p.feed(Some(s.likes[0])); run(&mut p, 1.2) }
                2 => { run(&mut p, 1.0); p.throw(); run(&mut p, 1.7) }
                3 => run(&mut p, 8.0),
                4 => run(&mut p, 12.0),
                _ => { run(&mut p, 1.0); p.stroke(Some((32.0, 40.0))); for j in 0..30 { p.stroke(Some((28.0 + (j % 8) as f32, 40.0))); run(&mut p, 0.05) } }
            }
            let mut one = Px::new(64, 64);
            one.a.copy_from_slice(p.pixels());
            out.stamp(&one, i as i32 * 65, k * 65, false, 0.0);
        }
    }
    let mut ppm = format!("P6 {} {} 255\n", out.w, out.h).into_bytes();
    ppm.extend(out.a.iter().flat_map(|c| [(c >> 16) as u8, (c >> 8) as u8, *c as u8]));
    std::fs::write(format!("{dir}/szenen.ppm"), ppm).unwrap();
}
