package org.openysm.showcase.publication.server;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.publication.LookPackage;
import org.openysm.showcase.publication.LookProtocol.*;
import org.openysm.showcase.publication.server.ShowcaseServer.Peer;

import java.io.IOException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.regex.Pattern;

import static org.openysm.showcase.publication.LookProtocol.CHUNK_BYTES;
import static org.openysm.showcase.publication.LookProtocol.MAX_PULLS_GLOBAL;
import static org.openysm.showcase.publication.LookProtocol.MAX_UNPACKED;
import static org.openysm.showcase.publication.LookProtocol.MAX_UPLOADS_GLOBAL;
import static org.openysm.showcase.publication.LookProtocol.PULL_WINDOW;

/** Runs on the server thread. Workers hold their own read references. */
final class ShowcaseTransfers {
    private static final int MAX_TEXTURE_CHECKS = 4;
    private static final int MAX_SAVED_VERIFICATION_WAITERS = MAX_UPLOADS_GLOBAL + MAX_PULLS_GLOBAL + MAX_TEXTURE_CHECKS;
    private static final long TEXTURE_CACHE_BYTES = 32L * 1024 * 1024;
    private static final long TIMEOUT = TimeUnit.SECONDS.toNanos(30);
    private static final int MAX_SENDS_PER_TICK = 256;
    private static final int MAX_BUFFERED_CHUNKS = 8 * PULL_WINDOW; // 1.5 MiB maximum
    private static final long READ_AHEAD_SECONDS = 12;
    private static final int MAX_BUFFERED_UPLOAD_BYTES = 16 * 1024 * 1024;
    private static final int MAX_MEMORY_PACKAGE_BYTES = 4 * 1024 * 1024;
    private static final long WINDOW_REUSE_NANOS = TimeUnit.MILLISECONDS.toNanos(250);
    // Leave time for first-chunk delivery within the client's 400-tick timeout, even at minimum bandwidth.
    private static final long SEND_TIMEOUT = TimeUnit.SECONDS.toNanos(17);
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");

    interface Host {
        Limits limits();
        long now();
        int bandwidthMbps();
        boolean canChoose(Peer peer);
        default boolean currentUpload(Peer peer, long intent) { return intent == peer.intent && peer.mode == Mode.PUBLIC; }
        default boolean canUpload(Peer peer, long intent) { return canChoose(peer); }
        default boolean offerAllowed(Peer peer, long intent) { return peer.offerAllowed; }
        default void offerAllowed(Peer peer, long intent, boolean allowed) { peer.offerAllowed = allowed; }
        default String maidPullBlockReason(Peer actor, Pull pull) { return "denied"; }
        default ShowcaseSavedLooks.Entry maidEntry(Peer actor, Pull pull) { return null; }
        boolean send(Peer peer, Reply reply);
        Peer peer(UUID id);
        boolean connected(Peer peer);
        boolean hasLegacyOverride(Peer peer);
        boolean sameLevel(Peer viewer, Peer owner);
        String pullBlockReason(Peer viewer, Peer owner);
        default String inspectionPullBlockReason(Peer actor, Pull pull) { return "denied"; }
        default ShowcaseSavedLooks.Entry inspectionEntry(Peer actor, Pull pull) { return null; }
        void publish(Peer peer, Offer offer, Content content);
    }

    private final Host server;
    private final ShowcaseFiles files;
    private final Map<String, Content> contents = new HashMap<>();
    // Pending validation keeps the exact saved body on disk until its worker completes.
    private final Map<Path, Integer> savedReads = new HashMap<>();
    private final Map<SavedBodyKey, List<Consumer<ShowcaseFiles.Validation>>> savedVerifications = new HashMap<>();
    private final Map<Path, LookPackage.VerifiedBody> savedTextures = new LinkedHashMap<>(16, 0.75f, true);
    private long textureCacheBytes;
    private int checkingTextures;
    private final Set<Upload> uploads = new LinkedHashSet<>();
    private final Set<Download> downloads = new LinkedHashSet<>();
    private final LinkedHashSet<Download> ready = new LinkedHashSet<>();
    // Queued reads have no reserved payload; reading and ready windows share one global budget.
    private final Map<WindowKey, ReadWindow> windows = new LinkedHashMap<>();
    private final LinkedHashSet<ReadWindow> pendingReads = new LinkedHashSet<>();
    private int bufferedUploadBytes;
    private int peakBufferedUploadBytes;
    private long directValidations;
    private long stagedValidations;
    private int readingWindows;
    private int bufferedWindows;
    private int peakBufferedWindows;
    private int bufferedChunks;
    private int peakBufferedChunks;
    private long physicalWindows;
    private long coalescedWindows;
    private long reusedWindows;
    private long readBytes;
    private long skippedWindows;
    private long trackingChecks;
    private double bandwidth;
    private long bandwidthAt;
    private long nextRejectionLog;

    ShowcaseTransfers(Host server, ShowcaseFiles files) {
        this.server = server;
        this.files = files;
    }

