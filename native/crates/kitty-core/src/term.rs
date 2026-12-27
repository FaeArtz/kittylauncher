//! Terminal-Sitzung: PTY + alacritty_terminal. Ein Lesethread füttert den Emulator,
//! die UI holt sich per [Session::snapshot] fertig aufgelöste Zellen (RGB, Flags).

use std::fs::File;
use std::io::{Read, Write};
use std::os::fd::AsRawFd;
use std::sync::atomic::{AtomicU32, AtomicU64, Ordering};
use std::sync::{Arc, Mutex};
use std::thread;

use alacritty_terminal::event::{Event, EventListener};
use alacritty_terminal::grid::{Dimensions, Scroll};
use alacritty_terminal::index::{Column, Line, Point, Side};
use alacritty_terminal::selection::{Selection, SelectionType};
use alacritty_terminal::term::cell::Flags;
use alacritty_terminal::term::test::TermSize;
use alacritty_terminal::term::{Config, Term, TermMode};
use alacritty_terminal::vte::ansi::{Color, CursorShape, NamedColor, Processor, Rgb};

use crate::pty;

/// finn-term (linux-rice/finn-term-theme): color0..15, dann Vordergrund, Hintergrund, Cursor.
pub const PALETTE: [u32; 16] = [
    0x060409, 0xff5ca8, 0x8a63d2, 0xd7a7ff, 0x6b4fa3, 0xff7ad9, 0x7fd6e8, 0xcbbde0, //
    0x4d3a6e, 0xff7ad9, 0xb48cff, 0xe6c8ff, 0x9d7fe0, 0xffa3e6, 0xa8e6f2, 0xf5eefc,
];
pub const FOREGROUND: u32 = 0xcbbde0;
pub const BACKGROUND: u32 = 0x060409;
pub const CURSOR: u32 = 0xff7ad9;

/// Gewähltes Theme, gilt für alle Sitzungen: color0..15, Vordergrund, Hintergrund, Cursor.
static THEME: [AtomicU32; 19] = {
    let mut t = [const { AtomicU32::new(0) }; 19];
    let mut i = 0;
    while i < 16 {
        t[i] = AtomicU32::new(PALETTE[i]);
        i += 1;
    }
    t[FG] = AtomicU32::new(FOREGROUND);
    t[BG] = AtomicU32::new(BACKGROUND);
    t[CUR] = AtomicU32::new(CURSOR);
    t
};
const FG: usize = 16;
const BG: usize = 17;
const CUR: usize = 18;

fn theme(i: usize) -> u32 {
    THEME[i].load(Ordering::Relaxed)
}

/// Falsche Länge wird ignoriert. Die Ansichten holen danach selbst einen neuen Snapshot.
pub fn set_theme(colors: &[u32]) {
    if colors.len() == THEME.len() {
        for (slot, c) in THEME.iter().zip(colors) {
            slot.store(c & 0xff_ffff, Ordering::Relaxed);
        }
    }
}

// Bits, die Kotlin pro Zelle bekommt (unabhängig von alacrittys internen Werten).
pub const F_BOLD: i32 = 1;
pub const F_ITALIC: i32 = 2;
pub const F_UNDERLINE: i32 = 4;
pub const F_STRIKE: i32 = 8;
pub const F_WIDE: i32 = 16;
pub const F_SPACER: i32 = 32;
pub const F_SELECTED: i32 = 64;

// Modus-Bits im Kopf, die die Tastatur braucht.
pub const M_APP_CURSOR: i32 = 1;
pub const M_BRACKETED_PASTE: i32 = 2;
pub const M_ALT_SCREEN: i32 = 4;
/// Das Programm will Mausklicks sehen (htop, btop, vim).
pub const M_MOUSE: i32 = 8;
/// … und zwar in der neuen Schreibweise (1006), sonst in der alten.
pub const M_SGR_MOUSE: i32 = 16;
/// Im Vollbild wird aus dem Mausrad Pfeil hoch/runter (less, man).
pub const M_ALT_SCROLL: i32 = 32;

