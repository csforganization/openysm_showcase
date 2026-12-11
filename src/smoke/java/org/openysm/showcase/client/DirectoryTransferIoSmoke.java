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
            System.out.println("Directory transfer IO passed: bounded admission, ordered cleanup and capacity recovery");
        } finally {
            unblock.countDown();
            Files.deleteIfExists(partial);
            Files.delete(root);
        }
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
