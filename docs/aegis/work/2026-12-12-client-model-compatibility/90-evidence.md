# 兼容性深审验收

- [用户可读验收](<../../../verification/client-model-compatibility-audit.md>)记录五处修复、对照和剩余风险。本轮判定是：合成模型及其边界通过，未对未知模型作全覆盖结论。
- 失败对照：基线公开衣服在恢复显式 `1` 步骤超时；装有状态修复但未修选择器的候选在唯一有效轨道断言超时；同一单测在原音频和动作输出中分别报出 24 kHz 冷热差异与退出第 1 tick 不淡出。失败不是发布包功能失败的夸大证明。
- [最终构建日志](<../../../../.upstream-probe/client-compatibility-audit/releasecheck-build.log>)及[三客户端日志](<../../../../.upstream-probe/client-compatibility-audit/releasecheck-world.log>)退出 `0`；本地选择后换装无上传；公开观察者服装与主手选择断言、目录空快照对照均通过。构建通过四项 Fabric GameTest、归档检查、Java/JNI 压力与原有状态/传输边界。
- [包指纹](<../../../../.upstream-probe/client-compatibility-audit/package-sha256.txt>)核验测试客户端与原正式专服核心逐字节相等。源对比 `shared`、`server`、`native` 无改动；未改变模型、数据、协议或服务部署。
- 复核首轮曾发现可能超出公开字段上限、目录变量被遮盖和越过末尾音效的问题，最终回归已覆盖相应边界。处理后的关键帧使用段终点，避免将倒数第二个作者关键帧误识别为周期末尾。
- Aegis 辅助工具结构检查未通过：仓库基线没有索引/基线文件，本轮按仓库已有的 Markdown 工作记录方式归档，没有为检查而初始化工作区或添加无关 JSON。该结果与游戏验证分开。
- 证据强度 B：Linux x64 合成与公开实机/独立对照；空名骨骼和重复头像只做源码审查，真人模型、特殊装备和其它平台未扩张声称。未要求或执行发布。
