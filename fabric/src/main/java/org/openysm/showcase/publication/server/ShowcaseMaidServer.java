package org.openysm.showcase.publication.server;

import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.TamableAnimal;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.MaidIntegration;
import org.openysm.showcase.model.ServerModelManager;
import org.openysm.showcase.publication.LookProtocol.MaidAction;
import org.openysm.showcase.publication.LookProtocol.MaidAppearance;
import org.openysm.showcase.publication.LookProtocol.MaidGone;
import org.openysm.showcase.publication.LookProtocol.MaidSelect;
import org.openysm.showcase.publication.LookProtocol.MaidUploadReady;
import org.openysm.showcase.publication.LookProtocol.Offer;
import org.openysm.showcase.publication.LookProtocol.Pull;
import org.openysm.showcase.publication.LookProtocol.Reply;
import org.openysm.showcase.publication.LookProtocol.UploadResult;
import org.openysm.showcase.publication.server.ShowcaseSavedLooks.Entry;
import org.openysm.showcase.publication.server.ShowcaseSavedLooks.Snapshot;
import org.openysm.showcase.publication.server.ShowcaseServer.Peer;
import org.openysm.showcase.publication.server.ShowcaseTransfers.Content;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import static org.openysm.showcase.publication.server.ShowcaseServer.send;

/** Owns maid edit authorization on the server thread. Confirmed looks belong to the world's saved index. */
final class ShowcaseMaidServer {
    private static final double MAX_EDIT_DISTANCE_SQUARED = 25;
    private static final long APPROVAL_TIMEOUT = TimeUnit.SECONDS.toNanos(60);

    private final ShowcaseFiles files;
    private final ShowcaseTransfers transfers;
    private final Function<UUID, Peer> peers;
    private final Map<Peer, Editor> editors = new HashMap<>();

    ShowcaseMaidServer(ShowcaseFiles files, ShowcaseTransfers transfers, Function<UUID, Peer> peers) {
        this.files = files;
        this.transfers = transfers;
        this.peers = peers;
    }

    void select(Peer peer, MaidSelect request) {
        long requestId = request.requestId();
        if (requestId <= 0 || !peer.maidModels || !connected(peer)) return;
        long intent = -requestId;
        if (request.action() == MaidAction.CANCEL) {
            PendingUpload pending = pending(peer, intent);
            if (pending != null && pending.maid.getId() == request.entityId()
                    && pending.maid.getUUID().equals(request.maid())) clearPending(peer, editors.get(peer), null);
            return;
        }

        Editor editor = editors.computeIfAbsent(peer, ignored -> new Editor());
        if (requestId <= editor.lastRequestId) {
            if (pending(peer, intent) == null) result(peer, intent, false, "stale");
            return;
        }
        editor.lastRequestId = requestId;
        clearPending(peer, editor, "stale");

        Entity entity = peer.player().level().getEntity(request.entityId());
        if (!liveMaid(entity) || !entity.getUUID().equals(request.maid())) {
            result(peer, intent, false, "unavailable");
            return;
        }
        TamableAnimal maid = (TamableAnimal) entity;
        if (!mayEdit(peer, maid)) {
            result(peer, intent, false, "denied");
            return;
        }
        Snapshot previous = files.saved.maidSnapshot(maid.getUUID());
        switch (request.action()) {
            case DIRECTORY -> directory(peer, maid, request, previous);
            case RESET -> {
                if (!files.saved.removeMaid(maid.getUUID())) {
                    result(peer, intent, false, "appearance_save_failed");
                    return;
                }
                committed(maid, previous, null, new MaidGone(maid.getUUID(), files.saved.nextRevision()));
                result(peer, intent, true, "maid_restored");
            }
            case UPLOAD -> {
                if (peer.upload != null) {
                    result(peer, intent, false, "busy");
                    return;
                }
                editor.pending = new PendingUpload(intent, maid, previous);
                if (!send(peer, new MaidUploadReady(requestId))) editor.pending = null;
            }
            case CANCEL -> { }
        }
    }

