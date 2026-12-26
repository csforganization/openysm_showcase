package org.openysm.showcase.publication.server;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.model.ServerModelManager;
import org.openysm.showcase.publication.LookProtocol;
import org.openysm.showcase.publication.LookProtocol.Playback;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Server-thread sidecar for bounded model drafts and paused playback in one world. */
final class ShowcaseMotionStore {
    private static final int VERSION = 1;
    private static final int MAX_DRAFTS = 2048;
    private static final int MAX_PER_SUBJECT = 4;
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final Pattern HASH = Pattern.compile("[0-9a-f]{64}");
    private static final Gson GSON = new Gson();

    private final Path path;
    private final Map<Scope, Draft> drafts = new LinkedHashMap<>();
    private int estimatedBytes;
    private boolean enabled;
    private boolean dirty;
    private boolean readOnly;

    record Body(String model, String hash) {
        boolean valid() {
            return model != null && ShowcaseServer.safeText(model, true) && hash != null && HASH.matcher(hash).matches();
        }
    }

    record Scope(UUID entity, boolean maid, Body body) {
        boolean valid() { return entity != null && body != null && body.valid(); }
    }

    private record Action(String name, long elapsed, int duration, boolean hold) {
        boolean valid() {
            return name != null && ShowcaseServer.safeText(name, false) && elapsed >= 0
                    && duration >= 0 && duration <= LookProtocol.MAX_ACTION_TICKS
                    && (duration == 0 ? !hold : hold ? elapsed <= duration : elapsed < duration);
        }
    }

    private record Draft(@Nullable Action action, boolean locked, Map<String, ?> values) {
        private static final Draft EMPTY = new Draft(null, false, Map.of());

        // A JSON UTF-16 code unit can take at most six bytes after escaping.
        int estimatedBytes() {
            int size = 1600;
            for (var entry : values.entrySet()) {
                size += 24 + 6 * entry.getKey().length();
                if (entry.getValue() instanceof String text) size += 6 * text.length();
            }
            return size;
        }
    }

    private record Saved(Scope scope, Draft draft) {}

    ShowcaseMotionStore(Path directory, boolean enabled) {
        path = directory.resolve("motion.json");
        this.enabled = enabled;
        read();
    }

    static @Nullable Body body(ShowcaseSavedLooks.Entry entry) {
        if (entry.body() != null) return new Body("", entry.body().sha256());
        String model = ServerModelManager.resolveLegacyDirectoryId(entry.model());
        Body body = new Body(model, ServerModelManager.getShowcaseDirectoryFingerprint(model));
        return body.valid() ? body : null;
    }

    boolean enabled() { return enabled; }
    boolean readOnly() { return readOnly; }

    void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    Playback restore(@Nullable Scope scope, long clock, boolean resumeAction) {
        if (!enabled || scope == null) return Playback.EMPTY;
        Draft draft = drafts.getOrDefault(scope, Draft.EMPTY);
        Action action = resumeAction ? draft.action : null;
        if (action == null) return new Playback("", 0, 0, resumeAction && draft.locked, draft.values);
        long start = Math.max(-LookProtocol.MAX_ACTION_TICKS, clock - action.elapsed);
        long end = action.duration == 0 ? -1 : start + action.duration;
        return new Playback(action.name, start, end, draft.locked, draft.values, action.hold, true);
    }

    void captureAction(@Nullable Scope scope, Playback current, long clock) {
        if (!enabled || scope == null) return;
        Draft previous = drafts.getOrDefault(scope, Draft.EMPTY);
        replace(scope, new Draft(action(current, clock), current.locked(), previous.values));
    }

    void captureLock(@Nullable Scope scope, boolean locked) {
        if (!enabled || scope == null) return;
        Draft previous = drafts.getOrDefault(scope, Draft.EMPTY);
        replace(scope, new Draft(previous.action, locked, previous.values));
    }

