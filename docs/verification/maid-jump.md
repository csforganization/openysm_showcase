# 女仆世界模型：起跳、腾空与落地（Fabric 26.2）

基线 `b6bda28` / `1.2.1-maid.display`，与本机已装客户端 SHA-256 一致。候选 `1.2.1-maid.jump+mc26.2`（`535a276b7ad2cc009b219d1dd3f68e980ddb470854211b647d8f6129c12ea1fd`）。沿用 `1.2.0` 专服，两个客户端与专服内嵌核心逐字节相同。不改变协议、模型文件或存档。

## 依据与修复范围

- 在隔离专服启用真实 Tsumugi `1.0.24+mc26.2` 女仆的移动，调用 `jumpFromGround()`，从客户端实际提交的骨骼矩阵和主控制器读数判断。旧版带 `jump` 片段的本地模型从 Y=81 起跳，Y=82.252 仍播放 `idle`；同时水平移动时 Y=82.177 仍播放 `walk`。默认女仆主槽缺少跳跃选择，且 `q.is_jumping` 只接受玩家。
- 只用 `!onGround()` 或正 Y 速度会误报：关闭 AI 的对照女仆原地不动，客户端仍可收到这两个信号。现在 [MaidGait](<../../client/src/main/java/org/openysm/showcase/internal/compat/touhoulittlemaid/fabric/client/MaidGait.java>) 在连续采样时要求观察到离地上升，跨越顶点和下降段，着地或采样中断后清除。不会仅因下落启用跳跃。它是客户端动作判定，无法区分所有外力抛起与主动起跳；若首次看到女仆时已在下降，也不会猜测起跳。
- 女仆默认主槽在坐姿、被抱、游泳和滑翔之后、走跑之前选择 `jump`；模型自定义主控制器优先级不变。`ctrl.jump` 与 `q.is_jumping` 使用同一女仆状态，玩家仍用原来的飞行、乘坐、着地和水中检查。未改原始 `q.is_on_ground`。
- 装配器会补入默认骨架的动画，单凭非空查找会导致无对应骨骼的模型僵住。只在注册控制器时校验一次继承的跳跃轨道，未命中则沿用原步态；不会无条件向自定义骨架注入动作。

## 可复测步骤

```sh
python3 -B scripts/showcase-multiplayer/run.py --native \
  --maid-mod "$MODS/touhoulittlemaid-fabric-1.0.24+mc26.2.jar" \
  --mod build/showcase-distributions/openysm-showcase-client-fabric-1.2.1-maid.jump+mc26.2.jar \
  --server-mod dist/releases/showcase-1.2.0/openysm-showcase-server-fabric-1.2.0+mc26.2-linux-x64.jar
```

使用合成模型，不依赖用户的存档和私有模型。公开模型原地跳和向前跳时，主人及旁观端均提交 `jump`，测试骨骼转角 2.531 rad；`q.is_jumping + 2 * ctrl.jump` 为 3，落地恢复 `idle` 且读数归零。本地无匹配骨骼模型腾空时保持原本的待机动画，同时脚本仍能读到跳跃。额外向前起跳时，该骨架保持行走，旋转从 0.84 变化至 0.92 rad，没有僵住。

最终候选通过构建、原生几何、完整女仆联机、`--maid-item-smoke --maid-libjf` 和三客户端 `--actions`。早期测试一次在终止动作的首帧音效检查超时，最终版本使用原检查通过，未放宽检测条件。
