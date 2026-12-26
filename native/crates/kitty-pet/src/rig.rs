//! Das Skelett: zeichnet ein Tier in einer Haltung. Alle Maße in Bildpunkten, der Boden liegt bei `GROUND`.

use crate::px::{NIGHT, Px, Ramp, WHITE, mix};
use crate::species::{Kind, Species};
use std::f32::consts::PI;

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Eyes {
    Open,
    Blink,
    Happy,
    Wide,
    Sleep,
    Sly,
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Mouth {
    Smile,
    Open,
    Chew,
    Oh,
    None,
}

/// Haltung in einem Augenblick. Stufenlos, damit Bewegungen ineinander übergehen.
#[derive(Clone, Copy, PartialEq, Debug)]
pub struct Pose {
    /// Blickrichtung, 1 oder -1.
    pub dir: f32,
    pub lift: f32,
    /// Über 1 breit gedrückt, unter 1 gestreckt.
    pub squash: f32,
    pub sit: f32,
    pub lie: f32,
    pub head: (f32, f32),
    pub look: (f32, f32),
    pub eyes: Eyes,
    pub mouth: Mouth,
    /// Schritt als Winkel, und wie weit die Beine ausholen.
    pub step: f32,
    pub stride: f32,
    /// Schwanz: Ausschlag, und wie hoch er steht.
    pub tail: f32,
    pub tail_up: f32,
    /// 1 aufgestellt, 0 angelegt.
    pub ears: f32,
    /// Flügel oder Arme, -1 unten bis 1 oben.
    pub wing: f32,
    /// Flügel angelegt und eingewickelt (Fledermaus am Ast).
    pub wrap: f32,
    /// Eine Pfote heben.
    pub paw: f32,
    pub blush: bool,
    /// Zusammengerollt (Igel).
    pub ball: bool,
}

impl Default for Pose {
    fn default() -> Self {
        Pose {
            dir: 1.0, lift: 0.0, squash: 1.0, sit: 0.0, lie: 0.0, head: (0.0, 0.0), look: (0.0, 0.0), eyes: Eyes::Open, mouth: Mouth::Smile,
            step: 0.0, stride: 0.0, tail: 0.0, tail_up: 0.3, ears: 1.0, wing: 0.0, wrap: 0.0, paw: 0.0, blush: false, ball: false,
        }
    }
}

pub const W: i32 = 64;
pub const H: i32 = 48;
pub const GROUND: f32 = 44.0;
const CX: f32 = W as f32 / 2.0;
const EYE: u32 = 0xff1d1230;
const PINK: u32 = 0xffff6fa5;
const TONGUE: u32 = 0xffe8547c;
const SIDES: [f32; 2] = [-1.0, 1.0];

fn lerp(a: f32, b: f32, t: f32) -> f32 {
    a + (b - a) * t
}
fn r(v: f32) -> i32 {
    v.round() as i32
}

pub fn draw(c: &mut Px, s: &Species, p: &Pose, colors: [u32; 3]) {
    c.clear();
    let mut d = Drawer { c, s, p, fur: Ramp::new(colors[0]), two: Ramp::new(colors[1]), three: Ramp::new(colors[2]), d: p.dir, g: GROUND - p.lift };
    match s.kind {
        Kind::Bat => d.bat(),
        Kind::Frog => d.frog(),
        Kind::Ghost => d.ghost(),
        Kind::Penguin => d.penguin(),
        Kind::Owl => d.owl(),
        _ => d.beast(),
    }
    let line = d.fur.line;
    c.outline(line);
}

struct Drawer<'a> {
    c: &'a mut Px,
    s: &'a Species,
    p: &'a Pose,
    fur: Ramp,
    two: Ramp,
    three: Ramp,
    d: f32,
    g: f32,
}

