# 第一人称：分段动作与切物放下

基线 `5f56f5e`，用户装包为 `1.2.1-roundtrip.audit+mc26.2`，复现使用同 SHA-256 的构建。浮士德原档 SHA-256 `59c4bd6763248492f0645e1d093cd1ee7db06a237ab751820bdd929b7f70f22a`。测试用独立实例，未改原档或安装目录。以下为本机忽略目录中的脱敏探针记录，非发布附件。

## 复现和改动

- [旧版](<../../.upstream-probe/hold-stages-proof/roots.log>)：钻石剑、铁剑、下界合金剑的持有选择为 `hold_mainhand:sword`。真实控制器转入 `hold_mainhand:sword_end`，两段都隐藏同一定位骨、驱动根 49。按名称全等检查失配，后段 605 次都放行原版。[仅修持有后](<../../.upstream-probe/hold-stages-proof/fixed.log>)后段 602 次全为作者网格，但切到木棍、另一把剑或斧时，仍有 12 次放下旧剑的请求回退原版。
- [合成模型](<../../.upstream-probe/hold-stages-proof/paired-before.log>)把持有、使用和挥动分别绑定到左右手下的三条独立分支，控制器选择不同名的 `:continuation`。仅修持有后，使用盾牌 96 次和挥动木棍 20 次仍回退原版。该模型的副手铁剑故意绑定到不同根，不能继承钻石剑。不是说浮士德有作者盾或作者木棍。
- [动作匹配](<../../client/src/main/java/org/openysm/showcase/client/model/FirstPersonParts.java>)保留原有精确匹配。续段要求物品选择器和实际动作同手、同类、同定位骨、相同完整根集合，不猜后缀。使用实际动作选择网格和判断挥动替代。[平行动作](<../../client/src/main/java/org/openysm/showcase/geckolib3/core/processor/FirstPersonVisibility.java>)也校验归属。暂停持有仍要求精确匹配，避免切换后旧动作授予新物品权限。
- [放下时](<../../client/src/main/java/org/openysm/showcase/client/renderer/HandItemRenderer.java>)只沿用上一帧实际提交的同手快照。仅限游戏仍请求该旧栈、与当前栈不同且玩家、主臂、模型部件及贴图一致。未提交不续期，不累积历史姿态，不修改世界模型。回到当前栈时由当前绑定决定。

## 验证

[逐帧汇总](<../../.upstream-probe/hold-stages-proof/summary.txt>)按请求绘制的物品判定，不把刚切换到的新物品误算成放下的旧物品。实际作者绘制计数来自网格提交调用；常规对照中的 vanilla 为允许原版提交，另设独立探针统计真正的原版调用。

- [JNI](<../../.upstream-probe/hold-stages-proof/stages.log>) 和 [Java](<../../.upstream-probe/hold-stages-proof/java.log>)：原档后段 473 + 480 次、放下旧剑 9 + 10 次，全部作者网格；所有木棍、斧、弓、盾待机仍为原版。
- [双手 JNI](<../../.upstream-probe/hold-stages-proof/paired-after.log>) 和 [双手 Java](<../../.upstream-probe/hold-stages-proof/paired-java.log>)：副手匹配、主手使用和挥动均提交作者网格；不同根副手铁剑、未绑定苹果和非使用状态的盾不接管。
- [原档互斥](<../../.upstream-probe/hold-stages-proof/exclusive.log>)按第一人称手部渲染批次分组，覆盖原档待机、两次挥动、开关关闭再打开、切换、最后约 12 秒待机。1,028 次仅作者、189 次仅原版、3 次两者均未提交，未出现同批双画。开关关闭 94 次均为原版，再打开 95 次均为作者。
- [永久联机回归](<../../.upstream-probe/hold-stages-proof/actions.log>)：`--actions --native` 含主副手六类动作交叉匹配、不同根、空动作和未绑定拒绝，另有三客户端换装、重启和同步。该项不是浮士德原档重连或换装逐帧实测。[构建和压力](<../../.upstream-probe/hold-stages-proof/stages-build.log>)通过，[内嵌核心](<../../.upstream-probe/hold-stages-proof/hashes.txt>)与正式专服字节相同。

不保证任意并行多片段、跨根换武器、无标准动作绑定、暂停时仅靠别名的模型。没有安装到整套客户端上验证光影或其他第一人称模组；未发布或上线。
