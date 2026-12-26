//! Entpackt das Arch-Linux-ARM-Rootfs (tar.gz) in den App-Speicher.
//!
//! Android-App-Speicher erlaubt keine Hardlinks und keine Gerätedateien, und die App läuft
//! nicht als root: Hardlinks werden Kopien, Geräte/FIFOs fallen weg, Besitzer werden ignoriert.

use std::cell::Cell;
use std::fs::{self, File};
use std::io::{self, BufReader, Read};
use std::os::unix::fs::{PermissionsExt, symlink};
use std::path::{Component, Path, PathBuf};
use std::rc::Rc;

/// Was der Entpacker unterwegs meldet; `false` zurückgeben bricht ab.
pub trait Progress {
    fn update(&mut self, compressed_bytes_read: u64, entries: u64) -> bool;
}

impl<F: FnMut(u64, u64) -> bool> Progress for F {
    fn update(&mut self, read: u64, entries: u64) -> bool {
        self(read, entries)
    }
}

#[derive(Debug)]
pub enum Error {
    Io(io::Error),
    Cancelled,
    UnsafePath(String),
}

impl From<io::Error> for Error {
    fn from(e: io::Error) -> Self {
        Error::Io(e)
    }
}

impl std::fmt::Display for Error {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Error::Io(e) => write!(f, "{e}"),
            Error::Cancelled => write!(f, "abgebrochen"),
            Error::UnsafePath(p) => write!(f, "unsicherer Pfad im Archiv: {p}"),
        }
    }
}

/// Teile des Images, die unter proot nutzlos sind (Kernel, Firmware, Module, /dev).
pub fn skipped(rel: &Path) -> bool {
    let s = rel.to_string_lossy();
    s == "boot"
        || s.starts_with("boot/")
        || s.starts_with("usr/lib/firmware/")
        || s.starts_with("usr/lib/modules/")
        || s == "dev"
        || s.starts_with("dev/")
}

/// Archivname → relativer Pfad, oder Fehler bei `..`/absoluten Pfaden. Leerer Pfad = Wurzel.
fn relative(name: &Path) -> Result<PathBuf, Error> {
    let mut out = PathBuf::new();
    for c in name.components() {
        match c {
            Component::CurDir => {}
            Component::Normal(p) => out.push(p),
            _ => return Err(Error::UnsafePath(name.display().to_string())),
        }
    }
    Ok(out)
}

/// Zählt die gelesenen (komprimierten) Bytes für die Fortschrittsanzeige.
struct Counting<R> {
    inner: R,
    count: Rc<Cell<u64>>,
}

impl<R: Read> Read for Counting<R> {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        let n = self.inner.read(buf)?;
        self.count.set(self.count.get() + n as u64);
        Ok(n)
    }
}

