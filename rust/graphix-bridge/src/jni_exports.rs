//! JNI entry points for `com.graphix.studio.engine.NativeBridge`.
//!
//! The only `unsafe` in this crate is the `#[unsafe(no_mangle)]` attribute each export needs so
//! the JVM can find it by its mangled JNI name; no raw pointers are dereferenced here (strings
//! and arrays go through the `jni` crate's checked accessors).
//!
//! Every entry point catches panics: a Rust panic must never unwind into the JVM (that aborts the
//! process). A caught panic becomes an error envelope the UI can show.
#![allow(unsafe_code)]

use std::panic::{AssertUnwindSafe, catch_unwind};

use jni::JNIEnv;
use jni::objects::{JByteArray, JClass, JString};
use jni::sys::{jint, jintArray, jlong, jstring};

use crate::{bridge, err};

fn guarded<T>(fallback: T, f: impl FnOnce() -> T) -> T {
    catch_unwind(AssertUnwindSafe(f)).unwrap_or(fallback)
}

fn panic_message(payload: &(dyn std::any::Any + Send)) -> String {
    payload
        .downcast_ref::<&str>()
        .map(|s| (*s).to_string())
        .or_else(|| payload.downcast_ref::<String>().cloned())
        .unwrap_or_else(|| "unknown panic".to_string())
}

fn string_arg(env: &mut JNIEnv<'_>, s: &JString<'_>) -> String {
    env.get_string(s).map(String::from).unwrap_or_default()
}

fn to_jstring(env: &mut JNIEnv<'_>, s: String) -> jstring {
    env.new_string(s).map(|j| j.into_raw()).unwrap_or(std::ptr::null_mut())
}

/// Run `f` and convert a panic into an error envelope.
fn json_call(env: &mut JNIEnv<'_>, f: impl FnOnce(&mut JNIEnv<'_>) -> String) -> jstring {
    let out = match catch_unwind(AssertUnwindSafe(|| f(env))) {
        Ok(s) => s,
        Err(p) => err(format!("engine panic: {}", panic_message(&*p))),
    };
    to_jstring(env, out)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_graphix_studio_engine_NativeBridge_nativeInfo<'l>(mut env: JNIEnv<'l>, _c: JClass<'l>) -> jstring {
    json_call(&mut env, |_| bridge().info())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_graphix_studio_engine_NativeBridge_nativeRun<'l>(
    mut env: JNIEnv<'l>,
    _c: JClass<'l>,
    id: JString<'l>,
    params: JString<'l>,
) -> jstring {
    let id = string_arg(&mut env, &id);
    let params = string_arg(&mut env, &params);
    json_call(&mut env, |_| bridge().run(&id, &params))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_graphix_studio_engine_NativeBridge_nativeInspect<'l>(mut env: JNIEnv<'l>, _c: JClass<'l>) -> jstring {
    json_call(&mut env, |_| bridge().inspect())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_graphix_studio_engine_NativeBridge_nativeSession<'l>(mut env: JNIEnv<'l>, _c: JClass<'l>) -> jstring {
    json_call(&mut env, |_| bridge().session_info())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_graphix_studio_engine_NativeBridge_nativeCommandList<'l>(mut env: JNIEnv<'l>, _c: JClass<'l>) -> jstring {
    json_call(&mut env, |_| bridge().command_list())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_graphix_studio_engine_NativeBridge_nativeCloseAll<'l>(mut env: JNIEnv<'l>, _c: JClass<'l>) -> jstring {
    json_call(&mut env, |_| bridge().close_all())
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_graphix_studio_engine_NativeBridge_nativeTrimMemory<'l>(_env: JNIEnv<'l>, _c: JClass<'l>) {
    guarded((), || bridge().trim_memory());
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_graphix_studio_engine_NativeBridge_nativeRevision<'l>(_env: JNIEnv<'l>, _c: JClass<'l>) -> jlong {
    guarded(-1, || bridge().revision())
}

/// `[width, height]` of the active document, or null when none is open.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_graphix_studio_engine_NativeBridge_nativeDocumentSize<'l>(mut env: JNIEnv<'l>, _c: JClass<'l>) -> jintArray {
    let size = guarded(None, || bridge().document_size());
    let Some((w, h)) = size else { return std::ptr::null_mut() };
    int_array(&mut env, &[w as jint, h as jint])
}

fn int_array(env: &mut JNIEnv<'_>, values: &[jint]) -> jintArray {
    let Ok(len) = jint::try_from(values.len()) else { return std::ptr::null_mut() };
    match env.new_int_array(len) {
        Ok(arr) => {
            if env.set_int_array_region(&arr, 0, values).is_err() {
                return std::ptr::null_mut();
            }
            arr.into_raw()
        }
        Err(_) => std::ptr::null_mut(),
    }
}

