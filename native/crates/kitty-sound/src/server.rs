//! PulseAudio-Protokoll. Ein Thread, `poll` über alle Verbindungen; gemischt wird im Thread der Ausgabe.

use std::collections::BTreeMap;
use std::ffi::{CStr, CString};
use std::io::{self, Cursor, Read, Write};
use std::os::fd::AsRawFd;
use std::os::unix::net::{UnixListener, UnixStream};
use std::sync::Arc;
use std::sync::atomic::Ordering;
use std::time::{Duration, Instant, SystemTime};

use pulseaudio::protocol::port_info::{PortAvailable, PortDirection, PortInfo, PortType};
use pulseaudio::protocol::props::PropsUpdateMode;
use pulseaudio::protocol::{self as pa, *};

use crate::convert::{self, RATE};
use crate::mixer::{Event, Mixer, Stream};
use crate::{Host, Output, Shared, Timed, formats};

const SINK: &CStr = c"phone";
/// So lange nach dem letzten Ton bleibt die Ausgabe offen.
const IDLE: Duration = Duration::from_secs(3);
/// Größte Nachricht, wie bei PulseAudio.
const MAX_MESSAGE: usize = 16 << 20;
/// Liest ein Programm seine Antworten nicht, fliegt es raus, bevor der Speicher volläuft.
const MAX_BACKLOG: usize = 4 << 20;
const MAX_SAMPLES: usize = 16 << 20;
const MAX_STREAMS: usize = 256;

struct Client {
    socket: UnixStream,
    input: Vec<u8>,
    output: Vec<u8>,
    version: u16,
    props: Props,
    mask: SubscriptionMask,
    gone: bool,
}

/// Ein Klang, den Programme hochladen und später nur noch beim Namen nennen (Hinweistöne von GTK).
struct Sample {
    name: CString,
    spec: SampleSpec,
    map: ChannelMap,
    props: Props,
    data: Vec<u8>,
}

struct Server {
    shared: Arc<Shared>,
    clients: BTreeMap<u32, Client>,
    next: u32,
    uploads: BTreeMap<u32, (u32, usize, Sample)>,
    samples: BTreeMap<u32, Sample>,
    /// Zu Ende gespielt, aber noch auf dem Weg zum Ohr: wann wem was zu melden ist.
    drains: Vec<(Instant, u32, u32)>,
}

type Answer = Result<(), PulseError>;

