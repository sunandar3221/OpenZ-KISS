mod archive;
mod format;
mod fs;

use crate::archive::ArchiveError;
use crate::format::ArchiveFormat;
use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jint, jstring, JNI_TRUE};
use jni::JNIEnv;
use serde::Serialize;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};

static CANCELLED: AtomicBool = AtomicBool::new(false);

#[derive(Serialize)]
struct OkResponse<T: Serialize> {
    ok: bool,
    data: T,
}

#[derive(Serialize)]
struct ErrResponse<'a> {
    ok: bool,
    code: &'a str,
    error: &'a str,
}

fn ok_json<T: Serialize>(data: T) -> String {
    serde_json::to_string(&OkResponse { ok: true, data })
        .unwrap_or_else(|e| err_json("SERIALIZE_ERROR", &e.to_string()))
}

fn err_json(code: &str, msg: &str) -> String {
    serde_json::to_string(&ErrResponse {
        ok: false,
        code,
        error: msg,
    })
    .unwrap_or_else(|_| r#"{"ok":false,"code":"INTERNAL","error":"JSON encode failed"}"#.to_string())
}

fn archive_err_json(err: ArchiveError) -> String {
    err_json(err.code(), &err.message())
}

fn to_jstring(env: &mut JNIEnv, s: String) -> jstring {
    env.new_string(s)
        .map(|js| js.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

fn get_string(env: &mut JNIEnv, js: &JString) -> Result<String, String> {
    if js.is_null() {
        return Ok(String::new());
    }
    env.get_string(js)
        .map(|s| s.into())
        .map_err(|e| format!("Invalid JNI string: {}", e))
}

fn parse_paths(json: &str) -> Result<Vec<PathBuf>, String> {
    let raw: Vec<String> = serde_json::from_str(json).map_err(|e| format!("Invalid paths JSON: {}", e))?;
    Ok(raw.into_iter().map(PathBuf::from).collect())
}

#[no_mangle]
pub extern "system" fn Java_org_openz_kiss_engine_NativeEngine_nativeListDir(
    mut env: JNIEnv,
    _cls: JClass,
    path: JString,
    show_hidden: jboolean,
) -> jstring {
    let out = match get_string(&mut env, &path) {
        Ok(p) => match fs::list_dir(Path::new(&p), show_hidden == JNI_TRUE) {
            Ok(entries) => ok_json(entries),
            Err(e) => err_json("IO_ERROR", &e),
        },
        Err(e) => err_json("INVALID_ARG", &e),
    };
    to_jstring(&mut env, out)
}

#[no_mangle]
pub extern "system" fn Java_org_openz_kiss_engine_NativeEngine_nativeMkdir(
    mut env: JNIEnv,
    _cls: JClass,
    path: JString,
) -> jstring {
    let out = match get_string(&mut env, &path) {
        Ok(p) => match fs::mkdir(Path::new(&p)) {
            Ok(()) => ok_json(true),
            Err(e) => err_json("IO_ERROR", &e),
        },
        Err(e) => err_json("INVALID_ARG", &e),
    };
    to_jstring(&mut env, out)
}

#[no_mangle]
pub extern "system" fn Java_org_openz_kiss_engine_NativeEngine_nativeRename(
    mut env: JNIEnv,
    _cls: JClass,
    src: JString,
    dst: JString,
) -> jstring {
    let out = match (get_string(&mut env, &src), get_string(&mut env, &dst)) {
        (Ok(s), Ok(d)) => match fs::rename(Path::new(&s), Path::new(&d)) {
            Ok(()) => ok_json(true),
            Err(e) => err_json("IO_ERROR", &e),
        },
        (Err(e), _) | (_, Err(e)) => err_json("INVALID_ARG", &e),
    };
    to_jstring(&mut env, out)
}

#[no_mangle]
pub extern "system" fn Java_org_openz_kiss_engine_NativeEngine_nativeDelete(
    mut env: JNIEnv,
    _cls: JClass,
    paths_json: JString,
) -> jstring {
    CANCELLED.store(false, Ordering::Relaxed);
    let out = match get_string(&mut env, &paths_json).and_then(|j| parse_paths(&j)) {
        Ok(paths) => match fs::delete_paths(&paths, &CANCELLED) {
            Ok(()) => ok_json(true),
            Err(e) => err_json("IO_ERROR", &e),
        },
        Err(e) => err_json("INVALID_ARG", &e),
    };
    to_jstring(&mut env, out)
}

#[no_mangle]
pub extern "system" fn Java_org_openz_kiss_engine_NativeEngine_nativeCopyOrMove(
    mut env: JNIEnv,
    _cls: JClass,
    sources_json: JString,
    dest_dir: JString,
    move_files: jboolean,
) -> jstring {
    CANCELLED.store(false, Ordering::Relaxed);
    let out = match (
        get_string(&mut env, &sources_json).and_then(|j| parse_paths(&j)),
        get_string(&mut env, &dest_dir),
    ) {
        (Ok(sources), Ok(dest)) => {
            match fs::copy_paths(&sources, Path::new(&dest), move_files == JNI_TRUE, &CANCELLED) {
                Ok(()) => ok_json(true),
                Err(e) => err_json("IO_ERROR", &e),
            }
        }
        (Err(e), _) | (_, Err(e)) => err_json("INVALID_ARG", &e),
    };
    to_jstring(&mut env, out)
}

#[no_mangle]
pub extern "system" fn Java_org_openz_kiss_engine_NativeEngine_nativeDetectFormat(
    mut env: JNIEnv,
    _cls: JClass,
    path: JString,
) -> jstring {
    let out = match get_string(&mut env, &path) {
        Ok(p) => ok_json(ArchiveFormat::detect(Path::new(&p)).map(|f| f.as_code())),
        Err(e) => err_json("INVALID_ARG", &e),
    };
    to_jstring(&mut env, out)
}

#[no_mangle]
pub extern "system" fn Java_org_openz_kiss_engine_NativeEngine_nativeArchiveList(
    mut env: JNIEnv,
    _cls: JClass,
    path: JString,
    format: JString,
    password: JString,
) -> jstring {
    let out = match (
        get_string(&mut env, &path),
        get_string(&mut env, &format),
        get_string(&mut env, &password),
    ) {
        (Ok(p), Ok(fmt_s), Ok(pw)) => match ArchiveFormat::from_code(&fmt_s) {
            Some(fmt) => match archive::list_archive(Path::new(&p), fmt, Some(&pw)) {
                Ok(entries) => ok_json(entries),
                Err(e) => archive_err_json(e),
            },
            None => err_json("UNSUPPORTED", &format!("Unsupported format: {}", fmt_s)),
        },
        (Err(e), _, _) | (_, Err(e), _) | (_, _, Err(e)) => err_json("INVALID_ARG", &e),
    };
    to_jstring(&mut env, out)
}

#[no_mangle]
pub extern "system" fn Java_org_openz_kiss_engine_NativeEngine_nativeArchiveExtract(
    mut env: JNIEnv,
    _cls: JClass,
    path: JString,
    format: JString,
    dest_dir: JString,
    password: JString,
    only_entry: JString,
) -> jstring {
    CANCELLED.store(false, Ordering::Relaxed);
    let out = match (
        get_string(&mut env, &path),
        get_string(&mut env, &format),
        get_string(&mut env, &dest_dir),
        get_string(&mut env, &password),
        get_string(&mut env, &only_entry),
    ) {
        (Ok(p), Ok(fmt_s), Ok(dest), Ok(pw), Ok(only)) => match ArchiveFormat::from_code(&fmt_s) {
            Some(fmt) => match archive::extract_archive(
                Path::new(&p),
                fmt,
                Path::new(&dest),
                Some(&pw),
                Some(&only),
                &CANCELLED,
            ) {
                Ok(count) => ok_json(count),
                Err(e) => archive_err_json(e),
            },
            None => err_json("UNSUPPORTED", &format!("Unsupported format: {}", fmt_s)),
        },
        _ => err_json("INVALID_ARG", "Invalid JNI argument"),
    };
    to_jstring(&mut env, out)
}

#[no_mangle]
pub extern "system" fn Java_org_openz_kiss_engine_NativeEngine_nativeArchiveCreate(
    mut env: JNIEnv,
    _cls: JClass,
    sources_json: JString,
    dest: JString,
    format: JString,
    password: JString,
    level: jint,
) -> jstring {
    CANCELLED.store(false, Ordering::Relaxed);
    let out = match (
        get_string(&mut env, &sources_json).and_then(|j| parse_paths(&j)),
        get_string(&mut env, &dest),
        get_string(&mut env, &format),
        get_string(&mut env, &password),
    ) {
        (Ok(sources), Ok(d), Ok(fmt_s), Ok(pw)) => match ArchiveFormat::from_code(&fmt_s) {
            Some(fmt) => {
                match archive::create_archive(&sources, Path::new(&d), fmt, Some(&pw), level, &CANCELLED) {
                    Ok(()) => ok_json(true),
                    Err(e) => archive_err_json(e),
                }
            }
            None => err_json("UNSUPPORTED", &format!("Unsupported format: {}", fmt_s)),
        },
        _ => err_json("INVALID_ARG", "Invalid JNI argument"),
    };
    to_jstring(&mut env, out)
}

#[no_mangle]
pub extern "system" fn Java_org_openz_kiss_engine_NativeEngine_nativeCancel(
    _env: JNIEnv,
    _cls: JClass,
) {
    CANCELLED.store(true, Ordering::Relaxed);
}