/// Wortgrenzen beim Markieren: wie bei alacritty, aber ohne ":", damit ein langer Druck ganze Adressen nimmt.
const WORD_ENDS: &str = ",│`|\"' ()[]{}<>\t";

/// Schritte beim Markieren mit dem Finger, siehe [Session::select].
pub const SELECT_CLEAR: i32 = 0;
pub const SELECT_WORD: i32 = 1;
pub const SELECT_GRAB_START: i32 = 2;
pub const SELECT_GRAB_END: i32 = 3;
pub const SELECT_TO: i32 = 4;
pub const SELECT_ALL: i32 = 5;

/// Kein Anfang, kein Ende: es ist nichts markiert.
pub const NO_SELECTION: i32 = i32::MIN;

/// Länge des Kopfs von [Session::snapshot].
pub const HEADER: usize = 12;

#[derive(Clone)]
struct Listener {
    writer: Arc<Mutex<File>>,
}

impl EventListener for Listener {
    fn send_event(&self, event: Event) {
        // Antworten des Terminals (Cursorposition, Geräteattribute…) gehen ans Programm zurück.
        if let Event::PtyWrite(text) = event {
            let _ = self.writer.lock().unwrap().write_all(text.as_bytes());
        }
    }
}

pub struct Session {
    pid: libc::pid_t,
    master: Arc<Mutex<File>>,
    term: Arc<Mutex<Term<Listener>>>,
    generation: Arc<AtomicU64>,
    /// -1 solange es läuft, sonst Exit-Code.
    exit: Arc<Mutex<Option<i32>>>,
    /// Was beim Ziehen markiert bleibt: das Wort vom langen Druck, oder die Ecke gegenüber dem Griff.
    anchor: Mutex<Option<(Point, Point)>>,
}

fn rgb(c: Rgb) -> u32 {
    (c.r as u32) << 16 | (c.g as u32) << 8 | c.b as u32
}

fn dim(c: u32) -> u32 {
    let f = |s: u32| (((c >> s) & 0xff) * 2 / 3) << s;
    f(16) | f(8) | f(0)
}

/// xterm-256: 16 Grundfarben, 6×6×6-Würfel, 24 Graustufen.
pub fn indexed(i: u8) -> u32 {
    match i {
        0..=15 => theme(i as usize),
        16..=231 => {
            let i = i - 16;
            let step = |v: u8| if v == 0 { 0 } else { 55 + v as u32 * 40 };
            step(i / 36) << 16 | step(i / 6 % 6) << 8 | step(i % 6)
        }
        232..=255 => {
            let v = 8 + (i - 232) as u32 * 10;
            v << 16 | v << 8 | v
        }
    }
}

fn resolve(color: Color, colors: &alacritty_terminal::term::color::Colors, bold: bool) -> u32 {
    let pick = |idx: usize, default: u32| colors[idx].map(rgb).unwrap_or(default);
    match color {
        Color::Spec(c) => rgb(c),
        Color::Indexed(i) => {
            // Fett + Grundfarbe 0-7 = helle Variante, wie in kitty mit bold_is_bright
            let i = if bold && i < 8 { i + 8 } else { i };
            pick(i as usize, indexed(i))
        }
        Color::Named(n) => {
            let idx = n as usize;
            match n {
                NamedColor::Foreground | NamedColor::BrightForeground => pick(idx, theme(FG)),
                NamedColor::Background => pick(idx, theme(BG)),
                NamedColor::Cursor => pick(idx, theme(CUR)),
                NamedColor::DimForeground => dim(pick(NamedColor::Foreground as usize, theme(FG))),
                _ if idx < 16 => {
                    let i = if bold && idx < 8 { idx + 8 } else { idx };
                    pick(i, theme(i))
                }
                // Dim-Varianten der 8 Grundfarben
                _ => {
                    let base = idx - NamedColor::DimBlack as usize;
                    dim(pick(base, theme(base.min(7))))
                }
            }
        }
    }
}

