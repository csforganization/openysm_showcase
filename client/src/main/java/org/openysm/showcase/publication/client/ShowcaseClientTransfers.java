package org.openysm.showcase.publication.client;

import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.config.GeneralConfig;
import org.openysm.showcase.resource.pojo.RawYsmModel;
import org.openysm.showcase.publication.EncryptedLookCache;
import org.openysm.showcase.publication.LookPackage;
import org.openysm.showcase.publication.LookProtocol.*;
import org.openysm.showcase.publication.ShowcaseModelMemoryPolicy;
import org.openysm.showcase.model.ModelStoragePaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Callable;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static org.openysm.showcase.publication.LookProtocol.*;

/** Bounded worker lanes. The client tick owns scheduling, credit, attachment, and release. */
final class ShowcaseClientTransfers {
    private static final Logger LOGGER = LoggerFactory.getLogger(ShowcaseClientTransfers.class);
    private static final int MAX_PULLS = 3;
    private static final int IDLE_ASSEMBLY_TICKS = 20;
    private static final int MAX_COOLDOWNS = 128;
    private static final int CACHE_TOUCH_TICKS = 12_000;
    private static final int BUSY_TICKS = 80;
    private static final int ERROR_TICKS = 200;
    private static final int TRANSFER_TIMEOUT = 400;
    private static final int UPLOAD_TIMEOUT = 1200;

    interface Connection {
        boolean live();
        boolean send(Request request);
        boolean valid(Wanted wanted);
        boolean canStart(Wanted wanted);
        void detachHash(String hash);
        long tickNow();
        String scope();
        Dialect uploadDialect();
        Limits limits();
        void uploadStatus(long intent, String status);
        void uploadSubmitted(long intent, String hash);
        void pullStatus(Wanted wanted, String status);
        void pullBlocked(Wanted wanted, String status);
    }

    record Wanted(UUID owner, long revision, String hash, int packed, int unpacked, double distance,
                  boolean canStart, long inspectionId, boolean maid) {
        Wanted(UUID owner, long revision, String hash, int packed, int unpacked, double distance,
               boolean canStart, long inspectionId) {
            this(owner, revision, hash, packed, unpacked, distance, canStart, inspectionId, false);
        }
    }
    static final class Demand {
        private final Map<String, Wanted> bodies = new HashMap<>();
        private final List<Wanted> visibleSubjects = new ArrayList<>();
        private final Map<String, String> replacements = new HashMap<>();

        void clear() {
            bodies.clear();
            visibleSubjects.clear();
            replacements.clear();
        }

        void add(Wanted next) {
            if (next.canStart()) visibleSubjects.add(next);
            bodies.merge(next.hash(), next, (old, candidate) -> {
                if (candidate.canStart() != old.canStart()) return candidate.canStart() ? candidate : old;
                return candidate.distance() < old.distance() ? candidate : old;
            });
        }

        void holdForReplacement(String shown, String next) {
            // Different successors mean this body cannot be cut over by any one transfer.
            replacements.merge(shown, next, (a, b) -> a.equals(b) ? a : "");
        }

        boolean holds(String hash) { return replacements.containsKey(hash); }

        boolean canCutOver(String shown, String next) {
            Wanted current = bodies.get(shown);
            return !next.isEmpty() && next.equals(replacements.get(shown)) && (current == null || !current.canStart());
        }

        Map<String, Wanted> bodies() { return bodies; }
        List<Wanted> visibleSubjects() { return visibleSubjects; }
    }

    private record UploadOrder(Connection connection, long intent, String model, String label, String texture,
                               String expectedSourceHash, boolean acknowledged) {}
    private static final class Loaded {
        final Wanted wanted;
        final ModelAssembly assembly;
        long idleSince = -1;

        Loaded(Wanted wanted, ModelAssembly assembly) {
            this.wanted = wanted;
            this.assembly = assembly;
        }
    }
    private record Outcome<T>(T value, Throwable failure) {}

    private final ThreadPoolExecutor uploadWorker = lane("OpenYSM showcase upload", 1, 1);
    private final ThreadPoolExecutor pullWorkers = lane("OpenYSM showcase pull", 1, MAX_PULLS + 1);
    private final List<PullTransfer> pulls = new ArrayList<>(MAX_PULLS);
    private final Map<String, Loaded> assemblies = new HashMap<>();
    private final Map<String, Long> cooldowns = new HashMap<>();
    private final Map<String, Long> inspectionCooldowns = new HashMap<>();
    private UploadOrder order;
    private UploadTransfer upload;
    private long pullId;
    private long nextPullAttempt;
    private boolean reportedPullFailure;
    private boolean reportedCodecFailure;
    private volatile EncryptedLookCache encryptedCache;
    private long nextCachePrune;
    private static final int MAX_OBSERVED_OWNERS = 4096;
    private final LinkedHashMap<CacheOwner, CachedLook> pendingOwners = new LinkedHashMap<>();
    private final Map<CacheOwner, CachedLook> rememberedOwners = new HashMap<>();
    private OwnersWrite ownersWrite;
    private long nextOwnersWrite;

