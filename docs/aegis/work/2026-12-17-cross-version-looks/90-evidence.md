# 2026-12-17 跨版本公开外观验收

## 12 月 18 日补验（取代下文早期环境判断）

- 旧路径与默认密钥环不代表实际来源。洌泉 1,137 项冷扫描、热扫描、本机装配和离线公开往返各 1,137 项通过；最大压缩 46,785,417，最大解包 209,842,362 字节。没有上传用户模型。专用签发主指纹与历史两端发布页一致。
- 正式号候选同 JVM LAN 共装、访客绘制、取消发布通过。Linux 压缩探针补测洌泉 ZstdNet、私有 JNI 和 Java。洌泉 Loader 0.20.1 / API 0.161.2+26.2，客户端 110、服务端 59 份 JAR。完整组登录、Policy、OP4、保存和停服通过；客户端退出看门狗栈含 Baritone，去掉客户端 Baritone、stashroute、snow-harvester 的对照组两端正常退出。完整组双客户端 `--maid-item-smoke` 验证 smart_slab_empty 同步和雕像、手办、普通女仆冷热渲染通过。自动测试在临时客户端预置已核实的三条 Inventory Particles 公告 ID，不复制原配置。
- [CI 8 项通过](https://github.com/csforganization/openysm_showcase/actions/runs/50311155200) 对应 c85fda2 默认开发版本，覆盖三平台专服编解码器、原生渲染。正式号 Windows/macOS 只声明包结构和 ABI，不声明实际联机。以下未推送、未找到语料或签名等表述只描述当时检查范围。

测试环境：Minecraft 26.2、Java 25、Fabric Loader 0.19.5、Fabric API 0.161.1+26.2，独立网络命名空间，专服仅监听 127.0.0.1:25565。各组合使用全新临时世界和客户端目录，服务端未安装测试模组。测试结束保存世界、正常退出并删除临时实例。

## 最终产物与实测

| 端 | 版本 | SHA-256 |
| --- | --- | --- |
| 客户端 | 1.2.2 正式 | `5031ec2c7060bb6870599e89a40e405d7ae9382c49c26d50566f3e106b7c49b1` |
| 服务端 Linux x64 | 1.2.1 正式 | `9748a57b237be2d45ead2db7bb3b03f966910f197e17834e1ca197d2d73c287e` |
| 客户端 | 1.2.3-dev.2（首次候选） | `e9c90a48453b0ff639cba9e34aafea36d9c85c23e15f68daf060c8713f02c383` |
| 客户端 | 1.2.3-dev.2（2026-12-18 强制重建） | `b2616d88af6b3bfdffca85d93b794ba3b4180489201ceac0d3351f08c109f654` |
| 服务端 Linux x64 | 1.2.2-dev.2 | `7998e45c6858584849941ba7f706bf3cc9e737e4b8468a92b8268b7a36e56013` |

执行 `python3 -B scripts/showcase-multiplayer/run.py --release-smoke --compat-pair <组合> --mod <客户端包> --server-mod <服务端包>`。三组均进入 PLAY、收到 Policy，非 OP 无管理命令，切换 OP4 后管理预览、保存、正常关服，两端退出码均为 0。2026-12-18 又以 `--rerun-tasks` 重编译后的客户端（新 SHA 如上）及服务端候选重复运行三组；均通过，详细日志在忽略的 `build/release-audit-2026-12-18/{v17-server-rebuilt,v17-client-rebuilt,current-rebuilt}`。

- `v17-server` 新客 → 旧服：装配旧包，面板状态为 `compat_previous`，宽 2048 的模型正常发布，宽 2049 的模型在本机拒绝并保留上次成功发布的摘要。
- `v17-client` 旧客 → 新服：装配旧包并发布宽 2048 的模型，长动画及宽 2049 的预览均返回 `incompatible` 且没有正文描述。
- `current` 新客 → 新服：三个包均可装配，宽 2048 与 2049 均发布成功，未触发降级状态。

## 2026-12-18 当前源码重建与审查

强制执行 Gradle 测试任务（39/39，`BUILD SUCCESSFUL`），包含 shared/server/client 源码编译、LOOK/cache/import、压力、JNI 与 Java fallback、构件打包及 standalone/native 结构验证。新候选客户端 SHA 为 `b2616d88af6b3bfdffca85d93b794ba3b4180489201ceac0d3351f08c109f654`；三个服务端候选和四包嵌入核心经 unsigned-candidate verifier 验证，core 版本 `1.0.0-dev.18`。再对已重建字节做 v17-server / v17-client / current 实际隔离组合测试，全部通过。

限制：unsigned candidate verifier 不是签名验证；本机没有 GPG 私钥；Windows/macOS x64 没有真实运行证据；项目规定的 CFS 模组目录当前缺失，代表性模组物品同步未验收；1128 项真实模型语料结果引用 2026-12-17 已记录结果，本轮语料源路径不存在而未复测。未推送、打 Tag、创建 GitHub Release 或部署。开发版号不得直接视为正式版号。

## 2026-12-18 正式版号候选准备

用户指定继续递增每端最近正式版号：client `1.2.2` → `1.2.3`，server `1.2.1` → `1.2.2`。新增核心锁项为 `1.0.0-dev.18`，包裹器报告的 core member SHA-256 为 `b25eb6fd387d5d504ff8fd47de650d97633f001946da64611de39487f82fd552`。

不带 `showcaseAllowNewCore` 执行 `./gradlew --offline --max-workers=3 -PshowcaseCoreVersion=1.0.0-dev.18 -PshowcaseClientVersion=1.2.3+mc26.2 -PshowcaseServerVersion=1.2.2+mc26.2 assembleShowcaseDistributions`，`BUILD SUCCESSFUL`。未签名候选 matrix/client/server verifier 和各端 checksum 均通过；四包嵌入相同 core，SHA-256 `7119df3d72fd1abaefcec33cca119ee8728a6db992644303e18f9c05c796866c`。

| 构件 | SHA-256 |
| --- | --- |
| 客户端 1.2.3+mc26.2 | `2a33a7b98831c76bcec78699c0eb7c08b94895fb312567d8f2821a4821c6e714` |
| 服务端 1.2.2+mc26.2 Windows x64 | `9f1a481bc75dceaa7c8806fb8331b62dfd6d2f81c96f081ba7a51c61cb8e80f6` |
| 服务端 1.2.2+mc26.2 Linux x64 | `0935ec1e1f945726b23507475ebab882b6a11eff8a4f3875d9d669682cf777f3` |
| 服务端 1.2.2+mc26.2 macOS x64 | `4785b8cc3e51bad86897d41e8e8e8629e3e93403881a2f2b03190b766888c60b` |

本版号构件实测三组隔离组合：`v17-server` 新客户端连接正式 v17 服务端、`v17-client` 正式 v17 客户端连接新候选 Linux 服务端，以及 current 新包互联，均进入 PLAY、协商成功、通过非 OP/OP4 断言并完成合成 LOOK 流程。`smoke-showcase-server-codec.py` 在 Linux x64 候选上验证 private JNI、纯 Java、缺少 ZstdNet 时的回退路径。Windows/macOS 仅作包结构/ABI 验证，本轮没有对应原生运行环境。

状态仍为 **built, unsigned candidate**：没有创建 `dist/releases/showcase-client-1.2.3` / `showcase-server-1.2.2` 签名归档、Tag 或 GitHub Release。客户端发布说明须在服务端发布页已创建后填写「支持的服务端版本：1.2.2」链接。GPG 私钥、CFS 模组目录、对应平台实跑和 CFS 物品同步未具备，不能签发/发布/部署；本轮没有上传私人模型或改动游戏实例。

前两个合成向量均为 2×2 白色 RGBA，动画时长分别为 1 和 90,000 秒；第三个为 2049×1，字节见 `seed_compatibility`。存档索引和上传模型均为测试生成，不涉及实际用户模型或生产迁移。旧版尺寸判断以正式版内嵌 core 为准。另在本次密集动画修改前用 `--default-mode` 验证过三客户端、重启、授权及恢复零重传。

## 密集动画复测（仅离线）

`localModelCorpusTest -PmodelRoot=<临时目录> -PmodelCount=2`。修复前冷、热和本地装配均 2/2，公开 0/2，失败类别均为 RESOURCE。修复后分别使用 `-PjavaCodec` 和默认依赖，均为冷、热、本地、公开 2/2。检查正文 SHA、尺寸、材质键、观察端装配后的主动画与音轨键一致性，不检查实际游戏画面或音频触发时机。

| 样本 | 压缩字节 | 解包字节 | 主动画 | 音轨 | v17 预检 |
| --- | ---: | ---: | ---: | ---: | --- |
| 1 | 41,852,837 | 182,308,354 | 405 | 15 | TEXTURE |
| 2 | 16,924,997 | 29,747,665 | 515 | 40 | RESOURCE |

同一生产读写器复测洌泉模型库（`localModelCorpusTest -PmodelCount=1128`），结果为 `Expected 1128, cold 1128, warm 1128, local 1128, public 1128`，最大压缩正文 26,155,700 字节，最大解包正文 209,842,362 字节。与新增两项合计 1,130 次逐项离线往返；不是 1,130 个同时加载，也不是对所有 YSM 文件的兼容承诺。

新增回归：53 万条有变化的关键帧在新版打包、校验、重读成功，旧版 profile 拒绝；高压缩重复帧、300 万条的超额计数仍拒绝。协议回归使用客户端 1.2.2 提取的字节检查握手、下载请求、引用清除、女仆空回执与 8 MiB 显式策略。未向网络传输真实语料。

## 私有单人世界实绘

使用上表客户端开发包、Linux x64、Java 25、5 GiB 最大堆、Xvfb/Mesa 软件 OpenGL，分别启用原生 SIMD 和 Java 回退。临时实例不装 Showcase 服务端，独立网络命名空间只有回环；逐 tick 要求内存连接、世界未发布、无公开 Policy、模式为 LOCAL。两个样本在同一世界按 1 → 2 → 1 切换，每次选择后观察 170 tick，包含待机、前进约 6 格、从模型动作列表及子菜单中选择一个带音轨的动作。通过临时观察器记录非预览、非轮廓的实体网格提交，并复核游戏截图。

| 渲染路径 | 三次有效绘制提交 | 三次骨骼矩阵变化 | 贴图不匹配 | 各次选定动作期间的绘制 |
| --- | --- | --- | --- | --- |
| 原生 SIMD | 251 / 254 / 255 | 250 / 253 / 254 | 0 | 133 / 132 / 134 |
| Java 回退 | 235 / 254 / 250 | 234 / 253 / 249 | 0 | 131 / 133 / 133 |

两条路径的三次选择分别为 3,994 / 573 / 3,994 根骨骼，采集矩阵均为有限值。通过游戏内音频流工厂分别读取 15/15、40/40、15/15 条音轨的非空首段 PCM，三次均记录到 1 次模型自带音频获播放队列接受。OpenAL 使用 No Output，未做听感、台词内容或口型同步评价。未穷举全部动作或对照原版逐帧画面，不能据此推断硬件性能。两次均正常保存并退出。启动时离线账号服务不可达、系统缺少朗读器 flite，不影响上述模型测试。

## 无原件的离线观察端复测

使用同一开发客户端。先在独立进程中从本地缓存打包、校验和重读，对照主实体每个动画文件的旋转、平移和缩放通道，逐项比较时间、插值、前后向量及表达式；样本 1 的 2,277,312 条、样本 2 的 412,255 条关键帧一致。15 和 40 条音轨的键及编码字节完全一致。不是原始容器全字节相同或对所有脚本效果的承诺。

观察实例不包含源模型，只装客户端、Fabric API 与临时测试器。隔离单人世界中创建一个仅客户端存在的 RemotePlayer，模拟其外观引用和分块来源，使用生产 ShowcaseClientTransfers、加密磁盘缓存、公开包解码、装配、角色绑定、纹理准备与动作执行路径。每轮清除内存装配。顺序 1 → 1 → 2 → 2 → 1；两个渲染后端均正常退出。

| 后端 | 五轮世界绘制次数 | 五轮姿态变化次数 | 贴图不匹配 | 五轮模型音频入队 |
| --- | --- | --- | --- | --- |
| 原生 SIMD | 190 / 189 / 203 / 203 / 197 | 189 / 188 / 201 / 201 / 196 | 0 | 各 1 次 |
| Java | 180 / 187 / 202 / 203 / 199 | 179 / 186 / 200 / 201 / 198 | 0 | 各 1 次 |

首次读取样本 1/2 分别接收 1,703/689 个分块，确认 213/87 个窗口。再次读取同一模型时均为零请求、零分块，所有音轨都读到非空首段 PCM。首轮测试错误地假定同一玩家换模后能保留未共享的旧包；实际索引按所有者替换并回收，最后切回样本 1 时需要重新读取。已按真实缓存语义验证，不改变回收策略。两份模型均未通过网络传输；这不是两台机器间的联机测试，未检验真实网络时延或听感。

## 回归

`./gradlew --offline -PshowcaseAllowNewCore=true --max-workers=3 assembleShowcaseDistributions showcaseLookProjectionSmokeTest showcaseDemandSmokeTest lookPackageSmokeTest encryptedLookCacheSmokeTest modelImportSmokeTest sevenZipModelSmokeTest showcasePressureTest verifyStandaloneJar verifyNativeJar nativeSmokeTest fallbackSmokeTest --continue`：BUILD SUCCESSFUL。通用客户端和三平台 x64 专服已构建。普通玩家可见性、旧引用清除、直接拉取零数据窗口、重复上传拦截、冷启动女仆存档拒绝、缓存与共享正文复用均有回归。三种语言 JSON 可解析，`git diff --check` 通过。

未做全整合包或生产服升级、手工界面截图比对、真实女仆联机交互及全部模型逐一联机展示。旧客户端不能显示本次新增提示。未发布或部署。
