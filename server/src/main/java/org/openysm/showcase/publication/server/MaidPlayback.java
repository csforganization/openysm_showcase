package org.openysm.showcase.publication.server;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.publication.LookProtocol.MaidAct;
import org.openysm.showcase.publication.LookProtocol.MaidState;
import org.openysm.showcase.publication.LookProtocol.Playback;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/** Playback and revision for one live binding of a saved public maid or Carpet bot. */
final class MaidPlayback {
    // Compare against the starting position so small steps accumulate while stationary jitter is ignored.
    private static final double MOVE_DISTANCE_SQUARED = 0.1 * 0.1;

    final long revision;
    final @Nullable ShowcaseMotionStore.Scope scope;
    private final UUID id;
    @Nullable LivingEntity maid;
    private @Nullable ServerLevel level;
    private Playback current;
    boolean checkpointAction;
    private @Nullable Vec3 anchor;

    MaidPlayback(LivingEntity maid, long revision, @Nullable ShowcaseMotionStore.Scope scope, ShowcaseMotionStore store) {
        this.id = maid.getUUID();
        this.maid = maid;
        this.level = (ServerLevel) maid.level();
        this.revision = revision;
        this.scope = scope;
        current = store.restore(scope, clock(), true);
        checkpointAction = !current.action().isEmpty();
        resetAnchor();
    }

    boolean matches(LivingEntity candidate) {
        return maid == candidate && level == candidate.level();
    }

    boolean matches(LivingEntity candidate, @Nullable ShowcaseMotionStore.Scope candidateScope) {
        return matches(candidate) && Objects.equals(scope, candidateScope);
    }

    boolean stillLoaded() {
        return maid != null && level == maid.level() && level.getEntity(id) == maid;
    }

    void unbind() {
        maid = null;
        level = null;
        anchor = null;
        current = Playback.EMPTY;
        checkpointAction = false;
    }

    boolean act(MaidAct request) {
        boolean locked = request.locked();
        if (!request.setAction()) {
            if (current.locked() == locked) return false;
            current = new Playback(current.action(), current.start(), current.end(), locked, current.values(),
                    current.hold(), current.resumed());
            resetAnchor();
            return true;
        }
        String action = request.action();
        if (action.isEmpty() && current.action().isEmpty() && locked == current.locked()) return false;
        long start = action.isEmpty() ? 0 : clock();
        long end = action.isEmpty() ? 0 : request.ticks() == 0 ? -1 : start + request.ticks();
        current = new Playback(action, start, end, locked, current.values(), request.hold(), false);
        resetAnchor();
        return true;
    }

    boolean values(Map<String, ?> delta) {
        if (delta.isEmpty()) return false;
        Map<String, ?> merged = ShowcaseMotionStore.merge(current.values(), delta);
        if (merged == null) return false;
        if (merged != current.values()) current = current.withValues(merged);
        return true;
    }

    boolean tick() {
        if (anchor == null || !current.playing(clock())) {
            anchor = null;
            return false;
        }
        if (maid.position().distanceToSqr(anchor) < MOVE_DISTANCE_SQUARED) return false;
        current = current.withoutAction();
        anchor = null;
        return true;
    }

    private void resetAnchor() {
        anchor = !current.locked() && current.playing(clock()) ? maid.position() : null;
    }

    Playback snapshot() {
        if (!current.playing(clock()) && !current.held(clock())) return current.withoutAction();
        return new Playback(current.action(), current.start(), current.end(), current.locked(), current.values(), current.hold(), true);
    }

    Playback current() { return current; }

    MaidState reply() { return new MaidState(id, revision, current); }

    long clock() { return level.getLevelData().getGameTime(); }
}