pub fn run(
    listener: UnixListener,
    woken: UnixStream,
    shared: Arc<Shared>,
    mut output: Box<dyn Output>,
    host: Box<dyn Host>,
) {
    let mut s = Server {
        shared,
        clients: BTreeMap::new(),
        next: 1,
        uploads: BTreeMap::new(),
        samples: BTreeMap::new(),
        drains: Vec::new(),
    };
    let mut spare = Timed::new(|_| {});
    // None: aus, Some(true): Ersatz ohne Ton
    let mut running: Option<bool> = None;
    let mut audible = false;
    let mut buf = vec![0u8; 64 << 10];
    while !s.shared.stop.load(Ordering::Relaxed) {
        let idle = s.shared.mixer().last_active.elapsed();
        if running == Some(false) && output.broken() {
            output.stop();
            running = None;
        }
        if idle < IDLE && running.is_none() {
            running = Some(!output.start(&s.shared));
            if running == Some(true) {
                spare.start(&s.shared);
            }
        } else if idle >= IDLE && running.is_some() {
            output.stop();
            spare.stop();
            running = None;
        }
        let tick = match running {
            Some(true) => spare.tick(),
            Some(false) => output.tick(),
            None => None,
        };
        s.events();
        let now_audible = running.is_some() && s.shared.mixer().audible();
        if now_audible != audible {
            audible = now_audible;
            host.audible(audible);
        }

        let mut wait = tick.unwrap_or(Duration::from_secs(3600));
        if running.is_some() {
            wait = wait.min(IDLE.saturating_sub(idle) + Duration::from_millis(1));
        }
        if let Some((at, ..)) = s.drains.iter().min() {
            wait = wait.min(at.saturating_duration_since(Instant::now()) + Duration::from_millis(1));
        }
        let ids: Vec<u32> = s.clients.keys().copied().collect();
        let read = |fd| libc::pollfd {
            fd,
            events: libc::POLLIN,
            revents: 0,
        };
        let mut fds = vec![read(listener.as_raw_fd()), read(woken.as_raw_fd())];
        fds.extend(s.clients.values().map(|c| {
            let mut p = read(c.socket.as_raw_fd());
            if !c.output.is_empty() {
                p.events |= libc::POLLOUT;
            }
            p
        }));
        // SAFETY: fds lebt über den Aufruf hinaus, die Länge stimmt.
        unsafe {
            libc::poll(
                fds.as_mut_ptr(),
                fds.len() as libc::nfds_t,
                wait.as_millis().min(3_600_000) as i32,
            )
        };

        if fds[1].revents != 0 {
            while matches!((&woken).read(&mut buf), Ok(n) if n == buf.len()) {}
        }
        if fds[0].revents != 0
            && let Ok((socket, _)) = listener.accept()
            && socket.set_nonblocking(true).is_ok()
        {
            let id = s.id();
            s.clients.insert(
                id,
                Client {
                    socket,
                    input: Vec::new(),
                    output: Vec::new(),
                    version: 0,
                    props: Props::new(),
                    mask: SubscriptionMask::empty(),
                    gone: false,
                },
            );
            s.notify(SubscriptionEventFacility::Client, SubscriptionEventType::New, id);
        }
        for (id, fd) in ids.iter().zip(&fds[2..]) {
            if fd.revents & !libc::POLLOUT != 0 {
                s.receive(*id, &mut buf);
            }
        }
        s.events();
        s.requests();
        s.send();
    }
    output.stop();
    if audible {
        host.audible(false);
    }
}

impl Server {
    fn id(&mut self) -> u32 {
        self.next = self.next.wrapping_add(1).clamp(1, u32::MAX - 1);
        self.next
    }

    fn receive(&mut self, id: u32, buf: &mut [u8]) {
        let Some(c) = self.clients.get_mut(&id) else { return };
        match (&c.socket).read(buf) {
            Ok(0) => c.gone = true,
            Ok(n) => c.input.extend_from_slice(&buf[..n]),
            Err(e) if e.kind() == io::ErrorKind::WouldBlock || e.kind() == io::ErrorKind::Interrupted => {}
            Err(_) => c.gone = true,
        }
        let input = std::mem::take(&mut c.input);
        let mut at = 0;
        while let Some(head) = input.get(at..at + DESCRIPTOR_SIZE) {
            let word = |i: usize| u32::from_be_bytes(head[i * 4..][..4].try_into().unwrap());
            let (len, channel) = (word(0) as usize, word(1));
            if len > MAX_MESSAGE {
                self.kick(id);
                return;
            }
            let Some(body) = input.get(at + DESCRIPTOR_SIZE..at + DESCRIPTOR_SIZE + len) else {
                break;
            };
            at += DESCRIPTOR_SIZE + len;
            if channel == u32::MAX {
                self.command(id, body);
            } else {
                let offset = ((word(2) as u64) << 32 | word(3) as u64) as i64;
                self.data(id, channel, offset, word(4) & 0xFF, body);
            }
        }
        if let Some(c) = self.clients.get_mut(&id) {
            c.input = input[at..].to_vec();
        }
    }

    fn kick(&mut self, id: u32) {
        if let Some(c) = self.clients.get_mut(&id) {
            c.gone = true;
        }
    }

    fn data(&mut self, id: u32, channel: u32, offset: i64, seek: u32, body: &[u8]) {
        if let Some((owner, length, sample)) = self.uploads.get_mut(&channel) {
            if *owner == id {
                let left = *length - sample.data.len();
                sample.data.extend_from_slice(&body[..body.len().min(left)]);
            }
            return;
        }
        let mut m = self.shared.mixer();
        let Some(s) = m.streams.get_mut(&channel).filter(|s| s.client == Some(id)) else {
            return;
        };
        let fits = s.write(seek, offset, body);
        m.touch();
        drop(m);
        if !fits {
            self.tell(id, Command::Overflow(channel));
        }
    }

