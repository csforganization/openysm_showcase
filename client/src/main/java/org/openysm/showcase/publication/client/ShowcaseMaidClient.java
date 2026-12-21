package org.openysm.showcase.publication.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;
import org.openysm.showcase.client.ClientModelCatalog;
import org.openysm.showcase.client.ClientModelManager;
import org.openysm.showcase.client.model.ModelAssembly;
import org.openysm.showcase.geckolib3.core.builder.ILoopType;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.MaidIntegration;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.MaidRenderAttachment;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.ShowcaseMaidAnimatable;
import org.openysm.showcase.internal.compat.touhoulittlemaid.fabric.client.ShowcaseMaidRenderer;
import org.openysm.showcase.model.BundledModels;
import org.openysm.showcase.publication.client.MaidLocalLooks.PublishedSource;

import java.lang.ref.WeakReference;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.Supplier;

import static org.openysm.showcase.publication.LookProtocol.*;

/** Entity-targeted selections and tracked render references, owned by one Showcase client session. */
public final class ShowcaseMaidClient {
    private static final int MAX_REFERENCES = 1024;
    private static final long VIEW_GRACE = 40;
    private static final long REQUEST_TIMEOUT = 1400;
    private static final double ACTION_MOVE_SQUARED = 0.1 * 0.1;

    public record RenderLook(String model, String texture, ModelAssembly assembly, long revision) {}

    private final ShowcaseClientTransfers transfers;
    private final ShowcaseClientTransfers.Connection connection;
    private final Minecraft client;
    private final Supplier<Policy> policy;
    private final MaidLocalLooks local;
    final CarpetTargets bots;
    private final Map<UUID, Ref> looks = new HashMap<>();
    private final Map<Target, Boolean> targets = new WeakHashMap<>();
    private final LinkedHashMap<UUID, LocalPlayback> localPlayback = new LinkedHashMap<>();
    private long generation;
    private long requestId;
    private Pending pending;
    private String status = "";

    ShowcaseMaidClient(ShowcaseClientTransfers transfers, ShowcaseClientTransfers.Connection connection,
                       Minecraft client, Supplier<Policy> policy, String address, UUID account) {
        this.transfers = transfers;
        this.connection = connection;
        this.client = client;
        this.policy = policy;
        bots = new CarpetTargets(client, this);
        var integrated = client.getSingleplayerServer();
        String scope = integrated == null ? address
                : "world:" + integrated.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
        local = new MaidLocalLooks(scope, account);
    }

    public static boolean canEdit(LivingEntity maid) {
        var session = ShowcaseClient.maids();
        return session != null && session.editable(maid);
    }

    /** Called from a native maid container or nearby wheel interaction. */
    public static @Nullable Target bind(LivingEntity maid) {
        var session = ShowcaseClient.maids();
        return session != null && session.editable(maid) ? new Target(session, maid) : null;
    }

    /** A UI binding can retain authoritative mode metadata after world tracking ends. */
    public static final class Target {
        private final ShowcaseMaidClient session;
        private final ClientLevel level;
        private final long generation;
        private final UUID uuid;
        private final String name;
        // Unlike a maid, a player UUID may next belong to a real account. Never rebind a bot editor.
        private final @Nullable LivingEntity bot;
        private boolean lastSeenOwned;
        private boolean knownDead;
        private @Nullable MaidAppearance confirmed;
        private boolean knownSavedLook;
        private @Nullable RenderLook preview;
        private @Nullable Mode previewMode;
        private @Nullable WeakReference<Screen> previewScreen;
        private long nextLookQuery;

        private Target(ShowcaseMaidClient session, LivingEntity maid) {
            this.session = session;
            this.level = (ClientLevel) maid.level();
            this.generation = session.generation;
            this.uuid = maid.getUUID();
            this.name = maid.getDisplayName().getString();
            bot = CarpetTargets.isBot(maid) ? maid : null;
            lastSeenOwned = maid instanceof TamableAnimal animal && animal.isOwnedBy(session.client.player);
            Ref ref = session.ref(maid);
            if (ref != null) accept(ref.look);
            session.targets.put(this, Boolean.TRUE);
        }

        public String name() { return name; }

        public boolean isBot() { return bot != null; }

        public boolean active() {
            return ShowcaseClient.maids() == session && session.generation == generation
                    && session.client.player != null && session.client.level == level
                    && (bot == null || bot.isAlive() && session.bots.editable(bot));
        }

        public @Nullable LivingEntity living() {
            if (!active()) return null;
            if (bot != null) return bot;
            if (!(level.getEntity(uuid) instanceof TamableAnimal maid) || !MaidIntegration.isMaid(maid)) {
                return null;
            }
            if (!maid.isAlive()) {
                knownDead = true;
                lastSeenOwned = false;
                return null;
            }
            if (maid.isRemoved() || maid.level() != level) return null;
            knownDead = false;
            lastSeenOwned = maid.isOwnedBy(session.client.player);
            return maid;
        }

        public @Nullable LivingEntity nearby() {
            var maid = living();
            return maid != null && session.editable(maid) ? maid : null;
        }

        public boolean canLocalEdit() { return canEdit(living()); }

        private boolean canEdit(@Nullable LivingEntity maid) {
            return active() && session.client.player.isAlive() && !knownDead
                    && (maid == null ? lastSeenOwned || session.operator() : session.authorized(maid));
        }

        public boolean sharedAvailable() { return active() && session.receiving(uuid); }

        public boolean canShare() { return sharedAvailable() && canLocalEdit(); }

        public Mode mode() { return active() ? session.mode(uuid, confirmed) : Mode.VANILLA; }

        public boolean inheritsDefaultMode() {
            return sharedAvailable() && (confirmed == null || confirmed.revision() == 0);
        }

        public long setMode(Mode mode) { return session.setMode(this, mode); }

        public String currentModel() {
            var choice = choice();
            return choice == null ? "" : choice.model();
        }

        public String currentTexture() {
            var choice = choice();
            return choice == null ? "" : choice.texture();
        }

        private @Nullable MaidLocalLooks.Choice choice() {
            return active() ? session.current(uuid, confirmed) : null;
        }

        public boolean hasLocalOverride() { return active() && session.local.get(uuid) != null; }

        public boolean hasSavedLook() { return sharedAvailable() && knownSavedLook; }

        public void refreshLook() {
            if (!canShare() || session.connection.tickNow() < nextLookQuery) return;
            nextLookQuery = session.connection.tickNow() + VIEW_GRACE;
            session.connection.send(new MaidQuery(uuid));
        }

