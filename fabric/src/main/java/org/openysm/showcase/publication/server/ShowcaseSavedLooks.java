package org.openysm.showcase.publication.server;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.publication.LookPackage;
import org.openysm.showcase.publication.LookProtocol;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Server-thread index of confirmed player and maid appearances in this world. */
final class ShowcaseSavedLooks {
    private static final int MAX_RECORDS = 1024;
    private static final int MAX_RECORD_BYTES = 4096;
    private static final Pattern KEY = Pattern.compile("[a-f0-9]{64}");
    private static final Gson GSON = new Gson();
    final Path directory;
    private final Map<UUID, Snapshot> entries = new HashMap<>();
    private final Map<UUID, Snapshot> maids = new HashMap<>();
    // Keep old client revisions from matching a newly opened server session.
    private long revision = ThreadLocalRandom.current().nextLong(1L << 52);
    private boolean complete = true;

    record Snapshot(long revision, Entry entry) {}

    record Entry(String model, String texture, UUID blob, LookPackage.Descriptor body, String name,
                 LookProtocol.Mode maidMode) {
        Entry(String model, String texture, UUID blob, LookPackage.Descriptor body, String name) {
            this(model, texture, blob, body, name, null);
        }

        Entry(String model, String texture, UUID blob, LookPackage.Descriptor body) {
            this(model, texture, blob, body, null);
        }

        Entry withMaidMode(LookProtocol.Mode mode) {
            return new Entry(model, texture, blob, body, name, mode);
        }

        LookProtocol.Mode effectiveMaidMode() {
            // Legacy maid records always described a public model.
            return maidMode == null ? LookProtocol.Mode.PUBLIC : maidMode;
        }

        boolean valid(boolean maid) {
            if (model == null || texture == null || !maid && maidMode != null) return false;
            if (model.isEmpty()) return maid && maidMode != null && texture.isEmpty() && blob == null && body == null;
            return ShowcaseServer.safeText(model, false)
                    && ShowcaseServer.safeText(texture, body != null)
                    && (body == null ? blob == null : blob != null && body.sha256() != null && KEY.matcher(body.sha256()).matches()
                    && body.packedBytes() > 8 && body.packedBytes() <= LookProtocol.MAX_PACKED
                    && body.unpackedBytes() > 0 && body.unpackedBytes() <= LookProtocol.MAX_UNPACKED);
        }
    }

    ShowcaseSavedLooks(Path root) throws IOException {
        directory = root.resolve("saved-looks");
        if (Files.notExists(directory, NOFOLLOW_LINKS)) Files.createDirectory(directory);
        if (!Files.isDirectory(directory, NOFOLLOW_LINKS)) throw new IOException("Invalid saved appearance directory");
        try (var paths = Files.newDirectoryStream(directory, "*.json")) {
            for (Path file : paths) {
                if (entries.size() + maids.size() >= MAX_RECORDS) {
                    complete = false;
                    break;
                }
                UUID target;
                String name = file.getFileName().toString();
                boolean maid = name.startsWith("maid-");
                try {
                    target = UUID.fromString(name.substring(maid ? 5 : 0, name.length() - 5));
                    if (!file.equals(recordPath(target, maid))) continue;
                } catch (IllegalArgumentException ignored) {
                    continue;
                }
                Entry entry = read(file, maid);
                if (entry != null) (maid ? maids : entries).put(target, new Snapshot(nextRevision(), entry));
                else complete = false;
            }
        }
    }

    Path packagePath(UUID blob) { return directory.resolve(blob + ".look"); }
    boolean references(UUID blob) {
        return entries.values().stream().anyMatch(saved -> blob.equals(saved.entry().blob()))
                || maids.values().stream().anyMatch(saved -> blob.equals(saved.entry().blob()));
    }
    private Path recordPath(UUID target, boolean maid) { return directory.resolve((maid ? "maid-" : "") + target + ".json"); }
    long nextRevision() { return ++revision; }
    Snapshot snapshot(UUID player) { return entries.get(player); }
    Map<UUID, Snapshot> snapshots() { return Map.copyOf(entries); }
    Snapshot maidSnapshot(UUID maid) { return maids.get(maid); }
    Map<UUID, Snapshot> maidSnapshots() { return Map.copyOf(maids); }

