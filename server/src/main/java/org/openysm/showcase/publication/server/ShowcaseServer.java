package org.openysm.showcase.publication.server;

import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.MaidDeathFilm;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.MaidIntegration;
import org.openysm.showcase.capability.ModelInfoCapability;
import org.openysm.showcase.config.ServerConfig;
import org.openysm.showcase.model.BundledModels;
import org.openysm.showcase.model.ServerModelManager;
import org.openysm.showcase.publication.LookProtocol.*;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.EntityTrackingEvents;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.level.storage.LevelResource;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.openysm.showcase.publication.LookProtocol.MAX_ACTION_TICKS;
import static org.openysm.showcase.publication.LookProtocol.PAGE_ROWS;
import static org.openysm.showcase.publication.LookProtocol.validMaidDeathLookExpiry;
import static org.openysm.showcase.publication.LookProtocol.validPublicLookExpiry;

/** The server thread owns all connection, publication, tracking and policy state. */
public final class ShowcaseServer {
    private static final Map<MinecraftServer, ShowcaseServer> SERVERS = new java.util.concurrent.ConcurrentHashMap<>();
    private static final int POLICY_POLL_TICKS = 20;
    private static final int MOTION_CHECKPOINT_TICKS = 100;
    private static final int OFFLINE_LOOK_SWEEP_TICKS = 20 * 60;
    private static final int OFFLINE_LOOKS_PER_TICK = 4;
    private static final long ONLINE_LOOK_CHECKPOINT_MILLIS = TimeUnit.MINUTES.toMillis(5);

    private final MinecraftServer server;
    private final ShowcaseFiles files;
    private final ShowcaseTransfers transfers;
    private final ShowcaseMaidServer maids;
    private final ShowcaseMotionStore motion;
    private final Map<UUID, Peer> peers = new HashMap<>();
    private final LinkedHashSet<Peer> pendingSelects = new LinkedHashSet<>();
    private final Map<Peer, ActiveInspection> inspections = new LinkedHashMap<>();
    private Limits limits = ServerConfig.getShowcaseLimits();
    private Mode defaultMode = ServerConfig.getShowcaseDefaultMode();
    private Mode defaultMaidMode = ServerConfig.getShowcaseDefaultMaidMode();
    private Mode defaultBotMode = ServerConfig.getShowcaseDefaultBotMode();
    private int publicLookExpiryDays = ServerConfig.getPublicLookExpiryDays();
    private int maidDeathLookExpiryDays = ServerConfig.getMaidDeathLookExpiryDays();
    private Defaults defaults = currentDefaults();
    private int untilPolicyPoll = POLICY_POLL_TICKS;
    private int untilMotionCheckpoint = MOTION_CHECKPOINT_TICKS;
    private int untilOfflineLookSweep = 1;
    private final ArrayDeque<UUID> offlineLookSweep = new ArrayDeque<>();
    private final Set<UUID> expiredRestoreBlocked = new HashSet<>();

    private ShowcaseServer(MinecraftServer server, ShowcaseFiles files) {
        this.server = server;
        this.files = files;
        this.transfers = new ShowcaseTransfers(new TransferHost(), files);
        this.motion = new ShowcaseMotionStore(files.saved.directory, limits.persistActions());
        this.maids = new ShowcaseMaidServer(files, transfers, motion, this::peer, () -> defaults);
    }

