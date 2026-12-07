package org.openysm.showcase.publication;

import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

public final class EncryptedLookCacheSmoke {
    private static final String SCOPE = "server/a.example:25565";
    private static final int FORMAT = 2;
    private static final Duration TTL = Duration.ofHours(1);
    private static final long CAP = 1_000_000;
    private static final byte[] MARKER = "CACHE_SMOKE_PLAINTEXT_SIGNATURE_7fd89b".getBytes(StandardCharsets.UTF_8);

    public static void main(String[] args) throws Exception {
        if (args.length == 1) {
            Path work = Path.of(args[0]);
            EncryptedLookCache restarted = new EncryptedLookCache(work.resolve("data"),
                    work.resolve("private/cache.key"), CAP, 6, TTL);
            hit(restarted, SCOPE, FORMAT, roundTripContent());
            return;
        }
        Path work = Files.createTempDirectory("openysm-encrypted-cache-smoke-").toRealPath();
        try {
            roundTrip(work.resolve("roundtrip"));
            precommitValidation(work.resolve("precommit"));
            corrupt(work.resolve("corruption"));
            capacity(work.resolve("capacity"));
            overlappingLeases(work.resolve("leases"));
            playerOwnership(work.resolve("player-ownership"));
            System.out.println("EncryptedLookCacheSmoke passed");
        } finally {
            List<Path> paths;
            try (var walk = Files.walk(work)) {
                paths = walk.sorted(Comparator.reverseOrder()).toList();
            }
            for (Path path : paths) {
                require(path.startsWith(work), "Cleanup escaped smoke directory");
                Files.delete(path);
            }
        }
    }

    private static void playerOwnership(Path work) throws Exception {
        Path data = work.resolve("data");
        Path key = work.resolve("private/cache.key");
        String anotherScope = "server/b.example:25565";
        UUID first = new UUID(0, 1), second = new UUID(0, 2);
        byte[] original = {1, 2, 3}, replacement = {4, 5, 6}, legacy = {7, 8, 9};
        String a = hash(original), b = hash(replacement);
        var cache = new EncryptedLookCache(data, key, CAP, 10, TTL);
        put(cache, SCOPE, FORMAT, original);
        put(cache, SCOPE, FORMAT, replacement);
        put(cache, SCOPE, FORMAT, legacy);
        put(cache, anotherScope, FORMAT, original);
        cache.rememberPlayers(SCOPE, FORMAT, Map.of(first, a, second, a));
        cache.rememberPlayers(anotherScope, FORMAT, Map.of(first, a));
        cache.rememberPlayers(SCOPE, FORMAT, Map.of(first, b));
        hit(cache, SCOPE, FORMAT, original);
        cache = new EncryptedLookCache(data, key, CAP, 10, TTL);
        cache.rememberPlayers(SCOPE, FORMAT, Map.of(second, "0".repeat(64)));
        try (var inUse = cache.open(SCOPE, FORMAT, a, original.length)) {
            require(inUse != null, "An absent replacement retired the previous cache entry");
            cache.rememberPlayers(SCOPE, FORMAT, Map.of(second, b));
            hit(cache, SCOPE, FORMAT, original);
        }
        cache = new EncryptedLookCache(data, key, CAP, 10, TTL);
        require(cache.open(SCOPE, FORMAT, a, original.length) == null, "Unshared retired entry survived restart");
        hit(cache, anotherScope, FORMAT, original);
        hit(cache, SCOPE, FORMAT, replacement);
        hit(cache, SCOPE, FORMAT, legacy);
        // A dev.10 body can be learned from its first verified use.
        cache.rememberPlayers(SCOPE, FORMAT, Map.of(first, hash(legacy)));
        cache.rememberPlayers(SCOPE, FORMAT, Map.of(second, hash(legacy)));
        require(cache.open(SCOPE, FORMAT, b, replacement.length) == null, "No longer referenced body was retained");
        hit(cache, SCOPE, FORMAT, legacy);
        put(cache, SCOPE, FORMAT, original);
        cache = new EncryptedLookCache(data, key, CAP, 10, TTL);
        hit(cache, SCOPE, FORMAT, original);
        Path index = data.resolve("player-cache.index");
        byte[] damaged = Files.readAllBytes(index);
        damaged[damaged.length / 2] ^= 1;
        Files.write(index, damaged);
        cache = new EncryptedLookCache(data, key, CAP, 10, TTL);
        cache.rememberPlayers(SCOPE, FORMAT, Map.of(first, a));
        hit(cache, SCOPE, FORMAT, legacy);
    }

