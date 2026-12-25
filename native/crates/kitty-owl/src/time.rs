//! fmtTime/parseTime/fmtAgo. Zeitzonen kommen als Versatz vom Host (Android kennt die Datenbank);
//! hier nur Kalender-Rechnung und die Muster-Buchstaben von java.time, soweit Widgets sie nutzen.

use crate::eval::{R, err};

/** Tage seit 1970-01-01 → (Jahr, Monat 1-12, Tag). Howard Hinnants civil_from_days. */
pub fn civil(days: i64) -> (i64, u32, u32) {
    let z = days + 719468;
    let era = z.div_euclid(146097);
    let doe = z.rem_euclid(146097);
    let yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let d = (doy - (153 * mp + 2) / 5 + 1) as u32;
    let m = if mp < 10 { mp + 3 } else { mp - 9 } as u32;
    let y = yoe + era * 400 + if m <= 2 { 1 } else { 0 };
    (y, m, d)
}

pub fn days_from_civil(y: i64, m: u32, d: u32) -> i64 {
    let y = if m <= 2 { y - 1 } else { y };
    let era = y.div_euclid(400);
    let yoe = y.rem_euclid(400);
    let mp = if m > 2 { m - 3 } else { m + 9 } as i64;
    let doy = (153 * mp + 2) / 5 + d as i64 - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    era * 146097 + doe - 719468
}

const MONTHS_EN: [&str; 12] = [
    "January",
    "February",
    "March",
    "April",
    "May",
    "June",
    "July",
    "August",
    "September",
    "October",
    "November",
    "December",
];
const MONTHS_EN_SHORT: [&str; 12] = [
    "Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec",
];
const MONTHS_DE: [&str; 12] = [
    "Januar",
    "Februar",
    "März",
    "April",
    "Mai",
    "Juni",
    "Juli",
    "August",
    "September",
    "Oktober",
    "November",
    "Dezember",
];
const MONTHS_DE_SHORT: [&str; 12] = [
    "Jan.", "Feb.", "März", "Apr.", "Mai", "Juni", "Juli", "Aug.", "Sept.", "Okt.", "Nov.", "Dez.",
];
const DAYS_EN: [&str; 7] = [
    "Monday",
    "Tuesday",
    "Wednesday",
    "Thursday",
    "Friday",
    "Saturday",
    "Sunday",
];
const DAYS_EN_SHORT: [&str; 7] = ["Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"];
const DAYS_DE: [&str; 7] = [
    "Montag",
    "Dienstag",
    "Mittwoch",
    "Donnerstag",
    "Freitag",
    "Samstag",
    "Sonntag",
];
const DAYS_DE_SHORT: [&str; 7] = ["Mo.", "Di.", "Mi.", "Do.", "Fr.", "Sa.", "So."];

struct Parts {
    y: i64,
    mo: u32,
    d: u32,
    h: u32,
    mi: u32,
    s: u32,
    nanos: u32,
    /** 0 = Montag */
    wd: u32,
    doy: u32,
    off: i32,
}

fn parts(t: f64, off: i32) -> Parts {
    let local = t + off as f64;
    let secs = local.floor() as i64;
    let nanos = ((local - secs as f64) * 1e9) as u32;
    let days = secs.div_euclid(86400);
    let sod = secs.rem_euclid(86400) as u32;
    let (y, mo, d) = civil(days);
    Parts {
        y,
        mo,
        d,
        h: sod / 3600,
        mi: sod % 3600 / 60,
        s: sod % 60,
        nanos,
        wd: (days + 3).rem_euclid(7) as u32,
        doy: (days - days_from_civil(y, 1, 1) + 1) as u32,
        off,
    }
}

fn offset_text(off: i32, colon: bool, z_for_zero: bool) -> String {
    if off == 0 && z_for_zero {
        return "Z".into();
    }
    let sign = if off < 0 { '-' } else { '+' };
    let a = off.unsigned_abs();
    if colon {
        format!("{sign}{:02}:{:02}", a / 3600, a % 3600 / 60)
    } else {
        format!("{sign}{:02}{:02}", a / 3600, a % 3600 / 60)
    }
}

