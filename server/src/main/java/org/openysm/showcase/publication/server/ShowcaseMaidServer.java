package org.openysm.showcase.publication.server;

import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentTarget;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.networking.v1.PlayerLookup;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.OpenYsmShowcase;
import org.openysm.showcase.config.ServerConfig;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.MaidIntegration;
import org.openysm.showcase.model.ServerModelManager;
import org.openysm.showcase.publication.LookProtocol;
import org.openysm.showcase.publication.LookProtocol.Kind;
import org.openysm.showcase.publication.LookProtocol.MaidAct;
import org.openysm.showcase.publication.LookProtocol.MaidAction;
import org.openysm.showcase.publication.LookProtocol.MaidAppearance;
import org.openysm.showcase.publication.LookProtocol.MaidEvent;
import org.openysm.showcase.publication.LookProtocol.MaidEventApplied;
import org.openysm.showcase.publication.LookProtocol.MaidForm;
import org.openysm.showcase.publication.LookProtocol.MaidFormApplied;
import org.openysm.showcase.publication.LookProtocol.MaidGone;
import org.openysm.showcase.publication.LookProtocol.MaidSelect;
import org.openysm.showcase.publication.LookProtocol.MaidState;
import org.openysm.showcase.publication.LookProtocol.MaidTexture;
import org.openysm.showcase.publication.LookProtocol.MaidQuery;
import org.openysm.showcase.publication.LookProtocol.UploadReady;
import org.openysm.showcase.publication.LookProtocol.MaidValues;
import org.openysm.showcase.publication.LookProtocol.Mode;
import org.openysm.showcase.publication.LookProtocol.Offer;
import org.openysm.showcase.publication.LookProtocol.Playback;
import org.openysm.showcase.publication.LookProtocol.Pull;
import org.openysm.showcase.publication.LookProtocol.Reply;
import org.openysm.showcase.publication.LookProtocol.UploadResult;
import org.openysm.showcase.publication.server.ShowcaseSavedLooks.Entry;
import org.openysm.showcase.publication.server.ShowcaseSavedLooks.MaidDeath;
import org.openysm.showcase.publication.server.ShowcaseSavedLooks.Snapshot;
import org.openysm.showcase.publication.server.ShowcaseServer.Peer;
import org.openysm.showcase.publication.server.ShowcaseTransfers.Content;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.openysm.showcase.publication.server.ShowcaseServer.send;

/** Server-thread authorization and playback for controlled entities (TLM maids and ordinary Carpet bots). */
final class ShowcaseMaidServer {
    private static final long APPROVAL_TIMEOUT = TimeUnit.SECONDS.toNanos(60);
    private static final long REVIVAL_RETRY_DELAY = TimeUnit.SECONDS.toNanos(1);
    private static final int MAX_PENDING_REVIVALS = 32;
    private static final int MAX_REVIVAL_RETRIES_PER_TICK = 4;
    private static final int REVIVAL_RETRIES = 3;
    // Runtime-only: Fabric carries this across dimensions, but Liequan item storage does not serialize it.
    private static final AttachmentType<MaidDeath> REVIVAL_RETRY = AttachmentRegistry.create(
            Identifier.fromNamespaceAndPath("openysm_showcase_server", "maid_revival_retry"));

    private final ShowcaseFiles files;
    private final ShowcaseTransfers transfers;
    private final ShowcaseMotionStore motion;
    private final Function<UUID, Peer> peers;
    private final Supplier<ShowcaseServer.Defaults> playerDefaults;
    private final Map<Peer, Editor> editors = new HashMap<>();
    // Only public saved looks can acquire playback. One binding per saved maid, including across reloads.
    private final Map<UUID, MaidPlayback> playback = new HashMap<>();
    private final Map<UUID, PendingRevival> pendingRevivals = new java.util.LinkedHashMap<>();
    private final MaidDeathSweep deathSweep = new MaidDeathSweep();

    private record PendingRevival(UUID target, MaidDeath death, long retryAt, int attemptsLeft) {}

    ShowcaseMaidServer(ShowcaseFiles files, ShowcaseTransfers transfers, ShowcaseMotionStore motion,
                       Function<UUID, Peer> peers, Supplier<ShowcaseServer.Defaults> playerDefaults) {
        this.files = files;
        this.transfers = transfers;
        this.motion = motion;
        this.peers = peers;
        this.playerDefaults = playerDefaults;
    }

