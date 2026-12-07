package org.openysm.showcase.publication.server;

import org.apache.logging.log4j.core.config.Configurator;
import org.apache.logging.log4j.core.config.DefaultConfiguration;
import org.openysm.showcase.OpenYsmShowcase;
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
import java.util.Map;
import java.util.Random;
import java.util.UUID;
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
    private static final Limits LIMITS = new Limits(MAX_PACKED);

    public static void main(String[] args) throws Exception {
        try (var logging = Configurator.initialize(new DefaultConfiguration())) {
            runPressure();
        }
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
                    fixture.uploadThreshold();
                    fixture.partialSavedIndex();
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
        Limits limits = LIMITS;
        boolean uploadsAllowed = true;
        long now = SECOND;
        long id;

        Fixture() throws Exception { reopen(); }

        void reopen() throws Exception {
            files = ShowcaseFiles.open(world);
            transfers = new ShowcaseTransfers(this, files);
        }

        Peer addPeer() {
            Peer peer = new Peer(new UUID(0, ++id), null, id);
            peers.put(peer.id, peer);
            replies.put(peer, new ArrayDeque<>());
            return peer;
        }

        @Override public Limits limits() { return limits; }
        @Override public boolean uploadsAllowed() { return uploadsAllowed; }
        @Override public int uploadsGlobal() { return 32; }
        @Override public int uploadWindow() { return 8; }
        @Override public int pullsPerClient() { return 8; }
        @Override public int pullsGlobal() { return PULL_COUNT; }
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
        @Override public boolean send(Peer peer, Reply reply) { return replies.get(peer).offer(reply); }
        @Override public void publish(Peer peer, Offer offer, ShowcaseTransfers.Content content) {
            peer.content = content;
            send(peer, new UploadResult(offer.intent(), true, "published"));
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
            // Exercise the disk stage with a valid, nearly 32 MiB compressed package.
            Model large = pack(1000 + cycle, 2048, 2048, 2044);
            check(large.bytes().length >= MAX_PACKED - 64 * 1024, "near-maximum package fixture");
            Peer owner = addPeer();
            upload(owner, large);
            check(transfers.ioStats().stagedValidations() == 1, "maximum-sized upload validates from disk");
            check(Files.size(owner.content.path) == large.bytes().length, "staged file has exact length");
            Path packagePath = owner.content.path;
            withdraw(owner);
            await(() -> !Files.exists(packagePath));

            // A reservation releases its charge only after asynchronous deletion completes.
            var reservations = new ArrayList<Path>();
            await(() -> {
                while (reservations.size() < 8) {
                    Path path = files.reservePackage(MAX_PACKED);
                    if (path == null) return false;
                    reservations.add(path);
                }
                return true;
            });
            check(files.reservePackage(1) == null, "256 MiB disk reservation cap");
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
                    cycle, large.bytes().length, transfers.ioStats().peakBufferedUploadBytes(), 8L * MAX_PACKED);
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
                uploadsAllowed = false;
                transfers.tick(now);
                check(replies.get(owner).remove().equals(new UploadResult(owner.intent, false, "uploads_disabled")),
                        "disabled uploads stop a queued transfer");
                check(!Files.exists(reserved) && files.reservedBytes() == model.bytes().length,
                        "canceled window retains its disk reservation until the worker returns");
                releaseWriters.countDown();
                await(() -> !transfers.hasActiveTransfers() && files.reservedBytes() == 0);
                check(!Files.exists(reserved) && replies.get(owner).isEmpty(), "no new file or stale permit after cancel");
            } finally {
                uploadsAllowed = true;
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
            check(permit.offset() == offset, "upload grant is contiguous");
            for (int i = 0; i < permit.window(); i++) {
                int end = Math.min(offset + CHUNK_BYTES, model.bytes().length);
                transfers.uploadPart(peer, new UploadPart(peer.intent, offset,
                        Arrays.copyOfRange(model.bytes(), offset, end)), now);
                offset = end;
            }
            return offset;
        }

        void offer(Peer peer, Model model) {
            peer.mode = Mode.PUBLIC;
            peer.intent = 1;
            peer.offerAllowed = true;
            var descriptor = model.descriptor();
            transfers.offer(peer, new Offer(peer.intent, "fixture", descriptor.sha256(), descriptor.packedBytes(),
                    descriptor.unpackedBytes(), "skin0"), now);
        }

        void withdraw(Peer owner) {
            transfers.cancelTarget(owner.id, "stale");
            transfers.release(owner.content);
            owner.content = null;
            owner.revision++;
        }

        void uploadThreshold() throws Exception {
            Model model = pack(10_000, 256, 220);
            int bytes = model.bytes().length;
            Peer owner = addPeer();
            try {
                uploadsAllowed = false;
                offer(owner, model);
                check(replies.get(owner).remove().equals(new UploadResult(1, false, "uploads_disabled")),
                        "disabled uploads reject a valid offer");
                check(owner.upload == null && files.reservedBytes() == 0, "disabled offer reserves no storage");
                uploadsAllowed = true;
                limits = new Limits(bytes - 1);
                offer(owner, model);
                check(replies.get(owner).remove().equals(new UploadResult(1, false, "size_limit")),
                        "one byte over the cap is rejected before admission");
                check(owner.upload == null && files.reservedBytes() == 0, "failed offer reserves no storage");
                limits = new Limits(bytes);
                upload(owner, model);
                check(owner.content.descriptor.equals(model.descriptor()), "equal to the cap is accepted and validated");
                withdraw(owner);
                await(() -> files.reservedBytes() == 0);
            } finally {
                limits = LIMITS;
                uploadsAllowed = true;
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
            check(files.saved.remove(first), "first owner withdraws despite incomplete recovery");
            transfers.retireSaved(record);
            check(files.retained(savedBody) && Files.isRegularFile(savedBody), "unknown owner pins the existing shared body");
            transfers.close();
            check(files.close().get(5, TimeUnit.SECONDS), "partial index leaves the possible live body intact");
            Files.write(secondIndex, entry);
            reopen();
            check(files.saved.complete() && record.equals(files.saved.get(second)), "second owner's record is readable again");
            var restored = new java.util.concurrent.CompletableFuture<ShowcaseTransfers.Content>();
            transfers.restoreSaved(record, restored::complete);
            await(restored::isDone);
            check(restored.get() != null && restored.get().descriptor.equals(body.descriptor()), "retained body validates on recovery");
            check(files.saved.remove(second), "second owner withdraws");
            transfers.retireSaved(record);
            await(() -> files.reservedBytes() == 0);
            check(!Files.exists(savedBody), "complete index allows reclaiming the last body");
            System.out.println("Shared saved appearance survived incomplete index recovery and retired after both owners withdrew.");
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
            Path path = world.resolve("fixture.pack");
            try {
                LookPackage.Descriptor descriptor = LookPackage.pack(model, path, MAX_PACKED, MAX_UNPACKED);
                return new Model(descriptor, Files.readAllBytes(path));
            } finally {
                Files.deleteIfExists(path);
            }
        }

        @Override public void close() throws Exception {
            transfers.close();
            check(files.close().get(10, TimeUnit.SECONDS), "final generation cleaned");
            Path cache = world.resolve(OpenYsmShowcase.MOD_ID);
            check(cache.equals(cache.toRealPath()) && cache.getParent().equals(world), "owned smoke cache path");
            check(files.saved.directory.equals(files.saved.directory.toRealPath()) && files.saved.directory.getParent().equals(cache),
                    "owned smoke save directory");
            Files.delete(files.saved.directory);
            Files.delete(cache.resolve("server-scope"));
            Files.delete(cache);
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
