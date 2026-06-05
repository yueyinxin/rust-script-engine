package com.scriptengine

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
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

        fun findColor(colorHex: String, x1: Int, y1: Int, x2: Int, y2: Int): String? {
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
                    if (pixels[dy * w + dx] == targetColor) {
                        return """{"x":${startX + dx},"y":${startY + dy}}"""
                    }
                }
            }
            return null
        }

        fun findMultiColor(firstColorHex: String, colorsJson: String): String? {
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

            for (y in 0 until h step 2) {
                for (x in 0 until w step 2) {
                    if (pixels[y * w + x] == firstColor) {
                        var allMatch = true
                        for ((dx, dy, expectedColor) in offsets) {
                            val px = x + dx; val py = y + dy
                            if (px < 0 || px >= w || py < 0 || py >= h || pixels[py * w + px] != expectedColor) {
                                allMatch = false; break
                            }
                        }
                        if (allMatch) return """{"x":$x,"y":$y}"""
                    }
                }
            }
            return null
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