impl Drawer<'_> {
    fn x(&self, v: f32) -> f32 {
        CX + self.d * v
    }

    /// Augen, Backen, Nase und Maul um die Kopfmitte. `gap`: Abstand der Augen von der Mitte.
    fn face(&mut self, hx: f32, hy: f32, gap: i32, nose: Option<u32>, muzzle: bool, big: bool) {
        let p = self.p;
        let (fx, fy) = (r(hx + self.d * 1.2 + p.look.0 * 1.4), r(hy + 0.5 + p.look.1 * 1.1));
        let c = &mut *self.c;
        for side in [-1, 1] {
            let ex = fx + side * gap - (side < 0) as i32;
            let h = if big { 4 } else { 3 };
            match p.eyes {
                Eyes::Open | Eyes::Wide => {
                    let h = h + (p.eyes == Eyes::Wide) as i32;
                    c.rect(ex, fy - h + 1, 2, h, EYE);
                    c.dot(ex + (p.look.0 > 0.3) as i32, fy - h + 1, WHITE);
                    if big {
                        c.dot(ex + 1, fy - 1, mix(EYE, WHITE, 0.45));
                    }
                }
                Eyes::Blink => c.rect(ex, fy - 1, 2, 1, EYE),
                Eyes::Sleep => {
                    c.dot(ex - 1, fy - 1, EYE);
                    c.rect(ex, fy, 2, 1, EYE);
                    c.dot(ex + 2, fy - 1, EYE);
                }
                Eyes::Happy => {
                    c.dot(ex - 1, fy, EYE);
                    c.rect(ex, fy - 1, 2, 1, EYE);
                    c.dot(ex + 2, fy, EYE);
                }
                Eyes::Sly => {
                    c.rect(ex, fy - 1, 2, 2, EYE);
                    c.rect(ex - 1, fy - 2, 3, 1, self.fur.edge);
                }
            }
            if p.blush || p.eyes == Eyes::Happy {
                let bx = fx + side * (gap + 2) - (side < 0) as i32;
                c.blend(bx, fy + 2, PINK, 0.65);
                c.blend(bx + 1, fy + 2, PINK, 0.65);
            }
        }
        if let Some(n) = nose {
            c.rect(fx - 1, fy + 1, 2, 1, n);
        }
        if muzzle {
            match p.mouth {
                Mouth::Smile => {
                    c.dot(fx - 2, fy + 2, EYE);
                    c.rect(fx - 1, fy + 3, 2, 1, EYE);
                    c.dot(fx + 1, fy + 2, EYE);
                }
                Mouth::Open => {
                    c.rect(fx - 2, fy + 2, 4, 1, EYE);
                    c.rect(fx - 1, fy + 3, 2, 2, TONGUE);
                }
                Mouth::Oh => c.rect(fx - 1, fy + 3, 2, 2, EYE),
                Mouth::Chew => c.rect(fx - 1, fy + 3, 2, 1, EYE),
                Mouth::None => {}
            }
        }
    }

    /// Schwanz aus vier Gliedern; das Ende schwingt am weitesten.
    fn tail(&mut self, at: (f32, f32), len: f32, rad: (f32, f32), ramp: Ramp, tip: Option<Ramp>, up: f32) {
        const N: i32 = 4;
        let (mut x, mut y) = at;
        let mut ang = up * 1.2;
        for i in 0..N {
            let t = i as f32 / N as f32;
            ang += self.p.tail * (0.10 + 0.5 * t) + up * 0.35;
            let (nx, ny) = (x - self.d * ang.cos() * len / N as f32, y - ang.sin() * len / N as f32);
            let part = if i == N - 1 { tip.unwrap_or(ramp) } else { ramp };
            self.c.limb((x, y, lerp(rad.0, rad.1, t)), (nx, ny, lerp(rad.0, rad.1, t + 1.0 / N as f32)), part, i == 0);
            (x, y) = (nx, ny);
        }
    }

    fn leg(&mut self, px: f32, top: f32, phase: f32, rad: f32, ramp: Ramp, foot: Option<Ramp>) {
        let sw = (self.p.step + phase).sin() * self.p.stride;
        let up = (self.p.step + phase).cos().max(0.0) * self.p.stride * 0.6;
        let y = self.g - rad - up;
        let (a, b) = (self.x(px), self.x(px + sw));
        self.c.limb((a, top, rad), (b, y, rad), ramp, true);
        if let Some(f) = foot {
            self.c.limb((b, y, rad), (b + self.d * 0.8, y, rad), f, false);
        }
    }

    /// Ohr als Dreieck; angelegt kippt es nach außen.
    fn ear(&mut self, hx: f32, y: f32, side: f32, at: f32, half: f32, len: f32, inner: Option<Ramp>) {
        let bx = hx + side * at;
        let e = self.p.ears.clamp(0.0, 1.2);
        let tip = (bx + side * (1.0 + (1.0 - e) * 4.0), y - len * (0.45 + 0.55 * e));
        self.c.poly(&[(bx - half, y + 1.5), (bx + half, y + 1.5), tip], self.fur.base, Some(self.fur.edge));
        if let Some(i) = inner {
            self.c.poly(&[(bx - half * 0.45, y + 0.5), (bx + half * 0.5, y + 0.5), (tip.0 - side * 0.3, tip.1 + len * 0.36)], i.base, None);
        }
    }

    /// Stachelkleid: Kranz aus Zacken, darauf helle Spitzen. Winkel in Grad, gegen den Uhrzeigersinn ab rechts.
    fn spikes(&mut self, cx: f32, cy: f32, rx: f32, ry: f32, from: f32, span: f32) {
        let q = self.three;
        let n = (span / 17.0) as i32;
        for i in 0..=n {
            let a = (from + span * i as f32 / n as f32).to_radians();
            let (ux, uy) = (a.cos(), -a.sin());
            let len = if i % 2 == 0 { 1.30 } else { 1.18 };
            let (bx, by) = (cx + ux * rx * 0.7, cy + uy * ry * 0.7);
            self.c.poly(&[(bx - uy * 2.0, by + ux * 2.0), (bx + uy * 2.0, by - ux * 2.0), (cx + ux * rx * len, cy + uy * ry * len)], if i % 2 == 0 { q.base } else { q.shade }, None);
        }
        self.c.oval(cx, cy, rx, ry, q, false);
        for j in 0..5 {
            for i in 0..7 {
                let (u, v) = (-0.86 + i as f32 * 0.28 + (j % 2) as f32 * 0.14, -0.72 + j as f32 * 0.36);
                if u * u + v * v < 0.8 {
                    let (x, y) = (r(cx + u * rx), r(cy + v * ry));
                    self.c.dot(x, y, self.two.shade);
                    self.c.dot(x, y + 1, q.edge);
                }
            }
        }
    }

    fn small_wing(&mut self, x: f32, y: f32) {
        let (d, up) = (self.d, self.p.wing * 6.0);
        let far = self.fur.dark();
        let (elbow, tip) = ((x - d * 3.0, y - 9.0 - up), (x - d * 13.0, y - 7.0 - up));
        self.c.poly(&[(x, y), elbow, tip, (x - d * 10.0, y - 2.0 - up * 0.4), (x - d * 6.0, y + 2.0)], self.three.shade, None);
        self.c.limb((x, y, 1.2), (elbow.0, elbow.1, 0.9), far, false);
        self.c.limb((elbow.0, elbow.1, 0.9), (tip.0, tip.1, 0.7), far, false);
    }

    /// Vierbeiner: Katze, Hund, Fuchs, Hase, Igel, Axolotl, Drache.
    fn beast(&mut self) {
        let (p, g, k) = (*self.p, self.g, self.s.kind);
        let (fur, two, three) = (self.fur, self.two, self.three);
        if k == Kind::Hedgehog && p.ball {
            return self.spikes(CX, g - 8.0, 9.4, 8.0, 0.0, 360.0);
        }
        let far = fur.dark();
        let low = matches!(k, Kind::Hedgehog | Kind::Axolotl);
        let q = p.squash;
        let legs = if low { 3.0 } else if matches!(k, Kind::Dog | Kind::Fox) { 5.5 } else { 4.5 };
        let (rx0, ry0) = if k == Kind::Bunny { (7.6, 6.4) } else if low { (9.6, 5.4) } else { (8.8, 5.6) };
        let bx = lerp(lerp(-3.0, -2.5, p.sit), -3.0, p.lie);
        let rx = lerp(lerp(rx0, 7.2, p.sit), rx0 + 1.4, p.lie) * q;
        let ry = lerp(lerp(ry0, 7.6, p.sit), ry0 - 0.8, p.lie) / q;
        let by = g - lerp(lerp(legs + ry0 - 1.5, 7.4, p.sit), ry, p.lie) + (q - 1.0) * 3.0;
        let hx = lerp(lerp(6.2, 3.0, p.sit), 7.4, p.lie) + p.head.0;
        let head_r = if k == Kind::Bunny { 7.0 } else { 8.0 };
        let hy = lerp(lerp(by - if low { 5.0 } else { 8.0 }, by - 11.0, p.sit), g - 7.6, p.lie) + p.head.1 + (q - 1.0) * 5.0;

        // hinten: ferne Beine, Schwanz, Flügel
        if p.lie < 0.6 {
            if p.sit < 0.6 {
                self.leg(bx - 5.0, by, PI, 1.9, far, None);
            }
            self.leg(bx + 7.2 - p.sit, by, 0.0, 1.8, far, None);
        }
        let (tx, ty) = (self.x(bx - rx + 1.5), by + if p.sit > 0.5 { 4.0 } else { 0.0 });
        let curled = p.lie > 0.6;
        match k {
            Kind::Cat if !curled => self.tail((tx, ty), 15.0, (1.8, 1.4), fur, None, p.tail_up),
            Kind::Dog => self.tail((tx, ty - 1.0), 9.0, (1.8, 1.3), fur, Some(two), 0.6),
            Kind::Fox if !curled => self.tail((tx, ty), 15.0, (2.0, 3.8), fur, Some(two), p.tail_up * 0.7),
            Kind::Bunny => self.c.oval(tx - self.d * 0.6, ty + 0.5 - p.tail * 0.6, 2.8, 2.8, two, true),
            Kind::Axolotl => self.tail((tx, ty), 12.0, (3.6, 1.0), fur, None, 0.05 + p.tail_up * 0.3),
            Kind::Dragon => self.tail((tx, ty + 1.0), 15.0, (3.0, 1.0), fur, Some(three), p.tail_up * if curled { 0.0 } else { 1.0 }),
            _ => {}
        }
        if k == Kind::Dragon {
            self.small_wing(self.x(bx - 1.0), by - 3.0);
        }
        // Körper
        let at = |v: f32| CX + p.dir * v;
        self.c.oval(at(bx), by, rx, ry, fur, true);
        match k {
            Kind::Cat => {
                for i in 0..3 {
                    self.c.rect(r(at(bx - 4.5 + i as f32 * 3.4)), r(by - ry) + 1, 1, 3, fur.edge);
                }
                self.c.patch(at(bx + 5.5), by + 2.5, 4.4, 4.0, two);
            }
            Kind::Dog => {
                self.c.patch(at(bx - 2.0), by - 3.0, 4.0, 3.2, three);
                self.c.patch(at(bx + 5.0), by + 3.0, 4.6, 3.8, two);
            }
            Kind::Fox | Kind::Bunny | Kind::Axolotl => self.c.patch(at(bx + 5.0), by + 2.8, 4.6, 4.0, two),
            Kind::Dragon => {
                self.c.patch(at(bx + 5.0), by + 2.0, 4.0, 5.0, two);
                for i in 0..3 {
                    let (sx, sy) = (at(bx - 5.0 + i as f32 * 3.6), by - ry + 0.8 - if i == 1 { 0.6 } else { 0.0 });
                    self.c.poly(&[(sx - 1.8, sy + 1.7), (sx + 1.8, sy + 1.7), (sx - self.d * 0.8, sy - 2.4)], three.base, None);
                }
            }
            Kind::Hedgehog => self.spikes(at(bx - 2.0), by - 1.6, rx - 0.6, ry + 0.6, if self.d > 0.0 { 40.0 } else { -20.0 }, 160.0),
            _ => {}
        }
        // nahe Beine
        let foot = match k {
            Kind::Fox | Kind::Dragon => Some(three),
            Kind::Cat | Kind::Dog => Some(two),
            _ => None,
        };
        let paw = foot.unwrap_or(fur);
        if curled {
            match k {
                Kind::Cat => self.c.limb((tx, g - 3.0, 1.7), (at(4.0), g - 1.6, 1.5), fur, true),
                Kind::Fox => {
                    self.c.limb((tx, g - 3.4, 2.8), (at(3.0), g - 2.6, 2.6), fur, true);
                    self.c.oval(at(4.6), g - 2.6, 2.8, 2.4, two, false);
                }
                _ => self.c.limb((at(bx + 6.0), g - 1.7, 1.7), (at(bx + 11.5), g - 1.7, 1.7), paw, true),
            }
        } else {
            if p.sit > 0.6 {
                self.c.oval(at(bx - 2.6), g - 4.0, 4.4, 4.0, fur, true);
                self.c.limb((at(bx - 1.0), g - 1.7, 1.7), (at(bx + 2.2), g - 1.7, 1.7), paw, true);
            } else if k == Kind::Bunny {
                self.c.oval(at(bx - 3.6), by + 1.6, 4.0, 3.6, fur, true);
                self.leg(bx - 3.0, by + 3.0, 0.0, 2.0, fur, None);
            } else {
                self.leg(bx - 5.6, by + 1.0, 0.0, 2.0, fur, foot);
            }
            if p.paw > 0.05 {
                self.c.limb((at(bx + 5.0), by + 1.0, 1.9), (at(lerp(bx + 6.0, hx + 7.0, p.paw)), lerp(g - 2.0, hy + 3.0, p.paw), 1.8), paw, true);
            } else {
                self.leg(bx + 5.2, by + 1.0, PI, 1.9, fur, foot);
            }
        }
        self.head(at(hx), hy, head_r);
    }

    fn head(&mut self, hx: f32, hy: f32, rad: f32) {
        let (p, k, d) = (*self.p, self.s.kind, self.d);
        let (fur, two, three) = (self.fur, self.two, self.three);
        let top = hy - rad * 0.62;
        for s in SIDES {
            match k {
                Kind::Cat => self.ear(hx, top, s, 4.6, 2.9, 6.4, Some(three)),
                Kind::Fox => self.ear(hx, top, s, 4.8, 3.1, 8.2, Some(three)),
                Kind::Dragon => self.c.limb((hx + s * 3.8, top + 1.0, 1.5), (hx + s * (5.4 + 1.0 - p.ears), top - 4.6, 0.7), two, true),
                Kind::Axolotl => {
                    for i in 0..3 {
                        let a = 0.65 - i as f32 * 0.55 + p.tail * 0.12 * (i + 1) as f32;
                        let y = hy - 1.0 + i as f32 * 1.6;
                        self.c.limb((hx + s * 6.0, y, 1.4), (hx + s * (6.0 + 6.5 * a.cos()), y - 6.5 * a.sin(), 0.9), three, false);
                    }
                }
                Kind::Bunny => {
                    let fold = 1.0 - p.ears.clamp(0.0, 1.0);
                    let ex = hx + s * 2.8;
                    let (tx, ty) = (ex + s * (0.8 + fold * 6.0) - d * p.stride * 0.8, top - 9.0 + fold * 8.0);
                    self.c.limb((ex, top + 1.0, 2.1), (tx, ty, 2.1), fur, true);
                    self.c.limb((ex, top, 0.8), (tx, ty + 0.6, 0.8), three, false);
                }
                _ => {}
            }
        }
        if k == Kind::Hedgehog {
            self.spikes(hx - d * 1.6, hy - 1.6, rad - 0.2, rad - 1.6, if d > 0.0 { 40.0 } else { -20.0 }, 160.0);
        }
        let q = 1.0 + (p.squash - 1.0) * 0.6;
        self.c.oval(hx, hy + if k == Kind::Hedgehog { 1.0 } else { 0.0 }, rad * q + if k == Kind::Axolotl { 1.0 } else { 0.0 }, (rad - 1.0) / q - if k == Kind::Hedgehog { 1.0 } else { 0.0 }, fur, true);
        let (mx, my) = (hx + d * 1.2 + p.look.0 * 1.2, hy + p.look.1);
        match k {
            Kind::Cat => {
                self.c.patch(mx, my + 4.0, 3.9, 2.8, two);
                for i in -1..=1i32 {
                    self.c.rect(r(hx) + i * 2, r(hy - rad + 1.4) + i.abs(), 1, 2, fur.edge);
                }
                self.face(hx, hy, 4, Some(three.base), true, false);
            }
            Kind::Dog => {
                self.c.patch(mx, my + 3.6, 4.6, 3.2, two);
                self.c.patch(mx + d * 3.6, my - 1.0, 2.6, 3.0, three);
                for s in SIDES {
                    self.c.limb((hx + s * 6.0, hy - 4.4, 1.8), (hx + s * (8.6 + p.tail * 0.3), hy + 2.6 - p.ears * 1.5, 2.3), three, true);
                }
                self.face(hx, hy, 4, Some(EYE), true, false);
            }
            Kind::Fox => {
                for s in SIDES {
                    self.c.patch(mx + s * 5.6, my + 4.0, 4.6, 3.8, two);
                }
                self.c.patch(mx, my + 5.0, 3.0, 2.4, two);
                self.face(hx, hy, 4, Some(EYE), true, false);
            }
            Kind::Bunny => {
                self.c.patch(mx, my + 3.6, 3.4, 2.4, two);
                self.face(hx, hy, 3, Some(three.base), true, false);
            }
            Kind::Hedgehog => {
                self.c.patch(mx, my + 3.4, 4.0, 2.6, two);
                self.face(hx, hy + 1.0, 3, Some(EYE), true, false);
            }
            Kind::Axolotl => self.face(hx, hy, 5, None, true, false),
            Kind::Dragon => {
                self.c.patch(mx, my + 3.8, 4.4, 2.8, two);
                self.face(hx, hy, 4, None, true, false);
                let (n, y) = (r(mx), r(my + 2.0));
                self.c.dot(n - 2, y, two.edge);
                self.c.dot(n + 1, y, two.edge);
            }
            _ => {}
        }
    }

    fn bat(&mut self) {
        let (p, d, g) = (*self.p, self.d, self.g);
        let (fur, two, three) = (self.fur, self.two, self.three);
        let q = p.squash;
        let by = g - 9.5 + (q - 1.0) * 3.0;
        let fold = p.sit.max(p.lie).max(p.wrap);
        let skin = mix(fur.base, NIGHT, 0.36);
        let wrapped = p.wrap > 0.7;
        if !wrapped {
            for k in SIDES {
                // Handgelenk und Spitze wandern beim Schlag, die Haut spannt sich dazwischen
                let (u, w) = (p.wing, (CX + k * 6.0, by - 2.0));
                let j = (CX + k * lerp(13.0, 9.5, fold), w.1 - lerp(4.0 + u * 5.0, 2.0, fold));
                let t = (CX + k * lerp(22.0 - u.abs() * 2.0, 11.5, fold), w.1 - lerp(u * 9.0, -7.0, fold));
                let m1 = (CX + k * lerp(17.5, 10.0, fold), t.1 * 0.7 + (w.1 + 5.0) * 0.3 + 1.5);
                let m2 = (CX + k * lerp(14.5, 9.0, fold), t.1 * 0.45 + (w.1 + 7.0) * 0.55 + 1.5);
                let m3 = (CX + k * lerp(11.0, 8.0, fold), t.1 * 0.25 + (w.1 + 7.0) * 0.75 - 0.5);
                self.c.poly(&[(w.0, w.1 - 1.0), j, t, m1, m2, m3, (w.0, w.1 + 6.0)], skin, None);
                self.c.limb((w.0, w.1 - 1.0, 1.2), (j.0, j.1, 1.0), fur, false);
                self.c.limb((j.0, j.1, 1.0), (t.0, t.1, 0.8), fur, false);
                self.c.limb((j.0, j.1, 0.6), (m2.0, m2.1 - 1.0, 0.5), fur.dark(), false);
            }
        }
        for k in SIDES {
            self.c.limb((CX + k * 2.6, by + 6.0, 1.1), (CX + k * 2.8, g - 1.0, 1.0), three, false);
            self.ear(CX, by - 5.0, k, 4.8, 3.2, 7.4, Some(three));
        }
        self.c.oval(CX, by, 8.4 * q, 8.0 / q, fur, true);
        self.c.patch(CX, by + 5.4, 5.0 * q, 3.4, two);
        let (hx, hy) = (CX + p.head.0 * 0.5, by + p.head.1 - 0.5);
        self.face(hx, hy, 4, Some(three.base), true, true);
        if matches!(p.mouth, Mouth::Smile | Mouth::Open) {
            let (fx, fy) = (r(hx + d * 1.2 + p.look.0 * 1.4), r(hy + 0.5 + p.look.1 * 1.1));
            self.c.dot(fx - 2, fy + 3, WHITE);
            self.c.dot(fx + 1, fy + 3, WHITE);
        }
        if wrapped {
            for k in SIDES {
                self.c.poly(&[(CX + k * 8.6, by - 1.0), (CX + k * 9.4, by + 4.0), (CX + k * 5.0, by + 9.0), (CX + k * 0.2, by + 7.0), (CX + k * 0.2, by + 3.4)], skin, Some(fur.edge));
                self.c.limb((CX + k * 8.6, by - 1.0, 0.8), (CX + k * 0.8, by + 3.4, 0.8), fur, false);
            }
        }
        if p.paw > 0.05 {
            self.c.limb((CX + d * 7.0, by + 2.0, 1.4), (CX + d * (8.0 + 2.0 * p.paw), by - 5.0 * p.paw, 1.3), fur, true);
        }
    }

    /// Großer runder Kopf auf kleinem Körper, Knopfaugen weit außen: so wirkt er jung statt grimmig.
    fn frog(&mut self) {
        let (p, d, g) = (*self.p, self.d, self.g);
        let (fur, two, three) = (self.fur, self.two, self.three);
        let (q, air) = (p.squash, p.lift > 1.5);
        let by = g - 5.2 / q;
        let hx = CX + p.head.0 * 0.5;
        let hy = by - lerp(7.6, 3.6, p.lie) / q + p.head.1 * 0.7;
        for k in SIDES {
            if air {
                let knee = (CX + k * 7.0 - d * 2.0, by + 5.0);
                self.c.limb((CX + k * 5.5, by + 2.0, 2.4), (knee.0, knee.1, 1.8), fur, true);
                self.c.limb((knee.0, knee.1, 1.4), (knee.0 - d * 3.0, knee.1 + 3.0, 1.3), fur, false);
            } else {
                self.c.oval(CX + k * 7.2 * q, g - 3.4, 3.6, 3.4, fur.dark(), true);
                self.c.limb((CX + k * 7.4, g - 1.2, 1.2), (CX + k * 10.0, g - 1.2, 1.2), fur, true);
            }
        }
        self.c.oval(CX, by, 7.4 * q, 5.4 / q, fur, true);
        self.c.patch(CX, by + 1.2, 5.0 * q, 4.4 / q, two);
        for k in SIDES {
            let up = if k == d { p.paw } else { 0.0 };
            self.c.limb((CX + k * 4.6, by + 0.5, 1.4), (CX + k * (4.2 + up * 7.0), g - 1.3 - up * 9.0, 1.4), fur, true);
        }
        let ey = hy - 5.6 / q;
        for k in SIDES {
            self.c.oval(hx + k * 6.0, ey, 4.4, 4.2, fur, true);
        }
        self.c.oval(hx, hy, 11.0 * q, 7.0 / q, fur, true);
        for k in SIDES {
            // die Kante zwischen Auge und Kopf wieder schließen
            self.c.disc(hx + k * 6.0, ey + 1.6, 3.8, 3.0, fur.base);
        }
        let puff = if p.mouth == Mouth::Oh { 1.3 } else { 1.0 };
        self.c.patch(hx, hy + 5.0, 7.0 * q, 2.6 * puff, two);
        for k in SIDES {
            let (cx, cy) = (hx + k * 6.0, ey + 0.4);
            let (ex, y) = (r(cx + p.look.0) - 2, r(cy + p.look.1 * 0.8) - 2);
            match p.eyes {
                Eyes::Open | Eyes::Wide | Eyes::Sly => {
                    self.c.disc(cx, cy, 3.5, 3.4, WHITE);
                    self.c.disc(ex as f32 + 2.0, y as f32 + 2.0, 2.3, 2.6, EYE);
                    self.c.rect(ex + 1, y, 1, 2, WHITE);
                    self.c.dot(ex + 3, y + 3, mix(EYE, WHITE, 0.55));
                    if p.eyes == Eyes::Sly {
                        self.c.rect(ex - 1, y - 2, 6, 2, fur.base);
                        self.c.rect(ex - 1, y, 6, 1, fur.edge);
                    }
                }
                Eyes::Blink => self.c.rect(ex, y + 2, 4, 1, fur.line),
                Eyes::Sleep | Eyes::Happy => {
                    let up = (p.eyes == Eyes::Happy) as i32;
                    self.c.dot(ex - 1, y + 1 + up, fur.line);
                    self.c.rect(ex, y + 2 - up, 4, 1, fur.line);
                    self.c.dot(ex + 4, y + 1 + up, fur.line);
                }
            }
            for i in 0..3 {
                self.c.blend(r(hx + k * 8.0) - 1 + i, r(hy + 1.0), three.base, 0.85);
                self.c.blend(r(hx + k * 8.0) - 1 + i, r(hy + 2.0), three.base, 0.5);
            }
        }
        let (mx, my) = (r(hx + p.look.0), r(hy + 1.0));
        self.c.dot(mx - 2, my - 2, fur.edge);
        self.c.dot(mx + 1, my - 2, fur.edge);
        match p.mouth {
            Mouth::Open => {
                self.c.rect(mx - 3, my, 6, 1, EYE);
                self.c.rect(mx - 2, my + 1, 4, 2, TONGUE);
                self.c.rect(mx - 1, my + 3, 2, 1, TONGUE);
            }
            Mouth::Chew => self.c.rect(mx - 2, my + 1, 4, 1, EYE),
            Mouth::Oh => self.c.rect(mx - 1, my, 2, 2, EYE),
            _ => {
                self.c.dot(mx - 3, my, EYE);
                self.c.rect(mx - 2, my + 1, 4, 1, EYE);
                self.c.dot(mx + 2, my, EYE);
            }
        }
    }

    /// Nach dem Vorbild von Tux: schwarz, dicker weißer Bauch, breite gelbe Füße und Schnabel, Augen dicht beisammen.
    fn penguin(&mut self) {
        let (p, d, g) = (*self.p, self.d, self.g);
        let (fur, two, three) = (self.fur, self.two, self.three);
        let q = p.squash;
        let sway = p.step.sin() * p.stride * 0.6;
        let ry = lerp(8.8, 7.4, p.lie) / q;
        let by = g - 0.8 - ry;
        let cx = CX + sway * 0.4;
        let (hx, hy) = (CX + sway + p.head.0 * 0.7, by - lerp(11.4, 9.6, p.lie) / q + p.head.1);
        self.c.poly(&[(cx - d * 6.0, by + 3.0), (cx - d * (11.5 + p.tail), by + 8.0), (cx - d * 4.0, by + 8.4)], fur.shade, None);
        self.c.oval(cx, by, 9.4 * q, ry, fur, false);
        self.c.oval(hx, hy, 6.8, 6.8, fur, false);
        self.c.limb((cx, by - 4.0, 7.0), (hx, hy + 1.0, 6.2), Ramp { shade: fur.base, ..fur }, false);
        // Glanz auf dem Kopf
        self.c.rect(r(hx - d * 3.0) - 1, r(hy - 5.0), 3, 1, fur.light);
        self.c.patch(cx + d * 0.6, by + 1.0, 7.2 * q, ry - 1.4, two);
        self.c.patch(cx + d * 0.6, by - 4.0, 5.0 * q, 3.6, Ramp { shade: two.base, ..two });
        for k in SIDES {
            let open = if k == d { p.wing.max(p.paw * 1.3) } else { p.wing }.max(0.0);
            self.c.limb((cx + k * 7.6 * q, by - 3.6, 2.0), (cx + k * (10.2 + open * 4.0), by + 4.4 - open * 9.5, 1.5), fur, true);
        }
        for k in SIDES {
            let up = (p.step.sin() * k).max(0.0) * p.stride * 0.8;
            let fx = CX + k * 5.0 + d * 0.6;
            self.c.oval(fx, g - 1.6 - up, 4.2, 2.1, three, true);
            for i in [-1, 1] {
                self.c.dot(r(fx) + i * 2 - (i > 0) as i32, r(g - 1.0 - up), three.shade);
            }
        }
        let (fx, fy) = (r(hx + d * 1.2 + p.look.0 * 0.8), r(hy - 0.6 + p.look.1 * 0.6));
        for k in [-1, 1] {
            let left = if k < 0 { fx - 4 } else { fx };
            match p.eyes {
                Eyes::Open | Eyes::Wide | Eyes::Sly => {
                    self.c.rect(left, fy - 2, 4, 4, WHITE);
                    self.c.rect(left + 1, fy - 3, 2, 1, WHITE);
                    // mit Lücke, sonst verschmelzen die Pupillen
                    let px = left + 1 + if p.look.0 * k as f32 > 0.3 { k } else { 0 };
                    self.c.rect(px, fy - 1, 2, 3, EYE);
                    self.c.dot(px, fy - 1, WHITE);
                    if p.eyes == Eyes::Sly {
                        self.c.rect(left, fy - 3, 4, 2, fur.base);
                    }
                }
                Eyes::Blink => self.c.rect(left, fy, 3, 1, two.base),
                Eyes::Sleep | Eyes::Happy => {
                    let up = (p.eyes == Eyes::Happy) as i32;
                    let l = left + (k > 0) as i32;
                    self.c.dot(l - 1, fy + up, two.base);
                    self.c.rect(l, fy + 1 - up, 2, 1, two.base);
                    self.c.dot(l + 2, fy + up, two.base);
                }
            }
            if p.blush || p.eyes == Eyes::Happy {
                self.c.blend(fx - (k < 0) as i32 + k * 5, fy + 3, PINK, 0.7);
            }
        }
        let y = fy + 2;
        if matches!(p.mouth, Mouth::Open | Mouth::Oh) {
            self.c.rect(fx - 2, y + 2, 4, 2, TONGUE);
            self.c.rect(fx - 2, y + 4, 4, 1, three.shade);
        }
        self.c.rect(fx - 2, y, 4, 1, three.light);
        self.c.rect(fx - 3, y + 1, 6, 1, three.base);
        if !matches!(p.mouth, Mouth::Open | Mouth::Oh) {
            self.c.rect(fx - 2, y + 2, 4, 1, three.shade);
        }
    }

    fn ghost(&mut self) {
        let (p, d, g) = (*self.p, self.d, self.g);
        let fur = self.fur;
        let (q, by) = (p.squash, g - 13.0);
        // wehender Saum, läuft der Bewegung hinterher
        for i in 0..4 {
            let bx = CX + (i as f32 / 3.0 - 0.5) * 13.6 * q;
            let wave = (p.step + i as f32 * 1.7).sin();
            self.c.limb((bx, by + 4.0, 2.9), (bx - d * p.stride * 1.6 + wave * 0.6, by + 10.0 + wave * 1.3, 1.6), fur, false);
        }
        self.c.oval(CX, by, 9.4 * q, 10.0 / q, Ramp { shade: fur.base, ..fur }, false);
        self.c.disc(CX, by + 3.4, 9.2 * q, 4.6, fur.base);
        for k in SIDES {
            let u = if k == d { p.paw.max(p.wing) } else { p.wing };
            self.c.limb((CX + k * 8.0 * q, by + 2.5, 2.0), (CX + k * 11.6 * q, by + 3.5 - u * 5.0, 1.6), fur, true);
        }
        self.face(CX + p.head.0 * 0.4, by + p.head.1 - 0.5, 4, None, true, true);
    }

    fn owl(&mut self) {
        let (p, d, g) = (*self.p, self.d, self.g);
        let (fur, two, three) = (self.fur, self.two, self.three);
        let q = p.squash;
        let by = g - lerp(9.6, 7.4, p.lie) + (q - 1.0) * 3.0;
        let sway = p.step.sin() * p.stride * 0.6;
        let (cx, hx, hy) = (CX + sway * 0.5, CX + sway + p.head.0 * 0.7, by - 8.6 / q + p.head.1 + p.lie * 1.5);
        self.c.poly(&[(CX - d * 5.0, by + 1.0), (CX - d * 11.0, by + 8.5 + p.tail), (CX - d * 4.0, by + 8.0)], fur.shade, None);
        for k in SIDES {
            let up = (p.step.sin() * k).max(0.0) * p.stride * 0.8;
            self.c.limb((CX + k * 3.4 - d * 0.6, g - 1.1 - up, 1.3), (CX + k * 3.4 + d * 1.6, g - 1.1 - up, 1.3), three, false);
        }
        self.c.oval(cx, by, 8.0 * q, 9.0 / q, fur, true);
        self.c.patch(cx + d, by + 1.6, 5.8 * q, 7.0 / q, two);
        for j in 0..3 {
            for i in -1..=1 {
                let (vx, vy) = (r(cx + d + i as f32 * 3.2 + (j % 2) as f32 * 1.6), r(by - 1.0 + j as f32 * 2.8));
                self.c.blend(vx, vy, fur.base, 0.75);
                self.c.blend(vx + 1, vy, fur.base, 0.75);
            }
        }
        for k in SIDES {
            let open = if k == d { p.wing.max(p.paw * 1.3) } else { p.wing }.max(0.0);
            self.c.limb((cx + k * 7.0 * q, by - 3.0, 2.0), (cx + k * (8.6 + open * 5.0), by + 4.6 - open * 9.0, 2.4), fur.dark(), true);
        }
        for k in SIDES {
            self.ear(hx, hy - 4.2, k, 5.0, 2.4, 5.0, None);
        }
        self.c.oval(hx, hy, 8.0, 6.8, fur, true);
        let fx = hx + d * 1.2 + p.look.0 * 1.4;
        for k in SIDES {
            self.c.disc(fx + k * 3.6, hy + 0.2 + p.look.1, 3.9, 3.9, two.base);
        }
        self.face(hx, hy + 0.3, 4, None, false, true);
        let (bx, y) = (r(fx), r(hy + 2.0 + p.look.1));
        self.c.rect(bx - 1, y, 2, 1, three.light);
        self.c.rect(bx - 1, y + 1, 2, 1, three.base);
        if matches!(p.mouth, Mouth::Open | Mouth::Oh) {
            self.c.rect(bx - 1, y + 1, 2, 2, EYE);
            self.c.rect(bx - 1, y + 3, 2, 1, three.shade);
        }
    }
}
