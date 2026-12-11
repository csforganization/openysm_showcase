# LOD 与冷贴图验证证据

## 运行条件

Minecraft 26.2、JDK 25、Fabric Loader 0.19.5、Fabric API 0.161.1+26.2、Linux x64 软件 OpenGL 640×480。每个场景重开隔离 JVM，服务端只在独立网络命名空间的 loopback 监听。帧时是连续渲染完成的墙钟间隔，不是 GPU 时间；目录传输、后台装配和首齐时间不能作为渲染主线程停顿。着色包、Android 真机、其他硬件未在这组测试覆盖。

## 基线归因

- [2048²／Native 关](<../../../../.upstream-probe/continued-review/lod-resumed-2048-native-off/crowd-report.json>)与[双开](<../../../../.upstream-probe/continued-review/lod-resumed-2048-native-both/crowd-report.json>)：24 只真实女仆、6 张确定性纹理；分别 6 帧 >100 ms，最长 119.153／120.838 ms。六次渲染线程贴图处理共 556.521／555.795 ms，其中嵌套上传 19.467／19.146 ms。根因范围是该同步 PNG 加载路径，不是材质传输延迟。
- [256²＋大网格／Native 关](<../../../../.upstream-probe/continued-review/lod-mesh-baseline-native-off/crowd-report.json>)：每模型 1,041 立方体。冷段峰值 75.895 ms，持续绘制稳态 52.852 ms p50，已选网格 599,616 顶点/帧；锁内全量 Native 组装单帧不超过 1.989 ms。不以这组数据主张缓存分批，探针不包含取锁等待。

## 候选标识

- 客户端 `1.2.0-dev.58-lod-rc1+mc26.2` SHA-256 `2729c93bc5e5347ff319f0ed0d5f58f4c63659476d9ac132810e0585b602591f`。服务端保持 `1.2.0-dev.65+mc26.2`（Linux x64 SHA-256 `5efdad5e918a639490b89c71f533bccf0e6c7360d9c63e61ef749dc9cabed451`），两侧共享核心 `1.0.0-dev.15`。未签名、未发布、未部署。
- [八项定向烟测](<../../../../.upstream-probe/continued-review/lod-rc1-build.log>)：配置默认、触发迟滞、姿态调度、表达式/骨骼依赖、MoLang、Native 与 Java 回退通过。[玩家世界/预览边界](<../../../../.upstream-probe/continued-review/lod-rc1-player-native/lod-player-report.json>)：LOD 开启时远端玩家 318→30 四边形、80 帧中 19 次采样和 61 次复用；自身距相机约 12.22 格，两类真实预览仍在原网格采样，关闭后远端恢复。
- [游戏设置页](<../../../../.upstream-probe/continued-review/lod-rc1-settings.log>)：总开关折叠保留草稿，重启读取保存的 11 个／27 格／48 FPS；近景与局部模式由独立帧探针验证。
- [1024² 后台故障注入](<../../../../.upstream-probe/continued-review/lod-rc1-worker-retry/crowd-report.json>)：首个后台解码明确抛错；同客户端、同一世界最终 24 个身体全部绘制。6 张实际上传均为后台解码，渲染线程解码计数为 0。此轮与其他功能回归并行，不纳入帧时比较。
- [玩家 1024² LOOK 换模](<../../../../.upstream-probe/continued-review/lod-rc1-cutover-player/scenario.txt>)：延迟新正文时仍提交 24 帧旧外观，此后同一实体提交 21 帧新外观，探针未记录错误外观或消失帧；同模型修改皮肤时动作继续。
- [女仆 1024² LOOK 换模](<../../../../.upstream-probe/continued-review/lod-rc1-cutover-maid/scenario.txt>)：29 帧旧外观后在同一实体提交 22 帧新外观，无错帧；常规同修订换肤保留动作，真实 Tsumugi 专服确认智能收纳板同步、座椅定位、箭矢和重启后恢复。未在这一场景强制延迟同修订的第二张大贴图或模拟目录重载的冷传输空窗。
- [全量 CFS 串行复验](<../../../../.upstream-probe/continued-review/lod-rc1-cfs-serial/scenario.txt>)及[逐侧分包清单](<../../../../.upstream-probe/continued-review/lod-rc1-cfs-serial/cfs-modpack.json>)：89 客户端／54 服务端模组；三个真实客户端进入 PLAY，验收公开默认、原生外观、飞行动作、换纹理和重连。首轮并行启动一客户端在 PLAY 前退出，未保留单进程栈；同包串行通过并正常存档关闭，不归因到生产补丁或宣称该退出已修复。没有变更原 CFS 实例、现网目录、TCP 25565 或玩家数据。

## RC1 串行帧时

- [2048²／Native 双开](<../../../../.upstream-probe/continued-review/lod-rc1-2048-native-both/crowd-report.json>)最长冷帧 30.820 ms，渲染线程贴图峰值 3.197 ms；[同负载纯 Java](<../../../../.upstream-probe/continued-review/lod-rc1-2048-java-both/crowd-report.json>)最长 28.777 ms，贴图峰值 4.375 ms。均无 >50 ms，六张均后台解码且同步解码为零。[实时触发](<../../../../.upstream-probe/continued-review/lod-rc1-2048-native-both/crowd-policy-report.json>)在同一世界复验单独动画、单独几何、三触发任一生效、实时关停、帧率回升及近景完整。
- [2048²／Native 关完整复跑](<../../../../.upstream-probe/continued-review/lod-rc1-2048-native-off-repeat/crowd-report.json>)最长冷帧 38.268 ms，贴图峰值 3.808 ms；六张均后台解码、没有 >50 ms。
- [256²＋大网格／Native 双开完整复跑](<../../../../.upstream-probe/continued-review/lod-rc1-mesh-native-both-repeat/crowd-report.json>)相同规模下稳态 p50 13.728 ms；已选网格从关档的 599,616 降到 34,368 顶点/帧，保留近景全量。唯一 >50 ms 冷帧未发生贴图、目录提交或 Native 打包。关档和大网格首轮都在帧断言后停服超时；同一 JAR 复跑含正常存档与退出通过，不把重试成功说成超时根因已查明。
- 结论边界：这些帧证明同步解码不再落在所测世界首绘；约 22–24 秒首齐含多次目录传输，不能说首齐变成几十毫秒。未验证实际手机、GPU 驱动及超出有界公开纹理尺寸的资源。
