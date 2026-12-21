package org.openysm.showcase.config;

import com.electronwill.nightconfig.core.io.WritingException;
import net.neoforged.neoforge.common.ModConfigSpec;
import org.openysm.showcase.OpenYsmShowcase;

public class GeneralConfig {
    private static ModConfigSpec clientSpec;

    public static ModConfigSpec.BooleanValue DISCLAIMER_SHOW;

    public static ModConfigSpec.BooleanValue PRINT_ANIMATION_ROULETTE_MSG;

    public static ModConfigSpec.BooleanValue DISABLE_SELF_MODEL;

    public static ModConfigSpec.BooleanValue DISABLE_OTHER_MODEL;

    public static ModConfigSpec.BooleanValue DISABLE_SELF_HANDS;

    public static ModConfigSpec.BooleanValue ENABLE_FIRST_PERSON_APPEARANCE;

    public static ModConfigSpec.BooleanValue HIDE_VANILLA_ELYTRA;

    public static ModConfigSpec.BooleanValue DISABLE_PROJECTILE_MODEL;

    public static ModConfigSpec.BooleanValue DISABLE_VEHICLE_MODEL;

    public static ModConfigSpec.BooleanValue DISABLE_EXTERNAL_FP_ANIM;

    public static ModConfigSpec.BooleanValue USE_COMPATIBILITY_RENDERER;

    private static final int DESKTOP_SHOWCASE_MODEL_MEMORY_MB = 64;
    private static final int ANDROID_SHOWCASE_MODEL_MEMORY_MB = 16;
    public static ModConfigSpec.IntValue SHOWCASE_MODEL_MEMORY_MB;
    public static ModConfigSpec.BooleanValue LOD_OPTIMIZATION;
    public static ModConfigSpec.EnumValue<LodStrength> LOD_STRENGTH;
    public static ModConfigSpec.BooleanValue LOD_CROWD_TRIGGER;
    public static ModConfigSpec.BooleanValue LOD_DISTANCE_TRIGGER;
    public static ModConfigSpec.BooleanValue LOD_FPS_TRIGGER;
    public static ModConfigSpec.IntValue LOD_CROWD_COUNT;
    public static ModConfigSpec.IntValue LOD_DISTANCE_BLOCKS;
    public static ModConfigSpec.IntValue LOD_MIN_FPS;

    public static ModConfigSpec.IntValue SHOWCASE_CACHE_EXPIRY_DAYS;

    public static long modelLoadingBudgetBytes() {
        var config = SHOWCASE_MODEL_MEMORY_MB;
        return (config == null ? defaultModelBudgetMb(OpenYsmShowcase.isOnAndroid()) : config.get()) * 1_000_000L;
    }

    private static int defaultModelBudgetMb(boolean android) {
        return android ? ANDROID_SHOWCASE_MODEL_MEMORY_MB : DESKTOP_SHOWCASE_MODEL_MEMORY_MB;
    }

    public static ModConfigSpec.DoubleValue SOUND_VOLUME;

    public static ModConfigSpec.BooleanValue SHOW_MODEL_ID_FIRST;

    public static ModConfigSpec.BooleanValue SOPHISTICATEDBACKPACK;

    public static ModConfigSpec.BooleanValue PARCOOL;


    public static ModConfigSpec.BooleanValue LAZY_MODEL_LOADING;

    public static ModConfigSpec.BooleanValue FORCE_CLIENT_MODE;

    public static ModConfigSpec.DoubleValue HANDSHAKE_TIMEOUT;

    public static ModConfigSpec.DoubleValue SEARCH_SUGGESTION_COUNT;

    public static ModConfigSpec.EnumValue<RouletteSettingsMode> ROULETTE_SETTINGS_MODE;

    public static ModConfigSpec.EnumValue<RouletteMode> ROULETTE_MODE;

    public static ModConfigSpec.BooleanValue BLUR_GUI;

    public static ModConfigSpec.EnumValue<TextureScreenMode> TEXTURE_SCREEN_MODE;

    public static ModConfigSpec.EnumValue<ModelInfoScreenMode> MODEL_INFO_SCREEN_MODE;

    public enum RouletteSettingsMode {
        MODERN,
        CLASSIC
    }

    public enum RouletteMode {
        MODERN,
        CLASSIC
    }

    public enum TextureScreenMode {
        MODERN,
        CLASSIC
    }

    public enum ModelInfoScreenMode {
        MODERN,
        CLASSIC
    }

    public static boolean effectiveModernRoulette() {
        if (ROULETTE_MODE == null || ROULETTE_SETTINGS_MODE == null) return false;
        return ROULETTE_MODE.get() == RouletteMode.MODERN && ROULETTE_SETTINGS_MODE.get() == RouletteSettingsMode.MODERN;
    }

    public static ModConfigSpec buildSpec() {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        defineGeneral(builder);
        ExtraPlayerRenderConfig.define(builder);
        LoadingStateConfig.define(builder);
        clientSpec = builder.build();
        return clientSpec;
    }

    public static void save() {
        clientSpec.save();
    }

    public static void acknowledgeDisclaimer() {
        if (!DISCLAIMER_SHOW.get()) return;
        DISCLAIMER_SHOW.set(false);
        try {
            save();
        } catch (WritingException failure) {
            DISCLAIMER_SHOW.set(true);
            throw failure;
        }
    }

    public static void defineGeneral(ModConfigSpec.Builder builder) {
        defineGeneral(builder, OpenYsmShowcase.isOnAndroid());
    }

