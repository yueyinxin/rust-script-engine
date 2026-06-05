//! Android API 桥接层
//!
//! 将 Rust 函数暴露给 JavaScript 调用
//! 通过 JNI 回调机制与 Android 层通信

use rquickjs::{Ctx, Function, Object, Result, Value};
use once_cell::sync::OnceCell;
use std::sync::Mutex;

use jni::objects::{GlobalRef, JString, JValueOwned};
use jni::objects::JValue;
use jni::JavaVM;

/// JNI 桥接：存储 JVM 和 Kotlin 回调对象的全局引用
struct JniBridge {
    jvm: JavaVM,
    callback: GlobalRef,
}

/// 全局桥接实例
static JNI_BRIDGE: OnceCell<Mutex<Option<JniBridge>>> = OnceCell::new();

/// 初始化 JNI 桥接
pub fn set_jni_bridge(jvm: JavaVM, callback: GlobalRef) {
    JNI_BRIDGE.get_or_init(|| Mutex::new(None));
    *JNI_BRIDGE.get().unwrap().lock().unwrap() = Some(JniBridge { jvm, callback });
    log::info!("JNI bridge initialized");
}

/// 调用 Android 层的方法，返回结果字符串
fn call_android(method: &str, params: &str) -> Result<String> {
    let bridge_guard = JNI_BRIDGE
        .get()
        .ok_or_else(|| rquickjs::Error::new_from_js_message("Rust", "JS", "JNI bridge not initialized"))?
        .lock()
        .map_err(|e| rquickjs::Error::new_from_js_message("Rust", "JS", format!("lock: {}", e)))?;

    let bridge = bridge_guard
        .as_ref()
        .ok_or_else(|| rquickjs::Error::new_from_js_message("Rust", "JS", "JNI bridge not set"))?;

    let mut env = bridge
        .jvm
        .attach_current_thread()
        .map_err(|e| rquickjs::Error::new_from_js_message("Rust", "JS", format!("JVM attach: {}", e)))?;

    let method_str = env
        .new_string(method)
        .map_err(|e| rquickjs::Error::new_from_js_message("Rust", "JS", format!("new_string: {}", e)))?;

    let params_str = env
        .new_string(params)
        .map_err(|e| rquickjs::Error::new_from_js_message("Rust", "JS", format!("new_string: {}", e)))?;

    let result = env
        .call_method(
            bridge.callback.as_obj(),
            "call",
            "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;",
            &[JValue::Object(&method_str), JValue::Object(&params_str)],
        )
        .map_err(|e| rquickjs::Error::new_from_js_message("Rust", "JS", format!("call_method: {}", e)))?;

    match result {
        JValueOwned::Object(obj) => {
            let js = JString::from(obj);
            let s: String = env
                .get_string(&js)
                .map_err(|e| rquickjs::Error::new_from_js_message("Rust", "JS", format!("get_string: {}", e)))?
                .into();
            Ok(s)
        }
        _ => Ok("-1".to_string()),
    }
}

/// 暴露给 JS 的 API
pub struct JsApi;

