# Zstandard 打包瘦身验收

OpenYSM Showcase `1.2.0-dev.6+mc26.2` 构建时按目标平台裁剪内嵌的 `zstd-jni 1.6.0-1`。对照为 `showcase-1.2.0-dev.5`（`5be135a`）。

| 交付内容 | dev.5 | dev.6 | 缩减 |
| --- | ---: | ---: | ---: |
| 内嵌 `zstd-jni` | 6,560,279 字节 | 2,001,254 字节 | 69.49% |
| 完整模组 JAR | 14,241,149 字节 | 9,697,516 字节 | 31.90% |

构建在 Loom 生成内嵌依赖后保留 Windows、Linux、macOS 的六个 x64 和 ARM64 库，并同步精简 JAR 清单中的平台声明。裁掉了 AIX、FreeBSD、32 位平台及 `loongarch64`、`mips64`、`ppc64`、`ppc64le`、`riscv64` 和 `s390x` 的 12 个库。Windows ARM64 的保留依据是 Minecraft 26.2 的 LWJGL 运行库支持，该平台可以走 Java 渲染。两个 Android Bionic 库仍由外层提供。所有保留的原生库、56 个 Zstandard 类文件和依赖的 Fabric 模组 ID 都与 dev.5 一致。`verifyNativeJar` 检查实际发布包，拒绝缺文件和多余架构。 [Android 现有加载验证](<../android-settings/README.md>)

- 在 Linux x64 开启 `-Xcheck:jni`，用空的系统库搜索目录分别加载两个版本的内嵌 JAR。相同输入以第 6 级压缩得到逐字节一致的帧，两版本互相解码通过。帧 SHA-256 为 `a95831ba0a23144036a0e91ce68e8d4a41f17001fb274f44f7fb9a57b4ffb99b`。
- 精简包用于实际 Fabric TCP 验收。原生渲染组通过官方导出的 MXC 的导入、发布和播放检查，并验证客户端重启恢复设置。Java 渲染组验证了专服校验、两名观察端加载及加密磁盘缓存。观察端重启复用缓存时发出 0 次拉取请求、收到 0 字节模型正文。
- `build verifyNativeJar nativeSmokeTest showcasePressureTest` 通过。Windows x64 和 ARM64 DLL 的 PE 架构标记分别为 `0x8664` 和 `0xaa64`。本轮实机范围为 Linux x64，其他平台以包内文件与 dev.5 的逐字节比对为依据。

dev.5 SHA-256 `3aa900889638a61d787e28da4a8bfa28c57bcc3c1e84e4a9140760dcfa2dfbf6`。dev.6 SHA-256 `62ced9470894eb6eb4b7eb920450f55ca5b88f28de51360ca14f6fa330127777`。