    private void directory(Peer peer, TamableAnimal maid, MaidSelect request, @Nullable Snapshot previous) {
        long intent = -request.requestId();
        String model = ServerModelManager.resolveLegacyDirectoryId(request.model());
        String texture = directoryTexture(model, request.texture(), true);
        if (texture == null) {
            result(peer, intent, false, "directory_denied");
            return;
        }
        UUID id = maid.getUUID();
        if (!files.saved.putMaid(id, new Entry(model, texture, null, null))) {
            result(peer, intent, false, "appearance_save_failed");
            return;
        }
        Snapshot current = files.saved.maidSnapshot(id);
        committed(maid, previous, current, appearance(maid, current));
        result(peer, intent, true, "published");
    }

    boolean validUpload(Peer peer, long intent) {
        PendingUpload pending = pending(peer, intent);
        return pending != null && validUpload(peer, pending);
    }

    private boolean validUpload(Peer peer, PendingUpload pending) {
        return peer.maidModels && connected(peer) && liveMaid(pending.maid)
                && peer.player().level().getEntity(pending.maid.getId()) == pending.maid
                && mayEdit(peer, pending.maid)
                && files.saved.maidSnapshot(pending.maid.getUUID()) == pending.previous;
    }

    boolean offerAllowed(Peer peer, long intent) {
        PendingUpload pending = pending(peer, intent);
        return pending != null && pending.offerAllowed;
    }

    void setOfferAllowed(Peer peer, long intent, boolean allowed) {
        PendingUpload pending = pending(peer, intent);
        if (pending != null) pending.offerAllowed = allowed;
    }

    void publish(Peer peer, Offer offer, Content content) {
        long intent = offer.intent();
        try {
            PendingUpload pending = pending(peer, intent);
            if (pending == null) {
                result(peer, intent, false, "stale");
                return;
            }
            editors.get(peer).pending = null;
            if (!validUpload(peer, pending)) {
                result(peer, intent, false, "stale");
                return;
            }
            content.path = files.preservePackage(content.path);
            Entry entry = new Entry(offer.label(), offer.texture(), files.preservedId(content.path), content.descriptor);
            UUID id = pending.maid.getUUID();
            if (entry.blob() == null || !files.saved.putMaid(id, entry)) {
                result(peer, intent, false, "appearance_save_failed");
                return;
            }
            Snapshot current = files.saved.maidSnapshot(id);
            committed(pending.maid, pending.previous, current, appearance(pending.maid, current));
            result(peer, intent, true, "published");
        } catch (IOException failure) {
            OpenYsmShowcase.LOGGER.warn("[Showcase] Could not keep a confirmed maid appearance", failure);
            result(peer, intent, false, "appearance_save_failed");
        } finally {
            // The saved entry retains the body. Transfers hold live content references.
            transfers.release(content);
        }
    }

    String restore(MinecraftServer server, UUID id) {
        Snapshot previous = files.saved.maidSnapshot(id);
        if (previous == null) return "unavailable";
        if (!files.saved.removeMaid(id)) return "appearance_save_failed";
        Entity maid = null;
        for (var level : server.getAllLevels()) {
            Entity entity = level.getEntity(id);
            if (liveMaid(entity)) {
                maid = entity;
                break;
            }
        }
        committed(id, maid, previous, null, new MaidGone(id, files.saved.nextRevision()));
        return "maid_restored";
    }

    private void committed(Entity maid, @Nullable Snapshot previous, @Nullable Snapshot current, Reply reply) {
        committed(maid.getUUID(), maid, previous, current, reply);
    }

