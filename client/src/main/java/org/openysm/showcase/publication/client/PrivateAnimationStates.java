package org.openysm.showcase.publication.client;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.google.gson.reflect.TypeToken;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.model.ModelStoragePaths;
import org.openysm.showcase.publication.LookProtocol.Playback;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static org.openysm.showcase.publication.LookProtocol.*;

/** Private action data for one account and world, independent of published appearances. */
final class PrivateAnimationStates {
    private static final int MAX_RECORDS = 512;
    private static final int MAX_BYTES = 4 * 1024 * 1024;
    private static final long SAVE_INTERVAL = 40;
    private static final Gson GSON = new Gson();
    private static final java.lang.reflect.Type RECORDS = new TypeToken<Map<String, Saved>>() {}.getType();

    private record Saved(String model, String action, int duration, long elapsed, boolean hold, boolean locked,
                         Map<String, ?> values) {
        boolean valid() {
            return model != null && !model.isEmpty() && model.length() <= 128 && action != null && action.length() <= 128
                    && action.indexOf('\0') < 0 && duration >= 0 && duration <= MAX_ACTION_TICKS && elapsed >= 0
                    && (!hold || !action.isEmpty() && duration > 0) && values != null && values.size() <= MAX_VALUES
                    && values.entrySet().stream().allMatch(entry -> validStateValue(entry.getKey(), entry.getValue()));
        }

        Playback playback(long clock) {
            long start = clock - elapsed;
            return new Playback(action, action.isEmpty() ? 0 : start,
                    action.isEmpty() ? 0 : duration == 0 ? -1 : start + duration, locked, Map.copyOf(values), hold, !action.isEmpty());
        }
    }

    private final Path file;
    private final Map<String, Saved> records = new HashMap<>();
    private boolean opened;
    private boolean writable = true;
    private boolean dirty;
    private long nextSave;

    PrivateAnimationStates(String scope, UUID account) {
        try {
            var key = MessageDigest.getInstance("SHA-256").digest((account + "\n" + scope).getBytes(StandardCharsets.UTF_8));
            file = ModelStoragePaths.CLIENT_PREFERENCES.resolve("animation-state").resolve(HexFormat.of().formatHex(key) + ".json");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    Playback get(boolean maid, UUID id, String model, long clock) {
        open();
        var stored = records.get(key(maid, id, model));
        return stored != null && stored.model.equals(model) ? stored.playback(clock) : Playback.EMPTY;
    }

    void put(boolean maid, UUID id, String model, Playback playback, long clock) {
        if (model == null || model.isEmpty()) return;
        open();
        if (!writable) return;
        var action = playback.playing(clock) || playback.held(clock) ? playback : playback.withoutAction();
        int duration = action.end() > 0 ? (int) (action.end() - action.start()) : 0;
        long elapsed = action.action().isEmpty() ? 0 : Math.max(0, clock - action.start());
        if (action.hold()) elapsed = Math.min(elapsed, duration);
        String key = key(maid, id, model);
        Saved previous = records.get(key);
        if (action.action().isEmpty() && !action.locked() && action.values().isEmpty()) {
            if (previous != null && previous.model.equals(model)) {
                records.remove(key);
                dirty = true;
            }
            return;
        }
        var next = new Saved(model, action.action(), duration, elapsed, action.hold(), action.locked(), Map.copyOf(action.values()));
        if (!next.valid() || Objects.equals(previous, next) || previous == null && records.size() >= MAX_RECORDS) return;
        records.put(key, next);
        dirty = true;
    }

    void tick(long ticks) {
        if (!dirty || ticks < nextSave) return;
        nextSave = ticks + SAVE_INTERVAL;
        flush();
    }

    void flush() {
        if (!dirty || !writable) return;
        Path temporary = null;
        try {
            byte[] bytes = GSON.toJson(records, RECORDS).getBytes(StandardCharsets.UTF_8);
            if (bytes.length > MAX_BYTES) throw new IOException("Private action state exceeds its file limit");
            Files.createDirectories(file.getParent());
            temporary = Files.createTempFile(file.getParent(), ".motion-", ".tmp");
            Files.write(temporary, bytes);
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            dirty = false;
        } catch (IOException failure) {
            OpenYsmShowcase.LOGGER.warn("[Showcase] Could not save private action state", failure);
        } finally {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException failure) {
                    OpenYsmShowcase.LOGGER.debug("[Showcase] Could not clean a private action staging file", failure);
                }
            }
        }
    }

    private void open() {
        if (opened) return;
        opened = true;
        if (Files.notExists(file, NOFOLLOW_LINKS)) return;
        try (var input = Files.newInputStream(file, NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) throw new IOException("Private action state exceeds its file limit");
            Map<String, Saved> restored = GSON.fromJson(new String(bytes, StandardCharsets.UTF_8), RECORDS);
            if (restored == null || restored.size() > MAX_RECORDS) throw new IOException("Invalid private action state");
            restored.forEach((id, record) -> {
                if (id != null && id.length() > 39 && id.length() <= 167 && record != null && record.valid()
                        && id.endsWith(":" + record.model())) records.put(id, record);
            });
        } catch (IOException | JsonParseException failure) {
            writable = false;
            OpenYsmShowcase.LOGGER.warn("[Showcase] Could not load private action state", failure);
        }
    }

    private static String key(boolean maid, UUID id, String model) { return (maid ? "m:" : "p:") + id + ":" + model; }
}
