//! JNI-Funktionen für art.faeartz.kittylauncher.Native. Nur Übersetzung, keine Logik.

use jni::JNIEnv;
use jni::objects::{JByteArray, JClass, JIntArray, JObject, JObjectArray, JString};
use jni::sys::{jboolean, jint, jintArray, jlong, jstring};

use crate::rootfs;
use crate::term::Session;

fn strings(env: &mut JNIEnv, arr: &JObjectArray) -> jni::errors::Result<Vec<String>> {
    let n = env.get_array_length(arr)?;
    let mut out = Vec::with_capacity(n as usize);
    for i in 0..n {
        let obj = env.get_object_array_element(arr, i)?;
        let s: String = env.get_string(&JString::from(obj))?.into();
        out.push(s);
    }
    Ok(out)
}

fn jstr(env: &mut JNIEnv, s: &str) -> jstring {
    env.new_string(s).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}

/// SAFETY: `h` muss von termStart stammen und darf nach termClose nicht mehr benutzt werden.
unsafe fn session<'a>(h: jlong) -> Option<&'a Session> {
    unsafe { (h as *const Session).as_ref() }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_version<'l>(
    mut env: JNIEnv<'l>,
    _c: JClass<'l>,
) -> jstring {
    jstr(&mut env, &crate::version_line())
}

/// null bei Erfolg, sonst die Fehlermeldung. `progress.update(long, long): boolean`, false bricht ab.
#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_extractRootfs<'l>(
    mut env: JNIEnv<'l>,
    _c: JClass<'l>,
    tarball: JString<'l>,
    dest: JString<'l>,
    progress: JObject<'l>,
) -> jstring {
    let (tarball, dest): (String, String) = match (env.get_string(&tarball), env.get_string(&dest)) {
        (Ok(t), Ok(d)) => (t.into(), d.into()),
        _ => return jstr(&mut env, "invalid paths"),
    };
    let result = {
        let env = &mut env;
        let mut cb = |read: u64, entries: u64| -> bool {
            env.call_method(
                &progress,
                "update",
                "(JJ)Z",
                &[(read as i64).into(), (entries as i64).into()],
            )
            .and_then(|v| v.z())
            .unwrap_or(false)
        };
        rootfs::extract(tarball.as_ref(), dest.as_ref(), &mut cb)
    };
    match result {
        Ok(_) => std::ptr::null_mut(),
        Err(e) => {
            // Eine Java-Exception aus dem Callback nicht stehen lassen
            let _ = env.exception_clear();
            jstr(&mut env, &e.to_string())
        }
    }
}

