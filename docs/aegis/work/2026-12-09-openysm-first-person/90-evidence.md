# dev.31 first-person verification bundle

## Frozen artifact claim

Only the artifact `build/libs/openysm-showcase-fabric-1.2.0-dev.31+mc26.2.jar`, identical frozen copy under `.upstream-probe/fp-viewmodel/dev31/candidates/dev31-release-v2.jar`, SHA-256 `48a357fe754e26ad6251a910d6147f36d8072763f8e8b2fc47400e5f894d4991`, is represented by the test rows below. Each run log and `scenario.txt` frame summary records that same hash; [isolated receipt](../../../../dist/archives/legacy-single-jar/dev31-verification/isolated-e2e.json) stores the exact SHA, input asset hash and measured assertion counters. [Build log](../../../../dist/archives/legacy-single-jar/dev31-verification/build.log) is fresh and includes four GameTests, `verifyNativeJar`, `nativeSmokeTest` and `showcasePressureTest`.

## Acceptance evidence

| Case | Executed verification and evidence |
| --- | --- |
| Modern spear vs trident | Three Fabric clients, actual attack and charge, distinct `lance` / `trident` meshes and thrust effects; 0 vanilla FP overlays and 0 weapon surfaces in FX, logs and counters in [`release-v2-alias`](../../../../dist/archives/legacy-single-jar/dev31-verification/release-v2-alias.log). |
| Use-only bound mesh | Native test proving vanilla idle stack before use; 23 authored trident-mesh charge submissions; no weapon mesh in effect pass; [`release-v2-useonly`](../../../../dist/archives/legacy-single-jar/dev31-verification/release-v2-useonly.log). |
| Fox original asset | Same read-only asset SHA; `Mweapon` mesh under `magic` model atlas while trident held, ordinary sword attack glow FX, 26.2 new spear remains vanilla, map stays vanilla; [`release-v2-fox`](../../../../dist/archives/legacy-single-jar/dev31-verification/release-v2-fox.log). |
| Selection/containment | Synthetic head-swap and torso accessories absent from held/FX, retained in full third-person draw; unkeyed nested FX present in world FX pass and not the item pass; [`release-v2-containment`](../../../../dist/archives/legacy-single-jar/dev31-verification/release-v2-containment.log). |
| Heterogeneous hand rigs | Jasmine shield `plate2` is textured in offhand, and Soyo `Guitar2` renders as textured held mesh; [`release-v2-jasmine`](../../../../dist/archives/legacy-single-jar/dev31-verification/release-v2-jasmine.log), [`release-v2-soyo`](../../../../dist/archives/legacy-single-jar/dev31-verification/release-v2-soyo.log). |
| Explicit trident selectors | Furina runs exact-ID trident hold while legacy spear use actions remain routed to the declared action; modern lance still vanilla when unsupported; [`release-v2-furina`](../../../../dist/archives/legacy-single-jar/dev31-verification/release-v2-furina.log). |
| Public observers, native and Java | Three real TCP clients per run; world renders in both observers; native clients log packaged x64 SIMD renderer and Java clients log explicit JVM-option renderer. [`release-v2-native`](../../../../dist/archives/legacy-single-jar/dev31-verification/release-v2-native.log), [`release-v2-java-rechecked`](../../../../dist/archives/legacy-single-jar/dev31-verification/release-v2-java-rechecked.log). The rechecked Java run classifies in-progress authored swing tails from the active clip, not just the vanilla `swinging` boolean, so an ending-transition frame is not mislabeled idle.
| Compatibility | Real Tsumugi maid regression with two clients and client/server restarts; three-client reconnect/appearance experience at minimum Loader 0.19.3 and API 0.154.0+26.2. [`release-v2-maid`](../../../../dist/archives/legacy-single-jar/dev31-verification/release-v2-maid.log), [`release-v2-experience`](../../../../dist/archives/legacy-single-jar/dev31-verification/release-v2-experience.log). |

Frames are in [`screenshots/`](../../../../dist/archives/legacy-single-jar/dev31-verification/screenshots). Asset inspection is bounded and sanitized; no proprietary asset bytes are included.

## LAN delivery and residual limits

- The isolated receipt and the installed JAR have the same SHA-256. A same-JAR Fabric client logged in as `limao996` at `192.168.3.4:25565`; the new world's scope differs from dev.30. The client confirmed protocol 15 and the offline UUID/OP policy. See the [LAN receipt](../../../../dist/archives/legacy-single-jar/dev31-verification/lan-25565.json) and [server log](../../../../dist/archives/legacy-single-jar/dev31-verification/lan-server.log).
- dev.30 first had a host-reboot recovery snapshot. Its service was then brought up again using its original launcher, flushed and stopped normally. The resulting `run/lan-save-backups/dev30-to-dev31-gg_f1ihl/source.tar` passed a complete stored-state inventory comparison (1,560 entries) and SHA-256 `51e9501a3db7a34bbb6032797e9bb05c13aebbfd3a48692edfa5fff360cf830f`. The separate recovery snapshot is not used as the normal-shutdown receipt.
- Legacy YSM does not universally tag meshes as body, held prop, or FX. Only positively hand-bound gear is replaced. Documented skeleton and head exclusions constrain inferred FX; the tested cases are not a claim about arbitrary authored scripts or untagged gear.
- Source review was read-only and advisory. Factory tests do not independently prove Vulkan or all native architectures; the exercised client was Linux x64, with both packaged native and Java rendering.
