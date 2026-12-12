# Zstandard 双端选择验证

Linux x64，Java 25，Minecraft 26.2。未签名候选：客户端 `1.2.2-dev.1+mc26.2`，专服 `1.2.1-dev.1+mc26.2`，核心 `1.0.0-dev.16`。

- `./gradlew --offline build assembleShowcaseDistributions verifyNativeJar nativeSmokeTest showcasePressureTest` 按正式核心锁退出 0。4 个 GameTest、48 轮并发 LOOK、MXC 多帧、损坏输入、渲染与传输压力通过。Java 和 JNI 对超过窗口的样本可互读。缺少绑定和指定不存在的原生路径均能回退。
- `scripts/verify-showcase-release.py --unsigned-candidates` 单端和组合校验通过。四包核心字节相同，客户端及核心无 JNI 绑定或 Zstandard 原生库，三平台专服各带一份非 Fabric 私有资源。`scripts/smoke-showcase-server-codec.py --zstdnet` 用实际 ZstdNet 1.4.2-m2.6 验证私有库、加载失败、缺少绑定、优先级、双库失败五种场景。
- Fabric Loader 0.19.3 / API 0.154.0：隔离网络三客户端运行 `--actions --native --action-source src/smoke/resources/mxc/showcase-actions.mxc`，不带 ZstdNet 和额外复制原版 ZstdNet 到各实例两轮均通过发布、播放与重连。前一轮专服选择私有 JNI；后一轮专服和三客户端均记录 `Showcase Zstandard: ZstdNet JNI`，Fabric 解析为 `1.5.7-7`，未选择专服私有 `1.6.0-1`。`--lan-split` 验证客户端单装和同 JVM 共装通过。
- CFS 原样隔离副本（91/55 个模组）可进入 PLAY、授予 OP4、保存和停服，但客户端退出看门狗报告两个非守护 Baritone 线程。仅在临时副本排除 Baritone 后，90/54 个模组的 `--release-smoke` 和三客户端 `--experience --bundled-models --model-motion` 均退出 0。内置模型同步不替代上述 MXC 发布测试。

未改动原实例。Windows/macOS 只检查归档和 ABI，未实测 Windows 拦截、Android 或 ZstdNet 自身网络代理（隔离夹具关闭端口接管）。技术记录打包及本次记录单独结构检查通过；仓库全局检查报告旧文档未索引，保留项目既有手写记录格式，不改历史记录。
