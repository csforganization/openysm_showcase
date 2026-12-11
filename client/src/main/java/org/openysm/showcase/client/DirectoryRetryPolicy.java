package org.openysm.showcase.client;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Retry state for one catalog generation; never shared with a replacement catalog. */
final class DirectoryRetryPolicy {
    private static final long DELAY = TimeUnit.SECONDS.toNanos(5);
    private final LinkedHashMap<String, Long> retryAt = new LinkedHashMap<>();
    private final Set<String> overLimit = new HashSet<>();

    boolean allows(String model, long now) {
        if (overLimit.contains(model)) return false;
        Long deadline = retryAt.get(model);
        return deadline == null || now - deadline >= 0;
    }

    void failed(String model, long now, boolean decodeLimitExceeded) {
        discardElapsed(now);
        if (decodeLimitExceeded) {
            retryAt.remove(model);
            overLimit.add(model);
        } else if (!overLimit.contains(model)) {
            // All deadlines have the same delay; an updated deadline belongs at the end.
            retryAt.putLast(model, now + DELAY);
        }
    }

    private void discardElapsed(long now) {
        while (!retryAt.isEmpty() && now - retryAt.firstEntry().getValue() >= 0) retryAt.pollFirstEntry();
    }

    void loaded(String model) {
        retryAt.remove(model);
    }
}
