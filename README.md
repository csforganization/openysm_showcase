# OpenYSM Showcase for Minecraft 26.2 / Fabric

OpenYSM Showcase 是基于 OpenYSM 2.6.6.6 的独立 Fabric 模组。目标环境为 **Minecraft 26.2** 和 **Java 25**。客户端包 ID 为 `openysm_showcase_client`，服务端包 ID 为 `openysm_showcase_server`；两包各自带一份内嵌核心，无需安装第三个包。共享核心提供协议、模型格式与两端都用到的依赖；渲染加载器、渲染库、外观磁盘缓存和内存预算仅在客户端包内。

[源码在哪](<docs/SOURCE-LAYOUT.md>) · [安装](#安装按运行角色选包) · [版本与升级](#版本与升级) · [玩家上手](#玩家上手) · [车万女仆](#车万女仆) · [公开外观](#公开外观) · [源码构建](#从源码构建) · [发布与回退](<docs/verification/showcase-release-runbook.md>) · [历史档案](<docs/archive/README.md>)

## 安装：按运行角色选包

先安装 Minecraft 26.2、Java 25、Fabric Loader 0.19.3 或更新的兼容版本，以及 Fabric API 0.154.0+26.2 或更新的 26.2 版本。两包已包含所需的 Architectury API、Forge Config API Port 和 Cardinal Components 模块。

| 场景 | 放入 `mods` 的 Showcase JAR |
| --- | --- |
| 单机、本机外观、连接专服或加入 LAN | 只装通用 `openysm-showcase-client-fabric-*.jar`；Android 也是这一份。 |
| Fabric 专服 | 只装与 Java 25 **进程**匹配的 `openysm-showcase-server-fabric-*.jar`：`windows-x64`、`linux-x64`（glibc）或 `macos-x64` 三选一。没有 ARM64 或 Android 专服包。 |
| 在单机开 LAN 并使用公开外观 | 房主同一实例装通用客户端和一份受支持的专服包，两包须接受同一个内嵌核心版本，再从游戏开放 LAN；访客只装客户端。 |

同一实例不要混装旧 Showcase 单体或 Yes Steve Model，也不要安装多份同侧 JAR。旧单体的数据请另行备份。**仅从低于 1.2.6 的版本升级时**，服主须先按[升级步骤](#已有服务器怎样升级)备份并清理本服的旧 Showcase 数据，再安装新版。渲染库支持的平台与专服包目标不同，见[渲染平台](#渲染平台)。

## 版本与升级

### 1.2.6 下载与换包

[下载通用客户端 1.2.6](https://github.com/csforganization/openysm_showcase/releases/tag/showcase-client-1.2.6) · [下载专服包 1.2.6](https://github.com/csforganization/openysm_showcase/releases/tag/showcase-server-1.2.6) · [服主升级清单](#已有服务器怎样升级)

- **客户端 1.2.5 → 1.2.6**　玩家更换通用客户端包。修复其他玩家站立时偶尔保持抬腿或疾跑姿势的问题，改进第一人称动作切换、物品换皮、下载及状态同步。修复部分带视频页的 Ogg 模型无法公开、循环音效未关闭旧流的问题。女仆联动仅支持《车万女仆：洌泉》，修复内置默认模型在短暂翻炒时隐藏锅铲的问题。
- **服务端 1.2.5 → 1.2.6**　服主清理旧数据后按平台更换专服包。修复断线与 Carpet 假人追踪同时发生时的崩溃、切换外观后已发射的投射物跟着换模型、切回默认后矿车保留旧模型的问题。减少外观校验、实体存储和同步开销，支持在特定异常停服场景恢复女仆外观。
- **两端一起更新**才能使用新版公开外观。单机 LAN 房主共装的两包须使用相同内嵌核心，本次为 `1.0.0-dev.30`。单机本地模型无需联网。

### 已有服务器怎样升级

**从低于 1.2.6 的版本升级，服主须先清理本服旧 Showcase 数据，再换包。** 只在跨过这条下限时清理一次。新版沿用原路径，不会代替服主清理，不提供旧数据迁移。

1. 正常保存并停服，完整备份实例并检查能否还原。按 `server.properties` 的 `level-name` 确认实际世界目录。单独保管 `public-models/` 中需要留存的模型源文件。
2. 在换包前把本服的 `config/openysm_showcase_server/`、`config/openysm_showcase_server-server.toml` 和 `<world>/openysm_showcase_server/` 移出运行目录。世界的 `serverconfig/` 或实例的 `defaultconfigs/` 中如有同名 TOML，也一并移出。保留整个世界的其他内容、`playerdata/`、其他模组配置及玩家本地模型。
3. 更换服务端 JAR，启动生成新配置。**恢复对外开放前先核对上传权限和限额。** 新配置默认允许上传（`AllowUploads = true`），`MaxUploadMB = 0` 表示只受 256 MiB 压缩包硬上限约束。原服禁用上传或设有更低限额时，须重新设置。另请核对默认外观和动作持久化，只放回确认要公开的模型源文件，勿放回旧身份、密钥、缓存或外观记录。
4. 玩家退出游戏后更换通用客户端，重新进服选择外观，需要公开的模型重新发布。请核对换肤、重连及一次正常重启后的效果。玩家无需清空本地模型目录。

**从正式版 1.2.6 起的后续更新**，保留本服的世界身份、配置、密钥、公开外观、动作和玩家偏好。详见[服主操作与回归说明](<docs/verification/showcase-1.2.6.md>)。需要回退时停服，恢复旧包及同一次完整备份。

联机版本下限只限制 Showcase 同步。低版本玩家、未安装本模组的玩家仍可按服务器原有规则进入游戏，不能使用新版 Showcase 的目录、公开外观、动作或假人联动。新版客户端连接旧服时也不会同步这些内容。本机模型仍能在本地使用。

### 已发布的 1.2.5

- **[客户端 1.2.5](https://github.com/csforganization/openysm_showcase/releases/tag/showcase-client-1.2.5)**（1.2.4 → 1.2.5）：五档自适应 LOD、Carpet 假人外观和动作、女仆内置模型。修复部分公开模型不可见和加载期间闪回原版。连接专服只需替换客户端包，原有有效设置保留。支持 [1.2.5](https://github.com/csforganization/openysm_showcase/releases/tag/showcase-server-1.2.5)、[1.2.4](https://github.com/csforganization/openysm_showcase/releases/tag/showcase-server-1.2.4)、[1.2.3](https://github.com/csforganization/openysm_showcase/releases/tag/showcase-server-1.2.3)、[1.2.2](https://github.com/csforganization/openysm_showcase/releases/tag/showcase-server-1.2.2)、[1.2.1](https://github.com/csforganization/openysm_showcase/releases/tag/showcase-server-1.2.1)、[1.2.0](https://github.com/csforganization/openysm_showcase/releases/tag/showcase-server-1.2.0) 专服。
- **[服务端 1.2.5](https://github.com/csforganization/openysm_showcase/releases/tag/showcase-server-1.2.5)**（1.2.4 → 1.2.5）：增加普通 Carpet 假人控制和独立默认外观设置，统一未选模型时的公开外观。假人功能需要双方 1.2.5，普通玩家跨版本互通不受影响。单机 LAN 房主共装时须同时换成 1.2.5 双包，使用相同的内嵌核心 `1.0.0-dev.21`。

### 历史版本

- **[客户端 1.2.2](https://github.com/csforganization/openysm_showcase/releases/tag/showcase-client-1.2.2)**（`1.2.1` → `1.2.2+mc26.2`）：不再内置 zstd-jni。优先复用 ZstdNet 提供的绑定，否则使用 Java。玩家移除旧客户端包并换用新版通用包。连接专服无需另装服务端包或核心。
- **[服务端 1.2.1](https://github.com/csforganization/openysm_showcase/releases/tag/showcase-server-1.2.1)**（`1.2.0` → `1.2.1+mc26.2`）：优先使用 ZstdNet，其次是专服私有的对应平台 JNI，最后回退到 Java。服主按平台更换专服 JAR。两端共享核心为 `1.0.0-dev.16`；单机 LAN 房主共装时必须同时更换两包，不可与旧核心混装。
- **客户端 1.2.2 与服务端 1.2.1** 使用公开外观 `appearance_v17`，正文 LOOK v5，服务端模型目录 `directory_v2`。Showcase 的 Zstandard 加载警告会触发[备用编解码器](#公开外观与-mxc-的-zstandard)，不表示 ZstdNet 的网络协商成功或失败。
- **[客户端 1.2.3](https://github.com/csforganization/openysm_showcase/releases/tag/showcase-client-1.2.3)**：从 1.2.2 升级可保留原尺寸贴图，改善密集动画及音轨兼容性。旧客户端仍可连接新服，要显示新版专属外观请换通用客户端包。
- **[服务端 1.2.2](https://github.com/csforganization/openysm_showcase/releases/tag/showcase-server-1.2.2)**：从 1.2.1 升级请按平台替换专服包。新配置不另设上传大小上限，已有配置不变。服务端按接收方能力筛选公开外观。
- **正式版 1.2.3 客户端与 1.2.2 服务端**使用 `appearance_v19`，内嵌核心 `1.0.0-dev.18`。跨版本互联指不同进程；单机 LAN 房主共装的两包仍须使用同一内嵌核心。
- **[客户端 1.2.4](https://github.com/csforganization/openysm_showcase/releases/tag/showcase-client-1.2.4)**（1.2.3 → 1.2.4）：修复 Hold My Items 6.0.0/6.0.1 的作者持物和禁用外部动画开关。玩家只换通用客户端包。支持专服 [1.2.3](https://github.com/csforganization/openysm_showcase/releases/tag/showcase-server-1.2.3)、[1.2.2](https://github.com/csforganization/openysm_showcase/releases/tag/showcase-server-1.2.2)、[1.2.1](https://github.com/csforganization/openysm_showcase/releases/tag/showcase-server-1.2.1)。
- **[服务端 1.2.3](https://github.com/csforganization/openysm_showcase/releases/tag/showcase-server-1.2.3)**（1.2.2 → 1.2.3）：一次流式校验同时判定各代客户端能否读取；按 Java 进程的平台选择一个 x64 专服包。支持客户端 1.2.2、1.2.3、1.2.4。要公开和显示仅新规则支持的密集模型，两端都要升级。单机 LAN 房主共装需同时换为 1.2.4 客户端和 1.2.3 服务端（核心 `1.0.0-dev.19`）。
- **[服务端 1.2.4](https://github.com/csforganization/openysm_showcase/releases/tag/showcase-server-1.2.4)**（1.2.3 → 1.2.4）：修复外观下载过程中断线导致重复释放、专服崩溃的问题。备份后仅替换对应平台的专服包，玩家无需换包。客户端仍为 1.2.4，内嵌核心仍为 `1.0.0-dev.19`，兼容客户端 1.2.2、1.2.3 和 1.2.4。

### 跨版本互通

- 客户端和服务端的最低兼容版本均为**正式版 1.2.6**。每次更新都验证当前两端自连，并双向验证自 1.2.6 起的每个正式版本。开发、候选及试玩包不进入历史矩阵。
- 公开外观使用 `appearance_v21`，服务端模型目录使用 `directory_v3`，Carpet 扩展使用 v2。1.2.6 的公开外观正文格式为 LOOK v5，重启恢复时校验摘要、大小及正文。共同频道存在但策略回复延迟时，客户端会在当前连接上低频重试。
- 本项目局域网试玩服使用 TCP `25565`，地址和包版本以对应部署通知为准。GitHub [发布列表](https://github.com/csforganization/openysm_showcase/releases)按 `showcase-client-<版本>` 和 `showcase-server-<版本>` 分开发布，Latest 只代表其中一端，发布状态不代表测试服实时状态。部署按[发布与回退手册](<docs/verification/showcase-release-runbook.md>)执行。

**Y → 设置 → 性能 → LOD 优化 → LOD 档位**设置自动简化的上限，强度从「质量」到「低、中、高、极速」递增。「质量」沿用原先的小装饰筛选，其余各档会进一步减少绘制的模型块。新配置均默认极速上限、48 FPS。PC 默认关闭，拥挤 8 个、距离 8 格、加载额度 64 MB；Android 默认开启，拥挤 3 个、距离 6 格、加载额度 16 MB。已有有效设置保留。

对其他玩家、假人和女仆，距离、拥挤程度和持续低帧率**各自分级，取最高档，不叠加**，再受所选档位限制。三者都未触发时用原模型。例如距离设为 8 格，5 格处距离项不触发，但低帧率仍可将它简化。自身、相机实体、第一人称手部和模型预览不受影响，不降低动画求值频率。公开世界大贴图的后台解码不依赖 LOD 开关。

| 触发项（举例） | 质量 | 低 | 中 | 高 | 极速 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 距离设为 8 格，距离达到 | 8 | 16 | 24 | 40 | 56 |
| PC 拥挤默认值，同屏数量达到 | 8 | 11 | 14 | 17 | 20 |
| Android 拥挤默认值，同屏数量达到 | 3 | 6 | 9 | 12 | 15 |
| 有效帧率阈值 48 FPS，持续低于 | 48 | 40.8 | 33.6 | 26.4 | 19.2 |
| 相对质量档的目标保留面数 | 100% | 65% | 42% | 24% | 12% |

距离起点可设 2–256 格。拥挤从设定数量开始，每多 3 个同屏自定义模型升一档，退出质量档时保留人数缓冲。帧率恢复也有缓冲，主动限帧会降低有效帧率阈值。按完整模型块取舍，不拆单个方块的面，因此保留比例不是硬性保证。后台准备期间优先用已就绪的较精细网格，不会临时套用超过所选上限的档位。

## 玩家上手

1. 把私有 `.ysm`、`.mxc`、模型目录、ZIP 或 7z 放进 `config/openysm_showcase_client/models/custom/`。按 **Y → 刷新模型** 重新扫描。服主在 `config/openysm_showcase_server/public-models/` 增删愿意提供给玩家的目录模型后，运行 `/openysm_showcase model reload` 即可更新在线列表。该目录只决定服务器下发的模型目录；不控制玩家是否能发布自己的外观。
2. 游戏里按 **Y → 外观模式** 选择原版、本地或公开。Android 也可从暂停菜单打开选模。没有保存偏好时，进服应用服务器设置的默认模式。默认为本地，可恢复本机的模型和贴图。进入公开模式先显示服务器默认模型，选择本机模型时才会准备发布。重连同一服务器时恢复该账号上次选择的模式、模型和贴图，无需重新打包或上传。同一连接内死亡重生和跨维度也保留外观。按 **Y → 设置 → HUD** 或默认快捷键 **P**，可拖动、缩放、隐藏和保存 HUD 人偶。

设置页的「应用」和「保存」会写入实例的 `config/openysm_showcase_client-client.toml`，首次提示的确认也写入同一文件。 「锁定轮盘」「打开动画调试」和「打开额外玩家渲染配置」在新实例中默认未绑定。Minecraft 保存的已有键位可继续使用。在 **Y → 设置 → 性能** 中，「模型加载额度」默认 64 MB（1–4096 MB，沿用配置键 `ShowcaseModelMemoryMB`，不覆盖已保存的值），按压缩字节计算。公开模型累计压缩 LOOK 正文大小，本机 `.ysm` 导入按单个压缩源文件检查；视野中仍在使用的模型不会为较近的新模型而卸载，预算不足时优先回收视野外的装配。同一外观换模时，若新旧模型不能同时装入且无人继续使用旧模型，会先释放旧模型再加载新模型。`ShowcaseCacheExpiryDays` 默认 14 天，从模型最近一次在视野中使用时计时；设为 0 表示永久缓存。内容未变化时优先复用已验证的磁盘正文，不重复向服务器拉取。普通缓存按 512 MiB / 256 个正文整理；仍被玩家或女仆引用且未过期的正文不因这个整理预算被挤掉，因此磁盘占用可能超过该预算。

选模列表按模型原有路径展示。本机根目录的模型直接显示在首页，作者自建的文件夹保留。同名本机和服端模型各有一张卡片，可在提示中看来源。原有本机选择和收藏可以继续读取。 模组随包的四款杂项模型各显示一次。公开使用时仅同步模型标识和贴图，不上传或下载这些模型的正文。 艾力克斯和史蒂夫分别使用所选模型的细手臂和宽手臂。玩家有布局匹配的自定义皮肤时使用该皮肤，否则使用对应的原版贴图。普通玩家可直接选择服务端目录里的公开模型；这一操作不受玩家上传开关影响，仍遵守服主的换模规则。

OP 可在 **Y → 服务器管理 → 服务器设置 → 公开外观过期天数** 配置 `PublicLookExpiryDays`。默认 14 天，填 `0` 永久保留。在线时不计入离线时长。缺少在线时间的记录从首次检查时起算。过期后撤回玩家公开外观，下次进入公开模式显示服务器默认模型；仅在无人使用时清理上传正文，不影响女仆外观、服务器目录模型或玩家本机原文件。

OP 可在同一页面设置「女仆死亡后外观保留天数」：默认 1 天，`0` 永不过期。从实际死亡起按现实时间计时，停服期间也计时。期限内用原死亡胶片复活，服务端确认原记录、主人和复活目标并写入新的外观记录后，公开外观才会随女仆恢复。超期不恢复 Showcase 外观，但不影响原生复活。区块卸载和收纳不会开始计时；旧存档没有死亡记录的外观不追溯。如果复活已获准、世界已保存同一只女仆而外观写入中断，1.2.6 在实体从区块加载后复核主人、UUID、死亡记录、有效期和本次恢复标记，再尝试恢复。胶片、照片和女仆箱不携带这个区块标记。外观先落盘而世界没有保存实体时，保留外观记录，不会自动重建实体。

## 车万女仆

**与 Inventory Particles 共装时请核对女仆包。** 在洌泉女仆 1.7.6 上，物品图集提前绘制手办可能导致客户端崩溃。洌泉女仆 1.7.7 有不同的测试构建，本次[整合包联测](<docs/verification/showcase-1.2.6.md#物品图集与自由视角>)通过的手办修复包 SHA-256 以 `111d4f812e26` 开头。只换 Showcase 无法修复女仆旧包中的手办底座。

1.2.6 仅联动 Minecraft 26.2 Fabric 的《车万女仆：洌泉》（`touhoulittlemaid-liequan`）。原有物品及存档命名空间 `touhou_little_maid` 保持不变。在女仆面板的「声音包」左侧打开 **OpenYSM 女仆外观**。右侧点模型卡片，按当前外观模式应用。原版继续显示原生外观并记住私人选择，本地只在当前客户端应用，公开模式同步给旁观者。玩家和女仆共用 LOOK v5 的打包、传输、校验、加载及缓存。全新发布前确认发送用于渲染的运行包，原始 `.ysm` 留在本机。若同一账号当前已经公开了相同且未修改的本机模型，给女仆点同一张卡片会直接引用服务器已确认的 LOOK。左侧「材质」打开当前已应用的模型，点选后只更新材质，保留原公开模型包与动作。服务器在当前维度按已加载的女仆 UUID 查找目标，并校验操作者是主人或 OP。女仆移出客户端追踪范围后，已打开的面板仍可提交。OP 可以在 **Y → 服务器管理 → 服务器设置** 修改尚未明确选择的女仆默认模式。新配置默认原版（`DefaultMaidAppearanceMode = "VANILLA"`），已保存的服务器设置继续生效。

女仆和假人可以直接选择客户端内置模型，无需上传。与玩家一样，选卡换模型，切换外观模式不清除选择。进入「公开」时恢复已保存的选择；没有选择就使用玩家的服务器默认模型和材质。更换公开模型后，服务端在最后一个存档和传输引用释放后回收旧模型包，不删除本机源文件。

按住潜行键瞄准可编辑的女仆，轮廓会发光。按一次轮盘键（默认 **Z**）打开她的动作轮盘。齿轮打开模型自带设置，中央的锁控制这只女仆在移动时是否维持动作。公开动作同步给追踪者。模型标记为保留末帧的动作在完成后维持姿势，直到主动取消、换动作或换模型。动作期间暂停该女仆的普通语音和实体绑定 AI 语音，声音包预览不受影响。普通公开换模时，先保留已经绘制的外观，等新模型可绘制后直接切换。女仆面板在预览尚未加载时仍显示已确认的模型名。首次进入视野且没有旧外观可用时，使用原版外观等待。[单机和联机验收](<docs/verification/showcase-maid.md>)

在地面坐下时，按当前姿势的人物支撑几何贴合地面。可以识别人物主体时，独立的召唤物等骨骼树不参与座面计算。刷新本机模型后，女仆已选材质缺失时，显示模型的默认材质，可以重新选择材质。乘坐时，臀部对齐载具提供的座位锚点；洌泉女仆坐垫沿用模型声明的座面高度。作者可用 `SeatLocator` 骨骼标记精确支撑点。没有该骨骼时，兼容常见的骨盆和左右大腿骨命名。无法辨认这些骨骼的模型继续使用作者的原坐姿位置。

## Carpet 普通假人（1.2.5 起）

客户端和服务端都需要支持假人外观的 Showcase。服务端安装 Fabric Carpet，**不需要车万女仆或 GCA**。在专服或已开放的局域网世界中，靠近同一维度、已被客户端追踪的普通假人。所有编辑入口都跟随 Carpet 的 `/player` 权限，不对真人或 `shadow` 影子生效。

- **换肤**：输入 `/player <假人名> skin`。如果服务端还装了 [GCA](https://modrinth.com/mod/gca/version/jwP7NGo6) 并开启 `/carpet openFakePlayerInventory true`，也可以打开原有假人背包，放下鼠标上拿着的物品，再点「皮肤」。点击会关闭背包，不需要安装另一个背包模组。
- **动作**：按住潜行瞄准假人，看到金色轮廓后按轮盘键（默认 **Z**），或输入 `/player <假人名> action`。未应用模型时可从提示页进入「皮肤」。轮盘可播放模型动作、打开模型设置、锁定移动时的动作，不改变 Carpet 的任务。
- **外观**：假人默认「公开」（`DefaultBotAppearanceMode = "PUBLIC"`），未选模型时使用玩家的默认模型和材质。OP 可在 **Y → 服务器管理 → 服务器设置** 单独调整假人默认模式，只影响未明确选择模式的假人。「本地」使用本机选择，「原版」显示原生外观。切换材质保留动作，换模式或下线都不删除已保存的公开模型。离开追踪范围或权限失效后不能继续编辑。
- **重启后**：重新生成同一 UUID 的普通假人，会恢复已保存的公开模型和材质。默认不恢复动作和锁定。需要续播时，OP 可在 **Y → 服务器管理 → 服务器设置** 中开启「保存动画状态」。Showcase 不会自动生成假人。

## 公开外观

已绘制的玩家和女仆公开模型在离开镜头后仍可保留装配。只要实体继续被追踪、具备显示资格且没有被缓存预算回收，重新入镜就能直接绘制。只有实际入镜或打开获准预览才触发全新运行包加载。

同一份运行包携带播放所需的几何、贴图、模型动画、MoLang、模型函数、控制器回调、时间线、模型音轨、载具及投射物资源，以及语言表和已定义的表单文案。观察端用本地模型的解析和播放链路运行这些数据。使用 Opus 或 Vorbis 的模型音轨、RGBA、BMP、PNG、JPEG、WebP、AVIF 图片和 `ysm.particle` / `ysm.abs_particle` 可通过这条链路。公开模型在观察端受表达式复杂度、运算量、音频和粒子额度限制。`ysm.sync` 负责数值事件，`v.roaming` 负责漫游变量。OP 可在 **Y → 服务器管理 → 服务器设置** 开启「保存动画状态」（`[showcase].PersistAnimationState`，默认关闭）。公开玩家和女仆的动作配置始终向获准旁观者实时同步。开启保存后，同一已批准模型的动作进度、保持末帧和模型设置可在重连后恢复。支持有限的数值、布尔选项和字符串状态；接续不会重放已播过的动作触发和音效。私有模型状态保留在本机，不上传。关闭开关不删除已保存记录。

OP 从 **Y → 服务器管理** 查看这个世界已保存公开模型的玩家，名单标明在线或离线。可查看已保存的模型和贴图、拖动旋转预览，或撤下记录。 预览优先复用已加载或已缓存的模型；新下载仍受并发、限速和本机模型内存预算约束。面板会区分下载、校验组装与内存不足。**服务器管理 → 服务器设置** 可选择默认外观模式和传输限额。默认模式写入 `config/openysm_showcase_server-server.toml` 的 `[showcase].DefaultAppearanceMode`，可选 `VANILLA`（原版）、`LOCAL`（本地）或 `PUBLIC`（公开）。已有偏好继续优先，在线玩家保留当前模式。设为公开时，新玩家先显示服务器默认模型，首次公开本机模型需要确认。上传默认开启，可设大小、全服上传并发、上传分块窗口、每位玩家下载并发及全服下载并发。关闭上传会拒绝新上传并停止在途上传，已确认的外观仍可分发、预览和恢复。`MaxUploadMB` 新配置默认 `0`（不另设单文件限额），可填 0–128 MB（1 MB = 1,048,576 字节），仅计算实际上传的压缩运行包。OP 可在服务器设置中调整限额。1.2.6 不按展开体积或内存估算二次限额。双包不会读取或迁移旧单体 TOML；如需沿用某项，由管理员核对后在新配置中手动设置。公开外观正文的出站限速读取 `[server_scheduler].BandwidthLimit`。服务器目录模型正文走独立的窗口和连接背压，不计入该限速，每个世界的公开外观正文和暂存共用 256 MiB / 1,024 项额度。每位玩家同时只有一个公开外观。重复点击当前已公开的同一份本机模型会保留贴图和发布状态，选其他模型会替换当前外观。专服校验数据、权限和限额，并按内容去重。4 MiB 以内的上传可使用每世界 16 MiB 的共享暂存预算，直接校验收到的分块再落盘。大包和超出暂存预算的上传使用磁盘暂存。多人同时看同一模型时可共用分块读取。低带宽下缩小预读窗口，让不同模型也能轮流发出。超限或校验失败时，选模界面显示发布状态。

服务端身份、暂存和已应用外观位于 `<world>/openysm_showcase_server/`。每位玩家只有一条已应用的公开外观，离线时停止对外发布，重连按当前规则恢复；主动切换到本地或原版以及 OP 撤回会删除该玩家的恢复记录。旁观端收到有效发布引用后才会读取对应缓存；更换模型后，新包准备好才更新索引并回收无人引用的旧正文。其他玩家仍在使用的共享包会保留。公开意味着旁观者能接触自己收到的渲染数据。客户端按账号、地址和世界身份保存偏好；同服恢复优先用匹配的本机模型，源文件变更或缺失时读取服务端已确认的运行包。双包不沿用旧单体的偏好或缓存，首次扫描会重建派生缓存。

新版之间公开时不缩图、不重命名空名骨骼，也不改写有限的可见边界和关键帧分量。空父级仍表示独立根节点。主模型、载具、投射物和附加材质的 RGBA 像素按原尺寸写入；新版 LOOK 不另设单边 2,048、总像素、本机贴图字节或聚合解包/对象估算门槛。上传大小只按压缩帧计算：服务器配置限额优先，另有 256 MiB 压缩帧硬上限。解包字节数仅记录在包描述符中，用于核对完整性，受现有整数描述符格式表达能力限制，不作为上传或解析预算。新版仍检查格式、有限数值、索引与各脚本/音轨自身限制；图片解码器、客户端内存和设备显存仍可能影响实际加载。

新版支持关键帧密集的动画，不抽帧或删音轨。当前外观不按解包字节数或对象估算拒绝；客户端在上传前验证本机模型，服务端仍须独立核对实际收到的压缩限额、摘要和包格式后才能保存/分发，不信任远端客户端的校验声明。服务端按当前配置限制压缩上传，不负责渲染或客户端内存预算。校验期间仅保留必要的结构信息。首次追踪、动作和材质切换发送完整状态，之后单独修改变量时只发本次变化的键值。旁观者用主体类别、UUID 和外观修订号匹配更新。

本版支持 Yes Steve Model 3.0 快照中容器和模型版本均为 `0.1.2-unstable` 的完整 `.mxc`。支持的动画、MoLang、表单、贴图和附件可以本地播放，也可使用现有公开流程。兼容性按实测的格式和功能记录。7z 支持普通单流压缩头、最多 16,384 项和 512 MiB 展开数据。 [MXC 验收](<docs/verification/mxc-import/README.md>) · [历史模型兼容验收](<docs/verification/model-compatibility/README.md>)

## 模型、配置和缓存目录

- 客户端 `config/openysm_showcase_client/`：`models/custom/` 和 `models/built/` 是本机模型来源；`exports/` 保存导出模型。`preferences/` 保存本地选择、按服务器区分的外观偏好和私人动作状态，`keys/` 保存客户端密钥。`cache/local-picker/` 是本机选模缓存，`cache/bodies/` 保存下载的目录模型，`cache/showcase-client/` 保存收到的公开运行包。
- 服务端 `config/openysm_showcase_server/`：`public-models/` 是服主明确提供给玩家的目录；`keys/` 和 `cache/` 是服务端独有。`<world>/openysm_showcase_server/` 保存该世界的服务端身份、公开记录和动作状态。
- 旧的「授权模型」功能已移除。客户端 `models/authorized/` 和服务端 `authorized-models/` 不再创建或扫描；旧文件原样保留，不会自动公开。服务端模型目录同步使用 `directory_v3`，需要两端都支持该频道；它与公开外观是不同的频道。
- 旧单体的 `config/openysm_showcase/`、原 TOML、旧世界目录与缓存均保留原位，不自动导入、公开或删除。若仍需要旧模型，只手动复制已确认用途的源文件；私有模型不要放进服务端的公开目录。不要删除模型来源、偏好、密钥或世界数据。

## 第一人称渲染

Minecraft 决定第一人称何时画手，并负责物品的换物过渡、持物姿势和地图。它请求绘制手臂时，Showcase 可使用模型的手臂网格和 `fp_arm` 动画；模型的 `Background` 仍单独绘制。

**Y → 设置 → 渲染 → 第一人称持物与特效**是 Showcase 的扩展，默认关闭。开启后，当前物品有匹配的作者绑定时，由作者网格替换同一只手里的原版物品。没有匹配时仍交给原版。独立攻击特效继续显示。这个设置不改变手臂绘制时机、投掷物或第三人称。选择本地外观时，自己射出的箭可使用模型声明的对应实体皮肤，旁观者看不到私人资源。见[第一人称作者持物验收](<docs/verification/first-person-authored-weapons.md>)。

支持按物品 ID、标签和类型匹配，保留作者使用的原动作名，包括 `$iron_sword` 等省略默认命名空间的写法。主副手已上膛弩、主手抛竿按对应状态选择。三叉戟可使用旧式 `:spear`，新版长矛使用 `:lance`。同帧换盾与格挡、居中拉弓和双手共用网格的过渡保留独立特效。

Hold My Items 6.0.0、6.0.1 均可联动。开启「第一人称持物与特效」可显示匹配的作者物品；开启「禁用其他模组第一人称动画」时 HMI 让回手部渲染，不改 HMI 自身的设置。

## 隐藏原版鞘翅

**Y → 设置 → 渲染 → 隐藏原版鞘翅**默认关闭。点击「应用」或「保存」后，仅在本客户端隐藏玩家装备的原版鞘翅，原版外观和自定义外观均适用。不影响装备、飞行、其他玩家看到的画面，或模型自带的翅膀。

## 渲染平台

C++ 库用 x64 SSE2 或 ARM64 NEON 计算模型骨骼和顶点，Blaze3D 负责绘制。完整 JAR 内置 Windows x64、Linux x64 和 ARM64（glibc ≥ 2.28）、macOS Intel 和 Apple Silicon（macOS 11 及更新），以及 Android 8.0 及以上的 ARM64 和 x86_64 渲染库。Android 启动器需提供能运行 Minecraft 26.2 的 64 位 Java 25。日志中 `OpenYSM renderer: openysm.cpp SIMD (android-arm64)` 表示 ARM64 库已加载，`OpenYSM SIMD first geometry submission` 表示游戏已提交原生计算的顶点。

平台或 JVM 缺少适用的渲染库时使用 Java 渲染。高级设置里的「兼容性渲染器」或 `-Dopenysm.showcase.disableNative=true` 也可选用 Java。此设置不影响模型压缩。

### 公开外观与 MXC 的 Zstandard

- **客户端（包括 Android 与单机 LAN 房主）**：客户端包与共享核心均不携带 `zstd-jni`。仅在 Fabric 确认 ZstdNet 的内嵌绑定已启用时才尝试复用；未安装、接口不兼容或库加载失败时使用内置 Java 编解码器。Android 等待 ZstdNet 自己加载 Bionic 库，未就绪时走 Java。
- **独立专服**：优先使用 ZstdNet 的绑定。没有可用绑定时，使用专服包内与平台匹配的私有 JNI；它不注册成 Fabric 模组，不参与其他模组的依赖选择。私有库也不可用时改用 Java。
- 两条路径均读写 LOOK v5，无字典、带校验和、窗口上限 1 MiB。编码结果大小和哈希可能不同。损坏的帧、越界数据和校验错误直接拒绝，不换解码器重试。Showcase 的回退不会替代 ZstdNet 自身的网络压缩。

## 从源码构建

从源代码构建完整 JAR 需要 JDK 25、[Zig 0.15.2](https://ziglang.org/download/#release-0.15.2) 和 [Android NDK r28c](https://github.com/android/ndk/releases/tag/r28c)。将 `ANDROID_NDK_HOME` 指向 NDK 解压目录。Windows 可在 Git Bash 编译原生库，再用 `gradlew.bat` 构建。仅构建桌面库时可用 `bash scripts/build-native.sh desktop`。

```bash
bash scripts/build-native.sh all
./gradlew build assembleShowcaseDistributions nativeSmokeTest showcasePressureTest
```

`assembleShowcaseDistributions` 需要 Python 3.11+（Windows 可用 `-PshowcasePython=python`）。发布输出在 `build/showcase-distributions/`：一个通用客户端和三个按平台区分的 x64 专服包，共用字节相同的核心。客户端、服务端版本用 `-PshowcaseClientVersion=` 和 `-PshowcaseServerVersion=` 分别设置。核心内容改变时必须使用新的 `-PshowcaseCoreVersion=`，审核[核心内容锁](<gradle/showcase-core-lock.json>)并重新验收共装；仅更改外包不需要更新核心。`build/libs/` 的 Loom 单体仅用于开发回归，不安装或发布。`build` 包含 Fabric GameTest、独立模组身份、运行包、加密缓存、MoLang 及 Zstandard 选择与互操作测试。可用 `python3 -B scripts/smoke-showcase-server-codec.py <本机专服包> [--zstdnet <ZstdNet模组包>]` 验证私有 JNI、Java 回退及可选的 ZstdNet 优先级。`nativeSmokeTest` 在本机调用 JNI 并与 Java 顶点输出比较。`showcasePressureTest` 覆盖格式、缓存、专服传输和两种渲染的极限用例。构建前执行 `clean` 会清除生成的原生库，需要重新运行原生构建。

## 工作区约定

- `build/` 是可重建的构建区；`build/showcase-distributions/` 中的是待验 JAR。归档、签名和发布验收由[发布与回退手册](<docs/verification/showcase-release-runbook.md>)统一说明。旧版本的原始发行物、校验记录与验收证据保留原位。
- `run/` 存放本地和线上实例。测试结束后可清理确认无用的临时实例；需要保留的测试世界与日志归入 `run/archived-tests/`，正式服备份放 `run/lan-save-backups/`。不要按「测试服」或「旧版本」名称直接删除世界、模型或配置。
- 离线 Gradle 依赖和测试证据存放在 `.upstream-probe/`。整理时区分依赖缓存、验收证据和可重建的编译缓存，不整体清空。

[上游版本和许可证](<THIRD_PARTY_NOTICES.md>) · [1.2.0-dev.2 压测与审查](<docs/verification/stress-audit/README.md>) · [1.2.0-dev.1 性能数据](<docs/verification/deep-optimization/README.md>) · [1.1.0 验证](<docs/verification/optimization/README.md>) · [1.0.0 验证](<docs/verification/standalone/README.md>) · [联机测试复现](<scripts/showcase-multiplayer/README.md>)
