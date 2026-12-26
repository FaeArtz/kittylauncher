//! Pseudo-Terminal: startet ein Programm (später proot) mit eigenem PTY als Kontrollterminal.
//!
//! Läuft im App-Prozess, also in einer JVM: zwischen fork und exec sind nur
//! async-signal-sichere Aufrufe erlaubt. Alles, was Speicher braucht, passiert davor.

use std::ffi::CString;
use std::io;
use std::os::fd::{AsRawFd, FromRawFd, OwnedFd, RawFd};

pub struct Child {
    /// Master-Seite; lesen = Ausgabe des Programms, schreiben = Tastatur.
    pub master: OwnedFd,
    pub pid: libc::pid_t,
}

fn cstrings(items: &[String]) -> io::Result<Vec<CString>> {
    items
        .iter()
        .map(|s| CString::new(s.as_bytes()).map_err(|_| io::Error::other("NUL im Argument")))
        .collect()
}

fn check(ret: libc::c_int) -> io::Result<libc::c_int> {
    if ret < 0 {
        Err(io::Error::last_os_error())
    } else {
        Ok(ret)
    }
}

fn winsize(rows: u16, cols: u16) -> libc::winsize {
    libc::winsize {
        ws_row: rows,
        ws_col: cols,
        ws_xpixel: 0,
        ws_ypixel: 0,
    }
}

/// Startet `argv[0]` (absoluter Pfad, kein PATH-Lookup) mit genau `env` in `cwd`.
pub fn spawn(argv: &[String], env: &[String], cwd: &str, rows: u16, cols: u16) -> io::Result<Child> {
    if argv.is_empty() {
        return Err(io::Error::other("leeres argv"));
    }
    let argv_c = cstrings(argv)?;
    let env_c = cstrings(env)?;
    let cwd_c = CString::new(cwd).map_err(|_| io::Error::other("NUL im cwd"))?;
    let mut argv_p: Vec<*const libc::c_char> = argv_c.iter().map(|s| s.as_ptr()).collect();
    argv_p.push(std::ptr::null());
    let mut env_p: Vec<*const libc::c_char> = env_c.iter().map(|s| s.as_ptr()).collect();
    env_p.push(std::ptr::null());

    // SAFETY: openpty füllt die beiden fds; Fehler werden geprüft.
    let (master, slave) = unsafe {
        let mut m: RawFd = -1;
        let mut s: RawFd = -1;
        let ws = winsize(rows, cols);
        check(libc::openpty(
            &mut m,
            &mut s,
            std::ptr::null_mut(),
            std::ptr::null(),
            &ws,
        ))?;
        (OwnedFd::from_raw_fd(m), OwnedFd::from_raw_fd(s))
    };
    check(unsafe { libc::fcntl(master.as_raw_fd(), libc::F_SETFD, libc::FD_CLOEXEC) })?;
    // Vor fork bestimmen: getrlimit im Kind wäre zwar erlaubt, so ist es aber klar begrenzt.
    let max_fd = unsafe { libc::sysconf(libc::_SC_OPEN_MAX) }.clamp(256, 65536) as RawFd;
    let slave_fd = slave.as_raw_fd();

    // SAFETY: Im Kind nur async-signal-sichere Aufrufe bis execve, dann _exit.
    let pid = unsafe { libc::fork() };
    if pid < 0 {
        return Err(io::Error::last_os_error());
    }
    if pid == 0 {
        unsafe {
            // Signale zurücksetzen, die die JVM/ART blockiert oder umgebogen hat.
            let mut set: libc::sigset_t = std::mem::zeroed();
            libc::sigemptyset(&mut set);
            libc::sigprocmask(libc::SIG_SETMASK, &set, std::ptr::null_mut());
            for sig in [
                libc::SIGPIPE,
                libc::SIGINT,
                libc::SIGQUIT,
                libc::SIGCHLD,
                libc::SIGHUP,
                libc::SIGTERM,
            ] {
                libc::signal(sig, libc::SIG_DFL);
            }
            libc::setsid();
            libc::ioctl(slave_fd, libc::TIOCSCTTY as _, 0);
            libc::dup2(slave_fd, 0);
            libc::dup2(slave_fd, 1);
            libc::dup2(slave_fd, 2);
            // close_range ist auf Android < 14 per seccomp verboten (SIGSYS), daher die Schleife.
            for fd in 3..max_fd {
                libc::close(fd);
            }
            if libc::chdir(cwd_c.as_ptr()) != 0 {
                libc::chdir(c"/".as_ptr());
            }
            libc::execve(argv_p[0], argv_p.as_ptr(), env_p.as_ptr());
            libc::_exit(127);
        }
    }
    drop(slave);
    Ok(Child { master, pid })
}

pub fn resize(master: RawFd, rows: u16, cols: u16) -> io::Result<()> {
    let ws = winsize(rows, cols);
    check(unsafe { libc::ioctl(master, libc::TIOCSWINSZ as _, &ws) }).map(|_| ())
}

