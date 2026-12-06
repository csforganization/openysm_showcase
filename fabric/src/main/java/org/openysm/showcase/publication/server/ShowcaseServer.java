package org.openysm.showcase.publication.server;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.capability.AuthModelsCapability;
import org.openysm.showcase.capability.ModelInfoCapability;
import org.openysm.showcase.config.ServerConfig;
import org.openysm.showcase.model.ServerModelManager;
import org.openysm.showcase.publication.LookProtocol.*;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.EntityTrackingEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.openysm.showcase.publication.LookProtocol.MAX_ACTION_TICKS;
import static org.openysm.showcase.publication.LookProtocol.MAX_VALUES;
import static org.openysm.showcase.publication.LookProtocol.PAGE_ROWS;

/** The server thread owns all connection, publication, tracking and policy state. */
public final class ShowcaseServer {
    private static final Map<MinecraftServer, ShowcaseServer> SERVERS = new HashMap<>();
    private static final int POLICY_POLL_TICKS = 20;
    private static final double MAX_VALUE_MAGNITUDE = 1_000_000;

    private final MinecraftServer server;
    private final ShowcaseFiles files;
    private final ShowcaseTransfers transfers;
    private final Map<UUID, Peer> peers = new HashMap<>();
    private final LinkedHashSet<Peer> pendingSelects = new LinkedHashSet<>();
    private Limits limits = ServerConfig.getShowcaseLimits();
    private Defaults defaults = currentDefaults();
    private long revision;
    private int untilPolicyPoll = POLICY_POLL_TICKS;

    private ShowcaseServer(MinecraftServer server, ShowcaseFiles files) {
        this.server = server;
        this.files = files;
        this.transfers = new ShowcaseTransfers(new TransferHost(), files);
    }

    public static void register() {
        PayloadTypeRegistry.serverboundPlay().register(ToServer.TYPE, ToServer.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ToClient.TYPE, ToClient.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(ToServer.TYPE, (packet, context) -> {
            ShowcaseServer state = SERVERS.get(context.server());
            if (state != null) state.receive(context.player(), packet.message());
        });
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            if (!OpenYsmShowcase.isAvailable()) return;
            try {
                SERVERS.put(server, new ShowcaseServer(server, ShowcaseFiles.open(server.getWorldPath(LevelResource.ROOT))));
            } catch (IOException e) {
                OpenYsmShowcase.LOGGER.warn("[Showcase] Could not initialize cache for this world", e);
            }
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            ShowcaseServer state = SERVERS.remove(server);
            if (state != null) state.transfers.close();
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            ShowcaseServer state = SERVERS.get(server);
            if (state != null) state.disconnect(handler);
        });
        EntityTrackingEvents.START_TRACKING.register((entity, viewer) -> {
            if (entity instanceof ServerPlayer target) {
                ShowcaseServer state = SERVERS.get(viewer.level().getServer());
                if (state != null) state.tracking(target, viewer, true);
            }
        });
        EntityTrackingEvents.STOP_TRACKING.register((entity, viewer) -> {
            if (entity instanceof ServerPlayer target) {
                ShowcaseServer state = SERVERS.get(viewer.level().getServer());
                if (state != null) state.tracking(target, viewer, false);
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            ShowcaseServer state = SERVERS.get(server);
            if (state != null) state.tick();
        });
    }

    /** Called by the existing server model commands after they mutate forced model state. */
    public static void legacyOverrideChanged(ServerPlayer player) {
        ShowcaseServer state = SERVERS.get(player.level().getServer());
        if (state == null) return;
        Peer peer = state.peers.get(player.getUUID());
        if (peer != null && peer.player() == player) state.refreshLegacyOverride(peer);
    }

    /** Send a fresh policy when vanilla sends an updated permission level. */
    public static void permissionsChanged(ServerPlayer player) {
        ShowcaseServer state = SERVERS.get(player.level().getServer());
        if (state == null) return;
        Peer peer = state.peers.get(player.getUUID());
        if (peer != null && peer.player() == player) state.sendPolicy(peer);
    }

