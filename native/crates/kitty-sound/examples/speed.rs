//! Wie teuer das Mischen ist: `cargo run --release --example speed -p kitty-sound` (Prozent eines Kerns je Strom).

use std::time::{Duration, Instant};

use kitty_sound::mixer::{Mixer, Stream};
use pulseaudio::protocol::stream::BufferAttr;
use pulseaudio::protocol::{ChannelMap, Props, SampleFormat, SampleSpec};

fn main() {
    for rate in [48_000, 44_100, 96_000] {
        let spec = SampleSpec {
            format: SampleFormat::S16Le,
            channels: 2,
            sample_rate: rate,
        };
        let attr = BufferAttr {
            max_length: 4 << 20,
            target_length: 1 << 20,
            pre_buffering: 0,
            ..Default::default()
        };
        let mut m = Mixer::default();
        m.streams
            .insert(1, Stream::new(Some(1), spec, ChannelMap::stereo(), attr, Props::new()));
        let (second, mut out) = (vec![7u8; rate as usize * 4], vec![0.0; 960 * 2]);
        let start = Instant::now();
        for _ in 0..60 {
            m.streams.get_mut(&1).unwrap().write(0, 0, &second);
            (0..50).for_each(|_| m.render(&mut out, Duration::ZERO));
        }
        println!("{rate}: {:.3} %", start.elapsed().as_secs_f64() / 60.0 * 100.0);
    }
}
