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
import org.openysm.showcase.internal.zstd.ZstdUtil.OutputLimitException;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

import static org.openysm.showcase.network.message.S2CCatalogPart.*;

/** Client-thread directory requests. Only one bounded window may await disk at a time. */
final class DeferredDirectoryCatalog {
    private static final int MAX_PENDING = 8;
    private static final int MAX_DECODED_CACHE_BYTES = 256 * 1024 * 1024;
    private static final long TIMEOUT = TimeUnit.SECONDS.toNanos(25);
    private static final long REQUEST_INTERVAL = TimeUnit.MILLISECONDS.toNanos(350);
    private static final DirectoryTransferIo IO = new DirectoryTransferIo(8);

    private final Connection connection;
    private final long token;
    private final Path cache;
    private final byte[] serverKey;
    private final byte[] clientKey;
    private final Map<String, ClientModelManager.ServerModelContext> entries;
    private final Set<String> ready = new HashSet<>();
    private final SequencedSet<String> pending = new LinkedHashSet<>();
    private final DirectoryRetryPolicy retry = new DirectoryRetryPolicy();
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
        if ((active == null || !active.entry.modelId.equals(id)) && pending.size() < MAX_PENDING
                && retry.allows(id, System.nanoTime())) {
            pending.add(id);
            startNext();
        }
        return true;
    }

    void tick() {
        var transfer = active;
        if (transfer == null) {
            startNext();
            return;
        }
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
        if (nextRequest == Integer.MAX_VALUE) return;
        var lease = IO.tryAcquire();
        if (lease == null) return;
        String id = pending.removeFirst();
        var entry = entries.get(id);
        Path cachedFile = cache.resolve(YSMClientCache.generateCacheFileName(entry.hash1, entry.hash2, clientKey));
        var temporary = cache.resolve(".directory-" + UUID.randomUUID() + ".part");
        Transfer transfer = new Transfer(entry, ++nextRequest, cachedFile, temporary, lease);
        active = transfer;
        touch(transfer);
        lease.execute(() -> {
            if (transfer.cancelled) return;
            ModelAssembly assembly = null;
            try {
                if (Files.isRegularFile(cachedFile, LinkOption.NOFOLLOW_LINKS)) {
                    byte[] bytes = DirectoryCacheBody.read(cachedFile, 0, () -> transfer.cancelled);
                    if (!transfer.cancelled && YsmCrypt.verifyServerCache(bytes, entry.hash1, entry.hash2)) assembly = build(transfer, bytes);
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
        t.lease.execute(() -> writeWindow(t, chunks, done));
    }

    private void writeWindow(Transfer t, List<byte[]> chunks, boolean done) {
        ModelAssembly loaded = null;
        boolean awaitingNext = false;
        boolean overLimit = false;
        try {
            if (t.cancelled) return;
            if (t.written == 0) Files.createDirectories(cache);
            OpenOption mode = t.written == 0 ? StandardOpenOption.CREATE_NEW : StandardOpenOption.APPEND;
            try (FileChannel channel = FileChannel.open(t.temporary, StandardOpenOption.WRITE, mode, LinkOption.NOFOLLOW_LINKS)) {
                t.ownsTemporary = true;
                for (byte[] chunk : chunks) {
                    if (t.cancelled) return;
                    ByteBuffer buf = ByteBuffer.wrap(chunk);
                    while (buf.hasRemaining()) channel.write(buf);
                    t.written += chunk.length;
                }
            }
            if (!done) {
                Minecraft.getInstance().execute(() -> sendWindow(t));
                awaitingNext = true;
                return;
            }
            if (t.cancelled) return;
            byte[] serverBytes = DirectoryCacheBody.read(t.temporary, t.total, () -> t.cancelled);
            if (t.cancelled) return;
            if (!YsmCrypt.verifyServerCache(serverBytes, t.entry.hash1, t.entry.hash2)) throw new IOException("Directory body checksum mismatch");
            if (t.cancelled) return;
            byte[] clientBytes = YsmCrypt.transcodeServerDataToClientCache(serverBytes, serverKey, clientKey, t.entry.hash1, t.entry.hash2);
            if (t.cancelled) return;
            // Only encrypted copies are ever written to disk.
            Files.write(t.temporary, clientBytes, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS);
            loaded = build(t, clientBytes);
            if (loaded != null && !t.cancelled) {
                try {
                    Files.move(t.temporary, t.cachedFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                    t.ownsTemporary = false;
                } catch (IOException e) {
                    OpenYsmShowcase.LOGGER.debug("Could not commit encrypted directory cache for {}", t.entry.modelId, e);
                }
            }
        } catch (OutputLimitException limit) {
            // Only a checked download can make this decision; a local cache miss still falls back to the server.
            overLimit = true;
            OpenYsmShowcase.LOGGER.debug("Directory model {} exceeds the decoded cache limit", t.entry.modelId);
        } catch (Exception e) {
            OpenYsmShowcase.LOGGER.debug("Could not prepare directory model {}", t.entry.modelId, e);
        } finally {
            if (!awaitingNext || t.cancelled) deleteTemporary(t);
        }
        ModelAssembly result = loaded;
        boolean decodeLimitExceeded = overLimit;
        Minecraft.getInstance().execute(() -> finish(t, result, decodeLimitExceeded));
    }

    private ModelAssembly build(Transfer t, byte[] clientBytes) throws Exception {
        if (t.cancelled) return null;
        var payload = YsmCrypt.readInPlace(clientBytes, clientKey, MAX_DECODED_CACHE_BYTES);
        if (t.cancelled) return null;
        ClientModelInfo parsed = ClientModelManager.parseCachedModel(payload, t.entry.modelId);
        return t.cancelled ? null : ModelAssemblyFactory.buildAssembly(parsed, false);
    }

    private void finish(Transfer t, ModelAssembly loaded) {
        finish(t, loaded, false);
    }

    private void finish(Transfer t, ModelAssembly loaded, boolean decodeLimitExceeded) {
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
        if (loaded == null) retry.failed(t.entry.modelId, System.nanoTime(), decodeLimitExceeded);
        else {
            retry.loaded(t.entry.modelId);
            ready.add(t.entry.modelId);
            ClientModelManager.installDirectoryAssembly(this, t.entry.modelId, loaded);
        }
        startNext();
    }

    private static void touch(Transfer t) {
        t.deadline = System.nanoTime() + TIMEOUT;
    }

    private static void cancel(Transfer t) {
        t.cancelled = true;
        t.window.clear();
        t.lease.close(() -> deleteTemporary(t));
    }

    private static void deleteTemporary(Transfer t) {
        if (!t.ownsTemporary) return;
        try {
            Files.deleteIfExists(t.temporary);
            t.ownsTemporary = false;
        } catch (IOException e) {
            OpenYsmShowcase.LOGGER.debug("Could not clean up directory cache temporary file", e);
        }
    }

    private static final class Transfer {
        final ClientModelManager.ServerModelContext entry;
        final int request;
        final Path cachedFile;
        final Path temporary;
        final DirectoryTransferIo.Lease lease;
        final List<byte[]> window = new ArrayList<>(WINDOW_BYTES / PART_BYTES);
        int received;
        int total;
        int written;
        boolean ownsTemporary; // IO worker only
        long deadline;
        boolean receiving;
        boolean waitingToSend;
        volatile boolean cancelled;

        Transfer(ClientModelManager.ServerModelContext entry, int request, Path cachedFile, Path temporary,
                 DirectoryTransferIo.Lease lease) {
            this.entry = entry;
            this.request = request;
            this.cachedFile = cachedFile;
            this.temporary = temporary;
            this.lease = lease;
        }
    }
}
