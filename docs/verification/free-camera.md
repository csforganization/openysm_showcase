# 自由相机兼容边界

Showcase 用实际相机对象判定本地第一人称，而不是只看 F5。离体时，已进入世界渲染列表的本体按第三人称处理；Showcase 不在离体镜头上替换第一人称手臂、持物、`Background` 或攻击特效。相机回到玩家后，按现有设置恢复。其他模组仍决定自己的镜头、原版手部和实体可见性。

Tweakeroo 26.2-0.29.5 用独立相机对象（与本体共用实体 ID），并在世界提交期间暂时把本地玩家报告为旁观者。隔离 CFS 诊断中，修复前 290 次本体通过提取并到达替换入口，替换数为 0。离体本体的渲染资格、附加层和 `query.is_spectator` 现在以玩家真实游戏模式为准，不将临时标志当作旁观模式。生产代码不依赖 Tweakeroo，也不会替其他自由相机模组强制加入已隐藏的实体；只改坐标而不暴露相机实体或分离状态的模组不在自动识别范围内。

## 验证

- Minecraft 26.2 / Linux x64：客户端 `1.2.0-dev.60-freecam-test+mc26.2`（SHA-256 `f8e50447c7e9d7421917587e19509c977c7958bd40afbce83902096651519978`），服务端 `1.2.0-dev.65+mc26.2` 不变。隔离 CFS 两次均有 6 次 Showcase 本体提交，提交时 `isSpectator()` 返回 true，但真实模式不是旁观；切到真实旁观后没有提交 Showcase 本体。关闭自由相机以及切换原版 F5 均恢复正确视角。专服通过登录、协商、OP4、保存和正常停服检查；完整烟测未全绿，CFS 客户端退出触发了 post-main watchdog，线程转储显示 Baritone 工作线程仍存活。
- Gradle `check`（含 4 项 Fabric GameTest）和未安装 Tweakeroo 的双客户端第三人称、远端玩家、选模预览及几何 LOD 回归通过。本轮未逐模型检查手部像素，也未逐个测试其他自由相机模组。
- 复现入口：[CFS 专服回环烟测](<../../scripts/showcase-multiplayer/README.md#cfs-pack-verification>)，在已有 `--release-smoke` 参数上加 `--free-camera-smoke`；即使退出检查失败，`--evidence-dir` 仍保存已完成的视角报告。