    public static void register() {
        MaidDeathFilm.register();
        ServerPlayNetworking.registerGlobalReceiver(ToServer.TYPE, (packet, context) -> {
            ShowcaseServer state = SERVERS.get(context.server());
            if (state != null) state.receive(context.player(), packet.message(), Dialect.CURRENT);
        });
        ServerPlayNetworking.registerGlobalReceiver(BotSettings.TYPE, (packet, context) -> {
            ShowcaseServer state = SERVERS.get(context.server());
            if (state != null && ServerPlayNetworking.canSend(context.player(), BotPolicy.TYPE)) {
                state.receive(context.player(), packet.change(), Dialect.CURRENT, packet);
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(V19ToServer.TYPE, (packet, context) -> {
            ShowcaseServer state = SERVERS.get(context.server());
            if (state != null) state.receive(context.player(), packet.message(), Dialect.V19);
        });
        ServerPlayNetworking.registerGlobalReceiver(V17ToServer.TYPE, (packet, context) -> {
            ShowcaseServer state = SERVERS.get(context.server());
            if (state != null) state.receive(context.player(), packet.message(), Dialect.V17);
        });
        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            if (!OpenYsmShowcase.isAvailable()) return;
            try {
                var state = new ShowcaseServer(server, ShowcaseFiles.open(server.getWorldPath(LevelResource.ROOT)));
                SERVERS.put(server, state);
                CarpetBots.install(server, state::peer);
            } catch (IOException e) {
                OpenYsmShowcase.LOGGER.warn("[Showcase] Could not initialize cache for this world", e);
            }
        });
        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((server, resources, success) -> {
            ShowcaseServer state = SERVERS.get(server);
            if (success && state != null) CarpetBots.install(server, state::peer);
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            ShowcaseServer state = SERVERS.remove(server);
            if (state != null) {
                state.refreshSettings();
                state.maids.flushRevivalRetriesOnStop(server, state.maidDeathLookExpiryDays);
                state.checkpointMotion();
                state.checkpointOnlineLooks();
                state.transfers.close();
            }
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            ShowcaseServer state = SERVERS.get(server);
            if (state != null && !CarpetBots.fake(handler.player)) state.recordJoin(handler.player.getUUID());
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            // Fabric can fire DISCONNECT from Netty's channelInactive. Always queue the whole
            // cleanup so even a synchronous disconnect cannot remove a peer during iteration.
            server.schedule(server.wrapRunnable(() -> {
                ShowcaseServer state = SERVERS.get(server);
                if (state == null) return;
                state.recordDeparture(handler);
                state.disconnect(handler);
            }));
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (!(entity.level() instanceof ServerLevel level)) return;
            ShowcaseServer state = SERVERS.get(level.getServer());
            if (state == null) return;
            if (entity instanceof ServerPlayer player) state.endActionOnDeath(player);
            else if (entity instanceof TamableAnimal maid && MaidIntegration.isMaid(maid)) state.maids.died(maid);
        });
        EntityTrackingEvents.START_TRACKING.register((entity, viewer) -> {
            if (!(entity instanceof ServerPlayer target) || !CarpetBots.fake(target)) return;
            ShowcaseServer state = SERVERS.get(viewer.level().getServer());
            Peer watcher = state == null ? null : state.pairingPeer(viewer);
            if (watcher != null && watcher.bots != null) watcher.bots.start(target);
        });
        EntityTrackingEvents.STOP_TRACKING.register((entity, viewer) -> {
            ShowcaseServer state = SERVERS.get(viewer.level().getServer());
            if (state == null) return;
            if (entity instanceof ServerPlayer target) state.stopTracking(target, viewer);
            else if (MaidIntegration.isMaid(entity)) {
                Peer watcher = state.pairingPeer(viewer);
                if (watcher != null) state.maids.stopTracking(entity, watcher);
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            ShowcaseServer state = SERVERS.get(server);
            if (state != null) state.tick();
        });
    }

    /** Called only for the film emitted by Liequan's actual death/tombstone path. */
    public static UUID maidDeathFilmToken(TamableAnimal maid) {
        if (!(maid.level() instanceof ServerLevel level) || !MaidIntegration.isMaid(maid)) return null;
        ShowcaseServer state = SERVERS.get(level.getServer());
        var death = state == null ? null : state.maids.recordDeath(maid);
        return death == null ? null : death.token();
    }

    /** Only a verified operator recall may carry forward an existing, unexpired death record. */
    public static UUID recalledMaidToken(TamableAnimal maid) {
        if (!(maid.level() instanceof ServerLevel level) || !MaidIntegration.isMaid(maid) || maid.getOwnerReference() == null) return null;
        var state = SERVERS.get(level.getServer());
        var death = state == null ? null : state.files.saved.maidDeath(maid.getUUID());
        if (death == null || !maid.getOwnerReference().getUUID().equals(death.owner())
                || death.expired(System.currentTimeMillis(), ServerConfig.getMaidDeathLookExpiryDays())) return null;
        return death.token();
    }

    public static void maidRevivedFromFilm(TamableAnimal maid, UUID subject, UUID token) {
        if (!(maid.level() instanceof ServerLevel level) || !MaidIntegration.isMaid(maid)) return;
        ShowcaseServer state = SERVERS.get(level.getServer());
        if (state != null) state.maids.revive(state.server, maid, subject, token, ServerConfig.getMaidDeathLookExpiryDays());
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

    /** Reconcile selectable directory references after the existing server catalog is replaced. */
    public static void catalogChanged(MinecraftServer server) {
        if (!server.isSameThread()) {
            server.execute(() -> catalogChanged(server));
            return;
        }
        ShowcaseServer state = SERVERS.get(server);
        if (state != null) {
            state.peers.values().forEach(state::reconcileDirectory);
            state.maids.catalogChanged(server);
        }
    }

    private void reconcileDirectory(Peer peer) {
        if (peer.kind != Kind.DIRECTORY) return;
        if (!directoryUsable(peer.model, peer.texture)) {
            withdraw(peer, "directory_denied");
        } else if (peer.saved != null && !Objects.equals(peer.motionScope, scope(peer, peer.saved.entry()))) {
            motion.clearAction(peer.motionScope);
            peer.revision = files.saved.nextRevision();
            bindMotion(peer, false);
            broadcast(peer, appearance(peer));
        }
    }

    boolean canChoose(Peer peer) {
        return ServerConfig.CAN_SWITCH_MODEL.get() && !hasLegacyOverride(peer);
    }

    static boolean hasLegacyOverride(Peer peer) {
        return ModelInfoCapability.get(peer.player()).map(ModelInfoCapability::hasAppearanceOverride).orElse(false);
    }

    private boolean available() {
        return server.isDedicatedServer() || server.isPublished();
    }

    private void receive(ServerPlayer player, Request request, Dialect dialect) {
        receive(player, request, dialect, null);
    }

    private void receive(ServerPlayer player, Request request, Dialect dialect, @Nullable BotSettings bots) {
        if (!available() || CarpetBots.fake(player) || !canSend(player, dialect) || player.connection.player != player
                || server.getPlayerList().getPlayer(player.getUUID()) != player) return;
        Peer peer = peers.get(player.getUUID());
        if (request instanceof Hello hello) {
            if (peer != null && peer.connection == player.connection && peer.dialect != dialect) return;
            hello(player, peer, hello, dialect);
            return;
        }
        if (peer == null || peer.dialect != dialect || peer.connection != player.connection || peer.player() != player) return;
        if (request instanceof Cosmetics || request instanceof RunFormAction || request instanceof Restore || request instanceof Select
                || request instanceof MaidAct || request instanceof MaidValues || request instanceof MaidForm || request instanceof MaidSelect) {
            refreshSettings();
        }
        long now = System.nanoTime();
        switch (request) {
            case Select select -> select(peer, select, now);
            case MaidSelect select -> {
                if (select.action() == MaidAction.CANCEL || peer.directoryRate.take(now)) maids.select(peer, select);
                else if (select.requestId() > 0) send(peer, new UploadResult(-select.requestId(), false, "rate_limited"));
            }
            case MaidQuery query -> { if (peer.maidQueryRate.take(now)) maids.query(peer, query); }
            case MaidTexture texture -> {
                if (peer.directoryRate.take(now)) maids.texture(peer, texture);
                else if (texture.requestId() > 0) send(peer, new UploadResult(-texture.requestId(), false, "rate_limited"));
            }
            case MaidAct action -> { if (peer.cosmeticsRate.take(now)) maids.act(peer, action); }
            case MaidValues values -> { if (peer.cosmeticsRate.take(now)) maids.values(peer, values); }
            case MaidForm form -> { if (peer.eventRate.take(now)) maids.form(peer, form); }
            case MaidEvent event -> { if (peer.eventRate.take(now)) maids.event(peer, event); }
            case Restore restore -> restore(peer, restore, now);
            case Offer offer -> {
                if (peer.offerRate.take(now)) {
                    refreshSettings();
                    transfers.offer(peer, offer, now);
                }
            }
            case UploadPart part -> transfers.uploadPart(peer, part, now);
            case Pull pull -> { if (peer.pullRate.take(now)) transfers.pull(peer, pull, now); }
            case PullAck ack -> transfers.ack(peer, ack, now);
            case CancelPull cancel -> transfers.cancel(peer, cancel);
            case Cosmetics cosmetics -> cosmetics(peer, cosmetics, now);
            case RunModelEvent event -> { if (peer.eventRate.take(now)) relayModelEvent(peer, event); }
            case RunFormAction action -> { if (peer.eventRate.take(now)) relayFormAction(peer, action); }
            case Manager manager -> manage(peer, manager.page(), manager.requestId(), request, now, null);
            case Inspect inspect -> inspect(peer, inspect, now);
            case ChangeLimits change -> manage(peer, change.page(), change.requestId(), request, now, bots);
            case Revoke revoke -> manage(peer, revoke.page(), revoke.requestId(), request, now, null);
            case Hello ignored -> { }
        }
    }

    private void hello(ServerPlayer player, Peer previous, Hello hello, Dialect dialect) {
        if (previous != null && previous.connection == player.connection) {
            if (previous.helloRate.take(System.nanoTime())) sendPolicy(previous);
            return;
        }
        if (previous != null) disconnect(previous.connection);
        refreshSettings();
        Peer peer = new Peer(player, files.saved.nextRevision());
        peer.dialect = dialect;
        peer.maidModels = hello.maidModels() && MaidIntegration.supported();
        // Keep Policy.maidModels specific to TLM, including on new clients without TLM.
        if (CarpetBots.supported(peer)) peer.bots = new CarpetBots(peer, maids);
        peer.mode = hello.localOnly() ? Mode.LOCAL : defaultMode;
        peer.kind = peer.mode == Mode.PUBLIC ? Kind.DEFAULT : Kind.VANILLA;
        peer.helloRate.take(System.nanoTime());
        applyLegacyOverride(peer);
        peers.put(peer.id, peer);
        sendPolicy(peer);
        broadcast(peer, appearance(peer));
        // Some entities began tracking before the client negotiated the channel.
        for (Peer target : peers.values()) {
            if (target != peer && tracks(peer, target)) {
                Reply visible = visibleTo(peer, target, appearance(target));
                if (visible != null) send(peer, visible);
            }
        }
        maids.initial(peer);
        if (peer.bots != null) peer.bots.initial();
    }

    private void select(Peer peer, Select select, long now) {
        if (select.intent() <= peer.intent) {
            if (select.intent() == peer.intent && !peer.restoring && !pendingSelects.contains(peer) && peer.selectReplayRate.take(now)) {
                send(peer, appearance(peer));
                acknowledgeSelection(peer);
            }
            return;
        }
        if (select.prepareUpload() && (select.mode() != Mode.PUBLIC || !select.directory().isEmpty())) {
            send(peer, new UploadResult(select.intent(), false, "invalid_offer"));
            return;
        }
        boolean replacing = peer.mode == Mode.PUBLIC && select.mode() == Mode.PUBLIC
                && (select.prepareUpload() || !select.directory().isEmpty())
                && peer.kind != Kind.FORCED_DIRECTORY && peer.kind != Kind.FORCED_VANILLA && !hasLegacyOverride(peer);
        if (replacing) {
            cancelSelection(peer);
        } else {
            motion.clearAction(peer.motionScope);
            clearPublication(peer);
            peer.mode = select.mode();
            peer.kind = select.mode() == Mode.PUBLIC ? Kind.DEFAULT : Kind.VANILLA;
            peer.model = peer.texture = "";
        }
        peer.intent = select.intent();
        peer.selectFailure = null;
        boolean forced = applyLegacyOverride(peer);
        if (peer.mode != Mode.PUBLIC) {
            if (!forgetSaved(peer.id)) peer.selectFailure = "appearance_save_failed";
        } else if (forced) {
            peer.selectFailure = "switch_denied";
        } else if (select.prepareUpload()) {
            if (!canChoose(peer)) peer.selectFailure = "switch_denied";
            else if (!limits.uploads()) peer.selectFailure = "uploads_disabled";
            else peer.offerAllowed = true;
        } else if (!select.directory().isEmpty()) {
            selectDirectory(peer, select, now);
        }
        if (replacing && (select.prepareUpload() || peer.selectFailure != null)) send(peer, appearance(peer));
        else broadcast(peer, appearance(peer));
        acknowledgeSelection(peer);
    }

    private void selectDirectory(Peer peer, Select select, long now) {
        if (!peer.directoryRate.take(now)) {
            peer.selectFailure = "rate_limited";
            return;
        }
        String model = ServerModelManager.resolveLegacyDirectoryId(select.directory());
        String texture = canChoose(peer) ? directoryTexture(model, select.texture(), true) : null;
        if (texture == null) {
            peer.selectFailure = "directory_denied";
        } else if (!save(peer, new ShowcaseSavedLooks.Entry(model, texture, null, null, peer.player().getScoreboardName()))) {
            peer.selectFailure = "appearance_save_failed";
        } else {
            motion.clearAction(peer.motionScope);
            retirePublication(peer);
            peer.kind = Kind.DIRECTORY;
            peer.model = model;
            peer.texture = texture;
            bindMotion(peer, false);
        }
    }

    private void acknowledgeSelection(Peer peer) {
        if (peer.selectFailure != null) send(peer, new UploadResult(peer.intent, false, peer.selectFailure));
        else if (peer.offerAllowed) send(peer, new UploadReady(peer.intent));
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
        motion.clearAction(peer.motionScope);
        clearPublication(peer);
        peer.intent = request.intent();
        peer.mode = Mode.PUBLIC;
        peer.kind = Kind.DEFAULT;
        peer.model = peer.texture = "";
        peer.selectFailure = null;
        if (applyLegacyOverride(peer) || !canChoose(peer)) {
            failRestore(peer, "switch_denied");
            return;
        }
        if (!peer.directoryRate.take(now)) {
            failRestore(peer, "rate_limited");
            return;
        }
        var snapshot = files.saved.snapshot(peer.id);
        var saved = snapshot == null ? null : snapshot.entry();
        if (saved == null || expiredRestoreBlocked.contains(peer.id)
                || !(saved.model().equals(request.model()) || saved.body() == null
                && BundledModels.contains(saved.model()) && BundledModels.path(saved.model()).equals(request.model()))
                || !(saved.body() == null ? "" : saved.body().sha256()).equals(request.hash())) {
            failRestore(peer, "restore_unavailable");
            return;
        }
        if (saved.body() == null) {
            String model = ServerModelManager.resolveLegacyDirectoryId(saved.model());
            if (!directoryUsable(model, saved.texture())) {
                failRestore(peer, "directory_denied");
                return;
            }
            if (saved.model().equals(model)) peer.saved = snapshot;
            else if (!save(peer, new ShowcaseSavedLooks.Entry(model, saved.texture(), null, null, saved.name()))) {
                failRestore(peer, "appearance_save_failed");
                return;
            }
            peer.kind = Kind.DIRECTORY;
            peer.model = model;
            peer.texture = saved.texture();
            bindMotion(peer, true);
            pendingSelects.add(peer);
            return;
        }
        peer.saved = snapshot;
        peer.restoring = true;
        transfers.restoreSaved(saved, restored -> {
            if (!connected(peer) || !peer.restoring || peer.intent != request.intent()) return;
            peer.restoring = false;
            if (snapshot != files.saved.snapshot(peer.id)) failRestore(peer, "restore_unavailable");
            else if (restored.content() == null) failRestore(peer, restored.failureStatus("restore_unavailable"));
            else if (!canChoose(peer)) failRestore(peer, "switch_denied");
            else if (!restored.content().supports(peer)) failRestore(peer, "restore_unavailable");
            else {
                var content = restored.content();
                content.references++;
                applyPublication(peer, saved.model(), saved.texture(), content, true);
            }
        });
    }

    private void failRestore(Peer peer, String reason) {
        peer.saved = null;
        peer.selectFailure = reason;
        pendingSelects.add(peer);
    }

    private boolean save(Peer peer, ShowcaseSavedLooks.Entry entry) {
        var previous = files.saved.get(peer.id);
        if (!files.saved.put(peer.id, entry)) return false;
        expiredRestoreBlocked.remove(peer.id);
        peer.saved = files.saved.snapshot(peer.id);
        if (previous != peer.saved.entry()) transfers.retireSaved(previous);
        return true;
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
            acknowledgeSelection(peer);
        }
        pendingSelects.clear();
    }

    private void refreshLegacyOverride(Peer peer) {
        boolean wasForced = peer.kind == Kind.FORCED_DIRECTORY || peer.kind == Kind.FORCED_VANILLA;
        boolean isForced = hasLegacyOverride(peer);
        if (!wasForced && !isForced) return;
        boolean hadOffer = peer.upload != null && peer.upload.offer.intent() > 0 || peer.offerAllowed || peer.content != null;
        motion.clearAction(peer.motionScope);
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
            String model = ServerModelManager.resolveLegacyDirectoryId(capability.getModelId());
            String texture = capability.getSelectTexture();
            boolean valid = safeText(model, false) && safeText(texture, false);
            peer.model = valid ? model : defaults.model;
            peer.texture = valid ? texture : defaults.texture;
        }
        return true;
    }

    private static boolean directoryUsable(String model, String texture) {
        return directoryTexture(model, texture, false) != null;
    }

    static @Nullable String directoryTexture(String model, String texture, boolean allowDefault) {
        if (!safeText(model, false) || !safeText(texture, allowDefault)) return null;
        String resolved = ServerModelManager.getShowcaseDirectoryTexture(model, texture, allowDefault);
        return resolved != null && safeText(resolved, false) ? resolved : null;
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
        var saved = new ShowcaseSavedLooks.Entry(offer.label(), offer.texture(), files.preservedId(content.path),
                content.descriptor, peer.player().getScoreboardName());
        if (!save(peer, saved)) {
            transfers.release(content);
            send(peer, new UploadResult(peer.intent, false, "appearance_save_failed"));
            return;
        }
        applyPublication(peer, offer.label(), offer.texture(), content, false);
        send(peer, new UploadResult(peer.intent, true, "published"));
    }

    private void applyPublication(Peer peer, String model, String texture, ShowcaseTransfers.Content content, boolean resumeAction) {
        if (!resumeAction) motion.clearAction(peer.motionScope);
        retirePublication(peer);
        peer.kind = Kind.CUSTOM;
        peer.model = model;
        peer.texture = texture;
        peer.content = content;
        bindMotion(peer, resumeAction);
        broadcast(peer, appearance(peer));
    }

    private void clearPublication(Peer peer) {
        cancelSelection(peer);
        retirePublication(peer);
        peer.saved = null;
    }

    private void cancelSelection(Peer peer) {
        pendingSelects.remove(peer);
        peer.offerAllowed = false;
        peer.restoring = false;
        if (peer.upload != null && peer.upload.offer.intent() > 0) transfers.stopUpload(peer, null);
    }

    private void retirePublication(Peer peer) {
        peer.revision = files.saved.nextRevision();
        if (peer.content != null) {
            transfers.cancelTarget(peer.id, "stale");
            transfers.release(peer.content);
            peer.content = null;
        }
        peer.playback = Playback.EMPTY;
        peer.motionScope = null;
        peer.checkpointAction = false;
    }

    private void withdraw(Peer peer, String status) {
        motion.clearAction(peer.motionScope);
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
                && intent == peer.intent && revision == peer.revision && canChoose(peer) && peer.player().isAlive()
                && peer.saved != null && peer.saved == files.saved.snapshot(peer.id)
                && (peer.kind == Kind.CUSTOM ? peer.content != null : directoryUsable(peer.model, peer.texture)
                && Objects.equals(peer.motionScope, scope(peer, peer.saved.entry())));
    }

    private void endActionOnDeath(ServerPlayer player) {
        Peer peer = peers.get(player.getUUID());
        if (peer == null || peer.connection != player.connection || peer.player() != player) return;
        if (peer.kind != Kind.DIRECTORY && peer.kind != Kind.CUSTOM) return;
        motion.clearAction(peer.motionScope);
        peer.playback = peer.playback.withoutAction();
        peer.revision = files.saved.nextRevision();
        transfers.cancelTarget(peer.id, "stale");
        broadcast(peer, appearance(peer));
    }

    private void stopAction(Peer peer) {
        if (peer.playback.action().isEmpty()) return;
        peer.playback = peer.playback.withoutAction();
        motion.clearAction(peer.motionScope);
        broadcast(peer, appearanceState(peer, true));
    }

    private void cosmetics(Peer peer, Cosmetics cosmetics, long now) {
        if (!canRelayModelAction(peer, cosmetics.intent(), cosmetics.revision())) return;
        // A plain stop needs no rate token and only broadcasts for an accepted start.
        if (cosmetics.setAction() && cosmetics.action().isEmpty() && cosmetics.actionTicks() == 0 && cosmetics.values().isEmpty()) {
            stopAction(peer);
            return;
        }
        if (!peer.cosmeticsRate.take(now) || !safeText(cosmetics.texture(), peer.kind == Kind.CUSTOM)) return;
        if (peer.kind == Kind.DIRECTORY && !directoryUsable(peer.model, cosmetics.texture())) return;
        if (cosmetics.setAction() && (!safeText(cosmetics.action(), true)
                || cosmetics.actionTicks() < 0 || cosmetics.actionTicks() > MAX_ACTION_TICKS
                || cosmetics.action().isEmpty() && cosmetics.actionTicks() != 0
                || cosmetics.hold() && cosmetics.actionTicks() == 0)) return;
        Map<String, ?> values = ShowcaseMotionStore.merge(peer.playback.values(), cosmetics.values());
        if (values == null) return;
        if (!peer.texture.equals(cosmetics.texture())) {
            if (!files.saved.putPlayerTexture(peer.id, peer.saved, cosmetics.texture())) {
                send(peer, new UploadResult(peer.intent, false, "appearance_save_failed"));
                return;
            }
            peer.saved = files.saved.snapshot(peer.id);
            peer.texture = cosmetics.texture();
        }
        peer.playback = peer.playback.withValues(values);
        if (cosmetics.setAction()) {
            String action = cosmetics.action();
            long start = action.isEmpty() ? 0 : clock(peer.player());
            long end = action.isEmpty() ? 0 : cosmetics.actionTicks() == 0 ? -1 : start + cosmetics.actionTicks();
            peer.playback = new Playback(action, start, end, false, values, cosmetics.hold(), false);
            peer.checkpointAction = motion.enabled() && !action.isEmpty();
            motion.captureAction(peer.motionScope, peer.playback, clock(peer.player()));
        }
        motion.captureValues(peer.motionScope, cosmetics.values());
        broadcast(peer, appearanceState(peer, cosmetics.setAction()));
    }

    private static AppearanceState appearanceState(Peer peer, boolean setAction) {
        Playback state = peer.playback;
        return new AppearanceState(peer.id, peer.revision, peer.texture, setAction,
                state.action(), state.start(), state.end(), state.values(), state.hold(), state.resumed());
    }

    private static long clock(ServerPlayer player) { return player.level().getLevelData().getGameTime(); }

    private static @Nullable ShowcaseMotionStore.Scope scope(Peer peer, ShowcaseSavedLooks.Entry entry) {
        var body = ShowcaseMotionStore.body(entry);
        return body == null ? null : new ShowcaseMotionStore.Scope(peer.id, false, body);
    }

    private void bindMotion(Peer peer, boolean resumeAction) {
        peer.motionScope = peer.saved == null ? null : scope(peer, peer.saved.entry());
        peer.playback = motion.restore(peer.motionScope, clock(peer.player()), resumeAction);
        peer.checkpointAction = !peer.playback.action().isEmpty();
    }

    private void checkpointMotion() {
        if (motion.enabled()) {
            for (Peer peer : peers.values()) {
                if (peer.checkpointAction) motion.checkpoint(peer.motionScope, peer.playback, clock(peer.player()));
            }
            maids.checkpoint();
        }
        motion.flush();
    }

    /** Called only while vanilla builds the bundle for an actual entity tracking pair. */
    public static @Nullable Packet<? super ClientGamePacketListener> pairingAppearance(Entity entity, ServerPlayer viewer) {
        if (entity == viewer || entity.level() != viewer.level()) return null;
        ShowcaseServer state = SERVERS.get(viewer.level().getServer());
        if (state == null || !state.available()) return null;
        Peer watcher = state.pairingPeer(viewer);
        if (watcher == null || watcher.dialect == null || !canSend(viewer, watcher.dialect)) return null;
        Reply appearance;
        if (entity instanceof ServerPlayer target) {
            Peer owner = state.pairingPeer(target);
            appearance = owner == null ? null : visibleTo(watcher, owner, state.appearance(owner, owner.intent, target));
        } else if (watcher.maidModels && MaidIntegration.isMaid(entity)) {
            appearance = state.maids.pairing(entity, watcher);
        } else return null;
        if (appearance == null) return null;
        return switch (watcher.dialect) {
            case V17 -> ServerPlayNetworking.createClientboundPacket(new V17ToClient(appearance));
            case V19 -> ServerPlayNetworking.createClientboundPacket(new V19ToClient(appearance));
            case CURRENT -> ServerPlayNetworking.createClientboundPacket(new ToClient(appearance));
        };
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
        if (watcher == null || watcher.connection != viewer.connection) return;
        if (watcher.bots != null) watcher.bots.stop(target);
        if (owner == null || owner.connection != target.connection) return;
        send(watcher, new Gone(owner.id, owner.revision));
        transfers.cancelTrackingPair(watcher, owner.id);
    }

    private void disconnect(ServerGamePacketListenerImpl handler) {
        Peer peer = peers.get(handler.player.getUUID());
        if (peer != null && peer.connection == handler) {
            refreshSettings();
            if (peer.checkpointAction) motion.checkpoint(peer.motionScope, peer.playback, clock(handler.player));
            motion.flush();
            stopInspection(peer, null);
            peers.remove(peer.id);
            broadcastTracking(peer, new Gone(peer.id, peer.revision));
            clearPublication(peer);
            maids.disconnect(peer);
            transfers.stopUpload(peer, null);
            transfers.cancelViewer(peer, null);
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
                refreshSettings();
            }
            flushSelects();
            if (server.getTickCount() % 10 == 0) CarpetBots.reconcile(server, peers.values());
            for (Peer peer : peers.values()) {
                if (peer.bots != null && connected(peer)) peer.bots.checkInventory();
            }
        }
        sweepOfflineLooks();
        files.drainCompletions();
        refreshInspections();
        long now = System.nanoTime();
        // Destructive expiry uses the live setting, not the last management-page snapshot.
        int currentMaidExpiryDays = ServerConfig.getMaidDeathLookExpiryDays();
        maids.tick(server, now, currentMaidExpiryDays);
        maids.sweepDeaths(server, now, currentMaidExpiryDays);
        if (--untilMotionCheckpoint == 0) {
            untilMotionCheckpoint = MOTION_CHECKPOINT_TICKS;
            checkpointMotion();
        }
        transfers.tick(now);
    }

