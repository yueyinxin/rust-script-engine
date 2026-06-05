package com.scriptengine

import android.graphics.Bitmap
import android.util.Log
import ai.onnxruntime.*
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * YOLO 目标检测器
 *
 * 使用 ONNX Runtime 加载用户提供的 YOLOv8 ONNX 模型并执行推理
 */
class YoloDetector private constructor() {

    companion object {
        private const val TAG = "YoloDetector"
        private const val INPUT_SIZE = 640

        @Volatile
        private var instance: YoloDetector? = null

        fun getInstance(): YoloDetector {
            return instance ?: synchronized(this) {
                YoloDetector().also { instance = it }
            }
        }

        // COCO 80 类标签（默认）
        val COCO_LABELS = listOf(
            "person", "bicycle", "car", "motorcycle", "airplane",
            "bus", "train", "truck", "boat", "traffic light",
            "fire hydrant", "stop sign", "parking meter", "bench", "bird",
            "cat", "dog", "horse", "sheep", "cow",
            "elephant", "bear", "zebra", "giraffe", "backpack",
            "umbrella", "handbag", "tie", "suitcase", "frisbee",
            "skis", "snowboard", "sports ball", "kite", "baseball bat",
            "baseball glove", "skateboard", "surfboard", "tennis racket", "bottle",
            "wine glass", "cup", "fork", "knife", "spoon",
            "bowl", "banana", "apple", "sandwich", "orange",
            "broccoli", "carrot", "hot dog", "pizza", "donut",
            "cake", "chair", "couch", "potted plant", "bed",
            "dining table", "toilet", "tv", "laptop", "mouse",
            "remote", "keyboard", "cell phone", "microwave", "oven",
            "toaster", "sink", "refrigerator", "book", "clock",
            "vase", "scissors", "teddy bear", "hair drier", "toothbrush"
        )
    }

    private var session: OrtSession? = null
    private var env: OrtEnvironment? = null
    private var currentModelPath: String? = null
    private var labels: List<String> = COCO_LABELS

    /**
     * 加载 ONNX 模型
     * @param modelPath 模型文件的绝对路径
     */
    fun loadModel(modelPath: String) {
        if (modelPath == currentModelPath && session != null) {
            Log.d(TAG, "Model already loaded: $modelPath")
            return
        }

        try {
            // 释放旧模型
            session?.close()

            env = OrtEnvironment.getEnvironment()
            val modelFile = File(modelPath)
            if (!modelFile.exists()) {
                Log.e(TAG, "Model file not found: $modelPath")
                return
            }

            // 先尝试 NNAPI，失败则回退 CPU
            session = try {
                val opts = OrtSession.SessionOptions()
                opts.addNnapi()
                opts.setIntraOpNumThreads(4)
                Log.i(TAG, "Trying NNAPI...")
                val s = env?.createSession(modelPath, opts)
                Log.i(TAG, "Model loaded with NNAPI: $modelPath")
                s
            } catch (e: Exception) {
                Log.w(TAG, "NNAPI failed, falling back to CPU: ${e.message}")
                val opts = OrtSession.SessionOptions()
                opts.setIntraOpNumThreads(4)
                val s = env?.createSession(modelPath, opts)
                Log.i(TAG, "Model loaded with CPU: $modelPath")
                s
            }

            currentModelPath = modelPath
            Log.i(TAG, "Input names: ${session?.inputNames}")
            Log.i(TAG, "Output names: ${session?.outputNames}")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load model: ${e.message}", e)
            session = null
            currentModelPath = null
        }
    }

    /**
     * 执行目标检测
     * @param bitmap 输入图像
     * @param confidenceThreshold 置信度阈值 (默认 0.5)
     * @return 检测结果列表
     */
    fun detect(bitmap: Bitmap, confidenceThreshold: Float = 0.5f): List<Detection> {
        val sess = session ?: run {
            Log.e(TAG, "Model not loaded")
            return emptyList()
        }

        return try {
            // 保存原始尺寸用于坐标还原
            val origWidth = bitmap.width
            val origHeight = bitmap.height

            // 预处理：缩放 + 归一化
            val inputTensor = preprocessImage(bitmap)

            // 推理
            val inputName = sess.inputNames.iterator().next()
            val results = sess.run(mapOf(inputName to inputTensor))

            // 后处理
            val outputTensor = results[0] as OnnxTensor
            postprocess(outputTensor, confidenceThreshold, origWidth, origHeight)
        } catch (e: Exception) {
            Log.e(TAG, "Detection failed: ${e.message}", e)
            emptyList()
        }
    }

