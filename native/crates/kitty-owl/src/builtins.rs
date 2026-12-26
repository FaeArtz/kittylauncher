//! Die eingebauten Funktionen, Verhalten wie upstream Builtins.kt.

use base64::Engine;

use crate::eval::{Arg, Ev, R, compare, err, member};
use crate::search;
use crate::time;
use crate::value::{Color, Gradient, Map, Value, parse_hex};

pub const MAX_LIST: usize = 1000;

/** Aktionen (terminal, run, url …) gehören in Handler; hier ein klarer Fehler statt "unknown function". */
pub const ACTIONS: &[&str] = &[
    "terminal",
    "app",
    "run",
    "post",
    "url",
    "launcher",
    "refresh",
    "media",
    "androidApp",
    "copy",
    "notify",
    "volume",
    "notification",
    "screen",
    "close",
    "torch",
    "dnd",
    "share",
    "haptic",
    "sound",
    "open",
    "ask",
    "appAction",
    "workApps",
    "shortcuts",
    "send",
    "pressKey",
    "typeText",
    "latch",
    "settings",
    "pickImages",
    "pickImage",
    "speech",
    "web",
    "location",
    "steps",
    "airpods",
    "calendar",
    "calls",
    "paste",
    "sms",
];

struct A<'e, 'a> {
    ev: &'e Ev<'a>,
    args: Vec<Arg<'e>>,
}

impl<'e> A<'e, '_> {
    fn len(&self) -> usize {
        self.args.len()
    }
    fn v(&self, i: usize) -> Value {
        match self.args.get(i) {
            Some(Arg::V(v)) => v.clone(),
            _ => Value::Null,
        }
    }
    fn num(&self, i: usize) -> f64 {
        self.v(i).num().unwrap_or(0.0)
    }
    fn num_or(&self, i: usize, d: f64) -> f64 {
        if i < self.len() {
            self.v(i).num().unwrap_or(d)
        } else {
            d
        }
    }
    fn int(&self, i: usize, d: i64) -> i64 {
        if i < self.len() {
            self.v(i).num().map_or(d, |x| x as i64)
        } else {
            d
        }
    }
    fn s(&self, i: usize) -> String {
        match self.v(i) {
            Value::Null => String::new(),
            v => v.to_string(),
        }
    }
    fn list(&self, i: usize) -> Vec<Value> {
        match self.v(i) {
            Value::List(l) => (*l).clone(),
            Value::Map(m) => m.iter().map(|(_, v)| v.clone()).collect(),
            Value::Null => Vec::new(),
            v => vec![v],
        }
    }
    fn f(&self, i: usize) -> R<&Arg<'e>> {
        match self.args.get(i) {
            Some(f @ Arg::F(..)) => Ok(f),
            _ => err(format!("argument {} must be a function like x => x.name", i + 1)),
        }
    }
    fn call(&self, f: &Arg, args: &[Value]) -> R<Value> {
        self.ev.apply(f, args)
    }
}

fn lst(mut v: Vec<Value>) -> Value {
    v.truncate(MAX_LIST);
    Value::list(v)
}

fn n(x: f64) -> Value {
    Value::Num(x)
}

fn s(x: impl Into<std::rc::Rc<str>>) -> Value {
    Value::Str(x.into())
}

fn b(x: bool) -> Value {
    Value::Bool(x)
}

pub fn entries(m: &Map) -> Vec<Value> {
    m.iter()
        .map(|(k, v)| {
            let mut e = Map::new();
            e.insert("key", Value::str(k));
            e.insert("value", v.clone());
            Value::map(e)
        })
        .collect()
}

/** Was `for` durchläuft: Listen, und Maps als {key, value}. */
pub fn iterable(v: &Value) -> Vec<Value> {
    let mut out = match v {
        Value::List(l) => (**l).clone(),
        Value::Map(m) => entries(m),
        _ => Vec::new(),
    };
    out.truncate(MAX_LIST);
    out
}

/** Stelligkeit: (min, max). Unbekannt = None. */
fn arity(name: &str) -> Option<(usize, usize)> {
    Some(match name {
        "min" | "max" | "hash" | "merge" => (1, 16),
        "clamp" | "lerp" | "replace" | "set" | "reduce" | "scan" | "mix" => (3, 3),
        "round" | "num" | "join" | "count" | "sum" | "avg" | "flatten" | "shuffle" | "weatherIcon" | "spring"
        | "tween" | "fmtNum" => (if matches!(name, "spring" | "tween") { 0 } else { 1 }, 2),
        "floor" | "ceil" | "abs" | "sqrt" | "sin" | "cos" | "tan" | "rad" | "deg" | "sign" | "asin" | "acos"
        | "int" | "str" | "len" | "trim" | "upper" | "lower" | "capitalize" | "lines" | "words" | "sh" | "enc"
        | "fmtBytes" | "fmtDuration" | "parseJson" | "toBase64" | "fromBase64" | "sort" | "reverse" | "first"
        | "last" | "unique" | "keys" | "values" | "entries" | "toJson" => (1, 1),
        "pow" | "atan2" | "split" | "startsWith" | "endsWith" | "contains" | "fixed" | "fmtAgo" | "match"
        | "matchAll" | "map" | "filter" | "find" | "any" | "all" | "sortBy" | "take" | "drop" | "indexOf" | "chunk"
        | "rank" | "strongMatch" | "remove" | "groupBy" | "alpha" => (2, 2),
        "sub" | "pad" | "get" => (2, 3),
        "range" => (1, 3),
        "fmtTime" => (2, 4),
        "parseTime" => (1, 3),
        "random" => (0, 2),
        "lang" => (0, 0),
        "rgb" | "hsl" => (3, 4),
        "linear" => (5, 5),
        "radial" => (4, 4),
        _ => return crate::space3d::arity(name),
    })
}

