# 公开模型冷替换：旁观者的矿车和箭

基线 `46705af`，Fabric 26.2。隔离测试让新模型先完成发布，再暂缓旁观者的下载请求。此时必须能区分服务端已宣布的版本和客户端已实际绘制的版本。测试使用真实 Minecraft 实体与合成作者模型，不依赖某个玩家的模型文件。

## 玩家

[原始记录](<../../.upstream-probe/attachment-cutover-proof/before.log#L32-L35>)：同一个玩家仍绘制旧身体，但矿车和箭各 21 次渲染都回到了原版。正常的上传等待阶段没有更换身体；问题发生在新版本已公告、客户端还没有新模型时。

[附件解析](<../../client/src/main/java/org/openysm/showcase/publication/client/ShowcaseAttachments.java>)在 tick 和绘制路径上都检查当前已显示的旧身体。只有会话仍在跟踪同一可见玩家、旧模型仍由[外观会话](<../../client/src/main/java/org/openysm/showcase/publication/client/ShowcaseClient.java>)保留、该附件原本就绑定同一实体、版本和模型实例时，才保留绑定。不会替新附件创建旧绑定，也不下载旧版本。拿到新模型后仍按新模型声明的附件类型决定是否替换。

## 女仆

[原始记录](<../../.upstream-probe/attachment-cutover-proof/maid-before.log#L64-L67>)：旧箭的 21 次绘制没有绑定错误，但 `roaming_probe` 从 `1.5` 变成缺值默认值 `0.5`。旧模型错误地读到了新版本的变量。现在按实际选中的附件外观调用 [renderedPlayback](<../../client/src/main/java/org/openysm/showcase/publication/client/ShowcaseMaidClient.java#L293-L298>)，与女仆身体共用同一个版本判断。

## 验证结果

- [玩家实测](<../../.upstream-probe/attachment-cutover-proof/experience.log#L32-L36>)：等待期间各 20 次，计入随后传输和解码共各 296 次，均保持正确绑定。日志中的 `other` 表示并非最新公告对应的模型；逐次身份断言确认是先前的正确绑定。
- [女仆实测](<../../.upstream-probe/attachment-cutover-proof/maid.log#L64-L69>)：下载屏障内采到 20 次箭绘制，绑定和缩放无错配，值保持 `1.5`。旧、新身体分别记录 25 和 23 帧。
- [邻接回归](<../../.upstream-probe/attachment-cutover-proof/actions.log#L18-L24>)：附件私有变量、下车、换主、撤回及本地值继承通过。

## 可重跑的测试

在 [联机测试入口](<../../scripts/showcase-multiplayer/run.py>) 使用 `--native --mod <客户端> --server-mod <服务端>`，分别运行 `--experience`、`--maid-mod <女仆模组> --maid-config-api <配置依赖>` 和 `--actions`。前两项通过渲染器返回值检查是否选用了原版路径，并核对绑定身份。玩家额外统计放行下载后到新模型可用前的绘制；女仆在下载屏障期间逐次核对实际骨骼缩放。两项都要求没有相应附件的新模型最终释放旧绑定。第三项单独验证下车、箭归属变化、撤回和 LOCAL，不等同于在下载屏障内逐一触发这些操作。

范围：远端玩家 PUBLIC 自定义模型到自定义模型的冷替换，以及女仆旧附件的版本化状态。未改变目录模型、本地第一人称、协议或缓存预算。不承诺模型已解码但皮肤尚未上传期间身体和附件同帧切换，也未做像素级比对。
