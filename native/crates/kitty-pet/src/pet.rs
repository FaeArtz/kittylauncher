//! Ein Tier mit eigenem Kopf: was es gerade tut, wie es auf Finger, Futter und Handy reagiert, und wie zutraulich es
//! schon ist. Es stirbt nie und beschwert sich nie; Zuwendung schaltet nur Neues frei.

use crate::px::{Px, WHITE, mix};
use crate::rig::{self, Eyes, Mouth, Pose};
use crate::scene::{self, BRANCH, FINDS, Light, Theme, ground};
use crate::species::{self, Food, Gait, Home, Kind, Species, ink};
use serde_json::{Value as J, json};

pub const CHANGED: u32 = 1;
pub const SAVE: u32 = 2;
pub const BUZZ: u32 = 4;

/// Ab so viel Vertrauen gilt die nächste Stufe.
pub const LEVELS: [f32; 5] = [0.0, 8.0, 25.0, 60.0, 120.0];
/// Mehr wächst an einem Tag nicht dazu: Zutrauen braucht Zeit, und niemand soll abends noch "müssen".
const PER_DAY: f32 = 10.0;
/// So viel Platz bleibt seitlich, sonst ragten Schwänze aus dem Bild.
const EDGE: f32 = 15.0;

/// Was das Handy gerade macht.
#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Env {
    /// Millisekunden seit 1970 und der Tag vor Ort.
    pub now: i64,
    pub day: i64,
    pub hour: f32,
    pub music: bool,
    pub charging: bool,
    pub battery: f32,
    pub saver: bool,
}

impl Default for Env {
    fn default() -> Self {
        Env { now: 0, day: 0, hour: 12.0, music: false, charging: false, battery: 1.0, saver: false }
    }
}

#[derive(Clone, Copy, PartialEq, Debug)]
pub enum Act {
    Idle,
    Sit,
    Go,
    Stretch,
    Yawn,
    Groom,
    Sleep,
    Cuddle,
    Dance,
    Watch,
    Stroked,
    Nuzzle,
    Giggle,
    Startle,
    Grumpy,
    Greet,
    Wave,
    Spin,
    Sniff,
    Eat,
    Chase,
    Show,
}

#[derive(Clone, Copy, PartialEq)]
enum Bit {
    Heart,
    Z,
    Note,
    Spark,
    Crumb(u32),
    Bang,
}

#[derive(Clone, Copy)]
struct Part {
    x: f32,
    y: f32,
    vx: f32,
    vy: f32,
    left: f32,
    bit: Bit,
}

struct Snack {
    food: Food,
    x: f32,
    y: f32,
    vy: f32,
    bites: u8,
}

struct Ball {
    x: f32,
    y: f32,
    vx: f32,
    vy: f32,
    left: f32,
    turn: f32,
}

/// Was gespeichert wird.
#[derive(Clone, Debug, PartialEq)]
pub struct Memory {
    pub species: &'static str,
    pub name: String,
    /// Farben aus dem Theme statt der eigenen.
    pub tinted: bool,
    /// Ohne Welt: nur das Tier, der Rest bleibt durchsichtig.
    pub bare: bool,
    pub bond: f32,
    pub today: (i64, f32),
    pub born: i64,
    pub seen: i64,
    pub finds: Vec<&'static str>,
    pub placed: Vec<&'static str>,
    pub find_day: i64,
    /// Futter, das es schon einmal gefressen hat.
    pub tasted: Vec<&'static str>,
}

impl Memory {
    /// Fremde und kaputte Werte fallen heraus statt zu stören: das kann aus einer Sicherung kommen.
    pub fn from(text: &str) -> Memory {
        let j: J = serde_json::from_str(text).unwrap_or(J::Null);
        let n = |k: &str| j[k].as_f64().filter(|v| v.is_finite()).unwrap_or(0.0);
        let known = |k: &str, all: &dyn Fn(&str) -> Option<&'static str>| -> Vec<&'static str> {
            let mut out: Vec<&'static str> = Vec::new();
            for id in j[k].as_array().into_iter().flatten().filter_map(J::as_str).filter_map(all) {
                if !out.contains(&id) {
                    out.push(id);
                }
            }
            out
        };
        let find = |s: &str| FINDS.iter().find(|f| f.id == s).map(|f| f.id);
        let finds = known("finds", &find);
        let mut placed = known("placed", &find);
        placed.retain(|p| finds.contains(p));
        placed.truncate(3);
        Memory {
            species: species::by_id(j["species"].as_str().unwrap_or("")).id,
            name: j["name"].as_str().unwrap_or("").chars().take(16).collect(),
            tinted: j["tinted"].as_bool().unwrap_or(false),
            bare: j["bare"].as_bool().unwrap_or(false),
            bond: n("bond").clamp(0.0, 1000.0) as f32,
            today: (n("day") as i64, n("got").clamp(0.0, 100.0) as f32),
            born: n("born") as i64,
            seen: n("seen") as i64,
            finds,
            placed,
            find_day: n("findDay") as i64,
            tasted: known("tasted", &|s| Food::by_id(s).map(Food::id)),
        }
    }

    pub fn json(&self) -> String {
        json!({
            "species": self.species, "name": self.name, "tinted": self.tinted, "bare": self.bare, "bond": (self.bond as f64 * 10.0).round() / 10.0,
            "day": self.today.0, "got": (self.today.1 as f64 * 10.0).round() / 10.0, "born": self.born, "seen": self.seen,
            "finds": self.finds, "placed": self.placed, "findDay": self.find_day, "tasted": self.tasted,
        })
        .to_string()
    }

    pub fn level(&self) -> usize {
        LEVELS.iter().rposition(|&l| self.bond >= l).unwrap_or(0)
    }
}

pub struct Pet {
    pub mem: Memory,
    s: &'static Species,
    theme: Theme,
    env: Env,
    rng: u64,
    /// Sekunden, die das Tier schon zu sehen war.
    time: f32,
    act: Act,
    t: f32,
    until: f32,
    after: Option<Act>,
    /// Füße: Mitte und Höhe über dem Boden.
    x: f32,
    alt: f32,
    goal: (f32, f32),
    fast: bool,
    hang: bool,
    pose: Pose,
    blink: f32,
    awake_until: f32,
    finger: Option<(f32, f32)>,
    stroked: f32,
    pokes: (f32, u32),
    parts: Vec<Part>,
    snack: Option<Snack>,
    ball: Option<Ball>,
    gift: Option<&'static str>,
    /// Bis dahin stehen die Knöpfe für Futter und Ball oben.
    controls: f32,
    flags: u32,
    /// Eben erst ans Ladekabel gekommen.
    plugged: bool,
    back: Px,
    back_key: Option<(Home, Light, Theme)>,
    one: Px,
    frame: Px,
    shown: Vec<u32>,
}

impl Pet {
    pub fn new(memory: &str, seed: u64) -> Pet {
        let mem = Memory::from(memory);
        let s = species::by_id(mem.species);
        let mut p = Pet {
            mem, s, theme: Theme::default(), env: Env::default(), rng: seed | 1, time: 0.0, act: Act::Idle, t: 0.0, until: 1.0, after: None,
            x: 32.0, alt: 0.0, goal: (32.0, 0.0), fast: false, hang: false, pose: Pose::default(), blink: 2.0, awake_until: 0.0, finger: None, stroked: 0.0,
            pokes: (0.0, 0), parts: Vec::new(), snack: None, ball: None, gift: None, controls: 0.0, flags: 0, plugged: false, back: Px::new(1, 1), back_key: None,
            one: Px::new(rig::W, rig::H), frame: Px::new(1, 1), shown: Vec::new(),
        };
        p.resize(64, 64);
        p
    }

