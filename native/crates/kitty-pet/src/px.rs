//! Eine kleine Leinwand aus Bildpunkten (ARGB, 0 = durchsichtig). Tiere bestehen aus runden Formen statt aus
//! fertigen Bildern: so bewegt sich jedes Teil einzeln, und Schatten, Licht und Umriss passen immer dazu.

pub const NIGHT: u32 = 0xff1a1030;
pub const WHITE: u32 = 0xffffffff;

pub fn mix(a: u32, b: u32, t: f32) -> u32 {
    let c = |s: u32| {
        let (x, y) = (((a >> s) & 255) as f32, ((b >> s) & 255) as f32);
        ((x + (y - x) * t + 0.5) as u32) << s
    };
    0xff000000 | c(16) | c(8) | c(0)
}

/// Farbverlauf eines Teils: Grundton, Schatten, Licht, Kante gegen das Dahinter und Umriss.
#[derive(Clone, Copy)]
pub struct Ramp {
    pub base: u32,
    pub shade: u32,
    pub light: u32,
    pub edge: u32,
    pub line: u32,
}

impl Ramp {
    pub fn new(base: u32) -> Self {
        Ramp { base, shade: mix(base, NIGHT, 0.28), light: mix(base, WHITE, 0.24), edge: mix(base, NIGHT, 0.55), line: mix(base, NIGHT, 0.80) }
    }
    /// Für ferne Beine und Flügel.
    pub fn dark(self) -> Self {
        Ramp::new(self.shade)
    }
}

#[derive(Clone, PartialEq)]
pub struct Px {
    pub w: i32,
    pub h: i32,
    pub a: Vec<u32>,
}

impl Px {
    pub fn new(w: i32, h: i32) -> Self {
        Px { w, h, a: vec![0; (w * h) as usize] }
    }
    pub fn clear(&mut self) {
        self.a.fill(0);
    }
    #[inline]
    pub fn get(&self, x: i32, y: i32) -> u32 {
        if x >= 0 && y >= 0 && x < self.w && y < self.h { self.a[(y * self.w + x) as usize] } else { 0 }
    }
    #[inline]
    pub fn dot(&mut self, x: i32, y: i32, c: u32) {
        if x >= 0 && y >= 0 && x < self.w && y < self.h {
            self.a[(y * self.w + x) as usize] = c;
        }
    }
    pub fn rect(&mut self, x: i32, y: i32, w: i32, h: i32, c: u32) {
        for j in y..y + h {
            for i in x..x + w {
                self.dot(i, j, c);
            }
        }
    }
    /// Halb durchsichtig auf schon Gemaltes.
    pub fn blend(&mut self, x: i32, y: i32, c: u32, t: f32) {
        let old = self.get(x, y);
        if old != 0 {
            self.dot(x, y, mix(old, c, t));
        }
    }

    /// Füllt, wo `inside` gilt. Mit `edge` bekommt, was schon da ist, eine dunkle Kante um die neue Form:
    /// sonst verschwämmen Kopf und Körper in derselben Farbe.
    #[inline]
    fn fill(&mut self, b: [f32; 4], edge: Option<u32>, inside: impl Fn(f32, f32) -> bool, color: impl Fn(f32, f32) -> u32) {
        let (l, r) = ((b[0].floor() as i32 - 1).max(0), (b[2].floor() as i32 + 1).min(self.w - 1));
        let (t, u) = ((b[1].floor() as i32 - 1).max(0), (b[3].floor() as i32 + 1).min(self.h - 1));
        for y in t..=u {
            for x in l..=r {
                let i = (y * self.w + x) as usize;
                let (px, py) = (x as f32 + 0.5, y as f32 + 0.5);
                if inside(px, py) {
                    self.a[i] = color(px, py);
                } else if let Some(e) = edge
                    && self.a[i] != 0
                    && (inside(px + 1.0, py) || inside(px - 1.0, py) || inside(px, py + 1.0) || inside(px, py - 1.0))
                {
                    self.a[i] = e;
                }
            }
        }
    }

    pub fn oval(&mut self, cx: f32, cy: f32, rx: f32, ry: f32, c: Ramp, rim: bool) {
        if rx <= 0.0 || ry <= 0.0 {
            return;
        }
        let uv = move |x: f32, y: f32| ((x - cx) / rx, (y - cy) / ry);
        self.fill(
            [cx - rx, cy - ry, cx + rx, cy + ry],
            rim.then_some(c.edge),
            |x, y| {
                let (u, v) = uv(x, y);
                u * u + v * v <= 1.0
            },
            |x, y| {
                let (u, v) = uv(x, y);
                let l = v + 0.25 * u;
                if l > 0.52 { c.shade } else if l < -0.62 { c.light } else { c.base }
            },
        );
    }