/** Gibt null zurück, wenn das erste Argument null ist (upstream: Builtin.strict()). */
fn strict(name: &str) -> bool {
    matches!(
        name,
        "round"
            | "floor"
            | "ceil"
            | "abs"
            | "sqrt"
            | "sin"
            | "cos"
            | "tan"
            | "rad"
            | "deg"
            | "sign"
            | "asin"
            | "acos"
            | "pow"
            | "int"
            | "capitalize"
            | "pad"
            | "fixed"
            | "fmtBytes"
            | "fmtDuration"
            | "fmtTime"
            | "parseTime"
            | "fmtAgo"
            | "fmtNum"
    )
}

/// Abkürzung für das, was Zeichnungen hundertfach je Bild rufen: sonst wird der Name mit jeder Funktion verglichen.
/// Nur der gewöhnliche Fall; alles andere (null, falsche Anzahl) entscheidet [call].
fn quick(name: &str, args: &[Arg]) -> Option<Value> {
    if let [Arg::V(v)] = args {
        if name == "len" {
            return if let Value::List(l) = v { Some(n(l.len() as f64)) } else { None };
        }
        let Value::Num(x) = v else { return None };
        return Some(n(match name {
            "floor" => x.floor(),
            "ceil" => x.ceil(),
            "abs" => x.abs(),
            "sin" => x.sin(),
            "cos" => x.cos(),
            "sqrt" => x.sqrt(),
            _ => return None,
        }));
    }
    if name == "hash" && !args.is_empty() && args.len() <= 16 {
        return Some(n(hash_of(args.iter().map(|x| if let Arg::V(v) = x { v } else { &Value::Null }))));
    }
    if let [Arg::V(Value::Num(x)), Arg::V(Value::Num(y))] = args {
        return match name {
            "min" => Some(n(x.min(*y))),
            "max" => Some(n(x.max(*y))),
            _ => None,
        };
    }
    None
}