    private void recordJoin(UUID owner) {
        refreshSettings();
        long now = System.currentTimeMillis();
        var saved = files.saved.snapshot(owner);
        if (saved != null && saved.expired(now, publicLookExpiryDays)) {
            // Check before advancing activity, so reconnecting between sweeps cannot revive an expired look.
            if (!expireSavedPlayer(owner)) expiredRestoreBlocked.add(owner);
            return;
        }
        expiredRestoreBlocked.remove(owner);
        files.saved.touchPlayer(owner, now);
    }

    private void recordDeparture(ServerGamePacketListenerImpl handler) {
        if (CarpetBots.fake(handler.player)) return;
        UUID owner = handler.player.getUUID();
        // A replacement connection may already have recorded its own join and expiry state.
        ServerPlayer current = onlineOwner(owner);
        if (current != null && current.connection != handler) return;
        if (!expiredRestoreBlocked.remove(owner)) files.saved.touchPlayer(owner, System.currentTimeMillis());
    }

    private @Nullable ServerPlayer onlineOwner(UUID owner) {
        var player = server.getPlayerList().getPlayer(owner);
        return CarpetBots.fake(player) ? null : player;
    }

    private void checkpointOnlineLooks() {
        long now = System.currentTimeMillis();
        for (UUID owner : files.saved.playerIds()) {
            if (onlineOwner(owner) != null && !expiredRestoreBlocked.contains(owner)) {
                files.saved.touchPlayer(owner, now);
            } else {
                files.saved.flushPlayerActivity(owner);
            }
        }
    }

