# 三模块结构验收

候选：客户端 `1.2.0-dev.42+mc26.2`，专服 `1.2.0-dev.43+mc26.2`，内嵌核心 `1.0.0-dev.8`。未签发、未发布、未部署。公开外观 `appearance_v17`、LOOK v5、目录 `directory_v2` 和原存档格式没有改动。

- 从三个空模块输出执行 `assembleShowcaseServer`，编译 `:shared` 和 `:server`，客户端未生成类文件与模块 JAR。再清理服务端模块输出并单跑 `assembleShowcaseClient`，不生成专服的类文件与模块 JAR。临时在专服中引用客户端 Fabric 入口，`:server:compileJava` 明确报客户端包不存在；删除探针后完整构建通过。
- `build assembleShowcaseDistributions showcasePressureTest nativeSmokeTest` 通过：4 个 Fabric GameTest、原生和 Java 渲染压力、传输及女仆死亡保留回归。发行归档检查确认四包核心逐字节相同，核心归档 SHA-256 为 `39160d2cd0c10ea7529aba9c7ec9de78a8eeec7289c2fb9ced3ea576d5d4700e`。
- Linux x64 / Fabric Loader 0.19.3 / API 0.154.0：客户端单装存档回读、双包装 LAN、真实访客看见宿主的公开 Steve 均通过。CFS Loader 0.19.5 / API 0.161.0：无服务端夹具的专服登录与 OP4、车万女仆物品同步、祭坛复活期限内保留与超期撤回均通过。实测客户端 SHA-256 `a12c834c5a62ac744988318f0a436ff039bb05505fee04a76f2e4251ddebfc18`、Linux 专服 `deb7fe92bf17cf06f6a671ab05f072a1ed1cf7a82d637b824dc3ab922dca5711`；最终构建与这些哈希一致。
- Windows/macOS 只做构建与归档校验，未运行游戏。宿主 JVM 编译依赖仍由 Loom 提供；归档阶段另对共享和专服模块执行 JDK 字节码依赖审计，拒绝指向 Minecraft 客户端、Blaze3D 或 LWJGL 的链接。独立编译保证的是本项目源模块不反向依赖对端。
