package org.openysm.showcase.publication.server;

import com.google.gson.Gson;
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

/** Server-thread index of the last confirmed public look of each player in this world. */
final class ShowcaseSavedLooks {
    private static final int MAX_PLAYERS = 1024;
    private static final int MAX_RECORD_BYTES = 4096;
    private static final Pattern KEY = Pattern.compile("[a-f0-9]{64}");
    private static final Gson GSON = new Gson();
    final Path directory;
    private final Map<UUID, Snapshot> entries = new HashMap<>();
    // Keep old client revisions from matching a newly opened server session.
    private long revision = ThreadLocalRandom.current().nextLong(1L << 52);
    private boolean complete = true;

    record Snapshot(long revision, Entry entry) {}

    record Entry(String model, String texture, UUID blob, LookPackage.Descriptor body, String name) {
        Entry(String model, String texture, UUID blob, LookPackage.Descriptor body) {
            this(model, texture, blob, body, null);
        }

        boolean valid() {
            return model != null && texture != null && ShowcaseServer.safeText(model, false)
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
                if (entries.size() >= MAX_PLAYERS) {
                    complete = false;
                    break;
                }
                UUID player;
                try {
                    String name = file.getFileName().toString();
                    player = UUID.fromString(name.substring(0, name.length() - 5));
                    if (!file.equals(recordPath(player))) continue;
                } catch (IllegalArgumentException ignored) {
                    continue;
                }
                Entry entry = read(file);
                if (entry != null) entries.put(player, new Snapshot(nextRevision(), entry));
                else complete = false;
            }
        }
    }

    Path packagePath(UUID blob) { return directory.resolve(blob + ".look"); }
    boolean references(UUID blob) { return entries.values().stream().anyMatch(saved -> blob.equals(saved.entry().blob())); }
    private Path recordPath(UUID player) { return directory.resolve(player + ".json"); }
    long nextRevision() { return ++revision; }
    Snapshot snapshot(UUID player) { return entries.get(player); }
    Map<UUID, Snapshot> snapshots() { return Map.copyOf(entries); }

    /** A saved descriptor is only a lookup hint; the body must still be verified before reuse. */
    Entry findBody(LookPackage.Descriptor wanted) {
        for (Snapshot saved : entries.values()) {
            if (wanted.equals(saved.entry().body())) return saved.entry();
        }
        return null;
    }
    Entry get(UUID player) {
        Snapshot saved = snapshot(player);
        return saved == null ? null : saved.entry();
    }
    boolean complete() { return complete; }

    private static Entry read(Path path) {
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) return null;
        try (var input = Files.newInputStream(path, NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(MAX_RECORD_BYTES + 1);
            if (bytes.length > MAX_RECORD_BYTES) return null;
            Entry entry = GSON.fromJson(new String(bytes, StandardCharsets.UTF_8), Entry.class);
            return entry != null && entry.valid() ? entry : null;
        } catch (IOException | JsonParseException failure) {
            OpenYsmShowcase.LOGGER.warn("[Showcase] Could not read a saved appearance", failure);
            return null;
        }
    }

    boolean put(UUID player, Entry entry) {
        if (entry.equals(get(player))) return true;
        if (!entry.valid() || entries.size() >= MAX_PLAYERS && !entries.containsKey(player)) return false;
        Path temp = null;
        try {
            byte[] bytes = GSON.toJson(entry).getBytes(StandardCharsets.UTF_8);
            if (bytes.length > MAX_RECORD_BYTES) return false;
            temp = Files.createTempFile(directory, "record-", ".tmp");
            Files.write(temp, bytes);
            Files.move(temp, recordPath(player), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            entries.put(player, new Snapshot(nextRevision(), entry));
            return true;
        } catch (IOException failure) {
            OpenYsmShowcase.LOGGER.warn("[Showcase] Could not persist a player's appearance", failure);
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

    boolean remove(UUID player) {
        try {
            Files.deleteIfExists(recordPath(player));
            entries.remove(player);
            return true;
        } catch (IOException failure) {
            OpenYsmShowcase.LOGGER.warn("[Showcase] Could not retire a player's saved appearance", failure);
            return false;
        }
    }
}