    private record CacheOwner(String scope, UUID player, boolean controlled) {}
    private record CachedLook(String hash, long loadedAt) {}
    private record OwnersWrite(Map<CacheOwner, CachedLook> changes, Job<Set<UUID>> job) {}

    private static ThreadPoolExecutor lane(String name, int threads, int capacity) {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(threads, threads, 20, TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(capacity), task -> {
            Thread thread = new Thread(task, name);
            thread.setDaemon(true);
            return thread;
        });
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    private static final class Job<T> {
        private volatile Outcome<T> outcome;
    }

    private static <T> Job<T> job(ThreadPoolExecutor executor, Callable<T> task) {
        Job<T> job = new Job<>();
        executor.execute(() -> {
            try {
                job.outcome = new Outcome<>(task.call(), null);
            } catch (Exception | LinkageError ex) {
                job.outcome = new Outcome<>(null, ex);
            } catch (Error fatal) {
                job.outcome = new Outcome<>(null, fatal);
                throw fatal;
            }
        });
        return job;
    }

    private EncryptedLookCache cache() throws IOException {
        var expiry = GeneralConfig.SHOWCASE_CACHE_EXPIRY_DAYS;
        int days = expiry == null ? 14 : expiry.get();
        Duration retention = days == 0 ? Duration.ZERO : Duration.ofDays(days);
        if (encryptedCache != null) {
            encryptedCache.retention(retention);
            return encryptedCache;
        }
        encryptedCache = new EncryptedLookCache(ModelStoragePaths.SHOWCASE_CLIENT,
                ModelStoragePaths.SHOWCASE_CACHE_KEY, 512L * 1024 * 1024, 256, retention);
        return encryptedCache;
    }

    void reset() {
        cancelUpload();
        cooldowns.clear();
        inspectionCooldowns.clear();
        reportedPullFailure = false;
    }

    void clearPulls(Connection connection) {
        for (PullTransfer pull : pulls) {
            if (pull.connection == connection) cancel(pull, true);
        }
        assemblies.values().forEach(loaded -> ShowcaseModels.release(loaded.assembly));
        assemblies.clear();
        cooldowns.clear();
        inspectionCooldowns.clear();
        nextPullAttempt = 0;
    }

    void upload(Connection connection, long intent, String model, String label, String texture, String expectedSourceHash) {
        cancelUpload();
        order = new UploadOrder(connection, intent, model, label, texture, expectedSourceHash, false);
        connection.uploadStatus(intent, "packing");
        tickUpload(connection);
    }

    void acknowledge(Connection connection, long intent) {
        if (order != null && order.connection() == connection && order.intent() == intent) {
            order = new UploadOrder(connection, intent, order.model(), order.label(), order.texture(), order.expectedSourceHash(), true);
        }
        if (upload == null || upload.connection != connection || upload.intent != intent || upload.cancelled) return;
        upload.acknowledged = true;
        offer(upload);
    }

    void uploadTexture(long intent, String texture) {
        if (order != null && order.intent() == intent) {
            order = new UploadOrder(order.connection(), intent, order.model(), order.label(), texture, order.expectedSourceHash(), order.acknowledged());
        }
        if (upload != null && upload.intent == intent && !upload.cancelled) upload.texture = texture;
    }

    boolean isUploading(Connection connection, long intent) {
        return (order != null && order.connection() == connection && order.intent() == intent)
                || (upload != null && upload.connection == connection && upload.intent == intent && !upload.cancelled);
    }

    void cancelUpload() {
        order = null;
        if (upload != null) upload.cancelled = true;
    }

    boolean uploadBusy() {
        return order != null || upload != null && !upload.cancelled;
    }

    boolean maidUploadBusy() {
        return order != null && order.intent() < 0 || upload != null && !upload.cancelled && upload.intent < 0;
    }

    void cancelUpload(Connection connection, long intent) {
        if (order != null && order.connection() == connection && order.intent() == intent) order = null;
        if (upload != null && upload.connection == connection && upload.intent == intent) upload.cancelled = true;
    }

    void cancelPlayerUpload() {
        if (order != null && order.intent() >= 0) order = null;
        if (upload != null && upload.intent >= 0) upload.cancelled = true;
    }

    String completedUploadHash(Connection connection, long intent) {
        UploadTransfer transfer = upload;
        if (transfer == null || transfer.connection != connection || transfer.intent != intent || transfer.cancelled
                || !transfer.offered || transfer.packed == null) return null;
        LookPackage.Descriptor descriptor = transfer.packed.descriptor();
        return transfer.sent == descriptor.packedBytes() ? descriptor.sha256() : null;
    }

    void uploadResult(Connection connection, UploadResult result) {
        if (upload == null || upload.connection != connection || result.intent() != upload.intent || upload.cancelled) return;
        if (result.ok() && completedUploadHash(connection, result.intent()) == null) return;
        connection.uploadStatus(result.intent(), result.status());
        upload.cancelled = true;
    }

    void permit(Connection connection, UploadPermit permit) {
        if (upload == null || upload.connection != connection || upload.cancelled || !upload.offered || upload.intent != permit.intent()) return;
        if (upload.readJob != null || permit.offset() != upload.sent || permit.window() <= 0 || permit.window() > PULL_WINDOW
                || upload.sent >= upload.packed.descriptor().packedBytes()) {
            stopUpload(upload, "upload_protocol");
            return;
        }
        UploadTransfer transfer = upload;
        Packed packed = transfer.packed;
        int offset = transfer.sent;
        transfer.touched = connection.tickNow();
        transfer.readJob = job(uploadWorker, () -> readUpload(transfer, packed, offset, permit.window()));
    }

    void tickUpload(Connection connection) {
        if (upload == null && order != null && order.connection() == connection) {
            UploadOrder next = order;
            order = null;
            upload = new UploadTransfer(next, connection.limits());
            UploadTransfer transfer = upload;
            transfer.packJob = job(uploadWorker, () -> pack(transfer));
        }
        UploadTransfer transfer = upload;
        if (transfer == null || transfer.connection != connection || transfer.cancelled) return;
        if (connection.tickNow() - transfer.touched > UPLOAD_TIMEOUT) {
            stopUpload(transfer, "upload_timeout");
            return;
        }
        if (transfer.packJob != null && transfer.packJob.outcome != null) {
            Outcome<Packed> done = transfer.packJob.outcome;
            transfer.packJob = null;
            if (done.failure() != null || done.value() == null) {
                if (done.failure() instanceof LookPackage.CodecUnavailable && !reportedCodecFailure) {
                    reportedCodecFailure = true;
                    LOGGER.warn("Showcase could not load the client Zstandard runtime", done.failure());
                } else if (done.failure() != null) {
                    LOGGER.debug("Showcase packaging failed", done.failure());
                }
                stopUpload(transfer, packingFailureStatus(done.failure()));
                return;
            }
            transfer.packed = done.value();
            offer(transfer);
        }
        if (transfer.readJob == null || transfer.readJob.outcome == null) return;
        Outcome<List<byte[]>> done = transfer.readJob.outcome;
        transfer.readJob = null;
        if (done.failure() != null || done.value() == null) {
            stopUpload(transfer, "upload_read_failed");
            return;
        }
        for (byte[] chunk : done.value()) {
            if (!connection.send(new UploadPart(transfer.intent, transfer.sent, chunk))) {
                stopUpload(transfer, "upload_disconnected");
                return;
            }
            transfer.sent += chunk.length;
        }
        transfer.touched = connection.tickNow();
        if (transfer.sent == transfer.packed.descriptor().packedBytes()) {
            connection.uploadSubmitted(transfer.intent, transfer.packed.descriptor().sha256());
            connection.uploadStatus(transfer.intent, "validating");
            // No further reads are valid after the final window was sent.
            scheduleUploadCleanup(transfer);
        }
    }

    private static String packingFailureStatus(Throwable failure) {
        if (failure instanceof LookPackage.CodecUnavailable) return "client_codec_unavailable";
        if (failure instanceof LegacyCompatibilityRejected) return "compat_legacy_rejected";
        if (!(failure instanceof LookPackage.Rejected rejected)) return "pack_failed";
        return switch (rejected.problem()) {
            case AUDIO -> "pack_audio";
            case EXPRESSION -> "pack_expression";
            case RESOURCE -> "pack_resources";
            case TEXTURE -> "pack_texture";
            case SIZE -> "pack_unpacked";
            case PACKED_SIZE -> "upload_limit";
            case NUMERIC -> switch (rejected.field()) {
                case "visible bounds width", "visible bounds height", "visible bounds offset" -> "pack_numeric_bounds";
                case "animation value" -> "pack_numeric_animation";
                default -> "pack_numeric";
            };
        };
    }

    private void offer(UploadTransfer transfer) {
        if (transfer.cancelled || transfer.offered || !transfer.acknowledged || transfer.packed == null) return;
        LookPackage.Descriptor descriptor = transfer.packed.descriptor();
        Limits current = transfer.connection.limits();
        if (descriptor.packedBytes() > current.packedLimit()) {
            stopUpload(transfer, "upload_limit");
            return;
        }
        if (!transfer.connection.send(new Offer(transfer.intent, transfer.label, descriptor.sha256(), descriptor.packedBytes(),
                descriptor.unpackedBytes(), transfer.texture))) {
            stopUpload(transfer, "upload_disconnected");
            return;
        }
        transfer.offered = true;
        transfer.touched = transfer.connection.tickNow();
        transfer.connection.uploadStatus(transfer.intent, "uploading");
    }

    private static void stopUpload(UploadTransfer transfer, String status) {
        transfer.cancelled = true;
        transfer.connection.uploadStatus(transfer.intent, status);
    }

    private static Packed pack(UploadTransfer transfer) throws IOException {
        if (transfer.cancelled) return null;
        var source = org.openysm.showcase.client.ClientModelManager.readLocalShowcaseSource(transfer.model, transfer.expectedSourceHash);
        if (source == null) throw new IOException("Local source is unavailable");
        if (transfer.cancelled) return null;
        Path file = Files.createTempFile("openysm-showcase-", ".pack");
        boolean keep = false;
        try {
            var descriptor = LookPackage.pack(source, file, transfer.limits.packedLimit());
            if (transfer.dialect != Dialect.CURRENT) {
                // Validate the exact generated frame against the negotiated release parser before any Offer is sent.
                try {
                    var legacy = LookPackage.validate(file, descriptor.packedBytes(), descriptor.unpackedBytes(),
                            transfer.dialect.profile);
                    if (!descriptor.equals(legacy)) throw new LegacyCompatibilityRejected();
                } catch (LookPackage.CodecUnavailable | LegacyCompatibilityRejected rejected) {
                    throw rejected;
                } catch (IOException rejected) {
                    throw new LegacyCompatibilityRejected(rejected);
                }
            }
            if (transfer.cancelled) return null;
            keep = true;
            return new Packed(file, descriptor);
        } finally {
            if (!keep) deleteUpload(file);
        }
    }

    private static List<byte[]> readUpload(UploadTransfer transfer, Packed packed, int offset, int window) throws IOException {
        if (transfer.cancelled) return null;
        try (InputStream stream = Files.newInputStream(packed.file())) {
            stream.skipNBytes(offset);
            var parts = new ArrayList<byte[]>(window);
            int left = packed.descriptor().packedBytes() - offset;
            while (left > 0 && parts.size() < window && !transfer.cancelled) {
                int size = Math.min(CHUNK_BYTES, left);
                byte[] chunk = stream.readNBytes(size);
                if (chunk.length != size) throw new IOException("Upload package changed");
                parts.add(chunk);
                left -= size;
            }
            return parts;
        }
    }

    private void scheduleUploadCleanup(UploadTransfer transfer) {
        if (transfer.cleanupJob != null || transfer.packed == null) return;
        Path file = transfer.packed.file();
        transfer.cleanupJob = job(uploadWorker, () -> { deleteUpload(file); return null; });
    }

    private static void deleteUpload(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException ex) {
            LOGGER.warn("Could not remove a temporary showcase upload", ex);
        }
    }

