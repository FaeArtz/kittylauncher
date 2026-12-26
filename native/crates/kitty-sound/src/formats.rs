//! Tonformat aushandeln: neuere Programme (mpv) schicken statt eines festen Formats eine Liste mit Eigenschaften.

use std::ffi::{CStr, CString};

use pulseaudio::protocol::stream::{BufferAttr, StreamFlags};
use pulseaudio::protocol::{
    ChannelMap, ChannelPosition, FormatEncoding, FormatInfo, PlaybackStreamParams, SampleFormat, SampleSpec,
};

use crate::convert::{self, RATE};

const FORMATS: [(&str, SampleFormat); 13] = [
    ("u8", SampleFormat::U8),
    ("aLaw", SampleFormat::Alaw),
    ("uLaw", SampleFormat::Ulaw),
    ("s16le", SampleFormat::S16Le),
    ("s16be", SampleFormat::S16Be),
    ("float32le", SampleFormat::Float32Le),
    ("float32be", SampleFormat::Float32Be),
    ("s32le", SampleFormat::S32Le),
    ("s32be", SampleFormat::S32Be),
    ("s24le", SampleFormat::S24Le),
    ("s24be", SampleFormat::S24Be),
    ("s24-32le", SampleFormat::S24In32Le),
    ("s24-32be", SampleFormat::S24In32Be),
];

const POSITIONS: [(&str, ChannelPosition); 18] = [
    ("mono", ChannelPosition::Mono),
    ("front-left", ChannelPosition::FrontLeft),
    ("front-right", ChannelPosition::FrontRight),
    ("front-center", ChannelPosition::FrontCenter),
    ("rear-center", ChannelPosition::RearCenter),
    ("rear-left", ChannelPosition::RearLeft),
    ("rear-right", ChannelPosition::RearRight),
    ("lfe", ChannelPosition::Lfe),
    ("front-left-of-center", ChannelPosition::FrontLeftOfCenter),
    ("front-right-of-center", ChannelPosition::FrontRightOfCenter),
    ("side-left", ChannelPosition::SideLeft),
    ("side-right", ChannelPosition::SideRight),
    ("top-center", ChannelPosition::TopCenter),
    ("top-front-left", ChannelPosition::TopFrontLeft),
    ("top-front-right", ChannelPosition::TopFrontRight),
    ("top-front-center", ChannelPosition::TopFrontCenter),
    ("top-rear-left", ChannelPosition::TopRearLeft),
    ("top-rear-right", ChannelPosition::TopRearRight),
];

fn prop(f: &FormatInfo, key: &CStr) -> Option<String> {
    let v = f.props.get_bytes(key)?;
    Some(String::from_utf8_lossy(v.strip_suffix(&[0]).unwrap_or(v)).into_owned())
}

/// Die Werte sind JSON: `"s16le"`, `48000`, `[44100, 48000]` oder `{"min": …}`. Gebraucht wird die erste Angabe.
fn first_text(json: &str) -> &str {
    json.split('"').nth(1).unwrap_or("")
}

fn first_number(json: &str) -> Option<u32> {
    json.split(|c: char| !c.is_ascii_digit())
        .find(|s| !s.is_empty())?
        .parse()
        .ok()
}

/// So ordnet PulseAudio Kanäle an, wenn niemand etwas dazu sagt.
pub fn usual_map(channels: u8) -> ChannelMap {
    use ChannelPosition::*;
    let all = match channels {
        1 => vec![Mono],
        3 => vec![FrontLeft, FrontRight, FrontCenter],
        5 => vec![FrontLeft, FrontRight, FrontCenter, RearLeft, RearRight],
        n => [
            FrontLeft,
            FrontRight,
            RearLeft,
            RearRight,
            FrontCenter,
            Lfe,
            SideLeft,
            SideRight,
        ]
        .into_iter()
        .chain(std::iter::repeat(Aux0))
        .take(n as usize)
        .collect(),
    };
    ChannelMap::new(all)
}

pub fn valid(spec: &SampleSpec) -> bool {
    spec.format != SampleFormat::Invalid
        && (1..=32).contains(&spec.channels)
        && (1_000..=768_000).contains(&spec.sample_rate)
}

fn from_info(f: &FormatInfo) -> Option<(SampleSpec, ChannelMap)> {
    if f.encoding != FormatEncoding::Pcm {
        return None;
    }
    let format = match prop(f, c"format.sample_format") {
        Some(p) => FORMATS.iter().find(|(n, _)| n.eq_ignore_ascii_case(first_text(&p)))?.1,
        None => SampleFormat::Float32Le,
    };
    let sample_rate = prop(f, c"format.rate").and_then(|p| first_number(&p)).unwrap_or(RATE);
    let channels = prop(f, c"format.channels")
        .and_then(|p| first_number(&p))
        .unwrap_or(2)
        .min(255) as u8;
    let spec = SampleSpec {
        format,
        channels,
        sample_rate,
    };
    if !valid(&spec) {
        return None;
    }
    let named: Option<Vec<_>> = prop(f, c"format.channel_map").and_then(|p| {
        first_text(&p)
            .split(',')
            .map(|n| Some(POSITIONS.iter().find(|(p, _)| *p == n.trim())?.1))
            .collect()
    });
    let map = named.filter(|m| m.len() == channels as usize).map(ChannelMap::new);
    Some((spec, map.unwrap_or_else(|| usual_map(channels))))
}