    static void defineGeneral(ModConfigSpec.Builder builder, boolean android) {
        builder.push("general");
        builder.comment("Whether to display disclaimer GUI");
        DISCLAIMER_SHOW = builder.define("DisclaimerShow", true);
        builder.comment("Whether to print animation roulette play message");
        PRINT_ANIMATION_ROULETTE_MSG = builder.define("PrintAnimationRouletteMsg", false);
        builder.comment("Prevents rendering of self player's model");
        DISABLE_SELF_MODEL = builder.define("DisableSelfModel", false);
        builder.comment("Prevents rendering of other player's model");
        DISABLE_OTHER_MODEL = builder.define("DisableOtherModel", false);
        builder.comment("Prevents rendering of self player's hand");
        DISABLE_SELF_HANDS = builder.define("DisableSelfHands", false);
        builder.comment("Show authored held items and attack effects in your own first-person view.");
        ENABLE_FIRST_PERSON_APPEARANCE = builder.define("EnableFirstPersonAppearance", false);
        builder.comment("Hide equipped vanilla elytra on player appearances on this client, without affecting flight.");
        HIDE_VANILLA_ELYTRA = builder.define("HideVanillaElytra", false);
        builder.comment("Prevents rendering of projectile model");
        DISABLE_PROJECTILE_MODEL = builder.define("DisableProjectileModel", false);
        builder.comment("Prevents rendering of vehicle model");
        DISABLE_VEHICLE_MODEL = builder.define("DisableVehicleModel", false);
        builder.comment("Disable first person animation from other mods.");
        DISABLE_EXTERNAL_FP_ANIM = builder.define("DisableExternalFirstPersonAnim", false);
        builder.comment("If rendering errors occur, try turning on this.");
        USE_COMPATIBILITY_RENDERER = builder.define("UseCompatibilityRenderer", false);
        builder.comment("Test renderer.");
        LAZY_MODEL_LOADING = builder.define("LazyModelLoading", true);
        builder.comment("Always use client-only mode");
        FORCE_CLIENT_MODE = builder.define("ForceClientMode", false);
        builder.comment("Seconds to wait for the server to answer the handshake.");
        HANDSHAKE_TIMEOUT = builder.defineInRange("HandshakeTimeout", 5.0d, 1.0d, 60.0d);
        builder.comment("Maximum entries shown at search list.");
        SEARCH_SUGGESTION_COUNT = builder.defineInRange("SearchSuggestionCount", 8.0d, 1.0d, 30.0d);
        ROULETTE_SETTINGS_MODE = builder.defineEnum("RouletteSettingsMode", RouletteSettingsMode.MODERN);
        ROULETTE_MODE = builder.defineEnum("RouletteMode", RouletteMode.CLASSIC);
        BLUR_GUI = builder.define("BlurGui", true);
        TEXTURE_SCREEN_MODE = builder.defineEnum("TextureScreenMode", TextureScreenMode.MODERN);
        MODEL_INFO_SCREEN_MODE = builder.defineEnum("ModelInfoScreenMode", ModelInfoScreenMode.MODERN);
        builder.comment("Loading budget for concurrently loaded Showcase player and maid models, in MB. "
                + "Counts compressed model packages. Visible models are kept loaded; additional models wait when the budget is full.");
        SHOWCASE_MODEL_MEMORY_MB = builder.defineInRange("ShowcaseModelMemoryMB", defaultModelBudgetMb(android), 1, 4096);
        builder.comment("Allow adaptive LOD for other world bodies. Does not affect the local player or previews.");
        LOD_OPTIMIZATION = builder.define("LodOptimization", android);
        builder.comment("Maximum simplification: QUALITY (original gentle reduction) through EXTREME (most aggressive).");
        LOD_STRENGTH = builder.defineEnum("LodStrength", LodStrength.EXTREME);
        LOD_CROWD_TRIGGER = builder.define("LodCrowdTrigger", true);
        LOD_DISTANCE_TRIGGER = builder.define("LodDistanceTrigger", true);
        LOD_FPS_TRIGGER = builder.define("LodFpsTrigger", true);
        builder.comment("Visible custom bodies needed for Quality. Each additional three increase simplification by one level.");
        LOD_CROWD_COUNT = builder.defineInRange("LodCrowdCount", android ? 3 : 8, 2, 128);
        builder.comment("Distance LOD starts here. Crowd and low FPS can still simplify nearer models.");
        LOD_DISTANCE_BLOCKS = builder.defineInRange("LodDistanceBlocks", android ? 6 : 8, 2, 256);
        builder.comment("Sustained frame rate below which FPS LOD starts.");
        LOD_MIN_FPS = builder.defineInRange("LodMinFps", 48, 10, 240);
        builder.comment("Remove encrypted model bodies after this many days without being viewed. Set to 0 to keep them permanently.");
        SHOWCASE_CACHE_EXPIRY_DAYS = builder.defineInRange("ShowcaseCacheExpiryDays", 14, 0, Integer.MAX_VALUE);
        builder.comment("The amount of volume when the animation is played.");
        SOUND_VOLUME = builder.defineInRange("SoundVolume", 100.0d, 0.0d, 100.0d);
        builder.comment("Whether to display model ID first in the model selection screen, instead of the model name filled in by the model author.");
        SHOW_MODEL_ID_FIRST = builder.define("ShowModelIdFirst", false);
        builder.pop();
        builder.push("Integration");
        SOPHISTICATEDBACKPACK = builder.define("SophisticatedBackpack", true);
        PARCOOL = builder.define("Parcool", true);
        builder.pop();
    }
}
