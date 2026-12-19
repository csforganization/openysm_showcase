# 2026-12-19 第一人称和公开外观验收

## 三代双向联机

Minecraft 26.2，JDK 25，Fabric Loader 0.19.5 / Fabric API 0.161.1+26.2，Linux x64。使用[矩阵脚本](../../../../scripts/showcase-multiplayer/compat_matrix.py)和正式归档包、启用核心锁的开发候选。每组为独立网络命名空间的 127.0.0.1:25565，使用新世界和合成模型；均进入 PLAY、收到 Policy、通过 OP4 和保存停服检查，两个进程正常退出。表中是成功使用的频道。

| 客户端 \ 服务端 | 1.2.1 | 1.2.2 | 1.2.3-dev.1 |
|---|---|---|---|
| 1.2.2 | v17 | v17 | v17 |
| 1.2.3 | v17 | v19 | v19 |
| 1.2.4-dev.1 | v17 | v19 | v20 |

- 所有组合均装配 v17 存量包并发布 2048 宽贴图。v19/v20 客户端核对实际协商字段和降级提示。连接 v17 时 2049 宽的模型在上传前拒绝并保留上次发布；协商 v19 或 v20 时可发布。
- 53 万关键帧合成模型：v20 客户端连 v17/v19 本地拒绝、连 v20 发布成功。v20 专服已有的密集模型在 v17/v19 检查预览时只返回不兼容状态，不返回正文描述；v20 客户端预览装配成功。压力测试另核对旧端主动请求不打开读取窗口。
- `./gradlew --offline build lookPackageStressTest showcaseTransferPressureTest nativeSmokeTest` 通过：4 项 GameTest、48 轮并发编解码、三轮 64 路拉取及原生/Java 几何对照。超过 256 MiB 的合成展开正文在压缩限额内可通过 v20 校验。v19 仍能读取符合其扩展额度的密集样本。
- `./gradlew --offline assembleShowcaseDistributions` 和未签名验包通过。四包内嵌核心 `1.0.0-dev.19` 字节相同。Windows、macOS 只做构建和归档验证，没有实机联机。未发布、未部署。

## 第一人称与原模型

- 隔离 Fabric 客户端渲染探针：HMI 6.0.0（`holdmyitems`）、6.0.1（`hmi_animations`）、未安装均通过。比较第一人称实际提交的作者剑网格与普通物品；禁用外部动画后未绑定物品按原版第一人称提交，恢复后 HMI 重新接管。此探针在第一人称修复后执行，并非完整洌泉模组组的视觉验收。
- 心月狐：旧版使用实际选模缓存复现 JNI 关键帧拒绝，Java 正常。最终代码使用原件副本离线冷/热扫描、本机装配、打包、流式校验、观察端精确读取和组装均通过。洌泉 ZstdNet 绑定压缩 24,309,716 字节，Java 压缩 41,852,837 字节，正文均为 182,308,354 字节；405 个动画、15 条音轨。v17 仍受旧纹理限制。没有上传原模型。

## 验收包 SHA-256（未签名候选）

```text
5b5f67b21f6ce4a201fe5925dc8dd5e8e5cc0da8fa48e365192eb508bbd40f95  openysm-showcase-client-fabric-1.2.4-dev.1+mc26.2.jar
2cf9eef778e423a91a9b9421e5706bc241ebc77b676a04d9280731083119a620  openysm-showcase-server-fabric-1.2.3-dev.1+mc26.2-linux-x64.jar
697cdf3c2367d3a49e6a6f42b3951edd9718d6b949b8075ea05116febe017243  openysm-showcase-server-fabric-1.2.3-dev.1+mc26.2-macos-x64.jar
7f6dff5016758f1d5b09df5d54dc7382ccd35497ddbe20153f8de84cdcc02549  openysm-showcase-server-fabric-1.2.3-dev.1+mc26.2-windows-x64.jar
```
