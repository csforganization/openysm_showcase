package org.openysm.showcase.model;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.capability.AuthModelsCapability;
import org.openysm.showcase.capability.ModelInfoCapability;
import org.openysm.showcase.client.ExportResult;
import org.openysm.showcase.config.ServerConfig;
import org.openysm.showcase.mixin.ConnectionAccessor;
import org.openysm.showcase.model.format.ServerAnimationInfo;
import org.openysm.showcase.model.format.ServerModelData;
import org.openysm.showcase.model.format.ServerModelInfo;
import org.openysm.showcase.model.format.UUIDComponentData;
import org.openysm.showcase.network.NetworkHandler;
import org.openysm.showcase.network.message.C2SCatalogRequest;
import org.openysm.showcase.network.message.S2CModelSyncPayload;
import org.openysm.showcase.network.message.S2CSyncAuthModelsPacket;
import org.openysm.showcase.resource.YSMBinaryDeserializer;
import org.openysm.showcase.resource.YSMBinarySerializer;
import org.openysm.showcase.resource.YSMClientMapper;
import org.openysm.showcase.resource.YSMFolderDeserializer;
import org.openysm.showcase.resource.mxc.MxcModelImporter;
import org.openysm.showcase.resource.models.MainModelInfo;
import org.openysm.showcase.resource.pojo.RawYsmModel;
import org.openysm.showcase.publication.server.ShowcaseServer;
import org.openysm.showcase.util.YSMNativeHelper;
import org.openysm.showcase.util.YSMThreadPool;
import com.google.common.collect.Maps;
import com.google.common.collect.Sets;
import com.google.common.util.concurrent.RateLimiter;
import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.architectury.platform.Platform;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelOutboundBuffer;
import it.unimi.dsi.fastutil.floats.FloatReferencePair;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.apache.commons.lang3.tuple.Pair;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.internal.api.PlatformAPI;
import org.openysm.showcase.internal.api.network.YSMChannel;
import org.openysm.showcase.internal.legacy.YesModelUtils;
import org.openysm.showcase.internal.security.YSMByteBuf;
import org.openysm.showcase.internal.security.YsmCrypt;
import org.openysm.showcase.internal.security.YsmCrypt.CachePayload;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Stream;
import java.util.zip.ZipException;

public final class ServerModelManager {
    /**
     * 配置相关文件夹
     */
    public static final Path FOLDER = ModelStoragePaths.ROOT;

    /**
     * 自定义模型所放置的文件夹
     */
    public static final Path BUILT = FOLDER.resolve("built");
    public static final Path CUSTOM = FOLDER.resolve("custom");
    public static final Path SERVER_MODELS = FOLDER.resolve("server-models");
    public static final Path AUTH = FOLDER.resolve("auth");
    public static final Path EXPORT = FOLDER.resolve("export");

    /**
     * 生成缓存文件的文件夹
     */
    public static final Path CACHE_SERVER = ModelStoragePaths.SERVER;
    public static final Path CACHE_CLIENT = ModelStoragePaths.CLIENT;

    /**
     * 模型名称 -> 模型额外信息缓存
     * 可以方便的通过此缓存，来判断客户端发来的 MD5 在不在服务端
     * 从而将服务器文件发送给玩家
     * 还可以获取其他服务端模型信息
     */
    private static volatile Map<String, ServerModelData> CACHE_NAME_INFO = Maps.newHashMap();

    private static IntOpenHashSet modelHashSet = new IntOpenHashSet();

    /**
     * 放置授权模型名称
     */
    private static Set<String> AUTH_MODELS = Sets.newHashSet();

    private static final Map<UUID, PlayerSyncState> syncStates = new ConcurrentHashMap<>();
    private static volatile MinecraftServer currentServer;
    private static final Map<String, ServerPackData> packs = new ConcurrentHashMap<>();
    private static final SecureRandom theRandom = new SecureRandom();
    public static volatile byte[] serverKey;
    private static volatile boolean initialized = false;
    private static volatile String loadedSourceState;
    private static final Gson GSON = new Gson();
    private static final int CATALOG_VERSION = 4;
    private static volatile List<Pattern> builtinBlacklist = List.of();
    private static final byte[] BINARY_IMPORT_REVISION = "OpenYSM Showcase binary import 1\0".getBytes(StandardCharsets.US_ASCII);
    private static final Object MXC_IMPORT_LOCK = new Object();

    private static RateLimiter bandwidthLimiter = null;
    private static Semaphore threadLimiter = null;
    private static boolean limitsInitialized = false;

    private static void initRateLimit() {
        if (!limitsInitialized) {
            try {
                int mbps = ServerConfig.BANDWIDTH_LIMIT.get();
                double bytesPerSec = Math.max(1.0, mbps * 131072.0);
                bandwidthLimiter = RateLimiter.create(bytesPerSec);

                int threads = ServerConfig.THREAD_COUNT.get();
                if (threads <= 0) {
                    threads = Math.max(2, Runtime.getRuntime().availableProcessors() - 1);
                }
                threadLimiter = new Semaphore(threads);

                limitsInitialized = true;
            } catch (Exception e) {
                OpenYsmShowcase.LOGGER.error("[YSM] Failed to initialize limits from config", e);
                bandwidthLimiter = RateLimiter.create(5 * 131072.0);
                threadLimiter = new Semaphore(Math.max(2, Runtime.getRuntime().availableProcessors() - 1));
                limitsInitialized = true;
            }
        }
    }

    public static class ServerPackData {
        public String folderPath;
        public byte[] iconData;
        public int iconWidth, iconHeight, iconFormat;
        public String name;
        public String description;
        public Map<String, Map<String, String>> lang;
    }

    private static final class ModelScan {
        final Path cacheDir;
        final byte[] key;
        final Map<String, ServerPackData> packs;
        final boolean recheckContent;
        final AtomicInteger failures = new AtomicInteger();
        volatile boolean incompleteTraversal;
        final Map<String, ServerModelData> models = new ConcurrentHashMap<>();
        final Set<String> authIds = ConcurrentHashMap.newKeySet();
        final Set<String> validCacheFiles = ConcurrentHashMap.newKeySet();
        final ConcurrentMap<String, SourceSnapshot> snapshots = new ConcurrentHashMap<>();
        final CatalogFile previous;
        final Map<String, CachedModelMetadata> next = new ConcurrentHashMap<>();

        boolean complete() {
            return !incompleteTraversal && failures.get() == 0;
        }

        ModelScan(Path cacheDir, byte[] key, Map<String, ServerPackData> packs, Path catalog, boolean recheckContent) {
            this.cacheDir = cacheDir;
            this.key = key;
            this.packs = packs;
            this.recheckContent = recheckContent;
            this.previous = readCatalog(catalog);
        }

        CatalogFile catalog() {
            var catalog = new CatalogFile();
            catalog.models.putAll(next);
            return catalog;
        }
    }

    private static class CatalogFile {
        int version = CATALOG_VERSION;
        Map<String, CachedModelMetadata> models = new LinkedHashMap<>();
    }

    private static class CachedModelMetadata {
        SourceSnapshot source;
        boolean auth;
        boolean customSkinModel;
        RawYsmModel.RawMetadata metadata;
        RawYsmModel.RawProperties properties;
        RawYsmModel.RawFooter footer;
        int bones;
        int cubes;
        int faces;
        Map<String, String[]> animations;
        Map<String, Map<String, String>> translations;
        String[] textures;
        String[][] projectiles;
        String[][] vehicles;
        long cacheSize;
        long cacheModified;
    }

    private static class SourceSnapshot {
        String fingerprint;
        Map<String, SourceFileState> files = new LinkedHashMap<>();
    }

    private static class SourceFileState {
        long size;
        long modified;
        String sha256;
    }

