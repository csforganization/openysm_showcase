# 服务端 1.2.4 定版验收

Minecraft 26.2，JDK 25，Linux x64。`build nativeSmokeTest showcasePressureTest` 通过，含 4 项必需 GameTest、3 轮 64 路传输压力及断线重入回归。原代码在模拟发送回调取消同一轮后续任务时复现 `Download already released`；修复后断线、分片发送中止和共享读取失败都只清理一次。该复现不确定事故现场首次取消的来源。

Fabric Loader 0.19.5 / API 0.161.1+26.2：正式归档客户端 1.2.2、1.2.3、1.2.4 分别连接服务端 1.2.1、1.2.2、1.2.3、1.2.4，共 12 组。`compat_matrix.py` 跑既有九组，另用 `run.py --release-smoke --compat-pair` 对新服执行 c17-s20、c19-s20、c20-s20，均通过 PLAY、协商、公开传输、旧版过滤或新版组装、OP4、保存停服。新服 Linux 包 SHA-256 为 `64e69646bb9a06f6b4cdc2891ad9a02c4840e12a61f00d42dcc16c2e6a7fad1f`。

三平台 x64 服务端包与已发布客户端 1.2.4 的内嵌核心字节相同。Linux 压缩探针覆盖私有 JNI、ZstdNet 和 Java 回退。Windows、macOS 只核对归档、依赖和原生库架构。签发、发布及部署另验，以签名来源回执、GitHub Release 和本机验收记录为准。
