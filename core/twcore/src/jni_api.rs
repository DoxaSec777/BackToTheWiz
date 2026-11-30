//! JNI-Schnittstelle für `de.oxa.touchwiz.core.TwCore` (Kotlin `object` mit `@JvmStatic external`).
//!
//! Komplexe Daten werden als JSON-Strings übergeben. Jede Funktion fängt Panics ab,
//! damit ein Fehler im Kern nie den Launcher-Prozess beendet.

use crate::iconmap::IconMap;
use crate::model::{Defaults, Op, Store};
use crate::profile::{compute, ProfileInput};
use crate::shadow::drop_shadow;
use jni::objects::{JClass, JIntArray, JString};
use jni::sys::{jboolean, jfloat, jint, jintArray, jlong, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::Path;
use std::sync::{Mutex, OnceLock, RwLock};

fn icon_map() -> &'static RwLock<IconMap> {
    static MAP: OnceLock<RwLock<IconMap>> = OnceLock::new();
    MAP.get_or_init(|| RwLock::new(IconMap::default()))
}

fn read(env: &mut JNIEnv, s: &JString) -> String {
    if s.is_null() {
        return String::new();
    }
    env.get_string(s).map(|v| v.into()).unwrap_or_default()
}

fn out(env: &mut JNIEnv, s: &str) -> jstring {
    env.new_string(s)
        .map(|j| j.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

fn result_json(store: &Store, r: Result<(), crate::model::ModelError>) -> String {
    match r {
        Ok(()) => serde_json::json!({"ok": true, "ws": store.ws}).to_string(),
        Err(e) => serde_json::json!({"ok": false, "error": e.code(), "ws": store.ws}).to_string(),
    }
}

fn with_store<F: FnOnce(&mut Store) -> String>(handle: jlong, f: F) -> String {
    if handle == 0 {
        return r#"{"ok":false,"error":"no_handle"}"#.into();
    }
    // SAFETY: handle stammt aus modelOpen (Box::into_raw) und wird erst in modelClose freigegeben.
    let m = unsafe { &*(handle as *const Mutex<Store>) };
    match m.lock() {
        Ok(mut s) => f(&mut s),
        Err(p) => f(&mut p.into_inner()),
    }
}

#[no_mangle]
pub extern "system" fn Java_de_oxa_touchwiz_core_TwCore_version(env: JNIEnv, _c: JClass) -> jstring {
    let mut env = env;
    out(&mut env, crate::VERSION)
}

#[no_mangle]
pub extern "system" fn Java_de_oxa_touchwiz_core_TwCore_computeProfile(
    mut env: JNIEnv,
    _c: JClass,
    width_dp: jfloat,
    height_dp: jfloat,
    inset_top_dp: jfloat,
    inset_bottom_dp: jfloat,
    home_rows: jint,
    menu_rows: jint,
) -> jstring {
    let r = catch_unwind(|| {
        let p = compute(ProfileInput {
            width_dp,
            height_dp,
            inset_top_dp,
            inset_bottom_dp,
            home_rows: home_rows.max(0) as u32,
            menu_rows: menu_rows.max(0) as u32,
        });
        serde_json::to_string(&p).unwrap_or_default()
    })
    .unwrap_or_default();
    out(&mut env, &r)
}

#[no_mangle]
pub extern "system" fn Java_de_oxa_touchwiz_core_TwCore_modelOpen(
    mut env: JNIEnv,
    _c: JClass,
    path: JString,
    cols: jint,
    rows: jint,
) -> jlong {
    let p = read(&mut env, &path);
    catch_unwind(|| {
        let store = Store::open(Path::new(&p), cols.max(1) as u32, rows.max(1) as u32);
        Box::into_raw(Box::new(Mutex::new(store))) as jlong
    })
    .unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_de_oxa_touchwiz_core_TwCore_modelIsFresh(_env: JNIEnv, _c: JClass, handle: jlong) -> jboolean {
    let fresh = catch_unwind(|| with_store(handle, |s| if s.fresh { "1".into() } else { "0".into() }))
        .unwrap_or_default();
    if fresh == "1" {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_de_oxa_touchwiz_core_TwCore_modelInitDefaults(
    mut env: JNIEnv,
    _c: JClass,
    handle: jlong,
    json: JString,
) -> jstring {
    let j = read(&mut env, &json);
    let r = catch_unwind(AssertUnwindSafe(|| {
        with_store(handle, |s| match serde_json::from_str::<Defaults>(&j) {
            Ok(d) => {
                s.ws.init_defaults(&d);
                let r = s.save();
                s.fresh = false;
                result_json(s, r)
            }
            Err(e) => result_json(s, Err(crate::model::ModelError::Invalid(e.to_string()))),
        })
    }))
    .unwrap_or_else(|_| r#"{"ok":false,"error":"panic"}"#.into());
    out(&mut env, &r)
}

#[no_mangle]
pub extern "system" fn Java_de_oxa_touchwiz_core_TwCore_modelApply(
    mut env: JNIEnv,
    _c: JClass,
    handle: jlong,
    op_json: JString,
) -> jstring {
    let j = read(&mut env, &op_json);
    let r = catch_unwind(AssertUnwindSafe(|| {
        with_store(handle, |s| match serde_json::from_str::<Op>(&j) {
            Ok(op) => {
                let r = s.apply(op);
                result_json(s, r)
            }
            Err(e) => result_json(s, Err(crate::model::ModelError::Invalid(e.to_string()))),
        })
    }))
    .unwrap_or_else(|_| r#"{"ok":false,"error":"panic"}"#.into());
    out(&mut env, &r)
}

#[no_mangle]
pub extern "system" fn Java_de_oxa_touchwiz_core_TwCore_modelSnapshot(mut env: JNIEnv, _c: JClass, handle: jlong) -> jstring {
    let r = catch_unwind(|| with_store(handle, |s| serde_json::to_string(&s.ws).unwrap_or_default()))
        .unwrap_or_default();
    out(&mut env, &r)
}

#[no_mangle]
pub extern "system" fn Java_de_oxa_touchwiz_core_TwCore_modelClose(_env: JNIEnv, _c: JClass, handle: jlong) {
    if handle != 0 {
        // SAFETY: einmalige Freigabe des in modelOpen erzeugten Box-Zeigers.
        let _ = catch_unwind(|| unsafe { drop(Box::from_raw(handle as *mut Mutex<Store>)) });
    }
}

#[no_mangle]
pub extern "system" fn Java_de_oxa_touchwiz_core_TwCore_weatherPlaces(mut env: JNIEnv, _c: JClass, json: JString) -> jstring {
    let j = read(&mut env, &json);
    let r = catch_unwind(|| match crate::weather::parse_places(&j) {
        Ok(p) => serde_json::json!({"ok": true, "places": p}).to_string(),
        Err(e) => serde_json::json!({"ok": false, "error": e}).to_string(),
    })
    .unwrap_or_else(|_| r#"{"ok":false,"error":"panic"}"#.into());
    out(&mut env, &r)
}

#[no_mangle]
pub extern "system" fn Java_de_oxa_touchwiz_core_TwCore_weatherForecast(mut env: JNIEnv, _c: JClass, json: JString) -> jstring {
    let j = read(&mut env, &json);
    let r = catch_unwind(|| match crate::weather::parse_forecast(&j) {
        Ok(w) => serde_json::json!({"ok": true, "weather": w}).to_string(),
        Err(e) => serde_json::json!({"ok": false, "error": e}).to_string(),
    })
    .unwrap_or_else(|_| r#"{"ok":false,"error":"panic"}"#.into());
    out(&mut env, &r)
}

#[no_mangle]
pub extern "system" fn Java_de_oxa_touchwiz_core_TwCore_widgetCells(
    _env: JNIEnv,
    _c: JClass,
    size_dp: jfloat,
    cell_dp: jfloat,
    gap_dp: jfloat,
    max: jint,
) -> jint {
    catch_unwind(|| crate::span::cells_for(size_dp, cell_dp, gap_dp, max.max(1) as u32) as jint).unwrap_or(1)
}

#[no_mangle]
pub extern "system" fn Java_de_oxa_touchwiz_core_TwCore_iconMapLoad(mut env: JNIEnv, _c: JClass, json: JString) -> jboolean {
    let j = read(&mut env, &json);
    match IconMap::from_json(&j) {
        Ok(m) => {
            if let Ok(mut g) = icon_map().write() {
                *g = m;
                return JNI_TRUE;
            }
            JNI_FALSE
        }
        Err(_) => JNI_FALSE,
    }
}

#[no_mangle]
pub extern "system" fn Java_de_oxa_touchwiz_core_TwCore_iconResolve(
    mut env: JNIEnv,
    _c: JClass,
    pkg: JString,
    cls: JString,
    roles: JString,
    label: JString,
) -> jstring {
    let pkg = read(&mut env, &pkg);
    let cls = read(&mut env, &cls);
    let roles = read(&mut env, &roles);
    let label = read(&mut env, &label);
    let key = catch_unwind(|| {
        let roles: Vec<&str> = roles.split(',').collect();
        icon_map()
            .read()
            .ok()
            .and_then(|m| m.resolve(&pkg, &cls, &roles, &label).map(|s| s.to_string()))
            .unwrap_or_default()
    })
    .unwrap_or_default();
    out(&mut env, &key)
}

#[no_mangle]
pub extern "system" fn Java_de_oxa_touchwiz_core_TwCore_windyScene(
    mut env: JNIEnv, _c: JClass, width: jfloat, height: jfloat, code: jint, day: jboolean,
) -> jstring {
    let result = catch_unwind(|| match crate::windy::scene(width, height, code, day == JNI_TRUE) {
        Ok(scene) => serde_json::json!({"ok":true,"scene":scene}).to_string(),
        Err(error) => serde_json::json!({"ok":false,"error":error}).to_string(),
    }).unwrap_or_else(|_| r#"{"ok":false,"error":"panic"}"#.into());
    out(&mut env, &result)
}

#[no_mangle]
pub extern "system" fn Java_de_oxa_touchwiz_core_TwCore_iconShadow(
    env: JNIEnv,
    _c: JClass,
    pixels: JIntArray,
    w: jint,
    h: jint,
    pad: jint,
    radius: jfloat,
    dy: jfloat,
    alpha: jint,
) -> jintArray {
    let (w, h, pad) = (w.max(0) as usize, h.max(0) as usize, pad.max(0) as usize);
    let mut buf = vec![0i32; w * h];
    if env.get_int_array_region(&pixels, 0, &mut buf).is_err() {
        return std::ptr::null_mut();
    }
    let res = catch_unwind(|| {
        let src: Vec<u32> = buf.iter().map(|v| *v as u32).collect();
        drop_shadow(&src, w, h, pad, radius, dy, alpha.clamp(0, 255) as u8)
            .into_iter()
            .map(|v| v as i32)
            .collect::<Vec<i32>>()
    });
    let Ok(res) = res else {
        return std::ptr::null_mut();
    };
    let Ok(arr) = env.new_int_array(res.len() as i32) else {
        return std::ptr::null_mut();
    };
    if env.set_int_array_region(&arr, 0, &res).is_err() {
        return std::ptr::null_mut();
    }
    arr.into_raw()
}
