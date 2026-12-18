# 实施与复核

## 发行复核（后续结论优先）

`c85fda2` 已推送 main。前期仅查旧 CFS 路径和默认 GPG 环，误判语料和签发身份缺失。用户指定洌泉实例，专用发布环指纹与两端上版发布说明一致。客户端 1.2.3 / 服务端 1.2.2 的验收见 [证据](90-evidence.md)。以下为历史阶段记录，实际发版以两个独立 GitHub Release 为准。

- 连接按 Hello 所用通道绑定；网络消息结构与 v17 一致，共享现有读写器。后续有破坏性改动时必须保留原来的 v17 编解码和回归向量，不能只替换通道号。
- 在统一 LOOK v5 读写器中选择解析限制，按实际正文校验结果过滤首次追踪、后续广播、恢复、去重、女仆、管理预览和下载。冷存档按需复核；不在主线程做新的磁盘解包。兼容条件不会授予读取权限。
- 新客户端在发 Offer 前预检，使用现有面板显示兼容状态。纠正前期判断：加密缓存按作用域、LookPackage.VERSION 与 SHA-256 隔离，不是 LookProtocol.VERSION，保留原键。
- 后续对照真实正式版发现，v17 的单边上限是 2,048 而不是开发版本地解码器的 16,384；曾实测 2,049 像素误下载和误上传。已修正 v17 预检并将该边界加入联机探针，保留新端原尺寸公开及上传策略。普通停止追踪用 Gone；已确认不兼容的女仆改发空公开回执，防止编辑器继续使用旧预览。
- 两个密集动画样本复现资源拒绝。只对当前 profile 的关键帧增加有界额度，保留通用对象、表达式、帧大小与旧端限制。减少空前向量和重复装箱、限制常量池。验证范围见 [90-evidence.md](90-evidence.md)。
- 继续使用同一客户端产物做独立单人实绘，先选择样本 1，再选择样本 2，最后切回 1。第一轮仅取顶层动作，样本 2 未触发音频；改为遍历动作子菜单并选择绑定模型音轨的动作，两条渲染路径均收到音频事件。该变化仅涉及临时测试器，没有改动产品代码。

## 2026-12-18 续接：全面审查与版本发布请求

- 用户明确把“全面审查、合并分支并版本发布”加入范围。Git reflog 显示任务分支由 `main` 经 `full-resolution-public-looks` 与 `ysm-compat-corpus` 的 `e0ba378` 起点建立；初始 `main`/`origin/main` 为 `79b18af`。经审查后 `cross-version-looks` 提交 `b868f6a`，本地 `main` 已 fast-forward 到该提交；`origin/main` 仍为 `79b18af`，没有推送。
- 独立代码审查没有发现可证实的权限绕过或当前协议编码缺陷。审查员最初提出的 v17 codec 风险经对正式 `showcase-client-1.2.2` 源码差异复核：v17 请求/回复编解码实现与字段 schema 未改；正式 1.2.2/1.2.1 的双向旧 peer 与当前组合实测也已通过。保留现有有限 golden/smoke 覆盖，不把它扩张成逐种消息的新增发布条件。
- 已用 `--rerun-tasks` 强制从当前源码编译并运行：`./gradlew --offline -PshowcaseAllowNewCore=true --max-workers=3 --rerun-tasks assembleShowcaseDistributions showcaseLookProjectionSmokeTest showcaseDemandSmokeTest lookPackageSmokeTest encryptedLookCacheSmokeTest modelImportSmokeTest sevenZipModelSmokeTest showcasePressureTest verifyStandaloneJar verifyNativeJar nativeSmokeTest fallbackSmokeTest --continue`；39/39 actionable tasks 执行，`BUILD SUCCESSFUL`。重建后 unsigned candidate matrix/client/server 包结构、哈希、四包核心一致性验证通过，core 为 `1.0.0-dev.18`；这不是签名或正式发行验证。
- 重建后候选通用客户端 SHA-256 为 `b2616d88af6b3bfdffca85d93b794ba3b4180489201ceac0d3351f08c109f654`；Linux x64 候选专服为 `7998e45c6858584849941ba7f706bf3cc9e737e4b8468a92b8268b7a36e56013`。正式客户端 1.2.2 SHA 为 `5031ec2c7060bb6870599e89a40e405d7ae9382c49c26d50566f3e106b7c49b1`；正式 Linux 服务端 1.2.1 SHA 为 `9748a57b237be2d45ead2db7bb3b03f966910f197e17834e1ca197d2d73c287e`。
- 同一重建后的候选字节与正式旧包分别通过 `v17-server`、`v17-client`、`current` 三组隔离 `--release-smoke`；普通 Fabric 专服监听回环 TCP 25565，账号进入 PLAY 并完成 Showcase 协商、非 OP/OP4 检查、合成 LOOK 上传/预览和正常退出。该证据不覆盖真实 CFS 模组同步。
- 当前机器查不到项目规定的 CFS 模组目录 `/home/limao996/.local/share/SJMCL/.minecraft/versions/CFS创造服/mods/`，故不能完成发布手册要求的 CFS 组合验收；Windows/macOS x64 只有包结构验证，未在对应平台真实运行。原 1128 项语料路径当前亦不存在，不能在本轮重跑全语料；引用 12-17 已记录的生产链离线结果且明确范围限制。
- 用户已明确按最近正式版号递增：客户端 `1.2.3`、服务端 `1.2.2`；本机正式号候选均已构建、验证。GPG 秘钥列表仍无签名私钥；CFS 模组目录及对应 Windows/macOS 实跑环境仍不可用。因此发布仍被 CFS 代表性物品同步、平台实跑和批准签名阻塞；尚未创建正式归档、Tag 或 GitHub Release，也未部署。
- 用户在 2026-12-18 明确要求按每端最近正式版继续递增；据此正式版号分别定为 client `1.2.3`、server `1.2.2`（最终 JAR metadata 加 `+mc26.2`）。保留 core `1.0.0-dev.18`；对候选输出确认成员哈希 `b25eb6fd387d5d504ff8fd47de650d97633f001946da64611de39487f82fd552` 后，已在 `gradle/showcase-core-lock.json` 登记新锁项。非 `allowNewCore` 正式号四包构建与 unsigned-candidate verifier 成功；完整 SHA/实测见 [90-evidence.md](90-evidence.md)。
- 以正式号候选字节测试 v17-server、v17-client、current 三组合均通过；Linux 专服 codec probe 覆盖 private JNI、Java 回退、缺少 ZstdNet 的 fallback。当前仍无项目 GPG 私钥、CFS 输入、Windows/macOS 专用运行机；因此未签发/发布/部署。可继续推送已合并源码并使用 CI 扩大平台验收，但不得宣称正式发行 ready。
