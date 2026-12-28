package org.openysm.showcase.publication.server;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.publication.LookPackage;
import org.openysm.showcase.publication.LookProtocol;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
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
    // Only committed records count. Texture, death and revival changes keep the same blob.
    private final Map<UUID, Integer> blobReferences = new HashMap<>();
    // Keep old client revisions from matching a newly opened server session.
    private long revision = ThreadLocalRandom.current().nextLong(1L << 52);
    private boolean complete = true;

    static final class Snapshot {
        // A new live incarnation advances only a maid's in-memory revision, never the on-disk record.
        private long revision;
        private final Entry entry;
        private long lastOnlineMillis;
        private boolean activityDirty;
        private final MaidDeath maidDeath;

        private Snapshot(long revision, Entry entry, long lastOnlineMillis, MaidDeath maidDeath) {
            this.revision = revision;
            this.entry = entry;
            this.lastOnlineMillis = lastOnlineMillis;
            this.maidDeath = maidDeath;
        }

        long revision() { return revision; }
        Entry entry() { return entry; }
        boolean awaitingMaidRevival() { return maidDeath != null; }
        long lastOnlineMillis() { return lastOnlineMillis; }

        boolean expired(long now, int days) {
            return !activityDirty && days > 0 && lastOnlineMillis > 0
                    && lastOnlineMillis <= now - TimeUnit.DAYS.toMillis(days);
        }
    }

    // Recovery is world-only and independent of the token carried by the film.
    // A missing marker prevents region recovery but leaves film validation unchanged.
    record MaidDeath(UUID subject, UUID owner, UUID token, long millis, UUID recovery) {
        boolean acceptsRecovery(UUID target, UUID currentOwner, UUID marker) {
            return recovery != null && !recovery.equals(token) && recovery.equals(marker)
                    && subject.equals(target) && owner != null && owner.equals(currentOwner);
        }

        boolean expired(long now, int days) {
            return days > 0 && millis <= now - TimeUnit.DAYS.toMillis(days);
        }
    }

    private record Stored(Entry entry, long lastOnlineMillis, MaidDeath maidDeath) {}

    // Controlled entities share the maid index, never the real player's UUID record. Keep a type
    // marker so revival and a reused entity UUID cannot take over a bot's record.
    record Entry(String model, String texture, UUID blob, LookPackage.Descriptor body, String name,
                 LookProtocol.Mode maidMode, boolean carpetBot) {
        Entry(String model, String texture, UUID blob, LookPackage.Descriptor body, String name, LookProtocol.Mode maidMode) {
            this(model, texture, blob, body, name, maidMode, false);
        }

        Entry(String model, String texture, UUID blob, LookPackage.Descriptor body, String name) {
            this(model, texture, blob, body, name, null);
        }

        Entry(String model, String texture, UUID blob, LookPackage.Descriptor body) {
            this(model, texture, blob, body, null);
        }

        Entry withMaidMode(LookProtocol.Mode mode) {
            return new Entry(model, texture, blob, body, name, mode, carpetBot);
        }

        Entry forBot() {
            return new Entry(model, texture, blob, body, name, maidMode, true);
        }

        boolean valid(boolean maid) {
            if (model == null || texture == null) return false;
            // Both maids and bots must carry an explicit visibility choice, even with a model.
            if (maid ? maidMode == null : maidMode != null || carpetBot) return false;
            if (model.isEmpty()) return maid && texture.isEmpty() && blob == null && body == null;
            return ShowcaseServer.safeText(model, false)
                    && ShowcaseServer.safeText(texture, body != null)
                    && (body == null ? blob == null : blob != null && body.sha256() != null && KEY.matcher(body.sha256()).matches()
                    && body.packedBytes() > 8 && body.packedBytes() <= LookProtocol.MAX_PACKED
                    && body.unpackedBytes() > 0);
        }
    }

    ShowcaseSavedLooks(Path root) throws IOException {
        directory = root.resolve("saved-looks");
        if (Files.notExists(directory, NOFOLLOW_LINKS)) Files.createDirectory(directory);
        if (!Files.isDirectory(directory, NOFOLLOW_LINKS)) throw new IOException("Invalid saved appearance directory");
        try (var paths = Files.newDirectoryStream(directory)) {
            for (Path file : paths) {
                String name = file.getFileName().toString();
                if (name.equals("motion.json") || !name.regionMatches(true, name.length() - 5, ".json", 0, 5)) continue;
                boolean maid = name.startsWith("maid-");
                UUID target = recordId(name);
                // A restoration tool can change the case of a filename. Never treat a body as
                // unreferenced when a renamed or otherwise unrecognized record may own it.
                if (target == null) {
                    if (mayReferenceBody(file)) complete = false;
                    continue;
                }
                if (entries.size() + maids.size() >= MAX_RECORDS) {
                    complete = false;
                    break;
                }
                Stored stored = read(file, maid);
                if (stored == null) {
                    complete = false;
                    continue;
                }
                (maid ? maids : entries).put(target, new Snapshot(nextRevision(), stored.entry(), stored.lastOnlineMillis(),
                        maid && stored.maidDeath() != null && target.equals(stored.maidDeath().subject())
                                ? stored.maidDeath() : null));
                retain(stored.entry());
            }
        }
        if (!complete) OpenYsmShowcase.LOGGER.warn("[Showcase] Incomplete saved-looks index. Preserving existing bodies until the records are repaired and the server restarts.");
    }

    static UUID recordId(String name) {
        int offset = name.startsWith("maid-") ? 5 : 0;
        if (name.length() != offset + 41 || !name.endsWith(".json")) return null;
        try {
            String text = name.substring(offset, offset + 36);
            UUID id = UUID.fromString(text);
            return id.toString().equals(text) ? id : null;
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    boolean touchPlayer(UUID player, long millis) {
        Snapshot expected = entries.get(player);
        if (expected == null) return true;
        if (millis > expected.lastOnlineMillis) {
            expected.lastOnlineMillis = millis;
            expected.activityDirty = true;
        }
        return flushPlayerActivity(player);
    }

    boolean flushPlayerActivity(UUID player) {
        Snapshot expected = entries.get(player);
        if (expected == null || !expected.activityDirty) return true;
        if (!writeRecord(player, expected.entry(), false, expected.lastOnlineMillis)) return false;
        expected.activityDirty = false;
        return true;
    }

    Path packagePath(UUID blob) { return directory.resolve(blob + ".look"); }
    boolean references(UUID blob) { return blobReferences.containsKey(blob); }

    private void retain(Entry entry) {
        if (entry.blob() != null) blobReferences.merge(entry.blob(), 1, Integer::sum);
    }

    private void release(Snapshot old) {
        if (old == null || old.entry().blob() == null) return;
        blobReferences.compute(old.entry().blob(), (id, count) -> count == 1 ? null : count - 1);
    }

    private Path recordPath(UUID target, boolean maid) { return directory.resolve((maid ? "maid-" : "") + target + ".json"); }
    long nextRevision() { return ++revision; }
    Snapshot snapshot(UUID player) { return entries.get(player); }
    // Read-only views for synchronous server-thread enumeration. Never retain across mutations.
    Map<UUID, Snapshot> snapshots() { return java.util.Collections.unmodifiableMap(entries); }
    List<UUID> playerIds() { return List.copyOf(entries.keySet()); }
    Snapshot maidSnapshot(UUID maid) { return maids.get(maid); }
    Map<UUID, Snapshot> maidSnapshots() { return java.util.Collections.unmodifiableMap(maids); }

    long beginMaidPlayback(UUID id, Snapshot saved) {
        if (maids.get(id) != saved || saved.awaitingMaidRevival()) throw new IllegalStateException("Stale maid binding");
        saved.revision = nextRevision();
        return saved.revision;
    }

    MaidDeath recordMaidDeath(UUID subject, UUID owner, long now) {
        Snapshot saved = maids.get(subject);
        if (saved == null || saved.entry().carpetBot() || saved.entry().model().isEmpty()
                || saved.entry().maidMode() != LookProtocol.Mode.PUBLIC) return null;
        if (saved.maidDeath != null) return saved.maidDeath;
        MaidDeath death = new MaidDeath(subject, owner, UUID.randomUUID(), now, UUID.randomUUID());
        if (!writeRecord(subject, saved.entry(), true, 0, death)) return null;
        maids.put(subject, new Snapshot(nextRevision(), saved.entry(), 0, death));
        return death;
    }

    MaidDeath maidDeath(UUID subject) {
        Snapshot saved = maids.get(subject);
        return saved == null ? null : saved.maidDeath;
    }

    List<MaidDeath> expiredMaids(long now, int days) {
        if (days <= 0) return List.of();
        return maids.values().stream().map(saved -> saved.maidDeath)
                .filter(death -> death != null && death.expired(now, days)).toList();
    }

    boolean reviveMaid(MaidDeath death, UUID target) {
        UUID subject = death.subject();
        Snapshot saved = maids.get(subject);
        if (saved == null || saved.maidDeath != death) return false;
        Path source = recordPath(subject, true);
        if (!matchesPersistedDeath(source, saved, death)) return false;
        if (subject.equals(target)) {
            if (!writeRecord(subject, saved.entry(), true, 0)) return false;
            maids.put(subject, new Snapshot(nextRevision(), saved.entry(), 0, null));
            return true;
        }
        if (maids.containsKey(target)) return false;
        Path destination = recordPath(target, true);
        if (!Files.notExists(destination, NOFOLLOW_LINKS)) return false;
        try {
            // The death marker names its original subject. Renaming atomically consumes it: a reload
            // under the new UUID treats the appearance record as live without writing a second record.
            Files.move(source, destination, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException failure) {
            OpenYsmShowcase.LOGGER.warn("[Showcase] Could not rebind a revived maid appearance", failure);
            return false;
        }
        maids.remove(subject);
        maids.put(target, new Snapshot(nextRevision(), saved.entry(), 0, null));
        return true;
    }

    boolean expireMaid(MaidDeath death, long now, int days) {
        UUID subject = death.subject();
        Snapshot saved = maids.get(subject);
        return saved != null && saved.maidDeath == death && death.expired(now, days)
                && matchesPersistedDeath(recordPath(subject, true), saved, death) && removeMaid(subject);
    }

    private static boolean matchesPersistedDeath(Path path, Snapshot saved, MaidDeath death) {
        // Never apply an old in-memory proof to a missing or externally changed record.
        Stored persisted = read(path, true);
        return persisted != null && saved.entry().equals(persisted.entry()) && death.equals(persisted.maidDeath());
    }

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

    private static JsonObject readRecord(Path path) throws IOException {
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) return null;
        try (var input = Files.newInputStream(path, NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(MAX_RECORD_BYTES + 1);
            if (bytes.length > MAX_RECORD_BYTES) return null;
            return GSON.fromJson(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString(), JsonObject.class);
        }
    }

    private static boolean mayReferenceBody(Path path) {
        try {
            var extra = readRecord(path);
            return extra == null || extra.has("blob") || extra.has("body");
        } catch (IOException | RuntimeException failure) {
            return true;
        }
    }

    private static Stored read(Path path, boolean maid) {
        try {
            JsonObject record = readRecord(path);
            // Gson can otherwise coerce a corrupted string/flag or narrow a number to a
            // different valid length. Such records must not be rewritten on player join.
            if (record == null || !(record.get("model") instanceof JsonPrimitive model) || !model.isString()
                    || !(record.get("texture") instanceof JsonPrimitive texture) || !texture.isString()
                    || record.has("carpetBot") && (!(record.get("carpetBot") instanceof JsonPrimitive bot) || !bot.isBoolean())) return null;
            Entry entry = GSON.fromJson(record, Entry.class);
            if (entry == null || !entry.valid(maid)) return null;
            if (record.has("maidMode") != maid) return null;
            if (maid && (!(record.get("maidMode") instanceof JsonPrimitive mode)
                    || !mode.isString() || !entry.maidMode().name().equals(mode.getAsString()))) return null;
            if (entry.name() != null && !record.getAsJsonPrimitive("name").isString()) return null;
            if (entry.body() != null) {
                var body = record.getAsJsonObject("body");
                if (!record.getAsJsonPrimitive("blob").isString() || !entry.blob().toString().equalsIgnoreCase(record.get("blob").getAsString())
                        || !body.getAsJsonPrimitive("sha256").isString()
                        || !exactNumber(body, "packedBytes", entry.body().packedBytes())
                        || !exactNumber(body, "unpackedBytes", entry.body().unpackedBytes())) return null;
            }
            long lastOnline = 0;
            if (!maid && record.has("lastOnlineMillis")) {
                var timestamp = record.get("lastOnlineMillis");
                if (timestamp.isJsonPrimitive() && timestamp.getAsJsonPrimitive().isNumber()) {
                    try {
                        lastOnline = Math.max(0L, timestamp.getAsBigDecimal().longValueExact());
                    } catch (ArithmeticException | NumberFormatException ignored) {
                        // Missing or damaged activity metadata cannot prove inactivity.
                    }
                }
            }
            MaidDeath maidDeath = null;
            if (maid && record.has("maidDeath")) {
                // Present but malformed is not a live record. Leave it untouched for operator recovery.
                if (entry.carpetBot() || !(record.get("maidDeath") instanceof JsonObject marker)) return null;
                maidDeath = GSON.fromJson(marker, MaidDeath.class);
                if (maidDeath == null || maidDeath.subject() == null || maidDeath.token() == null || maidDeath.millis() <= 0
                        || !exactNumber(marker, "millis", maidDeath.millis())
                        || entry.model().isEmpty() || entry.maidMode() != LookProtocol.Mode.PUBLIC) return null;
            }
            return new Stored(entry, lastOnline, maidDeath);
        } catch (IOException | RuntimeException failure) {
            OpenYsmShowcase.LOGGER.warn("[Showcase] Could not read a saved appearance", failure);
            return null;
        }
    }

    static boolean exactNumber(JsonObject object, String key, long expected) {
        return object.get(key) instanceof JsonPrimitive value && value.isNumber()
                && value.getAsBigDecimal().longValueExact() == expected;
    }

    boolean put(UUID player, Entry entry) { return put(player, entry, false); }
    boolean putMaid(UUID maid, Entry entry) { return put(maid, entry, true); }

    boolean putPlayerTexture(UUID player, Snapshot expected, String texture) {
        return putTexture(player, expected, "", texture, false);
    }

    boolean putMaidTexture(UUID maid, Snapshot expected, String resolvedModel, String texture) {
        return putTexture(maid, expected, resolvedModel, texture, true);
    }

    private boolean putTexture(UUID subject, Snapshot expected, String resolvedModel, String texture, boolean maid) {
        var index = maid ? maids : entries;
        if (expected == null || expected.awaitingMaidRevival() || index.get(subject) != expected) return false;
        Entry old = expected.entry();
        // Pin the server-resolved default on a first texture edit without resetting the live action.
        String model = old.model().isEmpty() ? resolvedModel : old.model();
        if (model.isEmpty() || maid && old.maidMode() != LookProtocol.Mode.PUBLIC) return false;
        if (old.texture().equals(texture)) return true;
        Entry updated = new Entry(model, texture, old.blob(), old.body(), old.name(), old.maidMode(), old.carpetBot());
        if (!updated.valid(maid)
                || !writeRecord(subject, updated, maid, expected.lastOnlineMillis(), expected.maidDeath)) return false;
        index.put(subject, new Snapshot(expected.revision(), updated, expected.lastOnlineMillis(), expected.maidDeath));
        return true;
    }

    private boolean put(UUID target, Entry entry, boolean maid) {
        var index = maid ? maids : entries;
        var previous = index.get(target);
        if (previous != null && (previous.awaitingMaidRevival() || previous.entry().carpetBot() != entry.carpetBot())) return false;
        if (previous != null && entry.equals(previous.entry())) return true;
        if (!entry.valid(maid) || entries.size() + maids.size() >= MAX_RECORDS && previous == null) return false;
        if (previous == null && !complete && !Files.notExists(recordPath(target, maid), NOFOLLOW_LINKS)) return false;
        long lastOnline = maid ? 0 : System.currentTimeMillis();
        if (!writeRecord(target, entry, maid, lastOnline)) return false;
        release(index.put(target, new Snapshot(nextRevision(), entry, lastOnline, null)));
        retain(entry);
        return true;
    }

    private boolean writeRecord(UUID target, Entry entry, boolean maid, long lastOnlineMillis) {
        return writeRecord(target, entry, maid, lastOnlineMillis, null);
    }

    private boolean writeRecord(UUID target, Entry entry, boolean maid, long lastOnlineMillis, MaidDeath maidDeath) {
        Path temp = null;
        try {
            var record = GSON.toJsonTree(entry).getAsJsonObject();
            if (!entry.carpetBot()) record.remove("carpetBot");
            if (!maid && lastOnlineMillis > 0) record.addProperty("lastOnlineMillis", lastOnlineMillis);
            if (maidDeath != null) record.add("maidDeath", GSON.toJsonTree(maidDeath));
            byte[] bytes = GSON.toJson(record).getBytes(StandardCharsets.UTF_8);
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
        var index = maid ? maids : entries;
        Path path = recordPath(target, maid);
        // Unknown records in a partial index may still be repairable. A client restoring
        // an explicit Local/Vanilla preference must not erase them during login.
        if (!index.containsKey(target)) return Files.notExists(path, NOFOLLOW_LINKS);
        try {
            Files.deleteIfExists(path);
            release(index.remove(target));
            return true;
        } catch (IOException failure) {
            OpenYsmShowcase.LOGGER.warn("[Showcase] Could not retire a saved appearance", failure);
            return false;
        }
    }
}