pub fn call<'e>(ev: &'e Ev<'_>, name: &str, args: Vec<Arg<'e>>) -> R<Value> {
    if let Some(v) = quick(name, &args) {
        return Ok(v);
    }
    let Some((lo, hi)) = arity(name) else {
        if ACTIONS.contains(&name) {
            return err(format!(
                "{name}() is an action: it goes in a handler, like onTap: {name}(…)"
            ));
        }
        return err(format!("unknown function '{name}'"));
    };
    if args.len() < lo || args.len() > hi {
        let want = if lo == hi {
            format!("{lo}")
        } else {
            format!("{lo} to {hi}")
        };
        return err(format!("{name}() takes {want} arguments, not {}", args.len()));
    }
    let a = A { ev, args };
    if strict(name) && a.v(0).is_null() {
        return Ok(Value::Null);
    }
    Ok(match name {
        "min" | "max" => {
            let pick = |x: f64, y: f64| if name == "min" { x.min(y) } else { x.max(y) };
            if a.len() == 1 {
                a.list(0)
                    .iter()
                    .filter_map(Value::num)
                    .reduce(pick)
                    .map_or(Value::Null, n)
            } else {
                let fallback = if name == "min" { f64::MAX } else { -f64::MAX };
                n((0..a.len())
                    .map(|i| a.v(i).num().unwrap_or(fallback))
                    .reduce(pick)
                    .unwrap_or(0.0))
            }
        }
        "clamp" => {
            let lo = a.num(1);
            n(a.num(0).clamp(lo, a.num(2).max(lo)))
        }
        "lerp" => n(a.num(0) + (a.num(1) - a.num(0)) * a.num(2)),
        "round" => n(round_to(a.num(0), a.int(1, 0) as i32)),
        "floor" => n(a.num(0).floor()),
        "ceil" => n(a.num(0).ceil()),
        "abs" => n(a.num(0).abs()),
        "sqrt" => n(a.num(0).sqrt()),
        "sin" => n(a.num(0).sin()),
        "cos" => n(a.num(0).cos()),
        "tan" => n(a.num(0).tan()),
        "rad" => n(a.num(0).to_radians()),
        "deg" => n(a.num(0).to_degrees()),
        "sign" => {
            let x = a.num(0);
            n(if x == 0.0 || x.is_nan() { x } else { x.signum() })
        }
        "asin" => n(a.num(0).asin()),
        "acos" => n(a.num(0).acos()),
        "pow" => n(a.num(0).powf(a.num(1))),
        "atan2" => n(a.num(0).atan2(a.num(1))),
        "num" => match a.v(0).num() {
            Some(x) => n(x),
            None if a.len() > 1 => a.v(1),
            None => Value::Null,
        },
        "int" => a.v(0).num().map_or(Value::Null, |x| n(x.trunc())),
        "str" => s(a.s(0)),
        "len" => n(match a.v(0) {
            Value::List(l) => l.len(),
            Value::Map(m) => m.len(),
            Value::Str(x) => x.encode_utf16().count(),
            _ => 0,
        } as f64),
        "trim" => s(a.s(0).trim()),
        "upper" => s(a.s(0).to_uppercase()),
        "lower" => s(a.s(0).to_lowercase()),
        "capitalize" => {
            let t = a.s(0);
            let mut c = t.chars();
            s(c.next()
                .map_or(String::new(), |f| f.to_uppercase().collect::<String>() + c.as_str()))
        }
        "lines" => lst(a
            .s(0)
            .lines()
            .filter(|l| !l.trim().is_empty())
            .map(|l| s(l.trim_end_matches('\r')))
            .collect()),
        "words" => lst(a.s(0).split_whitespace().map(s).collect()),
        "split" => {
            let (t, sep) = (a.s(0), a.s(1));
            if sep.is_empty() {
                // Kotlin: split("") gibt "", jedes Zeichen, ""
                let mut v = vec![s("")];
                v.extend(t.chars().map(|c| s(c.to_string())));
                v.push(s(""));
                lst(v)
            } else {
                lst(t.split(sep.as_str()).map(s).collect())
            }
        }
        "join" => {
            let sep = if a.len() > 1 { a.s(1) } else { String::new() };
            let parts: Vec<String> = a
                .list(0)
                .iter()
                .map(|x| {
                    if let Value::Str(t) = x {
                        t.to_string()
                    } else {
                        x.to_string()
                    }
                })
                .collect();
            let out = parts.join(&sep);
            if out.len() > crate::value::MAX_TEXT {
                return err("text over 4M characters");
            }
            s(out)
        }
        "replace" => {
            let (t, from, to) = (a.s(0), a.s(1), a.s(2));
            if from.is_empty() {
                // Kotlin: replace("", x) setzt x zwischen jedes Zeichen und an beide Enden
                let mut out = to.clone();
                for c in t.chars() {
                    out.push(c);
                    out.push_str(&to);
                }
                s(out)
            } else {
                if to.len() > from.len() && t.len() / from.len() * to.len() + t.len() > crate::value::MAX_TEXT {
                    return err("text over 4M characters");
                }
                s(t.replace(&from, &to))
            }
        }
        "sh" => s(sh_quote(&text_or_empty(&a.v(0)))),
        "enc" => s(url_encode(&text_or_empty(&a.v(0)))),
        "startsWith" => b(a.s(0).starts_with(&a.s(1))),
        "endsWith" => b(a.s(0).ends_with(&a.s(1))),
        "contains" => b(match a.v(0) {
            Value::List(l) => l.contains(&a.v(1)),
            Value::Map(m) => m.get(&a.s(1)).is_some(),
            _ => a.s(0).contains(&a.s(1)),
        }),
        "sub" => {
            let t: Vec<char> = a.s(0).chars().collect();
            let len = t.len() as i64;
            let norm = |i: i64| if i < 0 { len + i } else { i };
            let from = norm(a.int(1, 0)).clamp(0, len);
            let to = norm(a.int(2, len)).clamp(from, len);
            s(t[from as usize..to as usize].iter().collect::<String>())
        }
        "pad" => {
            let w = a.int(1, 0).clamp(-(MAX_LIST as i64), MAX_LIST as i64);
            let c = a.s(2).chars().next().unwrap_or(' ');
            let t = a.s(0);
            let have = t.chars().count() as i64;
            let fill: String = std::iter::repeat_n(c, (w.abs() - have).max(0) as usize).collect();
            s(if w >= 0 { fill + &t } else { t + &fill })
        }
        "fixed" => s(fixed(a.num(0), a.int(1, 0))),
        "fmtBytes" => {
            let mut v = a.num(0);
            let units = ["B", "K", "M", "G", "T", "P"];
            let mut u = 0;
            while v.abs() >= 1024.0 && u < units.len() - 1 {
                v /= 1024.0;
                u += 1;
            }
            s(if u == 0 {
                format!("{}B", v as i64)
            } else {
                fixed(v, if v < 10.0 { 1 } else { 0 }) + units[u]
            })
        }
        "fmtDuration" => {
            let t = (a.num(0) as i64).max(0);
            let (d, h, m) = (t / 86400, t % 86400 / 3600, t % 3600 / 60);
            s(if d > 0 {
                format!("{d}d {h}h")
            } else if h > 0 {
                format!("{h}h {m}m")
            } else if m > 0 {
                format!("{m}m {}s", t % 60)
            } else {
                format!("{t}s")
            })
        }
        "fmtTime" => {
            let t = a.num(0);
            if !t.is_finite() {
                return Ok(Value::Null);
            }
            let zone = zone_arg(&a.v(2));
            let Some(off) = ev.globals.zone_offset(zone.as_deref(), t) else {
                return err(format!(
                    "unknown time zone '{}'; use a name like \"Europe/Berlin\" or an offset like \"+02:00\"",
                    zone.unwrap_or_default()
                ));
            };
            let lang = if a.s(3).is_empty() { ev.globals.lang() } else { a.s(3) };
            match time::format(t, off, &a.s(1), &lang) {
                Some(x) => s(x),
                None => return err(format!("bad time pattern '{}'", a.s(1))),
            }
        }
        "parseTime" => {
            let zone = zone_arg(&a.v(2));
            time::parse(
                &a.s(0),
                &a.s(1),
                &|at| ev.globals.zone_offset(zone.as_deref(), at),
                ev.globals.now(),
            )?
            .map_or(Value::Null, n)
        }
        "fmtAgo" => {
            if a.v(1).is_null() {
                return Ok(Value::Null);
            }
            s(time::ago(a.num(1) - a.num(0)))
        }
        "fmtNum" => {
            let x = a.num(0);
            if !x.is_finite() {
                return Ok(Value::Null);
            }
            let lang = ev.globals.lang();
            match a.v(1) {
                Value::Map(m) => s(fmt_num(
                    x,
                    m.get("digits").and_then(Value::num).map(|d| d as i32),
                    m.get("compact").is_some_and(Value::truthy),
                    m.get("sign").is_some_and(Value::truthy),
                    &lang,
                )),
                Value::Null => s(fmt_num(x, None, false, false, &lang)),
                o => match o.num() {
                    Some(d) => s(fmt_num(x, Some(d as i32), false, false, &lang)),
                    None => return err("fmtNum takes a number of digits or a map like {compact: true}"),
                },
            }
        }
        "weatherIcon" => s(weather_icon(a.int(0, 0), a.v(1).truthy())),
        "match" => {
            let re = regex(&a.s(1))?;
            let t = a.s(0);
            match re.captures(&t) {
                None => Value::Null,
                Some(c) if c.len() > 1 => lst((1..c.len()).map(|i| s(c.get(i).map_or("", |m| m.as_str()))).collect()),
                Some(c) => s(c.get(0).map_or("", |m| m.as_str())),
            }
        }
        "matchAll" => {
            let re = regex(&a.s(1))?;
            let t = a.s(0);
            lst(re
                .captures_iter(&t)
                .take(MAX_LIST)
                .map(|c| {
                    if c.len() > 1 {
                        Value::list((1..c.len()).map(|i| s(c.get(i).map_or("", |m| m.as_str()))).collect())
                    } else {
                        s(c.get(0).map_or("", |m| m.as_str()))
                    }
                })
                .collect())
        }
        "parseJson" => crate::json::parse_or_text(&a.s(0)),
        "toJson" => match crate::json::write(&a.v(0)) {
            Some(t) => s(t),
            None => return err("toJson takes numbers, text, lists and maps, not colors or functions"),
        },
        "toBase64" => s(base64::engine::general_purpose::STANDARD.encode(a.s(0).as_bytes())),
        "fromBase64" => {
            let t: String = a
                .s(0)
                .chars()
                .filter(|c| !c.is_whitespace())
                .map(|c| match c {
                    '-' => '+',
                    '_' => '/',
                    c => c,
                })
                .collect();
            let t = t.trim_end_matches('=');
            let padded = format!("{t}{}", "=".repeat((4 - t.len() % 4) % 4));
            base64::engine::general_purpose::STANDARD
                .decode(padded)
                .ok()
                .and_then(|bytes| String::from_utf8(bytes).ok())
                .map_or(Value::Null, s)
        }
        "range" => {
            let (from, to) = if a.len() == 1 {
                (0.0, a.num(0))
            } else {
                (a.num(0), a.num(1))
            };
            let step = match a.num_or(2, 1.0) {
                0.0 => 1.0,
                x => x,
            };
            let mut out = Vec::new();
            let mut x = from;
            while ((step > 0.0 && x < to) || (step < 0.0 && x > to)) && out.len() < MAX_LIST {
                out.push(n(x));
                x += step;
            }
            Value::list(out)
        }
        "map" | "filter" => {
            let f = a.f(1)?;
            let l = a.list(0);
            ev.tick(l.len() as u64)?;
            let mut out = Vec::with_capacity(l.len());
            for (i, v) in l.into_iter().enumerate() {
                let r = a.call(f, &[v.clone(), n(i as f64)])?;
                if name == "map" {
                    out.push(r);
                } else if r.truthy() {
                    out.push(v);
                }
            }
            lst(out)
        }
        "find" => {
            let f = a.f(1)?;
            for v in a.list(0) {
                if a.call(f, std::slice::from_ref(&v))?.truthy() {
                    return Ok(v);
                }
            }
            Value::Null
        }
        "any" | "all" => {
            let f = a.f(1)?;
            let want = name == "any";
            for v in a.list(0) {
                if a.call(f, &[v])?.truthy() == want {
                    return Ok(b(want));
                }
            }
            b(!want)
        }
        "count" => {
            let l = a.list(0);
            if a.len() > 1 {
                let f = a.f(1)?;
                let mut k = 0;
                for v in l {
                    if a.call(f, &[v])?.truthy() {
                        k += 1;
                    }
                }
                n(k as f64)
            } else {
                n(l.len() as f64)
            }
        }
        "sum" | "avg" => {
            let l = a.list(0);
            if name == "avg" && l.is_empty() {
                return Ok(Value::Null);
            }
            let mut total = 0.0;
            for v in &l {
                let x = if a.len() > 1 {
                    a.call(a.f(1)?, std::slice::from_ref(v))?
                } else {
                    v.clone()
                };
                total += x.num().unwrap_or(0.0);
            }
            n(if name == "avg" { total / l.len() as f64 } else { total })
        }
        "sort" => {
            let mut l = a.list(0);
            l.sort_by(compare);
            lst(l)
        }
        "sortBy" => {
            let f = a.f(1)?;
            let l = a.list(0);
            ev.tick(l.len() as u64 * 4)?;
            let mut keyed = Vec::with_capacity(l.len());
            for v in l {
                let k = a.call(f, std::slice::from_ref(&v))?;
                keyed.push((v, k));
            }
            keyed.sort_by(|x, y| compare(&x.1, &y.1));
            lst(keyed.into_iter().map(|x| x.0).collect())
        }
        "reverse" => {
            let mut l = a.list(0);
            l.reverse();
            lst(l)
        }
        "take" | "drop" => {
            let k = a.int(1, 0).max(0) as usize;
            if let Value::Str(t) = a.v(0) {
                s(if name == "take" {
                    t.chars().take(k).collect::<String>()
                } else {
                    t.chars().skip(k).collect()
                })
            } else {
                let l = a.list(0);
                lst(if name == "take" {
                    l.into_iter().take(k).collect()
                } else {
                    l.into_iter().skip(k).collect()
                })
            }
        }
        "first" => a.list(0).into_iter().next().unwrap_or_default(),
        "last" => a.list(0).pop().unwrap_or_default(),
        "indexOf" => n(a.list(0).iter().position(|x| *x == a.v(1)).map_or(-1.0, |i| i as f64)),
        "unique" => {
            let mut out: Vec<Value> = Vec::new();
            for v in a.list(0) {
                if !out.contains(&v) {
                    out.push(v);
                }
            }
            lst(out)
        }
        "chunk" => {
            let size = a.int(1, 1).max(1) as usize;
            let l = a.list(0);
            ev.tick(l.len() as u64)?;
            lst(l.chunks(size).map(|c| Value::list(c.to_vec())).collect())
        }
        "rank" => {
            let l = a.list(0);
            ev.tick(l.len() as u64 * 4)?;
            lst(search::rank(&l, &a.s(1)))
        }
        "strongMatch" => b(search::strong(&a.v(0), &a.s(1))),
        "flatten" => {
            let l = a.list(0);
            ev.tick(l.len() as u64)?;
            lst(flatten(l, a.int(1, 1).min(64)))
        }
        "shuffle" => {
            let mut l = a.list(0);
            ev.tick(l.len() as u64)?;
            if a.len() > 1 {
                let mut next = seeded(&a.v(1));
                shuffle(&mut l, &mut next);
            } else {
                if !ev.impure {
                    return err(
                        "shuffle(list) only works in handlers and a state's first value; use shuffle(list, seed) here",
                    );
                }
                let mut next = || ev.globals.random();
                shuffle(&mut l, &mut next);
            }
            lst(l)
        }
        "random" => {
            if !ev.impure {
                return err("random() only works in handlers, triggers and a state's first value; use hash(…) here");
            }
            let r = ev.globals.random();
            match a.len() {
                0 => n(r),
                1 => n((r * a.num(0).floor().max(0.0)).floor()),
                _ => {
                    let lo = a.num(0).min(a.num(1)).ceil();
                    let hi = a.num(0).max(a.num(1)).floor();
                    n(if hi < lo {
                        lo
                    } else {
                        lo + (r * (hi - lo + 1.0)).floor()
                    })
                }
            }
        }
        "lang" => s(ev.globals.lang()),
        "hash" => n(hash_of(a.args.iter().map(|x| if let Arg::V(v) = x { v } else { &Value::Null }))),
        "keys" => match a.v(0) {
            Value::Map(m) => lst(m.iter().map(|(k, _)| s(k)).collect()),
            _ => Value::list(Vec::new()),
        },
        "values" => match a.v(0) {
            Value::Map(m) => lst(m.iter().map(|(_, v)| v.clone()).collect()),
            _ => Value::list(Vec::new()),
        },
        "entries" => match a.v(0) {
            Value::Map(m) => lst(entries(&m)),
            _ => Value::list(Vec::new()),
        },
        "get" => {
            let v = member(&a.v(0), &a.s(1));
            if v.is_null() { a.v(2) } else { v }
        }
        "set" => edited(&a.v(0), &a.v(1), Some(a.v(2))),
        "remove" => edited(&a.v(0), &a.v(1), None),
        "merge" => {
            let mut out = Map::new();
            for i in 0..a.len() {
                if let Value::Map(m) = a.v(i) {
                    for (k, v) in m.iter() {
                        out.insert(k, v.clone());
                    }
                }
            }
            Value::map(out)
        }
        "reduce" | "scan" => {
            let f = a.f(1)?;
            let l = a.list(0);
            ev.tick(l.len() as u64)?;
            let mut acc = a.v(2);
            let mut steps = Vec::new();
            for (i, v) in l.into_iter().enumerate() {
                acc = a.call(f, &[acc, v, n(i as f64)])?;
                if name == "scan" {
                    steps.push(acc.clone());
                }
            }
            if name == "scan" { lst(steps) } else { acc }
        }
        "groupBy" => {
            let f = a.f(1)?;
            let l = a.list(0);
            ev.tick(l.len() as u64)?;
            let mut groups: Vec<(String, Vec<Value>)> = Vec::new();
            for v in l {
                let k = a.call(f, std::slice::from_ref(&v))?.to_string();
                match groups.iter_mut().find(|g| g.0 == k) {
                    Some(g) => g.1.push(v),
                    None => groups.push((k, vec![v])),
                }
            }
            let mut m = Map::new();
            for (k, v) in groups {
                m.insert(k, Value::list(v));
            }
            Value::map(m)
        }
        "rgb" => rgb(a.num(0), a.num(1), a.num(2), a.num_or(3, 1.0)),
        "hsl" => hsl(a.num(0), a.num(1), a.num(2), a.num_or(3, 1.0)),
        "alpha" => {
            let Some(mut c) = color_of(&a.v(0), ev) else {
                return err("alpha() needs a color");
            };
            let f = a.num(1).clamp(0.0, 1.0);
            let al = ((c.argb >> 24) as f64 * f) as u32;
            c.argb = (al << 24) | (c.argb & 0xffffff);
            Value::Color(c)
        }
        "mix" => {
            let (Some(x), Some(y)) = (color_of(&a.v(0), ev), color_of(&a.v(1), ev)) else {
                return err("mix() needs colors");
            };
            let t = a.num(2).clamp(0.0, 1.0);
            let ch = |sh: u32| {
                ((((x.argb >> sh) & 0xff) as f64 * (1.0 - t) + ((y.argb >> sh) & 0xff) as f64 * t + 0.5) as u32) << sh
            };
            Value::Color(Color {
                theme: None,
                argb: ch(24) | ch(16) | ch(8) | ch(0),
            })
        }
        "spring" => {
            let mut m = Map::new();
            m.insert("type", s("spring"));
            m.insert("damping", n(a.num_or(0, 0.6)));
            m.insert("stiffness", n(a.num_or(1, 300.0)));
            Value::map(m)
        }
        "tween" => {
            let mut m = Map::new();
            m.insert("type", s("tween"));
            m.insert("duration", n(a.num_or(0, 0.3)));
            m.insert("easing", s(if a.len() > 1 { a.s(1) } else { "ease".into() }));
            Value::map(m)
        }
        "linear" | "radial" => {
            let coords = if name == "linear" { 4 } else { 3 };
            let colors: Vec<Color> = a.list(coords).iter().filter_map(|c| color_of(c, ev)).collect();
            if colors.len() < 2 {
                return err("a gradient needs at least two colors");
            }
            Value::Gradient(std::rc::Rc::new(Gradient {
                radial: name == "radial",
                coords: (0..coords).map(|i| a.num(i)).collect(),
                colors,
            }))
        }
        _ => return crate::space3d::call(name, &(0..a.len()).map(|i| a.v(i)).collect::<Vec<_>>()),
    })
}

