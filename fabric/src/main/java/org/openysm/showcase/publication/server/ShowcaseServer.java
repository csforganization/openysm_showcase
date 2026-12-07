package org.openysm.showcase.publication.server;

import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.capability.AuthModelsCapability;
import org.openysm.showcase.capability.ModelInfoCapability;
import org.openysm.showcase.config.ServerConfig;
import org.openysm.showcase.model.ServerModelManager;
import org.openysm.showcase.network.NetworkHandler;
import org.openysm.showcase.publication.LookProtocol.*;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.EntityTrackingEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.storage.LevelResource;
import org.jetbrains.annotations.Nullable;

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
    private static final int INSPECTION_UPDATE_TICKS = 4;
    private static final double MAX_VALUE_MAGNITUDE = 1_000_000;

    private final MinecraftServer server;
    private final ShowcaseFiles files;
    private final ShowcaseTransfers transfers;
    private final Map<UUID, Peer> peers = new HashMap<>();
    private final LinkedHashSet<Peer> pendingSelects = new LinkedHashSet<>();
    private final Map<Peer, ActiveInspection> inspections = new LinkedHashMap<>();
    private Limits limits = ServerConfig.getShowcaseLimits();
    private Defaults defaults = currentDefaults();
    private long revision;
    private long tick;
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
        EntityTrackingEvents.STOP_TRACKING.register((entity, viewer) -> {
            if (entity instanceof ServerPlayer target) {
                ShowcaseServer state = SERVERS.get(viewer.level().getServer());
                if (state != null) state.stopTracking(target, viewer);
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
        if (peer != null && peer.player() == player) {
            state.sendPolicy(peer);
            if (!operator(peer)) state.stopInspection(peer, "denied");
        }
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
            case Restore restore -> restore(peer, restore, now);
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
            case Inspect inspect -> inspect(peer, inspect, now);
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
            if (select.intent() == peer.intent && !peer.restoring && !pendingSelects.contains(peer) && peer.selectReplayRate.take(now)) {
                send(peer, appearance(peer));
            }
            return;
        }
        // A newer intent always invalidates the previous upload and all of its pull authorizations.
        boolean retired = forgetSaved(peer.id);
        clearPublication(peer);
        peer.intent = select.intent();
        peer.mode = select.mode();
        peer.kind = select.mode() == Mode.PUBLIC ? Kind.DEFAULT : Kind.VANILLA;
        peer.model = peer.texture = "";
        peer.selectFailure = null;
        if (applyLegacyOverride(peer)) {
            if (peer.mode == Mode.PUBLIC) peer.selectFailure = "switch_denied";
        } else if (!retired) {
            peer.selectFailure = "appearance_save_failed";
        } else if (peer.mode == Mode.PUBLIC) {
            if (select.directory().isEmpty()) {
                peer.offerAllowed = canChoose(peer);
            } else if (!peer.directoryRate.take(now)) {
                peer.selectFailure = "rate_limited";
            } else if (canChoose(peer) && directoryUsable(peer, select.directory(), select.texture())) {
                if (files.saved.put(peer.id, new ShowcaseSavedLooks.Entry(select.directory(), select.texture(), null, null))) {
                    peer.kind = Kind.DIRECTORY;
                    peer.model = select.directory();
                    peer.texture = select.texture();
                } else {
                    peer.selectFailure = "appearance_save_failed";
                }
            } else {
                peer.selectFailure = "directory_denied";
            }
        }
        pendingSelects.add(peer);
    }

    private void restore(Peer peer, Restore request, long now) {
        if (request.intent() <= peer.intent) {
            if (request.intent() == peer.intent && !peer.restoring && !pendingSelects.contains(peer)
                    && peer.selectReplayRate.take(now)) {
                send(peer, appearance(peer));
                if (peer.selectFailure != null) send(peer, new UploadResult(peer.intent, false, peer.selectFailure));
            }
            return;
        }
        clearPublication(peer);
        peer.intent = request.intent();
        peer.mode = Mode.PUBLIC;
        peer.kind = Kind.DEFAULT;
        peer.model = peer.texture = "";
        peer.selectFailure = null;
        refreshLimits();
        if (applyLegacyOverride(peer) || !canChoose(peer)) {
            failRestore(peer, "switch_denied");
            return;
        }
        if (!peer.directoryRate.take(now)) {
            failRestore(peer, "rate_limited");
            return;
        }
        ShowcaseSavedLooks.Entry saved = files.saved.get(peer.id);
        if (saved == null || !saved.model().equals(request.model())
                || !(saved.body() == null ? "" : saved.body().sha256()).equals(request.hash())) {
            failRestore(peer, "restore_unavailable");
            return;
        }
        if (saved.body() == null) {
            if (directoryUsable(peer, saved.model(), saved.texture())) {
                peer.kind = Kind.DIRECTORY;
                peer.model = saved.model();
                peer.texture = saved.texture();
                pendingSelects.add(peer);
            } else failRestore(peer, "directory_denied");
            return;
        }
        if (!limits.uploads() || !ShowcaseTransfers.fits(limits, saved.body().packedBytes(), saved.body().unpackedBytes())) {
            failRestore(peer, limits.uploads() ? "size_limit" : "uploads_disabled");
            return;
        }
        peer.restoring = true;
        transfers.restoreSaved(saved, content -> {
            if (!connected(peer) || !peer.restoring || peer.intent != request.intent()) return;
            peer.restoring = false;
            if (content == null || !saved.equals(files.saved.get(peer.id))) failRestore(peer, "restore_unavailable");
            else if (!canChoose(peer)) failRestore(peer, "switch_denied");
            else if (!limits.uploads() || !ShowcaseTransfers.fits(limits, saved.body().packedBytes(), saved.body().unpackedBytes())) {
                failRestore(peer, limits.uploads() ? "size_limit" : "uploads_disabled");
            } else {
                content.references++;
                applyPublication(peer, saved.model(), saved.texture(), content);
            }
        });
    }

    private void failRestore(Peer peer, String reason) {
        peer.selectFailure = reason;
        pendingSelects.add(peer);
    }

    private boolean forgetSaved(UUID owner) {
        var saved = files.saved.get(owner);
        if (saved == null && files.saved.complete()) return true;
        if (!files.saved.remove(owner)) return false;
        transfers.retireSaved(saved);
        return true;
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
        try {
            content.path = files.preservePackage(content.path);
        } catch (IOException failure) {
            OpenYsmShowcase.LOGGER.warn("[Showcase] Could not keep a confirmed appearance", failure);
            transfers.release(content);
            send(peer, new UploadResult(peer.intent, false, "appearance_save_failed"));
            return;
        }
        var saved = new ShowcaseSavedLooks.Entry(offer.label(), offer.texture(), files.preservedId(content.path), content.descriptor);
        if (!files.saved.put(peer.id, saved)) {
            transfers.release(content);
            send(peer, new UploadResult(peer.intent, false, "appearance_save_failed"));
            return;
        }
        applyPublication(peer, offer.label(), offer.texture(), content);
        send(peer, new UploadResult(peer.intent, true, "published"));
    }

    private void applyPublication(Peer peer, String model, String texture, ShowcaseTransfers.Content content) {
        peer.revision = ++revision;
        peer.kind = Kind.CUSTOM;
        peer.model = model;
        peer.texture = texture;
        peer.action = "";
        peer.actionStart = peer.actionEnd = 0;
        peer.values.clear();
        peer.content = content;
        broadcast(peer, appearance(peer));
    }

    private void clearPublication(Peer peer) {
        pendingSelects.remove(peer);
        peer.revision = ++revision;
        peer.offerAllowed = false;
        peer.restoring = false;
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
        if (!peer.texture.equals(cosmetics.texture())) {
            var saved = files.saved.get(peer.id);
            if (saved == null || !files.saved.put(peer.id,
                    new ShowcaseSavedLooks.Entry(saved.model(), cosmetics.texture(), saved.blob(), saved.body()))) {
                send(peer, new UploadResult(peer.intent, false, "appearance_save_failed"));
                return;
            }
            peer.texture = cosmetics.texture();
        }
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

    /** Called only while vanilla builds the bundle for an actual entity tracking pair. */
    public static @Nullable Packet<? super ClientGamePacketListener> pairingAppearance(Entity entity, ServerPlayer viewer) {
        if (!(entity instanceof ServerPlayer target) || target == viewer || target.level() != viewer.level()) return null;
        ShowcaseServer state = SERVERS.get(viewer.level().getServer());
        if (state == null || !state.available() || !canSend(viewer)) return null;
        Peer owner = state.pairingPeer(target);
        if (owner == null || state.pairingPeer(viewer) == null) return null;
        return ServerPlayNetworking.createClientboundPacket(new ToClient(state.appearance(owner, owner.intent, target)));
    }

    private Peer pairingPeer(ServerPlayer player) {
        Peer peer = peers.get(player.getUUID());
        if (peer == null || peer.connection != player.connection || player.isRemoved() || !accepting(player)) return null;
        ServerPlayer current = peer.player();
        // Vanilla adds the replacement to the tracker before connection.player is assigned.
        if (current != player && !(current.isRemoved() && current.getUUID().equals(peer.id)
                && current.getId() == player.getId())) return null;
        return peer;
    }

    private void stopTracking(ServerPlayer target, ServerPlayer viewer) {
        Peer owner = peers.get(target.getUUID());
        Peer watcher = peers.get(viewer.getUUID());
        if (owner == null || watcher == null || owner.connection != target.connection || watcher.connection != viewer.connection) return;
        send(watcher, new Gone(owner.id, owner.revision));
        transfers.cancelTrackingPair(watcher, owner.id);
    }

    private void disconnect(ServerGamePacketListenerImpl handler) {
        Peer peer = peers.get(handler.player.getUUID());
        if (peer != null && peer.connection == handler) {
            stopInspection(peer, null);
            peers.remove(peer.id);
            broadcastTracking(peer, new Gone(peer.id, peer.revision));
            clearPublication(peer);
            transfers.cancelViewer(peer, null);
        }
        for (var entry : List.copyOf(inspections.entrySet())) {
            if (entry.getValue().connection == handler) stopInspection(entry.getKey(), "stale");
        }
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
        refreshInspections();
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
        if (request.revision() <= 0 || target == null || !connected(target)
                || target.mode != Mode.PUBLIC || target.revision != request.revision()
                || (target.kind != Kind.CUSTOM && target.kind != Kind.DIRECTORY
                && target.upload == null && !target.offerAllowed)) {
            OpenYsmShowcase.LOGGER.info("[Showcase] Operator {} received stale revocation for owner {} revision {}",
                    actor.id, request.owner(), request.revision());
            return "stale";
        }
        if (!forgetSaved(target.id)) return "appearance_save_failed";
        withdraw(target, "revoked");
        OpenYsmShowcase.LOGGER.info("[Showcase] Operator {} revoked owner {} revision {} (current revision {})",
                actor.id, target.id, request.revision(), target.revision);
        return "revoked";
    }

    private void managerPage(Peer actor, int requestedPage, long requestId, String status) {
        List<ServerPlayer> rows = server.getPlayerList().getPlayers().stream()
                .filter(ShowcaseServer::accepting)
                .sorted(Comparator.comparing(ServerPlayer::getScoreboardName).thenComparing(ServerPlayer::getUUID))
                .toList();
        int page = Math.clamp(requestedPage, 0, Math.max(0, (rows.size() - 1) / PAGE_ROWS));
        int from = page * PAGE_ROWS;
        int to = Math.min(rows.size(), from + PAGE_ROWS);
        List<Row> results = new ArrayList<>(to - from);
        for (int i = from; i < to; i++) {
            ServerPlayer player = rows.get(i);
            Peer peer = livePeer(player);
            Appearance look = sharedAppearance(player, peer);
            results.add(new Row(look.player(), player.getScoreboardName(), look.revision(), look.mode(), look.kind(),
                    look.model(), look.packedBytes(), peer != null && peer.upload != null));
        }
        send(actor, new ManagerPage(requestId, page, to < rows.size(), limits, status, results));
    }

    private void inspect(Peer actor, Inspect request, long now) {
        ActiveInspection active = inspections.get(actor);
        long requestId = request.requestId();
        if (request.target() == null) {
            if (active != null && active.id == requestId) stopInspection(actor, null);
            return;
        }
        if (requestId <= actor.lastInspection) return;
        actor.lastInspection = requestId;
        stopInspection(actor, null);
        if (!actor.inspectionRate.take(now)) {
            if (actor.inspectionRejectionRate.take(now)) send(actor, new Inspection(requestId, null, "rate_limited"));
            return;
        }
        ServerPlayer target = server.getPlayerList().getPlayer(request.target());
        String reason = inspectionBlockReason(actor, target);
        if (reason != null) {
            if (reason.equals("denied")) sendPolicy(actor);
            send(actor, new Inspection(requestId, null, reason));
        } else {
            Appearance look = sharedAppearance(target, livePeer(target));
            if (send(actor, new Inspection(requestId, look, "ok"))) {
                inspections.put(actor, new ActiveInspection(requestId, target.connection, look));
            }
        }
    }

    private void refreshInspections() {
        boolean update = ++tick % INSPECTION_UPDATE_TICKS == 0;
        if (inspections.isEmpty()) return;
        for (var entry : List.copyOf(inspections.entrySet())) {
            Peer actor = entry.getKey();
            ActiveInspection inspection = entry.getValue();
            ServerPlayer target = currentTarget(inspection);
            String reason = inspectionBlockReason(actor, target);
            if (reason != null) {
                stopInspection(actor, connected(actor) ? reason : null);
            } else if (update) {
                Appearance look = sharedAppearance(target, livePeer(target));
                if (!look.equals(inspection.sent)) {
                    if (!send(actor, new Inspection(inspection.id, look, "ok"))) stopInspection(actor, null);
                    else inspection.sent = look;
                }
            }
        }
    }

    private void stopInspection(Peer actor, String reason) {
        ActiveInspection inspection = inspections.remove(actor);
        if (inspection == null) return;
        transfers.cancelInspection(actor, inspection.id);
        if (reason != null) send(actor, new Inspection(inspection.id, null, reason));
    }

    private ServerPlayer currentTarget(ActiveInspection inspection) {
        ServerPlayer target = server.getPlayerList().getPlayer(inspection.sent.player());
        return target != null && target.connection == inspection.connection ? target : null;
    }

    private String inspectionBlockReason(Peer actor, ServerPlayer target) {
        if (!connected(actor) || !operator(actor)) return "denied";
        return accepting(target) ? null : "stale";
    }

    private String inspectionPullBlockReason(Peer actor, Peer target, Pull pull) {
        ActiveInspection inspection = inspections.get(actor);
        ServerPlayer player = inspection == null ? null : currentTarget(inspection);
        String reason = inspectionBlockReason(actor, player);
        if (reason != null) return reason;
        if (target == null || !connected(target) || inspection.id != pull.inspectionId() || player != target.player()
                || !pull.target().equals(target.id) || inspection.sent.revision() != pull.revision()
                || target.revision != pull.revision() || target.mode != Mode.PUBLIC || target.kind != Kind.CUSTOM) return "stale";
        return null;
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
        return appearance(peer, peer.intent);
    }

    private Appearance appearance(Peer peer, long intent) {
        return appearance(peer, intent, peer.player());
    }

    private Appearance appearance(Peer peer, long intent, ServerPlayer player) {
        var descriptor = peer.content == null ? null : peer.content.descriptor;
        String model = peer.kind == Kind.DEFAULT ? defaults.model : peer.model;
        String texture = peer.kind == Kind.DEFAULT ? defaults.texture : peer.texture;
        boolean actionExpired = peer.actionEnd > 0 && peer.actionEnd <= player.level().getLevelData().getGameTime();
        return new Appearance(peer.id, peer.revision, intent, peer.mode, peer.kind, model, texture,
                descriptor == null ? "" : descriptor.sha256(), descriptor == null ? 0 : descriptor.packedBytes(),
                descriptor == null ? 0 : descriptor.unpackedBytes(), actionExpired ? "" : peer.action,
                actionExpired ? 0 : peer.actionStart, actionExpired ? 0 : peer.actionEnd, Map.copyOf(peer.values));
    }

    private Appearance sharedAppearance(ServerPlayer player, Peer peer) {
        if (peer != null) return appearance(peer, 0);
        var capability = ModelInfoCapability.get(player).orElse(null);
        Kind kind = Kind.VANILLA;
        String model = "";
        String texture = "";
        if (capability != null) {
            if (capability.isDisabled()) {
                kind = Kind.FORCED_VANILLA;
            } else if (capability.isMandatory() || NetworkHandler.isPlayerConnected(player)) {
                String selected = capability.getModelId();
                String skin = capability.getSelectTexture();
                if (safeText(selected, false) && safeText(skin, false)
                        && ServerModelManager.getServerModelInfo().containsKey(selected)) {
                    kind = capability.isMandatory() ? Kind.FORCED_DIRECTORY : Kind.DIRECTORY;
                    model = selected;
                    texture = skin;
                }
            }
        }
        Mode mode = kind == Kind.DIRECTORY ? Mode.PUBLIC : Mode.VANILLA;
        return new Appearance(player.getUUID(), 0, 0, mode, kind, model, texture, "", 0, 0, "", 0, 0, Map.of());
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

    private Peer livePeer(ServerPlayer player) {
        Peer peer = peers.get(player.getUUID());
        return peer != null && peer.connection == player.connection && peer.player() == player ? peer : null;
    }

    boolean connected(Peer peer) {
        ServerPlayer player = peer.player();
        return peers.get(peer.id) == peer && server.getPlayerList().getPlayer(peer.id) == player
                && player.connection == peer.connection && accepting(player);
    }

    private static boolean accepting(ServerPlayer player) {
        return player != null && player.connection != null && player.connection.isAcceptingMessages();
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
            if (viewer == owner) return owner.mode == Mode.PUBLIC && owner.kind == Kind.CUSTOM ? null : "unavailable";
            if (!tracks(viewer, owner)) return "not_tracking";
            ServerPlayer player = owner.player();
            return player.isInvisibleTo(viewer.player()) && !player.isCurrentlyGlowing() ? "not_visible" : null;
        }

        @Override public String inspectionPullBlockReason(Peer actor, Peer target, Pull pull) {
            return ShowcaseServer.this.inspectionPullBlockReason(actor, target, pull);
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

    private static final class ActiveInspection {
        final long id;
        final ServerGamePacketListenerImpl connection;
        Appearance sent;

        ActiveInspection(long id, ServerGamePacketListenerImpl connection, Appearance sent) {
            this.id = id;
            this.connection = connection;
            this.sent = sent;
        }
    }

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
        final Rate inspectionRate = new Rate(4, 4);
        final Rate inspectionRejectionRate = new Rate(4, 2);
        long lastInspection;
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
        boolean restoring;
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