/// Handle (>0) oder 0 bei Fehler.
#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_termStart<'l>(
    mut env: JNIEnv<'l>,
    _c: JClass<'l>,
    argv: JObjectArray<'l>,
    envp: JObjectArray<'l>,
    cwd: JString<'l>,
    rows: jint,
    cols: jint,
) -> jlong {
    let (Ok(argv), Ok(envp), Ok(cwd)) = (strings(&mut env, &argv), strings(&mut env, &envp), env.get_string(&cwd))
    else {
        return 0;
    };
    let cwd: String = cwd.into();
    match Session::start(
        &argv,
        &envp,
        &cwd,
        rows.clamp(1, 1000) as u16,
        cols.clamp(1, 1000) as u16,
    ) {
        Ok(s) => Box::into_raw(Box::new(s)) as jlong,
        Err(_) => 0,
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_termWrite<'l>(
    env: JNIEnv<'l>,
    _c: JClass<'l>,
    h: jlong,
    data: JByteArray<'l>,
) -> jboolean {
    let Some(s) = (unsafe { session(h) }) else { return 0 };
    match env.convert_byte_array(&data) {
        Ok(bytes) => s.write(&bytes).is_ok() as jboolean,
        Err(_) => 0,
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_termResize<'l>(
    _e: JNIEnv<'l>,
    _c: JClass<'l>,
    h: jlong,
    rows: jint,
    cols: jint,
) {
    if let Some(s) = unsafe { session(h) } {
        let _ = s.resize(rows.clamp(1, 1000) as u16, cols.clamp(1, 1000) as u16);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_termScroll<'l>(
    _e: JNIEnv<'l>,
    _c: JClass<'l>,
    h: jlong,
    lines: jint,
) {
    if let Some(s) = unsafe { session(h) } {
        s.scroll(lines);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_termSelect<'l>(
    _e: JNIEnv<'l>,
    _c: JClass<'l>,
    h: jlong,
    step: jint,
    row: jint,
    col: jint,
) {
    if let Some(s) = unsafe { session(h) } {
        s.select(step, row, col);
    }
}

/// null, wenn nichts markiert ist.
#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_termSelected<'l>(
    mut env: JNIEnv<'l>,
    _c: JClass<'l>,
    h: jlong,
) -> jstring {
    match unsafe { session(h) }.and_then(|s| s.selected_text()) {
        Some(text) => jstr(&mut env, &text),
        None => std::ptr::null_mut(),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_termPalette<'l>(
    env: JNIEnv<'l>,
    _c: JClass<'l>,
    colors: JIntArray<'l>,
) {
    let n = env.get_array_length(&colors).unwrap_or(0);
    let mut buf = vec![0i32; n as usize];
    if env.get_int_array_region(&colors, 0, &mut buf).is_ok() {
        crate::term::set_theme(&buf.iter().map(|c| *c as u32).collect::<Vec<_>>());
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_termGeneration<'l>(
    _e: JNIEnv<'l>,
    _c: JClass<'l>,
    h: jlong,
) -> jlong {
    unsafe { session(h) }.map(|s| s.generation() as jlong).unwrap_or(0)
}

/// null, wenn es sich nicht feststellen lässt.
#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_termProgram<'l>(
    mut env: JNIEnv<'l>,
    _c: JClass<'l>,
    h: jlong,
) -> jstring {
    match unsafe { session(h) }.and_then(|s| s.program()) {
        Some(name) => jstr(&mut env, &name),
        None => std::ptr::null_mut(),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_termSnapshot<'l>(
    env: JNIEnv<'l>,
    _c: JClass<'l>,
    h: jlong,
) -> jintArray {
    let Some(s) = (unsafe { session(h) }) else {
        return std::ptr::null_mut();
    };
    let snap = s.snapshot();
    match env.new_int_array(snap.len() as i32) {
        Ok(arr) => {
            let _ = env.set_int_array_region(&arr, 0, &snap);
            arr.into_raw()
        }
        Err(_) => std::ptr::null_mut(),
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_termClose<'l>(_e: JNIEnv<'l>, _c: JClass<'l>, h: jlong) {
    if h != 0 {
        // SAFETY: einmalig, Kotlin setzt das Handle danach auf 0.
        drop(unsafe { Box::from_raw(h as *mut Session) });
    }
}

/// null = Signatur passt, sonst Fehlermeldung.
#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_verifyImage<'l>(
    mut env: JNIEnv<'l>,
    _c: JClass<'l>,
    signature: JString<'l>,
    image: JString<'l>,
    progress: JObject<'l>,
) -> jstring {
    let (sig, image): (String, String) = match (env.get_string(&signature), env.get_string(&image)) {
        (Ok(s), Ok(i)) => (s.into(), i.into()),
        _ => return jstr(&mut env, "invalid paths"),
    };
    let result = {
        let env = &mut env;
        let cb = |read: u64| -> bool {
            env.call_method(&progress, "update", "(JJ)Z", &[(read as i64).into(), 0i64.into()])
                .and_then(|v| v.z())
                .unwrap_or(false)
        };
        std::fs::read(&sig)
            .map_err(|e| format!("signature: {e}"))
            .and_then(|sig| {
                let file = std::fs::File::open(&image).map_err(|e| format!("Image: {e}"))?;
                let counted = crate::verify::Counted::new(std::io::BufReader::with_capacity(1 << 20, file), cb);
                crate::verify::verify_image(&sig, counted)
            })
    };
    match result {
        Ok(()) => std::ptr::null_mut(),
        Err(e) => {
            let _ = env.exception_clear();
            jstr(&mut env, &e)
        }
    }
}

/// OWL-Widgets: ein Einstieg für alles, JSON rein und raus (siehe owl.rs). Nur vom "owl"-Thread aufrufen.
#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_owl<'l>(
    mut env: JNIEnv<'l>,
    _c: JClass<'l>,
    op: JString<'l>,
    id: jlong,
    arg: JString<'l>,
) -> jstring {
    let (op, arg): (String, String) = match (env.get_string(&op), env.get_string(&arg)) {
        (Ok(o), Ok(a)) => (o.into(), a.into()),
        _ => return jstr(&mut env, r#"{"error":"bad arguments"}"#),
    };
    // Ein Fehler im Widget darf nie den Launcher mitnehmen
    let out = std::panic::catch_unwind(|| crate::owl::call(&op, id, &arg))
        .unwrap_or_else(|_| r#"{"error":"the widget engine crashed on this widget"}"#.to_string());
    jstr(&mut env, &out)
}

/// Ein Bild eines Canvas als Bytes (siehe owl::paint). Nur vom "owl"-Thread aufrufen; null nur, wenn der Speicher fehlt.
#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_owlPaint<'l>(
    env: JNIEnv<'l>,
    _c: JClass<'l>,
    id: jlong,
    canvas: jint,
    w: jni::sys::jfloat,
    h: jni::sys::jfloat,
    time: jni::sys::jdouble,
    seen: jlong,
) -> jni::sys::jbyteArray {
    let out = std::panic::catch_unwind(|| crate::owl::paint(id, canvas as u32, w as f64, h as f64, time, seen as u64))
        .unwrap_or_else(|_| [&[0u8; 10][..], b"the widget engine crashed on this widget"].concat());
    env.byte_array_from_slice(&out)
        .map(|a| a.into_raw())
        .unwrap_or(std::ptr::null_mut())
}