    private void sweepOfflineLooks() {
        if (offlineLookSweep.isEmpty()) {
            if (--untilOfflineLookSweep > 0) return;
            untilOfflineLookSweep = OFFLINE_LOOK_SWEEP_TICKS;
            offlineLookSweep.addAll(files.saved.playerIds());
        }
        long now = System.currentTimeMillis();
        for (int i = 0; i < OFFLINE_LOOKS_PER_TICK; i++) {
            UUID owner = offlineLookSweep.poll();
            if (owner == null) break;
            var saved = files.saved.snapshot(owner);
            if (saved == null) continue;
            if (onlineOwner(owner) != null) {
                if (expiredRestoreBlocked.contains(owner)) expireSavedPlayer(owner);
                else if (saved.lastOnlineMillis() <= now - ONLINE_LOOK_CHECKPOINT_MILLIS) files.saved.touchPlayer(owner, now);
                else files.saved.flushPlayerActivity(owner);
            } else if (!files.saved.flushPlayerActivity(owner)) {
                // The newer online activity is known in memory; never expire using stale durable metadata.
                continue;
            } else if (saved.lastOnlineMillis() == 0) {
                // Legacy records are given a fresh, persisted grace period on first observation.
                files.saved.touchPlayer(owner, now);
            } else if (saved.expired(now, publicLookExpiryDays)) {
                expireSavedPlayer(owner);
            }
        }
    }