fn text_or_empty(v: &Value) -> String {
    if v.is_null() { String::new() } else { v.text() }
}

fn zone_arg(v: &Value) -> Option<String> {
    match v {
        Value::Null => None,
        v if v.to_string().is_empty() => None,
        v => Some(v.to_string()),
    }
}

pub fn color_of(v: &Value, ev: &Ev) -> Option<Color> {
    match v {
        Value::Color(c) => {
            let mut c = c.clone();
            if let Some(t) = &c.theme
                && let Some(argb) = ev.globals.theme(t)
            {
                // Farbton aus dem Theme, Deckkraft aus alpha()
                c.argb = (c.argb & 0xff000000) | (argb & 0xffffff);
            }
            Some(c)
        }
        Value::Str(t) if t.starts_with('#') => parse_hex(t).map(|argb| Color { theme: None, argb }),
        Value::Str(t) if crate::eval::THEME.contains(&&**t) => Some(Color {
            theme: Some(t.clone()),
            argb: ev.globals.theme(t).unwrap_or(0xff888888),
        }),
        _ => None,
    }
}

fn rgb(r: f64, g: f64, bl: f64, al: f64) -> Value {
    let c = |x: f64| (x.clamp(0.0, 255.0) + 0.5) as u32;
    Value::Color(Color {
        theme: None,
        argb: (c(al * 255.0) << 24) | (c(r) << 16) | (c(g) << 8) | c(bl),
    })
}

