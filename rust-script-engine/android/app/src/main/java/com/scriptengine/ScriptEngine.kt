package com.scriptengine

/**
 * Rust 脚本引擎的 JNI 接口
 *
 * 加载 libscript_engine.so 并提供 native 方法
 */
object ScriptEngine {

    init {
        System.loadLibrary("script_engine")
    }

    /**
     * 初始化脚本引擎
     * @return 引擎 ID，用于后续调用
     */
    external fun nativeInit(): Int

    /**
     * 执行 JavaScript 脚本
     * @param engineId 引擎 ID
     * @param script JavaScript 代码
     * @return 执行结果字符串
     */
    external fun nativeExecute(engineId: Int, script: String): String

    /**
     * 释放引擎资源
     * @param engineId 引擎 ID
     */
    external fun nativeRelease(engineId: Int)

    /**
     * 评估表达式返回布尔值
     * @param engineId 引擎 ID
     * @param expression JavaScript 表达式
     * @return 1=true, 0=false, -1=error
     */
    external fun nativeEvalBoolean(engineId: Int, expression: String): Int

    /**
     * 获取引擎版本信息
     * @return 版本字符串
     */
    external fun nativeGetVersion(): String

    /**
     * 设置 JNI 回调（Kotlin NativeCallback 对象）
     * @param callback NativeCallback 实例
     */
    external fun nativeSetCallback(callback: Any)
}