    private record Packed(Path file, LookPackage.Descriptor descriptor) {}

    private static final class LegacyCompatibilityRejected extends IOException {
        LegacyCompatibilityRejected() { super("Look package is not compatible with the previous official profile"); }
        LegacyCompatibilityRejected(Throwable cause) { super("Look package is not compatible with the previous official profile", cause); }
    }

    private static final class UploadTransfer {
        private final Connection connection;
        private final long intent;
        private final String model;
        private final String label;
        private final String expectedSourceHash;
        private final Limits limits;
        private final Dialect dialect;
        private volatile boolean cancelled;
        private boolean acknowledged;
        private boolean offered;
        private String texture;
        private int sent;
        private long touched;
        private Packed packed;
        private Job<Packed> packJob;
        private Job<List<byte[]>> readJob;
        private Job<Void> cleanupJob;

        UploadTransfer(UploadOrder order, Limits limits) {
            connection = order.connection();
            dialect = connection.uploadDialect();
            intent = order.intent();
            model = order.model();
            label = order.label();
            expectedSourceHash = order.expectedSourceHash();
            texture = order.texture();
            acknowledged = order.acknowledged();
            this.limits = limits;
            touched = connection.tickNow();
        }
    }

    ModelAssembly assembly(Appearance appearance) {
        return assembly(appearance.sha256(), appearance.packedBytes(), appearance.unpackedBytes());
    }