    /**
     * 预处理图像：缩放到 640x640，NCHW 格式归一化到 [0,1]
     */
    private fun preprocessImage(bitmap: Bitmap): OnnxTensor {
        val resized = Bitmap.createScaledBitmap(bitmap, INPUT_SIZE, INPUT_SIZE, true)

        val floatValues = FloatArray(3 * INPUT_SIZE * INPUT_SIZE)
        val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
        resized.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)

        for (i in pixels.indices) {
            val pixel = pixels[i]
            // CHW 格式，RGB 归一化到 [0, 1]
            floatValues[i] = ((pixel shr 16) and 0xFF) / 255.0f                  // R
            floatValues[INPUT_SIZE * INPUT_SIZE + i] = ((pixel shr 8) and 0xFF) / 255.0f  // G
            floatValues[2 * INPUT_SIZE * INPUT_SIZE + i] = (pixel and 0xFF) / 255.0f      // B
        }

        val buffer = ByteBuffer.allocateDirect(floatValues.size * 4)
        buffer.order(ByteOrder.nativeOrder())
        buffer.asFloatBuffer().put(floatValues)

        val shape = longArrayOf(1, 3, INPUT_SIZE.toLong(), INPUT_SIZE.toLong())
        return OnnxTensor.createTensor(env, buffer.asFloatBuffer(), shape)
    }

    /**
     * 后处理 YOLOv8 输出
     * YOLOv8 输出格式: [1, 84, 8400] (84 = 4 bbox + 80 classes)
     * 或自定义模型可能是 [1, num_classes+4, num_predictions]
     */
    private fun postprocess(
        output: OnnxTensor,
        confThreshold: Float,
        origWidth: Int,
        origHeight: Int
    ): List<Detection> {
        val detections = mutableListOf<Detection>()
        val shape = output.info.shape
        val buffer = output.floatBuffer

        // shape = [1, channels, num_predictions]
        val channels = shape[1].toInt()
        val numPredictions = shape[2].toInt()
        val numClasses = channels - 4

        Log.d(TAG, "Output shape: channels=$channels predictions=$numPredictions classes=$numClasses")

        // 缩放比例
        val scaleX = origWidth.toFloat() / INPUT_SIZE
        val scaleY = origHeight.toFloat() / INPUT_SIZE

        // 解析检测结果
        val candidates = mutableListOf<Detection>()

        for (i in 0 until numPredictions) {
            // YOLOv8: channels 维度上 [cx, cy, w, h, class1_score, class2_score, ...]
            val cx = buffer[i] * scaleX                           // channel 0
            val cy = buffer[numPredictions + i] * scaleY          // channel 1
            val w = buffer[2 * numPredictions + i] * scaleX       // channel 2
            val h = buffer[3 * numPredictions + i] * scaleY       // channel 3

            // 找到最大类别分数
            var maxScore = 0f
            var maxClassIdx = 0
            for (c in 0 until numClasses) {
                val score = buffer[(4 + c) * numPredictions + i]
                if (score > maxScore) {
                    maxScore = score
                    maxClassIdx = c
                }
            }

            if (maxScore >= confThreshold) {
                val left = (cx - w / 2).toInt().coerceAtLeast(0)
                val top = (cy - h / 2).toInt().coerceAtLeast(0)
                val width = w.toInt()
                val height = h.toInt()

                val label = if (maxClassIdx < labels.size) labels[maxClassIdx] else "class_$maxClassIdx"

                candidates.add(Detection(label, maxScore, left, top, width, height))
            }
        }

        // NMS（非极大值抑制）
        val sorted = candidates.sortedByDescending { it.confidence }
        val selected = mutableListOf<Detection>()

        for (det in sorted) {
            var shouldKeep = true
            for (sel in selected) {
                if (iou(det, sel) > 0.45f) {
                    shouldKeep = false
                    break
                }
            }
            if (shouldKeep) {
                selected.add(det)
            }
        }

        Log.d(TAG, "Detected ${selected.size} objects (from ${candidates.size} candidates)")
        return selected
    }

    /**
     * 计算两个检测框的 IoU（交并比）
     */
    private fun iou(a: Detection, b: Detection): Float {
        val x1 = maxOf(a.x, b.x)
        val y1 = maxOf(a.y, b.y)
        val x2 = minOf(a.x + a.w, b.x + b.w)
        val y2 = minOf(a.y + a.h, b.y + b.h)

        val intersection = maxOf(0, x2 - x1) * maxOf(0, y2 - y1)
        val areaA = a.w * a.h
        val areaB = b.w * b.h
        val union = areaA + areaB - intersection

        return if (union > 0) intersection.toFloat() / union else 0f
    }

    /**
     * 检测结果数据类
     */
    data class Detection(
        val label: String,
        val confidence: Float,
        val x: Int,
        val y: Int,
        val w: Int,
        val h: Int
    )
}
