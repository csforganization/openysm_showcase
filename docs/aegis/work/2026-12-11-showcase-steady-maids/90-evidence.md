# 真实女仆模型稳态迭代证据

## 同场复现与已排除的改动

- 实机场景（不是单变量）：[正对](<../../../../.upstream-probe/continued-review/lod-cfs-live-visible-2026-12-11.json>) 52–58 FPS、中位 55；[原地转开](<../../../../.upstream-probe/continued-review/lod-cfs-live-away-2026-12-11.json>) 164–165、中位 165。两个视角的 GPU SM 负载相近，女仆 `animate` 的 JFR 样本从 223 到 0，客户端 Native 几何栈从 201 到 53。采样不能按比例换算耗时，镜头也改变其他景物。
- [固定视角基线](<../../../../.upstream-probe/continued-review/lod-real-steady-baseline-rc1/crowd-report.json>)和[控制组复跑](<../../../../.upstream-probe/continued-review/lod-real-steady-rc1-repeat/crowd-report.json>)：同 24 只女仆、6 款真实 LOOK、Native 渲染与软件 OpenGL；每阶段取最后 120 帧，LOD 关 → 动画 → 几何 → 双开 → 关。两轮均保持 24 次姿态采样/帧，动画档 0 只降频。几何档 15 只减面，所选网格大小按原始拓扑计从 259,984 降到 197,368 顶点（−24.1%，不等于精确 GPU 提交量）。几何档帧时中位 20.809 / 22.225 ms，两次进程的关闭窗口为 23.669–25.600 ms。近景不减面、不降频。
- **动画 ThreadLocal 槽复用：否决。** [第一次](<../../../../.upstream-probe/continued-review/lod-real-steady-exp1/crowd-report.json>)／[复跑](<../../../../.upstream-probe/continued-review/lod-real-steady-exp1-repeat/crowd-report.json>)，关闭 LOD 时女仆 `animate` 中位 0.685–0.728 ms，控制组 0.676–0.729 ms。整帧中位同样重叠，烟测通过只证明验证过的语义，不证明提速。正式改动及专用烟测扩展已撤回；未发布、未安装，无效实验包清理。
- **只换 Sodium 写入方式（普通打包版本）：否决。** [同一全 CFS 隔离进程内 ABBA](<../../../../.upstream-probe/continued-review/lod-real-steady-batch-cfs/crowd-report.json>)，原版 `ENTITY/QUADS` 顶点自检验证 35 个已定义字节及 `DrawState`，每帧约 167,424 顶点走批写，网格与动画不变。控制组 Native draw 中位 2.383 / 2.607 ms，批写 2.994 / 2.985 ms；整帧受较大漂移影响。不能把 JFR 的 `ensureCapacity` 叶热点当成实际扩容次数，或认为去掉调用就会提速。

- **直接地址打包：局部收益，不达发布验收。** [全 CFS ABBA 复跑](<../../../../.upstream-probe/continued-review/lod-real-steady-batch-direct-cfs/crowd-report.json>)重复 35 字节自检及逐窗覆盖；Native draw 中位从 2.375/2.452 到 2.146/2.138 ms（少 0.23–0.31 ms）。整帧 p95 控制 34.337/39.328，实验 36.583/32.492 ms，第一对反而变差，控制组也漂移。没有足够稳定的整帧收益支持把依赖严格版本、私有格式状态和 Iris 防护的实验引入生产。撤下试验接线，保留[可复现夹具补丁](<../../../../.upstream-probe/continued-review/lod-real-steady-batch-direct-cfs/fixture-from-f455894.patch>)和原始帧；生产 Native、Sodium 和 Iris 路径均不变。

## 保留夹具验收

- [最终全 CFS 复跑](<../../../../.upstream-probe/continued-review/lod-real-steady-final-fixture-cfs/crowd-report.json>)通过：无批写接线、同样 24 只和 Native 后端，0 只动画 LOD、15 只几何 LOD、近景保护。几何档 p50 22.161 ms，关闭的前后 p50 25.546 / 33.359 ms，注意控制组负载有漂移。全包隔离环境由授权 CFS 目录复制 89/54 个客户端/服务端模组。
- [既有合成动作回归](<../../../../.upstream-probe/continued-review/lod-real-steady-final-motion/crowd-report.json>)通过：13 只安全模型/姿态进入降频，复用时仍触发 16 个时间线事件；骨骼写、读、座位与骑乘各 51 次检查、0 次漏判。保留的提交只含测试夹具、运行文档和证据，没有产物或生产逻辑。

## 复现

按[运行夹具说明](<../../../../scripts/showcase-multiplayer/README.md>)准备六份授权的 Public LOOK 记录及同目录 payload；源实例只读。生产基线是 `f455894c67b18de1ab2fc41965d89018ed4430b3`，实用 RC1 客户端 SHA-256 `2729c93bc5e5347ff319f0ed0d5f58f4c63659476d9ac132810e0585b602591f`，隔离专服使用现有 dev.65；所有测试 JVM 使用 TCP loopback，现有 `25565` 服务不重启。Linux 软件 OpenGL 对照不能代表实机显卡，也没有复现用户世界的行为和资源混合；真正收益需要相同原实机场景复验。
