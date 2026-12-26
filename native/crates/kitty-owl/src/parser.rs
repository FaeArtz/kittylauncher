//! Rekursiver Abstieg über die Tokens, Regel für Regel wie das Original.

use crate::CompileError;
use crate::ast::*;
use crate::lexer::{Lexer, StrPart, T, Token};
use crate::value::{Color, Value, parse_hex};

type R<T> = Result<T, CompileError>;

const BLOCK_DECLS: [&str; 3] = ["meta", "requires", "strings"];
const DECLS: [&str; 8] = [
    "source",
    "state",
    "let",
    "asset",
    "component",
    "meta",
    "requires",
    "strings",
];
const TRIGGERS: [&str; 4] = ["every", "at", "when", "on"];
const LEVELS: [&[&str]; 7] = [
    &["??"],
    &["||"],
    &["&&"],
    &["==", "!="],
    &["<", "<=", ">", ">="],
    &["+", "-"],
    &["*", "/", "%"],
];

/** Ein ganzes .owl-File. */
pub fn parse(src: &str) -> R<Widget> {
    let tokens = Lexer::new(src).run()?;
    Parser { src, tokens, p: 0 }.widget()
}

/** Nur ein Ausdruck, für Tests und die Konsole. */
pub fn parse_expr(src: &str) -> R<Expr> {
    let tokens = Lexer::new(src).run()?;
    let mut p = Parser { src, tokens, p: 0 };
    let e = p.expr()?;
    p.expect(T::Eof)?;
    Ok(e)
}

struct Parser<'a> {
    src: &'a str,
    tokens: Vec<Token>,
    p: usize,
}