/// Name des Programms, das gerade die Tastatur hat (höchstens 15 Zeichen, wie in `ps`).
pub fn foreground(master: RawFd) -> Option<String> {
    let group = check(unsafe { libc::tcgetpgrp(master) }).ok().filter(|p| *p > 0)?;
    let name = std::fs::read(format!("/proc/{group}/comm")).ok()?;
    Some(String::from_utf8_lossy(&name).trim_end().to_owned())
}

/// Wartet blockierend auf das Ende; Exit-Code, oder 128+Signal wie in der Shell.
pub fn wait(pid: libc::pid_t) -> io::Result<i32> {
    let mut status = 0;
    loop {
        let r = unsafe { libc::waitpid(pid, &mut status, 0) };
        if r == pid {
            break;
        }
        let e = io::Error::last_os_error();
        if e.kind() != io::ErrorKind::Interrupted {
            return Err(e);
        }
    }
    Ok(if libc::WIFEXITED(status) {
        libc::WEXITSTATUS(status)
    } else {
        128 + libc::WTERMSIG(status)
    })
}

pub fn signal(pid: libc::pid_t, sig: i32) -> io::Result<()> {
    check(unsafe { libc::kill(pid, sig) }).map(|_| ())
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fs::File;
    use std::io::{Read, Write};

    fn sh(script: &str, rows: u16, cols: u16) -> Child {
        spawn(
            &["/bin/sh".into(), "-c".into(), script.into()],
            &["PATH=/usr/bin:/bin".into(), "KITTY_TEST=miau".into()],
            "/tmp",
            rows,
            cols,
        )
        .unwrap()
    }

    /// Liest bis EOF/EIO (Linux meldet EIO, sobald das Kind die Slave-Seite schließt).
    fn read_all(child: &Child) -> String {
        let mut f = File::from(child.master.try_clone().unwrap());
        let mut out = Vec::new();
        let mut buf = [0u8; 4096];
        loop {
            match f.read(&mut buf) {
                Ok(0) => break,
                Ok(n) => out.extend_from_slice(&buf[..n]),
                Err(e) if e.raw_os_error() == Some(libc::EIO) => break,
                Err(e) => panic!("{e}"),
            }
        }
        String::from_utf8_lossy(&out).into_owned()
    }

    #[test]
    fn startet_mit_env_cwd_und_tty() {
        let c = sh("echo $KITTY_TEST; pwd; tty -s && echo tty; echo $PATH", 24, 80);
        let out = read_all(&c);
        assert_eq!(wait(c.pid).unwrap(), 0);
        let lines: Vec<&str> = out.lines().map(|l| l.trim_end_matches('\r')).collect();
        assert_eq!(lines, ["miau", "/tmp", "tty", "/usr/bin:/bin"]);
    }

    #[test]
    fn groesse_und_resize() {
        let c = sh("stty size; read x; stty size", 24, 80);
        let mut f = File::from(c.master.try_clone().unwrap());
        // Erst resizen, wenn die erste Größe ausgegeben ist, sonst gewinnt das Resize das Rennen.
        let mut first = Vec::new();
        let mut buf = [0u8; 256];
        while !String::from_utf8_lossy(&first).contains("24 80") {
            let n = f.read(&mut buf).unwrap();
            assert!(n > 0, "EOF vor erster Ausgabe");
            first.extend_from_slice(&buf[..n]);
        }
        resize(c.master.as_raw_fd(), 40, 120).unwrap();
        f.write_all(b"\n").unwrap();
        let out = read_all(&c);
        wait(c.pid).unwrap();
        assert!(out.contains("40 120"), "{out:?}");
    }

    /// Wartet, bis `name` vorne ist; das Kind braucht bis exec einen Moment.
    fn front(c: &Child, name: &str) -> bool {
        (0..200).any(|_| {
            std::thread::sleep(std::time::Duration::from_millis(10));
            foreground(c.master.as_raw_fd()).as_deref() == Some(name)
        })
    }

    #[test]
    fn programm_im_vordergrund() {
        // set -m: eigene Prozessgruppe je Befehl, wie in einer Shell mit Tastatur
        let c = sh("set -m; sleep 0.5; read x", 24, 80);
        assert!(front(&c, "sleep"));
        assert!(front(&c, "sh"));
        signal(c.pid, libc::SIGKILL).unwrap();
        wait(c.pid).unwrap();
    }

    #[test]
    fn exitcode_und_signal() {
        let c = sh("exit 7", 24, 80);
        assert_eq!(wait(c.pid).unwrap(), 7);
        let c = sh("sleep 30", 24, 80);
        signal(c.pid, libc::SIGKILL).unwrap();
        assert_eq!(wait(c.pid).unwrap(), 128 + 9);
    }

    #[test]
    fn exec_fehler_gibt_127() {
        let c = spawn(&["/gibt/es/nicht".into()], &[], "/", 24, 80).unwrap();
        assert_eq!(wait(c.pid).unwrap(), 127);
    }
}
