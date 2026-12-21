package org.openysm.showcase.publication.client;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.MaidIntegration;
import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.client.ClientModelManager;
import org.openysm.showcase.client.ClientOnlyMode;
import org.openysm.showcase.client.ClientOnlySelection;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.internal.api.network.fabric.client.YSMChannelClientImpl;
import org.openysm.showcase.model.BundledModels;
import org.openysm.showcase.model.ModelStoragePaths;
import org.openysm.showcase.publication.LookProtocol.*;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketSender;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.Connection;
import net.minecraft.client.player.LocalPlayer;
import org.openysm.showcase.capability.PlayerCapability;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.storage.LevelResource;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import static org.openysm.showcase.publication.LookProtocol.*;

/** Main-thread state for one play connection. Workers never read this state or send packets. */
public final class ShowcaseClient {
    private static final int MAX_REFERENCES = 1024;
    private static final int INITIAL_VIEW_TICKS = 2;
    private static final int VIEW_GRACE = 40;
    private static final int SELECT_RETRY_TICKS = 30;
    private static final int SELECT_ATTEMPTS = 5;
    private static final int HELLO_FAST_ATTEMPTS = 4;
    private static final int HELLO_FAST_INTERVAL = 40;
    private static final int HELLO_RETRY_INTERVAL = 160;
    private static final int RESTORE_CATALOG_TICKS = 40;
    private static final int RESTORE_DIRECTORY_TICKS = 20 * 30;
    private static final int TEXTURE_ACK_TICKS = 60;
    private static final ShowcaseClientTransfers TRANSFERS = new ShowcaseClientTransfers();
    private static Session current;
    private static long clock;

    private ShowcaseClient() {}

