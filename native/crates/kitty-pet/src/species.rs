//! Die Tiere als Daten: Farben, Zuhause, Vorlieben und Wesen. Gezeichnet werden sie in rig.rs.

/// Wo ein Tier zu Hause ist: bestimmt Boden und Kulisse.
#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Home {
    Meadow,
    Branch,
    Pond,
    Snow,
    Graves,
    Water,
    Cave,
    Forest,
}

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Gait {
    Walk,
    Hop,
    Waddle,
    Fly,
    Float,
}

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub enum Kind {
    Bat,
    Cat,
    Dog,
    Fox,
    Bunny,
    Hedgehog,
    Frog,
    Axolotl,
    Penguin,
    Owl,
    Dragon,
    Ghost,
}

pub struct Species {
    pub kind: Kind,
    pub id: &'static str,
    pub gait: Gait,
    pub home: Home,
    /// Fell, zweite Farbe (Bauch, Schnauze), dritte (Ohren innen, Stacheln, Schnabel).
    pub colors: [u32; 3],
    pub likes: &'static [Food],
    /// Neigungen, 1 = normal.
    pub lively: f32,
    pub sleepy: f32,
    pub shy: f32,
    pub nightly: bool,
}

macro_rules! species {
    ($($kind:ident $id:literal $gait:ident $home:ident [$a:literal $b:literal $c:literal] [$($f:ident)*] $l:literal $s:literal $y:literal $n:literal;)*) => {
        pub static ALL: &[Species] = &[$(Species { kind: Kind::$kind, id: $id, gait: Gait::$gait, home: Home::$home, colors: [$a, $b, $c],
            likes: &[$(Food::$f),*], lively: $l, sleepy: $s, shy: $y, nightly: $n }),*];
    };
}

species! {
    // Art, Gang, Zuhause, Farben, Lieblingsessen, lebhaft, schläfrig, scheu, nachtaktiv
    Bat "bat" Fly Branch [0xff9a78e8 0xffd9c8ff 0xfff08bc4] [Moth Berry] 1.0 1.0 1.4 true;
    Cat "cat" Walk Meadow [0xff8d86a8 0xffece6f5 0xfff29cb7] [Fish] 1.0 1.4 1.0 false;
    Dog "dog" Walk Meadow [0xffd79a5b 0xfffbead0 0xff8a5638] [Bone] 1.6 1.0 0.4 false;
    Fox "fox" Walk Forest [0xffee7f45 0xfffff1e2 0xff4a2c3c] [Berry Fish] 1.2 1.0 1.0 false;
    Bunny "bunny" Hop Meadow [0xffeadfe8 0xffffffff 0xfff5a3bd] [Carrot] 1.0 1.0 1.6 false;
    Hedgehog "hedgehog" Walk Forest [0xffefcfa6 0xfffbe8cd 0xff7b5a56] [Apple Berry] 0.7 1.0 1.8 true;
    Frog "frog" Hop Pond [0xff7fd08a 0xffeff8c8 0xffff8fae] [Moth] 0.8 1.0 1.0 false;
    Axolotl "axolotl" Float Water [0xfff7b1c8 0xffffdbe6 0xffe0568c] [Shrimp] 1.0 1.0 0.6 false;
    Penguin "penguin" Waddle Snow [0xff2c3046 0xfffbfaff 0xfff9b52e] [Fish Shrimp] 1.0 1.0 1.0 false;
    Owl "owl" Waddle Branch [0xffa67c5e 0xfff0ddbf 0xffefb04a] [Moth] 0.6 1.2 1.0 true;
    Dragon "dragon" Walk Cave [0xff56b8a6 0xfff6e3a6 0xffb468d8] [Chili] 1.3 1.0 0.5 false;
    Ghost "ghost" Float Graves [0xffe9e6ff 0xffffffff 0xffb9a6f2] [Cookie] 1.0 1.0 1.0 true;
}

pub fn by_id(id: &str) -> &'static Species {
    ALL.iter().find(|s| s.id == id).unwrap_or(&ALL[0])
}

macro_rules! foods {
    ($($f:ident $id:literal [$($row:literal)*];)*) => {
        #[derive(Clone, Copy, PartialEq, Eq, Debug)]
        pub enum Food { $($f),* }
        impl Food {
            pub const ALL: &'static [Food] = &[$(Food::$f),*];
            pub fn id(self) -> &'static str { match self { $(Food::$f => $id),* } }
            pub fn art(self) -> &'static [&'static str] { match self { $(Food::$f => &[$($row),*]),* } }
        }
    };
}

foods! {
    Berry "berry" ["..gg.." ".uugu." "uwuuwu" "uuvuuv" ".vuuv." "..vv.."];
    Fish "fish" [".bbb..b" "bkbbbbb" "bbbbbbd" ".ddd..d"];
    Carrot "carrot" ["g.g.." ".gg.." ".ooo." ".ood." "..od." "..o.."];
    Bone "bone" ["ww...ww" ".wwwww." "ww...ww"];
    Moth "moth" ["t.k.k.t" "tt.k.tt" "tntktnt" ".ttktt." ".t.k.t."];
    Apple "apple" ["...ng" ".rnr." "rwrrr" "rrrrd" ".rdd."];
    Shrimp "shrimp" [".ppp." "pk.pp" "...pp" ".ppp." ".p.p."];
    Chili "chili" ["g...." "grr.." ".rrr." "..rrd" "....r"];
    Cookie "cookie" [".ttt." "tkttt" "tttkt" "tkttn" ".tnn."];
}

impl Food {
    pub fn by_id(id: &str) -> Option<Food> {
        Food::ALL.iter().copied().find(|f| f.id() == id)
    }
}

/// Farben der kleinen Bilder.
pub fn ink(c: u8) -> u32 {
    match c {
        b'r' => 0xffe2436b,
        b'd' => 0xff9c2452,
        b'g' => 0xff6cc070,
        b'w' => 0xfffff4ea,
        b'b' => 0xff6fa8e8,
        b'o' => 0xfff58a3c,
        b'l' => 0xffcbbcf0,
        b'n' => 0xff8a5638,
        b'p' => 0xfff79a8c,
        b't' => 0xffd9a066,
        b'u' => 0xff8f6cf0,
        b'v' => 0xff5a3cb0,
        b'y' => 0xffffd76a,
        b's' => 0xff8f93b0,
        b'c' => 0xff7fe0e8,
        _ => 0xff241636,
    }
}
