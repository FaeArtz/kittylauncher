//! 3D für `scene(camera) { model(mesh, …) }`: Formen, Kamera, Licht. Verhalten und Zahlen wie upstream
//! Space3d.kt (MIT, Simon Schubert and contributors). Heraus kommen fertig projizierte Dreiecke, die Kotlin
//! mit Canvas.drawVertices malt. Android hat dort keinen Tiefenpuffer, darum sind sie von hinten nach vorn
//! sortiert; Modelle, die sich durchdringen, können in falscher Reihenfolge erscheinen.

use crate::eval::{R, err};
use crate::value::{Map, Value};

pub const MAX_MESH: usize = 65_536;
/** Pro Bild über JNI; mehr schafft das Handy ohnehin nicht flüssig. */
pub const MAX_SCENE: usize = 20_000;

type V3 = [f32; 3];

fn sub(a: V3, b: V3) -> V3 {
    [a[0] - b[0], a[1] - b[1], a[2] - b[2]]
}
fn cross(a: V3, b: V3) -> V3 {
    [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]]
}
fn dot(a: V3, b: V3) -> f32 {
    a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
}
fn unit(a: V3) -> Option<V3> {
    let l = dot(a, a).sqrt();
    (l > 1e-12).then(|| a.map(|x| x / l))
}

pub struct Mesh {
    pub points: Vec<V3>,
    /** Gegen den Uhrzeigersinn, von außen gesehen. */
    pub tris: Vec<[u32; 3]>,
    /** Eine Stelle im Bild (0 bis 1, v nach unten) je Ecke; leer = keine. */
    pub uvs: Vec<[[f32; 2]; 3]>,
    /** Farbe je Dreieck oder keine. */
    pub colors: Vec<Option<Value>>,
    pub smooth: bool,
    face: Vec<V3>,
    corner: std::cell::OnceCell<Vec<[V3; 3]>>,
}

impl std::fmt::Debug for Mesh {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(f, "<mesh of {} triangles>", self.tris.len())
    }
}

impl Mesh {
    fn cross_of(&self, t: usize) -> V3 {
        let [a, b, c] = self.tris[t].map(|i| self.points[i as usize]);
        cross(sub(b, a), sub(c, a))
    }

    /** Weiche Schattierung: Normale einer Ecke aus den Nachbarflächen, außer sie knicken stark ab. */
    fn corners(&self) -> &[[V3; 3]] {
        self.corner.get_or_init(|| {
            let key = |i: u32| self.points[i as usize].map(|x| (x + 0.0).to_bits());
            let mut at: std::collections::HashMap<[u32; 3], Vec<usize>> = Default::default();
            for (t, tri) in self.tris.iter().enumerate() {
                for &i in tri {
                    at.entry(key(i)).or_default().push(t);
                }
            }
            (0..self.tris.len())
                .map(|t| {
                    self.tris[t].map(|i| {
                        let mut n = [0.0; 3];
                        for &o in &at[&key(i)] {
                            if dot(self.face[o], self.face[t]) < 0.5 {
                                continue;
                            }
                            let c = self.cross_of(o);
                            for k in 0..3 {
                                n[k] += c[k];
                            }
                        }
                        unit(n).unwrap_or(self.face[t])
                    })
                })
                .collect()
        })
    }
}

#[derive(Default)]
struct Builder {
    points: Vec<V3>,
    tris: Vec<[u32; 3]>,
    uvs: Vec<[[f32; 2]; 3]>,
    colors: Vec<Option<Value>>,
}

impl Builder {
    fn point(&mut self, p: V3) -> R<u32> {
        if p.iter().any(|x| !x.is_finite()) {
            return err("a point of a mesh isn't a number");
        }
        self.points.push(p);
        Ok(self.points.len() as u32 - 1)
    }

    fn tri(&mut self, t: [i64; 3], uv: Option<[[f32; 2]; 3]>, color: Option<Value>) -> R<()> {
        if self.tris.len() >= MAX_MESH {
            return err(format!("a mesh of more than {MAX_MESH} triangles"));
        }
        if let Some(bad) = t.iter().find(|i| **i < 0 || **i >= self.points.len() as i64) {
            return err(format!("a face names point {bad}, but the mesh has {} points", self.points.len()));
        }
        self.tris.push(t.map(|i| i as u32));
        if let Some(uv) = uv {
            self.uvs.push(uv);
        }
        self.colors.push(color.filter(|c| !c.is_null()));
        Ok(())
    }