    ModelAssembly assembly(String hash, int packed, int unpacked) {
        Loaded loaded = assemblies.get(hash);
        return loaded != null && loaded.wanted.packed() == packed
                && loaded.wanted.unpacked() == unpacked ? loaded.assembly : null;
    }

    void updatePulls(Connection connection, Demand demand, boolean start) {
        var wanted = demand.bodies();
        long now = connection.tickNow();
        for (var iterator = assemblies.entrySet().iterator(); iterator.hasNext();) {
            var entry = iterator.next();
            Loaded loaded = entry.getValue();
            if (sameContent(loaded.wanted, wanted.get(entry.getKey()))) {
                loaded.idleSince = -1;
            } else if (loaded.idleSince < 0) {
                // Revoke the binding immediately. A new authorized pairing may still reuse this mesh.
                connection.detachHash(entry.getKey());
                loaded.idleSince = now;
            } else if (now - loaded.idleSince >= IDLE_ASSEMBLY_TICKS) {
                ShowcaseModels.release(loaded.assembly);
                iterator.remove();
            }
        }
        for (PullTransfer pull : pulls) {
            if (pull.connection != connection || pull.cancelled) continue;
            // Once on the wire, only a changed reference or tracking loss can revoke this pull.
            if (!connection.valid(pull.target) || !pull.requested && !connection.canStart(pull.target)) {
                cancel(pull, true);
                continue;
            }
            if (start) progress(pull);
        }
        if (!start) return;
        noteCacheOwners(connection, demand.visibleSubjects());
        if (wanted.isEmpty()) return;
        cooldowns.values().removeIf(until -> until <= now);
        inspectionCooldowns.values().removeIf(until -> until <= now);
        if (connection.scope() == null) {
            wanted.values().forEach(item -> connection.pullStatus(item, "cache_unavailable"));
            return;
        }
        // Apply lane backoff before choosing the representative of a shared body. A cooling
        // world request must not hide an eligible inspection of the same model, or vice versa.
        var candidates = demand.visibleSubjects().stream()
                .filter(candidate -> !assemblies.containsKey(candidate.hash()) && canAttempt(candidate, now,
                        nextPullAttempt, cooldowns, inspectionCooldowns))
                .filter(candidate -> pulls.stream().noneMatch(pull -> pull.target.hash().equals(candidate.hash())))
                .sorted(Comparator.comparingDouble(Wanted::distance)).toList();
        var considered = new HashSet<String>();
        for (Wanted next : candidates) {
            if (!considered.add(next.hash())) continue;
            boolean interactive = next.distance() < 0;
            if (!ShowcaseModelMemoryPolicy.fits(0, next.packed(), GeneralConfig.modelLoadingBudgetBytes())) {
                if (interactive) connection.pullBlocked(next, "model_memory_limit");
                continue;
            }
            if (pulls.size() >= Math.min(MAX_PULLS, connection.limits().pullsPerClient())) continue;
            if (!reserveModelLoading(connection, demand, next)) {
                if (interactive) connection.pullBlocked(next, "model_memory_wait");
                continue;
            }
            if (interactive) connection.pullStatus(next, "waiting");
            PullTransfer pull = new PullTransfer(connection, next);
            pulls.add(pull);
            pull.job = job(pullWorkers, () -> probe(pull));
        }
    }

