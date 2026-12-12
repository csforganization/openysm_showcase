# 模型兼容性续审：快速用物与动态子控制器

基线 `ca5989f`。以 [YSM 的子控制器契约](https://ysm.cfpa.team/wiki/controller/#子控制器)核对通用语义；Showcase 作者武器替换和独立特效继续保留。

## 快速切盾时选择了错误的作者网格

合成模型给钻石剑配置待机节点，给盾的使用动作配置右手网格和居中备选节点。用 Minecraft 原有用物操作，在同一 tick 从剑切到盾并格挡。探针记录**实际被请求绘制的物品**、活跃动作、手持与世界层提交骨骼。基线在真正提交盾时仍用暂停的剑动作选择居中节点；实际按新物品确认的应当是右手节点。

[手持动作选择](<../../client/src/main/java/org/openysm/showcase/client/renderer/HandItemRenderer.java>)直接携带按新物品确认的持有动作给[网格筛选](<../../client/src/main/java/org/openysm/showcase/client/model/FirstPersonParts.java>)。旧动作只用于避免还在求值的旧持物被当作特效，不再给新物品授予替换资格。当前已选武器根同样不进入世界特效；独立特效保持原有筛选。

- [基线](<../../.upstream-probe/model-controller-transition-proof/centered-baseline.log>)：盾请求得到错误的居中网格。
- [快速切盾对照](<../../.upstream-probe/model-controller-transition-proof/roots-rapid.log>)：同样旧剑动作仍活跃时，盾请求得到右手网格，独立特效继续提交。
- [合法居中对照](<../../.upstream-probe/model-controller-transition-proof/roots-centered.log>)把使用动作定义为确实收起盾的匹配待机网格；盾的待机状态已确认后，仍显示居中网格。不同手部动作组合的淡出不作全量承诺；不按骨名臆断作者特效。

最终候选 JNI 采到 44 帧旧剑持有、实际盾请求，全部为右手盾和独立特效；Java 正对照稳定格挡有 33 帧居中盾和独立特效。两次均未记录原版盾和作者盾同帧混画。另见[原有武器回归](<../../.upstream-probe/model-controller-transition-proof/roots-feature.log>)：35 帧作者剑含 15 帧挥击替换，关闭开关后 35 帧回到原版，地图仍走专用路径。

## 子控制器提前被当作独立动画启动

合成模型含一个动态父控制器，其 `ysm-entry-raise` 入口引用子控制器，同时有一个**名字也带点且前缀相同、但没有父状态引用**的独立控制器。基线未选中入口就把子骨骼缩放到 `2.0`；期望是默认 `1.0`。独立控制器应始终输出 `3.0`。

普通动态槽和并行槽共用[根控制器筛选](<../../client/src/main/java/org/openysm/showcase/client/model/processor/ControllerRoots.java>)，只从独立调度移除实际存在、被父入口明确引用的子控制器；仍由现有父控制器按状态驱动。带点号的独立根不受影响，匹配脚本事件别名的嵌套子控制器也不会被重新添加为独立根。覆盖本地玩家和公开观察端的进入、退出和独立控制器；[基线复现](<../../.upstream-probe/model-controller-transition-proof/controller-baseline.log>)、[最终回归](<../../.upstream-probe/model-controller-transition-proof/roots.log>)。

女仆的动态槽有独立的 `maid.*` / `player.*` 回退逻辑，尚未以女仆模组实测子控制器。公开女仆与玩家在冷切换时的附件/旧身体一致性，也只有独立源码发现，尚未按真实绘制验证，不混入本轮。未放宽公开限制，未发布、部署或动玩家数据。
