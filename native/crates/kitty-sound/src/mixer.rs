//! Puffer der Programme und der Mix daraus. Kennt weder Sockets noch Android.

use std::collections::{BTreeMap, VecDeque};
use std::time::{Duration, Instant};

use pulseaudio::protocol::stream::BufferAttr;
use pulseaudio::protocol::{ChannelMap, ChannelVolume, Props, SampleSpec};

use crate::convert::{self, Frame, RATE, Resampler};

/// Was ein Programm geschickt hat, nach Position im Strom. Programme dürfen auch zurückspringen und überschreiben.
struct Queue {
    data: VecDeque<u8>,
    read: i64,
    write: i64,
    silence: u8,
}

impl Queue {
    fn len(&self) -> i64 {
        self.write - self.read
    }

    fn put(&mut self, at: i64, bytes: &[u8]) {
        self.write = at + bytes.len() as i64;
        // Zu spät Gekommenes ist schon vorbei
        let late = (self.read - at).clamp(0, bytes.len() as i64) as usize;
        let bytes = &bytes[late..];
        if bytes.is_empty() {
            return;
        }
        let pos = (at + late as i64 - self.read) as usize;
        if pos > self.data.len() {
            self.data.resize(pos, self.silence);
        }
        let over = (self.data.len() - pos).min(bytes.len());
        self.data
            .range_mut(pos..pos + over)
            .zip(bytes)
            .for_each(|(d, s)| *d = *s);
        self.data.extend(&bytes[over..]);
    }

    fn take(&mut self, n: usize, out: &mut Vec<u8>) {
        out.extend(self.data.drain(..n.min(self.data.len())));
        self.read += n as i64;
    }

    fn flush(&mut self) {
        self.data.clear();
        self.write = self.read;
    }
}

/// Meldungen aus dem Mischen, für das Programm mit diesem Strom.
#[derive(Debug, PartialEq)]
pub enum Event {
    Started,
    Underflow(i64),
    /// Alles ist beim Handy; hörbar zu Ende erst nach dieser Zeit.
    Drained(u32, Instant),
}

pub struct Stream {
    /// None: gehört niemandem mehr (Klang aus dem Vorrat), verschwindet am Ende von selbst.
    pub client: Option<u32>,
    pub spec: SampleSpec,
    pub map: ChannelMap,
    pub attr: BufferAttr,
    pub volume: ChannelVolume,
    pub muted: bool,
    pub corked: bool,
    pub props: Props,
    /// Kurzer Hinweiston: dafür muss keine Musik auf dem Handy aufhören.
    pub notice: bool,
    queue: Queue,
    /// Schon angefordert, noch nicht gekommen.
    requested: i64,
    /// Sammelt erst, bis genug da ist.
    waiting: bool,
    drain: Option<u32>,
    resampler: Resampler,
    playing_for: u64,
    underrun_for: u64,
    heard: bool,
}

impl Stream {
    pub fn new(client: Option<u32>, spec: SampleSpec, map: ChannelMap, attr: BufferAttr, props: Props) -> Self {
        Self {
            client,
            spec,
            map,
            attr,
            volume: ChannelVolume::norm(spec.channels),
            muted: false,
            corked: false,
            props,
            notice: false,
            queue: Queue {
                data: VecDeque::new(),
                read: 0,
                write: 0,
                silence: convert::silence(spec.format),
            },
            requested: 0,
            waiting: attr.pre_buffering > 0,
            drain: None,
            resampler: Resampler::new(spec.sample_rate),
            playing_for: 0,
            underrun_for: 0,
            heard: false,
        }
    }

    fn frame(&self) -> usize {
        convert::frame_size(&self.spec)
    }

    pub fn position(&self) -> (i64, i64) {
        (self.queue.write, self.queue.read)
    }

    pub fn playing_for(&self) -> (u64, u64) {
        (self.playing_for, self.underrun_for)
    }

    pub fn buffered(&self) -> usize {
        self.queue.len().max(0) as usize
    }

