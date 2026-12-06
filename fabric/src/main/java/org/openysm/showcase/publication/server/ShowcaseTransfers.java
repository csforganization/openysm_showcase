package org.openysm.showcase.publication.server;

import org.openysm.showcase.config.ServerConfig;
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
import java.util.regex.Pattern;

import static org.openysm.showcase.publication.LookProtocol.CHUNK_BYTES;
import static org.openysm.showcase.publication.LookProtocol.PULL_WINDOW;
import static org.openysm.showcase.publication.server.ShowcaseServer.send;

/** Runs on the server thread. A transfer occupies its slot until pending worker I/O has finished. */
final class ShowcaseTransfers {
    private static final long TIMEOUT = TimeUnit.SECONDS.toNanos(30);
    private static final int MAX_SENDS_PER_TICK = 256;
    private static final int MAX_BUFFERED_WINDOWS = 8; // 8 x 8 x 24 KiB = 1.5 MiB maximum
    private static final int MAX_BUFFERED_UPLOAD_BYTES = 16 * 1024 * 1024;
    private static final int MAX_MEMORY_PACKAGE_BYTES = 4 * 1024 * 1024;
    private static final long WINDOW_REUSE_NANOS = TimeUnit.MILLISECONDS.toNanos(250);
    // Leave time for first-chunk delivery within the client's 400-tick timeout, even at minimum bandwidth.
    private static final long INITIAL_WINDOW_WAIT = TimeUnit.SECONDS.toNanos(5);
    private static final long CONTINUATION_WINDOW_WAIT = TimeUnit.SECONDS.toNanos(7);
    private static final Pattern SHA256 = Pattern.compile("[0-9a-f]{64}");

    private final ShowcaseServer server;
    private final ShowcaseFiles files;
    private final Map<String, Content> contents = new HashMap<>();
    private final Set<Upload> uploads = new LinkedHashSet<>();
    private final Set<Download> downloads = new LinkedHashSet<>();
    private final LinkedHashSet<Download> ready = new LinkedHashSet<>();
    // Queued reads have no reserved payload; reading and ready windows share one global budget.
    private final Map<WindowKey, ReadWindow> windows = new LinkedHashMap<>();
    private int bufferedUploadBytes;
    private int peakBufferedUploadBytes;
    private long directValidations;
    private long stagedValidations;
    private int pendingWindows;
    private int bufferedWindows;
    private int peakBufferedWindows;
    private long physicalWindows;
    private long coalescedWindows;
    private long reusedWindows;
    private long readBytes;
    private long skippedWindows;
    private long trackingChecks;
    private double bandwidth;
    private long bandwidthAt;

    ShowcaseTransfers(ShowcaseServer server, ShowcaseFiles files) {
        this.server = server;
        this.files = files;
    }

    void offer(Peer peer, Offer offer, long now) {
        Limits limits = server.limits();
        String reason = null;
        if (offer.intent() != peer.intent || peer.mode != Mode.PUBLIC) reason = "stale";
        else if (!server.canChoose(peer)) reason = "switch_denied";
        else if (!peer.offerAllowed) reason = "stale";
        else if (!limits.uploads()) reason = "uploads_disabled";
        else if (!fits(limits, offer.packedBytes(), offer.unpackedBytes())) reason = "size_limit";
        else if (!SHA256.matcher(offer.sha256()).matches() || !ShowcaseServer.safeText(offer.label(), false)
                || !ShowcaseServer.safeText(offer.texture(), true)) reason = "invalid_offer";
        else if (uploads.size() >= limits.uploadsGlobal()) reason = "busy";
        if (reason != null) {
            send(peer, new UploadResult(offer.intent(), false, reason));
            return;
        }
        Content reuse = contents.get(offer.sha256());
        if (reuse != null && (reuse.descriptor.packedBytes() != offer.packedBytes()
                || reuse.descriptor.unpackedBytes() != offer.unpackedBytes())) {
            send(peer, new UploadResult(offer.intent(), false, "invalid_offer"));
            return;
        }
        Path path = reuse == null ? files.reservePackage(offer.packedBytes()) : null;
        if (reuse == null && path == null) {
            send(peer, new UploadResult(offer.intent(), false, "storage_limit"));
            return;
        }
        int memoryBytes = reuse == null && offer.packedBytes() <= MAX_MEMORY_PACKAGE_BYTES
                && offer.packedBytes() <= MAX_BUFFERED_UPLOAD_BYTES - bufferedUploadBytes ? offer.packedBytes() : 0;
        Upload upload = new Upload(peer, offer, path, reuse, memoryBytes, now);
        bufferedUploadBytes += memoryBytes;
        peakBufferedUploadBytes = Math.max(peakBufferedUploadBytes, bufferedUploadBytes);
        if (reuse != null) reuse.references++;
        peer.offerAllowed = false;
        peer.upload = upload;
        uploads.add(upload);
        permit(upload);
    }

