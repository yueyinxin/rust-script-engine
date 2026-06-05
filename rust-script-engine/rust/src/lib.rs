//! Android 自动化脚本引擎 - Rust 核心
//!
//! 提供 JNI 入口，供 Android 层调用

use jni::objects::{JClass, JObject, JString};
use jni::sys::{jint, jstring};
use jni::JNIEnv;
use std::sync::Mutex;

mod runtime;
mod bridge;

use runtime::ScriptExecutor;

/// 全局脚本执行器存储
use std::collections::HashMap;
use once_cell::sync::Lazy;

static EXECUTORS: Lazy<Mutex<HashMap<i32, ScriptExecutor>>> = Lazy::new(|| Mutex::new(HashMap::new()));
static NEXT_ID: Lazy<Mutex<i32>> = Lazy::new(|| Mutex::new(0));

/// 生成新的执行器 ID
fn next_id() -> i32 {
    let mut id = NEXT_ID.lock().unwrap();
    *id += 1;
    *id
}

/// 初始化脚本引擎
#[no_mangle]
pub extern "C" fn Java_com_scriptengine_ScriptEngine_nativeInit(
    mut env: JNIEnv,
    _class: JClass,
) -> jint {
    android_logger::init_once(
        android_logger::Config::default()
            .with_max_level(log::LevelFilter::Info)
            .with_tag("ScriptEngine"),
    );

    log::info!("ScriptEngine initializing...");

    let id = next_id();
    let executor = ScriptExecutor::new();

    EXECUTORS.lock().unwrap().insert(id, executor);

    log::info!("ScriptEngine initialized with id: {}", id);
    id
}

/// 执行 JavaScript 脚本
#[no_mangle]
pub extern "C" fn Java_com_scriptengine_ScriptEngine_nativeExecute(
    mut env: JNIEnv,
    _class: JClass,
    executor_id: jint,
    script: JString,
) -> jstring {
    let code: String = env.get_string(&script).unwrap().into();

    log::info!(
        "Executing script (id={}): {}",
        executor_id,
        &code[..code.len().min(100)]
    );

    let executors = EXECUTORS.lock().unwrap();
    if let Some(executor) = executors.get(&executor_id) {
        match executor.execute(&code) {
            Ok(result) => {
                log::info!("Script executed successfully: {}", &result[..result.len().min(200)]);
                env.new_string(result).unwrap().into_raw()
            }
            Err(e) => {
                log::error!("Script execution error: {:?}", e);
                let error_msg = format!("Error: {}", e);
                env.new_string(error_msg).unwrap().into_raw()
            }
        }
    } else {
        log::error!("Invalid executor id: {}", executor_id);
        env.new_string("Error: Invalid executor id".to_string())
            .unwrap()
            .into_raw()
    }
}

/// 释放脚本执行器
#[no_mangle]
pub extern "C" fn Java_com_scriptengine_ScriptEngine_nativeRelease(
    mut env: JNIEnv,
    _class: JClass,
    executor_id: jint,
) {
    log::info!("Releasing executor: {}", executor_id);
    EXECUTORS.lock().unwrap().remove(&executor_id);
}

/// 评估表达式返回布尔值
#[no_mangle]
pub extern "C" fn Java_com_scriptengine_ScriptEngine_nativeEvalBoolean(
    mut env: JNIEnv,
    _class: JClass,
    executor_id: jint,
    expression: JString,
) -> jint {
    let code: String = env.get_string(&expression).unwrap().into();

    let executors = EXECUTORS.lock().unwrap();
    if let Some(executor) = executors.get(&executor_id) {
        match executor.eval_bool(&code) {
            Ok(result) => if result { 1 } else { 0 },
            Err(_) => -1,
        }
    } else {
        -1
    }
}

/// 获取引擎版本
#[no_mangle]
pub extern "C" fn Java_com_scriptengine_ScriptEngine_nativeGetVersion(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let version = concat!(
        "ScriptEngine v",
        env!("CARGO_PKG_VERSION"),
        " (QuickJS + rquickjs)"
    );
    env.new_string(version).unwrap().into_raw()
}

/// 设置 JNI 回调（Kotlin NativeCallback 对象）
#[no_mangle]
pub extern "C" fn Java_com_scriptengine_ScriptEngine_nativeSetCallback(
    mut env: JNIEnv,
    _class: JClass,
    callback: JObject,
) {
    log::info!("Setting JNI callback...");

    let jvm = match env.get_java_vm() {
        Ok(jvm) => jvm,
        Err(e) => {
            log::error!("Failed to get JavaVM: {:?}", e);
            return;
        }
    };

    let global_ref = match env.new_global_ref(&callback) {
        Ok(g) => g,
        Err(e) => {
            log::error!("Failed to create global ref: {:?}", e);
            return;
        }
    };

    bridge::set_jni_bridge(jvm, global_ref);
    log::info!("JNI callback bridge initialized");
}
