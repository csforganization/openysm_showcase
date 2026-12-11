package org.openysm.showcase.config;

import com.electronwill.nightconfig.core.CommentedConfig;
import net.neoforged.neoforge.common.ModConfigSpec;
import org.openysm.showcase.OpenYsmShowcase;

/** Checks platform defaults and that config correction never overwrites valid explicit choices. */
public final class CrowdConfigSmoke {
    private static final String BUDGET = "general.ShowcaseModelMemoryMB";
    private static final String ENABLED = "general.CrowdOptimization";

    public static void main(String[] args) {
        boolean actualAndroid = OpenYsmShowcase.isOnAndroid();
        check(GeneralConfig.modelLoadingBudgetBytes() == (actualAndroid ? 16 : 64) * 1_000_000L,
                "Budget fallback before config registration must use the runtime platform");
        verify(true, 16);
        verify(false, 64);
        System.out.println("Crowd config defaults passed: Android 16 MB/on, other platforms 64 MB/off; explicit settings preserved.");
    }

    private static void verify(boolean android, int budget) {
        var builder = new ModConfigSpec.Builder();
        GeneralConfig.defineGeneral(builder, android);
        var spec = builder.build();
        var fresh = CommentedConfig.inMemory();
        spec.correct(fresh);
        check(fresh.<Integer>get(BUDGET) == budget && fresh.<Boolean>get(ENABLED) == android,
                "Fresh defaults did not match the platform");

        var existing = CommentedConfig.inMemory();
        existing.set(BUDGET, 37);
        spec.correct(existing);
        check(existing.<Integer>get(BUDGET) == 37 && existing.<Boolean>get(ENABLED) == android,
                "Adding the missing switch overwrote a saved model budget");
        existing.set(ENABLED, !android);
        spec.correct(existing);
        check(existing.<Integer>get(BUDGET) == 37 && existing.<Boolean>get(ENABLED) != android,
                "A valid explicit choice was reset to a platform default");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
