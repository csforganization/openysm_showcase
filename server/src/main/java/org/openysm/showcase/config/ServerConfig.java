package org.openysm.showcase.config;

import org.openysm.showcase.publication.LookProtocol;
import com.google.common.collect.Lists;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.util.List;
import static org.openysm.showcase.publication.LookProtocol.*;

public class ServerConfig {

    public static ModConfigSpec.IntValue THREAD_COUNT;

    public static ModConfigSpec.IntValue BANDWIDTH_LIMIT;

    public static ModConfigSpec.IntValue PLAYER_SYNC_TIMEOUT;

    public static ModConfigSpec.BooleanValue LOW_BANDWIDTH_USAGE;

    public static ModConfigSpec.BooleanValue CAN_SWITCH_MODEL;

    public static ModConfigSpec.ConfigValue<String> DEFAULT_MODEL_ID;

    public static ModConfigSpec.ConfigValue<String> DEFAULT_MODEL_TEXTURE;

    public static ModConfigSpec.IntValue ACCEPT_SOUND_FX;

    public static ModConfigSpec.ConfigValue<List<String>> CLIENT_NOT_DISPLAY_MODELS;

    private static final String UPLOAD_KEY = "MaxUploadMB";
    private static final String UPLOAD_COMMENT = "Maximum uploaded model package size in MB (1 MB = 1048576 bytes, 0 disables the file size limit)";
    private static ModConfigSpec showcaseSpec;
    private static ModConfigSpec.EnumValue<Mode> showcaseDefaultMode;
    private static ModConfigSpec.EnumValue<Mode> showcaseDefaultMaidMode;
    private static ModConfigSpec.EnumValue<Mode> showcaseDefaultBotMode;
    private static ModConfigSpec.BooleanValue showcaseUploads;
    private static ModConfigSpec.BooleanValue showcasePersistActions;
    private static ModConfigSpec.DoubleValue showcaseUploadMb;
    private static ModConfigSpec.IntValue showcaseUploadsGlobal;
    private static ModConfigSpec.IntValue showcaseUploadWindow;
    private static ModConfigSpec.IntValue showcasePullsPerClient;
    private static ModConfigSpec.IntValue showcasePullsGlobal;
    private static ModConfigSpec.IntValue showcasePublicLookExpiryDays;
    private static ModConfigSpec.IntValue showcaseMaidDeathLookExpiryDays;

    public static ModConfigSpec buildSpec() {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        defineOptions(builder);
        builder.push("showcase");
        showcaseDefaultMode = builder.comment("Initial appearance mode for players without a saved choice (VANILLA, LOCAL, PUBLIC)")
                .defineEnum("DefaultAppearanceMode", Mode.LOCAL);
        showcaseDefaultMaidMode = builder.comment("Initial appearance mode for Touhou maids without a saved choice")
                .defineEnum("DefaultMaidAppearanceMode", Mode.VANILLA);
        showcaseDefaultBotMode = builder.comment("Initial appearance mode for Carpet fake players without a saved choice")
                .defineEnum("DefaultBotAppearanceMode", Mode.PUBLIC);
        showcaseUploads = builder.comment("Allow players to upload new public model packages")
                .define("AllowUploads", DEFAULT_LIMITS.uploads());
        showcasePersistActions = builder.comment("Save and sync model animation state and configuration")
                .define("PersistAnimationState", DEFAULT_LIMITS.persistActions());
        showcaseUploadMb = builder.comment(UPLOAD_COMMENT).defineInRange(UPLOAD_KEY,
                (double) DEFAULT_LIMITS.maxUploadBytes() / BYTES_PER_MB, 0.0, MAX_UPLOAD_MB);
        showcaseUploadsGlobal = builder.comment("Maximum simultaneous uploads across the server")
                .defineInRange("UploadsGlobal", DEFAULT_LIMITS.uploadsGlobal(), 1, MAX_UPLOADS_GLOBAL);
        showcaseUploadWindow = builder.comment("Maximum chunks granted per upload window")
                .defineInRange("UploadWindow", DEFAULT_LIMITS.uploadWindow(), 1, MAX_UPLOAD_WINDOW);
        showcasePullsPerClient = builder.comment("Maximum simultaneous downloads per player")
                .defineInRange("PullsPerClient", DEFAULT_LIMITS.pullsPerClient(), 1, MAX_PULLS_PER_CLIENT);
        showcasePullsGlobal = builder.comment("Maximum simultaneous downloads across the server")
                .defineInRange("PullsGlobal", DEFAULT_LIMITS.pullsGlobal(), 1, MAX_PULLS_GLOBAL);
        showcasePublicLookExpiryDays = builder.comment("Revoke a saved public player appearance after this many days without login; 0 keeps it permanently")
                .defineInRange("PublicLookExpiryDays", DEFAULT_PUBLIC_LOOK_EXPIRY_DAYS, 0, MAX_PUBLIC_LOOK_EXPIRY_DAYS);
        showcaseMaidDeathLookExpiryDays = builder.comment("Keep a dead maid's saved public appearance for this many real-world days; 0 keeps it permanently")
                .defineInRange("MaidDeathLookExpiryDays", DEFAULT_MAID_DEATH_LOOK_EXPIRY_DAYS, 0, MAX_MAID_DEATH_LOOK_EXPIRY_DAYS);
        builder.pop();
        showcaseSpec = builder.build();
        return showcaseSpec;
    }

