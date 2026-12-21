package org.openysm.showcase.publication;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.crypto.spec.SecretKeySpec;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributeView;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import static org.openysm.showcase.publication.EncryptedLookCacheRecords.KEY_BYTES;
import static org.openysm.showcase.publication.EncryptedLookCacheRecords.RECORD_BYTES;

/**
 * Local disk cache for received looks. One client worker owns this cache, its directory, and all
 * receivers and streams. The caller checks the current server reference before opening a look,
 * reads through EOF before accepting it, and invalidates entries that fail authentication or I/O.
 * The key and cache directories belong to this local instance.
 */
public final class EncryptedLookCache {
    private static final Logger LOGGER = LoggerFactory.getLogger(EncryptedLookCache.class);
    private static final HexFormat HEX = HexFormat.of();
    private static final Pattern ENTRY_NAME = Pattern.compile("elc-([0-9a-f]{64})\\.bin");
    private static final Pattern PART_NAME = Pattern.compile("elc-([0-9a-f]{64})-[0-9a-f]{32}\\.part");
    private static final LinkOption NOFOLLOW = LinkOption.NOFOLLOW_LINKS;

    private final Path dataDir;
    private final long maxBytes;
    private final int maxEntries;
    private Duration ttl;
    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec key;
    private final Map<String, Pending> pending = new HashMap<>();
    private final Map<String, ReadLease> readers = new HashMap<>();
    private long pendingBytes;
    private LookCacheOwners ownership;

    public EncryptedLookCache(Path dataDir, Path keyFile, long maxBytes, int maxEntries, Duration ttl)
            throws IOException {
        this.ttl = Objects.requireNonNull(ttl, "ttl");
        if (maxBytes < 0 || maxEntries < 0 || ttl.isNegative()) {
            throw new IllegalArgumentException("Cache limits must be nonnegative");
        }
        this.maxBytes = maxBytes;
        this.maxEntries = maxEntries;
        Path requestedDir = dataDir.toAbsolutePath().normalize();
        Path requestedKey = keyFile.toAbsolutePath().normalize();
        if (requestedKey.startsWith(requestedDir) || requestedKey.getParent() == null) {
            throw new IOException("Cache key must be stored outside the cache directory");
        }
        this.dataDir = Files.createDirectories(requestedDir).toRealPath();
        Path keyParent = Files.createDirectories(requestedKey.getParent()).toRealPath();
        Path localKey = keyParent.resolve(requestedKey.getFileName());
        if (localKey.startsWith(this.dataDir)) {
            throw new IOException("Cache key must be stored outside the cache directory");
        }
        this.key = loadKey(localKey);
        prune();
    }

    public void retention(Duration ttl) {
        Objects.requireNonNull(ttl, "ttl");
        if (ttl.isNegative()) throw new IllegalArgumentException("Cache retention must be nonnegative");
        this.ttl = ttl;
    }

    /**
     * Returns null for a miss or expired entry. Authentication failures can occur on open or read.
     * An open stream reserves its committed entry until closed.
     */
    public InputStream open(String serverScope, int formatVersion, String sha256, int expectedSize)
            throws IOException {
        Identity id = identity(serverScope, formatVersion, sha256);
        long diskSize = checkSize(expectedSize);
        VerifiedInput stream = openVerified(entryPath(id.name()), id, expectedSize, diskSize, true);
        if (stream != null) {
            ReadLease lease = readers.computeIfAbsent(id.name(), ignored -> new ReadLease(diskSize));
            lease.streams++;
            stream.lease = id.name();
        }
        return stream;
    }

