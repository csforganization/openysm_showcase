package org.openysm.showcase.publication;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.WRITE;

/** Derived ownership metadata. Only the cache worker reads or writes this index. */
final class LookCacheOwners {
    private static final int MAX_OWNERS = 8192;
    private static final int MAX_RETIRED = 8192;
    static final String NAME = "player-cache.index";
    private static final int MAGIC = 0x594C4F01;
    private static final int HASH_BYTES = 32;
    private static final int MAX_BYTES = 3 * Integer.BYTES + HASH_BYTES * (2 * MAX_OWNERS + MAX_RETIRED + 1);
    private static final HexFormat HEX = HexFormat.of();

    private final Path file;
    private Map<String, String> owners = new HashMap<>();
    private Set<String> retired = new HashSet<>();

    LookCacheOwners(Path file) throws IOException {
        this.file = file;
        if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) return;
        byte[] bytes;
        try (var stream = Files.newInputStream(file, NOFOLLOW_LINKS)) {
            bytes = stream.readNBytes(MAX_BYTES + 1);
        } catch (NoSuchFileException ignored) {
            return;
        }
        if (bytes.length < 3 * Integer.BYTES + HASH_BYTES || bytes.length > MAX_BYTES) return;
        int payload = bytes.length - HASH_BYTES;
        var checksum = EncryptedLookCacheRecords.sha256();
        checksum.update(bytes, 0, payload);
        if (!MessageDigest.isEqual(checksum.digest(), Arrays.copyOfRange(bytes, payload, bytes.length))) return;
        try (var input = new DataInputStream(new ByteArrayInputStream(bytes, 0, payload))) {
            if (input.readInt() != MAGIC) return;
            int ownerCount = input.readInt();
            int retiredCount = input.readInt();
            if (ownerCount < 0 || ownerCount > MAX_OWNERS || retiredCount < 0 || retiredCount > MAX_RETIRED) return;
            var storedOwners = new HashMap<String, String>();
            var storedRetired = new HashSet<String>();
            for (int i = 0; i < ownerCount; i++) {
                if (storedOwners.put(readId(input), readId(input)) != null) return;
            }
            for (int i = 0; i < retiredCount; i++) {
                storedRetired.add(readId(input));
            }
            if (input.read() != -1) return;
            storedRetired.removeAll(storedOwners.values());
            owners = storedOwners;
            retired = storedRetired;
        } catch (EOFException ignored) {
            // An absent or incomplete index provides no authority to retire existing cache files.
        }
    }

    private static String readId(DataInputStream input) throws IOException {
        byte[] bytes = input.readNBytes(HASH_BYTES);
        if (bytes.length != HASH_BYTES) throw new EOFException();
        return HEX.formatHex(bytes);
    }

    void replace(Map<String, String> verified) throws IOException {
        var next = new HashMap<>(owners);
        var obsolete = new HashSet<>(retired);
        for (var entry : verified.entrySet()) {
            if (next.size() >= MAX_OWNERS && !next.containsKey(entry.getKey())) continue;
            String previous = entry.getValue().isEmpty() ? next.remove(entry.getKey()) : next.put(entry.getKey(), entry.getValue());
            if (previous != null && !previous.equals(entry.getValue()) && obsolete.size() < MAX_RETIRED) {
                obsolete.add(previous);
            }
        }
        obsolete.removeAll(next.values());
        if (next.equals(owners) && obsolete.equals(retired)) return;
        tryWrite(next, obsolete);
        owners = next;
        retired = obsolete;
    }

    Set<String> entries() {
        return Set.copyOf(owners.values());
    }

    boolean owns(String owner, String entry) {
        return entry.isEmpty() ? !owners.containsKey(owner) : entry.equals(owners.get(owner));
    }

    Set<String> retirements() {
        return Set.copyOf(retired);
    }

    void finishRetirements(Set<String> removed) throws IOException {
        var remaining = new HashSet<>(retired);
        if (!remaining.removeAll(removed)) return;
        tryWrite(owners, remaining);
        retired = remaining;
    }

    void forgetMissing(Set<String> present) throws IOException {
        var next = new HashMap<>(owners);
        if (!next.values().removeIf(name -> !present.contains(name))) return;
        tryWrite(next, retired);
        owners = next;
    }

    private void tryWrite(Map<String, String> next, Set<String> obsolete) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var output = new DataOutputStream(bytes)) {
            output.writeInt(MAGIC);
            output.writeInt(next.size());
            output.writeInt(obsolete.size());
            for (var entry : next.entrySet()) {
                output.write(HEX.parseHex(entry.getKey()));
                output.write(HEX.parseHex(entry.getValue()));
            }
            for (String name : obsolete) output.write(HEX.parseHex(name));
        }
        byte[] payload = bytes.toByteArray();
        byte[] checksum = EncryptedLookCacheRecords.sha256().digest(payload);
        Path temporary = Files.createTempFile(file.getParent(), "owners-", ".part");
        try {
            try (var channel = FileChannel.open(temporary, WRITE, NOFOLLOW_LINKS)) {
                EncryptedLookCacheRecords.writeFully(channel, payload);
                EncryptedLookCacheRecords.writeFully(channel, checksum);
                channel.force(true);
            }
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