    void select(Peer peer, MaidSelect request) {
        long requestId = request.requestId();
        if (requestId <= 0 || !connected(peer) || !peer.maidModels && peer.bots == null) return;
        long intent = -requestId;
        if (request.action() == MaidAction.CANCEL) {
            PendingUpload pending = pending(peer, intent);
            if (pending != null && pending.maid.getUUID().equals(request.maid())) clearPending(peer, editors.get(peer), null);
            return;
        }

        Editor editor = beginEdit(peer, requestId);
        if (editor == null) return;

        LivingEntity maid = loadedSubject(peer, request.maid());
        if (maid == null || maid instanceof ServerPlayer && request.entityId() != maid.getId()) {
            result(peer, intent, false, "unavailable");
            return;
        }
        if (!mayEdit(peer, maid)) {
            result(peer, intent, false, "denied");
            return;
        }
        Snapshot previous = files.saved.maidSnapshot(maid.getUUID());
        if (previous != null && previous.awaitingMaidRevival()) {
            result(peer, intent, false, "unavailable");
            return;
        }
        switch (request.action()) {
            case DIRECTORY -> directory(peer, maid, request, previous);
            case PLAYER_LOOK -> usePlayerLook(peer, editor, maid, request, previous);
            case RESET -> result(peer, intent, false, "denied"); // Reserved legacy ordinal; never erase a publication.
            case VANILLA, LOCAL, PUBLIC -> {
                Mode mode = switch (request.action()) {
                    case VANILLA -> Mode.VANILLA;
                    case LOCAL -> Mode.LOCAL;
                    default -> Mode.PUBLIC;
                };
                Entry entry = previous == null ? blank(mode) : previous.entry().withMaidMode(mode);
                save(peer, intent, maid, previous, entry, "maid_mode_changed");
            }
            case UPLOAD -> {
                if (peer.upload != null) {
                    result(peer, intent, false, "busy");
                    return;
                }
                editor.pending = new PendingUpload(intent, maid, previous);
                if (!send(peer, new UploadReady(intent))) editor.pending = null;
            }
            case CANCEL -> { }
        }
    }

    void query(Peer peer, MaidQuery request) {
        if (!connected(peer)) return;
        var maid = loadedSubject(peer, request.maid());
        if (maid == null || !mayEdit(peer, maid)) return;
        MaidAppearance look = appearance(maid, files.saved.maidSnapshot(request.maid()));
        sendVisible(peer, maid, editorReceipt(peer, maid, look), true);
    }

    private static MaidAppearance editorReceipt(Peer peer, LivingEntity maid, MaidAppearance look) {
        if (PlayerLookup.tracking(maid).contains(peer.player())) return look;
        // An editor receipt does not grant a world reference or permission to pull.
        return new MaidAppearance(look.maid(), -1, look.revision(), look.model(), look.texture(),
                look.sha256(), look.packedBytes(), look.unpackedBytes(), look.mode(), look.playback());
    }

    void texture(Peer peer, MaidTexture request) {
        long requestId = request.requestId();
        if (requestId <= 0 || !connected(peer)) return;
        long intent = -requestId;
        if (!peer.maidModels && peer.bots == null) {
            result(peer, intent, false, "denied");
            return;
        }
        Editor editor = beginEdit(peer, requestId);
        if (editor == null) return;
        UUID id = request.maid();
        LivingEntity maid = loadedSubject(peer, id);
        if (maid == null) {
            result(peer, intent, false, "unavailable");
            return;
        }
        if (!mayEdit(peer, maid)) {
            result(peer, intent, false, "denied");
            return;
        }
        Snapshot previous = files.saved.maidSnapshot(id);
        if (request.revision() == 0) {
            if (previous != null || defaultMode(maid) != Mode.PUBLIC) {
                result(peer, intent, false, "stale");
                return;
            }
            String model = playerDefaults.get().model();
            String texture = directoryTexture(model, request.texture(), false);
            if (texture == null) result(peer, intent, false, "invalid_texture");
            else save(peer, intent, maid, null, new Entry(model, texture, null, null, null, Mode.PUBLIC), "maid_texture_changed");
            return;
        }
        if (!publicBody(previous)) {
            result(peer, intent, false, "unavailable");
            return;
        }
        MaidPlayback state = binding(maid, previous);
        if (request.revision() != state.revision) {
            result(peer, intent, false, "stale");
            return;
        }
        if (!ShowcaseServer.safeText(request.texture(), false)) {
            result(peer, intent, false, "invalid_texture");
            return;
        }
        Entry entry = effectiveEntry(previous.entry());
        if (entry.body() == null) {
            String status = directoryTexture(entry.model(), request.texture(), false) == null ? "invalid_texture" : null;
            commitTexture(peer, editor, request, previous, state, maid, status);
        } else if (editor.checkingTexture != 0) {
            result(peer, intent, false, "busy");
        } else {
            editor.checkingTexture = requestId;
            editor.checkingTarget = maid;
            transfers.checkSavedTexture(entry, request.texture(), status -> {
                if (editor.checkingTexture != requestId) return;
                editor.checkingTexture = 0;
                editor.checkingTarget = null;
                commitTexture(peer, editor, request, previous, state, maid, status);
            });
        }
    }