        public boolean awaitingLook() { return sharedAvailable() && confirmed == null; }

        public void refreshMissingLook() {
            if (awaitingLook() || living() == null) refreshLook();
        }

        public @Nullable RenderLook currentLook() {
            var maid = living();
            Mode mode = mode();
            RenderLook resolved = canEdit(maid) ? session.resolvePreview(uuid, confirmed, maid != null) : null;
            // Keep a stable token for texture edits against the current revision.
            if (mode != previewMode || !Objects.equals(preview, resolved)) preview = resolved;
            previewMode = mode;
            Screen screen = session.client.gui.screen();
            if (screen == null) previewScreen = null;
            else if (previewScreen == null || previewScreen.get() != screen) previewScreen = new WeakReference<>(screen);
            return preview;
        }

        public long selectModel(String model, String texture, @Nullable String expectedSourceHash) {
            return session.selectModel(this, model, texture, expectedSourceHash);
        }

        public long usePlayerLook(String model, String texture, String sourceHash) {
            return session.usePlayerLook(this, model, texture, sourceHash);
        }

        public boolean isCurrentModel(String model) {
            return active() && session.isCurrentModel(this, model);
        }

        public long changeTexture(RenderLook expected, String texture) {
            return session.changeTexture(this, expected, texture);
        }

        public long clearLocal() { return session.clearLocal(this); }

        public long forgetPublic() { return session.forgetPublic(this); }

        public long restoreDefault() { return setMode(Mode.VANILLA); }

        public @Nullable ShowcaseMaidAnimatable animatable() {
            var maid = living();
            if (maid == null) return null;
            // A command can open the wheel (and its model settings) without a visible world frame.
            // Keep demand bound to the active screen only, even after the loading screen is replaced.
            var look = bot != null ? currentLook() : session.resolveLoaded(uuid, confirmed);
            var current = attached(maid, look);
            return current == null && bot != null && look != null ? ShowcaseMaidRenderer.prepareBot(bot, look) : current;
        }

        public void play(String action) { session.act(this, true, action); }

        public boolean locked() {
            var maid = living();
            return maid != null && session.playbackFor(maid).locked();
        }

        public void toggleLock() { session.act(this, false, ""); }

        private void accept(MaidAppearance look) {
            confirmed = look;
            if (look.revision() == 0 || look.mode() == Mode.PUBLIC) knownSavedLook = !look.model().isEmpty();
        }
    }

    public static String currentModel(LivingEntity maid) {
        var session = ShowcaseClient.maids();
        var choice = session == null ? null : session.current(maid);
        return choice == null ? "" : choice.model();
    }

    public static String currentTexture(LivingEntity maid) {
        var session = ShowcaseClient.maids();
        var choice = session == null ? null : session.current(maid);
        return choice == null ? "" : choice.texture();
    }

    public static String status(long requestId) {
        var session = ShowcaseClient.maids();
        return session == null || requestId == 0 || requestId != session.requestId ? "stale" : session.status;
    }

    public static boolean pending(long requestId) {
        var session = ShowcaseClient.maids();
        return session != null && session.pending != null && session.pending.id == requestId;
    }

    public static @Nullable RenderLook renderLook(LivingEntity maid) {
        var session = ShowcaseClient.maids();
        return session == null ? null : session.observe(maid, true);
    }

    public static @Nullable RenderLook peekLook(LivingEntity maid) {
        return peekLook(maid, true);
    }

    static @Nullable RenderLook attachmentLook(LivingEntity maid, boolean observe) {
        if (!observe) return peekLook(maid, false);
        var session = ShowcaseClient.maids();
        return session == null ? null : session.observe(maid, false);
    }

    private static @Nullable RenderLook peekLook(LivingEntity maid, boolean body) {
        var session = ShowcaseClient.maids();
        if (session == null || !isSubject(maid) || session.client.player == null
                || session.client.level != maid.level() || maid.isRemoved()
                || session.client.level.getEntity(maid.getId()) != maid) return null;
        return session.visibleLook(maid, session.ref(maid), false, body);
    }

    public static void submitted(LivingEntity maid, RenderLook rendered) {
        var session = ShowcaseClient.maids();
        var ref = session == null ? null : session.ref(maid);
        if (ref != null && hasBody(ref.look) && ref.look.revision() == rendered.revision()) {
            var requested = renderLook(rendered.model(), ref.look.texture(), rendered.assembly(), rendered.revision());
            if (requested != null && requested.texture().equals(rendered.texture())) {
                ref.shown = ref.look;
                ref.shownPlayback = ref.playback;
            }
        }
    }

    public static Playback renderedPlayback(LivingEntity maid, RenderLook rendered) {
        var session = ShowcaseClient.maids();
        var ref = session == null ? null : session.ref(maid);
        return ref != null && ref.shown != null && ref.shown.revision() == rendered.revision()
                && ref.look.revision() != rendered.revision() ? ref.shownPlayback : playback(maid);
    }

    public static Playback playback(LivingEntity maid) {
        var session = ShowcaseClient.maids();
        return session == null ? Playback.EMPTY : session.playbackFor(maid);
    }

    public static boolean suppressVoice(TamableAnimal maid) {
        RenderLook look = peekLook(maid);
        if (look == null) return false;
        Playback action = renderedPlayback(maid, look);
        return action.playing(maid.level().getLevelData().getGameTime())
                && look.assembly().getAnimationBundle().getMainAnimations().containsKey(action.action());
    }

    static boolean isSubject(LivingEntity entity) {
        return MaidIntegration.isMaid(entity) || CarpetTargets.isBot(entity);
    }

    private boolean editable(LivingEntity maid) {
        return client.level == maid.level() && client.player != null && client.player.isAlive()
                && maid.isAlive() && !maid.isRemoved() && client.level.getEntity(maid.getId()) == maid
                && (MaidIntegration.isMaid(maid) ? client.player.distanceToSqr(maid) < 25 && authorized(maid)
                : bots.editable(maid));
    }

    private boolean authorized(LivingEntity maid) {
        return maid instanceof TamableAnimal animal ? MaidIntegration.isMaid(animal)
                && (animal.isOwnedBy(client.player) || operator()) : bots.editable(maid);
    }

    private boolean operator() {
        Policy current = policy.get();
        return current != null ? current.operator()
                : client.player != null && client.player.permissions().hasPermission(Permissions.COMMANDS_ADMIN);
    }