/** Ein java.time-Muster anwenden; None = Buchstabe, den wir nicht kennen. */
pub fn format(t: f64, off: i32, pattern: &str, lang: &str) -> Option<String> {
    let p = parts(t, off);
    let de = lang == "de";
    let chars: Vec<char> = pattern.chars().collect();
    let mut out = String::new();
    let mut i = 0;
    while i < chars.len() {
        let c = chars[i];
        if c == '\'' {
            if chars.get(i + 1) == Some(&'\'') {
                out.push('\'');
                i += 2;
                continue;
            }
            i += 1;
            while i < chars.len() {
                if chars[i] == '\'' {
                    if chars.get(i + 1) == Some(&'\'') {
                        out.push('\'');
                        i += 2;
                        continue;
                    }
                    break;
                }
                out.push(chars[i]);
                i += 1;
            }
            i += 1;
            continue;
        }
        if !c.is_ascii_alphabetic() {
            out.push(c);
            i += 1;
            continue;
        }
        let mut n = 1;
        while chars.get(i + n) == Some(&c) {
            n += 1;
        }
        i += n;
        let num = |v: u32| if n >= 2 { format!("{v:0n$}") } else { v.to_string() };
        out.push_str(&match c {
            'y' | 'u' => {
                if n == 2 {
                    format!("{:02}", p.y.rem_euclid(100))
                } else {
                    format!("{:0n$}", p.y)
                }
            }
            'M' | 'L' => match n {
                1 | 2 => num(p.mo),
                3 => (if de { MONTHS_DE_SHORT } else { MONTHS_EN_SHORT })[p.mo as usize - 1].to_string(),
                _ => (if de { MONTHS_DE } else { MONTHS_EN })[p.mo as usize - 1].to_string(),
            },
            'd' => num(p.d),
            'D' => format!("{:0n$}", p.doy),
            'E' => {
                if n >= 4 {
                    (if de { DAYS_DE } else { DAYS_EN })[p.wd as usize].to_string()
                } else {
                    (if de { DAYS_DE_SHORT } else { DAYS_EN_SHORT })[p.wd as usize].to_string()
                }
            }
            'e' | 'c' => num(p.wd + 1),
            'a' => (if p.h < 12 { "AM" } else { "PM" }).to_string(),
            'H' => num(p.h),
            'k' => num(if p.h == 0 { 24 } else { p.h }),
            'h' => num(if p.h % 12 == 0 { 12 } else { p.h % 12 }),
            'K' => num(p.h % 12),
            'm' => num(p.mi),
            's' => num(p.s),
            'S' => format!("{:09}", p.nanos)[..n.min(9)].to_string(),
            'X' => offset_text(p.off, n >= 3, true),
            'x' => offset_text(p.off, n >= 3, false),
            'Z' => offset_text(p.off, n >= 4, false),
            _ => return None,
        });
    }
    Some(out)
}

/** "UTC", "Z", "GMT", "+05:30", "+02", "-0800" → Sekunden; Namen wie Europe/Berlin kennt nur der Host. */
pub fn fixed_offset(zone: &str) -> Option<i32> {
    let z = zone.trim();
    if matches!(z.to_ascii_uppercase().as_str(), "UTC" | "Z" | "GMT" | "UT") {
        return Some(0);
    }
    let (sign, rest) = match z.as_bytes().first()? {
        b'+' => (1, &z[1..]),
        b'-' => (-1, &z[1..]),
        _ => return None,
    };
    let digits: String = rest.chars().filter(|c| *c != ':').collect();
    if !digits.chars().all(|c| c.is_ascii_digit()) {
        return None;
    }
    let (h, m) = match digits.len() {
        1 | 2 => (digits.parse::<i32>().ok()?, 0),
        4 => (digits[..2].parse::<i32>().ok()?, digits[2..].parse::<i32>().ok()?),
        _ => return None,
    };
    (h <= 18 && m < 60).then_some(sign * (h * 3600 + m * 60))
}

fn month_index(name: &str) -> Option<u32> {
    let l = name.to_ascii_lowercase();
    MONTHS_EN
        .iter()
        .position(|m| m.to_ascii_lowercase().starts_with(&l) && l.len() >= 3)
        .map(|i| i as u32 + 1)
}