    void offer(Peer peer, Offer offer, long now) {
        Limits limits = server.limits();
        String reason = null;
        if (!server.currentUpload(peer, offer.intent())) reason = "stale";
        else if (!server.canUpload(peer, offer.intent())) reason = "switch_denied";
        else if (peer.upload != null) {
            // Replaying the same offer must not terminate the active upload on the client.
            if (peer.upload.offer.intent() == offer.intent()) return;
            reason = "busy";
        } else if (!server.offerAllowed(peer, offer.intent())) reason = "stale";
        else if (!limits.uploads()) reason = "uploads_disabled";
        else if (offer.packedBytes() <= 8 || offer.unpackedBytes() <= 0) reason = "invalid_offer";
        else if (offer.packedBytes() > limits.packedLimit()) reason = "size_limit";
        else if (offer.unpackedBytes() > MAX_UNPACKED) reason = "pack_unpacked";
        else if (!SHA256.matcher(offer.sha256()).matches() || !ShowcaseServer.safeText(offer.label(), false)
                || !ShowcaseServer.safeText(offer.texture(), true)) reason = "invalid_offer";
        else if (uploads.size() >= limits.uploadsGlobal()) reason = "busy";
        if (reason != null) {
            server.send(peer, new UploadResult(offer.intent(), false, reason));
            return;
        }
        var wanted = new LookPackage.Descriptor(offer.sha256(), offer.packedBytes(), offer.unpackedBytes());
        Content reuse = contents.get(wanted.sha256());
        if (reuse != null && !reuse.descriptor.equals(wanted)) {
            server.send(peer, new UploadResult(offer.intent(), false, "invalid_offer"));
            return;
        }
        var saved = reuse == null ? files.saved.findBody(wanted) : null;
        if (saved == null) {
            admitUpload(peer, offer, reuse, now);
            return;
        }
        // Count disk verification against the same upload limit; a new account does not need a
        // second reservation for a body already saved by another account before a restart.
        var pending = new Upload(peer, offer, null, null, 0, now);
        pending.working = true;
        server.offerAllowed(peer, offer.intent(), false);
        peer.upload = pending;
        uploads.add(pending);
        restoreSaved(saved, restored -> {
            pending.working = false;
            if (peer.upload != pending) {
                retireUpload(pending);
                return;
            }
            if (!server.connected(peer) || !server.currentUpload(peer, offer.intent())) {
                stopUpload(peer, null);
                return;
            }
            long resumed = server.now();
            if (resumed - pending.lastProgress >= TIMEOUT) {
                stopUpload(peer, "timeout");
                return;
            }
            enforceUploadPolicy(peer);
            if (peer.upload != pending) return;
            if (restored.codecUnavailable()) {
                stopUpload(peer, restored.failureStatus("unavailable"));
                return;
            }
            peer.upload = null;
            retireUpload(pending);
            admitUpload(peer, offer, restored.content(), resumed);
        });
    }

    private void admitUpload(Peer peer, Offer offer, Content reuse, long now) {
        Path path = reuse == null ? files.reservePackage(offer.packedBytes()) : null;
        if (reuse == null && path == null) {
            logRejection(offer, "storage_limit", "", now);
            server.send(peer, new UploadResult(offer.intent(), false, "storage_limit"));
            return;
        }
        int memoryBytes = reuse == null && offer.packedBytes() <= MAX_MEMORY_PACKAGE_BYTES
                && offer.packedBytes() <= MAX_BUFFERED_UPLOAD_BYTES - bufferedUploadBytes ? offer.packedBytes() : 0;
        Upload upload = new Upload(peer, offer, path, reuse, memoryBytes, now);
        bufferedUploadBytes += memoryBytes;
        peakBufferedUploadBytes = Math.max(peakBufferedUploadBytes, bufferedUploadBytes);
        if (reuse != null) reuse.references++;
        server.offerAllowed(peer, offer.intent(), false);
        peer.upload = upload;
        uploads.add(upload);
        permit(upload);
    }

    void uploadPart(Peer peer, UploadPart part, long now) {
        Upload upload = peer.upload;
        if (upload == null || upload.offer.intent() != part.intent()) return;
        enforceUploadPolicy(peer);
        if (peer.upload != upload) return;
        int remaining = upload.offer.packedBytes() - upload.offset;
        if (upload.working || upload.window < 1 || part.offset() != upload.offset || remaining <= 0
                || part.bytes().length != Math.min(remaining, CHUNK_BYTES)) {
            stopUpload(peer, "invalid_chunk");
            return;
        }
        upload.chunks.add(part.bytes());
        upload.offset += part.bytes().length;
        upload.window--;
        upload.lastProgress = now;
        boolean last = upload.offset == upload.offer.packedBytes();
        if (last || upload.window == 0) {
            if (!last && upload.memoryBytes != 0) permit(upload);
            else flush(upload, last);
        }
    }

    private void permit(Upload upload) {
        int chunksLeft = Math.ceilDiv(upload.offer.packedBytes() - upload.offset, CHUNK_BYTES);
        upload.window = Math.min(chunksLeft, server.limits().uploadWindow());
        if (!server.send(upload.owner, new UploadPermit(upload.offer.intent(), upload.offset, upload.window))) {
            stopUpload(upload.owner, null);
        }
    }

    private void flush(Upload upload, boolean last) {
        List<byte[]> chunks = List.copyOf(upload.chunks);
        upload.chunks.clear();
        int start = upload.written;
        int end = upload.offset;
        upload.working = true;
        if (!files.writeAsync(() -> {
            ShowcaseFiles.Validation result = processUploadWindow(upload, chunks, start, last);
            files.complete(() -> flushed(upload, end, result));
        })) {
            upload.working = false;
            stopUpload(upload.owner, "busy");
        }
    }