    /** `orient`: Flächen nach außen drehen (Mitte = Ursprung); `up`: nach oben. */
    fn build(self, smooth: bool, orient: bool, up: bool) -> Mesh {
        let uvs = if self.uvs.len() == self.tris.len() { self.uvs } else { Vec::new() };
        let mut m = Mesh {
            points: self.points,
            tris: self.tris,
            uvs,
            colors: self.colors,
            smooth,
            face: Vec::new(),
            corner: Default::default(),
        };
        for t in 0..m.tris.len() {
            let mut n = m.cross_of(t);
            if orient || up {
                let mid = m.tris[t].iter().fold([0.0; 3], |s: V3, i| {
                    let p = m.points[*i as usize];
                    [s[0] + p[0], s[1] + p[1], s[2] + p[2]]
                });
                if (if up { n[1] } else { dot(n, mid) }) < 0.0 {
                    m.tris[t].swap(1, 2);
                    if let Some(uv) = m.uvs.get_mut(t) {
                        uv.swap(1, 2);
                    }
                    n = n.map(|x| -x);
                }
            }
            m.face.push(unit(n).unwrap_or([0.0; 3]));
        }
        m
    }
}

fn cube() -> R<Mesh> {
    let mut b = Builder::default();
    // Mitte, rechts, oben je Seite
    let faces: [[V3; 3]; 6] = [
        [[0., 0., 1.], [1., 0., 0.], [0., 1., 0.]],
        [[0., 0., -1.], [-1., 0., 0.], [0., 1., 0.]],
        [[1., 0., 0.], [0., 0., -1.], [0., 1., 0.]],
        [[-1., 0., 0.], [0., 0., 1.], [0., 1., 0.]],
        [[0., 1., 0.], [1., 0., 0.], [0., 0., -1.]],
        [[0., -1., 0.], [1., 0., 0.], [0., 0., 1.]],
    ];
    for [m, r, u] in faces {
        let mut c = |x: f32, y: f32| b.point(std::array::from_fn(|i| (m[i] + x * r[i] + y * u[i]) / 2.0)).map(i64::from);
        let (bl, br, tr, tl) = (c(-1., -1.)?, c(1., -1.)?, c(1., 1.)?, c(-1., 1.)?);
        b.tri([bl, br, tr], Some([[0., 1.], [1., 1.], [1., 0.]]), None)?;
        b.tri([bl, tr, tl], Some([[0., 1.], [1., 0.], [0., 0.]]), None)?;
    }
    Ok(b.build(false, true, false))
}

fn grid(b: &mut Builder, rows: usize, cols: usize, color: impl Fn(usize, usize) -> Option<Value>) -> R<()> {
    for i in 0..rows {
        for j in 0..cols {
            let a = (i * (cols + 1) + j) as i64;
            let (below, across) = (a + cols as i64 + 1, a + cols as i64 + 2);
            b.tri([a, below, across], Some([[0., 0.], [0., 1.], [1., 1.]]), color(i, j))?;
            b.tri([a, across, a + 1], Some([[0., 0.], [1., 1.], [1., 0.]]), color(i, j))?;
        }
    }
    Ok(())
}

fn plane(n: usize) -> R<Mesh> {
    let mut b = Builder::default();
    for i in 0..=n {
        for j in 0..=n {
            b.point([j as f32 / n as f32 - 0.5, 0.0, i as f32 / n as f32 - 0.5])?;
        }
    }
    grid(&mut b, n, n, |_, _| None)?;
    Ok(b.build(false, false, true))
}

fn sphere(n: usize) -> R<Mesh> {
    let mut b = Builder::default();
    let rings = (n / 2).max(2);
    for i in 0..=rings {
        let th = std::f32::consts::PI * i as f32 / rings as f32;
        for j in 0..=n {
            // letzte Spalte genau auf die erste, sonst bleibt beim weichen Schattieren eine Naht
            let ph = std::f32::consts::TAU * (j % n) as f32 / n as f32;
            // an den Polen exakt 0, aus demselben Grund
            let s = if i == 0 || i == rings { 0.0 } else { th.sin() };
            b.point([s * ph.cos() / 2.0, th.cos() / 2.0, s * ph.sin() / 2.0])?;
        }
    }
    for i in 0..rings {
        for j in 0..n {
            let a = (i * (n + 1) + j) as i64;
            let (d, bb, c) = (a + 1, a + n as i64 + 1, a + n as i64 + 2);
            let (u0, u1) = (j as f32 / n as f32, (j + 1) as f32 / n as f32);
            let (v0, v1) = (i as f32 / rings as f32, (i + 1) as f32 / rings as f32);
            if i < rings - 1 {
                b.tri([a, bb, c], Some([[u0, v0], [u0, v1], [u1, v1]]), None)?;
            }
            if i > 0 {
                b.tri([a, c, d], Some([[u0, v0], [u1, v1], [u1, v0]]), None)?;
            }
        }
    }
    Ok(b.build(true, true, false))
}