    private boolean receiving(UUID id) {
        Policy current = policy.get();
        return current != null && (current.maidModels() || bots.tracking(id));
    }

    private Mode mode(UUID id, @Nullable MaidAppearance confirmed) {
        Policy current = policy.get();
        if (current == null || !receiving(id)) return local.mode(id);
        if (bots.tracking(id)) return confirmed == null ? Mode.VANILLA : confirmed.mode();
        return confirmed != null && confirmed.revision() != 0 ? confirmed.mode() : current.defaultMaidMode();
    }

    private @Nullable MaidLocalLooks.Choice current(LivingEntity maid) {
        var ref = ref(maid);
        return current(maid.getUUID(), ref == null ? null : ref.look);
    }

    private @Nullable MaidLocalLooks.Choice current(UUID id, @Nullable MaidAppearance confirmed) {
        return switch (mode(id, confirmed)) {
            case VANILLA -> null;
            case LOCAL -> local.get(id);
            case PUBLIC -> hasBody(confirmed) ? new MaidLocalLooks.Choice(confirmed.model(), confirmed.texture()) : null;
        };
    }

    private long setMode(Target target, Mode mode) {
        var maid = target.living();
        if (pending != null || !target.canEdit(maid)) return 0;
        ++requestId;
        if (!receiving(target.uuid)) {
            if (mode == Mode.PUBLIC) return report("denied");
            if (!local.setMode(target.uuid, mode)) return report("appearance_save_failed");
            if (mode != Mode.LOCAL) clearLocalAction(target.uuid);
            detach(maid);
            return report(mode == Mode.VANILLA ? "maid_restored" : "maid_local_applied");
        }
        return request(target, maid, switch (mode) {
            case VANILLA -> MaidAction.VANILLA;
            case LOCAL -> MaidAction.LOCAL;
            case PUBLIC -> MaidAction.PUBLIC;
        }, "", "");
    }

    private boolean isCurrentModel(Target target, String model) {
        Mode mode = target.mode();
        var current = target.choice();
        if (current == null) return false;
        if (mode == Mode.LOCAL) return current.model().equals(model);
        MaidAppearance look = target.confirmed;
        if (!hasBody(look)) return false;
        if (look.sha256().isEmpty()) return directoryModel(model) && look.model().equals(model);
        PublishedSource source = matchingSource(target.uuid, look);
        return source != null && source.model().equals(model);
    }

    private @Nullable PublishedSource matchingSource(UUID id, MaidAppearance look) {
        PublishedSource source = local.publishedSource(id);
        return source != null && source.bodyHash().equals(look.sha256())
                && ClientModelCatalog.displayPath(source.model()).equals(look.model())
                && source.sourceHash().equals(ClientModelManager.localShowcaseSourceHash(source.model())) ? source : null;
    }

    private static boolean directoryModel(String model) {
        return ClientModelManager.isServerDirectoryModel(model) || BundledModels.contains(model);
    }

    private long selectModel(Target target, String model, String texture, @Nullable String expectedSourceHash) {
        var maid = target.living();
        if (pending != null || !target.canEdit(maid) || model.isEmpty()) return 0;
        ++requestId;
        var choice = new MaidLocalLooks.Choice(model, texture);
        boolean directory = directoryModel(model);
        String sourceHash = ClientModelManager.localShowcaseSourceHash(model);
        Mode mode = target.mode();
        boolean integrated = mode != Mode.PUBLIC && client.isLocalServer()
                && ClientModelManager.getModelAssemblyMap().containsKey(model);
        if (!choice.valid()) return report("directory_denied");
        if (mode == Mode.PUBLIC) {
            if (isCurrentModel(target, model)) return report("published");
            return publish(target, maid, model, texture, directory, sourceHash, expectedSourceHash);
        }
        if (!directory && sourceHash == null && !integrated) return report("directory_denied");
        if (mode == Mode.VANILLA) {
            return report(local.rememberChoice(target.uuid, choice) ? "maid_local_saved" : "appearance_save_failed");
        }
        var previous = local.get(target.uuid);
        boolean sameModel = previous != null && previous.model().equals(model);
        if (!local.setChoice(target.uuid, sameModel ? previous : choice, true)) return report("appearance_save_failed");
        if (!sameModel) {
            localPlayback.remove(target.uuid);
            detach(maid);
        }
        return report("maid_local_applied");
    }

    private long publish(Target target, @Nullable LivingEntity maid, String model, String texture, boolean directory,
                         @Nullable String sourceHash, @Nullable String expectedSourceHash) {
        if (directory) return request(target, maid, MaidAction.DIRECTORY, model, texture);
        if (expectedSourceHash == null || expectedSourceHash.isEmpty() || !expectedSourceHash.equals(sourceHash)) {
            return report("source_changed");
        }
        String label = ClientModelCatalog.displayPath(model);
        if (label.length() > 128) return report("directory_denied");
        if (!policy.get().limits().uploads()) return report("uploads_disabled");
        if (transfers.uploadBusy()) return report("busy");
        var upload = new PublicationSource(model, expectedSourceHash, target.confirmed, null);
        long id = request(target, maid, MaidAction.UPLOAD, "", texture, upload);
        if (pending != null) transfers.upload(connection, -id, model, label, texture, expectedSourceHash);
        return id;
    }

    private long usePlayerLook(Target target, String model, String texture, String sourceHash) {
        var maid = target.living();
        if (pending != null || !target.canEdit(maid) || target.mode() != Mode.PUBLIC
                || !sourceHash.equals(ClientModelManager.localShowcaseSourceHash(model))) return 0;
        Appearance approved = ShowcaseClient.approvedLocalLook(model, sourceHash);
        if (approved == null) return 0;
        ++requestId;
        var source = new PublicationSource(model, sourceHash, target.confirmed, approved.sha256());
        return request(target, maid, MaidAction.PLAYER_LOOK, approved.sha256(), texture, source);
    }

    private long changeTexture(Target target, RenderLook expected, String texture) {
        var maid = target.living();
        if (pending != null || !target.canEdit(maid)) return 0;
        Mode expectedMode = target.previewMode;
        RenderLook current = target.currentLook();
        if (current == null || current != expected || expectedMode != target.mode()) return 0;
        Mode mode = target.mode();
        if (mode == Mode.VANILLA) return 0;
        ++requestId;
        if (texture.length() > 128 || texture.indexOf('\0') >= 0
                || !current.assembly().getAnimationBundle().getTextures().containsKey(texture)) return report("invalid_texture");
        if (mode == Mode.LOCAL) {
            var choice = new MaidLocalLooks.Choice(current.model(), texture);
            return report(local.setChoice(target.uuid, choice, false) ? "maid_texture_changed" : "appearance_save_failed");
        }
        if (!hasBody(target.confirmed) || !connection.send(new MaidTexture(requestId, target.uuid, current.revision(), texture))) {
            return report("upload_disconnected");
        }
        return startPending(target, -1, null, null);
    }

