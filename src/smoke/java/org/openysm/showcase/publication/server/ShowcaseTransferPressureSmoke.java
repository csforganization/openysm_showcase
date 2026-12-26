package org.openysm.showcase.publication.server;

import org.apache.logging.log4j.core.config.Configurator;
import org.apache.logging.log4j.core.config.DefaultConfiguration;
import org.openysm.showcase.model.format.ServerModelData;
import org.openysm.showcase.publication.LookPackage;
import org.openysm.showcase.publication.LookProtocol.*;
import org.openysm.showcase.publication.server.ShowcaseServer.Peer;
import org.openysm.showcase.resource.pojo.RawYsmModel;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawGeometry;
import org.openysm.showcase.resource.pojo.RawYsmModel.RawTexture;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BooleanSupplier;

import static org.openysm.showcase.publication.LookProtocol.*;

/** Standalone bounded pressure run. Only the gameplay/transport boundary and tick clock are simulated. */
public final class ShowcaseTransferPressureSmoke {
    private static final long TICK = TimeUnit.MILLISECONDS.toNanos(50);
    private static final long SECOND = TimeUnit.SECONDS.toNanos(1);
    private static final int WIRE_WINDOW_BYTES = CHUNK_BYTES * PULL_WINDOW;
    private static final int PULL_COUNT = 64;
    private static final int MEMORY_BUDGET = 16 << 20;
    private static final int POLICY_MAX_BYTES = 128 << 20;
    private static final int WORLD_STORAGE_BYTES = 256 << 20;
    private static final Limits PRESSURE_LIMITS = new Limits(true, POLICY_MAX_BYTES, 32, 8, 8, PULL_COUNT);

    public static void main(String[] args) throws Exception {
        try (var logging = Configurator.initialize(new DefaultConfiguration())) {
            checkCrowdedMemoryPolicy();
            checkDeathSweep();
            try (var fixture = new Fixture()) {
                fixture.disconnectDuringDelivery();
                fixture.disconnectDuringReadFailure();
            }
            try (var fixture = new Fixture()) {
                fixture.directoryMotion();
            }
            runPressure();
        }
    }

    private static void checkDeathSweep() {
        var sweep = new MaidDeathSweep();
        var batch = new ArrayList<ShowcaseSavedLooks.MaidDeath>();
        var attempted = new ArrayList<ShowcaseSavedLooks.MaidDeath>();
        UUID owner = new UUID(6, 1);
        for (int i = 0; i < 9; i++) batch.add(new ShowcaseSavedLooks.MaidDeath(new UUID(7, i), owner, new UUID(8, i), 1, null));
        sweep.tick(0, 1, () -> batch, attempted::add);
        check(attempted.size() == 4, "Expiry scans attempt only four records per tick");
        for (int tick = 1; tick < 4; tick++) sweep.tick(tick, 1, () -> {
            throw new AssertionError("An active or recently drained sweep must not rescan");
        }, attempted::add);
        check(attempted.equals(batch), "Every proof in the batch is visited, even when earlier records remain indexed");

        attempted.clear();
        sweep.tick(TimeUnit.MINUTES.toNanos(1), 1, () -> batch, attempted::add);
        check(attempted.size() == 4, "A later scan retries records that remain indexed");
        long changed = TimeUnit.MINUTES.toNanos(1) + 1;
        sweep.tick(changed, 0, () -> { throw new AssertionError("Permanent policy must not collect"); }, attempted::add);
        check(attempted.size() == 4, "Permanent policy discards the previous expiry batch immediately");
        sweep.tick(changed + 1, 2, List::of, attempted::add);
        check(attempted.size() == 4, "Changed policy collects under the new setting without reviving the old queue");
        sweep.tick(changed + 2, 1, () -> batch, attempted::add);
        check(attempted.size() == 8, "A changed positive policy starts a new scan without waiting a minute");
        System.out.println("Showcase maid expiry sweep passed: tick cap, progress, later retry and policy reset.");
    }

    private static void checkCrowdedMemoryPolicy() {
        check(!org.openysm.showcase.publication.ShowcaseModelMemoryPolicy.canEvict(true, false, false),
                "Visible crowd model must not be detached to admit a nearer body");
        check(org.openysm.showcase.publication.ShowcaseModelMemoryPolicy.canEvict(false, false, false),
                "Offscreen assembly remains reclaimable when memory is needed");
        check(!org.openysm.showcase.publication.ShowcaseModelMemoryPolicy.canEvict(false, true, true),
                "Displayed replacement must stay attached during cutover");
        check(org.openysm.showcase.publication.ShowcaseModelMemoryPolicy.canEvict(false, false, true),
                "Expired/undesired assembly remains reclaimable");
        check(org.openysm.showcase.publication.ShowcaseModelMemoryPolicy.fits(18, 12, 30)
                        && !org.openysm.showcase.publication.ShowcaseModelMemoryPolicy.fits(19, 12, 30)
                        && !org.openysm.showcase.publication.ShowcaseModelMemoryPolicy.fits(0, 31, 30),
                "Model admission is bounded by estimated bytes, not number of assemblies");
        check(org.openysm.showcase.config.GeneralConfig.modelLoadingBudgetBytes() == 64_000_000L,
                "The default client model loading allowance is 64 MB");
        System.out.println("Showcase crowded model memory policy passed");
    }

    private static void runPressure() throws Exception {
        for (int cycle = 0; cycle < 3; cycle++) {
            try (var fixture = new Fixture()) {
                fixture.pressure(false, cycle);
                fixture.pressure(true, cycle);
                fixture.cancelInspection();
                fixture.cancelAndReopen();
                fixture.storageAndUpload(cycle);
                if (cycle == 0) {
                    fixture.savedBodyLifecycle();
                    fixture.uploadThreshold();
                    fixture.concurrentAdmission();
                    fixture.uploadCredits();
                    fixture.partialSavedIndex();
                    fixture.incompleteWorldUpgrade();
                    fixture.damagedMotion();
                    fixture.damagedFields();
                    fixture.savedDeleteDuringReopen();
                    fixture.sharedAfterRestart();
                    fixture.inactivePlayerLooks();
                    fixture.deadMaidLooks();
                    fixture.maidTextures();
                    fixture.motionUpdates();
                }
            }
        }
        System.out.println("Showcase transfer pressure passed: 3 cycles, 1 Mbps, 64 pulls, 8 per viewer");
    }

    private static final class Fixture implements ShowcaseTransfers.Host, AutoCloseable {
        final Path world = Files.createTempDirectory("showcase-transfer-pressure-").toRealPath();
        ShowcaseFiles files;
        ShowcaseTransfers transfers;
        final Map<UUID, Peer> peers = new HashMap<>();
        final Map<Peer, ArrayDeque<Reply>> replies = new HashMap<>();
        final Map<Peer, Long> inspectionIds = new HashMap<>();
        final Map<Peer, Peer> inspectionTargets = new HashMap<>();
        Peer disconnectOnSend;
        boolean maidTracking = true;
        Limits limits = PRESSURE_LIMITS;
        long now = SECOND;
        long id;

        Fixture() throws Exception { reopen(); }

        void reopen() throws Exception {
            files = ShowcaseFiles.open(world);
            transfers = new ShowcaseTransfers(this, files);
        }

        void directoryMotion() throws Exception {
            var id = UUID.randomUUID();
            var previous = new ShowcaseMotionStore.Body("catalog-shared", "a".repeat(64));
            var now = new ShowcaseMotionStore.Body(previous.model(), "b".repeat(64));
            var before = new ShowcaseMotionStore.Scope(id, false, previous);
            var after = new ShowcaseMotionStore.Scope(id, false, now);
            var oldMaid = new ShowcaseMotionStore.Scope(id, true, previous);
            var newMaid = new ShowcaseMotionStore.Scope(id, true, now);
            var other = new ShowcaseMotionStore.Scope(id, false, new ShowcaseMotionStore.Body("other", previous.hash()));
            var approved = new ShowcaseMotionStore.Scope(id, false, new ShowcaseMotionStore.Body("", previous.hash()));
            var model = new ServerModelData(now.model(), null, new String[][]{{"minecraft:arrow"}, {"minecraft:egg"}},
                    new String[][]{{"minecraft:minecart"}}, null, false, now.hash());
            check(model.getEntityTypes().size() == 2 && model.getEntityTypes().size() == 2
                    && model.getExcludedEntityTypes().size() == 1 && model.getExcludedEntityTypes().size() == 1,
                    "repeated projectile and vehicle lookups after releasing the source arrays");
            var source = new ShowcaseMotionStore(world, true);
            var values = Map.of("v.seed", "old");
            for (var scope : List.of(before, oldMaid, other, approved)) {
                source.captureValues(scope, Map.of(), values, values);
                source.captureAction(scope, new Playback("extra2", 7, -1, true, values), 100);
            }
            var recent = Map.of("v.seed", "new");
            source.captureValues(newMaid, Map.of(), recent, recent);
            source.flush();
            var path = world.resolve("motion.json");
            var bytes = Files.readAllBytes(path);
            var store = new ShowcaseMotionStore(world, true);
            check(store.restore(after, 0, true).equals(Playback.EMPTY), "different source must not inherit a draft by name");
            var restored = store.restore(before, 100, true);
            check(restored.locked() && restored.action().equals("extra2") && restored.start() == 7 && restored.resumed()
                    && restored.values().equals(values), "unchanged directory resumes its exact old action, lock and values");
            check(store.restore(newMaid, 0, true).values().equals(recent) && store.restore(oldMaid, 0, true).values().equals(values),
                    "maid drafts remain isolated by fingerprint");
            check(store.restore(other, 0, true).values().equals(values) && store.restore(approved, 0, true).values().equals(values),
                    "distinct directory and approved LOOK remain untouched");
            store.flush();
            check(Arrays.equals(bytes, Files.readAllBytes(path)), "recovering alone never rewrites the original file");
            store.captureLock(before, false);
            store.flush();
            var reopened = new ShowcaseMotionStore(world, true);
            check(!reopened.restore(before, 100, true).locked() && reopened.restore(before, 100, true).values().equals(values)
                    && reopened.restore(after, 0, true).equals(Playback.EMPTY), "next explicit edit persists the current identity");
            System.out.println("Directory motion isolation and repeated attachment lookups passed");
        }

