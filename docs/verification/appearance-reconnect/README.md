# 首页管理入口与同服外观恢复验收

验收包为 OpenYSM Showcase `1.2.0-dev.7+mc26.2`，SHA-256 `761d3d1b0c056774477936cf53d81ea167f109235179cdf6e6d372821b403fc9`。实际客户端为 Linux x64、Minecraft 26.2、Fabric Loader 0.19.5、Fabric API 0.161.1+26.2、Java 25，使用随包原生渲染器。

- `--actions --native --action-source src/smoke/resources/mxc/showcase-actions.mxc` 实测了 240×160 的 YSM 首页管理入口。普通玩家看不到入口，在线获得 OP 后可以直接打开管理页，在线撤销 OP 后原页面隐藏入口。客户端重连与重启均恢复确认过的公开模型和非默认贴图，两名观察者绑定了相同外观。服端目录模型恢复时上传为零。换地址、主动回本地或源模型内容变化时无自动上传。设置与 HUD 恢复回归通过。
- `--restart-policy --native` 验证同一世界重启后保留七项服务端限额，旧发布正文已回收，发布者进服后可从客户端重新发布相同内容。OP 确认撤回外观后，客户端重启显示公开默认外观，上传请求和数据均为零。
- 三个 Java 进程分别检查偏好写入、读取和撤回，验证世界、配置地址、登录账号与服务器玩家 UUID 的隔离，以及超长和无效记录的处理。
- `--stress-rounds 12 --wan --native` 使用四名发布者和两名观察者，在隔离环回内模拟 45 ± 7 ms 延时及 0.2% 丢包，共完成 48 次公开发布。观察者重启后从本机缓存加载，拉取请求及正文均为零。最后一次撤下外观后，服务端临时正文全部回收。
- `./gradlew build verifyNativeJar nativeSmokeTest showcasePressureTest --offline --no-daemon` 通过。覆盖 Fabric GameTest、原生库清单、JNI 和传输压力。

旧版 dev.6 没有写入联机公开偏好。首次用新版连接时需要重新选择一次公开外观。客户端更新时沿用原实例的模型和配置。频道与运行包沿用 `appearance_v4` 和 v5。Android 实机界面与文件保存未在本轮执行。

[联机验收命令](<../../../scripts/showcase-multiplayer/README.md>)