    /** Recheck a selected directory model after this player's authorizations change. */
    public static void directoryPolicyChanged(ServerPlayer player) {
        ShowcaseServer state = SERVERS.get(player.level().getServer());
        if (state == null) return;
        Peer peer = state.peers.get(player.getUUID());
        if (peer != null && peer.player() == player) {
            state.refreshLegacyOverride(peer);
            state.reconcileDirectory(peer);
        }
    }

    /** Reconcile selectable directory references after the existing server catalog is replaced. */
    public static void catalogChanged(MinecraftServer server) {
        if (!server.isSameThread()) {
            server.execute(() -> catalogChanged(server));
            return;
        }
        ShowcaseServer state = SERVERS.get(server);
        if (state != null) state.peers.values().forEach(state::reconcileDirectory);
    }

    private void reconcileDirectory(Peer peer) {
        if (peer.kind == Kind.DIRECTORY && !directoryUsable(peer, peer.model, peer.texture)) {
            withdraw(peer, "directory_denied");
        }
    }

    Limits limits() {
        return limits;
    }

    boolean canChoose(Peer peer) {
        return ServerConfig.CAN_SWITCH_MODEL.get() && !hasLegacyOverride(peer);
    }

    static boolean hasLegacyOverride(Peer peer) {
        return ModelInfoCapability.get(peer.player()).map(cap -> cap.isMandatory() || cap.isDisabled()).orElse(false);
    }

    private boolean available() {
        return (server.isDedicatedServer() || server.isPublished()) && !ServerModelManager.isClientOnlyHost();
    }

    private void receive(ServerPlayer player, Request request) {
        if (!available() || !canSend(player) || player.connection.player != player
                || server.getPlayerList().getPlayer(player.getUUID()) != player) return;
        Peer peer = peers.get(player.getUUID());
        if (request instanceof Hello) {
            hello(player, peer);
            return;
        }
        if (peer == null || peer.connection != player.connection || peer.player() != player) return;
        long now = System.nanoTime();
        switch (request) {
            case Select select -> select(peer, select, now);
            case Offer offer -> {
                if (peer.offerRate.take(now)) {
                    refreshLimits();
                    transfers.offer(peer, offer, now);
                }
            }
            case UploadPart part -> transfers.uploadPart(peer, part, now);
            case Pull pull -> {
                if (peer.pullRate.take(now)) {
                    refreshLimits();
                    transfers.pull(peer, pull, now);
                }
            }
            case PullAck ack -> transfers.ack(peer, ack, now);
            case CancelPull cancel -> transfers.cancel(peer, cancel);
            case Cosmetics cosmetics -> { if (peer.cosmeticsRate.take(now)) cosmetics(peer, cosmetics); }
            case RunModelEvent event -> { if (peer.eventRate.take(now)) relayModelEvent(peer, event); }
            case RunFormAction action -> { if (peer.eventRate.take(now)) relayFormAction(peer, action); }
            case Manager manager -> manage(peer, manager.page(), manager.requestId(), request, now);
            case ChangeLimits change -> manage(peer, change.page(), change.requestId(), request, now);
            case Revoke revoke -> manage(peer, revoke.page(), revoke.requestId(), request, now);
            case Hello ignored -> { }
        }
    }

    private void hello(ServerPlayer player, Peer previous) {
        if (previous != null && previous.connection == player.connection) {
            if (previous.helloRate.take(System.nanoTime())) sendPolicy(previous);
            return;
        }
        if (previous != null) disconnect(previous.connection);
        Peer peer = new Peer(player, ++revision);
        peer.helloRate.take(System.nanoTime());
        applyLegacyOverride(peer);
        peers.put(peer.id, peer);
        sendPolicy(peer);
        broadcast(peer, appearance(peer));
        // Some entities began tracking before the client negotiated the channel.
        for (Peer target : peers.values()) {
            if (target != peer && tracks(peer, target)) send(peer, appearance(target));
        }
    }

