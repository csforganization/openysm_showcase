# 验收证据

## 测得

- 输入快照：洌泉 `config/openysm_showcase_client/models/custom`，915 个 `.ysm`、211 个 ZIP、2 个目录模型，共 1128 项；体版本包含 1、4、9、15、24、25、26、28 和旧包壳 65535。未改写用户源目录。
- `localModelCorpusTest`（离线，真实 `ModelCatalogScanner`、冷缓存后热缓存、format 32 解码、客户端装配、LOOK pack/verify/readExact、观察端装配）结果：`Expected 1128, cold 1128, warm 1128, local 1128, public 1128`；最大压缩包 26,155,700 字节，最大解包体 209,842,362 字节。
- 修复前同一探针为 `public 1105`，23 项拒绝，具体包括 8 项片长、11 项音轨/音频、2 项轴心/数值、1 项动画名、1 项音轨 Ogg 边界；6 条旧 ZIP 解码器异常属于探针未使用生产 GB18030 回退，未作为产品失败。
- Gradle 回归 `regression2.log`：LOOK 投影、需求/缓存、folder/7z 导入、公开压力、原生 JNI、Java fallback、standalone JAR 全部成功，最终 `BUILD SUCCESSFUL`。
- 洌泉 CFS 隔离联机：实际枚举 108 客户端 / 59 服务端候选，发现服务端候选 `xaeros-playerposition` 要求 Fabric Loader >=0.20.1，而本地 CFS 测试缓存是 0.19.5；临时排除此一个客户端-only 候选后服务端能启动，但回归 harness 在客户端连接策略信号处超时。没有把该次 GUI/联机失败宣称为通过，也没有修改 CFS 规则或用户实例。

## 变更边界

- 当前开发频道递增到 core `1.0.0-dev.18`、client `1.2.3-dev.2`、server `1.2.2-dev.2`、`appearance_v19`；正式产物和旧观察端不覆盖。
- 公开包仍保留单音轨 4 MiB、Ogg 完整性/包/时长检查、资源和帧边界、权限、并发和限速；仅将真实命中的公开总音轨预算从 8 MiB 调为 16 MiB、允许独立动画长度到 14 日、骨骼 pivot 到 131072，并将低采样率 Vorbis 上限按等价采样帧数放宽到最多 1 小时。
- 未对外发布 JAR，未上传私人模型，未改洌泉实例；`build/ysm-audit-1217` 仅为本次证据目录。

## 未覆盖

- 未对 1128 个模型逐一进行 Minecraft 窗口人工视觉比对；当前证明的是生产解析、缓存、装配、公开包和观察端反序列化链路。
- 洌泉全模组联机仍受本地 CFS loader/客户端连接 harness 组合限制；服务端失败根因和临时绕过已记录，未将它们混入产品代码。