        void motionUpdates() {
            var scope = new ShowcaseMotionStore.Scope(UUID.randomUUID(), true,
                    new ShowcaseMotionStore.Body("fixture", "a".repeat(64)));
            var store = new ShowcaseMotionStore(world, true);
            var initial = store.restore(scope, 0, true).values();
            var change = Map.of("v.x", 1f, "v.label", "a", "v.keep", 2f);
            var first = mergeValues(initial, change);
            store.captureValues(scope, initial, first, change);
            check(store.restore(scope, 0, true).values() == first, "share immutable snapshot on identical base");
            var batch = Map.of("v.x", 1f, "v.label", "b", "v.z", 3f);
            var next = mergeValues(first, batch);
            var sent = ShowcaseMotionStore.changedValues(first, next, batch);
            check(sent.equals(Map.of("v.label", "b", "v.z", 3f)) && mergeValues(first, sent).equals(next)
                    && ShowcaseMotionStore.changedValues(next, next, batch).isEmpty()
                    && ShowcaseMotionStore.changedValues(initial, first, change) == change,
                    "mixed, repeated and initial variable batches");
            store.captureValues(scope, first, next, batch);
            store.setEnabled(false);
            var temporary = Map.of("v.session", 4f);
            var live = mergeValues(next, temporary);
            store.captureValues(scope, next, live, temporary);
            store.setEnabled(true);
            var last = Map.of("v.x", 5f);
            store.captureValues(scope, live, mergeValues(live, last), last);
            store.flush();
            var saved = new ShowcaseMotionStore(world, true).restore(scope, 0, true);
            check(saved.values().equals(mergeValues(next, last)), "session-only values never enter a later draft");
            System.out.println("Partial variable batches and independent draft retention passed");
        }

        Peer addPeer() {
            Peer peer = new Peer(new UUID(0, ++id), null, id);
            peers.put(peer.id, peer);
            replies.put(peer, new ArrayDeque<>());
            return peer;
        }

        @Override public Limits limits() { return limits; }
        @Override public long now() { return now; }
        @Override public int bandwidthMbps() { return 1; }
        @Override public boolean canChoose(Peer peer) { return connected(peer); }
        @Override public Peer peer(UUID id) { return peers.get(id); }
        @Override public boolean connected(Peer peer) { return peers.get(peer.id) == peer; }
        @Override public boolean hasLegacyOverride(Peer peer) { return false; }
        @Override public boolean sameLevel(Peer viewer, Peer owner) { return inspectionTargets.get(viewer) != owner; }
        @Override public String pullBlockReason(Peer viewer, Peer owner) { return sameLevel(viewer, owner) ? null : "not_tracking"; }
        @Override public String inspectionPullBlockReason(Peer actor, Pull pull) {
            Long id = inspectionIds.get(actor);
            if (id == null) return "denied";
            Peer target = inspectionTargets.get(actor);
            return id == pull.inspectionId() && target != null && target.id.equals(pull.target())
                    && target.revision == pull.revision() ? null : "stale";
        }
        @Override public ShowcaseSavedLooks.Entry inspectionEntry(Peer actor, Pull pull) {
            return files.saved.get(pull.target());
        }
        @Override public String maidPullBlockReason(Peer actor, Pull pull) {
            if (!maidTracking) return "not_tracking";
            var snapshot = files.saved.maidSnapshot(pull.target());
            return snapshot != null && snapshot.revision() == pull.revision()
                    && snapshot.entry().maidMode() == Mode.PUBLIC ? null : "stale";
        }
        @Override public boolean send(Peer peer, Reply reply) {
            replies.get(peer).add(reply);
            if (disconnectOnSend != null) {
                Peer gone = disconnectOnSend;
                disconnectOnSend = null;
                peers.remove(gone.id);
                transfers.cancelViewer(gone, null);
            }
            return true;
        }
        @Override public void publish(Peer peer, Offer offer, ShowcaseTransfers.Content content) {
            peer.content = content;
            send(peer, new UploadResult(offer.intent(), true, "published"));
        }

        void disconnectDuringDelivery() throws Exception {
            Peer owner = addPeer(), first = addPeer(), gone = addPeer(), survivor = addPeer();
            Model model = pack(890, 32, 32);
            upload(owner, model);
            Pull pull = new Pull(1, owner.id, owner.revision);
            for (Peer viewer : List.of(first, gone, survivor)) transfers.pull(viewer, pull, now);
            await(() -> transfers.ioStats().readingWindows() == 0);
            check(owner.content.references == 4, "three pulls share the published body");

            // The first terminal reply disconnects a later entry in the same tick snapshot.
            inspectionTargets.put(first, owner);
            disconnectOnSend = gone;
            transfers.tick(now += SECOND);
            check(replies.get(first).remove().equals(new PullFailed(1, "not_tracking")) && replies.get(first).isEmpty(),
                    "tracking loss sends one terminal reply");
            check(gone.activeDownloads == 0 && gone.downloads.isEmpty() && replies.get(gone).isEmpty(),
                    "disconnected viewer releases its slot once and receives nothing");
            check(replies.get(survivor).remove() instanceof PullPart part && Arrays.equals(part.bytes(), model.bytes()),
                    "other subscriber still receives the shared body");
            transfers.ack(survivor, new PullAck(1, model.bytes().length), now);
            check(!transfers.hasActiveTransfers() && owner.content.references == 1, "only publication remains after ACK");

            // A successful send can itself end the current pull before send() returns.
            transfers.pull(survivor, new Pull(2, owner.id, owner.revision), now);
            await(() -> transfers.ioStats().readingWindows() == 0);
            disconnectOnSend = survivor;
            transfers.tick(now += SECOND);
            check(replies.get(survivor).remove() instanceof PullPart part && part.id() == 2 && replies.get(survivor).isEmpty(),
                    "no follow-up reply after disconnect during send");
            check(survivor.activeDownloads == 0 && survivor.downloads.isEmpty() && owner.content.references == 1
                    && !transfers.hasActiveTransfers(), "send continuation cannot revive a finished pull");
            withdraw(owner);
            await(() -> files.reservedBytes() == 0);
            check(transfers.ioStats().bufferedChunks() == 0, "shared buffer retired");
            System.out.println("Showcase disconnect during tick snapshot and part send passed.");
        }

        void disconnectDuringReadFailure() throws Exception {
            Peer owner = addPeer(), first = addPeer(), gone = addPeer(), last = addPeer();
            upload(owner, pack(891, 32, 32));
            Path original = owner.content.path;
            owner.content.path = world.resolve("missing.pack");
            try {
                Pull pull = new Pull(1, owner.id, owner.revision);
                for (Peer viewer : List.of(first, gone, last)) transfers.pull(viewer, pull, now);
                disconnectOnSend = gone;
                await(() -> transfers.ioStats().readingWindows() == 0);
            } finally {
                owner.content.path = original;
            }
            for (Peer viewer : List.of(first, last)) {
                check(viewer.activeDownloads == 0 && viewer.downloads.isEmpty(), "failed waiter releases its slot");
                check(replies.get(viewer).remove().equals(new PullFailed(1, "io_error")) && replies.get(viewer).isEmpty(),
                        "each remaining waiter receives exactly one failure");
            }
            check(gone.activeDownloads == 0 && gone.downloads.isEmpty() && replies.get(gone).isEmpty(),
                    "a waiter cancelled by another failure receives no stale failure");
            check(!transfers.hasActiveTransfers() && owner.content.references == 1 && transfers.ioStats().bufferedChunks() == 0,
                    "shared read failure releases all slots, worker reference and buffer");
            withdraw(owner);
            await(() -> files.reservedBytes() == 0);
            System.out.println("Showcase disconnect during shared read failure passed.");
        }

