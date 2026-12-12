# 模型兼容审查：脚本、骨骼与装备提交

基线 `ba01eb5`，客户端测试候选 `1.2.1-roundtrip.audit+mc26.2`（SHA-256 `47a4b11b9bc345c39528f0f06d135a3daa8bf92301e3c542c93d0077840e5f4a`）。隔离 Fabric 26.2 专服固定为 `1.2.0+mc26.2`。候选和专服内嵌核心逐字节相同，[指纹](<../../.upstream-probe/model-roundtrip-proof/fingerprints.txt>)。本轮不发布、不换服、不迁移存档。日志链接指向本地忽略目录，干净克隆可按下述场景复测。

## 复现与修复

1. **过渡曲线跳到终点。** [基线三端场景](<../../.upstream-probe/model-roundtrip-proof/before.log>)在发布者首次断言失败：`parallel7` 的五个探针骨缩放分别为 `1,1,0,0,1.5707964`，未据此推断另两端。旧实现先向上取整再对结果取整。[HermitBlend](<../../client/src/main/java/org/openysm/showcase/geckolib3/core/molang/builtin/math/HermitBlend.java>)直接算 `t²(3−2t)`，与别名 `hermite` 共用，不限幅。修后 [PUBLIC 三端和 LOCAL 本人](<../../.upstream-probe/model-roundtrip-proof/final-actions.log>)随换装 0/1 分别采到 `0.15625/0.84375`，其余四项为 `0.5,3,6,1.5707964`。检查的是实际动画骨骼，不是截图或仅检查表达式文本。
2. **固定区间和大跨度的整数随机。** 相等端点调用 `nextInt(0)`；跨越 30 亿的范围发生有符号溢出。[基线解析器对照](<../../.upstream-probe/model-roundtrip-proof/range-before.log>)。现在相等直接返回固定值，投骰按次数求和；其他区间由 [RandomInteger](<../../client/src/main/java/org/openysm/showcase/geckolib3/core/molang/builtin/math/RandomInteger.java>) 统一采样，跨度和累加用 long。普通区间仍上界不含且保持原随机序列，超宽区间用双精度采样；不承诺脚本 float 能精确表示每个大整数。公开脚本先扣预算，投骰上限仍为 1024。[测试](<../../src/smoke/java/org/openysm/showcase/molang/PublishedMolangSmoke.java>)含 15 个固定断言及四组各 32 次的种子序列。
3. **肩宠和缺少装备资源的滑翔物品误传白色描边。** 26.2 的 `submitModel` 短重载第七个参数是描边色，不是纹理乘色。为公开模型添加 `ElytraLocator`、`LeftShoulderLocator`，观察端只记录调用参数。普通原版鞘翅在[修前](<../../.upstream-probe/model-roundtrip-proof/outline-before.log>)已经正确传 0；保留 GLIDER、移去 EQUIPPABLE 后回退翼传 −1，肩宠也传 −1。两个调用改用玩家的 `state.outlineColor`。[修后](<../../.upstream-probe/model-roundtrip-proof/experience.log>)两种翼和肩宠非发光时都传 0；回退翼与肩宠在新增的青色队伍发光对照中均传 −11141121（`0xff55ffff`）。未改[普通鞘翅修复和隐藏开关](<elytra-rendering.md>)。这是提交级验证，不是所有光影的像素对照。

参考 [YSM MoLang 文档](https://ysm.cfpa.team/wiki/molang/ref/) 和 [Hermite 公式](https://learn.microsoft.com/en-us/minecraft/creator/reference/content/molangreference/examples/molangconcepts/mathfunctions/math_hermite_blend?view=minecraft-bedrock-stable)。保留反三角弧度约定。第三方 [OpenYSM-Updated](https://github.com/IzumiiKonata/OpenYSM-Updated/tree/0306e1f) 也有取整和区间问题，不是原版裁判。本轮没有运行原版 YSM 做双端逐帧比对。

## 最终候选验证范围

- [构建](<../../.upstream-probe/model-roundtrip-proof/final-build.log>)：`build assembleShowcaseClient verifyNativeJar nativeSmokeTest showcasePressureTest`。文件夹、ZIP、7z、YSM v1/v2、MXC、PBR 引用、动画长度、LOOK 投影、Opus 首播/缓存、4 项 GameTest。Java 与 JNI 压测各核对 5,357,568 个顶点。不是对每种载体都做了完整联机测试。
- [联机脚本](<../../scripts/showcase-multiplayer/run.py>)指定上述客户端和专服，以下均带 `--native`。`--actions` 覆盖换装、嵌套控制器、时间线、声音、粒子、同步、重连、设置保存和撤销。再加 `--action-source src/smoke/resources/mxc/showcase-actions.mxc` 验证 [MXC 格式化纹理名、分段 return、迟到播放和附件](<../../.upstream-probe/model-roundtrip-proof/mxc.log>)。
- `--experience` 验证灰度透明贴图 `0xff808080`，冷切换期间矿车和箭各采到 269 次，错绑 0。`--lod-player-smoke` [远端几何](<../../.upstream-probe/model-roundtrip-proof/lod.log>)从 318 降为 30 个四边形，自身、选择器当前模型与卡片仍为 318，动画持续求值。
- [女仆](<../../.upstream-probe/model-roundtrip-proof/final-maid.log>)使用 Touhou Little Maid Fabric 1.0.24 和 Forge Config API Port 26.2.1，验证本地、公开、坐下/站起、子控制器与回退、重启和动作保持。暂扣下载期间箭 24 次提交、0 错绑。
- 第一人称本轮检查实际手持物匹配和替换返回路径，复测设置，不改作者武器优先、与原版同手互斥、独立特效逻辑。[枫璃实机](<first-person-authored-weapons.md>)、[快速切盾和居中对照](<model-controller-transition.md>)、浮士德普通鞘翅属于历史证据，未重新运行这些原档。

## 待验证边界

旧格式非 MXC 同名作者只有部分头像时，缓存按非空项顺序恢复、显示按名字查找，无法可靠反推归属；不猜测迁移。MXC 空名根可本地使用，当前 LOOK 仍限制公开。未放宽协议。超预算混合灰度资源、历史上传、GPU 贴图就绪与身体同帧切换、第三方光影及任意作者的复合动作不作全覆盖保证。
