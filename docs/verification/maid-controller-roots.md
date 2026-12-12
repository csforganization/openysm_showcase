# 女仆子动画调度：站立、坐下、起身

基线 `ba4e938`。女仆有独立的动态槽安装路径：从 `maid.*` 和 `player.*` 收集候选，再按女仆优先选出实际控制器。过去这里把选中的子控制器当根安装，父级还没进入入口时就会播放。直接过滤带点号的名字会破坏作者的独立槽；在选命名空间前过滤则可能误选另一命名空间。

[控制器归属判断](<../../client/src/main/java/org/openysm/showcase/client/model/processor/ControllerRoots.java>)沿完整名称的点号边界查找父控制器，只承认实际存在且被 `ysm-entry-*` 明确声明的子级。名称后缀本身也可以带点。[女仆注册](<../../client/src/main/java/org/openysm/showcase/internal/compat/touhoulittlemaid/fabric/client/ShowcaseMaidAnimatable.java#L218-L225>)先保留原优先级，再跳过已经归父级调度的控制器。只在注册阶段执行，不改帧更新和网络格式。

## 实测

使用 [联机夹具](<../../scripts/showcase-multiplayer/scenario.py>) 的女仆模组模式、原生渲染和真实 Tsumugi 实体，合成 `maid.post_main_fixture` 和 `player.parallel_fixture`，让 `tlm.is_sitting` 决定是否进入子控制器。读世界绘制时的四个骨骼 X 偏移，而非推测控制器名称是否匹配。

- [旧版](<../../.upstream-probe/maid-controller-roots-proof/dotted-before.log#L21-L23>)站立输出 `(2,3,4,0)`，前两项提前播放。
- [新版](<../../.upstream-probe/maid-controller-roots-proof/fixed.log#L18-L33>)本地文件夹、打包 .ysm 的公开拥有者和 LOOK v5 旁观者，站立 → 坐下 → 再站立均为 `(0,0,4,0)` → `(2,3,4,0)` → `(0,0,4,0)`。后两项分别是未被父入口引用的独立点号槽和应被女仆专属槽覆盖的玩家槽。
- [普通玩家回归](<../../.upstream-probe/maid-controller-roots-proof/actions.log>)覆盖换装、嵌套脚本别名、并行子级、附件和重启恢复。没有对玩家自有模型进行修改，亦不以此断言所有第三方包均兼容。