fn cylinder(n: usize, cone: bool) -> R<Mesh> {
    let mut b = Builder::default();
    let angle = |j: usize| std::f32::consts::TAU * (j % n) as f32 / n as f32;
    let ring = |b: &mut Builder, y: f32| -> R<Vec<i64>> {
        (0..=n).map(|j| b.point([angle(j).cos() / 2.0, y, angle(j).sin() / 2.0]).map(i64::from)).collect()
    };
    let bottom = ring(&mut b, -0.5)?;
    let top = if cone { Vec::new() } else { ring(&mut b, 0.5)? };
    for j in 0..n {
        let (u0, u1) = (j as f32 / n as f32, (j + 1) as f32 / n as f32);
        if cone {
            let tip = b.point([0.0, 0.5, 0.0])?.into();
            b.tri([bottom[j], tip, bottom[j + 1]], Some([[u0, 1.], [(u0 + u1) / 2., 0.], [u1, 1.]]), None)?;
        } else {
            b.tri([bottom[j], top[j], top[j + 1]], Some([[u0, 1.], [u0, 0.], [u1, 0.]]), None)?;
            b.tri([bottom[j], top[j + 1], bottom[j + 1]], Some([[u0, 1.], [u1, 0.], [u1, 1.]]), None)?;
        }
    }
    for &y in if cone { &[-0.5][..] } else { &[-0.5, 0.5][..] } {
        let c = b.point([0.0, y, 0.0])?.into();
        let r = ring(&mut b, y)?;
        let uv = |j: usize| [0.5 + angle(j).cos() / 2.0, 0.5 + angle(j).sin() / 2.0];
        for j in 0..n {
            b.tri([c, r[j], r[j + 1]], Some([[0.5, 0.5], uv(j), uv(j + 1)]), None)?;
        }
    }
    Ok(b.build(true, true, false))
}

fn items(v: &Value) -> Option<&[Value]> {
    match v {
        Value::List(l) => Some(l),
        _ => None,
    }
}

fn terrain(heights: &Value, colors: &Value) -> R<Mesh> {
    let rows: Vec<&[Value]> = match items(heights).map(|l| l.iter().map(items).collect::<Option<Vec<_>>>()) {
        Some(Some(r)) => r,
        _ => return err("terrain takes rows of heights, like [[0, 1], [1, 2]]"),
    };
    if rows.len() < 2 || rows[0].len() < 2 || rows.iter().any(|r| r.len() != rows[0].len()) {
        return err("terrain takes at least two rows of the same length, two or more heights each");
    }
    let (r, c) = (rows.len(), rows[0].len());
    let mut b = Builder::default();
    for (i, row) in rows.iter().enumerate() {
        for (j, h) in row.iter().enumerate() {
            b.point([j as f32 - (c - 1) as f32 / 2.0, h.num().unwrap_or(0.0) as f32, i as f32 - (r - 1) as f32 / 2.0])?;
        }
    }
    let cells = items(colors);
    grid(&mut b, r - 1, c - 1, |i, j| cells?.get(i).and_then(items)?.get(j).cloned())?;
    Ok(b.build(true, false, true))
}

/** Punkte als `[x, y, z]` oder `{x, y, z}`. */
pub fn numbers(v: &Value) -> Vec<f64> {
    match v {
        Value::List(l) => l.iter().map(|x| x.num().unwrap_or(0.0)).collect(),
        Value::Map(m) => ["x", "y", "z"].iter().filter_map(|k| m.get(k)).map(|x| x.num().unwrap_or(0.0)).collect(),
        _ => Vec::new(),
    }
}

/** Fehlende Teile sind `d`; eine einzelne Zahl gilt für alle drei. */
pub fn vec3(v: Option<&Value>, d: V3) -> V3 {
    let mut out = d;
    match v {
        None | Some(Value::Null) => {}
        Some(Value::List(l)) => {
            for (o, x) in out.iter_mut().zip(l.iter()) {
                *o = x.num().map_or(*o, |n| n as f32);
            }
        }
        Some(Value::Map(m)) => {
            for (o, k) in out.iter_mut().zip(["x", "y", "z"]) {
                *o = m.get(k).and_then(Value::num).map_or(*o, |n| n as f32);
            }
        }
        Some(x) => {
            if let Some(n) = x.num() {
                out = [n as f32; 3];
            }
        }
    }
    out
}

