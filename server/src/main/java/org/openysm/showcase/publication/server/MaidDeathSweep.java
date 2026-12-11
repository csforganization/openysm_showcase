package org.openysm.showcase.publication.server;

import org.openysm.showcase.publication.server.ShowcaseSavedLooks.MaidDeath;

import java.util.ArrayDeque;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** Server-thread cursor; unsuccessful records are retried only on the next scan. */
final class MaidDeathSweep {
    private static final int MAX_PER_TICK = 4;
    private static final long SCAN_INTERVAL = TimeUnit.MINUTES.toNanos(1);
    private final ArrayDeque<MaidDeath> pending = new ArrayDeque<>();
    private long nextScan;
    private boolean scanned;

    private int activeDays;

    void tick(long now, int days, Supplier<List<MaidDeath>> collect, Consumer<MaidDeath> expire) {
        if (days != activeDays) {
            pending.clear();
            scanned = false;
            activeDays = days;
        }
        if (days <= 0) return;
        if (pending.isEmpty()) {
            if (scanned && now - nextScan < 0) return;
            scanned = true;
            nextScan = now + SCAN_INTERVAL;
            pending.addAll(collect.get());
        }
        for (int i = 0; i < MAX_PER_TICK && !pending.isEmpty(); i++) expire.accept(pending.removeFirst());
    }
}
