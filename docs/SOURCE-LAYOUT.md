# 源码结构与构建

[返回项目首页](../README.md) · [从源码构建](#从源码构建) · [验证与发布](#验证与发布)

## 源码从哪里看

| 目录 | 职责 | 建议从这里读起 |
| --- | --- | --- |
| [client](../client/) | 客户端逻辑、渲染、界面和资源 | [Fabric 客户端入口](../client/src/main/java/org/openysm/showcase/fabric/client/ShowcaseFabricClientMain.java#L30) · [外观联机](../client/src/main/java/org/openysm/showcase/publication/client/) |
| [server](../server/) | 专服和局域网房主逻辑 | [Fabric 服务端入口](../server/src/main/java/org/openysm/showcase/fabric/ShowcaseFabricServer.java#L21) · [外观、女仆和存档](../server/src/main/java/org/openysm/showcase/publication/server/) |
| [shared](../shared/) | 两端共用的模型格式、协议和 Fabric 注册 | [外观协议](../shared/src/main/java/org/openysm/showcase/publication/LookProtocol.java) |
| [native](../native/) | C++ 渲染计算 | [原生库构建脚本](../scripts/build-native.sh) |
| [src](../src/) | 开发单体入口、GameTest、联机和压力测试 | [联机测试说明](../scripts/showcase-multiplayer/README.md) |

[Gradle 设置](../settings.gradle)声明三个子项目。`:client` 和 `:server` 分别依赖 `:shared`，根 Loom 项目统一准备游戏编译依赖。[打包器](../scripts/package-showcase-sides.py)直接封装各模块 JAR 并检查依赖边界。专服打包会读取客户端的内置默认模型，生成校验用的摘要。模型本体和客户端代码都留在客户端包中。

## 从源码构建

准备 JDK 25、Python 3.11 或更新版本、[Zig 0.15.2](https://ziglang.org/download/#history) 和 [Android NDK r28c](https://github.com/android/ndk/releases/tag/r28c)。将 `ANDROID_NDK_HOME` 指向解压后的 NDK 目录。Windows 可以用 Git Bash 编译原生库，再用 `gradlew.bat` 构建。需要指定 Python 命令时加 `-PshowcasePython=python`。

在仓库根目录运行以下命令。如果要执行 Gradle 的 `clean`，请放在第一步之前，以免清掉刚生成的原生库。

```bash
bash scripts/build-native.sh all
./gradlew build assembleShowcaseDistributions nativeSmokeTest showcasePressureTest
```

只改一端时可以单独构建。专服用 `./gradlew :server:compileJava assembleShowcaseServer`，通用客户端用 `./gradlew :client:compileJava assembleShowcaseClient`。安装包从 `build/showcase-distributions/` 取，`build/libs/` 中的开发单体只供内部回归使用。

只做桌面原生开发时可以用 `bash scripts/build-native.sh desktop`。正式通用客户端还需要 Android 库。

| 可安装的产物 | Fabric ID | 安装位置 |
| --- | --- | --- |
| `openysm-showcase-client-fabric-*.jar` | `openysm_showcase_client` | 玩家客户端，包含渲染库和外观缓存逻辑 |
| `openysm-showcase-server-fabric-*.jar` | `openysm_showcase_server` | 按 Java 进程选择三个 x64 平台之一，供专服或开放局域网的房主使用 |

`build/showcase-distributions/` 里的一份通用客户端和三份专服 JAR 都内嵌相同的 `openysm_showcase_core`。核心包含共享协议、模型格式和两端共用的依赖，无需单独安装。客户端和服务端分别用 `-PshowcaseClientVersion=` 和 `-PshowcaseServerVersion=` 指定版本。核心内容变更时，更新 `-PshowcaseCoreVersion=`，审核[核心内容锁](../gradle/showcase-core-lock.json)并重新验证同一实例共装。只改外层包时可沿用原核心。

## 验证与发布

| 入口 | 验证内容 |
| --- | --- |
| `./gradlew build` | Fabric GameTest、独立模组身份、运行包、加密缓存、MoLang 和 Zstandard 互操作 |
| `./gradlew nativeSmokeTest` | 本机 JNI 和 Java 的顶点计算结果 |
| `./gradlew showcasePressureTest` | 格式边界、缓存、专服传输和两条渲染路径的压力测试 |
| `python3 -B scripts/smoke-showcase-server-codec.py <本机专服包> [--zstdnet <ZstdNet模组包>]` | 私有 JNI、Java 回退及可选的 ZstdNet 优先级 |

客户端和服务端各有独立的 Tag、签名清单与来源回执。按[发布与回退手册](verification/showcase-release-runbook.md)确认正式组合，按[联机测试说明](../scripts/showcase-multiplayer/README.md)验证多人同步与重启恢复。正式版 1.2.6 是固定的历史下限，开发版和候选包不纳入历史矩阵。两端发布记录见 [GitHub Releases](https://github.com/csforganization/openysm_showcase/releases)，单看 Latest 无法确定另一端的版本。

`build/` 是构建区，`run/` 存放独立实例，`.upstream-probe/` 可能包含离线依赖和验收证据。清理时保留在用实例、玩家数据和需要复用的依赖。发布产物、缓存和测试世界都留在 Git 跟踪范围之外。

[1.2.6 升级与回归](verification/showcase-1.2.6.md) · [早期压力测试](verification/stress-audit/README.md) · [性能数据](verification/deep-optimization/README.md) · [1.1.0 验证](verification/optimization/README.md) · [1.0.0 验证](verification/standalone/README.md) · [历史档案](archive/README.md)