    public static void bootstrapSources() throws IOException {
        createFolder(FOLDER);
        createFolder(BUILT);
        createFolder(CUSTOM);
        createFolder(SERVER_MODELS);
        createFolder(AUTH);
        createFolder(EXPORT);

        if (Files.notExists(BUILT.resolve("notice.txt"), LinkOption.NOFOLLOW_LINKS)) {
            Files.writeString(BUILT.resolve("notice.txt"),
                    "Shipped models are loaded from the mod. Edited and added files here are preserved.\n" +
                            "内置模型由模组加载；此处编辑或新增的文件会保留。",
                    StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
        }

        Path blacklistFile = FOLDER.resolve("blacklist.txt");
        if (!Files.exists(blacklistFile)) {
            String content =
                    "# Yes Steve Model 模组 - 内置模型黑名单配置文件\n" +
                            "# Yes Steve Model Mod - Built-in Model Blacklist Configuration File\n" +
                            "\n" +
                            "# 功能说明：\n" +
                            "# 随着内置模型数量的增加，为了满足个性化定制需求，本模组提供了黑名单功能\n" +
                            "# 允许用户选择性地禁用不需要的内置模型，以节省存储空间和加载时间\n" +
                            "#\n" +
                            "# Feature Description:\n" +
                            "# As the number of built-in models increases, this mod provides blacklist functionality\n" +
                            "# to meet customization needs, allowing users to selectively disable unwanted built-in\n" +
                            "# models to save storage space and loading time.\n" +
                            "\n" +
                            "# 使用方法：\n" +
                            "# 1. 在游戏启动前编辑此文件\n" +
                            "# 2. 重新启动游戏，匹配的内置模型不会出现在可选列表中；无需删除任何文件\n" +
                            "#\n" +
                            "# Usage Instructions:\n" +
                            "# 1. Edit this file before starting the game\n" +
                            "# 2. Restart the game to hide matched shipped models from selection; do not delete any files\n" +
                            "\n" +
                            "# 注意事项：\n" +
                            "# - default 模型采用特殊加载机制，无法通过黑名单禁用\n" +
                            "# - 配置文件位置：<游戏目录>/config/openysm_showcase/blacklist.txt\n" +
                            "# - 以 # 开头的行被视为注释，不会被处理\n" +
                            "# - 每行一个规则，使用正则表达式匹配模型的完整解压路径\n" +
                            "#\n" +
                            "# Important Notes:\n" +
                            "# - The default model uses special loading mechanism and cannot be disabled via blacklist\n" +
                            "# - Config file location: <game_directory>/config/openysm_showcase/blacklist.txt\n" +
                            "# - Lines starting with # are comments and will not be processed\n" +
                            "# - One rule per line, using regular expressions to match the complete extraction path of models\n" +
                            "\n" +
                            "# 路径匹配规则：\n" +
                            "# 模组解压时会使用以下格式的路径进行正则表达式匹配：\n" +
                            "#\n" +
                            "# Path Matching Rules:\n" +
                            "# The mod will use the following path formats for regular expression matching during extraction:\n" +
                            "#\n" +
                            "# assets/openysm_showcase/builtin/wine_fox/01_taisho_maid/animations/arrow.animation.json\n" +
                            "# assets/openysm_showcase/builtin/wine_fox/01_taisho_maid/avatar/nico.png\n" +
                            "# assets/openysm_showcase/builtin/misc/2_steve/ysm.json\n" +
                            "\n" +
                            "# 配置示例：\n" +
                            "# 重要提示：下面的示例都以 # 开头，这表示它们目前是注释状态，不会生效\n" +
                            "# 如果你想要启用某个规则，请删除该行开头的 # 号和空格\n" +
                            "#\n" +
                            "# Configuration Examples:\n" +
                            "# Important Notice: All examples below start with #, meaning they are currently commented out and inactive\n" +
                            "# To enable a rule, delete the # symbol and space at the beginning of that line\n" +
                            "\n" +
                            "# 示例1：禁用所有酒狐系列模型 | Example 1: Disable all Wine Fox series models\n" +
                            "# assets/openysm_showcase/builtin/wine_fox/.*\n" +
                            "\n" +
                            "# 示例2：禁用杂项模型文件夹下的所有模型 | Example 2: Disable all models in misc folder\n" +
                            "# assets/openysm_showcase/builtin/misc/.*\n" +
                            "\n" +
                            "# 示例3：禁用特定的大正女仆酒狐模型 | Example 3: Disable specific Taisho Maid Wine Fox model\n" +
                            "# assets/openysm_showcase/builtin/wine_fox/01_taisho_maid/.*\n" +
                            "\n" +
                            "# 示例4：禁用所有内置模型 | Example 4: Disable all built-in models\n" +
                            "# .*";
            Files.writeString(blacklistFile, content, StandardCharsets.UTF_8);
        }
        builtinBlacklist = readBuiltinBlacklist(blacklistFile);
        extractBuiltinModels();
    }

    /** The real server, including the integrated memory host, owns the served model domain. */
    public static synchronized void startHosting() throws IOException {
        ModelStoragePaths.migrateServer();
        byte[] key = loadServerKey();
        if (!Arrays.equals(serverKey, key)) loadedSourceState = null;
        serverKey = key;
        if (!canReuseLoadedModels() && !scanServedModels(null, true)) {
            throw new IOException("Could not load the served model catalog");
        }
    }

    private static byte[] loadServerKey() throws IOException {
        Path serverIndex = ModelStoragePaths.SERVER_INDEX;
        if (Files.notExists(serverIndex, LinkOption.NOFOLLOW_LINKS)) {
            byte[] key = new byte[56];
            theRandom.nextBytes(key);
            JsonObject index = new JsonObject();
            index.addProperty("server_key", Base64.getEncoder().encodeToString(key));
            Files.createDirectories(serverIndex.getParent());
            Files.writeString(serverIndex, index.toString(), StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
            return key;
        }
        try (var reader = new java.io.InputStreamReader(Files.newInputStream(serverIndex, LinkOption.NOFOLLOW_LINKS), StandardCharsets.UTF_8)) {
            JsonObject index = JsonParser.parseReader(reader).getAsJsonObject();
            byte[] key = Base64.getDecoder().decode(index.get("server_key").getAsString());
            if (key.length == 56) return key;
            throw new IllegalArgumentException("Expected a 56-byte server key");
        } catch (RuntimeException failure) {
            throw new IOException("Invalid server key in " + serverIndex, failure);
        }
    }

    private static @Nullable Path bundledAssets() {
        return Platform.getMod(OpenYsmShowcase.MOD_ID).findResource("assets", OpenYsmShowcase.MOD_ID, "builtin").orElse(null);
    }

    private static void extractBuiltinModels() {
        Path assets = bundledAssets();
        if (assets == null || !Files.isDirectory(assets) || Files.isSymbolicLink(BUILT)) return;
        // Extraction only seeds missing model folders. Existing exports are editable user data.
        Set<Path> existing = new HashSet<>();
        for (String model : BundledModels.PATHS) {
            if (Files.exists(BUILT.resolve(model), LinkOption.NOFOLLOW_LINKS) || isBundledPickerHidden(BundledModels.key(model))) {
                existing.add(assets.resolve(model));
            }
        }
        if (Files.exists(BUILT.resolve("default"), LinkOption.NOFOLLOW_LINKS)) existing.add(assets.resolve("default"));
        try (Stream<Path> walker = Files.walk(assets)) {
            for (Path src : walker.toList()) {
                if (existing.stream().anyMatch(src::startsWith)) continue;
                Path dest = BUILT.resolve(assets.relativize(src).toString());
                boolean linked = false;
                for (Path part = dest; !part.equals(BUILT); part = part.getParent()) {
                    if (Files.isSymbolicLink(part)) {
                        linked = true;
                        break;
                    }
                }
                if (linked) continue;
                if (Files.isDirectory(src)) Files.createDirectories(dest);
                else if (Files.notExists(dest, LinkOption.NOFOLLOW_LINKS)) {
                    Files.createDirectories(dest.getParent());
                    Files.copy(src, dest);
                }
            }
        } catch (IOException e) {
            OpenYsmShowcase.LOGGER.warn("Failed to seed builtin models", e);
        }
    }

    private static List<Pattern> readBuiltinBlacklist(Path blacklistFile) {
        List<Pattern> rules = new ArrayList<>();
        try (BufferedReader reader = Files.newBufferedReader(blacklistFile, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                try { rules.add(Pattern.compile(line)); }
                catch (PatternSyntaxException ignored) { }
            }
        } catch (IOException ignored) { }
        return List.copyOf(rules);
    }

    public static boolean isBundledPickerHidden(String id) {
        if (!BundledModels.contains(id)) return false;
        String resource = "assets/openysm_showcase/builtin/" + BundledModels.path(id) + "/";
        return builtinBlacklist.stream().anyMatch(rule -> rule.matcher(resource).find());
    }

    /** Only an unedited extraction in the builtin source directory is an alias of a shipped model. */
    private static boolean matchesBundledTree(Path authored, Path shipped) {
        if (!Files.isDirectory(authored, LinkOption.NOFOLLOW_LINKS) || !Files.isDirectory(shipped)) return false;
        try (var authoredPaths = Files.walk(authored); var shippedPaths = Files.walk(shipped)) {
            var files = authoredPaths.toList();
            if (files.size() != shippedPaths.count()) return false;
            for (Path file : files) {
                Path original = shipped.resolve(authored.relativize(file).toString().replace(File.separatorChar, '/'));
                if (Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)) {
                    if (!Files.isDirectory(original)) return false;
                } else if (!sameRegularFile(file, original)) return false;
            }
            return true;
        } catch (IOException | UncheckedIOException failure) {
            return false;
        }
    }

    private static boolean sameRegularFile(Path authored, Path shipped) throws IOException {
        return Files.isRegularFile(authored, LinkOption.NOFOLLOW_LINKS) && Files.isRegularFile(shipped)
                && Files.mismatch(authored, shipped) == -1;
    }

    private static void createFolder(Path path) {
        File folder = path.toFile();
        if (!folder.isDirectory()) {
            try {
                Files.createDirectories(folder.toPath());
            } catch (Exception e) {
                e.printStackTrace();
            }
        }
    }

    static class PlayerSyncState {
        final Connection connection;
        byte[] clientKey = new byte[56];
        byte[] key1;
        byte[] clientNextKey;
        int step = 0;
        final boolean deferredDirectory;
        final Map<String, ServerModelData> directorySnapshot;
        volatile ServerDirectoryCatalog directory;
        List<ServerModelData> allowedModels = new ArrayList<>();
        Set<UUID> advertisedHashes = Set.of();

        // TODO: 未来可基于UUID持久化，这里目前每次加入生成固定clientKey
        PlayerSyncState(Connection connection) {
            this.connection = connection;
            this.deferredDirectory = !connection.isMemoryConnection();
            this.directorySnapshot = CACHE_NAME_INFO;
            new Random(114514).nextBytes(clientKey);
        }
    }

    public static void nativeSendModelData(UUID uuid, Connection connection, ByteBuffer data) {
        if (data != null && !data.hasRemaining() && data.position() > 0) {
            data.flip();
        }

        if (!data.hasRemaining()) return;
        PlayerSyncState state = syncStates.get(uuid);
        if (state == null || state.connection != connection || !NetworkHandler.isConnectionValid(connection)) return;

        try {
            byte[] packetBytes = new byte[data.remaining()];
            data.get(packetBytes);
            System.out.println("Server Handle packet, step=" + state.step + ", length=" + packetBytes.length);

            if (state.step == 1) {
                // 等待Pong
                byte[] decrypted = YsmCrypt.decrypt(packetBytes, state.key1);
                if (decrypted == null || decrypted.length < 56) return;

                // 客戶端生成的密鑰
                state.clientNextKey = Arrays.copyOfRange(decrypted, decrypted.length - 56, decrypted.length);
                byte[] payload = Arrays.copyOfRange(decrypted, 0, decrypted.length - 56);

                try (YSMByteBuf buf = new YSMByteBuf(Unpooled.wrappedBuffer(payload))) {
                    buf.skipGarbageHeader();
                    var raw = buf.getRawBuf();
                    if (raw.readableBytes() != 2 || raw.readByte() != 0x02 || raw.readByte() != 0) return;
                }

                // TCP peers request bodies through the bounded catalog. Only memory peers use 0x04/0x05.
                state.step = state.deferredDirectory ? 3 : 2;
                sendPacket03(uuid, state);
            } else if (state.step == 2 && !state.deferredDirectory) {
                byte[] decrypted = YsmCrypt.decrypt(packetBytes, state.key1);
                if (decrypted == null) return;

                try (YSMByteBuf buf = new YSMByteBuf(Unpooled.wrappedBuffer(decrypted))) {
                    buf.skipGarbageHeader();
                    if (buf.getRawBuf().readByte() != 0x04) return;

                    int numRequests = buf.readVarInt();
                    List<long[]> requestedHashes = new ArrayList<>();
                    for (int i = 0; i < numRequests; i++) {
                        requestedHashes.add(new long[]{buf.readVarLong(), buf.readVarLong()});
                    }
                    state.step = 3;
                    sendPacket05(uuid, state, requestedHashes);
                }
            }
        } catch (Exception e) {
            OpenYsmShowcase.LOGGER.error("[YSM] Server sync error for " + uuid, e);
        }
    }

    private static synchronized boolean scanServedModels(@Nullable Consumer<ModelLoadResult> callback, boolean startup) {
        if (serverKey == null) return false;
        long begin = System.currentTimeMillis();
        ForkJoinPool pool = createLoadPool();
        try {
            var scan = new ModelScan(CACHE_SERVER, serverKey, packs, ModelStoragePaths.SERVER_CATALOG, false);
            packs.clear();
            pool.submit(() -> {
                scanBundledModels(scan, false);
                scanSource(SERVER_MODELS, scan, false);
                scanSource(AUTH, scan, true);
            }).get();

            loadedSourceState = null;
            if (scan.complete()) {
                try {
                    String sourceState = computeModelSourceState();
                    writeCatalog(ModelStoragePaths.SERVER_CATALOG, scan.catalog());
                    loadedSourceState = sourceState;
                    // No running server has advertised these files yet. An in-session reload must
                    // preserve files held by the preceding catalog or an in-flight body request.
                    if (startup) pruneServedCache(scan);
                } catch (IOException e) {
                    OpenYsmShowcase.LOGGER.warn("Failed to finalize server model catalog", e);
                }
            }

            Map<String, ServerModelData> orderedModels = new LinkedHashMap<>();
            scan.models.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> orderedModels.put(entry.getKey(), entry.getValue()));

            OpenYsmShowcase.LOGGER.info("[YSM] Loaded {} models in {}ms", orderedModels.size(), System.currentTimeMillis() - begin);
            ModelLoadResult result = new ModelLoadResult(true, null, orderedModels, scan.authIds.toArray(new String[0]));
            AUTH_MODELS = new HashSet<>(scan.authIds);

            onModelLoadComplete(result, callback);
            return true;
        } catch (Exception e) {
            OpenYsmShowcase.LOGGER.error("[YSM] Model loading failed", e);
            return false;
        } finally {
            pool.shutdown();
        }
    }

