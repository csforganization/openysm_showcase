package org.openysm.showcase.model;

import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;
import org.openysm.showcase.internal.security.YSMByteBuf;
import org.openysm.showcase.model.format.ServerModelData;
import org.openysm.showcase.model.format.ServerModelInfo;
import org.openysm.showcase.model.format.ServerPackInfo;

import net.minecraft.network.FriendlyByteBuf;
import org.openysm.showcase.network.NetworkHandler;
import org.openysm.showcase.network.message.C2SCatalogRequest;
import org.openysm.showcase.network.message.C2SModelSyncPayload;
import org.openysm.showcase.network.message.S2CModelSyncPayload;
import org.openysm.showcase.network.message.S2CCatalogPart;

import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;

import static org.openysm.showcase.network.message.S2CCatalogPart.WINDOW_BYTES;

public final class DirectoryRecoverySmoke {
    public static void main(String[] args) throws Exception {
        checkWorkQueue();
        checkSyncCodec();
        checkDirectorySnapshots();
        var root = Files.createTempDirectory("showcase-directory-recovery-");
        var body = root.resolve("00000000000000000000000000000001");
        var hash = new UUID(0, 1);
        var initial = new C2SCatalogRequest(1, 1, hash, 0);
        var next = new C2SCatalogRequest(1, 1, hash, WINDOW_BYTES);
        var replies = new ArrayList<S2CCatalogPart>();
        try {
            Files.write(body, new byte[WINDOW_BYTES + 1]);
            var rejecting = new ServerDirectoryCatalog(1, Set.of(hash), root, job -> { throw new RejectedExecutionException(); }, System::nanoTime);
            rejecting.request(initial, () -> true, (part, proceed) -> { throw new AssertionError("Rejected job ran"); }, replies::add);
            require(replies.size() == 1 && replies.getFirst().total() == 0, "Queue rejection reports unavailable");

            replies.clear();
            var jobs = new ArrayDeque<Runnable>();
            var failed = new ServerDirectoryCatalog(1, Set.of(hash), root, jobs::add, System::nanoTime);
            failed.request(initial, () -> true, (part, proceed) -> part.offset() + part.bytes().length != WINDOW_BYTES, replies::add);
            jobs.removeFirst().run();
            require(replies.size() == 1 && replies.getFirst().total() == 0, "Last-part failure reports unavailable");
            failed.request(next, () -> true, (part, proceed) -> true, replies::add);
            require(jobs.isEmpty(), "Failed window cannot advance the cursor");

            replies.clear();
            var fast = new ServerDirectoryCatalog(1, Set.of(hash), root, jobs::add, System::nanoTime);
            fast.request(initial, () -> true, (part, proceed) -> {
                if (part.offset() + part.bytes().length == WINDOW_BYTES) {
                    fast.request(next, () -> true, (tail, tailReady) -> { replies.add(tail); return true; }, replies::add);
                }
                return true;
            }, replies::add);
            jobs.removeFirst().run();
            require(jobs.size() == 1, "Fast continuation is accepted before previous send returns");
            jobs.removeFirst().run();
            require(replies.size() == 1 && replies.getFirst().offset() == WINDOW_BYTES && replies.getFirst().bytes().length == 1,
                    "Continuation delivers the tail without a failure status");
            replies.clear();
            var overtaken = new ServerDirectoryCatalog(1, Set.of(hash), root, jobs::add, System::nanoTime);
            overtaken.request(initial, () -> true, (part, proceed) -> {
                if (part.offset() + part.bytes().length != WINDOW_BYTES) return true;
                overtaken.request(next, () -> true, (tail, tailReady) -> { replies.add(tail); return true; }, replies::add);
                return false;
            }, replies::add);
            jobs.removeFirst().run();
            require(jobs.size() == 1 && replies.isEmpty(), "A superseded send cannot cancel its accepted successor");
            jobs.removeFirst().run();
            require(replies.size() == 1 && replies.getFirst().offset() == WINDOW_BYTES, "Successor still sends its tail");
            replies.clear();
            var clock = new java.util.concurrent.atomic.AtomicLong(1);
            long second = java.util.concurrent.TimeUnit.SECONDS.toNanos(1);
            var expired = new ServerDirectoryCatalog(1, Set.of(hash), root, jobs::add, clock::get);
            expired.request(initial, () -> true, (part, proceed) -> { throw new AssertionError("Expired queue sent a part"); }, replies::add);
            clock.addAndGet(20 * second);
            jobs.removeFirst().run();
            require(replies.size() == 1 && replies.getFirst().total() == 0, "Queue time counts toward the deadline");

            replies.clear();
            var congested = new ServerDirectoryCatalog(1, Set.of(hash), root, jobs::add, clock::get);
            congested.request(initial, () -> true, (part, proceed) -> {
                require(part.offset() == 0 && proceed.getAsBoolean(), "First part still has time to send");
                clock.addAndGet(second);
                require(!proceed.getAsBoolean(), "Sender sees expiration while waiting for a write");
                return false;
            }, replies::add);
            clock.addAndGet(19 * second);
            jobs.removeFirst().run();
            require(replies.size() == 1 && replies.getFirst().total() == 0, "A timed-out write terminates the window");
            checkTransportBackpressure();

            replies.clear();
            Files.delete(body);
            Files.createDirectory(body);
            var invalid = new ServerDirectoryCatalog(1, Set.of(hash), root, jobs::add, clock::get);
            invalid.request(initial, () -> true, (part, proceed) -> {
                throw new AssertionError("A directory must not be streamed as a model cache");
            }, replies::add);
            jobs.removeFirst().run();
            require(replies.size() == 1 && replies.getFirst().total() == 0, "Non-regular cache reports unavailable");

            replies.clear();
            Files.delete(body);
            Files.createFile(body);
            clock.addAndGet(second);
            invalid.request(new C2SCatalogRequest(1, 2, hash, 0), () -> true, (part, proceed) -> {
                throw new AssertionError("An empty cache must not produce a body part");
            }, replies::add);
            jobs.removeFirst().run();
            require(replies.size() == 1 && replies.getFirst().total() == 0, "Empty cache reports unavailable");

            replies.clear();
            Files.write(body, new byte[] {42});
            clock.addAndGet(second);
            invalid.request(new C2SCatalogRequest(1, 3, hash, 0), () -> true, (part, proceed) -> replies.add(part), replies::add);
            jobs.removeFirst().run();
            require(replies.size() == 1 && replies.getFirst().total() == 1 && replies.getFirst().bytes()[0] == 42,
                    "A repaired local cache can serve a new request");
            System.out.println("Directory recovery passed: rejection, continuation, deadlines, backpressure and cache replacement");
        } finally {
            Files.deleteIfExists(body);
            Files.delete(root);
        }
    }