    private boolean expireSavedPlayer(UUID owner) {
        if (!forgetSaved(owner)) return false;
        expiredRestoreBlocked.remove(owner);
        motion.clearSubject(owner, false);
        OpenYsmShowcase.LOGGER.info("[Showcase] Revoked public appearance for inactive player {}", owner);
        return true;
    }

    private void refreshPolicy() {
        refreshSettings();
        Defaults currentDefaults = currentDefaults();
        if (!defaults.equals(currentDefaults)) {
            defaults = currentDefaults;
            maids.defaultsChanged(server);
            for (Peer peer : peers.values()) {
                sendPolicy(peer);
                if (peer.kind == Kind.DEFAULT) {
                    peer.revision = files.saved.nextRevision();
                    broadcast(peer, appearance(peer));
                }
            }
        }
    }

    private void refreshSettings() {
        Limits current = ServerConfig.getShowcaseLimits();
        Mode initial = ServerConfig.getShowcaseDefaultMode();
        Mode initialMaid = ServerConfig.getShowcaseDefaultMaidMode();
        Mode initialBot = ServerConfig.getShowcaseDefaultBotMode();
        int expiry = ServerConfig.getPublicLookExpiryDays();
        int maidExpiry = ServerConfig.getMaidDeathLookExpiryDays();
        if (!limits.equals(current) || defaultMode != initial || defaultMaidMode != initialMaid || defaultBotMode != initialBot
                || publicLookExpiryDays != expiry || maidDeathLookExpiryDays != maidExpiry) {
            applySettings(current, initial, initialMaid, initialBot, expiry, maidExpiry);
        }
    }

