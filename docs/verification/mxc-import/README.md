# MXC 导入验收

OpenYSM Showcase `1.2.0-dev.4+mc26.2` 读取完整内联的 `mixel/character` 模型。容器与模型 schema 均采用 `0.1.2-unstable`。兼容依据是 Yes Steve Model `3.0-snapshot1` 的 `1de3ddf80c35ff7c11efa412ef186b7608b4dade`，发布页上的安装包文件名使用 `snap2`。其 SHA-256 为 `2e199bb92487acd217304613ce5841461c32dec52c9b8f71ed412adf22af277e`。 [官方发布](https://github.com/YesSteveModel/YesSteveModel/releases/tag/3.0-snapshot1) · [容器规范](https://github.com/YesSteveModel/YesSteveModel/blob/1de3ddf80c35ff7c11efa412ef186b7608b4dade/docs/standards/asset-container.md) · [快照实际 Protobuf](https://github.com/YesSteveModel/YesSteveModel/tree/1de3ddf80c35ff7c11efa412ef186b7608b4dade/src/main/proto)

## 导入行为

- 扫描本机与专服 `config/openysm_showcase/custom/` 的 `.mxc`，文件扩展名大小写均可。ZIP、7z 可按原有层级包含 MXC。目录仍以来源路径标识，MXC 的 `ModelId` 用于源验证。
- 校验 BLAKE3 容器与资源摘要，再根据模型声明读取直接存储或 Zstandard 资源。文件上限为 128 MiB，逻辑资源总量上限为 256 MiB。图像按单张最大 2,048 × 2,048 校验，具备独立的引用、字节和像素总量限制。Commons Codec 1.22.0 随包内嵌，提供 BLAKE3，其 Apache-2.0 LICENSE 和 NOTICE 在依赖 JAR 内。
- 模型主体包含主几何、第一人称手臂、动画、控制器、时间线、MoLang 函数、模型音轨、语言、作者信息及表单。图像接受 RGBA8、PNG、JPEG、WebP、AVIF 和快照的 `ztx1` 扩展。PBR 的基础、法线、高光数据进入已有渲染链。投射物与载具通过现有替换规则绘制，采用能匹配默认纹理的变体或列表中的首个变体。模型选择器使用 Showcase 自己的预览样式。原始预览图与图标执行尺寸及摘要校验。作者头像和 GUI 图像用于本机模型展示。 [ZTX 公开实现](https://github.com/YesSteveModel/YesSteveModel-Native/blob/d8bddc21b93975880e69f4407dcd791d0f55ae3a/modules/codec/src/codec/image/ztx.cc)
- 快照实际导出的是 Semaweave Portable Program v1。适配器读取语法树并生成现有求值器所用的 MoLang，格式 0 的源码字段也可读。每条时间线和控制器指令保留自己的执行边界。旧引擎没有等价实现的语法会报告导入错误，例如索引赋值、值上下文中的无值返回以及不支持的符号域。上游未来版本、仅包含容器前缀的文件和 ED25519 profile 暂无导入支持。 [快照发布说明](https://github.com/YesSteveModel/YesSteveModel/blob/1de3ddf80c35ff7c11efa412ef186b7608b4dade/docs/snapshot-release-notes/creators.md)
- 运行包仍用 `appearance_v4` 和包版本 5，服务端继续按已启用的公开权限及限额校验，观察端使用加密缓存。Opus 的 PCM 按预跳过、终止页裁剪和头部增益计算，频道使用现有的单声道播放。

## 已执行验证

- 官方快照原生导出器从自带默认原始模型写出 368,082 字节，含 2 款主纹理、12 个动画文件、3 个载具和 4 个投射物目标。完整离线校验和格式 32 缓存通过，公开包为 316,641 字节，经真实 TCP 传输后两名 Java 渲染观察者可见。试验样本 SHA-256 `4542e631b32892bc118e87f0e977fac3d470f050c1e4f660b5cb313604e3735f`。
- 独立制作的测试模型由同一官方写入器导出。JNI 实机覆盖主纹理、动作寻址、移动取消、控制器回调、先提前返回再执行下一时间线单元、函数、粒子、`ysm.sync`、Opus 声音、单选和载具及投射物替换。专服与本机的同名卡片各自可选，选服端卡片上传 0 字节。自动验收还检查三种表单的数据、同名作者的稀疏头像、两个 PBR 层、语言、AVIF 资源及同一音轨在本机与公开包解码后均为 9,600 PCM 帧。夹具为 CC0-1.0，SHA-256 `e49a14c3f451b57f0d31fca77f654c0a5b5a37e6bc6222db6a2a612e43555629`。 [官方写入器生成的自制夹具](<../../../src/smoke/resources/mxc/showcase-actions.mxc>)
- 同一夹具分别打入含分组和混合大小写的 ZIP 与 7z。ZIP 使用 Java，7z 使用 JNI。两名观察者分别成功绘制，撤回后专服释放正文。另用 `ztx1` 基础图像生成官方容器，对应 3,372 字节的运行包在两名 Java 渲染观察者端绘制，通过撤回检查。
- 复跑 dev.3 的 44 个匿名历史样本。9 个 `.ysm`、1 个 ZIP 目录模型和 34 个历史缓存正文共 43 个在默认公开限额下通过，1 个在放宽限额后通过。候选与基线的逐项结果及运行包体积相同。 [匿名样本结果](<corpus.json>) · [基线验证](<../model-compatibility/README.md>)
- 六个实际 Fabric 客户端在独立回环里执行 12 轮、48 次发布，模拟 `45 ms ± 7 ms` 延迟及 `0.2%` 丢包。观察端重启后对已缓存外观使用 0 个请求和 0 字节正文，最终撤回后专服正文文件归零。Gradle 全部构建与测试通过，Java 和 JNI 均检查 98,304 面及 5,357,568 个顶点。 [构建及压测记录](<pressure.txt>) · [实机结果](<integration.txt>)

## 复现

Gradle 直接读取仓库内的已导出夹具。重新生成原始目录时，可运行下面的生成器。使用 `--ztx` 时另需 `zstd`，生成音轨使用带 `libopus` 的 FFmpeg。把输出目录中 `config/openysm_showcase/custom/showcase-fixture` 复制到独立官方快照实例的模型目录，再用官方 `/ysm export` 导出。快照的编码器、音频流序号及导出元数据可影响文件摘要。

```bash
./gradlew mxcImportSmokeTest
python3 -B scripts/showcase-multiplayer/mxc_fixture.py /path/to/new-fixture-workdir
python3 -B scripts/showcase-multiplayer/run.py --actions --native \
  --action-source src/smoke/resources/mxc/showcase-actions.mxc
python3 -B scripts/showcase-multiplayer/run.py --local-model /path/to/model.mxc
python3 -B scripts/showcase-multiplayer/run.py --local-model /path/to/bundle.7z --model-id 'Group/Fixture.MxC' --native
```

复核时使用的 Linux x64 官方产物运行 JDK 17。隔离脚本调用随包的 `ModelParser.compile` 与原生 `libysm.so`，用 `Directory` 读取源模型，origin 设为 `2.6.6`。无头运行提供 Forge 声明的依赖和与 1.20.1 一致的 `StringUtil.isNullOrEmpty` 辅助方法。测试目录与用户实例相互独立。Showcase 联机试验使用 Linux x64、Java 25、Minecraft 26.2、Fabric 与软件 OpenGL。跨平台图像像素等价、各平台听测以及不同快照版本的覆盖待独立验证。
