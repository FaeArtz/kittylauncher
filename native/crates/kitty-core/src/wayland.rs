//! JNI-Seite des Compositors: ein globaler Compositor, Android-Surfaces als Ziel, Rückmeldungen an
//! art.faeartz.kittylauncher.linux.WaylandHost.

use std::sync::Mutex;

use jni::objects::{GlobalRef, JClass, JObject, JString, JValue};
use jni::sys::{jboolean, jdouble, jint};
use jni::{JNIEnv, JavaVM};
use kitty_compositor::{Command, Compositor, Config, Host};

static COMPOSITOR: Mutex<Option<Compositor>> = Mutex::new(None);

fn send(cmd: Command) {
    if let Some(c) = COMPOSITOR.lock().unwrap().as_ref() {
        c.send(cmd);
    }
}

/// Ruft Kotlin aus dem Compositor-Thread; der hängt dafür dauerhaft an der JVM.
struct JavaHost {
    vm: JavaVM,
    host: GlobalRef,
}

impl JavaHost {
    fn call(&self, method: &str, sig: &str, args: impl FnOnce(&mut JNIEnv) -> Vec<JObject<'static>>, id: u32) {
        let Ok(mut env) = self.vm.attach_current_thread_permanently() else {
            return;
        };
        let objs = args(&mut env);
        let mut jargs: Vec<JValue> = vec![JValue::Int(id as i32)];
        jargs.extend(objs.iter().map(JValue::Object));
        if env.call_method(&self.host, method, sig, &jargs).is_err() {
            let _ = env.exception_describe();
            let _ = env.exception_clear();
        }
        for o in objs {
            let _ = env.delete_local_ref(o);
        }
    }
}

fn strs(env: &mut JNIEnv, a: &str, b: &str) -> Vec<JObject<'static>> {
    let mut out = Vec::new();
    for s in [a, b] {
        // SAFETY: Lokale Referenz lebt bis delete_local_ref in call(); 'static nur, um sie dort halten zu können.
        if let Ok(js) = env.new_string(s) {
            out.push(unsafe { JObject::from_raw(js.into_raw()) });
        }
    }
    out
}

impl Host for JavaHost {
    fn window_opened(&self, id: u32, title: &str, app_id: &str) {
        self.call(
            "windowOpened",
            "(ILjava/lang/String;Ljava/lang/String;)V",
            |e| strs(e, title, app_id),
            id,
        );
    }
    fn window_changed(&self, id: u32, title: &str, app_id: &str) {
        self.call(
            "windowChanged",
            "(ILjava/lang/String;Ljava/lang/String;)V",
            |e| strs(e, title, app_id),
            id,
        );
    }
    fn window_closed(&self, id: u32) {
        self.call("windowClosed", "(I)V", |_| Vec::new(), id);
    }
    fn clipboard_changed(&self, text: &str) {
        // id 0: gehört zu keinem Fenster
        self.call(
            "clipboardChanged",
            "(ILjava/lang/String;)V",
            |e| {
                let mut v = strs(e, text, "");
                v.truncate(1);
                v
            },
            0,
        );
    }
}

#[cfg(target_os = "android")]
mod target {
    use kitty_compositor::Target;
    use kitty_compositor::blit::Dst;
    use ndk::hardware_buffer_format::HardwareBufferFormat;
    use ndk::native_window::NativeWindow;

    pub struct AndroidTarget {
        pub window: NativeWindow,
        pub size: (i32, i32),
    }