#[allow(clippy::too_many_arguments)]
fn epoch(y: i64, mo: u32, d: u32, h: u32, mi: u32, s: u32, nanos: u32, off: i32) -> Option<f64> {
    if !(1..=12).contains(&mo) || d == 0 || d > 31 || h > 23 || mi > 59 || s > 60 {
        return None;
    }
    // 31. Februar und Co. ablehnen wie LocalDateTime.of
    let days = days_from_civil(y, mo, d);
    if civil(days) != (y, mo, d) {
        return None;
    }
    Some((days * 86400 + (h * 3600 + mi * 60 + s) as i64 - off as i64) as f64 + nanos as f64 / 1e9)
}

fn rfc822_zone(z: &str) -> Option<i32> {
    Some(match z.to_ascii_uppercase().as_str() {
        "UT" | "UTC" | "GMT" | "Z" => 0,
        "EST" => -5 * 3600,
        "EDT" => -4 * 3600,
        "CST" => -6 * 3600,
        "CDT" => -5 * 3600,
        "MST" => -7 * 3600,
        "MDT" => -6 * 3600,
        "PST" => -8 * 3600,
        "PDT" => -7 * 3600,
        other => return fixed_offset(other),
    })
}

/**
 * Text → Unix-Sekunden. Ohne Muster: ISO 8601, iCalendar-Basisform, RFC 822/1123. Mit Muster:
 * java.time-Buchstaben, Monats- und Tagesnamen englisch. Ohne Zone gilt `zone(at)`.
 */
pub fn parse(text: &str, pattern: &str, zone: &dyn Fn(f64) -> Option<i32>, now: f64) -> R<Option<f64>> {
    let s = text.trim();
    let local_off = |y, mo, d, h, mi, sec| {
        let guess = epoch(y, mo, d, h, mi, sec, 0, 0)?;
        zone(guess)
    };
    if !pattern.is_empty() {
        return parse_pattern(s, pattern, zone, now);
    }
    let iso = regex::Regex::new(
        r"(?i)^(\d{4})-(\d{2})-(\d{2})(?:[T ](\d{2}):(\d{2})(?::(\d{2})(?:[.,](\d{1,9}))?)?)? ?(Z|[+-]\d{2}(?::?\d{2})?)?$",
    )
    .unwrap();
    let basic = regex::Regex::new(r"(?i)^(\d{4})(\d{2})(\d{2})(?:T(\d{2})(\d{2})(\d{2})?)?(Z)?$").unwrap();
    let caps = iso
        .captures(s)
        .map(|c| (c, true))
        .or_else(|| basic.captures(s).map(|c| (c, false)));
    if let Some((c, is_iso)) = caps {
        let g = |i: usize| c.get(i).map_or(0, |m| m.as_str().parse::<u32>().unwrap_or(0));
        let y = c[1].parse::<i64>().unwrap_or(0);
        let nanos = if is_iso {
            c.get(7)
                .map_or(0, |m| format!("{:0<9}", m.as_str()).parse::<u32>().unwrap_or(0))
        } else {
            0
        };
        let last = if is_iso { 8 } else { 7 };
        let off = match c.get(last) {
            Some(z) => match fixed_offset(z.as_str()) {
                Some(o) => o,
                None => return Ok(None),
            },
            None => match local_off(y, g(2), g(3), g(4), g(5), g(6)) {
                Some(o) => o,
                None => return Ok(None),
            },
        };
        return Ok(epoch(y, g(2), g(3), g(4), g(5), g(6), nanos, off));
    }
    // RFC 1123: "Sat, 17 Oct 2026 10:04:00 GMT" (Wochentag optional)
    let rfc = regex::Regex::new(
        r"(?i)^(?:[a-z]{3},\s*)?(\d{1,2})\s+([a-z]{3})\s+(\d{4})\s+(\d{2}):(\d{2})(?::(\d{2}))?\s+(\S+)$",
    )
    .unwrap();
    if let Some(c) = rfc.captures(s) {
        let Some(mo) = month_index(&c[2]) else { return Ok(None) };
        let Some(off) = rfc822_zone(&c[7]) else { return Ok(None) };
        let g = |i: usize| c.get(i).map_or(0, |m| m.as_str().parse::<u32>().unwrap_or(0));
        return Ok(epoch(c[3].parse().unwrap_or(0), mo, g(1), g(4), g(5), g(6), 0, off));
    }
    Ok(None)
}