    /// `seek`: 0 weiter, 1 ab Anfang, 2 ab gerade gespielt, 3 ab Ende. false: passt nicht mehr hinein.
    pub fn write(&mut self, seek: u32, offset: i64, bytes: &[u8]) -> bool {
        self.requested = (self.requested - bytes.len() as i64).max(0);
        let base = match seek {
            1 => 0,
            2 => self.queue.read,
            3 => self.queue.read + self.queue.data.len() as i64,
            _ => self.queue.write,
        };
        let at = base.saturating_add(offset);
        if at.saturating_add(bytes.len() as i64).saturating_sub(self.queue.read) > self.attr.max_length as i64 {
            return false;
        }
        self.queue.put(at, bytes);
        true
    }

    /// Wie viel das Programm nachlegen soll. `burst`: so viele Werte holt Android auf einmal.
    pub fn request(&mut self, burst: usize) -> Option<u32> {
        let least = burst * 2 * self.spec.sample_rate as usize / RATE as usize * self.frame();
        let target = (self.attr.target_length as i64)
            .max(least as i64 + self.attr.minimum_request_length as i64)
            .min(self.attr.max_length as i64);
        let missing = target - self.queue.len() - self.requested;
        let missing = missing - missing.rem_euclid(self.frame() as i64);
        if missing <= 0 || missing < self.attr.minimum_request_length as i64 {
            return None;
        }
        self.requested += missing;
        Some(missing as u32)
    }

    pub fn cork(&mut self, on: bool) {
        self.corked = on;
        self.playing_for = 0;
        if on {
            self.prebuffer();
        } else {
            self.heard = false;
        }
    }

    pub fn prebuffer(&mut self) {
        self.waiting = self.attr.pre_buffering > 0;
    }

    pub fn trigger(&mut self) {
        self.waiting = false;
    }

    pub fn flush(&mut self) {
        self.queue.flush();
        self.resampler.reset();
        self.prebuffer();
    }

    /// Zu Ende spielen und dann `seq` melden. false: es ist nichts mehr da.
    pub fn drain(&mut self, seq: u32) -> bool {
        if self.buffered() < self.frame() {
            return false;
        }
        self.drain = Some(seq);
        self.waiting = false;
        true
    }

    pub fn set_rate(&mut self, rate: u32) {
        self.spec.sample_rate = rate;
        self.resampler.set_rate(rate);
    }

    /// Mischt sich auf `out` und sagt, ob wirklich etwas gespielt wurde.
    fn mix(&mut self, out: &mut [Frame], scratch: &mut Scratch, mut tell: impl FnMut(Event), end: Instant) -> bool {
        let frame = self.frame();
        if self.corked {
            return false;
        }
        if self.waiting {
            if self.queue.len() < self.attr.pre_buffering as i64 {
                self.underrun_for += (out.len() * frame) as u64;
                return false;
            }
            self.waiting = false;
        }
        let want = self.resampler.needed(out.len());
        let have = (self.buffered() / frame).min(want);
        if have > 0 && self.playing_for == 0 {
            tell(Event::Started);
        }
        scratch.bytes.clear();
        scratch.samples.clear();
        scratch.frames.clear();
        self.queue.take(have * frame, &mut scratch.bytes);
        convert::decode(self.spec.format, &scratch.bytes, &mut scratch.samples);
        let gains = self.gains();
        scratch
            .frames
            .extend(scratch.samples.chunks_exact(self.spec.channels as usize).map(|c| {
                c.iter()
                    .zip(&gains)
                    .fold([0.0; 2], |a, (s, g)| [a[0] + s * g[0], a[1] + s * g[1]])
            }));
        if !self.heard {
            self.heard = scratch.frames.iter().any(|f| f[0].abs().max(f[1].abs()) > 0.0005);
        }
        scratch.frames.resize(want, [0.0; 2]);
        self.resampler.add(&scratch.frames, out);
        if have > 0 {
            self.playing_for += (have * frame) as u64;
            self.underrun_for = 0;
        }
        if have < want {
            if let Some(seq) = self.drain.take() {
                tell(Event::Drained(seq, end));
                self.prebuffer();
            } else if self.attr.pre_buffering > 0 {
                tell(Event::Underflow(self.queue.read));
                self.waiting = true;
            } else {
                // Ohne Vorlauf läuft die Zeit weiter, auch wenn nichts kommt
                if self.playing_for > 0 {
                    tell(Event::Underflow(self.queue.read));
                }
                self.queue.take((want - have) * frame, &mut scratch.bytes);
            }
            self.playing_for = 0;
            self.underrun_for += ((want - have) * frame) as u64;
        }
        have > 0
    }

