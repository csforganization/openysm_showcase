package org.openysm.showcase.config;

import com.electronwill.nightconfig.core.CommentedConfig;
import net.neoforged.neoforge.common.ModConfigSpec;
import org.openysm.showcase.OpenYsmShowcase;

/** Checks platform defaults, retired keys, and preservation of valid explicit choices. */
public final class CrowdConfigSmoke {
    private static final String BUDGET = "general.ShowcaseModelMemoryMB";
    private static final String ENABLED = "general.LodOptimization";
    private static final String RETIRED_ANIMATION = "general.LodAnimation";
    private static final String[] EFFECTS_AND_TRIGGERS = {"general.LodGeometry",
            "general.LodCrowdTrigger", "general.LodDistanceTrigger", "general.LodFpsTrigger"};
    private static final String[] THRESHOLDS = {"general.LodCrowdCount", "general.LodDistanceBlocks", "general.LodMinFps"};
    private static final int[] DEFAULT_THRESHOLDS = {8, 20, 30};
    private static final int[] NONDEFAULT_THRESHOLDS = {12, 48, 42};

    public static void main(String[] args) {
        boolean actualAndroid = OpenYsmShowcase.isOnAndroid();
        check(GeneralConfig.modelLoadingBudgetBytes() == (actualAndroid ? 16 : 64) * 1_000_000L,
                "Budget fallback before config registration must use the runtime platform");
        verify(true, 16);
        verify(false, 64);
        System.out.println("Crowd config passed: Android 16 MB/on, other platforms 64 MB/off; animation LOD retired and explicit settings preserved.");
    }

    private static void verify(boolean android, int budget) {
        var builder = new ModConfigSpec.Builder();
        GeneralConfig.defineGeneral(builder, android);
        var spec = builder.build();
        var fresh = CommentedConfig.inMemory();
        spec.correct(fresh);
        check(!fresh.contains(RETIRED_ANIMATION), "Fresh config must not define animation LOD");
        check(fresh.<Integer>get(BUDGET) == budget && fresh.<Boolean>get(ENABLED) == android,
                "Fresh defaults did not match the platform");
        for (String key : EFFECTS_AND_TRIGGERS) check(fresh.<Boolean>get(key), key + " must default on");
        for (int i = 0; i < THRESHOLDS.length; i++) {
            check(fresh.<Integer>get(THRESHOLDS[i]) == DEFAULT_THRESHOLDS[i], "Missing default for " + THRESHOLDS[i]);
        }

        var existing = CommentedConfig.inMemory();
        existing.set(BUDGET, 37);
        spec.correct(existing);
        check(existing.<Integer>get(BUDGET) == 37 && existing.<Boolean>get(ENABLED) == android,
                "Adding the missing switch overwrote a saved model budget");
        for (String key : EFFECTS_AND_TRIGGERS) existing.set(key, false);
        for (int i = 0; i < THRESHOLDS.length; i++) existing.set(THRESHOLDS[i], NONDEFAULT_THRESHOLDS[i]);
        for (boolean enabled : new boolean[]{!android, android}) {
            existing.set(ENABLED, enabled);
            existing.set(RETIRED_ANIMATION, enabled);
            spec.correct(existing);
            check(!existing.contains(RETIRED_ANIMATION), "Config correction must drop the retired animation LOD key");
            check(existing.<Integer>get(BUDGET) == 37 && existing.<Boolean>get(ENABLED) == enabled,
                    "A valid explicit choice was reset to a platform default");
            for (String key : EFFECTS_AND_TRIGGERS) check(!existing.<Boolean>get(key), "Lost explicit " + key);
            for (int i = 0; i < THRESHOLDS.length; i++) {
                check(existing.<Integer>get(THRESHOLDS[i]) == NONDEFAULT_THRESHOLDS[i], "Lost custom " + THRESHOLDS[i]);
            }
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
