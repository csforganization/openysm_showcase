package org.openysm.showcase.config;

/** Maximum simplification of the world body; level zero always uses the original mesh. */
public enum LodStrength {
    QUALITY(100), LOW(65), MEDIUM(42), HIGH(24), EXTREME(12);

    private static final LodStrength[] LEVELS = values();
    public final int meshPercent;

    LodStrength(int meshPercent) { this.meshPercent = meshPercent; }

    public int level() { return ordinal() + 1; }

    public static LodStrength forLevel(int level) { return LEVELS[level - 1]; }
}