    private void commitTexture(Peer peer, Editor editor, MaidTexture request, Snapshot previous, MaidPlayback state,
                               LivingEntity maid, @Nullable String status) {
        if (!connected(peer)) return;
        UUID id = request.maid();
        long intent = -request.requestId();
        if (editor.lastRequestId != request.requestId() || editor.pending != null
                || loadedSubject(peer, id) != maid || files.saved.maidSnapshot(id) != previous
                || playback.get(id) != state || !state.matches(maid) || !publicBody(previous)) {
            status = "stale";
        } else if (!mayEdit(peer, maid)) {
            status = "denied";
        }
        if (status != null) {
            result(peer, intent, false, status);
            return;
        }
        if (!files.saved.putMaidTexture(id, previous, effectiveEntry(previous.entry()).model(), request.texture())) {
            result(peer, intent, false, "appearance_save_failed");
            return;
        }
        Snapshot current = files.saved.maidSnapshot(id);
        if (current != previous) invalidatePendingUploads(id);
        publishTexture(maid, current, peer);
        result(peer, intent, true, "maid_texture_changed");
    }

    private @Nullable Editor beginEdit(Peer peer, long requestId) {
        long intent = -requestId;
        Editor editor = editors.computeIfAbsent(peer, ignored -> new Editor());
        if (requestId <= editor.lastRequestId) {
            if (editor.checkingTexture != requestId && pending(peer, intent) == null) result(peer, intent, false, "stale");
            return null;
        }
        editor.lastRequestId = requestId;
        clearPending(peer, editor, "stale");
        return editor;
    }

    private void directory(Peer peer, LivingEntity maid, MaidSelect request, @Nullable Snapshot previous) {
        long intent = -request.requestId();
        String model = ServerModelManager.resolveLegacyDirectoryId(request.model());
        String texture = directoryTexture(model, request.texture(), true);
        if (texture == null) {
            result(peer, intent, false, "directory_denied");
            return;
        }
        if (previous != null && previous.entry().effectiveMaidMode() == Mode.PUBLIC && previous.entry().body() == null
                && ServerModelManager.resolveLegacyDirectoryId(effectiveEntry(previous.entry()).model()).equals(model)) {
            binding(maid, previous);
            if (!files.saved.putMaidTexture(maid.getUUID(), previous, model, texture)) {
                result(peer, intent, false, "appearance_save_failed");
                return;
            }
            Snapshot current = files.saved.maidSnapshot(maid.getUUID());
            if (current != previous) invalidatePendingUploads(maid.getUUID());
            publishTexture(maid, current, peer);
            result(peer, intent, true, "published");
            return;
        }
        save(peer, intent, maid, previous, new Entry(model, texture, null, null, null, Mode.PUBLIC), "published");
    }

    private void usePlayerLook(Peer peer, Editor editor, LivingEntity maid, MaidSelect request, @Nullable Snapshot previous) {
        long intent = -request.requestId();
        Snapshot source = peer.saved;
        if (!matchesPlayerLook(peer, source, request.model()) || !publicMode(maid, previous)) {
            result(peer, intent, false, "stale");
            return;
        }
        if (!ShowcaseServer.safeText(request.texture(), false)) {
            result(peer, intent, false, "invalid_texture");
            return;
        }
        if (editor.checkingTexture != 0) {
            result(peer, intent, false, "busy");
            return;
        }
        var entry = source.entry();
        editor.checkingTexture = request.requestId();
        editor.checkingTarget = maid;
        transfers.checkSavedTexture(entry, request.texture(), status -> {
            if (editor.checkingTexture != request.requestId()) return;
            editor.checkingTexture = 0;
            editor.checkingTarget = null;
            if (!connected(peer)) return;
            UUID id = maid.getUUID();
            if (editor.lastRequestId != request.requestId() || loadedSubject(peer, id) != maid
                    || files.saved.maidSnapshot(id) != previous || !publicMode(maid, previous)
                    || !matchesPlayerLook(peer, source, request.model())) {
                status = "stale";
            } else if (!mayEdit(peer, maid)) {
                status = "denied";
            }
            if (status != null) {
                result(peer, intent, false, status);
                return;
            }
            // Like the current card in the player picker, a reselect keeps its chosen texture and playback.
            Entry selected = previous != null && entry.body().equals(previous.entry().body()) ? previous.entry()
                    : new Entry(entry.model(), request.texture(), entry.blob(), entry.body(), null, Mode.PUBLIC);
            save(peer, intent, maid, previous, selected, "published");
        });
    }

    private boolean matchesPlayerLook(Peer peer, @Nullable Snapshot source, String expectedHash) {
        // A digest only confirms intent. Authorization and the body come from the sender's live player publication.
        return source != null && peer.mode == Mode.PUBLIC && peer.kind == Kind.CUSTOM && peer.saved == source
                && files.saved.snapshot(peer.id) == source && peer.content != null && source.entry().body() != null
                && source.entry().body().equals(peer.content.descriptor) && expectedHash.equals(peer.content.descriptor.sha256());
    }

    private static Mode defaultMode(LivingEntity subject) {
        return subject instanceof ServerPlayer ? ServerConfig.getShowcaseDefaultBotMode() : ServerConfig.getShowcaseDefaultMaidMode();
    }

    private static boolean publicMode(LivingEntity subject, @Nullable Snapshot current) {
        return (current == null ? defaultMode(subject) : current.entry().effectiveMaidMode()) == Mode.PUBLIC;
    }

    private static Entry blank(Mode mode) { return new Entry("", "", null, null, null, mode); }