    private void select(Peer peer, Select select, long now) {
        if (select.intent() <= peer.intent) {
            if (select.intent() == peer.intent && !pendingSelects.contains(peer) && peer.selectReplayRate.take(now)) {
                send(peer, appearance(peer));
            }
            return;
        }
        // A newer intent always invalidates the previous upload and all of its pull authorizations.
        clearPublication(peer);
        peer.intent = select.intent();
        peer.mode = select.mode();
        peer.kind = select.mode() == Mode.PUBLIC ? Kind.DEFAULT : Kind.VANILLA;
        peer.model = peer.texture = "";
        peer.selectFailure = null;
        if (applyLegacyOverride(peer)) {
            if (peer.mode == Mode.PUBLIC) peer.selectFailure = "switch_denied";
        } else if (peer.mode == Mode.PUBLIC) {
            if (select.directory().isEmpty()) {
                peer.offerAllowed = canChoose(peer);
            } else if (!peer.directoryRate.take(now)) {
                peer.selectFailure = "rate_limited";
            } else if (canChoose(peer) && directoryUsable(peer, select.directory(), select.texture())) {
                peer.kind = Kind.DIRECTORY;
                peer.model = select.directory();
                peer.texture = select.texture();
            } else {
                peer.selectFailure = "directory_denied";
            }
        }
        pendingSelects.add(peer);
    }

    private void flushSelects() {
        for (Peer peer : pendingSelects) {
            broadcast(peer, appearance(peer));
            if (peer.selectFailure != null) send(peer, new UploadResult(peer.intent, false, peer.selectFailure));
        }
        pendingSelects.clear();
    }

    private void refreshLegacyOverride(Peer peer) {
        boolean wasForced = peer.kind == Kind.FORCED_DIRECTORY || peer.kind == Kind.FORCED_VANILLA;
        boolean isForced = hasLegacyOverride(peer);
        if (!wasForced && !isForced) return;
        boolean hadOffer = peer.upload != null || peer.offerAllowed || peer.content != null;
        clearPublication(peer);
        peer.kind = peer.mode == Mode.PUBLIC ? Kind.DEFAULT : Kind.VANILLA;
        peer.model = peer.texture = "";
        applyLegacyOverride(peer);
        broadcast(peer, appearance(peer));
        if (hadOffer) send(peer, new UploadResult(peer.intent, false, "switch_denied"));
    }

    private boolean applyLegacyOverride(Peer peer) {
        var capability = ModelInfoCapability.get(peer.player()).orElse(null);
        if (capability == null || (!capability.isDisabled() && !capability.isMandatory())) return false;
        peer.offerAllowed = false;
        if (capability.isDisabled()) {
            peer.kind = Kind.FORCED_VANILLA;
            peer.model = peer.texture = "";
        } else {
            peer.kind = Kind.FORCED_DIRECTORY;
            String model = capability.getModelId();
            String texture = capability.getSelectTexture();
            boolean valid = safeText(model, false) && safeText(texture, false);
            peer.model = valid ? model : defaults.model;
            peer.texture = valid ? texture : defaults.texture;
        }
        return true;
    }

    private boolean directoryUsable(Peer peer, String model, String texture) {
        if (!safeText(model, false) || !safeText(texture, false)) return false;
        var record = ServerModelManager.getServerModelInfo().get(model);
        return record != null && record.getModelInfo().getTextures().contains(texture)
                && (!ServerModelManager.getAuthModels().contains(model)
                || AuthModelsCapability.get(peer.player()).map(auth -> auth.containsModel(model)).orElse(false));
    }

    void publish(Peer peer, Offer offer, ShowcaseTransfers.Content content) {
        peer.revision = ++revision;
        peer.kind = Kind.CUSTOM;
        peer.model = offer.label();
        peer.texture = offer.texture();
        peer.action = "";
        peer.actionStart = peer.actionEnd = 0;
        peer.values.clear();
        peer.content = content;
        broadcast(peer, appearance(peer));
        send(peer, new UploadResult(peer.intent, true, "published"));
    }