    pub fn species(&self) -> &'static Species {
        self.s
    }
    pub fn act(&self) -> Act {
        self.act
    }
    pub fn size(&self) -> (i32, i32) {
        (self.frame.w, self.frame.h)
    }
    pub fn pixels(&self) -> &[u32] {
        &self.shown
    }

    pub fn resize(&mut self, w: i32, h: i32) {
        let (w, h) = (w.clamp(32, 400), h.clamp(32, 400));
        if (w, h) == self.size() {
            return;
        }
        let k = if self.frame.w > 1 { w as f32 / self.frame.w as f32 } else { 1.0 };
        (self.back, self.frame) = (Px::new(w, h), Px::new(w, h));
        self.x = (self.x * k).clamp(EDGE, w as f32 - EDGE);
        self.goal = (self.x, self.alt);
        self.back_key = None;
        self.shown.clear();
        self.settle();
    }

    pub fn theme(&mut self, t: Theme) {
        self.theme = t;
    }

    /// Neue Lage. Der erste Aufruf nach einer Pause (`back`) begrüßt.
    pub fn env(&mut self, e: Env, back: bool) {
        let (old, gone) = (self.env, e.now - self.mem.seen);
        self.env = e;
        self.plugged |= e.charging && !old.charging && old.now != 0;
        if self.mem.born == 0 {
            self.mem.born = e.now;
            self.flags |= SAVE;
        }
        if back {
            let first = self.mem.seen == 0;
            self.mem.seen = e.now;
            self.flags |= SAVE;
            // Ein Fundstück am Tag, wenn man eine Weile weg war
            if gone > 3 * HOUR && !first && self.mem.find_day != e.day && self.mem.finds.len() < FINDS.len() && self.mem.level() >= 1 && !self.bedtime() {
                let left: Vec<_> = FINDS.iter().map(|f| f.id).filter(|id| !self.mem.finds.contains(id)).collect();
                self.gift = Some(left[self.roll(left.len())]);
                self.mem.find_day = e.day;
                self.begin(Act::Show, 6.0);
            } else if first || gone > 6 * HOUR || (gone > HOUR && self.mem.level() >= 2) {
                if !self.bedtime() || first {
                    self.awake_until = self.time + 12.0;
                    self.begin(Act::Greet, 2.6);
                }
            } else if self.t == 0.0 && self.time == 0.0 {
                self.settle();
            }
            if first {
                self.controls = self.time + 12.0;
            }
        } else if (e.music && !old.music) || (e.charging != old.charging) || self.back_key.is_none() {
            self.until = self.until.min(0.4);
        }
    }

    /// Wünsche aus dem Menü, als `was:wert`.
    pub fn command(&mut self, what: &str) {
        let (op, v) = what.split_once(':').unwrap_or((what, ""));
        match op {
            "species" => self.change(v),
            "name" => self.mem.name = v.trim().chars().take(16).collect(),
            "tinted" => self.mem.tinted = v == "1",
            "bare" => {
                self.mem.bare = v == "1";
                // der Ast ist weg oder wieder da
                self.hang = false;
                self.until = self.until.min(self.t + 0.1);
            }
            "place" => {
                if self.mem.placed.contains(&v) {
                    self.mem.placed.retain(|p| *p != v);
                } else if let Some(id) = self.mem.finds.iter().find(|f| **f == v) {
                    if self.mem.placed.len() == 3 {
                        self.mem.placed.remove(0);
                    }
                    self.mem.placed.push(id);
                }
            }
            "feed" => return self.feed(Food::by_id(v)),
            "bye" => {
                self.mem.seen = self.env.now;
                self.stroke(None);
                self.controls = 0.0;
            }
            _ => return,
        }
        self.flags |= SAVE;
    }

    fn change(&mut self, id: &str) {
        self.s = species::by_id(id);
        self.mem.species = self.s.id;
        self.hang = false;
        self.alt = 0.0;
        self.pose = Pose::default();
        self.awake_until = self.time + 15.0;
        self.begin(Act::Greet, 2.6);
        self.flags |= SAVE;
    }

    // ---------- Zufall und Zustände ----------

    fn rand(&mut self) -> f32 {
        self.rng ^= self.rng << 13;
        self.rng ^= self.rng >> 7;
        self.rng ^= self.rng << 17;
        (self.rng >> 40) as f32 / (1u64 << 24) as f32
    }
    fn roll(&mut self, n: usize) -> usize {
        ((self.rand() * n as f32) as usize).min(n - 1)
    }
    fn between(&mut self, a: f32, b: f32) -> f32 {
        a + (b - a) * self.rand()
    }

    fn begin(&mut self, a: Act, secs: f32) {
        self.act = a;
        self.t = 0.0;
        self.until = secs;
        self.after = None;
        self.finger = if a == Act::Stroked { self.finger } else { None };
    }

    /// Zeit zu schlafen, wenn niemand etwas will.
    fn bedtime(&self) -> bool {
        let h = self.env.hour;
        if self.s.nightly { (8.0..17.0).contains(&h) } else { !(7.0..22.5).contains(&h) }
    }
    fn floats(&self) -> bool {
        self.s.gait == Gait::Float
    }
    fn perch(&self) -> f32 {
        (ground(self.frame.h) - BRANCH) as f32
    }
    fn can_hang(&self) -> bool {
        self.s.kind == Kind::Bat && self.frame.h >= 44 && !self.mem.bare
    }

    /// Gleich in eine passende Haltung, ohne Anlauf: beim ersten Bild schläft es schon.
    fn settle(&mut self) {
        if self.bedtime() && self.time >= self.awake_until {
            if self.can_hang() {
                self.hang = true;
                self.alt = self.perch();
                self.x = self.x.min(self.frame.w as f32 * 0.6);
            }
            self.begin(Act::Sleep, 1e9);
            self.pose.lie = 1.0;
            self.pose.wrap = 1.0;
        }
    }

    fn go(&mut self, x: f32, alt: f32, fast: bool, then: Act) {
        self.begin(Act::Go, 9.0);
        self.goal = (x.clamp(EDGE, self.frame.w as f32 - EDGE), alt.clamp(0.0, self.perch()));
        self.fast = fast;
        self.hang = false;
        self.after = Some(then);
    }

    fn next(&mut self) {
        if let Some(a) = self.after.take() {
            if a == Act::Idle && self.can_hang() && self.alt > self.perch() - 2.0 {
                self.hang = true;
            }
            let d = self.between(2.0, 5.0);
            return self.begin(a, if a == Act::Sleep { 1e9 } else { d });
        }
        if self.snack.is_some() {
            return self.begin(Act::Eat, 1e9);
        }
        if self.ball.is_some() {
            return self.begin(Act::Chase, 1e9);
        }
        let w = self.frame.w as f32;
        // Gerade eingesteckt: ankuscheln. Danach nur ab und zu, sonst schliefe es am Schreibtisch den ganzen Tag
        if self.env.charging && (std::mem::take(&mut self.plugged) || self.rand() < 0.12) {
            return self.begin(Act::Cuddle, 20.0);
        }
        if self.env.music && self.rand() < 0.85 {
            return self.begin(Act::Dance, 9.0);
        }
        let tired = self.env.battery < 0.2 && !self.env.charging;
        if self.time > self.awake_until && self.bedtime() {
            if self.can_hang() && !self.hang {
                let x = self.x.min(w * 0.6);
                self.go(x, self.perch(), false, Act::Sleep);
                return;
            }
            return self.begin(Act::Sleep, 1e9);
        }
        let (lively, sleepy, lvl) = (self.s.lively * if tired { 0.3 } else { 1.0 }, self.s.sleepy * if tired { 3.0 } else { 1.0 }, self.mem.level());
        let options = [
            (Act::Idle, 2.0),
            (Act::Sit, 1.6),
            (Act::Go, 3.0 * lively),
            (Act::Stretch, 0.6),
            (Act::Yawn, 0.5 * sleepy),
            (Act::Groom, 1.0),
            (Act::Sniff, 0.8),
            (Act::Sleep, 0.25 * sleepy),
            (Act::Watch, 0.3 + 0.3 * lvl as f32),
            (Act::Wave, if lvl >= 2 { 0.5 } else { 0.0 }),
            (Act::Spin, if lvl >= 3 { 0.6 * lively } else { 0.0 }),
        ];
        let mut pick = self.rand() * options.iter().map(|o| o.1).sum::<f32>();
        let act = options.iter().find(|o| { pick -= o.1; pick <= 0.0 }).map_or(Act::Idle, |o| o.0);
        if act == self.act && act != Act::Go {
            return self.begin(Act::Idle, 1.0);
        }
        if self.hang && matches!(act, Act::Sit | Act::Stretch | Act::Sniff | Act::Spin) {
            return self.begin(Act::Idle, 2.0);
        }
        match act {
            Act::Go => {
                let x = self.between(EDGE, w - EDGE);
                let up = self.rand();
                match self.s.gait {
                    Gait::Fly if self.can_hang() && up < 0.45 => self.go(x.min(w * 0.6), self.perch(), false, Act::Idle),
                    Gait::Fly => { let a = up * self.perch() * 0.6; self.go(x, a, false, Act::Go) }
                    _ => { let a = if self.floats() { up * self.perch() * 0.4 } else { 0.0 }; self.go(x, a, false, Act::Idle) }
                }
                if self.after == Some(Act::Go) {
                    // eine Runde durch die Luft, dann landen
                    self.after = Some(Act::Idle);
                    self.goal.1 = if up < 0.6 { 0.0 } else { self.goal.1 };
                }
            }
            Act::Sleep => { let d = self.between(15.0, 40.0); self.begin(Act::Sleep, d) }
            Act::Spin => self.begin(act, 1.1),
            Act::Yawn | Act::Stretch => self.begin(act, 2.2),
            _ => { let d = self.between(2.0, 5.5); self.begin(act, d) }
        }
    }

    // ---------- Berührung ----------

    /// Liegt der Punkt auf dem Tier?
    pub fn hit(&self, x: f32, y: f32) -> bool {
        let feet = ground(self.frame.h) as f32 - self.alt;
        let (a, b) = if self.hang { (BRANCH as f32, BRANCH as f32 + 26.0) } else { (feet - 28.0, feet + 1.0) };
        (x - self.x).abs() < 14.0 && y > a - 2.0 && y < b + 2.0
    }

    fn earn(&mut self, n: f32) {
        if self.mem.today.0 != self.env.day {
            self.mem.today = (self.env.day, 0.0);
        }
        let n = n.min(PER_DAY - self.mem.today.1).max(0.0);
        let before = self.mem.level();
        self.mem.bond += n;
        self.mem.today.1 += n;
        if self.mem.level() > before {
            for _ in 0..8 {
                let (vx, vy) = (self.between(-14.0, 14.0), self.between(-26.0, -12.0));
                self.spawn(Bit::Spark, vx, vy);
            }
        }
        self.flags |= SAVE;
    }

    fn head_y(&self) -> f32 {
        let feet = ground(self.frame.h) as f32 - self.alt;
        if self.hang { BRANCH as f32 + 12.0 } else { feet - 22.0 + self.pose.lie * 9.0 }
    }

    fn spawn(&mut self, bit: Bit, vx: f32, vy: f32) {
        if self.parts.len() < 40 {
            let (x, y) = (self.x + self.pose.dir * 4.0, self.head_y());
            self.parts.push(Part { x, y, vx, vy, left: 1.5, bit });
        }
    }

    pub fn tap(&mut self, x: f32, y: f32) {
        let shown = self.controls > self.time;
        self.controls = self.time + 7.0;
        if shown && y < 14.0 && x < 14.0 {
            return self.feed(None);
        }
        if shown && y < 14.0 && x > self.frame.w as f32 - 14.0 {
            return self.throw();
        }
        self.awake_until = self.time + 30.0;
        if let Some(b) = self.ball.as_mut() {
            // Ball anstupsen, weg vom Finger
            if (b.x - x).abs() < 9.0 {
                (b.vx, b.vy, b.left) = ((b.x - x + 0.5).signum() * 45.0, -60.0, b.left.max(8.0));
                return;
            }
        }
        if !self.hit(x, y) {
            if self.act == Act::Sleep {
                self.pose.ears = 1.2;
                return;
            }
            // Ruft man es, kommt es: zutraulich schnell, sonst schaut es erst einmal
            let alt = if self.s.gait == Gait::Fly || self.floats() { ground(self.frame.h) as f32 - y - 10.0 } else { 0.0 };
            self.go(x, alt, self.mem.level() >= 1, Act::Watch);
            return;
        }
        self.flags |= BUZZ;
        self.pokes = if self.time - self.pokes.0 < 1.6 { (self.time, self.pokes.1 + 1) } else { (self.time, 1) };
        self.earn(0.2);
        if self.act == Act::Sleep && self.pokes.1 < 2 {
            return self.begin(Act::Grumpy, 2.4);
        }
        let shy = self.mem.level() == 0 && self.rand() < 0.45 * self.s.shy;
        if shy || self.pokes.1 >= 4 {
            self.pokes.1 = 0;
            self.spawn(Bit::Bang, 0.0, -6.0);
            return self.begin(Act::Startle, 1.5);
        }
        let high = if self.hang { y > BRANCH as f32 + 12.0 } else { y < ground(self.frame.h) as f32 - self.alt - 12.0 + self.pose.lie * 6.0 };
        if high {
            self.spawn(Bit::Heart, 2.0, -12.0);
            self.begin(Act::Nuzzle, 1.6);
        } else {
            self.begin(Act::Giggle, 1.4);
        }
    }

    /// Finger streicht über das Tier; None = losgelassen.
    pub fn stroke(&mut self, at: Option<(f32, f32)>) {
        self.controls = self.time + 5.0;
        match at {
            Some(p) => {
                if self.act != Act::Stroked && self.act != Act::Sleep {
                    self.begin(Act::Stroked, 1e9);
                }
                if let Some(o) = self.finger {
                    let d = (o.0 - p.0).hypot(o.1 - p.1);
                    self.stroked += d;
                    if self.stroked > 34.0 {
                        self.stroked = 0.0;
                        self.flags |= BUZZ;
                        self.earn(0.4);
                        let vx = self.between(-7.0, 7.0);
                        self.spawn(Bit::Heart, vx, -13.0);
                    }
                }
                self.finger = Some(p);
            }
            None => {
                self.finger = None;
                if self.act == Act::Stroked {
                    self.awake_until = self.time + 20.0;
                    self.begin(Act::Nuzzle, 1.2);
                }
            }
        }
    }

    /// Ohne Wahl öfter etwas, das es mag, wenn man das schon herausgefunden hat.
    pub fn feed(&mut self, food: Option<Food>) {
        if self.snack.is_some() {
            return;
        }
        let known: Vec<Food> = self.s.likes.iter().copied().filter(|f| self.mem.tasted.contains(&f.id())).collect();
        let food = food.unwrap_or_else(|| if !known.is_empty() && self.rand() < 0.5 { known[self.roll(known.len())] } else { let i = self.roll(Food::ALL.len()); Food::ALL[i] });
        let w = self.frame.w as f32;
        let x = if self.x < w / 2.0 { self.between(w * 0.55, w - 12.0) } else { self.between(12.0, w * 0.45) };
        self.snack = Some(Snack { food, x, y: 2.0, vy: 0.0, bites: 0 });
        self.awake_until = self.time + 30.0;
        self.begin(Act::Eat, 1e9);
        self.flags |= BUZZ;
    }

    pub fn throw(&mut self) {
        let w = self.frame.w as f32;
        let side = if self.x < w / 2.0 { 1.0 } else { -1.0 };
        let speed = self.between(26.0, 44.0);
        self.ball = Some(Ball { x: if side > 0.0 { 8.0 } else { w - 8.0 }, y: 16.0, vx: side * speed, vy: -20.0, left: 14.0, turn: 0.0 });
        self.awake_until = self.time + 40.0;
        self.begin(Act::Chase, 1e9);
        self.flags |= BUZZ;
    }

    // ---------- ein Schritt ----------

    /// Bewegt sich um `dt` Sekunden zu `goal`; true, wenn angekommen.
    fn travel(&mut self, dt: f32) -> bool {
        let (dx, dy) = (self.goal.0 - self.x, self.goal.1 - self.alt);
        let mut v = 15.0 * (0.7 + 0.3 * self.s.lively) * if self.fast { 2.4 } else { 1.0 };
        if self.env.battery < 0.15 && !self.env.charging {
            v *= 0.6;
        }
        if dx.abs() > 0.8 {
            self.pose.dir = dx.signum();
        }
        match self.s.gait {
            Gait::Fly | Gait::Float => {
                let d = dx.hypot(dy);
                if d < 1.2 {
                    return true;
                }
                let k = (v * 1.3 * dt).min(d) / d;
                self.x += dx * k;
                self.alt += dy * k;
                self.pose.stride = 1.6;
            }
            Gait::Hop => {
                self.alt = 0.0;
                if dx.abs() < 1.2 && self.pose.lift < 1.0 {
                    return true;
                }
                // Vorwärts geht es nur in der Luft
                self.pose.step += dt * if self.fast { 8.5 } else { 5.8 };
                let s = self.pose.step.sin();
                self.pose.lift = (s * 7.0).max(0.0);
                self.pose.stride = if s > 0.0 { 2.6 } else { 0.0 };
                self.pose.squash = if s > 0.0 { 0.92 } else { 1.0 + 0.14 * -s };
                if s > 0.0 {
                    self.x += dx.signum() * (v * 1.9 * dt).min(dx.abs());
                }
            }
            _ => {
                self.alt = 0.0;
                if dx.abs() < 0.8 {
                    return true;
                }
                self.x += dx.signum() * (v * dt).min(dx.abs());
                self.pose.step += v * dt * 0.42;
                self.pose.stride = if self.s.gait == Gait::Waddle { 2.0 } else { 2.6 };
            }
        }
        false
    }

    fn step(&mut self, dt: f32) {
        self.time += dt;
        self.t += dt;
        let (t, time) = (self.t, self.time);
        // Ziel-Haltung; die echte gleitet unten dorthin
        let mut p = Pose { dir: self.pose.dir, step: self.pose.step, squash: 1.0 + 0.022 * (time * 2.4).sin(), tail: 0.35 * (time * 1.7).sin(), ..Pose::default() };
        let airborne = self.s.gait == Gait::Fly && !self.hang && self.alt > 1.0;
        let mut done = t >= self.until;
        let mut quick = false;
        self.pose.lift *= 1.0 - (dt * 10.0).min(1.0);
        match self.act {
            Act::Idle => {
                p.look = match ((time * 0.45) as i32) % 5 { 1 => (1.0, 0.0), 2 => (-1.0, 0.0), 3 => (0.4, -1.0), _ => (0.0, 0.0) };
                p.ears = if (time * 0.8) as i32 % 6 == 2 { 0.75 } else { 1.0 };
            }
            Act::Sit => { p.sit = 1.0; p.look.0 = (time * 0.5).sin(); p.tail = 0.6 * (time * 2.2).sin() }
            Act::Go => {
                done |= self.travel(dt);
                (p.stride, p.step) = (self.pose.stride, self.pose.step);
                p.look.0 = self.pose.dir * 0.6;
                p.tail = 0.5 * (time * 5.0).sin();
                quick = true;
            }
            Act::Stretch => { let k = (t / self.until * std::f32::consts::PI).sin(); p.squash = 1.0 + 0.16 * k; p.head.1 = 2.5 * k; p.eyes = Eyes::Happy; p.tail_up = 0.3 + 0.8 * k; p.wing = k; p.ears = 1.0 - 0.6 * k }
            Act::Yawn => { let k = (t / self.until * std::f32::consts::PI).sin(); p.sit = 1.0; if k > 0.45 { (p.mouth, p.eyes) = (Mouth::Oh, Eyes::Sleep) } else { p.eyes = Eyes::Sly } p.head.1 = -1.5 * k; p.ears = 1.0 - 0.5 * k }
            Act::Groom => { p.sit = 1.0; p.paw = 0.75 + 0.25 * (t * 9.0).sin(); p.eyes = Eyes::Happy; p.head = (1.0, 1.0 + (t * 9.0).sin()); p.mouth = Mouth::Chew }
            Act::Sniff => { p.head.1 = 4.0 + (t * 10.0).sin() * 0.7; p.look = (0.5, 1.0); p.tail_up = 0.7; p.mouth = Mouth::None }
            Act::Watch => { p.look = (0.0, -0.4); p.sit = 1.0; p.blush = self.mem.level() >= 2; p.tail = 0.9 * (time * 4.0).sin(); p.head.1 = if (t * 0.8) as i32 % 3 == 1 { 1.0 } else { 0.0 } }
            Act::Wave => { p.sit = 1.0; p.paw = 0.85 + 0.15 * (t * 11.0).sin(); p.eyes = Eyes::Happy; p.mouth = Mouth::Open }
            Act::Spin => { self.pose.dir = if (t * 8.0) as i32 % 2 == 0 { 1.0 } else { -1.0 }; self.pose.lift = 5.0 * (t * 6.0).sin().abs(); p.eyes = Eyes::Happy; p.wing = 0.8; quick = true }
            Act::Sleep | Act::Cuddle => {
                p.lie = 1.0;
                p.wrap = 1.0;
                (p.eyes, p.mouth) = (Eyes::Sleep, Mouth::None);
                p.ears = if self.pose.ears > 1.1 { 1.0 } else { 0.7 };
                p.tail = 0.0;
                p.tail_up = 0.0;
                p.squash = 1.0 + 0.045 * (time * 1.3).sin();
                if self.finger.is_some() { p.blush = true; p.mouth = Mouth::Smile }
                if (t / 2.6) as i32 != ((t - dt) / 2.6) as i32 && t > 2.0 {
                    let (bit, vx) = if self.act == Act::Cuddle && self.rand() < 0.4 { (Bit::Heart, 1.0) } else { (Bit::Z, 3.0) };
                    self.spawn(bit, vx, -5.0);
                }
                // aufgewacht, weil es hell oder dunkel genug ist; Mittagsschlaf endet von selbst
                if self.act == Act::Sleep && self.until > 1e8 && !self.bedtime() { self.begin(Act::Stretch, 2.2) }
                if self.act == Act::Cuddle && !self.env.charging { done = true }
            }
            Act::Dance => {
                let b = t * 7.5;
                self.pose.lift = 3.0 * b.sin().abs();
                p.squash = 1.0 + 0.10 * (b * 2.0).cos();
                p.head.0 = 1.6 * b.sin();
                p.wing = b.sin();
                p.paw = if (t * 1.2) as i32 % 3 == 1 { 0.9 } else { 0.0 };
                p.eyes = if (t * 0.8) as i32 % 3 == 2 { Eyes::Open } else { Eyes::Happy };
                p.tail = b.sin();
                if (t * 1.2) as i32 % 4 == 3 { self.pose.dir = if (t * 2.4) as i32 % 2 == 0 { 1.0 } else { -1.0 } }
                if (t / 1.1) as i32 != ((t - dt) / 1.1) as i32 { let vx = self.between(-9.0, 9.0); self.spawn(Bit::Note, vx, -10.0) }
                done |= !self.env.music;
                quick = true;
            }
            Act::Stroked => {
                p.eyes = Eyes::Happy;
                p.blush = true;
                p.sit = 0.8;
                p.ears = 0.45;
                p.tail = 0.8 * (time * 3.0).sin();
                if let Some((fx, fy)) = self.finger {
                    // schmiegt sich dem Finger entgegen
                    p.head.0 = ((fx - self.x) * 0.28).clamp(-3.0, 3.0) * self.pose.dir;
                    p.head.1 = if self.hang { 0.0 } else { ((fy - self.head_y()) * 0.12).clamp(-1.0, 2.0) };
                    p.squash = 1.05 + 0.04 * (time * 9.0).sin();
                }
                quick = true;
            }
            Act::Nuzzle => { p.eyes = Eyes::Happy; p.blush = true; p.head = (2.0 * (t * 7.0).sin(), 1.0); p.sit = 0.6; p.ears = 0.6; quick = true }
            Act::Giggle => { p.eyes = Eyes::Happy; p.mouth = Mouth::Open; p.squash = 1.0 + 0.10 * (t * 22.0).sin(); self.pose.lift = 2.5 * (t * 11.0).sin().abs(); p.wing = (t * 16.0).sin(); quick = true }
            Act::Startle => {
                p.eyes = Eyes::Wide;
                p.mouth = Mouth::Oh;
                p.ears = 1.2;
                p.wing = 0.9;
                p.ball = t > 0.18;
                if t < 0.4 { self.pose.lift = 9.0 * (t / 0.4 * std::f32::consts::PI).sin() }
                if done && self.s.kind != Kind::Hedgehog {
                    let away = if self.x < self.frame.w as f32 / 2.0 { self.frame.w as f32 - 14.0 } else { 14.0 };
                    let a = if self.s.gait == Gait::Fly { self.perch() * 0.5 } else { 0.0 };
                    self.go(away, a, true, Act::Watch);
                    return;
                }
                quick = true;
            }
            Act::Grumpy => { p.lie = 1.0 - t / self.until; p.wrap = p.lie; p.eyes = if t < 0.9 { Eyes::Sly } else { Eyes::Blink }; p.mouth = if t > 1.2 { Mouth::Oh } else { Mouth::None }; p.ears = 0.5 }
            Act::Greet => {
                let b = t * 9.0;
                self.pose.lift = 7.0 * b.sin().abs();
                p.squash = 1.0 + 0.10 * (b * 2.0).cos();
                p.eyes = Eyes::Happy;
                p.mouth = Mouth::Open;
                p.wing = (t * 14.0).sin();
                p.tail = (t * 16.0).sin();
                if (t / 0.6) as i32 != ((t - dt) / 0.6) as i32 { let vx = self.between(-8.0, 8.0); self.spawn(Bit::Heart, vx, -14.0) }
                quick = true;
            }
            Act::Show => {
                p.eyes = Eyes::Happy;
                p.sit = 1.0;
                p.tail = (t * 9.0).sin();
                p.look.1 = 0.6;
                if done && let Some(id) = self.gift.take() {
                    self.mem.finds.push(id);
                    if self.mem.placed.len() < 3 { self.mem.placed.push(id) }
                    self.flags |= SAVE;
                }
            }
            Act::Eat => { quick = true; done = self.eat(&mut p, dt) }
            Act::Chase => { quick = true; done = self.chase(&mut p, dt) }
        }
        if airborne || matches!(self.act, Act::Go if self.s.gait == Gait::Fly) {
            p.wing = (time * 17.0).sin();
            self.pose.lift = 1.2 * (time * 17.0).cos();
            quick = true;
        }
        if self.floats() {
            p.step = time * 2.6;
            self.pose.lift = self.pose.lift.max(0.0) + if self.act == Act::Sleep { 0.0 } else { 2.5 + 1.8 * (time * 1.6).sin() } * 0.35;
        }
        if self.hang {
            self.pose.lift = 0.0;
            p.stride = 0.0;
            p.sit = 1.0;
        } else if self.act != Act::Go && self.act != Act::Eat && self.act != Act::Chase && self.alt > 0.0 && !self.floats() {
            // landen
            self.alt = (self.alt - 26.0 * dt).max(0.0);
        }
        self.ease(p, if quick { 16.0 } else { 7.0 }, dt);
        self.things(dt);
        if done && t > 0.0 && self.act != Act::Sleep {
            self.next();
        } else if done && self.act == Act::Sleep {
            self.begin(Act::Stretch, 2.2);
        }
    }

    fn eat(&mut self, p: &mut Pose, dt: f32) -> bool {
        let Some(s) = self.snack.as_ref() else { return true };
        let (food, sx, sy, bites) = (s.food, s.x, s.y, s.bites);
        let floor = ground(self.frame.h) as f32;
        let side = if sx > self.x { 1.0 } else { -1.0 };
        let stop = sx - side * 9.0;
        if (self.x - stop).abs() > 2.0 && bites == 0 && (self.x - sx).abs() > 10.5 || sy < floor - 1.0 {
            self.goal = (stop.clamp(EDGE, self.frame.w as f32 - EDGE), 0.0);
            self.fast = true;
            self.hang = false;
            if self.t > 0.35 && !self.travel(dt) {
                (p.stride, p.step) = (self.pose.stride, self.pose.step);
            } else {
                self.pose.dir = side;
            }
            p.look = (side, if sy < floor - 8.0 { -1.0 } else { 0.4 });
            p.ears = 1.2;
            p.mouth = Mouth::Open;
            self.until = self.t + 3.0;
            return false;
        }
        self.alt = 0.0;
        self.pose.dir = side;
        // Nach einer Störung steht es schon am Futter und hat keine Frist: beim letzten Bissen weiter
        if self.until - self.t > 3.0 {
            self.until = self.t + 3.0 - 0.7 * bites as f32;
        }
        let k = self.until - self.t;
        p.head = (2.5, 4.0 + 1.5 * (self.t * 12.0).sin());
        p.mouth = if (self.t * 6.0) as i32 % 2 == 0 { Mouth::Open } else { Mouth::Chew };
        p.tail = (self.t * 8.0).sin();
        let now = ((3.0 - k) / 0.7) as u8;
        if now > bites {
            let col = ink(food.art()[2].bytes().find(|c| *c != b'.' && *c != b'k').unwrap_or(b't'));
            for _ in 0..3 {
                let (vx, vy) = (self.between(-12.0, 12.0), self.between(-14.0, -4.0));
                self.parts.push(Part { x: sx, y: floor - 3.0, vx, vy, left: 0.6, bit: Bit::Crumb(col) });
            }
            if let Some(s) = self.snack.as_mut() { s.bites = now }
        }
        if k > 0.0 {
            return false;
        }
        self.snack = None;
        if !self.mem.tasted.contains(&food.id()) {
            self.mem.tasted.push(food.id());
        }
        let love = self.s.likes.contains(&food);
        self.earn(if love { 1.5 } else { 0.8 });
        for i in 0..if love { 5 } else { 1 } {
            let vx = self.between(-10.0, 10.0);
            self.spawn(Bit::Heart, vx, -9.0 - 2.0 * i as f32);
        }
        self.begin(if love { Act::Greet } else { Act::Groom }, 2.0);
        false
    }

    fn chase(&mut self, p: &mut Pose, dt: f32) -> bool {
        let Some(b) = self.ball.as_ref() else { return true };
        let (bx, by) = (b.x, b.y);
        let floor = ground(self.frame.h) as f32;
        self.hang = false;
        let high = if self.s.gait == Gait::Fly || self.floats() { (floor - by - 6.0).max(0.0) } else { 0.0 };
        self.goal = (bx.clamp(EDGE, self.frame.w as f32 - EDGE), high.min(self.perch()));
        self.fast = true;
        self.travel(dt);
        (p.stride, p.step) = (self.pose.stride, self.pose.step);
        let side = if bx >= self.x { 1.0 } else { -1.0 };
        p.look = (side, if by < floor - 14.0 { -1.0 } else { 0.3 });
        p.ears = 1.1;
        p.tail = (self.time * 10.0).sin();
        p.eyes = Eyes::Open;
        if (bx - self.x).abs() < 9.0 && (floor - self.alt - by - 4.0).abs() < 14.0 {
            // erwischt: kleiner Hüpfer, und der Ball fliegt weiter
            let out = if self.x < self.frame.w as f32 * 0.3 { 1.0 } else if self.x > self.frame.w as f32 * 0.7 { -1.0 } else { self.pose.dir };
            let (vx, vy) = (self.between(28.0, 52.0) * out, self.between(-78.0, -48.0));
            if let Some(b) = self.ball.as_mut() {
                (b.vx, b.vy) = (vx, vy);
                b.x += out * 5.0;
            }
            self.pose.lift = 6.0;
            self.pose.squash = 1.15;
            p.mouth = Mouth::Open;
            self.earn(0.15);
            self.flags |= BUZZ;
        }
        false
    }

    /// Gleitet zur Ziel-Haltung; der Rest schwingt nach.
    fn ease(&mut self, p: Pose, rate: f32, dt: f32) {
        let k = 1.0 - (-rate * dt).exp();
        let q = &mut self.pose;
        let e = |a: &mut f32, b: f32| *a += (b - *a) * k;
        e(&mut q.squash, p.squash);
        e(&mut q.sit, p.sit);
        e(&mut q.lie, p.lie);
        e(&mut q.head.0, p.head.0);
        e(&mut q.head.1, p.head.1);
        e(&mut q.look.0, p.look.0);
        e(&mut q.look.1, p.look.1);
        e(&mut q.tail, p.tail);
        e(&mut q.tail_up, p.tail_up);
        e(&mut q.ears, p.ears);
        e(&mut q.wing, p.wing);
        e(&mut q.wrap, p.wrap);
        e(&mut q.paw, p.paw);
        e(&mut q.stride, p.stride);
        (q.step, q.mouth, q.blush, q.ball) = (p.step, p.mouth, p.blush, p.ball);
        self.blink -= dt;
        if self.blink < -0.13 {
            self.blink = self.between(1.6, 5.0);
        }
        self.pose.eyes = if self.blink < 0.0 && p.eyes == Eyes::Open { Eyes::Blink } else { p.eyes };
    }

    fn things(&mut self, dt: f32) {
        let floor = ground(self.frame.h) as f32;
        let w = self.frame.w as f32;
        for q in &mut self.parts {
            q.x += q.vx * dt;
            q.y += q.vy * dt;
            if let Bit::Crumb(_) = q.bit { q.vy += 90.0 * dt }
            q.left -= dt;
        }
        self.parts.retain(|q| q.left > 0.0 && q.y < floor + 2.0);
        if let Some(s) = self.snack.as_mut() {
            s.vy += 150.0 * dt;
            s.y += s.vy * dt;
            if s.y >= floor {
                s.y = floor;
                s.vy = if s.vy > 30.0 { -s.vy * 0.35 } else { 0.0 };
            }
        }
        if let Some(b) = self.ball.as_mut() {
            b.vy += 150.0 * dt;
            b.x += b.vx * dt;
            b.y += b.vy * dt;
            b.turn += b.vx * dt * 0.3;
            b.left -= dt;
            if b.y > floor - 3.0 {
                b.y = floor - 3.0;
                b.vy = if b.vy > 22.0 { -b.vy * 0.66 } else { 0.0 };
                b.vx *= 1.0 - 1.1 * dt;
            }
            if b.y < 4.0 { b.y = 4.0; b.vy = b.vy.abs() * 0.5 }
            if b.x < 4.0 || b.x > w - 4.0 { b.x = b.x.clamp(4.0, w - 4.0); b.vx = -b.vx * 0.8 }
            if b.left <= 0.0 {
                self.ball = None;
                self.earn(1.0);
                self.begin(Act::Sit, 3.0);
            }
        }
    }

    /// Rechnet `dt` Sekunden weiter und malt. Gibt Merker zurück ([CHANGED], [SAVE], [BUZZ]) und die Pause bis zum
    /// nächsten Bild in Millisekunden: schläft es, reichen zwei Bilder in der Sekunde.
    pub fn frame(&mut self, dt: f32) -> (u32, u32) {
        let mut left = dt.clamp(0.0, 0.5);
        while left > 0.0 {
            let d = left.min(0.05);
            self.step(d);
            left -= d;
        }
        self.paint();
        if self.shown != self.frame.a {
            self.shown.clone_from(&self.frame.a);
            self.flags |= CHANGED;
        }
        let calm = self.parts.is_empty() && self.ball.is_none() && self.snack.is_none();
        let still = self.pose.lie > 0.97;
        let pause = match self.act {
            Act::Sleep | Act::Cuddle if still && self.finger.is_none() => if calm { 500 } else { 200 },
            Act::Idle | Act::Sit | Act::Watch | Act::Yawn | Act::Stretch if calm => 100,
            _ => 50,
        };
        (std::mem::take(&mut self.flags), if self.env.saver { (pause * 2).max(150) } else { pause })
    }

    fn colors(&self) -> [u32; 3] {
        let t = &self.theme;
        if self.mem.tinted { [t.accent, mix(t.accent, WHITE, 0.72), t.second] } else { self.s.colors }
    }

    fn paint(&mut self) {
        let key = (self.s.home, scene::light(self.env.hour), self.theme);
        if self.back_key != Some(key) {
            scene::paint(&mut self.back, key.0, key.1, &key.2);
            self.back_key = Some(key);
        }
        let bare = self.mem.bare;
        if bare { self.frame.clear() } else { self.frame.a.copy_from_slice(&self.back.a) }
        let (w, g) = (self.frame.w, ground(self.frame.h));
        let asleep = matches!(self.act, Act::Sleep | Act::Cuddle);
        // Schläft es, steht auch der Himmel fast still: so bleibt das Bild oft gleich und muss nicht neu hinaus
        let clock = if asleep { (self.time * 0.5).floor() * 2.0 } else { (self.time * 9.0).floor() / 9.0 };
        if !bare {
            scene::live(&mut self.frame, key.0, key.1, &self.theme, clock);
        }
        for (id, at) in self.mem.placed.iter().filter(|_| !bare).zip([0.10, 0.90, 0.26]) {
            scene::draw_find(&mut self.frame, id, (w as f32 * at) as i32, g + 2);
        }
        // Schatten auf dem Boden, kleiner je höher es ist
        if !self.hang {
            let up = self.alt + self.pose.lift;
            let r = (11.0 - up * 0.12 + self.pose.lie * 3.0).max(4.0);
            for y in 0..2 {
                for x in -(r as i32) + y..=r as i32 - y {
                    if bare {
                        self.frame.dot(self.x as i32 + x, g + y, 0x600a0614);
                    } else {
                        self.frame.blend(self.x as i32 + x, g + y, 0xff0a0614, 0.38);
                    }
                }
            }
        }
        if self.act == Act::Cuddle && !self.hang {
            // Kissen
            let c = crate::px::Ramp::new(mix(self.theme.deep, self.theme.second, 0.4));
            self.frame.oval(self.x, g as f32 + 0.5, 19.0, 3.6, c, false);
        }
        let colors = self.colors();
        rig::draw(&mut self.one, self.s, &self.pose, colors);
        let x = self.x.round() as i32 - rig::W / 2;
        let y = if self.hang { BRANCH - (rig::H - rig::GROUND as i32) } else { g - rig::GROUND as i32 - self.alt.round() as i32 };
        self.frame.stamp(&self.one, x, y, self.hang, if self.s.kind == Kind::Ghost { 0.22 } else { 0.0 });

        let mut small = Px::new(11, 10);
        let line = 0xff1a1030;
        if let Some(s) = &self.snack {
            let art = s.food.art();
            small.art(1, 1, art, ink);
            for i in 0..s.bites.min(4) as i32 * 2 { for y in 0..10 { small.dot(10 - i - 1, y, 0) } }
            small.outline(line);
            self.frame.stamp(&small, s.x as i32 - 4, s.y as i32 - art.len() as i32 - 1, false, 0.0);
        }
        if let Some(id) = self.gift && self.act == Act::Show {
            let up = (self.t * 3.0).min(1.0) * 6.0 + (self.time * 4.0).sin();
            let y = (self.head_y() - 6.0 - up) as i32;
            scene::draw_find(&mut self.frame, id, self.x as i32, y);
        }
        if let Some(b) = &self.ball
            && (b.left > 1.5 || (b.left * 10.0) as i32 % 2 == 0) {
                small.clear();
                ball(&mut small, self.theme.second, self.theme.text, b.turn);
                self.frame.stamp(&small, b.x as i32 - 4, b.y as i32 - 4, false, 0.0);
            }
        let t = self.theme;
        for q in &self.parts {
            let (x, y) = (q.x as i32, q.y as i32);
            let f = &mut self.frame;
            match q.bit {
                Bit::Heart => f.art(x - 2, y - 2, if q.left > 1.2 { &["", ".r.r.", "..r.."] } else { &[".r.r.", "rrrrr", ".rrr.", "..r.."] }, |_| t.second),
                Bit::Z => f.art(x, y, &["zzz", "..z", ".z.", "zzz"], |_| t.text),
                Bit::Note => f.art(x, y, &[".nnn", ".n.n", "nn.n", "nnnn"], |_| t.third),
                Bit::Spark => f.art(x - 1, y - 1, if (q.left * 8.0) as i32 % 2 == 0 { &[".y.", "yyy", ".y."] } else { &["", ".y."] }, |_| 0xffffe08a),
                Bit::Crumb(c) => f.dot(x, y, c),
                Bit::Bang => f.art(x, y - 4, &["bb", "bb", "bb", "..", "bb"], |_| t.second),
            }
        }
        if self.controls > self.time {
            let slide = ((self.controls - self.time) * 24.0).min(12.0) as i32 - 12;
            for (left, x) in [(true, 1), (false, w - 12)] {
                small.clear();
                if left { small.art(3, 2, Food::Apple.art(), ink); small.outline(line) } else { ball(&mut small, t.second, t.text, 0.6) }
                for j in 0..11 {
                    for i in 0..11 {
                        if (i % 10 != 0) || (j % 10 != 0) {
                            if self.frame.get(x + i, 1 + slide + j) == 0 {
                                self.frame.dot(x + i, 1 + slide + j, (t.back & 0xff_ffff) | 0x9900_0000);
                            } else {
                                self.frame.blend(x + i, 1 + slide + j, t.back, 0.6);
                            }
                        }
                    }
                }
                self.frame.stamp(&small, x + if left { 0 } else { 1 }, 2 + slide, false, 0.0);
            }
        }
    }

    /// Ein Satz für Vorlesehilfen.
    pub fn describe(&self) -> String {
        let doing = match self.act {
            Act::Sleep | Act::Cuddle => "sleeping",
            Act::Eat => "eating",
            Act::Chase => "playing",
            Act::Dance => "dancing",
            _ => "awake",
        };
        let who = if self.mem.name.is_empty() { self.s.id } else { &self.mem.name };
        format!("{who}, {doing}")
    }
}