fn mesh(points: &Value, faces: &Value, colors: &Value) -> R<Mesh> {
    let mut b = Builder::default();
    let Some(ps) = items(points) else {
        return err("mesh takes a list of points, like [[0, 0, 0], [1, 0, 0], [0, 1, 0]]");
    };
    for p in ps {
        b.point(vec3(Some(p), [0.0; 3]))?;
    }
    let Some(fs) = items(faces) else {
        return err("mesh takes a list of faces, like [[0, 1, 2]]");
    };
    for (i, f) in fs.iter().enumerate() {
        let idx: Vec<i64> = numbers(f).into_iter().map(|x| x as i64).collect();
        let color = items(colors).and_then(|c| c.get(i)).cloned();
        for k in 1..idx.len().saturating_sub(1) {
            b.tri([idx[0], idx[k], idx[k + 1]], None, color.clone())?;
        }
    }
    Ok(b.build(false, false, false))
}

/** Wavefront OBJ: `v`, `vt`, `f`, `usemtl`, `s`. */
fn parse_obj(text: &str, materials: &Value) -> R<Mesh> {
    let mut b = Builder::default();
    let mut vt: Vec<[f32; 2]> = Vec::new();
    let (mut color, mut smooth) = (None, false);
    type Face = (Vec<i64>, Option<Vec<i64>>, Option<Value>);
    let mut faces: Vec<Face> = Vec::new();
    for line in text.lines() {
        let mut parts = line.split_whitespace();
        let Some(word) = parts.next() else { continue };
        let mut f = || parts.next().and_then(|x| x.parse::<f32>().ok()).unwrap_or(0.0);
        match word {
            "v" => {
                let p = [f(), f(), f()];
                b.point(p)?;
            }
            "vt" => {
                let p = [f(), 1.0 - f()];
                vt.push(p);
            }
            "usemtl" => {
                color = match (materials, parts.next()) {
                    (Value::Map(m), Some(n)) => m.get(n).cloned(),
                    _ => None,
                }
            }
            "s" => smooth |= parts.next().is_some_and(|x| x != "off" && x != "0"),
            "f" => {
                let (mut pts, mut tex) = (Vec::new(), Some(Vec::new()));
                for c in parts {
                    let mut bits = c.split('/');
                    let Some(p) = bits.next().and_then(|x| x.parse::<i64>().ok()) else {
                        return err(format!("parseObj: a face corner '{c}' isn't a point number"));
                    };
                    pts.push(if p < 0 { b.points.len() as i64 + p } else { p - 1 });
                    match bits.next().and_then(|x| x.parse::<i64>().ok()) {
                        Some(t) => {
                            if let Some(x) = &mut tex {
                                x.push(if t < 0 { vt.len() as i64 + t } else { t - 1 });
                            }
                        }
                        None => tex = None,
                    }
                }
                if pts.len() >= 3 {
                    faces.push((pts, tex, color.clone()));
                }
            }
            _ => {}
        }
    }
    let textured = faces.iter().all(|f| f.1.is_some());
    for (p, tex, color) in faces {
        for k in 1..p.len() - 1 {
            let at = [0, k, k + 1];
            let uv = tex.as_ref().filter(|_| textured).map(|t| at.map(|i| vt.get(t[i] as usize).copied().unwrap_or([0.0, 1.0])));
            b.tri(at.map(|i| p[i]), uv, color.clone())?;
        }
    }
    Ok(b.build(smooth, false, false))
}

/** Dreht um z, dann x, dann y: `[pitch, heading, roll]` in Grad. */
fn rotation(turn: V3) -> [V3; 3] {
    let [(sx, cx), (sy, cy), (sz, cz)] = turn.map(|d| d.to_radians().sin_cos());
    [
        [cy * cz + sy * sx * sz, -cy * sz + sy * sx * cz, sy * cx],
        [cx * sz, cx * cz, -sx],
        [-sy * cz + cy * sx * sz, sy * sz + cy * sx * cz, cy * cx],
    ]
}

pub struct Camera {
    eye: V3,
    right: V3,
    up: V3,
    ahead: V3,
    fov: f32,
    near: f32,
    far: f32,
}

