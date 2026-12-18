# 跨版本公开外观兼容

## Goal

从新正式版本开始，新客户端和新服务端兼容上一个正式版本：

- 新客户端可连接上一正式版服务端，复用旧 LOOK 包，并在旧服务端上只发布旧版可解析的包。
- 上一正式版客户端可连接新服务端；新服务端按旧协议发送兼容外观，无法兼容的新 LOOK 不发送/不下载，回退原版外观。
- 兼容下限固定为客户端 1.2.2、服务端 1.2.1、appearance_v17；当前开发线 client 1.2.3-dev.2、server 1.2.2-dev.2、appearance_v19。只为本次起点及之后正式版本保留兼容，不随发版滚动淘汰，不为更早的发布版及开发协议 v18 追加适配。
- 保留用户指定的新版放宽项（包括贴图尺寸和默认上传限额）。v17 单边 2048 只反映旧端能力，不改变 v19 的公开与本地能力。私有模型、权限、上传并发、服主显式配置、完整性校验和其他资源保护不变。

## Architecture

### Wire protocol owner

继续由 `LookProtocol` 作为唯一协议模型和编解码所有者。增加当前协议与上一正式协议的并列 payload type/codec，复用相同的 record schema；两端注册两个 channel，连接上选择最高共同版本。服务端按 peer 的已接收 channel 记录 dialect，不能把 v19-only reply 发给 v17 peer。旧版本只注册 v17，因此新客户端必须能主动回退 v17。

### LOOK body compatibility owner

继续由 `LookPackage`/`LookPackagePayload` 负责正文读写。LOOK v5 保持不变，但新增显式上一正式版 profile：

- legacy profile 复现上一正式版的片长、骨骼、纹理、数值、音轨和名称约束；
- current profile 使用当前已验证的全量规则；
- 服务端内容记录保存 `legacyCompatible`（或等价可重算状态），不能仅按协议 channel 猜测正文可兼容性；
- 新客户端连接旧服务端时预检 legacy profile，失败只影响公开上传，不影响本地模式；
- 新服务端给旧 peer 广播时只发送 legacy-compatible body；不兼容时发送 vanilla/gone fallback，不启动下载。

### 密集动画补充验收

两份新增样本在 192 MiB 对象估算处失败，临时计量分别为 912.074、208.592 MiB。沿用当前开发协议与 LOOK v5；仅为新版关键帧增加有界额度，不调整普通集合、脚本、贴图或 v17 预算。按最终压缩包而非服主上限核算，校验与观察端在分配前检查。减少未使用的前向量和重复装箱。验证真实样本离线往返、旧端拒绝、过度压缩与超额计数拒绝，联机只用合成数据。

### Persistence and cache

服务端旧 `saved-looks/*.json` 与对应 `.look` 文件保持原路径和 SHA/尺寸语义；新服务端首次使用时重新验证并计算兼容性。客户端加密缓存身份沿用服务器作用域、LOOK 正文版本和摘要，不以协商频道代替正文版本。缓存不授予请求权限。

### User-facing compatibility state

复用 `ShowcaseClient` 的连接状态和现有外观模式、模型选择面板，不新增并行状态 owner。增加可本地化的非阻塞状态：

- connected to previous official server / feature downgrade;
- incompatible public looks skipped;
- current local model cannot publish to legacy server.

提示只在实际发生降级、跳过或拒绝时显示，避免每次 tick 重复通知。上一正式版客户端无法显示新 UI 提示，但仍执行安全回退。

## Requirement Ready Check

- Requirement source: current user request and prior accepted compatibility clarification.
- Scenarios: current↔previous connection, old saved package reuse, incompatible new package skip, panel warning.
- Acceptance evidence: protocol negotiation tests, legacy/current package profile tests, persisted saved-look migration test, fallback/no-download test, client overlay/status test, isolated loopback pair tests.
- Open decision: fallback is vanilla/gone rather than retaining an incompatible cached appearance; this is the safest interpretation of “跳过” and must be preserved in tests.
- Decision: ready.

## Change Necessity