    private static ShowcaseFiles.Validation processUploadWindow(Upload upload, List<byte[]> chunks, int start, boolean last) {
        if (upload.cancelled) return null;
        try {
            if (upload.reuse != null) {
                for (byte[] chunk : chunks) upload.digest.update(chunk);
                if (!last) return null;
                String digest = HexFormat.of().formatHex(upload.digest.digest());
                return digest.equals(upload.reuse.descriptor.sha256())
                        ? new ShowcaseFiles.Validation(upload.reuse.descriptor, "published", "", null,
                        upload.reuse.legacyCompatible)
                        : new ShowcaseFiles.Validation(null, "hash_mismatch");
            }
            if (upload.memoryBytes != 0) {
                var result = ShowcaseFiles.validate(chunks, upload.offer,
                        upload.owner.dialect == Dialect.V17 ? LookPackage.Profile.V17 : LookPackage.Profile.CURRENT);
                if (result.descriptor() != null) {
                    result = new ShowcaseFiles.Validation(result.descriptor(), result.status(), result.detail(),
                            result.verified(), upload.owner.dialect == Dialect.V17
                                    || ShowcaseFiles.legacyCompatible(chunks, upload.offer));
                }
                if (result.descriptor() != null && !upload.cancelled) ShowcaseFiles.writeWindow(upload.path, 0, chunks);
                return result;
            }
            ShowcaseFiles.writeWindow(upload.path, start, chunks);
            if (!last || upload.cancelled) return null;
            var result = ShowcaseFiles.validate(upload.path, upload.offer,
                    upload.owner.dialect == Dialect.V17 ? LookPackage.Profile.V17 : LookPackage.Profile.CURRENT);
            return result.descriptor() == null ? result
                    : new ShowcaseFiles.Validation(result.descriptor(), result.status(), result.detail(), result.verified(),
                    upload.owner.dialect == Dialect.V17 || ShowcaseFiles.legacyCompatible(upload.path, upload.offer));
        } catch (IOException | RuntimeException e) {
            return new ShowcaseFiles.Validation(null, "io_error");
        }
    }

    private void flushed(Upload upload, int offset, ShowcaseFiles.Validation result) {
        upload.working = false;
        if (upload.reuse == null && result != null && result.descriptor() != null) {
            if (upload.memoryBytes != 0) directValidations++;
            else stagedValidations++;
        }
        Peer peer = upload.owner;
        if (peer.upload != upload) {
            dispose(upload);
            return;
        }
        if (!server.connected(peer) || !server.currentUpload(peer, upload.offer.intent())) {
            stopUpload(peer, null);
            return;
        }
        if (server.now() - upload.lastProgress >= TIMEOUT) {
            stopUpload(peer, "timeout");
            return;
        }
        enforceUploadPolicy(peer);
        if (peer.upload != upload) return;
        upload.written = offset;
        upload.lastProgress = server.now();
        if (result == null) {
            permit(upload);
        } else if (result.descriptor() == null) {
            String route = upload.reuse != null ? "shared" : upload.memoryBytes != 0 ? "memory" : "file";
            logRejection(upload.offer, result.status(), route + ": " + result.detail(), server.now());
            stopUpload(peer, result.status());
        } else if (peer.dialect == Dialect.V17 && !result.legacyCompatible()) {
            // Deduplication proves byte ownership, not that the publisher can read those bytes.
            stopUpload(peer, "incompatible");
        } else {
            // Only bytes received and verified for this connection can acquire a publication reference.
            Content content = contents.get(result.descriptor().sha256());
            if (upload.reuse != null) {
                // Transfer the verification reference directly to the new publication.
                retireUpload(upload);
                content = upload.reuse;
            } else {
                if (content == null) {
                    content = new Content(upload.path, result.descriptor(), result.legacyCompatible());
                    contents.put(result.descriptor().sha256(), content);
                    retireUpload(upload);
                } else {
                    dispose(upload);
                }
                content.references++;
            }
            peer.upload = null;
            server.publish(peer, upload.offer, content);
            if (result.verified() != null) rememberTextures(content.path, result.verified());
        }
    }

    private void logRejection(Offer offer, String status, String detail, long now) {
        if (nextRejectionLog != 0 && now - nextRejectionLog < 0) return;
        nextRejectionLog = now + TimeUnit.SECONDS.toNanos(5);
        OpenYsmShowcase.LOGGER.warn("[Showcase] Upload rejected: {} (SHA-256 {}…, packed={}, unpacked={}) {}",
                status, offer.sha256().substring(0, 12), offer.packedBytes(), offer.unpackedBytes(), detail);
    }

    void enforceUploadPolicy(Peer peer) {
        Upload upload = peer.upload;
        if (upload == null) return;
        Limits limits = server.limits();
        if (!server.canUpload(peer, upload.offer.intent())) stopUpload(peer, "switch_denied");
        else if (!limits.uploads()) stopUpload(peer, "uploads_disabled");
        else if (upload.offer.packedBytes() > limits.packedLimit()) stopUpload(peer, "size_limit");
    }

