package org.openysm.showcase.publication;

/** Client-side sizing and eviction rules for decoded Showcase look bodies. */
public final class ShowcaseModelMemoryPolicy {
    private ShowcaseModelMemoryPolicy() {}

    /** Charge the authenticated, unpacked package size to the budget; this is not a heap measurement. */
    public static long estimatedBytes(int uncompressedBytes) {
        return Math.max(0L, uncompressedBytes);
    }

    public static boolean fits(long usedBytes, long additionalBytes, long budgetBytes) {
        return usedBytes >= 0 && additionalBytes >= 0 && budgetBytes >= 0
                && additionalBytes <= budgetBytes && usedBytes <= budgetBytes - additionalBytes;
    }

    /** A visible body, or one held for replacement cutover, must not be detached to admit a neighbor. */
    public static boolean canEvict(boolean visible, boolean displayedReplacement, boolean idle) {
        return !displayedReplacement && (idle || !visible);
    }
}
