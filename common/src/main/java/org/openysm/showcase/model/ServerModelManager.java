package org.openysm.showcase.model;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.capability.AuthModelsCapability;
import org.openysm.showcase.capability.ModelInfoCapability;
import org.openysm.showcase.model.export.ExportResult;
import org.openysm.showcase.config.ServerConfig;
import org.openysm.showcase.mixin.ConnectionAccessor;
import org.openysm.showcase.model.format.ServerAnimationInfo;
import org.openysm.showcase.model.format.ServerModelData;
import org.openysm.showcase.model.format.ServerModelInfo;
import org.openysm.showcase.model.format.ServerPackInfo;
import org.openysm.showcase.model.format.UUIDComponentData;
import org.openysm.showcase.network.NetworkHandler;
import org.openysm.showcase.network.message.C2SCatalogRequest;
import org.openysm.showcase.network.message.S2CModelSyncPayload;
import org.openysm.showcase.network.message.S2CSyncAuthModelsPacket;
import org.openysm.showcase.resource.YSMBinaryDeserializer;
import org.openysm.showcase.resource.YSMBinarySerializer;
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
import java.util.stream.Stream;
import java.util.zip.ZipException;

import static org.openysm.showcase.model.ModelCatalogScanner.*;

public final class ServerModelManager {
    /**
     * 配置相关文件夹
     */
    public static final Path FOLDER = ModelStoragePaths.SERVER_ROOT;

    /**
     * 自定义模型所放置的文件夹
     */
    public static final Path SERVER_MODELS = ModelStoragePaths.SERVER_PUBLIC_MODELS;
    public static final Path AUTH = ModelStoragePaths.SERVER_AUTHORIZED_MODELS;
    public static final Path EXPORT = ModelStoragePaths.SERVER_ROOT.resolve("exports");

    /**
     * 生成缓存文件的文件夹
     */
    public static final Path CACHE_SERVER = ModelStoragePaths.SERVER_CACHE;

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
    private static final Map<String, ServerPackInfo> packs = new ConcurrentHashMap<>();
    private static final SecureRandom theRandom = new SecureRandom();
    public static volatile byte[] serverKey;
    private static volatile boolean initialized = false;
    private static volatile String loadedSourceState;


    private static volatile BundledModelVisibility bundledVisibility = BundledModelVisibility.load(ModelStoragePaths.SERVER_BUNDLED_BLACKLIST);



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


