//! Zerlegt OWL-Quelltext in Tokens. Positionen sind Byte-Offsets.

use crate::CompileError;
use crate::value::parse_hex;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum T {
    Ident,
    Num,
    Str,
    Punct,
    Eof,
}

#[derive(Debug, Clone, PartialEq)]
pub enum StrPart {
    Lit(String),
    /** `${…}`: Byte-Bereich des Codes im Quelltext. */
    Code(usize, usize),
}

#[derive(Debug, Clone)]
pub struct Token {
    pub ty: T,
    pub text: String,
    pub pos: usize,
    /** Vor dem Token stand ein Zeilenumbruch. */
    pub nl: bool,
    pub num: f64,
    /** `3x2` */
    pub pair: Option<(f64, f64)>,
    pub parts: Vec<StrPart>,
}

impl Token {
    pub fn is_p(&self, p: &str) -> bool {
        self.ty == T::Punct && self.text == p
    }
    pub fn is_id(&self, w: &str) -> bool {
        self.ty == T::Ident && self.text == w
    }
    pub fn describe(&self) -> String {
        match self.ty {
            T::Eof => "end of file".into(),
            T::Str => "string".into(),
            _ => format!("'{}'", self.text),
        }
    }
}

const TWO: [&str; 8] = ["==", "!=", "<=", ">=", "&&", "||", "??", "=>"];
const ONE: &str = "{}()[],;:.?=<>+-*/%!";

pub struct Lexer<'a> {
    src: &'a str,
    b: &'a [u8],
    i: usize,
    end: usize,
    out: Vec<Token>,
    nl: bool,
}

type R<T> = Result<T, CompileError>;

fn err<T>(msg: impl Into<String>, pos: usize) -> R<T> {
    Err(CompileError::new(msg, pos))
}

impl<'a> Lexer<'a> {
    pub fn new(src: &'a str) -> Self {
        Self::range(src, 0, src.len())
    }

    pub fn range(src: &'a str, start: usize, end: usize) -> Self {
        Self {
            src,
            b: src.as_bytes(),
            i: start,
            end,
            out: Vec::new(),
            nl: false,
        }
    }

    fn ch(&self) -> char {
        self.src[self.i..].chars().next().unwrap_or('\0')
    }

    fn at(&self, j: usize) -> u8 {
        if j < self.end { self.b[j] } else { 0 }
    }

    fn starts(&self, s: &str) -> bool {
        self.src[self.i..self.end].starts_with(s)
    }

    pub fn run(mut self) -> R<Vec<Token>> {
        loop {
            self.skip_space()?;
            if self.i >= self.end {
                self.out.push(tok(T::Eof, "", self.end, true));
                return Ok(self.out);
            }
            let start = self.i;
            let c = self.ch();
            if c.is_alphabetic() || c == '_' {
                while self.i < self.end {
                    let c = self.ch();
                    if c.is_alphanumeric() || c == '_' {
                        self.i += c.len_utf8();
                    } else {
                        break;
                    }
                }
                let text = &self.src[start..self.i];
                self.add(tok(T::Ident, text, start, self.nl));
            } else if c.is_ascii_digit() {
                self.number()?;
            } else if c == '#' {
                self.i += 1;
                while self.i < self.end && self.ch().is_alphanumeric() {
                    self.i += self.ch().len_utf8();
                }
                let text = &self.src[start..self.i];
                if parse_hex(text).is_none() {
                    return err(format!("bad color '{text}'"), start);
                }
                self.add(tok(T::Num, text, start, self.nl));
            } else if c == '"' && self.starts("\"\"\"") {
                self.raw_string()?;
            } else if c == '"' {
                self.string()?;
            } else if c == '\'' {
                self.single_quoted()?;
            } else {
                let two = self.src.get(self.i..(self.i + 2).min(self.end)).unwrap_or("");
                let p = if TWO.contains(&two) {
                    two.to_string()
                } else {
                    c.to_string()
                };
                if p.len() == 1 && !ONE.contains(c) {
                    return err(format!("unexpected character '{c}'"), self.i);
                }
                self.i += p.len();
                self.add(tok(T::Punct, &p, start, self.nl));
            }
        }
    }

    fn add(&mut self, t: Token) {
        self.out.push(t);
        self.nl = false;
    }

    fn skip_space(&mut self) -> R<()> {
        while self.i < self.end {
            let c = self.ch();
            if c == '\n' {
                self.nl = true;
                self.i += 1;
            } else if c.is_whitespace() {
                self.i += c.len_utf8();
            } else if self.starts("//") {
                while self.i < self.end && self.b[self.i] != b'\n' {
                    self.i += 1;
                }
            } else if self.starts("/*") {
                let Some(rel) = self.src[self.i + 2..self.end].find("*/") else {
                    return err("unterminated comment", self.i);
                };
                let close = self.i + 2 + rel;
                if self.src[self.i..close].contains('\n') {
                    self.nl = true;
                }
                self.i = close + 2;
            } else {
                return Ok(());
            }
        }
        Ok(())
    }

