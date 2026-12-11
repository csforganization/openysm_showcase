package org.openysm.showcase.client;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.client.model.ModelAssemblyFactory;
import org.openysm.showcase.internal.api.network.fabric.client.YSMChannelClientImpl;
import org.openysm.showcase.network.NetworkHandler;
import org.openysm.showcase.network.message.C2SCatalogRequest;
import org.openysm.showcase.network.message.S2CCatalogPart;
import net.minecraft.client.Minecraft;
import net.minecraft.network.Connection;
import org.openysm.showcase.internal.security.YSMClientCache;
import org.openysm.showcase.internal.security.YsmCrypt;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static org.openysm.showcase.network.message.S2CCatalogPart.*;

/** Client-thread directory requests. Only one bounded window may await disk at a time. */
final class DeferredDirectoryCatalog {
    private static final int MAX_PENDING = 8;
    private static final long TIMEOUT = TimeUnit.SECONDS.toNanos(25);
    private static final long RETRY_DELAY = TimeUnit.SECONDS.toNanos(5);
    private static final long REQUEST_INTERVAL = TimeUnit.MILLISECONDS.toNanos(350);
    private static final ThreadPoolExecutor IO = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(16), job -> {
                Thread thread = new Thread(job, "YSM-Directory-Load");
                thread.setDaemon(true);
                return thread;
            });

    private final Connection connection;
    private final long token;
    private final Path cache;
    private final byte[] serverKey;
    private final byte[] clientKey;
    private final Map<String, ClientModelManager.ServerModelContext> entries;
    private final Set<String> ready = new HashSet<>();
    private final SequencedSet<String> pending = new LinkedHashSet<>();
    private final Map<String, Long> retryAt = new HashMap<>();
    private int nextRequest;
    private long nextNetworkRequest = System.nanoTime();
    private Transfer active;

    DeferredDirectoryCatalog(Connection connection, long token, Path cache, byte[] serverKey, byte[] clientKey,
                             Map<String, ClientModelManager.ServerModelContext> entries) {
        this.connection = connection;
        this.token = token;
        this.cache = cache;
        this.serverKey = serverKey.clone();
        this.clientKey = clientKey.clone();
        this.entries = Map.copyOf(entries);
    }

    Set<String> modelIds() { return entries.keySet(); }

    boolean deferred(String id) {
        return live() && entries.containsKey(id) && !ready.contains(id);
    }

    boolean request(String id) {
        if (!deferred(id)) return false;
        Long retry = retryAt.get(id);
        if ((active == null || !active.entry.modelId.equals(id)) && pending.size() < MAX_PENDING
                && (retry == null || System.nanoTime() - retry >= 0)) {
            pending.add(id);
            startNext();
        }
        return true;
    }

    void tick() {
        var transfer = active;
        if (transfer == null) return;
        long now = System.nanoTime();
        if (now - transfer.deadline >= 0) finish(transfer, null);
        else if (transfer.waitingToSend && now - nextNetworkRequest >= 0) sendWindow(transfer);
    }

    void close() {
        pending.clear();
        if (active != null) {
            cancel(active);
            active = null;
        }
    }

    private boolean live() {
        var listener = Minecraft.getInstance().getConnection();
        return listener != null && listener.getConnection() == connection && NetworkHandler.isConnectionValid(connection);
    }

    private void startNext() {
        if (active != null || pending.isEmpty() || !live()) return;
        String id = pending.removeFirst();
        var entry = entries.get(id);
        int request = ++nextRequest;
        if (request <= 0) return;
        Path cachedFile = cache.resolve(YSMClientCache.generateCacheFileName(entry.hash1, entry.hash2, clientKey));
        Transfer transfer = new Transfer(entry, request, cachedFile, cache.resolve(".directory-" + UUID.randomUUID() + ".part"));
        active = transfer;
        touch(transfer);
        submit(transfer, () -> {
            ModelAssembly assembly = null;
            try {
                if (Files.isRegularFile(cachedFile, LinkOption.NOFOLLOW_LINKS)) {
                    byte[] bytes = readBounded(cachedFile);
                    if (YsmCrypt.verifyServerCache(bytes, entry.hash1, entry.hash2)) assembly = build(transfer, bytes);
                }
            } catch (Exception e) {
                OpenYsmShowcase.LOGGER.debug("Could not reuse encrypted directory cache for {}", id, e);
            }
            ModelAssembly loaded = assembly;
            Minecraft.getInstance().execute(() -> {
                if (loaded != null) finish(transfer, loaded);
                else if (active == transfer && live()) sendWindow(transfer);
            });
        });
    }

    private void sendWindow(Transfer t) {
        if (active != t || !live()) return;
        if (t.received == 0) {
            long now = System.nanoTime();
            if (now - nextNetworkRequest < 0) {
                t.waitingToSend = true;
                return;
            }
            nextNetworkRequest = now + REQUEST_INTERVAL;
        }
        t.waitingToSend = false;
        t.receiving = true;
        touch(t);
        YSMChannelClientImpl.sendToServer(connection, new C2SCatalogRequest(token, t.request, t.entry.uuid, t.received));
    }

    void receive(Connection sender, S2CCatalogPart part) {
        Transfer t = active;
        if (!live() || sender != connection || t == null || !t.receiving || part.catalog() != token
                || part.request() != t.request || !part.hash().equals(t.entry.uuid)) return;
        if (part.total() <= t.received || part.total() > MAX_BODY_BYTES || part.offset() != t.received
                || (t.total != 0 && t.total != part.total())
                || part.bytes().length != Math.min(PART_BYTES, part.total() - t.received)) {
            finish(t, null);
            return;
        }
        t.total = part.total();
        t.received += part.bytes().length;
        t.window.add(part.bytes());
        touch(t);
        boolean done = t.received == t.total;
        if (!done && t.received % WINDOW_BYTES != 0) return;

        t.receiving = false;
        var chunks = List.copyOf(t.window);
        t.window.clear();
        submit(t, () -> writeWindow(t, chunks, done));
    }

    private void writeWindow(Transfer t, List<byte[]> chunks, boolean done) {
        ModelAssembly loaded = null;
        try {
            if (t.cancelled) return;
            if (t.written == 0) Files.createDirectories(cache);
            OpenOption mode = t.written == 0 ? StandardOpenOption.CREATE_NEW : StandardOpenOption.APPEND;
            try (FileChannel channel = FileChannel.open(t.temporary, StandardOpenOption.WRITE, mode, LinkOption.NOFOLLOW_LINKS)) {
                for (byte[] chunk : chunks) {
                    ByteBuffer buf = ByteBuffer.wrap(chunk);
                    while (buf.hasRemaining()) channel.write(buf);
                    t.written += chunk.length;
                }
            }
            if (!done) {
                Minecraft.getInstance().execute(() -> sendWindow(t));
                return;
            }
            if (t.cancelled) return;
            byte[] serverBytes = readBounded(t.temporary);
            if (!YsmCrypt.verifyServerCache(serverBytes, t.entry.hash1, t.entry.hash2)) throw new IOException("Directory body checksum mismatch");
            byte[] clientBytes = YsmCrypt.transcodeServerDataToClientCache(serverBytes, serverKey, clientKey, t.entry.hash1, t.entry.hash2);
            // Only encrypted copies are ever written to disk.
            Files.write(t.temporary, clientBytes, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS);
            loaded = build(t, clientBytes);
            if (loaded != null && !t.cancelled) {
                try {
                    Files.move(t.temporary, t.cachedFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException e) {
                    OpenYsmShowcase.LOGGER.debug("Could not commit encrypted directory cache for {}", t.entry.modelId, e);
                }
            }
        } catch (Exception e) {
            OpenYsmShowcase.LOGGER.debug("Could not prepare directory model {}", t.entry.modelId, e);
        } finally {
            if (done || t.cancelled) deleteTemporary(t);
        }
        ModelAssembly result = loaded;
        Minecraft.getInstance().execute(() -> finish(t, result));
    }

    private ModelAssembly build(Transfer t, byte[] clientBytes) throws Exception {
        if (t.cancelled) return null;
        var payload = YsmCrypt.readInPlace(clientBytes, clientKey);
        ClientModelInfo parsed = ClientModelManager.parseCachedModel(payload, t.entry.modelId);
        return t.cancelled ? null : ModelAssemblyFactory.buildAssembly(parsed, false);
    }

    private static byte[] readBounded(Path file) throws IOException {
        if (Files.size(file) > MAX_BODY_BYTES) throw new IOException("Directory cache exceeds transfer limit");
        try (var in = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            byte[] data = in.readNBytes(MAX_BODY_BYTES + 1);
            if (data.length > MAX_BODY_BYTES) throw new IOException("Directory cache exceeds transfer limit");
            return data;
        }
    }

    private void finish(Transfer t, ModelAssembly loaded) {
        if (active != t) {
            if (loaded != null) ClientModelManager.releaseModelAssembly(loaded);
            return;
        }
        active = null;
        cancel(t);
        if (!live()) {
            if (loaded != null) ClientModelManager.releaseModelAssembly(loaded);
            pending.clear();
            return;
        }
        if (loaded == null) retryAt.put(t.entry.modelId, System.nanoTime() + RETRY_DELAY);
        else {
            retryAt.remove(t.entry.modelId);
            ready.add(t.entry.modelId);
            ClientModelManager.installDirectoryAssembly(this, t.entry.modelId, loaded);
        }
        startNext();
    }

    private static void touch(Transfer t) {
        t.deadline = System.nanoTime() + TIMEOUT;
    }

    private void submit(Transfer t, Runnable task) {
        try {
            IO.execute(task);
        } catch (RejectedExecutionException e) {
            finish(t, null);
        }
    }

    private static void cancel(Transfer t) {
        t.cancelled = true;
        t.window.clear();
        try {
            IO.execute(() -> deleteTemporary(t));
        } catch (RejectedExecutionException e) {
            OpenYsmShowcase.LOGGER.debug("Could not queue cleanup of directory cache temporary file", e);
        }
    }

    private static void deleteTemporary(Transfer t) {
        try {
            Files.deleteIfExists(t.temporary);
        } catch (IOException e) {
            OpenYsmShowcase.LOGGER.debug("Could not clean up directory cache temporary file", e);
        }
    }

    private static final class Transfer {
        final ClientModelManager.ServerModelContext entry;
        final int request;
        final Path cachedFile;
        final Path temporary;
        final List<byte[]> window = new ArrayList<>(WINDOW_BYTES / PART_BYTES);
        int received;
        int total;
        int written;
        long deadline;
        boolean receiving;
        boolean waitingToSend;
        volatile boolean cancelled;

        Transfer(ClientModelManager.ServerModelContext entry, int request, Path cachedFile, Path temporary) {
            this.entry = entry;
            this.request = request;
            this.cachedFile = cachedFile;
            this.temporary = temporary;
        }
    }
}