impl Session {
    pub fn start(argv: &[String], env: &[String], cwd: &str, rows: u16, cols: u16) -> std::io::Result<Session> {
        let child = pty::spawn(argv, env, cwd, rows, cols)?;
        let reader = File::from(child.master.try_clone()?);
        let master = Arc::new(Mutex::new(File::from(child.master)));
        let listener = Listener { writer: master.clone() };
        let size = TermSize::new(cols as usize, rows as usize);
        let term = Arc::new(Mutex::new(Term::new(
            Config {
                semantic_escape_chars: WORD_ENDS.to_owned(),
                ..Config::default()
            },
            &size,
            listener,
        )));
        let generation = Arc::new(AtomicU64::new(1));
        let exit = Arc::new(Mutex::new(None));

        let (t, g, e, pid) = (term.clone(), generation.clone(), exit.clone(), child.pid);
        thread::Builder::new().name("kitty-pty".into()).spawn(move || {
            let mut reader = reader;
            let mut parser: Processor = Processor::new();
            let mut buf = vec![0u8; 1 << 16];
            loop {
                match reader.read(&mut buf) {
                    Ok(0) => break,
                    Ok(n) => {
                        parser.advance(&mut *t.lock().unwrap(), &buf[..n]);
                        g.fetch_add(1, Ordering::Release);
                    }
                    Err(err) if err.kind() == std::io::ErrorKind::Interrupted => continue,
                    // EIO: Slave-Seite zu, das Programm ist fertig
                    Err(_) => break,
                }
            }
            *e.lock().unwrap() = Some(pty::wait(pid).unwrap_or(-1));
            g.fetch_add(1, Ordering::Release);
        })?;

        Ok(Session {
            pid,
            master,
            term,
            generation,
            exit,
            anchor: Mutex::new(None),
        })
    }

    /// Markiert mit dem Finger; `row`/`col` zählen im sichtbaren Ausschnitt.
    /// WORD nimmt das Wort dort, GRAB_* fasst einen Griff an, TO zieht bis dorthin.
    pub fn select(&self, step: i32, row: i32, col: i32) {
        let mut term = self.term.lock().unwrap();
        let mut anchor = self.anchor.lock().unwrap();
        let rows = term.screen_lines() as i32;
        let offset = term.grid().display_offset() as i32;
        let at = Point::new(
            Line(row.clamp(0, rows - 1) - offset),
            Column(col.clamp(0, term.columns() as i32 - 1) as usize),
        );
        let range = term.selection.as_ref().and_then(|s| s.to_range(&term));
        let simple = |from: Point, to: Point| {
            let mut s = Selection::new(SelectionType::Simple, from, Side::Left);
            s.update(to, Side::Right);
            Some(s)
        };
        match step {
            SELECT_WORD => {
                term.selection = Some(Selection::new(SelectionType::Semantic, at, Side::Left));
                let word = term.selection.as_ref().and_then(|s| s.to_range(&term));
                *anchor = word.map(|w| (w.start, w.end));
            }
            SELECT_GRAB_START => *anchor = range.map(|r| (r.end, r.end)),
            SELECT_GRAB_END => *anchor = range.map(|r| (r.start, r.start)),
            SELECT_TO => {
                if let Some((start, end)) = *anchor {
                    term.selection = simple(start.min(at), end.max(at));
                }
            }
            SELECT_ALL => {
                let top = Point::new(term.topmost_line(), Column(0));
                let end = Point::new(term.bottommost_line(), term.last_column());
                term.selection = simple(top, end);
            }
            _ => {
                term.selection = None;
                *anchor = None;
            }
        }
        drop(term);
        self.generation.fetch_add(1, Ordering::Release);
    }

    pub fn selected_text(&self) -> Option<String> {
        self.term
            .lock()
            .unwrap()
            .selection_to_string()
            .filter(|t| !t.is_empty())
    }

