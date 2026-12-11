# 动画 LOD 退役证据

- 删除了按距离与拥挤策略跳过骨骼姿态求值的路径、资格扫描、配置项与设置行。旧 TOML 键不再有行为；使用内存旧配置测试了两个布尔值被规范纠正移除，其余设置保持。普通动画 `RateLimiter`、时钟、控制器与脚本仍用原全姿态路径，未改 MoLang 执行或绑定。仍保留几何三触发和保护。
- [针对性构建与烟测](<../../../../.upstream-probe/continued-review/lod-geometry-only-build-verified.log>)：`assembleShowcaseClient crowdConfigSmokeTest crowdRenderDetailSmokeTest animationRefreshSmokeTest publishedMolangSmokeTest lookPackageSmokeTest fallbackSmokeTest nativeSmokeTest`。解包确认候选未携带退役类/界面键，共用核心与已安装 RC1 字节相同；客户端候选 `1.2.0-dev.59-geometry-rc1+mc26.2` SHA-256 `486d9d46fad98d21689e285ae982c1d65a9dc2afb2736a77408d12a71e142ca7`。
- [设置应用／取消／重启](<../../../../.upstream-probe/continued-review/lod-geometry-only-settings/scenario.txt>)：实际游戏面板 320×200 展开与收起，几何及三个触发项、草稿、非默认阈值与新进程恢复通过。
- 玩家 [Native](<../../../../.upstream-probe/continued-review/lod-geometry-only-player-native/lod-player-report.json>) 与 [Java](<../../../../.upstream-probe/continued-review/lod-geometry-only-player-java/lod-player-report.json>)：远端身体四边形 318→30→318，每阶段连续 80 个绘制帧，姿态正常移动（78–79 对）而非随几何档降频。自身、当前模型与卡片预览全量且贴图一致。这是世界身体／选模预览的运行证据，不等同于手持物的像素级验收。
- [女仆合成动作](<../../../../.upstream-probe/continued-review/lod-geometry-only-motion/crowd-report.json>)：23 只远景可以减面；21 次时间线推进，63 次骨通道写入检查、20 次读骨检查、64 次坐姿和 64 次骑乘检查，均无漏判。定位仍使用完整骨架。
- [动态几何策略](<../../../../.upstream-probe/continued-review/lod-geometry-only-policy/crowd-policy-report.json>)：单独拥挤、距离、持续低 FPS 和 OR 组合均能简化 23 只远景；禁用、阈值提高或帧率恢复后还原，近景从未减面。
- [全 CFS 真实 LOOK](<../../../../.upstream-probe/continued-review/lod-geometry-only-real/crowd-report.json>)：隔离客户端/专服分别复制 89/54 个模组；同镜头 6 款、24 只女仆，几何关闭／开启／恢复阶段的姿态求值中位同为 24 次/帧。开启时 15 只减面，所选网格顶点 259,984→197,368，近景始终全量。此测只用于行为验收，软件 OpenGL 的整帧尾部本轮没有稳定改善。

不修改当前测试服、存档或 SJMCL 配置。仅本地隔离构建，未发布或安装新 JAR。循环脚本与逐帧证据位于本机证据目录；本轮不是性能提升承诺。