    private void clearPublication(Peer peer) {
        pendingSelects.remove(peer);
        peer.revision = ++revision;
        peer.offerAllowed = false;
        transfers.stopUpload(peer, null);
        if (peer.content != null) {
            transfers.cancelTarget(peer.id, "stale");
            transfers.release(peer.content);
            peer.content = null;
        }
        peer.action = "";
        peer.actionStart = peer.actionEnd = 0;
        peer.values.clear();
    }

    private void withdraw(Peer peer, String status) {
        clearPublication(peer);
        peer.kind = Kind.DEFAULT;
        peer.model = peer.texture = "";
        broadcast(peer, appearance(peer));
        send(peer, new UploadResult(peer.intent, false, status));
    }

    private void relayModelEvent(Peer peer, RunModelEvent event) {
        if (!canRelayModelAction(peer, event.intent(), event.revision())) return;
        broadcast(peer, new ModelEvent(peer.id, peer.revision, event.arguments()));
    }

    private void relayFormAction(Peer peer, RunFormAction action) {
        if (!canRelayModelAction(peer, action.intent(), action.revision())) return;
        // The owner's UI executes immediately. An echo would run the same side effects twice.
        broadcastTracking(peer, new FormAction(peer.id, peer.revision, action.form()));
    }

    private boolean canRelayModelAction(Peer peer, long intent, long revision) {
        return peer.mode == Mode.PUBLIC && (peer.kind == Kind.DIRECTORY || peer.kind == Kind.CUSTOM)
                && intent == peer.intent && revision == peer.revision && canChoose(peer);
    }

    private void cosmetics(Peer peer, Cosmetics cosmetics) {
        if (peer.mode != Mode.PUBLIC || (peer.kind != Kind.DIRECTORY && peer.kind != Kind.CUSTOM)
                || cosmetics.intent() != peer.intent || cosmetics.revision() != peer.revision) return;
        if (!safeText(cosmetics.texture(), true)) return;
        if (!canChoose(peer)) return;
        if (peer.kind == Kind.DIRECTORY && !directoryUsable(peer, peer.model, cosmetics.texture())) return;
        if (cosmetics.setAction() && (!safeText(cosmetics.action(), true)
                || cosmetics.actionTicks() < 0 || cosmetics.actionTicks() > MAX_ACTION_TICKS)) return;
        Map<String, Float> delta = cosmetics.values();
        int newKeys = 0;
        for (var value : delta.entrySet()) {
            if (!safeKey(value.getKey()) || !Float.isFinite(value.getValue())
                    || Math.abs(value.getValue()) > MAX_VALUE_MAGNITUDE) return;
            if (!peer.values.containsKey(value.getKey())) newKeys++;
        }
        if (newKeys + peer.values.size() > MAX_VALUES) return;
        peer.texture = cosmetics.texture();
        peer.values.putAll(delta);
        if (cosmetics.setAction()) {
            peer.action = cosmetics.action();
            peer.actionStart = peer.action.isEmpty() ? 0 : peer.player().level().getLevelData().getGameTime();
            peer.actionEnd = peer.action.isEmpty() ? 0
                    : cosmetics.actionTicks() == 0 ? -1 : peer.actionStart + cosmetics.actionTicks();
        }
        broadcast(peer, new AppearanceState(peer.id, peer.revision, peer.texture, cosmetics.setAction(),
                peer.action, peer.actionStart, peer.actionEnd, delta));
    }

    private void tracking(ServerPlayer target, ServerPlayer viewer, boolean starting) {
        Peer owner = peers.get(target.getUUID());
        Peer watcher = peers.get(viewer.getUUID());
        if (owner == null || watcher == null || owner.connection != target.connection || watcher.connection != viewer.connection) return;
        if (!starting) {
            send(watcher, new Gone(owner.id, owner.revision));
            transfers.cancelPair(watcher, owner.id, "not_tracking");
        } else if (available() && owner.player() == target && watcher.player() == viewer && target.level() == viewer.level()) {
            send(watcher, appearance(owner));
        }
    }