    private void save(Peer peer, long intent, LivingEntity maid, @Nullable Snapshot previous, Entry entry, String status) {
        UUID id = maid.getUUID();
        // Even an explicit Vanilla choice without a body must survive later changes of server policy.
        if (!files.saved.putMaid(id, maid instanceof ServerPlayer ? entry.forBot() : entry)) {
            result(peer, intent, false, "appearance_save_failed");
            return;
        }
        Snapshot current = files.saved.maidSnapshot(id);
        committed(id, previous, current);
        broadcast(maid, appearance(maid, current), peer, true);
        result(peer, intent, true, status);
    }

    boolean currentUpload(Peer peer, long intent) {
        return pending(peer, intent) != null;
    }

    boolean validUpload(Peer peer, long intent) {
        PendingUpload pending = pending(peer, intent);
        return pending != null && validUpload(peer, pending);
    }

    private boolean validUpload(Peer peer, PendingUpload pending) {
        UUID id = pending.maid.getUUID();
        return connected(peer) && loadedSubject(peer, id) == pending.maid
                && pending.maid.level() == pending.level && mayEdit(peer, pending.maid)
                && files.saved.maidSnapshot(id) == pending.previous;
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
            Entry entry = new Entry(offer.label(), offer.texture(), files.preservedId(content.path), content.descriptor,
                    null, Mode.PUBLIC);
            if (entry.blob() == null) {
                result(peer, intent, false, "appearance_save_failed");
                return;
            }
            save(peer, intent, pending.maid, pending.previous, entry, "published");
        } catch (IOException failure) {
            OpenYsmShowcase.LOGGER.warn("[Showcase] Could not keep a confirmed maid appearance", failure);
            result(peer, intent, false, "appearance_save_failed");
        } finally {
            // The saved entry retains the body. Transfers hold live content references.
            transfers.release(content);
        }
    }

    private void expire(MinecraftServer server, MaidDeath death, long now, int days) {
        UUID id = death.subject();
        Snapshot previous = files.saved.maidSnapshot(id);
        if (previous != null && files.saved.expireMaid(death, now, days)) finishRetirement(server, id, previous);
    }

    private void finishRetirement(MinecraftServer server, UUID id, Snapshot previous) {
        long revision = liveRevision(id, previous);
        committed(id, previous, null);
        for (var level : server.getAllLevels()) {
            Entity entity = level.getEntity(id);
            if (entity instanceof TamableAnimal maid && liveMaid(maid)) {
                broadcast(maid, new MaidGone(id, revision), null, false);
                broadcast(maid, appearance(maid, null), null, false);
                break;
            }
        }
    }

    private void invalidatePendingUploads(UUID id) {
        for (var editor : editors.entrySet()) {
            PendingUpload pending = editor.getValue().pending;
            if (pending != null && id.equals(pending.maid.getUUID())) {
                clearPending(editor.getKey(), editor.getValue(), "stale");
            }
        }
    }

    private void committed(UUID id, @Nullable Snapshot previous, @Nullable Snapshot current) {
        invalidatePendingUploads(id);
        if (previous != current) {
            MaidPlayback retired = playback.remove(id);
            if (current == null || current.entry().model().isEmpty()) motion.clearSubject(id, true);
            else if (previous != null) motion.clearAction(retired == null ? scope(id, previous.entry()) : retired.scope);
            transfers.cancelMaid(id, "stale");
            if (previous != null) transfers.retireSaved(previous.entry());
        }
    }

    @Nullable String pullBlockReason(Peer viewer, Pull request) {
        if (!request.maid() || request.inspectionId() != 0 || !connected(viewer)) return "denied";
        ServerPlayer player = viewer.player();
        LivingEntity maid = loadedSubject(viewer, request.target());
        if (maid == null || !PlayerLookup.tracking(maid).contains(player)) return "not_tracking";
        if (!visibleTo(maid, player)) return "not_visible";
        Snapshot snapshot = files.saved.maidSnapshot(request.target());
        if (!publicBody(snapshot) || snapshot.entry().body() == null) {
            return "unavailable";
        }
        return binding(maid, snapshot).revision == request.revision() ? null : "stale";
    }

    @Nullable Entry entry(Peer viewer, Pull request) {
        return pullBlockReason(viewer, request) == null ? files.saved.maidSnapshot(request.target()).entry() : null;
    }

    /** Vanilla pairing supplies tracking authorization and sends this after the entity spawn packet. */
    @Nullable Reply pairing(Entity entity, Peer viewer) {
        if (!viewer.maidModels || !connected(viewer) || !(entity instanceof TamableAnimal maid) || !liveMaid(maid)
                || maid.level() != viewer.player().level()) return null;
        Snapshot saved = files.saved.maidSnapshot(maid.getUUID());
        if (saved != null && saved.entry().carpetBot()) return null;
        return visible(viewer, maid, appearance(maid, saved), false);
    }

    /** Called only after TRACK has announced this exact incarnation to a capable client. */
    void botAppearance(Peer viewer, ServerPlayer target) {
        Snapshot saved = files.saved.maidSnapshot(target.getUUID());
        if (saved == null || saved.entry().carpetBot()) sendVisible(viewer, target, appearance(target, saved), false);
    }

    void cancelBotEdit(Peer viewer, ServerPlayer target) {
        Editor editor = editors.get(viewer);
        if (editor == null) return;
        if (editor.pending != null && editor.pending.maid == target) clearPending(viewer, editor, "stale");
        if (editor.checkingTarget == target) {
            result(viewer, -editor.checkingTexture, false, "stale");
            editor.checkingTexture = 0;
            editor.checkingTarget = null;
        }
    }

    void stopBotTracking(Peer viewer, ServerPlayer target) {
        cancelBotEdit(viewer, target);
        transfers.cancelMaidTrackingPair(viewer, target.getUUID());
    }

    void initial(Peer viewer) {
        if (!MaidIntegration.supported() || !viewer.maidModels || !connected(viewer)) return;
        ServerPlayer player = viewer.player();
        for (UUID id : files.saved.maidSnapshots().keySet()) {
            LivingEntity maid = loadedSubject(viewer, id);
            if (maid instanceof TamableAnimal && PlayerLookup.tracking(maid).contains(player)) {
                sendVisible(viewer, maid, appearance(maid, files.saved.maidSnapshot(id)), false);
            }
        }
    }

    void stopTracking(Entity entity, Peer viewer) {
        if (!viewer.maidModels || !MaidIntegration.isMaid(entity)) return;
        UUID id = entity.getUUID();
        LivingEntity replacement = loadedSubject(viewer, id);
        if (replacement != null && replacement != entity && PlayerLookup.tracking(replacement).contains(viewer.player())) return;
        transfers.cancelMaidTrackingPair(viewer, id);
        send(viewer, new MaidGone(id, liveRevision(id, files.saved.maidSnapshot(id))));
    }

    void catalogChanged(MinecraftServer server) {
        refreshDirectory(server, false);
    }

    void defaultsChanged(MinecraftServer server) {
        refreshDirectory(server, true);
    }

    private void refreshDirectory(MinecraftServer server, boolean defaultsOnly) {
        for (var saved : files.saved.maidSnapshots().entrySet()) {
            Snapshot snapshot = saved.getValue();
            Entry entry = snapshot.entry();
            if (entry.effectiveMaidMode() != Mode.PUBLIC || defaultsOnly && !entry.model().isEmpty() || entry.body() != null) continue;
            MaidPlayback current = playback.get(saved.getKey());
            if (current != null && (!publicBody(snapshot) || !Objects.equals(current.scope, scope(saved.getKey(), entry)))) {
                motion.clearAction(current.scope);
                current.unbind();
            }
            for (var level : server.getAllLevels()) {
                Entity entity = level.getEntity(saved.getKey());
                if (!(entity instanceof LivingEntity maid) || !(entry.carpetBot()
                        ? maid instanceof ServerPlayer bot && CarpetBots.live(bot) : liveMaid(maid))) continue;
                broadcast(maid, appearance(maid, snapshot), null, false);
                break;
            }
        }
    }

    void act(Peer peer, MaidAct request) {
        if (request.setAction() && (!ShowcaseServer.safeText(request.action(), true)
                || request.ticks() < 0 || request.ticks() > LookProtocol.MAX_ACTION_TICKS
                || request.action().isEmpty() && request.ticks() != 0
                || request.hold() && request.ticks() == 0)) return;
        MaidPlayback state = editablePlayback(peer, request.maid(), request.revision());
        if (state != null && state.act(request)) {
            if (request.setAction()) {
                state.checkpointAction = motion.enabled() && !request.action().isEmpty();
                motion.captureAction(state.scope, state.current(), state.clock());
            } else motion.captureLock(state.scope, state.current().locked());
            broadcast(state.maid, state.reply(), peer, true);
        }
    }

    void values(Peer peer, MaidValues request) {
        MaidPlayback state = editablePlayback(peer, request.maid(), request.revision());
        if (state != null && state.values(request.values())) {
            motion.captureValues(state.scope, request.values());
            broadcast(state.maid, state.reply(), peer, true);
        }
    }

    void form(Peer peer, MaidForm request) {
        MaidPlayback state = editablePlayback(peer, request.maid(), request.revision());
        if (state != null && request.form() != null) {
            // Like the player form path, the author already applies inputs locally.
            broadcast(state.maid, new MaidFormApplied(request.maid(), state.revision, request.form()), peer, false);
        }
    }

    void event(Peer peer, MaidEvent request) {
        MaidPlayback state = editablePlayback(peer, request.maid(), request.revision());
        if (state != null && LookProtocol.validArguments(request.arguments())) {
            send(peer, new MaidEventApplied(request.maid(), state.revision, request.arguments(), true));
            broadcast(state.maid, new MaidEventApplied(request.maid(), state.revision, request.arguments(), false), peer, false);
        }
    }

    private @Nullable MaidPlayback editablePlayback(Peer peer, UUID maidId, long revision) {
        if (!connected(peer)) return null;
        LivingEntity maid = loadedSubject(peer, maidId);
        if (maid == null || !mayEdit(peer, maid)) return null;
        Snapshot snapshot = files.saved.maidSnapshot(maidId);
        if (!publicBody(snapshot)) return null;
        MaidPlayback state = binding(maid, snapshot);
        return state.revision == revision ? state : null;
    }

    void tick(MinecraftServer server, long now, int expiryDays) {
        retryRevivals(server, now, expiryDays, false);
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
        for (MaidPlayback state : playback.values()) {
            LivingEntity maid = state.maid;
            if (maid == null) continue;
            if (!state.stillLoaded() || maid.isRemoved() || maid instanceof ServerPlayer bot && !CarpetBots.live(bot)) {
                if (state.checkpointAction) motion.checkpoint(state.scope, state.current(), state.clock());
                state.unbind();
            } else if (!maid.isAlive() && maid instanceof TamableAnimal animal) {
                died(animal);
            } else if (state.tick()) {
                motion.captureAction(state.scope, state.current(), state.clock());
                broadcast(maid, state.reply(), null, false);
            }
        }
    }

    void sweepDeaths(MinecraftServer server, long monotonicNow, int days) {
        long now = System.currentTimeMillis();
        deathSweep.tick(monotonicNow, days, () -> files.saved.expiredMaids(now, days),
                death -> expire(server, death, now, days));
    }

    @Nullable MaidDeath recordDeath(TamableAnimal maid) {
        var owner = maid.getOwnerReference();
        return files.saved.recordMaidDeath(maid.getUUID(), owner == null ? null : owner.getUUID(), System.currentTimeMillis());
    }

    void revive(MinecraftServer server, TamableAnimal maid, UUID subject, UUID token, int days) {
        if (!liveMaid(maid) || maid.getOwnerReference() == null) return;
        MaidDeath death = files.saved.maidDeath(subject);
        if (death == null || !death.token().equals(token) || !maid.getOwnerReference().getUUID().equals(death.owner())) return;
        long now = System.currentTimeMillis();
        if (death.expired(now, days)) {
            expire(server, death, now, days);
            return;
        }
        if (pendingRevivals.containsKey(subject) || conflictingRevivalTarget(maid, death)) return;
        if (!commitRevival(maid, death, true) && pendingRevivals.size() < MAX_PENDING_REVIVALS) {
            ((AttachmentTarget) maid).setAttached(REVIVAL_RETRY, death);
            pendingRevivals.put(subject, new PendingRevival(maid.getUUID(), death,
                    System.nanoTime() + REVIVAL_RETRY_DELAY, REVIVAL_RETRIES));
        }
    }

    private static @Nullable TamableAnimal loadedRetryTarget(MinecraftServer server, PendingRevival pending) {
        for (var level : server.getAllLevels()) {
            if (level.getEntity(pending.target()) instanceof TamableAnimal maid
                    && ((AttachmentTarget) maid).getAttached(REVIVAL_RETRY) == pending.death()) return maid;
        }
        return null;
    }

    private boolean conflictingRevivalTarget(TamableAnimal maid, MaidDeath death) {
        UUID target = maid.getUUID();
        return !target.equals(death.subject()) && files.saved.maidSnapshot(target) != null;
    }

    private boolean commitRevival(TamableAnimal maid, MaidDeath death, boolean publish) {
        UUID subject = death.subject();
        Snapshot previous = files.saved.maidSnapshot(subject);
        UUID target = maid.getUUID();
        if (!files.saved.reviveMaid(death, target)) return false;
        committed(subject, previous, null);
        if (publish) broadcast(maid, appearance(maid, files.saved.maidSnapshot(target)), null, false);
        return true;
    }

    void flushRevivalRetriesOnStop(MinecraftServer server, int days) {
        retryRevivals(server, System.nanoTime(), days, true);
        pendingRevivals.clear();
    }

    private void retryRevivals(MinecraftServer server, long now, int days, boolean stopping) {
        if (pendingRevivals.isEmpty()) return;
        long wallTime = System.currentTimeMillis();
        int attempted = 0;
        var iterator = pendingRevivals.entrySet().iterator();
        while (iterator.hasNext() && attempted < MAX_REVIVAL_RETRIES_PER_TICK) {
            var entry = iterator.next();
            var pending = entry.getValue();
            var death = pending.death();
            if (!stopping && now - pending.retryAt() < 0) continue;
            var maid = loadedRetryTarget(server, pending);
            boolean invalid = maid == null || files.saved.maidDeath(death.subject()) != death || death.expired(wallTime, days)
                    || !liveMaid(maid) || maid.getOwnerReference() == null || !maid.getOwnerReference().getUUID().equals(death.owner())
                    || conflictingRevivalTarget(maid, death);
            if (!invalid) attempted++;
            if (invalid || commitRevival(maid, death, !stopping) || stopping || pending.attemptsLeft() == 1) {
                if (maid != null) ((AttachmentTarget) maid).removeAttached(REVIVAL_RETRY);
                iterator.remove();
            } else {
                entry.setValue(new PendingRevival(pending.target(), death, now + REVIVAL_RETRY_DELAY, pending.attemptsLeft() - 1));
            }
        }
    }

    void died(TamableAnimal maid) {
        recordDeath(maid);
        UUID id = maid.getUUID();
        MaidPlayback state = playback.get(id);
        if (state == null || !state.matches(maid)) return;
        motion.clearAction(state.scope);
        state.unbind();
        broadcast(maid, state.reply(), null, false);
    }

    void stopCheckpointingActions() { playback.values().forEach(state -> state.checkpointAction = false); }

    void checkpoint() {
        for (MaidPlayback state : playback.values()) {
            if (state.maid != null && state.checkpointAction) motion.checkpoint(state.scope, state.current(), state.clock());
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

    private @Nullable LivingEntity loadedSubject(Peer peer, UUID maid) {
        var level = peer.player().level();
        Entity entity = level.getEntity(maid);
        if (!(entity instanceof LivingEntity subject) || entity.level() != level) return null;
        Snapshot saved = files.saved.maidSnapshot(maid);
        if (saved != null && saved.entry().carpetBot() != (subject instanceof ServerPlayer)) return null;
        if (subject instanceof ServerPlayer bot) return peer.bots != null && peer.bots.bound(bot) ? bot : null;
        return peer.maidModels && liveMaid(subject) ? subject : null;
    }

    private static boolean mayEdit(Peer peer, LivingEntity maid) {
        ServerPlayer player = peer.player();
        if (!player.isAlive() || player.level() != maid.level()) return false;
        if (maid instanceof ServerPlayer bot) return peer.bots != null && peer.bots.mayEdit(bot);
        if (!peer.maidModels || !(maid instanceof TamableAnimal animal) || !liveMaid(animal)) return false;
        var owner = animal.getOwnerReference();
        return (owner != null && owner.matches(player)) || ShowcaseServer.operator(peer);
    }

    private static boolean visibleTo(Entity maid, ServerPlayer player) {
        return maid.broadcastToPlayer(player) && (!maid.isInvisibleTo(player) || maid.isCurrentlyGlowing());
    }

    private static @Nullable String directoryTexture(String model, String texture, boolean allowDefault) {
        String resolved = ServerModelManager.resolveLegacyDirectoryId(model);
        return ShowcaseServer.directoryTexture(resolved, texture, allowDefault);
    }

    // A mode-only record follows the player default until a model or a specific texture is chosen.
    // Never substitute the default for a missing blob or an unavailable directory selection.
    private Entry effectiveEntry(Entry saved) {
        if (!saved.model().isEmpty() || saved.effectiveMaidMode() != Mode.PUBLIC) return saved;
        var defaults = playerDefaults.get();
        return new Entry(defaults.model(), defaults.texture(), null, null, null, Mode.PUBLIC, saved.carpetBot());
    }

    private boolean publicBody(Snapshot snapshot) {
        if (snapshot == null || snapshot.awaitingMaidRevival()) return false;
        Entry entry = effectiveEntry(snapshot.entry());
        return entry.effectiveMaidMode() == Mode.PUBLIC && !entry.model().isEmpty()
                && (entry.body() == null ? directoryTexture(entry.model(), entry.texture(), false) != null
                : files.usableSavedPath(files.saved.packagePath(entry.blob())));
    }

    private MaidPlayback binding(LivingEntity maid, Snapshot snapshot) {
        UUID id = maid.getUUID();
        ShowcaseMotionStore.Scope scope = scope(id, snapshot.entry());
        MaidPlayback current = playback.get(id);
        if (current == null || !current.matches(maid, scope)) {
            if (current != null) {
                if (!Objects.equals(current.scope, scope) || current.maid != null && current.maid.getHealth() <= 0) {
                    motion.clearAction(current.scope);
                } else if (current.maid != null) {
                    motion.checkpoint(current.scope, current.current(), current.clock());
                }
            }
            // Queued commands for an older body or incarnation cannot apply to this binding.
            current = new MaidPlayback(maid, current == null ? snapshot.revision() : files.saved.nextRevision(), scope, motion);
            playback.put(id, current);
        }
        return current;
    }

    private @Nullable ShowcaseMotionStore.Scope scope(UUID id, Entry entry) {
        var body = ShowcaseMotionStore.body(effectiveEntry(entry));
        return body == null ? null : new ShowcaseMotionStore.Scope(id, true, body);
    }

    private long liveRevision(UUID id, @Nullable Snapshot snapshot) {
        MaidPlayback current = playback.get(id);
        // Pairing may have sent a newer death-marked snapshot while an old playback binding remains.
        return Math.max(current == null ? 0 : current.revision, snapshot == null ? 0 : snapshot.revision());
    }

    private MaidAppearance appearance(LivingEntity maid, @Nullable Snapshot snapshot) {
        UUID id = maid.getUUID();
        if (snapshot == null) {
            return new MaidAppearance(id, maid.getId(), 0, "", "", "", 0, 0,
                    defaultMode(maid), Playback.EMPTY);
        }
        if (snapshot.awaitingMaidRevival()) {
            return new MaidAppearance(id, maid.getId(), snapshot.revision(), "", "", "", 0, 0,
                    Mode.VANILLA, Playback.EMPTY);
        }
        Entry entry = snapshot.entry();
        if (!publicBody(snapshot)) {
            MaidPlayback state = playback.get(id);
            if (state != null && state.matches(maid)) {
                motion.clearAction(state.scope);
                state.unbind();
            }
            return new MaidAppearance(id, maid.getId(), liveRevision(id, snapshot), "", "", "", 0, 0,
                    entry.effectiveMaidMode(), Playback.EMPTY);
        }
        MaidPlayback state = binding(maid, snapshot);
        return appearance(maid, effectiveEntry(entry), state.revision, state.snapshot());
    }

    private void publishTexture(LivingEntity maid, Snapshot snapshot, Peer actor) {
        MaidPlayback state = binding(maid, snapshot);
        broadcast(maid, appearance(maid, snapshot.entry(), state.revision, state.current()), actor, true);
    }

    private static MaidAppearance appearance(LivingEntity maid, Entry entry, long revision, Playback state) {
        var body = entry.body();
        String model = body == null ? ServerModelManager.resolveLegacyDirectoryId(entry.model()) : entry.model();
        return new MaidAppearance(maid.getUUID(), maid.getId(), revision, model, entry.texture(),
                body == null ? "" : body.sha256(), body == null ? 0 : body.packedBytes(), body == null ? 0 : body.unpackedBytes(),
                Mode.PUBLIC, state);
    }

    private void sendVisible(Peer viewer, LivingEntity maid, Reply reply, boolean editor) {
        Reply result = visible(viewer, maid, reply, editor);
        if (result != null) send(viewer, result);
    }

    private @Nullable Reply visible(Peer viewer, LivingEntity maid, Reply reply, boolean editor) {
        if (maid instanceof ServerPlayer bot) {
            if (viewer.bots == null || !viewer.bots.bound(bot)) return null;
        } else if (!viewer.maidModels) return null;
        if (viewer.dialect == LookProtocol.Dialect.CURRENT || reply instanceof MaidGone) return reply;
        if (reply instanceof MaidAppearance look && look.sha256().isEmpty()) return reply;
        UUID id = maid.getUUID();
        Snapshot snapshot = files.saved.maidSnapshot(id);
        if (snapshot == null || snapshot.entry().body() == null) return reply;
        Content known = transfers.verifiedContent(snapshot.entry());
        if (known != null && known.supports(viewer)) return reply;
        if (!(reply instanceof MaidAppearance look)) return null;
        // Gone means loss of tracking: the released editor deliberately retains its last preview.
        // Only replace it with an empty receipt once incompatibility is known, never while pending:
        // released clients reject a different body at the same revision.
        if (known != null) return look.withoutBody();
        transfers.restoreSaved(snapshot.entry(), result -> {
            if (result.content() == null || !connected(viewer) || !viewer.maidModels
                    || loadedSubject(viewer, id) != maid || files.saved.maidSnapshot(id) != snapshot
                    || !publicBody(snapshot) || liveRevision(id, snapshot) != look.revision()) return;
            boolean canEdit = editor && mayEdit(viewer, maid);
            if (!canEdit && !PlayerLookup.tracking(maid).contains(viewer.player())) return;
            boolean compatible = result.content().supports(viewer);
            if (compatible && !canEdit && !visibleTo(maid, viewer.player())) return;
            // Rebuild from the current binding, including any playback updates during validation.
            MaidAppearance current = appearance(maid, snapshot);
            if (!compatible) current = current.withoutBody();
            send(viewer, canEdit ? editorReceipt(viewer, maid, current) : current);
        });
        return new MaidGone(id, look.revision());
    }

    /** Actor appearance receipts do not depend on client tracking. */
    private void broadcast(LivingEntity maid, Reply reply, @Nullable Peer actor, boolean echoActor) {
        if (actor != null && echoActor) sendVisible(actor, maid, reply, true);
        for (ServerPlayer player : PlayerLookup.tracking(maid)) {
            Peer viewer = peers.apply(player.getUUID());
            if (viewer != null && viewer != actor && viewer.player() == player && connected(viewer)
                    && player.level() == maid.level()) sendVisible(viewer, maid, reply, false);
        }
    }

    private static void result(Peer peer, long intent, boolean success, String reason) {
        send(peer, new UploadResult(intent, success, reason));
    }

    private static final class Editor {
        long lastRequestId;
        long checkingTexture;
        LivingEntity checkingTarget;
        PendingUpload pending;
    }

    private static final class PendingUpload {
        final long intent;
        final LivingEntity maid;
        final net.minecraft.world.level.Level level;
        final Snapshot previous;
        final long approvedAt = System.nanoTime();
        boolean offerAllowed = true;

        PendingUpload(long intent, LivingEntity maid, @Nullable Snapshot previous) {
            this.intent = intent;
            this.maid = maid;
            this.level = maid.level();
            this.previous = previous;
        }
    }
}
