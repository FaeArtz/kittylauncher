//! Native Kern von kittylauncher. Hier landen nach und nach Compositor,
//! Terminal und OWL-Parser; Kotlin redet nur über die JNI-Funktionen unten.

pub mod pty;
pub mod rootfs;

use jni::JNIEnv;
use jni::objects::JClass;
use jni::sys::jstring;

/// Versionszeile, die der Launcher anzeigt; prüft gleichzeitig, dass die .so geladen ist.
pub fn version_line() -> String {
    format!("kitty-core {} ({})", env!("CARGO_PKG_VERSION"), std::env::consts::ARCH)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_version<'l>(
    env: JNIEnv<'l>,
    _class: JClass<'l>,
) -> jstring {
    match env.new_string(version_line()) {
        Ok(s) => s.into_raw(),
        Err(_) => std::ptr::null_mut(),
    }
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