impl JsApi {
    pub fn register(ctx: &Ctx<'_>) -> Result<()> {
        let globals = ctx.globals();

        // ===== 基础操作 =====

        let click = Function::new(ctx.clone(), |x: i32, y: i32| -> bool {
            let params = format!("{{\"x\":{},\"y\":{}}}", x, y);
            matches!(call_android("click", &params), Ok(ref s) if s == "0")
        })?;
        globals.set("click", click.clone())?;

        let swipe = Function::new(
            ctx.clone(),
            |x1: i32, y1: i32, x2: i32, y2: i32, duration: i32| -> bool {
                let params = format!(
                    "{{\"x1\":{},\"y1\":{},\"x2\":{},\"y2\":{},\"duration\":{}}}",
                    x1, y1, x2, y2, duration
                );
                matches!(call_android("swipe", &params), Ok(ref s) if s == "0")
            },
        )?;
        globals.set("swipe", swipe.clone())?;

        let find_node = Function::new(ctx.clone(), |text: String| -> i32 {
            let params = format!("{{\"text\":\"{}\"}}", text.replace('"', "\\\""));
            call_android("findNode", &params)
                .ok()
                .and_then(|s| s.parse::<i32>().ok())
                .unwrap_or(-1)
        })?;
        globals.set("findNode", find_node.clone())?;

        let toast = Function::new(ctx.clone(), |msg: String| -> bool {
            let params = format!("{{\"msg\":\"{}\"}}", msg.replace('"', "\\\""));
            matches!(call_android("toast", &params), Ok(ref s) if s == "0")
        })?;
        globals.set("toast", toast.clone())?;

        let sleep_fn = Function::new(ctx.clone(), |ms: i32| -> bool {
            std::thread::sleep(std::time::Duration::from_millis(ms as u64));
            true
        })?;
        globals.set("sleep", sleep_fn.clone())?;

        // screenSize 返回 JS 对象
        let screen_size = Function::new(ctx.clone(), || -> String {
            call_android("screenSize", "{}").unwrap_or_else(|_| "{\"width\":0,\"height\":0}".to_string())
        })?;
        globals.set("screenSize", screen_size.clone())?;

        // ===== 截图 =====

        let take_screenshot = Function::new(ctx.clone(), || -> String {
            call_android("takeScreenshot", "{}").unwrap_or_else(|_| "null".to_string())
        })?;
        globals.set("takeScreenshot", take_screenshot.clone())?;

        // ===== 找色 =====

        let get_color = Function::new(ctx.clone(), |x: i32, y: i32| -> String {
            let params = format!("{{\"x\":{},\"y\":{}}}", x, y);
            call_android("getColor", &params).unwrap_or_else(|_| "#000000".to_string())
        })?;
        globals.set("getColor", get_color.clone())?;

        let find_color = Function::new(
            ctx.clone(),
            |color: String, x1: i32, y1: i32, x2: i32, y2: i32, tolerance: Option<i32>| -> String {
                let tol = tolerance.unwrap_or(10);
                let params = format!(
                    "{{\"color\":\"{}\",\"x1\":{},\"y1\":{},\"x2\":{},\"y2\":{},\"tolerance\":{}}}",
                    color, x1, y1, x2, y2, tol
                );
                call_android("findColor", &params).unwrap_or_else(|_| "null".to_string())
            },
        )?;
        globals.set("findColor", find_color.clone())?;

        let find_multi_color = Function::new(
            ctx.clone(),
            |first_color: String, colors: String, tolerance: Option<i32>| -> String {
                let tol = tolerance.unwrap_or(10);
                let params = format!(
                    "{{\"firstColor\":\"{}\",\"colors\":{},\"tolerance\":{}}}",
                    first_color, colors, tol
                );
                call_android("findMultiColor", &params).unwrap_or_else(|_| "null".to_string())
            },
        )?;
        globals.set("findMultiColor", find_multi_color.clone())?;

        // ===== 找图 =====

        let find_image = Function::new(
            ctx.clone(),
            |path: String, x1: i32, y1: i32, x2: i32, y2: i32, threshold: Option<f64>| -> String {
                let thr = threshold.unwrap_or(0.9);
                let params = format!(
                    "{{\"path\":\"{}\",\"x1\":{},\"y1\":{},\"x2\":{},\"y2\":{},\"threshold\":{:.2}}}",
                    path.replace('\\', "\\\\").replace('"', "\\\""),
                    x1, y1, x2, y2, thr
                );
                call_android("findImage", &params).unwrap_or_else(|_| "null".to_string())
            },
        )?;
        globals.set("findImage", find_image.clone())?;

        // ===== YOLO =====

        let detect = Function::new(ctx.clone(), |model_path: String| -> String {
            let params = format!("{{\"modelPath\":\"{}\"}}", model_path);
            call_android("detect", &params).unwrap_or_else(|_| "[]".to_string())
        })?;
        globals.set("detect", detect.clone())?;

        // ===== api 对象 =====
        let api = Object::new(ctx.clone())?;
        api.set("click", click)?;
        api.set("swipe", swipe)?;
        api.set("findNode", find_node)?;
        api.set("toast", toast)?;
        api.set("sleep", sleep_fn)?;
        api.set("screenSize", screen_size)?;
        api.set("takeScreenshot", take_screenshot)?;
        api.set("getColor", get_color)?;
        api.set("findColor", find_color)?;
        api.set("findMultiColor", find_multi_color)?;
        api.set("findImage", find_image)?;
        api.set("detect", detect)?;
        globals.set("api", api)?;

        Ok(())
    }
}

/// 引擎信息对象
pub struct EngineApi;

impl EngineApi {
    pub fn register(ctx: &Ctx<'_>) -> Result<()> {
        let engine = Object::new(ctx.clone())?;
        engine.set("version", env!("CARGO_PKG_VERSION"))?;
        engine.set("platform", "android")?;
        ctx.globals().set("engine", engine)?;
        Ok(())
    }
}
