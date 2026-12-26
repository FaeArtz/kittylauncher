//! Die kleine Welt hinter dem Tier: Himmel nach Uhrzeit, Kulisse, Boden und Fundstücke. Wird nur neu gemalt, wenn
//! sich daran etwas ändert; bewegt sind nur Sterne, Wolken und Blasen (`live`).

use crate::px::{Px, Ramp, mix};
use crate::species::{Home, ink};

/// Farben des Themes, in der Reihenfolge, wie Kotlin sie schickt.
#[derive(Clone, Copy, PartialEq, Debug)]
pub struct Theme {
    pub back: u32,
    pub surface: u32,
    pub accent: u32,
    pub deep: u32,
    pub second: u32,
    pub third: u32,
    pub text: u32,
}

impl Default for Theme {
    fn default() -> Self {
        Theme { back: 0xff06030c, surface: 0xff140e1f, accent: 0xffb48cff, deep: 0xff8a63d2, second: 0xffff79d1, third: 0xff7fd6e8, text: 0xffcdc0e0 }
    }
}

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Light {
    Night,
    Dawn,
    Day,
    Dusk,
}

pub fn light(hour: f32) -> Light {
    match hour {
        h if h < 5.5 => Light::Night,
        h if h < 8.0 => Light::Dawn,
        h if h < 17.0 => Light::Day,
        h if h < 20.0 => Light::Dusk,
        _ => Light::Night,
    }
}

/// Zeile, auf der die Füße stehen.
pub fn ground(h: i32) -> i32 {
    h - 7
}
/// Unterkante des Asts, an dem die Fledermaus hängt.
pub const BRANCH: i32 = 9;

const BAYER: [u32; 16] = [0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5];

/// Fester, aber unregelmäßiger Wert zu zwei Zahlen.
pub fn noise(a: i32, b: i32) -> u32 {
    let mut n = (a as u32).wrapping_mul(0x9e37_79b1) ^ (b as u32).wrapping_mul(0x85eb_ca77);
    n ^= n >> 15;
    n = n.wrapping_mul(0x2c1b_3c6d);
    n ^ (n >> 13)
}

/// Die Tageszeit färbt mit, bleibt aber im Theme: ein hellblauer Himmel stäche aus einem dunklen Startbildschirm heraus.
fn sky(t: &Theme, l: Light, home: Home) -> (u32, u32) {
    let (top, low) = match l {
        Light::Night => (mix(t.back, t.deep, 0.10), mix(t.back, t.deep, 0.34)),
        Light::Dawn => (mix(t.back, t.deep, 0.38), mix(t.back, t.second, 0.46)),
        Light::Day => (mix(t.back, t.third, 0.30), mix(t.back, t.third, 0.52)),
        Light::Dusk => (mix(t.back, t.deep, 0.30), mix(t.back, 0xffff8a6a, 0.44)),
    };
    match home {
        Home::Water => (mix(top, 0xff2a6ab0, 0.35), mix(low, 0xff123a70, 0.55)),
        Home::Cave => (mix(t.back, t.surface, 0.8), mix(mix(t.back, t.deep, 0.22), 0xffff8a4a, 0.10)),
        _ => (top, low),
    }
}

