# dev.37 候选：公开默认模型与创造飞行

两项改动都在服务端。dev.36 客户端和共享核心不变，协议仍是 `appearance_v15`、`directory_v1`、LOOK v5。以下是隔离回放，不是线上发布记录。

- dev.36：从杂项切回根目录的「默认」卡片，返回 `directory_denied`。使用有效目录外观正常。原因是内置默认有客户端模型，但不在服务端目录表。
- dev.37：服务端从默认模型资源生成材质元数据，不打包默认模型的正文。显式点「默认」走原有目录外观流程；蓝色材质切换和新客户端 JVM 重连恢复均不请求 LOOK 正文。不存在的材质仍被拒绝，不覆盖有效外观。
- dev.36：创造飞行时发布者的动画输入为 `true`，两名旁观者均为 `false`。默认模型缺少目录定义，未能生成跟踪初始快照，也使脏状态持续压住后续增量。
- dev.37：同一玩家状态快照支持内置默认，无需服务端模型正文或 MoLang 哈希。三端回放检查起飞、跨维度后重新追踪和落地时，动画消费的飞行标志随服务器变化。未将此结果外推到鞘翅、第三方模型控制器或动作轮盘选择的同名动作。
- 车万女仆是独立的测试服部署问题：专服和客户端都使用 CFS 实例提供的 Tsumugi `1.0.24+mc26.2` 与 Forge Config API Port `26.2.1`。专服实际从创造栏数据包收到 1 个 `touhou_little_maid:smart_slab_empty`，客户端之后仍在线。这个回放只安装了相关依赖，未验收 CFS 全量模组。

复现入口：联机脚本的 `--experience --bundled-models --model-motion` 和 `--maid-mod PATH --maid-config-api PATH --maid-item-smoke`。均可携带 `--mod` 和 `--server-mod` 指定两端不同的候选 JAR；参见[联机测试脚本说明](<../../scripts/showcase-multiplayer/README.md>)。
