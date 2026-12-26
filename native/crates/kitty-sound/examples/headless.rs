//! Ton-Server am PC, ohne Handy: schreibt alles, was Programme spielen, als rohes f32 (stereo, 48 kHz) in eine Datei.
//! `cargo run --example headless -p kitty-sound -- /tmp/k/pulse 10 /tmp/k/out.f32`, dann zum Beispiel
//! `PULSE_SERVER=unix:/tmp/k/pulse paplay …` und `ffplay -f f32le -ar 48000 -ch_layout stereo /tmp/k/out.f32`.

use std::io::Write;

struct Print;
impl kitty_sound::Host for Print {
    fn audible(&self, on: bool) {
        println!("audible: {on}");
    }
}

fn main() {
    let args: Vec<String> = std::env::args().collect();
    let seconds = args[2].parse().expect("seconds");
    let mut file = std::io::BufWriter::new(std::fs::File::create(&args[3]).expect("output file"));
    let _server = kitty_sound::Server::start(args[1].clone().into(), Box::new(Print), move || {
        Box::new(kitty_sound::Timed::new(move |s| {
            s.iter().for_each(|v| file.write_all(&v.to_le_bytes()).unwrap())
        }))
    })
    .expect("start");
    std::thread::sleep(std::time::Duration::from_secs(seconds));
}