    void uploadPart(Peer peer, UploadPart part, long now) {
        Upload upload = peer.upload;
        if (upload == null || upload.offer.intent() != part.intent()) return;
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
        if (!send(upload.owner, new UploadPermit(upload.offer.intent(), upload.offset, upload.window))) {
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
                        ? new ShowcaseFiles.Validation(upload.reuse.descriptor, "published")
                        : new ShowcaseFiles.Validation(null, "hash_mismatch");
            }
            if (upload.memoryBytes != 0) {
                var result = ShowcaseFiles.validate(chunks, upload.offer);
                if (result.descriptor() != null && !upload.cancelled) ShowcaseFiles.writeWindow(upload.path, 0, chunks);
                return result;
            }
            ShowcaseFiles.writeWindow(upload.path, start, chunks);
            return last && !upload.cancelled ? ShowcaseFiles.validate(upload.path, upload.offer) : null;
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
        if (!server.connected(peer) || peer.intent != upload.offer.intent()) {
            stopUpload(peer, null);
            return;
        }
        if (System.nanoTime() - upload.lastProgress >= TIMEOUT) {
            stopUpload(peer, "timeout");
            return;
        }
        enforceUploadLimits(peer);
        if (peer.upload != upload) return;
        upload.written = offset;
        upload.lastProgress = System.nanoTime();
        if (result == null) {
            permit(upload);
        } else if (result.descriptor() == null) {
            stopUpload(peer, result.status());
        } else {
            // Only bytes received and verified for this connection can acquire a publication reference.
            Content content = contents.get(result.descriptor().sha256());
            if (upload.reuse != null) {
                // Transfer the verification reference directly to the new publication.
                retireUpload(upload);
                content = upload.reuse;
            } else {
                if (content == null) {
                    content = new Content(upload.path, result.descriptor());
                    contents.put(result.descriptor().sha256(), content);
                    retireUpload(upload);
                } else {
                    dispose(upload);
                }
                content.references++;
            }
            peer.upload = null;
            server.publish(peer, upload.offer, content);
        }
    }

    void enforceUploadLimits(Peer peer) {
        Upload upload = peer.upload;
        if (upload == null) return;
        Limits limits = server.limits();
        if (!server.canChoose(peer)) stopUpload(peer, "switch_denied");
        else if (!limits.uploads()) stopUpload(peer, "uploads_disabled");
        else if (!fits(limits, upload.offer.packedBytes(), upload.offer.unpackedBytes())) stopUpload(peer, "size_limit");
    }

    void stopUpload(Peer peer, String status) {
        Upload upload = peer.upload;
        if (upload == null) return;
        peer.upload = null;
        upload.cancelled = true;
        upload.chunks.clear();
        if (status != null) send(peer, new UploadResult(upload.offer.intent(), false, status));
        if (!upload.working) dispose(upload);
    }

    private void retireUpload(Upload upload) {
        if (!uploads.remove(upload)) throw new IllegalStateException("Upload reservation already released");
        bufferedUploadBytes -= upload.memoryBytes;
    }

    private void dispose(Upload upload) {
        retireUpload(upload);
        if (upload.reuse == null) {
            files.releasePackage(upload.path);
        } else {
            release(upload.reuse);
        }
    }

    static boolean fits(Limits limits, int packed, int unpacked) {
        return packed > 8 && packed <= limits.maxPacked() && unpacked > 0 && unpacked <= limits.maxUnpacked();
    }

    void pull(Peer viewer, Pull request, long now) {
        if (request.id() <= viewer.lastPull) {
            // An active ID still belongs to its original transfer; do not send a second terminal reply for it.
            if (!viewer.downloads.containsKey(request.id())) send(viewer, new PullFailed(request.id(), "stale"));
            return;
        }
        viewer.lastPull = request.id();
        Peer target = server.peer(request.target());
        if (target == null || target.revision != request.revision() || !server.connected(target)) {
            send(viewer, new PullFailed(request.id(), "stale"));
            return;
        }
        String block = pullBlockReason(viewer, target);
        if (block != null) {
            send(viewer, new PullFailed(request.id(), block));
        } else if (target.content == null || !server.limits().uploads() || ShowcaseServer.hasLegacyOverride(target)) {
            send(viewer, new PullFailed(request.id(), "unavailable"));
        } else if (pullLimitReached(viewer, target.content)) {
            send(viewer, new PullFailed(request.id(), "busy"));
        } else {
            Download download = new Download(viewer, target, request, now);
            download.content.references++;
            viewer.downloads.put(request.id(), download);
            viewer.activeDownloads++;
            downloads.add(download);
            loadWindow(download, now);
        }
    }