impl Camera {
    pub fn of(v: &Value) -> Camera {
        let empty = Map::new();
        let m = if let Value::Map(m) = v { m } else { &empty };
        let num = |k: &str, d: f64| m.get(k).and_then(Value::num).unwrap_or(d) as f32;
        let eye = vec3(m.get("eye"), [0.0, 0.0, if m.get("eye").is_none() { 5.0 } else { 0.0 }]);
        let look = vec3(m.get("look"), [0.0; 3]);
        let up = vec3(m.get("up"), if m.get("up").is_none() { [0.0, 1.0, 0.0] } else { [0.0; 3] });
        let ahead = unit(sub(look, eye)).unwrap_or([0.0, 0.0, -1.0]);
        let right = unit(cross(ahead, up)).unwrap_or_else(|| {
            // genau nach oben oder unten geschaut
            let other = if ahead[0].abs() < 0.9 { [0.0, -ahead[2], ahead[1]] } else { [ahead[2], 0.0, -ahead[0]] };
            unit(other).unwrap_or([1.0, 0.0, 0.0])
        });
        let near = num("near", 0.1).max(0.001);
        Camera {
            eye,
            right,
            up: cross(right, ahead),
            ahead,
            fov: num("fov", 60.0).clamp(1.0, 170.0),
            near,
            far: num("far", 1000.0).max(near * 2.0),
        }
    }

    fn focal(&self, h: f32) -> f32 {
        h / 2.0 / (self.fov / 2.0).to_radians().tan()
    }

    /** In Kamera-Richtungen: rechts, hoch, voraus. */
    fn turn(&self, v: V3) -> V3 {
        [dot(v, self.right), dot(v, self.up), dot(v, self.ahead)]
    }

    pub fn project(&self, p: V3, w: f32, h: f32) -> Option<V3> {
        let [x, y, d] = self.turn(sub(p, self.eye));
        let s = self.focal(h) / d;
        (d >= self.near).then_some([w / 2.0 + x * s, h / 2.0 - y * s, d])
    }
}

#[derive(Clone, Copy)]
struct Vert {
    /** Kamera-Koordinaten. */
    p: V3,
    /** r, g, b, a in 0 bis 255. */
    c: [f32; 4],
    uv: [f32; 2],
}

struct Tri {
    v: [Vert; 3],
    depth: f32,
    texture: usize,
}

pub struct Model<'m> {
    pub mesh: &'m Mesh,
    pub at: V3,
    pub turn: V3,
    pub scale: V3,
    pub color: u32,
    /** Farbe je Dreieck, schon aufgelöst. */
    pub colors: Vec<Option<u32>>,
    pub ambient: Option<f32>,
    pub smooth: bool,
    pub two_sided: bool,
    /** Bild-Quelle wie bei `Image`. */
    pub image: Option<String>,
}

pub struct Scene {
    cam: Camera,
    w: f32,
    h: f32,
    light: V3,
    ambient: f32,
    fog: Option<u32>,
    tris: Vec<Tri>,
    images: Vec<String>,
}

/** Aufeinanderfolgende Dreiecke mit demselben Bild. */
pub struct Batch {
    pub image: Option<String>,
    pub xy: Vec<f32>,
    pub uv: Vec<f32>,
    pub argb: Vec<u32>,
}

fn rgba(c: u32) -> [f32; 4] {
    [(c >> 16) & 0xff, (c >> 8) & 0xff, c & 0xff, c >> 24].map(|x| x as f32)
}

impl Scene {
    pub fn new(cam: Camera, w: f32, h: f32, light: V3, ambient: f32, fog: Option<u32>) -> Scene {
        let light = cam.turn(unit(light).unwrap_or([0.0; 3]));
        Scene {
            cam,
            w,
            h,
            light,
            ambient: ambient.clamp(0.0, 1.0),
            fog,
            tris: Vec::new(),
            images: Vec::new(),
        }
    }