    private void committed(UUID id, @Nullable Entity maid, @Nullable Snapshot previous, @Nullable Snapshot current, Reply reply) {
        for (var editor : editors.entrySet()) {
            PendingUpload pending = editor.getValue().pending;
            if (pending != null && id.equals(pending.maid.getUUID())) {
                // Invalidate pending edits even when a reset leaves an already-empty slot unchanged.
                clearPending(editor.getKey(), editor.getValue(), "stale");
            }
        }
        if (previous != current) {
            transfers.cancelMaid(id, "stale");
            if (previous != null) transfers.retireSaved(previous.entry());
        }
        if (maid != null) broadcast(maid, reply);
    }

    @Nullable String pullBlockReason(Peer viewer, Pull request) {
        if (!request.maid() || request.inspectionId() != 0 || !viewer.maidModels || !connected(viewer)) return "denied";
        ServerPlayer player = viewer.player();
        Entity maid = player.level().getEntity(request.target());
        if (!liveMaid(maid) || maid.level() != player.level() || !PlayerLookup.tracking(maid).contains(player)) {
            return "not_tracking";
        }
        if (!visibleTo(maid, player)) return "not_visible";
        Snapshot snapshot = files.saved.maidSnapshot(request.target());
        if (snapshot == null || snapshot.revision() != request.revision()) return "stale";
        return snapshot.entry().body() == null ? "unavailable" : null;
    }

    @Nullable Entry entry(Peer viewer, Pull request) {
        return pullBlockReason(viewer, request) == null ? files.saved.maidSnapshot(request.target()).entry() : null;
    }

    /** Vanilla pairing supplies tracking authorization and sends this after the entity spawn packet. */
    @Nullable Reply pairing(Entity entity, Peer viewer) {
        if (!viewer.maidModels || !connected(viewer) || !liveMaid(entity)
                || entity.level() != viewer.player().level()) return null;
        Snapshot snapshot = files.saved.maidSnapshot(entity.getUUID());
        return snapshot != null && available(snapshot.entry()) ? appearance(entity, snapshot) : null;
    }

    void initial(Peer viewer) {
        if (!MaidIntegration.supported() || !viewer.maidModels || !connected(viewer)) return;
        ServerPlayer player = viewer.player();
        for (UUID id : files.saved.maidSnapshots().keySet()) {
            Entity maid = player.level().getEntity(id);
            if (liveMaid(maid) && PlayerLookup.tracking(maid).contains(player)) {
                Reply reply = pairing(maid, viewer);
                if (reply != null) send(viewer, reply);
            }
        }
    }

    void stopTracking(Entity entity, Peer viewer) {
        if (!viewer.maidModels || !MaidIntegration.isMaid(entity)) return;
        UUID id = entity.getUUID();
        transfers.cancelMaidTrackingPair(viewer, id);
        Snapshot snapshot = files.saved.maidSnapshot(id);
        if (snapshot != null) send(viewer, new MaidGone(id, snapshot.revision()));
    }

    void catalogChanged(MinecraftServer server) {
        if (!MaidIntegration.supported()) return;
        for (var saved : files.saved.maidSnapshots().entrySet()) {
            if (saved.getValue().entry().body() != null) continue;
            for (var level : server.getAllLevels()) {
                Entity maid = level.getEntity(saved.getKey());
                if (!liveMaid(maid)) continue;
                Snapshot snapshot = saved.getValue();
                Reply reply = available(snapshot.entry()) ? appearance(maid, snapshot)
                        : new MaidGone(saved.getKey(), snapshot.revision());
                broadcast(maid, reply);
                break;
            }
        }
    }

    void tick(long now) {
        for (var editor : editors.entrySet()) {
            Peer peer = editor.getKey();
            PendingUpload pending = editor.getValue().pending;
            if (pending == null) continue;
            if (!pending.offerAllowed && !uploadActive(peer, pending)) editor.getValue().pending = null;
            else if (!validUpload(peer, pending)) clearPending(peer, editor.getValue(), "stale");
            else if (pending.offerAllowed && now - pending.approvedAt >= APPROVAL_TIMEOUT) {
                clearPending(peer, editor.getValue(), "timeout");
            }
        }
    }

