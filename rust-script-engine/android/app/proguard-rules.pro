# NativeCallback (called from Rust via JNI)
-keep class com.scriptengine.NativeCallback { *; }

# YoloDetector
-keep class com.scriptengine.YoloDetector { *; }
-keep class com.scriptengine.YoloDetector$Detection { *; }
-keep class com.scriptengine.YoloDetector$Companion { *; }

# ScriptEngine JNI
-keep class com.scriptengine.ScriptEngine { *; }

# AutomationService
-keep class com.scriptengine.AutomationService { *; }

# ONNX Runtime
-dontwarn ai.onnxruntime.**
-keep class ai.onnxruntime.** { *; }
