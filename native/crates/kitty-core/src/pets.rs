//! Pixeltiere für Kotlin (kitty-pet). Kotlin ruft alles vom Hauptthread auf; ein Bild dauert Mikrosekunden.

use jni::JNIEnv;
use jni::objects::{JClass, JIntArray, JString};
use jni::sys::{jboolean, jfloat, jint, jlong, jstring};
use kitty_pet::pet::{Env, LEVELS, Pet};
use kitty_pet::px::Px;
use kitty_pet::scene::{FINDS, Theme};
use kitty_pet::species::{self, Food, ink};
use kitty_pet::{rig, scene};
use serde_json::json;
use std::panic::{AssertUnwindSafe, catch_unwind};

/// Ein Fehler im Tier darf nie den Launcher mitnehmen: dann passiert eben nichts.
fn with<R: Default>(h: jlong, f: impl FnOnce(&mut Pet) -> R) -> R {
    // SAFETY: `h` stammt aus petNew, wird nach petClose nicht mehr benutzt und nur von einem Thread.
    match unsafe { (h as *mut Pet).as_mut() } {
        Some(p) => catch_unwind(AssertUnwindSafe(|| f(p))).unwrap_or_default(),
        None => R::default(),
    }
}

fn text(env: &mut JNIEnv, s: &JString) -> String {
    env.get_string(s).map(Into::into).unwrap_or_default()
}
fn back(env: &mut JNIEnv, s: &str) -> jstring {
    env.new_string(s).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}
fn put(env: &mut JNIEnv, out: &JIntArray, px: &[u32]) {
    // SAFETY: u32 und i32 haben dieselbe Form.
    let px = unsafe { std::slice::from_raw_parts(px.as_ptr().cast::<i32>(), px.len()) };
    if env.get_array_length(out).is_ok_and(|n| n as usize == px.len()) {
        let _ = env.set_int_array_region(out, 0, px);
    }
}
fn ints<const N: usize>(env: &mut JNIEnv, a: &JIntArray) -> Option<[u32; N]> {
    let mut v = [0i32; N];
    (env.get_array_length(a).ok()? as usize == N).then_some(())?;
    env.get_int_array_region(a, 0, &mut v).ok()?;
    Some(v.map(|c| c as u32 | 0xff00_0000))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_petNew<'l>(mut env: JNIEnv<'l>, _c: JClass<'l>, memory: JString<'l>, seed: jlong) -> jlong {
    let m = text(&mut env, &memory);
    catch_unwind(|| Box::into_raw(Box::new(Pet::new(&m, seed as u64))) as jlong).unwrap_or(0)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_petClose<'l>(_e: JNIEnv<'l>, _c: JClass<'l>, h: jlong) {
    if h != 0 {
        // SAFETY: einmalig, Kotlin wirft das Handle danach weg.
        drop(unsafe { Box::from_raw(h as *mut Pet) });
    }
}

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_petEnv<'l>(_e: JNIEnv<'l>, _c: JClass<'l>, h: jlong, now: jlong, day: jlong, hour: jfloat, battery: jfloat, bits: jint) {
    let e = Env { now, day, hour, battery, music: bits & 1 != 0, charging: bits & 2 != 0, saver: bits & 4 != 0 };
    with(h, |p| p.env(e, bits & 8 != 0));
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_petTheme<'l>(mut env: JNIEnv<'l>, _c: JClass<'l>, h: jlong, colors: JIntArray<'l>) {
    if let Some([back, surface, accent, deep, second, third, text]) = ints(&mut env, &colors) {
        with(h, |p| p.theme(Theme { back, surface, accent, deep, second, third, text }));
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_petSize<'l>(_e: JNIEnv<'l>, _c: JClass<'l>, h: jlong, w: jint, hh: jint) {
    with(h, |p| p.resize(w, hh));
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_petTouch<'l>(_e: JNIEnv<'l>, _c: JClass<'l>, h: jlong, kind: jint, x: jfloat, y: jfloat) -> jboolean {
    with(h, |p| {
        match kind {
            0 => return p.hit(x, y),
            1 => p.tap(x, y),
            2 => p.stroke(Some((x, y))),
            _ => p.stroke(None),
        }
        true
    }) as jboolean
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_petDo<'l>(mut env: JNIEnv<'l>, _c: JClass<'l>, h: jlong, what: JString<'l>) {
    let w = text(&mut env, &what);
    with(h, |p| p.command(&w));
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_petFrame<'l>(mut env: JNIEnv<'l>, _c: JClass<'l>, h: jlong, secs: jfloat, out: JIntArray<'l>) -> jint {
    let (flags, pause) = with(h, |p| Some(p.frame(secs))).unwrap_or((0, 1000));
    if flags & kitty_pet::pet::CHANGED != 0 {
        with(h, |p| put(&mut env, &out, p.pixels()));
    }
    (flags | pause << 8) as jint
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_petMemory<'l>(mut env: JNIEnv<'l>, _c: JClass<'l>, h: jlong) -> jstring {
    let m = with(h, |p| p.mem.json());
    back(&mut env, &m)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_petDescribe<'l>(mut env: JNIEnv<'l>, _c: JClass<'l>, h: jlong) -> jstring {
    let m = with(h, |p| p.describe());
    back(&mut env, &m)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_petPortrait<'l>(mut env: JNIEnv<'l>, _c: JClass<'l>, id: JString<'l>, tint: JIntArray<'l>, out: JIntArray<'l>) {
    let s = species::by_id(&text(&mut env, &id));
    let colors = ints(&mut env, &tint).unwrap_or(s.colors);
    let mut px = Px::new(rig::W, rig::H);
    rig::draw(&mut px, s, &rig::Pose { sit: 1.0, ..rig::Pose::default() }, colors);
    put(&mut env, &out, &px.a);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_petIcon<'l>(mut env: JNIEnv<'l>, _c: JClass<'l>, id: JString<'l>, out: JIntArray<'l>) {
    let id = text(&mut env, &id);
    let mut px = Px::new(9, 8);
    match Food::by_id(&id) {
        Some(f) => {
            px.art(1, 1, f.art(), ink);
            px.outline(0xff1a1030);
        }
        None => scene::draw_find(&mut px, &id, 4, 7),
    }
    put(&mut env, &out, &px.a);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_art_faeartz_kittylauncher_Native_petCatalog<'l>(mut env: JNIEnv<'l>, _c: JClass<'l>) -> jstring {
    let all: Vec<_> = species::ALL.iter().map(|s| json!({"id": s.id, "likes": s.likes.iter().map(|f| f.id()).collect::<Vec<_>>()})).collect();
    let j = json!({"species": all, "finds": FINDS.iter().map(|f| f.id).collect::<Vec<_>>(), "food": Food::ALL.iter().map(|f| f.id()).collect::<Vec<_>>(), "levels": LEVELS});
    back(&mut env, &j.to_string())
}