fn parse_pattern(s: &str, pattern: &str, zone: &dyn Fn(f64) -> Option<i32>, now: f64) -> R<Option<f64>> {
    let chars: Vec<char> = pattern.chars().collect();
    let text: Vec<char> = s.chars().collect();
    let (mut y, mut mo, mut d, mut h, mut mi, mut sec) = (None, None, None, 0u32, 0u32, 0u32);
    let mut pm: Option<bool> = None;
    let mut off: Option<i32> = None;
    let (mut i, mut j) = (0, 0);
    let take_num = |j: &mut usize, max: usize| -> Option<i64> {
        let start = *j;
        while *j < text.len() && *j - start < max && text[*j].is_ascii_digit() {
            *j += 1;
        }
        text[start..*j].iter().collect::<String>().parse().ok()
    };
    while i < chars.len() {
        let c = chars[i];
        if c == '\'' {
            i += 1;
            while i < chars.len() && chars[i] != '\'' {
                if text.get(j) != Some(&chars[i]) {
                    return Ok(None);
                }
                i += 1;
                j += 1;
            }
            i += 1;
            continue;
        }
        if !c.is_ascii_alphabetic() {
            if text.get(j) != Some(&c) {
                return Ok(None);
            }
            i += 1;
            j += 1;
            continue;
        }
        let mut n = 1;
        while chars.get(i + n) == Some(&c) {
            n += 1;
        }
        i += n;
        // Bei aneinanderhängenden Feldern (HHmm) nimmt jedes genau so viele Ziffern, wie das Muster sagt
        let adjacent = chars.get(i).is_some_and(|x| x.is_ascii_alphabetic());
        let width = if adjacent { n.max(2) } else { 9 };
        match c {
            'y' | 'u' => {
                let v = take_num(
                    &mut j,
                    if n == 2 {
                        2
                    } else if adjacent {
                        n
                    } else {
                        9
                    },
                );
                let Some(v) = v else { return Ok(None) };
                y = Some(if n == 2 { 2000 + v } else { v });
            }
            'M' | 'L' if n >= 3 => {
                let start = j;
                while j < text.len() && text[j].is_alphabetic() {
                    j += 1;
                }
                let Some(m) = month_index(&text[start..j].iter().collect::<String>()) else {
                    return Ok(None);
                };
                mo = Some(m);
                if text.get(j) == Some(&'.') && !chars.get(i).is_some_and(|x| *x == '.') {
                    j += 1;
                }
            }
            'E' => {
                while j < text.len() && text[j].is_alphabetic() {
                    j += 1;
                }
            }
            'a' => {
                let t: String = text[j..(j + 2).min(text.len())].iter().collect();
                pm = Some(t.eq_ignore_ascii_case("pm"));
                j += 2;
            }
            'X' | 'x' | 'Z' => {
                let start = j;
                while j < text.len() && (text[j].is_ascii_digit() || matches!(text[j], '+' | '-' | ':' | 'Z' | 'z')) {
                    j += 1;
                }
                let t: String = text[start..j].iter().collect();
                let Some(o) = fixed_offset(&t) else { return Ok(None) };
                off = Some(o);
            }
            _ => {
                let Some(v) = take_num(&mut j, width) else {
                    return Ok(None);
                };
                let v = v as u32;
                match c {
                    'M' | 'L' => mo = Some(v),
                    'd' => d = Some(v),
                    'H' | 'k' => h = v % 24,
                    'h' | 'K' => h = v % 12,
                    'm' => mi = v,
                    's' => sec = v,
                    'S' => {}
                    _ => return err(format!("bad time pattern '{pattern}'")),
                }
            }
        }
    }
    if j != text.len() {
        return Ok(None);
    }
    if pm == Some(true) {
        h += 12;
    }
    // Ohne Datum: heute in der Zone
    let today = {
        let o = zone(now).unwrap_or(0);
        civil(((now + o as f64) / 86400.0).floor() as i64)
    };
    let (y, mo, d) = match (y, mo, d) {
        (Some(y), Some(mo), Some(d)) => (y, mo, d),
        (None, Some(mo), Some(d)) => (today.0, mo, d),
        (None, None, None) => today,
        _ => return Ok(None),
    };
    let off = match off {
        Some(o) => o,
        None => {
            let Some(guess) = epoch(y, mo, d, h, mi, sec, 0, 0) else {
                return Ok(None);
            };
            match zone(guess) {
                Some(o) => o,
                None => return Ok(None),
            }
        }
    };
    Ok(epoch(y, mo, d, h, mi, sec, 0, off))
}