    private static void checkWorkQueue() {
        var workers = new ArrayDeque<Runnable>();
        var queue = new DirectoryWorkQueue(workers::add);
        var ran = new ArrayList<Integer>();
        for (int i = 0; i < 96; i++) {
            int index = i;
            var id = new UUID(0, i);
            queue.submit(id, () -> true, () -> ran.add(-1));
            queue.submit(id, () -> true, () -> ran.add(index));
            require(!queue.submit(id, () -> false, () -> ran.add(-2)), "Stale worker displaced a live job");
        }
        require(queue.size() == 96 && workers.size() == 2, "Two workers and one pending item per player");
        queue.cancel(new UUID(0, 95));
        while (!workers.isEmpty()) workers.removeFirst().run();
        require(queue.size() == 0 && ran.size() == 95, "Logout must discard only the cancelled job");
        for (int i = 0; i < 95; i++) require(ran.get(i) == i, "Replacement preserved the original queue position");
        queue.submit(new UUID(0, 0), () -> true, () -> ran.add(-3));
        queue.clear();
        queue.submit(new UUID(0, 1), () -> true, () -> ran.add(96));
        while (!workers.isEmpty()) workers.removeFirst().run();
        require(ran.size() == 96 && ran.getLast() == 96 && queue.size() == 0, "Restart should discard old work");
        System.out.println("Directory queue passed: 96 live replies, replacement, cancellation, two workers, drain and restart");
    }

