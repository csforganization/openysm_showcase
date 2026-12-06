# OpenYSM Showcase 1.2.0-dev.3 模型兼容验证

目标环境为 Minecraft 26.2、Fabric Loader 0.19.5、Fabric API 0.161.1+26.2 和 Java 25。行为参考为 OpenYSM 2.6.6.6 `a515d44686af77155a311b2a592327ca5d45a658`。对照安装包为 `1.2.0-dev.2`。本版安装包 SHA-256 为 `af5d3e85958da53c2ae0ed4900844ffc3299073c5d099ec41b27d8bbeb101486`。[OpenYSM 行为参考](https://github.com/OpenYSM/OpenYSM/tree/a515d44686af77155a311b2a592327ca5d45a658) · [上一版验收](<../stress-audit/README.md>)

## 导入和运行

| 来源 | 验证结果 |
| --- | --- |
| 传统散件目录 | `main.json`、`arm.json`、`info.json` 和老式箭矢资源通过合成夹具。 |
| 现代 `ysm.json` | 大小写敏感的名称、Windows 分隔符、相对路径、显式语言与函数目录、老版 `files.arrow`、新版载具和弹射物都通过。缺少几何或底图的可选附件被跳过，完整人物和其他附件继续加载。 |
| ZIP 和 7z | 归档根目录、包裹目录和分组识别通过。已检查混合大小写后缀、Unicode、包含 `!` 的路径、7z/ZIP 同名时的已有 ID 优先级和缓存冷暖重载。真实包裹 ZIP 由 Java 回退绘制，合成 LZMA2 7z 含压缩头并由 JNI 绘制，两名观察者均实测。 |
| `.ysm` 容器 v1 / v2 | 用自制模型和两种历史包壳验证资源归一化，分别核对几何、贴图和资源摘要。 |
| `.ysm` 容器 v3 | 9 个实际源文件均读出，模型体版本为 4、15、32。各挑一份通过正常选模、显式发布、两名观察者绘制和撤回。合成重导出的不同备注在冷暖缓存中各自保留。 |

ZIP 和 7z 支持归档成员里的模型目录及 `.ysm` 文件。7z 的暂存限制为 16,384 项、512 MiB 展开内容、64 层目录。存储头及解码头各校验至 16 MiB，LZMA/LZMA2 使用 128 MiB 解码内存参数。游戏缓存只重建派生正文，来源模型和原有选模路径各自保留。模型回调读取按规范化的相对路径排序，多载体得到一致的顺序。`.mxc` 属于上游仍在演进的另一种容器。其格式、同一项目中的跨平台运行和跨依赖模组扩展都需要单独验证。[YSM 格式](https://ysm.cfpa.team/wiki/type/) · [描述文件结构](https://ysm.cfpa.team/wiki/struct/) · [`.mxc` 快照说明](https://github.com/YesSteveModel/YesSteveModel/blob/1de3ddf80c35ff7c11efa412ef186b7608b4dade/docs/snapshot-release-notes/players.md)

普通缓存保留碰撞的自定义动画文件和先后顺序，`fp.arm` 与 `fp_arm` 都能进入第一人称动画表。运行包 v5 在 `appearance_v4` 上传输，保留动画槽、语言表、表单与单选标题和选项顺序。缺父骨骼的定位器在已有骨骼处结束，真正的循环仍由解包校验拒绝。附属模型的法线和高光贴图随已有材质链路装配。逻辑 UV 图集与位图尺寸分开校验。单条公开 MoLang 可承载 256 KiB UTF-8 和 65,536 个语法 token，整个包的源代码预算仍为 8 MiB、65,536 项。表达式深度、逐次运算量、每模型时间窗和音效及粒子额度继续由观察端运行时限制。[导入回归](<../../../src/smoke/java/org/openysm/showcase/resource/ModelImportSmoke.java>) · [公开保真回归](<../../../src/smoke/java/org/openysm/showcase/publication/LookPackageCompatibilitySmoke.java>) · [MoLang 回归](<../../../src/smoke/java/org/openysm/showcase/molang/PublishedMolangSmoke.java>)

## 匿名语料对照

同批 44 条样本包括 9 份 `.ysm`、1 份 ZIP 模型和 34 份已有缓存正文。样本数按输入计，缓存与源文件可能对应同一作品。两版均读出几何与贴图。旧版公开包通过 40 条，另外四条分别遇到两次长表达式、一次面数上限和一次空动作键。新版按默认政策通过 43 条，第 44 条在提高解包额度后通过，压缩 1,620,788 字节、解包 38,287,884 字节，约 36.51 MiB。默认政策为压缩 8 MiB、解包 32 MiB，专服可在现有设置中调整。

通过项核对服务端校验的长度和摘要、解包后的贴图像素、几何计数、音频及函数字节、动画及控制器指令和所投影的语言与表单字段。源目录和旧缓存的文件状态在前后比对一致。语料普查衡量解码和运行包往返。实际播放由下述联机场景和可复现夹具覆盖。[匿名结果](<corpus.json>)

## Linux 实机和压力

- 三客户端真实 TCP 覆盖 `.ysm` 模型体 4、15、32、普通目录、包裹 ZIP 和 LZMA2 7z。逐个检查发布、两名观察者绘制、客户端释放及服务端文件回收。体版本 15 的用例走磁盘暂存，其余导入实机用例走直接校验。动作场景执行控制器、长短动作、MoLang、粒子、音轨入队、同步回调、表单、载具、投射物和 HUD 交互。
- 六客户端在每包 `45ms ± 7ms` 延迟、`0.2%` 丢包的隔离环回完成 12 轮及 48 次发布。后十轮热缓存正文下载为 0，观察者重启从密文缓存恢复，撤回后正文文件归零。
- 完整 Gradle 含 3 个 Fabric GameTest，运行包 48 次并发往返与 5 种读粒度，密文缓存 216 次交错接收，传输 3 轮 × 64 路拉取与约 32 MiB 压缩包。Java 和 JNI 都实测了 2,048 骨骼、16,384 立方体、98,304 面，核对 5,357,568 个顶点。
- 归档头预检加入后复跑了完整 Gradle、44 条语料及最终 JAR 的压缩头 7z 实机链路。其他 TCP 场景使用前一候选包，经逐条目核对，两包仅 7z 入口类不同。Linux x64 / OpenGL 有实机数据，另四个原生平台有库封装与交叉编译数据。可听音质和原生 Windows/macOS 渲染仍未实测。[构建与压力](<pressure.txt>) · [联机记录](<integration.txt>)

## 复现

```sh
bash scripts/build-native.sh all
./gradlew build verifyNativeJar nativeSmokeTest showcasePressureTest
python3 -B scripts/showcase-multiplayer/run.py --actions --native
python3 -B scripts/showcase-multiplayer/run.py --stress-rounds 12 --wan --native
python3 -B scripts/showcase-multiplayer/compatibility.py \
  --custom /path/to/custom --cache /path/to/cache \
  --candidate build/libs/openysm-showcase-fabric-1.2.0-dev.3+mc26.2.jar \
  --output /path/to/anonymous-corpus.json
```

[联机夹具参数](<../../../scripts/showcase-multiplayer/README.md>)