pub fn paint(c: &mut Px, home: Home, l: Light, t: &Theme) {
    let (w, h, g) = (c.w, c.h, ground(c.h));
    let (top, low) = sky(t, l, home);
    const BANDS: f32 = 6.0;
    for y in 0..h {
        let v = (y as f32 / g as f32).min(1.0) * BANDS;
        for x in 0..w {
            let up = (v.fract() * 16.0) as u32 > BAYER[((y & 3) * 4 + (x & 3)) as usize];
            c.dot(x, y, mix(top, low, ((v.floor() + up as i32 as f32) / BANDS).min(1.0)));
        }
    }
    let open = !matches!(home, Home::Water | Home::Cave);
    if open {
        let (sx, sy) = (w - 15, 13);
        match l {
            Light::Night => {
                let m = mix(t.text, 0xffffffff, 0.4);
                for y in -5..=5 {
                    for x in -5..=5 {
                        if x * x + y * y <= 27 && (x - 3) * (x - 3) + (y + 2) * (y + 2) > 22 {
                            c.dot(sx + x, sy + y, m);
                        }
                    }
                }
            }
            Light::Day => c.disc(sx as f32, sy as f32, 4.6, 4.6, mix(low, 0xfffff0b8, 0.75)),
            _ => c.disc(w as f32 * 0.30, g as f32 - 9.0, 6.5, 6.5, mix(low, 0xffffc48a, 0.7)),
        }
    }
    // ferne Kulisse
    let far = mix(low, t.back, 0.42);
    let near = mix(low, t.back, 0.62);
    let hills = |c: &mut Px, base: f32, high: f32, wave: f32, off: f32, col: u32| {
        for x in 0..w {
            let u = x as f32 / wave + off;
            let y = g as f32 - base - high * (0.5 + 0.3 * u.sin() + 0.2 * (u * 2.3 + 1.0).sin());
            for y in y as i32..g {
                c.dot(x, y, col);
            }
        }
    };
    match home {
        Home::Meadow | Home::Pond => {
            hills(c, 4.0, 13.0, 15.0, 0.4, far);
            hills(c, 1.0, 9.0, 11.0, 2.6, near);
        }
        Home::Branch | Home::Forest => {
            for layer in 0..2 {
                let (step, col) = if layer == 0 { (9, far) } else { (15, near) };
                for i in 0..=w / step {
                    let n = noise(i, layer) as i32;
                    let x = i * step + (n & 3);
                    let tall = (if layer == 0 { 22 } else { 17 }) + (n >> 3 & 7);
                    for y in 0..tall {
                        let half = if home == Home::Forest { (y % 7 + y / 3) / 2 } else { 0 };
                        if home == Home::Forest { c.rect(x - half, g - tall + y, half * 2 + 1, 1, col) }
                    }
                    if home == Home::Branch {
                        c.disc(x as f32, (g - tall) as f32 + 5.0, 6.5, 6.0, col);
                        c.rect(x - 1, g - tall + 5, 2, tall, col);
                    }
                }
            }
        }
        Home::Snow => {
            for i in 0..=w / 26 {
                let (x, tall) = (i * 26 + 6, 16 + (noise(i, 9) & 7) as i32);
                for y in 0..tall {
                    let half = y * 3 / 4 + 1;
                    c.rect(x - half, g - tall + y, half * 2, 1, if y < 5 { mix(far, 0xffffffff, 0.35) } else { far });
                }
            }
        }
        Home::Graves => {
            hills(c, 2.0, 8.0, 13.0, 1.0, far);
            for i in 0..=w / 21 {
                let x = i * 21 + 4;
                if noise(i, 3) & 1 == 0 {
                    c.rect(x, g - 9, 7, 9, near);
                    c.rect(x + 1, g - 10, 5, 1, near);
                    c.rect(x + 3, g - 8, 1, 4, far);
                    c.rect(x + 2, g - 7, 3, 1, far);
                } else {
                    c.rect(x + 2, g - 12, 2, 12, near);
                    c.rect(x - 1, g - 9, 8, 2, near);
                }
            }
        }
        Home::Water => {
            for i in 0..=w / 8 {
                let n = noise(i, 5) as i32;
                if n & 1 == 0 {
                    let (x, tall) = (i * 8 + (n >> 2 & 3), 8 + (n >> 4 & 15));
                    let col = if n & 2 == 0 { mix(low, 0xff3fae8a, 0.5) } else { mix(low, t.second, 0.35) };
                    for y in 0..tall {
                        c.rect(x + ((y as f32 * 0.5 + i as f32).sin() * 1.4) as i32, g - y, 2, 1, col);
                    }
                }
            }
        }
        Home::Cave => {
            for i in 0..=w / 7 {
                let n = noise(i, 7) as i32;
                let tall = 4 + (n & 7);
                for y in 0..tall {
                    let half = (tall - y) / 3;
                    c.rect(i * 7 - half, y, half * 2 + 1, 1, near);
                }
                if n >> 5 & 3 == 0 {
                    c.poly(&[(i as f32 * 7.0 - 2.5, g as f32), (i as f32 * 7.0, g as f32 - 8.0), (i as f32 * 7.0 + 2.5, g as f32)], mix(low, if n & 16 == 0 { t.accent } else { t.third }, 0.6), None);
                }
            }
        }
    }
    floor(c, home, l, t, g);
    if home == Home::Branch {
        let bark = Ramp::new(mix(t.back, 0xff8a6a66, 0.6));
        c.limb((-2.0, 4.0, 3.2), (w as f32 * 0.72, 7.0, 1.8), bark, false);
        c.limb((w as f32 * 0.42, 6.0, 1.4), (w as f32 * 0.56, 1.0, 0.9), bark, false);
        let leaf = mix(low, 0xff6cc070, 0.55);
        for (x, y) in [(0.55, 0), (0.60, 2), (0.70, 5), (0.74, 7), (0.12, 0), (0.3, 1)] {
            c.disc(w as f32 * x, y as f32, 2.6, 1.7, leaf);
        }
    }
}

