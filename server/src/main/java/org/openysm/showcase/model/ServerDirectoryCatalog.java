package org.openysm.showcase.model;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.network.message.C2SCatalogRequest;
import org.openysm.showcase.network.message.S2CCatalogPart;

import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

import static org.openysm.showcase.network.message.S2CCatalogPart.*;

/** One authenticated connection's directory allowlist and bounded outgoing cursor. */
final class ServerDirectoryCatalog {
    private static final ThreadPoolExecutor WORKERS = new ThreadPoolExecutor(2, 2, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(16), job -> {
                Thread thread = new Thread(job, "YSM-Directory-Send");
                thread.setDaemon(true);
                return thread;
            });
    private static final long REQUEST_INTERVAL = TimeUnit.MILLISECONDS.toNanos(250);
    private static final long WINDOW_TIMEOUT = TimeUnit.SECONDS.toNanos(20);

    private final long catalog;
    private final Set<UUID> hashes;
    private final Path cache;
    private final Executor workers;
    private final LongSupplier clock;

    @FunctionalInterface
    interface PartSender {
        boolean send(S2CCatalogPart part, BooleanSupplier canContinue);
    }
    private int request;
    private UUID hash;
    private int nextOffset = -1;
    private int total;
    private boolean sending;
    private Object window;
    private long nextRequest;

    ServerDirectoryCatalog(long catalog, Set<UUID> hashes) {
        this(catalog, hashes, ServerModelManager.CACHE_SERVER, WORKERS, System::nanoTime);
    }

    ServerDirectoryCatalog(long catalog, Set<UUID> hashes, Path cache, Executor workers, LongSupplier clock) {
        this.catalog = catalog;
        this.hashes = Set.copyOf(hashes);
        this.cache = cache;
        this.workers = workers;
        this.clock = clock;
    }

    synchronized void request(C2SCatalogRequest message, BooleanSupplier live, PartSender send,
                              Consumer<S2CCatalogPart> sendStatus) {
        if (message.catalog() != catalog || !hashes.contains(message.hash()) || sending || !live.getAsBoolean()) return;
        long now = clock.getAsLong();
        if (message.offset() == 0) {
            if (message.request() <= request || (request != 0 && now - nextRequest < 0)) return;
            request = message.request();
            hash = message.hash();
            nextOffset = 0;
            total = 0;
            nextRequest = now + REQUEST_INTERVAL;
        } else if (message.request() != request || !message.hash().equals(hash) || message.offset() != nextOffset) {
            return;
        }

        sending = true;
        Object acceptedWindow = new Object();
        window = acceptedWindow;
        int expectedTotal = total;
        try {
            workers.execute(() -> sendWindow(message, acceptedWindow, expectedTotal, now + WINDOW_TIMEOUT, live, send, sendStatus));
        } catch (RejectedExecutionException e) {
            failWindow(message, acceptedWindow, live, sendStatus);
        }
    }

    private void sendWindow(C2SCatalogRequest message, Object acceptedWindow, int expectedTotal, long deadline,
                            BooleanSupplier live, PartSender send,
                            Consumer<S2CCatalogPart> sendStatus) {
        // Queueing, disk reads and backpressure all spend the same window budget.
        BooleanSupplier canContinue = () -> clock.getAsLong() - deadline < 0 && live.getAsBoolean();
        boolean delivered = false;
        try {
            if (!canContinue.getAsBoolean()) return;
            UUID id = message.hash();
            Path file = cache.resolve(String.format("%016x%016x", id.getMostSignificantBits(), id.getLeastSignificantBits()));
            var attributes = Files.readAttributes(file, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            long size = attributes.size();
            if (!attributes.isRegularFile() || size <= 0 || size > MAX_BODY_BYTES
                    || (expectedTotal != 0 && size != expectedTotal) || message.offset() >= size) return;
            try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
                if (channel.size() != size) return;
                int totalBytes = (int) size;
                int end = Math.min(totalBytes, message.offset() + WINDOW_BYTES);
                channel.position(message.offset());
                for (int offset = message.offset(); offset < end; ) {
                    if (!canContinue.getAsBoolean()) return;
                    byte[] bytes = new byte[Math.min(PART_BYTES, totalBytes - offset)];
                    ByteBuffer buffer = ByteBuffer.wrap(bytes);
                    while (buffer.hasRemaining()) {
                        if (channel.read(buffer) < 0) throw new java.io.EOFException("Directory cache changed during transfer");
                    }
                    int next = offset + bytes.length;
                    // A fast client may request the next window before this send returns.
                    if (next == end) finishWindow(totalBytes, next < totalBytes ? next : -1);
                    if (!send.send(new S2CCatalogPart(catalog, message.request(), id, totalBytes, offset, bytes), canContinue)) return;
                    if (next == end) delivered = true;
                    offset = next;
                }
            }
        } catch (Exception e) {
            OpenYsmShowcase.LOGGER.debug("Could not stream directory cache {}", message.hash(), e);
        } finally {
            if (!delivered) failWindow(message, acceptedWindow, live, sendStatus);
        }
    }

    private void failWindow(C2SCatalogRequest message, Object acceptedWindow,
                            BooleanSupplier live, Consumer<S2CCatalogPart> sendStatus) {
        synchronized (this) {
            if (window != acceptedWindow) return;
            window = null;
            finishWindow(0, -1);
        }
        if (live.getAsBoolean()) sendStatus.accept(unavailable(message));
    }

    private synchronized void finishWindow(int total, int offset) {
        this.total = total;
        nextOffset = offset;
        sending = false;
    }

    private S2CCatalogPart unavailable(C2SCatalogRequest message) {
        return new S2CCatalogPart(catalog, message.request(), message.hash(), 0, 0, new byte[0]);
    }
}