    private void manage(Peer peer, int page, long requestId, Request request, long now, @Nullable BotSettings bots) {
        if (requestId <= 0 || !peer.managerRate.take(now)) return;
        if (!operator(peer)) {
            sendPolicy(peer);
            send(peer, new ManagerPage(requestId, 0, false, limits, defaultMode, defaultMaidMode,
                    publicLookExpiryDays, maidDeathLookExpiryDays, "denied", List.of()));
            return;
        }
        refreshSettings();
        String status = switch (request) {
            case ChangeLimits change -> changeSettings(peer, change, bots);
            case Revoke revoke -> revoke(peer, revoke);
            default -> "ok";
        };
        managerPage(peer, page, requestId, status);
    }

    private String changeSettings(Peer actor, ChangeLimits change, @Nullable BotSettings bots) {
        Limits requested = change.limits();
        int requestedExpiry = change.publicLookExpiryDays();
        int requestedMaidExpiry = change.maidDeathLookExpiryDays();
        if (!requested.valid() || !validPublicLookExpiry(requestedExpiry) || !validMaidDeathLookExpiry(requestedMaidExpiry)) {
            OpenYsmShowcase.LOGGER.info("[Showcase] Operator {} requested invalid settings (player expiry {}, maid death expiry {})",
                    actor.id, requestedExpiry, requestedMaidExpiry);
            return "invalid_limits";
        }
        if (!limits.equals(change.expected()) || defaultMode != change.expectedMode()
                || bots != null && defaultBotMode != bots.expected()
                || defaultMaidMode != change.expectedMaidMode() || publicLookExpiryDays != change.expectedPublicLookExpiryDays()
                || maidDeathLookExpiryDays != change.expectedMaidDeathLookExpiryDays()) return "limits_changed";
        // Clients using the original settings frame cannot edit or reset the bot policy.
        Mode requestedBot = bots == null ? defaultBotMode : bots.mode();
        try {
            ServerConfig.saveShowcaseSettings(requested, change.defaultMode(), change.defaultMaidMode(), requestedBot,
                    requestedExpiry, requestedMaidExpiry);
        } catch (RuntimeException e) {
            OpenYsmShowcase.LOGGER.warn("[Showcase] Operator {} could not save Showcase settings", actor.id, e);
            return "save_failed";
        }
        OpenYsmShowcase.LOGGER.info("[Showcase] Operator {} changed player default to {}, maid default to {}, bot default to {}, player expiry to {} days, maid death expiry to {} days, and limits to {}",
                actor.id, change.defaultMode(), change.defaultMaidMode(), requestedBot, requestedExpiry, requestedMaidExpiry, requested);
        applySettings(requested, change.defaultMode(), change.defaultMaidMode(), requestedBot, requestedExpiry, requestedMaidExpiry);
        return "updated";
    }

