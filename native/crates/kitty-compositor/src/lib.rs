//! Wayland-Compositor für kittylauncher (Smithay): jedes Linux-Fenster wird ein eigenes
//! Android-Fenster. Läuft in einem eigenen Thread; gesteuert über [Compositor::send].

pub mod blit;
pub mod damage;
pub mod keymap;
mod state;
mod text_input;

use std::io;
use std::os::unix::net::UnixListener;
use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::time::Duration;

use smithay::reexports::calloop::channel::{self, Channel, Event as ChannelEvent, Sender};
use smithay::reexports::calloop::generic::Generic;
use smithay::reexports::calloop::timer::{TimeoutAction, Timer};
use smithay::reexports::calloop::{EventLoop, Interest, Mode, PostAction};
use smithay::reexports::wayland_server::Display;

use state::{ClientState, State};

/// Was der Compositor an Android meldet (aus dem Compositor-Thread).
/// `Sync`, weil die Zwischenablage in einem eigenen Thread gelesen und dann gemeldet wird.
pub trait Host: Send + Sync + 'static {
    fn window_opened(&self, id: u32, title: &str, app_id: &str);
    fn window_changed(&self, id: u32, title: &str, app_id: &str);
    fn window_closed(&self, id: u32);
    /// Eine Linux-App hat Text kopiert.
    fn clipboard_changed(&self, _text: &str) {}
}

/// Ein Android-Fenster, in das gezeichnet wird. `present` sperrt den Puffer, ruft `draw` und zeigt ihn an;
/// `false` heißt, das Fenster ist weg.
pub trait Target: Send {
    fn present(&mut self, draw: &mut dyn FnMut(&mut blit::Dst)) -> bool;
}

pub enum Command {
    /// Android-Fenster für Linux-Fenster `id` ist da, `width`×`height` Pixel.
    Attach {
        id: u32,
        target: Box<dyn Target>,
        width: i32,
        height: i32,
    },
    Resize {
        id: u32,
        width: i32,
        height: i32,
    },
    /// Android-Fenster weg (im Hintergrund): nicht mehr zeichnen, keine Frame-Callbacks.
    Detach {
        id: u32,
    },
    /// Nutzer hat das Fenster geschlossen (aus Recents weggewischt).
    Close {
        id: u32,
    },
    Focus {
        id: Option<u32>,
    },
    Key {
        evdev: u32,
        pressed: bool,
    },
    Text {
        text: String,
    },
    PointerMotion {
        id: u32,
        x: f64,
        y: f64,
    },
    PointerButton {
        id: u32,
        button: u32,
        pressed: bool,
    },
    Scroll {
        dx: f64,
        dy: f64,
    },
    /// Finger `slot` im Fenster `id` aufgesetzt (Android-Pixel).
    TouchDown {
        id: u32,
        slot: u32,
        x: f64,
        y: f64,
    },
    TouchMotion {
        id: u32,
        slot: u32,
        x: f64,
        y: f64,
    },
    TouchUp {
        slot: u32,
    },
    /// Alle Finger dieses Augenblicks sind gemeldet.
    TouchFrame,
    TouchCancel,
    SetScale(i32),
    SetLayout(String),
    /// Android-Zwischenablage hat neuen Text: Linux-Apps bekommen ihn beim Einfügen.
    Clipboard(String),
    Stop,
}

pub struct Config {
    /// Socket-Pfad auf dem Host, im Gast als $XDG_RUNTIME_DIR/wayland-0 gebunden.
    pub socket: PathBuf,
    /// Datenordner für die Tastatur (keymap::write_data); auf Android muss er XKB_ROOT sein.
    pub xkb_root: PathBuf,
    pub scale: i32,
    /// Bildschirmgröße in Pixeln, für Fenster vor ihrem Android-Fenster.
    pub screen: (i32, i32),
    pub layout: String,
}

pub struct Compositor {
    sender: Sender<Command>,
    thread: Option<std::thread::JoinHandle<()>>,
}

/// BTN_LEFT/RIGHT/MIDDLE aus linux/input-event-codes.h.
pub const BTN_LEFT: u32 = 0x110;
pub const BTN_RIGHT: u32 = 0x111;
pub const BTN_MIDDLE: u32 = 0x112;

fn bind(path: &Path) -> io::Result<UnixListener> {
    // Ein alter Socket von einem abgestürzten Lauf blockiert sonst bind()
    let _ = std::fs::remove_file(path);
    if let Some(dir) = path.parent() {
        std::fs::create_dir_all(dir)?;
    }
    let listener = UnixListener::bind(path)?;
    listener.set_nonblocking(true)?;
    Ok(listener)
}

