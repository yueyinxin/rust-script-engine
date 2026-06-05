#!/usr/bin/env pwsh

# Android 脚本引擎构建脚本

$ErrorActionPreference = "Stop"

$NDK = "C:/Users/yyx/AppData/Local/Android/Sdk/ndk/26.1.10909125"
$PROJECT_ROOT = $PSScriptRoot
$RUST_DIR = "$PROJECT_ROOT/rust"
$ANDROID_DIR = "$PROJECT_ROOT/android"
$JNILIBS_DIR = "$ANDROID_DIR/app/src/main/jniLibs"

Write-Host "=== Rust Script Engine 构建脚本 ===" -ForegroundColor Cyan

# 检查 NDK
if (-not (Test-Path $NDK)) {
    Write-Host "错误: NDK 未找到: $NDK" -ForegroundColor Red
    Write-Host "请安装 Android NDK 或修改脚本中的 NDK 路径" -ForegroundColor Yellow
    exit 1
}

# 检查 Rust
$rustVersion = rustc --version 2>$null
if (-not $rustVersion) {
    Write-Host "错误: Rust 未安装" -ForegroundColor Red
    exit 1
}
Write-Host "Rust 版本: $rustVersion" -ForegroundColor Green

# 检查 cargo-ndk
$cargoNdkVersion = cargo ndk --version 2>$null
if (-not $cargoNdkVersion) {
    Write-Host "安装 cargo-ndk..." -ForegroundColor Yellow
    cargo install cargo-ndk
}
Write-Host "cargo-ndk 版本: $cargoNdkVersion" -ForegroundColor Green

# 清理旧的 .so 文件
Write-Host "`n清理旧的构建文件..." -ForegroundColor Yellow
Remove-Item -Path "$JNILIBS_DIR/*" -Recurse -Force -ErrorAction SilentlyContinue

# 构建所有架构
$archs = @("arm64-v8a", "armeabi-v7a", "x86_64")

foreach ($arch in $archs) {
    Write-Host "`n构建 $arch..." -ForegroundColor Cyan

    $rustTarget = switch ($arch) {
        "arm64-v8a" { "aarch64-linux-android" }
        "armeabi-v7a" { "armv7-linux-androideabi" }
        "x86_64" { "x86_64-linux-android" }
    }

    $targetTriple = switch ($arch) {
        "arm64-v8a" { "aarch64-linux-android" }
        "armeabi-v7a" { "armv7-linux-androideabi" }
        "x86_64" { "x86_64-linux-android" }
    }

    Push-Location $RUST_DIR
    cargo ndk --target $targetTriple --platform 24 build --release
    Pop-Location

    # 复制 .so 文件
    $outputDir = "$JNILIBS_DIR/$arch"
    New-Item -ItemType Directory -Force -Path $outputDir | Out-Null

    $soFile = Get-ChildItem -Path "$RUST_DIR/target/$targetTriple/release/*.so" | Select-Object -First 1
    if ($soFile) {
        Copy-Item -Path $soFile.FullName -Destination "$outputDir/libscript_engine.so"
        Write-Host "  ✓ $arch 构建完成" -ForegroundColor Green
    } else {
        Write-Host "  ✗ $arch 构建失败" -ForegroundColor Red
    }
}

Write-Host "`n=== Rust 库构建完成 ===" -ForegroundColor Cyan
Write-Host "现在可以构建 Android APK: cd android && ./gradlew assembleDebug" -ForegroundColor Yellow
