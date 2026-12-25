# OpenYSM Showcase Fabric 26.2 multiplayer fixture

Run from the repository root on Linux with JDK 25, Python 3.11+, `unshare`, `ip`, Xvfb and Mesa software OpenGL. The host must permit unprivileged user and network namespaces. Use the packaged standalone JAR and an already populated Loom/Gradle cache for Minecraft 26.2, Fabric Loader 0.19.5, Fabric API 0.161.1+26.2, and Fabric GameTest API 4.0.23+4a7fa0819e. The default JAR is `build/libs/openysm-showcase-fabric-1.2.0-dev.33+mc26.2.jar`. `--minimum-fabric` selects Loader 0.19.3, API 0.154.0+26.2, and GameTest 4.0.21+4a7fa0819e from the populated cache.

Build the two installable JARs with `./gradlew assembleShowcaseDistributions`. For a split run, pass the client JAR as `--mod` and the server JAR as `--server-mod`. The runner extracts the embedded core only into its private compile directory and installs only the declared distribution on each game instance.

```sh
# Set both to the exact candidate JARs you intend to verify (example: Linux x64).
CLIENT=build/showcase-distributions/openysm-showcase-client-fabric-1.2.0-dev.42+mc26.2.jar
SERVER=build/showcase-distributions/openysm-showcase-server-fabric-1.2.0-dev.43+mc26.2-linux-x64.jar
# Launch an ordinary dedicated server at TCP 25565 inside its own network namespace, not on the LAN.
# Offline test profile, no server fixture, verifies same-build PLAY, Policy, OP4, save and stop.
python3 -B scripts/showcase-multiplayer/run.py --mod "$CLIENT" --server-mod "$SERVER" --release-smoke
python3 -B scripts/showcase-multiplayer/run.py --mod "$CLIENT" --server-mod "$SERVER" --minimum-fabric --lan-split
python3 -B scripts/showcase-multiplayer/run.py --mod "$CLIENT" --server-mod "$SERVER" --minimum-fabric --experience --bundled-models
python3 -B scripts/showcase-multiplayer/run.py --mod "$CLIENT" --minimum-fabric --appearance-handshake older-server \
  --server-mod "${OLD_SERVER_JAR:?Set OLD_SERVER_JAR to a historical server with an older appearance protocol}"
```

### Carpet ordinary fake players (Linux x64)

Use split builds that support the optional Carpet target channel. Only the dedicated server gets copies of Carpet and, optionally, GCA. Neither side needs Tsumugi. Set `CARPET` and `GCA` to the original mod JARs (tested: Carpet 26.2+v260616, GCA 2.12.11+build.107).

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

### Cumulative release compatibility (Linux x64)

Place archived client 1.2.2/1.2.3 and server 1.2.1/1.2.2 JARs under their `dist/releases/showcase-<side>-<version>/` directories. Verify their release checksums first. Run the full matrix with the exact two candidate files:

```sh
python3 -B scripts/showcase-multiplayer/compat_matrix.py \
  --client-v20 build/showcase-distributions/openysm-showcase-client-fabric-1.2.4+mc26.2.jar \
  --server-v20 build/showcase-distributions/openysm-showcase-server-fabric-1.2.3+mc26.2-linux-x64.jar
```

Each pair uses a private loopback namespace, a new world and synthetic models. Tests cover publication, saved-body inspection, old-reader filtering, negotiated channel and notices where available, and OP4 save/stop. `--legacy-only` and `--candidate-only` are partial runs. Add every subsequent supported release without removing the intermediate pairs. Do not mix different embedded cores in a single JVM.

### CFS pack verification

Use the CFS instance `mods` directory as a read-only input. Each run copies the selected JAR bytes to a fresh directory, filters client/server-only and client-GUI dependency chains, and writes a SHA-256 manifest. The original launcher instance and its personal configuration are not copied or modified. CFS tests keep the zstdnet JAR but disable its port takeover and its extra listeners in the staged dedicated config. Use a fresh evidence destination per run.