pub const HOUR: i64 = 3_600_000;

fn ball(c: &mut Px, a: u32, b: u32, turn: f32) {
    let (s, k) = turn.sin_cos();
    for y in 0..7 {
        for x in 0..7 {
            let (u, v) = (x as f32 - 3.0, y as f32 - 3.0);
            if u * u + v * v <= 11.0 {
                let across = u * k + v * s;
                let col = if across.abs() < 1.0 { b } else { a };
                c.dot(x + 1, y + 1, if v > 1.4 { mix(col, 0xff1a1030, 0.3) } else { col });
            }
        }
    }
    c.outline(0xff1a1030);
}

#[cfg(test)]
mod tests {
    use super::*;

    fn env(hour: f32) -> Env {
        Env { now: 100 * HOUR, day: 4, hour, ..Env::default() }
    }
    fn pet(id: &str, bond: f32, hour: f32) -> Pet {
        let mut p = Pet::new(&format!(r#"{{"species":"{id}","bond":{bond},"born":1,"seen":{},"findDay":4}}"#, 100 * HOUR - 1), 7);
        p.env(env(hour), true);
        p
    }
    fn run(p: &mut Pet, secs: f32) -> u32 {
        (0..(secs * 20.0) as i32).fold(0, |f, _| f | p.frame(0.05).0)
    }

    #[test]
    fn jedes_tier_ueberlebt_alles_und_bleibt_im_bild() {
        for (i, s) in species::ALL.iter().enumerate() {
            for (w, h) in [(64, 64), (140, 64), (32, 32), (70, 150)] {
                let mut p = Pet::new(&format!(r#"{{"species":"{}","bond":90}}"#, s.id), i as u64);
                p.resize(w, h);
                for k in 0..18 {
                    let e = Env { now: k * HOUR, day: k / 24, hour: (k % 24) as f32, music: k % 5 == 0, charging: k % 7 == 0, battery: 0.1, saver: k % 2 == 0 };
                    p.env(e, k % 9 == 0);
                    match k % 6 {
                        0 => p.feed(None),
                        1 => p.throw(),
                        2 => p.tap(p.x, (h - 20) as f32),
                        3 => p.stroke(Some((p.x, 30.0))),
                        4 => p.stroke(None),
                        _ => p.tap(5.0, (h / 2) as f32),
                    }
                    run(&mut p, 3.0);
                    assert!(p.x >= 10.0 && p.x <= w as f32 - 10.0, "{} {}", s.id, p.x);
                    assert!(p.alt >= 0.0 && p.alt <= p.perch() + 0.1 && p.pose.squash.is_finite() && p.parts.len() <= 60);
                    assert_eq!(p.pixels().len(), (w * h) as usize);
                    assert!(p.pixels().iter().all(|c| c >> 24 == 255), "Loch im Bild");
                }
            }
        }
    }

    #[test]
    fn schlaeft_zu_seiner_zeit_und_kostet_dann_fast_nichts() {
        for (id, night, day) in [("cat", 3.0, 13.0), ("bat", 13.0, 3.0)] {
            let mut p = pet(id, 5.0, night);
            run(&mut p, 1.0);
            assert_eq!(p.act(), Act::Sleep, "{id}");
            let mut changed = 0;
            for _ in 0..60 {
                let (f, pause) = p.frame(0.5);
                changed += (f & CHANGED) as i32;
                assert!(pause >= 200);
            }
            assert!(changed < 60, "{id}: {changed}");
            p.env(env(day), false);
            run(&mut p, 4.0);
            assert_ne!(p.act(), Act::Sleep, "{id}");
        }
    }

    #[test]
    fn futter_wird_gefressen_und_gemerkt() {
        for s in species::ALL {
            let mut p = pet(s.id, 0.0, if s.nightly { 1.0 } else { 12.0 });
            p.feed(Some(s.likes[0]));
            run(&mut p, 14.0);
            assert!(p.snack.is_none(), "{} frisst nicht", s.id);
            assert_eq!(p.mem.tasted, vec![s.likes[0].id()]);
            assert!(p.mem.bond >= 1.5);
        }
    }

    #[test]
    fn frisst_nach_einer_stoerung_zu_ende() {
        for s in species::ALL {
            // Vor dem ersten Bissen und mitten im Kauen
            for bites in [0, 1, 3] {
                let mut p = pet(s.id, 0.0, if s.nightly { 1.0 } else { 12.0 });
                p.feed(Some(s.likes[0]));
                for _ in 0..600 {
                    if p.until - p.t < 3.0 && p.snack.as_ref().is_some_and(|f| f.bites == bites) && p.act == Act::Eat && p.t > 1.0 { break }
                    run(&mut p, 0.05);
                }
                assert!(p.snack.is_some(), "{} war schon fertig", s.id);
                p.stroke(Some((p.x, 30.0)));
                p.stroke(None);
                run(&mut p, 14.0);
                assert!(p.snack.is_none(), "{} kaut nach Bissen {bites} ewig", s.id);
            }
        }
    }

    #[test]
    fn am_ladekabel_kuschelt_es_und_lebt_dann_weiter() {
        let mut p = pet("cat", 5.0, 12.0);
        run(&mut p, 4.0);
        p.env(Env { charging: true, ..env(12.0) }, false);
        run(&mut p, 1.0);
        assert_eq!(p.act(), Act::Cuddle);
        let asleep = (0..600).filter(|_| { run(&mut p, 0.5); p.act() == Act::Cuddle }).count();
        assert!(asleep < 400, "{asleep}");
    }

    #[test]
    fn bei_musik_wird_getanzt() {
        for s in species::ALL {
            let mut p = pet(s.id, 5.0, if s.nightly { 1.0 } else { 12.0 });
            p.env(Env { music: true, ..p.env }, false);
            assert!((0..60).any(|_| { run(&mut p, 0.5); p.act() == Act::Dance }), "{}", s.id);
        }
    }

    #[test]
    fn ohne_hintergrund_bleibt_nur_das_tier() {
        for s in species::ALL {
            for hour in [2.0, 13.0] {
                let mut p = pet(s.id, 30.0, hour);
                run(&mut p, 1.0);
                p.command("bare:1");
                run(&mut p, 4.0);
                let filled = p.pixels().iter().filter(|c| **c != 0).count();
                assert!((150..1800).contains(&filled) && !p.hang, "{} {filled}", s.id);
                assert_eq!(p.pixels()[64 * 20], 0);
                p.command("bare:0");
                run(&mut p, 0.2);
                assert!(p.pixels().iter().all(|c| c >> 24 == 255));
            }
        }
    }

    #[test]
    fn der_ball_verschwindet_wieder() {
        let mut p = pet("dog", 0.0, 12.0);
        p.throw();
        run(&mut p, 5.0);
        assert_eq!(p.act(), Act::Chase);
        run(&mut p, 12.0);
        assert!(p.ball.is_none() && p.act() != Act::Chase);
    }

    #[test]
    fn vertrauen_waechst_begrenzt_am_tag_und_sinkt_nie() {
        let mut p = pet("fox", 0.0, 12.0);
        for i in 0..4000 {
            p.stroke(Some((if i % 2 == 0 { 20.0 } else { 44.0 }, 40.0)));
        }
        assert!((p.mem.bond - PER_DAY).abs() < 0.01, "{}", p.mem.bond);
        p.env(Env { now: 9000 * HOUR, day: 400, ..env(12.0) }, true);
        run(&mut p, 5.0);
        assert!(p.mem.bond >= PER_DAY);
        p.stroke(Some((20.0, 40.0)));
        p.stroke(Some((60.0, 40.0)));
        assert!(p.mem.bond > PER_DAY);
    }

    #[test]
    fn ein_fundstueck_am_tag_nach_einer_pause() {
        let start = r#"{"species":"cat","bond":30,"born":1,"seen":1}"#;
        let mut p = Pet::new(start, 3);
        p.env(env(12.0), true);
        assert_eq!(p.act(), Act::Show);
        run(&mut p, 7.0);
        assert_eq!((p.mem.finds.len(), p.mem.placed.len()), (1, 1));
        p.env(Env { now: 106 * HOUR, ..env(18.0) }, true);
        run(&mut p, 7.0);
        assert_eq!(p.mem.finds.len(), 1);
    }

    #[test]
    fn hingestellt_wird_nur_gefundenes_und_hoechstens_drei() {
        let mut p = pet("cat", 0.0, 12.0);
        p.mem.finds = vec!["star", "key", "leaf", "bell"];
        for id in ["star", "key", "leaf", "bell", "coin", "unsinn"] {
            p.command(&format!("place:{id}"));
        }
        assert_eq!(p.mem.placed, vec!["key", "leaf", "bell"]);
        p.command("place:key");
        assert_eq!(p.mem.placed.len(), 2);
        p.command("species:frog");
        p.command("name:  Quaki der allergrößte Frosch ");
        assert_eq!((p.mem.species, p.mem.name.chars().count()), ("frog", 16));
        assert_eq!(p.mem.finds.len(), 4);
    }

    #[test]
    fn gedaechtnis_haelt_und_kaputtes_stoert_nicht() {
        let mut p = pet("owl", 33.3, 1.0);
        p.mem.name = "Hedwig".into();
        p.mem.finds = vec!["star", "key"];
        p.mem.placed = vec!["key"];
        assert_eq!(Memory::from(&p.mem.json()), p.mem);
        for bad in ["", "[]", "nein", r#"{"species":5,"bond":"x","finds":[1,"star","star","weg"],"placed":["key"],"name":7}"#, r#"{"bond":-5e300,"fed":1}"#] {
            let m = Memory::from(bad);
            assert!(m.species == "bat" && m.bond >= 0.0 && m.placed.is_empty() && m.finds.len() <= 1, "{bad}");
        }
    }

    #[test]
    fn tippen_trifft_nur_das_tier_und_ein_scheues_erschrickt() {
        let mut p = pet("bunny", 0.0, 12.0);
        run(&mut p, 0.2);
        assert!(p.hit(p.x, 45.0) && !p.hit(p.x + 20.0, 45.0));
        let startled = (0..30).any(|_| { p.begin(Act::Idle, 1.0); p.pokes = (0.0, 0); p.tap(p.x, 50.0); p.act() == Act::Startle });
        assert!(startled);
    }
}