fn hsl(h: f64, sat: f64, l: f64, al: f64) -> Value {
    let hh = ((h % 360.0) + 360.0) % 360.0 / 60.0;
    let c = (1.0 - (2.0 * l - 1.0).abs()) * sat;
    let x = c * (1.0 - (hh % 2.0 - 1.0).abs());
    let (r, g, bl) = match hh as i32 {
        0 => (c, x, 0.0),
        1 => (x, c, 0.0),
        2 => (0.0, c, x),
        3 => (0.0, x, c),
        4 => (x, 0.0, c),
        _ => (c, 0.0, x),
    };
    let m = l - c / 2.0;
    rgb((r + m) * 255.0, (g + m) * 255.0, (bl + m) * 255.0, al)
}

fn regex(p: &str) -> R<regex::Regex> {
    thread_local! {
        static CACHE: std::cell::RefCell<Vec<(String, regex::Regex)>> = const { std::cell::RefCell::new(Vec::new()) };
    }
    CACHE.with(|c| {
        if let Some((_, r)) = c.borrow().iter().find(|(k, _)| k == p) {
            return Ok(r.clone());
        }
        let r = regex::RegexBuilder::new(p)
            .size_limit(1 << 20)
            .build()
            .map_err(|e| crate::eval::WidgetError(format!("bad pattern \"{p}\": {e}")))?;
        let mut c = c.borrow_mut();
        if c.len() >= 256 {
            c.clear();
        }
        c.push((p.to_string(), r.clone()));
        Ok(r)
    })
}

