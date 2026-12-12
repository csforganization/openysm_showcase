# 灰度 PNG：本地采样与公开 LOOK v5 对照

基线 `cdb6191`，独立分支 `audit-gray-png`，初始工作树干净。单人排查，TDD off。修复只作用于上传时新解码的私有快照，不改作者文件和已发布内容，不改协议或正式共享核心。

## 为什么改上传端

[本地贴图](<../../client/src/main/java/org/openysm/showcase/client/texture/OuterFileTexture.java#L49-L59>)将 PNG 交给 Minecraft 的 NativeImage。[公开打包](<../../shared/src/main/java/org/openysm/showcase/publication/LookPackageTextures.java#L23-L42>)先用 Java 解码，再用 getRGB 转为 sRGB。Java 对灰度按线性亮度做颜色转换，而本地按原始灰度字节复制到 RGB。旧版的中灰 128 在公开包内已是 188；接收端与公开包一致。对照 RGB 图没有该变化。16 位灰度透明图还存在舍入差异，例如透明度 0x00ff 在本地取高字节 0，旧包取 1。接收端无法区分已转换的灰度与作者本来的彩色像素，因此不能在渲染时反向调暗。

[上传投影](<../../client/src/main/java/org/openysm/showcase/publication/client/ShowcaseGrayPng.java>)复用现有受限图片解码器读取灰度和透明通道，按本地高字节语义生成 LOOK 已支持的原始 RGBA。包括主贴图、载具、投射物和附加材质。非目标格式和无效数据留给原处理器。先检查整体像素、解包预算、原始与预计投影后的总字节数，避免通过转换绕过限制。无额外常驻缓存；最多新增 64 MiB 的快照 RGBA 数据，不含逐图临时解码内存。未来若共享核心直接按相同语义转换，应移除客户端预处理并保留往返断言。

## 证据与边界

`./gradlew -g .upstream-probe/gradle-home --offline showcaseLookProjectionSmokeTest` 执行[像素往返测试](<../../src/smoke/java/org/openysm/showcase/publication/client/ShowcaseLookProjectionSmoke.java>)。同一 PNG 经本地解码，与压包、正式验证器、解包、接收端解码后的 ARGB 比较。6 组 2×2 样本包含 RGB 对照、8/16 位灰度、8/16 位灰度透明及透明键。同步比较载具、投射物及其高光层字节。另检验非灰度 RGB 包哈希不变、无效尺寸拒绝和超预算不预展开。

- [基线](<../../.upstream-probe/gray-png-proof/expanded.log#L28-L52>)：灰度 20/20 不匹配，RGB 4/4 一致。
- [候选](<../../.upstream-probe/gray-png-proof/build.log#L229-L253>)：24/24 一致。构建、原生烟测及渲染和传输压力通过。候选与正式服务端的[嵌入核心指纹](<../../.upstream-probe/gray-png-proof/fingerprints.txt>)一致。

- [三客户端联机](<../../.upstream-probe/gray-png-proof/experience.log#L28-L37>)：`--experience --native` 对正式 1.2.0+mc26.2 服务端，旁观者重启后从收到的模型实例解码 1152² 灰度透明贴图，首像素为 `0xff808080`。矿车和箭各 336 次冷切换检测无错配。

旧公开包不会自动重写，要从原模型重新打包上传。若极端混合素材的原始总量未超限但预展开后超过 96 MiB，会保留原处理，灰度仍可能偏亮。未验证其他格式、目录发布端、最终屏幕着色或特定鞘翅模型；不能据此归因描边现象。