    void disconnect(Peer peer) {
        Editor editor = editors.remove(peer);
        if (editor != null) clearPending(peer, editor, null);
    }

    private void clearPending(Peer peer, Editor editor, @Nullable String reason) {
        PendingUpload pending = editor.pending;
        if (pending == null) return;
        editor.pending = null;
        if (uploadActive(peer, pending)) transfers.stopUpload(peer, reason);
        else if (reason != null && pending.offerAllowed) result(peer, pending.intent, false, reason);
    }

    private static boolean uploadActive(Peer peer, PendingUpload pending) {
        return peer.upload != null && peer.upload.offer.intent() == pending.intent;
    }

    private @Nullable PendingUpload pending(Peer peer, long intent) {
        Editor editor = editors.get(peer);
        PendingUpload pending = editor == null ? null : editor.pending;
        return pending != null && pending.intent == intent ? pending : null;
    }

    private boolean connected(Peer peer) {
        ServerPlayer player = peer.player();
        return player != null && peers.apply(peer.id) == peer && player.connection == peer.connection
                && peer.connection.isAcceptingMessages()
                && player.level().getServer().getPlayerList().getPlayer(peer.id) == player;
    }

    private static boolean liveMaid(@Nullable Entity entity) {
        return MaidIntegration.isMaid(entity) && entity.isAlive() && !entity.isRemoved();
    }

    private static boolean mayEdit(Peer peer, TamableAnimal maid) {
        ServerPlayer player = peer.player();
        if (!player.isAlive() || player.level() != maid.level()
                || !(player.distanceToSqr(maid) < MAX_EDIT_DISTANCE_SQUARED)) {
            return false;
        }
        var owner = maid.getOwnerReference();
        return (owner != null && owner.matches(player)) || ShowcaseServer.operator(peer);
    }

    private static boolean visibleTo(Entity maid, ServerPlayer player) {
        return maid.broadcastToPlayer(player) && (!maid.isInvisibleTo(player) || maid.isCurrentlyGlowing());
    }

    private static @Nullable String directoryTexture(String model, String texture, boolean allowDefault) {
        return ServerModelManager.getAuthModels().contains(model) ? null : ShowcaseServer.directoryTexture(model, texture, allowDefault);
    }

    private boolean available(Entry entry) {
        return entry.body() == null ? directoryTexture(entry.model(), entry.texture(), false) != null
                : files.usableSavedPath(files.saved.packagePath(entry.blob()));
    }

    private static MaidAppearance appearance(Entity maid, Snapshot snapshot) {
        Entry entry = snapshot.entry();
        var body = entry.body();
        return new MaidAppearance(maid.getUUID(), maid.getId(), snapshot.revision(), entry.model(), entry.texture(),
                body == null ? "" : body.sha256(), body == null ? 0 : body.packedBytes(), body == null ? 0 : body.unpackedBytes());
    }

    private void broadcast(Entity maid, Reply reply) {
        for (ServerPlayer player : PlayerLookup.tracking(maid)) {
            Peer viewer = peers.apply(player.getUUID());
            if (viewer != null && viewer.maidModels && viewer.player() == player && connected(viewer)
                    && player.level() == maid.level()) send(viewer, reply);
        }
    }

    private static void result(Peer peer, long intent, boolean success, String reason) {
        send(peer, new UploadResult(intent, success, reason));
    }

    private static final class Editor {
        long lastRequestId;
        PendingUpload pending;
    }

    private static final class PendingUpload {
        final long intent;
        final TamableAnimal maid;
        final Snapshot previous;
        final long approvedAt = System.nanoTime();
        boolean offerAllowed = true;

        PendingUpload(long intent, TamableAnimal maid, @Nullable Snapshot previous) {
            this.intent = intent;
            this.maid = maid;
            this.previous = previous;
        }
    }
}