impl Compositor {
    pub fn start(config: Config, host: Box<dyn Host>) -> io::Result<Compositor> {
        keymap::write_data(&config.xkb_root)?;
        let listener = bind(&config.socket)?;
        let (sender, commands) = channel::channel::<Command>();
        let (ready_tx, ready_rx) = std::sync::mpsc::sync_channel::<Result<(), String>>(1);
        let thread = std::thread::Builder::new()
            .name("kitty-wayland".into())
            .spawn(move || {
                if let Err(e) = run(config, host, listener, commands, &ready_tx) {
                    let _ = ready_tx.try_send(Err(e));
                }
            })?;
        match ready_rx.recv_timeout(Duration::from_secs(10)) {
            Ok(Ok(())) => Ok(Compositor {
                sender,
                thread: Some(thread),
            }),
            Ok(Err(e)) => Err(io::Error::other(e)),
            Err(_) => Err(io::Error::other("compositor does not start")),
        }
    }

    pub fn send(&self, command: Command) {
        let _ = self.sender.send(command);
    }
}

impl Drop for Compositor {
    fn drop(&mut self) {
        let _ = self.sender.send(Command::Stop);
        if let Some(t) = self.thread.take() {
            let _ = t.join();
        }
    }
}

fn run(
    config: Config,
    host: Box<dyn Host>,
    listener: UnixListener,
    commands: Channel<Command>,
    ready: &std::sync::mpsc::SyncSender<Result<(), String>>,
) -> Result<(), String> {
    let mut event_loop: EventLoop<State> = EventLoop::try_new().map_err(|e| e.to_string())?;
    let display: Display<State> = Display::new().map_err(|e| e.to_string())?;
    let mut state = State::new(
        display.handle(),
        event_loop.get_signal(),
        Arc::from(host),
        config.scale.clamp(1, 4),
        config.screen,
        config.layout,
        config.xkb_root,
    )?;
    let handle = event_loop.handle();

    handle
        .insert_source(
            Generic::new(listener, Interest::READ, Mode::Level),
            |_, listener, state| {
                loop {
                    match listener.accept() {
                        Ok((stream, _)) => {
                            let _ = state.dh.insert_client(stream, Arc::new(ClientState::default()));
                        }
                        Err(e) if e.kind() == io::ErrorKind::WouldBlock => break,
                        Err(_) => break,
                    }
                }
                Ok(PostAction::Continue)
            },
        )
        .map_err(|e| e.to_string())?;

    handle
        .insert_source(
            Generic::new(display, Interest::READ, Mode::Level),
            |_, display, state| {
                // SAFETY: das Display wird nicht gedroppt, solange die Quelle lebt.
                unsafe {
                    display.get_mut().dispatch_clients(state).ok();
                }
                Ok(PostAction::Continue)
            },
        )
        .map_err(|e| e.to_string())?;

    handle
        .insert_source(commands, |event, _, state| {
            if let ChannelEvent::Msg(cmd) = event {
                apply(state, cmd);
            }
        })
        .map_err(|e| e.to_string())?;

    // 60-Hz-Takt, solange ein Fenster sichtbar ist: neue Fenster melden, zeichnen, Frame-Callbacks.
    // Sonst nur alle 250 ms (neue Fenster melden), damit der Akku in Ruhe gelassen wird.
    handle
        .insert_source(Timer::from_duration(Duration::from_millis(16)), |_, _, state| {
            state.announce();
            state.fetch_clipboard();
            state.tick();
            let visible = state.wins.iter().any(|w| w.target.is_some());
            TimeoutAction::ToDuration(Duration::from_millis(if visible { 16 } else { 250 }))
        })
        .map_err(|e| e.to_string())?;

    let _ = ready.try_send(Ok(()));
    event_loop
        .run(None, &mut state, |state| {
            let _ = state.dh.flush_clients();
        })
        .map_err(|e| e.to_string())
}

fn apply(state: &mut State, cmd: Command) {
    match cmd {
        Command::Attach {
            id,
            target,
            width,
            height,
        } => {
            if let Some(w) = state.win_mut(id) {
                w.target = Some(target);
                w.redraw_all();
            }
            state.configure(id, (width, height));
        }
        Command::Resize { id, width, height } => state.configure(id, (width, height)),
        Command::Detach { id } => {
            if let Some(w) = state.win_mut(id) {
                w.target = None;
            }
        }
        Command::Close { id } => state.close(id),
        Command::Focus { id } => state.focus(id),
        Command::Key { evdev, pressed } => state.key(evdev, pressed),
        Command::Text { text } => {
            state.text(&text);
        }
        Command::PointerMotion { id, x, y } => state.pointer_motion(id, x, y),
        Command::PointerButton { id, button, pressed } => state.pointer_button(id, button, pressed),
        Command::Scroll { dx, dy } => state.pointer_scroll(dx, dy),
        Command::TouchDown { id, slot, x, y } => state.touch_down(id, slot, x, y),
        Command::TouchMotion { id, slot, x, y } => state.touch_motion(id, slot, x, y),
        Command::TouchUp { slot } => state.touch_up(slot),
        Command::TouchFrame => state.touch_frame(),
        Command::TouchCancel => state.touch_cancel(),
        Command::SetScale(s) => state.set_scale(s),
        Command::SetLayout(l) => state.set_layout(l),
        Command::Clipboard(text) => state.offer_clipboard(text),
        Command::Stop => state.signal.stop(),
    }
}