    private static void pruneServedCache(ModelScan scan) throws IOException {
        if (!Files.isDirectory(CACHE_SERVER, LinkOption.NOFOLLOW_LINKS)) return;
        for (CachedModelMetadata previous : scan.previous.models.values()) {
            if (previous == null || previous.properties == null || previous.properties.sha256 == null) continue;
            long[] hashes = YsmCrypt.calculateModelHashes(previous.properties.sha256, scan.key);
            String name = String.format("%016x%016x", hashes[0], hashes[1]);
            Path file = CACHE_SERVER.resolve(name);
            if (!scan.validCacheFiles.contains(name) && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                    && Files.size(file) == previous.cacheSize && Files.getLastModifiedTime(file).toMillis() == previous.cacheModified) {
                Files.deleteIfExists(file);
            }
        }
    }

    public record LocalModelScan(Map<String, ServerModelData> models, Map<String, ServerPackData> packs, int failures) {}

    /** Scan the local domain without touching the server catalog, cache, or connections. */
    public static LocalModelScan scanLocalModels(byte[] key, boolean recheckContent) throws IOException {
        Path catalogFile = ModelStoragePaths.LOCAL_PICKER.resolve("catalog.json");
        var scan = new ModelScan(ModelStoragePaths.LOCAL_PICKER, key, new ConcurrentHashMap<>(), catalogFile, recheckContent);
        try (var pool = createLoadPool()) {
            pool.submit(() -> {
                scanBundledModels(scan, true);
                scanSource(BUILT, scan, false);
                scanSource(CUSTOM, scan, false);
                scanSource(AUTH, scan, true);
            }).join();
        }
        if (scan.incompleteTraversal) throw new IOException("Could not enumerate the local model directories");
        if (scan.complete()) writeCatalog(catalogFile, scan.catalog());
        return new LocalModelScan(Map.copyOf(scan.models), Map.copyOf(scan.packs), scan.failures.get());
    }

    private static ForkJoinPool createLoadPool() {
        int cpuLimit = Runtime.getRuntime().availableProcessors();
        Runtime runtime = Runtime.getRuntime();
        long usedMemory = runtime.totalMemory() - runtime.freeMemory();
        long availableMemory = runtime.maxMemory() - usedMemory;
        long perThreadBudget = 1024L * 1024 * 1024;
        int memoryLimit = Math.max(1, (int) Math.min(cpuLimit, availableMemory / perThreadBudget));
        int parallelism = Math.max(1, Math.min(cpuLimit, memoryLimit));
        OpenYsmShowcase.LOGGER.info("Begin build cache with {} worker(s). (cpu={}, mem={}MB free, budget={}MB/thread)", parallelism, cpuLimit, availableMemory / (1024 * 1024), perThreadBudget / (1024 * 1024));
        AtomicInteger index = new AtomicInteger();
        return new ForkJoinPool(parallelism, p -> {
            ForkJoinWorkerThread thread = ForkJoinPool.defaultForkJoinWorkerThreadFactory.newThread(p);
            thread.setName("ModelWorker#" + index.getAndIncrement());
            thread.setDaemon(true);
            thread.setPriority(Thread.NORM_PRIORITY);
            return thread;
        }, null, true);
    }

    private static void scanBundledModels(ModelScan scan, boolean local) {
        Path assets = bundledAssets();
        if (assets == null) return;
        for (String path : BundledModels.PATHS) {
            String id = BundledModels.key(path);
            if (!local && isBundledPickerHidden(id)) continue;
            Path folder = assets.resolve(path);
            processModelFolder(folder, id, folder, scan, false, "bundled");
        }
        if (local) scanDirectoryPacks(assets, "", scan);
    }

    private static void scanSource(Path baseDir, ModelScan scan, boolean isAuth) {
        if (!Files.isDirectory(baseDir)) {
            scan.incompleteTraversal |= !Files.notExists(baseDir);
            return;
        }

        scanDirectoryPacks(baseDir, "", scan);
        String sourceGroup = baseDir.getFileName().toString();
        scanDirectoryModels(baseDir, "", scan, isAuth, sourceGroup, null);

        List<Path> zipFiles = new ArrayList<>();
        List<Path> sevenZipFiles = new ArrayList<>();
        try (Stream<Path> stream = Files.walk(baseDir, FileVisitOption.FOLLOW_LINKS)) {
            stream.filter(Files::isRegularFile).forEach(file -> {
                String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
                if (name.endsWith(".zip")) {
                    zipFiles.add(file);
                } else if (name.endsWith(".7z")) {
                    sevenZipFiles.add(file);
                }
            });
        } catch (FileSystemLoopException e) {
            scan.failures.incrementAndGet();
            OpenYsmShowcase.LOGGER.warn("Symlink loop while scanning archives in: " + baseDir, e);
        } catch (IOException | UncheckedIOException e) {
            if (e instanceof UncheckedIOException unchecked && unchecked.getCause() instanceof FileSystemLoopException) {
                scan.failures.incrementAndGet();
            } else {
                scan.incompleteTraversal = true;
            }
            OpenYsmShowcase.LOGGER.error("Failed to collect model archives from: " + baseDir, e);
            return;
        }

        zipFiles.parallelStream().forEach(zipFile -> processZip(zipFile, baseDir, scan, isAuth, sourceGroup));
        sevenZipFiles.sort(Comparator.naturalOrder());
        for (Path archiveFile : sevenZipFiles) {
            try (SevenZipModelSource archive = SevenZipModelSource.open(archiveFile)) {
                scanArchiveRoot(archive.root(), archiveFile, baseDir, scan, isAuth, sourceGroup);
            } catch (Exception e) {
                scan.failures.incrementAndGet();
                OpenYsmShowcase.LOGGER.error("Failed to scan 7z model source: " + archiveFile, e);
            }
        }
    }

    private static FileSystem openModelZip(Path zipFile) throws IOException {
        try {
            return FileSystems.newFileSystem(zipFile);
        } catch (ZipException utf8) {
            // Older authoring tools can write unflagged GB18030 entry names.
            String message = utf8.getMessage();
            if (!"invalid CEN header (bad entry name)".equals(message)
                    && !"invalid CEN header (bad entry name or comment)".equals(message)) throw utf8;
            try {
                return FileSystems.newFileSystem(zipFile, Map.of("encoding", "GB18030"));
            } catch (IOException legacy) {
                legacy.addSuppressed(utf8);
                throw legacy;
            }
        }
    }

    private static void processZip(Path zipFile, Path baseDir, ModelScan scan, boolean isAuth, String sourceGroup) {
        try (FileSystem fs = openModelZip(zipFile)) {
            scanArchiveRoot(fs.getPath("/"), zipFile, baseDir, scan, isAuth, sourceGroup);
        } catch (Exception e) {
            scan.failures.incrementAndGet();
            OpenYsmShowcase.LOGGER.error("Failed to scan zip model source: " + zipFile, e);
        }
    }

    private static void scanArchiveRoot(Path root, Path archiveFile, Path baseDir, ModelScan scan, boolean isAuth, String sourceGroup) {
        String prefix = baseDir.relativize(archiveFile.getParent()).toString().replace('\\', '/');
        if (!prefix.isEmpty() && !prefix.endsWith("/")) prefix += '/';
        if (YSMFolderDeserializer.isModelFolder(root)) {
            String archiveName = archiveFile.getFileName().toString();
            String modelId = prefix + archiveName.substring(0, archiveName.lastIndexOf('.'));
            processModelFolder(root, modelId, archiveFile, scan, isAuth, sourceGroup);
        } else {
            scanDirectoryPacks(root, prefix, scan);
            scanDirectoryModels(root, prefix, scan, isAuth, sourceGroup, archiveFile);
        }
    }

