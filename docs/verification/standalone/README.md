# OpenYSM Showcase 1.0.0 验证

发行 JAR 的 SHA-256 为 `733027033420af1e5a02edc01ceb00a9f0dcb36c621b0b068c10bef9d72437c8`。测试环境为 Linux x64、Minecraft 26.2、Fabric Loader 0.19.5、Fabric API 0.161.1+26.2 和 Java 25。专服与三个客户端经隔离环回接口使用实际 TCP。模型行为对照 OpenYSM 2.6.6.6 的 `a515d44686af77155a311b2a592327ca5d45a658`。

## 实际模型

从桌面实例已有缓存只读测试了 15 个模型，其中 10 个是自定义模型。旧打包器接受 3 个。独立版在默认 8 MiB 压缩限额和 32 MiB 解包限额内，15 个都通过客户端打包、服务端结构与散列校验、观察端解包。记录只含样本编号与大小。[模型往返结果](<local-corpus.txt>)

最大样本也从原始 `.ysm` 完成了联机验证。它曾在打包时触发动画数值上限，之后又因贴图键包含 Minecraft 颜色控制符被发布流程拒绝。这个版本发布了 4,719,375 字节的运行包，两个启用 `openysm.cpp` 的观察端都完成渲染，撤回后均解除绑定。另一个实际模型已在先前候选包上验证相同流程。[大型模型](<actual-large-native.txt>) · [GameTest](<actual-large-native.xml>) · [先前候选记录](<actual-model.txt>)

## 动画、表单与附属资源

两名观察者执行了含赋值、循环、随机数学函数和模型函数的 MoLang。实测覆盖控制器进出与转移、动画时间线、`ysm.particle`、模型 Ogg 音轨入队、`ysm.sync` 调用 `@sync` 以及表单单选项写入字符串。动作晚加载按开始时间接续，行走打断在双方停止，过期动作跳过。原版矿车和箭矢使用公开模型中的对应资源，在下车、箭矢更换归属和撤回时释放或切换。[场景](<actions.txt>) · [GameTest](<actions.xml>)

编解码 smoke 覆盖事件、附属资源和帧边界。生成的小图对照了有损 WebP、无损 WebP 与 AVIF 的本地解码像素，Ogg 检查覆盖 Opus、Vorbis 和跨页包。客户端用原 MoLang 解析器运行公开模型，并限制表达式复杂度、运算、声音与粒子。键鼠由各玩家本机读取。上游动画导入支持以脚本函数产生粒子，Bedrock `particle_effects` 字段本身未接入上游播放器。此版的声音实测以成功进入播放队列为准。

## 多人传输与独立安装

本地模式选模和进入公开模式均为零正文上传。只有明确选模才发布，服务端验证当前外观并合并同内容对象。隐身和镜头外的旁观端获取零正文。首次配对收到旧可见标记时，专服依原版隐身状态拒绝短请求。观察者重启之后从加密缓存装配且正文为零。覆盖了去 OP 权限、跨维度拒绝、取消和迟到确认、撤回和关闭上传清理。正常重启同一世界后，七项限额保留，临时公开记录和模型正文清空。[发布主场景](<main.txt>) · [原生重启场景](<restart-native.txt>)

`openysm_showcase` 使用独立的资源、组件、网络、命令和存储。历史客户端可以加入新版专服并参与原版游戏，新版客户端可加载公开外观与管理员指定的目录模型。11 个旧数据哨兵字节一致。共装原始移植 JAR 或 Showcase.2 时，Fabric Loader 在初始化前报告冲突。[历史客户端](<old-peer.txt>) · [原始版共装](<coinstall-original.txt>) · [Showcase.2 共装](<coinstall-showcase2.txt>) · [JAR 检查](<jar-check.txt>)

`./gradlew build verifyNativeJar nativeSmokeTest --offline --no-daemon` 通过。检查包括 Fabric GameTest、运行包和加密缓存、MoLang 运行边界、五个平台库及 Linux x64 JNI 与 Java 顶点一致性。三客户端覆盖 Linux OpenGL、Java 回退和原生渲染。系统平台实测范围为 Linux x64，第三方联动、其他操作系统及大规模公网表现仍需各自实测。[构建结果](<build.txt>) · [联机场景复现](<../../../scripts/showcase-multiplayer/README.md>)