    private void disconnect(ServerGamePacketListenerImpl handler) {
        Peer peer = peers.get(handler.player.getUUID());
        if (peer == null || peer.connection != handler) return;
        peers.remove(peer.id);
        broadcastTracking(peer, new Gone(peer.id, peer.revision));
        clearPublication(peer);
        transfers.cancelViewer(peer, null);
    }

    private void tick() {
        if (!available()) {
            if (!peers.isEmpty()) {
                for (Peer peer : new ArrayList<>(peers.values())) {
                    send(peer, new Gone(peer.id, peer.revision));
                    disconnect(peer.connection);
                }
            }
        } else {
            if (--untilPolicyPoll == 0) {
                untilPolicyPoll = POLICY_POLL_TICKS;
                refreshPolicy();
            } else if (transfers.hasActiveTransfers()) {
                refreshLimits();
            }
            flushSelects();
        }
        files.drainCompletions();
        transfers.tick(System.nanoTime());
    }

    private void refreshPolicy() {
        refreshLimits();
        Defaults currentDefaults = currentDefaults();
        if (!defaults.equals(currentDefaults)) {
            defaults = currentDefaults;
            for (Peer peer : peers.values()) {
                sendPolicy(peer);
                if (peer.kind == Kind.DEFAULT) {
                    peer.revision = ++revision;
                    broadcast(peer, appearance(peer));
                }
            }
        }
    }

    private void refreshLimits() {
        Limits current = ServerConfig.getShowcaseLimits();
        if (!limits.equals(current)) applyLimits(current);
    }

    private void manage(Peer peer, int page, long requestId, Request request, long now) {
        if (requestId <= 0 || !peer.managerRate.take(now)) return;
        if (!operator(peer)) {
            sendPolicy(peer);
            send(peer, new ManagerPage(requestId, 0, false, limits, "denied", List.of()));
            return;
        }
        String status = switch (request) {
            case ChangeLimits change -> changeLimits(peer, change.limits());
            case Revoke revoke -> revoke(peer, revoke);
            default -> "ok";
        };
        managerPage(peer, page, requestId, status);
    }

    private String changeLimits(Peer actor, Limits requested) {
        if (!requested.valid()) {
            OpenYsmShowcase.LOGGER.info("[Showcase] Operator {} requested invalid limits {}", actor.id, requested);
            return "invalid_limits";
        }
        try {
            ServerConfig.saveShowcaseLimits(requested);
        } catch (RuntimeException e) {
            OpenYsmShowcase.LOGGER.warn("[Showcase] Operator {} could not save limits {}", actor.id, requested, e);
            return "save_failed";
        }
        Limits previous = limits;
        applyLimits(requested);
        OpenYsmShowcase.LOGGER.info("[Showcase] Operator {} updated limits from {} to {}", actor.id, previous, requested);
        return "updated";
    }

    private void applyLimits(Limits next) {
        limits = next;
        for (Peer peer : peers.values()) {
            if (peer.content != null && !next.uploads()) {
                withdraw(peer, "uploads_disabled");
            } else if (peer.content != null && !ShowcaseTransfers.fits(next,
                    peer.content.descriptor.packedBytes(), peer.content.descriptor.unpackedBytes())) {
                withdraw(peer, "size_limit");
            } else {
                transfers.enforceUploadLimits(peer);
            }
            sendPolicy(peer);
        }
    }

    private String revoke(Peer actor, Revoke request) {
        Peer target = peers.get(request.owner());
        if (target == null || target.mode != Mode.PUBLIC || target.revision != request.revision()
                || (target.kind != Kind.CUSTOM && target.kind != Kind.DIRECTORY
                && target.upload == null && !target.offerAllowed)) {
            OpenYsmShowcase.LOGGER.info("[Showcase] Operator {} received stale revocation for owner {} revision {}",
                    actor.id, request.owner(), request.revision());
            return "stale";
        }
        withdraw(target, "revoked");
        OpenYsmShowcase.LOGGER.info("[Showcase] Operator {} revoked owner {} revision {} (current revision {})",
                actor.id, target.id, request.revision(), target.revision);
        return "revoked";
    }