        void pressure(boolean shared, int cycle) throws Exception {
            var owners = new ArrayList<Peer>();
            var models = new ArrayList<Model>();
            int modelCount = shared ? 8 : PULL_COUNT;
            for (int i = 0; i < modelCount; i++) {
                Model model = pack(cycle * PULL_COUNT + i, 256, 220);
                check(model.bytes().length > WIRE_WINDOW_BYTES, "fixture crosses the wire ACK boundary");
                Peer owner = addPeer();
                upload(owner, model);
                owners.add(owner);
                models.add(model);
            }
            long reads = transfers.ioStats().physicalWindows();
            long diskBytes = transfers.ioStats().readBytes();
            var viewers = new ArrayList<Peer>();
            long start = now;
            var incoming = new HashMap<Peer, Map<Long, Receive>>();
            for (int v = 0; v < 8; v++) {
                Peer viewer = addPeer();
                viewers.add(viewer);
                var streams = new HashMap<Long, Receive>();
                incoming.put(viewer, streams);
                for (int part = 0; part < 8; part++) {
                    int index = shared ? part : v * 8 + part;
                    Peer owner = owners.get(index);
                    streams.put((long) part + 1, new Receive(models.get(index).bytes(), now));
                    transfers.pull(viewer, new Pull(part + 1, owner.id, owner.revision), now);
                }
                check(viewer.activeDownloads == 8, "eight admitted per viewer");
                if (v == 0 && !shared) {
                    Peer ninth = owners.get(8);
                    transfers.pull(viewer, new Pull(9, ninth.id, ninth.revision), now);
                    check(replies.get(viewer).remove().equals(new PullFailed(9, "busy")), "per-viewer cap");
                }
            }
            Peer overflow = addPeer();
            transfers.pull(overflow, new Pull(1, owners.getFirst().id, owners.getFirst().revision), now);
            check(replies.get(overflow).remove().equals(new PullFailed(1, "busy")), "global pull cap");
            long sent = 0;
            long maxGap = 0;
            while (transfers.hasActiveTransfers() && now - start < 160 * SECOND) {
                // Drain real I/O before advancing the modeled delivery clock.
                await(() -> transfers.ioStats().readingWindows() == 0);
                now += TICK;
                transfers.tick(now);
                for (Peer viewer : viewers) {
                    var inbox = replies.get(viewer);
                    for (Reply reply; (reply = inbox.poll()) != null; ) {
                        if (!(reply instanceof PullPart data)) throw new AssertionError(reply);
                        Receive receive = incoming.get(viewer).get(data.id());
                        check(data.offset() == receive.offset, "contiguous delivery");
                        check(Arrays.equals(data.bytes(), 0, data.bytes().length, receive.expected,
                                receive.offset, receive.offset + data.bytes().length), "exact package bytes");
                        maxGap = Math.max(maxGap, now - receive.touched);
                        receive.touched = now;
                        receive.offset += data.bytes().length;
                        sent += data.bytes().length;
                        if (receive.offset == receive.expected.length || receive.offset % WIRE_WINDOW_BYTES == 0) {
                            transfers.ack(viewer, new PullAck(data.id(), receive.offset), now);
                        }
                    }
                }
                check(sent <= (now - start) * 131_072L / SECOND + 26_215, "bandwidth bucket envelope");
            }
            check(!transfers.hasActiveTransfers(), "all 64 pulls completed by virtual deadline");
            check(maxGap < 15 * SECOND, "first and subsequent chunks below client timeout: " + maxGap);
            for (var streams : incoming.values()) {
                for (Receive stream : streams.values()) check(stream.offset == stream.expected.length, "no silent loss");
            }
            var stats = transfers.ioStats();
            check(stats.peakBufferedChunks() <= 64, "hard 1.5 MiB body budget");
            if (shared) check(stats.readBytes() - diskBytes < sent / 2, "shared reads coalesce under load");
            System.out.printf("cycle=%d shared=%s bytes=%d reads=%d maxGap=%.2fs virtual=%.2fs peakChunks=%d%n",
                    cycle, shared, sent, stats.physicalWindows() - reads, maxGap / (double) SECOND,
                    (now - start) / (double) SECOND, stats.peakBufferedChunks());
            for (Peer owner : owners) withdraw(owner);
            await(() -> files.reservedBytes() == 0);
        }

        void cancelInspection() throws Exception {
            Peer target = addPeer();
            Peer otherTarget = addPeer();
            Peer firstOperator = addPeer();
            Peer secondOperator = addPeer();
            Peer observer = addPeer();
            var first = replies.get(firstOperator);
            var second = replies.get(secondOperator);
            var world = replies.get(observer);
            Model inspected = pack(887, 256, 220);
            upload(target, inspected);
            target.content.path = files.preservePackage(target.content.path);
            var saved = new ShowcaseSavedLooks.Entry("fixture", "skin0", files.preservedId(target.content.path), inspected.descriptor());
            check(files.saved.put(target.id, saved), "saved inspection fixture");
            upload(otherTarget, pack(888, 256, 220));
            inspectionTargets.put(firstOperator, target);
            inspectionTargets.put(secondOperator, target);
            inspectionIds.put(firstOperator, 1L);
            inspectionIds.put(secondOperator, 1L);

            transfers.pull(firstOperator, new Pull(1, target.id, target.revision), now);
            check(first.remove().equals(new PullFailed(1, "not_tracking")), "inspection leaves normal tracking in force");
            transfers.pull(secondOperator, new Pull(1, otherTarget.id, otherTarget.revision, 1), now);
            check(second.remove().equals(new PullFailed(1, "stale")), "inspection is limited to the selected player");

            transfers.pull(firstOperator, new Pull(2, target.id, target.revision, 1), now);
            transfers.pull(secondOperator, new Pull(2, target.id, target.revision, 1), now);
            transfers.pull(observer, new Pull(2, target.id, target.revision), now);
            transfers.cancelTrackingPair(firstOperator, target.id);
            check(firstOperator.activeDownloads == 1, "world untracking preserves the operator's inspection");
            check(secondOperator.activeDownloads == 1 && observer.activeDownloads == 1, "download IDs are connection-local");

            await(() -> transfers.ioStats().readingWindows() == 0);
            transfers.cancelInspection(firstOperator, 1);
            inspectionIds.remove(firstOperator);
            inspectionTargets.remove(firstOperator);
            inspectionIds.remove(secondOperator);
            now += SECOND;
            transfers.tick(now);
            check(firstOperator.activeDownloads == 0 && first.isEmpty(), "closed inspection sends no queued parts");
            check(secondOperator.activeDownloads == 0 && second.remove().equals(new PullFailed(2, "denied")) && second.isEmpty(),
                    "permission change cancels an independent inspection before send");
            check(world.remove() instanceof PullPart part && part.id() == 2 && part.offset() == 0,
                    "the world subscriber still receives its first part from the shared read");

            withdraw(target);
            withdraw(otherTarget);
            inspectionTargets.remove(secondOperator);
            check(files.saved.remove(target.id), "withdraw saved inspection fixture");
            transfers.retireSaved(saved);
            await(() -> files.reservedBytes() == 0);
        }

        void cancelAndReopen() throws Exception {
            Model model = pack(999, 256, 220);
            Peer owner = addPeer();
            upload(owner, model);
            Peer viewer = addPeer();
            Path oldPackage = owner.content.path;
            UUID scope = files.scope;
            CountDownLatch releaseWorkers = holdWorkers(false);
            ShowcaseFiles oldFiles = files;
            boolean closing = false;
            try {
                transfers.pull(viewer, new Pull(1, owner.id, owner.revision), now);
                check(viewer.activeDownloads == 1, "pull admitted");
                transfers.cancel(viewer, new CancelPull(1));
                check(replies.get(viewer).remove().equals(new PullFailed(1, "cancelled")), "cancel reported once");
                check(viewer.activeDownloads == 0 && owner.content.references == 2, "slot retired with queued read reference held");
                transfers.pull(viewer, new Pull(2, owner.id, owner.revision), now);
                check(viewer.activeDownloads == 1, "retry can use a freed slot before worker drains");
                peers.remove(viewer.id);
                transfers.tick(now);
                check(viewer.activeDownloads == 0 && replies.get(viewer).isEmpty(), "disconnect cancels the retry without a reply");
                withdraw(owner);
                check(Files.exists(oldPackage), "worker references keep withdrawn package alive");
                check(transfers.ioStats().readingWindows() == 2, "old generation has two deferred reads");
                transfers.close();
                closing = true;
                check(!oldFiles.close().isDone(), "cleanup waits for old readers");
                reopen();
                check(scope.equals(files.scope), "world scope remains stable");
                Peer replacement = addPeer();
                upload(replacement, model);
                check(Files.exists(replacement.content.path) && !oldPackage.getParent().equals(replacement.content.path.getParent()),
                        "reopened generation owns a separate package directory");
                releaseWorkers.countDown();
                check(oldFiles.close().get(5, TimeUnit.SECONDS), "old directory swept after workers finish");
                check(!Files.exists(oldPackage.getParent()) && Files.exists(replacement.content.path), "old cleanup leaves new publication usable");
                withdraw(replacement);
                await(() -> files.reservedBytes() == 0);
            } finally {
                releaseWorkers.countDown();
                if (closing) check(oldFiles.close().get(5, TimeUnit.SECONDS), "old generation cleaned");
            }
        }

        void storageAndUpload(int cycle) throws Exception {
            // Three raw textures stay within 16 Mi pixels and cross the former packed cap.
            Model large = pack(1000 + cycle, 2048, 2048, 2048, 32);
            check(large.bytes().length > 32 * BYTES_PER_MB, "fixture exceeds the former 32 MiB packed cap");
            Peer owner = addPeer();
            upload(owner, large);
            check(transfers.ioStats().stagedValidations() == 1, "upload above 32 MiB validates from disk");
            check(Files.size(owner.content.path) == large.bytes().length, "staged file has exact length");
            Path packagePath = owner.content.path;
            withdraw(owner);
            await(() -> !Files.exists(packagePath));

            // A reservation releases its charge only after asynchronous deletion completes.
            var reservations = new ArrayList<Path>();
            await(() -> {
                while (reservations.size() < 8) {
                    Path path = files.reservePackage(WORLD_STORAGE_BYTES / 8);
                    if (path == null) return false;
                    reservations.add(path);
                }
                return true;
            });
            check(files.reservedBytes() == WORLD_STORAGE_BYTES && files.reservePackage(1) == null,
                    "256 MiB disk reservation cap");
            reservations.forEach(files::releasePackage);
            await(() -> files.reservedBytes() == 0);
            checkDeleteRetry();
            cancelStaged(large);

            Model small = pack(2000 + cycle, 1024, 1023);
            var pending = new ArrayList<Peer>();
            for (int i = 0; i < 32; i++) {
                Peer peer = addPeer();
                offer(peer, small);
                check(peer.upload != null, "upload admission under stage pressure");
                pending.add(peer);
            }
            check(transfers.ioStats().peakBufferedUploadBytes() <= MEMORY_BUDGET, "16 MiB world upload buffer");
            check(pending.getFirst().upload.memoryBytes != 0 && pending.getLast().upload.memoryBytes == 0,
                    "spill to disk beyond upload buffer budget");
            Peer overflow = addPeer();
            offer(overflow, small);
            check(replies.get(overflow).remove().equals(new UploadResult(1, false, "busy")), "global upload cap");
            for (Peer uploader : pending) transfers.stopUpload(uploader, null);
            check(transfers.ioStats().bufferedUploadBytes() == 0, "canceled upload memory reclaimed");
            await(() -> files.reservedBytes() == 0);
            System.out.printf("cycle=%d stagedBytes=%d peakUploadBuffer=%d reservedLimit=%d%n",
                    cycle, large.bytes().length, transfers.ioStats().peakBufferedUploadBytes(), WORLD_STORAGE_BYTES);
        }

