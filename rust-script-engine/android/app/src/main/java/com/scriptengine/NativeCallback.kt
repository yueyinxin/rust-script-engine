package com.scriptengine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Build
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream

/**
 * JNI 回调分发中心
 *
 * Rust 层通过 JNI 调用此类的 call() 方法，
 * 根据 method 分发到对应的 Android 功能
 */
class NativeCallback {

    companion object {
        private const val TAG = "NativeCallback"
    }

    /**
     * 被 Rust 通过 JNI 调用
     * @param method 方法名
     * @param params JSON 格式参数
     * @return 结果字符串
     */
    fun call(method: String, params: String): String {
        Log.d(TAG, "call: $method params: $params")
        return try {
            when (method) {
                "click" -> handleClick(params)
                "swipe" -> handleSwipe(params)
                "findNode" -> handleFindNode(params)
                "toast" -> handleToast(params)
                "screenSize" -> handleScreenSize()
                "takeScreenshot" -> handleTakeScreenshot()
                "getColor" -> handleGetColor(params)
                "findColor" -> handleFindColor(params)
                "findMultiColor" -> handleFindMultiColor(params)
                "findImage" -> handleFindImage(params)
                "detect" -> handleDetect(params)
                "detectFile" -> handleDetectFile(params)
                "loadImage" -> handleLoadImage(params)
                else -> {
                    Log.w(TAG, "Unknown method: $method")
                    "-1"
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error handling $method: ${e.message}", e)
            "-1"
        }
    }

    // ===== 基础操作 =====

    private fun handleClick(params: String): String {
        val json = JSONObject(params)
        val result = AutomationService.performClick(
            json.getInt("x"),
            json.getInt("y")
        )
        return if (result) "0" else "-1"
    }

    private fun handleSwipe(params: String): String {
        val json = JSONObject(params)
        val result = AutomationService.performSwipe(
            json.getInt("x1"), json.getInt("y1"),
            json.getInt("x2"), json.getInt("y2"),
            json.getInt("duration")
        )
        return if (result) "0" else "-1"
    }

    private fun handleFindNode(params: String): String {
        val json = JSONObject(params)
        val result = AutomationService.findNodeByText(json.getString("text"))
        return result.toString()
    }

    private fun handleToast(params: String): String {
        val json = JSONObject(params)
        AutomationService.showToast(json.getString("msg"))
        return "0"
    }

    private fun handleScreenSize(): String {
        val service = AutomationService.getInstance()
            ?: return """{"width":0,"height":0}"""
        val metrics = service.resources.displayMetrics
        return """{"width":${metrics.widthPixels},"height":${metrics.heightPixels}}"""
    }

    // ===== 截图 =====

    private fun handleTakeScreenshot(): String {
        if (AutomationService.getInstance() == null) {
            Log.e(TAG, "Accessibility service not running")
            return """{"error":"service_not_running","width":0,"height":0}"""
        }
        val bitmap = AutomationService.takeScreenshot()
            ?: return """{"error":"screenshot_failed","width":0,"height":0}"""
        return """{"width":${bitmap.width},"height":${bitmap.height}}"""
    }

    // ===== 找色 =====

    private fun handleGetColor(params: String): String {
        val json = JSONObject(params)
        val x = json.getInt("x")
        val y = json.getInt("y")
        val color = AutomationService.getColor(x, y)
        return color
    }

    private fun handleFindColor(params: String): String {
        val json = JSONObject(params)
        val result = AutomationService.findColor(
            json.getString("color"),
            json.optInt("x1", 0),
            json.optInt("y1", 0),
            json.optInt("x2", Int.MAX_VALUE),
            json.optInt("y2", Int.MAX_VALUE),
            json.optInt("tolerance", 10)
        )
        return result ?: "null"
    }

    private fun handleFindMultiColor(params: String): String {
        val json = JSONObject(params)
        val result = AutomationService.findMultiColor(
            json.getString("firstColor"),
            json.getString("colors"),
            json.optInt("tolerance", 10),
            json.optInt("step", 1)
        )
        return result ?: "null"
    }

    private fun handleFindImage(params: String): String {
        val json = JSONObject(params)
        val rawPath = json.optString("path", "")
        if (rawPath.isEmpty()) return """{"error":"path is required"}"""
        val resolvedPath = resolvePath(rawPath)
        val result = AutomationService.findImage(
            resolvedPath,
            json.optInt("x1", 0),
            json.optInt("y1", 0),
            json.optInt("x2", Int.MAX_VALUE),
            json.optInt("y2", Int.MAX_VALUE),
            json.optDouble("threshold", 0.9),
            json.optInt("step", 2)
        )
        return result ?: "null"
    }

    // ===== YOLO 检测 =====

    private fun handleDetect(params: String): String {
        val json = JSONObject(params)
        val modelPath = json.optString("modelPath", "")
        val imagePath = json.optString("imagePath", "")
        val confidence = json.optDouble("confidence", 0.5).toFloat()

        // 支持通过 modelPath 传递图片路径，格式: "modelPath|imagePath"
        val actualModelPath: String
        val actualImagePath: String
        if (modelPath.contains("|")) {
            val parts = modelPath.split("|", limit = 2)
            actualModelPath = parts[0]
            actualImagePath = parts[1]
        } else {
            actualModelPath = modelPath
            actualImagePath = imagePath
        }

        // 优先从文件加载图片，否则用截图
        val bitmap = if (actualImagePath.isNotEmpty()) {
            // 尝试多种路径解析
            val resolvedPath = resolvePath(actualImagePath)
            val file = File(resolvedPath)
            if (!file.exists()) {
                Log.e(TAG, "Image not found: $resolvedPath (original: $actualImagePath)")
                return """[{"error":"image not found: $resolvedPath"}]"""
            }
            Log.d(TAG, "Loading image: $resolvedPath (${file.length()} bytes)")
            try {
                val fis = FileInputStream(file)
                val bmp = BitmapFactory.decodeStream(fis)
                fis.close()
                if (bmp == null) {
                    Log.e(TAG, "Failed to decode image stream")
                    return """[{"error":"failed to decode image"}]"""
                }
                Log.d(TAG, "Loaded image from file: ${bmp.width}x${bmp.height}")
                // 缓存供后续找色使用
                AutomationService.cachedScreenshot?.recycle()
                try {
                    val field = AutomationService::class.java.getDeclaredField("cachedScreenshot")
                    field.isAccessible = true
                    field.set(null, bmp)
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to cache image: ${e.message}")
                }
                bmp
            } catch (e: Exception) {
                Log.e(TAG, "Failed to read image: ${e.message}", e)
                return """[{"error":"failed to read image: ${e.message}"}]"""
            }
        } else {
            AutomationService.cachedScreenshot
                ?: AutomationService.takeScreenshot()
                ?: return "[]"
        }

        // 获取检测器并加载模型
        val detector = YoloDetector.getInstance()
        if (actualModelPath.isNotEmpty()) {
            val resolvedModelPath = resolvePath(actualModelPath)
            detector.loadModel(resolvedModelPath)
        }

        val detections = detector.detect(bitmap, confidence)
        val result = detectionsToJson(detections)
        Log.d(TAG, "detect result: $result")
        return result
    }

    private fun handleDetectFile(params: String): String {
        val json = JSONObject(params)
        val imagePath = json.optString("imagePath", "")
        val modelPath = json.optString("modelPath", "")
        val confidence = json.optDouble("confidence", 0.5).toFloat()

        if (imagePath.isEmpty()) {
            return """[{"error":"imagePath is required"}]"""
        }

        val imageFile = File(imagePath)
        if (!imageFile.exists()) {
            return """[{"error":"image not found: $imagePath"}]"""
        }

        val bitmap = BitmapFactory.decodeFile(imagePath)
            ?: return """[{"error":"failed to decode image"}]"""

        Log.d(TAG, "Loaded image: ${bitmap.width}x${bitmap.height} from $imagePath")

        val detector = YoloDetector.getInstance()
        if (modelPath.isNotEmpty()) {
            detector.loadModel(modelPath)
        }

        val detections = detector.detect(bitmap, confidence)

        // 缓存图片供后续找色使用
        AutomationService.cachedScreenshot?.recycle()
        try {
            val field = AutomationService::class.java.getDeclaredField("cachedScreenshot")
            field.isAccessible = true
            field.set(null, bitmap)
        } catch (e: Exception) { Log.w(TAG, "Failed to cache: ${e.message}") }

        return detectionsToJson(detections)
    }

    private fun handleLoadImage(params: String): String {
        val json = JSONObject(params)
        val imagePath = json.optString("path", "")
        if (imagePath.isEmpty()) return """{"error":"path is required"}"""

        val file = File(imagePath)
        if (!file.exists()) return """{"error":"file not found: $imagePath"}"""

        val bitmap = BitmapFactory.decodeFile(imagePath)
            ?: return """{"error":"failed to decode image"}"""

        AutomationService.cachedScreenshot?.recycle()
        try {
            val field = AutomationService::class.java.getDeclaredField("cachedScreenshot")
            field.isAccessible = true
            field.set(null, bitmap)
        } catch (e: Exception) {}

        return """{"width":${bitmap.width},"height":${bitmap.height}}"""
    }

    private fun detectionsToJson(detections: List<YoloDetector.Detection>): String {
        val arr = JSONArray()
        for (d in detections) {
            val obj = JSONObject()
            obj.put("label", d.label)
            obj.put("confidence", d.confidence.toDouble())
            obj.put("x", d.x)
            obj.put("y", d.y)
            obj.put("w", d.w)
            obj.put("h", d.h)
            arr.put(obj)
        }
        return arr.toString()
    }

    /**
     * 解析文件路径：原始路径 → app内部filesDir → app外部filesDir
     */
    private fun resolvePath(path: String): String {
        if (File(path).exists()) return path

        val fileName = path.substringAfterLast("/")
        val ctx = AutomationService.getInstance()
        if (ctx != null) {
            // app 内部 filesDir
            val intFile = File(ctx.filesDir, fileName)
            if (intFile.exists()) return intFile.absolutePath

            // app 外部 filesDir
            ctx.getExternalFilesDir(null)?.let { extDir ->
                val extFile = File(extDir, fileName)
                if (extFile.exists()) return extFile.absolutePath
            }
        }
        return path
    }
}
