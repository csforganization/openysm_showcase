# Tsumugi 雕像、手办与 LibJF（26.2）

客户端 `1.2.1-arm.outfit` → `1.2.1-maid.display+mc26.2`（SHA-256 `af92541cd7507e46f28eb2cfe6478b6a401547735b15c3c0910cc86d453881f8`）。专服 `1.2.0+mc26.2` 不变。核心 `1.0.0-dev.15` 三包逐字节相同。

## 触发点与边界

在 `1.2.1-hmi.link` 和 `1.2.1-arm.outfit` 上均收到 `StatueRenderer:99 → EntityCacheUtil:70` 的崩溃。另一次配方预览的完整栈指向 `EntityMaid.defineSynchedData:187 → Entity.isInvulnerable → libjf$opArmor → LivingEntity.getItemBySlot`。隔离客户端加 `-XX:-OmitStackTraceInFastThrow` 后，雕像及 `GarageKitRenderer:97` 均得到同一栈。初始化时 `Entity` 基类已开始定义同步数据，`LivingEntity` 尚未初始化 `equipment`。此时只有展示实体的构造开始了，尚未执行 `Entity.load`。

仅在客户端同时加载 Tsumugi `1.0.24+mc26.2` 和 `libjf-data-v0 26.2.2` 时，女仆定义同步字段的这一次查询在装备未初始化时使用原版初值。未屏蔽缓存异常、未删除展示物、未覆盖后续无敌或装备判定。任一模组升级后不会自动套用；上游不再提前读装备，且移除适配后双端验证通过时删除此兼容入口。未测试专服自行安装 LibJF 的组合。

## 复现与验收

```sh
python3 -B scripts/showcase-multiplayer/run.py --native --maid-item-smoke \
  --maid-mod "$MODS/touhoulittlemaid-fabric-1.0.24+mc26.2.jar" --maid-libjf "$MODS/libjf-26.2.2.jar" \
  --mod build/showcase-distributions/openysm-showcase-client-fabric-1.2.1-maid.display+mc26.2.jar \
  --server-mod dist/releases/showcase-1.2.0/openysm-showcase-server-fabric-1.2.0+mc26.2-linux-x64.jar
```

- 两个真实 Fabric 客户端，一端附加 LibJF，一端不装。旧包在附加端用只含实体类型的 NBT 即能重现雕像、手办、普通女仆三种异常，未附加端全通过。新包双端均能提取两个不同位置的展示实体及再次读取缓存，原数据未变化，普通女仆的无敌状态能从关切到开。
- 另用隔离测试世界的同一份测试女仆照片数据放置两种展示物，画面中同时可见。模拟雕刻刀复制 `MAID_INFO` 至核心方块，用 `saveWithoutMetadata` 保存，`ExtraMaidData` 与原始标签一致；在测试实体读回 UUID、名字和生命值 7.25 均一致。此项不涉及用户世界，不能据此认定旧女仆已经恢复或确定消失原因。
- 完整构建、JNI 校验以及未安装女仆模组的三客户端 `--actions --native` 回归通过。未替换用户模组，未改动原服或存档。