    private static byte[] roundTripContent() {
        byte[] content = new byte[3 * 65536 + 23];
        new Random(43).nextBytes(content);
        System.arraycopy(MARKER, 0, content, 0, MARKER.length);
        System.arraycopy(MARKER, 0, content, 130_000, MARKER.length);
        return content;
    }

    private static void roundTrip(Path work) throws Exception {
        Path data = work.resolve("data");
        Path key = work.resolve("private/cache.key");
        EncryptedLookCache cache = new EncryptedLookCache(data, key, CAP, 6, TTL);
        byte[] content = roundTripContent();
        String hash = hash(content);
        try (var receiver = cache.begin(SCOPE, FORMAT, hash, content.length)) {
            receiver.append(Arrays.copyOfRange(content, 0, 200));
            receiver.append(Arrays.copyOfRange(content, 200, 140_000));
            cache.prune();
            Path partial = onlyFile(data, ".part");
            require(Files.size(partial) >= 2 * 65536, "Completed records were not streamed to disk");
            require(!contains(Files.readAllBytes(partial), MARKER), "Plaintext in partial");
            require(cache.open(SCOPE, FORMAT, hash, content.length) == null, "Partial visible as hit");
            receiver.append(Arrays.copyOfRange(content, 140_000, content.length));
            receiver.commit();
        }
        require(usedFiles(data, ".part").isEmpty(), "Commit left a partial");
        Path committed = onlyFile(data, ".bin");
        byte[] ciphertext = Files.readAllBytes(committed);
        require(!contains(ciphertext, MARKER), "Plaintext in committed file");
        require(Files.isRegularFile(key), "No separately persisted key");
        Path javaBin = Path.of(System.getProperty("java.home"), "bin", "java");
        if (!Files.isRegularFile(javaBin)) {
            javaBin = javaBin.resolveSibling("java.exe");
        }
        Process coldJvm = new ProcessBuilder(javaBin.toString(), "-cp", System.getProperty("java.class.path"),
                EncryptedLookCacheSmoke.class.getName(), work.toString()).inheritIO().start();
        require(coldJvm.waitFor() == 0, "Cache hit failed in a fresh JVM");
        EncryptedLookCache restarted = new EncryptedLookCache(data, key, CAP, 6, TTL);
        hit(restarted, SCOPE, FORMAT, content);
        require(restarted.open("server/b.example:25565", FORMAT, hash, content.length) == null, "Cross-server hit");
        require(restarted.open(SCOPE, FORMAT + 1, hash, content.length) == null, "Cross-format hit");
        require(restarted.open(SCOPE, FORMAT, "0".repeat(64), content.length) == null, "Cross-content hit");
        expectIOException(() -> restarted.open(SCOPE, FORMAT, hash, content.length + 1));
        expectIOException(() -> new EncryptedLookCache(data, data.resolve("inside.key"), CAP, 6, TTL));

        put(restarted, SCOPE, FORMAT, content);
        require(!Arrays.equals(ciphertext, Files.readAllBytes(committed)), "Encryption was reused on replacement");
        put(restarted, SCOPE, FORMAT, new byte[0]);
        hit(restarted, SCOPE, FORMAT, new byte[0]);
        byte[] other = {1, 2, 3};
        try (var receiver = restarted.begin(SCOPE, FORMAT, hash(other), other.length)) {
            receiver.append(new byte[] {1, 2});
            expectIOException(receiver::commit);
        }
        try (var receiver = restarted.begin(SCOPE, FORMAT, hash(other), other.length)) {
            receiver.append(new byte[] {1, 2, 4});
            expectIOException(receiver::commit);
        }
        try (var receiver = restarted.begin(SCOPE, FORMAT, hash(other), other.length)) {
            expectIOException(() -> receiver.append(new byte[4]));
            expectIOException(receiver::commit);
        }
        try (var receiver = restarted.begin(SCOPE, FORMAT, hash(other), other.length)) {
            receiver.append(other);
        }
        require(restarted.open(SCOPE, FORMAT, hash(other), other.length) == null, "Failed/abandoned receiver published");
        require(usedFiles(data, ".part").isEmpty(), "Close left a partial");
    }

