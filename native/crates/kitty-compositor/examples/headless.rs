//! Compositor ohne Bildschirm, zum Ausprobieren echter Clients auf dem Host:
//! cargo run --example headless -- <socket> <sekunden> <ausgabe-ordner>
//! Jedes Fenster bekommt einen 1080×1200-Puffer (Skalierung 2); am Ende landet er als PNG im Ordner.
//! KITTY_TEXT: was nach einer Sekunde getippt wird; KITTY_CLIP: Text, der als Android-Zwischenablage
//! angeboten wird. Was Clients kopieren, steht als "zwischenablage: …" in der Ausgabe.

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
    fn clipboard_changed(&self, text: &str) {
        println!("zwischenablage: {text:?}");
    }
}

/// Drei Puffer reihum wie auf Android; der gezeigte wird kopiert, dazu die Zahl der Bilder.
type Shown = Arc<Mutex<(usize, Vec<u8>)>>;

#[derive(Default)]
struct Mem {
    ring: [Vec<u8>; 3],
    shown: Shown,
}

impl Target for Mem {
    fn present(&mut self, draw: &mut dyn FnMut(&mut Dst)) -> bool {
        let mut shown = self.shown.lock().unwrap();
        let px = &mut self.ring[shown.0 % 3];
        px.resize((W * H * 4) as usize, 0);
        draw(&mut Dst {
            data: px,
            stride: W as usize * 4,
            width: W,
            height: H,
        });
        shown.0 += 1;
        shown.1.clone_from(px);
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
    if let Ok(clip) = std::env::var("KITTY_CLIP") {
        comp.send(Command::Clipboard(clip));
    }
    let to_type = std::env::var("KITTY_TEXT").unwrap_or_else(|_| "echo grüße @ kitty\n".into());
    let mut buffers = Vec::new();
    let end = Instant::now() + Duration::from_secs(secs.parse().unwrap_or(5));
    let mut typed = false;
    let mut first_window: Option<Instant> = None;
    while Instant::now() < end {
        for (id, _) in opened.0.lock().unwrap().drain(..) {
            let px = Shown::default();
            comp.send(Command::Attach {
                id,
                target: Box::new(Mem {
                    shown: px.clone(),
                    ..Default::default()
                }),
                width: W,
                height: H,
            });
            comp.send(Command::Focus { id: Some(id) });
            buffers.push((id, px));
        }
        // Nach einer Sekunde etwas tippen, mit Umlaut und AltGr, wie die Bildschirmtastatur
        if first_window.is_none() && !buffers.is_empty() {
            first_window = Some(Instant::now());
        }
        // Eine Sekunde nach dem ersten Fenster: dann hat der Client seine Eingabe eingerichtet
        if !typed && first_window.is_some_and(|t| t.elapsed() > Duration::from_secs(1)) {
            typed = true;
            comp.send(Command::Text { text: to_type.clone() });
        }
        std::thread::sleep(Duration::from_millis(20));
    }
    std::fs::create_dir_all(out).unwrap();
    for (id, px) in buffers {
        let (frames, px) = px.lock().unwrap().clone();
        if px.is_empty() {
            continue;
        }
        // Gegenprobe: ein frisches Fenster wird ganz gezeichnet und muss genauso aussehen (bei ruhigem Inhalt)
        let fresh = Shown::default();
        comp.send(Command::Attach {
            id,
            target: Box::new(Mem {
                shown: fresh.clone(),
                ..Default::default()
            }),
            width: W,
            height: H,
        });
        std::thread::sleep(Duration::from_millis(200));
        let same = fresh.lock().unwrap().1 == px;
        println!("fenster {id}: {frames} Bilder, wie frisch gezeichnet: {same}");
        let path = format!("{out}/fenster-{id}.png");
        let mut enc = png::Encoder::new(std::fs::File::create(&path).unwrap(), W as u32, H as u32);
        enc.set_color(png::ColorType::Rgba);
        enc.write_header().unwrap().write_image_data(&px).unwrap();
        println!("gespeichert {path}");
    }
}
