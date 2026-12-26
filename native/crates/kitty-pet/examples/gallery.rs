//! Malt alle Tiere in vielen Haltungen als PPM: `cargo run --example gallery -- <ordner>`.
use kitty_pet::px::Px;
use kitty_pet::rig::{self, Eyes, Mouth, Pose};
use kitty_pet::species;

fn main() {
    let dir = std::env::args().nth(1).expect("Ordner");
    let d = Pose::default();
    let poses = [
        d,
        Pose { stride: 2.6, step: 0.8, tail: 0.6, wing: 0.9, ..d },
        Pose { stride: 2.6, step: 3.9, tail: -0.6, wing: -0.8, ..d },
        Pose { sit: 1.0, tail: 0.4, ..d },
        Pose { sit: 1.0, paw: 1.0, eyes: Eyes::Happy, mouth: Mouth::Open, ..d },
        Pose { lie: 1.0, wrap: 1.0, eyes: Eyes::Sleep, mouth: Mouth::None, ears: 0.6, tail_up: 0.0, ..d },
        Pose { squash: 1.18, ears: 0.4, eyes: Eyes::Blink, ..d },
        Pose { lift: 7.0, squash: 0.86, eyes: Eyes::Happy, stride: 3.0, step: 1.4, wing: 0.8, mouth: Mouth::Open, ..d },
        Pose { eyes: Eyes::Wide, mouth: Mouth::Oh, ears: 1.1, ball: true, wing: 0.6, look: (-1.0, 0.0), ..d },
        Pose { dir: -1.0, stride: 2.6, step: 0.8, look: (-0.6, 0.0), eyes: Eyes::Sly, ..d },
    ];
    for (n, part) in species::ALL.chunks(6).enumerate() {
        let (w, h) = (rig::W * poses.len() as i32, rig::H * part.len() as i32);
        let mut out = Px::new(w, h);
        out.a.fill(0xff201836);
        let mut one = Px::new(rig::W, rig::H);
        for (j, s) in part.iter().enumerate() {
            out.rect(0, (j as i32 + 1) * rig::H - 4, w, 4, 0xff2c2148);
            for (i, p) in poses.iter().enumerate() {
                rig::draw(&mut one, s, p, s.colors);
                out.stamp(&one, i as i32 * rig::W, j as i32 * rig::H, false, 0.0);
            }
        }
        let mut ppm = format!("P6 {w} {h} 255\n").into_bytes();
        ppm.extend(out.a.iter().flat_map(|c| [(c >> 16) as u8, (c >> 8) as u8, *c as u8]));
        std::fs::write(format!("{dir}/tiere{n}.ppm"), ppm).unwrap();
    }
}