    pub fn add(&mut self, m: Model) -> R<()> {
        let ty = self.h / 2.0 / self.cam.focal(self.h);
        let tx = ty * self.w / self.h.max(1e-6);
        let amb = m.ambient.map_or(self.ambient, |a| a.clamp(0.0, 1.0));
        let rot = rotation(m.turn);
        let spin = |v: V3| rot.map(|r| dot(r, v));
        let world = |p: V3| {
            let q = spin(std::array::from_fn(|i| p[i] * m.scale[i]));
            self.cam.turn(std::array::from_fn(|i| q[i] + m.at[i] - self.cam.eye[i]))
        };
        // Normalen gehen mit dem Kehrwert der Streckung mit
        let inv = m.scale.map(|s| if s != 0.0 { 1.0 / s } else { 0.0 });
        // eine gespiegelte Form dreht den Umlaufsinn; ihre Normalen stimmen durch `inv` schon
        let normal = |n: V3| unit(self.cam.turn(spin(std::array::from_fn(|i| n[i] * inv[i])))).unwrap_or([0.0; 3]);
        let points: Vec<V3> = m.mesh.points.iter().map(|p| world(*p)).collect();
        let texture = match m.image.filter(|_| !m.mesh.uvs.is_empty()) {
            None => 0,
            Some(s) => match self.images.iter().position(|x| *x == s) {
                Some(i) => i + 1,
                None => {
                    self.images.push(s);
                    self.images.len()
                }
            },
        };
        let (near, far) = (self.cam.near, self.cam.far);
        let soft = m.smooth.then(|| m.mesh.corners());
        let fog = self.fog.map(rgba);
        let mut out = Vec::new();
        for (t, tri) in m.mesh.tris.iter().enumerate() {
            let p = tri.map(|i| points[i as usize]);
            let all = |f: &dyn Fn(V3) -> bool| p.iter().all(|q| f(*q));
            if all(&|q| q[2] < near)
                || all(&|q| q[2] > far)
                || all(&|q| q[0] > tx * q[2])
                || all(&|q| -q[0] > tx * q[2])
                || all(&|q| q[1] > ty * q[2])
                || all(&|q| -q[1] > ty * q[2])
            {
                continue;
            }
            let n = normal(m.mesh.face[t]);
            let back = dot(n, p[0]) >= 0.0;
            if back && !m.two_sided {
                continue;
            }
            let flip = if back { -1.0 } else { 1.0 };
            let base = rgba(m.colors.get(t).copied().flatten().unwrap_or(m.color));
            let v: [Vert; 3] = std::array::from_fn(|k| {
                let n = soft.map_or(n, |s| normal(s[t][k]));
                let lit = amb + (1.0 - amb) * (dot(n, self.light) * flip).max(0.0);
                let mut c = [base[0] * lit, base[1] * lit, base[2] * lit, base[3]];
                if let Some(f) = fog {
                    let a = ((p[k][2] - far / 2.0) / (far / 2.0)).clamp(0.0, 1.0);
                    for i in 0..3 {
                        c[i] += (f[i] - c[i]) * a;
                    }
                }
                Vert { p: p[k], c, uv: m.mesh.uvs.get(t).map_or([0.0; 2], |u| u[k]) }
            });
            // An der Kamera abschneiden, sonst klappen Punkte hinter ihr nach vorn
            let mut poly: Vec<Vert> = Vec::with_capacity(4);
            for k in 0..3 {
                let (a, b) = (v[k], v[(k + 1) % 3]);
                if a.p[2] >= near {
                    poly.push(a);
                }
                if (a.p[2] >= near) != (b.p[2] >= near) {
                    let s = (near - a.p[2]) / (b.p[2] - a.p[2]);
                    let mix = |x: f32, y: f32| x + (y - x) * s;
                    poly.push(Vert {
                        p: std::array::from_fn(|i| mix(a.p[i], b.p[i])),
                        c: std::array::from_fn(|i| mix(a.c[i], b.c[i])),
                        uv: std::array::from_fn(|i| mix(a.uv[i], b.uv[i])),
                    });
                }
            }
            for k in 1..poly.len().saturating_sub(1) {
                let v = [poly[0], poly[k], poly[k + 1]];
                out.push(Tri { v, depth: v.iter().map(|x| x.p[2]).sum(), texture });
            }
        }
        self.tris.append(&mut out);
        if self.tris.len() > MAX_SCENE {
            return err(format!("more than {MAX_SCENE} triangles in one scene"));
        }
        Ok(())
    }

    pub fn finish(mut self) -> Vec<Batch> {
        self.tris.sort_by(|a, b| b.depth.total_cmp(&a.depth));
        let focal = self.cam.focal(self.h);
        let mut out: Vec<Batch> = Vec::new();
        let mut last = usize::MAX;
        for t in &self.tris {
            if t.texture != last {
                last = t.texture;
                let image = t.texture.checked_sub(1).map(|i| self.images[i].clone());
                out.push(Batch { image, xy: Vec::new(), uv: Vec::new(), argb: Vec::new() });
            }
            let Some(b) = out.last_mut() else { continue };
            for v in &t.v {
                let s = focal / v.p[2];
                b.xy.extend([self.w / 2.0 + v.p[0] * s, self.h / 2.0 - v.p[1] * s]);
                if b.image.is_some() {
                    b.uv.extend(v.uv);
                }
                let [r, g, bl, a] = v.c.map(|x| (x + 0.5).clamp(0.0, 255.0) as u32);
                b.argb.push((a << 24) | (r << 16) | (g << 8) | bl);
            }
        }
        out
    }
}

