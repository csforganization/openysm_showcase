# Showcase 磁盘缓存、公开外观过期与双包边界

## 版本与边界

- 客户端 `1.2.0-dev.38+mc26.2`：相同 LOOK 正文只需一次传输；每位可见玩家或女仆独立登记磁盘占用，允许共享正文；内存默认 30 MB、可设 1–4096 MB；磁盘默认 14 天、`0` 为永久。
- 服务端 `1.2.0-dev.39+mc26.2`：OP 可在服务器设置中修改玩家公开外观过期天数（默认 14 天，`0` 为永久）。首次升级给没有活动时间的记录完整宽限期。玩家过期撤回时，女仆或其他玩家仍在使用的正文保留。专服包及其内嵌核心均不包含渲染加载器、渲染 JNI、客户端配置或客户端加密缓存。
- 共装使用同一内嵌核心 `1.0.0-dev.4`。公开协商 `appearance_v16`，不兼容 `appearance_v15`；`directory_v1` 和 LOOK v5 不变。本机原始模型和现役世界不迁移。详见[历史协议与安装矩阵](<showcase-split-compatibility.md>)。

## 本轮实际验证

验证环境：Minecraft 26.2、Java 25、Linux x86-64；专服与客户端分别安装最终候选。两份候选 SHA-256：

```text
69ec15c0979d9f7e3e554311e649e64262a7a410e0c8685ec960410075f888b9  openysm-showcase-client-fabric-1.2.0-dev.38+mc26.2.jar
2ea92ecc13c6d7a75ca6870720862213eb6e2e37a88f6c513e6e868826e5c18e  openysm-showcase-server-fabric-1.2.0-dev.39+mc26.2.jar
```

- [构建与专项测试](<../../.upstream-probe/crowd-cfs-tests/rc-check.log>)：加密正文缓存、共享主体需求、可见装配保护、过期和持久化故障重试、64 路下载压力、Java/JNI 顶点对照；标准构建接受已登记的核心内容摘要。
- [归档检查](<../../.upstream-probe/crowd-cfs-tests/rc-archive-audit.log>)：逐项检查客户端、专服与两个内嵌核心归档，确认核心字节相同、外包类无重复，渲染和缓存代码不进入专服。
- [真实 TCP 缓存回归](<../../.upstream-probe/crowd-cfs-tests/rc-cache.log>)：两位发布者共用同内容，旁观端重启后 0 次拉取、0 字节。首个发布者改模后第二位仍可复用旧正文，最后一位改模时旧正文清理。
- [OP 设置与过期回归](<../../.upstream-probe/crowd-cfs-tests/rc-policy.log>)：240×160 页面读到默认 14，拒绝超范围输入，修改为 `0` 并在重启后读回。人为推进测试记录的离线时间后，`0` 保留旧外观；改为 14 天后服务端在玩家回归前撤回记录，玩家和旁观者都看见默认外观，没有自动重新上传。
- [CFS 普通专服安装验证](<../../.upstream-probe/crowd-cfs-tests/rc-release.log>)：完整 CFS 模组集，隔离 TCP 25565，`limao996` 的同版 Fabric 客户端进入 PLAY；核对离线模式对应的 UUID 和 OP4，执行保存和正常停服。
- [完整 CFS 外观与飞行](<../../.upstream-probe/crowd-cfs-tests/rc-flight.log>)、[CFS 女仆物品同步](<../../.upstream-probe/crowd-cfs-tests/rc-maid.log>)：89 个客户端 JAR、54 个服务端 JAR；原生渲染、内置模型与飞行同步、并验证真实服务端收到女仆模组物品。
- [Tsumugi 外观完整回放](<../../.upstream-probe/crowd-cfs-tests/rc-maid-full-split.log>)与 [最低 Fabric 共装 LAN](<../../.upstream-probe/crowd-cfs-tests/rc-lan.log>)：独立验证玩家与女仆共享 LOOK、持续显示与换模、重连恢复，以及同核心双包的真实 LAN 访客。

以上测试世界均为隔离实例。Android Bionic 仅复用此前实现，本轮未在 Android 真机重测；不将主机 Linux JNI 测试视为 Android 实测。
