# OpenYSM Showcase Fabric 26.2 multiplayer fixture

Run from the repository root on Linux with JDK 25, Python 3.11+, `unshare`, `ip`, Xvfb and Mesa software OpenGL. The host must permit unprivileged user and network namespaces. Use the packaged standalone JAR and an already populated Loom/Gradle cache for Minecraft 26.2, Fabric Loader 0.19.5, Fabric API 0.161.1+26.2, and Fabric GameTest API 4.0.23+4a7fa0819e. The default JAR is `build/libs/openysm-showcase-fabric-1.2.0-dev.33+mc26.2.jar`. `--minimum-fabric` selects Loader 0.19.3, API 0.154.0+26.2, and GameTest 4.0.21+4a7fa0819e from the populated cache.

Build the client and three dedicated server distributions with `./gradlew assembleShowcaseDistributions`. For a split run, pass the client JAR as `--mod` and the server JAR as `--server-mod`. The runner extracts the embedded core only into its private compile directory and installs only the declared distribution on each game instance.

```sh
# Set both to the exact candidate JARs you intend to verify (example: Linux x64).
CLIENT=build/showcase-distributions/openysm-showcase-client-fabric-1.2.6+mc26.2.jar
SERVER=build/showcase-distributions/openysm-showcase-server-fabric-1.2.6+mc26.2-linux-x64.jar
# Launch an ordinary dedicated server at TCP 25565 inside its own network namespace, not on the LAN.
# Offline test profile, no server fixture, verifies same-build PLAY, Policy, OP4, save and stop.
python3 -B scripts/showcase-multiplayer/run.py --mod "$CLIENT" --server-mod "$SERVER" --release-smoke
python3 -B scripts/showcase-multiplayer/run.py --mod "$CLIENT" --server-mod "$SERVER" --minimum-fabric --lan-split
python3 -B scripts/showcase-multiplayer/run.py --mod "$CLIENT" --server-mod "$SERVER" --minimum-fabric --experience --bundled-models
python3 -B scripts/showcase-multiplayer/run.py --mod "$CLIENT" --single-client --minimum-fabric --appearance-handshake older-server \
  --server-mod "${OLD_SERVER_JAR:?Set OLD_SERVER_JAR to a historical server with an older appearance protocol}"
```

### Saved looks and restarts

