//! Ton aus Linux: ein kleiner PulseAudio-Server. Programme im Gast verbinden sich mit einem Socket, wie beim
//! Compositor, und brauchen dafür nichts außer libpulse, das ihre Pakete selbst mitbringen.

#[cfg(target_os = "android")]
mod android;
pub mod convert;
mod formats;
pub mod mixer;
mod server;

use std::io;
use std::os::unix::net::{UnixListener, UnixStream};
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, MutexGuard};
use std::time::{Duration, Instant};

use mixer::Mixer;

/// Meldungen an Android, aus dem Ton-Thread.
pub trait Host: Send + 'static {
    /// Linux fängt an, etwas Hörbares zu spielen, oder ist wieder still.
    fn audible(&self, on: bool);
}

/// Der Mischer und ein Weg, den Server-Thread aufzuwecken.
pub struct Shared {
    mixer: Mutex<Mixer>,
    wake: UnixStream,
    stop: AtomicBool,
}

impl Shared {
    pub fn mixer(&self) -> MutexGuard<'_, Mixer> {
        self.mixer.lock().unwrap_or_else(|e| e.into_inner())
    }

    /// Von der Ausgabe gerufen, wenn sie neue Werte braucht.
    pub fn render(&self, out: &mut [f32], queued: Duration) {
        self.mixer().render(out, queued);
        self.wake();
    }

    pub fn wake(&self) {
        use std::io::Write;
        // Voll heißt: er wacht ohnehin auf
        let _ = (&self.wake).write(&[1]);
    }
}

/// Wohin der Mix geht. Lebt im Server-Thread.
pub trait Output {
    fn start(&mut self, shared: &Arc<Shared>) -> bool;
    fn stop(&mut self);
    /// Gerät weg (Kopfhörer gezogen): neu starten.
    fn broken(&self) -> bool {
        false
    }
    /// Ausgaben ohne eigenen Takt werden so oft gerufen, wie sie hier sagen.
    fn tick(&mut self) -> Option<Duration> {
        None
    }
}

type Take = Box<dyn FnMut(&[f32]) + Send>;

/// Spielt nach der Uhr ins Leere oder in `take`: für Tests, und damit Programme weiterlaufen, wenn Android keinen Ton hergibt.
pub struct Timed {
    shared: Option<(Arc<Shared>, Instant, u64)>,
    take: Take,
}

impl Timed {
    pub fn new(take: impl FnMut(&[f32]) + Send + 'static) -> Self {
        Self {
            shared: None,
            take: Box::new(take),
        }
    }
}

impl Output for Timed {
    fn start(&mut self, shared: &Arc<Shared>) -> bool {
        self.shared = Some((shared.clone(), Instant::now(), 0));
        true
    }

    fn stop(&mut self) {
        self.shared = None;
    }

    fn tick(&mut self) -> Option<Duration> {
        let (shared, since, done) = self.shared.as_mut()?;
        let due = (since.elapsed().as_secs_f64() * convert::RATE as f64) as u64;
        let n = (due - *done).min(convert::RATE as u64 / 5);
        *done = due;
        if n > 0 {
            let mut buf = vec![0.0; n as usize * 2];
            shared.mixer().render(&mut buf, Duration::ZERO);
            (self.take)(&buf);
        }
        Some(Duration::from_millis(20))
    }
}

pub struct Server {
    shared: Arc<Shared>,
    socket: PathBuf,
    thread: Option<std::thread::JoinHandle<()>>,
}

impl Server {
    /// `output` entsteht erst im Thread des Servers.
    pub fn start(
        socket: PathBuf,
        host: Box<dyn Host>,
        output: impl FnOnce() -> Box<dyn Output> + Send + 'static,
    ) -> io::Result<Self> {
        if let Some(dir) = socket.parent() {
            std::fs::create_dir_all(dir)?;
        }
        let _ = std::fs::remove_file(&socket);
        let listener = UnixListener::bind(&socket)?;
        listener.set_nonblocking(true)?;
        let (wake, woken) = UnixStream::pair()?;
        wake.set_nonblocking(true)?;
        woken.set_nonblocking(true)?;
        let shared = Arc::new(Shared {
            mixer: Mutex::default(),
            wake,
            stop: AtomicBool::new(false),
        });
        let state = shared.clone();
        let thread = std::thread::Builder::new().name("kitty-sound".into()).spawn(move || {
            server::run(listener, woken, state, output(), host);
        })?;
        Ok(Self {
            shared,
            socket,
            thread: Some(thread),
        })
    }

    /// Mit der Ausgabe des Handys.
    #[cfg(target_os = "android")]
    pub fn start_on_phone(socket: PathBuf, host: Box<dyn Host>) -> io::Result<Self> {
        Self::start(socket, host, || Box::new(android::Phone::default()))
    }

    /// Weiterspielen, aber still, solange das Handy den Ton jemand anderem gibt.
    pub fn silence(&self, on: bool) {
        self.shared.mixer().silenced = on;
    }
}

impl Drop for Server {
    fn drop(&mut self) {
        self.shared.stop.store(true, Ordering::Relaxed);
        self.shared.wake();
        if let Some(t) = self.thread.take() {
            let _ = t.join();
        }
        let _ = std::fs::remove_file(&self.socket);
    }
}