    fn command(&mut self, id: u32, body: &[u8]) {
        let Some(c) = self.clients.get_mut(&id) else { return };
        // Vor der Anmeldung ist die Version 0; gelesen wird die Anmeldung immer gleich
        let version = if c.version == 0 { MAX_VERSION } else { c.version };
        let (seq, result) = match Command::read_tag_prefixed(&mut Cursor::new(body), version) {
            Ok((_, cmd)) if c.version == 0 && !matches!(cmd, Command::Auth(_)) => {
                c.gone = true;
                return;
            }
            Ok((seq, cmd)) => (seq, self.answer(id, seq, cmd)),
            Err(ProtocolError::Unimplemented(seq, _)) => (seq, Err(PulseError::NotSupported)),
            Err(_) => {
                // Unverständlich: die Nummer steht trotzdem an fester Stelle (Typ, Befehl, Typ, Nummer)
                let seq = body
                    .get(6..10)
                    .map_or(u32::MAX, |b| u32::from_be_bytes(b.try_into().unwrap()));
                (seq, Err(PulseError::Protocol))
            }
        };
        if let (Err(e), Some(c)) = (result, self.clients.get_mut(&id)) {
            let _ = write_error(&mut c.output, seq, &e);
        }
    }

    fn reply<R: CommandReply>(&mut self, id: u32, seq: u32, r: &R) -> Answer {
        let c = self.clients.get_mut(&id).ok_or(PulseError::Internal)?;
        write_reply_message(&mut c.output, seq, r, c.version).map_err(|_| PulseError::Internal)
    }

    fn ack(&mut self, id: u32, seq: u32) -> Answer {
        if let Some(c) = self.clients.get_mut(&id) {
            let _ = write_ack_message(&mut c.output, seq);
        }
        Ok(())
    }

    fn tell(&mut self, id: u32, cmd: Command) {
        if let Some(c) = self.clients.get_mut(&id) {
            let _ = write_command_message(&mut c.output, u32::MAX, &cmd, c.version);
        }
    }

    /// An alle, die solche Änderungen sehen wollen (Lautstärkeregler).
    fn notify(&mut self, event_facility: SubscriptionEventFacility, event_type: SubscriptionEventType, index: u32) {
        let bit = SubscriptionMask::from_bits_truncate(1 << event_facility as u32);
        let event = SubscriptionEvent {
            event_facility,
            event_type,
            index: Some(index),
        };
        for c in self.clients.values_mut().filter(|c| c.mask.contains(bit)) {
            let _ = write_command_message(&mut c.output, u32::MAX, &Command::SubscribeEvent(event), c.version);
        }
    }

    fn changed(&mut self, index: u32) {
        self.notify(
            SubscriptionEventFacility::SinkInput,
            SubscriptionEventType::Changed,
            index,
        );
    }

    /// Einen Strom ändern; `own`: nur den eigenen (Regler dürfen auch an fremde).
    fn stream<T>(
        &mut self,
        id: u32,
        channel: u32,
        own: bool,
        f: impl FnOnce(&mut Stream) -> T,
    ) -> Result<T, PulseError> {
        let mut m = self.shared.mixer();
        let s = m
            .streams
            .get_mut(&channel)
            .filter(|s| !own || s.client == Some(id))
            .ok_or(PulseError::NoEntity)?;
        let r = f(s);
        m.touch();
        Ok(r)
    }

