# OpenYSM dev.31 第一人称渲染修复 — intent

## Outcome

From baseline `e9781d4`, replace the rejected dev.30 whole-body first-person pass with the Minecraft 26.2 authored item/arm seam: retain vanilla outer hand motion, draw only positively selector- and hand-bound player-model item geometry at `ItemInHandRenderer`, and separately render author-revealed FX without projecting the full player body. Correct the evidenced collision where modern vanilla `SPEAR` items could inherit legacy trident `:spear`; keep legacy trident routing. Deliver matching dev.31 JAR, source archive/checksums, verified evidence, and a distinct same-JAR TCP 25565 LAN server after same-version login.

## Scope / non-goals

- Preserve source assets and protocol `appearance_v15` / LOOK v5.
- Preserve vanilla maps and unbound items, authored first-person arms/Background, normal world players/observers, projectile appearance and unrelated maid behavior.
- No model-name exceptions or projectile texture substitution on the held-item path.
- YSM has no universal item/body/FX role tag; unbound or ambiguous legacy poses remain vanilla rather than guessing.
- No deployment until an exact-JAR isolated receipt passes and the stopped old instance is backed up and verified.

## Authority and baseline read set

- User's dev.31 first-person and asset-specific request plus `AGENTS.md` govern acceptance and deployment.
- [`docs/verification/first-person-model-rendering.md`](../../../verification/first-person-model-rendering.md) records rendered behavior and compatibility limits.
- [`docs/aegis/plans/2026-12-07-openysm-showcase-model-compatibility.md`](../../plans/2026-12-07-openysm-showcase-model-compatibility.md) owns the broad model-publication compatibility intent; it is not permission to draw the full first-person body.
- [`docs/aegis/baseline/2026-12-06-openysm-showcase.md`](../../baseline/2026-12-06-openysm-showcase.md) records the current renderer, JNI and protocol boundaries. `docs/aegis/BASELINE-GOVERNANCE.md` is the local alignment policy, not implementation authority.
- Baseline branch `showcase-first-person-viewmodel`, HEAD `e9781d4`; keep pre-existing unrelated untracked documentation and historical checksum deletions out of the task commit.

## Architecture / compatibility boundary

Minecraft `ItemInHandRenderer` retains equip/swing/use transforms. OpenYSM evaluates the player pose once and projects a selector-verified single-hand mesh into that item seam; controller ownership decides paused hold restoration and disjoint FX. Main and remote player passes, `fp.arm`/`Background`, maps, and projectile atlas selection retain separate existing owners. No network layout, mod id, artifact version line, or source model changes.

## Verification / execution locks

Complete exact-JAR isolated native and Java, public viewer, modern spear/trident alias, item-only/use-only, real Fox plus heterogeneous inventory, two-hand/dedicated-arm, maid/experience and canonical-controller review. Then run the LAN script's strict check using the exact final JAR/receipt. If reboot stopped dev.30, preserve a file-verified recovery snapshot and re-establish its expected live unit to save and stop it normally before script-managed dev.31 cutover. Keep the old instance and archive if final login or cleanup is not independently verified.