    static boolean canAttempt(Wanted wanted, long tick, long worldBackoff,
                              Map<String, Long> worldCooldowns, Map<String, Long> previewCooldowns) {
        if (wanted.inspectionId() != 0) return previewCooldowns.getOrDefault(wanted.hash(), 0L) <= tick;
        return tick >= worldBackoff && worldCooldowns.getOrDefault(wanted.hash(), 0L) <= tick;
    }

    private long modelLoadingBytesInUse() {
        long used = 0;
        for (Loaded loaded : assemblies.values()) used = saturatingAdd(used, loaded.wanted.packed());
        for (PullTransfer pull : pulls) {
            if (!pull.cancelled) used = saturatingAdd(used, pull.target.packed());
        }
        return used;
    }

    private static long saturatingAdd(long left, long right) {
        return Long.MAX_VALUE - left < right ? Long.MAX_VALUE : left + right;
    }

    private boolean reserveModelLoading(Connection connection, Demand scene, Wanted next) {
        long limit = GeneralConfig.modelLoadingBudgetBytes();
        long incoming = next.packed();
        if (!ShowcaseModelMemoryPolicy.fits(0, incoming, limit)) return false;
        while (!ShowcaseModelMemoryPolicy.fits(modelLoadingBytesInUse(), incoming, limit)) {
            String victim = null;
            Wanted victimDemand = null;
            boolean victimIdle = false;
            for (var entry : assemblies.entrySet()) {
                String hash = entry.getKey();
                Loaded loaded = entry.getValue();
                Wanted demand = scene.bodies().get(hash);
                if (!ShowcaseModelMemoryPolicy.canEvict(demand != null && demand.canStart(),
                        scene.holds(hash), loaded.idleSince >= 0)) continue;
                boolean idle = loaded.idleSince >= 0;
                if (victim == null || idle && !victimIdle
                        || idle == victimIdle && distance(demand) > distance(victimDemand)) {
                    victim = hash;
                    victimDemand = demand;
                    victimIdle = idle;
                }
            }
            if (victim == null) return reserveCutover(connection, scene, next, incoming, limit);
            evictAssembly(connection, victim);
        }
        return true;
    }

    private boolean reserveCutover(Connection connection, Demand scene, Wanted next, long incoming, long limit) {
        // No ordinary victim can make space. Only release previous bodies if that is
        // sufficient to load their own successor and no other visible subject needs them.
        long retained = modelLoadingBytesInUse();
        var cutovers = new ArrayList<String>();
        for (var entry : assemblies.entrySet()) {
            if (!scene.canCutOver(entry.getKey(), next.hash())) continue;
            retained -= entry.getValue().wanted.packed();
            cutovers.add(entry.getKey());
            if (ShowcaseModelMemoryPolicy.fits(retained, incoming, limit)) {
                cutovers.forEach(hash -> evictAssembly(connection, hash));
                return true;
            }
        }
        return false;
    }

    private void evictAssembly(Connection connection, String hash) {
        connection.detachHash(hash);
        ShowcaseModels.release(assemblies.remove(hash).assembly);
    }

    private static double distance(Wanted wanted) {
        return wanted == null ? Double.POSITIVE_INFINITY : wanted.distance();
    }

    private static boolean sameContent(Wanted left, Wanted right) {
        return right != null && left.packed() == right.packed() && left.unpacked() == right.unpacked();
    }

