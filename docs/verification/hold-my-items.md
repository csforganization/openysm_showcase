# Hold My Items 与第一人称持物、特效

适用范围：Minecraft 26.2 Fabric，Hold My Items（HMI）6.0.0，Showcase 客户端候选 `1.2.1-hmi.link+mc26.2`。在隔离实例里把 HMI 只加到本机玩家，另外两名玩家不装；[客户端和原专服 1.2.0 的共享核心相同](<../../.upstream-probe/hmi-proof/fingerprints.txt>)。未修改 HMI、原档或联机协议。

## 接管范围

- HMI 绕开 `submitArmWithItem`，在第一人称用第三人称手持上下文调用 `renderItem`。旧版[实际提交记录](<../../.upstream-probe/hmi-proof/before.txt>)中，浮士德待机和挥动分别有 97 和 108 次原版钻石剑提交，关闭 HMI 则有 107 次作者提交。现在用[同一个物品入口](<../../client/src/main/java/org/openysm/showcase/fabric/mixin/client/HandBackgroundMixin.java>)取代旧调用点，仅处理当前本地手部绘制的姿态栈和收集器，不改写传给原版的参数。作者物品与原版物品同手互斥；没有绑定、切换时物品尚未匹配则沿用原逻辑。
- [特效选择](<../../client/src/main/java/org/openysm/showcase/client/model/FirstPersonParts.java>)只在原有可见攻击网格中分配归属。物品子树优先；只挂在手臂上的网格跟随相应手臂，空手也能画。无法确认归属的冲击波、地面效果等留在原来的世界通道，不把同一动作的所有效果强行绑到手上。
- [手部渲染](<../../client/src/main/java/org/openysm/showcase/client/renderer/HandItemRenderer.java>)使用当帧快照，物品特效与作者物品共用握点矩阵；[手臂入口](<../../client/src/main/java/org/openysm/showcase/client/event/ReplacePlayerHandRenderEvent.java>)按自己的肩部变换绘制。特效不参与换物降下缓存，不靠重复绘制武器实现发光。HMI 未装、禁用或[可选配置探测](<../../client/src/main/java/org/openysm/showcase/internal/compat/HoldMyItemsCompat.java>)失败时保留世界特效。如果 HMI 改为公开提供开关或稳定的手部提交接口，改用该接口并移除相应的内部配置读取或上下文适配。

## 验证与复测

1. 开启 Showcase「第一人称持物与特效」与 HMI。浮士德主手持剑、副手持盾，待机、挥动、换木棍再换回，切换[左主手](<../../.upstream-probe/hmi-proof/left.png>)与[右主手](<../../.upstream-probe/hmi-proof/right.png>)、第三人称。关闭 Showcase 选项应只剩 HMI 物品；重新开启后恢复作者物品。原档一次首次载入有一帧原版剑，下一帧起恢复，未观测到双提交；尚无绑定时不猜测物品归属。[再次载入与三次单手挥动](<../../.upstream-probe/hmi-proof/verified.txt#L12-L26>)未复现首帧回退，三段共 336 次手部绘制均提交作者剑，24 次剑光提交使用相同物品矩阵。另有[手臂分支的独立提交](<../../.upstream-probe/hmi-proof/realRepeat.stats#L13-L15>)。
2. 对照模型在每侧 `Arm` 下放置握点、物品、手臂闪光，物品下放拖尾，骨架外放冲击波。前置控制器以零缩放隐藏三种特效，主副手分别用 `swing`、`swing_offhand` 选择器同时打开三种特效；木棍和 `swing_hand` 空手动作只打开闪光和冲击波。断言拖尾和物品的最终矩阵哈希一致，手臂闪光独立变化，冲击波仅提交到世界；关闭或移除 HMI 时三者都走原世界通道。
3. [逐帧断言](<../../.upstream-probe/hmi-proof/verified.txt>)同时检查原版实际物品解析入口、作者网格提交与取消结果，不把手部通道外的 HUD 人物或第三人称误算成叠画。[构建和原生库检查](<../../.upstream-probe/hmi-proof/build-link.log>)、[标准三客户端动作回归](<../../.upstream-probe/hmi-proof/actions.log>)均通过。

边界：这是模型网格特效联动，不改作者脚本发射的世界粒子或 HMI 自带粒子。没有有效肩部路径的手臂特效、特殊方块物品特效保留世界绘制。自定义 HMI 脚本若完全跳过对应手臂或物品的提交，该次没有可跟随的姿态。未验证其他 HMI 版本或完整客户端模组组合。