    fn gains(&self) -> Vec<Frame> {
        let vol = self.volume.channels();
        let of = |i: usize| {
            if self.muted {
                0.0
            } else {
                vol.get(i).or(vol.last()).map_or(1.0, |v| v.to_linear())
            }
        };
        convert::downmix(&self.map)
            .iter()
            .enumerate()
            .map(|(i, g)| [g[0] * of(i), g[1] * of(i)])
            .collect()
    }
}

#[derive(Default)]
struct Scratch {
    bytes: Vec<u8>,
    samples: Vec<f32>,
    frames: Vec<Frame>,
    mix: Vec<Frame>,
}

pub struct Mixer {
    pub streams: BTreeMap<u32, Stream>,
    pub volume: ChannelVolume,
    pub muted: bool,
    /// Das Handy gehört gerade jemand anderem (Anruf, andere Musik): weiterlaufen, aber still.
    pub silenced: bool,
    pub events: Vec<(u32, Event)>,
    /// Zuletzt etwas zu tun gehabt; danach darf die Ausgabe schlafen.
    pub last_active: Instant,
    /// Größtes Stück, das Android auf einmal geholt hat.
    pub burst: usize,
    /// So lange braucht das zuletzt Gemischte bis ans Ohr, gerechnet ab dem Zeitpunkt.
    latency: (Instant, Duration),
    scratch: Scratch,
}

impl Default for Mixer {
    fn default() -> Self {
        let now = Instant::now();
        Self {
            streams: BTreeMap::new(),
            volume: ChannelVolume::norm(2),
            muted: false,
            silenced: false,
            events: Vec::new(),
            last_active: now,
            burst: RATE as usize / 50,
            latency: (now, Duration::ZERO),
            scratch: Scratch::default(),
        }
    }
}

impl Mixer {
    /// Füllt `out` (links, rechts, links …). `queued`: was die Ausgabe davor noch zu spielen hat.
    pub fn render(&mut self, out: &mut [f32], queued: Duration) {
        let n = out.len() / 2;
        let now = Instant::now();
        let total = queued + Duration::from_secs_f64(n as f64 / RATE as f64);
        self.latency = (now, total);
        self.burst = self.burst.max(n.min(RATE as usize / 5));
        let mut mix = std::mem::take(&mut self.scratch.mix);
        mix.clear();
        mix.resize(n, [0.0; 2]);
        let mut busy = false;
        for (id, s) in &mut self.streams {
            busy |= s.mix(&mut mix, &mut self.scratch, |e| self.events.push((*id, e)), now + total);
        }
        self.streams
            .retain(|_, s| s.client.is_some() || s.buffered() >= s.frame());
        if busy {
            self.last_active = now;
        }
        let vol = self.volume.channels();
        let off = self.muted || self.silenced;
        let side = |i: usize| {
            if off {
                0.0
            } else {
                vol.get(i).or(vol.last()).map_or(1.0, |v| v.to_linear())
            }
        };
        let (l, r) = (side(0), side(1));
        for (o, f) in out.as_chunks_mut::<2>().0.iter_mut().zip(&mix) {
            o[0] = (f[0] * l).clamp(-1.0, 1.0);
            o[1] = (f[1] * r).clamp(-1.0, 1.0);
        }
        self.scratch.mix = mix;
    }

    pub fn latency(&self) -> Duration {
        self.latency.1.saturating_sub(self.latency.0.elapsed())
    }

    /// Läuft gerade etwas Hörbares, das kein kurzer Hinweis ist?
    pub fn audible(&self) -> bool {
        self.streams.values().any(|s| s.heard && !s.corked && !s.notice)
    }