    fn answer(&mut self, id: u32, seq: u32, cmd: Command) -> Answer {
        use SubscriptionEventFacility as On;
        use SubscriptionEventType as Is;
        match cmd {
            Command::Auth(p) => {
                if p.version < MIN_VERSION {
                    return Err(PulseError::Version);
                }
                let version = p.version.min(MAX_VERSION);
                self.clients.get_mut(&id).ok_or(PulseError::Internal)?.version = version;
                // Kein gemeinsamer Speicher: Android hat kein System-V-IPC, und der Socket reicht für Ton
                self.reply(
                    id,
                    seq,
                    &AuthReply {
                        version,
                        use_memfd: false,
                        use_shm: false,
                    },
                )
            }
            Command::SetClientName(props) => {
                self.client(id)?.props = props;
                self.reply(id, seq, &SetClientNameReply { client_id: id })
            }
            Command::UpdateClientProplist(p) => {
                merge(&mut self.client(id)?.props, p.mode, &p.props);
                self.ack(id, seq)
            }

            Command::CreatePlaybackStream(p) => self.create(id, seq, p),
            Command::DeletePlaybackStream(ch) => {
                self.stream(id, ch, true, |_| ())?;
                self.remove(ch);
                self.ack(id, seq)
            }
            Command::DrainPlaybackStream(ch) => {
                if self.stream(id, ch, true, |s| s.drain(seq))? {
                    Ok(())
                } else {
                    self.ack(id, seq)
                }
            }
            Command::CorkPlaybackStream(p) => {
                self.stream(id, p.channel, true, |s| s.cork(p.cork))?;
                self.changed(p.channel);
                self.ack(id, seq)
            }
            Command::FlushPlaybackStream(ch) => {
                self.stream(id, ch, true, Stream::flush)?;
                self.ack(id, seq)
            }
            Command::TriggerPlaybackStream(ch) => {
                self.stream(id, ch, true, Stream::trigger)?;
                self.ack(id, seq)
            }
            Command::PrebufPlaybackStream(ch) => {
                self.stream(id, ch, true, Stream::prebuffer)?;
                self.ack(id, seq)
            }
            Command::GetPlaybackLatency(p) => {
                let m = self.shared.mixer();
                let s = m
                    .streams
                    .get(&p.channel)
                    .filter(|s| s.client == Some(id))
                    .ok_or(PulseError::NoEntity)?;
                let ((write_offset, read_offset), (playing_for, underrun_for)) = (s.position(), s.playing_for());
                let r = PlaybackLatency {
                    sink_usec: m.latency().as_micros() as u64,
                    source_usec: 0,
                    playing: playing_for > 0 && !s.corked,
                    local_time: p.now,
                    remote_time: SystemTime::now(),
                    write_offset,
                    read_offset,
                    underrun_for,
                    playing_for,
                };
                drop(m);
                self.reply(id, seq, &r)
            }
            Command::SetPlaybackStreamBufferAttr(p) => {
                let burst = self.shared.mixer().burst;
                let buffer_attr = self.stream(id, p.index, true, |s| {
                    s.attr = formats::buffer(p.buffer_attr, &s.spec, burst);
                    s.attr
                })?;
                self.reply(
                    id,
                    seq,
                    &SetPlaybackStreamBufferAttrReply {
                        buffer_attr,
                        configured_sink_latency: 0,
                    },
                )
            }
            Command::UpdatePlaybackStreamSampleRate(p) => {
                if !(1_000..=768_000).contains(&p.sample_rate) {
                    return Err(PulseError::Invalid);
                }
                self.stream(id, p.index, true, |s| s.set_rate(p.sample_rate))?;
                self.changed(p.index);
                self.ack(id, seq)
            }
            Command::SetPlaybackStreamName(p) => {
                self.stream(id, p.index, true, |s| s.props.set(Prop::MediaName, &p.name))?;
                self.changed(p.index);
                self.ack(id, seq)
            }
            Command::UpdatePlaybackStreamProplist(p) => {
                self.stream(id, p.index, true, |s| merge(&mut s.props, p.mode, &p.props))?;
                self.changed(p.index);
                self.ack(id, seq)
            }

            Command::CreateUploadStream(p) => {
                let used: usize = self
                    .samples
                    .values()
                    .map(|s| s.data.len())
                    .chain(self.uploads.values().map(|u| u.1))
                    .sum();
                if !formats::valid(&p.sample_spec) || p.length == 0 {
                    return Err(PulseError::Invalid);
                }
                if used + p.length as usize > MAX_SAMPLES {
                    return Err(PulseError::TooLarge);
                }
                let name = p
                    .media_name
                    .or_else(|| text(&p.props, Prop::MediaName))
                    .ok_or(PulseError::Invalid)?;
                let ch = self.id();
                let s = Sample {
                    name,
                    spec: p.sample_spec,
                    map: p.channel_map,
                    props: p.props,
                    data: Vec::new(),
                };
                self.uploads.insert(ch, (id, p.length as usize, s));
                self.reply(
                    id,
                    seq,
                    &CreateUploadStreamReply {
                        channel: ch,
                        length: p.length,
                    },
                )
            }
            Command::FinishUploadStream(ch) | Command::DeleteUploadStream(ch) => {
                let mine = self.uploads.get(&ch).is_some_and(|u| u.0 == id);
                let (_, _, s) = self.uploads.remove(&ch).filter(|_| mine).ok_or(PulseError::NoEntity)?;
                if matches!(cmd, Command::FinishUploadStream(_)) {
                    self.samples.retain(|_, o| o.name != s.name);
                    self.samples.insert(ch, s);
                }
                self.ack(id, seq)
            }
            Command::PlaySample(p) => {
                let s = self
                    .samples
                    .values()
                    .find(|s| s.name == p.name)
                    .ok_or(PulseError::NoEntity)?;
                let mut attr = formats::buffer(Default::default(), &s.spec, 0);
                attr.max_length = MAX_SAMPLES as u32;
                attr.pre_buffering = 0;
                let mut props = s.props.clone();
                merge(&mut props, PropsUpdateMode::Replace, &p.props);
                let mut stream = Stream::new(None, s.spec, map_for(&s.spec, s.map), attr, props);
                stream.notice = true;
                if p.volume != u32::MAX {
                    stream.volume = ChannelVolume::empty();
                    stream.volume.push(Volume::from_u32_clamped(p.volume));
                }
                stream.write(0, 0, &s.data);
                let index = self.id();
                let mut m = self.shared.mixer();
                if m.streams.len() >= MAX_STREAMS {
                    return Err(PulseError::TooLarge);
                }
                m.streams.insert(index, stream);
                m.touch();
                drop(m);
                self.reply(id, seq, &LookupReply(index))
            }
            Command::RemoveSample(name) => {
                self.samples.retain(|_, s| s.name != name);
                self.ack(id, seq)
            }

            Command::GetServerInfo => self.reply(
                id,
                seq,
                &ServerInfo {
                    server_name: Some(c"kittylauncher".into()),
                    server_version: Some(c"17.0".into()),
                    user_name: Some(c"linux".into()),
                    host_name: Some(c"localhost".into()),
                    sample_spec: sink_spec(),
                    cookie: 0,
                    default_sink_name: Some(SINK.into()),
                    default_source_name: None,
                    channel_map: ChannelMap::stereo(),
                },
            ),
            Command::GetSinkInfo(GetSinkInfo { index, name }) => {
                if !is_sink(index, name.as_deref()) {
                    return Err(PulseError::NoEntity);
                }
                let r = sink(&self.shared.mixer());
                self.reply(id, seq, &r)
            }
            Command::GetSinkInfoList => {
                let r = vec![sink(&self.shared.mixer())];
                self.reply(id, seq, &r)
            }
            Command::LookupSink(name) => {
                if !is_sink(None, Some(&name)) {
                    return Err(PulseError::NoEntity);
                }
                self.reply(id, seq, &LookupReply(0))
            }
            Command::GetSinkInputInfo(index) => {
                let m = self.shared.mixer();
                let r = input(index, m.streams.get(&index).ok_or(PulseError::NoEntity)?, &m);
                drop(m);
                self.reply(id, seq, &r)
            }
            Command::GetSinkInputInfoList => {
                let m = self.shared.mixer();
                let r: Vec<_> = m.streams.iter().map(|(i, s)| input(*i, s, &m)).collect();
                drop(m);
                self.reply(id, seq, &r)
            }
            Command::GetClientInfo(index) => {
                let r = about(index, self.clients.get(&index).ok_or(PulseError::NoEntity)?);
                self.reply(id, seq, &r)
            }
            Command::GetClientInfoList => {
                let r: Vec<_> = self.clients.iter().map(|(i, c)| about(*i, c)).collect();
                self.reply(id, seq, &r)
            }
            Command::Stat => self.reply(id, seq, &StatInfo::default()),
            // Nichts zum Aufnehmen: das Mikrofon bekommt Linux nicht
            Command::GetSourceInfoList => self.reply(id, seq, &Vec::<SourceInfo>::new()),
            Command::GetSourceOutputInfoList => self.reply(id, seq, &Vec::<SourceOutputInfo>::new()),
            Command::GetCardInfoList => self.reply(id, seq, &Vec::<CardInfo>::new()),
            Command::GetModuleInfoList => self.reply(id, seq, &Vec::<ModuleInfo>::new()),
            Command::GetSampleInfoList => self.reply(id, seq, &Vec::<SampleInfo>::new()),
            Command::CreateRecordStream(_)
            | Command::GetSourceInfo(_)
            | Command::LookupSource(_)
            | Command::GetSourceOutputInfo(_)
            | Command::GetCardInfo(_)
            | Command::GetModuleInfo(_)
            | Command::GetSampleInfo(_) => Err(PulseError::NoEntity),

            Command::Subscribe(mask) => {
                self.client(id)?.mask = mask;
                self.ack(id, seq)
            }
            Command::SetSinkVolume(SetDeviceVolumeParams {
                device_index,
                device_name,
                volume,
            }) => {
                if !is_sink(device_index, device_name.as_deref()) {
                    return Err(PulseError::NoEntity);
                }
                self.shared.mixer().volume = volume;
                self.notify(On::Sink, Is::Changed, 0);
                self.ack(id, seq)
            }
            Command::SetSinkMute(SetDeviceMuteParams {
                device_index,
                device_name,
                mute,
            }) => {
                if !is_sink(device_index, device_name.as_deref()) {
                    return Err(PulseError::NoEntity);
                }
                self.shared.mixer().muted = mute;
                self.notify(On::Sink, Is::Changed, 0);
                self.ack(id, seq)
            }
            Command::SetSinkInputVolume(p) => {
                self.stream(id, p.index, false, |s| s.volume = p.volume)?;
                self.changed(p.index);
                self.ack(id, seq)
            }
            Command::SetSinkInputMute(p) => {
                self.stream(id, p.index, false, |s| s.muted = p.mute)?;
                self.changed(p.index);
                self.ack(id, seq)
            }
            Command::KillSinkInput(index) => {
                let owner = self.stream(id, index, false, |s| s.client)?;
                self.remove(index);
                if let Some(owner) = owner {
                    self.tell(owner, Command::PlaybackStreamKilled(index));
                }
                self.ack(id, seq)
            }
            Command::KillClient(index) => {
                self.kick(index);
                self.ack(id, seq)
            }
            // Es gibt nur einen Ausgang, da ist nichts umzustellen
            Command::SetDefaultSink(_)
            | Command::MoveSinkInput(_)
            | Command::SuspendSink(_)
            | Command::SetSinkPort(_) => self.ack(id, seq),
            Command::Extension(_) => Err(PulseError::NoExtension),
            Command::Exit => Err(PulseError::AccessDenied),
            _ => Err(PulseError::NotSupported),
        }
    }