- User-visible need: retain compatibility from the v17 release baseline onward.
- No-change option: none; current versioned channel IDs reject the opposite side before negotiation, and current LOOK limits cannot express the old parser boundary.
- Minimum code boundary: versioned channel registration/selection, legacy body profile and compatibility metadata, per-peer filtering, existing status overlay, and focused tests/docs.
- Decision: code-change.

## TDD Route

`TDD Route: off`, decision `skipped`, authority: project setting and existing task record. Add focused regression fixtures and end-to-end checks before/alongside implementation; strict RED/GREEN is not required.

## Ripple Signal Triage

- Contract: `LookProtocol` payload types and peer dialect selection.
- Producer/consumer: client and server channel registration, appearance broadcast, upload/pull paths.
- Persistence: saved body compatibility metadata must survive restart or be safely recomputable.
- Cache: client encrypted identity is scoped to the server, LOOK format version and digest.
- Fallback: old peer must not receive new-only LOOKs; fallback owner remains `ShowcaseClient` appearance acceptance.
- UI: compatibility status must use existing overlay/status owner.

## Tasks

1. **Freeze protocol dialects**
   - Files: `shared/.../LookProtocol.java`, client/server registration and connection state.
   - Add current/previous channel types, exact v17/v19 codec pairing, highest-common negotiation, per-peer dialect, and safe disconnect/reset behavior.
   - Verify current-current, current-previous, previous-current, and no-common-channel behavior.

2. **Implement legacy LOOK profile**
   - Files: `shared/.../LookPackage.java`, `LookPackagePayload.java`, content/descriptor records.
   - Reproduce previous official limits and parser-sensitive semantics without weakening current profile. Make compatibility result explicit and deterministic.
   - Verify current body accepted by current profile but rejected by legacy profile, old body accepted by both, malformed body rejected by both.

3. **Gate upload, broadcast, pull and persistence**
   - Files: `server/.../ShowcaseTransfers.java`, `ShowcaseFiles.java`, `ShowcaseSavedLooks.java`, appearance broadcast owner; client transfer/publish owner.
   - Old peer receives only legacy-compatible custom looks; incompatible looks fall back without a pull. New client publishing to old server uses legacy profile and reports a local rejection without uploading.
   - Verify existing saved old body is reusable; missing/corrupt body is rejected; permissions and private model isolation remain unchanged.

4. **Add compatibility panel state**
   - Files: `client/.../ShowcaseClient.java`, `ShowcaseModeScreen.java`, existing model picker status, relevant lang JSON.
   - Expose one status owner and localized, non-spamming messages for downgrade, skipped look, and legacy publish rejection. Preserve existing sync/loading states and accessibility/readability.
   - Verify status transitions on connect, fallback, successful retry, disconnect, and reconnection.

5. **Cross-version regression**
   - Add smoke fixtures for protocol dialects, legacy profile and old saved-look migration; extend isolated multiplayer harness for current/previous pairs and a no-download incompatible-look assertion.
   - Build both sides independently and record client/server versions separately. Test only loopback/isolated instances; do not upload private user models or modify installed instances.

6. **Documentation and closeout**
   - Update README compatibility matrix and development-version notes. Record limits, fallback semantics, fixed floor, migration/backup instructions, and evidence.
   - Run `git diff --check`, focused Gradle smoke/pressure/native/fallback tasks, both-direction isolated tests, and verification-before-completion.

## Compatibility and Retirement

- This implementation fixes the legacy dialect/profile at v17 (client 1.2.2 / server 1.2.1), the previous official pair at the time this compatibility work begins. It does not promise arbitrary older releases.
- If future work expands compatibility to a newer previous release, retain this v17 floor if that is still a published supported baseline; do not silently rotate away an already announced range. Removal needs an explicit support-policy decision.
- Do not delete old saved bodies during migration; invalid bodies are quarantined/rejected by existing integrity handling.

## Verification boundary

Verify negotiation, package profile decisions, saved body validation, skip/no-download behavior and panel state. Report actual results separately. No claim of manual visual review of every model or compatibility with releases preceding the v17 baseline.