fn floor(c: &mut Px, home: Home, l: Light, t: &Theme, g: i32) {
    let dim = if l == Light::Night { 0.46 } else { 0.62 };
    let (soil, top) = match home {
        Home::Meadow | Home::Pond => (0xff3f7a58, 0xff6cc070),
        Home::Forest | Home::Branch => (0xff5a4a5c, 0xff7d9a62),
        Home::Snow => (0xffa9b8e0, 0xfff4f6ff),
        Home::Graves => (0xff4a4468, 0xff6f6a9a),
        Home::Water => (0xffb09a78, 0xffd8c49a),
        Home::Cave => (0xff57465e, 0xff7c6684),
    };
    let (soil, top) = (mix(t.back, soil, dim), mix(t.back, top, dim + 0.06));
    for x in 0..c.w {
        c.rect(x, g, 1, c.h - g, soil);
        c.rect(x, g, 1, 1 + (noise(x, 1) & 1) as i32, top);
        let n = noise(x, 2);
        if n & 7 == 0 {
            c.dot(x, g + 3 + (n >> 4 & 3) as i32, mix(soil, t.back, 0.35));
        }
        if matches!(home, Home::Meadow | Home::Pond | Home::Forest | Home::Branch) && n & 3 == 0 {
            c.rect(x, g - 1 - (n >> 6 & 1) as i32, 1, 2, top);
        }
        if home == Home::Meadow && n % 23 == 3 {
            c.rect(x, g - 4, 1, 3, top);
            c.rect(x - 1, g - 5, 3, 1, t.second);
            c.dot(x, g - 6, t.second);
            c.dot(x, g - 5, 0xffffe08a);
        }
        if home == Home::Forest && n % 29 == 5 {
            c.rect(x, g - 2, 2, 2, mix(t.back, 0xfffff0dc, 0.8));
            c.rect(x - 1, g - 4, 4, 2, 0xffd0486a);
            c.dot(x, g - 4, 0xfffff0dc);
        }
    }
    if home == Home::Pond {
        let (x0, x1) = (c.w * 2 / 3, c.w - 3);
        let water = mix(t.back, 0xff4a9ad0, dim);
        c.rect(x0, g + 1, x1 - x0, 5, water);
        c.rect(x0 + 2, g + 2, 5, 1, mix(water, 0xffffffff, 0.3));
        c.rect(x1 - 9, g + 1, 6, 1, 0xff6cc070);
        c.dot(x1 - 6, g, t.second);
    }
}

