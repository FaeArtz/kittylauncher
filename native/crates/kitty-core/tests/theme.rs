//! Eigener Prozess: das Theme gilt für alle Sitzungen und würde die anderen Terminal-Tests stören.
use kitty_core::term::{HEADER, PALETTE, Session, set_theme};
use std::time::{Duration, Instant};

#[test]
fn theme_wechselt_auch_in_laufender_sitzung() {
    let s = Session::start(
        &["/bin/sh".into(), "-c".into(), r"printf 'a\033[31mb\033[38;2;1;2;3mc'".into()],
        &["TERM=xterm-256color".into()],
        "/",
        3,
        10,
    )
    .unwrap();
    let t = Instant::now();
    while s.exit_code().is_none() {
        assert!(t.elapsed() < Duration::from_secs(5));
        std::thread::sleep(Duration::from_millis(5));
    }
    let fg = |snap: &[i32], col: usize| snap[HEADER + col * 4 + 1] as u32;
    assert_eq!(fg(&s.snapshot(), 1), PALETTE[1]);

    let colors: Vec<u32> = (1..=19).map(|i| i * 0x010101).collect();
    set_theme(&colors);
    let snap = s.snapshot();
    assert_eq!(fg(&snap, 0), colors[16], "Vordergrund");
    assert_eq!(snap[HEADER + 2] as u32, colors[17], "Hintergrund");
    assert_eq!(fg(&snap, 1), colors[1], "Rot");
    assert_eq!(fg(&snap, 2), 0x010203, "feste Farben bleiben");

    set_theme(&[1, 2, 3]);
    assert_eq!(fg(&s.snapshot(), 1), colors[1], "falsche Länge ändert nichts");
}
