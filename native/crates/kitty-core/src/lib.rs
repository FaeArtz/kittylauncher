//! Native Kern von kittylauncher. Hier landen nach und nach Compositor,
//! Terminal und OWL-Parser; Kotlin redet nur über die JNI-Funktionen in bridge.rs.

mod bridge;
pub mod owl;
mod pets;
pub mod pty;
pub mod rootfs;
mod sound;
pub mod term;
pub mod verify;
mod wayland;

/// Versionszeile, die der Launcher anzeigt; prüft gleichzeitig, dass die .so geladen ist.
pub fn version_line() -> String {
    format!("kitty-core {} ({})", env!("CARGO_PKG_VERSION"), std::env::consts::ARCH)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn version_line_names_crate_and_arch() {
        let v = version_line();
        assert!(v.starts_with("kitty-core 0.1.0 ("));
        assert!(v.ends_with(&format!("{})", std::env::consts::ARCH)));
    }
}