    void stopUpload(Peer peer, String status) {
        Upload upload = peer.upload;
        if (upload == null) return;
        peer.upload = null;
        upload.cancelled = true;
        upload.chunks.clear();
        if (!upload.working) dispose(upload);
        if (status != null) server.send(peer, new UploadResult(upload.offer.intent(), false, status));
    }

    private void retireUpload(Upload upload) {
        if (!uploads.remove(upload)) throw new IllegalStateException("Upload reservation already released");
        bufferedUploadBytes -= upload.memoryBytes;
    }

    private void dispose(Upload upload) {
        retireUpload(upload);
        if (upload.reuse != null) release(upload.reuse);
        else if (upload.path != null) files.releasePackage(upload.path);
    }

    void pull(Peer viewer, Pull request, long now) {
        if (request.id() <= viewer.lastPull) {
            // An active ID still belongs to its original transfer; do not send a second terminal reply for it.
            if (!viewer.downloads.containsKey(request.id())) server.send(viewer, new PullFailed(request.id(), "stale"));
            return;
        }
        viewer.lastPull = request.id();
        if (request.maid() && request.inspectionId() != 0) {
            server.send(viewer, new PullFailed(request.id(), "denied"));
            return;
        }
        if (request.maid() || request.inspectionId() != 0) {
            pullSaved(viewer, request, now);
            return;
        }
        Peer target = server.peer(request.target());
        String block = pullBlockReason(viewer, target, request, true);
        if (block == null && (target.content == null || server.hasLegacyOverride(target))) block = "unavailable";
        if (block == null && !target.content.supports(viewer)) block = "incompatible";
        if (block == null && pullLimitReached(viewer, target.content.descriptor)) block = "busy";
        if (block != null) {
            server.send(viewer, new PullFailed(request.id(), block));
            return;
        }
        var download = new Download(viewer, target, null, request, now);
        register(download);
        startDownload(download, target.content);
    }

    private String savedPullBlockReason(Peer actor, Pull request) {
        return request.maid() ? server.maidPullBlockReason(actor, request) : server.inspectionPullBlockReason(actor, request);
    }

    private ShowcaseSavedLooks.Entry savedPullEntry(Peer actor, Pull request) {
        return request.maid() ? server.maidEntry(actor, request) : server.inspectionEntry(actor, request);
    }

    private void pullSaved(Peer actor, Pull request, long now) {
        String block = savedPullBlockReason(actor, request);
        var saved = block == null ? savedPullEntry(actor, request) : null;
        if (block == null && (saved == null || saved.body() == null)) block = "stale";
        if (block == null && pullLimitReached(actor, saved.body())) block = "busy";
        if (block != null) {
            server.send(actor, new PullFailed(request.id(), block));
            return;
        }
        var download = new Download(actor, null, saved, request, now);
        register(download);
        restoreSaved(saved, restored -> {
            if (actor.downloads.get(request.id()) != download) return;
            String failure = activeBlockReason(download, true);
            if (failure != null) finish(download, failure);
            else if (restored.content() == null) finish(download, restored.failureStatus("unavailable"));
            else if (!restored.content().supports(actor)) finish(download, "incompatible");
            else startDownload(download, restored.content());
        });
    }

    private void register(Download download) {
        download.viewer.downloads.put(download.request.id(), download);
        download.viewer.activeDownloads++;
        downloads.add(download);
    }

    private void startDownload(Download download, Content content) {
        download.content = content;
        content.references++;
        download.lastProgress = server.now();
        loadWindow(download, download.lastProgress);
    }

    private boolean pullLimitReached(Peer viewer, LookPackage.Descriptor wanted) {
        Limits limits = server.limits();
        if (downloads.size() >= limits.pullsGlobal() || viewer.activeDownloads >= limits.pullsPerClient()) return true;
        for (Download active : viewer.downloads.values()) {
            var descriptor = active.saved == null ? active.content.descriptor : active.saved.body();
            if (descriptor.equals(wanted)) return true;
        }
        return false;
    }

    private String pullBlockReason(Peer viewer, Peer target, Pull request, boolean checkTracking) {
        if (target == null || target.revision != request.revision() || !server.connected(target)) return "stale";
        if (!checkTracking) return server.sameLevel(viewer, target) ? null : "not_tracking";
        trackingChecks++;
        return server.pullBlockReason(viewer, target);
    }

    private String activeBlockReason(Download download, boolean checkTracking) {
        if (download.saved != null) {
            String block = savedPullBlockReason(download.viewer, download.request);
            if (block != null) return block;
            var current = savedPullEntry(download.viewer, download.request);
            return current == download.saved || download.request.maid() && sameMaidBody(current, download.saved)
                    ? null : "stale";
        }
        Peer owner = download.owner;
        if (owner.content != download.content || server.hasLegacyOverride(owner)) return "stale";
        return pullBlockReason(download.viewer, owner, download.request, checkTracking);
    }

    // The maid pull guard above has already checked tracking, visibility, public mode and live revision.
    private static boolean sameMaidBody(ShowcaseSavedLooks.Entry current, ShowcaseSavedLooks.Entry saved) {
        return current != null && saved.model().equals(current.model()) && saved.blob().equals(current.blob())
                && saved.body().equals(current.body());
    }

