# Rust Script Engine for Android

一个基于 Rust 的 Android 自动化脚本引擎，支持 JavaScript ES5/ES6 语法。

## 功能特性

- ✅ JavaScript ES5/ES6 支持 (基于 QuickJS + rquickjs)
- ✅ 无障碍服务自动化 (点击、滑动、节点查找)
- ✅ Rust 核心 + Kotlin/Java 混合架构
- ✅ JNI 高性能桥接

## 项目结构

```
rust-script-engine/
├── rust/              # Rust 核心引擎
│   ├── src/
│   │   ├── lib.rs        # JNI 入口
│   │   ├── runtime.rs     # JS 运行时
│   │   └── bridge.rs      # Android API 桥接
│   └── Cargo.toml
├── android/           # Android 项目
│   ├── app/
│   │   └── src/main/
│   │       ├── java/com/scriptengine/
│   │       │   ├── MainActivity.kt
│   │       │   ├── ScriptEngine.kt
│   │       │   └── AutomationService.kt
│   │       └── jniLibs/     # 编译后的 .so
│   └── build.gradle.kts
└── build-apk.ps1      # 构建脚本
```

## 构建步骤

### 前置要求

1. Android SDK + NDK (推荐 NDK 26.x)
2. Rust 工具链
3. Gradle 8.4+

### 1. 安装 cargo-ndk

```bash
cargo install cargo-ndk
```

### 2. 修改 NDK 路径

编辑 `.cargo/config.toml`，将 NDK 路径修改为你本地的路径：

```toml
[target.aarch64-linux-android]
clang = "你的本地路径/ndk/版本号/toolchains/llvm/prebuilt/系统/bin/clang.exe"
```

### 3. 构建库

```bash
.\build-apk.ps1
```

### 4. 构建 APK

```bash
cd android
.\gradlew assembleDebug
```

### 5. 安装测试

```bash
adb install app\build\outputs\apk\debug\app-debug.apk
```

## JavaScript API

```javascript
// 点击坐标
click(x, y);

// 滑动
swipe(x1, y1, x2, y2, duration);

// 查找节点
const nodeId = findNode("按钮文本");

// 显示提示
toast("消息");

// 延迟
sleep(1000);

// 获取屏幕尺寸
const { width, height } = screenSize();
```

## ES6 特性支持

```javascript
// 箭头函数
const wait = (ms) => new Promise(resolve => setTimeout(resolve, ms));

// async/await (需要 polyfill 支持)
async function autoSwipe() {
    for (let i = 0; i < 5; i++) {
        await swipe(100, 500, 500, 500, 300);
        await wait(1000);
    }
}

// 解构赋值
const { click, swipe } = engine;

// 模板字符串
toast(`执行完成，共 ${count} 次操作`);
```

## 权限说明

| 权限 | 用途 |
|-----|------|
| BIND_ACCESSIBILITY_SERVICE | 无障碍服务，执行点击/滑动 |
| WRITE_SETTINGS | 系统设置（可选） |
| INTERNET | 云脚本（可选） |

## 依赖

- Rust: `rquickjs`, `jni`, `tokio`
- Android: `androidx.core`, `material`

## License

MIT