    private VerifiedInput openVerified(Path path, Identity id, int expectedSize, long diskSize, boolean committed)
            throws IOException {
        BasicFileAttributes attrs = attributes(path);
        if (attrs == null) {
            return null;
        }
        if (!attrs.isRegularFile()) {
            throw new IOException("Cache entry is not a regular file");
        }
        FileChannel channel = FileChannel.open(path, StandardOpenOption.READ, NOFOLLOW);
        try {
            if (channel.size() != diskSize) {
                throw new EncryptedLookCacheRecords.CorruptEntry("Cache file does not match expected length");
            }
            DataInputStream input = new DataInputStream(Channels.newInputStream(channel));
            EncryptedLookCacheRecords records = EncryptedLookCacheRecords.open(input, key, id.binding(), diskSize);
            if (records.size != expectedSize) {
                throw new EncryptedLookCacheRecords.CorruptEntry("Cache header does not match expected length");
            }
            if (!pending.containsKey(id.name()) && expired(attrs.lastModifiedTime().toMillis(), Instant.now())) {
                channel.close();
                return null;
            }
            VerifiedInput stream = new VerifiedInput(input, records, id.digest(), committed ? path : null);
            if (expectedSize == 0) {
                stream.verifyEnd();
            }
            return stream;
        } catch (IOException | RuntimeException e) {
            closeOnError(channel, e);
            throw e;
        }
    }

    /** Reserves space for an encrypted partial. Always close the receiver, including after errors. */
    public Receiver begin(String serverScope, int formatVersion, String sha256, int expectedSize) throws IOException {
        Identity id = identity(serverScope, formatVersion, sha256);
        long diskSize = checkSize(expectedSize);
        if (pending.containsKey(id.name())) {
            throw new IOException("Cache entry cannot be received");
        }
        // A census is sufficient for admission when every current file and the new reservation fit.
        // Under pressure, authenticate candidate headers before eviction. Hits still verify the full body.
        if (!hasCapacity(diskSize)) pruneFor(diskSize, 1, id.name());
        Path path = dataDir.resolve("elc-" + id.name() + "-" + HEX.formatHex(randomBytes(16)) + ".part");
        FileChannel channel = FileChannel.open(path, StandardOpenOption.WRITE, StandardOpenOption.CREATE_NEW, NOFOLLOW);
        try {
            EncryptedLookCacheRecords records = EncryptedLookCacheRecords.create(channel, key, id.binding(),
                    expectedSize, Instant.now().toEpochMilli(), randomBytes(KEY_BYTES));
            Pending receiver = new Pending(id, path, diskSize, channel, records);
            pending.put(id.name(), receiver);
            pendingBytes += diskSize;
            return receiver;
        } catch (IOException | RuntimeException e) {
            closeOnError(channel, e);
            try {
                deleteRegular(path);
            } catch (IOException cleanupFailure) {
                e.addSuppressed(cleanupFailure);
            }
            throw e;
        }
    }

    /** Removes the exact committed entry after its readers close. Receivers must also be closed separately. */
    public void invalidate(String serverScope, int formatVersion, String sha256) throws IOException {
        String name = identity(serverScope, formatVersion, sha256).name();
        requireNoReaders(name);
        deleteRegular(entryPath(name));
    }

    /** Records the latest verified cached body for each player in this server scope. */
    public Set<UUID> rememberPlayers(String scope, int version, Map<UUID, String> verified) throws IOException {
        return rememberSubjects(scope, version, verified, false);
    }

    /** An empty digest explicitly releases a cache owner; a missing or invalid replacement never does. */
    public Set<UUID> rememberSubjects(String scope, int version, Map<UUID, String> verified, boolean controlled) throws IOException {
        var entries = new HashMap<String, String>();
        var players = new HashMap<String, UUID>();
        var checked = new HashMap<String, Boolean>();
        Instant now = Instant.now();
        for (var look : verified.entrySet()) {
            String entry = look.getValue().isEmpty() ? "" : identity(scope, version, look.getValue()).name();
            if (!entry.isEmpty() && !checked.containsKey(entry)) {
                boolean present = inspectEntry(entryPath(entry), entry, now, true) != null;
                checked.put(entry, present);
                if (present) touchEntry(entryPath(entry));
            }
            if (!entry.isEmpty() && !checked.get(entry)) continue;
            UUID player = look.getKey();
            byte[] playerId = ByteBuffer.allocate(16).putLong(player.getMostSignificantBits())
                    .putLong(player.getLeastSignificantBits()).array();
            // Keep the existing player key. An ordinary bot can legitimately reuse that player's UUID.
            var ownerDigest = scopedDigest(scope, version);
            if (controlled) ownerDigest.update((byte) 1);
            String owner = HEX.formatHex(ownerDigest.digest(playerId));
            entries.put(owner, entry);
            players.put(owner, player);
        }
        LookCacheOwners index = ownership();
        index.replace(entries);
        removeRetired(index);
        var remembered = new HashSet<UUID>();
        entries.forEach((owner, entry) -> {
            if (index.owns(owner, entry)) remembered.add(players.get(owner));
        });
        return remembered;
    }