    private static void precommitValidation(Path work) throws Exception {
        Path data = work.resolve("data");
        EncryptedLookCache cache = new EncryptedLookCache(data, work.resolve("private/cache.key"), CAP, 1, TTL);
        byte[] content = roundTripContent();
        String hash = hash(content);
        try (var receiver = cache.begin(SCOPE, FORMAT, hash, content.length)) {
            receiver.append(content);
            try (InputStream input = receiver.openForValidation()) {
                expectIOException(() -> receiver.append(new byte[0]));
                expectIOException(() -> cache.begin(SCOPE, FORMAT, hash(new byte[0]), 0));
                expectIOException(receiver::commit);
                cache.prune();
                require(cache.open(SCOPE, FORMAT, hash, content.length) == null, "Validation published staging");
                require(Arrays.equals(input.readAllBytes(), content), "Staging replay did not match");
                expectIOException(receiver::commit);
            }
            receiver.commit();
        }
        hit(cache, SCOPE, FORMAT, content);
        cache.invalidate(SCOPE, FORMAT, hash);
        try (var receiver = cache.begin(SCOPE, FORMAT, hash, content.length)) {
            receiver.append(content);
            Path partial = onlyFile(data, ".part");
            byte[] tampered = Files.readAllBytes(partial);
            tampered[tampered.length - 1] ^= 1;
            Files.write(partial, tampered);
            try (InputStream input = receiver.openForValidation()) {
                expectIOException(input::readAllBytes);
            }
            expectIOException(receiver::commit);
        }
        try (var receiver = cache.begin(SCOPE, FORMAT, hash, content.length)) {
            receiver.append(content);
            try (InputStream input = receiver.openForValidation()) {
                require(input.read() == Byte.toUnsignedInt(content[0]), "Staging read failed");
            }
            expectIOException(receiver::commit);
        }
        try (var receiver = cache.begin(SCOPE, FORMAT, hash, content.length)) {
            expectIOException(receiver::openForValidation);
            expectIOException(receiver::commit);
        }
        try (var receiver = cache.begin(SCOPE, FORMAT, hash, content.length)) {
            byte[] wrong = content.clone();
            wrong[0] ^= 1;
            receiver.append(wrong);
            expectIOException(receiver::openForValidation);
            expectIOException(receiver::commit);
        }
        require(usedFiles(data, ".part").isEmpty() && usedFiles(data, ".bin").isEmpty(), "Validation failure left data");
    }

    private static void corrupt(Path work) throws Exception {
        Path data = work.resolve("data");
        Path key = work.resolve("private/cache.key");
        EncryptedLookCache cache = new EncryptedLookCache(data, key, CAP, 6, TTL);
        byte[] content = new byte[2 * 65536];
        new Random(91).nextBytes(content);
        String hash = hash(content);
        put(cache, SCOPE, FORMAT, content);
        Path file = onlyFile(data, ".bin");
        byte[] intact = Files.readAllBytes(file);
        byte[] tampered = intact.clone();
        tampered[tampered.length - 4] ^= 1;
        Files.write(file, tampered);
        try (InputStream input = cache.open(SCOPE, FORMAT, hash, content.length)) {
            require(input.readNBytes(65536).length == 65536, "First authentic record could not be read");
            expectIOException(input::read);
            expectIOException(input::read);
        }
        cache.invalidate(SCOPE, FORMAT, hash);
        require(cache.open(SCOPE, FORMAT, hash, content.length) == null, "Invalidated corruption still present");
        Files.write(file, intact);
        try (var channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
            channel.truncate(intact.length - 1L);
        }
        expectIOException(() -> cache.open(SCOPE, FORMAT, hash, content.length));
        Files.write(file, Arrays.copyOf(intact, intact.length + 1));
        expectIOException(() -> cache.open(SCOPE, FORMAT, hash, content.length));
        tampered = intact.clone();
        tampered[8] ^= 1;
        Files.write(file, tampered);
        expectIOException(() -> cache.open(SCOPE, FORMAT, hash, content.length));
        // Change the lookup name by creating a separate valid entry, then transplant the ciphertext.
        put(cache, SCOPE + "-other", FORMAT, content);
        Path other = usedFiles(data, ".bin").stream().filter(path -> !file.equals(path)).findFirst().orElseThrow();
        Files.write(other, intact);
        expectIOException(() -> cache.open(SCOPE + "-other", FORMAT, hash, content.length));
        Files.write(file, intact);
        Files.write(key, new byte[32]);
        EncryptedLookCache differentKey = new EncryptedLookCache(data, key, CAP, 6, TTL);
        require(differentKey.open(SCOPE, FORMAT, hash, content.length) == null, "Different key accepted ciphertext");
        require(usedFiles(data, ".bin").isEmpty(), "Prune kept entries with invalid header authentication");
    }