    private enum PullStage { CACHE, RECEIVE, WRITE, FINISH }

    private static final class PullTransfer {
        private final Connection connection;
        private final Wanted target;
        private final String scope;
        private long id;
        private final List<byte[]> chunks = new ArrayList<>(PULL_WINDOW);
        private volatile boolean cancelled;
        private EncryptedLookCache.Receiver receiver;
        private PullStage stage = PullStage.CACHE;
        private Job<ModelAssembly> job;
        private Job<Void> cleanupJob;
        private boolean requested;
        private int offset;
        private long touched;

        PullTransfer(Connection connection, Wanted target) {
            this.connection = connection;
            this.target = target;
            this.scope = connection.scope();
            touched = connection.tickNow();
        }
    }

    private ModelAssembly probe(PullTransfer pull) throws IOException {
        if (pull.cancelled) return null;
        if (encryptedCache == null && (!Files.isDirectory(ModelStoragePaths.SHOWCASE_CLIENT)
                || !Files.isRegularFile(ModelStoragePaths.SHOWCASE_CACHE_KEY, java.nio.file.LinkOption.NOFOLLOW_LINKS))) return null;
        EncryptedLookCache cache = cache();
        try {
            return load(pull, cache);
        } catch (BadCacheEntry failure) {
            cache.invalidate(pull.scope, LookPackage.VERSION, pull.target.hash());
            return null;
        }
    }

    private static ModelAssembly load(PullTransfer pull, EncryptedLookCache cache) throws IOException {
        if (pull.cancelled) return null;
        final RawYsmModel raw;
        try (InputStream stream = cache.open(pull.scope, LookPackage.VERSION, pull.target.hash(), pull.target.packed())) {
            if (stream == null) return null;
            raw = decode(pull, stream);
        } catch (CancelledPull ignored) {
            return null;
        } catch (LookPackage.CodecUnavailable unavailable) {
            // The committed body remains usable once the local codec is working again.
            throw unavailable;
        } catch (IOException ex) {
            throw new BadCacheEntry(ex);
        }
        return assemble(pull, raw);
    }

    private static RawYsmModel decode(PullTransfer pull, InputStream stream) throws IOException {
        var cancellable = new FilterInputStream(stream) {
            private void checkCancelled() throws CancelledPull {
                if (pull.cancelled) throw new CancelledPull();
            }

            @Override public int read() throws IOException {
                checkCancelled();
                return super.read();
            }

            @Override public int read(byte[] bytes, int offset, int length) throws IOException {
                checkCancelled();
                return super.read(bytes, offset, length);
            }
        };
        var raw = LookPackage.readExact(cancellable, pull.target.packed(), pull.target.unpacked());
        if (cancellable.read() != -1) throw new IOException("Unexpected data after the authenticated package");
        return raw;
    }

    private static ModelAssembly assemble(PullTransfer pull, RawYsmModel raw) throws AssemblyFailure {
        if (pull.cancelled) return null;
        try {
            // The runtime format omits source identity. Pass the verified package identity to the model mapper.
            raw.properties.sha256 = pull.target.hash();
            ModelAssembly model = ShowcaseModels.assemble(raw);
            if (model == null) throw new IllegalStateException("No assembly was produced");
            return model;
        } catch (RuntimeException | LinkageError failure) {
            throw new AssemblyFailure(failure);
        }
    }

    private static final class CancelledPull extends IOException {}

    private static final class AssemblyFailure extends IOException {
        AssemblyFailure(Throwable cause) { super(cause); }
    }

    private static final class BadCacheEntry extends IOException {
        BadCacheEntry(IOException cause) { super(cause); }
    }

    private ModelAssembly write(PullTransfer pull, List<byte[]> chunks, boolean last) throws IOException {
        if (pull.cancelled) return null;
        EncryptedLookCache cache = cache();
        if (pull.receiver == null) pull.receiver = cache.begin(pull.scope, LookPackage.VERSION, pull.target.hash(), pull.target.packed());
        for (byte[] chunk : chunks) {
            if (pull.cancelled) return null;
            pull.receiver.append(chunk);
        }
        if (!last || pull.cancelled) return null;
        RawYsmModel raw;
        try (var receiver = pull.receiver) {
            try (InputStream stream = receiver.openForValidation()) {
                raw = decode(pull, stream);
            } catch (CancelledPull ignored) {
                return null;
            } catch (LookPackage.CodecUnavailable unavailable) {
                throw unavailable;
            } catch (IOException ex) {
                throw new BadCacheEntry(ex);
            }
            if (pull.cancelled) return null;
            receiver.commit();
        } finally {
            pull.receiver = null;
        }
        return assemble(pull, raw);
    }

    int downloadPercent(Connection connection, Appearance look) {
        for (PullTransfer pull : pulls) {
            if (pull.cancelled || pull.connection != connection || !pull.requested
                    || !pull.target.hash().equals(look.sha256()) || pull.target.packed() != look.packedBytes()) continue;
            return (int) (pull.offset * 100L / pull.target.packed());
        }
        return -1;
    }

