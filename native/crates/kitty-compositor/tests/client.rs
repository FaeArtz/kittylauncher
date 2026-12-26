//! Ein echter Wayland-Client gegen den Compositor, auf dem Host: Fenster öffnen, Größe, Inhalt,
//! Tastatur, Schließen. Das, was auf dem Handy mit foot passieren soll, im Kleinen.

use std::os::fd::AsFd;
use std::os::unix::net::UnixStream;
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use kitty_compositor::{Command, Compositor, Config, Host, Target, blit::Dst};
use wayland_client::protocol::{
    wl_buffer, wl_compositor, wl_keyboard, wl_registry, wl_seat, wl_shm, wl_shm_pool, wl_surface, wl_touch,
};
use wayland_client::{Connection, Dispatch, EventQueue, QueueHandle, WEnum};
use wayland_protocols::xdg::shell::client::{xdg_surface, xdg_toplevel, xdg_wm_base};

#[derive(Clone, Default)]
struct Events(Arc<Mutex<Vec<String>>>);

impl Host for Events {
    fn window_opened(&self, id: u32, title: &str, app_id: &str) {
        self.0.lock().unwrap().push(format!("opened {id} {title} {app_id}"));
    }
    fn window_changed(&self, id: u32, title: &str, app_id: &str) {
        self.0.lock().unwrap().push(format!("changed {id} {title} {app_id}"));
    }
    fn window_closed(&self, id: u32) {
        self.0.lock().unwrap().push(format!("closed {id}"));
    }
}

/// Android-Fenster-Ersatz: RGBA-Puffer im Speicher.
struct MemTarget {
    w: i32,
    h: i32,
    pixels: Arc<Mutex<Vec<u8>>>,
}

impl Target for MemTarget {
    fn present(&mut self, draw: &mut dyn FnMut(&mut Dst)) -> bool {
        let mut px = self.pixels.lock().unwrap();
        px.resize((self.w * self.h * 4) as usize, 0);
        draw(&mut Dst {
            data: &mut px,
            stride: self.w as usize * 4,
            width: self.w,
            height: self.h,
        });
        true
    }
}

/// Wie Android: drei Puffer reihum. `shown` ist der zuletzt gezeigte.
struct Ring {
    buffers: Vec<Vec<u8>>,
    frames: usize,
    shown: Arc<Mutex<(usize, Vec<u8>)>>,
}

impl Target for Ring {
    fn present(&mut self, draw: &mut dyn FnMut(&mut Dst)) -> bool {
        let px = &mut self.buffers[self.frames % 3];
        draw(&mut Dst {
            data: px,
            stride: 800,
            width: 200,
            height: 100,
        });
        self.frames += 1;
        *self.shown.lock().unwrap() = (self.frames, px.clone());
        // Markierung abseits der Stichprobe: bleibt stehen, solange hier niemand neu zeichnet
        px[3 * 800 + 3 * 4..][..4].copy_from_slice(&MARK);
        true
    }
}

const MARK: [u8; 4] = [1, 2, 3, 4];

#[derive(Default)]
struct App {
    compositor: Option<wl_compositor::WlCompositor>,
    shm: Option<wl_shm::WlShm>,
    wm: Option<xdg_wm_base::XdgWmBase>,
    seat: Option<wl_seat::WlSeat>,
    configured: Option<(i32, i32)>,
    pending: Option<(i32, i32)>,
    keys: Vec<(u32, bool)>,
    keyboard_entered: bool,
    touches: Vec<String>,
    closed: bool,
}

impl Dispatch<wl_registry::WlRegistry, ()> for App {
    fn event(
        app: &mut Self,
        reg: &wl_registry::WlRegistry,
        ev: wl_registry::Event,
        _: &(),
        _: &Connection,
        qh: &QueueHandle<Self>,
    ) {
        if let wl_registry::Event::Global {
            name,
            interface,
            version,
        } = ev
        {
            match interface.as_str() {
                "wl_compositor" => app.compositor = Some(reg.bind(name, version.min(6), qh, ())),
                "wl_shm" => app.shm = Some(reg.bind(name, 1, qh, ())),
                "xdg_wm_base" => app.wm = Some(reg.bind(name, 1, qh, ())),
                "wl_seat" => app.seat = Some(reg.bind(name, version.min(7), qh, ())),
                _ => {}
            }
        }
    }
}

impl Dispatch<xdg_wm_base::XdgWmBase, ()> for App {
    fn event(
        _: &mut Self,
        wm: &xdg_wm_base::XdgWmBase,
        ev: xdg_wm_base::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        if let xdg_wm_base::Event::Ping { serial } = ev {
            wm.pong(serial);
        }
    }
}

