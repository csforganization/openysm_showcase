# 第一人称作者武器：保留替换，不叠画

## 行为基准

- 原版 Yes Steve Model 只用于核对通用模型兼容性，不替代 Showcase 扩展的产品要求。`448513b` 把「不叠画」误做成「禁用作者武器」，该第一人称决策已撤回；同一提交的本地 MXC 定位器与公开附件修复保留。
- Minecraft 仍决定何时绘制手臂和地图，并提供换物过渡与持物姿势。Showcase 只在第一人称的物品提交点替换**同一只手的对应物品**，不多提交手臂。第三人称、`Background` 和投掷物使用原来的路径。
- 「第一人称持物与特效」保留同一个配置键，默认关闭。关闭或没有匹配绑定时使用原版物品；匹配绑定有可见网格时提交作者武器，不再提交该手的原版物品。作者动画显式隐藏已绑定武器的能力仍保留。独立攻击特效不算第二把武器。

## 修复位置

[手持渲染](<../../client/src/main/java/org/openysm/showcase/client/renderer/HandItemRenderer.java>)原先让同一物品的待机动作优先于挥击动作，即使挥击明示藏起待机武器并显示另一组骨骼，也仍选到不可见的旧分支。[选择逻辑](<../../client/src/main/java/org/openysm/showcase/client/model/FirstPersonParts.java>)现核对同一物品当前实际求值的挥击动作：两个绑定须分属不重叠的网格，动作须明确压掉待机武器的每个根，并且当前帧藏起原版握点、显示新的武器分支，才交给挥击武器。以求值后的动画而非原版挥手计时决定该替换何时结束。没有画剑或盾的硬编码分支，不改变用物和并行动画的归类规则。

## 对照实测

- [旧候选](<../../.upstream-probe/first-person-authored-weapons-proof/removal.log>)错误地一直提交原版剑盾。[枫璃实机](<../../.upstream-probe/first-person-authored-weapons-proof/verified-source.log>)显示：开关打开只提交相应作者剑盾，关闭只提交原版剑，未匹配的木棍仍为原版；空手和双手地图只按预期提交手臂，第三人称无第一人称提交。作者路径探针只在实际调用网格提交时计数，原版/作者按手记录，同一帧双提交会失败。模型原档没有改写或归档。
- 合成夹具显式把待机武器 A 切为挥击武器 B，并同时播放独立特效。原有选择[未提交 B](<../../.upstream-probe/first-person-authored-weapons-proof/swap-before.log>)；只跟原版挥手计时也[漏掉尾段](<../../.upstream-probe/first-person-authored-weapons-proof/tail-before.log>)。最终隔离客户端在 [JNI](<../../.upstream-probe/first-person-authored-weapons-proof/verified-swap.log>) 和 [Java 回退](<../../.upstream-probe/first-person-authored-weapons-proof/verified-swap-java.log>) 上逐帧核对特效有 B、同一只手不叠原版物品；特效关闭时不提交 B，也不提交独立特效，只提交原版剑。双手同时匹配同一作者分支的夹具仍回退原版剑盾。

[完整构建](<../../.upstream-probe/first-person-authored-weapons-proof/verified-build.log>)与[三客户端隔离联机回归](<../../.upstream-probe/first-person-authored-weapons-proof/tcp.log>)通过，未换专服包。测试客户端与原专服内嵌核心[逐字节相同](<../../.upstream-probe/first-person-authored-weapons-proof/fingerprints.txt>)。

不承诺所有自定义动作编排。后续源码审查发现两处待实测边界：快速切到盾牌并立即使用时，暂停的旧持物动作可能参与居中绑定的二次选择；两手共用的作者网格在一侧退出时，仍在淡出的未标记子骨可能被当成独立特效。分别用「选盾与使用同一输入 tick」和「持续副手格挡时主手切到无绑定物品」构造对照。须等待实际原版提交新物品且旧动作仍活跃的同一帧，检查具体骨骼去了手持还是世界特效通道；未观测到该窗口不能当作复现。本轮没有改这两条路径，不发布、不部署。