/// Entpackt `tarball` nach `dest` (wird angelegt). Gibt die Zahl der Einträge zurück.
pub fn extract(tarball: &Path, dest: &Path, progress: &mut dyn Progress) -> Result<u64, Error> {
    fs::create_dir_all(dest)?;
    let counting = Rc::new(Cell::new(0u64));
    let file = Counting {
        inner: BufReader::with_capacity(1 << 16, File::open(tarball)?),
        count: counting.clone(),
    };
    let mut archive = tar::Archive::new(flate2::read::GzDecoder::new(file));
    let mut entries = 0u64;
    // Hardlinks auf Dateien, die später im Archiv kommen, gibt es in GNU-tar nicht: das Ziel steht immer davor.
    for entry in archive.entries()? {
        let mut entry = entry?;
        let rel = relative(&entry.path()?)?;
        if rel.as_os_str().is_empty() || skipped(&rel) {
            continue;
        }
        let target = dest.join(&rel);
        if let Some(parent) = target.parent() {
            fs::create_dir_all(parent)?;
        }
        let mode = entry.header().mode().unwrap_or(0o644) & 0o777 | 0o600;
        let kind = entry.header().entry_type();
        match kind {
            tar::EntryType::Directory => {
                fs::create_dir_all(&target)?;
                fs::set_permissions(&target, fs::Permissions::from_mode(mode | 0o700))?;
            }
            tar::EntryType::Symlink => {
                let link = entry
                    .link_name()?
                    .ok_or_else(|| io::Error::other("Symlink ohne Ziel"))?;
                let _ = fs::remove_file(&target);
                symlink(link, &target)?;
            }
            tar::EntryType::Link => {
                let link = entry
                    .link_name()?
                    .ok_or_else(|| io::Error::other("Hardlink ohne Ziel"))?;
                let source = dest.join(relative(&link)?);
                if source.is_file() {
                    let _ = fs::remove_file(&target);
                    fs::copy(&source, &target)?;
                    fs::set_permissions(&target, fs::Permissions::from_mode(mode))?;
                }
            }
            tar::EntryType::Regular | tar::EntryType::Continuous => {
                let _ = fs::remove_file(&target);
                let mut out = File::create(&target)?;
                io::copy(&mut entry, &mut out)?;
                // pacman vergleicht den Zeitstempel seiner Paketlisten mit dem Server: ohne den echten gelten
                // die alten Listen aus dem Image als neu, und -Sy lädt nichts nach.
                if let Ok(secs) = entry.header().mtime() {
                    out.set_modified(std::time::UNIX_EPOCH + std::time::Duration::from_secs(secs))?;
                }
                fs::set_permissions(&target, fs::Permissions::from_mode(mode))?;
            }
            // Geräte, FIFOs, GNU-Sonderblöcke: unter proot nicht nötig und im App-Speicher nicht anlegbar.
            _ => continue,
        }
        entries += 1;
        if entries % 500 == 0 && !progress.update(counting.get(), entries) {
            return Err(Error::Cancelled);
        }
    }
    progress.update(counting.get(), entries);
    Ok(entries)
}

#[cfg(test)]
mod tests {
    use super::*;
    use flate2::{Compression, write::GzEncoder};
    use tar::{Builder, EntryType, Header};

    fn header(kind: EntryType, size: u64, mode: u32) -> Header {
        let mut h = Header::new_gnu();
        h.set_entry_type(kind);
        h.set_size(size);
        h.set_mode(mode);
        h
    }

    #[test]
    fn zeitstempel_bleibt_erhalten() {
        let dir = std::env::temp_dir().join(format!("kitty-mtime-{}", std::process::id()));
        fs::create_dir_all(&dir).unwrap();
        let path = dir.join("t.tar.gz");
        let mut b = Builder::new(GzEncoder::new(File::create(&path).unwrap(), Compression::fast()));
        let mut h = header(EntryType::Regular, 2, 0o644);
        h.set_mtime(1_700_000_000);
        b.append_data(&mut h, "./core.db", &b"db"[..]).unwrap();
        b.into_inner().unwrap().finish().unwrap();
        extract(&path, &dir.join("out"), &mut |_: u64, _: u64| true).unwrap();
        let m = fs::metadata(dir.join("out/core.db")).unwrap().modified().unwrap();
        fs::remove_dir_all(&dir).unwrap();
        assert_eq!(m, std::time::UNIX_EPOCH + std::time::Duration::from_secs(1_700_000_000));
    }

