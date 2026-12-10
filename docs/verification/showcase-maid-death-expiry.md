# Showcase 女仆死亡后的外观保留

- 候选：客户端 `1.2.0-dev.41+mc26.2`、专服 `1.2.0-dev.42+mc26.2`（Linux/Windows/macOS x64）、共享核心 `1.0.0-dev.7`。公开外观双方使用 `appearance_v17`，正文仍为 LOOK v5。目录 `directory_v2` 不变。候选未发布、未上线。
- OP 设置默认 1 天，`0` 不过期，独立于玩家离线过期设置。只记录新版观测到的实际死亡；从死亡时刻按现实时间算，不追溯未知死亡。期限内复活只转移服务端确认过的 Showcase 公开外观；超期后女仆仍可复活，但按当前服务端默认模式显示。撤回走现有引用清理；仍被其他主体引用的正文保留。
- [构建及压力回归](<../../.upstream-probe/maid-death-expiry/verified-build.log>)包括 4 个 Fabric GameTest，持久索引边界、`0`、重启、一次性复活转移与共享正文；把旧目录握手测试的断言更新到已存在的 `directory_v2`，不更改目录协议。Windows/macOS x64 仅构建和归档结构检查，真实游戏均在 Linux x64 运行。
- [OP 设置回放](<../../.upstream-probe/maid-death-expiry/op-settings-final/scenario.txt>)在 240×160 实际编辑两项过期设置：女仆默认 1、拒绝 36501、独立保存 0、重启读回。现有非 OP 拒绝和过时设置事务回归通过。
- [最终候选 SHA-256](<../../.upstream-probe/maid-death-expiry/artifacts.sha256>)；[最终 CFS 登录回执](<../../.upstream-probe/maid-death-expiry/cfs-login-verified/scenario.txt>)验证无服务端夹具的真实 TCP 登录、Showcase 协商和 `limao996` 离线身份的 OP4。
- [CFS 复活验收](<../../.upstream-probe/maid-death-expiry/cfs-resurrection-verified/maid-resurrection>)使用实际 Tsumugi 1.0.24 死亡和墓碑胶片、注册的祭坛配方及其原生实体生成入口。两个新 UUID 的女仆都复活；只有新鲜死亡的外观被转移。过期对照仅推进已由真实死亡产生的测试记录时间，没有等满 24 小时。没有重放祭坛搭建/界面，也没有用另一台局域网设备试登。这一回放还验证了车万女仆物品在实际 TCP 客户端与专服间同步。
