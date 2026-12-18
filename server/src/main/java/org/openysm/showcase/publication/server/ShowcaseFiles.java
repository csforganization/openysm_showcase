package org.openysm.showcase.publication.server;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.publication.LookPackage;
import org.openysm.showcase.publication.LookProtocol.Offer;

import java.io.EOFException;
import java.io.InputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.HashSet;
import java.util.Set;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

import static org.openysm.showcase.publication.LookProtocol.CHUNK_BYTES;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.CREATE_NEW;
import static java.nio.file.StandardOpenOption.READ;
import static java.nio.file.StandardOpenOption.WRITE;

/** Owns the isolated, compressed, disposable server copies and the bounded disk queues. */
final class ShowcaseFiles {
    private static final Pattern RUN_NAME = Pattern.compile("session-[0-9]+");
    private static final Pattern PACK_NAME = Pattern.compile("pack-[0-9a-f-]{36}\\.part");
    private static final Map<Path, RunState> RUNS = new ConcurrentHashMap<>();
    private static final AtomicBoolean CODEC_ERROR_LOGGED = new AtomicBoolean();

    private enum RunState { ACTIVE, CLOSING }
    private static final String SCOPE_NAME = "server-scope";
    private static final long STORAGE_LIMIT = 256L * 1024 * 1024;
    private static final int FILE_LIMIT = 1024;
    private static final long DELETE_RETRY_NANOS = TimeUnit.SECONDS.toNanos(5);

    final UUID scope;
    final ShowcaseSavedLooks saved;
    private final Path directory;
    private final ThreadPoolExecutor writers = workers("upload", 2, 64);
    private final ThreadPoolExecutor readers = workers("pull", 2, 64);
    private final ConcurrentLinkedQueue<Runnable> completions = new ConcurrentLinkedQueue<>();
    // Server-thread owned. A reservation survives transition from staging to publication and deletion.
    private final Map<Path, Integer> reservations = new HashMap<>();
    // A temporarily unreadable player record can still own a recovered body.
    private final Set<Path> uncertainBodies = new HashSet<>();
    private final Map<Path, PendingDelete> deletions = new LinkedHashMap<>();
    private long reservedBytes;
    private final CompletableFuture<Boolean> cleanup = new CompletableFuture<>();

    private ShowcaseFiles(UUID scope, Path directory, ShowcaseSavedLooks saved) throws IOException {
        this.scope = scope;
        this.directory = directory;
        this.saved = saved;
        try (var paths = Files.newDirectoryStream(saved.directory, "*.look")) {
            for (Path path : paths) {
                UUID blob = blobId(path);
                if (blob == null || !Files.isRegularFile(path, NOFOLLOW_LINKS)) continue;
                long size = Files.size(path);
                if (size > Integer.MAX_VALUE) throw new IOException("Oversized saved appearance body");
                reservations.put(path, (int) size);
                reservedBytes += size;
                if (!saved.complete()) uncertainBodies.add(path);
                else if (!saved.references(blob)) releasePackage(path);
            }
        }
    }

    private static final String STORAGE_DIRECTORY = "openysm_showcase_server";

    static synchronized ShowcaseFiles open(Path worldRoot) throws IOException {
        Path root = worldRoot.toRealPath().resolve(STORAGE_DIRECTORY);
        if (Files.notExists(root, NOFOLLOW_LINKS)) Files.createDirectory(root);
        if (!Files.isDirectory(root, NOFOLLOW_LINKS)) throw new IOException("Invalid showcase cache directory");
        Path identity = root.resolve(SCOPE_NAME);
        UUID scope;
        if (Files.notExists(identity, NOFOLLOW_LINKS)) {
            scope = UUID.randomUUID();
            Files.writeString(identity, scope.toString(), CREATE_NEW, WRITE, NOFOLLOW_LINKS);
        } else {
            if (!Files.isRegularFile(identity, NOFOLLOW_LINKS) || Files.size(identity) != 36) {
                throw new IOException("Invalid showcase server scope file");
            }
            try {
                String text = Files.readString(identity);
                scope = UUID.fromString(text);
                if (!scope.toString().equals(text)) throw new IllegalArgumentException();
            } catch (IllegalArgumentException e) {
                throw new IOException("Invalid showcase server scope UUID", e);
            }
        }
        try (var directories = Files.newDirectoryStream(root)) {
            for (Path oldRun : directories) {
                if (!RUN_NAME.matcher(oldRun.getFileName().toString()).matches()) continue;
                RunState state = RUNS.get(oldRun);
                if (state == RunState.CLOSING) continue;
                if (state == RunState.ACTIVE || !sweep(oldRun)) {
                    throw new IOException("Previous showcase session could not be cleaned: " + oldRun);
                }
            }
        }
        var saved = new ShowcaseSavedLooks(root);
        Path directory = Files.createTempDirectory(root, "session-");
        var files = new ShowcaseFiles(scope, directory, saved);
        RUNS.put(directory, RunState.ACTIVE);
        return files;
    }

