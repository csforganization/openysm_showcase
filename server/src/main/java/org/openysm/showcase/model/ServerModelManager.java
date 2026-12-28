package org.openysm.showcase.model;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.capability.ModelInfoCapability;
import org.openysm.showcase.model.export.ExportResult;
import org.openysm.showcase.config.ServerConfig;
import org.openysm.showcase.mixin.ConnectionAccessor;
import org.openysm.showcase.model.format.ServerModelData;
import org.openysm.showcase.model.format.ServerPackInfo;
import org.openysm.showcase.network.NetworkHandler;
import org.openysm.showcase.network.message.C2SCatalogRequest;
import org.openysm.showcase.network.message.C2SModelSyncPayload;
import org.openysm.showcase.network.message.S2CModelSyncPayload;
import org.openysm.showcase.resource.YSMBinaryDeserializer;
import org.openysm.showcase.publication.server.ShowcaseServer;
import org.openysm.showcase.util.YSMNativeHelper;
import org.openysm.showcase.util.YSMThreadPool;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.apache.commons.lang3.tuple.Pair;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.internal.api.PlatformAPI;
import org.openysm.showcase.internal.api.network.YSMChannel;
import org.openysm.showcase.internal.security.YSMByteBuf;
import org.openysm.showcase.internal.security.YsmCrypt;
import org.openysm.showcase.internal.security.YsmCrypt.CachePayload;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.Stream;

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
    public static final Path EXPORT = ModelStoragePaths.SERVER_ROOT.resolve("exports");

    /**
     * 生成缓存文件的文件夹
     */
    public static final Path CACHE_SERVER = ModelStoragePaths.SERVER_CACHE;

    private static final ServerDirectorySnapshot EMPTY = new ServerDirectorySnapshot(Map.of(), Map.of(), new byte[0]);
    private static volatile ServerDirectorySnapshot directory = EMPTY;
    private static final Map<UUID, PlayerSyncState> syncStates = new ConcurrentHashMap<>();
    private static final DirectoryWorkQueue directoryWork = new DirectoryWorkQueue(YSMThreadPool::submitSync);
    private static final AtomicLong exchanges = new AtomicLong();
    private static volatile MinecraftServer currentServer;
    private static final AtomicReference<MinecraftServer> reloadOwner = new AtomicReference<>();
    private static final SecureRandom theRandom = new SecureRandom();
    public static volatile byte[] serverKey;
    private static volatile boolean initialized = false;
    private static volatile String loadedSourceState;

    private static volatile BundledModelVisibility bundledVisibility = BundledModelVisibility.load(ModelStoragePaths.SERVER_BUNDLED_BLACKLIST);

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
        try {
            bootstrapSources();
            byte[] key = loadServerKey();
            if (!Arrays.equals(serverKey, key)) loadedSourceState = null;
            serverKey = key;
            if (!canReuseLoadedModels()) {
                var initial = scanServedModels(null);
                if (initial == null) throw new IOException("Could not load the served model catalog");
                installDirectory(initial);
            }
        } catch (IOException | DirectoryIteratorException | SecurityException failure) {
            // An integrated server can be re-opened in the same JVM. Do not fall back to a previous
            // world's catalog, and do not issue a replacement for a damaged server index.
            directory = EMPTY;
            serverKey = null;
            initialized = false;
            loadedSourceState = null;
            clearSyncStates();
            throw failure;
        }
    }

    public static boolean isHosting() {
        return initialized && currentServer != null;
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
        if (!Files.isRegularFile(serverIndex, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Expected a regular server index: " + serverIndex);
        }
        try (var input = Files.newInputStream(serverIndex, LinkOption.NOFOLLOW_LINKS)) {
            // A normal index is a single short JSON object. Bound reads of a damaged backup.
            byte[] bytes = input.readNBytes(65537);
            if (bytes.length > 65536) throw new IOException("Oversized server index: " + serverIndex);
            String json = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            JsonObject index = JsonParser.parseString(json).getAsJsonObject();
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

    static final class PlayerSyncState {
        final long exchange = exchanges.incrementAndGet();
        final Connection connection;
        final ServerDirectorySnapshot snapshot;
        final boolean visible;
        final AtomicBoolean replyQueued = new AtomicBoolean();
        volatile byte[] pendingReplyKey;
        volatile ServerDirectoryCatalog directory;

        PlayerSyncState(Connection connection, ServerDirectorySnapshot snapshot, boolean visible) {
            this.connection = connection;
            this.snapshot = snapshot;
            this.visible = visible;
        }
    }

    // The main server thread installs a session before submitting any work. Workers can only use it,
    // never install it again after a disconnect, a replacement connection or a catalog reload.
    static PlayerSyncState beginSync(UUID uuid, Connection connection) {
        var state = new PlayerSyncState(connection, directory, !shouldHideModelsFrom(uuid));
        synchronized (directoryWork) {
            syncStates.put(uuid, state);
            directoryWork.cancel(uuid);
        }
        return state;
    }

    static boolean current(UUID uuid, PlayerSyncState state) {
        return syncStates.get(uuid) == state && state.snapshot == directory
                && NetworkHandler.isConnectionValid(state.connection) && (!state.visible || !shouldHideModelsFrom(uuid));
    }

    public static void queueDirectoryReply(UUID uuid, Connection connection, C2SModelSyncPayload reply) {
        PlayerSyncState state = syncStates.get(uuid);
        if (state == null || state.connection != connection || reply.exchange() != state.exchange
                || state.pendingReplyKey == null || !current(uuid, state)
                || !state.replyQueued.compareAndSet(false, true)) return;
        try {
            boolean queued = directoryWork.submit(uuid, () -> syncStates.get(uuid) == state, () -> {
                try {
                    if (current(uuid, state) && state.pendingReplyKey != null) handleDirectoryReply(uuid, state, reply.data());
                } finally {
                    state.replyQueued.set(false);
                }
            });
            if (!queued) state.replyQueued.set(false);
        } catch (RejectedExecutionException closing) {
            state.replyQueued.set(false);
        }
    }

    private static void handleDirectoryReply(UUID uuid, PlayerSyncState state, byte[] packetBytes) {
        try {
            byte[] decrypted = YsmCrypt.decrypt(packetBytes, state.pendingReplyKey);
            if (decrypted == null || decrypted.length < 56) return;
            int payloadLength = decrypted.length - 56;
            try (YSMByteBuf buf = new YSMByteBuf(Unpooled.wrappedBuffer(decrypted, 0, payloadLength))) {
                buf.skipGarbageHeader();
                var raw = buf.getRawBuf();
                if (raw.readableBytes() != 2 || raw.readByte() != 0x02 || raw.readByte() != 0) return;
            }
            state.pendingReplyKey = null;
            if (current(uuid, state)) sendPacket03(uuid, state, Arrays.copyOfRange(decrypted, payloadLength, decrypted.length));
        } catch (Exception e) {
            if (state.pendingReplyKey == null) removeSyncState(uuid, state);
            OpenYsmShowcase.LOGGER.error("[YSM] Server sync error for " + uuid, e);
        }
    }

    private record ScannedDirectory(ModelLoadResult result, ServerDirectorySnapshot snapshot, @Nullable String sourceState) {}

    // Startup and a previous integrated world's last scan share the cache directory. Serialize
    // their file work, but never acquire this lock on a running server's tick or stop path.
    private static synchronized @Nullable ScannedDirectory scanServedModels(@Nullable MinecraftServer owner) {
        boolean startup = owner == null;
        if (serverKey == null || !startup && owner != currentServer) return null;
        try {
            rejectLinkedModelTree(SERVER_MODELS);
        } catch (IOException | SecurityException unsafeTree) {
            OpenYsmShowcase.LOGGER.error("[YSM] Cannot scan the public model directory. Check permissions and symbolic links", unsafeTree);
            return null;
        }
        long begin = System.currentTimeMillis();
        try (ForkJoinPool pool = createLoadPool(!startup)) {
            var scan = new ModelScan(CACHE_SERVER, serverKey, new ConcurrentHashMap<>(), ModelStoragePaths.SERVER_CATALOG, false, false);
            scan.servedDirectory = true;
            pool.submit(() -> {
                scanBundledModels(scan, false, ServerModelManager::isBundledPickerHidden);
                scanSource(SERVER_MODELS, scan);
            }).get();

            if (!startup && owner != currentServer) return null;
            String reusableState = null;
            if (scan.incompleteTraversal) {
                // A temporary directory error during reload must not withdraw live
                // appearances or discard their motion state as if models were removed.
                OpenYsmShowcase.LOGGER.error("[YSM] Incomplete public model scan. No catalog changes applied.");
                return null;
            }
            if (scan.complete()) {
                try {
                    String sourceState = computeModelSourceState();
                    writeCatalog(ModelStoragePaths.SERVER_CATALOG, scan.catalog());
                    reusableState = sourceState;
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
                OpenYsmShowcase.LOGGER.warn("Ignoring directory model with reserved ID {}; rename the source to publish it",
                        BuiltinDefaultAppearance.ID);
            }
            Map<String, ServerModelData> orderedModels = new LinkedHashMap<>();
            scan.models.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> orderedModels.put(entry.getKey(), entry.getValue()));

            OpenYsmShowcase.LOGGER.info("[YSM] Loaded {} models in {}ms", orderedModels.size(), System.currentTimeMillis() - begin);
            ModelLoadResult result = new ModelLoadResult(true, null, orderedModels);

            return new ScannedDirectory(result,
                    new ServerDirectorySnapshot(result.getModelDefinitions(), scan.packs, serverKey), reusableState);
        } catch (Exception e) {
            OpenYsmShowcase.LOGGER.error("[YSM] Model loading failed", e);
            return null;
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
        if (!Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Missing or unreadable public model directory: " + root);
        }
        try (var paths = Files.walk(root)) {
            Path linked = paths.filter(Files::isSymbolicLink).findFirst().orElse(null);
            if (linked != null) throw new IOException("Model source contains a symbolic link: " + linked);
        } catch (UncheckedIOException traversal) {
            // Files.walk defers failures below the root until the stream is consumed.
            throw traversal.getCause();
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

    private static void syncPlayer(ServerPlayer player) {
        UUID uuid = player.getUUID();
        Connection connection = getPlayerConnection(uuid);
        if (connection == null || connection != NetworkHandler.getPlayerConnection(player)) return;
        PlayerSyncState state = beginSync(uuid, connection);
        try {
            directoryWork.submit(uuid, () -> syncStates.get(uuid) == state, () -> {
                if (!current(uuid, state)) {
                    removeSyncState(uuid, state);
                    return;
                }
                byte[] garbage = new byte[16 + theRandom.nextInt(48)];
                theRandom.nextBytes(garbage);
                try (YSMByteBuf outBuf = new YSMByteBuf(Unpooled.buffer())) {
                    outBuf.writeGarbageHeader(garbage.length, garbage);
                    outBuf.writeByte((byte) 0x01);
                    var result = YsmCrypt.encrypt(outBuf.toArray(), YsmCrypt.publicKey, true);
                    state.pendingReplyKey = result.nextKey();
                    if (!sendModelData(uuid, state, true, result.data())) removeSyncState(uuid, state);
                } catch (Exception e) {
                    removeSyncState(uuid, state);
                    OpenYsmShowcase.LOGGER.error("[YSM] Sync initiation failed for " + uuid, e);
                }
            });
        } catch (RejectedExecutionException closing) {
            removeSyncState(uuid, state);
        }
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

    private static void sendPacket03(UUID uuid, PlayerSyncState state, byte[] clientNextKey) throws Exception {
        var listing = state.snapshot.listing(state.visible);
        if (!current(uuid, state)) return;
        byte[] garbage = new byte[16 + theRandom.nextInt(48)];
        theRandom.nextBytes(garbage);
        try (YSMByteBuf outBuf = new YSMByteBuf(Unpooled.buffer())) {
            outBuf.writeGarbageHeader(garbage.length, garbage);
            outBuf.writeVarInt(3);
            outBuf.writeVarLong(0L);
            state.snapshot.writeKey(outBuf);
            byte[] clientKey = new byte[56];
            new Random(114514).nextBytes(clientKey);
            outBuf.getRawBuf().writeBytes(clientKey);
            long catalog;
            do {
                catalog = theRandom.nextLong();
            } while (catalog == 0);
            outBuf.writeVarInt(-1);
            outBuf.getRawBuf().writeLong(catalog);
            listing.write(outBuf);
            state.directory = new ServerDirectoryCatalog(catalog, listing.hashes());
            var result = YsmCrypt.encrypt(outBuf.toArray(), clientNextKey, false);
            if (!sendModelData(uuid, state, false, result.data())) removeSyncState(uuid, state);
        }
    }

    public static void requestDirectoryBody(ServerPlayer sender, Connection connection, C2SCatalogRequest message) {
        UUID uuid = sender.getUUID();
        PlayerSyncState state = syncStates.get(uuid);
        if (state == null || !state.visible || state.connection != connection || getPlayerConnection(uuid) != connection
                || NetworkHandler.getPlayerConnection(sender) != connection) return;
        ServerDirectoryCatalog directory = state.directory;
        if (directory == null) return;
        var channel = ((ConnectionAccessor) connection).openysm_showcase$getChannel();
        BooleanSupplier live = () -> current(uuid, state);
        var levelServer = sender.level().getServer();
        directory.request(message, live, (part, canContinue) -> {
            var packet = NetworkHandler.toClientboundPacket(part);
            var write = DirectoryOutbound.submit(channel, canContinue, listener -> connection.send(packet, listener));
            return write != null && write.await(canContinue);
        }, status -> levelServer.execute(() -> {
            var packet = NetworkHandler.toClientboundPacket(status);
            DirectoryOutbound.submit(channel, () -> live.getAsBoolean() && NetworkHandler.getPlayerConnection(sender) == connection,
                    listener -> connection.send(packet, listener));
        }));
    }

    public static void nativeExportModel(String modelID, @Nullable String extra, @Nullable Consumer<ExportResult> callback) {
        YSMThreadPool.submit(() -> {
            try {
                ServerModelData modelData = directory.models.get(modelID);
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
        return Optional.ofNullable(directory.models.get(str));
    }

    /** Existing bare ids keep their authored source when a real directory model owns that id. */
    public static String resolveLegacyDirectoryId(String id) {
        if (id == null || directory.models.containsKey(id) || !BundledModels.PATHS.contains(id)) return id;
        String builtin = BundledModels.key(id);
        return directory.models.containsKey(builtin) ? builtin : id;
    }

    public static boolean isBuiltinDefaultModel(String model) {
        return BuiltinDefaultAppearance.ID.equals(model);
    }

    /** Validates preinstalled and authored appearance references without offering a model body. */
    public static @Nullable String getShowcaseDirectoryTexture(String model, String texture, boolean allowDefault) {
        if (isBuiltinDefaultModel(model)) return BuiltinDefaultAppearance.texture(texture, allowDefault);
        var record = directory.models.get(model);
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
        ServerModelData model = directory.models.get(resolvedModelId);
        return model == null ? null : model.getSourceFingerprint();
    }

    public static Map<String, ServerModelData> getServerModelInfo() {
        return directory.models;
    }

    public static void onServerStarted(MinecraftServer server) {
        currentServer = server;
    }

    public static void onServerStopping(MinecraftServer server) {
        if (currentServer == server) {
            currentServer = null;
            reloadOwner.compareAndSet(server, null);
            clearSyncStates();
        }
    }

    public static @Nullable MinecraftServer getCurrentServer() {
        return currentServer;
    }

    public static boolean canReuseLoadedModels() {
        if (!initialized || loadedSourceState == null) return false;
        try {
            rejectLinkedModelTree(SERVER_MODELS);
            return loadedSourceState.equals(computeModelSourceState());
        } catch (IOException e) {
            return false;
        }
    }

    private static String computeModelSourceState() throws IOException {
        MessageDigest digest = newSha256();
        addSourceTreeState(SERVER_MODELS, "server-models", digest);
        return HexFormat.of().formatHex(digest.digest());
    }

    private static void addSourceTreeState(Path root, String group, MessageDigest digest) throws IOException {
        try (Stream<Path> stream = Files.walk(root)) {
            for (Path file : stream.filter(p -> Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
                    .sorted(Comparator.comparing(path -> root.relativize(path).toString())).toList()) {
                String relative = group + '/' + root.relativize(file).toString().replace('\\', '/');
                digest.update(relative.getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
                digest.update(Long.toString(Files.size(file)).getBytes(StandardCharsets.US_ASCII));
                digest.update((byte) 0);
                digest.update(Long.toString(Files.getLastModifiedTime(file).toMillis()).getBytes(StandardCharsets.US_ASCII));
                digest.update((byte) 0);
            }
        } catch (UncheckedIOException traversal) {
            throw traversal.getCause();
        }
    }

    public static void requestPlayerSync(ServerPlayer player) {
        MinecraftServer server = player.level().getServer();
        server.execute(() -> {
            if (server == currentServer) syncPlayer(player);
        });
    }

    /** Keep the previous directory usable until a complete scan can be applied on the game thread. */
    public static boolean loadModels(@Nullable Consumer<ModelLoadResult> consumer) {
        MinecraftServer server = currentServer;
        if (server == null || !initialized || !reloadOwner.compareAndSet(null, server)) return false;
        loadedSourceState = null;
        try {
            YSMThreadPool.submit(() -> {
                ScannedDirectory scanned = scanServedModels(server);
                if (server != currentServer) return;
                server.execute(() -> finishReload(server, scanned, consumer));
            });
            return true;
        } catch (RejectedExecutionException closing) {
            reloadOwner.compareAndSet(server, null);
            return false;
        }
    }

    private static void installDirectory(ScannedDirectory scanned) {
        directory = scanned.snapshot();
        loadedSourceState = scanned.sourceState();
        initialized = true;
    }

    private static void finishReload(MinecraftServer server, @Nullable ScannedDirectory scanned,
                                     @Nullable Consumer<ModelLoadResult> consumer) {
        if (server != currentServer || !reloadOwner.compareAndSet(server, null)) return;
        if (scanned == null) {
            if (consumer != null) consumer.accept(new ModelLoadResult(false,
                    Component.translatable("error.openysm_showcase.reload_failed"), null));
            return;
        }
        installDirectory(scanned);
        clearSyncStates();
        ShowcaseServer.catalogChanged(server);
        for (var player : server.getPlayerList().getPlayers()) {
            validatePlayerModel(player);
            if (NetworkHandler.isPlayerConnected(player)) syncPlayer(player);
        }
        if (consumer != null) consumer.accept(scanned.result());
    }

    public static void endPlayerSync(UUID uuid, Connection connection) {
        var state = syncStates.get(uuid);
        if (state != null && state.connection == connection) removeSyncState(uuid, state);
    }

    private static void removeSyncState(UUID uuid, PlayerSyncState state) {
        synchronized (directoryWork) {
            if (syncStates.remove(uuid, state)) directoryWork.cancel(uuid);
        }
    }

    private static void clearSyncStates() {
        synchronized (directoryWork) {
            syncStates.clear();
            directoryWork.clear();
        }
    }

    static int queuedDirectoryJobs() {
        return directoryWork.size();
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

    private static boolean sendModelData(UUID uuid, PlayerSyncState state, boolean offer, byte[] data) {
        if (!current(uuid, state)) return false;
        for (Packet<?> packet : NetworkHandler.toClientboundPackets(new S2CModelSyncPayload(state.exchange, offer, data))) {
            if (!current(uuid, state) || !sendPacketReliably(uuid, state, packet)) return false;
        }
        return true;
    }

    private static boolean sendPacketReliably(UUID uuid, PlayerSyncState state, Packet<?> packet) {
        Connection connection = state.connection;
        Channel channel = ((ConnectionAccessor) connection).openysm_showcase$getChannel();
        if (channel == null || !channel.isActive()) {
            return false;
        }
        if (channel.eventLoop().inEventLoop()) {
            OpenYsmShowcase.LOGGER.error("[YSM] Refusing to wait for a packet from its Netty event loop");
            return false;
        }

        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        BooleanSupplier live = () -> current(uuid, state) && channel.isActive() && System.nanoTime() - deadline < 0;
        while (live.getAsBoolean()) {
            var write = DirectoryOutbound.submit(channel, live, listener -> connection.send(packet, listener));
            if (write != null) return write.await(live);
            if (!YSMThreadPool.awaitTermination(10)) return false;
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

    public static void validatePlayerModel(ServerPlayer serverPlayer) {
        if (!directory.models.isEmpty()) {
            ModelInfoCapability.get(serverPlayer).ifPresent(modelInfoCap -> {
                String modelId = resolveLegacyDirectoryId(modelInfoCap.getModelId());
                ServerModelData model = directory.models.get(modelId);
                if (model == null || !model.getModelInfo().getTextures().contains(modelInfoCap.getSelectTexture())) {
                    modelInfoCap.resetToDefault();
                    ShowcaseServer.legacyOverrideChanged(serverPlayer);
                } else if (!modelId.equals(modelInfoCap.getModelId())) {
                    modelInfoCap.setModelAndTexture(modelId, modelInfoCap.getSelectTexture());
                    ShowcaseServer.legacyOverrideChanged(serverPlayer);
                }
                modelInfoCap.retainAnimationKeys(directory.animationKeys);
            });
        }
    }

    public static Map<String, ServerPackInfo> getPacks() {
        return directory.packs;
    }
}