    /// Ein Mini-Rootfs wie Arch es packt: ./-Präfix, Symlink, Hardlink, Gerät, übersprungene Ordner.
    fn sample(dir: &Path) -> PathBuf {
        let path = dir.join("root.tar.gz");
        let mut b = Builder::new(GzEncoder::new(File::create(&path).unwrap(), Compression::fast()));
        let mut add = |name: &str, kind: EntryType, data: &[u8], mode: u32, link: Option<&str>| {
            let mut h = header(kind, data.len() as u64, mode);
            if let Some(l) = link {
                h.set_link_name(l).unwrap();
            }
            b.append_data(&mut h, name, data).unwrap();
        };
        add("./", EntryType::Directory, b"", 0o755, None);
        add("./usr/bin/", EntryType::Directory, b"", 0o755, None);
        add("./usr/bin/bash", EntryType::Regular, b"#!bash", 0o755, None);
        add("./usr/bin/sh", EntryType::Symlink, b"", 0o777, Some("bash"));
        add("./usr/bin/rbash", EntryType::Link, b"", 0o755, Some("./usr/bin/bash"));
        add("./etc/shadow", EntryType::Regular, b"root:x", 0o000, None);
        add("./dev/null", EntryType::Char, b"", 0o666, None);
        add("./boot/Image", EntryType::Regular, b"kernel", 0o644, None);
        add("./usr/lib/modules/6.1/x.ko", EntryType::Regular, b"ko", 0o644, None);
        b.into_inner().unwrap().finish().unwrap();
        path
    }

    #[test]
    fn entpackt_dateien_links_und_rechte() {
        let tmp = tempfile::tempdir().unwrap();
        let root = tmp.path().join("arch");
        let mut calls = 0;
        let n = extract(&sample(tmp.path()), &root, &mut |_, _| {
            calls += 1;
            true
        })
        .unwrap();

        assert_eq!(fs::read(root.join("usr/bin/bash")).unwrap(), b"#!bash");
        assert_eq!(fs::read_link(root.join("usr/bin/sh")).unwrap(), Path::new("bash"));
        // Hardlink wird eine echte Kopie, kein Link
        let rbash = root.join("usr/bin/rbash");
        assert!(!fs::symlink_metadata(&rbash).unwrap().file_type().is_symlink());
        assert_eq!(fs::read(&rbash).unwrap(), b"#!bash");
        assert_eq!(fs::metadata(&rbash).unwrap().permissions().mode() & 0o777, 0o755);
        // mode 000 wird für uns les-/schreibbar
        assert_eq!(
            fs::metadata(root.join("etc/shadow")).unwrap().permissions().mode() & 0o777,
            0o600
        );
        assert!(!root.join("dev").exists());
        assert!(!root.join("boot").exists());
        assert!(!root.join("usr/lib/modules").exists());
        assert_eq!(n, 5); // usr/bin/, bash, sh, rbash, etc/shadow (Wurzel, dev, boot, modules übersprungen)
        assert_eq!(calls, 1, "Schlussmeldung kommt immer");
    }

    #[test]
    fn lehnt_pfade_ausserhalb_ab() {
        let tmp = tempfile::tempdir().unwrap();
        let path = tmp.path().join("evil.tar.gz");
        {
            let enc = GzEncoder::new(File::create(&path).unwrap(), Compression::fast());
            let mut b = Builder::new(enc);
            let mut h = header(EntryType::Regular, 1, 0o644);
            // append_data prüft selbst auf "..", darum Name direkt in den Header schreiben
            h.as_old_mut().name[..9].copy_from_slice(b"../escape");
            h.set_cksum();
            b.append(&h, &b"x"[..]).unwrap();
            b.into_inner().unwrap().finish().unwrap();
        }
        let err = extract(&path, &tmp.path().join("arch"), &mut |_, _| true).unwrap_err();
        assert!(matches!(err, Error::UnsafePath(_)), "{err}");
        assert!(!tmp.path().join("escape").exists());
    }

    #[test]
    fn abbruch_ueber_progress() {
        let tmp = tempfile::tempdir().unwrap();
        let path = tmp.path().join("many.tar.gz");
        {
            let mut b = Builder::new(GzEncoder::new(File::create(&path).unwrap(), Compression::fast()));
            for i in 0..600 {
                let mut h = header(EntryType::Regular, 1, 0o644);
                b.append_data(&mut h, format!("f/{i}"), &b"x"[..]).unwrap();
            }
            b.into_inner().unwrap().finish().unwrap();
        }
        let err = extract(&path, &tmp.path().join("arch"), &mut |_, _| false).unwrap_err();
        assert!(matches!(err, Error::Cancelled));
    }
}
