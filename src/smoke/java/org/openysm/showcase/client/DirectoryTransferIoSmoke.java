package org.openysm.showcase.client;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class DirectoryTransferIoSmoke {
    public static void main(String[] args) throws Exception {
        checkRetries();
        int capacity = 8;
        var io = new DirectoryTransferIo(capacity);
        var root = Files.createTempDirectory("showcase-directory-cleanup-");
        var partial = root.resolve("active.part");
        var running = new CountDownLatch(1);
        var unblock = new CountDownLatch(1);
        var drained = new CountDownLatch(1);
        var completed = new AtomicInteger();
        var first = Objects.requireNonNull(io.tryAcquire());
        first.execute(() -> {
            try {
                Files.write(partial, new byte[32]);
                running.countDown();
                await(unblock);
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        });
        try {
            await(running);
            first.execute(completed::incrementAndGet);
            first.close(() -> {
                if (completed.get() != 1) throw new AssertionError("Cleanup ran before the queued data operation");
                try {
                    Files.delete(partial);
                } catch (IOException failure) {
                    throw new UncheckedIOException(failure);
                }
            });
            for (int index = 1; index < capacity; index++) {
                var lease = Objects.requireNonNull(io.tryAcquire());
                lease.execute(completed::incrementAndGet);
                boolean last = index == capacity - 1;
                lease.close(() -> {
                    if (last) drained.countDown();
                });
            }
            if (io.tryAcquire() != null) throw new AssertionError("Cancelled transfers must retain capacity until cleanup runs");
            unblock.countDown();
            await(drained);
            if (completed.get() != capacity || Files.exists(partial)) throw new AssertionError("Saturated cleanup did not drain");
            Objects.requireNonNull(io.tryAcquire()).close(() -> {});
            byte[] fixture = new byte[140_003];
            new java.util.Random(19).nextBytes(fixture);
            Files.write(partial, fixture);
            if (!java.util.Arrays.equals(fixture, DirectoryCacheBody.read(partial, fixture.length, () -> false))
                    || !java.util.Arrays.equals(fixture, DirectoryCacheBody.read(partial, 0, () -> false))) {
                throw new AssertionError("Multi-block cache reads must preserve exact bytes");
            }
            var readChecks = new AtomicInteger();
            try {
                DirectoryCacheBody.read(partial, fixture.length, () -> readChecks.incrementAndGet() == 3);
                throw new AssertionError("Cancellation during a multi-block read must stop the read");
            } catch (java.io.InterruptedIOException expected) {
                if (readChecks.get() != 3) throw new AssertionError("Read did not stop on the first cancellation");
            }
            requireRejected(partial, fixture.length - 1);
            requireRejected(partial, fixture.length + 1);
            requireRejected(root, 0);
            try (var large = new java.io.RandomAccessFile(partial.toFile(), "rw")) {
                large.setLength(org.openysm.showcase.network.message.S2CCatalogPart.MAX_BODY_BYTES + 1L);
            }
            requireRejected(partial, 0);
            Files.write(partial, new byte[0]);
            requireRejected(partial, 0);
            checkOptionalCacheRewrite(partial, root);
            System.out.println("Directory transfer IO passed: bounded admission, ordered cleanup, exact cache reads, size checks and optional cache rewrite");
        } finally {
            unblock.countDown();
            Files.deleteIfExists(partial);
            Files.delete(root);
        }
    }

    private static void checkOptionalCacheRewrite(java.nio.file.Path partial, java.nio.file.Path unwritable)
            throws Exception {
        var clientKey = new byte[56];
        new java.util.Random(31).nextBytes(clientKey);
        var clear = new byte[] {4, 8, 15, 16, 23, 42};
        var crypt = org.openysm.showcase.internal.security.YsmCrypt.encryptServerCache(clear, clientKey, 1, 2);
        if (DirectoryCacheBody.stageConverted(unwritable, crypt)) {
            throw new AssertionError("A refused cache rewrite must not be eligible for promotion");
        }
        if (!DirectoryCacheBody.stageConverted(partial, crypt) || !java.util.Arrays.equals(Files.readAllBytes(partial), crypt)) {
            throw new AssertionError("A successful rewrite must stage the encrypted bytes exactly");
        }
        var payload = org.openysm.showcase.internal.security.YsmCrypt.readInPlace(crypt, clientKey, clear.length);
        if (!java.util.Arrays.equals(payload.data(), clear)) {
            throw new AssertionError("An optional cache write must not disturb the in-memory decode");
        }
    }

    private static void checkRetries() throws ReflectiveOperationException {
        var retry = new DirectoryRetryPolicy();
        long now = 10;
        long delay = TimeUnit.SECONDS.toNanos(5);
        retry.failed("temporary", now, false);
        if (retry.allows("temporary", now + delay - 1) || !retry.allows("temporary", now + delay)) {
            throw new AssertionError("Temporary failure must recover after cooldown");
        }
        retry.failed("too-large", now, true);
        retry.failed("too-large", now + delay, false);
        if (retry.allows("too-large", now + delay * 10) || !retry.allows("other", now)
                || !new DirectoryRetryPolicy().allows("too-large", now)) {
            throw new AssertionError("Definite over-limit result must affect only the current catalog entry");
        }
        var reordered = new DirectoryRetryPolicy();
        reordered.failed("extended", now, false);
        reordered.failed("earlier", now + 1, false);
        reordered.failed("extended", now + 2, false);
        reordered.failed("new", now + delay + 1, false);
        var field = DirectoryRetryPolicy.class.getDeclaredField("retryAt");
        field.setAccessible(true);
        var activeCooldowns = (java.util.Map<?, ?>) field.get(reordered);
        if (activeCooldowns.containsKey("earlier") || reordered.allows("extended", now + delay + 1)) {
            throw new AssertionError("An extended deadline must not shelter older, expired cooldowns");
        }
        for (int i = 1; i <= 100; i++) reordered.failed("model-" + i, now + 1 + i * delay, false);
        if (activeCooldowns.size() != 1) throw new AssertionError("Elapsed failures must not accumulate in one catalog");
        System.out.println("Directory retry passed: cooldown, expiry pruning, per-entry suppression and catalog reset");
    }

    private static void requireRejected(java.nio.file.Path path, int expected) throws IOException {
        try {
            DirectoryCacheBody.read(path, expected, () -> false);
        } catch (IOException rejected) {
            return;
        }
        throw new AssertionError("Invalid cache path or length was accepted");
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) throw new AssertionError("Timed out waiting for directory IO");
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new AssertionError(failure);
        }
    }
}
