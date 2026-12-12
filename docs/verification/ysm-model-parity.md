# 原版 YSM 模型兼容性续审

基线 `8cf8cf5`。参考原版 Yes Steve Model 的[模型制作](https://ysm.cfpa.team/wiki/tph2yetr/)、[第一人称动画](https://ysm.cfpa.team/wiki/animation/first-person-anim/)和固定快照的 [MXC 几何规范](https://github.com/YesSteveModel/YesSteveModel/blob/1de3ddf80c35ff7c11efa412ef186b7608b4dade/docs/standards/model-schema/assets-and-validation.md#geometry)。使用原版规范和受控夹具比对；没有启动原版 YSM 作逐像素比较。

> **已修订：** 本文第一人称段是旧候选的历史记录，不是现行需求。原版 YSM 仅用来核对通用兼容行为；Showcase 保留作者武器与第一人称特效。见[现行作者持物验收](<first-person-authored-weapons.md>)。下面的 MXC 与公开附件修复未撤回。

## 第一人称旧候选：曾撤掉持物替换（已废弃）

Minecraft 决定何时画手、地图及手中物品。Showcase 只在 Minecraft 请求绘制手臂时换上模型的第一人称手臂网格，保留 `fp_arm` 手臂动画、`Background` 和 `DisableSelfHands`。撤掉首视角的作者持物替换入口及其单独的握点变换和暂停姿势补偿，不为剑、盾或其它物品设例外。第三人称的作者模型、握点和物品逻辑不变。

客户端设置原「第一人称持物与特效」改名为「第一人称攻击特效」，仍使用同一 `EnableFirstPersonAppearance` TOML 键、默认关闭。开启后只让独立攻击特效在世界层显示，不替换手中物品。保留区分独立特效与手持几何的过滤。

- Linux x64，Minecraft 26.2 / Fabric `0.19.5`。使用从未修改的既有 `枫璃_1.6.1.ysm`（SHA-256 `89e521e3e559e2da8081ea9a1e108aa21a3249147a7e4fda8478d70d388738d4`）。基线开启开关时实测作者剑/盾替换；候选在 JNI 和 Java 回退中都只调用原版剑、盾和木棍的物品提交，且未额外提交空手袖口。空手自定义右臂、双手地图两条自定义臂和原版地图、第三人称无首视角提交均通过。
- 合成模型把两个握点藏起，剑盾共享作者武器网格；挥击让剑刃与独立特效同时显现。不排除共享分支时，首视角错误提交两者；最终开启特效只提交原版剑盾与独立特效，关闭则只提交原版剑盾。不以此结论覆盖所有作者自定义表现或第三方视角模组。

## 导入和公开运行

- **MXC 无名根骨骼：** 原版规范允许唯一空名，同时明确空父名是根语义。现有格式 32 缓存把缺省父名写为空串，Showcase 旧定位器遍历把它当成父骨名字，导致合法模型报 `Cyclic model locator`。候选在读取定位器路径时正确停在根，并保留真实非空祖先和无名骨本身。以官方导出夹具装配、本地格式 32 多根往返对照复现并修正。不用清缓存。当前公开 LOOK v5 仍拒绝空骨名；测试保留此边界，不通过盲重命名或删轨冒充无损公开。
- **公开玩家的矿车与箭：** 同一个附件收到新快照时不再清空它自己的 `v.roaming` 初始化变量，继续只更新同步字段、保留限额；改 owner 或解除绑定仍按旧规则重置。三客户端基线在第一次更新值 `0` 时失败，修复后同一车辆和箭在两名观察者上保留不同的本机变量，同时正确跟随所有者 `1 → 0 → 1`。本地换装零上传，原有附件换主、离车、撤回对照通过。本轮没有变更私人箭和女仆附件的值传入路径。

仍待验证/设计：同名 YSM 作者头像的稀疏位置在部分旧格式 32 缓存中无法仅凭正文还原，未自动重建或迁移用户缓存；本地箭的大数 MoLang 状态已由[后续独立修复](<local-projectile-roaming.md>)解决，未放宽公开限制；当前公开协议的无名骨骼限制不以此改动解决。

## 验收与交付

`build assembleShowcaseClient verifyNativeJar nativeSmokeTest showcasePressureTest` 通过：四项 Fabric GameTest、Java 与 JNI 几何/压力及传输回归。隔离 TCP 三客户端通过。测试客户端 `1.2.1-parity.final+mc26.2` SHA-256 `6a6089251f58a2491a0cdebee01153748823a088ff207b3f2c6136b215d19cb6`；与正式 `1.2.0+mc26.2` Linux 专服的内嵌核心逐字节一致。仅提交客户端源码、测试和说明，不发布安装包，不切换 LAN 服务器，不修改原模型。