    private void applySettings(Limits next, Mode initial, Mode initialMaid, Mode initialBot, int expiryDays, int maidExpiryDays) {
        boolean limitsChanged = !limits.equals(next);
        limits = next;
        if (!next.persistActions() && motion.enabled()) {
            checkpointMotion();
            peers.values().forEach(peer -> peer.checkpointAction = false);
            maids.stopCheckpointingActions();
        }
        motion.setEnabled(next.persistActions());
        defaultMode = initial;
        defaultMaidMode = initialMaid;
        defaultBotMode = initialBot;
        maidDeathLookExpiryDays = maidExpiryDays;
        if (publicLookExpiryDays != expiryDays) {
            publicLookExpiryDays = expiryDays;
            expiredRestoreBlocked.removeIf(owner -> {
                var saved = files.saved.snapshot(owner);
                return saved == null || !saved.expired(System.currentTimeMillis(), expiryDays);
            });
            untilOfflineLookSweep = 1;
        }
        for (Peer peer : peers.values()) {
            if (limitsChanged) transfers.enforceUploadPolicy(peer);
            sendPolicy(peer);
        }
    }

    private String revoke(Peer actor, Revoke request) {
        UUID owner = request.owner();
        var saved = files.saved.snapshot(owner);
        if (saved == null || saved.revision() != request.revision()) {
            OpenYsmShowcase.LOGGER.info("[Showcase] Operator {} received stale revocation for owner {} revision {}",
                    actor.id, owner, request.revision());
            return "stale";
        }
        if (!forgetSaved(owner)) return "appearance_save_failed";
        motion.clearSubject(owner, false);
        Peer target = peers.get(owner);
        if (target != null && connected(target) && target.saved == saved) withdraw(target, "revoked");
        OpenYsmShowcase.LOGGER.info("[Showcase] Operator {} revoked owner {} revision {}",
                actor.id, owner, request.revision());
        return "revoked";
    }

    private void managerPage(Peer actor, int requestedPage, long requestId, String status) {
        var rows = files.saved.snapshots().entrySet().stream()
                .map(entry -> savedRow(entry.getKey(), entry.getValue()))
                .sorted(Comparator.comparing(Row::name).thenComparing(Row::player))
                .toList();
        int page = Math.clamp(requestedPage, 0, Math.max(0, (rows.size() - 1) / PAGE_ROWS));
        int from = page * PAGE_ROWS;
        int to = Math.min(rows.size(), from + PAGE_ROWS);
        send(actor, new ManagerPage(requestId, page, to < rows.size(), limits, defaultMode, defaultMaidMode,
                publicLookExpiryDays, maidDeathLookExpiryDays, status, rows.subList(from, to)));
    }

    private Row savedRow(UUID owner, ShowcaseSavedLooks.Snapshot snapshot) {
        var entry = snapshot.entry();
        ServerPlayer player = onlineOwner(owner);
        boolean online = accepting(player);
        String name = online ? player.getScoreboardName() : entry.name();
        if (name == null || !safeText(name, false)) {
            name = server.services().nameToIdCache().get(owner).map(NameAndId::name)
                    .filter(cached -> safeText(cached, false)).orElseGet(owner::toString);
        }
        var body = entry.body();
        return new Row(owner, name, snapshot.revision(), body == null ? Kind.DIRECTORY : Kind.CUSTOM,
                entry.model(), body == null ? 0 : body.packedBytes(), online);
    }

