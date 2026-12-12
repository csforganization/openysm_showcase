# 第一人称手臂与动作配置换装（26.2）

## 复现与归属

从 `c3855d6` 的 `1.2.1-hmi.link` 客户端复现。使用用户提供的本地云模型（SHA-256 前缀 `b520e30d5dfb`），只在独立测试实例中导入，未提交模型或导出资源。以第一人称调用动作配置实际使用的 `MolangOption.executeForm`，不是直接设置骨骼。临时探针在手臂网格提交时核对身体姿态和手臂姿态，另看实机画面。

- `extra_config4` 第 4 项 `v.roaming.yifu` 只控制躯干衣服；第 3 项 `v.roaming.xiuzi` 单独控制左右臂的上臂和前臂衣物。后者为 1 时身体四组袖子都隐藏，但旧客户端提交的手臂仍全部可见。移除 HMI 仍可复现。
- 身体动画 `pre_parallel3` 包含袖子缩放轨；第一人称八个 `fp_arm` 并行动画没有骨骼轨。左边两个部件从身体的 `clothes2/3` 变成手臂的 `clothes3/8`，贴图坐标也不同，不能按同名骨骼关联。两侧的袖子顶点相对肩膀位置一致。
- 每个模型组合只建立一次同侧唯一表面的对应关系。不复制变量、不重复执行动作、不把身体姿势传给手臂。只对提交用的姿态副本补充隐藏，保留作者的第一人称缩放、握持点、手臂骨架和背景。未找到唯一对应、另行重建或调整顶点顺序的手臂不猜测；若作者提供独立显隐轨则由作者控制。

## 验收

客户端候选 `1.2.1-arm.outfit+mc26.2`（SHA-256 `775dc99db7113470884abb7e66363ac702ceb779f4bf6b53e797bc184affd012`）。独立专服 `1.2.0+mc26.2`，与旧、新客户端的内嵌核心逐字节相同。

- HMI 6.0.0 + JNI：默认 → 只脱衣服 → 再脱袖子 → 打开第一人称外观 → 切换第二套贴图 → 只穿回衣服 → 穿回袖子。左右两侧提交都跟随袖子而非躯干，截图可见袖口消失、换贴图后正确恢复。无 HMI + Java 渲染另测默认主手脱、穿袖子。
- 持久回归 `--actions --native`：生成双臂错名、整体平移的手臂模型。通过真实配置执行 0 → 1，核对两侧准备提交的姿态、独立缩放 1.25、重叠重复表面、同名不同几何及未污染的原姿态。三客户端通过，含模型来源切换、重建控制器、双手持有/使用/挥动阶段及附件状态。
- 完整构建、原生库校验、JNI/Java 几何一致性和多人测试均通过。没有改动用户客户端、局域网服、发布目录或网络协议。

```sh
./gradlew --offline build assembleShowcaseClient verifyNativeJar nativeSmokeTest -PshowcaseClientVersion=1.2.1-arm.outfit+mc26.2
python3 -B scripts/showcase-multiplayer/run.py --actions --native \
  --mod build/showcase-distributions/openysm-showcase-client-fabric-1.2.1-arm.outfit+mc26.2.jar \
  --server-mod dist/releases/showcase-1.2.0/openysm-showcase-server-fabric-1.2.0+mc26.2-linux-x64.jar --timeout 90
```