    fn client(&mut self, id: u32) -> Result<&mut Client, PulseError> {
        self.clients.get_mut(&id).ok_or(PulseError::Internal)
    }

    fn create(&mut self, id: u32, seq: u32, p: PlaybackStreamParams) -> Answer {
        if !is_sink(p.sink_index, p.sink_name.as_deref()) {
            return Err(PulseError::NoEntity);
        }
        let (spec, map) = formats::choose(&p).ok_or(PulseError::NotSupported)?;
        let channel = self.id();
        let mut m = self.shared.mixer();
        if m.streams.len() >= MAX_STREAMS {
            return Err(PulseError::TooLarge);
        }
        let attr = formats::buffer(p.buffer_attr, &spec, m.burst);
        let role = text(&p.props, Prop::MediaRole);
        let mut s = Stream::new(Some(id), spec, map, attr, p.props);
        s.notice = role.is_some_and(|r| r.as_c_str() == c"event");
        s.corked = p.flags.start_corked;
        s.muted = p.flags.start_muted.unwrap_or(false);
        if let Some(v) = p.cvolume {
            s.volume = v;
        }
        let requested_bytes = s.request(m.burst).unwrap_or(0);
        let stream_latency = m.latency().as_micros() as u64;
        m.streams.insert(channel, s);
        m.touch();
        drop(m);
        self.reply(
            id,
            seq,
            &CreatePlaybackStreamReply {
                channel,
                stream_index: channel,
                requested_bytes,
                buffer_attr: attr,
                sample_spec: spec,
                channel_map: map,
                stream_latency,
                sink_index: 0,
                sink_name: Some(SINK.into()),
                suspended: false,
                format: formats::info(&spec, &map),
            },
        )?;
        self.notify(
            SubscriptionEventFacility::SinkInput,
            SubscriptionEventType::New,
            channel,
        );
        Ok(())
    }

