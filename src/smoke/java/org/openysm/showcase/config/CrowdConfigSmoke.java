package org.openysm.showcase.config;

import com.electronwill.nightconfig.core.CommentedConfig;
import net.neoforged.neoforge.common.ModConfigSpec;
import org.openysm.showcase.OpenYsmShowcase;

/** Checks platform defaults, retired keys, and preservation of valid explicit choices. */
public final class CrowdConfigSmoke {
    private static final String BUDGET = "general.ShowcaseModelMemoryMB";
    private static final String ENABLED = "general.LodOptimization";
    private static final String RETIRED_ANIMATION = "general.LodAnimation";
    private static final String RETIRED_GEOMETRY = "general.LodGeometry";
    private static final String STRENGTH = "general.LodStrength";
    private static final String[] TRIGGERS = {"general.LodCrowdTrigger", "general.LodDistanceTrigger", "general.LodFpsTrigger"};
    private static final String[] THRESHOLDS = {"general.LodCrowdCount", "general.LodDistanceBlocks", "general.LodMinFps"};
    private static final int[] NONDEFAULT_THRESHOLDS = {12, 48, 42};

    public static void main(String[] args) {
        boolean actualAndroid = OpenYsmShowcase.isOnAndroid();
        check(GeneralConfig.modelLoadingBudgetBytes() == (actualAndroid ? 16 : 64) * 1_000_000L,
                "Budget fallback before config registration must use the runtime platform");
        verify(true, 16);
        verify(false, 64);
        System.out.println("LOD config passed: Android on/Extreme/2, desktop off/Quality/20; five levels, retired keys and user thresholds.");
    }

    private static void verify(boolean android, int budget) {
        var builder = new ModConfigSpec.Builder();
        GeneralConfig.defineGeneral(builder, android);
        var spec = builder.build();
        var fresh = CommentedConfig.inMemory();
        spec.correct(fresh);
        check(!fresh.contains(RETIRED_ANIMATION) && !fresh.contains(RETIRED_GEOMETRY), "Fresh config includes a retired key");
        check(fresh.get(STRENGTH).toString().equals(android ? "EXTREME" : "QUALITY"), "Wrong default strength");
        check(fresh.<Integer>get(BUDGET) == budget && fresh.<Boolean>get(ENABLED) == android,
                "Fresh defaults did not match the platform");
        for (String key : TRIGGERS) check(fresh.<Boolean>get(key), key + " must default on");
        int[] defaults = {8, android ? 2 : 20, 30};
        for (int i = 0; i < THRESHOLDS.length; i++) {
            check(fresh.<Integer>get(THRESHOLDS[i]) == defaults[i], "Missing default for " + THRESHOLDS[i]);
        }

        var existing = CommentedConfig.inMemory();
        existing.set(BUDGET, 37);
        spec.correct(existing);
        check(existing.<Integer>get(BUDGET) == 37 && existing.<Boolean>get(ENABLED) == android,
                "Adding the missing switch overwrote a saved model budget");
        for (String key : TRIGGERS) existing.set(key, false);
        for (LodStrength strength : LodStrength.values()) {
            existing.set(STRENGTH, strength.name());
            existing.set(THRESHOLDS[1], 2);
            spec.correct(existing);
            check(existing.get(STRENGTH).toString().equals(strength.name()) && existing.<Integer>get(THRESHOLDS[1]) == 2,
                    "Valid strength or 2-block minimum was overwritten");
        }
        existing.set(STRENGTH, "INVALID");
        spec.correct(existing);
        check(existing.get(STRENGTH).toString().equals(fresh.get(STRENGTH).toString()), "Invalid tier not corrected");
        for (int i = 0; i < THRESHOLDS.length; i++) existing.set(THRESHOLDS[i], NONDEFAULT_THRESHOLDS[i]);
        for (boolean enabled : new boolean[]{!android, android}) {
            existing.set(ENABLED, enabled);
            existing.set(RETIRED_ANIMATION, enabled);
            existing.set(RETIRED_GEOMETRY, !enabled);
            spec.correct(existing);
            check(!existing.contains(RETIRED_ANIMATION) && !existing.contains(RETIRED_GEOMETRY), "Retired key survived correction");
            check(existing.<Integer>get(BUDGET) == 37 && existing.<Boolean>get(ENABLED) == enabled,
                    "A valid explicit choice was reset to a platform default");
            for (String key : TRIGGERS) check(!existing.<Boolean>get(key), "Lost explicit " + key);
            for (int i = 0; i < THRESHOLDS.length; i++) {
                check(existing.<Integer>get(THRESHOLDS[i]) == NONDEFAULT_THRESHOLDS[i], "Lost custom " + THRESHOLDS[i]);
            }
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