    public static LookProtocol.Limits getShowcaseLimits() {
        if (showcaseSpec == null || !showcaseSpec.isLoaded()) return DEFAULT_LIMITS;
        double mb = showcaseUploadMb.get();
        int bytes = mb == 0 ? 0 : Math.max(1, (int) Math.round(mb * BYTES_PER_MB));
        return new LookProtocol.Limits(showcaseUploads.get(), bytes, showcaseUploadsGlobal.get(),
                showcaseUploadWindow.get(), showcasePullsPerClient.get(), showcasePullsGlobal.get(), showcasePersistActions.get());
    }

    public static int getPublicLookExpiryDays() {
        return showcaseSpec == null || !showcaseSpec.isLoaded() ? DEFAULT_PUBLIC_LOOK_EXPIRY_DAYS
                : showcasePublicLookExpiryDays.get();
    }

    public static int getMaidDeathLookExpiryDays() {
        return showcaseSpec == null || !showcaseSpec.isLoaded() ? DEFAULT_MAID_DEATH_LOOK_EXPIRY_DAYS
                : showcaseMaidDeathLookExpiryDays.get();
    }

    public static Mode getShowcaseDefaultMode() {
        return showcaseSpec == null || !showcaseSpec.isLoaded() ? Mode.LOCAL : showcaseDefaultMode.get();
    }

    public static Mode getShowcaseDefaultMaidMode() {
        return showcaseSpec == null || !showcaseSpec.isLoaded() ? Mode.VANILLA : showcaseDefaultMaidMode.get();
    }

    public static Mode getShowcaseDefaultBotMode() {
        return showcaseSpec == null || !showcaseSpec.isLoaded() ? Mode.PUBLIC : showcaseDefaultBotMode.get();
    }

    public static void saveShowcaseSettings(LookProtocol.Limits limits, Mode defaultMode, Mode defaultMaidMode, Mode defaultBotMode,
                                            int publicLookExpiryDays, int maidDeathLookExpiryDays) {
        if (!limits.valid() || defaultMode == null || defaultMaidMode == null || defaultBotMode == null
                || !LookProtocol.validPublicLookExpiry(publicLookExpiryDays)
                || !LookProtocol.validMaidDeathLookExpiry(maidDeathLookExpiryDays)
                || showcaseSpec == null || !showcaseSpec.isLoaded()) {
            throw new IllegalStateException("Invalid Showcase settings or server config unavailable");
        }
        LookProtocol.Limits previous = getShowcaseLimits();
        Mode previousMode = getShowcaseDefaultMode();
        Mode previousMaidMode = getShowcaseDefaultMaidMode();
        Mode previousBotMode = getShowcaseDefaultBotMode();
        int previousExpiry = getPublicLookExpiryDays();
        int previousMaidExpiry = getMaidDeathLookExpiryDays();
        double previousMb = showcaseUploadMb.get();
        try {
            setShowcaseSettings(limits, (double) limits.maxUploadBytes() / BYTES_PER_MB, defaultMode,
                    defaultMaidMode, defaultBotMode, publicLookExpiryDays, maidDeathLookExpiryDays);
            showcaseSpec.save();
        } catch (RuntimeException failure) {
            try {
                setShowcaseSettings(previous, previousMb, previousMode, previousMaidMode, previousBotMode, previousExpiry, previousMaidExpiry);
            } catch (RuntimeException rollbackFailure) {
                failure.addSuppressed(rollbackFailure);
            }
            throw failure;
        }
    }