    pub fn touch(&mut self) {
        self.last_active = Instant::now();
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use pulseaudio::protocol::SampleFormat;

    fn stream(prebuf: u32) -> Stream {
        let spec = SampleSpec {
            format: SampleFormat::S16Le,
            channels: 1,
            sample_rate: RATE,
        };
        let attr = BufferAttr {
            max_length: 40_000,
            target_length: 9_600,
            pre_buffering: prebuf,
            minimum_request_length: 960,
            fragment_size: 0,
        };
        Stream::new(Some(1), spec, ChannelMap::mono(), attr, Props::new())
    }

    fn pcm(v: i16, n: usize) -> Vec<u8> {
        std::iter::repeat_n(v.to_le_bytes(), n).flatten().collect()
    }

    fn play(m: &mut Mixer, n: usize) -> Vec<f32> {
        let mut out = vec![0.0; n * 2];
        m.render(&mut out, Duration::ZERO);
        out.chunks(2).map(|f| f[0]).collect()
    }

    #[test]
    fn waits_for_the_prebuffer_and_reports_an_underrun() {
        let mut m = Mixer::default();
        m.streams.insert(7, stream(400));
        m.streams.get_mut(&7).unwrap().write(0, 0, &pcm(16384, 100));
        assert_eq!(play(&mut m, 100), vec![0.0; 100]);
        m.streams.get_mut(&7).unwrap().write(0, 0, &pcm(16384, 100));
        let out = play(&mut m, 300);
        assert_eq!((out[0], out[199], out[200]), (0.5, 0.5, 0.0));
        assert_eq!(m.events, [(7, Event::Started), (7, Event::Underflow(400))]);
        // Danach sammelt es wieder
        m.streams.get_mut(&7).unwrap().write(0, 0, &pcm(16384, 100));
        assert_eq!(play(&mut m, 100), vec![0.0; 100]);
    }

    #[test]
    fn without_prebuffer_time_goes_on_and_late_sound_is_dropped() {
        let mut m = Mixer::default();
        m.streams.insert(1, stream(0));
        play(&mut m, 50);
        m.streams.get_mut(&1).unwrap().write(0, 0, &pcm(16384, 80));
        let out = play(&mut m, 50);
        assert_eq!((out[29], out[30]), (0.5, 0.0));
    }

    #[test]
    fn drain_plays_the_rest_and_then_tells() {
        let mut m = Mixer::default();
        m.streams.insert(1, stream(1000));
        let s = m.streams.get_mut(&1).unwrap();
        assert!(!s.drain(4), "nothing buffered: done at once");
        s.write(0, 0, &pcm(16384, 100));
        assert!(s.drain(5));
        assert_eq!(play(&mut m, 100), vec![0.5; 100]);
        play(&mut m, 10);
        assert!(matches!(m.events[..], [(1, Event::Started), (1, Event::Drained(5, _))]));
    }

    #[test]
    fn asks_for_what_is_missing_only_once() {
        let mut s = stream(0);
        assert_eq!(s.request(0), Some(9_600));
        assert_eq!(s.request(0), None);
        assert!(s.write(0, 0, &pcm(1, 4_800)));
        assert_eq!(s.request(0), None);
        // Android holt große Stücke: dann muss auch mehr im Puffer liegen
        assert_eq!(s.request(4_800), Some(2 * 4_800 * 2 + 960 - 9_600));
    }

    #[test]
    fn rewriting_replaces_what_was_not_played_yet() {
        let mut m = Mixer::default();
        m.streams.insert(1, stream(0));
        let s = m.streams.get_mut(&1).unwrap();
        s.write(0, 0, &pcm(16384, 100));
        s.write(0, -100, &pcm(-16384, 50));
        s.write(1, 400, &pcm(8192, 10));
        let out = play(&mut m, 210);
        assert_eq!(
            (out[49], out[50], out[99], out[100], out[200]),
            (0.5, -0.5, -0.5, 0.0, 0.25)
        );
    }

    #[test]
    fn too_much_is_refused() {
        let mut s = stream(0);
        assert!(!s.write(0, 0, &pcm(1, 20_001)));
        assert!(!s.write(1, i64::MAX, &pcm(1, 1)));
        assert_eq!(s.buffered(), 0);
    }

    #[test]
    fn mix_is_limited_and_silence_keeps_running() {
        let mut m = Mixer::default();
        for id in 0..3 {
            m.streams.insert(id, stream(0));
            m.streams.get_mut(&id).unwrap().write(0, 0, &pcm(16384, 200));
        }
        assert_eq!(play(&mut m, 1), [1.0]);
        assert!(m.audible());
        m.silenced = true;
        assert_eq!(play(&mut m, 100), vec![0.0; 100]);
        assert_eq!(m.streams[&0].position().1, 202);
        m.streams.values_mut().for_each(|s| s.cork(true));
        assert!(!m.audible());
    }
}