Before upgrading a server from below 1.2.6, the operator saves, stops, backs up and [removes the old Showcase files](../../docs/verification/showcase-1.2.6.md#从低于-126-的版本升级) **before replacing the JAR**. The mod keeps its paths and performs no automatic reset. Keep the Minecraft world, player data and unrelated files. The following persistence checks only cover current data.

For routine updates from 1.2.6 onward, use the standalone Python 3.10+ helper on two stopped instances before first boot. Both paths are instance roots. It compares the Showcase files byte by byte, including any world override in `serverconfig/` and template in `defaultconfigs/`. It skips rebuildable top-level caches and prints only file counts or the first failing category. It also checks dedicated server properties, the optional profile cache and the chosen world's level.dat. It does not validate source data, unrelated mods or the rest of the Minecraft world. Keep the complete backup.

```sh
python3 -B scripts/showcase-multiplayer/compare_backup.py "$SERVER_BACKUP" "$SERVER_COPY" --world "Survival 2026"
python3 -B scripts/showcase-multiplayer/compare_backup.py "$CLIENT_BACKUP" "$CLIENT_COPY" --client
```

Use one matching pair of current distributions. The runner starts with an empty public directory, publishes a synthetic model, sets an explicit Vanilla preference for the observer and persists a variable.

```sh
python3 -B scripts/showcase-multiplayer/run.py --mod "$CLIENT" --server-mod "$SERVER" --native \
  --restart-looks --check-recovery --two-clients
```

The owner must restore without repacking or uploading, switch textures, reconnect, visit a different world at the same address without publishing, and recover the original choice after a restart. The two-client run also checks a minecart. The rider and observer must see the same vehicle acquire a forced directory model and then revert to the default when the operator clears the selection. A Fabric API player with no Showcase must enter PLAY without receiving or sending Showcase traffic. With `--check-recovery`, also exercise missing server identity, damaged LOOK, blocked client storage and a missing local model. Use `--single-client` to exercise the offline OP preview.

Use `--single-client` for low-load checks. It caps the test client at 10 FPS and uses one software-rendering worker. Supported scenarios include release, saved looks, first-person, LAN host, handshake, maid-item, and crowd checks. The runner rejects multi-client scenarios before launch and guards against starting the next game until the previous process exits. A single-client run also blocks other invocations of this runner from the same checkout until cleanup finishes. Run one command at a time. Setting `OPENYSM_TEST_SERIAL=1` enforces the same mode and limits the compatibility matrix to its default of one pair at a time.

Use `--two-clients` for a publisher and a live observer. Both clients have the same 10 FPS and single software worker limits. Scenarios that require three or more clients fail before launch. The runner also counts active clients before each launch. For the restart check, this verifies a returning viewer and then a fresh viewer. Choose `--single-client` to test the administrator's inspection of an offline publication instead. Handshake checks need no models and keep the delayed viewer under either limit.

Both limits take an exclusive lock on this checkout until cleanup finishes. They do not control other launchers or projects. On a resource-constrained computer, run one command at a time and avoid simultaneous graphical tests.

### Remote players standing still

```sh
python3 -B scripts/showcase-multiplayer/run.py --mod "$CLIENT" --server-mod "$SERVER" \
  --release-smoke --remote-pose --native --single-client --evidence-dir "$EVIDENCE"
```

The observer replays a remote spawn before any movement packet, then exercises the built-in model with the normal animation worker. The report checks the main clip, controller, MoLang queries, the right leg and the original Minecraft ground flag. It includes a lower slab, lost and restored support, model rebinding, a pending jump, low flight, water and a lingering sprint flag. Omit `--native` to test the Java path.

Use `--two-clients` in place of `--single-client` to also watch a separate player show the public default model. The observer moves out of tracking range and returns. On return, the observer fixture temporarily withholds only the test player’s ground flag from movement packets, then applies it. The three reports check actual world body submissions before, during and after this delay. The single-client replay always runs as well. Choose a fresh evidence directory for each run.

### Checks without game clients

The optional Linux `directory_cost.py` comparison compiles a test-only Fabric mod and boots the 1.2.5 and candidate servers in separate loopback namespaces. Both use Serial GC, a 1,536 MiB Java heap limit, one added model and 48 pack descriptions. The probe warms up once, then runs three pairs with and without 512 × 512 PNG icons, reversing the middle pair. Each sample requests a collection after the reload has settled for 20 ticks. `heap_B` is JVM-wide live heap, `dispatch_ns` is the wall time spent in the reload call on the server thread, and `observed_ns` includes waiting until a tick observes completion. Compare paired heap differences. CPU quotas, GC and world activity affect the values. `caller_cpu_ns` measures server-thread CPU time inside the call. `process_cpu_ns` includes the scan, other ticks, JIT and GC before observing completion. `rss_B` samples the isolated JVM's Linux `smaps_rollup` after the forced collection. RSS and live heap measure different things. No sample establishes typical TPS or total process savings.

The current packages generate a synthetic world with 1,020 players, three maids and one Carpet bot. Verify a shared body, a pending revival, motion drafts, the 1,024-record limit, two opens, and four client choices isolated by address, world, account and player UUID. The optional `--check-channels` reads packet declarations from the archived 1.2.0–1.2.5 distributions in separate JVMs without opening any worlds with them.

```sh
python3 -B scripts/showcase-multiplayer/saved_worlds.py --client "$CLIENT" --server "$SERVER"
python3 -B scripts/showcase-multiplayer/saved_worlds.py --client "$CLIENT" --server "$SERVER" --dedicated --check-channels
python3 -B scripts/showcase-multiplayer/saved_worlds.py --client "$CLIENT" --server "$SERVER" --rehearse-reset
```

The optional `--rehearse-reset` creates a separate temporary server with the verified 1.2.5 Linux JAR under `dist/releases/`. It saves a Minecraft score, stops, stages example records, verifies a full backup and moves the five Showcase locations outside the instance **before** replacing the old JAR. Two subsequent boots must preserve the score, unrelated files, backups and the new identity. No old Showcase records enter the new server. This test takes no live instance path and cannot be used to clean an existing installation.

The dedicated run performs a full restart on a copy, checks the offline profile, keys, settings and both folder and ZIP models, then tests a truncated server index, an unreadable model directory and a missing scope. It restores the original files and verifies recovery. On the disposable original, it simulates the operator moving the Showcase files aside, including world and template overrides. It checks a fresh scope, new keys, empty publications, 12 default settings, an unchanged backup and six protected files covering player data, unrelated mod settings and a local model. It accepts no server instance path. Run one command at a time with the populated JDK 25 build cache.

To test Liequan with no graphical client, the following script starts a dedicated server with a non-OP Carpet owner. It creates only temporary instances in separate loopback network namespaces. Omit the case argument to run all three scenarios in order. The crash case deliberately halts its own isolated JVM with exit code 73 after a world save. The next JVM must recover the pending appearance for the saved entity. This test exercises world storage and gameplay events. Use the separate client fixture for rendering, inventory synchronization and connection handling.

```sh
python3 -B scripts/showcase-multiplayer/maid_server.py --server "$SERVER" --carpet "$CARPET" \
  --maid "$MAID" --config-api "$CONFIG_API" --case resurrection --case crash --case storage
```

To test a Liequan update, add `--previous-maid "$OLD_MAID"`. The crash and storage cases first save entities with that build. After the dedicated process exits, its replacement loads the same world with `--maid`. The storage case restarts a second time with the new build. The single-boot resurrection case always uses `--maid`. Both files must have the Fabric ID `touhoulittlemaid-liequan`.

To check an existing 1.2.6 or later split world offline, use `./gradlew --offline showcaseSavedDataTest -PsavedWorld="/path/to/world"` on a stopped backup. This command reads only the Showcase identity, JSON and LOOK files. It opens a temporary copy twice and cleans up on exit. It does not migrate data, exercise account mapping or start Minecraft.

### Carpet ordinary fake players (Linux x64)

Use split builds that support the optional Carpet target channel. Only the dedicated server gets copies of Carpet and, optionally, GCA. This scenario needs no maid mod. Set `CARPET` and `GCA` to the original mod JARs (tested: Carpet 26.2+v260616, GCA 2.12.10-mc26.2+build.105 for the 1.2.6 checks, previously 2.12.11+build.107).

```sh
python3 -B scripts/showcase-multiplayer/run.py --mod "$CLIENT" --server-mod "$SERVER" \
  --native --release-smoke --carpet-mod "$CARPET"
python3 -B scripts/showcase-multiplayer/run.py --mod "$CLIENT" --server-mod "$SERVER" \
  --native --release-smoke --carpet-mod "$CARPET" --gca-mod "$GCA"
```

The fixture spawns two adjacent bots, switches `commandPlayer` from `ops` to `false` during editing, and enables `openFakePlayerInventory` only for the GCA case. It checks command and Z targeting, the actual GCA container button when present, an off-camera custom LOOK and action, lock/texture, local selection on the neighbor, rejected edits, loss and recovery of tracking, and the records left on disk after shutdown. Outline checks use renderer submissions, not screenshot comparisons.

The initial bot must draw the server default, then a bundled model. Changing the OP bot default must update the untouched neighbor without overriding a selection, and stale settings must be rejected. Append `--carpet-model /absolute/path/model.ysm` to switch from an existing public LOOK to a supplied model and check actual world submissions. With `--carpet-audience` a separate client also has to draw that same LOOK. The supplied source stays in the temporary owner instance; do not distribute it or retain that instance.

Append `--carpet-audience` for a late non-OP observer, a real client replacing the published bot, a Carpet shadow of that account and a full dedicated restart. The observer must submit the same public model with locked `extra2` before and after a live texture change. The OP must be refused both commands for the human and shadow while retaining access to the neighboring bot. After restart the harness spawns the bot again; a fresh client with no model cache must draw the saved body and texture without resuming the action by default. Use `--carpet-audience persist` to enable `PersistAnimationState` solely in the temporary server and require the locked loop to resume as well.

To reproduce a disconnect during bot tracking, append `--carpet-audience --carpet-disconnect` to either Carpet command. Only this option installs a test mixin on the isolated dedicated server. It pauses the first iteration of `CarpetBots.reconcile` while the observer quits over TCP and waits up to eight seconds for Fabric's off-thread disconnect callback. Both connections must remain in the collection until that pass finishes. A later pass must see just the owner, who continues the permission and tracking tests. Run without `--carpet-disconnect` to check the uninstrumented server.

To limit the disconnect probe to one game client, append `--single-client` to the audience and disconnect options. The owner completes publication and stops the dedicated server. On the next boot a fresh viewer checks the saved bot, then disconnects during reconciliation. This mode checks a live iterator and verifies cleanup on the next tick that runs reconciliation. The overlapping observer, human and shadow checks require the multi-client variant.

### Cumulative release compatibility (Linux x64)

The fixed lower bound is formal **1.2.6** on each side. Before its first release the matrix contains the current pair only. For every formally published client and server from 1.2.6 onward, verify its signed receipt and pin the SHA-256 of the side's `SHA256SUMS` file in `FORMAL` in [compat_matrix.py](<compat_matrix.py>). Keep those JARs and their manifests under `dist/releases/showcase-<side>-<version>/`. Update local tags and compare them with actual releases first. Development, LAN and candidate artifacts are excluded.

```sh
python3 -B -m unittest discover -s scripts/showcase-multiplayer -p 'test_*.py'
python3 -B scripts/showcase-multiplayer/compat_matrix.py --client "$CLIENT" --server "$SERVER"
```

Each case uses private TCP loopback, a fresh world, four LOOK v5 previews, three dense uploads and OP4 save/stop. Check the current pair plus every archived client against the current server and every archived server against the current client. This checks interoperability between processes. A co-installed LAN pair also needs identical embedded cores.

The following checks are **separate fallback tests**. Both directions must keep Public disabled without sending an appearance Hello.

```sh
python3 -B scripts/showcase-multiplayer/run.py --single-client --appearance-handshake older-server --mod "$CLIENT" --server-mod "$OLD_SERVER_JAR"
python3 -B scripts/showcase-multiplayer/run.py --single-client --appearance-handshake newer-server --mod "$OLD_CLIENT_JAR" --server-mod "$SERVER"
```

### First-person items and effects

```sh
python3 -B scripts/showcase-multiplayer/run.py --mod "$CLIENT" --server-mod "$SERVER" --single-client --first-person --native
python3 -B scripts/showcase-multiplayer/run.py --mod "$CLIENT" --server-mod "$SERVER" --single-client --first-person --native --hmi-mod "$HMI"
python3 -B scripts/showcase-multiplayer/run.py --mod "$CLIENT" --server-mod "$SERVER" --single-client --first-person --native --hmi-mod "$HMI" --limit-catch-up
```

Each native run repeats all 29 stages after switching to the Java compatibility renderer in the same live client. Omit `--native` to exercise startup with no native library. A generated model in a private single-player world exercises specific and short IDs, tag and type priority, both hands, charged and cast states, maps, camera changes, toggles, attacks, aiming and guarding. The fixture counts actual item submissions, arm calls and effect meshes. It must observe the handover frames and rejects duplicated draws. HMI 6.0.1 submits both arms and may pass third-person item contexts to the first-person pass.

With very slow software rendering, a full swing or handover can happen between frames. The default probe keeps normal client timing and reports a missed transition as a failure. To examine each pose separately, append `--limit-catch-up --timeout 1800`. The test client then advances up to two game ticks per frame during these stages only. It reports the number of frames it slowed down. The real-time clock, integrated server and rendering paths keep their usual behavior. This is a functional check of drawn poses. Do not treat it as a measurement of frame rate or real-time animation duration.

### Liequan pack verification

Use the 洌泉 instance `mods` directory as read-only input. The historical flag name `--cfs-mods` is retained. Each run copies the selected JAR bytes to a fresh directory, filters client/server-only and client-GUI dependency chains, and writes a SHA-256 manifest. The original launcher instance and its personal configuration are not copied or modified. Pack tests keep the zstdnet JAR but disable its port takeover and its extra listeners in the staged dedicated config. Use a fresh evidence destination per run.

```sh
LIEQUAN_MODS="$HOME/.local/share/SJMCL/.minecraft/versions/洌泉/mods"
# Use an isolated copy with touhoulittlemaid-liequan and its dependencies enabled for maid tests.
MAID_PACK=/absolute/path/to/isolated-liequan/mods
# This instance currently declares Fabric Loader 0.20.1 and Fabric API 0.161.2+26.2.
python3 -B scripts/showcase-multiplayer/run.py --cfs-mods "$LIEQUAN_MODS" --mod "$CLIENT" --server-mod "$SERVER" --native --release-smoke
# Also toggle the real Tweakeroo free camera, look back at the Showcase body, then restore first person.
python3 -B scripts/showcase-multiplayer/run.py --cfs-mods "$LIEQUAN_MODS" --mod "$CLIENT" --server-mod "$SERVER" --native --release-smoke --free-camera-smoke
# With Liequan, Tweakeroo and Inventory Particles 5.1.0 enabled in the isolated pack, finish the item atlas before leaving.
python3 -B scripts/showcase-multiplayer/run.py --cfs-mods "$MAID_PACK" --mod "$CLIENT" --server-mod "$SERVER" --native --release-smoke --free-camera-smoke --item-atlas --single-client --timeout 975
python3 -B scripts/showcase-multiplayer/run.py --cfs-mods "$MAID_PACK" --mod "$CLIENT" --server-mod "$SERVER" --native --maid-item-smoke
python3 -B scripts/showcase-multiplayer/run.py --cfs-mods "$LIEQUAN_MODS" --mod "$CLIENT" --server-mod "$SERVER" --native --experience --bundled-models --model-motion
```

`--item-atlas` requires the modded phase to start, batch item images and report completion. The vanilla phase alone cannot pass. A canceled phase, a failed render task or a frame still in use fails the check even if the client keeps running. This opt-in test relies on the English log markers in Inventory Particles 5.1.0. Keep the full client log with `--keep-work` when diagnosing a failure. The dedicated server must still save, and the client must exit normally within 30 seconds of the quit request.

Add `--maid-resurrection` to `--maid-item-smoke` to check native death, the owner looting the film, and the registered altar recipe's output with both fresh and aged death timestamps. The normal stop path verifies five queued saves, an expired record and a cross-dimension revival. The fixture calls the registered recipe directly and does not replay block placement or player altar interactions. With `--maid-crash-recovery`, the isolated JVM halts after the first restored entity is flushed and the second appearance is committed. The restart must recover the first pending look and leave the second record untouched without recreating its missing entity.

Run `--maid-item-smoke --maid-storage-probe` separately for two clean restarts. A staged interrupted appearance write must recover after direct, minecart passenger and Nether storage. A photo and a maid box must not carry that recovery marker, even when they preserve the UUID. Pack login and free camera work without the maid mod. Only the Liequan Fabric ID enables maid integration.

The maid and bundled motion modes use a test-only action fixture in an ordinary dedicated server because XaeroLib needs the normal lifecycle. Production must not include fixture JARs. To create the exact per-side inputs without starting Minecraft, call [cfs_modpack.py](<cfs_modpack.py>) with `"$LIEQUAN_MODS" NEW_STAGING_DIRECTORY --mod "$CLIENT" --server-mod "$SERVER"`.

```sh
# Verify dedicated Fabric GameTest, three real TCP clients, and fixture controls.
python3 -B scripts/showcase-multiplayer/run.py --bind-smoke

# Suppress the initial four public appearance requests for one already connected client, then allow the retry.
python3 -B scripts/showcase-multiplayer/run.py --single-client --appearance-handshake late-policy

# Compare reload cost on two disposable dedicated servers, one at a time.
python3 -B scripts/showcase-multiplayer/directory_cost.py --before "$OLD_SERVER_JAR" --after "$SERVER"

# Withhold a directory acknowledgement, reload on the server, then release the old reply.
# Exercise a three-fragment listing, demand loading, a failed scan and removal in one session.
python3 -B scripts/showcase-multiplayer/run.py --single-client --native --appearance-handshake reload-directory \
  --mod "$CLIENT" --server-mod "$SERVER"

# Check that a different appearance generation keeps Public disabled and reports a missing channel.
python3 -B scripts/showcase-multiplayer/run.py --single-client --appearance-handshake older-server \
  --server-mod "${OLD_SERVER_JAR:?Set OLD_SERVER_JAR to a historical server with an older appearance protocol}"

# The next scenario requires three clients. Skip it on a machine limited to one or two.
# LIEQUAN is the maid JAR, separate from the LIEQUAN_MODS directory.
python3 -B scripts/showcase-multiplayer/run.py --mod "$CLIENT" --server-mod "$SERVER" --native \
  --maid-mod "$LIEQUAN" --maid-config-api "$FORGE_CONFIG_API"

# Replay the supplied source while standing, sitting, and returning from outside the camera.
python3 -B scripts/showcase-multiplayer/run.py --mod "$CLIENT" --server-mod "$SERVER" --native --two-clients \
  --maid-mod "$LIEQUAN" --maid-config-api "$FORGE_CONFIG_API" \
  --maid-model /absolute/path/model.ysm

# Verify the persisted OP default appearance mode, explicit player choices and no implicit upload.
python3 -B scripts/showcase-multiplayer/run.py --default-mode

# Exercise full publication, cache, authorization and tracking behavior.
python3 -B scripts/showcase-multiplayer/run.py

# Run ViewerA with historical showcase .2, separately compiled against that artifact.
python3 -B scripts/showcase-multiplayer/run.py \
  --old-peer /absolute/path/openysm-fabric-2.6.6.6+mc26.2.showcase.2.jar

# Require Fabric Loader to reject both JARs in one instance.
python3 -B scripts/showcase-multiplayer/run.py \
  --coinstall /absolute/path/openysm-fabric-2.6.6.6+mc26.2.showcase.2.jar

# Exercise action playback and the generated full-model fixture.
python3 -B scripts/showcase-multiplayer/run.py --actions
python3 -B scripts/showcase-multiplayer/run.py --actions --native \
  --action-source src/smoke/resources/mxc/showcase-actions.mxc

# Test one authorized source through import, publication, and withdrawal.
python3 -B scripts/showcase-multiplayer/run.py --local-model /absolute/path/model.ysm
python3 -B scripts/showcase-multiplayer/run.py --local-model /absolute/path/bundle.7z --model-id 'Group/Model'
# For the motion regression asset, compare authored action slots 0 and 4 on the owner and two viewers.
python3 -B scripts/showcase-multiplayer/run.py --local-model /absolute/path/model.ysm --model-motion --native

# Compare the packaged codecs on authorized local source files and cached bodies.
python3 -B scripts/showcase-multiplayer/compatibility.py \
  --custom /absolute/path/custom --cache /absolute/path/cache \
  --candidate build/libs/openysm-showcase-fabric-1.2.0-dev.33+mc26.2.jar \
  --output /absolute/path/anonymous-corpus.json

# Exercise a generated body larger than the server's per-upload RAM staging threshold.
python3 -B scripts/showcase-multiplayer/run.py --staged-upload

# Exercise the real picker, death/respawn, retained >4 MiB appearance and OP previews.
python3 -B scripts/showcase-multiplayer/run.py --experience
python3 -B scripts/showcase-multiplayer/run.py --experience --picker-refresh --native

# Verify both bundled character meshes, skin layouts, and restoration after reconnect.
python3 -B scripts/showcase-multiplayer/run.py --experience --bundled-models --native --minimum-fabric

# Verify per-player LOOK cache replacement, sharing, and a client restart.
python3 -B scripts/showcase-multiplayer/run.py --player-cache --native --wan

# Restart the same world normally and require the native library on all three clients.
python3 -B scripts/showcase-multiplayer/run.py --restart-policy --native

# Four simultaneous producers and two observing clients, with repeated cold and warm model loads.
python3 -B scripts/showcase-multiplayer/run.py --stress-rounds 12 --wan --native

# Deterministic limits using production codec, cache, disk workers and vertex generation.
./gradlew showcasePressureTest
```

Use `--gradle-home`, `--jdk`, `--xvfb` and `--timeout` to override local paths or wait time. The default cache and Xvfb paths recognize this workspace's existing `.upstream-probe` artifacts. The launcher invokes `javac` and the Fabric `KnotServer` and `KnotClient` entrypoints directly using cached artifacts. It prints the copied OpenYSM JAR's SHA-256 and the fresh temporary run path. Every JVM gets a separate game directory and `user.home`. The network namespace contains only loopback, and the Minecraft authentication endpoints are pointed at an unused loopback address. The official Fabric GameTest entrypoint bootstraps the dedicated test world. The test fixture binds loopback, permits the three or six named peers, and paces test ticks for real client logins. The client processes use OpenGL and default to the OpenYSM Java fallback. `--native` leaves the packaged renderer enabled and verifies the native library loaded on each client while the dedicated server keeps it unloaded.

The full run generates identical deterministic legacy model folders for Publisher and ViewerB. Fixture clients drive production mode, model selection and authorized management through the production client controller. The TCP packet tap counts LookProtocol offers, pulls and model body bytes at the Minecraft connection boundary. Unauthorized management, out-of-tracking pulls and cancellation probes send explicit protocol requests from real peers. Scenario assertions cover these stages:

- Local selection and entry to the server's public default with zero upload bytes.
- Explicit publication and validation of a multi-window runtime model. Viewers in another dimension receive zero model bytes and the server rejects an explicit out-of-tracking pull. A tracked player who is fully invisible or behind both cameras starts no cold download.
- Live permission checks for ordinary peers, an operator in a different dimension, and the same operator after de-op. The operator client ignores a reply to an abandoned request and accepts a clamped page for the matching request ID.
- Two viewers approach together and each loads the current appearance through a cold fetch. The test compares the number and bytes of physical server reads with the logical windows sent over both connections. It also checks the server validated the normal upload directly and released its staging reservation. A restarted ViewerA process builds the same appearance from its committed cache with zero additional body bytes or Pull requests.
- Identical independent publications reference one server body file. Cancellation stops a multi-window transfer and late acknowledgments do not resume it. OP revocation releases the target appearance while the second publisher retains its live reference. Rapid public selections ending in LOCAL retire the last body file without uploading, and a lower upload cap keeps previously approved bodies available.

The launcher stops the child JVMs and Xvfb and removes the isolated instance on exit. Pass `--evidence-dir` to copy the scenario, GameTest XML, and I/O counters to a new directory outside the temporary instance. Pass `--keep-work` to retain the world and full logs for debugging. The body counters exclude Minecraft packet framing and compression overhead. Cache checks inspect the production view and committed cache file. Probe requests run after the cold and warm byte assertions.

The historical-peer variant checks that ViewerA can join and track the publisher without receiving any model payload for either generation. The standalone ViewerB still fetches and binds the custom publication and the moderator's forced directory model. Generated historical model folders and config/world sentinels in the standalone instances are ignored and remain byte-identical. The co-installation variant boots Fabric's server launcher with both packaged JARs and requires Loader's incompatibility error before standalone configuration exists.

The action variant checks Vanilla mode and reads the elapsed offset consumed by the production animation predicate. Two observers seek a running one-shot animation, clear it when the owner presses forward, and skip a second animation that ended while they were in another dimension. The generated model exercises a model function, MoLang assignments and loops, controller transitions and callbacks, a timeline, particles, a synchronized model callback, an authored radio option that assigns a scoped string, and a custom sound copied from the verified local Minecraft asset cache. The observers report evaluated variables, sound scheduling, model scales, and the bound render states of a minecart and an arrow through dismount, projectile owner changes, and withdrawal. The model menu exposes All Models and omits the Auth Models filter. Its root holds two same-named cards from different catalogs, and the real buttons exercise source-specific selection and favorite migration. The settings scenario drives the disclaimer checkbox, Apply and Save footers, Undo and Cancel, and the HUD editor. It reads the TOML after each write and verifies the saved settings and HUD after a rejoin and process restart. The picker exposes direct server management at 240×160 after promotion and hides the same widget after demotion. The same server restores a confirmed public directory or local model and texture. A different configured address or an explicit switch back to Local Only keeps the private model with zero upload offers and bytes. When the matching source changes, the client renders the server-approved saved body without any new publication.

The opt-in model variant copies the specified source into the temporary publisher game directory. It takes folders and `.ysm`, `.mxc`, `.zip`, or `.7z` files. For a wrapped or grouped archive, use `--model-id` to specify its member path, preserving case. It uses the first texture reported by the installed client, requires both observers to fetch and bind the runtime appearance, and checks that both release it on withdrawal. With `--model-motion --motion-walk N`, use a model with a looping action in zero-based slot `N` and a regular walk animation. All three clients check that the chat screen leaves the lock alone, east-facing walking clears the action and supplies player-relative input, and a stop reaches the viewers after a burst of cosmetic updates.

The pressure scenario limits the real TCP fixture to six clients. Four explicit publishers alternate independent and shared packages. The two observers return from another dimension, render each expected model, and reuse committed cache entries after warm approach and a client restart. Each cycle withdraws every publication and checks server file retirement. `--wan` requires `tc` and its `netem` qdisc. It applies seeded delay and loss only to the fresh loopback namespace. The Gradle scheduler pressure test uses a controlled tick clock, production disk workers and simulated peers at minimum bandwidth with many active pulls.

The `--experience` scenario plays a looping action before the publisher dies and checks that the replacement entity starts without the old action on both observers. It rejects a play request sent from the death screen and tests a new finite action and a distant respawn. The scenario checks the selected model and texture from the first body submission. It also respawns a viewer, tests a revoked download and a late acknowledgement, checks a dimension round trip, uses the real picker, and verifies zero packing or upload on the retained appearance. `--picker-refresh` additionally verifies a rescan after adding, removing, and editing models while the live appearance stays in use.

The restart variant exercises the server upload switch and the OP upload-size control, then verifies both settings after normal shutdown. It checks an offline saved owner in the OP list, verifies the retained model with a detached preview, and tests reconnect and revocation with new uploads disabled.

The maid variant uses the real Liequan server and clients. The real picker shows the applied model name while its cold LOOK pull is held. Both player and maid replacement scenarios measure old and new render submissions with the cold pull held and then released. The form replay exercises live configuration with persistence off. It publishes a real synthetic `.ysm` through the actual picker and checks the LOOK v5 header on upload, pull and the saved body. Applying the same approved player LOOK to an owned maid checks zero repacking and uploading, shared saved-body lifetime and warm observer loading. It verifies direct picker cards and texture-only changes, real Shift+Z, the owned maid's independent lock and gait, and an OP enabling animation persistence in the live server settings. It reads completed body submissions and decoded packets for the held terminal pose and typed roaming, numeric and authored string state. A third client joins after the hold expires. The owner, observer and dedicated JVMs restart, and the scenario checks the recovered pose and settings, 125 same-tracker ticks out of the camera, Liequan voice eligibility, independent hip and foot contact probes, native cake temptation, health input, and the role-specific filesystem paths.

The harness runs on Linux loopback clients. Sound observations verify that the model audio player accepted and queued the stream and that Liequan's sound instance returned the expected eligibility.

## World-render LOD benchmark

Launch one fresh dedicated server and one fresh viewer per mode. The viewer sees
24 real Liequan maids sharing six opaque, deterministic public directory models.
Only the crowd trigger is enabled in `geometry` mode, with a Quality ceiling. It applies
to the nearby body too; the fixture requires all 24 body submissions and detects draws
for their selected meshes on the requested backend in the steady window. Pose
samples are counted only when the animation processor actually evaluates. The
normal refresh limiter can skip an evaluation without skipping a draw. The source
mod directory is read-only and the server binds only to the isolated loopback
namespace.

```sh
for mode in off geometry; do
  python3 -B scripts/showcase-multiplayer/run.py --mod "$CLIENT" --server-mod "$SERVER" \
    --maid-mod "$LIEQUAN" --maid-config-api "$FORGE_CONFIG_API" --native \
    --crowd-bench "$mode" --evidence-dir "evidence/lod-native-$mode" || break
done
```

Repeat without `--native` for Java. Run comparisons sequentially on the same host;
repeat in reversed order before making strong timing claims. Each evidence directory
contains per-frame CSV (`crowd-bench-frames`) and `crowd-report.json`. The metric is
wall time between consecutive render completions (software OpenGL at 640×480), not
GPU-only time. The client draws an ordinary maid for 40 frames, then turns away
while the server spawns the crowd. The cold window starts when it turns back, with
all maids already tracked and no public crowd model installed. It includes any
public directory transfer and background model construction. The render-thread
texture duration and its nested GPU upload are timed separately, along with directory
installation and native-cache packing (the latter excludes time waiting for its lock).
The steady window is the last 80 captured frames; its p99 is also its maximum. Mesh
vertices are counted from the selected body meshes, not from driver output.

Use `--crowd-texture-size 2048` to change only the textures or
`--crowd-mesh-details 64` to increase the grid to 1,041 cubes per model with the
standard 256×256 textures. Both large workloads continue through 160 consecutive
frames with all bodies at the requested mesh detail, up to the capture limit.
For a client candidate that moves large texture decoding off the render thread,
add `--crowd-expect-worker-textures` to the texture run. It checks that all six
large uploads use images decoded off-thread and none come from the synchronous
path. It does not count worker elapsed time as render time. Add
`--crowd-test-worker-retry` to inject a single worker failure in a separate run;
all 24 bodies must still become drawable without reconnecting. The 1024×1024
player and maid LOOK replacement scenarios separately exercise cutover after a
delayed pull.

For a fixed-view replay of real looks, use `--crowd-bench off` (add `--native` for SIMD) and repeat
`--crowd-real-look /path/to/maid-record.json` exactly six times. Each input must
be an authorized Public LOOK record with its sibling `.look` body. The fixture
checks lengths and SHA-256, stages only the bodies and detached test selections,
and never writes the source records. After all 24 selected bodies replace any loading defaults,
it runs off / Quality / Low / Medium / High / Extreme / off in one scene. A two-model
crowd threshold saturates every ceiling. It checks identical full-detail baselines and
non-increasing mesh sizes, and reports steady frame intervals, maid animation and backend
draw wall time, actual pose samples and selected mesh size. Whole-frame timing includes the
software OpenGL renderer; the draw timer does not include drawing unrelated
render layers or the GPU. The first and last off windows show drift.

Add `--crowd-verify-motion` to saturate the Extreme tier in geometry mode and check that ordinary timeline events advance, bone
reads produce finite results, bone-channel writes advance on evaluation, and
submitted poses move. The variant also checks that sitting and riding maids keep
changing whole-body offsets. Repeated submitted poses on ordinary skipped
frames are valid.

Add `--crowd-verify-policy` to `--crowd-bench geometry` to change the live config
in that same world after the steady capture. It checks individual triggers,
higher thresholds, independent near-body crowd/FPS triggers, master disable and restoration
of original geometry. For the FPS-only phases the test slows actual render cadence briefly
and then stops, without overriding the FPS clock or changing its threshold during
recovery. Per-phase CSV and the policy report are separate from the unthrottled
timing comparison. This does not exercise GUI saves; it changes the running
config directly.

For the player boundary, use `--lod-player-smoke --mod "$CLIENT" --server-mod "$SERVER"`
with a new `--evidence-dir`. Two clients join a fresh isolated dedicated server.
From the same third-person view the run captures a remote player, the observer's
own body beyond the distance threshold, and both the current-player and detached model
card previews in the real picker. The test compares mesh and texture before and
after turning on distance-only geometry LOD and checks that poses continue to
move. Submissions without a matching evaluation hook are reported separately.

## Package-stage benchmark

Compare the released JARs in isolated JDK 25 JVMs. The standalone fixture runs
three warm-up and seven measured passes per model by default. It checks byte-exact
normalized pixels, selected runtime properties and asset round trips. It records
per-model package sizes and CPU and wall time for pack, validate and readExact.
Use an actual authorized local corpus with `--cache`. Omit it for a deterministic
synthetic fixture. The cache is read-only and the JSON includes only anonymous
sample numbers and measurements.

```sh
python3 -B scripts/showcase-multiplayer/benchmark.py \
  --baseline /absolute/path/openysm-showcase-fabric-1.2.0-dev.1+mc26.2.jar \
  --candidate build/libs/openysm-showcase-fabric-1.2.0-dev.2+mc26.2.jar \
  --cache /absolute/path/cache
```

The baseline JAR must match the archived 1.0.0, 1.1.0 or 1.2.0-dev.1 SHA-256. See `--help` for `--dep`
when the runtime libraries are in a different cache and `--output` for a custom
result path.