    private boolean pullLimitReached(Peer viewer, Content wanted) {
        if (downloads.size() >= server.limits().pullsGlobal()
                || viewer.activeDownloads >= server.limits().pullsPerClient()) return true;
        for (Download active : viewer.downloads.values()) {
            if (active.content == wanted) return true;
        }
        return false;
    }

    private String pullBlockReason(Peer viewer, Peer target) {
        trackingChecks++;
        if (!ShowcaseServer.tracks(viewer, target)) return "not_tracking";
        var player = target.player();
        return player.isInvisibleTo(viewer.player()) && !player.isCurrentlyGlowing() ? "not_visible" : null;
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
            window = new ReadWindow(key);
            windows.put(key, window);
            pendingWindows++;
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
        while (pendingWindows != 0) {
            if (bufferedWindows == MAX_BUFFERED_WINDOWS && !evictIdleWindow()) return;
            for (ReadWindow window : windows.values()) {
                if (window.state == WindowState.QUEUED) {
                    startRead(window);
                    break;
                }
            }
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
        pendingWindows--;
        bufferedWindows++;
        int offset = window.key.offset();
        Path path = window.key.content().path;
        int remaining = window.key.content().descriptor.packedBytes() - offset;
        if (files.readAsync(() -> {
            boolean attempted = window.readClaimed.compareAndSet(false, true);
            List<byte[]> chunks = List.of();
            if (attempted) {
                try {
                    chunks = ShowcaseFiles.readWindow(path, offset, remaining, PULL_WINDOW);
                } catch (IOException | RuntimeException ignored) {
                    // Report I/O failure to the still-active subscribers on the server thread.
                }
            }
            List<byte[]> result = chunks;
            files.complete(() -> loaded(window, result, attempted, "io_error"));
        })) {
            peakBufferedWindows = Math.max(peakBufferedWindows, bufferedWindows);
        } else {
            loaded(window, List.of(), false, "busy");
        }
    }

    private void loaded(ReadWindow window, List<byte[]> chunks, boolean attempted, String error) {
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
            if (!download.active) {
                dispose(download);
            } else if (usable) {
                ready.add(download);
            } else {
                download.window = null;
                finish(download, error);
            }
        }
        window.waiters.clear();
    }