    /** The caller has checked this viewer independently before requesting a window. */
    private void loadWindow(Download download, long now) {
        WindowKey key = new WindowKey(download.content, download.sent);
        ReadWindow window = windows.get(key);
        if (window != null && window.expired(now)) {
            removeBufferedWindow(window);
            window = null;
        }
        if (window == null) {
            // Smaller physical reads under constrained bandwidth let more independent
            // pulls become ready together. Wire acknowledgements still cover eight chunks.
            int chunks = PULL_WINDOW;
            long bytesPerSecond = bytesPerSecond();
            while (chunks > 1 && (long) chunks * CHUNK_BYTES * server.limits().pullsGlobal()
                    > READ_AHEAD_SECONDS * bytesPerSecond) chunks /= 2;
            int untilAck = PULL_WINDOW - (download.sent / CHUNK_BYTES) % PULL_WINDOW;
            int remaining = download.content.descriptor.packedBytes() - download.sent;
            window = new ReadWindow(key, Math.min(Math.min(chunks, untilAck), Math.ceilDiv(remaining, CHUNK_BYTES)));
            windows.put(key, window);
            pendingReads.add(window);
        } else if (window.state == WindowState.READY) {
            reusedWindows++;
        } else {
            coalescedWindows++;
        }
        download.window = window;
        download.chunkIndex = 0;
        window.users++;
        if (window.state == WindowState.READY) ready.add(download);
        else window.waiters.add(download);
        startReads();
    }

    private void startReads() {
        while (!pendingReads.isEmpty()) {
            ReadWindow next = pendingReads.getFirst();
            while (next.capacity > MAX_BUFFERED_CHUNKS - bufferedChunks) {
                if (!evictIdleWindow()) return;
            }
            startRead(next);
        }
    }

    private boolean evictIdleWindow() {
        for (ReadWindow window : windows.values()) {
            if (window.state == WindowState.READY && window.users == 0) {
                removeBufferedWindow(window);
                return true;
            }
        }
        return false;
    }

    private void startRead(ReadWindow window) {
        window.state = WindowState.READING;
        pendingReads.remove(window);
        readingWindows++;
        bufferedWindows++;
        bufferedChunks += window.capacity;
        int offset = window.key.offset();
        Content content = window.key.content();
        content.references++;
        int remaining = content.descriptor.packedBytes() - offset;
        if (files.readAsync(() -> {
            boolean attempted = window.readClaimed.compareAndSet(false, true);
            List<byte[]> chunks = List.of();
            if (attempted) {
                try {
                    chunks = ShowcaseFiles.readWindow(content.path, offset, remaining, window.capacity);
                } catch (IOException | RuntimeException ignored) {
                    // Report I/O failure to the still-active subscribers on the server thread.
                }
            }
            List<byte[]> result = chunks;
            files.complete(() -> loaded(window, result, attempted, "io_error"));
        })) {
            peakBufferedWindows = Math.max(peakBufferedWindows, bufferedWindows);
            peakBufferedChunks = Math.max(peakBufferedChunks, bufferedChunks);
        } else {
            loaded(window, List.of(), false, "busy");
        }
    }

    private void loaded(ReadWindow window, List<byte[]> chunks, boolean attempted, String error) {
        readingWindows--;
        if (attempted) {
            physicalWindows++;
            readBytes += chunks.isEmpty() ? 0 : (long) (chunks.size() - 1) * CHUNK_BYTES + chunks.getLast().length;
        } else if (window.users == 0) {
            skippedWindows++;
        }
        boolean usable = !chunks.isEmpty() && window.users != 0;
        if (usable) {
            window.chunks = chunks;
            window.state = WindowState.READY;
        } else {
            removeBufferedWindow(window);
        }
        for (Download download : window.waiters) {
            if (usable) {
                ready.add(download);
            } else {
                download.window = null;
                finish(download, error);
            }
        }
        window.waiters.clear();
        release(window.key.content());
    }

    private void removeBufferedWindow(ReadWindow window) {
        windows.remove(window.key, window);
        freeBuffer(window);
    }

    private void freeBuffer(ReadWindow window) {
        bufferedWindows--;
        bufferedChunks -= window.capacity;
    }

    private void releaseWindow(Download download, long now) {
        ReadWindow window = download.window;
        download.window = null;
        if (--window.users == 0) window.idleSince = now;
    }

    void ack(Peer viewer, PullAck request, long now) {
        Download download = viewer.downloads.get(request.id());
        if (download == null) return;
        if (!download.awaitingAck || request.offset() != download.sent) {
            finish(download, "invalid_ack");
            return;
        }
        String block = activeBlockReason(download, true);
        if (block != null) {
            finish(download, block);
        } else if (download.sent == download.content.descriptor.packedBytes()) {
            finish(download, null);
        } else {
            download.awaitingAck = false;
            download.lastProgress = now;
            loadWindow(download, now);
        }
    }

    void cancel(Peer viewer, CancelPull request) {
        Download download = viewer.downloads.get(request.id());
        if (download != null) finish(download, "cancelled");
    }

    void cancelTrackingPair(Peer viewer, UUID target) {
        for (Download download : List.copyOf(viewer.downloads.values())) {
            if (!download.request.maid() && download.request.inspectionId() == 0 && download.request.target().equals(target)) {
                finish(download, "not_tracking");
            }
        }
    }

    void cancelMaidTrackingPair(Peer viewer, UUID target) {
        for (Download download : List.copyOf(viewer.downloads.values())) {
            if (download.request.maid() && download.request.target().equals(target)) finish(download, "not_tracking");
        }
    }

