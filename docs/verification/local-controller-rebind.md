# 本地模型：控制器重建与换装恢复

基线 `23acd2d`，在隔离的三客户端 Fabric 测试环境运行浮士德原档（同[分段验证](<first-person-stages.md>)）。仅使用 LOCAL，不上传原档。调用作者 `extra_config` 表单入口并读取实际 MoLang 值，不以勾选框缓存或保存文件代替。用相同客户端目录重启发布者，未重新手选模型；在重进后发放测试钻石剑。以下链接是本机忽略的验收记录。

- [基线重进](<../../.upstream-probe/rejoin-proof/persist3-Publisher-reconnect.txt#L105-L109>)曾出现持久化已启用、快照含 `v.eye` 与 `v.hat`，两项实际求值都为空；另有重启正常的样本。用[同模型重建](<../../.upstream-probe/rejoin-proof/enabledRebind-Publisher.txt#L482-L486>)稳定隔离出这一失效条件，不能断言所有重进都会触发。控制器重置会清除已应用值，原本仅玩家或模型哈希变化才触发私有恢复。
- [会话](<../../client/src/main/java/org/openysm/showcase/publication/client/ShowcaseClient.java#L1332-L1354>)复用已有控制器代次；仅代次变化时重新绑定内存中的播放状态，不重读存储，不每帧写回。模型或玩家变化仍走原隔离路径。未改默认开关、公开协议或服务端。
- 开启持久化：[JNI 重建](<../../.upstream-probe/rejoin-proof/enabledFixed-Publisher.txt#L734-L735>)及[重进](<../../.upstream-probe/rejoin-proof/enabledFixed-Publisher-reconnect.txt#L115-L116>)均为 1、1；[Java 重建](<../../.upstream-probe/rejoin-proof/enabledJava-Publisher.txt#L612-L613>)及[重进](<../../.upstream-probe/rejoin-proof/enabledJava-Publisher-reconnect.txt#L121-L122>)均为 0、1。默认关闭：[重建](<../../.upstream-probe/rejoin-proof/disabledFixed-Publisher.txt#L277-L281>)和[重进](<../../.upstream-probe/rejoin-proof/disabledFixed-Publisher-reconnect.txt#L65-L66>)均不恢复两项。
- 这六段共 2,803 次作者网格提交；5 次放行原版均是重建或重进时的首个空手样本（`hold_mainhand:empty`，握点未隐藏），[随后才进入持剑](<../../.upstream-probe/rejoin-proof/enabledFixed-Publisher.txt#L615-L621>)。没有持剑后段回退。首帧仍有闪现可能，不以旧姿态覆盖当前未声明替换的动作。未覆盖完整整合包、其他控制器或最终屏幕像素。
- [构建](<../../.upstream-probe/rejoin-proof/build.log>)和[三端联机回归](<../../.upstream-probe/rejoin-proof/actions.log#L34-L35>)通过。常驻回归在相同模型清空并重建控制器，检查私有单选值、漫游换装和主副手分段。客户端候选 `1.2.1-rebind.audit+mc26.2` SHA-256 `9c18fff450e5229f29455e53423b1c67d334ac99f4e89e393ae0bf07d030e4fa`，内嵌核心与正式 `1.2.0` 专服逐字节一致。未发布或部署。