        void checkDeleteRetry() throws Exception {
            Path obstruction = files.reservePackage(123);
            check(obstruction != null, "delete retry fixture reservation");
            Files.createDirectory(obstruction);
            Path child = Files.createFile(obstruction.resolve("owned-test-obstruction"));
            try {
                files.releasePackage(obstruction);
                files.retryDeletes(now);
                holdWorkers(true).countDown();
                files.drainCompletions();
                check(files.reservedBytes() == 123, "failed deletion retains the storage charge");
                Files.delete(child);
                files.retryDeletes(now);
                holdWorkers(true).countDown();
                files.drainCompletions();
                check(files.reservedBytes() == 123 && Files.exists(obstruction), "delete retry waits for backoff");
                now += 5 * SECOND;
                await(() -> files.reservedBytes() == 0);
                check(!Files.exists(obstruction), "successful retry frees the charge and disk path");
            } finally {
                Files.deleteIfExists(child);
                Files.deleteIfExists(obstruction);
            }
        }

        void cancelStaged(Model model) throws Exception {
            var releaseWriters = holdWorkers(true);
            try {
                Peer owner = addPeer();
                offer(owner, model);
                Path reserved = owner.upload.path;
                var permit = (UploadPermit) replies.get(owner).remove();
                sendUploadParts(owner, model, permit, 0);
                check(owner.upload.working, "one staged window queued after receiving normal data");
                setUploadPolicy(false, POLICY_MAX_BYTES);
                transfers.tick(now);
                check(replies.get(owner).remove().equals(new UploadResult(owner.intent, false, "uploads_disabled")),
                        "disabled uploads stop a queued transfer");
                check(!Files.exists(reserved) && files.reservedBytes() == model.bytes().length,
                        "canceled window retains its disk reservation until the worker returns");
                releaseWriters.countDown();
                await(() -> !transfers.hasActiveTransfers() && files.reservedBytes() == 0);
                check(!Files.exists(reserved) && replies.get(owner).isEmpty(), "no new file or stale permit after cancel");
            } finally {
                limits = PRESSURE_LIMITS;
                releaseWriters.countDown();
            }
        }

