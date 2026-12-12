# 本地投掷物的 MoLang 状态

只改本地玩家在 LOCAL 模式下已有的作者投掷物路径，不改所有权、公开 LOOK 校验、服务器目录、女仆附件或第一人称武器。

## 复现与边界

隔离 Fabric 26.2 联机用合成模型让玩家写 `v.roaming.fixture_local_init = 2000000`，让箭骨骼将该字段除以 `1_000_000`；字段未赋值时预期缩放 `0.5`。旧客户端已把私人箭绑定到正确模型，但仍读 `0.5`，因为本地字段转成网络键后被 LOOK 的数值校验过滤。公开观察端也读 `0.5`，并且应保持这一行为：私人字段不能借投掷物发布。

新客户端在本地玩家的动画任务提交前读取独立的 `int → float` 帧快照，只采集有限数，不套用网络幅度或字段数限制。不会等待本帧任务；本帧动画的写入可由下一帧快照看到。实体、模型或值容器变更时不从上一绑定套用快照。若玩家的模型还没执行初始化，新绑定会等到有可用快照，避免箭的 `on_entry` 提前锁存缺省值。每支箭拥有独立的可写状态；同一绑定更新只合并所有者发生变化的字段，不重置箭自己的一次性初始化。

## 回归

- [旧候选隔离回放](<../../.upstream-probe/local-projectile-roaming-proof/baseline.log>)能绑定箭，但达不到本地缩放 `2.0`。
- [候选三客户端联机](<../../.upstream-probe/local-projectile-roaming-proof/final.log>)验证本地箭持续读取和 `on_entry` 一次性读取都得到 `2.0`，跟随作者换装的 `0 → 1`，同时保留自己的 `3.0` 缩放；公开观察者的箭读缺省，撤回后两位观察者均回到原版；本地换装不上传。原有矿车、箭换主、解绑和目录对照同样保留。
- [烟测与压力](<../../.upstream-probe/local-projectile-roaming-proof/smoke.log>)覆盖非有限数过滤、显式零与缺省/删除、私人字段数超过网络限额、所有者与不同箭之间的状态隔离，并复验公开容量约束。

[最终构建](<../../.upstream-probe/local-projectile-roaming-proof/final-build.log>)及[现有作者武器逐帧探针](<../../.upstream-probe/local-projectile-roaming-proof/weapon.log>)均通过：作者挥击武器与独立特效可同帧显示，和原版物品不叠画。验证客户端与原服务端 `1.2.0+mc26.2` 的共享核心[字节相同](<../../.upstream-probe/local-projectile-roaming-proof/fingerprints.txt>)。

快速换手和居中双手用物目前只有源码疑点，未获得实机反例，因此未改这两条路径。不发布，不部署。