    void cancelMaid(UUID target, String reason) {
        for (Download download : List.copyOf(downloads)) {
            if (download.request.maid() && download.request.target().equals(target)) finish(download, reason);
        }
    }

    void cancelInspection(Peer viewer, long inspectionId) {
        for (Download download : List.copyOf(viewer.downloads.values())) {
            if (download.request.inspectionId() == inspectionId) finish(download, null);
        }
    }

    void cancelTarget(UUID target, String reason) {
        for (Download download : List.copyOf(downloads)) {
            if (download.owner != null && download.owner.id.equals(target)) finish(download, reason);
        }
    }

    void cancelViewer(Peer viewer, String reason) {
        for (Download download : List.copyOf(viewer.downloads.values())) finish(download, reason);
    }

    private void finish(Download download, String reason) {
        download.viewer.downloads.remove(download.request.id(), download);
        ready.remove(download);
        if (!downloads.remove(download)) throw new IllegalStateException("Download already released");
        download.viewer.activeDownloads--;
        ReadWindow window = download.window;
        if (window != null) {
            releaseWindow(download, server.now());
            if (window.state == WindowState.READING) {
                window.waiters.remove(download);
                // A read already claimed by a worker can still be joined. A skipped
                // read keeps its buffer charge until the worker acknowledges it.
                if (window.users == 0 && window.readClaimed.compareAndSet(false, true)) {
                    windows.remove(window.key, window);
                }
            } else if (window.state == WindowState.QUEUED) {
                window.waiters.remove(download);
                if (window.users == 0) {
                    windows.remove(window.key, window);
                    pendingReads.remove(window);
                    skippedWindows++;
                }
            }
        }
        if (download.content != null) release(download.content);
        if (reason != null) server.send(download.viewer, new PullFailed(download.request.id(), reason));
    }

    void close() {
        for (Upload upload : uploads) {
            upload.cancelled = true;
            upload.chunks.clear();
        }
        for (ReadWindow window : windows.values()) window.readClaimed.set(true);
        files.close();
    }

    record SavedRestore(Content content, boolean codecUnavailable) {
        String failureStatus(String missingStatus) {
            return codecUnavailable ? "server_codec_unavailable" : missingStatus;
        }
    }

    Content verifiedContent(ShowcaseSavedLooks.Entry entry) {
        Content known = contents.get(entry.body().sha256());
        return known != null && known.descriptor.equals(entry.body())
                && known.path.equals(files.saved.packagePath(entry.blob())) ? known : null;
    }

    void restoreSaved(ShowcaseSavedLooks.Entry entry, Consumer<SavedRestore> completion) {
        Path path = files.saved.packagePath(entry.blob());
        if (!files.usableSavedPath(path)) {
            completion.accept(new SavedRestore(null, false));
            return;
        }
        Content known = contents.get(entry.body().sha256());
        if (known != null && known.path.equals(path)) {
            completeRestore(new SavedRestore(known.descriptor.equals(entry.body()) ? known : null, false), completion);
            return;
        }
        verifySaved(entry, checked -> {
            var body = entry.body();
            Content content = checked.verified() == null ? null
                    : contents.computeIfAbsent(body.sha256(), ignored -> new Content(path, body, checked.legacyCompatible()));
            completeRestore(new SavedRestore(content != null && content.descriptor.equals(body) ? content : null,
                    checked.status().equals("server_codec_unavailable")), completion);
        });
    }

    /** Null means the requested texture is a member of this exact saved body. */
    void checkSavedTexture(ShowcaseSavedLooks.Entry entry, String texture, Consumer<String> completion) {
        Path path = files.saved.packagePath(entry.blob());
        if (!files.usableSavedPath(path)) {
            completion.accept("unavailable");
            return;
        }
        var known = savedTextures.get(path);
        if (known != null && known.descriptor().equals(entry.body())) {
            completion.accept(known.textures().contains(texture) ? null : "invalid_texture");
            return;
        }
        if (checkingTextures >= MAX_TEXTURE_CHECKS) {
            completion.accept("busy");
            return;
        }
        checkingTextures++;
        verifySaved(entry, checked -> {
            checkingTextures--;
            var verified = checked.verified();
            completion.accept(verified == null ? checked.status() : verified.textures().contains(texture) ? null : "invalid_texture");
        });
    }

    private void verifySaved(ShowcaseSavedLooks.Entry entry, Consumer<ShowcaseFiles.Validation> completion) {
        Path path = files.saved.packagePath(entry.blob());
        var key = new SavedBodyKey(path, entry.body());
        var waiting = savedVerifications.get(key);
        if (waiting != null) {
            // A canceled pull can release its transfer slot before the shared worker returns.
            if (waiting.size() >= MAX_SAVED_VERIFICATION_WAITERS) {
                completion.accept(new ShowcaseFiles.Validation(null, "busy"));
            } else {
                waiting.add(completion);
            }
            return;
        }
        var callbacks = new ArrayList<Consumer<ShowcaseFiles.Validation>>();
        callbacks.add(completion);
        savedVerifications.put(key, callbacks);
        savedReads.merge(path, 1, Integer::sum);
        if (!files.readAsync(() -> {
            var checked = validateSaved(path, key.body());
            files.complete(() -> finishSavedVerification(key, entry, checked));
        })) finishSavedVerification(key, entry, new ShowcaseFiles.Validation(null, "busy"));
    }