    private long clearLocal(Target target) {
        var maid = target.living();
        if (pending != null || !target.canEdit(maid)) return 0;
        ++requestId;
        if (!local.setChoice(target.uuid, null, false)) return report("appearance_save_failed");
        localPlayback.remove(target.uuid);
        if (target.mode() == Mode.LOCAL) detach(maid);
        return report("maid_local_cleared");
    }

    private long forgetPublic(Target target) {
        var maid = target.living();
        if (pending != null || !target.canEdit(maid) || target.mode() != Mode.PUBLIC) return 0;
        ++requestId;
        return request(target, maid, MaidAction.RESET, "", "");
    }

    private long request(Target target, @Nullable LivingEntity maid, MaidAction action, String model, String texture) {
        return request(target, maid, action, model, texture, null);
    }

    private long request(Target target, @Nullable LivingEntity maid, MaidAction action, String model, String texture,
                         @Nullable PublicationSource source) {
        int entityId = maid == null ? -1 : maid.getId();
        if (!connection.send(new MaidSelect(requestId, entityId, target.uuid, action, model, texture))) {
            return report("upload_disconnected");
        }
        return startPending(target, entityId, action, source);
    }

    private long startPending(Target target, int entityId, @Nullable MaidAction action, @Nullable PublicationSource source) {
        pending = new Pending(requestId, entityId, target, action, connection.tickNow() + REQUEST_TIMEOUT, source);
        status = "";
        return requestId;
    }

    private long report(String value) {
        status = value;
        return requestId;
    }

    void ready(long id) {
        if (pending != null && pending.id == id && pending.action == MaidAction.UPLOAD) {
            if (pending.target.canLocalEdit() && pending.target.sharedAvailable()) transfers.acknowledge(connection, -id);
            else finish("stale", true);
        }
    }

    void result(UploadResult result) {
        if (pending == null || result.intent() != -pending.id) return;
        if (result.ok() && pending.action == MaidAction.UPLOAD) transfers.uploadResult(connection, result);
        else {
            if (result.ok() && pending.action == MaidAction.PLAYER_LOOK) rememberPublishedSource(pending);
            finish(result.status(), false);
        }
    }

    void uploadStatus(long intent, String value) {
        if (pending == null || pending.action != MaidAction.UPLOAD || intent != -pending.id) return;
        status = value;
        switch (value) {
            case "packing", "uploading", "validating" -> { }
            case "published" -> {
                rememberPublishedSource(pending);
                finish(value, false);
            }
            default -> finish(value, true);
        }
    }

    private void rememberPublishedSource(Pending edit) {
        PublicationSource source = edit.source;
        MaidAppearance look = edit.target.confirmed;
        if (source == null || !hasBody(look)) return;
        String completedHash = source.approvedBody() != null ? source.approvedBody()
                : transfers.completedUploadHash(connection, -edit.id);
        // The server echoes the committed body before acknowledging the selection.
        if (completedHash == null || !completedHash.equals(look.sha256())
                || look.revision() == 0 || !look.model().equals(ClientModelCatalog.displayPath(source.model()))) return;
        MaidAppearance previous = source.previousLook();
        if (previous != null && (look == previous || look.revision() < previous.revision())) return;
        local.rememberPublication(edit.target.uuid, new PublishedSource(source.model(), source.sourceHash(), completedHash));
    }

    private void finish(String value, boolean cancelServer) {
        Pending edit = pending;
        pending = null;
        status = value;
        if ("denied".equals(value) && edit.target.living() == null) edit.target.lastSeenOwned = false;
        if (edit.action == MaidAction.UPLOAD) {
            transfers.cancelUpload(connection, -edit.id);
            if (cancelServer) connection.send(new MaidSelect(edit.id, edit.entityId, edit.target.uuid, MaidAction.CANCEL, "", ""));
        }
    }

    void receive(MaidAppearance look) {
        if (!receiving(look.maid()) || client.level == null || look.entityId() < -1 || look.revision() < 0 || !valid(look)) return;
        Ref old = looks.get(look.maid());
        if (old != null && (old.look.revision() > look.revision() || conflicts(old.look, look))) return;
        // Editor receipts are independent of whether the live entity has paired yet.
        var maid = tracked(look);
        for (Target target : targets.keySet()) {
            if (!target.active() || !target.uuid.equals(look.maid())) continue;
            MaidAppearance previous = target.confirmed;
            // An ordered owner query can report that the publication has been removed while untracked.
            if (previous == null || previous.revision() <= look.revision() && !conflicts(previous, look)
                    || look.revision() == 0 && old == null) target.accept(look);
        }
        if (mode(look.maid(), look) != Mode.LOCAL) clearLocalAction(look.maid());
        if (look.entityId() < 0 || look.revision() == 0) return;
        if (old != null && old.look.entityId() == look.entityId() && samePublication(old.look, look)
                && (old.entity == maid || old.entity == null)) {
            old.look = look;
            old.playback = look.playback();
            old.entity = maid;
            return;
        }
        if (old == null && looks.size() >= MAX_REFERENCES) return;
        var next = new Ref(look, maid, connection.tickNow());
        if (old != null && maid != null && old.entity == maid && hasBody(old.look) && hasBody(look)) {
            next.shown = old.shown;
            next.shownPlayback = old.shownPlayback;
            next.seen = old.seen;
        } else {
            if (old != null) detach(old.entity);
            detach(maid);
        }
        looks.put(look.maid(), next);
    }

    private static boolean conflicts(MaidAppearance previous, MaidAppearance next) {
        if (previous.revision() == 0 || previous.revision() != next.revision() || samePublication(previous, next)) return false;
        // A catalog reload can hide or restore a directory model without editing its saved publication.
        boolean catalogAvailabilityChanged = previous.mode() == Mode.PUBLIC && next.mode() == Mode.PUBLIC
                && previous.sha256().isEmpty() && next.sha256().isEmpty()
                && previous.model().isEmpty() != next.model().isEmpty();
        return !catalogAvailabilityChanged;
    }

