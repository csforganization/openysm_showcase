# OpenYSM Showcase 双包：协议与安装矩阵

环境：Minecraft 26.2、JDK 25、Fabric Loader 0.19.3、Fabric API 0.154.0+26.2。以下是实际产物的测试结果，不代表任意版本组合均受支持。这里的「连接」指真实 TCP 客户端进入 PLAY，并不等同于公开外观已渲染。

## 两进程：游戏协议

| 客户端 | 服务端 | 实测结果 |
| --- | --- | --- |
| dev.34 客户端包 | dev.34 服务端包 | 通过：三客户端连接；新增和移除目录模型在线可见；切换公开时未选模型则本人和两位旁观者都绘制默认；内置 Alex/Steve 几何复用；私有模式与公开动作、重连通过。 |
| dev.35 客户端包（同一源码，仅递增外包版本） | dev.34 服务端包 | 通过：三客户端进入 PLAY；未测该组合的 LOOK 正文。此实验不承诺未来版本兼容。 |
| dev.34 客户端包 | dev.33 历史单体（`appearance_v15`、LOOK v5） | 通过公开协商：三客户端进入 PLAY，测试刻意丢弃 ViewerA 前四次 Hello，第五次在同一连接取得 Policy 并启用 Public。未测历史服的数据迁移或这组的模型渲染。 |
| dev.33 历史单体 | dev.34 服务端包 | 反向协商复测通过：三台历史客户端进入 PLAY，ViewerA 的前四次重试被测试夹具扣留，第五次在同一连接收到 Policy 并启用 Public。 |
| dev.34 客户端包（`appearance_v15`） | dev.16 历史单体（`appearance_v7`，同为 LOOK v5） | 能进入 PLAY，但 Public 按钮保持禁用；没有发送 Hello。不同公开频道不会回退旧 wire，也不会自动上传。 |

`directory_v1` 保留原 21 项消息标识、方向和 codec，不靠发布版本号推断兼容。本轮同版目录实测通过；历史版本组合只按表内实际覆盖的范围认定。LOOK v5 是正文格式，与协商频道或核心 Java ABI 无关。公开外观不协商历史频道或 LOOK 正文版本；这不等于声明目录链路中的既有旧分支都已退役。

另用 dev.36 客户端与仅提升 core 标识至 `1.0.0-dev.2-interoptest` 的本地测试服务端，经独立 TCP 实测协商成功。这证明 Fabric 同 JVM 的精确 core 约束不会成为 TCP 版本 gate，不证明不同 Java 实现或未来 wire 版本兼容。测试包不发布。

## 同一进程：Fabric 安装和内嵌 ABI

| 安装组合 | 实测结果 |
| --- | --- |
| 单人仅客户端包 | 普通存档本地 Alex 在退出进程后重进恢复；开放原版 LAN 不产生服务端目录、不启用 Public。 |
| 专服仅服务端包 | 真实启动并与只装客户端包的三客户端正常通信；无项目客户端渲染类或 JNI。 |
| 单机主机共装同一 core 的两包 | 只加载一个 core 并一次性注册共享 payload；未开 LAN 无公开能力，开放后真实访客绘制宽臂 4.00px 的 Steve，关闭后清除公开 Policy。 |
| dev.33 历史单体和 dev.34 服务端包同装 | KnotServer 在游戏及模组初始化前退出 `1`，报 `NEG_HARD_DEP`（与旧 `openysm_showcase` 冲突）。同机不能把这一规则和旧服务端经 TCP 连接混淆。 |
| dev.34 客户端包和故意锁定另一精确 core 版本的测试服务端同装 | KnotClient 在游戏及模组初始化前退出 `1`，报 `UNIQUE_ID openysm_showcase_core`；该测试副本不是发行包。 |

此页保留 dev.34–dev.36 的历史测试结论。原始工作记录的存放与恢复见[归档索引](<../archive/README.md>)；复现命令见[联机夹具](<../../scripts/showcase-multiplayer/README.md>)。当前版本另见[发布候选验收](<showcase-maid-death-expiry.md>)。不要为获得兼容性给客户端和专服互装不需要的包。
