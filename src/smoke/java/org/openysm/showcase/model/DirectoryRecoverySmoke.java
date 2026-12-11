package org.openysm.showcase.model;

import io.netty.channel.embedded.EmbeddedChannel;

import org.openysm.showcase.network.message.C2SCatalogRequest;
import org.openysm.showcase.network.message.S2CCatalogPart;

import java.nio.file.Files;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;

import static org.openysm.showcase.network.message.S2CCatalogPart.WINDOW_BYTES;

public final class DirectoryRecoverySmoke {
    public static void main(String[] args) throws Exception {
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

    private static void checkTransportBackpressure() {
        var channel = new EmbeddedChannel();
        try {
            var promise = channel.newPromise();
            var waiting = new java.util.concurrent.atomic.AtomicBoolean(true);
            var first = DirectoryOutbound.submit(channel, waiting::get, promise::addListener);
            require(first != null && !first.done, "An accepted transport write has not completed");
            waiting.set(false);
            require(DirectoryOutbound.submit(channel, () -> true, ignored -> {
                throw new AssertionError("A retry or status packet was queued behind a stalled write");
            }) == null, "A timed-out worker cannot release the transport slot");
            promise.setFailure(new java.io.IOException("Simulated network failure"));
            require(first.done && !first.successful, "Failure completion releases the slot and reports failure");

            var outbound = channel.unsafe().outboundBuffer();
            outbound.setUserDefinedWritability(1, false);
            require(DirectoryOutbound.submit(channel, () -> true, ignored -> {
                throw new AssertionError("A non-writable channel accepted a directory packet");
            }) == null, "An idle slot cannot bypass outbound backpressure");
            outbound.setUserDefinedWritability(1, true);
            var recovered = DirectoryOutbound.submit(channel, () -> true,
                    listener -> channel.writeAndFlush("recovered").addListener(listener));
            require(recovered != null && recovered.done && recovered.successful
                    && "recovered".equals(channel.readOutbound()), "Writable transport resumes normal delivery");
        } finally {
            channel.finishAndReleaseAll();
        }
    }

    private static void require(boolean success, String message) {
        if (!success) throw new AssertionError(message);
    }
}
