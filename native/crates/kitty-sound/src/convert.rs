//! Beliebige Tonformate nach Stereo-f32 mit 48 kHz.

use pulseaudio::protocol::{ChannelMap, ChannelPosition, SampleFormat, SampleSpec};

/// Damit rechnet der Mischer; den Rest macht Android.
pub const RATE: u32 = 48_000;

pub type Frame = [f32; 2];

pub fn frame_size(spec: &SampleSpec) -> usize {
    spec.format.bytes_per_sample() * spec.channels as usize
}

pub fn silence(format: SampleFormat) -> u8 {
    match format {
        SampleFormat::U8 => 0x80,
        SampleFormat::Alaw => 0xD5,
        SampleFormat::Ulaw => 0xFF,
        _ => 0,
    }
}

fn alaw(b: u8) -> f32 {
    let b = b ^ 0x55;
    let (exp, man) = ((b >> 4) & 7, (b & 15) as i32);
    let v = if exp == 0 {
        (man << 4) + 8
    } else {
        ((man << 4) + 0x108) << (exp - 1)
    };
    (if b & 0x80 != 0 { v } else { -v }) as f32 / 32768.0
}

fn ulaw(b: u8) -> f32 {
    let b = !b;
    let v = ((((b & 15) as i32) << 3) + 0x84) << ((b >> 4) & 7);
    (if b & 0x80 != 0 { 0x84 - v } else { v - 0x84 }) as f32 / 32768.0
}

/// Hängt die Werte aus `bytes` an `out`.
pub fn decode(format: SampleFormat, bytes: &[u8], out: &mut Vec<f32>) {
    const I32: f32 = 1.0 / 2147483648.0;
    macro_rules! each {
        ($n:literal, $f:expr) => {
            out.extend(bytes.chunks_exact($n).map(|b| {
                let b: [u8; $n] = b.try_into().unwrap();
                $f(b)
            }))
        };
    }
    match format {
        SampleFormat::Invalid => {}
        SampleFormat::U8 => each!(1, |b: [u8; 1]| (b[0] as f32 - 128.0) / 128.0),
        SampleFormat::Alaw => each!(1, |b: [u8; 1]| alaw(b[0])),
        SampleFormat::Ulaw => each!(1, |b: [u8; 1]| ulaw(b[0])),
        SampleFormat::S16Le => each!(2, |b| i16::from_le_bytes(b) as f32 / 32768.0),
        SampleFormat::S16Be => each!(2, |b| i16::from_be_bytes(b) as f32 / 32768.0),
        SampleFormat::Float32Le => each!(4, |b| finite(f32::from_le_bytes(b))),
        SampleFormat::Float32Be => each!(4, |b| finite(f32::from_be_bytes(b))),
        SampleFormat::S32Le => each!(4, |b| i32::from_le_bytes(b) as f32 * I32),
        SampleFormat::S32Be => each!(4, |b| i32::from_be_bytes(b) as f32 * I32),
        SampleFormat::S24Le => each!(3, |b: [u8; 3]| i32::from_le_bytes([0, b[0], b[1], b[2]]) as f32 * I32),
        SampleFormat::S24Be => each!(3, |b: [u8; 3]| i32::from_be_bytes([b[0], b[1], b[2], 0]) as f32 * I32),
        SampleFormat::S24In32Le => each!(4, |b| (i32::from_le_bytes(b) << 8) as f32 * I32),
        SampleFormat::S24In32Be => each!(4, |b| (i32::from_be_bytes(b) << 8) as f32 * I32),
    }
}

/// Ein kaputter Wert (NaN) würde sonst den ganzen Mix verderben.
fn finite(v: f32) -> f32 {
    if v.is_finite() { v } else { 0.0 }
}

