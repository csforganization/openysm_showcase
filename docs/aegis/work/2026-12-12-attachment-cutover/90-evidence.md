# 结论与边界

基线两条反例均复现。远端玩家附件丢失已有绑定，女仆附件则在正确绑定上使用了错误版本的变量。分别复用会话中已保留的旧身体与女仆现有的版本化播放状态，不单独缓存或请求旧资源。复核后把玩家探针延长至放行下载后的解码期；女仆探针增加逐次骨骼缩放断言。两者都验证新模型无附件时释放旧绑定。见[联机证据和边界](<../../../verification/attachment-cutover.md>)。

候选 SHA-256 `31029fa686c1fc2c19c802a4746633e7a848f92ed179a162f327da87d2398c4d`。离线 build、verifyNativeJar、nativeSmokeTest、showcasePressureTest、experience、maid 和 actions 均退出 0。内嵌核心与正式 1.2.0+mc26.2 服务端逐字节相同，未发布或部署。保留既有手写工作记录格式。团队偏好独立提交 087332d，不涉及运行代码。
