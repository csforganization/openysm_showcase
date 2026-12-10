# dev.37 双包签发与 CFS 测试服验收

## 制品和隔离回放

- Minecraft 26.2 / JDK 25。服务端 `1.2.0-dev.37+mc26.2` 来自 `bd056d1570c9b5f9c03fb3b08d7e3960fa1b91f8`，从源码归档独立重建与验收制品逐字节一致。SHA-256：`385ac98ec435b7f9dcd5ff0288593385901a47571b9c7303cac0a312f6601759`。
- 客户端仍是已签发的 `1.2.0-dev.36+mc26.2`，SHA-256：`5444fbc2dc80c7f062cf4239bd1d96b5b7d02727ae891f85524d950c26dbaf47`；没有替换原客户端制品。两侧内嵌相同的 core `1.0.0-dev.1`，SHA-256 `120af136cff309969056fce9cce52370558a5cbc6f511aec29973daf090d2f7d`。
- 项目本机发布主指纹 `81C19A0A5D7240E62E2E9105CDE290D0DD0FF55E`。分离签名覆盖两份 JAR 的哈希清单。归档在独立目录解包验签，ZIP SHA-256 `b32312b3f93479a892cd62414ca7f35b1f7aa23cce5c8de700628d6398db5291`。不分发第三方 JAR、旧世界、模型、配置或私钥。签名与回滚方式见[发布手册](<showcase-release-runbook.md>)。
- 使用 CFS 实例的原始 JAR，去除 8 个字节相同的重复副本，按侧筛选。包含 Showcase 的客户端 89 个 JAR，专服 54 个。清单 SHA-256 `6fcb5669ce86cd41e4e7a3966f57a61a4f52ca85af2940479f52cdff7ab95588`。两边均用 Fabric Loader `0.19.5`、Fabric API `0.161.0+26.2`。保留 zstdnet JAR，专服关闭代理、接管和额外 UDP 监听，使 Minecraft 直连固定 TCP `25565`。
- 三组私有网络回放使用同一份模组清单：普通专服 `25565` 上 `limao996` 完成登录、协商 Showcase、接收 OP4 并执行保存退出；创造栏物品同步确认服务端实际收到一个 `touhou_little_maid:smart_slab_empty`，客户端仍在游戏；三端 Native 渲染回放通过公开默认模型及贴图、杂项和创造飞行状态。具体范围见[默认模型与飞行验收](<showcase-dev37-default-and-flight.md>)。XaeroLib 的正常启动顺序与 GameTest 模式冲突，因此 CFS 回放使用普通专服；部署不安装测试夹具。
- 原生 JNI、Java 与原生渲染压力、传输压力通过。第三方模组有部分配方、进度解析警告；本次验收覆盖入服与指定操作，并未逐项验证第三方玩法或鞘翅和模型自定义飞行动作。

## LAN 接管

- `192.168.3.4:25565` 由独立的 `openysm-showcase-dev37-cfs-lan.service` 直接监听。用与验收清单一致的 CFS 客户端副本实际登录正式地址，再正常退出；唯一在线专服为 dev.37。
- 新实例独立新世界、创造模式，保留离线 `limao996` 的 4 级 OP；离线 UUID 为 `0b63288a-e8d7-3224-aae8-b4951eb37c18`。以真实同名客户端在隔离端验证了 OP4 能力，在正式实例核验同一权限记录。
- dev.36 无活动连接时保存退出；全部维度已保存。旧世界、配置、权限和模型目录均未自动导入，[备份](<../../run/lan-save-backups/dev36-to-dev37-20261210T100230Z.o8ct_xk5/source.tar.gz>)与停止后的原文件逐项比对并通过 SHA-256 验证。原实例保留用于回退。
- 不安装 CFS 内容模组的其他客户端不会自动获得这些模组；请从 CFS 实例连接。该 CFS 实例的 Showcase 客户端 JAR 已与发布哈希一致，不需要重新替换。