impl Parser<'_> {
    fn t(&self) -> &Token {
        &self.tokens[self.p]
    }
    fn peek(&self, n: usize) -> &Token {
        &self.tokens[(self.p + n).min(self.tokens.len() - 1)]
    }
    fn next(&mut self) -> Token {
        let t = self.tokens[self.p].clone();
        if self.p < self.tokens.len() - 1 {
            self.p += 1;
        }
        t
    }
    fn fail<X>(&self, msg: impl Into<String>) -> R<X> {
        Err(CompileError::new(msg, self.t().pos))
    }
    fn fail_at<X>(&self, msg: impl Into<String>, at: &Token) -> R<X> {
        Err(CompileError::new(msg, at.pos))
    }
    fn expect(&self, ty: T) -> R<()> {
        if self.t().ty != ty {
            let name = format!("{ty:?}").to_lowercase();
            return self.fail(format!("expected {name}, found {}", self.t().describe()));
        }
        Ok(())
    }
    fn punct(&mut self, s: &str) -> R<Token> {
        if !self.t().is_p(s) {
            return self.fail(format!("expected '{s}', found {}", self.t().describe()));
        }
        Ok(self.next())
    }
    fn accept(&mut self, s: &str) -> bool {
        let ok = self.t().is_p(s);
        if ok {
            self.next();
        }
        ok
    }
    fn word_on_line(&mut self, w: &str) -> bool {
        let ok = self.t().is_id(w) && !self.t().nl;
        if ok {
            self.next();
        }
        ok
    }
    fn ident(&mut self, what: &str) -> R<String> {
        if self.t().ty != T::Ident {
            return self.fail(format!("expected {what}, found {}", self.t().describe()));
        }
        Ok(self.next().text)
    }

    fn widget(&mut self) -> R<Widget> {
        let Some(kind) = Kind::ALL.iter().copied().find(|k| self.t().is_id(k.word())) else {
            return self.fail("an owl file starts with: widget \"name\" {, face \"name\" {, app \"name\" {, panel \"name\" {, keybar \"name\" {, strip \"name\" { or wallpaper \"name\" {");
        };
        self.next();
        let name = if self.t().ty == T::Str {
            let t = self.next();
            Some(self.literal_string(&t)?)
        } else {
            None
        };
        self.punct("{")?;
        let body = self.body(true)?;
        self.punct("}")?;
        self.expect(T::Eof)?;
        Ok(Widget { kind, name, body })
    }

    fn literal_string(&self, tok: &Token) -> R<String> {
        match tok.parts.as_slice() {
            [StrPart::Lit(s)] => Ok(s.clone()),
            _ => self.fail_at("expected a plain string", tok),
        }
    }

    fn body(&mut self, top: bool) -> R<Body> {
        let mut b = Body::default();
        while !self.t().is_p("}") && self.t().ty != T::Eof {
            if self.accept(";") {
                continue;
            }
            let start = self.t().clone();
            if start.ty != T::Ident {
                return self.fail(format!(
                    "expected a property, node or declaration, found {}",
                    start.describe()
                ));
            }
            let word = start.text.as_str();
            let after = self.peek(1).clone();
            if TRIGGERS.contains(&word) && !after.is_p(":") && !after.is_p("{") {
                if !top {
                    return self.fail(format!("'{word}' is only allowed at the top of the widget"));
                }
                self.next();
                let e = self.expr()?;
                let first = word == "on" && self.t().is_id("first");
                let each = word == "on" && self.t().is_id("each");
                if first || each {
                    self.next();
                }
                if !self.t().is_p("{") {
                    return self.fail(format!(
                        "expected '{{' with the statements to run: {word} ... {{ ... }}"
                    ));
                }
                let stmts = self.handler()?;
                // `every frame { }` ist eine eigene Art
                let kind = if word == "every" && matches!(&e, Expr::Name(n, _) if n == "frame") {
                    "every frame".to_string()
                } else {
                    word.to_string()
                };
                b.decls.push(Decl::Trigger {
                    kind,
                    expr: e,
                    stmts,
                    first,
                    each,
                    pos: start.pos,
                });
            } else if word == "if" {
                let it = self.if_item()?;
                b.items.push(it);
            } else if word == "for" {
                let it = self.for_item()?;
                b.items.push(it);
            } else if word == "animate" && after.ty == T::Ident {
                self.next();
                let prop = self.ident("property to animate")?;
                self.punct(":")?;
                let value = self.expr()?;
                b.animations.push(Prop {
                    name: prop,
                    value,
                    pos: start.pos,
                });
            } else if word == "let" && !top && after.ty == T::Ident {
                self.next();
                let name = self.ident("name")?;
                self.punct("=")?;
                let value = self.expr()?;
                b.items.push(Item::Let {
                    name,
                    value,
                    pos: start.pos,
                });
            } else if DECLS.contains(&word)
                && (after.ty == T::Ident || (BLOCK_DECLS.contains(&word) && after.is_p("{")))
            {
                if !top {
                    return self.fail(format!("'{word}' is only allowed at the top of the widget"));
                }
                let d = self.decl()?;
                b.decls.push(d);
            } else if after.is_p(":") {
                self.next();
                self.next();
                let is_handler = word.len() > 2
                    && word.starts_with("on")
                    && word[2..].chars().next().is_some_and(char::is_uppercase);
                if is_handler {
                    let stmts = self.handler()?;
                    b.handlers.push(Handler {
                        name: start.text.clone(),
                        stmts: std::rc::Rc::new(stmts),
                        pos: start.pos,
                    });
                } else {
                    let value = self.expr()?;
                    b.props.push(Prop {
                        name: start.text.clone(),
                        value,
                        pos: start.pos,
                    });
                }
            } else if after.is_p("{") {
                self.next();
                self.next();
                let body = self.body(false)?;
                self.punct("}")?;
                b.items.push(Item::Node {
                    ty: start.text.clone(),
                    body,
                    pos: start.pos,
                });
            } else if after.is_p("(") && !after.nl {
                let Expr::Call(call) = self.primary()? else {
                    return self.fail_at("expected a call", &start);
                };
                let body = if self.t().is_p("{") && !self.t().nl {
                    self.next();
                    let body = self.body(false)?;
                    self.punct("}")?;
                    Some(body)
                } else {
                    None
                };
                b.items.push(Item::Call {
                    call,
                    body,
                    pos: start.pos,
                });
            } else {
                return self.fail_at(format!("expected ':' or '{{' after '{word}'"), &after);
            }
        }
        Ok(b)
    }

    fn if_item(&mut self) -> R<Item> {
        let pos = self.next().pos;
        let cond = self.expr()?;
        self.punct("{")?;
        let then = self.body(false)?;
        self.punct("}")?;
        let or_else = if self.t().is_id("else") {
            self.next();
            if self.t().is_id("if") {
                let nested = self.if_item()?;
                Some(Body {
                    items: vec![nested],
                    ..Body::default()
                })
            } else {
                self.punct("{")?;
                let b = self.body(false)?;
                self.punct("}")?;
                Some(b)
            }
        } else {
            None
        };
        Ok(Item::If {
            cond,
            then,
            or_else,
            pos,
        })
    }

    fn for_item(&mut self) -> R<Item> {
        let pos = self.next().pos;
        let name = self.ident("loop variable")?;
        let index = if self.accept(",") {
            Some(self.ident("index variable")?)
        } else {
            None
        };
        if !self.t().is_id("in") {
            return self.fail("expected 'in'");
        }
        self.next();
        let list = self.expr()?;
        let key = if self.t().is_id("key") {
            self.next();
            Some(self.expr()?)
        } else {
            None
        };
        self.punct("{")?;
        let body = self.body(false)?;
        self.punct("}")?;
        Ok(Item::For {
            name,
            index,
            list,
            key,
            body,
            pos,
        })
    }

    fn fields(&mut self, what: &str) -> R<Vec<Prop>> {
        self.punct("{")?;
        let mut fields = Vec::new();
        while !self.t().is_p("}") {
            if self.accept(";") || self.accept(",") {
                continue;
            }
            let pos = self.t().pos;
            let name = self.ident(what)?;
            self.punct(":")?;
            let value = self.expr()?;
            fields.push(Prop { name, value, pos });
        }
        self.punct("}")?;
        Ok(fields)
    }

    fn strings(&mut self, pos: usize) -> R<Decl> {
        self.punct("{")?;
        let mut sets: Vec<(String, Vec<Prop>)> = Vec::new();
        while !self.t().is_p("}") {
            if self.accept(";") || self.accept(",") {
                continue;
            }
            let first = self.t().clone();
            let lang = self.ident("language, like en")?;
            let ok = (2..=3).contains(&lang.len()) && lang.chars().all(|c| c.is_ascii_lowercase());
            if !ok {
                return self.fail_at("a language is its code in lowercase, like en, id or pt", &first);
            }
            if sets.iter().any(|(l, _)| *l == lang) {
                return self.fail_at(format!("strings has {lang} twice"), &first);
            }
            self.punct("{")?;
            let mut fields: Vec<Prop> = Vec::new();
            while !self.t().is_p("}") {
                if self.accept(";") || self.accept(",") {
                    continue;
                }
                let at = self.t().clone();
                let name = self.ident("string name")?;
                if fields.iter().any(|f| f.name == name) {
                    return self.fail_at(format!("{lang} has {name} twice"), &at);
                }
                self.punct(":")?;
                let value = self.expr()?;
                fields.push(Prop {
                    name,
                    value,
                    pos: at.pos,
                });
            }
            self.punct("}")?;
            sets.push((lang, fields));
        }
        self.punct("}")?;
        Ok(Decl::Strings { sets, pos })
    }

    fn decl(&mut self) -> R<Decl> {
        let kw = self.next();
        match kw.text.as_str() {
            "strings" => return self.strings(kw.pos),
            "meta" => {
                return Ok(Decl::Meta {
                    fields: self.fields("meta field")?,
                    pos: kw.pos,
                });
            }
            "requires" => {
                return Ok(Decl::Requires {
                    fields: self.fields("requires field")?,
                    pos: kw.pos,
                });
            }
            _ => {}
        }
        let name = self.ident("name")?;
        if kw.text == "component" {
            if !name.chars().next().is_some_and(char::is_uppercase) {
                return self.fail_at("component names start with a capital letter", &kw);
            }
            let mut params = Vec::new();
            if self.accept("(") {
                while !self.t().is_p(")") {
                    let param = self.ident("parameter")?;
                    let default = if self.accept("=") { Some(self.expr()?) } else { None };
                    params.push((param, default));
                    if !self.accept(",") {
                        break;
                    }
                }
                self.punct(")")?;
            }
            self.punct("{")?;
            let body = self.body(false)?;
            self.punct("}")?;
            return Ok(Decl::Component {
                name,
                params,
                body,
                pos: kw.pos,
            });
        }
        self.punct("=")?;
        match kw.text.as_str() {
            "state" => {
                let init = self.expr()?;
                let mut persist = self.word_on_line("persist");
                let secret = self.word_on_line("secret");
                if !persist {
                    persist = self.word_on_line("persist");
                }
                if persist && secret {
                    return self.fail("a secret is kept already; it's state x = null secret, without persist");
                }
                Ok(Decl::State {
                    name,
                    init,
                    persist,
                    secret,
                    pos: kw.pos,
                })
            }
            "let" => {
                let value = self.expr()?;
                let persist = self.word_on_line("persist");
                Ok(Decl::Let {
                    name,
                    value,
                    persist,
                    pos: kw.pos,
                })
            }
            "asset" => {
                if !self.t().is_id("base64") {
                    return self.fail("expected base64\"...\"");
                }
                self.next();
                self.expect(T::Str)?;
                let t = self.next();
                let base64 = self
                    .literal_string(&t)?
                    .chars()
                    .filter(|c| !c.is_whitespace())
                    .collect();
                Ok(Decl::Asset {
                    name,
                    base64,
                    pos: kw.pos,
                })
            }
            _ => {
                let expr = self.expr()?;
                let (mut every, mut json, mut timeout, mut status, mut optional) = (None, false, None, false, false);
                while self.t().ty == T::Ident && !self.t().nl {
                    match self.t().text.as_str() {
                        "every" => {
                            self.next();
                            every = Some(self.unary()?);
                        }
                        "json" => {
                            self.next();
                            json = true;
                        }
                        "timeout" => {
                            self.next();
                            timeout = Some(self.unary()?);
                        }
                        "status" => {
                            self.next();
                            status = true;
                        }
                        "optional" => {
                            self.next();
                            optional = true;
                        }
                        _ => break,
                    }
                }
                Ok(Decl::Source {
                    name,
                    expr,
                    every,
                    json,
                    timeout,
                    status,
                    optional,
                    pos: kw.pos,
                })
            }
        }
    }

    fn handler(&mut self) -> R<Vec<Stmt>> {
        if self.t().is_p("{") {
            self.block()
        } else {
            Ok(vec![self.stmt()?])
        }
    }

    fn block(&mut self) -> R<Vec<Stmt>> {
        self.punct("{")?;
        let mut out = Vec::new();
        while !self.t().is_p("}") {
            if self.accept(";") {
                continue;
            }
            out.push(self.stmt()?);
        }
        self.punct("}")?;
        Ok(out)
    }

    fn stmt(&mut self) -> R<Stmt> {
        let start = self.t().clone();
        if start.ty == T::Ident && self.peek(1).is_p("=") {
            self.next();
            self.next();
            let value = self.expr()?;
            return Ok(Stmt::Assign {
                name: start.text,
                value,
                pos: start.pos,
            });
        }
        if start.is_id("if") {
            self.next();
            let cond = self.expr()?;
            if !self.t().is_p("{") {
                return self.fail("expected '{' with the statements to run: if ... { ... }");
            }
            let then = self.block()?;
            let or_else = if self.t().is_id("else") {
                self.next();
                if self.t().is_id("if") {
                    vec![self.stmt()?]
                } else {
                    self.block()?
                }
            } else {
                Vec::new()
            };
            return Ok(Stmt::If {
                cond,
                then,
                or_else,
                pos: start.pos,
            });
        }
        if start.is_id("let") && self.peek(1).ty == T::Ident && self.peek(2).is_p("=") {
            self.next();
            let name = self.next().text;
            self.next();
            let value = self.expr()?;
            return Ok(Stmt::Let {
                name,
                value,
                pos: start.pos,
            });
        }
        match self.expr()? {
            Expr::Call(call) => Ok(Stmt::Do { call, pos: start.pos }),
            _ => self.fail_at(
                "expected an assignment (x = ...) or an action like run(\"...\")",
                &start,
            ),
        }
    }

    fn expr(&mut self) -> R<Expr> {
        let c = self.binary(0)?;
        if self.t().is_p("?") {
            let q = self.next();
            let a = self.expr()?;
            self.punct(":")?;
            let b = self.expr()?;
            return Ok(Expr::Cond(Box::new(c), Box::new(a), Box::new(b), q.pos));
        }
        Ok(c)
    }

    fn binary(&mut self, level: usize) -> R<Expr> {
        if level == LEVELS.len() {
            return self.unary();
        }
        let mut left = self.binary(level + 1)?;
        while self.t().ty == T::Punct && LEVELS[level].contains(&self.t().text.as_str()) {
            let op = self.next();
            let right = self.binary(level + 1)?;
            left = Expr::Binary(op.text, Box::new(left), Box::new(right), op.pos);
        }
        Ok(left)
    }

    fn unary(&mut self) -> R<Expr> {
        if self.t().is_p("!") || self.t().is_p("-") {
            let op = self.next();
            let e = self.unary()?;
            return Ok(Expr::Unary(op.text, Box::new(e), op.pos));
        }
        let p = self.primary()?;
        self.postfix(p)
    }

    fn postfix(&mut self, mut e: Expr) -> R<Expr> {
        loop {
            if self.t().is_p(".") {
                self.next();
                let name_tok = self.t().clone();
                let name = if self.t().ty == T::Num {
                    self.next().text
                } else {
                    self.ident("field name")?
                };
                if self.t().is_p("(") && !self.t().nl {
                    let (mut args, named) = self.args()?;
                    args.insert(0, e);
                    e = Expr::Call(Call {
                        name,
                        args,
                        named,
                        pos: name_tok.pos,
                    });
                } else {
                    e = Expr::Member(Box::new(e), name, name_tok.pos);
                }
            } else if self.t().is_p("[") && !self.t().nl {
                let open = self.next();
                let index = self.expr()?;
                self.punct("]")?;
                e = Expr::Index(Box::new(e), Box::new(index), open.pos);
            } else {
                return Ok(e);
            }
        }
    }

    #[allow(clippy::type_complexity)]
    fn args(&mut self) -> R<(Vec<Expr>, Vec<(String, Expr)>)> {
        self.punct("(")?;
        let (mut args, mut named) = (Vec::new(), Vec::new());
        while !self.t().is_p(")") {
            if self.t().ty == T::Ident && self.peek(1).is_p(":") {
                let name = self.next().text;
                self.next();
                named.push((name, self.expr()?));
            } else {
                if !named.is_empty() {
                    return self.fail("positional arguments go before named ones");
                }
                args.push(self.expr()?);
            }
            if !self.accept(",") {
                break;
            }
        }
        self.punct(")")?;
        Ok((args, named))
    }

    fn is_lambda_ahead(&self) -> bool {
        if self.t().ty == T::Ident {
            return self.peek(1).is_p("=>");
        }
        if !self.t().is_p("(") {
            return false;
        }
        let mut n = 1;
        loop {
            let tok = self.peek(n);
            if tok.is_p(")") {
                return self.peek(n + 1).is_p("=>");
            } else if tok.ty == T::Ident || tok.is_p(",") {
                n += 1;
            } else {
                return false;
            }
        }
    }

    fn primary(&mut self) -> R<Expr> {
        let tok = self.t().clone();
        if self.is_lambda_ahead() {
            let mut params = Vec::new();
            if self.accept("(") {
                while !self.t().is_p(")") {
                    params.push(self.ident("parameter")?);
                    if !self.accept(",") {
                        break;
                    }
                }
                self.punct(")")?;
            } else {
                params.push(self.ident("name")?);
            }
            self.punct("=>")?;
            let body = self.expr()?;
            return Ok(Expr::Lambda(params, Box::new(body), tok.pos));
        }
        match tok.ty {
            T::Num => {
                self.next();
                Ok(if tok.text.starts_with('#') {
                    Expr::Lit(
                        Value::Color(Color {
                            theme: None,
                            argb: parse_hex(&tok.text).unwrap_or(0),
                        }),
                        tok.pos,
                    )
                } else if let Some((a, b)) = tok.pair {
                    Expr::Lit(Value::list(vec![Value::Num(a), Value::Num(b)]), tok.pos)
                } else {
                    Expr::Lit(Value::Num(tok.num), tok.pos)
                })
            }
            T::Str => {
                self.next();
                self.string_expr(&tok)
            }
            T::Ident => {
                self.next();
                Ok(match tok.text.as_str() {
                    "true" => Expr::Lit(Value::Bool(true), tok.pos),
                    "false" => Expr::Lit(Value::Bool(false), tok.pos),
                    "null" => Expr::Lit(Value::Null, tok.pos),
                    _ if self.t().is_p("(") && !self.t().nl => {
                        let (args, named) = self.args()?;
                        Expr::Call(Call {
                            name: tok.text,
                            args,
                            named,
                            pos: tok.pos,
                        })
                    }
                    _ => Expr::Name(tok.text, tok.pos),
                })
            }
            T::Punct => match tok.text.as_str() {
                "(" => {
                    self.next();
                    let e = self.expr()?;
                    self.punct(")")?;
                    Ok(e)
                }
                "[" => {
                    self.next();
                    let mut items = Vec::new();
                    while !self.t().is_p("]") {
                        items.push(self.expr()?);
                        if !self.accept(",") {
                            break;
                        }
                    }
                    self.punct("]")?;
                    Ok(Expr::List(items, tok.pos))
                }
                "{" => {
                    self.next();
                    let mut entries = Vec::new();
                    while !self.t().is_p("}") {
                        let key = match self.t().ty {
                            T::Ident => self.next().text,
                            T::Str => {
                                let t = self.next();
                                self.literal_string(&t)?
                            }
                            _ => return self.fail("expected a key"),
                        };
                        self.punct(":")?;
                        entries.push((key, self.expr()?));
                        if !self.accept(",") {
                            self.accept(";");
                        }
                    }
                    self.punct("}")?;
                    Ok(Expr::Map(entries, tok.pos))
                }
                _ => self.fail(format!("expected a value, found {}", tok.describe())),
            },
            T::Eof => self.fail("expected a value, found end of file"),
        }
    }

    fn string_expr(&mut self, tok: &Token) -> R<Expr> {
        if let [StrPart::Lit(s)] = tok.parts.as_slice() {
            return Ok(Expr::Lit(Value::str(s.as_str()), tok.pos));
        }
        let mut parts = Vec::new();
        for part in &tok.parts {
            match part {
                StrPart::Lit(s) => parts.push(Expr::Lit(Value::str(s.as_str()), tok.pos)),
                StrPart::Code(a, b) => {
                    let tokens = Lexer::range(self.src, *a, *b).run()?;
                    let mut sub = Parser {
                        src: self.src,
                        tokens,
                        p: 0,
                    };
                    let e = sub.expr()?;
                    sub.expect(T::Eof)?;
                    parts.push(e);
                }
            }
        }
        Ok(Expr::Interp(parts, tok.pos))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const MEMORY: &str = r#"
widget "memory" {
  page: 1
  order: 2
  size: 3x4
  minSize: 2x3
  source mem = cmd("free -b | awk '/Mem:/ {print $2, $3}'") every 5s
  let used = num(words(mem)[1])
  let total = num(words(mem)[0])
  let pct = total ? used / total * 100 : null
  let hist = history(pct, 40)

  onTap: terminal("btop")

  Column {
    Text { text: "memory"; style: muted }
    Text { text: "${round(pct)}%"; style: title; color: pct > 85 ? red : foreground }
    Progress { value: pct; animate value: spring() }
    Sparkline { values: hist; min: 0; max: 100; area: true; fill: width; weight: 1 }
  }
}
"#;

    #[test]
    fn beispiel_aus_der_doku() {
        let w = parse(MEMORY).unwrap();
        assert_eq!(w.kind, Kind::Widget);
        assert_eq!(w.name.as_deref(), Some("memory"));
        assert_eq!(w.body.props.len(), 4);
        assert_eq!(w.body.decls.len(), 5);
        assert_eq!(w.body.handlers[0].name, "onTap");
        let Item::Node { ty, body, .. } = &w.body.items[0] else {
            panic!()
        };
        assert_eq!(ty, "Column");
        assert_eq!(body.items.len(), 4);
        let Item::Node { body: progress, .. } = &body.items[2] else {
            panic!()
        };
        assert_eq!(progress.animations[0].name, "value");
        let Decl::Source { every, .. } = &w.body.decls[0] else {
            panic!()
        };
        assert!(matches!(every, Some(Expr::Lit(Value::Num(n), _)) if *n == 5.0));
    }

    #[test]
    fn vorrang_und_lambdas() {
        let e = parse_expr("a + b * c ?? d").unwrap();
        let Expr::Binary(op, _, _, _) = &e else { panic!() };
        assert_eq!(op, "??");
        let e = parse_expr("xs.filter(p => p.cpu > 1).sortBy((a) => -a.cpu).take(5)").unwrap();
        let Expr::Call(c) = e else { panic!() };
        assert_eq!(c.name, "take");
        let e = parse_expr("c ? x : y ? 1 : 2").unwrap();
        assert!(matches!(e, Expr::Cond(..)));
        let e = parse_expr("info.list.0.name").unwrap();
        assert!(matches!(e, Expr::Member(..)));
        let e = parse_expr("fmtNum(x, digits: 2)").unwrap();
        let Expr::Call(c) = e else { panic!() };
        assert_eq!(c.named[0].0, "digits");
    }

    #[test]
    fn trigger_und_handler() {
        let w = parse(
            r#"widget "t" {
              state n = 0 persist
              state key = null secret
              every 5s { n = n + 1 }
              every frame { n = n }
              on n first { notify("a", "b") }
              Button { text: "x"; onTap: { if n > 2 { n = 0 } else { n = n + 1 }; run("true") } }
            }"#,
        )
        .unwrap();
        let kinds: Vec<_> = w.body.decls.iter().map(|d| d.name().to_string()).collect();
        assert_eq!(kinds, ["n", "key", "every", "every frame", "on"]);
        assert!(matches!(&w.body.decls[0], Decl::State { persist: true, .. }));
        assert!(matches!(
            &w.body.decls[1],
            Decl::State {
                secret: true,
                persist: false,
                ..
            }
        ));
        assert!(matches!(&w.body.decls[4], Decl::Trigger { first: true, .. }));
    }

    #[test]
    fn komponenten_for_if() {
        let w = parse(
            r#"widget "c" {
              meta { owl: 12; description: "x" }
              component Chip(label, color = accent) { Text { text: label; color: color } }
              Column {
                let k = 3
                for x, i in [1, 2] key x { Chip(label: "${x}") }
                if k > 2 { Spacer {} } else if k { Text { text: "a" } } else { Text { text: "b" } }
              }
            }"#,
        )
        .unwrap();
        assert_eq!(w.level(), 12);
        let Item::Node { body, .. } = &w.body.items[0] else {
            panic!()
        };
        assert!(matches!(body.items[0], Item::Let { .. }));
        let Item::For {
            index, key, body: fb, ..
        } = &body.items[1]
        else {
            panic!()
        };
        assert_eq!(index.as_deref(), Some("i"));
        assert!(key.is_some());
        assert!(matches!(fb.items[0], Item::Call { .. }));
    }

    #[test]
    fn fehler_mit_position() {
        let src = "widget \"x\" {\n  Text { text: }\n}";
        let e = parse(src).unwrap_err();
        assert_eq!(
            e.format(src).lines().next().unwrap(),
            "2:16: expected a value, found '}'"
        );
        assert!(parse("gadget {}").is_err());
        assert!(parse("widget { source x = 1 }").is_ok());
        assert!(parse("widget { Column { state x = 1 } }").is_err());
    }
}
