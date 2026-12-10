package org.openysm.showcase.molang.runtime;

import java.util.WeakHashMap;

/** Render-thread limits shared by all evaluations of published content. */
public final class PublishedExecution {
    private static final long WINDOW_NANOS = 50_000_000L;
    private static final int EXPRESSION_WORK = 8_192;
    private static final int MAX_EVAL_DEPTH = 96;
    private static final ThreadLocal<Boolean> ACTIVE = new ThreadLocal<>();
    private static final ThreadLocal<Windows> WINDOWS = ThreadLocal.withInitial(Windows::new);
    static final LimitExceeded LIMIT = new LimitExceeded();

    public static boolean active() {
        return ACTIVE.get() != null;
    }

    static void enterPublished() {
        ACTIVE.set(Boolean.TRUE);
    }

    static void exitPublished() {
        ACTIVE.remove();
    }

    public interface Owner {
        /** Stable per-model-instance key. The window does not retain unloaded models. */
        Object publishedBudgetKey();
    }

    public enum Effect {
        PARTICLE(32, 192), SOUND(4, 16), SOUND_STOP(4, 16), DEFER(8, 64), SYNC(2, 8);

        final int perModel;
        final int global;

        Effect(int perModel, int global) {
            this.perModel = perModel;
            this.global = global;
        }
    }

    private static final class Window {
        private long start = Long.MIN_VALUE;
        private int work;
        private final int[] effects = new int[Effect.values().length];

        void advance(long now) {
            if (start != Long.MIN_VALUE && now - start < WINDOW_NANOS) {
                return;
            }
            start = now;
            work = 0;
            java.util.Arrays.fill(effects, 0);
        }
    }

    private static final class Windows {
        private final Window global = new Window();
        private final WeakHashMap<Object, Window> models = new WeakHashMap<>();
    }

    private final Window global;
    private final Window model;
    private final Object root;
    private int remaining = EXPRESSION_WORK;
    private int depth;

    /** Animation sound keyframes use the same admission limit as MoLang sound calls. */
    public static boolean claimSound(Object stableKey) {
        if (stableKey == null) return false;
        long now = System.nanoTime();
        Windows windows = WINDOWS.get();
        Window model = windows.models.computeIfAbsent(stableKey, ignored -> new Window());
        model.advance(now);
        windows.global.advance(now);
        int index = Effect.SOUND.ordinal();
        if (model.effects[index] >= Effect.SOUND.perModel || windows.global.effects[index] >= Effect.SOUND.global) {
            return false;
        }
        model.effects[index]++;
        windows.global.effects[index]++;
        return true;
    }

    PublishedExecution(Object root) {
        this.root = root;
        long now = System.nanoTime();
        Windows windows = WINDOWS.get();
        this.global = windows.global;
        Object key = root instanceof Owner owner ? owner.publishedBudgetKey() : root;
        // The render-thread bucket covers ownerless contexts and many simultaneous models.
        this.model = key == null ? new Window() : windows.models.computeIfAbsent(key, ignored -> new Window());
        this.global.advance(now);
        this.model.advance(now);
    }

    boolean isRoot(Object context) {
        return root == context;
    }

    void spend(int count) {
        if (count < 0 || count > remaining || count > 131_072 - model.work || count > 1_048_576 - global.work) {
            // Poison this expression even if an intermediate binding handles a failure.
            remaining = -1;
            throw LIMIT;
        }
        remaining -= count;
        model.work += count;
        global.work += count;
    }

    void enter() {
        spend(1);
        if (depth >= MAX_EVAL_DEPTH) {
            remaining = -1;
            throw LIMIT;
        }
        depth++;
    }

    void exit() {
        depth--;
    }

    int claim(Effect effect, int requested) {
        int index = effect.ordinal();
        int count = Math.min(requested, Math.min(effect.perModel - model.effects[index], effect.global - global.effects[index]));
        if (count <= 0) {
            return 0;
        }
        spend(count);
        model.effects[index] += count;
        global.effects[index] += count;
        return count;
    }

    public static final class LimitExceeded extends RuntimeException {
        private LimitExceeded() {
            super(null, null, false, false);
        }
    }
}