    private static boolean samePublication(MaidAppearance previous, MaidAppearance next) {
        return previous.mode() == next.mode() && previous.model().equals(next.model())
                && previous.sha256().equals(next.sha256()) && previous.packedBytes() == next.packedBytes()
                && previous.unpackedBytes() == next.unpackedBytes();
    }

    private static boolean valid(MaidAppearance look) {
        if (look.model().isEmpty()) {
            return look.texture().isEmpty() && look.sha256().isEmpty() && look.packedBytes() == 0 && look.unpackedBytes() == 0;
        }
        return look.mode() == Mode.PUBLIC && ClientModelCatalog.isDirectoryKey(look.model()) && look.texture().indexOf('\0') < 0
                && (look.sha256().isEmpty() ? look.packedBytes() == 0 && look.unpackedBytes() == 0
                : look.packedBytes() > 8 && look.packedBytes() <= MAX_PACKED && look.unpackedBytes() > 0);
    }

    void gone(UUID maid, long revision) {
        Ref ref = looks.get(maid);
        if (ref != null && ref.look.revision() <= revision) {
            looks.remove(maid);
            detach(ref.entity);
        }
    }

    void clear() {
        ++generation;
        bots.clear();
        targets.clear();
        looks.values().forEach(ref -> detach(ref.entity));
        looks.clear();
        localPlayback.clear();
        if (pending != null) finish("stale", true);
        else status = "stale";
    }

    void detachHash(String hash) {
        looks.values().forEach(ref -> {
            if (ref.shown != null && hash.equals(ref.shown.sha256())) {
                ref.shown = null;
                ref.shownPlayback = Playback.EMPTY;
                detach(ref.entity);
            }
        });
    }

    private static void detach(@Nullable LivingEntity maid) {
        if (maid instanceof MaidRenderAttachment attached) attached.openysm_showcase$setAnimatable(null);
    }

    void tick(ClientLevel level) {
        bots.tick();
        long now = connection.tickNow();
        if (pending != null) {
            if (now > pending.deadline) finish("upload_timeout", true);
            else if (level == null || !pending.target.sharedAvailable()) finish("stale", true);
            else if (!pending.target.canLocalEdit()) finish("denied", true);
        }
        looks.values().removeIf(ref -> {
            LivingEntity tracked = tracked(ref.look);
            if (ref.entity == null) {
                ref.entity = tracked;
                return tracked == null && now - ref.received > VIEW_GRACE;
            }
            if (ref.entity == tracked) {
                if (!visible(ref)) {
                    ref.seen = -1;
                    ref.shown = null;
                    ref.shownPlayback = Playback.EMPTY;
                    detach(ref.entity);
                }
                return false;
            }
            detach(ref.entity);
            return true;
        });
        if (level != null) tickLocalPlayback(level);
    }

    private @Nullable LivingEntity tracked(MaidAppearance look) {
        if (client.level != null && look.entityId() >= 0
                && client.level.getEntity(look.entityId()) instanceof LivingEntity maid
                && look.maid().equals(maid.getUUID()) && isSubject(maid) && !maid.isRemoved()) return maid;
        return null;
    }

    private @Nullable Ref ref(LivingEntity maid) {
        if (client.level != maid.level() || maid.isRemoved()) return null;
        Ref ref = looks.get(maid.getUUID());
        return ref != null && ref.look.entityId() == maid.getId() && (ref.entity == null || ref.entity == maid)
                && client.level.getEntity(maid.getId()) == maid ? ref : null;
    }

    private @Nullable RenderLook observe(LivingEntity maid, boolean body) {
        if (!isSubject(maid) || client.level != maid.level() || client.player == null || maid.isRemoved()
                || client.level.getEntity(maid.getId()) != maid) return null;
        Ref ref = ref(maid);
        if (ref != null && hasBody(ref.look) && receiving(maid.getUUID()) && !maid.isInvisibleTo(client.player)) {
            ref.entity = maid;
            ref.seen = connection.tickNow();
        }
        return visibleLook(maid, ref, true, body);
    }

    private @Nullable RenderLook visibleLook(LivingEntity maid, @Nullable Ref ref, boolean requestDirectory, boolean body) {
        if (client.player == null || maid.isInvisibleTo(client.player)) return null;
        var ready = resolveWorld(maid, ref == null ? null : ref.look, requestDirectory);
        if (body && ref != null && hasBody(ref.look) && mode(maid.getUUID(), ref.look) == Mode.PUBLIC) {
            boolean waitingForTexture = ready != null
                    && !ShowcaseModels.worldTextureReady(ready.assembly(), ready.texture(), requestDirectory);
            boolean waitingForDirectory = ready == null && ref.look.sha256().isEmpty()
                    && ClientModelManager.isDirectoryModelDeferred(ref.look.model());
            if (waitingForTexture || waitingForDirectory) {
                // A directory refresh or a skin edit can be pending without a new publication revision.
                String pendingModel = ready == null ? ref.look.model() : ready.model();
                if (ref.shown != null && samePublication(ref.shown, ref.look) && maid instanceof MaidRenderAttachment attachment) {
                    var current = attachment.openysm_showcase$getAnimatable();
                    if (current != null && current.isModelReady() && pendingModel.equals(current.getModelId())) {
                        return new RenderLook(pendingModel, current.getCurrentTextureName(), current.getModelAssembly(), ref.shown.revision());
                    }
                }
                ready = null;
            }
        }
        if (ready != null || ref == null || ref.shown == null || !hasBody(ref.look)
                || (ref.shown.revision() == ref.look.revision() && ref.shown.texture().equals(ref.look.texture()))) return ready;
        return resolve(maid.getUUID(), ref.shown, false);
    }

    private @Nullable RenderLook resolveWorld(LivingEntity maid, @Nullable MaidAppearance look, boolean requestDirectory) {
        if (mode(maid.getUUID(), look) == Mode.LOCAL && !authorized(maid)) return null;
        return resolve(maid.getUUID(), look, requestDirectory);
    }

