package org.openysm.showcase.config;

import org.openysm.showcase.publication.LookProtocol;
import com.google.common.collect.Lists;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.util.List;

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

    private static final int MIB = 1024 * 1024;
    private static final LookProtocol.Limits SHOWCASE_DEFAULTS =
            new LookProtocol.Limits(false, 8 * MIB, 32 * MIB, 4, 4, 2, 16);
    private static ModConfigSpec showcaseSpec;
    private static ModConfigSpec.BooleanValue showcaseUploads;
    private static ModConfigSpec.IntValue showcaseMaxPacked;
    private static ModConfigSpec.IntValue showcaseMaxUnpacked;
    private static ModConfigSpec.IntValue showcaseUploadsGlobal;
    private static ModConfigSpec.IntValue showcaseUploadWindow;
    private static ModConfigSpec.IntValue showcasePullsPerClient;
    private static ModConfigSpec.IntValue showcasePullsGlobal;

    public static ModConfigSpec buildSpec() {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        defineOptions(builder);
        defineShowcase(builder);
        showcaseSpec = builder.build();
        return showcaseSpec;
    }

    public static LookProtocol.Limits getShowcaseLimits() {
        if (showcaseSpec == null || !showcaseSpec.isLoaded()) {
            return SHOWCASE_DEFAULTS;
        }
        int unpacked = showcaseMaxUnpacked.get();
        return new LookProtocol.Limits(showcaseUploads.get(), Math.min(showcaseMaxPacked.get(), unpacked), unpacked,
                showcaseUploadsGlobal.get(), showcaseUploadWindow.get(), showcasePullsPerClient.get(), showcasePullsGlobal.get());
    }

    /** Update all values in the registered spec and save once, with rollback on failure. */
    public static void saveShowcaseLimits(LookProtocol.Limits limits) {
        if (!limits.valid() || showcaseSpec == null || !showcaseSpec.isLoaded()) {
            throw new IllegalStateException("Invalid limits or server config unavailable");
        }
        var previous = new LookProtocol.Limits(showcaseUploads.get(), showcaseMaxPacked.get(), showcaseMaxUnpacked.get(),
                showcaseUploadsGlobal.get(), showcaseUploadWindow.get(), showcasePullsPerClient.get(), showcasePullsGlobal.get());
        try {
            setShowcaseLimits(limits);
            showcaseSpec.save();
        } catch (RuntimeException failure) {
            try {
                setShowcaseLimits(previous);
            } catch (RuntimeException rollbackFailure) {
                failure.addSuppressed(rollbackFailure);
            }
            throw failure;
        }
    }

    private static void setShowcaseLimits(LookProtocol.Limits limits) {
        showcaseUploads.set(limits.uploads());
        showcaseMaxPacked.set(limits.maxPacked());
        showcaseMaxUnpacked.set(limits.maxUnpacked());
        showcaseUploadsGlobal.set(limits.uploadsGlobal());
        showcaseUploadWindow.set(limits.uploadWindow());
        showcasePullsPerClient.set(limits.pullsPerClient());
        showcasePullsGlobal.set(limits.pullsGlobal());
    }

    private static void defineShowcase(ModConfigSpec.Builder builder) {
        builder.push("showcase");
        showcaseUploads = builder.comment("Allow players to publish their own render packages")
                .define("AllowUploads", SHOWCASE_DEFAULTS.uploads());
        showcaseMaxPacked = builder.comment("Maximum compressed package size in bytes")
                .defineInRange("MaxPackedBytes", SHOWCASE_DEFAULTS.maxPacked(), 64 * 1024, LookProtocol.MAX_PACKED);
        showcaseMaxUnpacked = builder.comment("Maximum unpacked package size in bytes")
                .defineInRange("MaxUnpackedBytes", SHOWCASE_DEFAULTS.maxUnpacked(), 64 * 1024, LookProtocol.MAX_UNPACKED);
        showcaseUploadsGlobal = builder.defineInRange("UploadsGlobal", SHOWCASE_DEFAULTS.uploadsGlobal(), 1, 32);
        showcaseUploadWindow = builder.defineInRange("UploadWindow", SHOWCASE_DEFAULTS.uploadWindow(), 1, 8);
        showcasePullsPerClient = builder.defineInRange("PullsPerClient", SHOWCASE_DEFAULTS.pullsPerClient(), 1, 8);
        showcasePullsGlobal = builder.defineInRange("PullsGlobal", SHOWCASE_DEFAULTS.pullsGlobal(), 1, 64);
        builder.pop();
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
        builder.comment("Bandwidth limitation during distributing models to players.(In Mbps)");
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