    private void removeBufferedWindow(ReadWindow window) {
        windows.remove(window.key, window);
        bufferedWindows--;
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
        } else if (download.sent == download.content.descriptor.packedBytes()) {
            finish(download, null);
        } else {
            String block = pullBlockReason(viewer, download.owner);
            if (block != null) {
                finish(download, block);
                return;
            }
            download.awaitingAck = false;
            download.lastProgress = now;
            loadWindow(download, now);
        }
    }

    void cancel(Peer viewer, CancelPull request) {
        Download download = viewer.downloads.get(request.id());
        if (download != null) finish(download, "cancelled");
    }

    void cancelPair(Peer viewer, UUID target, String reason) {
        for (Download download : List.copyOf(viewer.downloads.values())) {
            if (download.request.target().equals(target)) finish(download, reason);
        }
    }

    void cancelTarget(UUID target, String reason) {
        for (Download download : List.copyOf(downloads)) {
            if (download.active && download.request.target().equals(target)) finish(download, reason);
        }
    }

    void cancelViewer(Peer viewer, String reason) {
        for (Download download : List.copyOf(viewer.downloads.values())) finish(download, reason);
    }

    private void finish(Download download, String reason) {
        download.active = false;
        download.viewer.downloads.remove(download.request.id(), download);
        ready.remove(download);
        if (reason != null) send(download.viewer, new PullFailed(download.request.id(), reason));
        ReadWindow window = download.window;
        if (window != null) {
            releaseWindow(download, System.nanoTime());
            if (window.state == WindowState.READING) {
                // Keep the transfer's slot and content reference until its worker completion.
                // If the worker has already claimed the read, an authorized retry can still join it.
                if (window.users == 0 && window.readClaimed.compareAndSet(false, true)) {
                    windows.remove(window.key, window);
                }
                return;
            }
            if (window.state == WindowState.QUEUED) {
                window.waiters.remove(download);
                if (window.users == 0) {
                    windows.remove(window.key, window);
                    pendingWindows--;
                    skippedWindows++;
                }
            }
        }
        dispose(download);
    }

    private void dispose(Download download) {
        downloads.remove(download);
        download.viewer.activeDownloads--;
        release(download.content);
    }

    void release(Content content) {
        if (--content.references == 0) {
            contents.remove(content.descriptor.sha256(), content);
            // Only idle read bodies can remain when the last publication/transfer reference ends.
            for (var it = windows.values().iterator(); it.hasNext(); ) {
                ReadWindow window = it.next();
                if (window.key.content() == content) {
                    it.remove();
                    bufferedWindows--;
                }
            }
            files.releasePackage(content.path);
        }
    }

    boolean hasActiveTransfers() {
        return !uploads.isEmpty() || !downloads.isEmpty();
    }

    /** Server-thread snapshot for controlled performance runs. */
    IoStats ioStats() {
        return new IoStats(physicalWindows, coalescedWindows, reusedWindows, readBytes, trackingChecks,
                skippedWindows, bufferedWindows, peakBufferedWindows, pendingWindows,
                directValidations, stagedValidations, bufferedUploadBytes, peakBufferedUploadBytes);
    }

    record IoStats(long physicalWindows, long coalescedWindows, long reusedWindows, long readBytes,
                   long trackingChecks, long skippedWindows, int bufferedWindows, int peakBufferedWindows,
                   int pendingWindows, long directValidations, long stagedValidations,
                   int bufferedUploadBytes, int peakBufferedUploadBytes) {}

    void tick(long now) {
        files.retryDeletes(now);
        if (!windows.isEmpty()) {
            for (var it = windows.values().iterator(); it.hasNext(); ) {
                if (it.next().expired(now)) {
                    it.remove();
                    bufferedWindows--;
                }
            }
        }
        if (!uploads.isEmpty()) {
            for (Upload upload : List.copyOf(uploads)) {
                if (upload.owner.upload == upload && now - upload.lastProgress >= TIMEOUT) stopUpload(upload.owner, "timeout");
            }
        }
        if (downloads.isEmpty()) return;
        for (Download download : List.copyOf(downloads)) {
            if (!download.active) continue;
            Peer owner = download.owner;
            if (!server.connected(download.viewer)) finish(download, null);
            else if (!server.connected(owner) || owner.revision != download.request.revision()
                    || owner.content != download.content || ShowcaseServer.hasLegacyOverride(owner)) finish(download, "stale");
            else if (download.viewer.player().level() != owner.player().level()) finish(download, "not_tracking");
            else if (download.window != null && download.window.state == WindowState.QUEUED
                    && now - download.lastProgress >= (download.sent == 0 ? INITIAL_WINDOW_WAIT : CONTINUATION_WINDOW_WAIT)) {
                finish(download, "busy");
            } else if (now - download.lastProgress >= TIMEOUT) finish(download, "timeout");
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
                String block = pullBlockReason(download.viewer, download.owner);
                if (block != null) {
                    finish(download, block);
                    continue;
                }
                download.lastTrackingCheck = now;
            }
            if (!send(download.viewer, new PullPart(download.request.id(), download.sent, bytes))) {
                finish(download, null);
                continue;
            }
            bandwidth -= bytes.length;
            download.sent += bytes.length;
            download.lastProgress = now;
            if (++download.chunkIndex == chunks.size()) {
                download.awaitingAck = true;
                releaseWindow(download, now);
            } else {
                ready.add(download);
            }
        }
        startReads();
    }

    private void refillBandwidth(long now) {
        double bytesPerSecond = ServerConfig.BANDWIDTH_LIMIT.get() * 131_072.0;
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
        final Path path;
        final LookPackage.Descriptor descriptor;
        int references;

        Content(Path path, LookPackage.Descriptor descriptor) {
            this.path = path;
            this.descriptor = descriptor;
        }
    }

    private record WindowKey(Content content, int offset) {}

    private enum WindowState { QUEUED, READING, READY }

    private static final class ReadWindow {
        final WindowKey key;
        final List<Download> waiters = new ArrayList<>();
        // Either the worker starts I/O or the server cancels it before it opens the file.
        final AtomicBoolean readClaimed = new AtomicBoolean();
        WindowState state = WindowState.QUEUED;
        List<byte[]> chunks;
        int users;
        long idleSince;

        ReadWindow(WindowKey key) {
            this.key = key;
        }

        boolean expired(long now) {
            return state == WindowState.READY && users == 0 && now - idleSince >= WINDOW_REUSE_NANOS;
        }
    }

    static final class Download {
        final Peer viewer;
        final Peer owner;
        final Pull request;
        final Content content;
        long lastProgress;
        long lastTrackingCheck;
        boolean active = true;
        boolean awaitingAck;
        int sent;
        int chunkIndex;
        ReadWindow window;

        Download(Peer viewer, Peer owner, Pull request, long now) {
            this.viewer = viewer;
            this.owner = owner;
            this.request = request;
            content = owner.content;
            lastProgress = now;
        }
    }
}
