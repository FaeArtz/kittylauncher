//! Spricht mit dem Server wie ein Programm im Gast, über den echten Socket.

use std::ffi::CString;
use std::io::{BufReader, Read, Write};
use std::os::unix::net::UnixStream;
use std::path::Path;
use std::sync::mpsc::{Receiver, channel};
use std::time::Duration;

use kitty_sound::{Host, Server, Timed};
use pulseaudio::protocol::stream::BufferAttr;
use pulseaudio::protocol::*;

struct Tell(std::sync::mpsc::Sender<bool>);
impl Host for Tell {
    fn audible(&self, on: bool) {
        let _ = self.0.send(on);
    }
}

struct App {
    out: UnixStream,
    input: BufReader<UnixStream>,
}

impl App {
    fn connect(socket: &Path) -> Self {
        let out = UnixStream::connect(socket).unwrap();
        out.set_read_timeout(Some(Duration::from_secs(5))).unwrap();
        let mut a = Self {
            input: BufReader::new(out.try_clone().unwrap()),
            out,
        };
        let auth = AuthParams {
            version: MAX_VERSION,
            supports_shm: true,
            supports_memfd: true,
            cookie: vec![0; 256],
        };
        a.send(1, Command::Auth(auth));
        let r: AuthReply = a.reply(1);
        assert!(!r.use_shm && !r.use_memfd);
        a.send(2, Command::SetClientName(Props::new()));
        let _: SetClientNameReply = a.reply(2);
        a
    }

    fn send(&mut self, seq: u32, c: Command) {
        write_command_message(&mut self.out, seq, &c, MAX_VERSION).unwrap();
    }

    fn reply<T: CommandReply>(&mut self, seq: u32) -> T {
        let (s, r) = read_reply_message(&mut self.input, MAX_VERSION).unwrap();
        assert_eq!(s, seq);
        r
    }

    fn command(&mut self) -> (u32, Command) {
        // Ganz lesen: hinter einer Antwort stehen Werte, die hier nicht interessieren
        let d = read_descriptor(&mut self.input).unwrap();
        let mut body = vec![0; d.length as usize];
        self.input.read_exact(&mut body).unwrap();
        Command::read_tag_prefixed(&mut &body[..], MAX_VERSION).unwrap()
    }

    fn play(&mut self, seq: u32) -> CreatePlaybackStreamReply {
        let p = PlaybackStreamParams {
            sample_spec: SampleSpec {
                format: SampleFormat::S16Le,
                channels: 1,
                sample_rate: 48_000,
            },
            channel_map: ChannelMap::mono(),
            buffer_attr: BufferAttr {
                pre_buffering: 960,
                target_length: 9_600,
                ..Default::default()
            },
            ..Default::default()
        };
        self.send(seq, Command::CreatePlaybackStream(p));
        self.reply(seq)
    }
}

fn server(dir: &Path) -> (Server, std::path::PathBuf, Receiver<bool>, Receiver<Vec<f32>>) {
    let socket = dir.join("pulse/native");
    let ((tell, told), (put, played)) = (channel(), channel());
    let out = move || Box::new(Timed::new(move |s| drop(put.send(s.to_vec())))) as Box<dyn kitty_sound::Output>;
    (
        Server::start(socket.clone(), Box::new(Tell(tell)), out).unwrap(),
        socket,
        told,
        played,
    )
}

#[test]
fn plays_and_reports_the_end() {
    let dir = tempfile::tempdir().unwrap();
    let (server, socket, told, played) = server(dir.path());
    let mut a = App::connect(&socket);
    let s = a.play(3);
    assert!(s.requested_bytes >= 9_600);
    let pcm: Vec<u8> = std::iter::repeat_n(16384i16.to_le_bytes(), 4_800).flatten().collect();
    write_memblock(&mut a.out, s.channel, &pcm, 0).unwrap();
    a.send(4, Command::DrainPlaybackStream(s.channel));
    let mut seen = Vec::new();
    loop {
        match a.command() {
            (4, Command::Reply) => break,
            (_, c) => seen.push(c.tag()),
        }
    }
    assert!(
        seen.contains(&CommandTag::Started) && seen.contains(&CommandTag::Request),
        "{seen:?}"
    );
    let all: Vec<f32> = played.try_iter().flatten().collect();
    assert_eq!(all.iter().filter(|v| **v == 0.5).count(), 2 * 4_800);
    assert!(told.recv_timeout(Duration::from_secs(1)).unwrap());
    drop(server);
    assert!(!told.recv_timeout(Duration::from_secs(1)).unwrap());
    assert!(!socket.exists());
}

#[test]
fn nobody_touches_foreign_streams_and_there_is_no_microphone() {
    let dir = tempfile::tempdir().unwrap();
    let (_server, socket, ..) = server(dir.path());
    let (mut a, mut b) = (App::connect(&socket), App::connect(&socket));
    let s = a.play(3);
    b.send(3, Command::DeletePlaybackStream(s.channel));
    assert_eq!(b.command().1, Command::Error(PulseError::NoEntity));
    let rec = RecordStreamParams {
        sample_spec: s.sample_spec,
        channel_map: s.channel_map,
        source_index: None,
        source_name: Some(CString::from(DEFAULT_SOURCE)),
        ..Default::default()
    };
    b.send(4, Command::CreateRecordStream(rec));
    assert_eq!(b.command(), (4, Command::Error(PulseError::NoEntity)));
    // Geht das Programm, geht sein Strom mit
    drop(a);
    std::thread::sleep(Duration::from_millis(100));
    b.send(5, Command::GetSinkInputInfoList);
    assert_eq!(b.reply::<SinkInputInfoList>(5), vec![]);
}

#[test]
fn garbage_only_costs_the_one_who_sent_it() {
    let dir = tempfile::tempdir().unwrap();
    let (_server, socket, ..) = server(dir.path());
    let mut good = App::connect(&socket);
    // Zu groß, ohne Anmeldung, nur Müll
    let mut huge = UnixStream::connect(&socket).unwrap();
    huge.write_all(&[0xFF; 64]).unwrap();
    let mut early = UnixStream::connect(&socket).unwrap();
    write_command_message(&mut early, 1, &Command::GetServerInfo, MAX_VERSION).unwrap();
    for s in [&huge, &early] {
        s.set_read_timeout(Some(Duration::from_secs(5))).unwrap();
        assert!(matches!((&mut &*s).read(&mut [0; 8]), Ok(0) | Err(_)));
    }
    // Müll nach der Anmeldung: Fehler mit der richtigen Nummer, die Verbindung bleibt
    let mut seed = 1u32;
    for len in 0..200u32 {
        let mut body: Vec<u8> = (0..len)
            .map(|_| {
                seed = seed.wrapping_mul(1_664_525).wrapping_add(1_013_904_223);
                (seed >> 24) as u8
            })
            .collect();
        if len >= 10 {
            body[..10].copy_from_slice(&[b'L', 0, 0, 0, (seed >> 16) as u8 % 104, b'L', 0, 0, 9, len as u8]);
            body[4] = body[4].max(3);
        }
        let d = Descriptor {
            length: len,
            channel: u32::MAX,
            offset: 0,
            flags: DescriptorFlags::empty(),
        };
        write_descriptor(&mut good.out, &d).unwrap();
        good.out.write_all(&body).unwrap();
    }
    good.send(7777, Command::Stat);
    while !matches!(good.command(), (7777, Command::Reply)) {}
}
