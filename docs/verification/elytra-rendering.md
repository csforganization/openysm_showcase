# 原版鞘翅白边与客户端隐藏

[Showcase 的鞘翅层](<../../client/src/main/java/org/openysm/showcase/client/renderer/layer/CustomPlayerElytraLayer.java>)现在把玩家渲染状态的描边色传给 Minecraft，不再把 `-1` 当作关闭描边。普通状态的描边色为 `0`；玩家真正处于发光状态时继续使用实际颜色。装备的附魔流光和模型作者的发光几何都不由此参数控制。

**Y → 设置 → 渲染 → 隐藏原版鞘翅**默认关闭，保存到客户端 `[general].HideVanillaElytra`。它只跳过装备 `minecraft:elytra` 的外观绘制，覆盖原版玩家外观和挂到自定义模型上的原版鞘翅。不改胸甲槽、飞行、模型自带网格或其他物品的滑翔翼材质。

## 验收

- Minecraft 26.2、Fabric Loader 0.19.5、Fabric API 0.161.1+26.2，Linux x64 / OpenGL。原样使用浮士德模型，SHA-256 `59c4bd6763248492f0645e1d093cd1ee7db06a237ab751820bdd929b7f70f22a`。用于验证的客户端 `1.2.1-dev.2+mc26.2` SHA-256 `fbeaf4dd2b1f4684e4b51f6d87f347bd5d70b5982cfd90eccb1ca7e238d0a7d5`。
- 空装备不画翅膀；普通鞘翅仍可见且描边色为 `0`；附魔流光仍单独提交；真正处于发光状态时鞘翅仍跟随玩家描边。世界和 HUD 均观察了提交值，并检查了浮士德在默认状态下无白边的实际画面。
- 通过简体中文设置面板的实际点击执行应用、取消、保存。开启隐藏后两种外观都无鞘翅提交，原版鞘翅仍留在胸甲槽；独立物品 ID 的合成滑翔装备仍可绘制。关闭后恢复鞘翅；再次开启后核对 TOML 和新客户端进程读取的值。
- `assembleShowcaseClient build verifyNativeJar nativeSmokeTest` 执行成功，四项 Fabric GameTest 通过。使用正式版 Linux x64 专服包（内嵌核心与候选客户端字节一致）完成了三客户端 `--actions --native` 隔离 TCP 回归，新增的面板默认值、应用、取消和重启断言全部通过。此次未发布或部署；没有执行滑翔飞行操作或外部光影包回放。

手动复测：第三人称装备普通鞘翅，选择本地浮士德并打开渲染设置。默认能看见鞘翅而没有白边；勾选并应用后从外观中隐藏。切到原版外观仍应隐藏，取消勾选并保存后应恢复显示。
