package org.openysm.showcase.model;

import org.openysm.showcase.OpenYsmShowcase;

import java.util.LinkedHashMap;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.function.BooleanSupplier;

/**
 * Coalesce queued offers and replies by player. A reply can only arrive after its offer has
 * left this queue. A busy server can therefore keep one small pending job per live session
 * without dropping a player's only reply or retaining a sequence of old catalog snapshots.
 */
final class DirectoryWorkQueue {
    private final LinkedHashMap<UUID, Runnable> pending = new LinkedHashMap<>();
    private final Executor executor;
    private int workers;

    DirectoryWorkQueue(Executor executor) {
        this.executor = executor;
    }

    synchronized boolean submit(UUID id, BooleanSupplier current, Runnable work) {
        if (!current.getAsBoolean()) return false;
        pending.put(id, work);
        if (workers < 2) {
            workers++;
            try {
                executor.execute(this::drain);
            } catch (RuntimeException rejected) {
                workers--;
                pending.remove(id);
                throw rejected;
            }
        }
        return true;
    }

    synchronized void cancel(UUID id) {
        pending.remove(id);
    }

    synchronized void clear() {
        pending.clear();
    }

    synchronized int size() {
        return pending.size();
    }

    private void drain() {
        while (true) {
            Runnable work;
            synchronized (this) {
                var next = pending.pollFirstEntry();
                if (next == null) {
                    workers--;
                    return;
                }
                work = next.getValue();
            }
            try {
                work.run();
            } catch (RuntimeException failure) {
                OpenYsmShowcase.LOGGER.error("[YSM] Directory job failed", failure);
            }
        }
    }
}