    /// Einfarbig, ohne Licht und Kante.
    pub fn disc(&mut self, cx: f32, cy: f32, rx: f32, ry: f32, c: u32) {
        self.oval(cx, cy, rx, ry, Ramp { base: c, shade: c, light: c, edge: c, line: c }, false);
    }

    /// Sich verjüngender Strich mit runden Enden: Beine, Schwänze, Arme. `a`, `b`: x, y, Radius.
    pub fn limb(&mut self, a: (f32, f32, f32), b: (f32, f32, f32), c: Ramp, rim: bool) {
        let (dx, dy) = (b.0 - a.0, b.1 - a.1);
        let len = dx * dx + dy * dy;
        let m = a.2.max(b.2);
        let at = move |x: f32, y: f32| if len == 0.0 { 0.0 } else { (((x - a.0) * dx + (y - a.1) * dy) / len).clamp(0.0, 1.0) };
        self.fill(
            [a.0.min(b.0) - m, a.1.min(b.1) - m, a.0.max(b.0) + m, a.1.max(b.1) + m],
            rim.then_some(c.edge),
            |x, y| {
                let t = at(x, y);
                (x - a.0 - t * dx).hypot(y - a.1 - t * dy) <= a.2 + (b.2 - a.2) * t
            },
            |x, y| {
                let t = at(x, y);
                if m > 1.4 && y - (a.1 + t * dy) > (a.2 + (b.2 - a.2) * t) * 0.45 { c.shade } else { c.base }
            },
        );
    }

    pub fn poly(&mut self, p: &[(f32, f32)], color: u32, edge: Option<u32>) {
        let mut b = [f32::MAX, f32::MAX, f32::MIN, f32::MIN];
        for &(x, y) in p {
            b = [b[0].min(x), b[1].min(y), b[2].max(x), b[3].max(y)];
        }
        self.fill(
            b,
            edge,
            |x, y| {
                let mut odd = false;
                let mut j = p.len() - 1;
                for i in 0..p.len() {
                    let ((xi, yi), (xj, yj)) = (p[i], p[j]);
                    if (yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi {
                        odd = !odd;
                    }
                    j = i;
                }
                odd
            },
            |_, _| color,
        );
    }

    /// Malt nur auf schon Gemaltes, etwa Bauch und Flecken.
    pub fn patch(&mut self, cx: f32, cy: f32, rx: f32, ry: f32, c: Ramp) {
        for y in (cy - ry).floor() as i32..=(cy + ry).floor() as i32 {
            for x in (cx - rx).floor() as i32..=(cx + rx).floor() as i32 {
                let (u, v) = ((x as f32 + 0.5 - cx) / rx, (y as f32 + 0.5 - cy) / ry);
                if u * u + v * v <= 1.0 && self.get(x, y) != 0 {
                    self.dot(x, y, if v > 0.6 { c.shade } else { c.base });
                }
            }
        }
    }

    /// Umriss um alles Gemalte. Neue Punkte zählen dabei nicht selbst als gemalt.
    pub fn outline(&mut self, c: u32) {
        let (w, h) = (self.w as usize, self.h as usize);
        let mut above = vec![false; w];
        for y in 0..h {
            let mut left = false;
            for x in 0..w {
                let i = y * w + x;
                let here = self.a[i] != 0;
                let near = left || above[x] || (x + 1 < w && self.a[i + 1] != 0) || (y + 1 < h && self.a[i + w] != 0);
                if !here && near {
                    self.a[i] = c;
                }
                left = here;
                above[x] = here;
            }
        }
    }

    /// Legt `o` darüber, auf Wunsch kopfüber; `fade` lässt den Hintergrund durchscheinen.
    pub fn stamp(&mut self, o: &Px, x: i32, y: i32, upside: bool, fade: f32) {
        for j in 0..o.h {
            for i in 0..o.w {
                let c = o.a[((if upside { o.h - 1 - j } else { j }) * o.w + i) as usize];
                if c != 0 {
                    let old = self.get(x + i, y + j);
                    self.dot(x + i, y + j, if fade > 0.0 && old != 0 { mix(c, old, fade) } else { c });
                }
            }
        }
    }

    /// Kleines Bild aus Buchstaben, eine Zeile je Eintrag; `.` ist leer.
    pub fn art(&mut self, x: i32, y: i32, rows: &[&str], color: impl Fn(u8) -> u32) {
        for (j, r) in rows.iter().enumerate() {
            for (i, ch) in r.bytes().enumerate() {
                if ch != b'.' {
                    self.dot(x + i as i32, y + j as i32, color(ch));
                }
            }
        }
    }
}