/// Bewegtes im Hintergrund. `s`: Sekunden, die nur weiterzählen, solange man hinsieht.
pub fn live(c: &mut Px, home: Home, l: Light, t: &Theme, s: f32) {
    let (w, g) = (c.w, ground(c.h));
    match home {
        Home::Water => {
            for i in 0..(w / 22).max(2) {
                let n = noise(i, 21);
                let rise = (s * (3.0 + (n & 3) as f32) + (n >> 4 & 63) as f32) % g as f32;
                let x = (n >> 10) as i32 % w + ((s * 0.8 + i as f32).sin() * 1.5) as i32;
                let col = mix(c.get(x, g - rise as i32), 0xffffffff, 0.35);
                c.dot(x, g - rise as i32, col);
                if n & 8 == 0 {
                    c.dot(x + 1, g - rise as i32, col);
                }
            }
        }
        Home::Cave => {}
        _ => {
            if l == Light::Night {
                for i in 0..w * g / 170 {
                    let n = noise(i, 11);
                    let (x, y) = ((n & 1023) as i32 % w, (n >> 10 & 1023) as i32 % (g * 3 / 5));
                    let on = 0.35 + 0.35 * ((s * 0.35 + (n >> 20 & 15) as f32).floor() as i32 & 1) as f32;
                    // nur auf freiem Himmel: Mond, Laub und Ast bleiben davor
                    if x < w - 22 || y > 20 {
                        let old = c.get(x, y);
                        if home != Home::Branch || y > 10 {
                            c.dot(x, y, mix(old, t.text, on));
                        }
                    }
                }
            } else {
                for i in 0..2 {
                    let x = ((s * 0.7 + i as f32 * w as f32 * 0.6) % (w as f32 + 24.0)) as i32 - 18;
                    let y = 13 + i * 9;
                    for (dx, dy, len) in [(3, 0, 6), (1, 1, 11), (0, 2, 14)] {
                        for k in 0..len {
                            c.blend(x + dx + k, y + dy, 0xffffffff, 0.16);
                        }
                    }
                }
            }
            if home == Home::Snow {
                for i in 0..w / 6 {
                    let n = noise(i, 31);
                    let y = (s * (4.0 + (n & 3) as f32) + (n >> 4 & 127) as f32) % g as f32;
                    let x = ((n >> 11) as f32 + (s * 0.7 + i as f32).sin() * 2.0) as i32 % w;
                    c.blend(x, y as i32, 0xffffffff, 0.6);
                }
            }
        }
    }
}

/// Was das Tier mitbringt und man hinstellen kann.
pub struct Find {
    pub id: &'static str,
    pub art: &'static [&'static str],
}

pub static FINDS: &[Find] = &[
    Find { id: "leaf", art: &["...oo", ".ooro", ".oroo", "ooo..", "n...."] },
    Find { id: "shell", art: &["..p..", ".pwp.", "pwpwp", "pwpwp", ".ppp."] },
    Find { id: "feather", art: &["...bb", "..bwb", ".bwb.", "bwb..", "w...."] },
    Find { id: "button", art: &[".rrr.", "rkrkr", "rrrrr", "rkrkd", ".ddd."] },
    Find { id: "mushroom", art: &[".rrr.", "rwrrw", "rrrwr", "..w..", ".ww.."] },
    Find { id: "star", art: &["..y..", ".yyy.", "yywyy", ".yyy.", ".y.y."] },
    Find { id: "crystal", art: &["..c..", ".cwc.", ".cwc.", "ccwcc", ".ccc."] },
    Find { id: "acorn", art: &["..n..", ".nnn.", "nnnnn", ".ttt.", "..t.."] },
    Find { id: "coin", art: &[".yyy.", "yywyo", "ywyyo", "yyyyo", ".ooo."] },
    Find { id: "flower", art: &[".l.l.", "llyll", ".l.l.", "..g..", ".gg.."] },
    Find { id: "key", art: &["yy...", "y.yyy", "yy.y.", ".....", "....."] },
    Find { id: "marble", art: &["", ".lbl.", "lwbcb", "bbclb", ".lbl."] },
    Find { id: "snail", art: &["", ".tt..", "tnnt.k", "tnttss", "sssss."] },
    Find { id: "bell", art: &["..y..", ".ywy.", ".yyy.", "yyyyy", "..k.."] },
];

pub fn draw_find(c: &mut Px, id: &str, x: i32, y: i32) {
    if let Some(f) = FINDS.iter().find(|f| f.id == id) {
        let mut one = Px::new(8, 7);
        one.art(1, 1, f.art, ink);
        one.outline(0xff1a1030);
        c.stamp(&one, x - 3, y - 6, false, 0.0);
    }
}