pub fn sh_quote(t: &str) -> String {
    format!("'{}'", t.replace('\'', "'\\''"))
}

/** Wie java.net.URLEncoder mit %20 statt +. */
pub fn url_encode(t: &str) -> String {
    let mut out = String::new();
    for byte in t.bytes() {
        match byte {
            b'a'..=b'z' | b'A'..=b'Z' | b'0'..=b'9' | b'.' | b'-' | b'*' | b'_' => out.push(byte as char),
            _ => out.push_str(&format!("%{byte:02X}")),
        }
    }
    out
}

fn round_to(x: f64, digits: i32) -> f64 {
    let p = 10f64.powi(digits);
    let v = x * p;
    if v.is_nan() {
        f64::NAN
    } else if v.abs() >= 4503599627370496.0 {
        x
    } else {
        // Kotlin roundToLong: halbe nach oben (Richtung +∞)
        (v + 0.5).floor() / p
    }
}

fn fixed(x: f64, digits: i64) -> String {
    format!("{:.*}", digits.clamp(0, 10) as usize, x)
}

/** Tausender-/Dezimaltrenner nach Sprache, wie Java's Locale ungefähr. */
fn separators(lang: &str) -> (&'static str, char) {
    match lang {
        "ar" => ("\u{66c}", '\u{66b}'),
        "de" | "id" | "es" | "it" | "nl" | "pt" | "tr" | "da" | "el" | "ro" | "hr" | "sl" | "sr" => (".", ','),
        "fr" | "ru" | "pl" | "cs" | "sk" | "sv" | "fi" | "nb" | "uk" | "hu" | "bg" | "lt" | "lv" | "et" => {
            ("\u{a0}", ',')
        }
        _ => (",", '.'),
    }
}