impl Dispatch<xdg_surface::XdgSurface, ()> for App {
    fn event(
        app: &mut Self,
        s: &xdg_surface::XdgSurface,
        ev: xdg_surface::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        if let xdg_surface::Event::Configure { serial } = ev {
            s.ack_configure(serial);
            app.configured = app.pending.take().or(app.configured);
        }
    }
}

impl Dispatch<xdg_toplevel::XdgToplevel, ()> for App {
    fn event(
        app: &mut Self,
        _: &xdg_toplevel::XdgToplevel,
        ev: xdg_toplevel::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        match ev {
            xdg_toplevel::Event::Configure { width, height, .. } => app.pending = Some((width, height)),
            xdg_toplevel::Event::Close => app.closed = true,
            _ => {}
        }
    }
}

impl Dispatch<wl_seat::WlSeat, ()> for App {
    fn event(_: &mut Self, seat: &wl_seat::WlSeat, ev: wl_seat::Event, _: &(), _: &Connection, qh: &QueueHandle<Self>) {
        if let wl_seat::Event::Capabilities {
            capabilities: WEnum::Value(c),
        } = ev
            && c.contains(wl_seat::Capability::Keyboard)
        {
            seat.get_keyboard(qh, ());
            assert!(c.contains(wl_seat::Capability::Touch));
            seat.get_touch(qh, ());
        }
    }
}

impl Dispatch<wl_keyboard::WlKeyboard, ()> for App {
    fn event(
        app: &mut Self,
        _: &wl_keyboard::WlKeyboard,
        ev: wl_keyboard::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        match ev {
            wl_keyboard::Event::Enter { .. } => app.keyboard_entered = true,
            wl_keyboard::Event::Key {
                key,
                state: WEnum::Value(s),
                ..
            } => app.keys.push((key, s == wl_keyboard::KeyState::Pressed)),
            _ => {}
        }
    }
}

impl Dispatch<wl_touch::WlTouch, ()> for App {
    fn event(
        app: &mut Self,
        _: &wl_touch::WlTouch,
        ev: wl_touch::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        app.touches.push(match ev {
            wl_touch::Event::Down { id, x, y, .. } => format!("down {id} {x} {y}"),
            wl_touch::Event::Motion { id, x, y, .. } => format!("motion {id} {x} {y}"),
            wl_touch::Event::Up { id, .. } => format!("up {id}"),
            wl_touch::Event::Frame => "frame".into(),
            wl_touch::Event::Cancel => "cancel".into(),
            _ => return,
        });
    }
}

macro_rules! ignore {
    ($($t:ty),*) => {$(
        impl Dispatch<$t, ()> for App {
            fn event(_: &mut Self, _: &$t, _: <$t as wayland_client::Proxy>::Event, _: &(), _: &Connection, _: &QueueHandle<Self>) {}
        }
    )*};
}
ignore!(
    wl_compositor::WlCompositor,
    wl_surface::WlSurface,
    wl_shm::WlShm,
    wl_shm_pool::WlShmPool,
    wl_buffer::WlBuffer
);

fn pump(conn: &Connection, queue: &mut EventQueue<App>, app: &mut App, until: impl Fn(&App) -> bool) {
    let t = Instant::now();
    while !until(app) {
        assert!(t.elapsed() < Duration::from_secs(5), "Zeitüberschreitung");
        conn.flush().unwrap();
        if let Some(guard) = queue.prepare_read() {
            let fd = guard.connection_fd();
            let mut pfd = [libc_poll(fd)];
            unsafe { poll(pfd.as_mut_ptr(), 1, 20) };
            let _ = guard.read();
        }
        queue.dispatch_pending(app).unwrap();
    }
}

#[repr(C)]
struct PollFd {
    fd: i32,
    events: i16,
    revents: i16,
}
unsafe extern "C" {
    fn poll(fds: *mut PollFd, n: u64, timeout: i32) -> i32;
}
fn libc_poll(fd: std::os::fd::BorrowedFd) -> PollFd {
    use std::os::fd::AsRawFd;
    PollFd {
        fd: fd.as_raw_fd(),
        events: 1,
        revents: 0,
    }
}

fn wait(what: impl Fn() -> bool) {
    let t = Instant::now();
    while !what() {
        assert!(t.elapsed() < Duration::from_secs(5), "Zeitüberschreitung");
        std::thread::sleep(Duration::from_millis(5));
    }
}