    impl Target for AndroidTarget {
        fn present(&mut self, draw: &mut dyn FnMut(&mut Dst)) -> bool {
            let (w, h) = self.size;
            if self
                .window
                .set_buffers_geometry(w, h, Some(HardwareBufferFormat::R8G8B8A8_UNORM))
                .is_err()
            {
                return false;
            }
            let Ok(mut buf) = self.window.lock(None) else {
                return false;
            };
            let (bw, bh, stride) = (buf.width() as i32, buf.height() as i32, buf.stride() * 4);
            let len = stride * bh as usize;
            // SAFETY: gesperrter Puffer, stride·height Bytes, bis der Guard fällt.
            let data = unsafe { std::slice::from_raw_parts_mut(buf.bits() as *mut u8, len) };
            draw(&mut Dst {
                data,
                stride,
                width: bw,
                height: bh,
            });
            true
        }
    }
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_waylandStart<'l>(
    mut env: JNIEnv<'l>,
    _c: JClass<'l>,
    socket: JString<'l>,
    xkb_root: JString<'l>,
    scale: jint,
    width: jint,
    height: jint,
    layout: JString<'l>,
    host: JObject<'l>,
) -> jboolean {
    let mut slot = COMPOSITOR.lock().unwrap();
    if slot.is_some() {
        return 1;
    }
    let (Ok(socket), Ok(xkb_root), Ok(layout)) = (
        env.get_string(&socket),
        env.get_string(&xkb_root),
        env.get_string(&layout),
    ) else {
        return 0;
    };
    let (Ok(vm), Ok(host)) = (env.get_java_vm(), env.new_global_ref(host)) else {
        return 0;
    };
    let config = Config {
        socket: String::from(socket).into(),
        xkb_root: String::from(xkb_root).into(),
        scale,
        screen: (width, height),
        layout: layout.into(),
    };
    match Compositor::start(config, Box::new(JavaHost { vm, host })) {
        Ok(c) => {
            *slot = Some(c);
            1
        }
        Err(_) => 0,
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_waylandAttach<'l>(
    env: JNIEnv<'l>,
    _c: JClass<'l>,
    id: jint,
    surface: JObject<'l>,
    width: jint,
    height: jint,
) -> jboolean {
    #[cfg(target_os = "android")]
    {
        // SAFETY: gültige Surface aus SurfaceHolder; NativeWindow hält eine eigene Referenz.
        let Some(window) = (unsafe { ndk::native_window::NativeWindow::from_surface(env.get_raw(), surface.as_raw()) })
        else {
            return 0;
        };
        let target = target::AndroidTarget {
            window,
            size: (width, height),
        };
        send(Command::Attach {
            id: id as u32,
            target: Box::new(target),
            width,
            height,
        });
        1
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = (env, surface, id, width, height);
        0
    }
}

macro_rules! simple {
    ($name:ident ( $($arg:ident : $t:ty),* ) => $cmd:expr) => {
        #[unsafe(no_mangle)]
        pub extern "system" fn $name<'l>(_e: JNIEnv<'l>, _c: JClass<'l>, $($arg: $t),*) {
            send($cmd);
        }
    };
}

simple!(Java_art_faeartz_kittylauncher_Native_waylandResize(id: jint, w: jint, h: jint) => Command::Resize { id: id as u32, width: w, height: h });
simple!(Java_art_faeartz_kittylauncher_Native_waylandDetach(id: jint) => Command::Detach { id: id as u32 });
simple!(Java_art_faeartz_kittylauncher_Native_waylandClose(id: jint) => Command::Close { id: id as u32 });
simple!(Java_art_faeartz_kittylauncher_Native_waylandFocus(id: jint) => Command::Focus { id: (id > 0).then_some(id as u32) });
simple!(Java_art_faeartz_kittylauncher_Native_waylandKey(evdev: jint, pressed: jboolean) => Command::Key { evdev: evdev as u32, pressed: pressed != 0 });
simple!(Java_art_faeartz_kittylauncher_Native_waylandPointer(id: jint, x: jdouble, y: jdouble) => Command::PointerMotion { id: id as u32, x, y });
simple!(Java_art_faeartz_kittylauncher_Native_waylandButton(id: jint, button: jint, pressed: jboolean) => Command::PointerButton { id: id as u32, button: button as u32, pressed: pressed != 0 });
simple!(Java_art_faeartz_kittylauncher_Native_waylandScroll(dx: jdouble, dy: jdouble) => Command::Scroll { dx, dy });
simple!(Java_art_faeartz_kittylauncher_Native_waylandTouchDown(id: jint, slot: jint, x: jdouble, y: jdouble) => Command::TouchDown { id: id as u32, slot: slot as u32, x, y });
simple!(Java_art_faeartz_kittylauncher_Native_waylandTouchMotion(id: jint, slot: jint, x: jdouble, y: jdouble) => Command::TouchMotion { id: id as u32, slot: slot as u32, x, y });
simple!(Java_art_faeartz_kittylauncher_Native_waylandTouchUp(slot: jint) => Command::TouchUp { slot: slot as u32 });
simple!(Java_art_faeartz_kittylauncher_Native_waylandTouchFrame() => Command::TouchFrame);
simple!(Java_art_faeartz_kittylauncher_Native_waylandTouchCancel() => Command::TouchCancel);
simple!(Java_art_faeartz_kittylauncher_Native_waylandScale(scale: jint) => Command::SetScale(scale));

#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_waylandText<'l>(
    mut env: JNIEnv<'l>,
    _c: JClass<'l>,
    text: JString<'l>,
) {
    if let Ok(t) = env.get_string(&text) {
        send(Command::Text { text: t.into() });
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_waylandLayout<'l>(
    mut env: JNIEnv<'l>,
    _c: JClass<'l>,
    layout: JString<'l>,
) {
    if let Ok(l) = env.get_string(&layout) {
        send(Command::SetLayout(l.into()));
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_waylandClipboard<'l>(
    mut env: JNIEnv<'l>,
    _c: JClass<'l>,
    text: JString<'l>,
) {
    if let Ok(t) = env.get_string(&text) {
        send(Command::Clipboard(t.into()));
    }
}

/// Muss zu XKB_ROOT passen, sonst findet libxkbcommon die Regeln nicht (siehe fetch-xkbcommon.sh).
#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_waylandXkbRoot<'l>(
    env: JNIEnv<'l>,
    _c: JClass<'l>,
) -> jni::sys::jstring {
    env.new_string(kitty_compositor::keymap::XKB_ROOT)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}
