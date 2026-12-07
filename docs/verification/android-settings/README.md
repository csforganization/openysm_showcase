# Android SIMD 与客户端设置验收

OpenYSM Showcase `1.2.0-dev.5+mc26.2` 从 `showcase-1.2.0-dev.4`（`f9128fb`）修复 Android 原生库选择及客户端设置写入。客户端继续使用原实例的 `config/openysm_showcase-client.toml`。HUD、人偶本机选择和贴图沿用已有文件。服务端会话仍从本地模式开始，公开外观由玩家主动选定。

## Android 原生库

- dev.4 在 Android OpenJDK 报告 `os.name=Linux` 时会选中桌面 Linux 库。其 ARM64 ELF 需要 `libc.so.6`、`libpthread.so.0` 等 glibc 库。dev.4 内嵌的 Zstandard 也在 x86_64 Bionic 中重现了相同问题，调用简短压缩时因缺少 `libpthread.so.0` 退出。
- dev.5 区分 Bionic 与桌面 Linux，从同一 JAR 加载 Android ARM64 NEON 或 x86_64 SSE2 渲染库。优先把原生库提取到启动器给出的 `MOD_ANDROID_RUNTIME` 目录，再尝试 JVM 临时目录。Zstandard 采用官方同版本 Android 二进制，几何走 Java 时也可使用它。原先五种桌面渲染库与 dev.4 逐字节相同。
- 复验使用 ZalithLauncher2 `2.2.1` APK 中的 Android OpenJDK `25.0.3-internal`，运行时构建源为 `7ee336e7a645dafdafaacfb5aa1152d5a6bb3078`。x86_64 使用 KVM 中的 AOSP Android 13（API 33），ARM64 使用 AOSP 同代 Bionic 加 QEMU 用户态，借用宿主 Linux 内核。两端以 `-Xcheck:jni` 调用实际打包 JAR，原生顶点与 Java 输出相符，MXC 导入、归档和公开运行包往返均通过。x86_64 还验证了启动器目录缺失时回退到 JVM 缓存，以及关闭 SIMD 时继续使用 Android Zstandard。 [启动器发布](https://github.com/ZalithLauncher/ZalithLauncher2/releases/tag/2.2.1) · [JDK 构建源](https://github.com/ZalithLauncher/Android-OpenJDK-Build/commit/7ee336e7a645dafdafaacfb5aa1152d5a6bb3078)
- 四个 Android 原生文件的 ELF 加载段均对齐到 16 KiB。Android 15 x86_64 的 16 KiB 模拟器验证了 Bionic 原生加载，所用 Zalith OpenJDK 构建在 `execve` 阶段因 4 KiB 加载段无法启动。完整 JNI 和模型验收在 4 KiB 环境完成。手机实体设备和 Android GPU 界面需单独验证。

## 设置读写与重启

Forge Config API Port `rSd3GiG8` 的 `ConfigValue.set` 只更新内存，`save` 调用配置跟踪器原子替换 TOML。修复后，首次提示的勾选确认立即保存，应用和保存按钮把所有有改动的项目一起保存。写入失败时回滚内存里的已应用值并保留草稿，界面给出重试提示。撤销和取消仍丢弃草稿。

- 隔离 JVM 对照确认旧写法在跨进程读回时丢失改动。注入写入失败后，设置和提示的内存值恢复。重试提交后第三个 JVM 读回确认状态、布尔项、音量及枚举。
- 三名真实 Fabric 客户端与隔离专服通过 TCP 验收。首次提示、跨三个分组的应用及仅配置入口的保存分别落盘。撤销和取消没有改变已保存 TOML。ViewerA 断线重连及启动新 JVM 后均恢复首次提示状态、通用设置、HUD、本机模型及非默认贴图。两次新连接均为本地模式，公开上传请求和正文均为 0。

## 复现

```bash
bash scripts/build-native.sh all
./gradlew build verifyNativeJar nativeSmokeTest showcasePressureTest
python3 -B scripts/showcase-multiplayer/run.py --actions --native \
  --action-source src/smoke/resources/mxc/showcase-actions.mxc
```

完整原生构建使用 Zig `0.15.2` 和 Android NDK r28c `28.2.13676358`。Android 冒烟入口 `org.openysm.showcase.AndroidRuntimeSmoke` 可由 Android 的 OpenJDK 25 运行。类路径包含安装 JAR、`smokeClasses` 及 smoke 资源、Minecraft 26.2 与依赖 JAR，入口参数为预期原生库提取目录。在启动器运行目录和 `java.io.tmpdir` 两条路径下分别执行。用 `-Dopenysm.showcase.disableNative=true` 复现 Java 几何回退。

[实测输出与摘要](<evidence.txt>)
