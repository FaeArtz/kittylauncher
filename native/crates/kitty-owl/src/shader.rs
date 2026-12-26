//! Ein zu schwerer Shader friert die Grafik des Handys ein. AGSL erlaubt nur Schleifen mit festen Grenzen, also
//! lassen sich ihre Runden vorher zählen. Regeln und Grenze wie upstream ShaderCost.kt (MIT, Simon Schubert
//! and contributors).

use std::collections::HashMap;
use std::ops::Range;

pub const MAX_TURNS: f64 = 1000.0;

type T<'a> = &'a [String];

/** None = darf gezeichnet werden, sonst warum nicht. */
pub fn problem(code: &str) -> Option<String> {
    let hint = "count with fixed numbers, for (int i = 0; i < 8; i++), or a const";
    match turns(code) {
        Err(e) => Some(format!("its loops can't be counted ({e}): {hint}")),
        Ok(n) if n > MAX_TURNS => Some(format!(
            "its loops take {n} turns for every pixel, over the {MAX_TURNS} a shader may take; use fewer loops inside loops, or fewer turns"
        )),
        Ok(_) => None,
    }
}

fn tokens(code: &str) -> Result<Vec<String>, String> {
    let re = |p: &str| regex::Regex::new(p).map_err(|e| e.to_string());
    let bare = re(r"//[^\n]*|/\*[\s\S]*?\*/")?.replace_all(code, " ").into_owned();
    if bare.contains('#') {
        // Makros könnten Schleifen verstecken; AGSL kennt sie ohnehin nicht
        return Err("no # lines".into());
    }
    let t = re(r"[A-Za-z_][A-Za-z0-9_]*|\d+\.?\d*(?:[eE][-+]?\d+)?[fF]?|\.\d+(?:[eE][-+]?\d+)?[fF]?|\+\+|--|[-+*/<>=!]=|&&|\|\||\S")?;
    Ok(t.find_iter(&bare).map(|m| m.as_str().to_string()).collect())
}

fn is(t: T, i: usize, s: &str) -> bool {
    t.get(i).is_some_and(|x| x == s)
}

/** Index der schließenden Klammer zu der bei `open`. */
fn close(t: T, open: usize) -> Result<usize, String> {
    let (o, c) = match t.get(open).map(String::as_str) {
        Some("(") => ("(", ")"),
        Some("{") => ("{", "}"),
        _ => return Err("a bracket missing".into()),
    };
    let mut depth = 0;
    for (k, x) in t.iter().enumerate().skip(open) {
        if x == o {
            depth += 1;
        } else if x == c {
            depth -= 1;
            if depth == 0 {
                return Ok(k);
            }
        }
    }
    Err(format!("unmatched {o}"))
}

struct Count<'a> {
    t: T<'a>,
    consts: HashMap<String, f64>,
    functions: HashMap<String, Range<usize>>,
    memo: HashMap<String, f64>,
    stack: Vec<String>,
}

pub fn turns(code: &str) -> Result<f64, String> {
    let t = tokens(code)?;
    let mut c = Count { t: &t, consts: HashMap::new(), functions: HashMap::new(), memo: HashMap::new(), stack: Vec::new() };
    for k in 0..t.len() {
        if t[k] == "const" && is(&t, k + 3, "=")
            && let Some(end) = t[k..].iter().position(|x| x == ";")
            && let Ok(v) = value(&t[k + 4..k + end.max(4)], &c.consts)
        {
            c.consts.insert(t[k + 2].clone(), v);
        }
    }
    let mut i = 0;
    while i < t.len() {
        // `typ name(…) {` auf oberster Ebene
        if t[i] == "{" {
            i = close(&t, i)?;
        } else if i > 0 && is(&t, i + 1, "(") {
            let end = close(&t, i + 1)?;
            if is(&t, end + 1, "{") {
                let body = close(&t, end + 1)?;
                // Überladene Namen: alle Rümpfe zählen, der teuerste gilt nicht feststellbar, darum verboten
                if c.functions.insert(t[i].clone(), end + 2..body).is_some() {
                    return Err(format!("two functions called {}", t[i]));
                }
                i = body;
            } else {
                i = end;
            }
        }
        i += 1;
    }
    if !c.functions.contains_key("main") {
        return Err("no main".into());
    }
    c.function("main")
}