    private static void capacity(Path work) throws Exception {
        Path data = work.resolve("data");
        Path key = work.resolve("private/cache.key");
        byte[] one = new byte[2940];
        byte[] two = {2};
        byte[] three = {3};
        EncryptedLookCache cache = new EncryptedLookCache(data, key, 3101, 2, TTL);
        Path unrelated = Files.writeString(data.resolve("user-data.keep"), "unrelated");
        Path unrelatedDir = Files.createDirectory(data.resolve("elc-" + "f".repeat(64) + ".bin"));
        Path stalePartial = Files.writeString(data.resolve("elc-" + "0".repeat(64) + "-" + "0".repeat(32) + ".part"), "stale");
        cache.prune();
        require(!Files.exists(stalePartial) && Files.exists(unrelated) && Files.isDirectory(unrelatedDir), "Prune escaped owned cache files");
        expectIOException(() -> cache.begin(SCOPE, FORMAT, hash(one), -1));
        expectIOException(() -> cache.begin(SCOPE, FORMAT, hash(one), Integer.MAX_VALUE));
        expectIOException(() -> cache.open(SCOPE, FORMAT, hash(one), 3100));
        expectIOException(() -> cache.begin(SCOPE, FORMAT, "../../bad", 1));
        try (var first = cache.begin(SCOPE, FORMAT, hash(one), one.length)) {
            first.append(one);
            expectIOException(() -> cache.begin(SCOPE, FORMAT, hash(one), one.length));
            expectIOException(() -> cache.begin(SCOPE, FORMAT, hash(three), 3000));
            try (var second = cache.begin(SCOPE, FORMAT, hash(two), 1)) {
                second.append(two);
                expectIOException(() -> cache.begin(SCOPE, FORMAT, hash(three), 1));
                cache.prune();
                require(usedFiles(data, ".part").size() == 2, "Prune removed active partials");
            }
            first.commit();
        }
        put(cache, SCOPE, FORMAT, two);
        Path tiny = usedFiles(data, ".bin").stream().filter(path -> {
            try {
                return Files.size(path) < 100;
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }).findFirst().orElseThrow();
        Files.setLastModifiedTime(tiny, FileTime.from(Instant.now().minusSeconds(10)));
        hit(cache, SCOPE, FORMAT, one);
        put(cache, SCOPE, FORMAT, three);
        require(cache.open(SCOPE, FORMAT, hash(two), 1) == null, "LRU entry was not evicted");
        hit(cache, SCOPE, FORMAT, one);
        hit(cache, SCOPE, FORMAT, three);
        EncryptedLookCache smaller = new EncryptedLookCache(data, key, 150, 4, TTL);
        expectIOException(() -> smaller.open(SCOPE, FORMAT, hash(one), one.length));
        require(usedFiles(data, ".bin").size() == 1, "Byte cap did not prune oversize data");
        hit(smaller, SCOPE, FORMAT, three);
        byte[] largeCombined = new byte[60];
        put(smaller, SCOPE, FORMAT, largeCombined);
        require(smaller.open(SCOPE, FORMAT, hash(three), 1) == null, "Byte cap did not evict under entry cap");
        hit(smaller, SCOPE, FORMAT, largeCombined);

        Thread.sleep(5);
        EncryptedLookCache expired = new EncryptedLookCache(data, key, CAP, 4, Duration.ofMillis(1));
        require(expired.open(SCOPE, FORMAT, hash(largeCombined), largeCombined.length) == null, "TTL did not expire entries");
        require(usedFiles(data, ".bin").isEmpty() && Files.exists(unrelated), "TTL cleanup escaped cache entries");
    }

    private static void overlappingLeases(Path work) throws Exception {
        Path data = work.resolve("data");
        EncryptedLookCache cache = new EncryptedLookCache(data, work.resolve("private/cache.key"), CAP, 3, TTL);
        byte[] published = {1};
        byte[] discardable = {2};
        byte[] next = {3};
        String publishedHash = hash(published);
        put(cache, SCOPE, FORMAT, published);
        Path oldFile = onlyFile(data, ".bin");
        put(cache, SCOPE, FORMAT, discardable);
        Files.setLastModifiedTime(oldFile, FileTime.from(Instant.EPOCH));

        try (var replacement = cache.begin(SCOPE, FORMAT, publishedHash, published.length);
             var independent = cache.begin(SCOPE, FORMAT, hash(next), next.length)) {
            require(cache.open(SCOPE, FORMAT, hash(discardable), discardable.length) == null,
                    "Evicted the old copy while its replacement was incomplete");
            hit(cache, SCOPE, FORMAT, published);
            try (InputStream first = cache.open(SCOPE, FORMAT, publishedHash, published.length);
                 InputStream second = cache.open(SCOPE, FORMAT, publishedHash, published.length)) {
                expectIOException(() -> cache.invalidate(SCOPE, FORMAT, publishedHash));
                replacement.append(published);
                expectIOException(replacement::commit);
                cache.prune();
                require(Arrays.equals(first.readAllBytes(), published), "First reader lost reserved content");
                first.close();
                expectIOException(replacement::commit);
                require(Arrays.equals(second.readAllBytes(), published), "Second reader lost reserved content");
            }
            replacement.commit();
            independent.append(next);
            independent.commit();
        }
        hit(cache, SCOPE, FORMAT, published);
        hit(cache, SCOPE, FORMAT, next);

        EncryptedLookCache oneSlot = new EncryptedLookCache(work.resolve("one-slot"), work.resolve("private/cache.key"),
                CAP, 1, TTL);
        put(oneSlot, SCOPE, FORMAT, published);
        try (InputStream leased = oneSlot.open(SCOPE, FORMAT, publishedHash, published.length)) {
            expectIOException(() -> oneSlot.begin(SCOPE, FORMAT, hash(next), next.length));
            require(Arrays.equals(leased.readAllBytes(), published), "Admission evicted a leased reader");
        }
        put(oneSlot, SCOPE, FORMAT, next);
        require(oneSlot.open(SCOPE, FORMAT, publishedHash, published.length) == null, "Closed reader kept its lease");
        hit(oneSlot, SCOPE, FORMAT, next);
    }

    private static void put(EncryptedLookCache cache, String scope, int version, byte[] content) throws Exception {
        try (var receiver = cache.begin(scope, version, hash(content), content.length)) {
            receiver.append(content);
            receiver.commit();
        }
    }

    private static void hit(EncryptedLookCache cache, String scope, int version, byte[] content) throws Exception {
        try (InputStream input = cache.open(scope, version, hash(content), content.length)) {
            require(input != null && Arrays.equals(input.readAllBytes(), content), "Verified cache hit failed");
        }
    }

    private static String hash(byte[] content) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
    }

    private static Path onlyFile(Path path, String suffix) throws IOException {
        List<Path> files = usedFiles(path, suffix);
        require(files.size() == 1, "Expected one " + suffix + " file, got " + files);
        return files.getFirst();
    }

    private static List<Path> usedFiles(Path path, String suffix) throws IOException {
        try (var files = Files.list(path)) {
            return files.filter(Files::isRegularFile).filter(p -> p.toString().endsWith(suffix)).toList();
        }
    }

    private static boolean contains(byte[] bytes, byte[] needle) {
        for (int i = 0; i <= bytes.length - needle.length; i++) {
            if (Arrays.equals(bytes, i, i + needle.length, needle, 0, needle.length)) {
                return true;
            }
        }
        return false;
    }

    private static void expectIOException(Operation operation) throws Exception {
        try {
            operation.run();
        } catch (IOException expected) {
            return;
        }
        throw new AssertionError("Expected IOException");
    }

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    @FunctionalInterface
    private interface Operation {
        void run() throws Exception;
    }
}