    fn digits(&mut self) -> f64 {
        let start = self.i;
        while self.i < self.end && (self.b[self.i].is_ascii_digit() || self.b[self.i] == b'_') {
            self.i += 1;
        }
        if self.at(self.i) == b'.' && self.at(self.i + 1).is_ascii_digit() {
            self.i += 1;
            while self.i < self.end && self.b[self.i].is_ascii_digit() {
                self.i += 1;
            }
        }
        self.src[start..self.i].replace('_', "").parse().unwrap_or(0.0)
    }

    fn number(&mut self) -> R<()> {
        let start = self.i;
        if self.starts("0x") {
            self.i += 2;
            let s = self.i;
            while self.i < self.end && self.b[self.i].is_ascii_alphanumeric() {
                self.i += 1;
            }
            let Ok(v) = i64::from_str_radix(&self.src[s..self.i], 16) else {
                return err("bad hex number", start);
            };
            let mut t = tok(T::Num, &self.src[start..self.i], start, self.nl);
            t.num = v as f64;
            self.add(t);
            return Ok(());
        }
        let mut v = self.digits();
        if self.at(self.i) == b'x' && self.at(self.i + 1).is_ascii_digit() {
            self.i += 1;
            let h = self.digits();
            let mut t = tok(T::Num, &self.src[start..self.i], start, self.nl);
            t.num = v;
            t.pair = Some((v, h));
            self.add(t);
            return Ok(());
        }
        let unit_start = self.i;
        while self.i < self.end && self.ch().is_alphabetic() {
            self.i += self.ch().len_utf8();
        }
        match &self.src[unit_start..self.i] {
            "" | "s" | "deg" | "dp" | "px" => {}
            "ms" => v /= 1000.0,
            "m" | "min" => v *= 60.0,
            "h" => v *= 3600.0,
            unit => {
                if unit.starts_with(['e', 'E']) {
                    return err(
                        format!("unknown unit '{unit}': numbers have no exponents, write the number out"),
                        unit_start,
                    );
                }
                return err(format!("unknown unit '{unit}'"), unit_start);
            }
        }
        let mut t = tok(T::Num, &self.src[start..self.i], start, self.nl);
        t.num = v;
        self.add(t);
        Ok(())
    }

    fn escape(&mut self, out: &mut String) -> R<()> {
        let Some(e) = self.src[self.i + 1..self.end].chars().next() else {
            return err("unterminated string", self.i);
        };
        out.push(match e {
            'n' => '\n',
            't' => '\t',
            'r' => '\r',
            '0' => '\0',
            'e' => '\u{1b}',
            other => other,
        });
        self.i += 1 + e.len_utf8();
        Ok(())
    }

    fn string(&mut self) -> R<()> {
        let start = self.i;
        self.i += 1;
        let mut parts = Vec::new();
        let mut buf = String::new();
        loop {
            if self.i >= self.end || self.b[self.i] == b'\n' {
                return err("unterminated string", start);
            }
            let c = self.ch();
            if c == '"' {
                self.i += 1;
                break;
            } else if c == '\\' {
                self.escape(&mut buf)?;
            } else if c == '$' && self.at(self.i + 1) == b'{' {
                if !buf.is_empty() {
                    parts.push(StrPart::Lit(std::mem::take(&mut buf)));
                }
                let code = self.i + 2;
                self.i = self.match_brace(code)?;
                parts.push(StrPart::Code(code, self.i));
                self.i += 1;
            } else {
                buf.push(c);
                self.i += c.len_utf8();
            }
        }
        if !buf.is_empty() || parts.is_empty() {
            parts.push(StrPart::Lit(buf));
        }
        let mut t = tok(T::Str, &self.src[start..self.i], start, self.nl);
        t.parts = parts;
        self.add(t);
        Ok(())
    }

    fn match_brace(&self, from: usize) -> R<usize> {
        let mut depth = 0;
        let mut j = from;
        while j < self.end {
            match self.b[j] {
                b'{' => depth += 1,
                b'}' => {
                    if depth == 0 {
                        return Ok(j);
                    }
                    depth -= 1;
                }
                q @ (b'"' | b'\'') => {
                    j += 1;
                    while j < self.end && self.b[j] != q {
                        if self.b[j] == b'\\' {
                            j += 1;
                        }
                        j += 1;
                    }
                }
                b'\n' => return err("unterminated ${", from - 2),
                _ => {}
            }
            j += 1;
        }
        err("unterminated ${", from - 2)
    }

