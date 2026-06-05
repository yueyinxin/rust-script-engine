//! NDK 构建配置

fn main() {
    // 链接到 Android log 库
    println!("cargo:rustc-link-lib=log");

    // 设置目标架构
    let target = std::env::var("TARGET").unwrap();
    println!("Building for target: {}", target);

    // Android 特定的配置
    if target.contains("android") {
        println!("cargo:rustc-cfg=android");
    }
}
