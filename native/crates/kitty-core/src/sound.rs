//! JNI-Seite des Tons: ein globaler Server, Rückmeldungen an art.faeartz.kittylauncher.sound.LinuxSound.

use std::sync::Mutex;

use jni::objects::{GlobalRef, JClass, JObject, JString, JValue};
use jni::sys::jboolean;
use jni::{JNIEnv, JavaVM};
use kitty_sound::{Host, Server};

static SERVER: Mutex<Option<Server>> = Mutex::new(None);

struct JavaHost {
    vm: JavaVM,
    host: GlobalRef,
}

impl Host for JavaHost {
    fn audible(&self, on: bool) {
        let Ok(mut env) = self.vm.attach_current_thread_permanently() else {
            return;
        };
        if env
            .call_method(&self.host, "audible", "(Z)V", &[JValue::Bool(on as u8)])
            .is_err()
        {
            let _ = env.exception_describe();
            let _ = env.exception_clear();
        }
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_soundStart<'l>(
    mut env: JNIEnv<'l>,
    _c: JClass<'l>,
    socket: JString<'l>,
    host: JObject<'l>,
) -> jboolean {
    let mut slot = SERVER.lock().unwrap_or_else(|e| e.into_inner());
    if slot.is_some() {
        return 1;
    }
    let Ok(socket) = env.get_string(&socket).map(String::from) else {
        return 0;
    };
    let (Ok(vm), Ok(host)) = (env.get_java_vm(), env.new_global_ref(host)) else {
        return 0;
    };
    let host = Box::new(JavaHost { vm, host });
    #[cfg(target_os = "android")]
    let started = Server::start_on_phone(socket.into(), host);
    #[cfg(not(target_os = "android"))]
    let started = Server::start(socket.into(), host, || Box::new(kitty_sound::Timed::new(|_| {})));
    *slot = started.ok();
    slot.is_some() as jboolean
}

/// Wartet, bis der Ton-Thread fertig ist; der ruft dabei noch `audible(false)`.
#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_soundStop<'l>(_e: JNIEnv<'l>, _c: JClass<'l>) {
    let server = SERVER.lock().unwrap_or_else(|e| e.into_inner()).take();
    drop(server);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_soundSilence<'l>(
    _e: JNIEnv<'l>,
    _c: JClass<'l>,
    on: jboolean,
) {
    if let Some(s) = SERVER.lock().unwrap_or_else(|e| e.into_inner()).as_ref() {
        s.silence(on != 0);
    }
}