    void captureValues(@Nullable Scope scope, Map<String, ?> before, Map<String, ?> after, Map<String, ?> delta) {
        if (!enabled || scope == null || delta.isEmpty()) return;
        Draft previous = drafts.getOrDefault(scope, Draft.EMPTY);
        // Share the validated immutable snapshot when the bases agree. Persistence may have
        // been toggled or the draft evicted, so a different base must merge independently.
        Map<String, ?> merged = previous.values == before ? after : merge(previous.values, delta);
        if (merged != null && merged != previous.values) replace(scope, new Draft(previous.action, previous.locked, merged));
    }

    void checkpoint(@Nullable Scope scope, Playback current, long clock) {
        if (!enabled || scope == null) return;
        Draft previous = drafts.get(scope);
        if (previous != null && previous.action != null) {
            replace(scope, new Draft(action(current, clock), previous.locked, previous.values));
        }
    }

    void clearAction(@Nullable Scope scope) {
        if (scope == null) return;
        Draft previous = drafts.get(scope);
        if (previous != null) replace(scope, new Draft(null, false, previous.values));
    }

    void clearSubject(UUID entity, boolean maid) {
        var iterator = drafts.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            Scope scope = entry.getKey();
            if (scope.maid == maid && scope.entity.equals(entity)) {
                estimatedBytes -= entry.getValue().estimatedBytes();
                iterator.remove();
                dirty = true;
            }
        }
    }

    private static @Nullable Action action(Playback current, long clock) {
        if (!current.playing(clock) && !current.held(clock)) return null;
        int duration = current.end() == -1 ? 0 : (int) (current.end() - current.start());
        long elapsed = Math.max(0, clock - current.start());
        if (duration != 0) elapsed = Math.min(elapsed, duration);
        return new Action(current.action(), elapsed, duration, current.hold());
    }

    static @Nullable Map<String, ?> merge(Map<String, ?> previous, Map<String, ?> delta) {
        return LookProtocol.mergeValues(previous, delta);
    }

    /** Input has already been validated and applied. Return only changes to this live revision. */
    static Map<String, ?> changedValues(Map<String, ?> before, Map<String, ?> after, Map<String, ?> delta) {
        if (before == after) return Map.of();
        if (delta.size() == 1 || before.isEmpty()) return delta;
        for (String key : delta.keySet()) {
            if (!after.get(key).equals(before.get(key))) continue;
            // The common single-key and all-new batches need no additional map.
            var changed = new HashMap<String, Object>();
            for (String candidate : delta.keySet()) {
                Object value = after.get(candidate);
                if (!value.equals(before.get(candidate))) changed.put(candidate, value);
            }
            return Collections.unmodifiableMap(changed);
        }
        return delta;
    }

    private void replace(Scope scope, Draft next) {
        Draft previous = drafts.get(scope);
        if (Objects.equals(previous, next) || previous == null && next.equals(Draft.EMPTY)) return;
        remove(scope);
        if (!next.equals(Draft.EMPTY)) {
            // A replacement cannot increase this subject's draft count.
            if (previous == null) {
                int count = 0;
                Scope oldest = null;
                for (Scope candidate : drafts.keySet()) {
                    if (candidate.maid == scope.maid && candidate.entity.equals(scope.entity)) {
                        if (oldest == null) oldest = candidate;
                        count++;
                    }
                }
                if (count >= MAX_PER_SUBJECT) remove(oldest);
            }
            drafts.put(scope, next);
            estimatedBytes += next.estimatedBytes();
            while (drafts.size() > MAX_DRAFTS || estimatedBytes > MAX_BYTES) {
                Scope evicted = drafts.entrySet().stream().filter(entry -> entry.getValue().action == null)
                        .map(Map.Entry::getKey).findFirst().orElseGet(() -> drafts.keySet().iterator().next());
                remove(evicted);
            }
        }
        dirty = true;
    }

    private void remove(Scope scope) {
        Draft removed = drafts.remove(scope);
        if (removed != null) estimatedBytes -= removed.estimatedBytes();
    }

    private void read() {
        if (Files.notExists(path, NOFOLLOW_LINKS)) return;
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) {
            readOnly = true;
            OpenYsmShowcase.LOGGER.warn("[Showcase] Unexpected motion.json file type. Motion changes will stay in memory.");
            return;
        }
        try (var input = Files.newInputStream(path, NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) throw new IOException("Oversized motion state");
            JsonObject root = GSON.fromJson(StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString(), JsonObject.class);
            if (root == null || !ShowcaseSavedLooks.exactNumber(root, "version", VERSION)) throw new IOException("Unknown motion state version");
            var records = root.getAsJsonArray("drafts");
            if (records.size() > MAX_DRAFTS) throw new IOException("Too many motion drafts");
            for (var record : records) {
                try {
                    var saved = record.getAsJsonObject();
                    var owner = saved.getAsJsonObject("scope");
                    Scope scope = GSON.fromJson(owner, Scope.class);
                    var data = saved.getAsJsonObject("draft");
                    if (scope == null || !scope.valid() || data == null || drafts.containsKey(scope)
                            || !(owner.get("maid") instanceof JsonPrimitive maid) || !maid.isBoolean()) throw new IllegalArgumentException();
                    Action action = GSON.fromJson(data.get("action"), Action.class);
                    if (action != null) {
                        var motion = data.getAsJsonObject("action");
                        if (!action.valid() || !ShowcaseSavedLooks.exactNumber(motion, "elapsed", action.elapsed())
                                || !ShowcaseSavedLooks.exactNumber(motion, "duration", action.duration())
                                || !(motion.get("hold") instanceof JsonPrimitive hold) || !hold.isBoolean()) throw new IllegalArgumentException();
                    }
                    if (!(data.get("locked") instanceof JsonPrimitive flag) || !flag.isBoolean()) throw new IllegalArgumentException();
                    boolean locked = flag.getAsBoolean();
                    var values = data.getAsJsonObject("values");
                    if (values == null || values.size() > LookProtocol.MAX_VALUES) throw new IllegalArgumentException();
                    Map<String, Object> decoded = new LinkedHashMap<>();
                    for (var entry : values.entrySet()) {
                        if (!(entry.getValue() instanceof JsonPrimitive value)) throw new IllegalArgumentException();
                        decoded.put(entry.getKey(), value.isNumber() ? value.getAsFloat() : value.isString() ? value.getAsString() : null);
                    }
                    Map<String, ?> checked = merge(Map.of(), decoded);
                    if (checked == null) throw new IllegalArgumentException();
                    int before = drafts.size();
                    replace(scope, new Draft(action, locked, checked));
                    if (drafts.size() != before + 1) readOnly = true;
                } catch (RuntimeException malformedRecord) {
                    readOnly = true;
                    OpenYsmShowcase.LOGGER.debug("[Showcase] Ignoring an invalid motion draft", malformedRecord);
                }
            }
            dirty = false;
            if (readOnly) OpenYsmShowcase.LOGGER.warn("[Showcase] Partial motion.json. Valid drafts loaded; repair the file and restart to resume saving.");
        } catch (IOException | RuntimeException failure) {
            drafts.clear();
            estimatedBytes = 0;
            dirty = false;
            readOnly = true;
            OpenYsmShowcase.LOGGER.warn("[Showcase] Could not read motion.json. Keeping the original file. Repair it and restart to resume saving.", failure);
        }
    }

    void flush() {
        try {
            if (!dirty || readOnly) return;
            JsonObject root = new JsonObject();
            root.addProperty("version", VERSION);
            root.add("drafts", GSON.toJsonTree(drafts.entrySet().stream()
                    .map(entry -> new Saved(entry.getKey(), entry.getValue())).toList()));
            byte[] bytes = GSON.toJson(root).getBytes(StandardCharsets.UTF_8);
            if (bytes.length > MAX_BYTES) throw new IOException("Oversized motion state");
            atomicWrite(path, bytes);
            dirty = false;
        } catch (IOException failure) {
            OpenYsmShowcase.LOGGER.warn("[Showcase] Could not persist motion state", failure);
        }
    }

    private static void atomicWrite(Path target, byte[] bytes) throws IOException {
        Path temporary = Files.createTempFile(target.getParent(), "motion-", ".tmp");
        try {
            Files.write(temporary, bytes);
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException failure) {
                OpenYsmShowcase.LOGGER.debug("[Showcase] Could not clean a motion staging file", failure);
            }
        }
    }
}