    private record SavedBodyKey(Path path, LookPackage.Descriptor body) {}

    private static ShowcaseFiles.Validation validateSaved(Path path, LookPackage.Descriptor body) {
        try {
            var verified = LookPackage.verifyBody(path, body.packedBytes(), body.unpackedBytes());
            if (verified.descriptor().equals(body)) {
                return new ShowcaseFiles.Validation(body, "verified", "", verified,
                        ShowcaseFiles.legacyCompatible(path, new Offer(0, "", body.sha256(),
                                body.packedBytes(), body.unpackedBytes(), "")));
            }
        } catch (LookPackage.CodecUnavailable unavailable) {
            ShowcaseFiles.logCodecUnavailable(unavailable);
            return new ShowcaseFiles.Validation(null, "server_codec_unavailable");
        } catch (IOException | RuntimeException failure) {
            return new ShowcaseFiles.Validation(null, "unavailable");
        }
        return new ShowcaseFiles.Validation(null, "unavailable");
    }

    private void finishSavedVerification(SavedBodyKey key, ShowcaseSavedLooks.Entry entry, ShowcaseFiles.Validation checked) {
        var callbacks = savedVerifications.remove(key);
        Path path = key.path();
        try {
            if (checked.verified() != null && !rememberTextures(path, checked.verified())) {
                checked = new ShowcaseFiles.Validation(null, "unavailable");
            }
            for (var callback : callbacks) callback.accept(checked);
        } finally {
            savedReads.computeIfPresent(path, (ignored, readers) -> readers == 1 ? null : readers - 1);
            retireSaved(entry);
        }
    }

    private boolean rememberTextures(Path path, LookPackage.VerifiedBody verified) {
        if (!files.retained(path) || !files.usableSavedPath(path)) return false;
        forgetTextures(path);
        savedTextures.put(path, verified);
        textureCacheBytes += textureWeight(verified);
        // Keep one exceptionally large package under its existing LOOK resource bound.
        while (textureCacheBytes > TEXTURE_CACHE_BYTES && savedTextures.size() > 1) {
            forgetTextures(savedTextures.keySet().iterator().next());
        }
        return true;
    }

    private void forgetTextures(Path path) {
        var removed = savedTextures.remove(path);
        if (removed != null) textureCacheBytes -= textureWeight(removed);
    }

    private static long textureWeight(LookPackage.VerifiedBody verified) {
        // Charge every name as the maximum 256-byte LOOK name, plus string and hash entry overhead.
        return 128L + 576L * verified.textures().size();
    }

    private void completeRestore(SavedRestore restored, Consumer<SavedRestore> completion) {
        Content content = restored.content();
        if (content != null) content.references++;
        try {
            completion.accept(restored);
        } finally {
            if (content != null) release(content);
        }
    }

    void retireSaved(ShowcaseSavedLooks.Entry entry) {
        if (entry == null || entry.blob() == null) return;
        Path path = files.saved.packagePath(entry.blob());
        if (files.retained(path) || !files.usableSavedPath(path) || savedReads.containsKey(path)) return;
        forgetTextures(path);
        Content content = contents.get(entry.body().sha256());
        if (content != null && content.path.equals(path)) {
            if (content.references == 0) retireContent(content);
        } else {
            files.releasePackage(path);
        }
    }

    void release(Content content) {
        if (content.references <= 0) throw new IllegalStateException("Content reference already released");
        if (--content.references == 0) {
            // A durable owner keeps the verified file, but no idle read windows stay charged to it.
            for (var it = windows.values().iterator(); it.hasNext(); ) {
                ReadWindow window = it.next();
                if (window.key.content() == content) {
                    it.remove();
                    freeBuffer(window);
                }
            }
            if (!files.retained(content.path) && !savedReads.containsKey(content.path)) retireContent(content);
        }
    }

    private void retireContent(Content content) {
        contents.remove(content.descriptor.sha256(), content);
        files.releasePackage(content.path);
    }

    boolean hasActiveTransfers() {
        return !uploads.isEmpty() || !downloads.isEmpty();
    }

    /** Server-thread snapshot for controlled performance runs. */
    IoStats ioStats() {
        return new IoStats(physicalWindows, coalescedWindows, reusedWindows, readBytes, trackingChecks,
                skippedWindows, bufferedWindows, peakBufferedWindows, pendingReads.size(), readingWindows,
                bufferedChunks, peakBufferedChunks, directValidations, stagedValidations,
                bufferedUploadBytes, peakBufferedUploadBytes);
    }

    record IoStats(long physicalWindows, long coalescedWindows, long reusedWindows, long readBytes,
                   long trackingChecks, long skippedWindows, int bufferedWindows, int peakBufferedWindows,
                   int pendingWindows, int readingWindows, int bufferedChunks, int peakBufferedChunks,
                   long directValidations, long stagedValidations, int bufferedUploadBytes, int peakBufferedUploadBytes) {}