        CountDownLatch holdWorkers(boolean writers) throws InterruptedException {
            var started = new CountDownLatch(2);
            var release = new CountDownLatch(1);
            try {
                for (int i = 0; i < 2; i++) {
                    Runnable gate = () -> {
                        started.countDown();
                        try {
                            check(release.await(10, TimeUnit.SECONDS), "worker gate released");
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    };
                    check(writers ? files.writeAsync(gate) : files.readAsync(gate), "worker gate submitted");
                }
                check(started.await(5, TimeUnit.SECONDS), "both worker threads reached the gate");
                return release;
            } catch (InterruptedException | RuntimeException | Error failure) {
                release.countDown();
                throw failure;
            }
        }

        void upload(Peer peer, Model model) throws Exception {
            offer(peer, model);
            var inbox = replies.get(peer);
            int offset = 0;
            while (offset < model.bytes().length) {
                await(() -> !inbox.isEmpty());
                if (!(inbox.remove() instanceof UploadPermit permit)) throw new AssertionError("upload permit expected");
                offset = sendUploadParts(peer, model, permit, offset);
            }
            await(() -> !inbox.isEmpty());
            check(inbox.remove().equals(new UploadResult(peer.intent, true, "published")), "fixture upload published");
        }

        int sendUploadParts(Peer peer, Model model, UploadPermit permit, int offset) {
            int expectedWindow = Math.min(limits.uploadWindow(), Math.ceilDiv(model.bytes().length - offset, CHUNK_BYTES));
            check(permit.equals(new UploadPermit(peer.intent, offset, expectedWindow)),
                    "contiguous grant at offset " + offset + " has expected credit " + expectedWindow + ": " + permit);
            for (int i = 0; i < permit.window(); i++) {
                int end = Math.min(offset + CHUNK_BYTES, model.bytes().length);
                transfers.uploadPart(peer, new UploadPart(peer.intent, offset,
                        Arrays.copyOfRange(model.bytes(), offset, end)), now);
                offset = end;
                if (i + 1 < permit.window()) check(replies.get(peer).isEmpty(), "no next grant before credit is used");
            }
            return offset;
        }

        void offer(Peer peer, Model model) {
            var descriptor = model.descriptor();
            offer(peer, descriptor.sha256(), descriptor.packedBytes(), descriptor.unpackedBytes());
        }

        void offer(Peer peer, String sha256, int packedBytes, int unpackedBytes) {
            peer.mode = Mode.PUBLIC;
            peer.intent = 1;
            peer.offerAllowed = true;
            transfers.offer(peer, new Offer(peer.intent, "fixture", sha256, packedBytes, unpackedBytes, "skin0"), now);
        }

        void withdraw(Peer owner) {
            transfers.cancelTarget(owner.id, "stale");
            transfers.release(owner.content);
            owner.content = null;
            owner.revision++;
        }

        void setUploadPolicy(boolean enabled, int maxBytes) {
            limits = new Limits(enabled, maxBytes, limits.uploadsGlobal(), limits.uploadWindow(),
                    limits.pullsPerClient(), limits.pullsGlobal());
        }

        void uploadThreshold() throws Exception {
            Model model = pack(10_000, 256, 220);
            int bytes = model.bytes().length;
            String sha256 = model.descriptor().sha256();
            int absoluteBytes = 256 << 20;
            Peer owner = addPeer();
            var inbox = replies.get(owner);
            try {
                setUploadPolicy(false, POLICY_MAX_BYTES);
                offer(owner, model);
                checkRejectedOffer(owner, "uploads_disabled");

                setUploadPolicy(true, bytes - 1);
                offer(owner, model);
                checkRejectedOffer(owner, "size_limit");
                setUploadPolicy(true, bytes);
                upload(owner, model);
                check(owner.content.descriptor.equals(model.descriptor()), "equal to the cap is accepted and validated");
                withdraw(owner);
                await(() -> files.reservedBytes() == 0);

                // Large declarations exercise admission without sending or validating a body.
                setUploadPolicy(true, POLICY_MAX_BYTES);
                checkDeclaredAdmission(owner, sha256, POLICY_MAX_BYTES, absoluteBytes);
                transfers.stopUpload(owner, null);
                await(() -> files.reservedBytes() == 0);
                offer(owner, sha256, POLICY_MAX_BYTES + 1, absoluteBytes);
                checkRejectedOffer(owner, "size_limit");

                setUploadPolicy(true, 0);
                offer(owner, sha256, absoluteBytes + 1, absoluteBytes);
                checkRejectedOffer(owner, "size_limit");
                checkDeclaredAdmission(owner, sha256, POLICY_MAX_BYTES + 1, absoluteBytes + 1);
                transfers.stopUpload(owner, null);
                await(() -> files.reservedBytes() == 0);
                checkDeclaredAdmission(owner, sha256, absoluteBytes, absoluteBytes);

                setUploadPolicy(true, POLICY_MAX_BYTES);
                transfers.tick(now);
                check(owner.upload == null && inbox.remove().equals(new UploadResult(1, false, "size_limit")),
                        "lowering the configured cap cancels an active oversized upload");
                transfers.uploadPart(owner, new UploadPart(1, 0, new byte[CHUNK_BYTES]), now);
                await(() -> files.reservedBytes() == 0);
                check(inbox.isEmpty() && owner.content == null, "canceled upload cannot resume or publish");
            } finally {
                transfers.stopUpload(owner, null);
                limits = PRESSURE_LIMITS;
            }
        }

        void checkRejectedOffer(Peer owner, String status) {
            check(replies.get(owner).remove().equals(new UploadResult(owner.intent, false, status)),
                    "rejected offer reports " + status);
            check(owner.upload == null && files.reservedBytes() == 0, "rejected offer reserves no storage");
        }

        void checkDeclaredAdmission(Peer owner, String sha256, int packedBytes, int unpackedBytes) {
            offer(owner, sha256, packedBytes, unpackedBytes);
            check(replies.get(owner).remove().equals(new UploadPermit(owner.intent, 0, limits.uploadWindow())),
                    "declared " + packedBytes + " bytes admitted");
            check(owner.upload != null && owner.upload.memoryBytes == 0 && !Files.exists(owner.upload.path)
                            && files.reservedBytes() == packedBytes,
                    "pending declared-size admission only reserves disk quota");
        }

        void concurrentAdmission() throws Exception {
            limits = new Limits(true, POLICY_MAX_BYTES, 3, 8, 3, 4);
            var publishers = new ArrayList<Peer>();
            var pending = new ArrayList<Peer>();
            try {
                Model model = pack(10_010, 32, 32);
                for (int i = 0; i < 3; i++) {
                    Peer uploader = addPeer();
                    pending.add(uploader);
                    offer(uploader, model);
                    check(uploader.upload != null && replies.get(uploader).remove() instanceof UploadPermit,
                            "configured upload slot is available");
                }
                Peer overflow = addPeer();
                pending.add(overflow);
                offer(overflow, model);
                check(overflow.upload == null && replies.get(overflow).remove().equals(new UploadResult(1, false, "busy")),
                        "non-default global upload cap rejects the fourth concurrent offer");
                transfers.stopUpload(pending.getFirst(), null);
                offer(overflow, model);
                check(overflow.upload != null && replies.get(overflow).remove() instanceof UploadPermit,
                        "canceling an upload frees a slot under the configured limit");
                pending.forEach(peer -> transfers.stopUpload(peer, null));
                await(() -> files.reservedBytes() == 0);

                for (int i = 0; i < 4; i++) {
                    Peer owner = addPeer();
                    upload(owner, pack(10_020 + i, 32, 32));
                    publishers.add(owner);
                }
                Peer viewer = addPeer();
                Peer other = addPeer();
                for (int i = 0; i < 4; i++) {
                    Peer owner = publishers.get(i);
                    transfers.pull(viewer, new Pull(i + 1, owner.id, owner.revision), now);
                }
                check(viewer.activeDownloads == 3 && replies.get(viewer).remove().equals(new PullFailed(4, "busy")),
                        "non-default per-client pull cap admits three distinct bodies and rejects the fourth");
                Peer last = publishers.getLast();
                transfers.pull(other, new Pull(1, last.id, last.revision), now);
                check(other.activeDownloads == 1, "final global pull slot is available");
                Peer third = addPeer();
                transfers.pull(third, new Pull(1, last.id, last.revision), now);
                check(third.activeDownloads == 0 && replies.get(third).remove().equals(new PullFailed(1, "busy")),
                        "non-default global pull cap rejects the fifth concurrent pull");
                transfers.cancel(other, new CancelPull(1));
                transfers.pull(third, new Pull(2, last.id, last.revision), now);
                check(other.activeDownloads == 0 && third.activeDownloads == 1,
                        "canceling a pull frees a slot under the configured limit");
            } finally {
                pending.forEach(peer -> transfers.stopUpload(peer, null));
                publishers.forEach(this::withdraw);
                limits = PRESSURE_LIMITS;
                await(() -> files.reservedBytes() == 0);
            }
        }

        void uploadCredits() throws Exception {
            Model model = pack(10_030, 256, 220);
            check(model.bytes().length > 8 * CHUNK_BYTES, "fixture needs a second grant at every tested window");
            try {
                for (int window = 1; window <= 8; window++) {
                    limits = new Limits(true, POLICY_MAX_BYTES, 3, window, 3, 4);
                    Peer peer = addPeer();
                    upload(peer, model);
                    withdraw(peer);
                }
                await(() -> files.reservedBytes() == 0);
            } finally {
                limits = PRESSURE_LIMITS;
            }
        }

        void partialSavedIndex() throws Exception {
            var body = pack(10_001, 32, 32);
            Path staging = files.reservePackage(body.bytes().length);
            Files.write(staging, body.bytes());
            Path savedBody = files.preservePackage(staging);
            UUID first = new UUID(1, 1);
            UUID second = new UUID(1, 2);
            var record = new ShowcaseSavedLooks.Entry("fixture", "skin0", files.preservedId(savedBody), body.descriptor());
            check(files.saved.put(first, record) && files.saved.put(second, record), "two saved owners share a body");
            Path secondIndex = files.saved.directory.resolve(second + ".json");
            byte[] entry = Files.readAllBytes(secondIndex);
            transfers.close();
            check(files.close().get(5, TimeUnit.SECONDS), "shared body outlasts the session");
            Files.writeString(secondIndex, "{");
            reopen();
            check(!files.saved.complete() && files.saved.get(second) == null, "recovery observes an incomplete owner index");
            check(!files.saved.put(second, record) && Files.readString(secondIndex).equals("{"),
                    "an incomplete index cannot silently overwrite an unreadable appearance");
            check(!files.saved.remove(second) && Files.readString(secondIndex).equals("{"),
                    "a withdrawal cannot delete an unreadable record on startup");
            check(files.saved.remove(first), "first owner withdraws despite incomplete recovery");
            transfers.retireSaved(record);
            check(files.retained(savedBody) && Files.isRegularFile(savedBody), "unknown owner pins the existing shared body");
            transfers.close();
            check(files.close().get(5, TimeUnit.SECONDS), "partial index leaves the possible live body intact");
            Files.write(secondIndex, entry);
            reopen();
            check(files.saved.complete() && record.equals(files.saved.get(second)), "second owner's record is readable again");
            var restored = new java.util.concurrent.CompletableFuture<ShowcaseTransfers.SavedRestore>();
            transfers.restoreSaved(record, restored::complete);
            await(restored::isDone);
            var result = restored.get();
            check(!result.codecUnavailable() && result.content() != null && result.content().descriptor.equals(body.descriptor()),
                    "retained body validates on recovery");
            check(files.saved.remove(second), "second owner withdraws");
            transfers.retireSaved(record);
            await(() -> files.reservedBytes() == 0);
            check(!Files.exists(savedBody), "complete index allows reclaiming the last body");
            System.out.println("Shared saved appearance survived incomplete index recovery and retired after both owners withdrew.");
        }

        void incompleteWorldUpgrade() throws Exception {
            var model = pack(10_116, 16, 16);
            Path staging = files.reservePackage(model.bytes().length);
            Files.write(staging, model.bytes());
            Path body = files.preservePackage(staging);
            UUID player = UUID.randomUUID(), neighbour = UUID.randomUUID();
            var record = new ShowcaseSavedLooks.Entry("fixture", "skin0", files.preservedId(body), model.descriptor());
            var directory = new ShowcaseSavedLooks.Entry("server-model", "skin0", null, null);
            check(files.saved.put(player, record) && files.saved.put(neighbour, directory), "two independent records");
            var root = files.saved.directory.getParent();
            var scope = root.resolve("server-scope");
            String identity = files.scope.toString();
            transfers.close();
            check(files.close().get(5, TimeUnit.SECONDS), "before upgrade");
            Files.delete(scope);
            for (int pass = 0; pass < 2; pass++) {
                if (pass == 1) Files.writeString(scope, "broken");
                try {
                    var unexpected = ShowcaseFiles.open(world);
                    unexpected.close().get(5, TimeUnit.SECONDS);
                    throw new AssertionError("An incomplete migration must never silently mint a different identity");
                } catch (java.io.IOException expected) {
                    check(pass == 0 ? Files.notExists(scope) : Files.readString(scope).equals("broken"), "preserved invalid scope");
                    check(Arrays.equals(Files.readAllBytes(body), model.bytes()), "did not touch saved bodies");
                }
            }
            Files.writeString(scope, identity + "\r\n");
            for (int pass = 0; pass < 3; pass++) {
                if (pass == 0) Files.delete(body);
                else if (pass == 1) Files.write(body, Arrays.copyOf(model.bytes(), 11));
                else Files.write(body, model.bytes());
                reopen();
                check(files.scope.toString().equals(identity) && files.saved.get(neighbour).equals(directory)
                        && files.saved.get(player).equals(record), "reloaded scope, unaffected player and damaged reference");
                var checked = new CompletableFuture<ShowcaseTransfers.SavedRestore>();
                transfers.restoreSaved(record, checked::complete);
                await(checked::isDone);
                check((checked.get().content() != null) == (pass == 2), "only complete approved bodies are restored");
                if (pass == 2) break;
                transfers.close();
                check(files.close().get(5, TimeUnit.SECONDS), "after failed restore");
                check(pass == 0 ? Files.notExists(body) : Files.size(body) == 11, "failed restores leave files alone");
            }
            check(files.saved.remove(neighbour) && files.saved.remove(player), "remove test records");
            transfers.retireSaved(record);
            await(() -> files.reservedBytes() == 0);
            System.out.println("World upgrade passed: missing and invalid scope protected, CRLF accepted, absent/truncated body isolated, repaired body restored.");
        }

        void damagedMotion() throws Exception {
            var path = files.saved.directory.resolve("motion.json");
            var key = new ShowcaseMotionStore.Scope(UUID.randomUUID(), false, new ShowcaseMotionStore.Body("", "a".repeat(64)));
            var store = new ShowcaseMotionStore(files.saved.directory, true);
            var values = Map.of("v.outfit", 4f);
            store.captureValues(key, Map.of(), values, values);
            store.flush();
            var clean = Files.readString(path);
            var partial = clean.replace("\"drafts\":[", "\"drafts\":[null,");
            String row = clean.substring(clean.indexOf('[') + 1, clean.lastIndexOf(']'));
            for (var damaged : List.of("{", "{\"version\":2,\"drafts\":[]}", partial,
                    clean.replace("\"version\":1", "\"version\":1.5"),
                    clean.replace("\"version\":1", "\"version\":4294967297"),
                    clean.replace("\"locked\":false", "\"locked\":\"?\""),
                    clean.replace(row, row + "," + row))) {
                check(!damaged.equals(clean), "damaged motion test must change the fixture");
                Files.writeString(path, damaged);
                var reopened = new ShowcaseMotionStore(files.saved.directory, true);
                check(!damaged.equals(partial) || reopened.restore(key, 1, true).values().equals(values),
                        "a bad row must not hide valid motion drafts");
                reopened.captureLock(key, true);
                reopened.flush();
                check(Files.readString(path).equals(damaged), "never overwrite unreadable or newer motion state " + damaged);
            }
            Files.writeString(path, clean);
            var repaired = new ShowcaseMotionStore(files.saved.directory, true);
            repaired.captureLock(key, true);
            repaired.flush();
            var actual = new ShowcaseMotionStore(files.saved.directory, true).restore(key, 1, true);
            check(actual.locked() && actual.values().equals(values), "writes resume on a repaired motion file");
            Files.delete(path);
            System.out.println("Motion upgrade passed: bad JSON, unknown version and partial drafts preserved; repaired data writable.");
        }

        void damagedFields() throws Exception {
            var folder = files.saved.directory;
            UUID id = UUID.randomUUID();
            var path = folder.resolve(id + ".json");
            var neighbour = UUID.randomUUID();
            var good = new ShowcaseSavedLooks.Entry("directory", "skin", null, null);
            check(files.saved.put(neighbour, good), "valid neighbouring record");
            var example = "{\"model\":\"directory\",\"texture\":\"skin\"}";
            var badTypes = List.of(example.replace("\"directory\"", "true"), example.replace("\"skin\"", "0"),
                    example.replace("}", ",\"carpetBot\":\"no\"}"),
                    example.replace("}", ",\"blob\":\"" + UUID.randomUUID() + "\",\"body\":{\"sha256\":\""
                            + "a".repeat(64) + "\",\"packedBytes\":4294967311,\"unpackedBytes\":30}}"));
            for (String invalid : badTypes) {
                Files.writeString(path, invalid);
                var index = new ShowcaseSavedLooks(folder.getParent());
                check(!index.complete() && index.get(id) == null && good.equals(index.get(neighbour)),
                        "corrupt metadata must not be coerced into a valid appearance");
                check(!index.put(id, good) && !index.remove(id) && Files.readString(path).equals(invalid),
                        "withdrawal and editing cannot replace a damaged record");
            }
            Files.delete(path);
            var maidPath = folder.resolve("maid-" + id + ".json");
            check(!files.saved.putMaid(id, good) && !files.saved.putMaid(id, good.forBot()) && Files.notExists(maidPath),
                    "controlled records require an explicit mode on write");
            for (boolean bot : new boolean[]{false, true}) {
                var controlled = bot ? good.forBot() : good;
                for (String choice : List.of("", "\"PRIVATE\"", "null", "true", "1")) {
                    String badMode = example.replace("}", (bot ? ",\"carpetBot\":true" : "")
                            + (choice.isEmpty() ? "" : ",\"maidMode\":" + choice) + "}");
                    Files.writeString(maidPath, badMode);
                    var index = new ShowcaseSavedLooks(folder.getParent());
                    check(!index.complete() && index.maidSnapshot(id) == null && good.equals(index.get(neighbour))
                            && !index.putMaid(id, controlled.withMaidMode(Mode.PUBLIC)) && !index.removeMaid(id)
                            && Files.readString(maidPath).equals(badMode), "unknown visibility must not default to public");
                }
                Files.delete(maidPath);
                for (Mode mode : Mode.values()) {
                    var chosen = controlled.withMaidMode(mode);
                    check(files.saved.putMaid(id, chosen), "persist explicit controlled mode");
                    var index = new ShowcaseSavedLooks(folder.getParent());
                    check(index.complete() && index.maidSnapshot(id).entry().equals(chosen)
                            && files.saved.removeMaid(id), "explicit controlled modes survive a reopen");
                }
            }
            System.out.println("Controlled visibility passed: missing and invalid modes isolated, explicit maid and bot choices retained");
            var backup = folder.resolve("backup.json");
            Files.writeString(backup, "{}");
            check(new ShowcaseSavedLooks(folder.getParent()).complete(), "unrelated metadata must not block body reclamation");
            Files.writeString(backup, "{\"blob\":\"" + id + "\"}");
            check(!new ShowcaseSavedLooks(folder.getParent()).complete(), "renamed JSON can own a body");
            Files.delete(backup);
            check(files.saved.remove(neighbour), "test record removed");
            System.out.println("Saved record types passed: invalid strings, visibility, flag and body sizes isolated, neighbouring data preserved.");
        }

        void savedDeleteDuringReopen() throws Exception {
            Path staging = files.reservePackage(32);
            Files.write(staging, new byte[32]);
            Path savedBody = files.preservePackage(staging);
            ShowcaseFiles previous = files;
            CountDownLatch releaseWorkers = holdWorkers(true);
            try {
                previous.releasePackage(savedBody);
                previous.retryDeletes(now);
                transfers.close();
                check(!previous.close().isDone(), "old cleanup waits for queued saved-body deletion");
                // Recovery cannot establish ownership while this appearance record is unreadable.
                Path incompleteRecord = previous.saved.directory.resolve(new UUID(8, 1) + ".json");
                Files.writeString(incompleteRecord, "{");
                reopen();
                check(!files.saved.complete() && files.retained(savedBody), "new session protects recovered body");
                releaseWorkers.countDown();
                check(previous.close().get(5, TimeUnit.SECONDS), "old session cleanup completed");
                check(Files.isRegularFile(savedBody) && files.reservedBytes() == 32,
                        "closing generation cannot delete a body retained by new recovery");
                Path renamed = incompleteRecord.resolveSibling(incompleteRecord.getFileName() + ".BACKUP.JSON");
                Files.move(incompleteRecord, renamed);
                transfers.close();
                check(files.close().get(5, TimeUnit.SECONDS), "recovery session closed");
                reopen();
                check(!files.saved.complete() && files.retained(savedBody) && Files.isRegularFile(savedBody),
                        "renamed JSON cannot silently orphan and delete a shared body");
                Files.delete(renamed);
                transfers.close();
                check(files.close().get(5, TimeUnit.SECONDS), "renamed record session closed");
                reopen();
                await(() -> files.reservedBytes() == 0);
                check(!Files.exists(savedBody), "complete recovery retires the unreferenced body");
            } finally {
                releaseWorkers.countDown();
            }
        }

        void savedBodyLifecycle() throws Exception {
            Peer owner = addPeer(), viewer = addPeer();
            owner.kind = Kind.CUSTOM;
            var model = pack(82, 2049, 1);
            upload(owner, model);
            owner.content.path = files.preservePackage(owner.content.path);
            var blob = files.preservedId(owner.content.path);
            var entry = new ShowcaseSavedLooks.Entry("fixture", "skin0", blob, model.descriptor());
            check(files.saved.put(owner.id, entry) && files.saved.putMaid(owner.id, entry.withMaidMode(Mode.PUBLIC).forBot()),
                    "human and controlled records can share a body and UUID");
            check(files.saved.putPlayerTexture(owner.id, files.saved.snapshot(owner.id), "new"), "change texture");
            check(files.saved.put(owner.id, new ShowcaseSavedLooks.Entry("other", "skin0", null, null))
                    && files.saved.references(blob), "switching one owner keeps the shared body");
            check(files.saved.remove(owner.id), "remove directory look");
            withdraw(owner);
            transfers.close();
            check(files.close().get(5, TimeUnit.SECONDS), "close before cold pull");
            reopen();
            var snapshot = files.saved.maidSnapshot(owner.id);
            check(files.saved.references(blob), "saved references restored on reopen");
            var inbox = replies.get(viewer);
            transfers.pull(viewer, new Pull(1, owner.id, snapshot.revision(), 0, true), now);
            await(() -> {
                transfers.tick(now);
                return !inbox.isEmpty();
            });
            check(inbox.remove() instanceof PullPart part && Arrays.equals(part.bytes(), model.bytes()),
                    "cold saved body transmitted unchanged");
            transfers.ack(viewer, new PullAck(1, model.bytes().length), now);
            check(viewer.activeDownloads == 0 && files.saved.removeMaid(owner.id) && !files.saved.references(blob),
                    "last saved reference retired");
            transfers.retireSaved(snapshot.entry());
            await(() -> files.reservedBytes() == 0);
            var dense = new RawYsmModel();
            dense.mainEntity.mainModel = new RawGeometry();
            var skin = new RawTexture();
            skin.name = dense.properties.defaultTexture = "skin0";
            skin.width = skin.height = 1;
            skin.imageFormat = -1;
            skin.data = new byte[4];
            dense.mainEntity.textures.put(skin.name, skin);
            var file = new RawYsmModel.RawAnimationFile();
            var animation = new RawYsmModel.RawAnimation();
            animation.name = "dense";
            var track = new RawYsmModel.RawBoneAnimation();
            track.boneName = "head";
            track.rotation = java.util.Collections.nCopies(530_000, new RawYsmModel.RawKeyframe(new Object[]{0f,0f,0f}, null));
            animation.boneAnimations.add(track);
            file.animations.put(animation.name, animation);
            dense.mainEntity.animationFiles.put("main", file);
            var current = packModel(dense);
            upload(owner, current);
            upload(viewer, current);
            check(owner.content == viewer.content && owner.content.references == 2, "dense uploads share verified content");
            withdraw(viewer);
            withdraw(owner);
            await(() -> files.reservedBytes() == 0);
            System.out.println("Saved LOOK v5 cold pull, reference counts and dense upload reuse passed.");
        }

        void sharedAfterRestart() throws Exception {
            Model model = pack(10_100, 256, 220);
            Peer first = addPeer();
            upload(first, model);
            Path kept = files.preservePackage(first.content.path);
            first.content.path = kept;
            var entry = new ShowcaseSavedLooks.Entry("fixture", "skin0", files.preservedId(kept), model.descriptor());
            check(files.saved.put(first.id, entry), "first account keeps the verified body");
            withdraw(first);
            transfers.close();
            check(files.close().get(5, TimeUnit.SECONDS), "original generation cleaned");
            reopen();
            check(files.reservedBytes() == model.bytes().length && Files.isRegularFile(kept), "startup charged the saved body");

            // Fill the accounted quota without writing filler data. Neither a restore nor an
            // inspection has populated the in-memory content map in the new generation.
            Path filler = files.reservePackage((256 << 20) - model.bytes().length);
            check(filler != null, "filler reservation");
            Peer second = addPeer();
            upload(second, model);
            check(second.content.path.equals(kept), "a different account reuses the cold durable body with no free quota");
            check(files.saved.put(second.id, entry), "second account owns the same body");
            check(files.saved.remove(first.id), "first account withdraws its record");
            transfers.retireSaved(entry);
            check(Files.isRegularFile(kept), "the other account still pins the body");
            files.releasePackage(filler);
            await(() -> files.reservedBytes() == model.bytes().length);
            Peer third = addPeer();
            upload(third, pack(10_101, 32, 32));
            withdraw(third);
            check(files.saved.remove(second.id), "second account withdraws its record");
            transfers.retireSaved(entry);
            withdraw(second);
            await(() -> files.reservedBytes() == 0);
            check(Files.notExists(kept), "only the last owner's withdrawal retires the shared body");
            System.out.println("Cold restart reused a verified shared body at full quota; a distinct upload then completed.");
        }

        void inactivePlayerLooks() throws Exception {
            UUID owner = new UUID(3, 1);
            UUID maid = new UUID(3, 2);
            UUID noActivity = new UUID(3, 3);
            var body = pack(10_201, 32, 32);
            Path staging = files.reservePackage(body.bytes().length);
            Files.write(staging, body.bytes());
            Path savedBody = files.preservePackage(staging);
            var entry = new ShowcaseSavedLooks.Entry("fixture", "skin0", files.preservedId(savedBody), body.descriptor());
            check(files.saved.put(owner, entry) && files.saved.putMaid(maid, entry.withMaidMode(Mode.PUBLIC)),
                    "save player and shared maid appearance");
            var snapshot = files.saved.snapshot(owner);
            long initial = snapshot.lastOnlineMillis();
            long seen = initial + 1_000;
            long interval = TimeUnit.DAYS.toMillis(DEFAULT_PUBLIC_LOOK_EXPIRY_DAYS);
            check(files.saved.touchPlayer(owner, seen), "record latest activity");
            check(files.saved.snapshot(owner) == snapshot, "presence updates do not invalidate appearance revisions or inspections");
            check(files.saved.touchPlayer(owner, initial) && snapshot.lastOnlineMillis() == seen, "activity does not move backwards");
            check(!snapshot.expired(seen + interval - 1, DEFAULT_PUBLIC_LOOK_EXPIRY_DAYS)
                            && snapshot.expired(seen + interval, DEFAULT_PUBLIC_LOOK_EXPIRY_DAYS)
                            && !snapshot.expired(Long.MAX_VALUE, 0), "exact expiry boundary and permanent mode");
            check(files.saved.putPlayerTexture(owner, snapshot, "skin1")
                    && files.saved.snapshot(owner).lastOnlineMillis() == seen, "texture edits preserve recorded activity");
            Path ownerRecord = files.saved.directory.resolve(owner + ".json");
            Files.delete(ownerRecord);
            Files.createDirectory(ownerRecord);
            long latest = seen + interval + 1;
            check(!files.saved.touchPlayer(owner, latest) && !files.saved.flushPlayerActivity(owner),
                    "fixture obstructs the atomic activity write and retry");
            check(files.saved.snapshot(owner).lastOnlineMillis() == latest
                    && !files.saved.snapshot(owner).expired(latest + 2 * interval, DEFAULT_PUBLIC_LOOK_EXPIRY_DAYS),
                    "known recent activity cannot be lost to expiry while persistence fails");
            Files.delete(ownerRecord);
            check(files.saved.flushPlayerActivity(owner), "activity persists after the obstruction is removed");
            Files.writeString(files.saved.directory.resolve(noActivity + ".json"), "{\"model\":\"fixture\",\"texture\":\"skin0\"}");
            transfers.close();
            check(files.close().get(5, TimeUnit.SECONDS), "expiry fixture survives restart");
            reopen();
            check(files.saved.snapshot(owner).lastOnlineMillis() == latest, "latest activity timestamp survives restart");
            check(files.saved.snapshot(noActivity).lastOnlineMillis() == 0
                    && !files.saved.snapshot(noActivity).expired(Long.MAX_VALUE, 1), "missing activity is not evidence of expiry");
            check(files.saved.touchPlayer(noActivity, seen) && !files.saved.snapshot(noActivity).expired(seen + interval - 1, 14),
                    "first observed activity starts a full grace interval");
            check(files.saved.maidSnapshot(maid).lastOnlineMillis() == 0, "maid records do not inherit player expiry");
            var playerLook = files.saved.get(owner);
            check(files.saved.remove(owner), "expire just the player record");
            transfers.retireSaved(playerLook);
            check(files.retained(savedBody) && Files.isRegularFile(savedBody), "shared body is retained for the maid");
            check(files.saved.remove(noActivity) && files.saved.removeMaid(maid), "clean up test fixture records");
            transfers.retireSaved(entry);
            await(() -> files.reservedBytes() == 0);
            check(Files.notExists(savedBody), "unreferenced body retires through existing transfer cleanup");
            System.out.println("Showcase offline expiry passed: missing timestamp, exact boundary, restart, permanent and maid sharing");
        }

        void deadMaidLooks() throws Exception {
            UUID owner = new UUID(4, 1), dead = new UUID(4, 2), alive = new UUID(4, 3), revived = new UUID(4, 4);
            var model = pack(10_202, 32, 32);
            Path staging = files.reservePackage(model.bytes().length);
            Files.write(staging, model.bytes());
            Path body = files.preservePackage(staging);
            var entry = new ShowcaseSavedLooks.Entry("fixture", "skin0", files.preservedId(body), model.descriptor());
            var shared = entry.withMaidMode(Mode.PUBLIC);
            check(files.saved.put(owner, entry) && files.saved.putMaid(dead, shared) && files.saved.putMaid(alive, shared),
                    "player and both maids share a saved body");
            long deathTime = 1_800_000_000_000L, due = deathTime + TimeUnit.DAYS.toMillis(1);
            var death = files.saved.recordMaidDeath(dead, owner, deathTime);
            check(death != null && files.saved.recordMaidDeath(dead, owner, deathTime + 500) == death,
                    "repeated death observations cannot reset the clock or proof");
            check(files.saved.expiredMaids(due - 1, 1).isEmpty()
                            && files.saved.expiredMaids(due, 1).equals(List.of(death))
                            && files.saved.expiredMaids(due, 0).isEmpty(),
                    "only the dead maid expires at exactly 24 hours; zero is permanent");
            transfers.close();
            check(files.close().get(5, TimeUnit.SECONDS), "persist death fixture before restart");
            reopen();
            var loaded = files.saved.maidDeath(dead);
            check(death.equals(loaded) && files.saved.maidDeath(alive) == null, "death proof and clock survived restart");
            check(loaded.acceptsRecovery(dead, owner, death.recovery())
                            && !loaded.acceptsRecovery(alive, owner, death.recovery())
                            && !loaded.acceptsRecovery(dead, alive, death.recovery())
                            && !loaded.acceptsRecovery(dead, owner, death.token())
                            && !loaded.acceptsRecovery(dead, owner, null)
                            && !new ShowcaseSavedLooks.MaidDeath(dead, owner, death.token(), deathTime, null)
                                    .acceptsRecovery(dead, owner, death.recovery()),
                    "a region retry needs the same maid, owner and a separate current world proof");
            var pending = files.saved.maidSnapshot(dead);
            check(pending.awaitingMaidRevival() && !files.saved.maidSnapshot(alive).awaitingMaidRevival(),
                    "only the death-marked appearance is pending");
            check(!files.saved.putMaid(dead, entry.withMaidMode(Mode.LOCAL))
                            && !files.saved.putMaidTexture(dead, pending, entry.model(), "other"),
                    "mode and texture edits cannot consume the death marker");
            Path record = files.saved.directory.resolve("maid-" + dead + ".json");
            Path heldRecord = record.resolveSibling("held-maid-record.tmp");
            Files.move(record, heldRecord);
            Files.createDirectory(record);
            Path occupied = Files.createFile(record.resolve("occupied"));
            try {
                check(!files.saved.reviveMaid(loaded, dead) && !files.saved.reviveMaid(loaded, revived)
                                && files.saved.maidSnapshot(dead) == pending && files.saved.maidSnapshot(revived) == null
                                && Files.isDirectory(record),
                        "a non-record cannot be overwritten or moved during revival");
            } finally {
                Files.delete(occupied);
                Files.delete(record);
                Files.move(heldRecord, record);
            }
            Files.move(record, heldRecord);
            try {
                String replacement = "{\"model\":\"replacement\",\"texture\":\"skin0\",\"maidMode\":\"PUBLIC\"}";
                Files.writeString(record, replacement);
                check(!files.saved.reviveMaid(loaded, revived) && !files.saved.expireMaid(loaded, due, 1)
                                && files.saved.maidSnapshot(dead) == pending && files.saved.maidSnapshot(revived) == null
                                && replacement.equals(Files.readString(record)),
                        "a different valid record cannot be rebound or expired using a stale in-memory proof");
            } finally {
                Files.deleteIfExists(record);
                Files.move(heldRecord, record);
            }
            Path destination = files.saved.directory.resolve("maid-" + revived + ".json");
            Files.createDirectory(destination);
            try {
                check(!files.saved.reviveMaid(loaded, revived) && files.saved.maidSnapshot(dead) == pending
                                && files.saved.maidSnapshot(revived) == null && Files.isRegularFile(record)
                                && Files.isDirectory(destination),
                        "A blocked destination must not consume the only appearance record");
            } finally {
                Files.delete(destination);
            }
            check(!files.saved.reviveMaid(loaded, alive) && files.saved.reviveMaid(loaded, revived)
                            && !files.saved.reviveMaid(loaded, dead), "revival cannot overwrite or replay");
            check(shared.equals(files.saved.maidSnapshot(revived).entry()) && files.saved.maidDeath(revived) == null,
                    "revival keeps the original look but clears the death clock");
            transfers.close();
            check(files.close().get(5, TimeUnit.SECONDS), "persist rebound appearance before restart");
            reopen();
            check(files.saved.maidSnapshot(dead) == null && shared.equals(files.saved.maidSnapshot(revived).entry())
                            && files.saved.maidDeath(revived) == null, "rebound record remains live and single after restart");
            var secondDeath = files.saved.recordMaidDeath(revived, owner, due);
            var awaiting = files.saved.maidSnapshot(revived);
            check(secondDeath != null && files.saved.reviveMaid(secondDeath, revived)
                            && !files.saved.maidSnapshot(revived).awaitingMaidRevival()
                            && files.saved.maidSnapshot(revived).revision() > awaiting.revision(),
                    "successful same-ID revival creates a fresh live revision");
            var latestDeath = files.saved.recordMaidDeath(revived, owner, due);
            long nextDue = due + TimeUnit.DAYS.toMillis(1);
            check(latestDeath != null && !files.saved.expireMaid(secondDeath, nextDue, 1)
                            && !files.saved.expireMaid(latestDeath, nextDue - 1, 1)
                            && !files.saved.expireMaid(latestDeath, nextDue, 0)
                            && files.saved.expireMaid(latestDeath, nextDue, 1),
                    "only the current death can be automatically retired at the expiry boundary");
            transfers.retireSaved(entry);
            check(Files.isRegularFile(body) && files.saved.references(entry.blob()), "expiry leaves shared player and maid model usable");
            UUID withdrawn = new UUID(4, 5), unclaimed = new UUID(4, 6);
            check(files.saved.putMaid(withdrawn, shared), "save a maid appearance for explicit withdrawal");
            var withdrawnDeath = files.saved.recordMaidDeath(withdrawn, owner, due);
            check(withdrawnDeath != null && files.saved.removeMaid(withdrawn), "explicitly withdraw the pending source");
            transfers.close();
            check(files.close().get(5, TimeUnit.SECONDS), "close after expiry and withdrawal");
            reopen();
            check(files.saved.maidSnapshot(withdrawn) == null && files.saved.maidSnapshot(revived) == null
                            && !files.saved.reviveMaid(withdrawnDeath, unclaimed)
                            && !files.saved.reviveMaid(latestDeath, unclaimed)
                            && files.saved.maidSnapshot(unclaimed) == null
                            && Files.notExists(files.saved.directory.resolve("maid-" + unclaimed + ".json"))
                            && Files.isRegularFile(body),
                    "Expired and explicitly withdrawn records must stay absent after reopen without discarding shared bodies");
            check(files.saved.removeMaid(alive) && files.saved.remove(owner), "clean up the remaining fixture references");
            transfers.retireSaved(entry);
            await(() -> files.reservedBytes() == 0);
            check(Files.notExists(body), "normal reference cleanup retires the final body");
            Path invalid = files.saved.directory.resolve("maid-" + dead + ".json");
            Files.writeString(invalid, "{\"maidDeath\":{\"subject\":\"" + dead + "\",\"token\":\"" + death.token()
                    + "\",\"millis\":" + deathTime + "}}");
            var scanned = new ShowcaseSavedLooks(files.saved.directory.getParent());
            check(!scanned.complete() && scanned.maidSnapshot(dead) == null,
                    "a death marker cannot make a malformed appearance index entry valid or crash reload");
            String unreadable = "{\"model\":\"fixture\",\"texture\":\"skin0\",\"maidMode\":\"PUBLIC\",\"maidDeath\":{\"millis\":1}}";
            Files.writeString(invalid, unreadable);
            scanned = new ShowcaseSavedLooks(files.saved.directory.getParent());
            check(!scanned.complete() && scanned.maidSnapshot(dead) == null
                            && !scanned.putMaid(dead, new ShowcaseSavedLooks.Entry("fixture", "skin0", null, null, null, Mode.PUBLIC))
                            && unreadable.equals(Files.readString(invalid)),
                    "Malformed death metadata cannot activate an otherwise valid appearance or be silently overwritten");
            Files.delete(invalid);
            System.out.println("Showcase dead maid retention passed: restart, one-shot revival, changed source and malformed death metadata.");
        }

        void maidTextures() throws Exception {
            Model model = pack(10_200, 64, 64, 64);
            Path staging = files.reservePackage(model.bytes().length);
            Files.write(staging, model.bytes());
            Path savedBody = files.preservePackage(staging);
            UUID maid = new UUID(2, 1);
            var entry = new ShowcaseSavedLooks.Entry("fixture", "skin0", files.preservedId(savedBody), model.descriptor(), null, Mode.PUBLIC);
            check(files.saved.putMaid(maid, entry), "confirmed public maid record");
            var saved = files.saved.maidSnapshot(maid);
            long original = saved.revision();
            long first = files.saved.beginMaidPlayback(maid, saved);
            long rebound = files.saved.beginMaidPlayback(maid, saved);
            check(original < first && first < rebound && saved.revision() == rebound
                            && saved == files.saved.maidSnapshot(maid),
                    "reloaded maid rejects old commands even after its playback object is discarded");
            Peer viewer = addPeer();
            var inbox = replies.get(viewer);

            var wrongDescriptor = new LookPackage.Descriptor("a".repeat(64), model.descriptor().packedBytes(),
                    model.descriptor().unpackedBytes());
            var wrong = new ShowcaseSavedLooks.Entry(entry.model(), entry.texture(), entry.blob(), wrongDescriptor);
            var rejected = new CompletableFuture<String>();
            transfers.checkSavedTexture(wrong, "skin1", rejected::complete);
            await(rejected::isDone);
            check("unavailable".equals(rejected.join()), "matching name cannot validate an incorrect digest");

            var verified = new CompletableFuture<String>();
            transfers.pull(viewer, new Pull(1, maid, saved.revision(), 0, true), now);
            transfers.checkSavedTexture(entry, "skin1", verified::complete);
            await(verified::isDone);
            check(verified.join() == null, "cold exact body contains the second authored texture");
            var missing = new CompletableFuture<String>();
            transfers.checkSavedTexture(entry, "missing", missing::complete);
            check(missing.isDone() && "invalid_texture".equals(missing.join()), "warm metadata rejects absent texture");
            check(files.saved.putMaidTexture(maid, saved, entry.model(), "skin1"), "persist texture-only edit");
            var updated = files.saved.maidSnapshot(maid);
            check(updated.revision() == saved.revision() && updated.entry().texture().equals("skin1")
                    && updated.entry().model().equals(entry.model()) && updated.entry().blob().equals(entry.blob())
                    && updated.entry().body() == entry.body(), "texture edit preserves exact body and revision");
            check(!files.saved.putMaidTexture(maid, saved, entry.model(), "skin0"), "old snapshot cannot save");
            await(() -> transfers.ioStats().readingWindows() == 0);
            now += SECOND;
            transfers.tick(now);
            check(inbox.remove() instanceof PullPart part && part.id() == 1 && part.offset() == 0,
                    "a same-revision texture edit preserves the already active pull");
            inbox.clear();
            maidTracking = false;
            transfers.tick(now);
            check(inbox.remove().equals(new PullFailed(1, "not_tracking")), "the active pull still requires tracking");
            check(files.saved.removeMaid(maid), "retire maid fixture");
            transfers.retireSaved(updated.entry());
            await(() -> files.reservedBytes() == 0);

            var blank = new ShowcaseSavedLooks.Entry("", "", null, null, null, Mode.PUBLIC).forBot();
            check(files.saved.putMaid(maid, blank), "save a bot using the public default");
            var inherited = files.saved.maidSnapshot(maid);
            check(files.saved.putMaidTexture(maid, inherited, "default", "blue"), "edit inherited texture");
            var pinned = files.saved.maidSnapshot(maid);
            check(pinned.revision() == inherited.revision() && pinned.entry().carpetBot()
                    && pinned.entry().model().equals("default") && pinned.entry().texture().equals("blue"),
                    "first texture choice pins default without retiring the bot or changing revision");
            check(files.saved.removeMaid(maid), "retire default fixture");
        }

        void await(BooleanSupplier condition) {
            long deadline = System.nanoTime() + 5 * SECOND;
            for (;;) {
                files.drainCompletions();
                files.retryDeletes(now);
                if (condition.getAsBoolean()) return;
                check(System.nanoTime() < deadline, "worker condition deadline");
                LockSupport.parkNanos(100_000);
            }
        }

        Model pack(int seed, int width, int... heights) throws Exception {
            var model = new RawYsmModel();
            model.mainEntity.mainModel = new RawGeometry();
            model.mainEntity.mainModel.modelType = 1;
            model.properties.defaultTexture = "skin0";
            Random random = new Random(seed);
            for (int i = 0; i < heights.length; i++) {
                var texture = new RawTexture();
                texture.name = "skin" + i;
                texture.width = width;
                texture.height = heights[i];
                texture.imageFormat = -1;
                texture.data = new byte[width * heights[i] * 4];
                random.nextBytes(texture.data);
                model.mainEntity.textures.put(texture.name, texture);
            }
            return packModel(model);
        }

        Model packModel(RawYsmModel model) throws Exception {
            Path path = world.resolve("fixture.pack");
            try {
                LookPackage.Descriptor descriptor = LookPackage.pack(model, path, POLICY_MAX_BYTES);
                return new Model(descriptor, Files.readAllBytes(path));
            } finally {
                Files.deleteIfExists(path);
            }
        }

        @Override public void close() throws Exception {
            transfers.close();
            check(files.close().get(10, TimeUnit.SECONDS), "final generation cleaned");
            Path cache = files.saved.directory.getParent();
            check(cache.equals(cache.toRealPath()) && cache.getParent().equals(world), "owned smoke cache path");
            check(files.saved.directory.equals(files.saved.directory.toRealPath()) && files.saved.directory.getParent().equals(cache),
                    "owned smoke save directory");
            Files.delete(files.saved.directory);
            Files.delete(cache.resolve("server-scope"));
            Files.delete(cache);
            Files.deleteIfExists(world.resolve("motion.json"));
            Files.delete(world);
        }
    }

    private record Model(LookPackage.Descriptor descriptor, byte[] bytes) {}

    private static final class Receive {
        final byte[] expected;
        long touched;
        int offset;

        Receive(byte[] expected, long touched) {
            this.expected = expected;
            this.touched = touched;
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
