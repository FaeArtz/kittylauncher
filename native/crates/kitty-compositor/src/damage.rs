//! Nur neu zeichnen, was sich geändert hat. Android wechselt pro Fenster zwischen ein paar Puffern: der gerade
//! gesperrte zeigt den Stand von vor ein, zwei Bildern. Darum merkt sich [BufferDamage] je Puffer, was ihm noch fehlt.

use crate::blit::Dst;

/// Rechteck in Zielpixeln, rechts und unten ausschließlich.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Rect {
    pub x0: i32,
    pub y0: i32,
    pub x1: i32,
    pub y1: i32,
}

impl Rect {
    pub fn new(x0: i32, y0: i32, x1: i32, y1: i32) -> Self {
        Rect { x0, y0, x1, y1 }
    }

    pub fn is_empty(&self) -> bool {
        self.x0 >= self.x1 || self.y0 >= self.y1
    }

    pub fn intersect(&self, o: &Rect) -> Rect {
        Rect::new(
            self.x0.max(o.x0),
            self.y0.max(o.y0),
            self.x1.min(o.x1),
            self.y1.min(o.y1),
        )
    }

    fn union(&self, o: &Rect) -> Rect {
        Rect::new(
            self.x0.min(o.x0),
            self.y0.min(o.y0),
            self.x1.max(o.x1),
            self.y1.max(o.y1),
        )
    }

    fn area(&self) -> i64 {
        (self.x1 - self.x0) as i64 * (self.y1 - self.y0) as i64
    }
}

/// Was neu zu zeichnen ist.
#[derive(Clone, Debug, PartialEq, Eq)]
pub enum Region {
    Full,
    Rects(Vec<Rect>),
}

impl Default for Region {
    fn default() -> Self {
        Region::Rects(Vec::new())
    }
}

impl Region {
    /// Mehr einzelne Rechtecke lohnen nicht, dann eins um alle herum.
    const MAX: usize = 8;

    pub fn is_empty(&self) -> bool {
        matches!(self, Region::Rects(r) if r.is_empty())
    }

    pub fn add(&mut self, r: Rect) {
        let Region::Rects(list) = self else { return };
        if r.is_empty() {
            return;
        }
        // Überlappt es ein vorhandenes, beide zusammenlegen, wenn dadurch kaum Fläche dazukommt
        for old in list.iter_mut() {
            let u = old.union(&r);
            if u.area() <= old.area() + r.area() {
                *old = u;
                return;
            }
        }
        list.push(r);
        if list.len() > Self::MAX {
            let all = list.iter().skip(1).fold(list[0], |a, b| a.union(b));
            *list = vec![all];
        }
    }

    pub fn add_all(&mut self, o: &Region) {
        match o {
            Region::Full => *self = Region::Full,
            Region::Rects(list) => list.iter().for_each(|r| self.add(*r)),
        }
    }

    pub fn rects(&self, width: i32, height: i32) -> Vec<Rect> {
        let all = Rect::new(0, 0, width, height);
        match self {
            Region::Full => vec![all],
            Region::Rects(list) => list
                .iter()
                .map(|r| r.intersect(&all))
                .filter(|r| !r.is_empty())
                .collect(),
        }
    }
}

struct Seen {
    addr: usize,
    canary: u64,
    missing: Region,
    used: u64,
}

/// Was jedem Puffer eines Fensters noch fehlt.
#[derive(Default)]
pub struct BufferDamage {
    seen: Vec<Seen>,
    /// Breite, Höhe, Bytes pro Zeile: ändert sich eins, sind alle Puffer neu.
    shape: (i32, i32, usize),
    clock: u64,
}

impl BufferDamage {
    /// Android nimmt meist drei.
    const MAX: usize = 8;

    /// Dieses Bild hat `new` geändert und kommt in den Puffer `dst`: Was ist dort zu zeichnen?
    /// Danach zeichnen und [`Self::drawn`] rufen.
    pub fn repaint(&mut self, dst: &Dst, new: &Region) -> Region {
        let shape = (dst.width, dst.height, dst.stride);
        if shape != self.shape {
            self.seen.clear();
            self.shape = shape;
        }
        self.seen.iter_mut().for_each(|s| s.missing.add_all(new));
        let addr = dst.data.as_ptr() as usize;
        self.clock += 1;
        let used = self.clock;
        match self.seen.iter_mut().find(|s| s.addr == addr) {
            Some(s) => {
                s.used = used;
                let missing = std::mem::take(&mut s.missing);
                // Android darf einen Puffer wegwerfen und einen leeren an dieselbe Adresse legen
                if s.canary == canary(dst) { missing } else { Region::Full }
            }
            None => {
                if self.seen.len() >= Self::MAX {
                    let oldest = (0..self.seen.len()).min_by_key(|&i| self.seen[i].used).unwrap();
                    self.seen.swap_remove(oldest);
                }
                self.seen.push(Seen {
                    addr,
                    canary: 0,
                    missing: Region::default(),
                    used,
                });
                Region::Full
            }
        }
    }

