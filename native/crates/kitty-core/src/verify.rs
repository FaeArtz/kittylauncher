//! Prüft die GPG-Signatur des Arch-Linux-ARM-Images. Die Mirrors liefern meist nur HTTP oder
//! kaputte Zertifikate, also zählt allein die Signatur des Build-Schlüssels, der fest in der App liegt.

use std::io::Read;

use pgp::composed::{Deserializable, DetachedSignature, SignedPublicKey};
use pgp::types::KeyDetails;

/// "Arch Linux ARM Build System <builder@archlinuxarm.org>", aus archlinuxarm-keyring exportiert.
const BUILDER_KEY: &str = include_str!("alarm-builder.asc");
pub const BUILDER_FINGERPRINT: &str = "68b3537f39a313b3e574d06777193f152bdbe6a6";

fn builder() -> Result<SignedPublicKey, String> {
    let (key, _) = SignedPublicKey::from_string(BUILDER_KEY).map_err(|e| format!("Schlüssel: {e}"))?;
    let fp = hex(key.fingerprint().as_bytes());
    if fp != BUILDER_FINGERPRINT {
        return Err(format!("falscher eingebauter Schlüssel {fp}"));
    }
    Ok(key)
}

fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|b| format!("{b:02x}")).collect()
}

/// `signature`: die .sig-Datei (binär oder armored). `data`: das Image, wird gestreamt.
pub fn verify_image(signature: &[u8], data: impl Read) -> Result<(), String> {
    let key = builder()?;
    let sig = if signature.starts_with(b"-----BEGIN") {
        DetachedSignature::from_string(std::str::from_utf8(signature).map_err(|e| e.to_string())?).map(|(s, _)| s)
    } else {
        DetachedSignature::from_bytes(signature)
    }
    .map_err(|e| format!("Signatur unlesbar: {e}"))?;
    sig.signature
        .verify(&key, data)
        .map_err(|e| format!("Signatur ungültig: {e}"))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn eingebauter_schluessel_ist_der_builder() {
        assert!(builder().is_ok());
    }

    #[test]
    fn muell_als_signatur_wird_abgelehnt() {
        let err = verify_image(b"keine signatur", &b"daten"[..]).unwrap_err();
        assert!(err.starts_with("Signatur unlesbar"), "{err}");
    }

    /// Mit echtem Image: KITTY_ALARM_TARBALL=<tar.gz> (daneben <tar.gz>.sig) cargo test -- --ignored
    #[test]
    #[ignore]
    fn echtes_image_gueltig_und_manipuliert_ungueltig() {
        let path = std::env::var("KITTY_ALARM_TARBALL").expect("KITTY_ALARM_TARBALL setzen");
        let sig = std::fs::read(format!("{path}.sig")).unwrap();
        let file = std::fs::File::open(&path).unwrap();
        verify_image(&sig, std::io::BufReader::new(file)).unwrap();
        // Ein Byte mehr am Ende reicht, damit es nicht mehr passt.
        let file = std::fs::File::open(&path).unwrap();
        let tampered = std::io::BufReader::new(file).chain(&b"x"[..]);
        assert!(
            verify_image(&sig, tampered)
                .unwrap_err()
                .starts_with("Signatur ungültig")
        );
    }
}