    private static void setShowcaseSettings(LookProtocol.Limits limits, double uploadMb, Mode defaultMode,
                                             Mode defaultMaidMode, Mode defaultBotMode, int publicLookExpiryDays, int maidDeathLookExpiryDays) {
        showcaseDefaultMode.set(defaultMode);
        showcaseDefaultMaidMode.set(defaultMaidMode);
        showcaseDefaultBotMode.set(defaultBotMode);
        showcaseUploads.set(limits.uploads());
        showcaseUploadMb.set(uploadMb);
        showcaseUploadsGlobal.set(limits.uploadsGlobal());
        showcaseUploadWindow.set(limits.uploadWindow());
        showcasePullsPerClient.set(limits.pullsPerClient());
        showcasePullsGlobal.set(limits.pullsGlobal());
        showcasePersistActions.set(limits.persistActions());
        showcasePublicLookExpiryDays.set(publicLookExpiryDays);
        showcaseMaidDeathLookExpiryDays.set(maidDeathLookExpiryDays);
    }

    private static void defineOptions(ModConfigSpec.Builder builder) {
        builder.comment("The default model ID when a player first enters the game");
        DEFAULT_MODEL_ID = builder.define("DefaultModelId", "default");
        builder.comment("The default model texture when a player first enters the game");
        DEFAULT_MODEL_TEXTURE = builder.define("DefaultModelTexture", "default");
        builder.comment("Whether or not players are allowed to switch models");
        CAN_SWITCH_MODEL = builder.define("CanSwitchModel", true);
        builder.comment("Models that are not displayed on the client model selection screen");
        builder.comment("Example: [\"default\", \"misc_3_default_boy\", \"misc_1_alex\", \"misc_2_steve\", \"wine_fox_1_taisho_maid\", \"wine_fox_7_jk\"]");
        CLIENT_NOT_DISPLAY_MODELS = builder.define("ClientNotDisplayModels", Lists.newArrayList());
        builder.push("server_scheduler");
        builder.comment("Concurrent level for processing models. Value 0 means AUTO.");
        THREAD_COUNT = builder.defineInRange("ThreadCount", 0, 0, Math.max(2, Runtime.getRuntime().availableProcessors() - 1));
        builder.comment("Outbound bandwidth for public appearance bodies, in Mbps. Directory models use separate transfer controls.");
        BANDWIDTH_LIMIT = builder.defineInRange("BandwidthLimit", 5, 1, 999);
        builder.comment("Timeout for players to respond to synchronization. Value not greater than 10 means AUTO.(In seconds)");
        PLAYER_SYNC_TIMEOUT = builder.defineInRange("PlayerSyncTimeout", 0, 0, 120);
        builder.comment("Suppress network synchronization of partial features to reduce bandwidth usage");
        builder.comment("Only effective when there are tons of players");
        LOW_BANDWIDTH_USAGE = builder.define("LowBandwidthUsage", false);
        builder.comment("Skip sound effect processing to reduce server bandwidth and client memory usage");
        builder.comment("0: Accept all sounds (Default)");
        builder.comment("1: Accept short sounds only (Shorter than 4s and smaller than 40KB)");
        builder.comment("2: Reject all sounds (Not recommended)");
        builder.comment("Note: Takes effect after model reloading. Increasing this option does not cause model resynchronization, whereas decreasing it does.");
        ACCEPT_SOUND_FX = builder.defineInRange("AcceptSoundFX", 0, 0, 2);
        builder.pop();
    }
}
