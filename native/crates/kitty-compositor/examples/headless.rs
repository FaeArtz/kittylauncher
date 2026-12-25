//! Compositor ohne Bildschirm, zum Ausprobieren echter Clients auf dem Host:
//! cargo run --example headless -- <socket> <sekunden> <ausgabe-ordner>
//! Jedes Fenster bekommt einen 1080×1200-Puffer (Skalierung 2); am Ende landet er als PNG im Ordner.

use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use kitty_compositor::{Command, Compositor, Config, Host, Target, blit::Dst};

const W: i32 = 1080;
const H: i32 = 1200;

#[derive(Clone, Default)]
struct Opened(Arc<Mutex<Vec<(u32, String)>>>);

impl Host for Opened {
    fn window_opened(&self, id: u32, title: &str, app_id: &str) {
        println!("geöffnet {id}: {title:?} ({app_id})");
        self.0.lock().unwrap().push((id, app_id.to_string()));
    }
    fn window_changed(&self, id: u32, title: &str, _: &str) {
        println!("Titel {id}: {title:?}");
    }
    fn window_closed(&self, id: u32) {
        println!("geschlossen {id}");
    }
}

struct Mem(Arc<Mutex<Vec<u8>>>);

impl Target for Mem {
    fn present(&mut self, draw: &mut dyn FnMut(&mut Dst)) -> bool {
        let mut px = self.0.lock().unwrap();
        px.resize((W * H * 4) as usize, 0);
        draw(&mut Dst {
            data: &mut px,
            stride: W as usize * 4,
            width: W,
            height: H,
        });
        true
    }
}

fn main() {
    let args: Vec<String> = std::env::args().collect();
    let [_, socket, secs, out] = args.as_slice() else {
        eprintln!("Aufruf: headless <socket> <sekunden> <ausgabe-ordner>");
        std::process::exit(2);
    };
    let xkb = std::env::temp_dir().join("kitty-headless-xkb");
    let opened = Opened::default();
    let comp = Compositor::start(
        Config {
            socket: socket.into(),
            xkb_root: xkb,
            scale: 2,
            screen: (W, H),
            layout: "de".into(),
        },
        Box::new(opened.clone()),
    )
    .expect("Start");
    println!("bereit: {socket}");
    let mut buffers = Vec::new();
    let end = Instant::now() + Duration::from_secs(secs.parse().unwrap_or(5));
    let mut typed = false;
    while Instant::now() < end {
        for (id, _) in opened.0.lock().unwrap().drain(..) {
            let px = Arc::new(Mutex::new(Vec::new()));
            comp.send(Command::Attach {
                id,
                target: Box::new(Mem(px.clone())),
                width: W,
                height: H,
            });
            comp.send(Command::Focus { id: Some(id) });
            buffers.push((id, px));
        }
        // Nach einer Sekunde etwas tippen, mit Umlaut und AltGr, wie die Bildschirmtastatur
        if !typed
            && !buffers.is_empty()
            && end - Instant::now() < Duration::from_secs(secs.parse::<u64>().unwrap_or(5) - 1)
        {
            typed = true;
            comp.send(Command::Text {
                text: "echo grüße @ kitty\n".into(),
            });
        }
        std::thread::sleep(Duration::from_millis(20));
    }
    std::fs::create_dir_all(out).unwrap();
    for (id, px) in buffers {
        let px = px.lock().unwrap();
        if px.is_empty() {
            continue;
        }
        let path = format!("{out}/fenster-{id}.png");
        let mut enc = png::Encoder::new(std::fs::File::create(&path).unwrap(), W as u32, H as u32);
        enc.set_color(png::ColorType::Rgba);
        enc.write_header().unwrap().write_image_data(&px).unwrap();
        println!("gespeichert {path}");
    }
}
