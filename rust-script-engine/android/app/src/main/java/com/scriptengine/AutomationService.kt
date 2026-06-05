package com.scriptengine

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * 自动化无障碍服务
 */
class AutomationService : AccessibilityService() {

    companion object {
        private const val TAG = "AutomationService"
        private const val DEFAULT_COLOR_TOLERANCE = 10
        private var instance: AutomationService? = null

        var cachedScreenshot: Bitmap? = null
            private set

        fun getInstance(): AutomationService? = instance

        fun isServiceEnabled(context: Context): Boolean {
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val componentName = ComponentName(context, AutomationService::class.java)
            val serviceName = componentName.flattenToString()
            return enabledServices.contains(serviceName)
        }

        // ===== 基础操作 =====

        fun performClick(x: Int, y: Int): Boolean {
            val service = instance ?: return false
            val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 10))
                .build()
            var result = false
            service.dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(description: GestureDescription?) { result = true }
            }, null)
            return result
        }

        fun performSwipe(x1: Int, y1: Int, x2: Int, y2: Int, duration: Int): Boolean {
            val service = instance ?: return false
            val path = Path().apply {
                moveTo(x1.toFloat(), y1.toFloat())
                lineTo(x2.toFloat(), y2.toFloat())
            }
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, duration.toLong()))
                .build()
            var result = false
            service.dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(description: GestureDescription?) { result = true }
            }, null)
            return result
        }

        fun findNodeByText(text: String): Int {
            val service = instance ?: return -1
            val root = service.rootInActiveWindow ?: return -1
            val nodes = root.findAccessibilityNodeInfosByText(text)
            if (nodes.isNotEmpty()) {
                val bounds = Rect()
                nodes[0].getBoundsInScreen(bounds)
                val centerX = (bounds.left + bounds.right) / 2
                val centerY = (bounds.top + bounds.bottom) / 2
                return (centerY shl 16) or centerX
            }
            return -1
        }

        fun showToast(message: String) {
            MainScope().launch {
                android.widget.Toast.makeText(instance, message, android.widget.Toast.LENGTH_SHORT).show()
            }
        }

        // ===== 截图（通过反射调用隐藏 API）=====

        fun takeScreenshot(): Bitmap? {
            val service = instance ?: return null
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return cachedScreenshot

            return try {
                val future = CompletableFuture<Bitmap>()

                // 通过反射调用 takeScreenshot 和处理 Screenshot 对象
                val takeScreenshotMethod = AccessibilityService::class.java.getMethod(
                    "takeScreenshot",
                    Int::class.javaPrimitiveType,
                    java.util.concurrent.Executor::class.java,
                    AccessibilityService.TakeScreenshotCallback::class.java
                )
                takeScreenshotMethod.invoke(
                    service,
                    android.view.Display.DEFAULT_DISPLAY,
                    service.mainExecutor,
                    object : AccessibilityService.TakeScreenshotCallback {
                        override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                            try {
                                val hardwareBuffer = screenshot.hardwareBuffer
                                val bitmap = Bitmap.wrapHardwareBuffer(hardwareBuffer, null)
                                    ?.copy(Bitmap.Config.ARGB_8888, true)
                                hardwareBuffer.close()

                                if (bitmap != null) {
                                    cachedScreenshot?.recycle()
                                    cachedScreenshot = bitmap
                                    Log.d(TAG, "Screenshot taken: ${bitmap.width}x${bitmap.height}")
                                }
                                future.complete(bitmap)
                            } catch (e: Exception) {
                                Log.e(TAG, "Screenshot processing error: ${e.message}", e)
                                future.complete(null)
                            }
                        }

                        override fun onFailure(errorCode: Int) {
                            Log.e(TAG, "Screenshot failed: errorCode=$errorCode")
                            future.complete(null)
                        }
                    }
                )

                future.get(3, TimeUnit.SECONDS)
            } catch (e: Exception) {
                Log.e(TAG, "takeScreenshot error: ${e.message}", e)
                cachedScreenshot
            }
        }

        // ===== 找色 =====

        fun getColor(x: Int, y: Int): String {
            val bitmap = cachedScreenshot ?: return "#000000"
            if (x < 0 || x >= bitmap.width || y < 0 || y >= bitmap.height) return "#000000"
            val pixel = bitmap.getPixel(x, y)
            return String.format("#%06X", 0xFFFFFF and pixel)
        }

        /**
         * 判断两个颜色是否在容差范围内相似
         * @param tolerance RGB 各通道允许的最大偏差（默认 10）
         */
        private fun colorSimilar(c1: Int, c2: Int, tolerance: Int): Boolean {
            return Math.abs(Color.red(c1) - Color.red(c2)) <= tolerance &&
                   Math.abs(Color.green(c1) - Color.green(c2)) <= tolerance &&
                   Math.abs(Color.blue(c1) - Color.blue(c2)) <= tolerance
        }

        fun findColor(colorHex: String, x1: Int, y1: Int, x2: Int, y2: Int, tolerance: Int = DEFAULT_COLOR_TOLERANCE): String? {
            val bitmap = cachedScreenshot ?: return null
            val targetColor = Color.parseColor(colorHex)

            val startX = maxOf(0, x1)
            val startY = maxOf(0, y1)
            val endX = minOf(bitmap.width - 1, x2)
            val endY = minOf(bitmap.height - 1, y2)

            val w = endX - startX + 1
            val h = endY - startY + 1
            if (w <= 0 || h <= 0) return null

            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, startX, startY, w, h)

            for (dy in 0 until h) {
                for (dx in 0 until w) {
                    if (colorSimilar(pixels[dy * w + dx], targetColor, tolerance)) {
                        return """{"x":${startX + dx},"y":${startY + dy}}"""
                    }
                }
            }
            return null
        }

        fun findMultiColor(firstColorHex: String, colorsJson: String, tolerance: Int = DEFAULT_COLOR_TOLERANCE, step: Int = 1): String? {
            val bitmap = cachedScreenshot ?: return null
            val firstColor = Color.parseColor(firstColorHex)

            val offsets = mutableListOf<Triple<Int, Int, Int>>()
            try {
                val arr = org.json.JSONArray(colorsJson)
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    offsets.add(Triple(
                        obj.getInt("dx"), obj.getInt("dy"),
                        Color.parseColor(obj.getString("color"))
                    ))
                }
            } catch (e: Exception) { return null }
            if (offsets.isEmpty()) return null

            val w = bitmap.width
            val h = bitmap.height
            val pixels = IntArray(w * h)
            bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

            for (y in 0 until h step step) {
                for (x in 0 until w step step) {
                    if (colorSimilar(pixels[y * w + x], firstColor, tolerance)) {
                        var allMatch = true
                        for ((dx, dy, expectedColor) in offsets) {
                            val px = x + dx; val py = y + dy
                            if (px < 0 || px >= w || py < 0 || py >= h || !colorSimilar(pixels[py * w + px], expectedColor, tolerance)) {
                                allMatch = false; break
                            }
                        }
                        if (allMatch) return """{"x":$x,"y":$y}"""
                    }
                }
            }
            return null
        }

        // ===== 找图 =====

        /**
         * 在截图中搜索模板图片
         * @param templatePath 模板图片文件路径
         * @param x1, y1, x2, y2 搜索区域
         * @param threshold 相似度阈值 (0.0~1.0)，默认 0.9
         * @param step 搜索步长，默认 2（值越大速度越快但可能漏检）
         * @return 匹配结果 JSON 或 null
         */
        fun findImage(templatePath: String, x1: Int, y1: Int, x2: Int, y2: Int, threshold: Double = 0.9, step: Int = 2): String? {
            val bitmap = cachedScreenshot ?: return null
            val template = BitmapFactory.decodeFile(templatePath) ?: return null

            val tw = template.width
            val th = template.height
            val bw = bitmap.width
            val bh = bitmap.height

            val startX = maxOf(0, x1)
            val startY = maxOf(0, y1)
            val endX = minOf(bw - tw, x2)
            val endY = minOf(bh - th, y2)

            if (endX <= startX || endY <= startY) {
                template.recycle()
                return null
            }

            val rw = endX - startX + 1
            val rh = endY - startY + 1

            // 一次性获取所有像素，避免逐位置重复读取
            val sPixels = IntArray(rw * rh)
            bitmap.getPixels(sPixels, 0, rw, startX, startY, rw, rh)

            val tPixels = IntArray(tw * th)
            template.getPixels(tPixels, 0, tw, 0, 0, tw, th)

            val colorTolerance = DEFAULT_COLOR_TOLERANCE
            val maxMismatch = (tw * th * (1.0 - threshold)).toInt()
            val totalPixels = tw * th

            var bestX = -1
            var bestY = -1
            var bestScore = 0.0

            search@ for (y in 0..(rh - th) step step) {
                for (x in 0..(rw - tw) step step) {
                    var match = 0
                    var mismatch = 0

                    for (ty in 0 until th) {
                        for (tx in 0 until tw) {
                            val si = (y + ty) * rw + (x + tx)
                            val ti = ty * tw + tx
                            if (colorSimilar(sPixels[si], tPixels[ti], colorTolerance)) {
                                match++
                            } else {
                                mismatch++
                                if (mismatch > maxMismatch) continue@search
                            }
                        }
                    }

                    val score = match.toDouble() / totalPixels
                    if (score > bestScore) {
                        bestScore = score
                        bestX = startX + x
                        bestY = startY + y
                        // 超过阈值且达到高分，提前返回
                        if (bestScore >= threshold && bestScore > 0.95) break@search
                    }
                }
            }

            template.recycle()

            return if (bestScore >= threshold) {
                """{"x":$bestX,"y":$bestY,"width":$tw,"height":$th,"similarity":${"%.4f".format(bestScore)}}"""
            } else null
        }
    }

    override fun onCreate() { super.onCreate(); instance = this; Log.i(TAG, "Service created") }
    override fun onDestroy() {
        instance = null; cachedScreenshot?.recycle(); cachedScreenshot = null
        super.onDestroy(); Log.i(TAG, "Service destroyed")
    }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
    override fun onServiceConnected() { super.onServiceConnected(); instance = this; Log.i(TAG, "Service connected") }
}