    fn remove(&mut self, channel: u32) {
        if self.shared.mixer().streams.remove(&channel).is_some() {
            self.notify(
                SubscriptionEventFacility::SinkInput,
                SubscriptionEventType::Removed,
                channel,
            );
        }
    }

    /// Was beim Mischen passiert ist, an die Programme weitergeben.
    fn events(&mut self) {
        let events: Vec<_> = {
            let mut m = self.shared.mixer();
            let events = std::mem::take(&mut m.events);
            events
                .into_iter()
                .filter_map(|(ch, e)| Some((m.streams.get(&ch)?.client?, ch, e)))
                .collect()
        };
        for (client, channel, e) in events {
            match e {
                Event::Started => self.tell(client, Command::Started(channel)),
                Event::Underflow(offset) => self.tell(client, Command::Underflow(Underflow { channel, offset })),
                Event::Drained(seq, at) => self.drains.push((at, client, seq)),
            }
        }
        let now = Instant::now();
        let (due, later) = std::mem::take(&mut self.drains).into_iter().partition(|d| d.0 <= now);
        self.drains = later;
        for (_, client, seq) in due {
            let _ = self.ack(client, seq);
        }
    }

    fn requests(&mut self) {
        let mut all = Vec::new();
        {
            let mut m = self.shared.mixer();
            let burst = m.burst;
            for (ch, s) in &mut m.streams {
                if let (Some(c), Some(length)) = (s.client, s.request(burst)) {
                    all.push((c, pa::Request { channel: *ch, length }));
                }
            }
        }
        for (c, r) in all {
            self.tell(c, Command::Request(r));
        }
    }