    void part(Connection connection, PullPart part) {
        PullTransfer pull = find(connection, part.id());
        if (pull == null || !pull.requested) return;
        if (!connection.valid(pull.target)) {
            cancel(pull, true);
            return;
        }
        int expected = Math.min(CHUNK_BYTES, pull.target.packed() - pull.offset);
        if (pull.stage != PullStage.RECEIVE || part.offset() != pull.offset || expected <= 0 || part.bytes().length == 0 || part.bytes().length > expected) {
            fail(pull, "pull_protocol", ERROR_TICKS);
            return;
        }
        pull.chunks.add(part.bytes());
        pull.offset += part.bytes().length;
        pull.touched = connection.tickNow();
        boolean last = pull.offset == pull.target.packed();
        if (!last && pull.chunks.size() < PULL_WINDOW) return;
        List<byte[]> batch = List.copyOf(pull.chunks);
        pull.chunks.clear();
        pull.stage = last ? PullStage.FINISH : PullStage.WRITE;
        pull.job = job(pullWorkers, () -> write(pull, batch, last));
    }

    void pullFailed(Connection connection, PullFailed failed) {
        PullTransfer pull = find(connection, failed.id());
        if (pull != null) {
            pull.requested = false;
            int retryDelay = failed.status().equals("busy") || failed.status().equals("not_visible") ? BUSY_TICKS : ERROR_TICKS;
            fail(pull, failed.status(), retryDelay);
        }
    }

    private PullTransfer find(Connection connection, long id) {
        for (PullTransfer pull : pulls) {
            if (pull.connection == connection && pull.id == id && !pull.cancelled) return pull;
        }
        return null;
    }

    private void progress(PullTransfer pull) {
        Connection connection = pull.connection;
        if (connection.tickNow() - pull.touched > TRANSFER_TIMEOUT) {
            fail(pull, "pull_timeout", ERROR_TICKS);
            return;
        }
        if (pull.job == null || pull.job.outcome == null) return;
        Outcome<ModelAssembly> done = pull.job.outcome;
        pull.job = null;
        if (done.failure() != null) {
            if (!reportedPullFailure) {
                LOGGER.warn("Showcase pull failed during {}", pull.stage, done.failure());
                reportedPullFailure = true;
            } else {
                LOGGER.debug("Showcase pull failed during {}", pull.stage, done.failure());
            }
            String status = switch (done.failure()) {
                case BadCacheEntry ignored -> "pull_invalid";
                case LookPackage.CodecUnavailable ignored -> "client_codec_unavailable";
                case AssemblyFailure ignored -> "assembly_failed";
                default -> "cache_unavailable";
            };
            fail(pull, status, ERROR_TICKS);
            return;
        }
        pull.touched = connection.tickNow();
        switch (pull.stage) {
            case CACHE -> {
                if (done.value() != null) {
                    attach(pull, done.value());
                    return;
                }
                pull.id = ++pullId;
                pull.requested = connection.send(new Pull(pull.id, pull.target.owner(), pull.target.revision(), pull.target.inspectionId(), pull.target.maid()));
                if (!pull.requested) cancel(pull, false);
                else pull.stage = PullStage.RECEIVE;
            }
            case WRITE -> {
                if (connection.send(new PullAck(pull.id, pull.offset))) pull.stage = PullStage.RECEIVE;
                else cancel(pull, false);
            }
            case FINISH -> {
                if (done.value() == null) {
                    fail(pull, "pull_invalid", ERROR_TICKS);
                    return;
                }
                if (connection.send(new PullAck(pull.id, pull.offset))) {
                    pull.requested = false;
                    attach(pull, done.value());
                } else {
                    ShowcaseModels.release(done.value());
                    cancel(pull, false);
                }
            }
            case RECEIVE -> throw new IllegalStateException("Unexpected showcase job completion");
        }
    }

    private void attach(PullTransfer pull, ModelAssembly model) {
        pull.connection.pullStatus(pull.target, "");
        assemblies.put(pull.target.hash(), new Loaded(pull.target, model));
        cancel(pull, false);
    }

    private void cancel(PullTransfer pull, boolean tellServer) {
        if (pull.cancelled) return;
        pull.cancelled = true;
        pull.chunks.clear();
        if (tellServer && pull.requested) pull.connection.send(new CancelPull(pull.id));
    }

    private void fail(PullTransfer pull, String status, int wait) {
        pull.connection.pullStatus(pull.target, status);
        if (pull.target.inspectionId() == 0 && (status.equals("busy") || status.equals("cache_unavailable"))) {
            nextPullAttempt = Math.max(nextPullAttempt, pull.connection.tickNow() + wait);
        }
        var recentFailures = pull.target.inspectionId() == 0 ? cooldowns : inspectionCooldowns;
        if (recentFailures.size() >= MAX_COOLDOWNS) {
            var first = recentFailures.keySet().iterator();
            first.next();
            first.remove();
        }
        recentFailures.put(pull.target.hash(), pull.connection.tickNow() + wait);
        cancel(pull, true);
    }

    void retryInspection(String hash) { inspectionCooldowns.remove(hash); }