    private @Nullable RenderLook resolvePreview(UUID id, @Nullable MaidAppearance look, boolean tracked) {
        RenderLook resolved = resolve(id, look, tracked || mode(id, look) == Mode.LOCAL);
        if (resolved != null || tracked || mode(id, look) != Mode.PUBLIC || !hasBody(look) || look.sha256().isEmpty()) {
            return resolved;
        }
        PublishedSource source = matchingSource(id, look);
        if (source == null) return null;
        // The confirmed body was packed from this exact source. Reuse only its already loaded preview.
        ModelAssembly assembly = ClientModelManager.peekLoadedModel(source.model());
        if (assembly == null || !source.sourceHash().equals(assembly.getModelData().getModelHash())) return null;
        return renderLook("showcase:" + look.sha256(), look.texture(), assembly, look.revision());
    }

    private @Nullable RenderLook resolveLoaded(UUID id, @Nullable MaidAppearance look) {
        return resolve(id, look, false);
    }

    private @Nullable RenderLook resolve(UUID id, @Nullable MaidAppearance look, boolean requestDirectory) {
        long revision = look == null || !receiving(id) ? 0 : look.revision();
        if (hasBody(look) && mode(id, look) == Mode.PUBLIC && !look.sha256().isEmpty()) {
            ModelAssembly assembly = transfers.assembly(look.sha256(), look.packedBytes(), look.unpackedBytes());
            return assembly == null ? null : renderLook("showcase:" + look.sha256(), look.texture(), assembly, revision);
        }
        var choice = current(id, look);
        if (choice == null) return null;
        ModelAssembly assembly;
        if (requestDirectory) {
            if (ClientModelManager.peekLoadedModel(choice.model()) == null
                    && ClientModelManager.requestDirectoryModel(choice.model())) return null;
            assembly = ClientModelManager.getModelContext(choice.model()).orElse(null);
        } else {
            assembly = ClientModelManager.peekLoadedModel(choice.model());
        }
        if (assembly == null) return null;
        String selected = choice.texture();
        // Like a player's local choice, the maid remains usable after an imported texture is removed.
        if (mode(id, look) == Mode.LOCAL && !assembly.getAnimationBundle().getTextures().containsKey(selected)) selected = "";
        return renderLook(choice.model(), selected, assembly, revision);
    }

    private static @Nullable RenderLook renderLook(String model, String selected, ModelAssembly assembly, long revision) {
        var bundle = assembly.getAnimationBundle();
        if (bundle == null) return null;
        if (bundle.getTextures().containsKey(selected)) return new RenderLook(model, selected, assembly, revision);
        String texture = selected.isEmpty() ? bundle.getDefaultTextureName() : null;
        return texture == null ? null : new RenderLook(model, texture, assembly, revision);
    }

    private static boolean hasBody(@Nullable MaidAppearance look) {
        return look != null && look.mode() == Mode.PUBLIC && !look.model().isEmpty();
    }

    private static @Nullable ShowcaseMaidAnimatable attached(@Nullable LivingEntity maid, @Nullable RenderLook look) {
        if (look == null || !(maid instanceof MaidRenderAttachment attachment)) return null;
        var animatable = attachment.openysm_showcase$getAnimatable();
        return animatable != null && animatable.getEntity() == maid && animatable.isModelReady()
                && look.assembly() == animatable.getModelAssembly() && look.model().equals(animatable.getModelId())
                ? animatable : null;
    }

    private Playback playbackFor(LivingEntity maid) {
        if (client.level != maid.level() || client.player == null || maid.isRemoved()) return Playback.EMPTY;
        var id = maid.getUUID();
        Ref ref = ref(maid);
        MaidAppearance look = ref == null ? null : ref.look;
        return switch (mode(id, look)) {
            case VANILLA -> Playback.EMPTY;
            case LOCAL -> authorized(maid) ? localPlayback(maid, resolveLoaded(id, look)) : Playback.EMPTY;
            case PUBLIC -> hasBody(look) ? ref.playback : Playback.EMPTY;
        };
    }

    private void act(Target target, boolean setAction, String action) {
        var maid = target.living();
        if (maid == null || !target.canEdit(maid) || action.length() > 128) return;
        Ref ref = ref(maid);
        MaidAppearance look = ref == null ? null : ref.look;
        var rendered = resolveLoaded(target.uuid, look);
        ShowcaseMaidAnimatable animatable = attached(maid, rendered);
        if (animatable == null) return;
        int ticks = 0;
        boolean hold = false;
        if (setAction && !action.isEmpty()) {
            var clip = animatable.getAnimation(action);
            if (clip == null) return;
            hold = clip.loop == ILoopType.EDefaultLoopTypes.HOLD_ON_LAST_FRAME;
            if ((hold || clip.loop == ILoopType.EDefaultLoopTypes.PLAY_ONCE) && Float.isFinite(clip.animationLength)) {
                ticks = Math.max(1, Math.min(MAX_ACTION_TICKS, (int) Math.ceil(clip.animationLength)));
            } else if (hold) return;
        }
        Playback current = playbackFor(maid);
        boolean locked = setAction ? current.locked() : !current.locked();
        switch (mode(target.uuid, look)) {
            case PUBLIC -> {
                if (ref != null && hasBody(look)) {
                    connection.send(new MaidAct(target.uuid, look.revision(), setAction, action, ticks, locked, hold));
                }
            }
            case LOCAL -> {
                long clock = maid.level().getLevelData().getGameTime();
                long start = setAction ? (action.isEmpty() ? 0 : clock) : current.start();
                long end = setAction ? (action.isEmpty() ? 0 : ticks == 0 ? -1 : clock + ticks) : current.end();
                var playback = new Playback(setAction ? action : current.action(), start, end, locked, current.values(),
                        setAction ? hold : current.hold(), !setAction && current.resumed());
                storeLocalPlayback(maid, rendered, playback);
            }
            case VANILLA -> { }
        }
    }

    private Playback localPlayback(LivingEntity maid, @Nullable RenderLook rendered) {
        if (rendered == null) return Playback.EMPTY;
        UUID id = maid.getUUID();
        LocalPlayback current = localPlayback.get(id);
        if (current != null && current.matches(rendered)) return current.playback;
        var storage = ShowcaseClient.privateAnimationStates();
        if (storage == null) return Playback.EMPTY;
        long clock = maid.level().getLevelData().getGameTime();
        Playback restored = storage.get(true, id, rendered.assembly().getModelData().getModelHash(), clock);
        if (restored != Playback.EMPTY) installLocalPlayback(maid, rendered, restored);
        return restored;
    }

    private void storeLocalPlayback(LivingEntity maid, RenderLook rendered, Playback playback) {
        LocalPlayback state = installLocalPlayback(maid, rendered, playback);
        savePrivateMotion(maid.getUUID(), state, maid.level().getLevelData().getGameTime());
    }

