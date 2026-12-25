//! Rangfolge wie die Leiste des Launchers (upstream AppSearch.kt): ganzer Name, Anfang, Wortanfänge,
//! Initialen, Teil, Buchstaben in Reihenfolge; ohne Groß/klein und Akzente.

use unicode_normalization::UnicodeNormalization;
use unicode_normalization::char::is_combining_mark;

use crate::value::Value;

const EXACT: i32 = 600;
const PREFIX: i32 = 500;
const WORD_PREFIX: i32 = 400;
const INITIALS: i32 = 300;
const SUBSTRING: i32 = 200;
const SUBSEQUENCE: i32 = 100;

pub fn fold(s: &str) -> String {
    let lower = s.to_lowercase();
    if lower.is_ascii() {
        return lower;
    }
    lower.nfd().filter(|c| !is_combining_mark(*c)).collect()
}

fn split(folded: &str) -> Vec<&str> {
    folded
        .split(|c: char| !c.is_alphanumeric())
        .filter(|w| !w.is_empty())
        .collect()
}

pub fn score(name: &str, query: &str) -> i32 {
    score_folded(&fold(name), &fold(query.trim()))
}

fn score_folded(n: &str, q: &str) -> i32 {
    if q.is_empty() {
        return 0;
    }
    if n == q {
        return EXACT;
    }
    if n.starts_with(q) {
        return PREFIX;
    }
    let qw = split(q);
    let nw = split(n);
    if !qw.is_empty() && qw.iter().all(|w| nw.iter().any(|x| x.starts_with(w))) {
        WORD_PREFIX
    } else if qw.len() == 1 && q.chars().count() >= 2 && nw.len() > 1 && initials(&nw, q) {
        INITIALS
    } else if n.contains(q) {
        SUBSTRING
    } else if qw.len() == 1 && subsequence(q, n) {
        SUBSEQUENCE
    } else {
        0
    }
}

fn initials(nw: &[&str], q: &str) -> bool {
    let qc: Vec<char> = q.chars().collect();
    qc.len() <= nw.len() && qc.iter().zip(nw).all(|(c, w)| w.starts_with(*c))
}

fn subsequence(needle: &str, hay: &str) -> bool {
    let mut it = needle.chars().peekable();
    for c in hay.chars() {
        if it.peek() == Some(&c) {
            it.next();
        }
    }
    it.peek().is_none()
}

fn field(v: &Value, name: &str) -> Option<Value> {
    if let Value::Map(m) = v {
        m.get(name).cloned().filter(|x| !x.is_null())
    } else {
        None
    }
}

fn name_of(v: &Value) -> String {
    match v {
        Value::Map(_) => field(v, "name").map(|x| x.to_string()).unwrap_or_default(),
        Value::Null => String::new(),
        other => other.to_string(),
    }
}

fn best(v: &Value, q: &str) -> i32 {
    let s = score(&name_of(v), q);
    field(v, "alias").map_or(s, |a| s.max(score(&a.to_string(), q)))
}

pub fn rank(items: &[Value], query: &str) -> Vec<Value> {
    if fold(query.trim()).is_empty() {
        return Vec::new();
    }
    let mut hits: Vec<(i32, usize, String, &Value)> = items
        .iter()
        .filter_map(|v| {
            let s = best(v, query);
            if s == 0 {
                return None;
            }
            let boost = field(v, "score")
                .and_then(|x| x.num())
                .map_or(0, |x| ((x * 10.0) as i32).clamp(0, 99));
            let n = name_of(v);
            Some((s + boost, n.encode_utf16().count(), fold(&n), v))
        })
        .collect();
    hits.sort_by(|a, b| b.0.cmp(&a.0).then(a.1.cmp(&b.1)).then(a.2.cmp(&b.2)));
    hits.into_iter().map(|h| h.3.clone()).collect()
}

pub fn strong(item: &Value, query: &str) -> bool {
    best(item, query) >= INITIALS && !query.contains('\n') && split(&fold(query)).len() <= 2
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn stufen() {
        assert_eq!(score("Firefox", "firefox"), EXACT);
        assert_eq!(score("Firefox", "fire"), PREFIX);
        assert_eq!(score("Google Maps", "maps"), WORD_PREFIX);
        assert_eq!(score("Visual Studio Code", "vsc"), INITIALS);
        assert_eq!(score("Termux", "rmu"), SUBSTRING);
        assert_eq!(score("Termux", "tmx"), SUBSEQUENCE);
        assert_eq!(score("Termux", "zz"), 0);
        assert_eq!(score("Café", "cafe"), EXACT);
    }

    #[test]
    fn rangfolge() {
        let items: Vec<Value> = ["Maps", "Google Maps", "Termux", "Mastodon"]
            .iter()
            .map(|s| Value::str(*s))
            .collect();
        let r: Vec<String> = rank(&items, "ma").iter().map(|v| v.to_string()).collect();
        assert_eq!(r, ["Maps", "Mastodon", "Google Maps"]);
        assert!(strong(&Value::str("Firefox"), "fire"));
        assert!(!strong(&Value::str("Firefox"), "fx"));
        assert!(!strong(&Value::str("Firefox"), "open firefox now"));
    }
}