impl Count<'_> {
    fn function(&mut self, name: &str) -> Result<f64, String> {
        if let Some(v) = self.memo.get(name) {
            return Ok(*v);
        }
        if self.stack.iter().any(|x| x == name) || self.stack.len() > 64 {
            return Err(format!("{name} calls itself"));
        }
        self.stack.push(name.into());
        let v = self.block(self.functions[name].clone())?;
        self.stack.pop();
        self.memo.insert(name.into(), v);
        Ok(v)
    }

    fn block(&mut self, r: Range<usize>) -> Result<f64, String> {
        let (mut sum, mut i) = (0.0, r.start);
        while i < r.end {
            let tok = self.t[i].as_str();
            if tok == "while" || tok == "do" {
                return Err(format!("AGSL has no {tok} loops"));
            }
            if tok == "for" {
                let head = close(self.t, i + 1)?;
                let n = self.trips(&self.t[i + 2..head])?;
                let end = self.statement(head + 1, r.end)?;
                // auch der Kopf selbst darf Funktionen aufrufen: `i < f()` ist schon als Grenze verboten
                sum += n * self.block(head + 1..end + 1)?.max(1.0);
                i = end + 1;
                continue;
            }
            if is(self.t, i + 1, "(") && self.functions.contains_key(tok) {
                sum += self.function(&tok.to_string())?;
            }
            i += 1;
        }
        Ok(sum)
    }

    /** Letztes Token der Anweisung ab `i` (Block, for, if/else oder bis zum Semikolon). */
    fn statement(&self, i: usize, end: usize) -> Result<usize, String> {
        match self.t.get(i).map(String::as_str) {
            Some("{") => close(self.t, i),
            Some("for") => self.statement(close(self.t, i + 1)? + 1, end),
            Some("if") => {
                let then = self.statement(close(self.t, i + 1)? + 1, end)?;
                if is(self.t, then + 1, "else") { self.statement(then + 2, end) } else { Ok(then) }
            }
            _ => (i..end).find(|k| self.t[*k] == ";").ok_or_else(|| "a loop without an end".into()),
        }
    }

    fn trips(&self, head: T) -> Result<f64, String> {
        let parts: Vec<T> = head.split(|x| x == ";").collect();
        let [init, cond, step] = parts[..] else { return Err("a loop without three parts".into()) };
        let eq = init.iter().position(|x| x == "=").filter(|e| *e > 0).ok_or("a loop that doesn't start its counter at a number")?;
        let name = &init[eq - 1];
        let start = value(&init[eq + 1..], &self.consts)?;
        if cond.len() < 3 || cond[0] != *name {
            return Err(format!("a loop whose test isn't on its counter ({name} < …)"));
        }
        let end = value(&cond[2..], &self.consts)?;
        let by = match step.iter().map(String::as_str).collect::<Vec<_>>()[..] {
            [a, "++"] | ["++", a] if a == name => 1.0,
            [a, "--"] | ["--", a] if a == name => -1.0,
            [a, "+=", ..] if a == name => value(&step[2..], &self.consts)?,
            [a, "-=", ..] if a == name => -value(&step[2..], &self.consts)?,
            _ => return Err("a loop that doesn't count by a fixed step".into()),
        };
        let span = match cond[1].as_str() {
            "<" => end - start,
            "<=" => end - start + by,
            ">" => start - end,
            ">=" => start - end - by,
            "!=" => (end - start) * by.signum(),
            op => return Err(format!("a loop tested with {op}")),
        };
        let n = (span / by.abs()).ceil();
        if by == 0.0 || n.is_nan() {
            return Err("a loop that never moves".into());
        }
        Ok(n.max(0.0))
    }
}