    /** A saved descriptor is only a lookup hint; the body must still be verified before reuse. */
    Entry findBody(LookPackage.Descriptor wanted) {
        for (Snapshot saved : entries.values()) {
            if (wanted.equals(saved.entry().body())) return saved.entry();
        }
        for (Snapshot saved : maids.values()) {
            if (wanted.equals(saved.entry().body())) return saved.entry();
        }
        return null;
    }
    Entry get(UUID player) {
        Snapshot saved = snapshot(player);
        return saved == null ? null : saved.entry();
    }
    boolean complete() { return complete; }

    private static Entry read(Path path, boolean maid) {
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) return null;
        try (var input = Files.newInputStream(path, NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(MAX_RECORD_BYTES + 1);
            if (bytes.length > MAX_RECORD_BYTES) return null;
            JsonObject record = GSON.fromJson(new String(bytes, StandardCharsets.UTF_8), JsonObject.class);
            if (record == null) return null;
            Entry entry = GSON.fromJson(record, Entry.class);
            var mode = record.get("maidMode");
            if (mode != null && !mode.isJsonNull() && entry.maidMode() == null) return null;
            return entry.valid(maid) ? entry : null;
        } catch (IOException | JsonParseException failure) {
            OpenYsmShowcase.LOGGER.warn("[Showcase] Could not read a saved appearance", failure);
            return null;
        }
    }

    boolean put(UUID player, Entry entry) { return put(player, entry, false); }
    boolean putMaid(UUID maid, Entry entry) { return put(maid, entry, true); }

    boolean putPlayerTexture(UUID player, Snapshot expected, String texture) {
        return putTexture(player, expected, texture, false);
    }

    boolean putMaidTexture(UUID maid, Snapshot expected, String texture) {
        return putTexture(maid, expected, texture, true);
    }

    private boolean putTexture(UUID subject, Snapshot expected, String texture, boolean maid) {
        var index = maid ? maids : entries;
        if (expected == null || index.get(subject) != expected) return false;
        Entry old = expected.entry();
        if (old.model().isEmpty() || maid && old.effectiveMaidMode() != LookProtocol.Mode.PUBLIC) return false;
        if (old.texture().equals(texture)) return true;
        Entry updated = new Entry(old.model(), texture, old.blob(), old.body(), old.name(), old.maidMode());
        if (!updated.valid(maid) || !writeRecord(subject, updated, maid)) return false;
        index.put(subject, new Snapshot(expected.revision(), updated));
        return true;
    }

    private boolean put(UUID target, Entry entry, boolean maid) {
        var index = maid ? maids : entries;
        var previous = index.get(target);
        if (previous != null && entry.equals(previous.entry())) return true;
        if (!entry.valid(maid) || entries.size() + maids.size() >= MAX_RECORDS && previous == null) return false;
        if (!writeRecord(target, entry, maid)) return false;
        index.put(target, new Snapshot(nextRevision(), entry));
        return true;
    }

    private boolean writeRecord(UUID target, Entry entry, boolean maid) {
        Path temp = null;
        try {
            byte[] bytes = GSON.toJson(entry).getBytes(StandardCharsets.UTF_8);
            if (bytes.length > MAX_RECORD_BYTES) return false;
            temp = Files.createTempFile(directory, "record-", ".tmp");
            Files.write(temp, bytes);
            Files.move(temp, recordPath(target, maid), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (IOException failure) {
            OpenYsmShowcase.LOGGER.warn("[Showcase] Could not persist a saved appearance", failure);
            return false;
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException failure) {
                    OpenYsmShowcase.LOGGER.debug("[Showcase] Could not clean a saved appearance staging file", failure);
                }
            }
        }
    }

    boolean remove(UUID player) { return remove(player, false); }
    boolean removeMaid(UUID maid) { return remove(maid, true); }

    private boolean remove(UUID target, boolean maid) {
        try {
            Files.deleteIfExists(recordPath(target, maid));
            (maid ? maids : entries).remove(target);
            return true;
        } catch (IOException failure) {
            OpenYsmShowcase.LOGGER.warn("[Showcase] Could not retire a saved appearance", failure);
            return false;
        }
    }
}