    fn send(&mut self) {
        for c in self.clients.values_mut() {
            while !c.output.is_empty() {
                match (&c.socket).write(&c.output) {
                    Ok(n) if n > 0 => drop(c.output.drain(..n)),
                    Err(e) if e.kind() == io::ErrorKind::Interrupted => {}
                    Err(e) if e.kind() == io::ErrorKind::WouldBlock => break,
                    _ => {
                        c.gone = true;
                        break;
                    }
                }
            }
            c.gone |= c.output.len() > MAX_BACKLOG;
        }
        let gone: Vec<u32> = self.clients.iter().filter(|(_, c)| c.gone).map(|(i, _)| *i).collect();
        for id in gone {
            self.clients.remove(&id);
            self.uploads.retain(|_, u| u.0 != id);
            self.drains.retain(|d| d.1 != id);
            let own: Vec<u32> = self
                .shared
                .mixer()
                .streams
                .iter()
                .filter(|(_, s)| s.client == Some(id))
                .map(|(i, _)| *i)
                .collect();
            own.into_iter().for_each(|ch| self.remove(ch));
            self.notify(SubscriptionEventFacility::Client, SubscriptionEventType::Removed, id);
        }
    }
}

fn is_sink(index: Option<u32>, name: Option<&CStr>) -> bool {
    match (index, name) {
        (Some(i), _) => i == 0,
        (None, Some(n)) => n == SINK || n == DEFAULT_SINK || n.is_empty(),
        (None, None) => true,
    }
}

