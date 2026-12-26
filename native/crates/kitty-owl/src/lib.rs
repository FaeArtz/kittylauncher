//! OWL, die Widget-Sprache, kompatibel zu Omalauncher (MIT, Simon Schubert and contributors).
//! Grammatik und Wertemodell folgen dem Kotlin-Original in `owl/.../widgets/lang`; die Umsetzung hier
//! ist eigenständig in Rust.

pub mod ast;
pub mod builtins;
pub mod eval;
pub mod json;
pub mod lexer;
pub mod parser;
pub mod program;
pub mod search;
pub mod shader;
pub mod space3d;
pub mod time;
pub mod value;
pub mod paint;
pub mod wire;

pub use parser::parse;

/** Ein Fehler beim Übersetzen, mit Byte-Position im Quelltext. */
#[derive(Debug, Clone, PartialEq)]
pub struct CompileError {
    pub message: String,
    pub pos: usize,
}

impl CompileError {
    pub fn new(message: impl Into<String>, pos: usize) -> Self {
        Self {
            message: message.into(),
            pos,
        }
    }

    /** Zeile:Spalte, die Zeile und ein ^ darunter, wie upstream. */
    pub fn format(&self, src: &str) -> String {
        let pos = self.pos.min(src.len());
        let line_start = src[..pos].rfind('\n').map_or(0, |i| i + 1);
        let line_end = src[pos..].find('\n').map_or(src.len(), |i| pos + i);
        let line_no = src[..pos].matches('\n').count() + 1;
        let col = src[line_start..pos].chars().count() + 1;
        let text = src[line_start..line_end].trim_end();
        format!(
            "{line_no}:{col}: {}\n  {text}\n  {}^",
            self.message,
            " ".repeat(col - 1)
        )
    }
}

impl std::fmt::Display for CompileError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(&self.message)
    }
}

impl std::error::Error for CompileError {}
