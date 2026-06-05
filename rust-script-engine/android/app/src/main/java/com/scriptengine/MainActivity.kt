package com.scriptengine

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : AppCompatActivity() {

    private var scriptEngineId: Int = -1
    private var selectedImagePath: String = ""
    private var modelPath: String = ""

    // 图片选择器
    private val pickImage = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let {
            try {
                // 复制图片到内部存储
                val imageFile = File(filesDir, "detect_image.jpg")
                contentResolver.openInputStream(it)?.use { input ->
                    imageFile.outputStream().use { output -> input.copyTo(output) }
                }
                selectedImagePath = imageFile.absolutePath

                // 同时尝试复制模型文件到内部存储
                ensureModelReady()

                findViewById<TextView>(R.id.tvImagePath).text =
                    "图片: ${imageFile.name} (${imageFile.length()/1024}KB)"
                showToast("图片已选择")
            } catch (e: Exception) {
                showToast("失败: ${e.message}")
            }
        }
    }

    private fun ensureModelReady() {
        val dest = File(filesDir, "yolov8n.onnx")
        if (dest.exists() && dest.length() > 0) {
            modelPath = dest.absolutePath
            return
        }
        // 尝试从多个位置复制模型
        val sources = listOf(
            File("/sdcard/models/yolov8n.onnx"),
            File(getExternalFilesDir(null), "yolov8n.onnx")
        )
        for (src in sources) {
            if (src.exists()) {
                try {
                    src.inputStream().use { input ->
                        dest.outputStream().use { output -> input.copyTo(output) }
                    }
                    modelPath = dest.absolutePath
                    Log.d("MainActivity", "Model copied: $modelPath")
                    return
                } catch (e: Exception) {
                    Log.w("MainActivity", "Failed to copy from ${src.path}: ${e.message}")
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // 初始化脚本引擎
        try {
            scriptEngineId = ScriptEngine.nativeInit()
            val callback = NativeCallback()
            ScriptEngine.nativeSetCallback(callback)
            showToast("Script Engine 初始化成功")
        } catch (e: Exception) {
            showToast("初始化失败: ${e.message}")
        }

        checkAccessibilityService()

        // 选择图片按钮
        findViewById<Button>(R.id.btnPickImage).setOnClickListener {
            pickImage.launch("image/*")
        }

        // 加载示例
        findViewById<Button>(R.id.btnExample).setOnClickListener {
            loadExampleScript()
        }

        // 运行脚本
        findViewById<Button>(R.id.btnRun).setOnClickListener {
            val script = findViewById<EditText>(R.id.etScript).text.toString()
            runScript(script)
        }

        val version = ScriptEngine.nativeGetVersion()
        findViewById<TextView>(R.id.tvVersion).text = version
    }

    private fun checkAccessibilityService() {
        val isServiceEnabled = AutomationService.isServiceEnabled(this)
        val statusText = findViewById<TextView>(R.id.tvServiceStatus)
        if (isServiceEnabled) {
            statusText.text = "无障碍服务: 已启用"
            statusText.setTextColor(0xFF4CAF50.toInt())
        } else {
            statusText.text = "无障碍服务: 未启用"
            statusText.setTextColor(0xFFF44336.toInt())
        }
    }

    private fun runScript(script: String) {
        if (scriptEngineId < 0) { showToast("引擎未初始化"); return }
        CoroutineScope(Dispatchers.Main).launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    ScriptEngine.nativeExecute(scriptEngineId, script)
                }
                findViewById<TextView>(R.id.tvOutput).text = result
                showToast("执行完成")
            } catch (e: Exception) {
                showToast("错误: ${e.message}")
            }
        }
    }

    private fun loadExampleScript() {
        val img = if (selectedImagePath.isNotEmpty()) selectedImagePath else ""
        val mdl = if (modelPath.isNotEmpty()) modelPath else "/sdcard/models/yolov8n.onnx"

        val example = """
// ===== 找色找图测试脚本 =====
var r = [];

// 1. 截图
var screenStr = takeScreenshot();
var screen = JSON.parse(screenStr);
if (screen.error) {
  r.push("截图失败: " + screen.error);
} else {
  r.push("截图: " + screen.width + "x" + screen.height);

  // 2. 取色测试
  var cx = Math.floor(screen.width / 2);
  var cy = Math.floor(screen.height / 2);
  var centerColor = getColor(cx, cy);
  r.push("中心色: " + centerColor);

  // 3. 找色测试（带容差 20）
  var colorResult = findColor(centerColor, 0, 0, screen.width, screen.height, 20);
  if (colorResult !== "null") {
    var pos = JSON.parse(colorResult);
    r.push("找色命中: (" + pos.x + ", " + pos.y + ")");
  } else {
    r.push("找色: 未找到匹配颜色");
  }

  // 4. 多点找色测试（带容差 15）
  var multiResult = findMultiColor(
    centerColor,
    '[{"dx":10,"dy":0,"color":"' + centerColor + '"},' +
    '{"dx":0,"dy":10,"color":"' + centerColor + '"}]',
    15
  );
  if (multiResult !== "null") {
    var mpos = JSON.parse(multiResult);
    r.push("多点找色命中: (" + mpos.x + ", " + mpos.y + ")");
  } else {
    r.push("多点找色: 未找到匹配");
  }
}

// 5. 屏幕尺寸
var sizeStr = screenSize();
var size = JSON.parse(sizeStr);
r.push("屏幕: " + size.width + "x" + size.height);

// 6. 找图测试（需要模板图片路径）
var tplPath = "/sdcard/template.png";
var imgResult = findImage(tplPath, 0, 0, size.width, size.height, 0.9);
if (imgResult !== "null") {
  var ipos = JSON.parse(imgResult);
  r.push("找图命中: (" + ipos.x + ", " + ipos.y + ") 相似度: " + ipos.similarity);
} else {
  r.push("找图: 未找到匹配 (请放置模板图片到 " + tplPath + ")");
}

// 7. YOLO 检测
var imgPath = "$img";
var mdlPath = "$mdl";
var detStr;
if (imgPath.length > 0) {
  detStr = detect(mdlPath + "|" + imgPath);
} else {
  detStr = detect(mdlPath);
}
var objects = JSON.parse(detStr);
if (objects.length > 0 && objects[0].error) {
  r.push("检测失败: " + objects[0].error);
} else if (objects.length === 0) {
  r.push("未检测到对象");
} else {
  r.push("检测到 " + objects.length + " 个对象:");
  for (var i = 0; i < objects.length; i++) {
    var o = objects[i];
    r.push("  " + o.label + " " + (o.confidence * 100).toFixed(1) + "%");
  }
}

r.join("\\n");
        """.trimIndent()
        findViewById<EditText>(R.id.etScript).setText(example)
    }

    private fun showToast(message: String) {
        runOnUiThread { Toast.makeText(this, message, Toast.LENGTH_SHORT).show() }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (scriptEngineId >= 0) ScriptEngine.nativeRelease(scriptEngineId)
    }
}