fn text(props: &Props, key: Prop) -> Option<CString> {
    CStr::from_bytes_until_nul(props.get(key)?).ok().map(Into::into)
}

fn merge(old: &mut Props, mode: PropsUpdateMode, new: &Props) {
    if mode == PropsUpdateMode::Set {
        *old = new.clone();
        return;
    }
    for (k, v) in new.iter() {
        if mode == PropsUpdateMode::Replace || old.get_bytes(k).is_none() {
            old.set_bytes(k, v);
        }
    }
}

fn map_for(spec: &SampleSpec, map: ChannelMap) -> ChannelMap {
    if map.num_channels() == spec.channels {
        map
    } else {
        formats::usual_map(spec.channels)
    }
}

fn sink_spec() -> SampleSpec {
    SampleSpec {
        format: SampleFormat::Float32Le,
        channels: 2,
        sample_rate: RATE,
    }
}

fn sink(m: &Mixer) -> SinkInfo {
    let busy = m.streams.values().any(|s| !s.corked);
    let mut props = Props::new();
    props.set(Prop::DeviceDescription, c"Phone");
    props.set(Prop::DeviceClass, c"sound");
    SinkInfo {
        index: 0,
        name: SINK.into(),
        description: Some(c"Phone".into()),
        props,
        state: if busy { SinkState::Running } else { SinkState::Idle },
        sample_spec: sink_spec(),
        channel_map: ChannelMap::stereo(),
        cvolume: m.volume,
        muted: m.muted,
        flags: SinkFlags::LATENCY | SinkFlags::DECIBEL_VOLUME,
        actual_latency: m.latency().as_micros() as u64,
        driver: Some(c"kittylauncher".into()),
        base_volume: Volume::NORM,
        volume_steps: Some(65_537),
        ports: vec![PortInfo {
            name: c"phone".into(),
            port_type: PortType::Speaker,
            description: Some(c"Phone".into()),
            dir: PortDirection::Output,
            priority: 100,
            available: PortAvailable::Unknown,
            availability_group: None,
        }],
        active_port: 0,
        formats: vec![FormatInfo::new(FormatEncoding::Pcm)],
        ..Default::default()
    }
}

fn input(index: u32, s: &Stream, m: &Mixer) -> SinkInputInfo {
    let bytes = s.spec.sample_rate as u64 * convert::frame_size(&s.spec) as u64;
    SinkInputInfo {
        index,
        name: text(&s.props, Prop::MediaName).unwrap_or_default(),
        owner_module_index: None,
        client_index: s.client,
        sink_index: 0,
        sample_spec: s.spec,
        channel_map: s.map,
        cvolume: s.volume,
        buffer_latency: s.buffered() as u64 * 1_000_000 / bytes.max(1),
        sink_latency: m.latency().as_micros() as u64,
        resample_method: None,
        driver: Some(c"kittylauncher".into()),
        props: s.props.clone(),
        muted: s.muted,
        corked: s.corked,
        has_volume: true,
        volume_writable: true,
        format: formats::info(&s.spec, &s.map),
    }
}

fn about(index: u32, c: &Client) -> ClientInfo {
    ClientInfo {
        index,
        name: text(&c.props, Prop::ApplicationName).unwrap_or_default(),
        owner_module_index: None,
        driver: Some(c"kittylauncher".into()),
        props: c.props.clone(),
    }
}
