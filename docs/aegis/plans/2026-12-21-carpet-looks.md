# Carpet 假人外观及模型动作

## Goal
让可用 `/player` 的玩家用 `/player <名字> skin`、`/player <名字> action`、潜行瞄准 + 轮盘键（默认 Z）操作普通 Carpet 假人。安装 GCA 并开启假人背包时额外显示「皮肤」。不新建背包、不代执行假人任务、不编辑真人和 shadow。

## Architecture / Tech Stack
Fabric 26.2、Java 25。由服务端以真实实体类型、shadow 标记和 Carpet 的命令权限判定目标。客户端不能从远端玩家类型或箱子标题可靠识别假人，故增加仅向声明支持的连接发送的目标通知，绑定 UUID、实体编号及可编辑性，背包另绑定容器编号。沿用现有受控实体（女仆）的模型、材质、模式、发布、动作、持久化与下载；不把假人当作登录玩家写入玩家外观，也不套用驯服和死亡胶片行为。客户端复用轮盘和选模页面，绘制仅限已确认目标。Carpet/GCA 细节放独立适配类，不复制整套服务或 UI。

## Baseline / Authority / Compatibility Boundary
按用户确认：无 GCA 仍有指令，编辑跟随 Carpet 权限。依照 AGENTS.md、README 的车万女仆章节、docs/SOURCE-LAYOUT.md 和 2026-12-17 跨版本计划。沿用 LOOK v5 与 v17/v19/v20 原始编解码；不支持扩展的连接不接收假人专用消息，缺失依赖或对象不匹配时不启用。只做源码及隔离测试，不发布、部署或更换玩家实例。

## TDD Route / Verification
会话模式 off，skipped，采用实现后回归。对照真实 Carpet/GCA 签名，验证独立编译、原有测试、可用的隔离联机测试。针对真人、shadow、无权限、无 GCA、无女仆、追踪变化、旧连接、相邻两目标以及按键和按钮分别记录已验证与待验证项。

1. shared 的 LookProtocol / LookPayloadRegistration 只新增可选目标通知；服务端 ShowcaseServer、ShowcaseMaidServer、MaidPlayback 和 Carpet 适配器负责追踪、指令、背包和每次编辑的校验。`:server:compileJava` 不得依赖客户端。
2. 客户端渲染适配层和 Mixin 绑定真实远端玩家，未命中继续原有路径；ShowcaseClient / ShowcaseMaidClient、MaidModelScreen、MaidRoulette 和 AnimationRouletteKey 复用选模与动作，明确显示假人身份，拒绝过期界面。`:client:compileJava` 不得依赖服务端。
3. 检查 `./gradlew build`、受影响协议和真实测试客户端，确认不会误开本人面板，补充使用说明，复核本次差异。若真实边界未测到，明确保留缺口，不宣称已上线。
