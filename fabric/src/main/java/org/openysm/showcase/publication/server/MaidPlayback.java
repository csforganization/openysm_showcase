package org.openysm.showcase.publication.server;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.publication.LookProtocol.MaidAct;
import org.openysm.showcase.publication.LookProtocol.MaidState;
import org.openysm.showcase.publication.LookProtocol.Playback;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import static org.openysm.showcase.publication.LookProtocol.MAX_VALUES;

/** Ephemeral playback and revision for one live binding of a saved public maid. */
final class MaidPlayback {
    private static final double MAX_VALUE_MAGNITUDE = 1_000_000;
    // Compare against the starting position so small steps accumulate while stationary jitter is ignored.
    private static final double MOVE_DISTANCE_SQUARED = 0.1 * 0.1;

    final long revision;
    private final UUID id;
    @Nullable TamableAnimal maid;
    private @Nullable ServerLevel level;
    private Playback current = Playback.EMPTY;
    private @Nullable Vec3 anchor;

    MaidPlayback(TamableAnimal maid, long revision) {
        this.id = maid.getUUID();
        this.maid = maid;
        this.level = (ServerLevel) maid.level();
        this.revision = revision;
    }

    boolean matches(TamableAnimal candidate) {
        return maid == candidate && level == candidate.level();
    }

    boolean stillLoaded() {
        return maid != null && level == maid.level() && level.getEntity(id) == maid;
    }

    boolean unbind() {
        maid = null;
        level = null;
        anchor = null;
        return set(Playback.EMPTY);
    }

    boolean act(MaidAct request) {
        Playback before = snapshot();
        boolean locked = request.locked();
        if (!request.setAction()) {
            if (before.locked() != locked) anchor = locked || before.action().isEmpty() ? null : maid.position();
            return set(new Playback(before.action(), before.start(), before.end(), locked, before.values()));
        }
        String action = request.action();
        if (action.isEmpty()) return set(noAction(locked, before.values()));
        long start = clock();
        long end = request.ticks() == 0 ? -1 : start + request.ticks();
        anchor = locked ? null : maid.position();
        // A restart in the same tick may have the same fields but is still an accepted start.
        set(new Playback(action, start, end, locked, before.values()));
        return true;
    }

    boolean values(Map<String, Float> delta) {
        if (delta.isEmpty() || delta.size() > MAX_VALUES) return false;
        Playback before = snapshot();
        Map<String, Float> merged = new HashMap<>(before.values());
        for (var entry : delta.entrySet()) {
            String key = entry.getKey();
            float value = entry.getValue();
            if (!ShowcaseServer.safeKey(key) || !Float.isFinite(value) || Math.abs(value) > MAX_VALUE_MAGNITUDE) return false;
            merged.put(key, value);
        }
        if (merged.size() > MAX_VALUES) return false;
        return set(new Playback(before.action(), before.start(), before.end(), before.locked(), Map.copyOf(merged)));
    }

    boolean tick() {
        if (current.action().isEmpty()) return false;
        if (expired() || anchor != null && maid.position().distanceToSqr(anchor) >= MOVE_DISTANCE_SQUARED) {
            return set(noAction(current.locked(), current.values()));
        }
        return false;
    }

    Playback snapshot() {
        return expired() ? noAction(current.locked(), current.values()) : current;
    }

    MaidState reply() { return new MaidState(id, revision, current); }

    private boolean expired() { return current.end() > 0 && clock() >= current.end(); }

    private long clock() { return level.getLevelData().getGameTime(); }

    private boolean set(Playback next) {
        if (next.action().isEmpty()) anchor = null;
        if (current.equals(next)) return false;
        current = next;
        return true;
    }

    private static Playback noAction(boolean locked, Map<String, Float> values) {
        return new Playback("", 0, 0, locked, values);
    }
}
