//! Ausgabe über AAudio. Android mischt, regelt die Lautstärke und wählt Lautsprecher oder Kopfhörer.

use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::Duration;

use ndk::audio::{
    AudioCallbackResult, AudioContentType, AudioDirection, AudioFormat, AudioPerformanceMode, AudioStream,
    AudioStreamBuilder, AudioUsage, Clockid,
};

use crate::convert::RATE;
use crate::{Output, Shared};

#[derive(Default)]
pub struct Phone {
    stream: Option<AudioStream>,
    broken: Arc<AtomicBool>,
}

/// Was schon bei Android liegt und noch nicht zu hören war.
fn queued(s: &AudioStream) -> Duration {
    let written = s.frames_written();
    let heard = s.timestamp(Clockid::Monotonic).ok().map(|t| {
        let mut now = libc::timespec { tv_sec: 0, tv_nsec: 0 };
        // SAFETY: now ist gültiger Speicher für das Ergebnis.
        unsafe { libc::clock_gettime(libc::CLOCK_MONOTONIC, &mut now) };
        let since = now.tv_sec as i64 * 1_000_000_000 + now.tv_nsec as i64 - t.time_nanoseconds;
        t.frame_position + since * RATE as i64 / 1_000_000_000
    });
    // Gleich nach dem Start gibt es noch keinen Zeitstempel: dann ist der Puffer die beste Schätzung
    let frames = heard.map_or(s.buffer_size_in_frames() as i64, |h| written - h);
    Duration::from_micros(frames.clamp(0, 2 * RATE as i64) as u64 * 1_000_000 / RATE as u64)
}

impl Output for Phone {
    fn start(&mut self, shared: &Arc<Shared>) -> bool {
        // Ein neuer Merker je Strom: ein alter könnte sich noch melden
        self.broken = Arc::default();
        let (mix, broken) = (shared.clone(), self.broken.clone());
        let waker = shared.clone();
        let open = || {
            let s = AudioStreamBuilder::new()?
                .direction(AudioDirection::Output)
                .sample_rate(RATE as i32)
                .channel_count(2)
                .format(AudioFormat::PCM_Float)
                // Sparsam statt schnell: die Verzögerung kennt der Mischer, Videos bleiben im Takt
                .performance_mode(AudioPerformanceMode::None)
                .usage(AudioUsage::Media)
                .content_type(AudioContentType::Music)
                .data_callback(Box::new(move |s, data, frames| {
                    if frames > 0 {
                        // SAFETY: AAudio gibt Platz für frames × 2 Kanäle f32, nur für diesen Aufruf.
                        let out = unsafe { std::slice::from_raw_parts_mut(data as *mut f32, frames as usize * 2) };
                        mix.render(out, queued(s));
                    }
                    AudioCallbackResult::Continue
                }))
                .error_callback(Box::new(move |_, _| {
                    broken.store(true, Ordering::Relaxed);
                    waker.wake();
                }))
                .open_stream()?;
            s.request_start()?;
            Ok::<_, ndk::audio::AudioError>(s)
        };
        self.stream = open().ok();
        self.stream.is_some()
    }

    fn stop(&mut self) {
        if let Some(s) = self.stream.take() {
            let _ = s.request_stop();
        }
    }

    fn broken(&self) -> bool {
        self.broken.load(Ordering::Relaxed)
    }
}