    private void managerPage(Peer actor, int requestedPage, long requestId, String status) {
        List<Peer> rows = peers.values().stream().filter(peer -> peer.mode == Mode.PUBLIC)
                .sorted(Comparator.comparing((Peer peer) -> peer.player().getScoreboardName()).thenComparing(peer -> peer.id))
                .toList();
        int page = Math.clamp(requestedPage, 0, Math.max(0, (rows.size() - 1) / PAGE_ROWS));
        int from = page * PAGE_ROWS;
        int to = Math.min(rows.size(), from + PAGE_ROWS);
        List<Row> results = new ArrayList<>(to - from);
        for (int i = from; i < to; i++) {
            Peer peer = rows.get(i);
            results.add(new Row(peer.id, peer.player().getScoreboardName(), peer.revision, peer.kind,
                    peer.kind == Kind.DEFAULT ? defaults.model : peer.model,
                    peer.content == null ? 0 : peer.content.descriptor.packedBytes(), peer.upload != null));
        }
        send(actor, new ManagerPage(requestId, page, to < rows.size(), limits, status, results));
    }

    private static boolean operator(Peer peer) {
        ServerPlayer player = peer.player();
        return player.permissions().hasPermission(Permissions.COMMANDS_ADMIN)
                || player.level().getServer().getPlayerList().getOps().get(player.nameAndId()) != null;
    }

    private void sendPolicy(Peer peer) {
        send(peer, new Policy(files.scope, limits, defaults.model, defaults.texture, operator(peer)));
    }

    private Appearance appearance(Peer peer) {
        var descriptor = peer.content == null ? null : peer.content.descriptor;
        String model = peer.kind == Kind.DEFAULT ? defaults.model : peer.model;
        String texture = peer.kind == Kind.DEFAULT ? defaults.texture : peer.texture;
        boolean actionExpired = peer.actionEnd > 0 && peer.actionEnd <= peer.player().level().getLevelData().getGameTime();
        return new Appearance(peer.id, peer.revision, peer.intent, peer.mode, peer.kind, model, texture,
                descriptor == null ? "" : descriptor.sha256(), descriptor == null ? 0 : descriptor.packedBytes(),
                descriptor == null ? 0 : descriptor.unpackedBytes(), actionExpired ? "" : peer.action,
                actionExpired ? 0 : peer.actionStart, actionExpired ? 0 : peer.actionEnd, Map.copyOf(peer.values));
    }

    private void broadcast(Peer peer, Reply message) {
        send(peer, message);
        broadcastTracking(peer, message);
    }

    private void broadcastTracking(Peer peer, Reply message) {
        for (ServerPlayer player : PlayerLookup.tracking(peer.player())) {
            Peer viewer = peers.get(player.getUUID());
            if (viewer != null && viewer != peer && viewer.player() == player && player.level() == peer.player().level()) {
                send(viewer, message);
            }
        }
    }

    Peer peer(UUID uuid) {
        return peers.get(uuid);
    }

    boolean connected(Peer peer) {
        return peers.get(peer.id) == peer && server.getPlayerList().getPlayer(peer.id) == peer.player();
    }

    static boolean tracks(Peer viewer, Peer owner) {
        return viewer != owner && viewer.player().level() == owner.player().level()
                && PlayerLookup.tracking(owner.player()).contains(viewer.player());
    }

    private final class TransferHost implements ShowcaseTransfers.Host {
        @Override public Limits limits() { return ShowcaseServer.this.limits; }
        @Override public long now() { return System.nanoTime(); }
        @Override public int bandwidthMbps() { return ServerConfig.BANDWIDTH_LIMIT.get(); }
        @Override public boolean canChoose(Peer peer) { return ShowcaseServer.this.canChoose(peer); }
        @Override public boolean send(Peer peer, Reply reply) { return ShowcaseServer.send(peer, reply); }
        @Override public Peer peer(UUID id) { return ShowcaseServer.this.peer(id); }
        @Override public boolean connected(Peer peer) { return ShowcaseServer.this.connected(peer); }
        @Override public boolean hasLegacyOverride(Peer peer) { return ShowcaseServer.hasLegacyOverride(peer); }
        @Override public boolean sameLevel(Peer viewer, Peer owner) { return viewer.player().level() == owner.player().level(); }

