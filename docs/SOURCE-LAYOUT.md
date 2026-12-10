# 源码从哪里看

- [client](<../client/>)：客户端逻辑、渲染、界面和资源。从 [客户端 Fabric 入口](<../client/src/main/java/org/openysm/showcase/fabric/client/ShowcaseFabricClientMain.java#L29>) 或[客户端外观联机](<../client/src/main/java/org/openysm/showcase/publication/client/>) 看起。
- [server](<../server/>)：专服及共装时的 LAN 宿主逻辑。从 [服务端 Fabric 入口](<../server/src/main/java/org/openysm/showcase/fabric/ShowcaseFabricServer.java#L17>) 或[外观、女仆和存档](<../server/src/main/java/org/openysm/showcase/publication/server/>) 看起。
- [shared](<../shared/>)：两端共用的 [外观协议](<../shared/src/main/java/org/openysm/showcase/publication/LookProtocol.java>)、模型格式和 Fabric 公共注册；不依赖两端。
- [native](<../native/>)：C++ 渲染实现。[根项目的 src](<../src/>)：开发单体入口、GameTest、联机和压力夹具，不是正式包的源码输入。

[Gradle 设置](<../settings.gradle>)声明三个真实子项目。客户端和服务端分别只依赖 `:shared` 和游戏/第三方依赖；[打包器](<../scripts/package-showcase-sides.py>)直接封装各自的模块 JAR，检查依赖边界，不再对开发单体 JAR 猜测类归属。游戏编译依赖由根 Loom 项目统一准备；专服打包会读取客户端内置默认模型的源资源生成验证用摘要，但不编译或装入客户端代码，也不复制默认模型本体。

- `./gradlew :server:compileJava assembleShowcaseServer`：独立专服构建，不运行 `:client` 的任务。产出三个 x64 平台 JAR。
- `./gradlew :client:compileJava assembleShowcaseClient`：独立通用客户端构建，不运行 `:server` 的任务。需先准备客户端原生库。
- `./gradlew build assembleShowcaseDistributions`：完整构建和游戏测试。只安装 `build/showcase-distributions/` 的对应 JAR，不安装模块中间 JAR 和 `build/libs/` 的内部测试单体。