    pub fn write(&self, bytes: &[u8]) -> std::io::Result<()> {
        // Tippen springt zurück ans Ende, wie in jedem Terminal.
        self.term.lock().unwrap().scroll_display(Scroll::Bottom);
        self.master.lock().unwrap().write_all(bytes)
    }

    pub fn resize(&self, rows: u16, cols: u16) -> std::io::Result<()> {
        if rows == 0 || cols == 0 {
            return Ok(());
        }
        self.term
            .lock()
            .unwrap()
            .resize(TermSize::new(cols as usize, rows as usize));
        self.generation.fetch_add(1, Ordering::Release);
        pty::resize(self.master.lock().unwrap().as_raw_fd(), rows, cols)
    }

    /// Programm, das gerade die Tastatur hat.
    pub fn program(&self) -> Option<String> {
        pty::foreground(self.master.lock().unwrap().as_raw_fd())
    }

    pub fn scroll(&self, lines: i32) {
        self.term.lock().unwrap().scroll_display(Scroll::Delta(lines));
        self.generation.fetch_add(1, Ordering::Release);
    }

    pub fn generation(&self) -> u64 {
        self.generation.load(Ordering::Acquire)
    }

    pub fn exit_code(&self) -> Option<i32> {
        *self.exit.lock().unwrap()
    }

    pub fn kill(&self) {
        if self.exit_code().is_none() {
            let _ = pty::signal(self.pid, libc::SIGHUP);
        }
    }

    /// Kopf: generation (low 31 bit), rows, cols, cursor_row (-1 = versteckt), cursor_col, mode, exit (-1 läuft), scrolled,
    /// Markierung von Zeile/Spalte bis Zeile/Spalte einschließlich ([NO_SELECTION] = keine; Zeilen auch außerhalb des Bilds).
    /// Danach pro Zelle 4 Ints: Codepoint, Vordergrund-RGB, Hintergrund-RGB, Flags.
    pub fn snapshot(&self) -> Vec<i32> {
        let generation = self.generation();
        let exit = self.exit_code().unwrap_or(-1);
        let term = self.term.lock().unwrap();
        let rows = term.screen_lines();
        let cols = term.columns();
        let content = term.renderable_content();
        let offset = content.display_offset as i32;
        let mut out = vec![0i32; HEADER + rows * cols * 4];
        let mode = content.mode;
        let mut m = 0;
        if mode.contains(TermMode::APP_CURSOR) {
            m |= M_APP_CURSOR;
        }
        if mode.contains(TermMode::BRACKETED_PASTE) {
            m |= M_BRACKETED_PASTE;
        }
        if mode.contains(TermMode::ALT_SCREEN) {
            m |= M_ALT_SCREEN;
        }
        if mode.intersects(TermMode::MOUSE_MODE) {
            m |= M_MOUSE;
        }
        if mode.contains(TermMode::SGR_MOUSE) {
            m |= M_SGR_MOUSE;
        }
        if mode.contains(TermMode::ALTERNATE_SCROLL) {
            m |= M_ALT_SCROLL;
        }
        let selection = content.selection;
        let ends = match selection {
            Some(r) => [
                r.start.line.0 + offset,
                r.start.column.0 as i32,
                r.end.line.0 + offset,
                r.end.column.0 as i32,
            ],
            None => [NO_SELECTION; 4],
        };
        let cursor = content.cursor;
        let cursor_row = cursor.point.line.0 + offset;
        let hidden = cursor.shape == CursorShape::Hidden || !(0..rows as i32).contains(&cursor_row);
        out[..HEADER].copy_from_slice(&[
            (generation & 0x7fff_ffff) as i32,
            rows as i32,
            cols as i32,
            if hidden { -1 } else { cursor_row },
            cursor.point.column.0 as i32,
            m,
            exit,
            offset,
            ends[0],
            ends[1],
            ends[2],
            ends[3],
        ]);
        let colors = content.colors;
        for item in content.display_iter {
            let row = item.point.line.0 + offset;
            let col = item.point.column.0;
            if row < 0 || row as usize >= rows || col >= cols {
                continue;
            }
            let cell = item.cell;
            let bold = cell.flags.contains(Flags::BOLD);
            let mut fg = resolve(cell.fg, colors, bold);
            let mut bg = resolve(cell.bg, colors, false);
            if cell.flags.contains(Flags::DIM) {
                fg = dim(fg);
            }
            if cell.flags.contains(Flags::INVERSE) {
                std::mem::swap(&mut fg, &mut bg);
            }
            if cell.flags.contains(Flags::HIDDEN) {
                fg = bg;
            }
            let mut f = 0;
            if bold {
                f |= F_BOLD;
            }
            if cell.flags.contains(Flags::ITALIC) {
                f |= F_ITALIC;
            }
            if cell.flags.intersects(Flags::ALL_UNDERLINES) {
                f |= F_UNDERLINE;
            }
            if cell.flags.contains(Flags::STRIKEOUT) {
                f |= F_STRIKE;
            }
            if cell.flags.contains(Flags::WIDE_CHAR) {
                f |= F_WIDE;
            }
            if cell
                .flags
                .intersects(Flags::WIDE_CHAR_SPACER | Flags::LEADING_WIDE_CHAR_SPACER)
            {
                f |= F_SPACER;
            }
            if selection.is_some_and(|r| r.contains(item.point)) {
                f |= F_SELECTED;
            }
            let at = HEADER + (row as usize * cols + col) * 4;
            out[at..at + 4].copy_from_slice(&[cell.c as i32, fg as i32, bg as i32, f]);
        }
        out
    }
}