    private LocalPlayback installLocalPlayback(LivingEntity maid, RenderLook rendered, Playback playback) {
        UUID id = maid.getUUID();
        if (localPlayback.size() >= MAX_REFERENCES && !localPlayback.containsKey(id)) localPlayback.pollFirstEntry();
        LocalPlayback state = new LocalPlayback(rendered, playback, maid);
        localPlayback.put(id, state);
        return state;
    }

    void savePrivateMotion(PrivateAnimationStates storage, long now) {
        localPlayback.forEach((id, state) -> storage.put(true, id, state.fingerprint, state.playback, now));
    }

    private static void savePrivateMotion(UUID id, LocalPlayback state, long now) {
        var storage = ShowcaseClient.privateAnimationStates();
        if (storage != null) storage.put(true, id, state.fingerprint, state.playback, now);
    }

    private void clearLocalAction(UUID maid) {
        LocalPlayback state = localPlayback.get(maid);
        if (state == null) return;
        state.playback = new Playback("", 0, 0, false, state.playback.values());
        if (state.idle()) localPlayback.remove(maid);
    }

    private void tickLocalPlayback(ClientLevel level) {
        long now = level.getLevelData().getGameTime();
        localPlayback.entrySet().removeIf(entry -> {
            LocalPlayback state = entry.getValue();
            if (state.assembly.get() == null) return true;
            Playback playing = state.playback;
            // A bound one-shot must still evaluate its terminal timeline even if the game clock passed its end.
            boolean moved = false;
            if (level.getEntity(entry.getKey()) instanceof LivingEntity maid && !maid.isRemoved()) {
                if (!maid.isAlive() || client.player == null || !authorized(maid)) {
                    state.playback = playing.withoutAction();
                    savePrivateMotion(entry.getKey(), state, now);
                    return true;
                }
                Ref ref = ref(maid);
                MaidAppearance look = ref == null ? null : ref.look;
                if (mode(entry.getKey(), look) != Mode.LOCAL) {
                    state.playback = new Playback("", 0, 0, false, playing.values());
                    return state.idle();
                }
                RenderLook rendered = resolveLoaded(entry.getKey(), look);
                if (rendered != null && !state.matches(rendered)) return true;
                moved = playing.playing(now) && !playing.locked() && state.sample(maid);
            } else {
                state.entityId = -1;
            }
            if (moved) {
                state.playback = playing.withoutAction();
                savePrivateMotion(entry.getKey(), state, now);
            }
            return state.idle();
        });
    }

    public static boolean canEditCosmetics(ShowcaseMaidAnimatable animatable) {
        var session = ShowcaseClient.maids();
        return session != null && session.editCosmetics(animatable);
    }

    public static boolean shouldSendCosmetics(ShowcaseMaidAnimatable animatable) {
        var session = ShowcaseClient.maids();
        return session != null && session.outgoing(animatable) != null;
    }

    public static void sendForm(ShowcaseMaidAnimatable animatable, FormInput form) {
        var session = ShowcaseClient.maids();
        var ref = session == null ? null : session.outgoing(animatable);
        if (ref != null) {
            session.connection.send(new MaidForm(ref.look.maid(), ref.look.revision(), form));
        }
    }

    public static void sendValues(ShowcaseMaidAnimatable animatable, Map<String, ?> values) {
        sendValues(animatable, values, false);
    }

    public static void sendValues(ShowcaseMaidAnimatable animatable, Map<String, ?> values, boolean configuration) {
        var session = ShowcaseClient.maids();
        if (session != null && !values.isEmpty() && values.size() <= MAX_VALUES
                && values.entrySet().stream().allMatch(entry -> validStateValue(entry.getKey(), entry.getValue()))) {
            session.acceptValues(animatable, values, configuration);
        }
    }

    private void acceptValues(ShowcaseMaidAnimatable animatable, Map<String, ?> values, boolean configuration) {
        if (!editCosmetics(animatable)) return;
        LivingEntity maid = animatable.getEntity();
        UUID id = maid.getUUID();
        Ref ref = ref(maid);
        MaidAppearance look = ref == null ? null : ref.look;
        switch (mode(id, look)) {
            case PUBLIC -> {
                if (hasBody(look)) {
                    connection.send(new MaidValues(id, look.revision(), Map.copyOf(values), configuration));
                }
            }
            case LOCAL -> {
                RenderLook rendered = resolveLoaded(id, look);
                if (rendered == null) return;
                Playback current = localPlayback(maid, rendered);
                Map<String, Object> merged = new HashMap<>(current.values());
                merged.putAll(values);
                if (merged.size() > MAX_VALUES || merged.equals(current.values())) return;
                Playback next = current.withValues(Map.copyOf(merged));
                LocalPlayback state = localPlayback.get(id);
                if (state == null || !state.matches(rendered)) storeLocalPlayback(maid, rendered, next);
                else {
                    state.playback = next;
                    savePrivateMotion(id, state, maid.level().getLevelData().getGameTime());
                }
            }
            case VANILLA -> { }
        }
    }

    public static void sendEvent(ShowcaseMaidAnimatable animatable, float[] arguments) {
        var session = ShowcaseClient.maids();
        var ref = session == null ? null : session.outgoing(animatable);
        if (ref != null && validArguments(arguments)) {
            session.connection.send(new MaidEvent(ref.look.maid(), ref.look.revision(), arguments.clone()));
        }
    }

    private boolean editCosmetics(ShowcaseMaidAnimatable animatable) {
        var maid = animatable.getEntity();
        if (client.level != maid.level() || client.player == null || !client.player.isAlive()
                || maid.isRemoved() || !maid.isAlive() || client.level.getEntity(maid.getId()) != maid || !authorized(maid)) return false;
        Ref ref = ref(maid);
        return attached(maid, resolveLoaded(maid.getUUID(), ref == null ? null : ref.look)) == animatable;
    }

    private @Nullable Ref outgoing(ShowcaseMaidAnimatable animatable) {
        if (!receiving(animatable.getEntity().getUUID()) || !editCosmetics(animatable)) return null;
        Ref ref = ref(animatable.getEntity());
        return ref != null && hasBody(ref.look) ? ref : null;
    }

    void receive(MaidState state) {
        Ref ref = publicRevision(state.maid(), state.revision());
        if (ref != null) ref.playback = state.playback();
    }

    void receive(MaidFormApplied applied) {
        var animatable = incoming(applied.maid(), applied.revision());
        if (animatable != null) ShowcaseModels.applyMaidForm(animatable, applied.form());
    }