    /** A confirmed public directory selection supersedes the previous download, unlike hiding or untracking. */
    void releaseCacheOwner(Connection connection, UUID subject, boolean controlled) {
        String scope = connection.scope();
        if (scope == null) return;
        var owner = new CacheOwner(scope, subject, controlled);
        if (pendingOwners.size() < MAX_OBSERVED_OWNERS || pendingOwners.containsKey(owner)) {
            pendingOwners.put(owner, new CachedLook("", connection.tickNow()));
        }
    }

    private void noteCacheOwners(Connection connection, List<Wanted> visibleSubjects) {
        String scope = connection.scope();
        if (scope == null) return;
        long now = connection.tickNow();
        for (Wanted wanted : visibleSubjects) {
            Loaded loaded = assemblies.get(wanted.hash());
            if (loaded == null || !sameContent(loaded.wanted, wanted) || !connection.valid(wanted)) continue;
            var owner = new CacheOwner(scope, wanted.owner(), wanted.maid());
            CachedLook previous = pendingOwners.getOrDefault(owner, rememberedOwners.get(owner));
            if ((previous == null || !wanted.hash().equals(previous.hash()) || now - previous.loadedAt() >= CACHE_TOUCH_TICKS)
                    && (pendingOwners.size() < MAX_OBSERVED_OWNERS || pendingOwners.containsKey(owner))) {
                pendingOwners.put(owner, new CachedLook(wanted.hash(), now));
            }
        }
    }

    private void flushCacheOwners(long tick) {
        if (ownersWrite != null) {
            Outcome<Set<UUID>> outcome = ownersWrite.job().outcome;
            if (outcome == null) return;
            if (outcome.failure() != null) {
                LOGGER.debug("Could not update showcase cache ownership", outcome.failure());
                nextOwnersWrite = tick + ERROR_TICKS;
            } else {
                if (rememberedOwners.size() >= MAX_OBSERVED_OWNERS) rememberedOwners.clear();
                for (var change : ownersWrite.changes().entrySet()) {
                    CacheOwner owner = change.getKey();
                    CachedLook look = change.getValue();
                    pendingOwners.remove(owner, look);
                    if (look.hash().isEmpty()) rememberedOwners.remove(owner);
                    else if (outcome.value().contains(owner.player())) rememberedOwners.put(owner, look);
                    else nextOwnersWrite = tick + ERROR_TICKS;
                }
            }
            ownersWrite = null;
        }
        if (pendingOwners.isEmpty() || tick < nextOwnersWrite) return;
        CacheOwner first = pendingOwners.firstEntry().getKey();
        var changes = new HashMap<CacheOwner, CachedLook>();
        var hashes = new HashMap<UUID, String>();
        pendingOwners.forEach((owner, look) -> {
            if (!owner.scope().equals(first.scope()) || owner.controlled() != first.controlled()) return;
            changes.put(owner, look);
            hashes.put(owner.player(), look.hash());
        });
        ownersWrite = new OwnersWrite(changes, job(pullWorkers, () -> {
            if (encryptedCache == null && hashes.values().stream().allMatch(String::isEmpty)
                    && !Files.isDirectory(ModelStoragePaths.SHOWCASE_CLIENT)) return Set.of();
            return cache().rememberSubjects(first.scope(), LookPackage.VERSION, hashes, first.controlled());
        }));
    }

    void pruneCache(long tick) {
        flushCacheOwners(tick);
        if (encryptedCache == null || tick < nextCachePrune || !pulls.isEmpty()) return;
        nextCachePrune = tick + 20L * 60 * 30;
        job(pullWorkers, () -> {
            try {
                cache().prune();
            } catch (IOException failure) {
                LOGGER.debug("Could not prune the encrypted showcase cache", failure);
            }
            return null;
        });
    }

    void reap() {
        if (upload != null && upload.cancelled && (upload.packJob == null || upload.packJob.outcome != null)
                && (upload.readJob == null || upload.readJob.outcome != null)) {
            if (upload.packJob != null) {
                upload.packed = upload.packJob.outcome.value();
                upload.packJob = null;
            }
            scheduleUploadCleanup(upload);
            if (upload.cleanupJob == null || upload.cleanupJob.outcome != null) upload = null;
        }
        for (var it = pulls.iterator(); it.hasNext();) {
            PullTransfer pull = it.next();
            if (!pull.cancelled || pull.job != null && pull.job.outcome == null) continue;
            if (pull.job != null) {
                ModelAssembly discarded = pull.job.outcome.value();
                if (discarded != null) ShowcaseModels.release(discarded);
                pull.job = null;
            }
            if (pull.receiver != null && pull.cleanupJob == null) {
                var receiver = pull.receiver;
                pull.cleanupJob = job(pullWorkers, () -> { receiver.close(); return null; });
            }
            if (pull.cleanupJob == null || pull.cleanupJob.outcome != null) {
                if (pull.cleanupJob != null && pull.cleanupJob.outcome.failure() != null) {
                    LOGGER.warn("Could not remove a partial showcase download", pull.cleanupJob.outcome.failure());
                }
                it.remove();
            }
        }
    }
}
