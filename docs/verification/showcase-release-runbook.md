# OpenYSM Showcase 双包发布与回退

本手册用于准备和验收发布，不代表已签发、已发布或已上线。当前候选、上次实测的 CFS 现用版本和玩家换包规则见[安装与版本状态](<../../README.md#当前-cfs-与待验收发布候选>)。发布负责人确认客户端与服务端的正式版本及签发身份；不从候选编号推断稳定版本。

## 1. 定版、构建与验收

- [ ] 记录待发布源码提交、Minecraft / Fabric / JDK、客户端版本、服务端版本和内嵌核心版本。按[源码构建说明](<../../README.md#从源码构建>)用 JDK 25 构建；定版时分别设置 `-PshowcaseClientVersion=`、`-PshowcaseServerVersion=`，不要误用默认候选版本。发一份通用客户端和三份同版本的 x64 专服（`windows-x64`、`linux-x64`、`macos-x64`），不发 `build/libs/` 的开发单体。
- [ ] 核心内容有变才另定 `-PshowcaseCoreVersion=`：先用 `-PshowcaseAllowNewCore=true` 构建开发候选，审查成员摘要并追加[核心内容锁](<../../gradle/showcase-core-lock.json>)；既有条目不改写。重新验收共装。最终构建和 CI 不开启该例外，四包核心须字节相同。
- [ ] 对将要签发的字节记录 SHA-256 和测试矩阵：各目标分别记录构建、归档结构、JNI 加载、匹配客户端进入 PLAY 和实际公开传输；记录同 JVM LAN 共装（两包同核心）和 CFS 代表性模组物品同步。当前[候选验收](<showcase-compile-time-modules.md>)只在 Linux x64 做最终 CFS 实测；Windows/macOS x64 仅构建与归档结构检查。未覆盖项不得写作通过；正式声明前补测，或由发布负责人明确限制声明。重建、重包或更改受验字节后重新核对证据。

## 2. 归档、签名与独立验签

- [ ] 把确认用于签发的四份 JAR 复制到 `dist/releases/<版本>/` 的新目录，不覆盖既有发行物，不将 `build/` 作为唯一副本。不归档旧 JAR、模型、实例配置、世界或私钥。生成 `SHA256SUMS`，只列这四份 JAR 的精确文件名；在归档目录执行 `sha256sum --check --strict SHA256SUMS`。签名前可用 `python3 scripts/verify-showcase-release.py --manifest /path/to/release/SHA256SUMS --unsigned-candidates` 检查新四包结构；这一步不认证发布者。
- [ ] 从明确的 Git 提交用 `git archive` 导出源码，不从工作区打包。独立记录完整提交 ID、源码归档 SHA-256 和四包 `SHA256SUMS` 的 SHA-256；源码不写进四包清单。正式签发时也签名这份来源回执。解包复建并记录工具链；如果复用了原生库输入，就不要写成「全部从源码复建」。验证最终打包压缩文件须先解包，再校验包成员和对应清单。
- [ ] 由项目认可的发布者在归档目录给清单做 GPG 分离签名，签名不改动已验收的 JAR。完整**主密钥**指纹从独立可信渠道获取，不信任包内陌生公钥或 Git 作者名。没有获认可的签名身份，产物只能称为未签名候选。

  ```sh
  gpg --batch --local-user "$APPROVED_RELEASE_KEY_FINGERPRINT" \
    --armor --detach-sign --output SHA256SUMS.asc SHA256SUMS
  sha256sum --check --strict SHA256SUMS
  ```

- [ ] 在独立环境从可信渠道获取公钥和完整主密钥指纹。从仓库根目录调用[验签工具](<../../scripts/verify-showcase-release.py>)（Python 3.11+、`gpg` 和 `gpgv`，不改默认密钥环）。它也能读历史双包清单；本次要求新四包矩阵。确认签名、四包哈希、外包身份、专服目标、内嵌原生库架构和同字节核心，并记录签发者、指纹、提交和实测矩阵。归档/验签通过不等同于对外发布或上线。

  ```sh
  python3 scripts/verify-showcase-release.py \
    --manifest /path/to/release/SHA256SUMS \
    --signature /path/to/release/SHA256SUMS.asc \
    --public-key /path/to/trusted-release-signing-public.asc \
    --fingerprint "$APPROVED_RELEASE_KEY_FINGERPRINT"
  ```

## 3. CFS 隔离验收、切换与回退

1. **隔离验收：**用本次交付的服务端 JAR 新开独立 Fabric 专服。按项目约定从 CFS 客户端实例复制专服可用模组及服务端依赖，不改原客户端；不复制客户端 Showcase JAR，去掉字节相同的同 ID 副本，遇版本或哈希冲突先核实。在隔离端口空间用 TCP `25565` 验证匹配客户端进入 PLAY、Showcase 协商和代表性模组物品同步。按实际登录模式核对 `limao996` 的 UUID 和 OP4，不能套用开发夹具的离线 UUID。隔离实例不得直接指向用户的旧模型路径，不得自动公开旧模型或外观状态。
2. **停服及备份：**现场核对旧进程、实例路径、现用 JAR 和端口。等待玩家自然退出或已明确约定的维护窗口，不为赶进度踢人。正常保存并停止旧服，确认 `25565` 已释放；将世界、配置、自定义模型和账号权限数据备份到 `run/lan-save-backups/` 并逐项核验、校验归档，保留原实例供回退。若从旧单体换包，不自动迁移其配置、偏好、缓存和世界外观记录；若从现用 CFS 双包升级，也先用隔离副本核对要保留的数据，不覆盖原世界或密钥。
3. **切换与复核：**启动已验证的新服，确认只有新进程监听交付地址的 TCP `25565`。使用匹配的客户端实机登录，核对协商、代表性物品同步以及正确 UUID 和 OP4，再确认交付地址。分别通知客户端和服务端的旧版 → 新版、主要改动和玩家何时换包；记录已构建、已签发、已发布、已上线的各自状态。
4. **失败即回退：**启动、监听、同版登录、协商或权限不通过时保留证据、正常停新服，确认释放端口后用保留的旧实例及旧 JAR 恢复；通知玩家继续用原客户端，复核 `25565` 和入服。新旧世界目录不互相覆盖。只有新服通过并稳定运行后才考虑退役旧实例；有价值的用户数据与备份须保留。

源码合并或退役分支清理由发布负责人另行授权处理，不是本准备流程的动作。