    pub fn drawn(&mut self, dst: &Dst) {
        let addr = dst.data.as_ptr() as usize;
        if let Some(s) = self.seen.iter_mut().find(|s| s.addr == addr) {
            s.canary = canary(dst);
        }
    }
}

/// Prüfsumme über 64 verteilte Pixel. Gezeichnete sind immer deckend, ein frischer Puffer ist es nicht.
fn canary(dst: &Dst) -> u64 {
    const N: usize = 8;
    let (w, h) = (dst.width.max(0) as usize, dst.height.max(0) as usize);
    let mut sum = 0xcbf2_9ce4_8422_2325u64;
    for i in 0..N * N {
        let (x, y) = ((2 * (i % N) + 1) * w / (2 * N), (2 * (i / N) + 1) * h / (2 * N));
        let at = y * dst.stride + x * 4;
        for b in dst.data.get(at..at + 4).unwrap_or_default() {
            sum = (sum ^ *b as u64).wrapping_mul(0x0100_0000_01b3);
        }
    }
    sum
}

#[cfg(test)]
mod tests {
    use super::*;

    fn dst(buf: &mut [u8]) -> Dst<'_> {
        Dst {
            data: buf,
            stride: 80,
            width: 20,
            height: 20,
        }
    }

    fn rects(r: &[Rect]) -> Region {
        Region::Rects(r.to_vec())
    }

    #[test]
    fn jeder_puffer_holt_nach_was_ihm_fehlt() {
        let (mut a, mut b) = (vec![255u8; 1600], vec![255u8; 1600]);
        let mut d = BufferDamage::default();
        let one = rects(&[Rect::new(0, 0, 5, 5)]);
        let two = rects(&[Rect::new(10, 10, 15, 15)]);
        for buf in [&mut a, &mut b] {
            assert_eq!(d.repaint(&dst(buf), &Region::Full), Region::Full, "neuer Puffer");
            d.drawn(&dst(buf));
        }
        // a verpasst nichts, b danach beides
        assert_eq!(d.repaint(&dst(&mut b), &one), one);
        d.drawn(&dst(&mut b));
        assert_eq!(d.repaint(&dst(&mut b), &two), two);
        d.drawn(&dst(&mut b));
        assert_eq!(
            d.repaint(&dst(&mut a), &Region::default()).rects(20, 20).len(),
            1,
            "a war noch auf dem ersten Stand: alles aus dem zweiten Vollbild"
        );
    }

    #[test]
    fn vertauschter_puffer_und_neue_groesse_zeichnen_alles() {
        let mut a = vec![255u8; 1600];
        let mut d = BufferDamage::default();
        let one = rects(&[Rect::new(0, 0, 5, 5)]);
        d.repaint(&dst(&mut a), &Region::Full);
        d.drawn(&dst(&mut a));
        a.fill(0);
        assert_eq!(
            d.repaint(&dst(&mut a), &one),
            Region::Full,
            "gleiche Adresse, leerer Inhalt"
        );
        d.drawn(&dst(&mut a));
        assert_eq!(d.repaint(&dst(&mut a), &one), one);
        d.drawn(&dst(&mut a));
        let mut flat = dst(&mut a);
        flat.height = 10;
        assert_eq!(d.repaint(&flat, &one), Region::Full);
    }

    #[test]
    fn viele_rechtecke_werden_eins() {
        let mut r = Region::default();
        r.add(Rect::new(3, 3, 3, 9));
        assert!(r.is_empty(), "leere zählen nicht");
        for i in 0..9 {
            r.add(Rect::new(i * 10, i * 10, i * 10 + 1, i * 10 + 1));
        }
        assert_eq!(r, rects(&[Rect::new(0, 0, 81, 81)]));
        assert_eq!(r.rects(50, 40), [Rect::new(0, 0, 50, 40)]);
    }
}
