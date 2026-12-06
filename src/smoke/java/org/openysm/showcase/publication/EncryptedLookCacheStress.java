package org.openysm.showcase.publication;

import java.io.IOException;
import java.io.InputStream;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.Random;

import static org.openysm.showcase.publication.EncryptedLookCacheRecords.RECORD_BYTES;
import static org.openysm.showcase.publication.EncryptedLookCacheRecords.diskSize;

/** Deterministic data and interleaving for the single-worker cache, with scratch-only I/O. */
public final class EncryptedLookCacheStress {
    private static final int FORMAT = 4;
    private static final int LANES = 3;
    private static final int CHUNK_BYTES = 24 * 1024;
    private static final int CYCLES = 72;
    private static final int[] SIZES = {0, 1, RECORD_BYTES - 1, RECORD_BYTES, RECORD_BYTES + 1,
            8 * CHUNK_BYTES, 8 * CHUNK_BYTES + 1, 6 * RECORD_BYTES + 25};
    private static final Duration TTL = Duration.ofDays(14);

    public static void main(String[] args) throws Exception {
        Path scratch = Files.createTempDirectory("openysm-encrypted-cache-stress-").toRealPath();
        try {
            if (args.length == 1 && args[0].equals("--admission")) {
                admission(scratch);
            } else if (args.length == 0) {
                exercise(scratch.resolve("cycles"));
                maximum(scratch.resolve("maximum"));
                admission(scratch.resolve("admission"));
            } else {
                throw new IllegalArgumentException("Usage: EncryptedLookCacheStress [--admission]");
            }
        } finally {
            try (var paths = Files.walk(scratch)) {
                for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                    require(path.startsWith(scratch), "Cleanup escaped scratch directory");
                    Files.delete(path);
                }
            }
        }
    }

    private static void exercise(Path work) throws Exception {
        long capacity = 2L * 1024 * 1024;
        int entries = 4;
        EncryptedLookCache cache = open(work, capacity, entries);
        long appended = 0;
        long validated = 0;
        int cancelled = 0;
        int restarts = 0;
        int recoveries = 0;
        for (int cycle = 0; cycle < CYCLES; cycle++) {
            Look[] looks = new Look[LANES];
            for (int lane = 0; lane < LANES; lane++) {
                looks[lane] = look("server/" + lane, SIZES[(cycle + lane * 3) % SIZES.length], cycle * LANES + lane);
            }
            boolean cancel = cycle % 4 == 0;
            appended += fill(cache, work, capacity, entries, looks, cancel);
            for (int lane = 0; lane < LANES; lane++) {
                Look look = looks[lane];
                if (cancel && lane == 0) {
                    miss(cache, look.scope(), FORMAT, look);
                    cancelled++;
                } else {
                    assertHit(cache, look);
                    validated += look.bytes().length;
                }
            }
            Look last = looks[LANES - 1];
            miss(cache, "different-server", FORMAT, last);
            miss(cache, last.scope(), FORMAT + 1, last);
            if (cycle % 6 == 5) {
                cache = open(work, capacity, entries);
                assertHit(cache, last);
                restarts++;
            }
            if (cycle % 9 == 8) {
                recover(work.resolve("recovery-" + cycle), cycle);
                recoveries++;
            }
        }
        System.out.printf("cache cycles=%d lanes=%d receives=%d committed=%d cancelled=%d reopened=%d "
                        + "corruption_recoveries=%d appended_bytes=%d committed_bytes=%d capacity_bytes=%d entries=%d%n",
                CYCLES, LANES, CYCLES * LANES, CYCLES * LANES - cancelled, cancelled, restarts,
                recoveries, appended, validated, capacity, entries);
    }

    private static void maximum(Path work) throws Exception {
        Look[] looks = {look("server/max", 32 * 1024 * 1024, 109),
                look("server/max", 5_309_881, 110), look("server/other", (1 << 20) + 7, 111)};
        long capacity = Arrays.stream(looks).mapToLong(look -> diskSize(look.bytes().length)).sum();
        EncryptedLookCache cache = open(work, capacity, LANES);
        long appended = fill(cache, work, capacity, LANES, looks, false);
        EncryptedLookCache restarted = open(work, capacity, LANES);
        for (Look look : looks) assertHit(restarted, look);
        long diskBytes = checkDisk(work, capacity, LANES, 0);
        require(diskBytes == capacity, "Encrypted records did not consume the expected disk bytes");
        System.out.printf("cache large lanes=%d sizes=%s appended_bytes=%d exact_disk_bytes=%d%n", LANES,
                Arrays.toString(Arrays.stream(looks).mapToInt(look -> look.bytes().length).toArray()), appended, diskBytes);
    }

    private static long fill(EncryptedLookCache cache, Path work, long capacity, int entries,
                             Look[] looks, boolean cancelFirst) throws Exception {
        try (var first = begin(cache, looks[0]); var second = begin(cache, looks[1]); var third = begin(cache, looks[2])) {
            var receivers = new EncryptedLookCache.Receiver[]{first, second, third};
            checkDisk(work, capacity, entries, LANES);
            int[] offsets = new int[LANES];
            long appended = 0;
            boolean progressed;
            do {
                progressed = false;
                for (int lane = 0; lane < LANES; lane++) {
                    byte[] bytes = looks[lane].bytes();
                    int end = cancelFirst && lane == 0 ? bytes.length / 2 : bytes.length;
                    int offset = offsets[lane];
                    int next = Math.min(offset + CHUNK_BYTES, end);
                    if (offset == next) continue;
                    receivers[lane].append(Arrays.copyOfRange(bytes, offset, next));
                    offsets[lane] = next;
                    appended += next - offset;
                    progressed = true;
                }
            } while (progressed);
            cache.prune();
            checkDisk(work, capacity, entries, LANES);
            for (int lane = 0; lane < LANES; lane++) {
                if (cancelFirst && lane == 0) continue;
                try (InputStream input = receivers[lane].openForValidation()) {
                    assertBytes(input, looks[lane]);
                }
                receivers[lane].commit();
            }
            return appended;
        } finally {
            checkDisk(work, capacity, entries, 0);
        }
    }

    private static long checkDisk(Path work, long capacity, int entries, int expectedPartials) throws IOException {
        Path data = work.resolve("data");
        long bytes = 0;
        int count = 0;
        int partials = 0;
        try (var files = Files.newDirectoryStream(data)) {
            for (Path file : files) {
                bytes += Files.size(file);
                count++;
                if (file.toString().endsWith(".part")) partials++;
            }
        }
        require(bytes <= capacity && count <= entries, "On-disk capacity exceeded");
        require(partials == expectedPartials, "Partial files did not match live receivers");
        return bytes;
    }

    private static void recover(Path work, int seed) throws Exception {
        Look look = look("recover", RECORD_BYTES + 3, seed);
        long capacity = diskSize(look.bytes().length);
        EncryptedLookCache cache = open(work, capacity, 1);
        put(cache, look);
        Path committed;
        try (var files = Files.list(work.resolve("data"))) {
            committed = files.findFirst().orElseThrow();
        }
        byte[] ciphertext = Files.readAllBytes(committed);
        ciphertext[ciphertext.length - 1] ^= 1;
        Files.write(committed, ciphertext);
        try (InputStream input = cache.open(look.scope(), FORMAT, look.hash(), look.bytes().length)) {
            try {
                input.transferTo(java.io.OutputStream.nullOutputStream());
                throw new AssertionError("Modified record authenticated");
            } catch (EncryptedLookCacheRecords.CorruptEntry expected) {
                // The production client closes the reader before invalidating and retrying.
            }
        }
        cache.invalidate(look.scope(), FORMAT, look.hash());
        miss(cache, look.scope(), FORMAT, look);
        put(cache, look);
        assertHit(open(work, capacity, 1), look);
    }

    private static void admission(Path work) throws Exception {
        int entries = 192;
        int warmup = 64;
        int trials = 192;
        EncryptedLookCache cache = open(work, 2 * 1024 * 1024, 256);
        for (int i = 0; i < entries; i++) put(cache, look("admission", 32, i));
        Look incoming = look("admission", 65537, entries);
        for (int i = 0; i < warmup; i++) reserveAndRelease(cache, incoming);
        var thread = ManagementFactory.getThreadMXBean();
        long cpuStart = thread.getCurrentThreadCpuTime();
        long wallStart = System.nanoTime();
        for (int i = 0; i < trials; i++) reserveAndRelease(cache, incoming);
        long wall = System.nanoTime() - wallStart;
        long cpu = thread.getCurrentThreadCpuTime() - cpuStart;
        checkDisk(work, 2 * 1024 * 1024, entries, 0);
        System.out.printf("cache admission entries=%d warmup=%d trials=%d wall_ms=%.1f cpu_ms=%.1f%n",
                entries, warmup, trials, wall / 1_000_000d, cpu / 1_000_000d);
    }

    private static void reserveAndRelease(EncryptedLookCache cache, Look look) throws IOException {
        begin(cache, look).close();
    }

    private static Look look(String scope, int size, int seed) {
        byte[] bytes = new byte[size];
        new Random(seed).nextBytes(bytes);
        return new Look(scope, HexFormat.of().formatHex(EncryptedLookCacheRecords.sha256().digest(bytes)), bytes);
    }

    private static EncryptedLookCache open(Path work, long capacity, int entries) throws IOException {
        return new EncryptedLookCache(work.resolve("data"), work.resolve("private/cache.key"), capacity, entries, TTL);
    }

    private static EncryptedLookCache.Receiver begin(EncryptedLookCache cache, Look look) throws IOException {
        return cache.begin(look.scope(), FORMAT, look.hash(), look.bytes().length);
    }

    private static void put(EncryptedLookCache cache, Look look) throws IOException {
        try (var receiver = begin(cache, look)) {
            receiver.append(look.bytes());
            receiver.commit();
        }
    }

    private static void assertHit(EncryptedLookCache cache, Look look) throws IOException {
        try (InputStream input = cache.open(look.scope(), FORMAT, look.hash(), look.bytes().length)) {
            assertBytes(input, look);
        }
    }

    private static void assertBytes(InputStream input, Look look) throws IOException {
        require(input != null, "Expected authenticated cache data");
        byte[] buffer = new byte[CHUNK_BYTES];
        for (int offset = 0; offset < look.bytes().length; ) {
            int length = Math.min(buffer.length, look.bytes().length - offset);
            require(input.readNBytes(buffer, 0, length) == length, "Truncated cache data");
            require(Arrays.equals(buffer, 0, length, look.bytes(), offset, offset + length), "Wrong cache bytes");
            offset += length;
        }
        require(input.read() == -1, "Extra cache data");
    }

    private static void miss(EncryptedLookCache cache, String scope, int version, Look look) throws IOException {
        try (InputStream input = cache.open(scope, version, look.hash(), look.bytes().length)) {
            require(input == null, "Unexpected cache hit");
        }
    }

    private static void require(boolean value, String message) {
        if (!value) throw new AssertionError(message);
    }

    private record Look(String scope, String hash, byte[] bytes) {}
}
