# OpenYSM Showcase 双包发布与回退

本手册用于准备和验收发布，不代表已签发、已发布或已上线。当前版本及玩家换包规则见[版本与升级](<../../README.md#版本与升级>)。发布负责人确认客户端与服务端的正式版本及签发身份；不从候选编号推断稳定版本。

## 1. 定版、构建与验收

- [ ] 记录待发布源码提交、Minecraft / Fabric / JDK、客户端版本、服务端版本和内嵌核心版本。按[源码构建说明](<../../README.md#从源码构建>)用 JDK 25 构建；定版时分别设置 `-PshowcaseClientVersion=`、`-PshowcaseServerVersion=`，不要误用默认候选版本。组合验收用一份通用客户端和三份同版本的 x64 专服（`windows-x64`、`linux-x64`、`macos-x64`），不发 `build/libs/` 的开发单体。
- [ ] 每端独立选版本、提交和 GitHub Release，Tag 分别为 `showcase-client-<版本>` 和 `showcase-server-<版本>`（不含 `+mc26.2`）。即便版本相同也分开；只发有变化的一端，注明已验收的另一端版本及链接。首次拆分将原服务端 1.2.0 原件归到其原提交，不改历史合并 Tag。
- [ ] 发布客户端前，核对 GitHub Release 草稿开头是否单列「支持的服务端版本」，逐一写明已验收的 Showcase 服务端版本号并链接对应发布页，首行使用「支持的服务端版本」，链接指向已公开的对应服务端 Tag 发布页。服务端未更新也必须填写；缺失或与验收记录不符时不得发布。
- [ ] 核心内容有变才另定 `-PshowcaseCoreVersion=`：先用 `-PshowcaseAllowNewCore=true` 构建开发候选，审查成员摘要并追加[核心内容锁](<../../gradle/showcase-core-lock.json>)；既有条目不改写。重新验收共装。最终构建和 CI 不开启该例外，四包核心须字节相同。
- [ ] 固定最低正式版为双端 1.2.6。先同步并核对发行 Tag 和实际发布状态，按端从验签通过的回执核实 `dist/releases/showcase-<side>-<version>/SHA256SUMS`。未正式发布的包不占用历史基线。1.2.6 首发前只验当前两端，自每端首发起逐项登记，保留所有中间正式版。
- [ ] 在源码根目录执行 `python3 -B scripts/showcase-multiplayer/compat_matrix.py --client "$CLIENT" --server "$SERVER"`。查看每个组合的结果，必须包含当前两端自连、新客户端对所有已支持正式专服、所有已支持正式客户端对新专服。无共同频道的安全降级另测，不计作互通。新增协议或格式时同步扩充矩阵中对应的可读性与修复回归。共装 LAN 另测，同进程的内嵌核心必须一致。
- [ ] 在更新提示和服务端发布说明开头写清先后顺序。从低于正式版 1.2.6 的版本升级时，服主应先正常保存、停服、备份、按[服主清单](<showcase-1.2.6.md#从低于-126-的版本升级>)清理旧 Showcase 配置和数据，再换包。禁止把旧记录、身份、密钥或缓存重新导入。提醒服主在重新开放前核对上传开关和限额，新配置默认允许上传。自正式版 1.2.6 起的常规升级应保留数据。
- [ ] 在一次性实例演练服主清理，检查世界覆盖配置和开服模板，确认新身份与密钥生效、旧配置不再应用、备份和无关文件不变。按[重启与外观测试](<../../scripts/showcase-multiplayer/README.md#saved-looks-and-restarts>)核对首次启动、重新公开、旁观者、换肤、重连、重启和不同世界隔离。双客户端须核对乘客和旁观者看到的矿车外观与重置。单独确认下限以下的客户端和未装 Showcase 的客户端均能进入 Minecraft，且无 Showcase 业务同步。
- [ ] 核对压缩依赖：客户端和内嵌核心不含 `zstd-jni`，各专服只有一个不向 Fabric 注册的私有 JNI 包。在各自平台用 `python3 -B scripts/smoke-showcase-server-codec.py <专服包> --zstdnet <ZstdNet模组包>` 检查优先级、自带库和 Java 回退。实机再分别验证有、无 ZstdNet 时的模型传输。旧版使用对应 Tag 的校验脚本，避免按新版包结构误判。
- [ ] 对将要签发的字节记录 SHA-256 和测试矩阵：各目标分别记录构建、归档结构、JNI 加载、匹配客户端进入 PLAY 和实际公开传输；记录同 JVM LAN 共装（两包同核心）和洌泉代表性模组物品同步。当前[候选验收](<showcase-1.2.6.md>)只在 Linux x64 做洌泉实测；Windows/macOS x64 仅构建与归档结构检查。未覆盖项不得写作通过；正式声明前补测，或由发布负责人明确限制声明。重建、重包或更改受验字节后重新核对证据。

## 2. 归档、签名与独立验签

- [ ] 每个 Tag 新建 `dist/releases/<Tag>/`。客户端仅放通用客户端 JAR，服务端仅放三份 x64 专服 JAR。每端的 `SHA256SUMS` 只列本端的精确文件名，在各归档目录执行 `sha256sum --check --strict SHA256SUMS`。不覆盖旧发行物，不混入模型、实例、世界或私钥。
- [ ] 在独立验收目录组合两端四份 JAR 和清单，用 `python3 scripts/verify-showcase-release.py --manifest /path/to/matrix/SHA256SUMS --unsigned-candidates` 验证同核心、编解码库及类边界。组合清单不发布，不能代替各端验签。单端检查加 `--side client` 或 `--side server`；未指定时仍要求完整组合或历史双包。
- [ ] 从各端 Tag 对应的 Git 提交用 `git archive` 导出源码，不从工作区打包。独立记录 Tag、完整提交 ID、源码归档 SHA-256 和本端 `SHA256SUMS` 的 SHA-256；源码不写进 JAR 清单。正式签发时也签名这份来源回执。解包复建并记录工具链；如果复用了原生库输入，就不要写成「全部从源码复建」。验证最终打包压缩文件须先解包，再校验包成员和对应清单。
- [ ] 由项目认可的发布者在归档目录给清单做 GPG 分离签名，签名不改动已验收的 JAR。完整**主密钥**指纹从独立可信渠道获取，不信任包内陌生公钥或 Git 作者名。没有获认可的签名身份，产物只能称为未签名候选。

  ```sh
  gpg --batch --local-user "$APPROVED_RELEASE_KEY_FINGERPRINT" \
    --armor --detach-sign --output SHA256SUMS.asc SHA256SUMS
  sha256sum --check --strict SHA256SUMS
  ```

- [ ] 在独立环境从可信渠道获取公钥和完整主密钥指纹。从仓库根目录调用[验签工具](<../../scripts/verify-showcase-release.py>)（Python 3.11+、`gpg` 和 `gpgv`，不改默认密钥环）。每端确认签名、包哈希、外包身份、专服目标、内嵌原生库架构，并记录签发者、指纹、提交和实测矩阵。以下以客户端为例，专服改用 `--side server`。推送精确 Tag 后先创建草稿，回下载核对资产与签名，再公开并复查。不得覆盖、移动或复用既有 Tag。归档/验签通过不等同于对外发布或上线。

  ```sh
  python3 scripts/verify-showcase-release.py --side client \
    --manifest /path/to/release/SHA256SUMS \
    --signature /path/to/release/SHA256SUMS.asc \
    --public-key /path/to/trusted-release-signing-public.asc \
    --fingerprint "$APPROVED_RELEASE_KEY_FINGERPRINT"
  ```

- [ ] 每端正式发布完成后，将该端签名清单 `SHA256SUMS` 文件本身的 SHA-256 追加到 [compat_matrix.py 的 FORMAL](<../../scripts/showcase-multiplayer/compat_matrix.py>)，复测历史矩阵并保留回执。不要把 JAR 摘要当作清单摘要。首次发布某端时确认登记 1.2.6，后续各端独立追加。遇未登记的正式编号 Tag 先核实其发布状态，不能把候选当作正式版。

## 3. 洌泉隔离验收、切换与回退

1. **隔离验收：**用本次交付的服务端 JAR 新开独立 Fabric 专服。按项目约定从 `~/.local/share/SJMCL/.minecraft/versions/洌泉/mods/` 复制专服可用模组及服务端依赖，保留原客户端。不复制客户端 Showcase JAR，去掉字节相同的同 ID 副本，遇版本或哈希冲突先核实。在隔离端口空间用 TCP `25565` 验证匹配客户端进入 PLAY、Showcase 协商和代表性模组物品同步。核对 `online-mode=false`、`enforce-secure-profile=false`、`white-list=false`、`enforce-whitelist=false`，不设 IP 或设备白名单。按实际登录模式核对 `limao996` 的 UUID 和 OP4，不能套用开发夹具的离线 UUID。隔离实例不得直接指向用户的旧模型路径，不得自动公开旧模型或外观状态。
2. **停服及备份：**现场核对旧进程、实例路径、现用 JAR 和端口。等待玩家自然退出或已明确约定的维护窗口，不为赶进度踢人。正常保存并停止旧服，确认 `25565` 已释放；将世界、配置、自定义模型和账号权限数据备份到 `run/lan-save-backups/` 并逐项核验、校验归档，保留原实例供回退。跨越 1.2.6 下限时由服主先完成上文列明的清理，再安装新包。后续更新从隔离副本核对本服应保留的数据。
3. **切换与复核：**启动已验证的新服，确认只有新进程监听交付地址的 TCP `25565`。使用匹配的客户端实机登录，核对协商、代表性物品同步以及正确 UUID 和 OP4，再确认交付地址。分别通知客户端和服务端的旧版 → 新版、主要改动和玩家何时换包；记录已构建、已签发、已发布、已上线的各自状态。
4. **失败即回退：**启动、监听、同版登录、协商或权限不通过时保留证据、正常停新服，确认释放端口后用保留的旧实例及旧 JAR 恢复；通知玩家继续用原客户端，复核 `25565` 和入服。新旧世界目录不互相覆盖。只有新服通过并稳定运行后才考虑退役旧实例；有价值的用户数据与备份须保留。

源码合并或退役分支清理由发布负责人另行授权处理，不是本准备流程的动作。
