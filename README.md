<img align="right" src="shared/src/main/resources/openysm-showcase.png" width="80" height="80" alt="OpenYSM Showcase 像素小鸭">

# OpenYSM Showcase

![Minecraft 26.2](https://img.shields.io/badge/Minecraft-26.2-367A42)
![Fabric Loader 0.19.3 或更新](https://img.shields.io/badge/Fabric_Loader-0.19.3%2B-725A45)
![Java 25](https://img.shields.io/badge/Java-25-B34A1B)
[![客户端 1.2.6](https://img.shields.io/badge/Client-1.2.6-1565B3)][client]
[![服务端 1.2.6](https://img.shields.io/badge/Server-1.2.6-7043AA)][server]

**给自己的 Minecraft 角色换模型、选材质、做动作。** 按 **Y** 就能试穿内置模型，也可以导入自己的 `.ysm`。选「仅本地」时，模型只在你的设备上显示。和朋友一起玩时，在支持 Showcase 的服务器上选「公开」，装了客户端的朋友就能看到你的造型和动作，无需事先安装同一份模型。

[下载安装](#下载安装) · [第一次换模型](#第一次换模型) · [服主设置](#服主设置) · [版本与升级](#版本与升级) · [模组联动](#模组联动) · [上游项目](#上游项目) · [服务器推荐](#服务器推荐)

## 下载安装

使用 **Minecraft Java 版 26.2** 和 **Java 25**。请先安装适配 26.2 的 Fabric Loader（至少 0.19.3）及 Fabric API（至少 0.154.0+26.2）。退出游戏或停服后，把发布页附件中对应的 `.jar` 放进该实例的 `mods/`。

> **旧服升级请先看[五处清理清单](docs/verification/showcase-1.2.6.md#从低于-126-的版本升级)。** 只有从 1.2.6 之前的版本升级才需要这一步。玩家保留本地模型和设置。

| 我要做什么 | 下载哪一包 |
| --- | --- |
| 玩单机、进服务器或加入别人的局域网 | 只装[通用客户端 1.2.6][client]。桌面和 Android 使用同一份 JAR。 |
| 开 Fabric 专用服务器 | 只装[服务端 1.2.6][server]。按运行 Java 的平台选 `windows-x64`、`linux-x64`（glibc）或 `macos-x64`。 |
| 从单机开放局域网，让朋友看到我的公开模型 | 房主在同一实例装[客户端][client]和[对应平台的服务端][server]，再开放局域网。访客只装客户端。 |

两个包都带有核心及所需的 Architectury、Forge Config API Port 和 Cardinal Components 模块。每种包只留一份，勿与旧版 Showcase 单体或 Yes Steve Model 混装。局域网房主请使用同一核心的双包，上表两份 1.2.6 可直接搭配。暂无 ARM64 或 Android 专服包。[查看客户端平台支持](docs/guide.md#渲染平台与传输格式)

## 第一次换模型

1. **先试内置模型。** 进世界按 **Y**，在「外观模式」选「仅本地」，点一张模型卡片。切到第三人称查看效果。Android 可从暂停菜单打开选模界面。
2. **导入自己的模型。** 把 `.ysm`、模型文件夹、ZIP、7z 或[支持的 MXC](docs/guide.md#导入模型) 放进当前游戏实例的 `config/openysm_showcase_client/models/custom/`，回到选模界面点「刷新」。
3. **换材质、做动作。** 在「材质」里选配色。模型带有额外动作时，按 **Z** 打开动作轮盘。想看作者制作的第一人称武器和特效，可在 **Y → 设置 → 渲染** 开启「第一人称持物与特效」。
4. **让朋友看到。** 双方都装好客户端，在支持 Showcase 的服务器里切到「公开」，再选模型。首次公开本机模型时，按提示确认上传。想恢复 Minecraft 皮肤，选「Minecraft 原版」。

公开时，原始 `.ysm` 文件留在本机，其他玩家会收到绘制和播放所需的数据。**请只公开你有权分享的模型。** 如果只想自己看，保持「仅本地」即可。

[模型没出现或朋友看不到？](docs/guide.md#常见问题) · [HUD 和第一人称设置](docs/guide.md#视角和快捷键) · [人多时提高帧率](docs/guide.md#性能与缓存)

## 服主设置

OP 用 Showcase 客户端进服后，按 **Y → 服务器管理** 可以预览或撤下已保存的玩家外观。

| 想实现的效果 | 做法 |
| --- | --- |
| 给大家提供一批可选模型 | 把允许分发的模型放入服务端 `config/openysm_showcase_server/public-models/`，执行 `/openysm_showcase model reload`。 |
| 允许选用服务器模型，限制玩家上传 | 在「服务器设置」关闭上传。已有公开外观仍可分发，目录模型仍可按换模权限选用。 |
| 重连后继续播放动作 | 开启「保存动画状态」。默认关闭，在线动作仍会实时同步。 |

新服**默认允许上传**。开放前请核对上传权限、大小限额及默认外观。`MaxUploadMB = 0` 时仍有 256 MiB 的压缩包硬上限。[配置、带宽与外观保留时间](docs/guide.md#服务器管理)

## 版本与升级

- **[客户端 1.2.5 → 1.2.6][client]**　修复其他玩家站定后偶尔还抬着腿、保留疾跑姿势的问题，改进第一人称换皮、音效和女仆翻炒时的锅铲显示。玩家退出游戏后换通用客户端包。
- **[服务端 1.2.5 → 1.2.6][server]**　修复追踪 Carpet 假人时玩家断线可能引发的崩溃。已射出的箭不会跟着玩家换装，矿车也能正确恢复原版外观。减少了外观校验和同步开销。

**从低于 1.2.6 的旧服升级**，先保存世界、停服、完整备份并确认能还原，按[服主清单](docs/verification/showcase-1.2.6.md#从低于-126-的版本升级)移出本服旧 Showcase 配置和数据，再换包。保留世界其他内容、玩家存档、其他模组数据和玩家本地模型。新版不会自动清理或迁移，玩家需重新选择并公开外观。**从正式版 1.2.6 起，后续升级保留本服数据。**

客户端和服务端独立发布，双方的最低互通版本均为正式版 **1.2.6**。低版本或未安装 Showcase 的玩家仍按服务器原有规则进服，无法使用新版的模型目录、公开外观、动作同步和假人联动。

## 模组联动

Showcase 可以独立使用。以下两个洌泉项目各自提供一份客户端和专服通用的 JAR。多人联机时，按需在双方安装对应项目及其依赖，Showcase 仍按上表分端安装。

### [车万女仆：洌泉](https://github.com/csforganization/TouhouLittleMaid-liequan)

在女仆面板「声音包」左侧打开 **OpenYSM 女仆外观**，选模型或材质。主人或 OP 可以设定公开外观。按住潜行键瞄准女仆，看到轮廓发光后按 **Z**，就能单独选她的动作。[外观保留与复活](docs/guide.md#女仆外观)

Showcase 1.2.6 只对接洌泉版 `touhoulittlemaid-liequan`，上游 Touhou Little Maid 不能代替它。洌泉女仆负责实体、任务和胶片复活。原先由 Yes Steve Model 提供的模型联动在这套组合里由 Showcase 接手，负责显示和公开同步。

### [方庭球韵：洌泉](https://github.com/csforganization/rhythm-of-the-racket-liequan)

玩斗地主等纸牌游戏时，方庭球韵（`ballsports-liequan`）会调用 Showcase 的第一人称手臂来托牌、选牌。模型缺少某侧手臂时，该侧用玩家皮肤补上。**只用牌桌模型手无需安装女仆模组。**

再装洌泉女仆，就能邀请女仆参赛。方庭球韵在支持的 Showcase 女仆模型上适配了棒球投球和挥棒姿势。比赛规则和运动姿势由方庭球韵提供，Showcase 负责显示模型。无需另装上游球类模组。

### Fabric Carpet

服务器装有 Fabric Carpet 时，有权限的玩家可用 `/player <假人名> skin` 为普通假人换装，权限沿用 Carpet 的 `/player`。[假人动作与设置](docs/guide.md#carpet-普通假人)

## 上游项目

OpenYSM Showcase 以 **[OpenYSM 2.6.6.6](https://github.com/OpenYSM/OpenYSM/tree/a515d44686af77155a311b2a592327ca5d45a658)** 为基础，独立维护 Minecraft 26.2 的 Fabric 适配、客户端与服务端拆包、多人外观同步和洌泉联动。Showcase 是社区移植版，独立于 Yes Steve Model 官方发行版。

感谢 OpenYSM 团队以及各上游项目的作者和贡献者。

- **[YesSteveModel / LgeacyYSM](https://github.com/YesSteveModel/LgeacyYSM)** 是 OpenYSM 的代码基础，采用 BSD-3-Clause 许可。
- **[IzumiiKonata / OpenYSM-Updated](https://github.com/IzumiiKonata/OpenYSM-Updated/tree/0306e1fa3bbeaaf6fa8c1af89d87bb7a1c077b85)** 的 Fabric 1.21.11 移植为部分 Minecraft 接口迁移提供了参考。
- **[OpenYSMDev / openysm.cpp](https://github.com/OpenYSMDev/openysm.cpp/tree/3e86bb01b370ecf225d8d89442e6089840f999c5)** 提供了客户端原生渲染计算的 C++ 实现。

项目主体沿用 [MIT 许可](LICENSE.txt)。第三方代码、依赖及模型各有授权，详见[来源与许可声明](THIRD_PARTY_NOTICES.md)和模型自身的 `ysm.json`。

## 从源码构建

[源码结构与构建命令](docs/SOURCE-LAYOUT.md) · [联机测试](scripts/showcase-multiplayer/README.md) · [发布与回退](docs/verification/showcase-release-runbook.md) · [历史档案](docs/archive/README.md)

[client]: https://github.com/csforganization/openysm_showcase/releases/tag/showcase-client-1.2.6
[server]: https://github.com/csforganization/openysm_showcase/releases/tag/showcase-server-1.2.6

## 服务器推荐

### 洌泉 MC 生存服务器｜来方块世界，建一处自己的家

想在熟悉的方块世界里开垦一片天地、搭起自己的家园，再和伙伴们一起探索与生活？欢迎来「洌泉」开启你的生存日常：从第一份物资、第一间小屋开始，把喜欢的风景一点点变成自己的世界。

**种田建造 · 结伴探索 · 书写你的生存故事**

➡️ **[访问洌泉服务器官网](https://洌泉.cn/)**，了解服务器详情与加入方式。

[![洌泉 MC 生存服务器宣传海报](docs/images/liequan-server-poster.jpg)](https://洌泉.cn/)