    private void inspect(Peer actor, Inspect request, long now) {
        ActiveInspection active = inspections.get(actor);
        long requestId = request.requestId();
        UUID owner = request.target();
        if (owner == null) {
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
        if (!operator(actor)) {
            sendPolicy(actor);
            send(actor, new Inspection(requestId, null, "denied"));
            return;
        }
        var snapshot = files.saved.snapshot(owner);
        if (snapshot == null || snapshot.revision() != request.revision()) {
            send(actor, new Inspection(requestId, null, "stale"));
            return;
        }
        var saved = snapshot.entry();
        var body = saved.body();
        Appearance look = new Appearance(owner, snapshot.revision(), 0, Mode.PUBLIC,
                body == null ? Kind.DIRECTORY : Kind.CUSTOM,
                body == null ? ServerModelManager.resolveLegacyDirectoryId(saved.model()) : saved.model(), saved.texture(),
                body == null ? "" : body.sha256(), body == null ? 0 : body.packedBytes(),
                body == null ? 0 : body.unpackedBytes(), "", 0, 0, Map.of());
        var pending = new ActiveInspection(requestId, owner, snapshot);
        inspections.put(actor, pending);
        if (body != null && actor.dialect != Dialect.CURRENT) {
            transfers.restoreSaved(saved, restored -> {
                if (inspections.get(actor) != pending || !connected(actor)) return;
                String reason = inspectionBlockReason(actor, pending);
                if (reason != null) stopInspection(actor, reason);
                else if (restored.content() == null) stopInspection(actor, restored.failureStatus("unavailable"));
                else if (!restored.content().supports(actor)) stopInspection(actor, "incompatible");
                else if (!send(actor, new Inspection(requestId, look, "ok"))) stopInspection(actor, null);
            });
        } else if (!send(actor, new Inspection(requestId, look, "ok"))) {
            stopInspection(actor, null);
        }
    }

    private void refreshInspections() {
        for (var entry : List.copyOf(inspections.entrySet())) {
            Peer actor = entry.getKey();
            if (!connected(actor)) stopInspection(actor, null);
            else {
                String reason = inspectionBlockReason(actor, entry.getValue());
                if (reason != null) stopInspection(actor, reason);
            }
        }
    }

    private void stopInspection(Peer actor, String reason) {
        ActiveInspection inspection = inspections.remove(actor);
        if (inspection == null) return;
        transfers.cancelInspection(actor, inspection.id);
        if (reason != null) send(actor, new Inspection(inspection.id, null, reason));
    }

    private String inspectionBlockReason(Peer actor, ActiveInspection inspection) {
        if (!operator(actor)) return "denied";
        var current = inspection == null ? null : files.saved.snapshot(inspection.owner);
        return current == null || current.revision() != inspection.saved.revision() ? "stale" : null;
    }

    private String inspectionPullBlockReason(Peer actor, Pull pull) {
        if (!connected(actor)) return "denied";
        ActiveInspection inspection = inspections.get(actor);
        String reason = inspectionBlockReason(actor, inspection);
        if (reason != null) return reason;
        if (inspection.id != pull.inspectionId() || !inspection.owner.equals(pull.target())
                || inspection.saved.revision() != pull.revision() || inspection.saved.entry().body() == null) return "stale";
        return null;
    }

    static boolean operator(Peer peer) {
        ServerPlayer player = peer.player();
        return player.permissions().hasPermission(Permissions.COMMANDS_ADMIN)
                || player.level().getServer().getPlayerList().getOps().get(player.nameAndId()) != null;
    }

    private void sendPolicy(Peer peer) {
        if (send(peer, new Policy(files.scope, limits, defaults.model, defaults.texture, operator(peer), defaultMode,
                peer.maidModels, defaultMaidMode)) && peer.dialect == Dialect.CURRENT
                && ServerPlayNetworking.canSend(peer.player(), BotPolicy.TYPE)) {
            ServerPlayNetworking.send(peer.player(), new BotPolicy(defaultBotMode));
        }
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
        Playback state = peer.playback;
        long clock = clock(player);
        if (!state.playing(clock) && !state.held(clock)) state = state.withoutAction();
        return new Appearance(peer.id, peer.revision, intent, peer.mode, peer.kind, model, texture,
                descriptor == null ? "" : descriptor.sha256(), descriptor == null ? 0 : descriptor.packedBytes(),
                descriptor == null ? 0 : descriptor.unpackedBytes(), state.action(), state.start(), state.end(), state.values(),
                state.hold(), !state.action().isEmpty());
    }

    private void broadcast(Peer peer, Reply message) {
        send(peer, message);
        broadcastTracking(peer, message);
    }

    private void broadcastTracking(Peer peer, Reply message) {
        for (ServerPlayer player : PlayerLookup.tracking(peer.player())) {
            Peer viewer = peers.get(player.getUUID());
            if (viewer != null && viewer != peer && viewer.player() == player && player.level() == peer.player().level()) {
                Reply visible = visibleTo(viewer, peer, message);
                if (visible != null) send(viewer, visible);
            }
        }
    }

    static @Nullable Reply visibleTo(Peer viewer, Peer owner, Reply message) {
        if (viewer.dialect == Dialect.CURRENT || message instanceof Gone) return message;
        if (owner.kind != Kind.CUSTOM || owner.content != null && owner.content.supports(viewer)) return message;
        // Clear an earlier compatible reference and suppress its replacement's incremental events.
        return message instanceof Appearance look ? new Gone(look.player(), look.revision()) : null;
    }

    Peer peer(UUID uuid) {
        return peers.get(uuid);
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
        @Override public boolean currentUpload(Peer peer, long intent) {
            return intent < 0 ? maids.currentUpload(peer, intent) : ShowcaseTransfers.Host.super.currentUpload(peer, intent);
        }
        @Override public boolean canUpload(Peer peer, long intent) {
            return intent < 0 ? maids.validUpload(peer, intent) : canChoose(peer);
        }
        @Override public boolean offerAllowed(Peer peer, long intent) {
            return intent < 0 ? maids.offerAllowed(peer, intent) : peer.offerAllowed;
        }
        @Override public void offerAllowed(Peer peer, long intent, boolean allowed) {
            if (intent < 0) maids.setOfferAllowed(peer, intent, allowed);
            else peer.offerAllowed = allowed;
        }
        @Override public String maidPullBlockReason(Peer actor, Pull pull) { return maids.pullBlockReason(actor, pull); }
        @Override public ShowcaseSavedLooks.Entry maidEntry(Peer actor, Pull pull) { return maids.entry(actor, pull); }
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

        @Override public String inspectionPullBlockReason(Peer actor, Pull pull) {
            return ShowcaseServer.this.inspectionPullBlockReason(actor, pull);
        }

        @Override public ShowcaseSavedLooks.Entry inspectionEntry(Peer actor, Pull pull) {
            ActiveInspection inspection = inspections.get(actor);
            return inspection == null ? null : inspection.saved.entry();
        }

        @Override public void publish(Peer peer, Offer offer, ShowcaseTransfers.Content content) {
            if (offer.intent() < 0) maids.publish(peer, offer, content);
            else ShowcaseServer.this.publish(peer, offer, content);
        }
    }

    private static boolean canSend(ServerPlayer player, Dialect dialect) {
        if (player.connection == null || !player.connection.isAcceptingMessages()) return false;
        return switch (dialect) {
            case V17 -> ServerPlayNetworking.canSend(player, V17ToClient.TYPE);
            case V19 -> ServerPlayNetworking.canSend(player, V19ToClient.TYPE);
            case CURRENT -> ServerPlayNetworking.canSend(player, ToClient.TYPE);
        };
    }

    static boolean send(Peer peer, Reply message) {
        if (peer == null || peer.dialect == null || !canSend(peer.player(), peer.dialect)) return false;
        switch (peer.dialect) {
            case V17 -> ServerPlayNetworking.send(peer.player(), new V17ToClient(message));
            case V19 -> ServerPlayNetworking.send(peer.player(), new V19ToClient(message));
            case CURRENT -> ServerPlayNetworking.send(peer.player(), new ToClient(message));
        }
        return true;
    }

    private static Defaults currentDefaults() {
        var config = ServerModelManager.getDefaultModelConfig();
        return safeText(config.getLeft(), false) && safeText(config.getRight(), false)
                ? new Defaults(config.getLeft(), config.getRight()) : new Defaults("default", "default");
    }

    record Defaults(String model, String texture) {}

    private record ActiveInspection(long id, UUID owner, ShowcaseSavedLooks.Snapshot saved) {}

    /** Appearance keys retain their authored text, including Minecraft formatting markers. */
    static boolean safeText(String value, boolean allowEmpty) {
        return value.length() <= 128 && (allowEmpty || !value.isBlank()) && value.codePoints().allMatch(codePoint -> {
            int type = Character.getType(codePoint);
            return type != Character.CONTROL && type != Character.FORMAT && type != Character.SURROGATE
                    && type != Character.LINE_SEPARATOR && type != Character.PARAGRAPH_SEPARATOR;
        });
    }

    static final class Peer {
        final UUID id;
        final ServerGamePacketListenerImpl connection;
        final Map<Long, ShowcaseTransfers.Download> downloads = new HashMap<>();
        final Rate helloRate = new Rate(1, 1);
        final Rate selectReplayRate = new Rate(1, 2);
        final Rate directoryRate = new Rate(6, 4);
        final Rate maidQueryRate = new Rate(4, 2);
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
        @Nullable Dialect dialect;
        long lastPull;
        int activeDownloads;
        Mode mode = Mode.LOCAL;
        Kind kind = Kind.VANILLA;
        String model = "";
        String texture = "";
        Playback playback = Playback.EMPTY;
        ShowcaseMotionStore.Scope motionScope;
        boolean checkpointAction;
        boolean offerAllowed;
        boolean maidModels;
        @Nullable CarpetBots bots;
        boolean restoring;
        String selectFailure;
        ShowcaseSavedLooks.Snapshot saved;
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