/// Anteil jedes Kanals an links und rechts. Mitte und hintere Kanäle leiser, zusammen nie lauter als das Original.
pub fn downmix(map: &ChannelMap) -> Vec<Frame> {
    use ChannelPosition::*;
    const SIDE: f32 = std::f32::consts::FRAC_1_SQRT_2;
    if map.num_channels() == 1 {
        return vec![[1.0, 1.0]];
    }
    let mut gains: Vec<Frame> = map
        .into_iter()
        .enumerate()
        .map(|(i, p)| match p {
            FrontLeft => [1.0, 0.0],
            FrontRight => [0.0, 1.0],
            Mono | FrontCenter | RearCenter | TopCenter | TopFrontCenter | TopRearCenter => [SIDE, SIDE],
            RearLeft | SideLeft | FrontLeftOfCenter | TopFrontLeft | TopRearLeft => [SIDE, 0.0],
            RearRight | SideRight | FrontRightOfCenter | TopFrontRight | TopRearRight => [0.0, SIDE],
            Lfe => [0.0, 0.0],
            _ if i % 2 == 0 => [1.0, 0.0],
            _ => [0.0, 1.0],
        })
        .collect();
    let loudest = (0..2)
        .map(|s| gains.iter().map(|g| g[s]).sum::<f32>())
        .fold(1.0, f32::max);
    gains.iter_mut().for_each(|g| *g = [g[0] / loudest, g[1] / loudest]);
    gains
}

const PHASES: usize = 256;

/// Andere Abtastrate, mit gefenstertem Sinc. Gleiche Rate läuft unverändert durch.
pub struct Resampler {
    step: f64,
    taps: usize,
    /// (PHASES + 1) × taps
    table: Vec<f32>,
    buf: Vec<Frame>,
    pos: f64,
}

impl Resampler {
    pub fn new(rate: u32) -> Self {
        let mut r = Self {
            step: 1.0,
            taps: 0,
            table: Vec::new(),
            buf: Vec::new(),
            pos: 0.0,
        };
        r.set_rate(rate);
        r
    }

    pub fn set_rate(&mut self, rate: u32) {
        self.step = rate as f64 / RATE as f64;
        self.pos = 0.0;
        self.buf.clear();
        self.table.clear();
        if rate == RATE {
            return;
        }
        self.taps = 32 * self.step.ceil().clamp(1.0, 16.0) as usize;
        let cutoff = 0.95 * (1.0 / self.step).min(1.0);
        let half = (self.taps / 2) as f64;
        for phase in 0..=PHASES {
            let row = self.table.len();
            for t in 0..self.taps {
                let x = t as f64 - (half - 1.0) - phase as f64 / PHASES as f64;
                let a = std::f64::consts::PI * x * cutoff;
                let sinc = if a.abs() < 1e-9 { 1.0 } else { a.sin() / a };
                let w = std::f64::consts::PI * x / half;
                let blackman = if x.abs() >= half {
                    0.0
                } else {
                    0.42 + 0.5 * w.cos() + 0.08 * (2.0 * w).cos()
                };
                self.table.push((sinc * blackman) as f32);
            }
            let sum: f32 = self.table[row..].iter().sum();
            self.table[row..].iter_mut().for_each(|v| *v /= sum);
        }
        self.reset();
    }

    /// Vergisst, was vorher lief (nach einem Sprung).
    pub fn reset(&mut self) {
        self.pos = 0.0;
        self.buf.clear();
        if !self.table.is_empty() {
            self.buf.resize(self.taps / 2 - 1, [0.0; 2]);
        }
    }

    /// So viele neue Eingangswerte braucht es für `n` Ausgangswerte.
    pub fn needed(&self, n: usize) -> usize {
        if n == 0 || self.table.is_empty() {
            return n;
        }
        ((self.pos + (n - 1) as f64 * self.step) as usize + self.taps).saturating_sub(self.buf.len())
    }

