# 验收与边界

> 历史候选的验证记录。后续澄清要求保留作者武器替换；当前第一人称以[作者武器验收](<../../../verification/first-person-authored-weapons.md>)为准。公开附件和本地 MXC 修复仍有效。

- [用户可读验收](<../../../verification/ysm-model-parity.md>)记录官方参考、源码行为、反例与剩余限制。
- [枫璃基线](<../../../../.upstream-probe/ysm-model-parity-proof/hand-before.log>)仅开启开关时记录到替换作者剑/盾；[JNI](<../../../../.upstream-probe/ysm-model-parity-proof/hand-after.log>)、[Java 回退](<../../../../.upstream-probe/ysm-model-parity-proof/hand-java.log>)记录各物品的原版提交，保留空手、双手地图、第三人称对照。[共享武器对照](<../../../../.upstream-probe/ysm-model-parity-proof/attack-shared-before.log>)复现共享剑刃泄漏；[最终挥击](<../../../../.upstream-probe/ysm-model-parity-proof/attack-shared-after.log>)仅提交原版剑盾和独立世界特效，关闭特效后只提交原版剑盾。
- [无名骨缓存基线](<../../../../.upstream-probe/ysm-model-parity-proof/locator-before.log>)重现伪环；[最终构建](<../../../../.upstream-probe/ysm-model-parity-proof/final-build.log>)验证旧缓存仍可读且原 LOOK 无名骨限制不变。完整构建/压力包括四项 GameTest，退出码 `0`。
- [公开附件基线](<../../../../.upstream-probe/ysm-model-parity-proof/attachment-before.log>)在第一次快照更新后等待超时；[最终三端联机](<../../../../.upstream-probe/ysm-model-parity-proof/final-tcp.log>)届时保持本机缩放并跟随同步值，退出码 `0`。
- [候选和正式专服指纹](<../../../../.upstream-probe/ysm-model-parity-proof/final-sha256.txt>)内嵌核心逐字节一致。证据强度 B；未运行原版 YSM 作逐像素比较，无交付或部署。旧工作树未初始化结构索引，本轮沿用既有 Markdown 记录，不新增脚手架。