    Path reservePackage(int expectedBytes) {
        if (expectedBytes <= 0 || expectedBytes > STORAGE_LIMIT - reservedBytes || reservations.size() >= FILE_LIMIT) return null;
        Path path = directory.resolve("pack-" + UUID.randomUUID() + ".part");
        reservations.put(path, expectedBytes);
        reservedBytes += expectedBytes;
        return path;
    }

    private UUID blobId(Path path) {
        if (!path.getParent().equals(saved.directory)) return null;
        String name = path.getFileName().toString();
        if (name.length() != 41 || !name.endsWith(".look")) return null;
        try {
            UUID id = UUID.fromString(name.substring(0, 36));
            return path.equals(saved.packagePath(id)) ? id : null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    /** Move a verified staged body before it is visible to any download worker. */
    Path preservePackage(Path source) throws IOException {
        if (blobId(source) != null) return source;
        Integer bytes = reservations.get(source);
        if (bytes == null || deletions.containsKey(source)) throw new IOException("Unreserved appearance body");
        Path target = saved.packagePath(UUID.randomUUID());
        Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
        reservations.remove(source);
        reservations.put(target, bytes);
        return target;
    }

    UUID preservedId(Path path) { return blobId(path); }
    boolean retained(Path path) {
        UUID blob = blobId(path);
        return blob != null && (saved.references(blob) || uncertainBodies.contains(path));
    }

    boolean usableSavedPath(Path path) { return reservations.containsKey(path) && !deletions.containsKey(path); }

    long reservedBytes() { return reservedBytes; }

    boolean writeAsync(Runnable task) {
        return submit(writers, task);
    }

    boolean readAsync(Runnable task) {
        return submit(readers, task);
    }

    void complete(Runnable callback) {
        if (RUNS.get(directory) == RunState.ACTIVE) completions.add(callback);
    }

    void drainCompletions() {
        for (Runnable done; (done = completions.poll()) != null; ) done.run();
    }

    void releasePackage(Path path) {
        if (!reservations.containsKey(path)) throw new IllegalArgumentException("Not a reserved showcase package");
        if (retained(path)) return;
        deletions.computeIfAbsent(path, ignored -> new PendingDelete());
    }

    private void deleteReservedFile(Path path) throws IOException {
        if (blobId(path) != null) {
            // Serialize shared-body deletion with open(). Once closing, the next session owns recovery.
            synchronized (ShowcaseFiles.class) {
                if (RUNS.get(directory) == RunState.ACTIVE) deleteBody(path);
            }
        } else {
            deleteBody(path);
        }
    }

    private static void deleteBody(Path path) throws IOException {
        if (!Files.isDirectory(path.getParent(), NOFOLLOW_LINKS)) throw new IOException("Showcase body directory missing");
        Files.deleteIfExists(path);
    }

    void retryDeletes(long now) {
        int scheduled = 0;
        for (var entry : deletions.entrySet()) {
            Path path = entry.getKey();
            PendingDelete deletion = entry.getValue();
            if (deletion.working || deletion.failed && now - deletion.attemptedAt < DELETE_RETRY_NANOS) continue;
            if (!writeAsync(() -> {
                IOException failure = null;
                try {
                    deleteReservedFile(path);
                } catch (IOException e) {
                    failure = e;
                }
                IOException result = failure;
                complete(() -> finishDelete(path, deletion, result));
            })) break;
            deletion.working = true;
            deletion.attemptedAt = now;
            if (++scheduled == 8) break;
        }
    }

    private void finishDelete(Path path, PendingDelete deletion, IOException failure) {
        deletion.working = false;
        if (failure == null) {
            deletions.remove(path);
            reservedBytes -= reservations.remove(path);
        } else {
            if (!deletion.failed) OpenYsmShowcase.LOGGER.warn("[Showcase] Will retry temporary package deletion {}", path, failure);
            deletion.failed = true;
        }
    }

    private static final class PendingDelete {
        boolean working;
        boolean failed;
        long attemptedAt;
    }

    static void writeWindow(Path path, int offset, List<byte[]> chunks) throws IOException {
        try (FileChannel channel = offset == 0
                ? FileChannel.open(path, CREATE_NEW, WRITE, NOFOLLOW_LINKS)
                : FileChannel.open(path, WRITE, NOFOLLOW_LINKS)) {
            if (channel.size() != offset) throw new IOException("Unexpected showcase staging size");
            channel.position(offset);
            ByteBuffer[] buffers = new ByteBuffer[chunks.size()];
            long remaining = 0;
            for (int i = 0; i < buffers.length; i++) {
                byte[] bytes = chunks.get(i);
                buffers[i] = ByteBuffer.wrap(bytes);
                remaining += bytes.length;
            }
            while (remaining > 0) remaining -= channel.write(buffers);
        }
    }

    static Validation validate(Path path, Offer offer) {
        return validate(path, offer, LookPackage.Profile.CURRENT);
    }

    static Validation validate(Path path, Offer offer, LookPackage.Profile profile) {
        try {
            return verifyDescriptor(LookPackage.verifyBody(path, offer.packedBytes(), offer.unpackedBytes(), profile), offer);
        } catch (IOException | RuntimeException e) {
            return invalidPackage(e);
        }
    }

    /** The network decoder already allocated these chunks. Validate the same bytes without staging a copy. */
    static Validation validate(List<byte[]> chunks, Offer offer) {
        return validate(chunks, offer, LookPackage.Profile.CURRENT);
    }

    static Validation validate(List<byte[]> chunks, Offer offer, LookPackage.Profile profile) {
        try (var source = new ChunkInput(chunks)) {
            return verifyDescriptor(LookPackage.verifyBody(source, offer.packedBytes(), offer.unpackedBytes(), profile), offer);
        } catch (IOException | RuntimeException e) {
            return invalidPackage(e);
        }
    }

    static boolean legacyCompatible(Path path, Offer offer) {
        try {
            return verifyDescriptor(LookPackage.verifyBody(path, offer.packedBytes(), offer.unpackedBytes(),
                    LookPackage.Profile.V17), offer).descriptor() != null;
        } catch (IOException | RuntimeException ignored) {
            return false;
        }
    }

    static boolean legacyCompatible(List<byte[]> chunks, Offer offer) {
        try (var source = new ChunkInput(chunks)) {
            return verifyDescriptor(LookPackage.verifyBody(source, offer.packedBytes(), offer.unpackedBytes(),
                    LookPackage.Profile.V17), offer).descriptor() != null;
        } catch (IOException | RuntimeException ignored) {
            return false;
        }
    }

    private static Validation invalidPackage(Exception failure) {
        if (failure instanceof LookPackage.CodecUnavailable unavailable) {
            logCodecUnavailable(unavailable);
            return new Validation(null, "server_codec_unavailable");
        }
        String detail = failure.getMessage();
        if (detail == null || !detail.startsWith("Look package: ")) detail = failure.getClass().getSimpleName();
        return new Validation(null, "invalid_package", detail.substring(0, Math.min(160, detail.length()))
                .replace('\n', ' ').replace('\r', ' '));
    }

    static void logCodecUnavailable(LookPackage.CodecUnavailable failure) {
        if (CODEC_ERROR_LOGGED.compareAndSet(false, true)) {
            OpenYsmShowcase.LOGGER.error("[Showcase] The server could not load the Zstandard runtime for public appearances", failure);
        }
    }

    private static Validation verifyDescriptor(LookPackage.VerifiedBody verified, Offer offer) {
        var descriptor = verified.descriptor();
        if (descriptor.packedBytes() != offer.packedBytes() || descriptor.unpackedBytes() != offer.unpackedBytes()) {
            return new Validation(null, "invalid_package", "declared size differs from decoded body");
        }
        if (!descriptor.sha256().equals(offer.sha256())) return new Validation(null, "hash_mismatch");
        return new Validation(descriptor, "published", "", verified);
    }

    private static final class ChunkInput extends InputStream {
        private final List<byte[]> chunks;
        private int index;
        private int offset;

        ChunkInput(List<byte[]> chunks) { this.chunks = chunks; }

        private byte[] current() {
            while (index < chunks.size()) {
                byte[] chunk = chunks.get(index);
                if (offset < chunk.length) return chunk;
                index++;
                offset = 0;
            }
            return null;
        }

        @Override public int read() {
            byte[] chunk = current();
            return chunk == null ? -1 : chunk[offset++] & 0xff;
        }

        @Override public int read(byte[] buffer, int destination, int length) {
            Objects.checkFromIndexSize(destination, length, buffer.length);
            if (length == 0) return 0;
            byte[] chunk = current();
            if (chunk == null) return -1;
            int count = Math.min(length, chunk.length - offset);
            System.arraycopy(chunk, offset, buffer, destination, count);
            offset += count;
            return count;
        }
    }

    record Validation(LookPackage.Descriptor descriptor, String status, String detail, LookPackage.VerifiedBody verified,
                      boolean legacyCompatible) {
        Validation(LookPackage.Descriptor descriptor, String status, String detail, LookPackage.VerifiedBody verified) {
            this(descriptor, status, detail, verified, false);
        }

        Validation(LookPackage.Descriptor descriptor, String status, String detail) {
            this(descriptor, status, detail, null, false);
        }

        Validation(LookPackage.Descriptor descriptor, String status) {
            this(descriptor, status, "");
        }
    }

    static List<byte[]> readWindow(Path path, int offset, int remaining, int window) throws IOException {
        List<byte[]> chunks = new ArrayList<>(window);
        try (FileChannel channel = FileChannel.open(path, READ, NOFOLLOW_LINKS)) {
            channel.position(offset);
            while (remaining > 0 && chunks.size() < window) {
                byte[] bytes = new byte[Math.min(remaining, CHUNK_BYTES)];
                ByteBuffer buffer = ByteBuffer.wrap(bytes);
                while (buffer.hasRemaining()) {
                    if (channel.read(buffer) < 0) throw new EOFException("Truncated showcase package");
                }
                remaining -= bytes.length;
                chunks.add(bytes);
            }
        }
        // Owned by the shared read body. Transport encoders may read but never mutate these arrays.
        return List.copyOf(chunks);
    }

    CompletableFuture<Boolean> close() {
        if (!RUNS.replace(directory, RunState.ACTIVE, RunState.CLOSING)) return cleanup;
        writers.shutdown();
        readers.shutdown();
        Thread.ofPlatform().daemon(true).name("ysm-showcase-cleanup").start(() -> {
            boolean cleaned = false;
            try {
                awaitWorkers(writers);
                awaitWorkers(readers);
                cleaned = sweep(directory);
            } finally {
                completions.clear();
                RUNS.remove(directory, RunState.CLOSING);
                cleanup.complete(cleaned);
            }
        });
        return cleanup;
    }

    // Keep the closing directory protected until even interrupted cleanup has joined its workers.
    private static void awaitWorkers(ThreadPoolExecutor workers) {
        boolean interrupted = false;
        try {
            while (!workers.isTerminated()) {
                try {
                    workers.awaitTermination(Long.MAX_VALUE, TimeUnit.NANOSECONDS);
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private static ThreadPoolExecutor workers(String kind, int threads, int capacity) {
        return new ThreadPoolExecutor(threads, threads, 0, TimeUnit.SECONDS, new ArrayBlockingQueue<>(capacity),
                Thread.ofPlatform().daemon(true).name("ysm-showcase-" + kind + "-", 0).factory());
    }

    private static boolean submit(ThreadPoolExecutor executor, Runnable task) {
        try {
            executor.execute(task);
            return true;
        } catch (RejectedExecutionException e) {
            return false;
        }
    }

    private static boolean sweep(Path run) {
        if (!Files.isDirectory(run, NOFOLLOW_LINKS)) return Files.notExists(run, NOFOLLOW_LINKS);
        try (var paths = Files.newDirectoryStream(run)) {
            for (Path path : paths) {
                if (PACK_NAME.matcher(path.getFileName().toString()).matches() && Files.isRegularFile(path, NOFOLLOW_LINKS)) {
                    Files.deleteIfExists(path);
                }
            }
        } catch (IOException e) {
            OpenYsmShowcase.LOGGER.warn("[Showcase] Could not clean temporary packages in {}", run, e);
            return false;
        }
        try {
            Files.deleteIfExists(run);
            return true;
        } catch (IOException e) {
            OpenYsmShowcase.LOGGER.warn("[Showcase] Could not remove temporary path {}", run, e);
            return false;
        }
    }
}