    void tick(long now) {
        files.retryDeletes(now);
        if (!windows.isEmpty()) {
            for (var it = windows.values().iterator(); it.hasNext(); ) {
                ReadWindow window = it.next();
                if (window.expired(now)) {
                    it.remove();
                    freeBuffer(window);
                }
            }
        }
        if (!uploads.isEmpty()) {
            for (Upload upload : List.copyOf(uploads)) {
                Peer owner = upload.owner;
                if (owner.upload != upload) continue;
                enforceUploadPolicy(owner);
                if (owner.upload == upload && now - upload.lastProgress >= TIMEOUT) stopUpload(owner, "timeout");
            }
        }
        if (downloads.isEmpty()) return;
        for (Download download : List.copyOf(downloads)) {
            if (!server.connected(download.viewer)) {
                finish(download, null);
                continue;
            }
            String block = activeBlockReason(download, false);
            if (block != null) finish(download, block);
            else if (now - download.lastProgress >= (download.awaitingAck ? TIMEOUT : SEND_TIMEOUT)) {
                finish(download, download.awaitingAck ? "timeout" : "busy");
            }
        }
        startReads();
        if (ready.isEmpty()) return;
        refillBandwidth(now);
        for (int sent = 0; sent < MAX_SENDS_PER_TICK && !ready.isEmpty(); sent++) {
            Download download = ready.getFirst();
            List<byte[]> chunks = download.window.chunks;
            byte[] bytes = chunks.get(download.chunkIndex);
            if (bandwidth < bytes.length) break;
            ready.removeFirst();
            if (download.lastTrackingCheck != now) {
                String block = activeBlockReason(download, true);
                if (block != null) {
                    finish(download, block);
                    continue;
                }
                download.lastTrackingCheck = now;
            }
            if (!server.send(download.viewer, new PullPart(download.request.id(), download.sent, bytes))) {
                finish(download, null);
                continue;
            }
            bandwidth -= bytes.length;
            download.sent += bytes.length;
            download.lastProgress = now;
            if (++download.chunkIndex == chunks.size()) {
                int size = download.content.descriptor.packedBytes();
                download.awaitingAck = download.sent == size || download.sent % (CHUNK_BYTES * PULL_WINDOW) == 0;
                releaseWindow(download, now);
                if (!download.awaitingAck) loadWindow(download, now);
            } else {
                ready.add(download);
            }
        }
        startReads();
    }

    private long bytesPerSecond() {
        return server.bandwidthMbps() * 131_072L;
    }

    private void refillBandwidth(long now) {
        double bytesPerSecond = bytesPerSecond();
        double capacity = Math.max(CHUNK_BYTES, bytesPerSecond / 5);
        bandwidth = bandwidthAt == 0 ? capacity
                : Math.min(capacity, bandwidth + (now - bandwidthAt) * (bytesPerSecond / 1e9));
        bandwidthAt = now;
    }

    static final class Upload {
        final Peer owner;
        final Offer offer;
        final Path path;
        final Content reuse;
        final MessageDigest digest;
        final int memoryBytes;
        final List<byte[]> chunks = new ArrayList<>();
        long lastProgress;
        int window;
        int offset;
        int written;
        boolean working;
        volatile boolean cancelled;

        Upload(Peer owner, Offer offer, Path path, Content reuse, int memoryBytes, long now) {
            this.owner = owner;
            this.offer = offer;
            this.path = path;
            this.reuse = reuse;
            this.memoryBytes = memoryBytes;
            this.digest = reuse == null ? null : sha256();
            lastProgress = now;
        }

        private static MessageDigest sha256() {
            try {
                return MessageDigest.getInstance("SHA-256");
            } catch (NoSuchAlgorithmException e) {
                throw new AssertionError(e);
            }
        }
    }

    static final class Content {
        // A new verified staging file is promoted before the first publication uses it.
        Path path;
        final LookPackage.Descriptor descriptor;
        final boolean legacyCompatible;
        int references;

        Content(Path path, LookPackage.Descriptor descriptor, boolean legacyCompatible) {
            this.path = path;
            this.descriptor = descriptor;
            this.legacyCompatible = legacyCompatible;
        }

        boolean supports(Peer viewer) {
            return viewer.dialect != Dialect.V17 || legacyCompatible;
        }
    }

    private record WindowKey(Content content, int offset) {}

    private enum WindowState { QUEUED, READING, READY }

    private static final class ReadWindow {
        final WindowKey key;
        final int capacity;
        final List<Download> waiters = new ArrayList<>();
        // Either the worker starts I/O or the server cancels it before it opens the file.
        final AtomicBoolean readClaimed = new AtomicBoolean();
        WindowState state = WindowState.QUEUED;
        List<byte[]> chunks;
        int users;
        long idleSince;

        ReadWindow(WindowKey key, int capacity) {
            this.key = key;
            this.capacity = capacity;
        }

        boolean expired(long now) {
            return state == WindowState.READY && users == 0 && now - idleSince >= WINDOW_REUSE_NANOS;
        }
    }

    static final class Download {
        final Peer viewer;
        final Peer owner;
        final ShowcaseSavedLooks.Entry saved;
        final Pull request;
        Content content;
        long lastProgress;
        long lastTrackingCheck;
        boolean awaitingAck;
        int sent;
        int chunkIndex;
        ReadWindow window;

        Download(Peer viewer, Peer owner, ShowcaseSavedLooks.Entry saved, Pull request, long now) {
            this.viewer = viewer;
            this.owner = owner;
            this.saved = saved;
            this.request = request;
            lastProgress = now;
        }
    }
}