fn fmt_num(x: f64, digits: Option<i32>, compact: bool, sign: bool, lang: &str) -> String {
    const UNITS: [&str; 5] = ["", "k", "M", "B", "T"];
    let digits_for = |v: f64| digits.map_or(if compact && v.abs() < 10.0 { 1 } else { 0 }, |d| d.clamp(0, 10));
    let shown = |v: f64, d: i32| (v.abs() * 10f64.powi(d)).round() / 10f64.powi(d);
    let (mut v, mut unit) = (x, 0);
    let mut d = digits_for(v);
    while compact && unit < UNITS.len() - 1 && shown(v, d) >= 1000.0 {
        v /= 1000.0;
        unit += 1;
        d = digits_for(v);
    }
    if v.abs() < 0.5 / 10f64.powi(d) {
        v = 0.0;
    }
    let (group, dec) = separators(lang);
    let raw = format!("{:.*}", d as usize, v.abs());
    let (int, frac) = raw.split_once('.').map_or((raw.as_str(), ""), |(i, f)| (i, f));
    let int = if compact {
        int.to_string()
    } else {
        let bytes: Vec<char> = int.chars().collect();
        let mut out = String::new();
        for (i, c) in bytes.iter().enumerate() {
            if i > 0 && (bytes.len() - i) % 3 == 0 {
                out.push_str(group);
            }
            out.push(*c);
        }
        out
    };
    let mut out = if v < 0.0 { format!("-{int}") } else { int };
    if !frac.is_empty() {
        let frac = if compact && digits.is_none() {
            frac.trim_end_matches('0')
        } else {
            frac
        };
        if !frac.is_empty() {
            out.push(dec);
            out.push_str(frac);
        }
    }
    if lang == "ar" {
        // Arabisch schreibt ١٫٥ mit eigenen Ziffern
        out = out
            .chars()
            .map(|c| c.to_digit(10).map_or(c, |d| char::from_u32(0x660 + d).unwrap_or(c)))
            .collect();
    }
    format!("{}{out}{}", if sign && v > 0.0 { "+" } else { "" }, UNITS[unit])
}

