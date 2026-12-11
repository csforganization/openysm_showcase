package org.openysm.showcase.client;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Retry state for one catalog generation; never shared with a replacement catalog. */
final class DirectoryRetryPolicy {
    private static final long DELAY = TimeUnit.SECONDS.toNanos(5);
    private final Map<String, Long> retryAt = new HashMap<>();
    private final Set<String> overLimit = new HashSet<>();

    boolean allows(String model, long now) {
        if (overLimit.contains(model)) return false;
        Long deadline = retryAt.get(model);
        return deadline == null || now - deadline >= 0;
    }

    void failed(String model, long now, boolean decodeLimitExceeded) {
        if (decodeLimitExceeded) {
            retryAt.remove(model);
            overLimit.add(model);
        } else if (!overLimit.contains(model)) {
            retryAt.put(model, now + DELAY);
        }
    }

    void loaded(String model) {
        retryAt.remove(model);
    }
}
