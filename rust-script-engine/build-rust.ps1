# 手动构建 Rust Android 库
$ErrorActionPreference = "Stop"

$env:PATH += ";$env:USERPROFILE\.cargo\bin"
$PROJECT_ROOT = "D:\workspace\rust-script-engine"
$RUST_DIR = "$PROJECT_ROOT\rust"
$NDK = "D:\workspace\android-ndk\android-ndk-26.1.10909125"
$JNILIBS_DIR = "$PROJECT_ROOT\android\app\src\main\jniLibs"

Write-Host "=== 手动构建 Rust Android 库 ===" -ForegroundColor Cyan

# 构建配置
$targets = @{
    "arm64-v8a" = "aarch64-linux-android"
    "armeabi-v7a" = "armv7-linux-androideabi"
    "x86_64" = "x86_64-linux-android"
}

foreach ($arch in $targets.Keys) {
    $target = $targets[$arch]
    Write-Host "`n构建 $arch ($target)..." -ForegroundColor Cyan

    # 设置环境变量
    $env:CARGO_BUILD_TARGET = $target
    $env:AR = "$NDK\toolchains\llvm\prebuilt\windows-x86_64\bin\llvm-ar.exe"
    $env:CC = "$NDK\toolchains\llvm\prebuilt\windows-x86_64\bin\clang.exe"
    $env:CXX = "$NDK\toolchains\llvm\prebuilt\windows-x86_64\bin\clang++.exe"

    # 检查 target 是否已安装
    $targetInstalled = & rustup target list --installed | Select-String $target
    if (-not $targetInstalled) {
        Write-Host "  安装 target: $target" -ForegroundColor Yellow
        & rustup target add $target
    }

    # 构建
    Push-Location $RUST_DIR
    cargo build --release --target $target
    Pop-Location

    # 复制 .so 文件
    $outputDir = "$JNILIBS_DIR\$arch"
    New-Item -ItemType Directory -Force -Path $outputDir | Out-Null

    $soPath = "$RUST_DIR\target\$target\release\libscript_engine.so"
    if (Test-Path $soPath) {
        Copy-Item -Path $soPath -Destination "$outputDir\libscript_engine.so"
        Write-Host "  ✓ $arch 完成" -ForegroundColor Green
    } else {
        Write-Host "  ✗ 未找到 .so 文件" -ForegroundColor Red
    }
}

Write-Host "`n=== 构建完成 ===" -ForegroundColor Cyan