    private static void checkSyncCodec() {
        try (var fields = new YSMByteBuf(Unpooled.buffer())) {
            fields.writeString("目录 📦");
            fields.writeString("");
            fields.writeByteArray(new byte[]{34, 35});
            fields.writeVarInt(5);
            fields.writeByte((byte) 17);
            require("目录 📦".equals(fields.readString()) && fields.readString().isEmpty()
                    && java.util.Arrays.equals(fields.readByteArray(), new byte[]{34, 35}), "Directory field boundaries");
            int offset = fields.getOffset();
            for (boolean text : new boolean[]{true, false}) {
                fields.setOffset(offset);
                try {
                    if (text) fields.readString();
                    else fields.readByteArray();
                    throw new AssertionError("Read a truncated field");
                } catch (IndexOutOfBoundsException expected) {
                    require(fields.getRawBuf().readableBytes() == 1, "Partial field consumed data");
                }
            }
        }
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            int limit = C2SModelSyncPayload.MAX_REPLY;
            var data = new byte[limit];
            data[limit - 1] = 42;
            C2SModelSyncPayload.encode(new C2SModelSyncPayload(Long.MAX_VALUE, data), buf);
            var reply = C2SModelSyncPayload.decode(buf);
            require(!buf.isReadable() && reply.exchange() == Long.MAX_VALUE
                    && java.util.Arrays.equals(data, reply.data()), "Acknowledgement round trip");
            for (boolean offer : new boolean[]{true, false}) {
                buf.clear();
                int length = offer ? limit : S2CModelSyncPayload.MAX_LISTING;
                var packet = new S2CModelSyncPayload(23, offer, new byte[length]);
                S2CModelSyncPayload.encode(packet, buf);
                if (!offer) require(buf.readableBytes() + 1 == NetworkHandler.MAX_DIRECTORY_PAYLOAD, "Listing framing");
                var decoded = S2CModelSyncPayload.decode(buf);
                require(!buf.isReadable() && decoded.offer() == offer && decoded.exchange() == 23
                        && decoded.data().length == length, "Offer and listing distinction");
                buf.clear();
                buf.writeLong(23).writeBoolean(offer).writeZero(length + 1);
                rejectFrame(() -> S2CModelSyncPayload.decode(buf));
            }
            buf.clear();
            buf.writeLong(23).writeZero(limit + 1);
            rejectFrame(() -> C2SModelSyncPayload.decode(buf));
            buf.clear();
            buf.writeLong(23).writeByte(2).writeByte(1);
            rejectFrame(() -> S2CModelSyncPayload.decode(buf));
            rejectFrame(() -> new C2SModelSyncPayload(0, data));
            rejectFrame(() -> new S2CModelSyncPayload(-1, true, data));
            rejectFrame(() -> new S2CModelSyncPayload(1, false, new byte[0]));
        } finally {
            buf.release();
        }
        System.out.println("Directory framing passed: acknowledgement and offer limits, listing size and exchange IDs");
    }

    private static void rejectFrame(Runnable decode) {
        try {
            decode.run();
            throw new AssertionError("Invalid directory frame accepted");
        } catch (IllegalArgumentException expected) {
            // Rejected before dispatch.
        }
    }

    private static void checkDirectorySnapshots() {
        byte[] key = new byte[56];
        String sha = "b6".repeat(32);
        var info = new ServerModelInfo(null, null, null, 32, sha, "", 0L, "", Map.of());
        var models = new LinkedHashMap<String, ServerModelData>();
        for (String id : new String[]{BundledModels.key("misc/1_alex"), "pack/test", "pack/alias"}) {
            models.put(id, new ServerModelData(id, null, null, null, info, false, sha));
        }
        var packs = new LinkedHashMap<String, ServerPackInfo>();
        var pack = new ServerPackInfo();
        pack.folderPath = "pack";
        pack.name = "Old pack";
        pack.lang = Map.of("zh_cn", Map.of("title", "原目录"));
        packs.put("pack", pack);
        var snapshot = new ServerDirectorySnapshot(models, packs, key);
        packs.clear();
        models.clear();
        var next = new ServerDirectorySnapshot(models, packs, key);
        var hidden = snapshot.listing(false);
        var visible = snapshot.listing(true);
        require(visible.hashes().size() == 1, "Aliases share one authorized body");
        require(hidden.hashes().isEmpty() && next.listing(true).hashes().isEmpty(), "Private and reloaded catalogs expose no old body");
        for (int i = 0; i < 128; i++) {
            require(visible == snapshot.listing(true), "Connections must reuse their generation's directory bytes");
            require(hidden == snapshot.listing(false), "Hidden connections must never share the public listing");
        }
        try (var out = new YSMByteBuf(Unpooled.buffer())) {
            visible.write(out);
            require(out.readVarInt() == 2, "Advertise authored models only");
            for (String id : new String[]{"pack/test", "pack/alias"}) {
                var hash = new UUID(out.readVarLong(), out.readVarLong());
                require(visible.hashes().contains(hash) && id.equals(out.readString()), "Directory order and allowlist disagree");
                require(out.readVarInt() == 0 && out.readVarInt() == 0 && out.readVarInt() == 32, "Unexpected model attributes");
            }
            require(out.readVarInt() == 1 && "pack".equals(out.readString()) && out.readVarInt() == 0,
                    "A new scan changed the previous catalog's pack count");
            require(out.readVarInt() == 1 && "Old pack".equals(out.readString()) && out.readString().isEmpty(), "Pack metadata changed");
            require(out.readVarInt() == 1 && "zh_cn".equals(out.readString()) && out.readVarInt() == 1
                    && "title".equals(out.readString()) && "原目录".equals(out.readString()), "Pack translations changed");
            require(out.readVarInt() == 0 && !out.getRawBuf().isReadable(), "Out-of-sync catalog terminator");
            hidden.write(out);
            require(out.readVarInt() == 0 && out.readVarInt() == 0 && out.readVarInt() == 0 && !out.getRawBuf().isReadable(),
                    "The hidden view must contain neither IDs nor pack metadata");
        }
        var oversized = new ServerPackInfo();
        oversized.folderPath = "large";
        oversized.description = "x".repeat(2 << 20);
        var limited = new ServerDirectorySnapshot(snapshot.models, Map.of("large", oversized), key).listing(true);
        require(limited.hashes().equals(visible.hashes()), "Dropping oversized metadata must preserve authorized models");
        try (var out = new YSMByteBuf(Unpooled.buffer())) {
            limited.write(out);
            require(out.readVarInt() == 2, "Oversized pack metadata should not hide the remaining models");
            for (int i = 0; i < 2; i++) {
                out.readVarLong(); out.readVarLong(); out.readString();
                out.readVarInt(); out.readVarInt(); out.readVarInt();
            }
            require(out.readVarInt() == 0 && out.readVarInt() == 0 && !out.getRawBuf().isReadable(),
                    "Oversized metadata must leave a well-formed directory");
        }
        System.out.println("Directory snapshot passed: 128 public and hidden lookups, aliases, pack metadata, reload and oversize fallback");
    }

    private static void checkTransportBackpressure() throws InterruptedException {
        var channel = new EmbeddedChannel();
        try {
            var promise = channel.newPromise();
            var waiting = new java.util.concurrent.atomic.AtomicBoolean(true);
            var first = DirectoryOutbound.submit(channel, waiting::get, promise::addListener);
            waiting.set(false);
            require(first != null && !first.await(waiting::get), "A cancelled worker cannot complete an outstanding write");
            require(DirectoryOutbound.submit(channel, () -> true, ignored -> {
                throw new AssertionError("A retry or status packet was queued behind a stalled write");
            }) == null, "A timed-out worker cannot release the transport slot");
            promise.setFailure(new java.io.IOException("Simulated network failure"));
            require(!first.await(() -> true), "Failure completion releases the slot and reports failure");

            var completion = channel.newPromise();
            var inProgress = DirectoryOutbound.submit(channel, () -> true, completion::addListener);
            var started = new java.util.concurrent.CountDownLatch(1);
            var delivered = new java.util.concurrent.atomic.AtomicBoolean();
            var thread = Thread.ofPlatform().daemon().start(() -> delivered.set(inProgress.await(() -> {
                started.countDown();
                return true;
            })));
            require(started.await(5, java.util.concurrent.TimeUnit.SECONDS), "Transport worker never began waiting");
            completion.setSuccess();
            thread.join(5000);
            require(!thread.isAlive() && delivered.get(), "A transport completion did not wake its worker");

            var outbound = channel.unsafe().outboundBuffer();
            outbound.setUserDefinedWritability(1, false);
            require(DirectoryOutbound.submit(channel, () -> true, ignored -> {
                throw new AssertionError("A non-writable channel accepted a directory packet");
            }) == null, "An idle slot cannot bypass outbound backpressure");
            outbound.setUserDefinedWritability(1, true);
            var recovered = DirectoryOutbound.submit(channel, () -> true,
                    listener -> channel.writeAndFlush("recovered").addListener(listener));
            require(recovered != null && recovered.await(() -> true)
                    && "recovered".equals(channel.readOutbound()), "Writable transport resumes normal delivery");
        } finally {
            channel.finishAndReleaseAll();
        }
    }

    private static void require(boolean success, String message) {
        if (!success) throw new AssertionError(message);
    }
}