/// Render document area (x0, y0)–(x1, y1) into `out` (RGBA, at least outW·outH·4 bytes).
/// Returns `[width, height]` actually written; `[0, 0]` when nothing could be rendered (no
/// document, an empty area, or an output array that is too small).
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_graphix_studio_engine_NativeBridge_nativeRender<'l>(
    mut env: JNIEnv<'l>,
    _c: JClass<'l>,
    x0: jint,
    y0: jint,
    x1: jint,
    y1: jint,
    out_w: jint,
    out_h: jint,
    checker: jint,
    out: JByteArray<'l>,
) -> jintArray {
    let capacity = env.get_array_length(&out).unwrap_or(0);
    let (Ok(w), Ok(h), Ok(cell)) = (u32::try_from(out_w), u32::try_from(out_h), u32::try_from(checker)) else {
        return int_array(&mut env, &[0, 0]);
    };
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<[jint; 2], String> {
        let mut b = bridge();
        let (fw, fh, px) = b.render([x0, y0, x1, y1], w, h, cell)?;
        let needed = px.len();
        if usize::try_from(capacity).unwrap_or(0) < needed {
            return Err(format!("output array holds {capacity} bytes, the frame needs {needed}"));
        }
        env.set_byte_array_region(&out, 0, px).map_err(|e| e.to_string())?;
        Ok([fw as jint, fh as jint])
    }));
    match result {
        Ok(Ok(size)) => int_array(&mut env, &size),
        _ => int_array(&mut env, &[0, 0]),
    }
}

/// Process environment the engine reads, set once from `Application.onCreate` before any other
/// call (no engine thread exists yet, which is what makes `set_var` sound here). `env_json` is a
/// JSON object of variable → value, e.g. `TMPDIR` (Android's default temp dir is not writable by
/// apps), `HOME`/`XDG_*` (where settings and presets persist) and `PHOTOCRAFT_RAM_MB` (the engine
/// cannot read the RAM size on Android; the app reports `ActivityManager.MemoryInfo.totalMem`).
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_graphix_studio_engine_NativeBridge_nativeInit<'l>(mut env: JNIEnv<'l>, _c: JClass<'l>, env_json: JString<'l>) -> jstring {
    let text = string_arg(&mut env, &env_json);
    json_call(&mut env, move |_| {
        let vars: serde_json::Map<String, serde_json::Value> = match serde_json::from_str(&text) {
            Ok(serde_json::Value::Object(m)) => m,
            _ => return err("nativeInit expects a JSON object"),
        };
        let mut set = Vec::new();
        for (k, v) in vars {
            if let Some(v) = v.as_str() {
                if !k.is_empty() && !k.contains('=') && !k.contains('\0') && !v.contains('\0') {
                    // SAFETY: called once at process start on the main thread, before the engine
                    // (or any other Rust code that reads the environment) has started a thread.
                    unsafe { std::env::set_var(&k, v) };
                    set.push(k);
                }
            }
        }
        let b = bridge();
        crate::ok_pub(serde_json::json!({"set": set}), &b)
    })
}

/// Open the file at `path` (named `displayName` for the user) as a new active document.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_graphix_studio_engine_NativeBridge_nativeOpen<'l>(
    mut env: JNIEnv<'l>,
    _c: JClass<'l>,
    path: JString<'l>,
    display_name: JString<'l>,
    max_pixel_bytes: jlong,
    approve_high_memory: jni::sys::jboolean,
) -> jstring {
    let path = string_arg(&mut env, &path);
    let name = string_arg(&mut env, &display_name);
    let cap = u64::try_from(max_pixel_bytes).unwrap_or(0);
    json_call(&mut env, move |_| bridge().open_file(&path, &name, cap, approve_high_memory != 0))
}

/// Register the font file at `path` for text layers in this process.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_graphix_studio_engine_NativeBridge_nativeRegisterFont<'l>(mut env: JNIEnv<'l>, _c: JClass<'l>, path: JString<'l>) -> jstring {
    let path = string_arg(&mut env, &path);
    json_call(&mut env, move |_| bridge().register_font(&path))
}

/// Make document `index` active.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_graphix_studio_engine_NativeBridge_nativeSetActive<'l>(mut env: JNIEnv<'l>, _c: JClass<'l>, index: jint) -> jstring {
    json_call(&mut env, move |_| match usize::try_from(index) {
        Ok(i) => bridge().set_active(i),
        Err(_) => err("negative document index"),
    })
}

/// Render an engine swatch (see `Bridge::swatch`) into `out`; returns `[w, h]`, `[0, 0]` on failure.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_graphix_studio_engine_NativeBridge_nativeSwatch<'l>(
    mut env: JNIEnv<'l>,
    _c: JClass<'l>,
    command: JString<'l>,
    params: JString<'l>,
    out_w: jint,
    out_h: jint,
    checker: jint,
    out: JByteArray<'l>,
) -> jintArray {
    let command = string_arg(&mut env, &command);
    let params = string_arg(&mut env, &params);
    let capacity = env.get_array_length(&out).unwrap_or(0);
    let (Ok(w), Ok(h), Ok(cell)) = (u32::try_from(out_w), u32::try_from(out_h), u32::try_from(checker)) else {
        return int_array(&mut env, &[0, 0]);
    };
    let result = catch_unwind(AssertUnwindSafe(|| -> Result<[jint; 2], String> {
        let mut b = bridge();
        let (fw, fh, px) = b.swatch(&command, &params, w, h, cell)?;
        if usize::try_from(capacity).unwrap_or(0) < px.len() {
            return Err("output array too small".into());
        }
        env.set_byte_array_region(&out, 0, px).map_err(|e| e.to_string())?;
        Ok([fw as jint, fh as jint])
    }));
    match result {
        Ok(Ok(size)) => int_array(&mut env, &size),
        _ => int_array(&mut env, &[0, 0]),
    }
}