pub fn arity(name: &str) -> Option<(usize, usize)> {
    Some(match name {
        "cube" => (0, 0),
        "sphere" | "cylinder" | "cone" | "plane" => (0, 1),
        "terrain" | "parseObj" => (1, 2),
        "mesh" => (2, 3),
        "project" => (4, 4),
        "turn" | "dot" | "cross" => (2, 2),
        "norm" => (1, 1),
        "dist" => (1, 2),
        _ => return None,
    })
}

type Cached = (String, Vec<Value>, Value);

thread_local! {
    /** Eine Form in einem `let` wird bei jedem Render neu verlangt: die letzten paar merken. */
    static CACHE: std::cell::RefCell<Vec<Cached>> = const { std::cell::RefCell::new(Vec::new()) };
}

pub fn call(name: &str, a: &[Value]) -> R<Value> {
    let null = Value::Null;
    let at = |i: usize| a.get(i).unwrap_or(&null);
    let v3 = |v: V3| Value::list(v.iter().map(|x| Value::Num(*x as f64)).collect());
    let made = matches!(name, "cube" | "sphere" | "cylinder" | "cone" | "plane" | "terrain" | "mesh" | "parseObj");
    if made {
        // Eine Datei, die noch lädt, ist noch keine Form
        if matches!(name, "terrain" | "mesh" | "parseObj") && at(0).is_null() {
            return Ok(Value::Null);
        }
        if let Some(v) = CACHE.with_borrow(|c| c.iter().find(|(n, k, _)| n == name && k == a).map(|x| x.2.clone())) {
            return Ok(v);
        }
        let seg = |d: usize| at(0).num().map_or(d, |x| x as usize);
        let m = match name {
            "cube" => cube()?,
            "sphere" => sphere(seg(16).clamp(3, 128))?,
            "cylinder" => cylinder(seg(16).clamp(3, 128), false)?,
            "cone" => cylinder(seg(16).clamp(3, 128), true)?,
            "plane" => plane(seg(1).clamp(1, 128))?,
            "terrain" => terrain(at(0), at(1))?,
            "mesh" => mesh(at(0), at(1), at(2))?,
            _ => parse_obj(&at(0).to_string(), at(1))?,
        };
        let v = Value::Mesh(std::rc::Rc::new(m));
        CACHE.with_borrow_mut(|c| {
            if c.len() >= 16 {
                c.remove(0);
            }
            c.push((name.into(), a.to_vec(), v.clone()));
        });
        return Ok(v);
    }
    let (x, y) = (numbers(at(0)), numbers(at(1)));
    let get = |v: &[f64], i: usize| v.get(i).copied().unwrap_or(0.0);
    Ok(match name {
        "project" => {
            let f = |i: usize| at(i).num().unwrap_or(0.0) as f32;
            match Camera::of(at(1)).project(vec3(a.first(), [0.0; 3]), f(2), f(3)) {
                None => Value::Null,
                Some(p) => Value::map(["x", "y", "depth"].iter().zip(p).map(|(k, v)| ((*k).into(), Value::Num(v as f64))).collect()),
            }
        }
        "turn" => {
            let v = vec3(a.first(), [0.0; 3]);
            v3(rotation(vec3(a.get(1), [0.0; 3])).map(|r| dot(r, v)))
        }
        "dot" => Value::Num(x.iter().enumerate().map(|(i, v)| v * get(&y, i)).sum()),
        "cross" => {
            let c = |i: usize, j: usize| Value::Num(get(&x, i) * get(&y, j) - get(&x, j) * get(&y, i));
            Value::list(vec![c(1, 2), c(2, 0), c(0, 1)])
        }
        "norm" => {
            let l = x.iter().map(|v| v * v).sum::<f64>().sqrt();
            Value::list(x.iter().map(|v| Value::Num(if l == 0.0 { *v } else { v / l })).collect())
        }
        "dist" => Value::Num((0..x.len().max(y.len())).map(|i| (get(&x, i) - get(&y, i)).powi(2)).sum::<f64>().sqrt()),
        _ => return err(format!("unknown function '{name}'")),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn m(name: &str, a: &[Value]) -> std::rc::Rc<Mesh> {
        match call(name, a) {
            Ok(Value::Mesh(m)) => m,
            other => panic!("{name}: {other:?}"),
        }
    }

    fn scene(mesh: &Mesh, at: V3, scale: V3) -> Vec<Batch> {
        let mut s = Scene::new(Camera::of(&Value::Null), 100.0, 100.0, [0.4, 1.0, 0.6], 0.35, None);
        let model = Model { mesh, at, turn: [0.0; 3], scale, color: 0xffffffff, colors: vec![], ambient: None, smooth: mesh.smooth, two_sided: false, image: None };
        assert!(s.add(model).is_ok());
        s.finish()
    }

    #[test]
    fn formen_zeigen_nach_aussen() {
        for (name, tris) in [("cube", 12), ("sphere", 16 * 14), ("cylinder", 64), ("cone", 32)] {
            let m = m(name, &[]);
            assert_eq!(m.tris.len(), tris, "{name}");
            for t in 0..m.tris.len() {
                assert!(dot(m.face[t], m.points[m.tris[t][0] as usize]) > 0.0, "{name} {t}");
            }
        }
        assert!(m("plane", &[Value::Num(4.0)]).face.iter().all(|n| n[1] > 0.99));
    }

    #[test]
    fn nur_die_vorderseite_eines_wuerfels() {
        // genau von vorn: eine Seite, zwei Dreiecke, mittig
        let b = scene(&m("cube", &[]), [0.0; 3], [1.0; 3]);
        assert_eq!(b.len(), 1);
        assert_eq!(b[0].argb.len(), 6);
        let (lo, hi) = b[0].xy.iter().fold((f32::MAX, f32::MIN), |(l, h), x| (l.min(*x), h.max(*x)));
        // halbe Kante 0.5 in Tiefe 4.5 bei fov 60
        let want = 0.5 / 4.5 * 50.0 / 30f32.to_radians().tan();
        assert!((hi - 50.0 - want).abs() < 0.01 && (50.0 - lo - want).abs() < 0.01, "{lo} {hi}");
        // gespiegelt gestreckt bleibt dieselbe Seite vorn
        assert_eq!(scene(&m("cube", &[]), [0.0; 3], [-1.0, 1.0, 1.0])[0].argb.len(), 6);
    }

    #[test]
    fn hinter_der_kamera_und_mittendrin() {
        assert!(scene(&m("cube", &[]), [0.0, 0.0, 9.0], [1.0; 3]).is_empty());
        // Boden unter und hinter der Kamera: wird abgeschnitten, alles bleibt endlich
        let b = scene(&m("plane", &[]), [0.0, -1.0, 0.0], [50.0; 3]);
        assert!(!b.is_empty() && b[0].xy.iter().all(|x| x.is_finite()));
    }

    #[test]
    fn hinten_zuerst() {
        let c = m("cube", &[]);
        let mut s = Scene::new(Camera::of(&Value::Null), 100.0, 100.0, [0.0, 0.0, 1.0], 1.0, None);
        for (z, color) in [(0.0, 0xff0000ff), (-3.0, 0xffff0000)] {
            let r = s.add(Model { mesh: &c, at: [0.0, 0.0, z], turn: [0.0; 3], scale: [1.0; 3], color, colors: vec![], ambient: None, smooth: false, two_sided: false, image: None });
            assert!(r.is_ok());
        }
        let b = s.finish();
        assert_eq!((b[0].argb[0], b[0].argb[6]), (0xffff0000, 0xff0000ff));
    }

    #[test]
    fn obj_mit_bildstellen_und_farbe() {
        let mats = Value::map([("rot".into(), Value::str("#ff0000"))].into_iter().collect());
        let m = m("parseObj", &[Value::str("v 0 0 0\nv 1 0 0\nv 1 1 0\nv 0 1 0\nvt 0 0\nvt 1 1\nusemtl rot\nf 1/1 2/2 3/2 -1/1\n"), mats]);
        assert_eq!(m.tris, vec![[0, 1, 2], [0, 2, 3]]);
        assert_eq!(m.uvs[0][0], [0.0, 1.0]);
        assert_eq!(m.colors[1], Some(Value::str("#ff0000")));
        assert!(call("parseObj", &[Value::str("v 0 0 0\nf 1 2 3")]).is_err());
        assert!(matches!(call("parseObj", &[Value::Null]), Ok(Value::Null)));
    }

    #[test]
    fn rechnen_mit_punkten() {
        let l = |v: &[f64]| Value::list(v.iter().map(|x| Value::Num(*x)).collect());
        assert_eq!(call("dist", &[l(&[3.0, 4.0])]).ok(), Some(Value::Num(5.0)));
        assert_eq!(call("cross", &[l(&[1.0, 0.0, 0.0]), l(&[0.0, 1.0, 0.0])]).ok(), Some(l(&[0.0, 0.0, 1.0])));
        let Ok(Value::List(t)) = call("turn", &[l(&[0.0, 0.0, 1.0]), l(&[0.0, 90.0, 0.0])]) else { panic!() };
        assert!((t[0].num().unwrap_or(0.0) - 1.0).abs() < 1e-6, "+z zeigt nach 90° nach +x");
    }
}