    private LookCacheOwners ownership() throws IOException {
        if (ownership == null) ownership = new LookCacheOwners(dataDir.resolve(LookCacheOwners.NAME));
        return ownership;
    }

    private void removeRetired(LookCacheOwners index) throws IOException {
        var removed = new HashSet<String>();
        for (String entry : index.retirements()) {
            if (readers.containsKey(entry) || pending.containsKey(entry)) continue;
            deleteRegular(entryPath(entry));
            removed.add(entry);
        }
        index.finishRetirements(removed);
    }

    private void requireNoReaders(String name) throws IOException {
        if (readers.containsKey(name)) throw new IOException("Cache entry has an open reader");
    }

    private boolean hasCapacity(long reserveBytes) throws IOException {
        long availableBytes = maxBytes - pendingBytes - reserveBytes;
        int availableEntries = maxEntries - pending.size() - 1;
        if (availableBytes < 0 || availableEntries <= 0) return false;
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dataDir)) {
            for (Path path : stream) {
                String name = path.getFileName().toString();
                var part = PART_NAME.matcher(name);
                if (part.matches()) {
                    if (!activePartial(path, part.group(1)) && regularSize(path) >= 0) return false;
                } else if (ENTRY_NAME.matcher(name).matches()) {
                    long size = regularSize(path);
                    if (size >= 0) {
                        availableBytes -= size;
                        availableEntries--;
                        if (availableBytes < 0 || availableEntries <= 0) return false;
                    }
                }
            }
            return true;
        } catch (DirectoryIteratorException e) {
            throw e.getCause();
        }
    }

    private boolean activePartial(Path path, String name) {
        Pending active = pending.get(name);
        return active != null && active.path.equals(path);
    }

    private static long regularSize(Path path) throws IOException {
        BasicFileAttributes attrs = attributes(path);
        return attrs != null && attrs.isRegularFile() ? attrs.size() : -1;
    }

    /** Removes expired entries and inactive partials and enforces both capacity limits using LRU. */
    public void prune() throws IOException {
        pruneFor(0, 0, null);
        try {
            pruneOwnership();
        } catch (IOException failure) {
            // The owner index is derived data; a failure here cannot block reading or downloading a body.
            LOGGER.debug("Could not prune showcase cache ownership", failure);
        }
    }

    private void pruneOwnership() throws IOException {
        if (ownership == null && !Files.isRegularFile(dataDir.resolve(LookCacheOwners.NAME), NOFOLLOW)) return;
        LookCacheOwners index = ownership();
        removeRetired(index);
        var present = new HashSet<String>();
        try (var paths = Files.newDirectoryStream(dataDir, "elc-*.bin")) {
            for (Path path : paths) {
                var match = ENTRY_NAME.matcher(path.getFileName().toString());
                if (match.matches() && regularSize(path) >= 0) present.add(match.group(1));
            }
        }
        index.forgetMissing(present);
    }

    private void pruneFor(long reserveBytes, int reserveEntries, String keep) throws IOException {
        long availableBytes = maxBytes - pendingBytes - reserveBytes;
        int availableEntries = maxEntries - pending.size() - reserveEntries;
        if (availableBytes < 0 || availableEntries < 0) {
            throw new IOException("Cache capacity is reserved by active receivers");
        }
        Instant now = Instant.now();
        var pinnedEntries = new HashSet<String>();
        if (ownership != null || Files.isRegularFile(dataDir.resolve(LookCacheOwners.NAME), NOFOLLOW)) {
            LookCacheOwners index = ownership();
            for (String name : index.entries()) {
                if (pending.containsKey(name)) {
                    pinnedEntries.add(name);
                    continue;
                }
                // A current view refreshes last access; historical owner references alone
                // must not pin a body forever after it leaves the visible-scene retention window.
                if (inspectEntry(entryPath(name), name, now) != null) pinnedEntries.add(name);
            }
        }
        var protectedEntries = new HashSet<>(pending.keySet());
        protectedEntries.addAll(readers.keySet());
        protectedEntries.addAll(pinnedEntries);
        if (keep != null) protectedEntries.add(keep);
        for (String name : protectedEntries) {
            // Active owner bodies may take the cache above its ordinary LRU budget; their
            // documented inactivity expiry (or owner replacement retirement) releases them.
            if (pinnedEntries.contains(name)) continue;
            ReadLease lease = readers.get(name);
            DiskEntry previous = lease == null
                    ? inspectEntry(entryPath(name), name, now, name.equals(keep) || pending.containsKey(name)) : null;
            if (lease == null && previous == null) continue;
            availableBytes -= lease == null ? previous.size() : lease.diskSize;
            availableEntries--;
            if (availableBytes < 0 || availableEntries < 0) {
                throw new IOException("Cache capacity is reserved by active entries");
            }
        }
        PriorityQueue<DiskEntry> oldest = new PriorityQueue<>(Comparator.comparing(DiskEntry::lastUsed)
                .thenComparing(e -> e.path().getFileName().toString()));
        // Maintain only the newest entries that fit. After an eviction, an older entry encountered
        // later cannot be retained even if it would fit in the space the eviction freed.
        DiskEntry evictionBoundary = null;
        long keptBytes = 0;
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(dataDir)) {
            for (Path path : stream) {
                String name = path.getFileName().toString();
                var partMatcher = PART_NAME.matcher(name);
                if (partMatcher.matches()) {
                    if (!activePartial(path, partMatcher.group(1))) {
                        deleteRegular(path);
                    }
                    continue;
                }
                var entryMatcher = ENTRY_NAME.matcher(name);
                if (!entryMatcher.matches() || protectedEntries.contains(entryMatcher.group(1))) {
                    continue;
                }
                DiskEntry entry = inspectEntry(path, entryMatcher.group(1), now);
                if (entry == null) {
                    continue;
                }
                if (evictionBoundary != null && oldest.comparator().compare(entry, evictionBoundary) <= 0) {
                    deleteRegular(path);
                    continue;
                }
                while (!oldest.isEmpty() && oldest.comparator().compare(oldest.element(), entry) < 0
                        && (oldest.size() >= availableEntries || entry.size() > availableBytes - keptBytes)) {
                    DiskEntry evicted = oldest.remove();
                    deleteRegular(evicted.path());
                    keptBytes -= evicted.size();
                    evictionBoundary = evicted;
                }
                if (oldest.size() >= availableEntries || entry.size() > availableBytes - keptBytes) {
                    deleteRegular(path);
                    evictionBoundary = entry;
                } else {
                    oldest.add(entry);
                    keptBytes += entry.size();
                }
            }
        } catch (DirectoryIteratorException e) {
            throw e.getCause();
        }
    }

    private DiskEntry inspectEntry(Path path, String name, Instant now) throws IOException {
        return inspectEntry(path, name, now, false);
    }

    private DiskEntry inspectEntry(Path path, String name, Instant now, boolean renewCurrentOwner) throws IOException {
        BasicFileAttributes attrs = attributes(path);
        if (attrs == null || !attrs.isRegularFile()) {
            return null;
        }
        if (attrs.size() <= maxBytes) {
            try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ, NOFOLLOW)) {
                long size = channel.size();
                if (size <= maxBytes) {
                    DataInputStream input = new DataInputStream(Channels.newInputStream(channel));
                    EncryptedLookCacheRecords records = EncryptedLookCacheRecords.open(input, key, HEX.parseHex(name), size);
                    if (renewCurrentOwner || !expired(attrs.lastModifiedTime().toMillis(), now)) {
                        return new DiskEntry(path, size, attrs.lastModifiedTime());
                    }
                }
            } catch (EncryptedLookCacheRecords.CorruptEntry ignored) {
                // Only remove corrupt files under the cache's exact filename pattern.
            }
        }
        deleteRegular(path);
        return null;
    }

    private void touchEntry(Path path) throws IOException {
        BasicFileAttributeView attrs = Files.getFileAttributeView(path, BasicFileAttributeView.class, NOFOLLOW);
        if (attrs == null) return;
        try {
            attrs.setTimes(FileTime.from(Instant.now()), null, null);
        } catch (NoSuchFileException ignored) {
            // The entry can be invalidated concurrently by its owning worker.
        }
    }

    private boolean expired(long lastViewedAt, Instant now) {
        if (ttl.isZero()) return false;
        Instant viewed = Instant.ofEpochMilli(lastViewedAt);
        return viewed.isAfter(now) || Duration.between(viewed, now).compareTo(ttl) >= 0;
    }

    private long checkSize(int size) throws IOException {
        long diskSize = EncryptedLookCacheRecords.diskSize(size);
        if (size < 0 || diskSize > maxBytes || maxEntries == 0) {
            throw new IOException("Look exceeds cache capacity");
        }
        return diskSize;
    }

    private static Identity identity(String scope, int version, String sha256) throws IOException {
        if (scope == null || scope.isEmpty() || sha256 == null || sha256.length() != 64) {
            throw new IOException("Invalid cache scope or SHA-256");
        }
        byte[] expected;
        try {
            expected = HEX.parseHex(sha256);
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid cache SHA-256", e);
        }
        byte[] binding = scopedDigest(scope, version).digest(expected);
        return new Identity(HEX.formatHex(binding), binding, expected);
    }

    private static MessageDigest scopedDigest(String scope, int version) {
        MessageDigest identity = EncryptedLookCacheRecords.sha256();
        identity.update(ByteBuffer.allocate(2 * Integer.BYTES).putInt(version).putInt(scope.length()).array());
        // Hash exact UTF-16 code units without replacement or normalization of the caller's scope.
        for (int i = 0; i < scope.length(); i++) {
            char unit = scope.charAt(i);
            identity.update((byte) (unit >>> 8));
            identity.update((byte) unit);
        }
        return identity;
    }

    private SecretKeySpec loadKey(Path path) throws IOException {
        BasicFileAttributes existing = attributes(path);
        byte[] bytes;
        if (existing == null) {
            bytes = randomBytes(KEY_BYTES);
            // Generate the key beside its destination so its first publication is atomic.
            Path parent = path.getParent();
            Path temp = Files.getFileStore(parent).supportsFileAttributeView("posix")
                    ? Files.createTempFile(parent, "elc-key-", ".tmp",
                            PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")))
                    : Files.createTempFile(parent, "elc-key-", ".tmp");
            try {
                try (FileChannel output = FileChannel.open(temp, StandardOpenOption.WRITE, NOFOLLOW)) {
                    EncryptedLookCacheRecords.writeFully(output, bytes);
                    output.force(true);
                }
                Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(temp);
            }
        } else {
            if (!existing.isRegularFile() || existing.size() != KEY_BYTES) {
                throw new IOException("Invalid cache key file");
            }
            try (FileChannel input = FileChannel.open(path, StandardOpenOption.READ, NOFOLLOW)) {
                DataInputStream data = new DataInputStream(Channels.newInputStream(input));
                bytes = new byte[KEY_BYTES];
                data.readFully(bytes);
                if (data.read() != -1) {
                    throw new IOException("Invalid cache key length");
                }
            }
        }
        SecretKeySpec spec = new SecretKeySpec(bytes, "HmacSHA256");
        Arrays.fill(bytes, (byte) 0);
        return spec;
    }

    private byte[] randomBytes(int length) {
        byte[] bytes = new byte[length];
        random.nextBytes(bytes);
        return bytes;
    }

    private Path entryPath(String name) {
        return dataDir.resolve("elc-" + name + ".bin");
    }

    private static BasicFileAttributes attributes(Path path) throws IOException {
        try {
            return Files.readAttributes(path, BasicFileAttributes.class, NOFOLLOW);
        } catch (NoSuchFileException e) {
            return null;
        }
    }

    private static void deleteRegular(Path path) throws IOException {
        BasicFileAttributes attrs = attributes(path);
        if (attrs != null && attrs.isRegularFile()) {
            Files.deleteIfExists(path);
        }
    }

    private static void closeOnError(AutoCloseable handle, Throwable cause) {
        try {
            handle.close();
        } catch (Exception e) {
            cause.addSuppressed(e);
        }
    }

    private record Identity(String name, byte[] binding, byte[] digest) {}
    private record DiskEntry(Path path, long size, FileTime lastUsed) {}

    private static final class ReadLease {
        private final long diskSize;
        private int streams;

        ReadLease(long diskSize) {
            this.diskSize = diskSize;
        }
    }

    public interface Receiver extends AutoCloseable {
        void append(byte[] bytes) throws IOException;

        /** Seals the transfer for authenticated replay. Finish and close the stream before committing. */
        InputStream openForValidation() throws IOException;

        /** Publishes the receiver after any readers of the previous copy have closed. */
        void commit() throws IOException;
        @Override void close() throws IOException;
    }

    private final class Pending implements Receiver {
        private final Identity id;
        private final Path path;
        private final long diskSize;
        private final FileChannel channel;
        private final EncryptedLookCacheRecords records;
        private final MessageDigest digest = EncryptedLookCacheRecords.sha256();
        private final byte[] buffer;
        private int count;
        private int buffered;
        private int record = 1;
        private boolean closed;
        private boolean failed;
        private boolean sealed;
        private VerifiedInput validation;

        private Pending(Identity id, Path path, long diskSize, FileChannel channel, EncryptedLookCacheRecords records) {
            this.id = id;
            this.path = path;
            this.diskSize = diskSize;
            this.channel = channel;
            this.records = records;
            buffer = new byte[Math.min(records.size, RECORD_BYTES)];
        }

        @Override
        public void append(byte[] bytes) throws IOException {
            requireActive();
            if (sealed) {
                throw new IOException("Cache receiver is sealed");
            }
            Objects.requireNonNull(bytes, "bytes");
            if (bytes.length > records.size - count) {
                failed = true;
                throw new IOException("Received look exceeds expected length");
            }
            try {
                for (int offset = 0; offset < bytes.length; ) {
                    int length = Math.min(buffer.length - buffered, bytes.length - offset);
                    System.arraycopy(bytes, offset, buffer, buffered, length);
                    offset += length;
                    buffered += length;
                    if (buffered == buffer.length) {
                        writeRecord();
                    }
                }
                count += bytes.length;
                if (count == records.size && buffered > 0) {
                    writeRecord();
                }
            } catch (IOException e) {
                failed = true;
                throw e;
            }
        }

        @Override
        public InputStream openForValidation() throws IOException {
            requireActive();
            if (validation != null) {
                throw new IOException("Cache validation stream has already been opened");
            }
            seal();
            try {
                validation = openVerified(path, id, records.size, diskSize, false);
                if (validation == null) {
                    throw new IOException("Cache staging file is missing or expired");
                }
                return validation;
            } catch (IOException e) {
                failed = true;
                throw e;
            }
        }

        @Override
        public void commit() throws IOException {
            requireActive();
            requireNoReaders(id.name());
            if (validation != null && (!validation.closed || !validation.fullyRead())) {
                throw new IOException("Cache validation stream must be read and closed before commit");
            }
            seal();
            failed = true;
            if (expired(records.createdAt, Instant.now())) {
                throw new IOException("Received look expired before commit");
            }
            // An earlier retired copy must never authorize deletion of this new verified file.
            if (ownership != null) ownership.finishRetirements(Set.of(id.name()));
            Files.move(path, entryPath(id.name()), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            release();
        }

        private void seal() throws IOException {
            if (sealed) {
                return;
            }
            failed = true;
            if (count != records.size || !MessageDigest.isEqual(digest.digest(), id.digest())) {
                throw new IOException("Received look does not match expected length and SHA-256");
            }
            channel.force(true);
            channel.close();
            Arrays.fill(buffer, (byte) 0);
            sealed = true;
            failed = false;
        }

        private void writeRecord() throws IOException {
            // Hash the same copied bytes that are encrypted, even if an upstream array is reused.
            digest.update(buffer, 0, buffered);
            records.write(channel, record++, buffer, buffered);
            buffered = 0;
        }

        private void requireActive() throws IOException {
            if (closed || failed) {
                throw new IOException("Cache receiver is no longer active");
            }
        }

        @Override
        public void close() throws IOException {
            if (!closed) {
                try {
                    try {
                        if (validation != null) {
                            validation.close();
                        }
                    } finally {
                        channel.close();
                    }
                } finally {
                    release();
                    deleteRegular(path);
                }
            }
        }

        private void release() {
            closed = true;
            pending.remove(id.name());
            pendingBytes -= diskSize;
            Arrays.fill(buffer, (byte) 0);
        }
    }

    private final class VerifiedInput extends InputStream {
        private final DataInputStream input;
        private final EncryptedLookCacheRecords records;
        private final MessageDigest digest = EncryptedLookCacheRecords.sha256();
        private final byte[] expected;
        private final Path touchPath;
        private String lease;
        private byte[] buffer = new byte[0];
        private int position;
        private int remaining;
        private int record = 1;
        private boolean closed;
        private boolean failed;
        private boolean verified;

        private VerifiedInput(DataInputStream input, EncryptedLookCacheRecords records, byte[] expected, Path touchPath) {
            this.input = input;
            this.records = records;
            this.expected = expected;
            this.touchPath = touchPath;
            remaining = records.size;
        }

        @Override
        public int read() throws IOException {
            return fill() ? Byte.toUnsignedInt(buffer[position++]) : -1;
        }

        @Override
        public int read(byte[] bytes, int offset, int length) throws IOException {
            Objects.checkFromIndexSize(offset, length, bytes.length);
            if (length == 0) {
                return 0;
            }
            if (!fill()) {
                return -1;
            }
            int copied = Math.min(length, buffer.length - position);
            System.arraycopy(buffer, position, bytes, offset, copied);
            position += copied;
            return copied;
        }

        private boolean fill() throws IOException {
            if (closed || failed) {
                throw new IOException("Cache stream is no longer readable");
            }
            if (position < buffer.length) {
                return true;
            }
            if (remaining == 0) {
                return false;
            }
            try {
                int length = Math.min(remaining, RECORD_BYTES);
                Arrays.fill(buffer, (byte) 0);
                buffer = records.read(input, record++, length);
                digest.update(buffer);
                remaining -= length;
                if (remaining == 0) {
                    verifyEnd();
                }
                position = 0;
                return true;
            } catch (IOException e) {
                failed = true;
                throw e;
            }
        }

        private void verifyEnd() throws IOException {
            if (!MessageDigest.isEqual(digest.digest(), expected) || input.read() != -1) {
                throw new EncryptedLookCacheRecords.CorruptEntry("Cache payload does not match expected SHA-256 or length");
            }
            if (touchPath != null) {
                BasicFileAttributeView attrs = Files.getFileAttributeView(touchPath, BasicFileAttributeView.class, NOFOLLOW);
                try {
                    attrs.setTimes(FileTime.from(Instant.now()), null, null);
                } catch (NoSuchFileException ignored) {
                    // A receiver or prune operation on the owning worker may have removed the entry.
                }
            }
            verified = true;
        }

        private boolean fullyRead() {
            return verified && position == buffer.length;
        }

        @Override
        public void close() throws IOException {
            if (closed) return;
            closed = true;
            Arrays.fill(buffer, (byte) 0);
            try {
                input.close();
            } finally {
                if (lease != null && --readers.get(lease).streams == 0) readers.remove(lease);
            }
        }
    }
}
