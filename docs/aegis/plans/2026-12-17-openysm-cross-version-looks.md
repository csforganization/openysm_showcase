# 跨版本公开外观兼容

## Goal

从新正式版本开始，新客户端和新服务端保留从 v17 起所有受支持版本的双向兼容：

- 新客户端可连接兼容范围内的旧服务端，复用旧 LOOK 包，并在旧服务端上只发布旧版可解析的包。
- 范围内各旧版客户端可连接新服务端；新服务端按旧协议发送兼容外观，无法兼容的新 LOOK 不发送/不下载，回退原版外观。
- 兼容范围从客户端 1.2.2 / 服务端 1.2.1 / `appearance_v17` 起累计保留；当前开发线使用 `appearance_v20`，并保留 `appearance_v19`、`appearance_v17`。每个后续版本都必须与范围内所有旧客户端/服务端双向协商和验收，不随发版滚动淘汰；v17 之前的历史版本及未发布协议不在默认范围内。
- 保留用户指定的新版放宽项（包括贴图尺寸和默认上传限额）。当前 profile 的上传大小只按压缩帧及服主配置限制；解包计数仅为描述符完整性字段，不设聚合解包/对象估算门槛。服务端仍对实际收到的压缩帧、摘要、格式、权限和服务器配置独立验证，不信任客户端声明；不承担渲染或客户端内存策略。v17 单边 2048 及其冻结预算只反映旧端能力，current profile 的放宽不改变历史兼容判定。

## Architecture

### Wire protocol owner

继续由 `LookProtocol` 作为唯一协议模型和编解码所有者。保留 `appearance_v17`、`appearance_v19` 并增加当前 `appearance_v20` payload type/codec，复用相同的 record schema；两端注册自己支持的全部 channel，连接上选择最高共同版本。服务端按 peer 的已接收 channel 记录 dialect，不能把 v20/v19-only reply 发给更旧 peer；旧客户端只注册它支持的频道，因此新客户端必须能主动回退到 v19 或 v17。

### LOOK body compatibility owner

继续由 `LookPackage`/`LookPackagePayload` 负责正文读写。LOOK v5 保持不变，为各已发布读取能力保留独立 profile：

- 各历史 profile 分别复现对应正式版的片长、骨骼、纹理、数值、音轨和名称约束；
- current profile 使用当前已验证的全量规则；
- 服务端内容记录保存一次流式校验得到的可读 profile 集合，不能仅按协议 channel 猜测正文可兼容性；
- 新客户端连接旧服务端时预检 legacy profile，失败只影响公开上传，不影响本地模式；
- 新服务端给旧 peer 广播时只发送其 profile 可读的 body；不兼容时发送 vanilla/gone fallback，不启动下载。

### 密集动画补充验收

v20 继续使用 LOOK v5。新版不按压缩比、关键帧对象估价或解包字节上限拒绝模型；客户端本地打包预检完整格式，服务端对实际压缩正文执行一次独立流式结构/摘要验证并执行权限和配置限制。仅为 v17/v19 可读性分类保留其各自的旧预算，以避免误发不可解析内容。验证 ZstdNet/Java 下密集动画、实际压缩限额、超过 256 MiB 的可压缩正文、结构损坏拒绝及 v17/v19 兼容边界。

### Persistence and cache

服务端旧 `saved-looks/*.json` 与对应 `.look` 文件保持原路径和 SHA/尺寸语义；新服务端首次使用时重新验证并计算兼容性。客户端加密缓存身份沿用服务器作用域、LOOK 正文版本和摘要，不以协商频道代替正文版本。缓存不授予请求权限。

### User-facing compatibility state

复用 `ShowcaseClient` 的连接状态和现有外观模式、模型选择面板，不新增并行状态 owner。增加可本地化的非阻塞状态：

- connected to previous official server / feature downgrade;
- incompatible public looks skipped;
- current local model cannot publish to legacy server.

提示只在实际发生降级、跳过或拒绝时显示，避免每次 tick 重复通知。v17 客户端无法显示新 UI 提示，但仍执行安全回退。

## Requirement Ready Check

- Requirement source: current user request and prior accepted compatibility clarification.
- Scenarios: full client × server matrix starting at v17, old saved package reuse, incompatible new package skip, panel warning.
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
   - Add current/previous channel types, exact v17/v19/v20 codec pairing, highest-common negotiation, per-peer dialect, and safe disconnect/reset behavior.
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
   - Add smoke fixtures for protocol dialects, legacy profile and old saved-look migration; extend isolated multiplayer harness for all supported client/server pairs and a no-download incompatible-look assertion.
   - Build both sides independently and record client/server versions separately. Test only loopback/isolated instances; do not upload private user models or modify installed instances.

6. **Documentation and closeout**
   - Update README compatibility matrix and development-version notes. Record limits, fallback semantics, fixed floor, migration/backup instructions, and evidence.
   - Run `git diff --check`, focused Gradle smoke/pressure/native/fallback tasks, both-direction isolated tests, and verification-before-completion.

## Compatibility and Retirement

- v17 (client 1.2.2 / server 1.2.1) is the floor. Retain all supported intervening release profiles and channels, including v19 (client 1.2.3 / server 1.2.2). Every release must run the full bidirectional matrix, not just endpoint or adjacent pairs.
- Do not delete old saved bodies during migration; invalid bodies are quarantined/rejected by existing integrity handling.

## Verification boundary

Verify negotiation, package profile decisions, saved body validation, skip/no-download behavior and panel state. Report actual results separately. No claim of manual visual review of every model or compatibility with releases preceding the v17 baseline.