/// Was gespielt wird. None: nichts davon geht (z. B. nur AC3).
pub fn choose(p: &PlaybackStreamParams) -> Option<(SampleSpec, ChannelMap)> {
    let (mut spec, mut map) = if valid(&p.sample_spec) {
        (p.sample_spec, p.channel_map)
    } else {
        p.formats.iter().find_map(from_info)?
    };
    let StreamFlags {
        fix_format,
        fix_rate,
        fix_channels,
        ..
    } = p.flags;
    if fix_format {
        spec.format = SampleFormat::Float32Le;
    }
    if fix_rate {
        spec.sample_rate = RATE;
    }
    if fix_channels {
        spec.channels = 2;
        map = ChannelMap::stereo();
    }
    if map.num_channels() != spec.channels {
        map = usual_map(spec.channels);
    }
    Some((spec, map))
}

pub fn info(spec: &SampleSpec, map: &ChannelMap) -> FormatInfo {
    let mut f = FormatInfo::new(FormatEncoding::Pcm);
    let mut set = |k: &CStr, v: String| {
        f.props
            .set_bytes(k, CString::new(v).unwrap_or_default().as_bytes_with_nul())
    };
    let name = FORMATS
        .iter()
        .find(|(_, f)| *f == spec.format)
        .map_or("s16le", |(n, _)| n);
    set(c"format.sample_format", format!("\"{name}\""));
    set(c"format.rate", spec.sample_rate.to_string());
    set(c"format.channels", spec.channels.to_string());
    let names: Option<Vec<_>> = map
        .into_iter()
        .map(|p| Some(POSITIONS.iter().find(|(_, q)| *q == p)?.0))
        .collect();
    if let Some(names) = names {
        set(c"format.channel_map", format!("\"{}\"", names.join(",")));
    }
    f
}

/// Offene Angaben (-1) füllen und unmögliche geradebiegen, wie PulseAudio.
pub fn buffer(mut a: BufferAttr, spec: &SampleSpec, burst: usize) -> BufferAttr {
    let frame = convert::frame_size(spec) as u64;
    let bytes = |ms: u64| spec.sample_rate as u64 * ms / 1000 * frame;
    let whole = |v: u64| (v / frame * frame) as u32;
    const MOST: u64 = 4 << 20;
    let given = |v: u32, other: u64| if v == u32::MAX { other } else { v as u64 };
    let max = given(a.max_length, MOST).clamp(frame * 4, MOST);
    let minreq = given(a.minimum_request_length, bytes(20)).clamp(frame, max / 4);
    let least = minreq + (burst as u64 * 2 * spec.sample_rate as u64 / RATE as u64) * frame;
    let target = given(a.target_length, bytes(2000)).max(least).max(minreq * 2).min(max);
    let prebuf = given(a.pre_buffering, target).min(target + frame - minreq);
    a.max_length = whole(max);
    a.target_length = whole(target);
    a.minimum_request_length = whole(minreq);
    a.pre_buffering = whole(prebuf);
    a
}

#[cfg(test)]
mod tests {
    use super::*;

    fn asked(props: &[(&CStr, &CStr)]) -> PlaybackStreamParams {
        let mut f = FormatInfo::new(FormatEncoding::Pcm);
        props
            .iter()
            .for_each(|(k, v)| f.props.set_bytes(k, v.to_bytes_with_nul()));
        let spec = SampleSpec {
            format: SampleFormat::Invalid,
            channels: 0,
            sample_rate: 0,
        };
        PlaybackStreamParams {
            sample_spec: spec,
            formats: vec![FormatInfo::new(FormatEncoding::Ac3Iec61937), f],
            ..Default::default()
        }
    }

    #[test]
    fn reads_the_new_format_list() {
        let p = asked(&[
            (c"format.sample_format", c"\"s16le\""),
            (c"format.rate", c"[ 44100, 48000 ]"),
            (c"format.channels", c"3"),
            (c"format.channel_map", c"\"front-left,front-right,lfe\""),
        ]);
        let (spec, map) = choose(&p).unwrap();
        assert_eq!(
            (spec.format, spec.channels, spec.sample_rate),
            (SampleFormat::S16Le, 3, 44_100)
        );
        assert_eq!(map.into_iter().last(), Some(ChannelPosition::Lfe));
        // und schreibt sie so zurück, dass sie wieder dasselbe ergibt
        assert_eq!(from_info(&info(&spec, &map)), Some((spec, map)));
    }

    #[test]
    fn nonsense_is_refused_or_replaced() {
        assert!(choose(&asked(&[(c"format.sample_format", c"\"mp3\"")])).is_none());
        assert!(choose(&asked(&[(c"format.rate", c"5")])).is_none());
        assert_eq!(
            choose(&asked(&[(c"format.channel_map", c"\"moon,sun\"")])).unwrap().1,
            ChannelMap::stereo()
        );
    }

    #[test]
    fn buffer_is_always_possible() {
        let spec = SampleSpec {
            format: SampleFormat::S16Le,
            channels: 2,
            sample_rate: 48_000,
        };
        let a = buffer(BufferAttr::default(), &spec, 960);
        assert_eq!((a.target_length, a.minimum_request_length), (384_000, 3_840));
        assert!(a.pre_buffering <= a.target_length);
        for v in [0, 1, 5, 4_000, u32::MAX - 1] {
            let a = BufferAttr {
                max_length: v,
                target_length: v,
                pre_buffering: v,
                minimum_request_length: v,
                fragment_size: v,
            };
            let a = buffer(a, &spec, 960);
            assert!(
                a.minimum_request_length >= 4 && a.minimum_request_length <= a.target_length,
                "{v}: {a:?}"
            );
            assert!(
                a.pre_buffering <= a.target_length && a.target_length <= a.max_length,
                "{v}: {a:?}"
            );
        }
    }
}