    fn single_quoted(&mut self) -> R<()> {
        let start = self.i;
        self.i += 1;
        let mut buf = String::new();
        loop {
            if self.i >= self.end {
                return err("unterminated string", start);
            }
            let c = self.ch();
            if c == '\'' {
                self.i += 1;
                break;
            } else if c == '\\' && matches!(self.at(self.i + 1), b'\'' | b'\\') {
                buf.push(self.b[self.i + 1] as char);
                self.i += 2;
            } else {
                buf.push(c);
                self.i += c.len_utf8();
            }
        }
        let mut t = tok(T::Str, &self.src[start..self.i], start, self.nl);
        t.parts = vec![StrPart::Lit(buf)];
        self.add(t);
        Ok(())
    }

    fn raw_string(&mut self) -> R<()> {
        let start = self.i;
        let Some(rel) = self.src[self.i + 3..self.end].find("\"\"\"") else {
            return err("unterminated \"\"\" string", start);
        };
        let close = self.i + 3 + rel;
        let body = trim_indent(&self.src[self.i + 3..close]);
        let body = body.strip_prefix('\n').map(str::to_string).unwrap_or(body);
        self.i = close + 3;
        let mut t = tok(T::Str, &self.src[start..self.i], start, self.nl);
        t.parts = vec![StrPart::Lit(body)];
        self.add(t);
        Ok(())
    }
}

fn tok(ty: T, text: &str, pos: usize, nl: bool) -> Token {
    Token {
        ty,
        text: text.to_string(),
        pos,
        nl,
        num: 0.0,
        pair: None,
        parts: Vec::new(),
    }
}

/** Wie Kotlins trimIndent: erste/letzte Leerzeile weg, gemeinsamen Einzug entfernen. */
pub fn trim_indent(s: &str) -> String {
    let mut lines: Vec<&str> = s.split('\n').collect();
    if lines.first().is_some_and(|l| l.trim().is_empty()) {
        lines.remove(0);
    }
    if lines.last().is_some_and(|l| l.trim().is_empty()) {
        lines.pop();
    }
    let indent = lines
        .iter()
        .filter(|l| !l.trim().is_empty())
        .map(|l| l.len() - l.trim_start().len())
        .min()
        .unwrap_or(0);
    lines
        .iter()
        .map(|l| {
            if l.trim().is_empty() {
                ""
            } else {
                &l[indent.min(l.len())..]
            }
        })
        .collect::<Vec<_>>()
        .join("\n")
}

#[cfg(test)]
mod tests {
    use super::*;

    fn kinds(src: &str) -> Vec<(T, String)> {
        Lexer::new(src)
            .run()
            .unwrap()
            .into_iter()
            .map(|t| (t.ty, t.text))
            .collect()
    }

    #[test]
    fn grundlagen() {
        let k = kinds("Text { text: \"hi\"; size: 3x2 } // x");
        assert_eq!(k[0], (T::Ident, "Text".into()));
        assert_eq!(k[1], (T::Punct, "{".into()));
        assert_eq!(k.last().unwrap().0, T::Eof);
        let toks = Lexer::new("3x2 500ms 5m 1_000 0xff 2.5").run().unwrap();
        assert_eq!(toks[0].pair, Some((3.0, 2.0)));
        assert_eq!(toks[1].num, 0.5);
        assert_eq!(toks[2].num, 300.0);
        assert_eq!(toks[3].num, 1000.0);
        assert_eq!(toks[4].num, 255.0);
        assert_eq!(toks[5].num, 2.5);
    }

    #[test]
    fn exponent_ist_fehler() {
        let e = Lexer::new("1e9").run().unwrap_err();
        assert!(e.message.starts_with("unknown unit 'e'"), "{}", e.message);
    }

    #[test]
    fn strings() {
        let t = Lexer::new(r#""a ${b + "}"} c\n""#).run().unwrap();
        assert_eq!(t[0].parts.len(), 3);
        assert!(matches!(&t[0].parts[0], StrPart::Lit(s) if s == "a "));
        assert!(matches!(&t[0].parts[2], StrPart::Lit(s) if s == " c\n"));
        let t = Lexer::new(r"'raw $x \' \\'").run().unwrap();
        assert!(matches!(&t[0].parts[0], StrPart::Lit(s) if s == r"raw $x ' \"));
        let t = Lexer::new("\"\"\"\n    a\n      b\n    \"\"\"").run().unwrap();
        assert!(matches!(&t[0].parts[0], StrPart::Lit(s) if s == "a\n  b"));
    }

    #[test]
    fn zeilenumbruch_und_kommentare() {
        let t = Lexer::new("a /* x\n */ b\nc").run().unwrap();
        assert!(!t[0].nl || t[0].pos == 0);
        assert!(t[1].nl);
        assert!(t[2].nl);
    }

    #[test]
    fn farben_und_fehler() {
        assert!(Lexer::new("#7aa2f7").run().is_ok());
        assert!(Lexer::new("#xyz").run().is_err());
        assert!(Lexer::new("a @ b").run().is_err());
        assert!(Lexer::new("\"offen").run().is_err());
    }
}
