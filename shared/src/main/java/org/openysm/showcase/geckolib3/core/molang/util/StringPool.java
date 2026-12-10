package org.openysm.showcase.geckolib3.core.molang.util;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public class StringPool {

    public static final int NONE = Integer.MIN_VALUE;

    private static final AtomicInteger COUNTER = new AtomicInteger(0);

    private static final ConcurrentHashMap<String, Integer> POOL = new ConcurrentHashMap<>();

    private static final ConcurrentHashMap<Integer, String> MAP = new ConcurrentHashMap<>();

    private static final ThreadLocal<Boolean> PUBLISHED = new ThreadLocal<>();
    private static final Object PUBLISHED_LOCK = new Object();
    private static final int MAX_PUBLISHED_NAMES = 65_536;
    private static final int MAX_PUBLISHED_CHARS = 4 * 1024 * 1024;
    private static int publishedNames;
    private static int publishedChars;

    public static final String EMPTY = "";

    public static final int EMPTY_ID = computeIfAbsent(EMPTY);

    /** Bound lifetime growth from published models while retaining the canonical IDs. */
    public static PublishedScope limitPublished() {
        boolean outermost = PUBLISHED.get() == null;
        if (outermost) PUBLISHED.set(Boolean.TRUE);
        return new PublishedScope(outermost);
    }

    /** Upper bound per decoded look and for the strings interned by published models in this JVM. */
    public static boolean fitsPublishedBudget(int names, long chars) {
        return names <= MAX_PUBLISHED_NAMES && chars <= MAX_PUBLISHED_CHARS;
    }

    public static int computeIfAbsent(String str) {
        return POOL.computeIfAbsent(str, k -> {
            if (PUBLISHED.get() != null) {
                synchronized (PUBLISHED_LOCK) {
                    if (!fitsPublishedBudget(publishedNames + 1, (long) publishedChars + k.length())) {
                        throw new IllegalStateException("Published MoLang string pool limit exceeded");
                    }
                    publishedNames++;
                    publishedChars += k.length();
                }
            }
            int name = COUNTER.incrementAndGet();
            MAP.put(name, k);
            return name;
        });
    }

    public record PublishedScope(boolean outermost) implements AutoCloseable {
        @Override
        public void close() {
            if (outermost) PUBLISHED.remove();
        }
    }

    public static int getName(String str) {
        return POOL.getOrDefault(str, NONE);
    }

    public static String getString(int name) {
        return MAP.getOrDefault(name, EMPTY);
    }
}