/** Fester Zahlenausdruck: + - * /, Klammern, Konstanten, int(…)/float(…). */
fn value(t: T, consts: &HashMap<String, f64>) -> Result<f64, String> {
    let mut i = 0;
    let v = sum(t, &mut i, consts, 0)?;
    if i == t.len() { Ok(v) } else { Err(format!("a loop bound that isn't a fixed number ({})", t.join(" "))) }
}

fn sum(t: T, i: &mut usize, c: &HashMap<String, f64>, depth: usize) -> Result<f64, String> {
    if depth > 32 {
        return Err("brackets nested too deep".into());
    }
    let mut v = product(t, i, c, depth)?;
    while is(t, *i, "+") || is(t, *i, "-") {
        let plus = t[*i] == "+";
        *i += 1;
        let x = product(t, i, c, depth)?;
        v = if plus { v + x } else { v - x };
    }
    Ok(v)
}

fn product(t: T, i: &mut usize, c: &HashMap<String, f64>, depth: usize) -> Result<f64, String> {
    let mut v = unary(t, i, c, depth)?;
    while is(t, *i, "*") || is(t, *i, "/") {
        let times = t[*i] == "*";
        *i += 1;
        let x = unary(t, i, c, depth)?;
        v = if times { v * x } else { v / x };
    }
    Ok(v)
}

fn unary(t: T, i: &mut usize, c: &HashMap<String, f64>, depth: usize) -> Result<f64, String> {
    let tok = t.get(*i).ok_or("a loop bound that ends early")?.as_str();
    *i += 1;
    if tok == "-" {
        return Ok(-unary(t, i, c, depth + 1)?);
    }
    let cast = matches!(tok, "int" | "float" | "half") && is(t, *i, "(");
    if cast {
        *i += 1;
    }
    if cast || tok == "(" {
        let v = sum(t, i, c, depth + 1)?;
        if !is(t, *i, ")") {
            return Err("a loop bound with unmatched brackets".into());
        }
        *i += 1;
        return Ok(v);
    }
    match c.get(tok) {
        Some(v) => Ok(*v),
        None => tok.trim_end_matches(['f', 'F']).parse().map_err(|_| format!("a loop bound that isn't a fixed number ({tok})")),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn schleifen_zaehlen() {
        let m = |b: &str| format!("half4 main(float2 p) {{ {b} return half4(1); }}");
        assert_eq!(turns(&m("")), Ok(0.0));
        assert_eq!(turns(&m("for (int i = 0; i < 8; i++) { x += 1.0; }")), Ok(8.0));
        assert_eq!(turns(&m("for (int i = 0; i <= 8; i += 2) for (int j = 4; j > 0; j--) x += 1.0;")), Ok(20.0));
        assert_eq!(turns(&format!("const int N = 4 * 2; float f(float x) {{ for (int i = 0; i < N; i++) x += 1.0; return x; }} {}", m("for (int i = 0; i < 3; ++i) { f(1.0); f(2.0); }"))), Ok(48.0));
        assert_eq!(turns(&m("for (int i = 0; i < 4; i++) if (x > 1.0) { a(); } else for (int j = 0; j < 5; j++) x += 1.0;")), Ok(20.0));
    }

    #[test]
    fn zu_schwer_oder_unklar() {
        let m = |b: &str| format!("half4 main(float2 p) {{ {b} return half4(1); }}");
        assert!(problem(&m("for (int i = 0; i < 100; i++) for (int j = 0; j < 100; j++) x += 1.0;")).is_some());
        assert!(problem(&m("for (int i = 0; i < n; i++) x += 1.0;")).is_some());
        assert!(problem(&m("while (true) {}")).is_some());
        assert!(problem("float f(float x) { return f(x); } half4 main(float2 p) { return half4(f(1.0)); }").is_some());
        assert!(problem("#define L for\nhalf4 main(float2 p) { return half4(1); }").is_some());
        assert_eq!(problem(&m("// for (;;)\n for (int i = 0; i < 1000; i++) x += 1.0;")), None);
    }
}