    private static void scanDirectoryModels(Path searchRoot, String prefix, ModelScan scan, boolean isAuth, String sourceGroup, @Nullable Path sourceOverride) {
        if (searchRoot == null || !Files.isDirectory(searchRoot)) return;

        List<Path> modelFolders = new ArrayList<>();
        List<Path> binaryFiles = new ArrayList<>();

        try {
            Files.walkFileTree(searchRoot, EnumSet.of(FileVisitOption.FOLLOW_LINKS), Integer.MAX_VALUE, new SimpleFileVisitor<>() {
                @Override
                public @NotNull FileVisitResult preVisitDirectory(@NotNull Path dir, @NotNull BasicFileAttributes attrs) {
                    if (dir.equals(searchRoot)) return FileVisitResult.CONTINUE;
                    try {
                        if (YSMFolderDeserializer.isModelFolder(dir)) {
                            modelFolders.add(dir);
                            return FileVisitResult.SKIP_SUBTREE;
                        }
                    } catch (Exception e) {
                        scan.failures.incrementAndGet();
                        OpenYsmShowcase.LOGGER.error("Error checking directory: " + dir, e);
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public @NotNull FileVisitResult visitFile(@NotNull Path file, @NotNull BasicFileAttributes attrs) {
                    String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
                    if (attrs.isRegularFile() && (name.endsWith(".ysm") || name.endsWith(".mxc"))) {
                        binaryFiles.add(file);
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public @NotNull FileVisitResult visitFileFailed(@NotNull Path file, @NotNull IOException exc) {
                    if (exc instanceof FileSystemLoopException) {
                        OpenYsmShowcase.LOGGER.warn("Symlink loop skipped at: " + file);
                        return FileVisitResult.CONTINUE;
                    }
                    if (sourceOverride == null) scan.incompleteTraversal = true;
                    else scan.failures.incrementAndGet();
                    OpenYsmShowcase.LOGGER.warn("Failed to visit: " + file, exc);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            if (sourceOverride == null) scan.incompleteTraversal = true;
            else scan.failures.incrementAndGet();
            OpenYsmShowcase.LOGGER.error("Failed to walk directory tree: " + searchRoot, e);
            return;
        }

        modelFolders.parallelStream().forEach(dir -> {
            String modelId = prefix + searchRoot.relativize(dir).toString().replace('\\', '/');
            Path source = sourceOverride != null ? sourceOverride : dir;
            processModelFolder(dir, modelId, source, scan, isAuth, sourceGroup);
        });
        binaryFiles.parallelStream().forEach(file -> processBinaryModel(file, searchRoot, prefix, scan, isAuth, sourceGroup, sourceOverride));
    }

    private static boolean keepExistingArchiveEntry(Path archive, String modelId, String key,
                                                    Map<String, CachedModelMetadata> catalog) {
        if (archive == null || !archive.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".7z")
                || !catalog.containsKey(key)) return false;
        // New 7z support must not replace an existing model selection in the same source group.
        OpenYsmShowcase.LOGGER.warn("Ignoring duplicate 7z model id {} in {}", modelId, archive);
        return true;
    }

    private static void processModelFolder(Path dir, String modelId, Path source, ModelScan scan, boolean isAuth, String sourceGroup) {
        try {
            if (!sourceGroup.equals("bundled") && BundledModels.reserved(modelId)) return;
            if (sourceGroup.equals("built") && dir.equals(source) && BundledModels.PATHS.contains(modelId)) {
                Path assets = bundledAssets();
                if (assets != null && matchesBundledTree(dir, assets.resolve(modelId))) return;
            }
            String key = catalogKey(sourceGroup, modelId);
            if (!dir.equals(source) && keepExistingArchiveEntry(source, modelId, key, scan.next)) return;
            CachedModelMetadata previous = scan.previous.models.get(key);
            SourceSnapshot current = snapshot(source, previous == null || scan.recheckContent ? null : previous.source, scan.snapshots);
            ServerModelData cached = restoreCachedModel(modelId, previous, current, scan, isAuth);
            if (cached != null) {
                registerModel(key, modelId, cached, previous, current, scan, isAuth);
                return;
            }

            RawYsmModel rawModel = null;
            try (YSMFolderDeserializer deserializer = new YSMFolderDeserializer(dir)) {
                rawModel = deserializer.deserialize();
            } catch (Exception e) {
                scan.failures.incrementAndGet();
                OpenYsmShowcase.LOGGER.error("Failed to load model at: " + dir, e);
            }

            if (rawModel != null) {
                try {
                    registerParsedModel(key, modelId, rawModel, current, scan, isAuth);
                } catch (Exception e) {
                    scan.failures.incrementAndGet();
                    OpenYsmShowcase.LOGGER.error("Failed to process model at: " + dir, e);
                }
            }
        } catch (Exception e) {
            scan.failures.incrementAndGet();
            OpenYsmShowcase.LOGGER.error("Error processing model folder: " + dir, e);
        }
    }

    private static void processBinaryModel(Path file, Path searchRoot, String prefix, ModelScan scan, boolean isAuth, String sourceGroup, @Nullable Path sourceOverride) {
        try {
            String modelId = prefix + searchRoot.relativize(file).toString().replace('\\', '/');
            if (BundledModels.reserved(modelId)) return;
            String key = catalogKey(sourceGroup, modelId);
            CachedModelMetadata previous = scan.previous.models.get(key);
            if (keepExistingArchiveEntry(sourceOverride, modelId, key, scan.next)) return;
            Path source = sourceOverride != null ? sourceOverride : file;
            boolean mxc = isMxcFile(file);
            SourceSnapshot prior = previous == null || scan.recheckContent ? null : previous.source;
            SourceSnapshot current = mxc ? snapshot(source, null, scan.snapshots, MxcModelImporter.IMPORT_REVISION)
                    : snapshot(source, prior, scan.snapshots);
            ServerModelData cached = restoreCachedModel(modelId, previous, current, scan, isAuth);
            if (cached != null) {
                registerModel(key, modelId, cached, previous, current, scan, isAuth);
                return;
            }
            if (mxc) {
                synchronized (MXC_IMPORT_LOCK) {
                    var model = MxcModelImporter.read(file);
                    registerParsedModel(key, modelId, model, current, scan, isAuth);
                }
            } else {
                registerParsedModel(key, modelId, readYsmModel(file), current, scan, isAuth);
            }
        } catch (Exception e) {
            scan.failures.incrementAndGet();
            OpenYsmShowcase.LOGGER.error("Failed to load binary model at: " + file, e);
        }
    }

    private static boolean isMxcFile(Path file) {
        return file.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".mxc");
    }

    private static RawYsmModel readYsmModel(Path file) throws Exception {
        byte[] raw = Files.readAllBytes(file);
        int ysmCryptoVersion = YesModelUtils.getYsmCryptoVersion(raw);
        if (ysmCryptoVersion == -1) throw new IllegalStateException("Unknown YSM crypto version for file: " + file);
        if (ysmCryptoVersion == 1 || ysmCryptoVersion == 2) {
            try (var deserializer = new YSMFolderDeserializer(YesModelUtils.input(raw))) {
                return deserializer.deserialize();
            }
        }
        byte[] decrypted = YsmCrypt.decryptYsmFile(raw);
        try (var deserializer = new YSMBinaryDeserializer(decrypted)) {
            RawYsmModel rawModel = deserializer.deserializeKeepOpen();
            // The ordinary cache also carries export metadata from the footer.
            MessageDigest digest = newSha256();
            digest.update(BINARY_IMPORT_REVISION);
            digest.update(decrypted);
            rawModel.properties.sha256 = HexFormat.of().formatHex(digest.digest());
            deserializer.parseYSMFooter(rawModel);
            return rawModel;
        }
    }

    private static CatalogFile readCatalog(Path path) {
        if (!Files.isRegularFile(path)) return new CatalogFile();
        try (var reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            CatalogFile catalog = GSON.fromJson(reader, CatalogFile.class);
            if (catalog == null || catalog.version != CATALOG_VERSION || catalog.models == null) return new CatalogFile();
            return catalog;
        } catch (Exception e) {
            OpenYsmShowcase.LOGGER.warn("Failed to read server model catalog", e);
            return new CatalogFile();
        }
    }

    private static void writeCatalog(Path path, CatalogFile catalog) throws IOException {
        Files.createDirectories(path.getParent());
        Path temporary = path.resolveSibling(path.getFileName() + ".tmp");
        try (var writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS)) {
            GSON.toJson(catalog, writer);
        }
        try {
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String catalogKey(String sourceGroup, String modelId) {
        return sourceGroup + '|' + modelId;
    }

    private static SourceSnapshot snapshot(Path source, @Nullable SourceSnapshot previous, ConcurrentMap<String, SourceSnapshot> snapshots) throws IOException {
        return snapshot(source, previous, snapshots, "");
    }

    private static SourceSnapshot snapshot(Path source, @Nullable SourceSnapshot previous,
                                           ConcurrentMap<String, SourceSnapshot> snapshots, String importRevision) throws IOException {
        String cacheKey = importRevision + '\0' + source.toAbsolutePath().normalize();
        SourceSnapshot cached = snapshots.get(cacheKey);
        if (cached != null) return cached;

        SourceSnapshot current = new SourceSnapshot();
        MessageDigest aggregate = newSha256();
        if (!importRevision.isEmpty()) {
            aggregate.update(importRevision.getBytes(StandardCharsets.US_ASCII));
            aggregate.update((byte) 0);
        }
        if (Files.isRegularFile(source)) {
            addSourceFile(source, "$", previous, current, aggregate);
        } else {
            List<Path> files;
            try (Stream<Path> stream = Files.walk(source, FileVisitOption.FOLLOW_LINKS)) {
                files = stream.filter(Files::isRegularFile).sorted(Comparator.comparing(path -> source.relativize(path).toString())).toList();
            } catch (FileSystemLoopException e) {
                OpenYsmShowcase.LOGGER.warn("Symlink loop while snapshotting: " + source, e);
                files = List.of();
            }
            Map<Path, SourceFileState> parallel;
            try {
                parallel = files.parallelStream().collect(java.util.stream.Collectors.toConcurrentMap(file -> file, file -> {
                    try {
                        String relative = source.relativize(file).toString().replace('\\', '/');
                        SourceFileState old = previous != null && previous.files != null ? previous.files.get(relative) : null;
                        SourceFileState state = new SourceFileState();
                        state.size = Files.size(file);
                        state.modified = Files.getLastModifiedTime(file).toMillis();
                        if (old != null && old.size == state.size && old.modified == state.modified && old.sha256 != null) {
                            state.sha256 = old.sha256;
                        } else {
                            state.sha256 = hashFile(file);
                        }
                        return state;
                    } catch (IOException e) {
                        throw new RuntimeException(e);
                    }
                }));
            } catch (RuntimeException e) {
                if (e.getCause() instanceof IOException io) throw io;
                throw e;
            }
            for (Path file : files) {
                String relative = source.relativize(file).toString().replace('\\', '/');
                SourceFileState state = parallel.get(file);
                current.files.put(relative, state);
                aggregate.update(relative.getBytes(StandardCharsets.UTF_8));
                aggregate.update((byte) 0);
                aggregate.update(state.sha256.getBytes(StandardCharsets.US_ASCII));
                aggregate.update((byte) 0);
            }
        }
        current.fingerprint = HexFormat.of().formatHex(aggregate.digest());
        SourceSnapshot existing = snapshots.putIfAbsent(cacheKey, current);
        return existing != null ? existing : current;
    }

    private static void addSourceFile(Path file, String relative, @Nullable SourceSnapshot previous, SourceSnapshot current, MessageDigest aggregate) throws IOException {
        SourceFileState old = previous != null && previous.files != null ? previous.files.get(relative) : null;
        SourceFileState state = new SourceFileState();
        state.size = Files.size(file);
        state.modified = Files.getLastModifiedTime(file).toMillis();
        if (old != null && old.size == state.size && old.modified == state.modified && old.sha256 != null) {
            state.sha256 = old.sha256;
        } else {
            state.sha256 = hashFile(file);
        }
        current.files.put(relative, state);
        aggregate.update(relative.getBytes(StandardCharsets.UTF_8));
        aggregate.update((byte) 0);
        aggregate.update(state.sha256.getBytes(StandardCharsets.US_ASCII));
        aggregate.update((byte) 0);
    }

    private static String hashFile(Path file) throws IOException {
        MessageDigest digest = newSha256();
        byte[] buffer = new byte[65536];
        try (InputStream input = Files.newInputStream(file)) {
            int read;
            while ((read = input.read(buffer)) >= 0) {
                if (read > 0) digest.update(buffer, 0, read);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static MessageDigest newSha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Nullable
    private static ServerModelData restoreCachedModel(String modelId, @Nullable CachedModelMetadata cached, SourceSnapshot current, ModelScan scan, boolean isAuth) {
        if (cached == null || cached.source == null || cached.source.fingerprint == null || !cached.source.fingerprint.equals(current.fingerprint) || cached.auth != isAuth || cached.properties == null || cached.properties.sha256 == null || cached.properties.sha256.isEmpty()) return null;
        try {
            long[] hashes = YsmCrypt.calculateModelHashes(cached.properties.sha256, scan.key);
            String cacheFileName = String.format("%016x%016x", hashes[0], hashes[1]);
            Path cacheFile = scan.cacheDir.resolve(cacheFileName);
            if (!Files.isRegularFile(cacheFile, LinkOption.NOFOLLOW_LINKS)
                    || Files.size(cacheFile) != cached.cacheSize || Files.getLastModifiedTime(cacheFile).toMillis() != cached.cacheModified) return null;

            RawYsmModel raw = new RawYsmModel();
            raw.metadata = cached.metadata != null ? cached.metadata : new RawYsmModel.RawMetadata();
            raw.properties = cached.properties;
            raw.footer = cached.footer != null ? cached.footer : new RawYsmModel.RawFooter();
            if (cached.translations != null) {
                cached.translations.forEach((locale, values) -> raw.languageFiles.put(locale, new RawYsmModel.RawLanguageFile("", values)));
            }
            ServerModelInfo info = YSMClientMapper.buildModelInfo(raw, new MainModelInfo(cached.bones, cached.cubes, cached.faces));
            ServerAnimationInfo animations = new ServerAnimationInfo(cached.animations != null ? cached.animations : Collections.emptyMap(), cached.textures != null ? cached.textures : new String[0]);
            Object[] projectiles = cached.projectiles != null ? cached.projectiles : new String[0][];
            Object[] vehicles = cached.vehicles != null ? cached.vehicles : new String[0][];
            scan.validCacheFiles.add(cacheFileName);
            return new ServerModelData(modelId, animations, projectiles, vehicles, info, cached.customSkinModel, isAuth,
                    current.fingerprint);
        } catch (Exception e) {
            OpenYsmShowcase.LOGGER.warn("Failed to restore cached model metadata: " + modelId, e);
            return null;
        }
    }

    private static void registerModel(String key, String modelId, ServerModelData data, CachedModelMetadata metadata, SourceSnapshot current, ModelScan scan, boolean isAuth) {
        metadata.source = current;
        scan.models.put(modelId, data);
        scan.next.put(key, metadata);
        if (isAuth) scan.authIds.add(modelId);
    }

    private static void registerParsedModel(String key, String modelId, @Nullable RawYsmModel raw, SourceSnapshot source, ModelScan scan, boolean isAuth) {
        if (raw == null) return;
        ServerModelData data = processAndCacheModel(modelId, raw, source.fingerprint, scan, isAuth);
        if (data == null) {
            scan.failures.incrementAndGet();
            return;
        }
        scan.models.put(modelId, data);
        if (isAuth) scan.authIds.add(modelId);
        try {
            CachedModelMetadata metadata = createCachedMetadata(modelId, raw, source, scan, isAuth);
            scan.next.put(key, metadata);
        } catch (IOException e) {
            scan.failures.incrementAndGet();
            OpenYsmShowcase.LOGGER.warn("Failed to cache model metadata: " + modelId, e);
        }
    }

    private static CachedModelMetadata createCachedMetadata(String modelId, RawYsmModel raw, SourceSnapshot source, ModelScan scan, boolean isAuth) throws IOException {
        CachedModelMetadata cached = new CachedModelMetadata();
        cached.source = source;
        cached.auth = isAuth;
        cached.customSkinModel = BundledModels.usesPlayerSkin(modelId);
        cached.metadata = copyMetadata(raw.metadata);
        cached.properties = copyProperties(raw.properties);
        cached.footer = copyFooter(raw.footer);

        if (raw.mainEntity.mainModel != null) {
            cached.bones = raw.mainEntity.mainModel.bones.size();
            for (RawYsmModel.RawBone bone : raw.mainEntity.mainModel.bones) {
                cached.cubes += bone.cubes.size();
                for (RawYsmModel.RawCube cube : bone.cubes) cached.faces += cube.faces.size();
            }
        }
        cached.animations = new LinkedHashMap<>();
        for (Map.Entry<String, RawYsmModel.RawAnimationFile> entry : raw.mainEntity.animationFiles.entrySet()) {
            cached.animations.put(entry.getKey(), entry.getValue().animations.keySet().toArray(new String[0]));
        }
        cached.translations = new LinkedHashMap<>();
        for (Map.Entry<String, RawYsmModel.RawLanguageFile> entry : raw.languageFiles.entrySet()) {
            cached.translations.put(entry.getKey(), new LinkedHashMap<>(entry.getValue().data));
        }
        cached.textures = raw.mainEntity.textures.keySet().toArray(new String[0]);
        cached.projectiles = raw.projectiles.stream().map(value -> value.matchIds != null ? value.matchIds : new String[0]).toArray(String[][]::new);
        cached.vehicles = raw.vehicles.stream().map(value -> value.matchIds != null ? value.matchIds : new String[0]).toArray(String[][]::new);

        long[] hashes = YsmCrypt.calculateModelHashes(raw.properties.sha256, scan.key);
        Path cacheFile = scan.cacheDir.resolve(String.format("%016x%016x", hashes[0], hashes[1]));
        cached.cacheSize = Files.size(cacheFile);
        cached.cacheModified = Files.getLastModifiedTime(cacheFile).toMillis();
        return cached;
    }

    private static RawYsmModel.RawMetadata copyMetadata(RawYsmModel.RawMetadata source) {
        RawYsmModel.RawMetadata copy = new RawYsmModel.RawMetadata();
        copy.name = source.name;
        copy.tips = source.tips;
        copy.licenseType = source.licenseType;
        copy.licenseDescription = source.licenseDescription;
        copy.links = new LinkedHashMap<>(source.links);
        for (RawYsmModel.RawMetadata.Author author : source.authors) {
            RawYsmModel.RawMetadata.Author item = new RawYsmModel.RawMetadata.Author();
            item.name = author.name;
            item.role = author.role;
            item.comment = author.comment;
            item.contacts = new LinkedHashMap<>(author.contacts);
            item.avatar = author.avatar;
            copy.authors.add(item);
        }
        return copy;
    }

    private static RawYsmModel.RawProperties copyProperties(RawYsmModel.RawProperties source) {
        RawYsmModel.RawProperties copy = new RawYsmModel.RawProperties();
        copy.sha256 = source.sha256;
        copy.widthScale = source.widthScale;
        copy.heightScale = source.heightScale;
        copy.defaultTexture = source.defaultTexture;
        copy.previewAnimation = source.previewAnimation;
        copy.isFree = source.isFree;
        copy.renderLayersFirst = source.renderLayersFirst;
        copy.allCutout = source.allCutout;
        copy.disablePreviewRotation = source.disablePreviewRotation;
        copy.guiNoLighting = source.guiNoLighting;
        copy.mergeMultilineExpr = source.mergeMultilineExpr;
        copy.guiForeground = source.guiForeground;
        copy.guiBackground = source.guiBackground;
        copy.extraAnimations = new LinkedHashMap<>(source.extraAnimations);
        copy.extraAnimationClassifies = new ArrayList<>(source.extraAnimationClassifies);
        copy.extraAnimationButtons = new ArrayList<>(source.extraAnimationButtons);
        return copy;
    }

    private static RawYsmModel.RawFooter copyFooter(RawYsmModel.RawFooter source) {
        RawYsmModel.RawFooter copy = new RawYsmModel.RawFooter();
        copy.version = source.version;
        copy.unkInt1 = source.unkInt1;
        copy.rand = source.rand;
        copy.time = source.time;
        copy.extra = source.extra;
        copy.unkInt2 = source.unkInt2;
        return copy;
    }

    private static void scanDirectoryPacks(Path searchRoot, String prefix, ModelScan scan) {
        if (searchRoot == null || !Files.isDirectory(searchRoot)) return;
        try (var stream = Files.walk(searchRoot, 1, FileVisitOption.FOLLOW_LINKS)) {
            stream.filter(Files::isDirectory).forEach(path -> {
                if (path.equals(searchRoot)) return;
                Path packJson = path.resolve("ysm-pack.json");
                if (Files.exists(packJson)) {
                    try {
                        Path assets = searchRoot.equals(BUILT) ? bundledAssets() : null;
                        if (assets != null && path.getFileName().toString().equals("misc")
                                && sameRegularFile(packJson, assets.resolve("misc/ysm-pack.json"))
                                && sameRegularFile(path.resolve("ysm-pack.png"), assets.resolve("misc/ysm-pack.png"))) return;
                        ServerPackData packData = new ServerPackData();
                        String rel = searchRoot.relativize(path).toString().replace('\\', '/');
                        packData.folderPath = prefix + rel + (rel.endsWith("/") ? "" : "/");

                        String jsonStr = Files.readString(packJson, StandardCharsets.UTF_8);
                        JsonObject json = JsonParser.parseString(jsonStr).getAsJsonObject();
                        if (json.has("name")) packData.name = json.get("name").getAsString();
                        if (json.has("description")) packData.description = json.get("description").getAsString();

                        if (json.has("lang") && json.get("lang").isJsonObject()) {
                            packData.lang = new HashMap<>();
                            JsonObject langObj = json.getAsJsonObject("lang");
                            for (Map.Entry<String, JsonElement> entry : langObj.entrySet()) {
                                if (entry.getValue().isJsonObject()) {
                                    Map<String, String> translations = new HashMap<>();
                                    for (Map.Entry<String, JsonElement> transEntry : entry.getValue().getAsJsonObject().entrySet()) {
                                        translations.put(transEntry.getKey(), transEntry.getValue().getAsString());
                                    }
                                    packData.lang.put(entry.getKey(), translations);
                                }
                            }
                        }

                        Path packPng = path.resolve("ysm-pack.png");
                        if (Files.exists(packPng)) {
                            byte[] data = Files.readAllBytes(packPng);
                            int[] dims = getPngDimensions(data);
                            packData.iconData = data;
                            packData.iconWidth = dims[0];
                            packData.iconHeight = dims[1];
                            packData.iconFormat = 2; // 2=PNG
                        }
                        scan.packs.put(packData.folderPath, packData);
                    } catch (Exception e) {
                        OpenYsmShowcase.LOGGER.error("Failed to load pack metadata: " + packJson, e);
                    }
                }
            });
        } catch (Exception e) {
            OpenYsmShowcase.LOGGER.error("Failed to walk directory for packs: " + searchRoot, e);
        }
    }

    private static int[] getPngDimensions(byte[] data) {
        if (data == null || data.length < 24) return new int[]{0, 0};
        if ((data[0] & 0xFF) != 0x89 || data[1] != 0x50 || data[2] != 0x4E || data[3] != 0x47) return new int[]{0, 0};
        int width = ((data[16] & 0xFF) << 24) | ((data[17] & 0xFF) << 16) | ((data[18] & 0xFF) << 8) | (data[19] & 0xFF);
        int height = ((data[20] & 0xFF) << 24) | ((data[21] & 0xFF) << 16) | ((data[22] & 0xFF) << 8) | (data[23] & 0xFF);
        return new int[]{width, height};
    }

    private static ServerModelData processAndCacheModel(String modelId, RawYsmModel model, String sourceFingerprint,
                                                        ModelScan scan, boolean isAuth) {
        String sha256 = model.properties.sha256;
        if (sha256 == null || sha256.isEmpty()) return null;

        try {
            long[] hashes = YsmCrypt.calculateModelHashes(sha256, scan.key);
            String cacheFileName = String.format("%016x%016x", hashes[0], hashes[1]);
            Path cacheFile = scan.cacheDir.resolve(cacheFileName);
            if (!scan.cacheDir.toFile().isDirectory()) {
                Files.createDirectories(scan.cacheDir);
            }
            boolean needsUpdate = true;
            if (Files.isSymbolicLink(cacheFile)) throw new IOException("Model cache entry is a symbolic link");
            if (Files.isRegularFile(cacheFile, LinkOption.NOFOLLOW_LINKS)) {
                byte[] existingData = Files.readAllBytes(cacheFile);
                if (YsmCrypt.verifyServerCache(existingData, hashes[0], hashes[1])) {
                    needsUpdate = false;
                }
            }
            if (needsUpdate) {
                byte[] encryptedCache;
                try (YSMByteBuf serialized = YSMBinarySerializer.serialize(model, 32, true)) {
                    io.netty.buffer.ByteBuf raw = serialized.getRawBuf();
                    if (raw.hasArray()) {
                        int off = raw.arrayOffset() + raw.readerIndex();
                        int len = raw.readableBytes();
                        encryptedCache = YsmCrypt.encryptServerCache(raw.array(), off, len, scan.key, hashes[0], hashes[1]);
                    } else {
                        encryptedCache = YsmCrypt.encryptServerCache(serialized.toArray(), scan.key, hashes[0], hashes[1]);
                    }
                }
                Files.write(cacheFile, encryptedCache, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                        StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
            }
            scan.validCacheFiles.add(cacheFileName);

            boolean isCustomSkinModel = BundledModels.usesPlayerSkin(modelId);

            return mapToDataClass(modelId, model, sourceFingerprint, isAuth, isCustomSkinModel);
        } catch (Exception e) {
            OpenYsmShowcase.LOGGER.error("Failed to process and cache model: " + modelId, e);
            return null;
        }
    }


    private static ServerModelData mapToDataClass(String modelId, RawYsmModel raw, String sourceFingerprint,
                                                  boolean isAuth, boolean isCustomSkinModel) {
        ServerModelInfo serverModelInfo = YSMClientMapper.buildModelInfo(raw);
        // Animations
        Map<String, String[]> animMap = new HashMap<>();
        for (Map.Entry<String, RawYsmModel.RawAnimationFile> e : raw.mainEntity.animationFiles.entrySet()) {
            animMap.put(e.getKey(), e.getValue().animations.keySet().toArray(new String[0]));
        }
        String[] texArr = raw.mainEntity.textures.keySet().toArray(new String[0]);
        ServerAnimationInfo animInfo = new ServerAnimationInfo(animMap, texArr);

        // Sub Entities
        Object[] projectiles = raw.projectiles.stream().map(v -> v.matchIds != null ? v.matchIds : new String[0]).toArray();
        Object[] vehicles = raw.vehicles.stream().map(v -> v.matchIds != null ? v.matchIds : new String[0]).toArray();
        return new ServerModelData(modelId, animInfo, projectiles, vehicles, serverModelInfo, isCustomSkinModel, isAuth,
                sourceFingerprint);
    }

    public static void nativeSyncModels(UUID[] uuids, String[] playerNames, String[] modelIds, Object callback) {
        initRateLimit();
        Map<UUID, Connection> requested = new LinkedHashMap<>();
        for (UUID uuid : uuids) {
            Connection connection = getPlayerConnection(uuid);
            if (connection != null) requested.put(uuid, connection);
        }
        YSMThreadPool.submitSync(() -> {
            try {
                for (var entry : requested.entrySet()) {
                    UUID uuid = entry.getKey();
                    Connection connection = entry.getValue();
                    if (getPlayerConnection(uuid) != connection) continue;
                    PlayerSyncState state = new PlayerSyncState(connection);
                    syncStates.put(uuid, state);
                    if (!shouldHideModelsFrom(uuid)) {
                        state.directorySnapshot.values().stream()
                                .filter(model -> !BundledModels.contains(model.getModelId()))
                                .forEach(state.allowedModels::add);
                    }
                    state.step = 1;

                    // HandshakePing
//                    byte[] garbage = new byte[16 + SECURE_RANDOM_S.nextInt(48)];
//                    SECURE_RANDOM_S.nextBytes(garbage);
//                    byte[] payload = new byte[2 + garbage.length + 1];
//                    payload[0] = (byte)(garbage.length & 0xFF);
//                    payload[1] = (byte)((garbage.length >> 8) & 0xFF);
//                    System.arraycopy(garbage, 0, payload, 2, garbage.length);
//                    payload[2 + garbage.length] = 0x01;
//
//                    var result = YsmCrypt.encrypt(payload, K0_SERVER, true);
//                    state.key1 = result.nextKey();
//
//                    sendModelData(uuid, state, ByteBuffer.wrap(result.data()), new PendingTransfer());
                    int garbageLen = 16 + theRandom.nextInt(48);
                    byte[] garbage = new byte[garbageLen];
                    theRandom.nextBytes(garbage);

                    try (YSMByteBuf outBuf = new YSMByteBuf(Unpooled.buffer())) {
                        outBuf.writeGarbageHeader(garbageLen, garbage);
                        outBuf.writeByte((byte) 0x01);
                        YsmCrypt.EncryptedPacket result = YsmCrypt.encrypt(outBuf.toArray(), YsmCrypt.publicKey, true);
                        state.key1 = result.nextKey();

                        sendModelData(uuid, state, ByteBuffer.wrap(result.data()), new PendingTransfer());
                    }
                }
//                if (callback != null) onAuthDataReceived(null, callback);
            } catch (Exception e) {
                OpenYsmShowcase.LOGGER.error("[YSM] Sync initiation failed", e);
            }
        });
    }

    public static boolean isClientOnlyHost() {
        if (PlatformAPI.isServer()) {
            return false;
        }
        return ClientOnlyHostBridge.isActive();
    }

    private static boolean shouldHideModelsFrom(UUID uuid) {
        return isClientOnlyHost() && !ClientOnlyHostBridge.isLocalHost(uuid);
    }

    private static void sendPacket03(UUID uuid, PlayerSyncState state) {
        boolean deferredDirectory = state.deferredDirectory;
        int garbageLen = 16 + theRandom.nextInt(48);
        byte[] garbage = new byte[garbageLen];
        theRandom.nextBytes(garbage);

        try (YSMByteBuf outBuf = new YSMByteBuf(Unpooled.buffer())) {
            outBuf.writeGarbageHeader(garbageLen, garbage);

            outBuf.writeVarInt(3); // Type
            outBuf.writeVarLong(0L); // 這個決定了cache資料夾的名稱

            outBuf.getRawBuf().writeBytes(serverKey);
            outBuf.getRawBuf().writeBytes(state.clientKey);

            Set<UUID> advertisedHashes = new HashSet<>();
            long catalog = 0;
            if (deferredDirectory) {
                do {
                    catalog = theRandom.nextLong();
                } while (catalog == 0);
                outBuf.writeVarInt(-1); // Deferred directories carry a catalog token before the entry count.
                outBuf.getRawBuf().writeLong(catalog);
            }
            outBuf.writeVarInt(state.allowedModels.size());
            for (ServerModelData model : state.allowedModels) {
                String sha256 = model.getLoadedModelData().getModelHash();
                long[] hashes = YsmCrypt.calculateModelHashes(sha256, serverKey);
                outBuf.writeVarLong(hashes[0]);
                outBuf.writeVarLong(hashes[1]);
                advertisedHashes.add(new UUID(hashes[0], hashes[1]));
                outBuf.writeString(model.getModelId());
                outBuf.writeVarInt(model.isAuth() ? 1 : 0);
                outBuf.writeVarInt(model.isCustomSkinModel() ? 1 : 0);
                outBuf.writeVarInt(32); // format
            }

            Collection<ServerPackData> visiblePacks = shouldHideModelsFrom(uuid) ? List.of() : packs.values();
            outBuf.writeVarInt(visiblePacks.size());
            for (ServerPackData pack : visiblePacks) {
                outBuf.writeString(pack.folderPath);

                // 寫入圖標資訊
                if (!deferredDirectory && pack.iconData != null) {
                    outBuf.writeVarInt(1);
                    outBuf.writeByteArray(pack.iconData);
                    outBuf.writeVarInt(pack.iconWidth);
                    outBuf.writeVarInt(pack.iconHeight);
                    outBuf.writeVarInt(pack.iconFormat);
                    outBuf.writeVarInt(1); // unkImageData
                } else {
                    outBuf.writeVarInt(0);
                }

                // 寫入基礎資訊
                if (pack.name != null || pack.description != null) {
                    outBuf.writeVarInt(1);
                    outBuf.writeString(pack.name != null ? pack.name : "");
                    outBuf.writeString(pack.description != null ? pack.description : "");
                } else {
                    outBuf.writeVarInt(0);
                }

                // 寫入語言本地化
                if (pack.lang != null && !pack.lang.isEmpty()) {
                    outBuf.writeVarInt(pack.lang.size());
                    for (Map.Entry<String, Map<String, String>> langEntry : pack.lang.entrySet()) {
                        outBuf.writeString(langEntry.getKey());
                        outBuf.writeVarInt(langEntry.getValue().size());
                        for (Map.Entry<String, String> kv : langEntry.getValue().entrySet()) {
                            outBuf.writeString(kv.getKey());
                            outBuf.writeString(kv.getValue());
                        }
                    }
                } else {
                    outBuf.writeVarInt(0);
                }
            }

            outBuf.writeVarInt(0);  // \0
            state.advertisedHashes = Set.copyOf(advertisedHashes);
            if (deferredDirectory) state.directory = new ServerDirectoryCatalog(catalog, advertisedHashes);

            YsmCrypt.EncryptedPacket result = YsmCrypt.encrypt(outBuf.toArray(), state.clientNextKey, false);
            sendModelData(uuid, state, ByteBuffer.wrap(result.data()), new PendingTransfer());
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public static void requestDirectoryBody(ServerPlayer sender, Connection connection, C2SCatalogRequest message) {
        UUID uuid = sender.getUUID();
        PlayerSyncState state = syncStates.get(uuid);
        if (state == null || !state.deferredDirectory || state.connection != connection || getPlayerConnection(uuid) != connection
                || NetworkHandler.getPlayerConnection(sender) != connection) return;
        ServerDirectoryCatalog directory = state.directory;
        if (directory == null) return;
        var transfer = new PendingTransfer();
        java.util.function.BooleanSupplier live = () -> syncStates.get(uuid) == state && state.directorySnapshot == CACHE_NAME_INFO
                && NetworkHandler.isConnectionValid(connection) && !shouldHideModelsFrom(uuid);
        directory.request(message, live, part -> live.getAsBoolean()
                && sendPacketReliably(connection, NetworkHandler.toClientboundPacket(part), transfer));
    }

    private static void sendPacket05(UUID uuid, PlayerSyncState state, List<long[]> requestedHashes) {
        if (shouldHideModelsFrom(uuid)) return;
        YSMThreadPool.submitSync(() -> {
            boolean permitAcquired = false;
            try {
                threadLimiter.acquire();
                permitAcquired = true;

                PendingTransfer transfer = new PendingTransfer();

                for (long[] hashes : requestedHashes) {
                    long hash1 = hashes[0];
                    long hash2 = hashes[1];
                    if (!state.advertisedHashes.contains(new UUID(hash1, hash2))) continue;
                    String fileName = String.format("%016x%016x", hash1, hash2);
                    Path file = ServerModelManager.CACHE_SERVER.resolve(fileName);

                    if (!Files.exists(file)) continue;

                    byte[] fileData = Files.readAllBytes(file);
                    int totalSize = fileData.length;
                    int maxChunkSize = 30720;
                    int chunkCount = (totalSize + maxChunkSize - 1) / maxChunkSize;
                    int chunkSize = (totalSize + chunkCount - 1) / chunkCount;

                    int offset = 0;

                    while (offset < totalSize) {
                        if (syncStates.get(uuid) != state) {
                            return;
                        }
                        int length = Math.min(chunkSize, totalSize - offset);

                        int garbageLen = 16 + theRandom.nextInt(48);
                        byte[] garbage = new byte[garbageLen];
                        theRandom.nextBytes(garbage);

                        try (YSMByteBuf outBuf = new YSMByteBuf(Unpooled.buffer())) {
                            outBuf.writeGarbageHeader(garbageLen, garbage);
                            outBuf.writeVarInt(5); // Type
                            outBuf.writeVarLong(hash1);
                            outBuf.writeVarLong(hash2);
                            outBuf.writeVarInt(totalSize);
                            outBuf.writeVarInt(offset);
                            outBuf.writeVarInt(length);
                            outBuf.getRawBuf().writeBytes(fileData, offset, length);
                            YsmCrypt.EncryptedPacket result = YsmCrypt.encrypt(outBuf.toArray(), state.key1, false);

//                            bandwidthLimiter.acquire(result.data().length); //TODO


                            // Stream chunks
                            boolean success = sendModelData(uuid, state, ByteBuffer.wrap(result.data()), transfer);
                            if (success) {
                                offset += length;
                            } else {
                                return;
                            }
                        }
                    }
                }
            } catch (Exception e) {
                OpenYsmShowcase.LOGGER.error("Failed to send model chunks to " + uuid, e);
            } finally {
                if (permitAcquired) {
                    threadLimiter.release();
                }
            }
        });
    }

    public static void nativeExportModel(String modelID, @Nullable String extra, @Nullable Consumer<ExportResult> callback) {
        YSMThreadPool.submit(() -> {
            try {
                ServerModelData modelData = CACHE_NAME_INFO.get(modelID);
                if (modelData == null) {
                    if (callback != null) {
                        callback.accept(new ExportResult(false, (Component) YSMNativeHelper.createTranslatableComponent("commands.openysm_showcase.export.failure",new Object[]{": " + modelID + "\n Model not found"}), "", "", 0));
                    }
                    return;
                }

                String sha256 = modelData.getLoadedModelData().getModelHash();
                long[] hashes = YsmCrypt.calculateModelHashes(sha256, serverKey);
                String cacheFileName = String.format("%016x%016x", hashes[0], hashes[1]);
                Path cacheFile = CACHE_SERVER.resolve(cacheFileName);

                if (!Files.exists(cacheFile)) {
                    if (callback != null) {
                        callback.accept(new ExportResult(false, Component.literal("Cache file missing for: " + modelID), "", "", 0));
                    }
                    return;
                }

                byte[] cacheData = Files.readAllBytes(cacheFile);
                CachePayload cachePayload = YsmCrypt.readInPlace(cacheData, serverKey);

                int coreDataLength;
                try (YSMBinaryDeserializer deserializer = new YSMBinaryDeserializer(cachePayload.data(), cachePayload.formatVersion())) {
                    deserializer.deserializeKeepOpen();
                    coreDataLength = deserializer.getReader().getOffset();
                }

                try (YSMByteBuf outBuf = new YSMByteBuf(Unpooled.buffer())) {
                    outBuf.writeDword(cachePayload.formatVersion());
                    outBuf.getRawBuf().writeBytes(cachePayload.data(), 0, coreDataLength);
                    outBuf.writeVarInt(cachePayload.formatVersion()); // version
                    outBuf.writeVarInt(1);
                    byte[] randBytes = new byte[8];
                    theRandom.nextBytes(randBytes);
                    StringBuilder sb = new StringBuilder(16);
                    for (byte b : randBytes) {
                        sb.append(String.format("%02x", b));
                    }
                    outBuf.writeString(sb.toString());
                    outBuf.writeVarLong(java.time.Instant.now().getEpochSecond());
                    outBuf.writeString(extra != null ? extra : "");
                    outBuf.writeVarInt(0);
                    byte[] rawBytes = new byte[outBuf.getRawBuf().readableBytes()];
                    outBuf.getRawBuf().readBytes(rawBytes);
                    byte[] finalEncrypted = YsmCrypt.encryptYsmFile(rawBytes);
                    Path exportPath = EXPORT.resolve(modelID + ".ysm");
                    Files.createDirectories(exportPath.getParent());
                    Files.write(exportPath, finalEncrypted);
                    if (callback != null) {
                        String displayPath = Paths.get("export", modelID + ".ysm").toString();
                        callback.accept(new ExportResult(true, null, displayPath, "", 0));
                    }
                }
            } catch (Exception e) {
                if (callback != null) {
                    callback.accept(new ExportResult(false, Component.literal("Export failed: " + e.getMessage()), "", "", 0));
                }
            }
        });
    }

    public static Optional<ServerModelData> getModelDefinition(String str) {
        return Optional.ofNullable(CACHE_NAME_INFO.get(str));
    }

    /** Existing bare ids keep their authored source when a real directory model owns that id. */
    public static String resolveLegacyDirectoryId(String id) {
        if (id == null || CACHE_NAME_INFO.containsKey(id) || !BundledModels.PATHS.contains(id)) return id;
        String builtin = BundledModels.key(id);
        return CACHE_NAME_INFO.containsKey(builtin) ? builtin : id;
    }

    public static @Nullable String getShowcaseDirectoryFingerprint(String resolvedModelId) {
        ServerModelData model = CACHE_NAME_INFO.get(resolvedModelId);
        return model == null ? null : model.getSourceFingerprint();
    }

    public static Map<String, ServerModelData> getServerModelInfo() {
        return CACHE_NAME_INFO;
    }

    public static Set<String> getAuthModels() {
        return AUTH_MODELS;
    }

    public static void onServerStarted(MinecraftServer server) {
        currentServer = server;
    }

    public static void onServerStopping(MinecraftServer server) {
        if (currentServer == server) {
            currentServer = null;
            syncStates.clear();
        }
    }

    public static @Nullable MinecraftServer getCurrentServer() {
        return currentServer;
    }

    public static boolean canReuseLoadedModels() {
        if (!initialized || loadedSourceState == null) return false;
        try {
            return loadedSourceState.equals(computeModelSourceState());
        } catch (IOException e) {
            return false;
        }
    }

    private static String computeModelSourceState() throws IOException {
        MessageDigest digest = newSha256();
        addSourceTreeState(SERVER_MODELS, "server-models", digest);
        addSourceTreeState(AUTH, "auth", digest);
        return HexFormat.of().formatHex(digest.digest());
    }

    private static void addSourceTreeState(Path root, String group, MessageDigest digest) throws IOException {
        if (!Files.isDirectory(root)) return;
        try (Stream<Path> stream = Files.walk(root, FileVisitOption.FOLLOW_LINKS)) {
            for (Path file : stream.filter(Files::isRegularFile).sorted(Comparator.comparing(path -> root.relativize(path).toString())).toList()) {
                String relative = group + '/' + root.relativize(file).toString().replace('\\', '/');
                digest.update(relative.getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
                digest.update(Long.toString(Files.size(file)).getBytes(StandardCharsets.US_ASCII));
                digest.update((byte) 0);
                digest.update(Long.toString(Files.getLastModifiedTime(file).toMillis()).getBytes(StandardCharsets.US_ASCII));
                digest.update((byte) 0);
            }
        }
    }

    public static void requestPlayerAuth(ServerPlayer serverPlayer, @Nullable Consumer<UUIDComponentData> consumer) {
        MinecraftServer currentServer = serverPlayer.level().getServer();
        currentServer.execute(() -> {
            if (!NetworkHandler.isPlayerConnected(serverPlayer)) {
                return;
            }
            List<ServerPlayer> players = currentServer.getPlayerList().getPlayers();
            ArrayList<FloatReferencePair<ServerPlayer>> arrayList = new ArrayList<>();
            for (ServerPlayer serverPlayer2 : players) {
                if (serverPlayer2.level().dimensionType() == serverPlayer.level().dimensionType()) {
                    arrayList.add(FloatReferencePair.of(serverPlayer2.distanceTo(serverPlayer), serverPlayer2));
                }
            }
            arrayList.sort((a, b) -> Float.compare(a.firstFloat(), b.firstFloat()));
            nativeSyncModels(new UUID[]{serverPlayer.getUUID()}, new String[]{serverPlayer.getGameProfile().name()}, collectPlayerModelIds(arrayList.stream().map(it.unimi.dsi.fastutil.Pair::second).toList()), consumer);
        });
    }

    public static boolean loadModels(@Nullable Consumer<ModelLoadResult> consumer, @Nullable Consumer<UUIDComponentData> consumer2) {
        Consumer<ModelLoadResult> action = modelLoadResult -> {
            if (consumer != null) {
                consumer.accept(modelLoadResult);
            }
            MinecraftServer currentServer = getCurrentServer();
            if (currentServer == null) {
                return;
            }
            currentServer.execute(() -> {
                List<ServerPlayer> players = currentServer.getPlayerList().getPlayers();
                for (ServerPlayer value : players) {
                    validatePlayerModel(value);
                }
                nativeSyncModels(players.stream().filter(NetworkHandler::isPlayerConnected).map((player) -> player.getUUID()).toArray(i -> new UUID[i]), players.stream().filter(NetworkHandler::isPlayerConnected).map(serverPlayer -> serverPlayer.getGameProfile().name()).toArray(i2 -> new String[i2]), collectPlayerModelIds(players), consumer2);
            });
        };
        return scanServedModels(action, false);
    }

    private static String[] collectPlayerModelIds(Collection<ServerPlayer> collection) {
        return collection.stream().filter(NetworkHandler::isPlayerConnected).map(serverPlayer -> ModelInfoCapability.get(serverPlayer).map(ModelInfoCapability::getModelId)).filter(Optional::isPresent).map(Optional::get).distinct().toArray(String[]::new);
    }

    private static void onModelLoadComplete(ModelLoadResult modelLoadResult, @Nullable Object obj) {
        Consumer<ModelLoadResult> consumer = (Consumer<ModelLoadResult>) obj;
        MinecraftServer currentServer = getCurrentServer();
        if (modelLoadResult.isSuccess()) {
            IntOpenHashSet hashes = new IntOpenHashSet(modelLoadResult.getModelDefinitions().size());
            for (ServerModelData data : modelLoadResult.getModelDefinitions().values()) {
                hashes.add(data.getLoadedModelData().getHashId());
            }
            modelHashSet = hashes;
        }
        if (currentServer != null) {
            currentServer.execute(() -> {
                if (modelLoadResult.isSuccess()) {
                    CACHE_NAME_INFO = modelLoadResult.getModelDefinitions();
                    AUTH_MODELS = modelLoadResult.getAuthModelIds();
                    ShowcaseServer.catalogChanged(currentServer);
                }
                initialized = modelLoadResult.isSuccess();
                if (consumer != null) {
                    YSMThreadPool.submit(() -> consumer.accept(modelLoadResult));
                }
            });
            return;
        }
        if (modelLoadResult.isSuccess()) {
            CACHE_NAME_INFO = modelLoadResult.getModelDefinitions();
            AUTH_MODELS = modelLoadResult.getAuthModelIds();
        }
        initialized = modelLoadResult.isSuccess();
        if (consumer != null) {
            consumer.accept(modelLoadResult);
        }
    }

    public static void endPlayerSync(UUID uuid, Connection connection) {
        syncStates.computeIfPresent(uuid, (id, state) -> state.connection == connection ? null : state);
    }

    private static Connection getPlayerConnection(UUID uuid) {
        ServerPlayer player;
        MinecraftServer currentServer = getCurrentServer();
        if (currentServer == null || (player = currentServer.getPlayerList().getPlayer(uuid)) == null) {
            return null;
        }
        ServerGamePacketListenerImpl listener = player.connection;
        if (listener == null || !listener.isAcceptingMessages() || !YSMChannel.canSendToClientPlayer(player)) {
            return null;
        }
        Connection connection = NetworkHandler.getPlayerConnection(player);
        return NetworkHandler.isConnectionValid(connection) ? connection : null;
    }

    private static boolean sendModelData(UUID uuid, PlayerSyncState state, ByteBuffer byteBuffer, PendingTransfer pendingTransfer) {
        Connection connection = state.connection;
        if (syncStates.get(uuid) == state && NetworkHandler.isConnectionValid(connection)) {
            for (Packet<?> packet : NetworkHandler.toClientboundPackets(new S2CModelSyncPayload(byteBuffer))) {
                if (syncStates.get(uuid) != state || !NetworkHandler.isConnectionValid(connection)
                        || !sendPacketReliably(connection, packet, pendingTransfer)) {
                    return false;
                }
            }
            return true;
        }
        return false;
    }

    private static boolean sendPacketReliably(Connection connection, Packet<?> packet, PendingTransfer pendingTransfer) {
        Channel channel = ((ConnectionAccessor) connection).openysm_showcase$getChannel();
        if (channel == null || !channel.isActive()) {
            return false;
        }
        if (channel.eventLoop().inEventLoop()) {
            OpenYsmShowcase.LOGGER.error("[YSM] Refusing to wait for a packet from its Netty event loop");
            return false;
        }

        if (!pendingTransfer.hasStarted) {
            ChannelOutboundBuffer outbound = channel.unsafe().outboundBuffer();
            if (outbound == null) {
                return false;
            }
            pendingTransfer.hasStarted = true;
            pendingTransfer.pendingBytes = outbound.totalPendingWriteBytes() + 65536;
        }

        final AtomicInteger atomicInteger = new AtomicInteger(0);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (connection.isConnected() && channel.isActive() && System.nanoTime() < deadline) {
            ChannelOutboundBuffer outbound = channel.unsafe().outboundBuffer();
            if (outbound == null) {
                return false;
            }
            if (outbound.totalPendingWriteBytes() > pendingTransfer.pendingBytes) {
                if (!YSMThreadPool.awaitTermination(10)) {
                    return false;
                }
            } else {
                try {
                    connection.send(packet, (ChannelFutureListener) future -> atomicInteger.set(future.isSuccess() ? 1 : -1));
                    while (atomicInteger.get() == 0
                            && connection.isConnected()
                            && channel.isActive()
                            && System.nanoTime() < deadline) {
                        if (!YSMThreadPool.awaitTermination(5)) {
                            return false;
                        }
                    }
                    if (atomicInteger.get() == 1) {
                        return true;
                    }
                    if (atomicInteger.get() == 0 && connection.isConnected() && channel.isActive()) {
                        OpenYsmShowcase.LOGGER.warn("[YSM] Timed out waiting for a model packet to be sent");
                    }
                    return false;
                } catch (Throwable th) {
                    th.printStackTrace();
                    return false;
                }
            }
        }
        return false;
    }

    public static Pair<String, String> getDefaultModelConfig() {
        if (ServerConfig.DEFAULT_MODEL_ID == null || ServerConfig.DEFAULT_MODEL_TEXTURE == null) {
            return Pair.of("default", "default");
        }
        String defaultModelId;
        String defaultTexture;
        try {
            defaultModelId = ServerConfig.DEFAULT_MODEL_ID.get();
            defaultTexture = ServerConfig.DEFAULT_MODEL_TEXTURE.get();
        } catch (IllegalStateException notLoaded) {
            // CCA also creates player components when joining a vanilla server, without synced server config.
            return Pair.of("default", "default");
        }
        if (defaultTexture.toLowerCase().endsWith(".png") && defaultTexture.length() > 4) {
            defaultTexture = defaultTexture.substring(0, defaultTexture.length() - 4);
        }
        if (!initialized) {
            return Pair.of(defaultModelId, defaultTexture);
        }
        defaultModelId = resolveLegacyDirectoryId(defaultModelId);
        ServerModelData modelData = CACHE_NAME_INFO.get(defaultModelId);
        if (modelData == null) {
            return Pair.of("default", "default");
        }
        if (!modelData.getModelInfo().getTextures().contains(defaultTexture)) {
            if (modelData.getModelInfo().getTextures().contains(modelData.getLoadedModelData().getModelProperties().getDefaultTexture())) {
                defaultTexture = modelData.getLoadedModelData().getModelProperties().getDefaultTexture();
            } else {
                defaultTexture = modelData.getModelInfo().getTextures().get(0);
            }
        }
        return Pair.of(defaultModelId, defaultTexture);
    }

    private static void onAuthDataReceived(UUIDComponentData uuidComponentData, @Nullable Object obj) {
        Consumer consumer = (Consumer) obj;
        if (consumer != null) {
            consumer.accept(uuidComponentData);
        }
    }

    public static void validatePlayerModel(ServerPlayer serverPlayer) {
        if (!CACHE_NAME_INFO.isEmpty()) {
            ModelInfoCapability.get(serverPlayer).ifPresent(modelInfoCap -> {
                AuthModelsCapability.get(serverPlayer).ifPresent(authModelsCap -> {
                    if (authModelsCap.getAuthModels().removeIf(str -> !CACHE_NAME_INFO.containsKey(str))) {
                        NetworkHandler.sendToClientPlayer(new S2CSyncAuthModelsPacket(authModelsCap.getAuthModels()), serverPlayer);
                    }
                    String modelId = resolveLegacyDirectoryId(modelInfoCap.getModelId());
                    if (!getServerModelInfo().containsKey(modelId) || ((AUTH_MODELS.contains(modelId) && !authModelsCap.containsModel(modelId)) || !CACHE_NAME_INFO.get(modelId).getModelInfo().getTextures().contains(modelInfoCap.getSelectTexture()))) {
                        modelInfoCap.resetToDefault();
                        ShowcaseServer.legacyOverrideChanged(serverPlayer);
                    } else if (!modelId.equals(modelInfoCap.getModelId())) {
                        modelInfoCap.setModelAndTexture(modelId, modelInfoCap.getSelectTexture());
                        ShowcaseServer.legacyOverrideChanged(serverPlayer);
                    }
                    modelInfoCap.retainAnimationKeys(modelHashSet);
                });
            });
        }
    }

    public static Map<String, ServerPackData> getPacks() {
        return packs;
    }

    private static class PendingTransfer {
        public long pendingBytes;

        public boolean hasStarted = false;

        private PendingTransfer() {
        }
    }
}