impl Drop for Session {
    fn drop(&mut self) {
        self.kill();
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::{Duration, Instant};

    fn start(script: &str) -> Session {
        Session::start(
            &["/bin/bash".into(), "-c".into(), script.into()],
            &["PATH=/usr/bin:/bin".into(), "TERM=xterm-256color".into()],
            "/",
            5,
            20,
        )
        .unwrap()
    }

    fn until_exit(s: &Session) -> Vec<i32> {
        let t = Instant::now();
        while s.exit_code().is_none() {
            assert!(t.elapsed() < Duration::from_secs(5), "Programm endet nicht");
            thread::sleep(Duration::from_millis(5));
        }
        s.snapshot()
    }

    fn cell(snap: &[i32], row: usize, col: usize) -> &[i32] {
        let cols = snap[2] as usize;
        let at = HEADER + (row * cols + col) * 4;
        &snap[at..at + 4]
    }

    fn row_text(snap: &[i32], row: usize) -> String {
        (0..snap[2] as usize)
            .map(|c| char::from_u32(cell(snap, row, c)[0] as u32).unwrap())
            .collect::<String>()
            .trim_end()
            .to_string()
    }

    #[test]
    fn text_farben_und_exit() {
        let s = start(r"printf 'hi \033[31mrot\033[0m \033[1;32mfett\033[0m\n'; exit 3");
        let snap = until_exit(&s);
        assert_eq!(&snap[1..3], &[5, 20]);
        assert_eq!(snap[6], 3);
        assert_eq!(row_text(&snap, 0), "hi rot fett");
        assert_eq!(cell(&snap, 0, 0)[1] as u32, FOREGROUND);
        assert_eq!(cell(&snap, 0, 3)[1] as u32, PALETTE[1]);
        // fett + grün → helles Grün (color10), Flag gesetzt
        assert_eq!(cell(&snap, 0, 7)[1] as u32, PALETTE[10]);
        assert_eq!(cell(&snap, 0, 7)[3] & F_BOLD, F_BOLD);
        assert_eq!(cell(&snap, 0, 0)[2] as u32, BACKGROUND);
    }

    #[test]
    fn inverse_truecolor_und_256() {
        let s = start(r"printf '\033[7mI\033[0m\033[38;2;1;2;3mT\033[38;5;196mR\n'");
        let snap = until_exit(&s);
        assert_eq!(cell(&snap, 0, 0)[1] as u32, BACKGROUND);
        assert_eq!(cell(&snap, 0, 0)[2] as u32, FOREGROUND);
        assert_eq!(cell(&snap, 0, 1)[1] as u32, 0x010203);
        assert_eq!(cell(&snap, 0, 2)[1] as u32, 0xff0000);
    }

    #[test]
    fn eingabe_und_antwort_auf_cursorabfrage() {
        // read liest unsere Eingabe; die DSR-Antwort (ESC[row;colR) muss das Programm erreichen.
        let s = start(
            r"stty -echo; printf '\033[6n'; IFS= read -r -d R pos; read -r line; echo; echo got:$line; echo pos:${pos#*[}",
        );
        thread::sleep(Duration::from_millis(100));
        s.write(b"miau\n").unwrap();
        let snap = until_exit(&s);
        let all: Vec<String> = (0..5).map(|r| row_text(&snap, r)).collect();
        assert!(all.iter().any(|l| l == "got:miau"), "{all:?}");
        assert!(all.iter().any(|l| l == "pos:1;1"), "{all:?}");
    }

    #[test]
    fn resize_und_app_cursor_modus() {
        let s = start(r"printf '\033[?1h'; read x");
        thread::sleep(Duration::from_millis(100));
        s.resize(10, 40).unwrap();
        let snap = s.snapshot();
        assert_eq!(&snap[1..3], &[10, 40]);
        assert_eq!(snap[5] & M_APP_CURSOR, M_APP_CURSOR);
        s.write(b"\n").unwrap();
        until_exit(&s);
    }

    #[test]
    fn markieren_wort_griffe_und_alles() {
        let s = start(r"printf 'cat https://a.b/c d\nmiau 1234\n'; read x");
        thread::sleep(Duration::from_millis(100));
        assert_eq!(s.snapshot()[8], NO_SELECTION);
        s.select(SELECT_WORD, 0, 8);
        assert_eq!(s.selected_text().as_deref(), Some("https://a.b/c"));
        let snap = s.snapshot();
        assert_eq!(&snap[8..12], &[0, 4, 0, 16]);
        assert_eq!(cell(&snap, 0, 4)[3] & F_SELECTED, F_SELECTED);
        assert_eq!(cell(&snap, 0, 3)[3] & F_SELECTED, 0);
        // ohne loszulassen nach unten: das Wort bleibt dabei
        s.select(SELECT_TO, 1, 3);
        assert_eq!(s.selected_text().as_deref(), Some("https://a.b/c d\nmiau"));
        // Griffe lassen sich übereinander hinweg ziehen
        s.select(SELECT_GRAB_END, 0, 0);
        s.select(SELECT_TO, 0, 0);
        assert_eq!(s.selected_text().as_deref(), Some("cat h"));
        s.select(SELECT_ALL, 0, 0);
        assert!(s.selected_text().unwrap().starts_with("cat https://a.b/c d\nmiau 1234"));
        s.select(SELECT_CLEAR, 0, 0);
        assert_eq!(s.selected_text(), None);
        s.write(b"\n").unwrap();
    }

    #[test]
    fn mausmodi() {
        let s = start(r"printf '\033[?1000h\033[?1006h'; read x; printf '\033[?1000l'; read x");
        thread::sleep(Duration::from_millis(100));
        assert_eq!(s.snapshot()[5] & (M_MOUSE | M_SGR_MOUSE), M_MOUSE | M_SGR_MOUSE);
        s.write(b"\n").unwrap();
        thread::sleep(Duration::from_millis(100));
        assert_eq!(s.snapshot()[5] & M_MOUSE, 0);
        s.write(b"\n").unwrap();
    }

    #[test]
    fn farbwuerfel() {
        assert_eq!(indexed(16), 0x000000);
        assert_eq!(indexed(231), 0xffffff);
        assert_eq!(indexed(232), 0x080808);
        assert_eq!(indexed(5), PALETTE[5]);
    }
}
