# Showcase 世界 LOD 续接

- 目标与验收以[客户端拥挤场景 LOD 计划](<../../plans/2026-12-11-showcase-crowd-lod.md>)为准。复现首次入镜的停顿并在实证支持时修复；用真实 Fabric 进程回放同负载、验证近景／预览／旧外观保留，再构建独立的客户端候选。
- 续接快照：工作区 `open-ysm-26.2`，`perf/showcase-crowd-lod@fc1afb3171bba2e47addb40372cfd7e9e68fa510`；无上游、暂存和进行中的 Git 操作，单 worktree。已验收基线 `4a0cfbf`。遗留未提交项限于 `crowd_bench.py`、`run.py`、`CrowdBenchProbe.java`、`CrowdColdTextureMixin.java` 及未跟踪的 `CrowdBenchTierMixin.java`；保留并继续验收其行为，不回退。
- 已读：项目约定、开发计划、README 的双端版本与部署边界、源码职责、既有帧数据与渲染／贴图入口。无 Aegis 全局基线目录；不初始化与此任务无关的全局治理。TDD 模式 off／跳过强制 RED，保留定向和真实游戏回归。
- 不改变协议、共享核心、服务端、现服实例、玩家配置或正式发布。客户端候选验证不等于上线。Android 默认值只能用回归覆盖，不能用桌面软件 OpenGL 代表手机性能。
- 冷加载切片：决策为代码改动。实际复测六次超 100ms 均落在冷贴图帧，主要耗时在上传之外的 `NativeImage.read` 路径；LOD 关也复现。调用时机由现有 `UploadManager` 控制，选中外观提交前需要已注册纹理。保留原 GPU 注册、现有加载中回退及权限，冷解码改为严格有界的后台准备。不加 JNI、第二套公开状态或配置；未发现证据支持单独重写网格缓存。审查异步资源释放、现有切换语义及对标准模型的范围。
