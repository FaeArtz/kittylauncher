//! Tastatur-Layouts ohne xkeyboard-config: ein Mini-Datenordner (../xkb) mit fertig kompilierten
//! Keymaps für us und de, und eine Tabelle Zeichen → Taste für die Bildschirmtastatur.

use std::collections::HashMap;
use std::io;
use std::path::Path;

use smithay::input::keyboard::xkb;

/// Muss zu XKB_ROOT in scripts/fetch-xkbcommon.sh passen (dort einkompiliert).
pub const XKB_ROOT: &str = "/data/data/art.faeartz.kittylauncher/files/xkb";
pub const RULES: &str = "kitty";
pub const LAYOUTS: &[&str] = &["us", "de"];

const FILES: &[(&str, &str)] = &[
    ("rules/kitty", include_str!("../xkb/rules/kitty")),
    ("keycodes/kitty-us", include_str!("../xkb/keycodes/kitty-us")),
    ("keycodes/kitty-de", include_str!("../xkb/keycodes/kitty-de")),
    ("types/kitty", include_str!("../xkb/types/kitty")),
    ("compat/kitty", include_str!("../xkb/compat/kitty")),
    ("symbols/kitty-us", include_str!("../xkb/symbols/kitty-us")),
    ("symbols/kitty-de", include_str!("../xkb/symbols/kitty-de")),
];

/// Schreibt den Datenordner; nur was fehlt oder anders ist, damit ein Start nichts unnötig anfasst.
pub fn write_data(root: &Path) -> io::Result<()> {
    for (rel, text) in FILES {
        let path = root.join(rel);
        if std::fs::read_to_string(&path).ok().as_deref() == Some(text) {
            continue;
        }
        std::fs::create_dir_all(path.parent().unwrap())?;
        std::fs::write(&path, text)?;
    }
    Ok(())
}

/// evdev-Codes der Modifier, die wir für die Bildschirmtastatur drücken.
pub const KEY_LEFTSHIFT: u32 = 42;
pub const KEY_RIGHTALT: u32 = 100; // AltGr

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct Press {
    /// evdev-Code (ohne +8).
    pub key: u32,
    pub shift: bool,
    pub altgr: bool,
}

/// Welche Taste mit welchen Modifiern ein Zeichen im Layout erzeugt.
pub struct CharMap(HashMap<char, Press>);

impl CharMap {
    /// `include`: Datenordner; `layout`: "us"/"de".
    pub fn build(include: &Path, layout: &str) -> Option<CharMap> {
        let mut ctx = xkb::Context::new(xkb::CONTEXT_NO_DEFAULT_INCLUDES);
        ctx.include_path_append(include);
        let keymap = xkb::Keymap::new_from_names(&ctx, RULES, "", layout, "", None, xkb::KEYMAP_COMPILE_NO_FLAGS)?;
        let mut map = HashMap::new();
        let (min, max) = (keymap.min_keycode().raw(), keymap.max_keycode().raw());
        // Normale Tasten (evdev < 128) vor Sondertasten wie <I443> (€), darin erst ohne Modifier,
        // dann Shift, AltGr, beides: die einfachste Kombination auf einer echten Taste gewinnt.
        let main = min..=max.min(127 + 8);
        let extra = (127 + 9).max(min)..=max;
        let combos = [(false, false), (true, false), (false, true), (true, true)];
        let passes = combos
            .iter()
            .map(|&c| (c, main.clone()))
            .chain(combos.iter().map(|&c| (c, extra.clone())));
        for ((shift, altgr), codes) in passes {
            for code in codes {
                if code < 8 || code - 8 == KEY_LEFTSHIFT || code - 8 == KEY_RIGHTALT {
                    continue;
                }
                let mut state = xkb::State::new(&keymap);
                if shift {
                    state.update_key((KEY_LEFTSHIFT + 8).into(), xkb::KeyDirection::Down);
                }
                if altgr {
                    state.update_key((KEY_RIGHTALT + 8).into(), xkb::KeyDirection::Down);
                }
                let text = state.key_get_utf8(code.into());
                let mut chars = text.chars();
                if let (Some(c), None) = (chars.next(), chars.next()) {
                    // Steuerzeichen (Enter, Tab, Backspace…) kommen über eigene Tasten
                    if !c.is_control() {
                        map.entry(c).or_insert(Press {
                            key: code - 8,
                            shift,
                            altgr,
                        });
                    }
                }
            }
        }
        Some(CharMap(map))
    }

    pub fn get(&self, c: char) -> Option<Press> {
        self.0.get(&c).copied()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn dir() -> tempfile::TempDir {
        let d = tempfile::tempdir().unwrap();
        write_data(d.path()).unwrap();
        d
    }

    #[test]
    fn beide_layouts_kompilieren() {
        let d = dir();
        for l in LAYOUTS {
            assert!(CharMap::build(d.path(), l).is_some(), "{l}");
        }
    }

    #[test]
    fn us_zeichen() {
        let d = dir();
        let m = CharMap::build(d.path(), "us").unwrap();
        assert_eq!(
            m.get('a'),
            Some(Press {
                key: 30,
                shift: false,
                altgr: false
            })
        );
        assert_eq!(
            m.get('A'),
            Some(Press {
                key: 30,
                shift: true,
                altgr: false
            })
        );
        assert_eq!(
            m.get('z'),
            Some(Press {
                key: 44,
                shift: false,
                altgr: false
            })
        );
        assert_eq!(
            m.get('|'),
            Some(Press {
                key: 43,
                shift: true,
                altgr: false
            })
        );
        assert_eq!(m.get(' ').map(|p| p.key), Some(57));
    }

    #[test]
    fn de_zeichen_mit_altgr_und_umlauten() {
        let d = dir();
        let m = CharMap::build(d.path(), "de").unwrap();
        // QWERTZ: z liegt auf der Y-Taste (21)
        assert_eq!(
            m.get('z'),
            Some(Press {
                key: 21,
                shift: false,
                altgr: false
            })
        );
        assert_eq!(
            m.get('@'),
            Some(Press {
                key: 16,
                shift: false,
                altgr: true
            })
        );
        assert_eq!(
            m.get('ü'),
            Some(Press {
                key: 26,
                shift: false,
                altgr: false
            })
        );
        assert_eq!(
            m.get('Ö'),
            Some(Press {
                key: 39,
                shift: true,
                altgr: false
            })
        );
        assert_eq!(m.get('€').map(|p| p.altgr), Some(true));
        assert_eq!(m.get('🐱'), None);
    }

    #[test]
    fn schreiben_ist_idempotent() {
        let d = dir();
        let before = std::fs::metadata(d.path().join("rules/kitty"))
            .unwrap()
            .modified()
            .unwrap();
        std::thread::sleep(std::time::Duration::from_millis(20));
        write_data(d.path()).unwrap();
        assert_eq!(
            std::fs::metadata(d.path().join("rules/kitty"))
                .unwrap()
                .modified()
                .unwrap(),
            before
        );
    }
}