    void receive(MaidEventApplied applied) {
        var animatable = incoming(applied.maid(), applied.revision());
        if (animatable != null) animatable.executeMaidEvent(applied.arguments(), applied.capture());
    }

    private @Nullable Ref publicRevision(UUID maid, long revision) {
        Ref ref = looks.get(maid);
        return receiving(maid) && ref != null && ref.look.revision() == revision && hasBody(ref.look) ? ref : null;
    }

    private @Nullable ShowcaseMaidAnimatable incoming(UUID maid, long revision) {
        Ref ref = publicRevision(maid, revision);
        return ref == null ? null : attached(tracked(ref.look), resolveLoaded(maid, ref.look));
    }

    boolean valid(ShowcaseClientTransfers.Wanted wanted) {
        Ref ref = publicRevision(wanted.owner(), wanted.revision());
        return visible(ref)
                && ref.look.sha256().equals(wanted.hash()) && ref.look.packedBytes() == wanted.packed()
                && ref.look.unpackedBytes() == wanted.unpacked();
    }

    boolean canStart(ShowcaseClientTransfers.Wanted wanted) {
        if (!valid(wanted) || client.player == null) return false;
        Ref ref = looks.get(wanted.owner());
        return recentlySeen(ref) || hasOpenPreview(ref);
    }

    private boolean visible(@Nullable Ref ref) {
        return ref != null && client.player != null && ref.entity != null && ref.entity == tracked(ref.look)
                && !ref.entity.isInvisibleTo(client.player);
    }

    private boolean recentlySeen(Ref ref) {
        return ref.seen >= ref.received + 2 && connection.tickNow() - ref.seen <= VIEW_GRACE;
    }

    private boolean hasOpenPreview(Ref ref) {
        var screen = client.gui.screen();
        if (screen == null) return false;
        for (Target target : targets.keySet()) {
            if (target.previewScreen != null && target.previewScreen.get() == screen && target.active()
                    && target.uuid.equals(ref.look.maid()) && target.canLocalEdit()
                    && target.confirmed != null && target.confirmed.revision() == ref.look.revision()) return true;
        }
        return false;
    }

    void want(ShowcaseClientTransfers.Demand wanted) {
        var player = client.player;
        if (policy.get() == null || player == null) return;
        for (Ref ref : looks.values()) {
            MaidAppearance look = ref.look;
            LivingEntity maid = ref.entity;
            if (!receiving(look.maid()) || !hasBody(look) || !visible(ref)) continue;
            double distance = player.distanceToSqr(maid);
            boolean visibleDemand = recentlySeen(ref) || hasOpenPreview(ref);
            MaidAppearance shown = ref.shown;
            if (shown != null && shown.revision() != look.revision() && !shown.sha256().isEmpty()
                    && transfers.assembly(shown.sha256(), shown.packedBytes(), shown.unpackedBytes()) != null) {
                if (visibleDemand && !look.sha256().equals(shown.sha256())) wanted.holdForReplacement(shown.sha256(), look.sha256());
                wanted.add(new ShowcaseClientTransfers.Wanted(shown.maid(), shown.revision(),
                        shown.sha256(), shown.packedBytes(), shown.unpackedBytes(), distance, false, 0, true));
            }
            if (look.sha256().isEmpty()) continue;
            // Like players, already observed maids retain decoded bodies until depairing or cache pressure.
            if (!visibleDemand && (ref.seen < 0
                    || transfers.assembly(look.sha256(), look.packedBytes(), look.unpackedBytes()) == null)) continue;
            var next = new ShowcaseClientTransfers.Wanted(look.maid(), look.revision(), look.sha256(), look.packedBytes(),
                    look.unpackedBytes(), distance, visibleDemand, 0, true);
            wanted.add(next);
        }
        // The open editor may retain an already loaded preview after tracking ends. It cannot start a pull.
        Screen screen = client.gui.screen();
        if (screen == null) return;
        for (Target target : targets.keySet()) {
            MaidAppearance look = target.confirmed;
            if (target.previewScreen == null || target.previewScreen.get() != screen || target.preview == null
                    || !target.active() || !hasBody(look) || look.sha256().isEmpty() || target.preview.revision() != look.revision()
                    || target.mode() != Mode.PUBLIC || !target.canLocalEdit()
                    || transfers.assembly(look.sha256(), look.packedBytes(), look.unpackedBytes()) != target.preview.assembly()) continue;
            wanted.add(new ShowcaseClientTransfers.Wanted(look.maid(), look.revision(), look.sha256(),
                    look.packedBytes(), look.unpackedBytes(), Double.POSITIVE_INFINITY, false, 0, true));
        }
    }

    private record PublicationSource(String model, String sourceHash, @Nullable MaidAppearance previousLook,
                                     @Nullable String approvedBody) {}

    private record Pending(long id, int entityId, Target target, @Nullable MaidAction action, long deadline,
                           @Nullable PublicationSource source) {}

    private static final class Ref {
        MaidAppearance look;
        final long received;
        Playback playback;
        @Nullable MaidAppearance shown;
        Playback shownPlayback = Playback.EMPTY;
        LivingEntity entity;
        long seen = -1;

        Ref(MaidAppearance look, @Nullable LivingEntity entity, long received) {
            this.look = look;
            this.entity = entity;
            this.received = received;
            this.playback = look.playback();
        }
    }

    private static final class LocalPlayback {
        final String model;
        final String fingerprint;
        final WeakReference<ModelAssembly> assembly;
        Playback playback;
        int entityId;
        Vec3 anchor;

        LocalPlayback(RenderLook look, Playback playback, LivingEntity maid) {
            this.model = look.model();
            this.fingerprint = look.assembly().getModelData().getModelHash();
            this.assembly = new WeakReference<>(look.assembly());
            this.playback = playback;
            this.entityId = maid.getId();
            this.anchor = maid.position();
        }

        boolean matches(@Nullable RenderLook look) {
            return look != null && look.assembly() == assembly.get() && look.model().equals(model);
        }

        boolean idle() {
            return playback.action().isEmpty() && !playback.locked() && playback.values().isEmpty();
        }

        boolean sample(LivingEntity maid) {
            if (entityId != maid.getId()) {
                entityId = maid.getId();
                anchor = maid.position();
            }
            return anchor.distanceToSqr(maid.position()) >= ACTION_MOVE_SQUARED;
        }
    }
}