```sh
CFS="$HOME/.local/share/SJMCL/.minecraft/versions/洌泉/mods"
# This instance currently declares Fabric Loader 0.20.1 and Fabric API 0.161.2+26.2.
python3 -B scripts/showcase-multiplayer/run.py --cfs-mods "$CFS" --mod "$CLIENT" --server-mod "$SERVER" --native --release-smoke
# Also toggle the real Tweakeroo free camera, look back at the Showcase body, then restore first person.
python3 -B scripts/showcase-multiplayer/run.py --cfs-mods "$CFS" --mod "$CLIENT" --server-mod "$SERVER" --native --release-smoke --free-camera-smoke
python3 -B scripts/showcase-multiplayer/run.py --cfs-mods "$CFS" --mod "$CLIENT" --server-mod "$SERVER" --native --maid-item-smoke
python3 -B scripts/showcase-multiplayer/run.py --cfs-mods "$CFS" --mod "$CLIENT" --server-mod "$SERVER" --native --experience --bundled-models --model-motion
```

Add `--maid-resurrection` to `--maid-item-smoke` to check native death, the owner looting the film, and the registered altar recipe's output with both fresh and aged death timestamps. The fixture calls the registered recipe directly; it does not replay block placement or player altar interactions.

The latter two use a test-only action fixture in an ordinary dedicated server because XaeroLib needs the normal lifecycle. Production must not include fixture JARs. To create the exact per-side inputs without starting Minecraft, call [cfs_modpack.py](<cfs_modpack.py>) with `"$CFS" NEW_STAGING_DIRECTORY --mod "$CLIENT" --server-mod "$SERVER"`.

```sh
# Verify dedicated Fabric GameTest, three real TCP clients, and fixture controls.
python3 -B scripts/showcase-multiplayer/run.py --bind-smoke

# Suppress the initial four public appearance requests for one already connected client, then allow the retry.
python3 -B scripts/showcase-multiplayer/run.py --appearance-handshake late-policy

# Check that a different appearance generation keeps Public disabled and reports a missing channel.
python3 -B scripts/showcase-multiplayer/run.py --appearance-handshake older-server \
  --server-mod "${OLD_SERVER_JAR:?Set OLD_SERVER_JAR to a historical server with an older appearance protocol}"

# Verify native maid controls, runtime state, and persistence with a late third client.
python3 -B scripts/showcase-multiplayer/run.py --native \
  --maid-mod /absolute/path/touhoulittlemaid-fabric-1.0.24+mc26.2.jar

# Replay the supplied source while standing, sitting, and returning from outside the camera.
python3 -B scripts/showcase-multiplayer/run.py --native \
  --maid-mod /absolute/path/touhoulittlemaid-fabric-1.0.24+mc26.2.jar \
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
python3 -B scripts/showcase-multiplayer/run.py --migrate-policy --minimum-fabric --native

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

The restart variant exercises the server upload switch and the OP upload-size control, then verifies both settings after normal shutdown. It checks an offline saved owner in the OP list, verifies the retained model with a detached preview, and tests reconnect and revocation with new uploads disabled. `--migrate-policy` starts from the former byte-based TOML options and an explicitly closed switch, then tests re-enabling uploads through the active server configuration.

The maid variant uses the real Tsumugi server and clients. The real picker shows the applied model name while its cold LOOK pull is held. Both player and maid replacement scenarios measure old and new render submissions with the cold pull held and then released. The form replay exercises live configuration with persistence off. It publishes a real synthetic `.ysm` through the actual picker and checks the LOOK v5 header on upload, pull and the saved body. Applying the same approved player LOOK to an owned maid checks zero repacking and uploading, shared saved-body lifetime and warm observer loading. It verifies direct picker cards and texture-only changes, real Shift+Z, the owned maid's independent lock and gait, and an OP enabling animation persistence in the live server settings. It reads completed body submissions and decoded packets for the held terminal pose and typed roaming, numeric and authored string state. A third client joins after the hold expires. The owner, observer and dedicated JVMs restart, and the scenario checks the recovered pose and settings, 125 same-tracker ticks out of the camera, Tsumugi voice eligibility, independent hip and foot contact probes, native cake temptation, health input, and the role-specific filesystem paths.

The harness runs on Linux loopback clients. Sound observations verify that the model audio player accepted and queued the stream and that Tsumugi's sound instance returned the expected eligibility.

## World-render LOD benchmark

Launch one fresh dedicated server and one fresh viewer per mode. The viewer sees
24 real Tsumugi maids sharing six opaque, deterministic public directory models.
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
    --maid-mod "$TSUMUGI" --maid-config-api "$FORGE_CONFIG_API" --native \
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
