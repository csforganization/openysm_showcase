# 源码从哪里看

| 想找的代码 | 从这里打开 |
| --- | --- |
| 客户端 Fabric 入口 | [ShowcaseFabricClientMain.java](<../fabric/src/main/java/org/openysm/showcase/fabric/client/ShowcaseFabricClientMain.java#L29>) |
| 客户端界面、渲染、输入 | [客户端 Java 包](<../common/src/main/java/org/openysm/showcase/client/>) |
| 客户端公开外观联机 | [客户端外观实现](<../fabric/src/main/java/org/openysm/showcase/publication/client/>) |
| 专服 / LAN 宿主入口 | [ShowcaseFabricServer.java](<../fabric/src/main/java/org/openysm/showcase/fabric/ShowcaseFabricServer.java#L17>) |
| 服务端外观、女仆、持久化 | [服务端外观实现](<../fabric/src/main/java/org/openysm/showcase/publication/server/>) |
| 两端共用的外观协议 | [LookProtocol.java](<../common/src/main/java/org/openysm/showcase/publication/LookProtocol.java>) |
| C++ 渲染 | [dllmain.cpp](<../native/dllmain.cpp>) |
| 游戏测试、联机夹具和压力测试 | [测试源码](<../src/>) |

`common/` 和 `fabric/` 是源码目录，不是可独立编译的 Gradle 子项目。`common/` 也含客户端和服务端逻辑，不等于发行包里的共享核心。目前 [Gradle](<../build.gradle#L98-L100>) 先编译同一个内部开发 JAR，再由[打包器](<../scripts/package-showcase-sides.py#L113>)按入口和依赖切出客户端、服务端及共同内嵌的核心。源码目录拆分和安装包拆分是两回事。

`build/` 是构建输出，`dist/` 是本地候选与历史制品，`run/` 是可重建的本地测试目录；它们都不是源码入口。