    public static void bootstrapSources() throws IOException {
        ModelStoragePaths.bootstrapServer();

        Path blacklistFile = ModelStoragePaths.SERVER_BUNDLED_BLACKLIST;
        if (Files.notExists(blacklistFile, LinkOption.NOFOLLOW_LINKS)) {
            String content =
                    "# OpenYSM Showcase - 内置模型黑名单配置文件\n" +
                            "# OpenYSM Showcase - Built-in Model Blacklist Configuration File\n" +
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
                            "# - 配置文件位置：<游戏目录>/config/openysm_showcase_server/blacklist.txt\n" +
                            "# - 以 # 开头的行被视为注释，不会被处理\n" +
                            "# - 每行一个规则，使用正则表达式匹配模型的完整解压路径\n" +
                            "#\n" +
                            "# Important Notes:\n" +
                            "# - The default model uses special loading mechanism and cannot be disabled via blacklist\n" +
                            "# - Config file location: <game_directory>/config/openysm_showcase_server/blacklist.txt\n" +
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
            Files.writeString(blacklistFile, content, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        }
        if (!Files.isRegularFile(blacklistFile, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Expected a regular bundled model blacklist: " + blacklistFile);
        }
        bundledVisibility = BundledModelVisibility.load(blacklistFile);
    }

    /** The real server, including the integrated memory host, owns the served model domain. */
    public static synchronized void startHosting() throws IOException {
        bootstrapSources();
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

    public static boolean isBundledPickerHidden(String id) {
        return bundledVisibility.hides(id);
    }

    /** Only an unedited extraction in the builtin source directory is an alias of a shipped model. */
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
            this.deferredDirectory = true;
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
        try {
            rejectLinkedModelTree(SERVER_MODELS);
            rejectLinkedModelTree(AUTH);
        } catch (IOException unsafeTree) {
            OpenYsmShowcase.LOGGER.error("[YSM] Refusing to scan linked server model sources", unsafeTree);
            return false;
        }
        long begin = System.currentTimeMillis();
        ForkJoinPool pool = createLoadPool();
        try {
            var scan = new ModelScan(CACHE_SERVER, serverKey, packs, ModelStoragePaths.SERVER_CATALOG, false, false);
            packs.clear();
            pool.submit(() -> {
                scanBundledModels(scan, false, ServerModelManager::isBundledPickerHidden);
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

            // The renderer always binds the bare "default" ID to the preinstalled model.
            // Never advertise a user-authored directory model under that same identity.
            if (scan.models.remove(BuiltinDefaultAppearance.ID) != null) {
                scan.authIds.remove(BuiltinDefaultAppearance.ID);
                OpenYsmShowcase.LOGGER.warn("Ignoring directory model with reserved ID {}; rename the source to publish it",
                        BuiltinDefaultAppearance.ID);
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

    private static void rejectLinkedModelTree(Path root) throws IOException {
        Path config = ModelStoragePaths.CONFIG.toAbsolutePath().normalize();
        Path normalizedRoot = root.toAbsolutePath().normalize();
        Path current = normalizedRoot;
        while (current != null && !current.equals(config)) {
            if (Files.isSymbolicLink(current)) throw new IOException("Model source path contains a symbolic link: " + current);
            current = current.getParent();
        }
        if (current == null || !normalizedRoot.startsWith(config)) throw new IOException("Model source is outside the configured server root: " + root);
        if (Files.notExists(root, LinkOption.NOFOLLOW_LINKS)) return;
        try (var paths = Files.walk(root)) {
            Path linked = paths.filter(Files::isSymbolicLink).findFirst().orElse(null);
            if (linked != null) throw new IOException("Model source contains a symbolic link: " + linked);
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
        return IntegratedHostPolicy.clientOnly();
    }

    private static boolean shouldHideModelsFrom(UUID uuid) {
        return isClientOnlyHost() && !IntegratedHostPolicy.isLocalHost(uuid);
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

            Collection<ServerPackInfo> visiblePacks = shouldHideModelsFrom(uuid) ? List.of() : packs.values();
            outBuf.writeVarInt(visiblePacks.size());
            for (ServerPackInfo pack : visiblePacks) {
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

    public static boolean isBuiltinDefaultModel(String model) {
        return BuiltinDefaultAppearance.ID.equals(model);
    }

    /** Validates preinstalled and authored appearance references without offering a model body. */
    public static @Nullable String getShowcaseDirectoryTexture(String model, String texture, boolean allowDefault) {
        if (isBuiltinDefaultModel(model)) return BuiltinDefaultAppearance.texture(texture, allowDefault);
        var record = CACHE_NAME_INFO.get(model);
        if (record == null) return null;
        var textures = record.getModelInfo().getTextures();
        if (allowDefault && texture.isEmpty() && !textures.isEmpty()) {
            String preferred = record.getLoadedModelData().getModelProperties().getDefaultTexture();
            texture = textures.contains(preferred) ? preferred : textures.getFirst();
        }
        return textures.contains(texture) ? texture : null;
    }

    public static @Nullable String getShowcaseDirectoryFingerprint(String resolvedModelId) {
        if (BuiltinDefaultAppearance.ID.equals(resolvedModelId)) return BuiltinDefaultAppearance.fingerprint();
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
            rejectLinkedModelTree(SERVER_MODELS);
            rejectLinkedModelTree(AUTH);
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
        String selected = getShowcaseDirectoryTexture(defaultModelId, defaultTexture, false);
        if (selected == null) selected = getShowcaseDirectoryTexture(defaultModelId, "", true);
        return selected == null ? Pair.of(BuiltinDefaultAppearance.ID, BuiltinDefaultAppearance.preferred())
                : Pair.of(defaultModelId, selected);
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

    public static Map<String, ServerPackInfo> getPacks() {
        return packs;
    }

    private static class PendingTransfer {
        public long pendingBytes;

        public boolean hasStarted = false;

        private PendingTransfer() {
        }
    }
}