#[test]
fn fenster_auf_inhalt_tastatur_zu() {
    let tmp = tempfile::tempdir().unwrap();
    let events = Events::default();
    let comp = Compositor::start(
        Config {
            socket: tmp.path().join("xdg/wayland-0"),
            xkb_root: tmp.path().join("xkb"),
            scale: 2,
            screen: (200, 100),
            layout: "us".into(),
        },
        Box::new(events.clone()),
    )
    .unwrap();

    let stream = UnixStream::connect(tmp.path().join("xdg/wayland-0")).unwrap();
    let conn = Connection::from_socket(stream).unwrap();
    let mut queue = conn.new_event_queue::<App>();
    let qh = queue.handle();
    conn.display().get_registry(&qh, ());
    let mut app = App::default();
    pump(&conn, &mut queue, &mut app, |a| {
        a.compositor.is_some() && a.shm.is_some() && a.wm.is_some() && a.seat.is_some()
    });

    let surface = app.compositor.as_ref().unwrap().create_surface(&qh, ());
    let xdg = app.wm.as_ref().unwrap().get_xdg_surface(&surface, &qh, ());
    let toplevel = xdg.get_toplevel(&qh, ());
    toplevel.set_title("miau".into());
    toplevel.set_app_id("test".into());
    surface.commit();
    pump(&conn, &mut queue, &mut app, |a| a.configured.is_some());
    // Bildschirm 200×100 Pixel bei Skalierung 2 → 100×50 logisch
    assert_eq!(app.configured, Some((100, 50)));

    // 200×100-Puffer mit Skalierung 2, reines Rot (Speicher B,G,R,A)
    let (w, h) = (200, 100);
    let file = tempfile::tempfile().unwrap();
    file.set_len((w * h * 4) as u64).unwrap();
    {
        use std::io::Write;
        let mut f = &file;
        f.write_all(&[0u8, 0, 255, 255].repeat((w * h) as usize)).unwrap();
    }
    let pool = app.shm.as_ref().unwrap().create_pool(file.as_fd(), w * h * 4, &qh, ());
    let buffer = pool.create_buffer(0, w, h, w * 4, wl_shm::Format::Argb8888, &qh, ());
    surface.set_buffer_scale(2);
    surface.attach(Some(&buffer), 0, 0);
    surface.damage_buffer(0, 0, w, h);
    surface.commit();
    conn.flush().unwrap();

    wait(|| events.0.lock().unwrap().iter().any(|e| e == "opened 1 miau test"));

    let pixels = Arc::new(Mutex::new(Vec::new()));
    comp.send(Command::Attach {
        id: 1,
        target: Box::new(MemTarget {
            w: 200,
            h: 100,
            pixels: pixels.clone(),
        }),
        width: 200,
        height: 100,
    });
    wait(|| pixels.lock().unwrap().len() == 200 * 100 * 4);
    let px = pixels.lock().unwrap().clone();
    assert_eq!(&px[0..4], &[255, 0, 0, 255], "links oben rot (RGBA)");
    let last = px.len() - 4;
    assert_eq!(&px[last..], &[255, 0, 0, 255], "rechts unten rot");

    // Tastatur: Fokus, dann "aA" von der Bildschirmtastatur → KEY_A, Shift+KEY_A
    comp.send(Command::Focus { id: Some(1) });
    comp.send(Command::Text { text: "aA".into() });
    pump(&conn, &mut queue, &mut app, |a| a.keys.len() >= 6);
    assert!(app.keyboard_entered);
    assert_eq!(
        app.keys,
        vec![
            (30, true),
            (30, false),
            (42, true),
            (30, true),
            (30, false),
            (42, false)
        ]
    );

    // Zwei Finger gleichzeitig, Android-Pixel → logisch (Skalierung 2)
    let at = |slot, x, y| Command::TouchDown { id: 1, slot, x, y };
    comp.send(at(0, 20.0, 40.0));
    comp.send(at(1, 120.0, 40.0));
    comp.send(Command::TouchFrame);
    comp.send(Command::TouchMotion {
        id: 1,
        slot: 1,
        x: 160.0,
        y: 60.0,
    });
    comp.send(Command::TouchFrame);
    comp.send(Command::TouchUp { slot: 1 });
    comp.send(Command::TouchUp { slot: 0 });
    comp.send(Command::TouchFrame);
    pump(&conn, &mut queue, &mut app, |a| {
        a.touches.iter().filter(|t| *t == "frame").count() >= 3
    });
    let ids: Vec<&str> = app.touches.iter().map(|s| s.as_str()).collect();
    assert_eq!(ids[0], "down 0 10 20");
    assert_eq!(ids[1], "down 1 60 20");
    assert_eq!(ids[2..5], ["frame", "motion 1 80 30", "frame"]);
    assert_eq!(ids[5..], ["up 1", "up 0", "frame"]);

    // Nutzer wischt das Fenster weg → Client bekommt close
    comp.send(Command::Close { id: 1 });
    pump(&conn, &mut queue, &mut app, |a| a.closed);

    toplevel.destroy();
    xdg.destroy();
    surface.destroy();
    conn.flush().unwrap();
    wait(|| events.0.lock().unwrap().iter().any(|e| e == "closed 1"));
    drop(comp);
}