    public static void register() {
        ClientPlayNetworking.registerGlobalReceiver(BotPolicy.TYPE, (packet, context) -> {
            Session session = current;
            if (session != null && session.sender == context.responseSender() && session.live()
                    && session.accepts(Dialect.CURRENT) && session.usablePolicy() != null) {
                session.defaultBotMode = packet.mode();
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(BotTarget.TYPE, (target, context) -> {
            Session session = current;
            if (session == null || session.sender != context.responseSender() || !session.live()
                    || !session.accepts(Dialect.CURRENT) || session.usablePolicy() == null) return;
            session.syncLevel();
            if (session.maids == null) session.maids = new ShowcaseMaidClient(TRANSFERS, session,
                    session.client, session::usablePolicy, session.address, session.self);
            session.maids.bots.receive(target);
        });
        ClientPlayNetworking.registerGlobalReceiver(ToClient.TYPE, (packet, context) -> {
            Session session = current;
            if (session != null && session.sender == context.responseSender() && session.live()
                    && session.transportEligible() && session.accepts(Dialect.CURRENT)) {
                session.receive(packet.message());
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(V19ToClient.TYPE, (packet, context) -> {
            Session session = current;
            if (session != null && session.sender == context.responseSender() && session.live()
                    && session.transportEligible() && session.accepts(Dialect.V19)) {
                session.receive(packet.message());
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(V17ToClient.TYPE, (packet, context) -> {
            Session session = current;
            if (session != null && session.sender == context.responseSender() && session.live()
                    && session.transportEligible() && session.accepts(Dialect.V17)) {
                session.receive(packet.message());
            }
        });
        ClientPlayConnectionEvents.JOIN.register((listener, sender, client) -> client.execute(() -> {
            if (listener != client.getConnection()) return;
            close();
            current = new Session(listener, sender, client);
            current.hello();
            current.loadLocalCatalog();
        }));
        ClientPlayConnectionEvents.DISCONNECT.register((listener, client) -> client.execute(() -> {
            if (current != null && current.listener == listener) close();
        }));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            clock++;
            if (current != null) {
                if (!current.live()) close();
                else if (current.helloAttempts != 0 && !current.transportEligible()) {
                    var unpublished = current;
                    close();
                    current = new Session(unpublished.listener, unpublished.sender, client);
                    current.loadLocalCatalog();
                }
            }
            TRANSFERS.reap();
            if (current != null) current.tick();
            TRANSFERS.pruneCache(clock);
        });
    }

    private static void close() {
        Session previous = current;
        current = null;
        if (previous != null) {
            previous.flushPrivateAnimation();
            previous.clearRemote();
            TRANSFERS.reset();
        }
    }

    /** Transport advertisement only; publication requires a Policy received on this connection. */
    public static boolean negotiatedChannel() {
        var session = current;
        return session != null && session.canSendOnTransport();
    }

    static @Nullable ShowcaseMaidClient maids() {
        return current != null && current.live() ? current.maids : null;
    }

    public static Mode mode() { return current == null ? Mode.LOCAL : current.mode; }
    public static boolean available() { return policy() != null; }
    public static boolean inheritsDefaultMode() { return current != null && current.inheritsDefaultMode(); }
    public static boolean isRestoringAppearance() { return current != null && current.toRestore != null; }
    public static boolean isLocalVanilla() {
        if (current == null) return false;
        if (current.forced()) return current.own.kind() == Kind.FORCED_VANILLA;
        return current.mode == Mode.VANILLA;
    }
    public static boolean isServerForced() { return current != null && current.forced(); }
    public static boolean isLocalOverride() {
        return current != null && current.usesShowcaseSelection()
                && (policy() != null || current.localOverride || isLocalVanilla());
    }
    public static void onDirectoryCatalogReady(Connection connection) {
        Session session = current;
        if (session == null || session.listener.getConnection() != connection || !session.live()) return;
        if (session.mode == Mode.LOCAL && !session.forced() && !session.retainedLocalModel.isEmpty()) {
            ClientModelManager.requestDirectoryModel(session.retainedLocalModel);
        }
        Appearance selected = appearance(session.self);
        if (selected != null && switch (selected.kind()) {
            case DEFAULT, DIRECTORY, FORCED_DIRECTORY -> true;
            default -> false;
        }) ClientModelManager.requestDirectoryModel(selected.model());
    }

    public static Policy policy() { return current == null ? null : current.usablePolicy(); }
    public static ManagerPage manager() { return current == null ? null : current.manager; }
    public static @Nullable Mode managerBotMode() { return current == null ? null : current.managerBotMode; }
    static Mode defaultBotMode() {
        return current == null || current.defaultBotMode == null ? Mode.VANILLA : current.defaultBotMode;
    }

    public static long inspect(UUID target, long revision) {
        Session session = current;
        if (session == null || target == null || session.policy == null || !session.policy.operator()) return 0;
        long id = session.beginManagerRequest();
        if (id == 0 || !session.send(new Inspect(id, target, revision))) return 0;
        var previous = session.inspection;
        if (previous != null && previous.look() != null) TRANSFERS.retryInspection(previous.look().sha256());
        session.inspection = new ShowcaseInspection(id, target, revision);
        session.refreshWanted(false);
        return id;
    }

    public static void stopInspection(long requestId) {
        Session session = current;
        if (session != null && session.inspection != null && session.inspection.id == requestId) session.clearInspection();
    }

    private static ShowcaseInspection activeInspection() {
        Session session = current;
        return session != null && session.live() && session.policy != null && session.policy.operator() ? session.inspection : null;
    }

    public static Inspection inspection() {
        var preview = activeInspection();
        return preview == null ? null : preview.response();
    }

    public static ModelAssembly inspectionAssembly() {
        var preview = activeInspection();
        Appearance look = preview == null ? null : preview.look();
        if (look == null || look.kind() != Kind.CUSTOM) return null;
        ModelAssembly ownModel = current.inspectionLocalAssembly(look);
        return ownModel != null ? ownModel : TRANSFERS.assembly(look);
    }

    public static int inspectionDownloadPercent() {
        var preview = activeInspection();
        Appearance look = preview == null ? null : preview.look();
        return look == null || look.kind() != Kind.CUSTOM ? -1 : TRANSFERS.downloadPercent(current, look);
    }

    public static String inspectionStatus() {
        var preview = activeInspection();
        return preview == null ? "" : preview.transferStatus();
    }
    public static String status() {
        if (current == null) return "unavailable";
        String selection = selectionStatus(current);
        if (!selection.isEmpty()) return selection;
        if (current.policy == null) return connectionStatus();
        return current.pullStatus;
    }

    /** This advisory must not displace a publication error or disable public mode. */
    public static String compatibilityStatus() {
        Session session = current;
        if (session == null || !session.live() || session.usablePolicy() == null) return "";
        if (session.dialect != Dialect.CURRENT) return "compat_previous";
        return session.newerServerVersion > VERSION ? "compat_newer" : "";
    }

    /** An advertised Fabric channel can take longer to become usable than Minecraft login. */
    public static String connectionStatus() {
        Session session = current;
        if (session == null || !session.transportEligible() || !session.live()) return "unavailable";
        if (session.policy != null) return "";
        if (session.dialect() == null) return session.newerServerVersion() > VERSION
                ? "appearance_server_newer" : "appearance_channel_missing";
        return session.helloAttempts < HELLO_FAST_ATTEMPTS ? "appearance_handshake" : "appearance_no_reply";
    }

    /** The model picker reports only the owner's selection, never another player's download. */
    public static String publicationStatus() {
        if (current == null || current.mode != Mode.PUBLIC && !isRestoringAppearance()) return "";
        String selection = selectionStatus(current);
        if (!selection.isEmpty()) return selection;
        return compatibilityStatus();
    }

    private static String selectionStatus(Session session) {
        if ("restore_loading".equals(session.status) && !session.ownPullStatus.isEmpty()) return session.ownPullStatus;
        if (!session.status.isEmpty()) return session.status;
        if (session.toRestore != null && !session.forced()) return "restoring_appearance";
        return session.pendingSelect != null ? "waiting" : "";
    }

    public static void setMode(Mode next) {
        if (current != null && next != null) current.setMode(next);
    }

    public static boolean select(String modelId, String texture) {
        return current != null && current.select(modelId, texture);
    }

    public static boolean texture(String modelId, String value) {
        return current != null && current.texture(modelId, value);
    }

    public static long manage(int page) {
        Session session = current;
        if (session == null || session.policy == null || page < 0) return 0;
        long requestId = session.beginManagerRequest();
        return session.sendManagerRequest(requestId, new Manager(requestId, page));
    }

    public static long changeLimits(ManagerPage expected, Limits limits, Mode defaultMode, Mode defaultMaidMode,
                                    @Nullable Mode expectedBotMode, @Nullable Mode defaultBotMode,
                                    int publicLookExpiryDays, int maidDeathLookExpiryDays) {
        Session session = current;
        if (session == null || session.policy == null || !session.policy.operator() || expected == null
                || limits == null || !limits.valid() || defaultMode == null || defaultMaidMode == null
                || !validPublicLookExpiry(publicLookExpiryDays) || !validMaidDeathLookExpiry(maidDeathLookExpiryDays)) return 0;
        long requestId = session.beginManagerRequest();
        var change = new ChangeLimits(requestId, expected.page(), expected.limits(), limits,
                expected.defaultMode(), defaultMode, expected.defaultMaidMode(), defaultMaidMode,
                expected.publicLookExpiryDays(), publicLookExpiryDays,
                expected.maidDeathLookExpiryDays(), maidDeathLookExpiryDays);
        if (expectedBotMode == null) return session.sendManagerRequest(requestId, change);
        if (requestId == 0 || defaultBotMode == null || !session.canSendOnTransport()
                || !session.accepts(Dialect.CURRENT) || !ClientPlayNetworking.canSend(BotSettings.TYPE)) return 0;
        session.sender.sendPacket(new BotSettings(expectedBotMode, defaultBotMode, change));
        return session.trackManagerRequest(requestId);
    }

    public static long revoke(int page, UUID owner, long revision) {
        Session session = current;
        if (session == null || session.policy == null || page < 0 || owner == null || revision < 0) return 0;
        long requestId = session.beginManagerRequest();
        return session.sendManagerRequest(requestId, new Revoke(requestId, page, owner, revision));
    }

    /** Stop accepting a response for a UI request that has already timed out. */
    public static void abandonManagerRequest(long requestId) {
        if (requestId > 0 && current != null && current.outstandingManagerRequestId == requestId) {
            current.outstandingManagerRequestId = 0;
        }
    }

    public static Appearance appearance(UUID owner) {
        Session session = current;
        if (session == null || session.usablePolicy() == null || !session.live()
                || session.level != session.client.level) return null;
        if (owner.equals(session.self)) {
            Appearance own = session.own;
            if (session.forced()) return own;
            return session.mode == Mode.PUBLIC ? own : null;
        }
        Ref ref = session.references.get(owner);
        return ref == null ? null : ref.appearance;
    }

    /** Called only by the main world render path when a player would actually be drawn. */
    public static void observe(Player player) {
        Session session = current;
        if (session == null || !session.live() || session.level != session.client.level || player.level() != session.level) return;
        Ref ref = session.references.get(player.getUUID());
        if (ref == null || player.isRemoved() || !canSee(session.client, player)) return;
        if (ref.entity != null && ref.entity != player) return;
        ref.entity = player;
        ref.seen = clock;
        ref.distance = session.client.player == null ? 0 : session.client.player.distanceToSqr(player);
    }

    private static boolean canSee(Minecraft client, Player player) {
        return client.player != null && (!player.isInvisibleTo(client.player) || client.shouldEntityAppearGlowing(player));
    }

    static ModelAssembly remoteAssembly(Player player) {
        Session session = current;
        if (session == null || player.isRemoved() || player.level() != session.level) return null;
        if (player != session.client.player) {
            Ref ref = session.references.get(player.getUUID());
            if (ref == null || ref.entity != player) return null;
        }
        return remoteAssembly(player.getUUID());
    }

    public static ModelAssembly remoteAssembly(UUID owner) {
        Appearance appearance = appearance(owner);
        if (appearance == null || appearance.sha256().isEmpty()) return null;
        if (owner.equals(current.self) && current.ownSource != null) return null;
        Ref ref = current.references.get(owner);
        if (!owner.equals(current.self) && (!current.renderable(ref) || ref.seen < 0)) return null;
        return TRANSFERS.assembly(appearance);
    }

    /** Read only the body already retained by keepDisplayed; never request the superseded revision. */
    static @Nullable ModelAssembly retainedAssembly(Player player, Appearance shown) {
        var session = current;
        if (session == null || player == session.client.player) return null;
        var ref = session.references.get(player.getUUID());
        if (!session.renderable(ref) || ref.entity != player || ref.seen < 0
                || !ShowcaseModels.replacement(ref.appearance) || shown.kind() != Kind.CUSTOM
                || shown.revision() >= ref.appearance.revision() || !shown.player().equals(player.getUUID())) return null;
        return TRANSFERS.assembly(shown);
    }

    /** Keeps exact local sources used by a pending publication or by the visible player. */
    public static boolean retainsLocalPublicationSource(String id, String sourceHash) {
        var session = current;
        return session != null && session.policy != null && session.transportEligible()
                && session.mode == Mode.PUBLIC && !session.forced()
                && (session.ownSource != null && session.ownSource.matches(id, sourceHash)
                    || session.displayedOwnSource != null && session.displayedOwnSource.matches(id, sourceHash));
    }

    static @Nullable String localPublicationSource(Appearance look) {
        Session session = current;
        if (session == null) return null;
        if (session.own == look && session.ownSource != null) return session.ownSource.model();
        return ShowcaseModels.applied(session.client.player) == look && session.displayedOwnSource != null
                ? session.displayedOwnSource.model() : null;
    }

    static @Nullable Appearance approvedLocalLook(String model, String sourceHash) {
        Session session = current;
        if (session == null || !session.live() || !session.canCosmetics() || session.own.kind() != Kind.CUSTOM) return null;
        if (session.ownSource != null && session.ownSource.matches(model, sourceHash)) return session.own;
        var choice = session.resumeChoice;
        return choice != null && choice.packageHash().equals(session.own.sha256())
                && model.equals(ClientModelCatalog.localKey(choice.model())) && sourceHash.equals(choice.sourceHash())
                ? session.own : null;
    }

    public static boolean animationStateEnabled() {
        Session session = current;
        if (session == null) return false;
        return session.motionPersistenceEnabled();
    }

    static @Nullable PrivateAnimationStates privateAnimationStates() {
        return animationStateEnabled() ? current.privateAnimationStates() : null;
    }

    public static boolean sendAction(String name, int ticks) {
        return sendAction(name, ticks, false);
    }

    public static boolean sendAction(String name, int ticks, boolean hold) {
        Session session = current;
        if (session == null) return false;
        if (session.mode == Mode.VANILLA || session.forced()) return true;
        if (!validText(name) || ticks < 0 || ticks > MAX_ACTION_TICKS || name.isEmpty() && ticks != 0 || hold && ticks == 0) return false;
        if (session.canCosmetics()) {
            return session.send(new Cosmetics(session.intent, session.own.revision(), session.outgoingTexture(),
                    true, name, ticks, Map.of(), hold, false));
        }
        if (session.mode == Mode.LOCAL && session.preparePrivatePlayer()) {
            long now = session.level.getLevelData().getGameTime();
            session.privatePlayback = new Playback(name, name.isEmpty() ? 0 : now,
                    name.isEmpty() ? 0 : ticks == 0 ? -1 : now + ticks, false, session.privatePlayback.values(), hold, false);
            ShowcaseModels.applyOwnPrivateState(session.privatePlayback);
            session.savePrivatePlayer();
            return true;
        }
        if (isLocalOverride()) {
            ShowcaseModels.applyLocalAction(name, 0);
            return true;
        }
        return false;
    }

    public static boolean sendAnimationEvent(float[] arguments) {
        Session session = current;
        return session != null && session.canCosmetics() && validArguments(arguments)
                && session.send(new RunModelEvent(session.intent, session.own.revision(), arguments));
    }

    static void sendFormAction(FormInput form) {
        Session session = current;
        if (session != null && session.canCosmetics()) {
            session.send(new RunFormAction(session.intent, session.own.revision(), form));
        }
    }

    public static boolean sendValues(Map<String, ?> values) { return sendValues(values, false); }

    public static boolean sendValues(Map<String, ?> values, boolean configuration) {
        Session session = current;
        if (session == null) return false;
        if (session.forced()) return true;
        if (validValues(values)) {
            if (session.canCosmetics() && configuration) {
                session.send(new Cosmetics(session.intent, session.own.revision(), session.outgoingTexture(),
                        false, "", 0, Map.copyOf(values), false, true));
            } else if (session.canCosmetics() && !configuration) {
                session.queueValues(values);
            } else if (session.mode == Mode.LOCAL && session.preparePrivatePlayer()) {
                var merged = new HashMap<String, Object>(session.privatePlayback.values());
                merged.putAll(values);
                if (merged.size() <= MAX_VALUES && !merged.equals(session.privatePlayback.values())) {
                    session.privatePlayback = session.privatePlayback.withValues(Map.copyOf(merged));
                    session.savePrivatePlayer();
                }
                return true;
            }
        }
        return isLocalOverride();
    }

    private static boolean validText(String value) { return value != null && value.length() <= 128; }

    private static boolean validValues(Map<String, ?> values) {
        return values != null && values.size() <= MAX_VALUES
                && values.entrySet().stream().allMatch(e -> validStateValue(e.getKey(), e.getValue()));
    }

    private static String configuredAddress(Minecraft client) {
        var data = client.getCurrentServer();
        if (data == null || data.ip == null || data.ip.isBlank()) return null;
        String address = data.ip.trim();
        if (!ServerAddress.isValidAddress(address)) return null;
        ServerAddress parsed = ServerAddress.parseString(address);
        return parsed.getHost().toLowerCase(Locale.ROOT).replaceFirst("\\.$", "") + ":" + parsed.getPort();
    }

    private record Source(String model, String fingerprint) {
        boolean matches(String candidate, String hash) {
            return model.equals(candidate) && fingerprint.equals(hash);
        }
    }

    private static final class Ref {
        private Appearance appearance;
        private final long received = clock;
        private Player entity;
        private long seen = -1;
        private double distance;

        Ref(Appearance appearance) { this.appearance = appearance; }
    }

    private static final class Session implements ShowcaseClientTransfers.Connection {
        private final ClientPacketListener listener;
        private final PacketSender sender;
        private final Minecraft client;
        private final boolean remoteConnection;
        private final @Nullable String address;
        private final @Nullable String privateWorldScope;
        private final UUID self;
        private @Nullable ShowcaseMaidClient maids;
        private final Map<UUID, Ref> references = new HashMap<>();
        private final ShowcaseClientTransfers.Demand wanted = new ShowcaseClientTransfers.Demand();
        private final Map<String, Object> pendingValues = new HashMap<>();
        private ClientLevel level;
        private Mode mode = Mode.LOCAL;
        private Policy policy;
        private ManagerPage manager;
        private @Nullable Mode defaultBotMode;
        private @Nullable Mode managerBotMode;
        private Appearance own;
        private long intent;
        private Request pendingSelect;
        private ShowcasePreferences.Choice resumeChoice;
        private ShowcaseInspection inspection;
        private LocalPlayer boundPlayer;
        private long nextSelect;
        private int selectAttempts;
        private int helloAttempts;
        private long nextHello;
        private @Nullable Dialect dialect;
        private int newerServerVersion;
        private boolean preview;
        private @Nullable Source ownSource;
        private @Nullable Source displayedOwnSource;
        private boolean localOverride;
        private String retainedLocalModel = "";
        private String retainedLocalTexture = "";
        private String previewModel = "";
        private String previewSourceHash;
        private String submittedPackageHash;
        private String previewTexture = "";
        private String requestedDirectory;
        private String pendingTexture;
        private long pendingTextureDeadline;
        private String status = "";
        private String pullStatus = "";
        private String ownPullStatus = "";
        private long nextManagerRequestId;
        private long outstandingManagerRequestId;
        private ShowcasePreferences preferences;
        private ShowcasePreferences.Preference toRestore;
        private long restoreDeadline;
        private long restoreBindingStarted;
        private boolean localCatalogReady;
        private boolean userChoseAppearance;
        private boolean automaticMode;
        private boolean confirmFirstPublicUpload;
        private @Nullable PrivateAnimationStates privateStates;
        private @Nullable LocalPlayer privatePlayer;
        private String privateModel = "";
        private long privateGeneration;
        private Playback privatePlayback = Playback.EMPTY;

        Session(ClientPacketListener listener, PacketSender sender, Minecraft client) {
            this.listener = listener;
            this.sender = sender;
            this.client = client;
            remoteConnection = !listener.getConnection().isMemoryConnection();
            address = remoteConnection ? configuredAddress(client) : null;
            var integrated = remoteConnection ? null : client.getSingleplayerServer();
            privateWorldScope = integrated == null ? null
                    : "world:" + integrated.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
            self = listener.getLocalGameProfile().id();
            maids = MaidIntegration.supported() ? new ShowcaseMaidClient(TRANSFERS, this, client, this::usablePolicy, address, self) : null;
            level = client.level;
            boundPlayer = client.player;
        }

        @Override public boolean live() {
            return current == this && client.getConnection() == listener && listener.getConnection().isConnected();
        }
        private boolean transportEligible() {
            var integrated = client.getSingleplayerServer();
            return remoteConnection || (integrated != null && integrated.isPublished());
        }

        private boolean canSendOnTransport() {
            return live() && transportEligible() && (dialect == null ? dialect() != null
                    : ClientPlayNetworking.canSend(typeFor(dialect)));
        }

        private @Nullable Dialect dialect() {
            if (dialect != null) return dialect;
            if (ClientPlayNetworking.canSend(ToServer.TYPE)) return Dialect.CURRENT;
            if (ClientPlayNetworking.canSend(V19ToServer.TYPE)) return Dialect.V19;
            if (ClientPlayNetworking.canSend(V17ToServer.TYPE)) return Dialect.V17;
            return null;
        }

        private static net.minecraft.network.protocol.common.custom.CustomPacketPayload.Type<?> typeFor(Dialect dialect) {
            return switch (dialect) {
                case CURRENT -> ToServer.TYPE;
                case V19 -> V19ToServer.TYPE;
                case V17 -> V17ToServer.TYPE;
            };
        }

        private boolean accepts(Dialect incoming) {
            return dialect == incoming;
        }

        private int newerServerVersion() {
            if (newerServerVersion != 0) return newerServerVersion;
            try {
                for (var id : ClientPlayNetworking.getSendable()) {
                    if (!OpenYsmShowcase.MOD_ID.equals(id.getNamespace())) continue;
                    String path = id.getPath();
                    if (!path.startsWith("appearance_v") || !path.endsWith("_c2s")) continue;
                    String version = path.substring("appearance_v".length(), path.length() - "_c2s".length());
                    if (version.matches("[0-9]{1,9}")) newerServerVersion = Math.max(newerServerVersion, Integer.parseInt(version));
                }
            } catch (IllegalStateException ignored) {
                // Channel discovery is unavailable before play negotiation or for malformed announcements.
            }
            return newerServerVersion;
        }

        private @Nullable Policy usablePolicy() {
            return transportEligible() ? policy : null;
        }

        private boolean usesShowcaseSelection() {
            // Until Showcase has replied, a co-installed host still uses the parent V1 picker path.
            return remoteConnection || usablePolicy() != null || ClientOnlyMode.isActive();
        }

        @Override public boolean send(Request request) {
            if ((!(request instanceof Hello) && policy == null) || !canSendOnTransport()) return false;
            Dialect selected = dialect();
            dialect = selected;
            if (selected == Dialect.V17) sender.sendPacket(new V17ToServer(request));
            else if (selected == Dialect.V19) sender.sendPacket(new V19ToServer(request));
            else sender.sendPacket(new ToServer(request));
            return true;
        }
        @Override public long tickNow() { return clock; }
        @Override public String scope() {
            String endpoint = remoteConnection ? address : "integrated";
            return policy == null || endpoint == null ? null : policy.serverScope() + "|" + endpoint;
        }
        @Override public Dialect uploadDialect() { return dialect; }
        @Override public Limits limits() { return policy.limits(); }
        @Override public boolean valid(ShowcaseClientTransfers.Wanted wanted) {
            if (!live() || level == null || level != client.level) return false;
            if (wanted.maid()) return maids != null && maids.valid(wanted);
            if (wanted.inspectionId() != 0) {
                return inspection != null && inspection.id == wanted.inspectionId() && policy.operator()
                        && inspection.target.equals(wanted.owner()) && matches(wanted, inspection.look());
            }
            if (wanted.owner().equals(self)) return matches(wanted, ShowcaseClient.appearance(self)) && ownSource == null;
            Ref ref = references.get(wanted.owner());
            return renderable(ref) && matches(wanted, ref.appearance);
        }
        @Override public boolean canStart(ShowcaseClientTransfers.Wanted wanted) {
            if (wanted.maid()) return maids != null && maids.canStart(wanted);
            if (!valid(wanted)) return false;
            if (wanted.inspectionId() != 0 || wanted.owner().equals(self)) return true;
            return canRequest(references.get(wanted.owner()));
        }

        private @Nullable Player trackedPlayer(UUID id) {
            return level != null && level.getEntity(id) instanceof Player player ? player : null;
        }

        private boolean renderable(@Nullable Ref ref) {
            return ref != null && ref.entity != null && !ref.entity.isRemoved()
                    && level != null && ref.entity.level() == level
                    && trackedPlayer(ref.appearance.player()) == ref.entity && canSee(client, ref.entity);
        }

        private boolean canRequest(Ref ref) {
            // A newly paired entity can render before Minecraft applies its newest metadata.
            return renderable(ref) && ref.seen >= ref.received + INITIAL_VIEW_TICKS && clock - ref.seen <= VIEW_GRACE;
        }
        private static boolean matches(ShowcaseClientTransfers.Wanted wanted, Appearance look) {
            return look != null && wanted.revision() == look.revision() && wanted.hash().equals(look.sha256())
                    && wanted.packed() == look.packedBytes() && wanted.unpacked() == look.unpackedBytes();
        }
        @Override public void detachHash(String hash) {
            if (maids != null) maids.detachHash(hash);
            var drawn = ShowcaseModels.applied(client.player);
            if (drawn != null && hash.equals(drawn.sha256()) && displayedOwnSource == null) clearOwnRuntime();
            references.values().forEach(ref -> {
                var applied = ShowcaseModels.applied(ref.entity);
                if (applied != null && hash.equals(applied.sha256())) detach(ref);
            });
        }
        @Override public void uploadStatus(long intent, String value) {
            if (intent < 0 && maids != null) maids.uploadStatus(intent, value);
            else if (intent == this.intent) {
                status = value;
                if (preview && !value.equals("packing") && !value.equals("uploading") && !value.equals("validating")) {
                    clearPreview();
                    pendingSelect = null;
                }
            }
        }
        @Override public void uploadSubmitted(long intent, String hash) {
            if (intent == this.intent) submittedPackageHash = hash;
        }
        @Override public void pullStatus(ShowcaseClientTransfers.Wanted wanted, String value) {
            if (wanted.inspectionId() != 0) {
                if (inspection != null && inspection.id == wanted.inspectionId()) inspection.transferStatus(value);
            } else if (wanted.owner().equals(self)) ownPullStatus = value;
            else pullStatus = value;
        }

        @Override public void pullBlocked(ShowcaseClientTransfers.Wanted wanted, String value) {
            String previous = wanted.inspectionId() == 0 ? ownPullStatus
                    : inspection == null ? "" : inspection.transferStatus();
            if (previous.isEmpty() || previous.equals("waiting") || previous.startsWith("model_memory_")) {
                pullStatus(wanted, value);
            }
        }

        private void clearInspection() {
            var previous = inspection;
            inspection = null;
            if (previous != null) {
                send(new Inspect(previous.id, null, 0));
                refreshWanted(false);
            }
        }

        private long beginManagerRequest() {
            if (nextManagerRequestId == Long.MAX_VALUE) return 0;
            return ++nextManagerRequestId;
        }

        private long sendManagerRequest(long requestId, Request request) {
            if (requestId == 0 || !send(request)) return 0;
            return trackManagerRequest(requestId);
        }

        private long trackManagerRequest(long requestId) {
            outstandingManagerRequestId = requestId;
            manager = null;
            return requestId;
        }

        private void hello() {
            if (policy != null || clock < nextHello || !send(new Hello(ClientOnlyMode.isForced(), MaidIntegration.supported()))) return;
            helloAttempts++;
            if (helloAttempts == HELLO_FAST_ATTEMPTS + 1) {
                OpenYsmShowcase.LOGGER.warn("[Showcase] No policy received on appearance_v{} yet. Retrying at a lower rate.", dialect.version());
            }
            nextHello = clock + (helloAttempts < HELLO_FAST_ATTEMPTS ? HELLO_FAST_INTERVAL : HELLO_RETRY_INTERVAL);
        }

        private boolean inheritsDefaultMode() {
            return policy != null && !userChoseAppearance && toRestore == null && !forced();
        }

        private void setMode(Mode next) {
            if (mode == next && toRestore == null && !inheritsDefaultMode()
                    || next == Mode.PUBLIC && (policy == null || !canSendOnTransport())) return;
            markUserChoice();
            if (next == Mode.PUBLIC) confirmFirstPublicUpload = false;
            if (mode != next || own == null && policy != null && intent == 0) switchMode(next);
            savePreference(mode == Mode.LOCAL ? localDirectoryChoice() : null);
        }

        private void switchMode(Mode next) {
            mode = next;
            if (!usesShowcaseSelection()) return;
            changeIntent();
            if (!forced()) {
                if (next == Mode.PUBLIC) applyDefault();
                else if (next == Mode.LOCAL) restoreLocal();
            }
            if (policy != null) requestSelection("", "");
        }

        private void markUserChoice() {
            userChoseAppearance = true;
            automaticMode = false;
            toRestore = null;
        }

        private void savePreference(ShowcasePreferences.Choice choice) {
            if (preferences != null) preferences.write(new ShowcasePreferences.Preference(mode, choice));
        }

        private void savePublicAppearance(Appearance appearance) {
            if (appearance.kind() == Kind.DIRECTORY && (appearance.model().equals(requestedDirectory)
                    || requestedDirectory != null && BundledModels.contains(appearance.model())
                    && BundledModels.path(appearance.model()).equals(requestedDirectory))) {
                savePreference(new ShowcasePreferences.Choice(appearance.model(), appearance.texture(), "", null));
            } else if (appearance.kind() == Kind.CUSTOM) {
                String source = ownSource != null ? ownSource.fingerprint() : resumeChoice == null ? null : resumeChoice.sourceHash();
                savePreference(new ShowcasePreferences.Choice(appearance.model(), appearance.texture(), appearance.sha256(), source));
            }
        }

        private void restoreAppearance() {
            if (toRestore == null) return;
            if (ClientOnlyMode.isForced()) {
                toRestore = null;
                return;
            }
            if (own == null || forced() || client.player == null) return;
            var saved = toRestore;
            var choice = saved.choice();
            boolean waitForSource = choice != null && choice.custom() && choice.sourceHash() != null;
            if (waitForSource && !localCatalogReady && clock < restoreDeadline) return;
            toRestore = null;
            userChoseAppearance = true;
            automaticMode = saved.mode() != Mode.LOCAL;
            if (saved.mode() == Mode.LOCAL && choice != null) {
                retainedLocalModel = choice.model();
                retainedLocalTexture = choice.texture();
                if (mode != Mode.LOCAL) switchMode(Mode.LOCAL);
                else applyLocalSelection();
                return;
            }
            if (choice == null) {
                if (saved.mode() != mode) switchMode(saved.mode());
                return;
            }
            mode = Mode.PUBLIC;
            changeIntent();
            resumeChoice = choice;
            if (!choice.custom()) requestedDirectory = choice.model();
            status = "restoring_appearance";
            requestAppearance(new Restore(intent, choice.model(), choice.packageHash()));
        }

        private void loadLocalCatalog() {
            ClientModelManager.loadShowcaseLocalCatalog(listener.getConnection(), () -> {
                // The world may have stopped sharing while this connection's disk scan was running.
                var session = current;
                if (session != null && session.listener == listener && session.live()) session.localCatalogLoaded();
            });
        }

        private void localCatalogLoaded() {
            localCatalogReady = true;
            if (mode == Mode.LOCAL && !forced()) applyLocalSelection();
            if (preferRestoredSource()) {
                bindOwnAppearance();
                refreshWanted(false);
            }
        }

        private boolean preferRestoredSource() {
            if (resumeChoice == null || resumeChoice.sourceHash() == null || ownSource != null || own == null
                    || own.kind() != Kind.CUSTOM || TRANSFERS.assembly(own) != null) return false;
            String local = matchingRestoreSource();
            if (local == null || ClientModelManager.getLocalPlayerModelContext(local).isEmpty()) return false;
            ownSource = new Source(local, resumeChoice.sourceHash());
            return true;
        }

        private @Nullable String matchingRestoreSource() {
            if (resumeChoice == null || resumeChoice.sourceHash() == null) return null;
            String local = ClientModelCatalog.localKey(resumeChoice.model());
            return resumeChoice.sourceHash().equals(ClientModelManager.localShowcaseSourceHash(local)) ? local : null;
        }

        private void changeIntent() { changeIntent(false); }

        private void changeIntent(boolean keepAppearance) {
            intent++;
            ownPullStatus = "";
            pendingSelect = null;
            requestedDirectory = null;
            if (!keepAppearance) {
                if (!forced()) own = null;
                ownSource = null;
                clearOwnRuntime();
            }
            clearPreview();
            if (!forced()) status = "";
            refreshWanted(false);
        }

        private void requestSelection(String directory, String texture) {
            requestAppearance(new Select(intent, mode, directory, texture));
        }

        private void requestAppearance(Request request) {
            pendingSelect = request;
            selectAttempts = 0;
            nextSelect = clock;
            tickSelection();
        }

        private void tickSelection() {
            if (pendingSelect == null || clock < nextSelect) return;
            if (selectAttempts >= SELECT_ATTEMPTS) {
                if (!(pendingSelect instanceof Restore)) clearPreview();
                // Keep the saved fingerprint for a late reply of this exact restore intent.
                pendingSelect = null;
                status = "select_timeout";
                return;
            }
            selectAttempts++;
            nextSelect = clock + SELECT_RETRY_TICKS;
            send(pendingSelect);
        }

        private void rememberLocal(String model, String texture) {
            markUserChoice();
            retainedLocalModel = model;
            retainedLocalTexture = texture;
            localOverride = true;
            // The base client model is not a user source or one of the catalog's bundled cards.
            if (!remoteConnection && "default".equals(model)) ClientOnlySelection.save(model, texture);
            ShowcaseModels.applyLocal(model, texture, true);
            if (mode == Mode.LOCAL) savePreference(localDirectoryChoice());
        }

        private ShowcasePreferences.Choice localDirectoryChoice() {
            return (ClientModelManager.isServerDirectoryModel(retainedLocalModel) || BundledModels.contains(retainedLocalModel))
                    ? new ShowcasePreferences.Choice(retainedLocalModel, retainedLocalTexture, "", null) : null;
        }

        private boolean applyLocalSelection() {
            String model;
            String texture;
            if (retainedLocalModel.isEmpty()) {
                model = !remoteConnection && "default".equals(ClientOnlySelection.getModelId())
                        ? "default" : ClientOnlySelection.resolveLocalModelId(true);
                texture = ClientOnlySelection.getTextureId();
            } else {
                model = retainedLocalModel;
                texture = retainedLocalTexture;
            }
            if (model == null || texture == null) return false;
            localOverride = true;
            ShowcaseModels.applyLocal(model, texture, false);
            return true;
        }

        private void restoreLocal() {
            if (applyLocalSelection()) return;
            if (policy != null) applyDefault();
            loadLocalCatalog();
        }

        private void clearPreview() {
            preview = false;
            previewModel = "";
            previewSourceHash = null;
            resumeChoice = null;
            ownPullStatus = "";
            submittedPackageHash = null;
            previewTexture = "";
            pendingTexture = null;
            pendingValues.clear();
            TRANSFERS.cancelPlayerUpload();
        }

        private boolean forced() { return own != null && isForced(own.kind()); }

        private static boolean isForced(Kind kind) {
            return kind == Kind.FORCED_DIRECTORY || kind == Kind.FORCED_VANILLA;
        }

        private void applyDefault() {
            ShowcaseModels.applyLocal(policy == null ? "default" : policy.defaultModel(), policy == null ? "" : policy.defaultTexture(), false);
        }

        private boolean select(String model, String texture) {
            if (!usesShowcaseSelection()) return false;
            if (forced() || model == null || !validText(ClientModelCatalog.displayPath(model))
                    || !validText(texture)) return true;
            boolean trusted = ShowcaseModels.hasLocalSource(model);
            if (!trusted && !ClientModelCatalog.isDirectoryKey(model)) return true;
            if (mode == Mode.VANILLA) {
                if (trusted || BundledModels.contains(model)) rememberLocal(model, texture);
                return true;
            }
            if (mode != Mode.PUBLIC) {
                if (!trusted && policy == null && YSMChannelClientImpl.isClientConnected()) {
                    markUserChoice();
                    localOverride = false;
                    retainedLocalModel = retainedLocalTexture = "";
                    return false;
                }
                rememberLocal(model, texture);
                return true;
            }
            if (policy == null) return true;
            if (!trusted && ((model.equals(requestedDirectory) && pendingSelect != null)
                    || own != null && own.kind() == Kind.DIRECTORY && model.equals(own.model())
                    && (texture.isEmpty() || texture.equals(own.texture())))) return true;
            String sourceHash = trusted ? ClientModelManager.localShowcaseSourceHash(model) : null;
            if (sourceHash != null && (preview && sourceHash.equals(previewSourceHash) && previewModel.equals(model)
                    && TRANSFERS.isUploading(this, intent) || approvedLocalLook(model, sourceHash) != null)) {
                // A model tile carries its default preview texture. Only the texture picker changes the current choice.
                return true;
            }
            if (trusted && !policy.limits().uploads()) {
                status = "uploads_disabled";
                return true;
            }
            if (trusted && TRANSFERS.maidUploadBusy()) {
                status = "busy";
                return true;
            }
            if (trusted && confirmFirstPublicUpload) {
                confirmPublicUpload(model, texture);
                return true;
            }
            markUserChoice();
            selectPublic(model, texture, trusted, sourceHash);
            return true;
        }

        private void confirmPublicUpload(String model, String texture) {
            var parent = client.gui.screen();
            client.gui.setScreen(new ConfirmScreen(confirmed -> {
                client.gui.setScreen(parent);
                if (confirmed && live() && mode == Mode.PUBLIC && !forced()) {
                    confirmFirstPublicUpload = false;
                    select(model, texture);
                }
            }, Component.translatable("gui.openysm_showcase.showcase.public.upload_confirm"),
                    Component.translatable("gui.openysm_showcase.showcase.public.upload_privacy"),
                    Component.translatable("gui.openysm_showcase.showcase.mode.public"), CommonComponents.GUI_CANCEL));
        }

        private void selectPublic(String model, String texture, boolean trusted, String sourceHash) {
            changeIntent(true);
            if (!trusted) {
                requestedDirectory = model;
                requestSelection(model, texture);
                return;
            }
            preview = true;
            previewModel = model;
            previewSourceHash = sourceHash;
            previewTexture = texture;
            requestAppearance(new Select(intent, Mode.PUBLIC, "", "", true));
            String label = ClientModelManager.localShowcaseLabel(model);
            if (label == null) status = "pack_failed";
            else TRANSFERS.upload(this, intent, model, label, texture, sourceHash);
        }

        private boolean texture(String model, String texture) {
            if (!usesShowcaseSelection()) return false;
            if (forced() || model == null || !validText(ClientModelCatalog.displayPath(model)) || !validText(texture)) return true;
            if (mode == Mode.VANILLA) {
                if (ShowcaseModels.hasLocalSource(model) || BundledModels.contains(model)) rememberLocal(model, texture);
                return true;
            }
            if (mode != Mode.PUBLIC) {
                if (!ShowcaseModels.hasLocalSource(model) && policy == null && YSMChannelClientImpl.isClientConnected() && !localOverride) {
                    markUserChoice();
                    return false;
                }
                rememberLocal(model, texture);
                return true;
            }
            if (preview) {
                if (previewModel.equals(model) && !previewTexture.equals(texture)) {
                    previewTexture = texture;
                    TRANSFERS.uploadTexture(intent, texture);
                }
                return true;
            }
            if (canCosmetics() && (own.kind() == Kind.DIRECTORY
                    ? own.model().equals(model) : (ownSource != null ? ownSource.model() : "showcase:" + own.sha256()).equals(model))) {
                requestTexture(texture);
            }
            return true;
        }

        private void requestTexture(String texture) {
            if (send(new Cosmetics(intent, own.revision(), texture, false, "", 0, Map.of()))) {
                pendingTexture = texture;
                pendingTextureDeadline = clock + TEXTURE_ACK_TICKS;
            }
        }

        private String outgoingTexture() {
            // Other state packets carry a texture too. Keep them from undoing an in-flight choice.
            return pendingTexture != null && clock < pendingTextureDeadline ? pendingTexture : own.texture();
        }

        private boolean canCosmetics() {
            if (usablePolicy() == null || own == null || own.intent() != intent || preview
                    || !ShowcaseModels.replacement(own)) return false;
            var drawn = ShowcaseModels.applied(client.player);
            return mode == Mode.PUBLIC && drawn != null && drawn.revision() == own.revision();
        }

        private void queueValues(Map<String, ?> values) {
            values.forEach((key, value) -> {
                if (pendingValues.size() < MAX_VALUES || pendingValues.containsKey(key)) pendingValues.put(key, value);
            });
        }

        private void flushValues() {
            if (!pendingValues.isEmpty() && canCosmetics() && send(new Cosmetics(intent, own.revision(), outgoingTexture(),
                    false, "", 0, Map.copyOf(pendingValues)))) pendingValues.clear();
        }

        private void receive(Reply reply) {
            if (!(reply instanceof Policy) && policy == null) return;
            syncLevel();
            switch (reply) {
                case Policy incoming -> acceptPolicy(incoming);
                case Appearance look -> acceptAppearance(look);
                case AppearanceState patch -> acceptState(patch);
                case ModelEvent event -> acceptModelEvent(event);
                case FormAction action -> acceptFormAction(action);
                case Gone gone -> {
                    Ref ref = references.get(gone.player());
                    if (ref != null && ref.appearance.revision() <= gone.revision()) {
                        detach(ref);
                        references.remove(gone.player());
                        refreshWanted(false);
                    }
                }
                case MaidAppearance look -> { if (maids != null) maids.receive(look); }
                case MaidState state -> { if (maids != null) maids.receive(state); }
                case MaidFormApplied action -> { if (maids != null) maids.receive(action); }
                case MaidEventApplied event -> { if (maids != null) maids.receive(event); }
                case MaidGone gone -> { if (maids != null) maids.gone(gone.maid(), gone.revision()); }
                case UploadReady ready -> {
                    if (ready.intent() < 0 && maids != null) maids.ready(-ready.intent());
                    else if (ready.intent() == intent && preview) {
                        pendingSelect = null;
                        TRANSFERS.acknowledge(this, intent);
                    }
                }
                case UploadPermit permit -> TRANSFERS.permit(this, permit);
                case UploadResult result -> {
                    if (result.intent() < 0 && maids != null) maids.result(result);
                    else if (result.intent() == intent && !result.ok() && result.status().equals("revoked")) {
                        savePreference(null);
                        clearPreview();
                        status = result.status();
                        if (own != null && !forced()) bindOwnAppearance();
                        refreshWanted(false);
                    } else if (result.intent() == intent) {
                        if (result.status().equals("directory_denied") || result.status().equals("switch_denied")
                                || result.status().equals("rate_limited") || result.status().equals("appearance_save_failed")
                                || result.status().equals("restore_unavailable") || result.status().equals("server_codec_unavailable")
                                || result.status().equals("size_limit")) {
                            if (resumeChoice != null && own != null && own.intent() == intent && own.kind() == Kind.DEFAULT) {
                                // A pending local source was only a preview until the server accepted restoration.
                                clearPreview();
                                bindOwnAppearance();
                                refreshWanted(false);
                            }
                            status = result.status();
                        }
                        TRANSFERS.uploadResult(this, result);
                        if (!result.ok() && preview) uploadStatus(intent, result.status());
                    }
                }
                case Inspection result -> {
                    if (inspection != null && policy != null && policy.operator()
                            && (result.look() == null || validPackage(result.look()))) {
                        inspection.accept(result);
                        refreshWanted(false);
                    }
                }
                case PullPart part -> TRANSFERS.part(this, part);
                case PullFailed failed -> TRANSFERS.pullFailed(this, failed);
                case ManagerPage page -> {
                    if (policy != null && page.requestId() > 0 && page.requestId() == outstandingManagerRequestId
                            && (policy.operator() || "denied".equals(page.status()))) {
                        outstandingManagerRequestId = 0;
                        manager = page;
                        // Capture the ordered policy at page receipt, not the potentially newer one at save time.
                        managerBotMode = defaultBotMode;
                    }
                }
            }
        }

        private void acceptPolicy(Policy incoming) {
            if (helloAttempts == 0 || !incoming.limits().valid()
                    || !ClientModelCatalog.isDirectoryKey(incoming.defaultModel())) return;
            if (policy != null && !policy.serverScope().equals(incoming.serverScope())) return;
            boolean first = policy == null;
            policy = incoming;
            if (!incoming.operator()) {
                manager = null;
                clearInspection();
            }
            if (!first) return;
            newerServerVersion();
            String scope = scope();
            UUID account = client.getUser().getProfileId();
            if (scope != null && account != null) {
                preferences = new ShowcasePreferences(ModelStoragePaths.SERVER_APPEARANCES, scope, account, self);
                if (userChoseAppearance) savePreference(mode == Mode.LOCAL ? localDirectoryChoice() : null);
                else {
                    toRestore = preferences.read();
                    restoreDeadline = clock + RESTORE_CATALOG_TICKS;
                }
            }
            if (userChoseAppearance) {
                changeIntent();
                requestSelection("", "");
            }
        }

        private void acceptAppearance(Appearance incoming) {
            if (policy == null || incoming.revision() < 0 || !validPackage(incoming)) return;
            UUID owner = incoming.player();
            if (owner.equals(self)) {
                acceptOwn(incoming);
                return;
            }
            Ref old = references.get(owner);
            if (old != null && incoming.revision() <= old.appearance.revision()) return;
            if (old == null && references.size() >= MAX_REFERENCES) return;
            if (incoming.mode() == Mode.PUBLIC && incoming.kind() == Kind.DIRECTORY) {
                TRANSFERS.releaseCacheOwner(this, owner, false);
            }
            Ref ref = new Ref(incoming);
            ref.entity = trackedPlayer(owner);
            if (old != null) {
                if (ref.entity != null && ref.entity == old.entity && ShowcaseModels.replacement(incoming)) {
                    ref.seen = old.seen;
                    ref.distance = old.distance;
                } else detach(old);
            }
            references.put(owner, ref);
            refreshWanted(false);
        }

        private void acceptOwn(Appearance incoming) {
            if (!userChoseAppearance && own == null && intent == 0 && incoming.intent() == 0) {
                mode = incoming.mode();
                automaticMode = mode != Mode.LOCAL;
                confirmFirstPublicUpload = mode == Mode.PUBLIC && (toRestore == null || toRestore.mode() != Mode.PUBLIC);
            }
            boolean wasForced = forced();
            boolean willForce = isForced(incoming.kind());
            if (!wasForced && !willForce && (incoming.intent() < intent || mode != incoming.mode())) return;
            if (own != null && incoming.revision() < own.revision()) return;
            if (incoming.intent() == intent && incoming.mode() == mode && !preview) {
                pendingSelect = null;
                if (status.equals("select_timeout")) status = resumeChoice == null ? "" : "restoring_appearance";
            }
            if (own != null && own.revision() == incoming.revision()) {
                // Prepare (or failed selection) may acknowledge a new intent with the old publication.
                own = incoming;
                return;
            }
            if (resumeChoice != null && incoming.kind() == Kind.CUSTOM
                    && (!resumeChoice.packageHash().equals(incoming.sha256()) || !resumeChoice.model().equals(incoming.model()))) return;
            if (incoming.intent() > intent) {
                intent = incoming.intent();
                pendingSelect = null;
                savePreference(null);
                toRestore = null;
                clearPreview();
                status = "revoked";
            }
            boolean acceptingUpload = preview && incoming.kind() == Kind.CUSTOM
                    && incoming.sha256().equals(submittedPackageHash)
                    && incoming.model().equals(ClientModelCatalog.displayPath(previewModel));
            // A prepare reply can carry a publication committed just before this request arrived.
            // Its metadata is authoritative even though it does not confirm the pending upload.
            boolean sameBody = own != null && incoming.kind() == Kind.CUSTOM && own.kind() == Kind.CUSTOM
                    && own.sha256().equals(incoming.sha256()) && own.model().equals(incoming.model());
            if (!ShowcaseModels.replacement(incoming)) clearOwnRuntime();
            if (incoming.mode() == Mode.PUBLIC && incoming.kind() == Kind.DIRECTORY) {
                TRANSFERS.releaseCacheOwner(this, self, false);
            }
            own = incoming;
            if (acceptingUpload) ownSource = new Source(previewModel, previewSourceHash);
            else if (!sameBody) ownSource = null;
            if (willForce) {
                clearPreview();
                status = "switch_denied";
                bindOwnAppearance();
            } else if (wasForced) {
                status = "";
                restoreRequestedMode();
            } else if (mode == Mode.PUBLIC) {
                if (resumeChoice != null && ShowcaseModels.replacement(incoming)
                        && ("restoring_appearance".equals(status) || "select_timeout".equals(status))) {
                    status = "restore_loading";
                    restoreBindingStarted = clock;
                }
                preferRestoredSource();
                if (acceptingUpload) preview = false;
                bindOwnAppearance();
                savePublicAppearance(incoming);
                if (acceptingUpload && !incoming.texture().equals(previewTexture)) requestTexture(previewTexture);
            }
            refreshWanted(false);
        }

        private void restoreRequestedMode() {
            if (mode == Mode.PUBLIC) applyDefault();
            else if (mode == Mode.LOCAL) restoreLocal();
        }

        private void acceptModelEvent(ModelEvent event) {
            boolean ownEvent = self.equals(event.owner());
            Appearance look;
            Player player;
            if (ownEvent) {
                if (!canCosmetics()) return;
                look = own;
                player = client.player;
            } else {
                Ref ref = references.get(event.owner());
                if (ref == null || level == null) return;
                look = ref.appearance;
                player = level.getPlayerByUUID(event.owner());
            }
            if (player != null && look.revision() == event.revision()) {
                ShowcaseModels.applyModelEvent(player, look, event.arguments());
            }
        }

        private void acceptFormAction(FormAction action) {
            if (self.equals(action.owner()) || level == null) return;
            Ref ref = references.get(action.owner());
            if (ref == null || ref.appearance.revision() != action.revision()) return;
            Player player = level.getPlayerByUUID(action.owner());
            if (player != null) ShowcaseModels.applyFormAction(player, ref.appearance, action.form());
        }

        private void acceptState(AppearanceState state) {
            if (state.player().equals(self)) {
                if (own == null || state.revision() != own.revision() || own.intent() != intent) return;
                if (state.texture().equals(pendingTexture)) pendingTexture = null;
                boolean textureChanged = !own.texture().equals(state.texture());
                own = merge(own, state);
                if (canCosmetics() && textureChanged) {
                    bindOwnAppearance();
                    savePublicAppearance(own);
                }
            } else {
                Ref ref = references.get(state.player());
                if (ref != null && state.revision() == ref.appearance.revision()) ref.appearance = merge(ref.appearance, state);
            }
        }

        private static Appearance merge(Appearance look, AppearanceState patch) {
            return new Appearance(look.player(), look.revision(), look.intent(), look.mode(), look.kind(), look.model(),
                    patch.texture(), look.sha256(), look.packedBytes(), look.unpackedBytes(),
                    patch.setAction() ? patch.action() : look.action(), patch.setAction() ? patch.actionStart() : look.actionStart(),
                    patch.setAction() ? patch.actionEnd() : look.actionEnd(), patch.values(),
                    patch.setAction() ? patch.actionHold() : look.actionHold(),
                    patch.setAction() ? patch.actionResumed() : look.actionResumed());
        }

        private static boolean validPackage(Appearance look) {
            if (look.kind() != Kind.CUSTOM) {
                return look.sha256().isEmpty() && look.packedBytes() == 0 && look.unpackedBytes() == 0
                        && (look.kind() == Kind.VANILLA || look.kind() == Kind.FORCED_VANILLA
                        || ClientModelCatalog.isDirectoryKey(look.model()));
            }
            return look.sha256().matches("[0-9a-f]{64}")
                    && look.packedBytes() > 0 && look.packedBytes() <= MAX_PACKED
                    && look.unpackedBytes() > 0;
        }

        private void syncLevel() {
            if (level == client.level) return;
            if (maids != null) maids.clear();
            references.values().forEach(Session::detach);
            references.clear();
            level = client.level;
            refreshWanted(false);
        }

        private void clearOwnRuntime() {
            if (client.player == boundPlayer) ShowcaseModels.clearOwnRuntime(boundPlayer);
            displayedOwnSource = null;
        }

        private void clearRemote() {
            if (maids != null) maids.clear();
            clearOwnRuntime();
            references.values().forEach(Session::detach);
            references.clear();
            wanted.clear();
            TRANSFERS.clearPulls(this);
        }

        private static void detach(Ref ref) {
            if (ref.entity != null) ShowcaseModels.clearRemote(ref.entity);
        }

        private void rebindLocalPlayer() {
            if (boundPlayer == client.player) return;
            boundPlayer = client.player;
            displayedOwnSource = null;
            if (boundPlayer != null) bindOwnAppearance();
        }

        private void bindOwnAppearance() {
            if (client.player == null || !usesShowcaseSelection()) return;
            if (forced()) {
                if (own.kind() == Kind.FORCED_DIRECTORY) ShowcaseModels.bindOwn(own, null, null);
            } else if (mode == Mode.LOCAL) {
                if (policy != null || localOverride) restoreLocal();
            } else if (mode == Mode.PUBLIC && own != null) {
                if ("restore_loading".equals(status)) preferRestoredSource();
                boolean local = ownSource != null;
                ShowcaseModels.bindOwn(own, local ? ownSource.model() : null,
                        local ? null : TRANSFERS.assembly(own));
                if (ShowcaseModels.applied(client.player) == own) {
                    displayedOwnSource = ownSource;
                    if (status.equals("restore_loading") || status.equals("restore_asset_timeout")) status = "published";
                } else if (status.equals("restore_loading") && own.kind() == Kind.DIRECTORY
                        && clock - restoreBindingStarted >= RESTORE_DIRECTORY_TICKS) {
                    status = "restore_asset_timeout";
                }
            }
        }

        private @Nullable PrivateAnimationStates privateAnimationStates() {
            if (privateStates != null) return privateStates;
            String world = remoteConnection ? scope() : privateWorldScope;
            UUID account = client.getUser().getProfileId();
            if (world == null || account == null) return null;
            privateStates = new PrivateAnimationStates(world, account);
            return privateStates;
        }

        private boolean preparePrivatePlayer() {
            if (!animationStateEnabled() || level == null || client.player == null || mode != Mode.LOCAL || forced()) return false;
            var capability = PlayerCapability.get(client.player).orElse(null);
            if (capability == null || !capability.isModelReady()) return false;
            String model = capability.getModelAssembly().getModelData().getModelHash();
            if (model == null || model.isEmpty()) return false;
            boolean changedModel = privatePlayer != client.player || !privateModel.equals(model);
            if (changedModel) {
                if (privatePlayer != null && !privatePlayer.isAlive()) privatePlayback = privatePlayback.withoutAction();
                savePrivatePlayer();
                privatePlayer = client.player;
                privateModel = model;
                var storage = privateAnimationStates();
                privatePlayback = storage == null ? Playback.EMPTY
                        : storage.get(false, self, model, level.getLevelData().getGameTime());
            }
            // Rebuilding controllers clears applied variables even when the player and model hash survive.
            // Keep the live playback; reopening storage here could discard pending edits or restart an action.
            if (changedModel || privateGeneration != capability.showcaseGeneration()) {
                privateGeneration = capability.showcaseGeneration();
                ShowcaseModels.applyOwnPrivateState(privatePlayback);
            }
            return true;
        }

        private void savePrivatePlayer() {
            if (motionPersistenceEnabled() && privateStates != null && !privateModel.isEmpty() && level != null) {
                privateStates.put(false, self, privateModel, privatePlayback, level.getLevelData().getGameTime());
            }
        }

        private boolean motionPersistenceEnabled() {
            return policy != null && policy.limits().persistActions();
        }

        private void flushPrivateAnimation() {
            if (privateStates == null || !motionPersistenceEnabled()) return;
            savePrivatePlayer();
            if (maids != null && level != null) maids.savePrivateMotion(privateStates, level.getLevelData().getGameTime());
            privateStates.flush();
        }

        private void tick() {
            hello();
            syncLevel();
            rebindLocalPlayer();
            if (maids != null) maids.tick(level);
            if (animationStateEnabled() && mode == Mode.LOCAL) preparePrivatePlayer();
            else if (privatePlayer != null) {
                savePrivatePlayer();
                privatePlayer = null;
                privateModel = "";
                privatePlayback = Playback.EMPTY;
            }
            if (privateStates != null && motionPersistenceEnabled()) privateStates.tick(clock);
            if (policy == null || level == null) return;
            if (automaticMode && ClientOnlyMode.isForced()) {
                automaticMode = false;
                switchMode(Mode.LOCAL);
            }
            restoreAppearance();
            tickSelection();
            for (Iterator<Map.Entry<UUID, Ref>> it = references.entrySet().iterator(); it.hasNext();) {
                var entry = it.next();
                Ref ref = entry.getValue();
                Player tracked = trackedPlayer(entry.getKey());
                if (ref.entity == null) ref.entity = tracked;
                if (ref.entity == null ? clock - ref.received > VIEW_GRACE : ref.entity != tracked || ref.entity.isRemoved()) {
                    detach(ref);
                    it.remove();
                } else if (ref.entity != null && !canSee(client, ref.entity)) {
                    if (ShowcaseModels.applied(ref.entity) != null) detach(ref);
                    ref.seen = -1;
                }
            }
            refreshWanted(true);
            if (mode == Mode.PUBLIC && own != null) bindOwnAppearance();
            TRANSFERS.tickUpload(this);
            flushValues();
        }

        private void refreshWanted(boolean start) {
            wanted.clear();
            if (policy != null && level != null) {
                if (maids != null) maids.want(wanted);
                Appearance visibleSelf = ShowcaseClient.appearance(self);
                if (visibleSelf != null && ownSource == null && !(visibleSelf.kind() == Kind.CUSTOM
                        && "restore_loading".equals(status) && clock - restoreBindingStarted < RESTORE_CATALOG_TICKS
                        && matchingRestoreSource() != null)) want(visibleSelf, -2, true, 0);
                if (visibleSelf != null && displayedOwnSource == null) keepDisplayed(client.player, visibleSelf, -2, true);
                var selected = inspection;
                if (selected != null && selected.look() != null && inspectionLocalAssembly(selected.look()) == null) {
                    want(selected.look(), -3, true, selected.id);
                }
                for (var entry : references.entrySet()) {
                    Ref ref = entry.getValue();
                    if (ref.seen < 0 || !renderable(ref)) continue;
                    ref.distance = client.player.distanceToSqr(ref.entity);
                    boolean recentlySeen = canRequest(ref);
                    // Keep a decoded body while its observed entity remains paired and eligible.
                    // Offscreen demand never starts a disk probe or a body pull.
                    if (recentlySeen || TRANSFERS.assembly(ref.appearance) != null) {
                        want(ref.appearance, ref.distance, recentlySeen, 0);
                    }
                    if (ShowcaseModels.replacement(ref.appearance)) {
                        keepDisplayed(ref.entity, ref.appearance, ref.distance, recentlySeen);
                    }
                }
            }
            TRANSFERS.updatePulls(this, wanted, start);
        }

        private ModelAssembly inspectionLocalAssembly(Appearance look) {
            if (ownSource == null || own == null || !self.equals(look.player()) || !own.sha256().equals(look.sha256())
                    || own.packedBytes() != look.packedBytes() || own.unpackedBytes() != look.unpackedBytes()
                    || ShowcaseModels.applied(client.player) != own) return null;
            return ClientModelManager.getLocalPlayerModelContext(ownSource.model()).orElse(null);
        }

        private void keepDisplayed(Player player, Appearance latest, double distance, boolean protect) {
            var applied = ShowcaseModels.applied(player);
            if (applied == null || applied.sha256().isEmpty() || TRANSFERS.assembly(applied) == null) return;
            if (protect && !latest.sha256().equals(applied.sha256())) wanted.holdForReplacement(applied.sha256(), latest.sha256());
            wanted.add(new ShowcaseClientTransfers.Wanted(applied.player(), applied.revision(),
                    applied.sha256(), applied.packedBytes(), applied.unpackedBytes(), distance, false, 0));
        }

        private void want(Appearance look, double distance, boolean canStart, long inspectionId) {
            if (look.sha256().isEmpty()) return;
            var next = new ShowcaseClientTransfers.Wanted(look.player(), look.revision(), look.sha256(),
                    look.packedBytes(), look.unpackedBytes(), distance, canStart, inspectionId);
            wanted.add(next);
        }
    }
}
