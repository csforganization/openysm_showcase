package org.openysm.showcase.config;

import com.electronwill.nightconfig.core.CommentedConfig;
import com.electronwill.nightconfig.toml.TomlParser;
import com.electronwill.nightconfig.toml.TomlWriter;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.publication.LookProtocol;
import com.google.common.collect.Lists;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static org.openysm.showcase.publication.LookProtocol.BYTES_PER_MB;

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

    private static final double DEFAULT_UPLOAD_MB = 8;
    private static final String UPLOAD_KEY = "MaxUploadMB";
    private static final String UPLOAD_COMMENT = "Maximum uploaded model package size in MB (1 MB = 1048576 bytes)";
    private static ModConfigSpec showcaseSpec;
    private static ModConfigSpec.BooleanValue showcaseUploads;
    private static ModConfigSpec.DoubleValue showcaseUploadMb;

    public static ModConfigSpec buildSpec() {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        defineOptions(builder);
        builder.push("showcase");
        showcaseUploads = builder.comment("Allow players to upload new public model packages")
                .define("AllowUploads", true);
        showcaseUploadMb = builder.comment(UPLOAD_COMMENT).defineInRange(UPLOAD_KEY, DEFAULT_UPLOAD_MB,
                (double) LookProtocol.MIN_PACKED / BYTES_PER_MB, (double) LookProtocol.MAX_PACKED / BYTES_PER_MB);
        builder.pop();
        showcaseSpec = builder.build();
        return showcaseSpec;
    }

    public static boolean allowShowcaseUploads() {
        return showcaseSpec == null || !showcaseSpec.isLoaded() || showcaseUploads.get();
    }

    public static LookProtocol.Limits getShowcaseLimits() {
        double mb = showcaseSpec != null && showcaseSpec.isLoaded() ? showcaseUploadMb.get() : DEFAULT_UPLOAD_MB;
        return new LookProtocol.Limits((int) Math.round(mb * BYTES_PER_MB));
    }

    public static void saveShowcaseLimits(LookProtocol.Limits limits) {
        if (!limits.valid() || showcaseSpec == null || !showcaseSpec.isLoaded()) {
            throw new IllegalStateException("Invalid upload size or server config unavailable");
        }
        double previous = showcaseUploadMb.get();
        try {
            showcaseUploadMb.set((double) limits.maxPacked() / BYTES_PER_MB);
            showcaseSpec.save();
        } catch (RuntimeException failure) {
            try {
                showcaseUploadMb.set(previous);
            } catch (RuntimeException rollbackFailure) {
                failure.addSuppressed(rollbackFailure);
            }
            throw failure;
        }
    }

    /** Run before config loading removes obsolete fields. The source may be a default template. */
    public static void migrateUploadSize(Path source, Path destination) {
        if (!Files.isRegularFile(source, NOFOLLOW_LINKS)) return;
        try {
            CommentedConfig config;
            try (var input = Files.newBufferedReader(source)) {
                config = new TomlParser().parse(input);
            }
            if (config.contains("showcase." + UPLOAD_KEY)
                    || !config.contains("showcase.MaxPackedBytes") && !config.contains("showcase.MaxUnpackedBytes")) return;
            int packed = oldBytes(config, "showcase.MaxPackedBytes", 8 * BYTES_PER_MB, LookProtocol.MAX_PACKED);
            int unpacked = oldBytes(config, "showcase.MaxUnpackedBytes", 32 * BYTES_PER_MB, LookProtocol.MAX_UNPACKED);
            config.set("showcase." + UPLOAD_KEY, (double) Math.min(packed, unpacked) / BYTES_PER_MB);
            config.setComment("showcase." + UPLOAD_KEY, UPLOAD_COMMENT);
            Path directory = destination.getParent();
            Files.createDirectories(directory);
            Path temp = Files.createTempFile(directory, "showcase-config-", ".tmp");
            try {
                try (var output = Files.newBufferedWriter(temp)) {
                    new TomlWriter().write(config, output);
                }
                Files.move(temp, destination, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (IOException | RuntimeException failure) {
            OpenYsmShowcase.LOGGER.warn("[Showcase] Could not migrate the previous upload size", failure);
        }
    }

    private static int oldBytes(CommentedConfig config, String key, int fallback, int max) {
        Object value = config.get(key);
        if (value instanceof Number number && number.longValue() >= LookProtocol.MIN_PACKED && number.longValue() <= max) {
            return number.intValue();
        }
        return fallback;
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