/** FNV-1a über die Texte (UTF-16 wie Kotlin), mit murmur3-Mix; gleiche Werte wie upstream. */
pub fn hash(values: &[Value]) -> f64 {
    hash_of(values.iter())
}

fn hash_of<'a>(values: impl Iterator<Item = &'a Value>) -> f64 {
    let mut h: u32 = 0x811c9dc5;
    for (i, v) in values.enumerate() {
        if i > 0 {
            h = h.wrapping_mul(0x01000193);
        }
        // Ganze Zahlen ohne Umweg über einen Text: Zeichnungen fragen das hundertfach je Bild
        if let Value::Num(x) = v
            && *x == x.trunc()
            && x.abs() < 1e15
        {
            let (mut digits, mut at, mut left) = ([0u8; 16], 16, x.abs() as u64);
            loop {
                at -= 1;
                digits[at] = b'0' + (left % 10) as u8;
                left /= 10;
                if left == 0 {
                    break;
                }
            }
            if *x < 0.0 {
                h = (h ^ b'-' as u32).wrapping_mul(0x01000193);
            }
            for d in &digits[at..] {
                h = (h ^ *d as u32).wrapping_mul(0x01000193);
            }
            continue;
        }
        for c in v.to_string().encode_utf16() {
            h = (h ^ c as u32).wrapping_mul(0x01000193);
        }
    }
    h ^= h >> 16;
    h = h.wrapping_mul(0x85ebca6b);
    h ^= h >> 13;
    h = h.wrapping_mul(0xc2b2ae35);
    h ^= h >> 16;
    h as f64 / 4294967296.0
}

/** mulberry32, gleiche Folge wie upstream für gleichen Seed. */
fn seeded(seed: &Value) -> impl FnMut() -> f64 + use<> {
    let mut state = (hash(std::slice::from_ref(seed)) * 4294967296.0) as i64 as u32;
    move || {
        state = state.wrapping_add(0x6d2b79f5);
        let mut t = state;
        t = (t ^ (t >> 15)).wrapping_mul(t | 1);
        t ^= t.wrapping_add((t ^ (t >> 7)).wrapping_mul(t | 61));
        (t ^ (t >> 14)) as f64 / 4294967296.0
    }
}

fn shuffle(l: &mut [Value], next: &mut dyn FnMut() -> f64) {
    for i in (1..l.len()).rev() {
        let j = (next() * (i + 1) as f64) as usize;
        l.swap(i, j.min(i));
    }
}

fn flatten(items: Vec<Value>, depth: i64) -> Vec<Value> {
    if depth <= 0 {
        return items;
    }
    items
        .into_iter()
        .flat_map(|v| match v {
            Value::List(l) => flatten((*l).clone(), depth - 1),
            other => vec![other],
        })
        .collect()
}

fn edited(v: &Value, key: &Value, to: Option<Value>) -> Value {
    match v {
        Value::List(l) => {
            let len = l.len() as i64;
            let Some(i) = key.num().map(|k| k as i64).map(|k| if k < 0 { len + k } else { k }) else {
                return v.clone();
            };
            if i < 0 || i >= len {
                return v.clone();
            }
            let mut out = (**l).clone();
            match to {
                Some(x) => out[i as usize] = x,
                None => {
                    out.remove(i as usize);
                }
            }
            Value::list(out)
        }
        Value::Map(m) => {
            let mut out = (**m).clone();
            match to {
                Some(x) => out.insert(key.to_string(), x),
                None => out.remove(&key.to_string()),
            }
            Value::map(out)
        }
        Value::Null => match to {
            Some(x) => {
                let mut m = Map::new();
                m.insert(key.to_string(), x);
                Value::map(m)
            }
            None => Value::Null,
        },
        other => other.clone(),
    }
}

fn weather_icon(code: i64, night: bool) -> &'static str {
    match code {
        113 => {
            if night {
                "\u{e32b}"
            } else {
                "\u{e30d}"
            }
        }
        116 => {
            if night {
                "\u{e32e}"
            } else {
                "\u{e302}"
            }
        }
        143 | 248 | 260 => {
            if night {
                "\u{e346}"
            } else {
                "\u{e313}"
            }
        }
        176 | 263 | 353 => {
            if night {
                "\u{e333}"
            } else {
                "\u{e308}"
            }
        }
        179 | 227 | 230 | 323 | 326 | 368 => {
            if night {
                "\u{e327}"
            } else {
                "\u{e30a}"
            }
        }
        182 | 185 | 281 | 284 | 311 | 314 | 317 | 320 | 350 | 362 | 365 | 374 | 377 => "\u{e3ad}",
        200 | 386 | 389 | 392 | 395 => "\u{e31d}",
        266 | 293 | 296 | 299 | 302 | 305 | 308 | 356 | 359 => "\u{e318}",
        329 | 332 | 335 | 338 | 371 => "\u{e31a}",
        _ => "\u{e33d}",
    }
}
