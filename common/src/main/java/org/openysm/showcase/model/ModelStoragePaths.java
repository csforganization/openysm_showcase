package org.openysm.showcase.model;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Package-owned instance storage. World data is owned separately by the server. */
public final class ModelStoragePaths {
    public static final Path CONFIG = FabricLoader.getInstance().getConfigDir();

    public static final Path CLIENT_ROOT = CONFIG.resolve("openysm_showcase_client");
    public static final Path CLIENT_MODELS = CLIENT_ROOT.resolve("models");
    public static final Path CLIENT_BUILT = CLIENT_MODELS.resolve("built");
    public static final Path CLIENT_CUSTOM = CLIENT_MODELS.resolve("custom");
    public static final Path CLIENT_AUTHORIZED = CLIENT_MODELS.resolve("authorized");
    public static final Path CLIENT_BUNDLED_BLACKLIST = CLIENT_ROOT.resolve("blacklist.txt");
    public static final Path CLIENT_EXPORTS = CLIENT_ROOT.resolve("exports");
    public static final Path CLIENT_PREFERENCES = CLIENT_ROOT.resolve("preferences");
    public static final Path CLIENT_SELECTION = CLIENT_PREFERENCES.resolve("selection.json");
    public static final Path SERVER_APPEARANCES = CLIENT_PREFERENCES.resolve("server-appearances");
    public static final Path MAID_APPEARANCES = CLIENT_PREFERENCES.resolve("maid-appearances");
    public static final Path CLIENT_KEYS = CLIENT_ROOT.resolve("keys");
    public static final Path LOCAL_PICKER_KEY = CLIENT_KEYS.resolve("local-picker/key");
    public static final Path SHOWCASE_CACHE_KEY = CLIENT_KEYS.resolve("showcase-cache.key");
    public static final Path CLIENT_CACHE = CLIENT_ROOT.resolve("cache");
    public static final Path LOCAL_PICKER = CLIENT_CACHE.resolve("local-picker");
    public static final Path CLIENT_BODIES = CLIENT_CACHE.resolve("bodies");
    public static final Path SHOWCASE_CLIENT = CLIENT_CACHE.resolve("showcase-client");

    public static final Path SERVER_ROOT = CONFIG.resolve("openysm_showcase_server");
    public static final Path SERVER_PUBLIC_MODELS = SERVER_ROOT.resolve("public-models");
    public static final Path SERVER_AUTHORIZED_MODELS = SERVER_ROOT.resolve("authorized-models");
    public static final Path SERVER_BUNDLED_BLACKLIST = SERVER_ROOT.resolve("blacklist.txt");
    public static final Path SERVER_KEYS = SERVER_ROOT.resolve("keys");
    public static final Path SERVER_INDEX = SERVER_KEYS.resolve("server_index");
    public static final Path SERVER_CACHE = SERVER_ROOT.resolve("cache");
    public static final Path SERVER_CATALOG = SERVER_CACHE.resolve("catalog.json");

    private ModelStoragePaths() {}

    /** Create only empty client-owned directories. Legacy paths are deliberately never read or migrated. */
    public static void bootstrapClient() throws IOException {
        createOwnedDirectories(CLIENT_ROOT, new Path[]{CLIENT_BUILT, CLIENT_CUSTOM, CLIENT_AUTHORIZED, CLIENT_EXPORTS,
                CLIENT_PREFERENCES, CLIENT_KEYS, LOCAL_PICKER, CLIENT_BODIES, SHOWCASE_CLIENT});
    }

    /** Create only empty server-owned directories. Legacy paths are deliberately never read or migrated. */
    public static void bootstrapServer() throws IOException {
        createOwnedDirectories(SERVER_ROOT, new Path[]{SERVER_PUBLIC_MODELS, SERVER_AUTHORIZED_MODELS, SERVER_KEYS, SERVER_CACHE});
    }

    private static void createOwnedDirectories(Path root, Path[] directories) throws IOException {
        Path config = CONFIG.toAbsolutePath().normalize();
        Path normalized = root.toAbsolutePath().normalize();
        if (!normalized.startsWith(config)) throw new IOException("Package storage is outside config: " + root);
        if (Files.isSymbolicLink(config) || !Files.isDirectory(config)) {
            throw new IOException("Invalid config directory: " + config);
        }
        for (Path directory : directories) {
            Path absolute = directory.toAbsolutePath().normalize();
            if (!absolute.startsWith(normalized)) throw new IOException("Directory is outside package storage: " + directory);
            Path current = config;
            for (Path component : config.relativize(absolute)) {
                current = current.resolve(component);
                try {
                    Files.createDirectory(current);
                } catch (java.nio.file.FileAlreadyExistsException existing) {
                    if (!Files.isDirectory(current, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                        throw new IOException("Invalid package storage directory: " + current, existing);
                    }
                }
            }
        }
    }
}