pub fn ago(seconds: f64) -> String {
    let a = seconds.abs();
    let short = if a < 60.0 {
        return "now".into();
    } else if a < 3600.0 {
        format!("{}m", (a / 60.0) as i64)
    } else if a < 86400.0 {
        format!("{}h", (a / 3600.0) as i64)
    } else if a < 7.0 * 86400.0 {
        format!("{}d", (a / 86400.0) as i64)
    } else if a < 365.0 * 86400.0 {
        format!("{}w", (a / (7.0 * 86400.0)) as i64)
    } else {
        format!("{}y", (a / (365.0 * 86400.0)) as i64)
    };
    if seconds < 0.0 { format!("in {short}") } else { short }
}

#[cfg(test)]
mod tests {
    use super::*;

    // 2026-10-17 10:04:00 UTC, ein Samstag
    const T: f64 = 1792231440.0;

    #[test]
    fn kalender() {
        assert_eq!(civil(0), (1970, 1, 1));
        assert_eq!(days_from_civil(2026, 10, 17) * 86400 + 10 * 3600 + 4 * 60, T as i64);
        assert_eq!(civil(days_from_civil(2024, 2, 29)), (2024, 2, 29));
    }

    #[test]
    fn formatieren() {
        assert_eq!(format(T, 0, "EEE HH:mm", "en").unwrap(), "Sat 10:04");
        assert_eq!(
            format(T, 7200, "EEEE, d. MMMM yyyy", "de").unwrap(),
            "Samstag, 17. Oktober 2026"
        );
        assert_eq!(format(T, 0, "dd.MM.yy h:mm a", "en").unwrap(), "17.10.26 10:04 AM");
        assert_eq!(format(187.0, 0, "m:ss", "en").unwrap(), "3:07");
        assert_eq!(format(T, 0, "'um' HH 'Uhr'''", "de").unwrap(), "um 10 Uhr'");
        assert_eq!(format(T, 19800, "HH:mm XXX", "en").unwrap(), "15:34 +05:30");
        assert!(format(T, 0, "HH:mm q", "en").is_none());
    }

    #[test]
    fn lesen() {
        let utc = |_| Some(0);
        let berlin = |_| Some(7200);
        assert_eq!(parse("2026-10-17T10:04:00Z", "", &utc, 0.0).unwrap(), Some(T));
        assert_eq!(parse("2026-10-17T12:04:00+02:00", "", &utc, 0.0).unwrap(), Some(T));
        assert_eq!(parse("2026-10-17 12:04", "", &berlin, 0.0).unwrap(), Some(T));
        assert_eq!(parse("20261017T100400Z", "", &utc, 0.0).unwrap(), Some(T));
        assert_eq!(parse("Sat, 17 Oct 2026 10:04:00 GMT", "", &utc, 0.0).unwrap(), Some(T));
        assert_eq!(parse("Sat, 17 Oct 2026 06:04:00 EDT", "", &utc, 0.0).unwrap(), Some(T));
        assert_eq!(
            parse("17.10.2026 12:04", "dd.MM.yyyy HH:mm", &berlin, 0.0).unwrap(),
            Some(T)
        );
        assert_eq!(parse("2026-02-31", "", &utc, 0.0).unwrap(), None);
        assert_eq!(parse("kein datum", "", &utc, 0.0).unwrap(), None);
        // ohne Datum: heute
        assert_eq!(parse("10:04", "HH:mm", &utc, T + 3600.0).unwrap(), Some(T));
    }

    #[test]
    fn vor() {
        assert_eq!(ago(30.0), "now");
        assert_eq!(ago(300.0), "5m");
        assert_eq!(ago(-600.0), "in 10m");
        assert_eq!(ago(3.0 * 86400.0), "3d");
    }

    #[test]
    fn zonen() {
        assert_eq!(fixed_offset("UTC"), Some(0));
        assert_eq!(fixed_offset("+05:30"), Some(19800));
        assert_eq!(fixed_offset("-08"), Some(-28800));
        assert_eq!(fixed_offset("Europe/Berlin"), None);
    }
}