/// Kleine Änderungen, reihum in drei Puffer: Das Bild muss jedes Mal stimmen, der Rest unberührt bleiben.
#[test]
fn zeichnet_nur_geaendertes() {
    use std::os::unix::fs::FileExt;
    let tmp = tempfile::tempdir().unwrap();
    let events = Events::default();
    let comp = Compositor::start(
        Config {
            socket: tmp.path().join("xdg/wayland-0"),
            xkb_root: tmp.path().join("xkb"),
            scale: 2,
            screen: (200, 100),
            layout: "us".into(),
        },
        Box::new(events.clone()),
    )
    .unwrap();
    let conn = Connection::from_socket(UnixStream::connect(tmp.path().join("xdg/wayland-0")).unwrap()).unwrap();
    let mut queue = conn.new_event_queue::<App>();
    let qh = queue.handle();
    conn.display().get_registry(&qh, ());
    let mut app = App::default();
    pump(&conn, &mut queue, &mut app, |a| {
        a.compositor.is_some() && a.shm.is_some() && a.wm.is_some()
    });
    let surface = app.compositor.as_ref().unwrap().create_surface(&qh, ());
    let xdg = app.wm.as_ref().unwrap().get_xdg_surface(&surface, &qh, ());
    let toplevel = xdg.get_toplevel(&qh, ());
    toplevel.set_title("t".into());
    surface.commit();
    pump(&conn, &mut queue, &mut app, |a| a.configured.is_some());

    // Puffer ohne eigene Skalierung: 100×50, der Compositor verdoppelt
    let file = tempfile::tempfile().unwrap();
    let red = [0u8, 0, 255, 255];
    file.write_all_at(&red.repeat(5000), 0).unwrap();
    let pool = app.shm.as_ref().unwrap().create_pool(file.as_fd(), 20000, &qh, ());
    let buffer = pool.create_buffer(0, 100, 50, 400, wl_shm::Format::Argb8888, &qh, ());
    surface.attach(Some(&buffer), 0, 0);
    surface.damage_buffer(0, 0, i32::MAX, i32::MAX);
    surface.commit();
    conn.flush().unwrap();
    wait(|| !events.0.lock().unwrap().is_empty());

    let shown = Arc::new(Mutex::new((0, Vec::new())));
    comp.send(Command::Attach {
        id: 1,
        target: Box::new(Ring {
            buffers: vec![vec![0; 80000]; 3],
            frames: 0,
            shown: shown.clone(),
        }),
        width: 200,
        height: 100,
    });
    wait(|| shown.lock().unwrap().0 >= 1);

    let mut want = [255u8, 0, 0, 255].repeat(20000);
    for i in 0..9usize {
        let before = shown.lock().unwrap().0;
        // Ein blaues Pixel bei (10·i+5, 20+i) → 2×2 im Ziel
        let (x, y) = (10 * i + 5, 20 + i);
        file.write_all_at(&[255, 0, 0, 255], ((y * 100 + x) * 4) as u64)
            .unwrap();
        surface.attach(Some(&buffer), 0, 0);
        surface.damage_buffer(x as i32, y as i32, 1, 1);
        surface.commit();
        conn.flush().unwrap();
        wait(|| shown.lock().unwrap().0 > before);
        for (dx, dy) in [(0, 0), (1, 0), (0, 1), (1, 1)] {
            let at = ((y * 2 + dy) * 200 + x * 2 + dx) * 4;
            want[at..at + 4].copy_from_slice(&[0, 0, 255, 255]);
        }
        let (n, mut got) = shown.lock().unwrap().clone();
        let mark = 3 * 800 + 12;
        // Ab dem vierten Bild war jeder Puffer schon einmal dran
        if n > 3 {
            assert_eq!(got[mark..mark + 4], MARK, "Bild {n} hat mehr gezeichnet als nötig");
            got[mark..mark + 4].copy_from_slice(&want[mark..mark + 4]);
        }
        assert!(got == want, "Bild {n} stimmt nicht");
    }

    // Commit ohne Änderung: kein neues Bild
    let before = shown.lock().unwrap().0;
    surface.commit();
    conn.flush().unwrap();
    std::thread::sleep(Duration::from_millis(120));
    assert_eq!(shown.lock().unwrap().0, before);
    drop((toplevel, xdg, comp));
}
