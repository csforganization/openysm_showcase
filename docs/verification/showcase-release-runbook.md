# OpenYSM Showcase 双包发布与回退

## 产物与签名

1. 在验证通过的源码提交上用 JDK 25 构建一个通用客户端及 Windows x64、Linux x64（glibc）、macOS x64 的三份专服包。记录 Git commit、Minecraft / Fabric / JDK、客户端外包版本、服务端外包版本、core 版本和实际 SHA-256。[核心内容锁](<../../gradle/showcase-core-lock.json>) 中的旧条目不可改写；要引入新核心，先用新版本与 `-PshowcaseAllowNewCore=true` 生成开发候选，审查输出的成员摘要后追加新条目并重跑常规构建。正式构建与 CI 不开此选项。不要把 [构建说明](<../../README.md>) 所述开发单体放进发布目录。
2. 验各目标上的 JNI 加载、公开传输和同版登录后，复制通过的整套四份 JAR 到 `dist/releases/<版本>/` 的新发布目录，不在 `build/` 中保留唯一的正式签名副本。生成 `SHA256SUMS`，仅含这四份 JAR 的精确文件名；`sha256sum --check --strict SHA256SUMS` 必须成功。不要导入旧 JAR、模型、实例配置、存档或私钥，也不要原地覆盖已经签发的版本。
3. 让项目认可的发布者签名清单。签发主体验证以事先可信渠道提供的公钥指纹为准，不以打包文件夹内附带的陌生公钥或 Git 作者名作为信任来源。推荐 GPG 分离签名，签名不改动验收过的 JAR：

   ```sh
   gpg --batch --local-user "$APPROVED_RELEASE_KEY_FINGERPRINT" \
     --armor --detach-sign --output SHA256SUMS.asc SHA256SUMS
   sha256sum --check --strict SHA256SUMS
   ```

4. 在独立验证环境，从项目可信渠道取得发布公钥与完整指纹，再同时验证签名、四包哈希、外包身份、专服目标和 JNI 架构，以及字节相同的内嵌核心。验签器也能读历史双包清单。不要从下载包自己声称的指纹建立信任。[验证工具](<../../scripts/verify-showcase-release.py>)需要 Python 3.11+、`gpg` 和 `gpgv`，不修改默认密钥环：

   ```sh
   python3 scripts/verify-showcase-release.py \
     --manifest /path/to/release/SHA256SUMS \
     --signature /path/to/release/SHA256SUMS.asc \
     --public-key /path/to/trusted-release-signing-public.asc \
     --fingerprint "$APPROVED_RELEASE_KEY_FINGERPRINT"
   ```

   把签发者、完整指纹、源码提交、实测矩阵与新服地址一同记录。**没有获认可的签名身份时，产物只能称为未签名候选。**

## 现役测试服切换

1. 在隔离网络中用本次发布的服务端包新开一个独立专服，固定 TCP 25565，在此实例验证同版客户端完成 PLAY。有旧账号时按新服实际登录模式核对 `limao996` 的准确 UUID 与 4 级 OP，不能凭显示名或开发夹具的离线 UUID 套用到正版服。与旧服并行只允许隔离端口空间；不能切断任何玩家。
2. 线上旧进程、路径、端口和现用 JAR 均按实际状态确认。若在线有人，等待自然退出或已明确约定的维护窗口。不得为赶进度 kick 玩家。正常保存并退出旧服；确认原端口释放并备份原世界、配置、自定义模型及账号权限数据到 `run/lan-save-backups/`，逐项比对归档并验证校验值。保留旧目录。隔离新实例不能指向用户的旧模型路径，不能自动把旧模型或世界外观状态变成新公开目录。
3. 启动已验证的新专服，检查唯一进程监听交付地址的 TCP 25565，以同版客户端验证实机登录，并重新核对账号与 OP4。若新服启动、监听、同版入服或权限任何一项失败，保存证据并停新服，原实例仍保留可恢复；绝不把新旧世界目录互相覆盖。只有新服成功运行后才能讨论退役旧实例；包含有价值数据的目录和备份保留，不能当作可重建物清理。
4. 把最终验收过的源码合并 `main` 并复核工作树。在逐一确认提交已合并且未被工作树占用后，才清理确认退役的本地分支；不动远端和未知用途的分支。
