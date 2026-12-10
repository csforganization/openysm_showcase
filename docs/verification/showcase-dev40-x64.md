# Showcase 客户端 dev.39 / 专服 dev.40 候选验收

## 输出与安装边界

- Minecraft 26.2、Fabric、Java 25。`assembleShowcaseDistributions` 输出通用客户端 dev.39，以及 Windows x64、Linux x64（glibc）、macOS x64 三个专服 dev.40。专服任选本机匹配的一份，不能并装两个专服包。客户端保留此前的原生库平台。
- 四包里的共享核心 dev.5 字节完全相同。它只带 zstd 的 Java 绑定，外层每个专服包只带该目标的 zstd 库；客户端外包带各平台 codec 与渲染库。内嵌核心 JAR SHA-256 为 `d69e6ca8477c462da0f37bc684e9d423d7c6be30f38cddc21ba60c97f7de0252`。
- 联机继续使用 `appearance_v16` 与 LOOK v5。实际 TCP 上，客户端 dev.38 能与新 Linux 专服协商；新客户端也能与旧服务端 dev.39 协商。两端需在一个 Fabric 进程共装时，安装同代的客户端 dev.39 与本机专服 dev.40，不混用旧嵌入核心。
- 此记录只覆盖候选产物，未签发、未部署。Linux x64 已实机；Windows/macOS x64 已验证归档、PE/Mach-O 和共享核心，宿主 JNI 验收由[三平台 CI](<../../.github/workflows/verify.yml>)运行，本次尚未执行这两台宿主。

## 隔离实测

- [Gradle 构建和压力测试](<../../.upstream-probe/showcase-post39/rc-build.log>)、[四包校验](<../../.upstream-probe/showcase-post39/final-matrix.log>)、[Linux JAR 独立 zstd 往返](<../../.upstream-probe/showcase-post39/final-codec.log>)。本机禁用系统库路径后仍从对应外包加载 JNI。
- [真实设置回放](<../../.upstream-probe/showcase-post39/settings-final2.log#L5-L10>)：320×200 下操作 **Y → 设置 → 性能**，默认内存预算 30 MB、缓存过期 14 天；非法输入不能保存；应用 64 MB 与 0（不按时间过期），更改后保存 64 MB 与 7 天，新 JVM 重进面板读回。
- [旧包复现](<../../.upstream-probe/showcase-post39/restore-state-baseline.log#L11-L14>)中本机源已绑定但提示一直没结束。[新包](<../../.upstream-probe/showcase-post39/experience-final2.log#L11-L15>)仅在精确绑定成功后结束恢复。同址重进未额外打包或上传，保持了旧正文的复用。无法匹配或打开原本机源时仍可回退到已批准的正文。
- [OP 同一 TCP 实测](<../../.upstream-probe/showcase-post39/experience-final2.log#L11-L15>)：过小的内存预算明确提示且不触发拉取；OP 自检已绑定本机模型约 0.15 秒、零下载；另一个 OP 跨维冷拉取 5,310,755 字节约 9.34 秒，包含网络等待、校验和装配，不能作为其他模型或网络的承诺。换人/关闭/撤 OP 的既有权限绑定不变，服务端带宽和并发限制未放宽。
- [最低 Fabric 版本 LAN 共装](<../../.upstream-probe/showcase-post39/exact-lan.log>)、[CFS 登录](<../../.upstream-probe/showcase-post39/final-cfs.log>)及[女仆物品同步](<../../.upstream-probe/showcase-post39/exact-cfs-maid.log>)均在独立实例完成，不修改原 CFS 实例。