    /// `input` muss so lang sein, wie [Self::needed] sagt; addiert auf `out`.
    pub fn add(&mut self, input: &[Frame], out: &mut [Frame]) {
        if self.table.is_empty() {
            for (o, i) in out.iter_mut().zip(input) {
                o[0] += i[0];
                o[1] += i[1];
            }
            return;
        }
        self.buf.extend_from_slice(input);
        for (k, o) in out.iter_mut().enumerate() {
            let p = self.pos + k as f64 * self.step;
            let start = p as usize;
            let phase = (p - start as f64) * PHASES as f64;
            let row = phase as usize;
            let mix = (phase - row as f64) as f32;
            let a = &self.table[row * self.taps..][..self.taps];
            let b = &self.table[(row + 1) * self.taps..][..self.taps];
            for (t, f) in self.buf[start..start + self.taps].iter().enumerate() {
                let g = a[t] + (b[t] - a[t]) * mix;
                o[0] += f[0] * g;
                o[1] += f[1] * g;
            }
        }
        let end = self.pos + out.len() as f64 * self.step;
        let used = (end as usize).min(self.buf.len());
        self.buf.drain(..used);
        self.pos = end - used as f64;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn dec(f: SampleFormat, b: &[u8]) -> Vec<f32> {
        let mut v = Vec::new();
        decode(f, b, &mut v);
        v
    }

    #[test]
    fn every_format_reads_half_volume() {
        use SampleFormat::*;
        assert_eq!(dec(U8, &[0x80, 0xC0]), [0.0, 0.5]);
        assert_eq!(dec(S16Le, &[0, 0x40]), [0.5]);
        assert_eq!(dec(S16Be, &[0xC0, 0]), [-0.5]);
        assert_eq!(dec(S24Le, &[0, 0, 0x40]), [0.5]);
        assert_eq!(dec(S24Be, &[0xC0, 0, 0]), [-0.5]);
        assert_eq!(dec(S24In32Le, &[0, 0, 0x40, 0]), [0.5]);
        assert_eq!(dec(S24In32Be, &[0, 0xC0, 0, 0]), [-0.5]);
        assert_eq!(dec(S32Le, &[0, 0, 0, 0x40]), [0.5]);
        assert_eq!(dec(S32Be, &[0xC0, 0, 0, 0]), [-0.5]);
        assert_eq!(dec(Float32Le, &0.5f32.to_le_bytes()), [0.5]);
        assert_eq!(dec(Float32Be, &f32::NAN.to_be_bytes()), [0.0]);
        for f in [U8, Alaw, Ulaw] {
            assert!(dec(f, &[silence(f)])[0].abs() < 0.001, "{f:?}");
        }
        // G.711: der lauteste Wert liegt knapp unter 1
        assert!((dec(Ulaw, &[0x80])[0] - 0.98).abs() < 0.01);
        assert!((dec(Alaw, &[0xAA])[0] - 0.98).abs() < 0.01);
        assert!(dec(Ulaw, &[0x00])[0] < -0.9 && dec(Alaw, &[0x2A])[0] < -0.9);
    }

    #[test]
    fn surround_never_gets_louder() {
        use ChannelPosition::*;
        assert_eq!(downmix(&ChannelMap::mono()), [[1.0, 1.0]]);
        assert_eq!(downmix(&ChannelMap::stereo()), [[1.0, 0.0], [0.0, 1.0]]);
        let g = downmix(&ChannelMap::new([
            FrontLeft,
            FrontRight,
            FrontCenter,
            Lfe,
            RearLeft,
            RearRight,
        ]));
        for side in 0..2 {
            assert!((g.iter().map(|g| g[side]).sum::<f32>() - 1.0).abs() < 1e-5);
        }
        assert_eq!(g[2][0], g[2][1]);
    }

    /// Ein Sinus muss mit richtiger Tonhöhe und Lautstärke herauskommen, egal wie groß die Stücke sind.
    #[test]
    fn sine_survives_every_rate() {
        for rate in [8_000u32, 22_050, 44_100, 48_000, 96_000, 192_000] {
            let mut r = Resampler::new(rate);
            let tone = |t: f64| (t * 1000.0 * std::f64::consts::TAU).sin() as f32 * 0.5;
            let (mut fed, mut out) = (0usize, Vec::new());
            for n in [480usize, 1, 7, 960, 333].iter().cycle().take(60) {
                let need = r.needed(*n);
                let input: Vec<Frame> = (fed..fed + need).map(|i| [tone(i as f64 / rate as f64); 2]).collect();
                fed += need;
                let mut o = vec![[0.0; 2]; *n];
                r.add(&input, &mut o);
                out.extend(o);
            }
            let worst = (2000..out.len())
                .map(|i| (out[i][0] - tone(i as f64 / RATE as f64)).abs())
                .fold(0.0, f32::max);
            assert!(worst < 0.004, "{rate}: {worst}");
        }
    }

    /// 30 kHz gibt es bei 48 kHz nicht: das darf nicht als falscher Ton wieder auftauchen.
    #[test]
    fn too_high_tones_disappear() {
        let mut r = Resampler::new(96_000);
        let n = 4800;
        let input: Vec<Frame> = (0..r.needed(n))
            .map(|i| [(i as f64 * 30_000.0 / 96_000.0 * std::f64::consts::TAU).sin() as f32; 2])
            .collect();
        let mut out = vec![[0.0; 2]; n];
        r.add(&input, &mut out);
        assert!(out[200..].iter().all(|f| f[0].abs() < 0.01));
    }
}