        @Override public String pullBlockReason(Peer viewer, Peer owner) {
            if (!tracks(viewer, owner)) return "not_tracking";
            ServerPlayer player = owner.player();
            return player.isInvisibleTo(viewer.player()) && !player.isCurrentlyGlowing() ? "not_visible" : null;
        }

        @Override public void publish(Peer peer, Offer offer, ShowcaseTransfers.Content content) {
            ShowcaseServer.this.publish(peer, offer, content);
        }
    }

    private static boolean canSend(ServerPlayer player) {
        return player.connection != null && player.connection.isAcceptingMessages()
                && ServerPlayNetworking.canSend(player, ToClient.TYPE);
    }

    static boolean send(Peer peer, Reply message) {
        if (!canSend(peer.player())) return false;
        ServerPlayNetworking.send(peer.player(), new ToClient(message));
        return true;
    }

    private static Defaults currentDefaults() {
        var config = ServerModelManager.getDefaultModelConfig();
        return safeText(config.getLeft(), false) && safeText(config.getRight(), false)
                ? new Defaults(config.getLeft(), config.getRight()) : new Defaults("default", "default");
    }

    private record Defaults(String model, String texture) {}

    /** Appearance keys retain their authored text, including Minecraft formatting markers. */
    static boolean safeText(String value, boolean allowEmpty) {
        return value.length() <= 128 && (allowEmpty || !value.isBlank()) && value.codePoints().allMatch(codePoint -> {
            int type = Character.getType(codePoint);
            return type != Character.CONTROL && type != Character.FORMAT && type != Character.SURROGATE
                    && type != Character.LINE_SEPARATOR && type != Character.PARAGRAPH_SEPARATOR;
        });
    }

    private static boolean safeKey(String key) {
        return !key.isEmpty() && key.length() <= 48 && key.chars().allMatch(c ->
                c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9' || c == '_' || c == '.');
    }

    static final class Peer {
        final UUID id;
        final ServerGamePacketListenerImpl connection;
        final Map<String, Float> values = new LinkedHashMap<>();
        final Map<Long, ShowcaseTransfers.Download> downloads = new HashMap<>();
        final Rate helloRate = new Rate(1, 1);
        final Rate selectReplayRate = new Rate(1, 2);
        final Rate directoryRate = new Rate(6, 4);
        final Rate offerRate = new Rate(6, 4);
        final Rate pullRate = new Rate(16, 8);
        final Rate cosmeticsRate = new Rate(20, 20);
        final Rate eventRate = new Rate(8, 8);
        final Rate managerRate = new Rate(4, 2);
        long intent;
        long revision;
        long lastPull;
        int activeDownloads;
        Mode mode = Mode.LOCAL;
        Kind kind = Kind.VANILLA;
        String model = "";
        String texture = "";
        String action = "";
        long actionStart;
        long actionEnd;
        boolean offerAllowed;
        String selectFailure;
        ShowcaseTransfers.Content content;
        ShowcaseTransfers.Upload upload;

        Peer(ServerPlayer player, long revision) {
            this(player.getUUID(), player.connection, revision);
        }

        Peer(UUID id, ServerGamePacketListenerImpl connection, long revision) {
            this.id = id;
            this.connection = connection;
            this.revision = revision;
        }

        ServerPlayer player() {
            return connection.player;
        }
    }

    private static final class Rate {
        private final int burst;
        private final int perSecond;
        private double tokens;
        private long updated = System.nanoTime();

        Rate(int burst, int perSecond) {
            this.burst = burst;
            this.perSecond = perSecond;
            this.tokens = burst;
        }

        boolean take(long now) {
            tokens = Math.min(burst, tokens + (now - updated) * (perSecond / 1e9));
            updated = now;
            if (tokens < 1) return false;
            tokens--;
            return true;
        }
    }
}
